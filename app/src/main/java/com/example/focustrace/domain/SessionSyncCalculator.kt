package com.example.focustrace.domain

data class LocalSessionSummary(
    val startAt: Long,
    val longestFocusMs: Long,
    val phoneUseMs: Long,
    val unlockOnlyCount: Int,
    val faceDownMs: Long,
    val focusMs: Long,
    val checkCount: Int,
    val earphoneMs: Long
) {
    val hasFullSummary: Boolean
        get() = longestFocusMs > 0L || phoneUseMs > 0L || unlockOnlyCount > 0 || faceDownMs > 0L || focusMs > 0L || checkCount > 0 || earphoneMs > 0L
    val hasAllZeros: Boolean
        get() = longestFocusMs == 0L && phoneUseMs == 0L && unlockOnlyCount == 0 && faceDownMs == 0L && focusMs == 0L && checkCount == 0 && earphoneMs == 0L
}

data class BackupSessionSummary(
    val startAt: Long,
    val hasFullSummary: Boolean,
    val longestFocusMs: Long,
    val phoneUseMs: Long,
    val unlockOnlyCount: Int,
    val faceDownMs: Long,
    val focusMs: Long,
    val checkCount: Int,
    val earphoneMs: Long
) {
    val hasAllZeros: Boolean
        get() = longestFocusMs == 0L && phoneUseMs == 0L && unlockOnlyCount == 0 && faceDownMs == 0L && focusMs == 0L && checkCount == 0 && earphoneMs == 0L
}

data class SessionSyncDecision(
    val downloadStartAts: List<Long>,
    val uploadStartAts: List<Long>,
    val deleteLocalStartAts: List<Long>,
    val reuploadStartAts: List<Long>,
    val updateLocalStartAts: List<Long>
)

object SessionSyncCalculator {
    fun decide(
        localSessions: List<LocalSessionSummary>,
        backupSessions: List<BackupSessionSummary>,
        demoStartAts: Set<Long>,
        deletedStartAts: Set<Long>
    ): SessionSyncDecision {
        val localMap = localSessions.associateBy { it.startAt }
        val backupMap = backupSessions.associateBy { it.startAt }

        val localStartAts = localMap.keys
        val backupStartAts = backupMap.keys

        val deleteLocal = localStartAts.filter { it in deletedStartAts }.sorted()
        val effectiveLocalAts = localStartAts - deletedStartAts

        val validBackupAts = backupStartAts.filter { it != 0L }.toSet() - deletedStartAts

        val toDownload = validBackupAts.filter { it !in effectiveLocalAts }.sorted()
        val toUpload = effectiveLocalAts.filter { it != 0L && it !in validBackupAts && it !in demoStartAts }.sorted()

        val toReupload = effectiveLocalAts.filter { startAt ->
            val local = localMap[startAt]
            val backup = backupMap[startAt]
            local != null && backup != null && !backup.hasFullSummary && local.hasFullSummary && startAt !in demoStartAts
        }.sorted()

        val toUpdateLocal = effectiveLocalAts.filter { startAt ->
            val local = localMap[startAt]
            val backup = backupMap[startAt]
            local != null && backup != null && local.hasAllZeros && !backup.hasAllZeros
        }.sorted()

        return SessionSyncDecision(toDownload, toUpload, deleteLocal, toReupload, toUpdateLocal)
    }
}
