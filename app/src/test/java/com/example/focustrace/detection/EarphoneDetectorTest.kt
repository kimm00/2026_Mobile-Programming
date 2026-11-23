package com.example.focustrace.detection

import android.media.AudioDeviceInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class EarphoneDetectorTest {

    private lateinit var detector: EarphoneDetector

    @Before
    fun setUp() {
        detector = EarphoneDetector()
    }

    @Test
    fun `no devices connected returns false and NO_CHANGE`() {
        val types = emptyList<Int>()
        assertFalse(EarphoneDetector.isEarphoneConnected(types))
        assertEquals(EarphoneStateChange.NO_CHANGE, detector.updateDevices(types))
        assertFalse(detector.isEarphoneConnected)
    }

    @Test
    fun `builtin speaker only is not an earphone`() {
        val types = listOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
        assertFalse(EarphoneDetector.isEarphoneConnected(types))
        assertEquals(EarphoneStateChange.NO_CHANGE, detector.updateDevices(types))
        assertFalse(detector.isEarphoneConnected)
    }

    @Test
    fun `bluetooth A2DP connects earphone`() {
        val types = listOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
        assertTrue(EarphoneDetector.isEarphoneConnected(types))
        assertEquals(EarphoneStateChange.CONNECTED, detector.updateDevices(types))
        assertTrue(detector.isEarphoneConnected)
    }

    @Test
    fun `BLE headset connects earphone`() {
        val types = listOf(AudioDeviceInfo.TYPE_BLE_HEADSET)
        assertTrue(EarphoneDetector.isEarphoneConnected(types))
        assertEquals(EarphoneStateChange.CONNECTED, detector.updateDevices(types))
        assertTrue(detector.isEarphoneConnected)
    }

    @Test
    fun `wired headset connects earphone`() {
        val types = listOf(AudioDeviceInfo.TYPE_WIRED_HEADSET)
        assertTrue(EarphoneDetector.isEarphoneConnected(types))
        assertEquals(EarphoneStateChange.CONNECTED, detector.updateDevices(types))
        assertTrue(detector.isEarphoneConnected)
    }

    @Test
    fun `wired headphones connect earphone`() {
        val types = listOf(AudioDeviceInfo.TYPE_WIRED_HEADPHONES)
        assertTrue(EarphoneDetector.isEarphoneConnected(types))
        assertEquals(EarphoneStateChange.CONNECTED, detector.updateDevices(types))
        assertTrue(detector.isEarphoneConnected)
    }

    @Test
    fun `USB headset connects earphone`() {
        val types = listOf(AudioDeviceInfo.TYPE_USB_HEADSET)
        assertTrue(EarphoneDetector.isEarphoneConnected(types))
        assertEquals(EarphoneStateChange.CONNECTED, detector.updateDevices(types))
        assertTrue(detector.isEarphoneConnected)
    }

    @Test
    fun `multiple earphone profiles emit only one CONNECTED event`() {
        // Step 1: Connect A2DP profile
        val step1 = listOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
        assertEquals(EarphoneStateChange.CONNECTED, detector.updateDevices(step1))
        assertTrue(detector.isEarphoneConnected)

        // Step 2: Second profile (BLE_HEADSET) also connects while A2DP remains
        val step2 = listOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET)
        assertEquals(EarphoneStateChange.NO_CHANGE, detector.updateDevices(step2))
        assertTrue(detector.isEarphoneConnected)

        // Step 3: A2DP profile disconnects, but BLE_HEADSET is still active
        val step3 = listOf(AudioDeviceInfo.TYPE_BLE_HEADSET)
        assertEquals(EarphoneStateChange.NO_CHANGE, detector.updateDevices(step3))
        assertTrue(detector.isEarphoneConnected)

        // Step 4: All earphone profiles disconnect
        val step4 = listOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
        assertEquals(EarphoneStateChange.DISCONNECTED, detector.updateDevices(step4))
        assertFalse(detector.isEarphoneConnected)
    }

    @Test
    fun `reset clears connected state`() {
        detector.updateDevices(listOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP))
        assertTrue(detector.isEarphoneConnected)

        detector.reset()
        assertFalse(detector.isEarphoneConnected)
    }
}
