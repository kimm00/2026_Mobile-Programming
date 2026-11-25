package com.example.focustrace.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StoneGrowthTest {

    @Test
    fun testLevelFor_Boundaries() {
        // Level 0: < 1h (3,600,000 ms)
        assertEquals(0, StoneGrowth.levelFor(0L))
        assertEquals(0, StoneGrowth.levelFor(StoneGrowth.MS_PER_HOUR - 1))

        // Level 1: 1h to < 5h
        assertEquals(1, StoneGrowth.levelFor(StoneGrowth.MS_PER_HOUR))
        assertEquals(1, StoneGrowth.levelFor(5 * StoneGrowth.MS_PER_HOUR - 1))

        // Level 2: 5h to < 15h
        assertEquals(2, StoneGrowth.levelFor(5 * StoneGrowth.MS_PER_HOUR))
        assertEquals(2, StoneGrowth.levelFor(15 * StoneGrowth.MS_PER_HOUR - 1))

        // Level 3: >= 15h
        assertEquals(3, StoneGrowth.levelFor(15 * StoneGrowth.MS_PER_HOUR))
        assertEquals(3, StoneGrowth.levelFor(100 * StoneGrowth.MS_PER_HOUR))
    }

    @Test
    fun testNextLevelAtMs() {
        assertEquals(StoneGrowth.MS_PER_HOUR, StoneGrowth.nextLevelAtMs(0))
        assertEquals(5 * StoneGrowth.MS_PER_HOUR, StoneGrowth.nextLevelAtMs(1))
        assertEquals(15 * StoneGrowth.MS_PER_HOUR, StoneGrowth.nextLevelAtMs(2))
        assertNull(StoneGrowth.nextLevelAtMs(3))
        assertNull(StoneGrowth.nextLevelAtMs(99))
    }
}
