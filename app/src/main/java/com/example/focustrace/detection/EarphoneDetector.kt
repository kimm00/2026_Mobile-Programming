package com.example.focustrace.detection

import android.media.AudioDeviceInfo

/**
 * Pure Kotlin decision logic and state tracking for earphone connections (F-17).
 */
class EarphoneDetector {
    private var isConnected: Boolean = false

    val isEarphoneConnected: Boolean
        get() = isConnected

    companion object {
        val EARPHONE_TYPES: Set<Int> = setOf(
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_USB_HEADSET,
        )

        fun isEarphoneConnected(deviceTypes: Collection<Int>): Boolean {
            return deviceTypes.any { it in EARPHONE_TYPES }
        }
    }

    /**
     * Processes current connected device types snapshot.
     * Returns EarphoneStateChange.CONNECTED if earphone state changed from false -> true,
     * EarphoneStateChange.DISCONNECTED if earphone state changed from true -> false,
     * or EarphoneStateChange.NO_CHANGE if earphone presence state remains unchanged.
     */
    fun updateDevices(deviceTypes: Collection<Int>): EarphoneStateChange {
        val newConnected = isEarphoneConnected(deviceTypes)
        val oldConnected = isConnected
        if (newConnected == oldConnected) {
            return EarphoneStateChange.NO_CHANGE
        }
        isConnected = newConnected
        return if (newConnected) EarphoneStateChange.CONNECTED else EarphoneStateChange.DISCONNECTED
    }

    fun reset() {
        isConnected = false
    }
}

enum class EarphoneStateChange {
    NO_CHANGE,
    CONNECTED,
    DISCONNECTED
}
