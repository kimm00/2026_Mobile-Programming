package com.example.focustrace.detection

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FaceDownDetectorTest {

    private val detector = FaceDownDetector()

    @Test
    fun testIsFaceDown() {
        assertTrue(detector.isFaceDown(-9.8f))
        assertTrue(detector.isFaceDown(-8.6f))
        assertFalse(detector.isFaceDown(-8.5f))
        assertFalse(detector.isFaceDown(-5.0f))
        assertFalse(detector.isFaceDown(0.0f))
        assertFalse(detector.isFaceDown(9.8f))
    }

    @Test
    fun testCheckConsecutiveSamples() {
        val samplesFaceDown = listOf(0.0f, -5.0f, -8.6f, -9.0f, -9.8f, -9.8f, -9.8f, -9.8f, -9.8f)
        assertTrue(detector.checkConsecutiveSamples(samplesFaceDown, 5))

        val samplesNotEnough = listOf(-9.8f, -9.8f, -9.8f)
        assertFalse(detector.checkConsecutiveSamples(samplesNotEnough, 5))

        val samplesOneInterrupted = listOf(-9.8f, -9.8f, 0.0f, -9.8f, -9.8f, 0.0f, -9.8f, -9.8f)
        assertFalse(detector.checkConsecutiveSamples(samplesOneInterrupted, 5))
    }
}
