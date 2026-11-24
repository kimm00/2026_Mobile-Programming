package com.example.focustrace.detection

/**
 * Pure Kotlin decision logic for suggesting a focus session when earphones are connected (F-19).
 */
object EarphoneSuggestionDecision {
    const val COOLDOWN_MS: Long = 60 * 60 * 1000L // 1 hour in milliseconds

    /**
     * Determines whether a session start suggestion notification should be shown.
     *
     * @param enabled Whether earphone suggestion setting is enabled by the user.
     * @param hasRunningSession Whether a focus session is currently RUNNING.
     * @param lastShownAt Timestamp (epoch ms) when the last suggestion notification was shown (0 if never shown).
     * @param now Current timestamp (epoch ms).
     */
    fun shouldSuggest(
        enabled: Boolean,
        hasRunningSession: Boolean,
        lastShownAt: Long,
        now: Long,
    ): Boolean {
        if (!enabled) return false
        if (hasRunningSession) return false
        if (lastShownAt > 0L && (now - lastShownAt) < COOLDOWN_MS) return false
        return true
    }
}
