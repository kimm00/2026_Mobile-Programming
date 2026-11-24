package com.example.focustrace.detection

/**
 * Pure Kotlin decision logic for detecting when the phone lies face down (F-18).
 */
class FaceDownDetector(
    private val threshold: Float = -8.5f
) {
    fun isFaceDown(z: Float): Boolean {
        return z < threshold
    }

    fun checkConsecutiveSamples(samples: List<Float>, requiredConsecutive: Int = 5): Boolean {
        if (samples.size < requiredConsecutive) return false
        return samples.windowed(requiredConsecutive).any { window ->
            window.all { isFaceDown(it) }
        }
    }
}
