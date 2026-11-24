package com.example.focustrace.detection

import android.content.Context

object EarphoneSuggestionPrefs {
    private const val PREFS_NAME = "earphone_suggestion_prefs"
    private const val KEY_ENABLED = "earphone_suggestion_enabled"
    private const val KEY_LAST_SHOWN_AT = "last_shown_at"

    fun isEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_ENABLED, false)
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    fun getLastShownAt(context: Context): Long {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getLong(KEY_LAST_SHOWN_AT, 0L)
    }

    fun setLastShownAt(context: Context, timestamp: Long) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putLong(KEY_LAST_SHOWN_AT, timestamp).apply()
    }
}
