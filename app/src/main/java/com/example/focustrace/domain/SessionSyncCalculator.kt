package com.example.focustrace.domain

data class SessionSyncDecision(
    val downloadStartAts: List<Long>,
    val uploadStartAts: List<Long>,
    val deleteLocalStartAts: List<Long>
)

object SessionSyncCalculator {
    fun decide(
        localStartAts: Set<Long>,
        backupStartAts: Set<Long>,
        demoStartAts: Set<Long>,
        deletedStartAts: Set<Long>
    ): SessionSyncDecision {
        val deleteLocal = localStartAts.filter { it in deletedStartAts }.sorted()
        val effectiveLocalAts = localStartAts - deletedStartAts

        val validBackupAts = backupStartAts.filter { it != 0L }.toSet() - deletedStartAts
        val toDownload = validBackupAts.filter { it !in effectiveLocalAts }.sorted()
        val toUpload = effectiveLocalAts.filter { it != 0L && it !in validBackupAts && it !in demoStartAts }.sorted()

        return SessionSyncDecision(toDownload, toUpload, deleteLocal)
    }
}
