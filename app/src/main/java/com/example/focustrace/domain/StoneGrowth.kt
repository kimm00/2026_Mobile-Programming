package com.example.focustrace.domain

object StoneGrowth {
    const val MS_PER_HOUR = 3_600_000L
    const val LEVEL_0_MAX = 1 * MS_PER_HOUR
    const val LEVEL_1_MAX = 5 * MS_PER_HOUR
    const val LEVEL_2_MAX = 15 * MS_PER_HOUR

    fun levelFor(totalFocusMs: Long): Int {
        return when {
            totalFocusMs >= LEVEL_2_MAX -> 3
            totalFocusMs >= LEVEL_1_MAX -> 2
            totalFocusMs >= LEVEL_0_MAX -> 1
            else -> 0
        }
    }

    fun nextLevelAtMs(level: Int): Long? {
        return when (level) {
            0 -> LEVEL_0_MAX
            1 -> LEVEL_1_MAX
            2 -> LEVEL_2_MAX
            else -> null
        }
    }
}
