package com.example.focustrace.detection

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EarphoneSuggestionDecisionTest {

    private val now = 1_000_000_000_000L

    @Test
    fun `returns false when feature is disabled`() {
        val result = EarphoneSuggestionDecision.shouldSuggest(
            enabled = false,
            hasRunningSession = false,
            lastShownAt = 0L,
            now = now
        )
        assertFalse(result)
    }

    @Test
    fun `returns false when a session is currently running`() {
        val result = EarphoneSuggestionDecision.shouldSuggest(
            enabled = true,
            hasRunningSession = true,
            lastShownAt = 0L,
            now = now
        )
        assertFalse(result)
    }

    @Test
    fun `returns false when last suggestion was shown within 1 hours`() {
        // 2 hours ago
        val lastShown = now - (30 * 60 * 1000L)
        val result = EarphoneSuggestionDecision.shouldSuggest(
            enabled = true,
            hasRunningSession = false,
            lastShownAt = lastShown,
            now = now
        )
        assertFalse(result)
    }

    @Test
    fun `returns true for first time suggestion when lastShownAt is zero`() {
        val result = EarphoneSuggestionDecision.shouldSuggest(
            enabled = true,
            hasRunningSession = false,
            lastShownAt = 0L,
            now = now
        )
        assertTrue(result)
    }

    @Test
    fun `returns true when last suggestion was shown more than 1 hours ago`() {
        // 3 hours and 1 minute ago
        val lastShown = now - (60 * 60 * 1000L + 60_000L)
        val result = EarphoneSuggestionDecision.shouldSuggest(
            enabled = true,
            hasRunningSession = false,
            lastShownAt = lastShown,
            now = now
        )
        assertTrue(result)
    }

    @Test
    fun `returns true when last suggestion was shown exactly 1 hours ago`() {
        val lastShown = now - (60 * 60 * 1000L)
        val result = EarphoneSuggestionDecision.shouldSuggest(
            enabled = true,
            hasRunningSession = false,
            lastShownAt = lastShown,
            now = now
        )
        assertTrue(result)
    }
}
