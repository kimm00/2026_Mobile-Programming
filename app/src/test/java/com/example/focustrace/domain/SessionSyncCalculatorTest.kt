package com.example.focustrace.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class SessionSyncCalculatorTest {

    @Test
    fun testDecideDownload() {
        val local = setOf(100L, 200L)
        val backup = setOf(100L, 200L, 300L)
        val demo = emptySet<Long>()
        val deleted = emptySet<Long>()

        val decision = SessionSyncCalculator.decide(local, backup, demo, deleted)
        assertEquals(listOf(300L), decision.downloadStartAts)
        assertEquals(emptyList<Long>(), decision.uploadStartAts)
        assertEquals(emptyList<Long>(), decision.deleteLocalStartAts)
    }

    @Test
    fun testDecideUploadAndSkipDemo() {
        val local = setOf(100L, 200L, 400L)
        val backup = setOf(100L)
        val demo = setOf(400L)
        val deleted = emptySet<Long>()

        val decision = SessionSyncCalculator.decide(local, backup, demo, deleted)
        assertEquals(emptyList<Long>(), decision.downloadStartAts)
        assertEquals(listOf(200L), decision.uploadStartAts)
        assertEquals(emptyList<Long>(), decision.deleteLocalStartAts)
    }

    @Test
    fun testSkipZeroAndDuplicates() {
        val local = setOf(0L, 100L, 200L)
        val backup = setOf(0L, 100L, 300L, 300L)
        val demo = emptySet<Long>()
        val deleted = emptySet<Long>()

        val decision = SessionSyncCalculator.decide(local, backup, demo, deleted)
        assertEquals(listOf(300L), decision.downloadStartAts)
        assertEquals(listOf(200L), decision.uploadStartAts)
        assertEquals(emptyList<Long>(), decision.deleteLocalStartAts)
    }

    @Test
    fun testDeletedStartAtsPropagation() {
        val local = setOf(100L, 200L, 500L)
        val backup = setOf(100L, 500L, 600L)
        val demo = emptySet<Long>()
        val deleted = setOf(500L, 600L)

        val decision = SessionSyncCalculator.decide(local, backup, demo, deleted)
        assertEquals(emptyList<Long>(), decision.downloadStartAts)
        assertEquals(listOf(200L), decision.uploadStartAts)
        assertEquals(listOf(500L), decision.deleteLocalStartAts)
    }
}
