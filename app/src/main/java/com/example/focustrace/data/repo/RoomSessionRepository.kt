package com.example.focustrace.data.repo

import androidx.room.withTransaction
import com.example.focustrace.data.db.AppDatabase
import com.example.focustrace.data.db.dao.PhoneEventWithUsages
import com.example.focustrace.data.db.dao.SessionDao
import com.example.focustrace.data.db.dao.SessionDetail
import com.example.focustrace.data.db.entity.AllowedAppEntity
import com.example.focustrace.data.db.entity.AppUsageEntity
import com.example.focustrace.data.db.entity.DeviceStateEntity
import com.example.focustrace.data.db.entity.SessionEntity
import com.example.focustrace.data.db.entity.StretchMissionEntity
import com.example.focustrace.data.remote.SessionBackupRemote
import com.example.focustrace.domain.BackupSessionSummary
import com.example.focustrace.domain.LocalSessionSummary
import com.example.focustrace.domain.SessionSyncCalculator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeoutOrNull

class RoomSessionRepository(
    private val context: android.content.Context? = null,
    private val dao: SessionDao,
    private val database: AppDatabase? = null,
    private val backupRemote: SessionBackupRemote? = null,
    private val authRepository: AuthRepository? = null,
    private val demoSessionIdsProvider: (() -> Set<Long>)? = null,
    private val backupScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) : SessionRepository {

    private val backupStates = MutableStateFlow<Map<Long, BackupState>>(emptyMap())
    private val syncMutex = Mutex()

    private suspend fun uploadWithState(uid: String, session: SessionEntity) {
        val remote = backupRemote ?: return
        backupStates.update { it + (session.id to BackupState.UPLOADING) }

        val events = dao.getEvents(session.id)
        val usages = dao.getUsages(session.id)
        val deviceStates = dao.getDeviceStates(session.id)
        val stretchMission = dao.getStretchMission(session.id)
        val photoState = when {
            session.photoUri == "SKIPPED" -> "SKIPPED"
            !session.photoUri.isNullOrEmpty() -> "TAKEN"
            else -> "NONE"
        }

        val usagesByEventId = usages.groupBy { it.eventId }
        val eventsWithUsages = events.map { event ->
            PhoneEventWithUsages(
                event = event,
                usages = usagesByEventId[event.id] ?: emptyList()
            )
        }

        val ok = withTimeoutOrNull(15_000L) {
            remote.uploadSession(
                uid = uid,
                session = session,
                events = eventsWithUsages,
                deviceStates = deviceStates,
                stretchMission = stretchMission,
                photoState = photoState,
                hasDetails = session.hasDetails
            )
        } ?: false
        val state = if (ok) BackupState.SUCCESS else BackupState.FAILED
        backupStates.update { it + (session.id to state) }
    }

    override suspend fun startSession(
        subject: String,
        plan: String?,
        goalMinutes: Int,
        suggestedMinutes: Int?,
        acceptedAiSuggestion: Boolean,
    ): Long {
        require(goalMinutes > 0) {
            "goalMinutes must be positive"
        }

        dao.markRunningAsUnfinished(System.currentTimeMillis())

        val session = SessionEntity(
            subject = subject,
            plan = plan,
            goalMinutes = goalMinutes,
            startAt = System.currentTimeMillis(),
            status = SessionStatus.RUNNING.name,
            suggestedMinutes = suggestedMinutes,
            acceptedAiSuggestion = acceptedAiSuggestion,
            hasDetails = true,
        )

        return dao.insertSession(session)
    }

    override suspend fun endSession(
        sessionId: Long,
        status: SessionStatus,
        stopReason: StopReason?,
        stopMemo: String?,
        endAt: Long?,
    ) {
        require(status != SessionStatus.RUNNING) {
            "Cannot end a session with RUNNING status"
        }

        val session = dao.getSessionById(sessionId) ?: return

        if (session.status != SessionStatus.RUNNING.name) return

        val rawEndAt = endAt ?: System.currentTimeMillis()
        val actualEndAt = if (status == SessionStatus.COMPLETED && session.goalMinutes > 0) {
            val goalEndTime = session.startAt + (session.goalMinutes * 60_000L)
            minOf(rawEndAt, goalEndTime)
        } else {
            rawEndAt
        }
        val elapsedMs = (actualEndAt - session.startAt).coerceAtLeast(0L)

        dao.closeOpenDeviceStates(sessionId, actualEndAt)

        val events = dao.getEvents(sessionId)
        val usages = dao.getUsages(sessionId)
        val deviceStates = dao.getDeviceStates(sessionId)

        val countedPhoneUsages = usages.filter {
            it.isCounted && !it.isAllowed
        }

        val mergedIntervals = mergeIntervals(
            countedPhoneUsages,
            session.startAt,
            actualEndAt,
        )

        val phoneUseMs = mergedIntervals.sumOf {
            it.second - it.first
        }

        val focusMs = (elapsedMs - phoneUseMs).coerceAtLeast(0L)

        val checkCount = events.count {
            it.kind == "CHECK"
        }

        val unlockOnlyCount = events.count {
            it.kind == "UNLOCK_ONLY"
        }

        val longestFocusMs = calculateLongestFocus(
            session.startAt,
            actualEndAt,
            mergedIntervals,
        )

        val earphoneMs = calculateDeviceStateMs(
            deviceStates,
            "EARPHONE",
            session.startAt,
            actualEndAt,
        )

        val faceDownMs = calculateDeviceStateMs(
            deviceStates,
            "FACE_DOWN",
            session.startAt,
            actualEndAt,
        )

        dao.finishSession(
            sessionId = sessionId,
            endAt = actualEndAt,
            status = status.name,
            stopReason = stopReason?.name,
            stopMemo = stopMemo,
            focusMs = focusMs,
            phoneUseMs = phoneUseMs,
            checkCount = checkCount,
            unlockOnlyCount = unlockOnlyCount,
            longestFocusMs = longestFocusMs,
            earphoneMs = earphoneMs,
            faceDownMs = faceDownMs,
        )

        val remote = backupRemote ?: return
        val uid = authRepository?.currentUserId() ?: return
        val finished = dao.getSessionById(sessionId) ?: return
        if (finished.isSample) return
        backupScope.launch { uploadWithState(uid, finished) }
    }

    private fun calculateDeviceStateMs(
        states: List<DeviceStateEntity>,
        type: String,
        sessionStart: Long,
        sessionEnd: Long,
    ): Long {
        val matching = states.filter { it.type == type }
        val intervals = matching.mapNotNull { state ->
            val start = maxOf(state.startAt, sessionStart)
            val stateEnd = state.endAt ?: sessionEnd
            val end = minOf(stateEnd, sessionEnd)
            if (end > start) start to end else null
        }.sortedBy { it.first }

        if (intervals.isEmpty()) return 0L

        var mergedTotal = 0L
        var currentStart = intervals[0].first
        var currentEnd = intervals[0].second

        for (i in 1 until intervals.size) {
            val (start, end) = intervals[i]
            if (start <= currentEnd) {
                currentEnd = maxOf(currentEnd, end)
            } else {
                mergedTotal += (currentEnd - currentStart)
                currentStart = start
                currentEnd = end
            }
        }
        mergedTotal += (currentEnd - currentStart)
        return mergedTotal
    }

    private fun mergeIntervals(
        usages: List<AppUsageEntity>,
        sessionStart: Long,
        sessionEnd: Long,
    ): List<Pair<Long, Long>> {
        val intervals = usages.mapNotNull { usage ->
            val start = maxOf(usage.startAt, sessionStart)
            val end = minOf(
                usage.startAt + usage.durationMs,
                sessionEnd,
            )

            if (end > start) {
                start to end
            } else {
                null
            }
        }.sortedBy { it.first }

        if (intervals.isEmpty()) return emptyList()

        val merged = mutableListOf<Pair<Long, Long>>()
        var currentStart = intervals[0].first
        var currentEnd = intervals[0].second

        for (i in 1 until intervals.size) {
            val (start, end) = intervals[i]

            if (start <= currentEnd) {
                currentEnd = maxOf(currentEnd, end)
            } else {
                merged.add(currentStart to currentEnd)
                currentStart = start
                currentEnd = end
            }
        }

        merged.add(currentStart to currentEnd)
        return merged
    }

    private fun calculateLongestFocus(
        sessionStart: Long,
        sessionEnd: Long,
        phoneIntervals: List<Pair<Long, Long>>,
    ): Long {
        var previousEnd = sessionStart
        var longest = 0L

        for ((start, end) in phoneIntervals) {
            longest = maxOf(
                longest,
                (start - previousEnd).coerceAtLeast(0L),
            )
            previousEnd = maxOf(previousEnd, end)
        }

        longest = maxOf(
            longest,
            (sessionEnd - previousEnd).coerceAtLeast(0L),
        )

        return longest
    }

    override fun observeTotalFocusMs(): Flow<Long> {
        return dao.observeTotalFocusMs()
    }

    override fun observeRunningSession(): Flow<SessionEntity?> {
        return dao.observeRunningSession()
    }

    override fun observeEarphoneConnected(sessionId: Long): Flow<Boolean> {
        return dao.observeOpenDeviceState(sessionId, "EARPHONE")
    }

    override fun observeSession(
        sessionId: Long,
    ): Flow<SessionDetail?> {
        return dao.observeSessionDetail(sessionId)
    }

    override suspend fun recoverUnfinishedSessions() {
        dao.markRunningAsUnfinished(System.currentTimeMillis())
    }

    override fun observeAllowedApps(): Flow<List<AllowedAppEntity>> {
        return dao.observeAllowedApps()
    }

    override fun observeSubjects(): Flow<List<String>> {
        return dao.observeSubjects()
    }

    override suspend fun setAllowed(
        packageName: String,
        appLabel: String,
        allowed: Boolean,
    ) {
        if (allowed) {
            dao.insertAllowedApp(
                AllowedAppEntity(
                    packageName = packageName,
                    appLabel = appLabel,
                    addedAt = System.currentTimeMillis(),
                )
            )
        } else {
            dao.deleteAllowedApp(packageName)
        }
    }

    override suspend fun getSessionsByPeriod(
        startTime: Long,
        endTime: Long,
    ): List<SessionEntity> {
        return dao.getSessionsByPeriod(startTime, endTime)
    }

    override suspend fun savePhoto(sessionId: Long, photoUri: String?) {
        dao.updateSessionPhoto(sessionId, photoUri)
        val remote = backupRemote ?: return
        val uid = authRepository?.currentUserId() ?: return
        val session = dao.getSessionById(sessionId) ?: return
        if (!session.isSample) {
            backupScope.launch { uploadWithState(uid, session) }
        }
    }

    override suspend fun updateSessionReflection(sessionId: Long, reflection: String?) {
        dao.updateSessionReflection(sessionId, reflection)
    }

    override suspend fun saveJournalPostId(sessionId: Long, postId: String?) {
        dao.updateJournalPostId(sessionId, postId)
    }

    override suspend fun deleteSession(sessionId: Long): Boolean {
        val session = dao.getSessionById(sessionId)
        val deleted = dao.deleteSession(sessionId) > 0
        if (deleted && session != null) {
            val remote = backupRemote
            val uid = authRepository?.currentUserId()
            if (remote != null && uid != null && !session.isSample) {
                backupScope.launch {
                    try {
                        withTimeoutOrNull(15_000L) { remote.deleteSessionBackup(uid, session.startAt) }
                    } catch (e: Exception) {
                        android.util.Log.e("RoomSessionRepository", "Failed to delete backup", e)
                    }
                }
            }
        }
        return deleted
    }

    override fun launchSync() {
        backupScope.launch {
            syncWithBackup()
        }
    }

    override suspend fun clearLocalAccountData() {
        if (database != null) {
            database.withTransaction {
                dao.deleteAllSessions()
                dao.deleteAllAiInsights()
            }
        } else {
            dao.deleteAllSessions()
            dao.deleteAllAiInsights()
        }
        context?.let { ctx ->
            ctx.getSharedPreferences("demo_data_prefs", android.content.Context.MODE_PRIVATE)
                .edit().clear().apply()
            ctx.getSharedPreferences("focustrace_prefs", android.content.Context.MODE_PRIVATE)
                .edit().remove("pref_last_stone_level").apply()
            ctx.getSharedPreferences("focustrace_repo_prefs", android.content.Context.MODE_PRIVATE)
                .edit().clear().apply()
        }
    }

    override suspend fun getLastSyncTime(): Long {
        val ctx = context ?: return 0L
        return ctx.getSharedPreferences("focustrace_repo_prefs", android.content.Context.MODE_PRIVATE)
            .getLong("last_sync_time", 0L)
    }

    override suspend fun updateLastSyncTime(timestamp: Long) {
        val ctx = context ?: return
        ctx.getSharedPreferences("focustrace_repo_prefs", android.content.Context.MODE_PRIVATE)
            .edit().putLong("last_sync_time", timestamp).apply()
    }

    override suspend fun syncWithBackup(): Boolean {
        syncMutex.lock()
        try {
            val remote = backupRemote ?: return false
            val uid = authRepository?.currentUserId() ?: return false

            val deletedStartAts = remote.getDeletedStartAts(uid).toSet()
            if (deletedStartAts.isNotEmpty()) {
                dao.deleteSessionsByStartAts(deletedStartAts.toList())
            }

            val localFinished = dao.getSessionsByPeriod(0L, Long.MAX_VALUE).filter { it.status != SessionStatus.RUNNING.name }
            val localStartAts = localFinished.map { it.startAt }.toSet()

            val backupEntries = remote.getAllBackups(uid)
                .filter { it.session.startAt != 0L }
                .distinctBy { it.session.startAt }

            val localSummaries = localFinished.map { s ->
                val stretch = dao.getStretchMission(s.id)
                val pState = when {
                    s.photoUri == "SKIPPED" -> "SKIPPED"
                    !s.photoUri.isNullOrEmpty() -> "TAKEN"
                    else -> "NONE"
                }
                LocalSessionSummary(
                    startAt = s.startAt,
                    hasDetails = s.hasDetails,
                    longestFocusMs = s.longestFocusMs,
                    phoneUseMs = s.phoneUseMs,
                    unlockOnlyCount = s.unlockOnlyCount,
                    faceDownMs = s.faceDownMs,
                    focusMs = s.focusMs,
                    checkCount = s.checkCount,
                    earphoneMs = s.earphoneMs,
                    hasStretchMission = stretch != null,
                    photoState = pState
                )
            }

            val demoIds = demoSessionIdsProvider?.invoke() ?: emptySet()
            val demoStartAts = if (demoIds.isNotEmpty()) dao.getStartAtsForIds(demoIds.toList()).toSet() else emptySet()

            val backupSummaries = backupEntries.map { entry ->
                val s = entry.session
                BackupSessionSummary(
                    startAt = s.startAt,
                    hasFullSummary = entry.hasFullSummary,
                    hasDetails = entry.hasDetails,
                    longestFocusMs = s.longestFocusMs,
                    phoneUseMs = s.phoneUseMs,
                    unlockOnlyCount = s.unlockOnlyCount,
                    faceDownMs = s.faceDownMs,
                    focusMs = s.focusMs,
                    checkCount = s.checkCount,
                    earphoneMs = s.earphoneMs,
                    hasStretchMission = entry.stretchMission != null,
                    photoState = entry.photoState
                )
            }
            val backupStartAts = backupSummaries.map { it.startAt }.toSet()

            val decision = SessionSyncCalculator.decide(localSummaries, backupSummaries, demoStartAts, deletedStartAts)

            if (decision.deleteLocalStartAts.isNotEmpty()) {
                dao.deleteSessionsByStartAts(decision.deleteLocalStartAts)
            }

            if (decision.downloadStartAts.isNotEmpty()) {
                val entriesToDownload = backupEntries.filter { it.session.startAt in decision.downloadStartAts }
                if (entriesToDownload.isNotEmpty()) {
                    val currentLocalAts = dao.getFinishedSessionStartAts().toSet()
                    val finalToInsert = entriesToDownload.filter { it.session.startAt !in currentLocalAts }
                    for (entry in finalToInsert) {
                        val sessionWithDetailFlag = entry.session.copy(hasDetails = entry.hasDetails)
                        if (database != null) {
                            database.withTransaction {
                                dao.insertSessionWithDetails(
                                    session = sessionWithDetailFlag,
                                    events = entry.events,
                                    deviceStates = entry.deviceStates,
                                    stretchMission = entry.stretchMission,
                                    photoState = entry.photoState
                                )
                            }
                        } else {
                            dao.insertSessionWithDetails(
                                session = sessionWithDetailFlag,
                                events = entry.events,
                                deviceStates = entry.deviceStates,
                                stretchMission = entry.stretchMission,
                                photoState = entry.photoState
                            )
                        }
                    }
                }
            }

            val toUploadOrReupload = (decision.uploadStartAts + decision.reuploadStartAts).distinct()
            if (toUploadOrReupload.isNotEmpty()) {
                for (startAt in toUploadOrReupload) {
                    val session = dao.getSessionByStartAt(startAt)
                    if (session != null && !session.isSample &&
                        (session.status == SessionStatus.COMPLETED.name || session.status == SessionStatus.EARLY_STOP.name)) {
                        val events = dao.getEvents(session.id)
                        val usages = dao.getUsages(session.id)
                        val deviceStates = dao.getDeviceStates(session.id)
                        val usagesByEventId = usages.groupBy { it.eventId }
                        val eventsWithUsages = events.map { e ->
                            PhoneEventWithUsages(
                                event = e,
                                usages = usagesByEventId[e.id] ?: emptyList()
                            )
                        }

                        val stretchMission = dao.getStretchMission(session.id)
                        val photoState = when {
                            session.photoUri == "SKIPPED" -> "SKIPPED"
                            !session.photoUri.isNullOrEmpty() -> "TAKEN"
                            else -> "NONE"
                        }

                        remote.uploadSession(
                            uid = uid,
                            session = session,
                            events = eventsWithUsages,
                            deviceStates = deviceStates,
                            stretchMission = stretchMission,
                            photoState = photoState,
                            hasDetails = session.hasDetails
                        )
                    }
                }
            }

            if (decision.updateLocalStartAts.isNotEmpty()) {
                val backupMap = backupEntries.associateBy { it.session.startAt }
                for (startAt in decision.updateLocalStartAts) {
                    val backupSession = backupMap[startAt]?.session ?: continue
                    dao.updateSessionSummaryByStartAt(
                        startAt = startAt,
                        longestFocusMs = backupSession.longestFocusMs,
                        phoneUseMs = backupSession.phoneUseMs,
                        unlockOnlyCount = backupSession.unlockOnlyCount,
                        faceDownMs = backupSession.faceDownMs,
                        focusMs = backupSession.focusMs,
                        checkCount = backupSession.checkCount,
                        earphoneMs = backupSession.earphoneMs
                    )
                }
            }

            if (decision.updateLocalDetailsStartAts.isNotEmpty()) {
                val backupMap = backupEntries.associateBy { it.session.startAt }
                for (startAt in decision.updateLocalDetailsStartAts) {
                    val backupEntry = backupMap[startAt] ?: continue
                    val localSession = dao.getSessionByStartAt(startAt) ?: continue
                    if (database != null) {
                        database.withTransaction {
                            dao.insertSessionDetailsForSessionId(
                                sessionId = localSession.id,
                                events = backupEntry.events,
                                deviceStates = backupEntry.deviceStates,
                                stretchMission = backupEntry.stretchMission,
                                photoState = backupEntry.photoState
                            )
                        }
                    } else {
                        dao.insertSessionDetailsForSessionId(
                            sessionId = localSession.id,
                            events = backupEntry.events,
                            deviceStates = backupEntry.deviceStates,
                            stretchMission = backupEntry.stretchMission,
                            photoState = backupEntry.photoState
                        )
                    }
                }
            }

            android.util.Log.d(
                "SessionSync",
                "local=${localStartAts.size}, backup=${backupStartAts.size}, deleted=${deletedStartAts.size}, download=${decision.downloadStartAts.size}, upload=${decision.uploadStartAts.size}, reupload=${decision.reuploadStartAts.size}, updateLocal=${decision.updateLocalStartAts.size}, updateLocalDetails=${decision.updateLocalDetailsStartAts.size}"
            )
            return true
        } catch (e: Exception) {
            android.util.Log.e("RoomSessionRepository", "syncWithBackup failed", e)
            return false
        } finally {
            syncMutex.unlock()
        }
    }

    override suspend fun saveStretchMission(mission: StretchMissionEntity) {
        dao.insertStretchMission(mission)
        val remote = backupRemote ?: return
        val uid = authRepository?.currentUserId() ?: return
        val session = dao.getSessionById(mission.sessionId) ?: return
        if (!session.isSample) {
            backupScope.launch { uploadWithState(uid, session) }
        }
    }

    override suspend fun getStretchMission(sessionId: Long): StretchMissionEntity? {
        return dao.getStretchMission(sessionId)
    }

    override fun observeBackupState(sessionId: Long): Flow<BackupState> {
        return backupStates.map { it[sessionId] ?: BackupState.NONE }.distinctUntilChanged()
    }

    override suspend fun retryBackup(sessionId: Long) {
        val remote = backupRemote ?: return
        val uid = authRepository?.currentUserId() ?: return
        val session = dao.getSessionById(sessionId) ?: return
        if (session.isSample) return
        if (session.status == SessionStatus.RUNNING.name) return
        backupScope.launch { uploadWithState(uid, session) }
    }
}
