package com.example.focustrace.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class SessionSyncCalculatorTest {

    private fun mockLocal(startAt: Long, longest: Long = 100L, phoneUse: Long = 0L, unlockOnly: Int = 0, faceDown: Long = 0L, focus: Long = 1000L, check: Int = 1, earphone: Long = 0L) =
        LocalSessionSummary(startAt, longest, phoneUse, unlockOnly, faceDown, focus, check, earphone)

    private fun mockBackup(startAt: Long, hasFull: Boolean, longest: Long = 100L, phoneUse: Long = 0L, unlockOnly: Int = 0, faceDown: Long = 0L, focus: Long = 1000L, check: Int = 1, earphone: Long = 0L) =
        BackupSessionSummary(startAt, hasFull, longest, phoneUse, unlockOnly, faceDown, focus, check, earphone)

    @Test
    fun testDecideDownload() {
        val local = listOf(mockLocal(100L), mockLocal(200L))
        val backup = listOf(mockBackup(100L, true), mockBackup(200L, true), mockBackup(300L, true))
        val demo = emptySet<Long>()
        val deleted = emptySet<Long>()

        val decision = SessionSyncCalculator.decide(local, backup, demo, deleted)
        assertEquals(listOf(300L), decision.downloadStartAts)
        assertEquals(emptyList<Long>(), decision.uploadStartAts)
        assertEquals(emptyList<Long>(), decision.reuploadStartAts)
        assertEquals(emptyList<Long>(), decision.updateLocalStartAts)
    }

    @Test
    fun testDecideUploadAndSkipDemo() {
        val local = listOf(mockLocal(100L), mockLocal(200L), mockLocal(400L))
        val backup = listOf(mockBackup(100L, true))
        val demo = setOf(400L)
        val deleted = emptySet<Long>()

        val decision = SessionSyncCalculator.decide(local, backup, demo, deleted)
        assertEquals(emptyList<Long>(), decision.downloadStartAts)
        assertEquals(listOf(200L), decision.uploadStartAts)
    }

    @Test
    fun testDeletedStartAtsPropagation() {
        val local = listOf(mockLocal(100L), mockLocal(200L), mockLocal(500L))
        val backup = listOf(mockBackup(100L, true), mockBackup(500L, true), mockBackup(600L, true))
        val demo = emptySet<Long>()
        val deleted = setOf(500L, 600L)

        val decision = SessionSyncCalculator.decide(local, backup, demo, deleted)
        assertEquals(emptyList<Long>(), decision.downloadStartAts)
        assertEquals(listOf(200L), decision.uploadStartAts)
        assertEquals(listOf(500L), decision.deleteLocalStartAts)
    }

    @Test
    fun testBackfillReupload() {
        val local = listOf(mockLocal(100L, longest = 500L)) // local has full summary
        val backup = listOf(mockBackup(100L, hasFull = false, longest = 0L)) // backup lacks full summary
        val demo = emptySet<Long>()
        val deleted = emptySet<Long>()

        val decision = SessionSyncCalculator.decide(local, backup, demo, deleted)
        assertEquals(listOf(100L), decision.reuploadStartAts)
        assertEquals(emptyList<Long>(), decision.updateLocalStartAts)
    }

    @Test
    fun testBackfillUpdateLocal() {
        val local = listOf(mockLocal(100L, longest = 0L, focus = 0L, check = 0)) // local has all zeros
        val backup = listOf(mockBackup(100L, hasFull = true, longest = 500L, focus = 1000L, check = 2)) // backup has non-zero
        val demo = emptySet<Long>()
        val deleted = emptySet<Long>()

        val decision = SessionSyncCalculator.decide(local, backup, demo, deleted)
        assertEquals(listOf(100L), decision.updateLocalStartAts)
        assertEquals(emptyList<Long>(), decision.reuploadStartAts)
    }
}
