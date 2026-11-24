package com.example.focustrace.detection

import android.Manifest
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.example.focustrace.data.repo.sessionRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch

class EarphoneSuggestionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED) return

        val state = intent.getIntExtra(
            BluetoothProfile.EXTRA_STATE,
            BluetoothProfile.STATE_DISCONNECTED
        )
        if (state != BluetoothProfile.STATE_CONNECTED) return

        if (!EarphoneSuggestionPrefs.isEnabled(context)) return

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val hasBtPermission = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED
            if (!hasBtPermission) return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val hasNotifPermission = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!hasNotifPermission) return
        }

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val runningSession = context.sessionRepository.observeRunningSession().firstOrNull()
                val hasRunningSession = runningSession != null
                val enabled = EarphoneSuggestionPrefs.isEnabled(context)
                val lastShownAt = EarphoneSuggestionPrefs.getLastShownAt(context)
                val now = System.currentTimeMillis()

                if (EarphoneSuggestionDecision.shouldSuggest(enabled, hasRunningSession, lastShownAt, now)) {
                    val posted = EarphoneSuggestionNotificationHelper.showSuggestionNotification(context)
                    if (posted) {
                        EarphoneSuggestionPrefs.setLastShownAt(context, now)
                    }
                }
            } catch (e: Exception) {
                // Ignore or log error
            } finally {
                pendingResult.finish()
            }
        }
    }
}
