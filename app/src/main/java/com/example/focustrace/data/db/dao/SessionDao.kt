package com.example.focustrace.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.example.focustrace.data.db.entity.AllowedAppEntity
import com.example.focustrace.data.db.entity.AppUsageEntity
import com.example.focustrace.data.db.entity.DeviceStateEntity
import com.example.focustrace.data.db.entity.PhoneEventEntity
import com.example.focustrace.data.db.entity.RefocusAlertEntity
import com.example.focustrace.data.db.entity.SessionEntity
import com.example.focustrace.data.db.entity.StretchMissionEntity
import kotlinx.coroutines.flow.Flow

@Dao
abstract class SessionDao {

    @Insert
    abstract suspend fun insertSession(session: SessionEntity): Long

    @Query("UPDATE sessions SET endAt = :endAt, status = :status, stopReason = :stopReason, stopMemo = :stopMemo WHERE id = :sessionId AND status = 'RUNNING'")
    abstract suspend fun updateSessionEnd(
        sessionId: Long,
        endAt: Long,
        status: String,
        stopReason: String?,
        stopMemo: String?,
    ) : Int

    @Query("UPDATE sessions SET reflection = :reflection WHERE id = :sessionId")
    abstract suspend fun updateSessionReflection(sessionId: Long, reflection: String?)

    @Query("UPDATE sessions SET photoUri = :photoUri WHERE id = :sessionId")
    abstract suspend fun updateSessionPhoto(sessionId: Long, photoUri: String?)

    @Query("UPDATE sessions SET journalPostId = :postId WHERE id = :sessionId")
    abstract suspend fun updateJournalPostId(sessionId: Long, postId: String?)

    @Query("UPDATE sessions SET focusMs = :focusMs, phoneUseMs = :phoneUseMs, checkCount = :checkCount, unlockOnlyCount = :unlockOnlyCount, longestFocusMs = :longestFocusMs, earphoneMs = :earphoneMs, faceDownMs = :faceDownMs WHERE id = :sessionId")
    abstract suspend fun updateSessionSummary(
        sessionId: Long,
        focusMs: Long,
        phoneUseMs: Long,
        checkCount: Int,
        unlockOnlyCount: Int,
        longestFocusMs: Long,
        earphoneMs: Long,
        faceDownMs: Long,
    )

    @Transaction
    open suspend fun finishSession(
        sessionId: Long,
        endAt: Long,
        status: String,
        stopReason: String?,
        stopMemo: String?,
        focusMs: Long,
        phoneUseMs: Long,
        checkCount: Int,
        unlockOnlyCount: Int,
        longestFocusMs: Long,
        earphoneMs: Long,
        faceDownMs: Long,
    ) { val changed = updateSessionEnd(
        sessionId = sessionId,
        endAt = endAt,
        status = status,
        stopReason = stopReason,
        stopMemo = stopMemo,
    )
    if (changed == 1) {
        updateSessionSummary(
            sessionId = sessionId,
            focusMs = focusMs,
            phoneUseMs = phoneUseMs,
            checkCount = checkCount,
            unlockOnlyCount = unlockOnlyCount,
            longestFocusMs = longestFocusMs,
            earphoneMs = earphoneMs,
            faceDownMs = faceDownMs,
        )
    }
    }

    @Insert
    abstract suspend fun insertPhoneEvent(event: PhoneEventEntity): Long

    @Insert
    abstract suspend fun insertAppUsages(usages: List<AppUsageEntity>)

    @Transaction
    open suspend fun insertEpisode(event: PhoneEventEntity, usages: List<AppUsageEntity>) {
        val eventId = insertPhoneEvent(event)
        val usagesWithEventId = usages.map { it.copy(eventId = eventId) }
        insertAppUsages(usagesWithEventId)
    }

    @Query("SELECT * FROM phone_events WHERE sessionId = :sessionId ORDER BY startAt ASC")
    abstract suspend fun getEvents(sessionId: Long): List<PhoneEventEntity>

    @Query("SELECT * FROM app_usages WHERE sessionId = :sessionId ORDER BY startAt ASC")
    abstract suspend fun getUsages(sessionId: Long): List<AppUsageEntity>

    @Query("SELECT * FROM sessions WHERE status = 'RUNNING' ORDER BY startAt DESC LIMIT 1")
    abstract fun observeRunningSession(): Flow<SessionEntity?>

    @Query("SELECT * FROM sessions WHERE status = 'RUNNING' ORDER BY startAt DESC LIMIT 1")
    abstract suspend fun getRunningSession(): SessionEntity?

    @Transaction
    @Query("SELECT * FROM sessions WHERE id = :sessionId")
    abstract fun observeSessionDetail(sessionId: Long): Flow<SessionDetail?>

    @Query("UPDATE sessions SET status = 'UNFINISHED', endAt = :endAt WHERE status = 'RUNNING'")
    abstract suspend fun markRunningAsUnfinished(endAt: Long)

    @Query("SELECT * FROM allowed_apps ORDER BY appLabel ASC")
    abstract fun observeAllowedApps(): Flow<List<AllowedAppEntity>>

    @Query("SELECT subject FROM sessions WHERE TRIM(subject) != '' GROUP BY subject ORDER BY MAX(startAt) DESC")
    abstract fun observeSubjects(): Flow<List<String>>

    @Query("SELECT packageName FROM allowed_apps")
    abstract suspend fun getAllowedPackages(): List<String>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun insertAllowedApp(app: AllowedAppEntity)

    @Query("DELETE FROM allowed_apps WHERE packageName = :packageName")
    abstract suspend fun deleteAllowedApp(packageName: String)

    @Query("""
    SELECT * FROM sessions
        WHERE startAt >= :startTime
          AND startAt < :endTime
          AND status != 'RUNNING'
          AND isSample = 0
        ORDER BY startAt DESC
    """)
    abstract suspend fun getSessionsByPeriod(
        startTime: Long,
        endTime: Long
    ): List<SessionEntity>

    @Query("""
    SELECT * FROM sessions
        WHERE startAt >= :startTime
          AND startAt < :endTime
          AND status != 'RUNNING'
          AND isSample = 0
        ORDER BY startAt DESC
    """)
    abstract fun observeSessionsByPeriod(
        startTime: Long,
        endTime: Long
    ): Flow<List<SessionEntity>>

    @Query("""
    SELECT * FROM phone_events
        WHERE sessionId IN (:sessionIds)
        ORDER BY startAt ASC
    """)
    abstract suspend fun getEventsBySessionIds(
        sessionIds: List<Long>
    ): List<PhoneEventEntity>

    @Query("""
    SELECT * FROM phone_events
        WHERE sessionId IN (
            SELECT id FROM sessions
            WHERE startAt >= :startTime AND startAt < :endTime AND status != 'RUNNING' AND isSample = 0
        )
        ORDER BY startAt ASC
    """)
    abstract fun observeEventsByPeriod(
        startTime: Long,
        endTime: Long
    ): Flow<List<PhoneEventEntity>>

    @Query("""
    SELECT * FROM app_usages
        WHERE sessionId IN (:sessionIds)
        ORDER BY startAt ASC
    """)
    abstract suspend fun getUsagesBySessionIds(
        sessionIds: List<Long>
    ): List<AppUsageEntity>

    @Query("""
    SELECT * FROM app_usages
        WHERE sessionId IN (
            SELECT id FROM sessions
            WHERE startAt >= :startTime AND startAt < :endTime AND status != 'RUNNING' AND isSample = 0
        )
        ORDER BY startAt ASC
    """)
    abstract fun observeUsagesByPeriod(
        startTime: Long,
        endTime: Long
    ): Flow<List<AppUsageEntity>>

    @Query("SELECT * FROM sessions WHERE id = :sessionId LIMIT 1")
    abstract suspend fun getSessionById(sessionId: Long): SessionEntity?

    @Query("SELECT * FROM sessions WHERE startAt = :startAt LIMIT 1")
    abstract suspend fun getSessionByStartAt(startAt: Long): SessionEntity?

    @Query("SELECT startAt FROM sessions WHERE status != 'RUNNING'")
    abstract suspend fun getFinishedSessionStartAts(): List<Long>

    @Query("SELECT startAt FROM sessions WHERE id IN (:ids)")
    abstract suspend fun getStartAtsForIds(ids: List<Long>): List<Long>

    @Query("DELETE FROM sessions WHERE id = :sessionId")
    abstract suspend fun deleteSession(sessionId: Long): Int

    @Query("DELETE FROM sessions WHERE startAt IN (:startAts)")
    abstract suspend fun deleteSessionsByStartAts(startAts: List<Long>)

    @Query("UPDATE sessions SET longestFocusMs = :longestFocusMs, phoneUseMs = :phoneUseMs, unlockOnlyCount = :unlockOnlyCount, faceDownMs = :faceDownMs, focusMs = :focusMs, checkCount = :checkCount, earphoneMs = :earphoneMs WHERE startAt = :startAt")
    abstract suspend fun updateSessionSummaryByStartAt(
        startAt: Long,
        longestFocusMs: Long,
        phoneUseMs: Long,
        unlockOnlyCount: Int,
        faceDownMs: Long,
        focusMs: Long,
        checkCount: Int,
        earphoneMs: Long,
    )

    @Insert
    abstract suspend fun insertDeviceState(state: DeviceStateEntity): Long

    @Query("UPDATE device_states SET endAt = :endAt WHERE sessionId = :sessionId AND type = :type AND endAt IS NULL")
    abstract suspend fun closeDeviceState(sessionId: Long, type: String, endAt: Long)

    @Query("UPDATE device_states SET endAt = :endAt WHERE sessionId = :sessionId AND endAt IS NULL")
    abstract suspend fun closeOpenDeviceStates(sessionId: Long, endAt: Long)

    @Query("SELECT * FROM device_states WHERE sessionId = :sessionId ORDER BY startAt ASC")
    abstract suspend fun getDeviceStates(sessionId: Long): List<DeviceStateEntity>

    @Query("SELECT COUNT(*) > 0 FROM device_states WHERE sessionId = :sessionId AND type = :type AND endAt IS NULL")
    abstract fun observeOpenDeviceState(sessionId: Long, type: String): Flow<Boolean>

    @Query("SELECT COUNT(*) FROM sessions")
    abstract suspend fun countSessions(): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun insertSessions(sessions: List<SessionEntity>)

    @Insert
    abstract suspend fun insertRefocusAlert(alert: RefocusAlertEntity): Long

    @Query("UPDATE refocus_alerts SET leftAt = :leftAt WHERE id = :alertId AND leftAt IS NULL")
    abstract suspend fun updateRefocusAlertLeftAt(alertId: Long, leftAt: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun insertStretchMission(mission: StretchMissionEntity): Long

    @Query("SELECT COALESCE(SUM(focusMs), 0) FROM sessions WHERE isSample = 0 AND status != 'RUNNING'")
    abstract fun observeTotalFocusMs(): Flow<Long>

    @Query("SELECT * FROM stretch_missions WHERE sessionId = :sessionId LIMIT 1")
    abstract suspend fun getStretchMission(sessionId: Long): StretchMissionEntity?
}
