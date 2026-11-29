package com.example.focustrace.data.repo

import com.example.focustrace.data.db.dao.SessionDetail
import com.example.focustrace.data.db.entity.AllowedAppEntity
import com.example.focustrace.data.db.entity.SessionEntity
import com.example.focustrace.data.db.entity.StretchMissionEntity
import kotlinx.coroutines.flow.Flow

enum class SessionStatus {
    RUNNING,
    COMPLETED,
    EARLY_STOP,
    UNFINISHED,
}

enum class StopReason {
    DISTRACTED,
    TIRED,
    INTERRUPTED,
    TASK_COMPLETED,
    OTHER,
}

enum class BackupState {
    NONE,
    UPLOADING,
    SUCCESS,
    FAILED,
}

interface SessionRepository {

    /** Called by PrepareActivity to insert a new session and start tracking. */
    suspend fun startSession(
        subject: String,
        plan: String?,
        goalMinutes: Int,
        suggestedMinutes: Int? = null,
        acceptedAiSuggestion: Boolean = false,
    ): Long

    /** Called by SessionActivity, EarlyStopActivity, or FocusService to mark a session ended. */
    suspend fun endSession(
        sessionId: Long,
        status: SessionStatus,
        stopReason: StopReason? = null,
        stopMemo: String? = null,
        endAt: Long? = null,
    )

    /** MainActivity calls it. */
    fun observeTotalFocusMs(): Flow<Long>

    /** Called by SessionActivity and App Widget to observe the currently active RUNNING session. */
    fun observeRunningSession(): Flow<SessionEntity?>

    /** SessionActivity calls it. */
    fun observeEarphoneConnected(sessionId: Long): Flow<Boolean>

    /** Called by FinishActivity and ReportActivity to observe a session with its detailed phone events and app usages. */
    fun observeSession(sessionId: Long): Flow<SessionDetail?>

    /** Called on app launch to close any leftover RUNNING sessions as UNFINISHED. */
    suspend fun recoverUnfinishedSessions()

    /** Called by AllowList screen and PrepareActivity to observe the user-allowed study apps list. */
    fun observeAllowedApps(): Flow<List<AllowedAppEntity>>

    /** Called by PrepareActivity to observe past distinct session subjects. */
    fun observeSubjects(): Flow<List<String>>

    /** Called by AllowList screen to add or remove an app from the allowed study apps list. */
    suspend fun setAllowed(packageName: String, appLabel: String, allowed: Boolean)

    /** Called by JournalActivity and AI Insights to query session history without accessing DAO directly. */
    suspend fun getSessionsByPeriod(
        startTime: Long = 0L,
        endTime: Long = Long.MAX_VALUE,
    ): List<SessionEntity>

    /** Called by FinishActivity or PhotoReviewActivity to save the completion photo URI. */
    suspend fun savePhoto(sessionId: Long, photoUri: String?)

    /** Called by FinishActivity or JournalActivity to update reflection notes for a session. */
    suspend fun updateSessionReflection(sessionId: Long, reflection: String?)

    /** Called by FinishActivity to link a session to a personal board journal post. */
    suspend fun saveJournalPostId(sessionId: Long, postId: String?)

    /** Called by ReportActivity to delete a focus session record and associated events. */
    suspend fun deleteSession(sessionId: Long): Boolean

    /** Called by FinishActivity to save stretch mission result. */
    suspend fun saveStretchMission(mission: StretchMissionEntity)

    /** Called by FinishActivity or Report to retrieve stretch mission result. */
    suspend fun getStretchMission(sessionId: Long): StretchMissionEntity?

    /** Called by FinishActivity to observe the session backup state. */
    fun observeBackupState(sessionId: Long): Flow<BackupState>

    /** Called by FinishActivity to retry uploading a failed backup. */
    suspend fun retryBackup(sessionId: Long)

    /** Synchronizes local sessions with Firestore backup, returning true if successful. */
    suspend fun syncWithBackup(): Boolean

    /** Synchronizes local sessions with Firestore backup asynchronously. */
    fun launchSync()

    /** Clears all local account data (sessions, ai_insights, demo data prefs, stone level, last sync time). */
    suspend fun clearLocalAccountData()

    /** Gets the last sync timestamp. */
    suspend fun getLastSyncTime(): Long

    /** Updates the last sync timestamp. */
    suspend fun updateLastSyncTime(timestamp: Long)
}
