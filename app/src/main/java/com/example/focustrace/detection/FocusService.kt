package com.example.focustrace.detection

import android.Manifest
import android.app.AlarmManager
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.PowerManager
import android.os.ResultReceiver
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.focustrace.FocusTraceApp
import com.example.focustrace.R
import com.example.focustrace.data.db.entity.DeviceStateEntity
import com.example.focustrace.data.db.entity.RefocusAlertEntity
import com.example.focustrace.data.repo.SessionStatus
import com.example.focustrace.sessionRepository
import com.example.focustrace.ui.FinishActivity
import com.example.focustrace.ui.SessionActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class FocusService : Service() {

    private val serviceJob = SupervisorJob()
    private val serviceScope =
        CoroutineScope(Dispatchers.IO + serviceJob)

    private val analysisMutex = Mutex()
    private val pendingAnalyses = mutableListOf<Job>()

    private var sessionId = -1L
    private var goalMinutes = 0
    private var currentSubject = ""
    private var goalTimeMs = 0L
    private var lastUnlockTimeMs = 0L
    private var isSessionStartEpisode = true
    private var homePackageName: String? = null
    private var isReceiverRegistered = false
    private var isStopping = false
    private var timerAutoCompleteJob: Job? = null

    private var allowedApps: Set<String> = emptySet()

    private lateinit var episodeAnalyzer: EpisodeAnalyzer
    private lateinit var episodeSink: EpisodeSink

    private var refocusTracker: RefocusTracker? = null
    private var refocusMonitoringJob: Job? = null
    private var activeAlertId: Long? = null
    private var activeAlertPackageName: String? = null
    private var activeAlertFiredAt: Long = 0L
    private var lastRefocusCheckTimeMs: Long = 0L

    private val earphoneDetector = EarphoneDetector()
    private var isAudioCallbackRegistered = false
    private var lastAudioSessionId = -1L

    private val faceDownDetector = FaceDownDetector()
    private var activeSensorEventListener: SensorEventListener? = null
    private var activeSensor: Sensor? = null
    private var lastFaceDownSessionId = -1L

    private val audioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            checkEarphoneState()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            checkEarphoneState()
        }
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (isStopping) return

            val now = System.currentTimeMillis()

            if (goalTimeMs > 0L && now >= goalTimeMs) {
                Log.d(TAG, "Goal time reached on screen event (now=$now, goalTime=$goalTimeMs), triggering auto-complete")
                performAutoComplete(sessionId, goalTimeMs, currentSubject)
                return
            }

            when (intent?.action) {
                Intent.ACTION_SCREEN_ON -> {
                    stopFaceDownSensorSampling()
                    val activeId = sessionId
                    if (activeId > 0L) {
                        Log.d(TAG, "SCREEN_ON: closing FACE_DOWN device state for session $activeId at $now")
                        serviceScope.launch {
                            val dao = (applicationContext as FocusTraceApp).database.sessionDao()
                            dao.closeDeviceState(activeId, "FACE_DOWN", now)
                        }
                    }
                }

                Intent.ACTION_USER_PRESENT -> {
                    stopFaceDownSensorSampling()
                    lastUnlockTimeMs = now
                    startRefocusMonitoring(now)
                    Log.d(TAG, "USER_PRESENT: $now")
                    val activeId = sessionId
                    if (activeId > 0L) {
                        serviceScope.launch {
                            val dao = (applicationContext as FocusTraceApp).database.sessionDao()
                            dao.closeDeviceState(activeId, "FACE_DOWN", now)
                        }
                    }
                }

                Intent.ACTION_SCREEN_OFF -> {
                    stopFaceDownSensorSampling()
                    val activeId = sessionId
                    if (activeId > 0L) {
                        startFaceDownDetection(activeId, now)
                    }

                    stopRefocusMonitoring(now)
                    if (lastUnlockTimeMs == 0L) return

                    val unlockTime = lastUnlockTimeMs
                    val screenOffTime = now
                    val startFlag = isSessionStartEpisode

                    lastUnlockTimeMs = 0L
                    isSessionStartEpisode = false

                    val job = serviceScope.launch {
                        delay(ANALYSIS_DELAY_MS)

                        analysisMutex.withLock {
                            performEpisodeAnalysis(
                                unlockTime,
                                screenOffTime,
                                startFlag
                            )
                        }
                    }

                    synchronized(pendingAnalyses) {
                        pendingAnalyses.add(job)
                    }

                    job.invokeOnCompletion {
                        synchronized(pendingAnalyses) {
                            pendingAnalyses.remove(job)
                        }
                    }
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()

        val homeIntent = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_HOME)

        val resolvedHome = packageManager.resolveActivity(
            homeIntent,
            PackageManager.MATCH_DEFAULT_ONLY
        )

        homePackageName = resolvedHome?.activityInfo?.packageName

        createNotificationChannel()
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int
    ): Int {
        if (intent == null || intent.action == null) {
            startForeground(
                NOTIFICATION_ID,
                buildNotification(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )

            serviceScope.launch {
                val dao = (applicationContext as FocusTraceApp).database.sessionDao()
                val runningSession = dao.getRunningSession()

                if (runningSession != null) {
                    Log.d(
                        TAG,
                        "Null intent restart: resuming running session id=${runningSession.id}, goalMinutes=${runningSession.goalMinutes} (previous sessionId=$sessionId)"
                    )
                    startOrSwitchSession(
                        newSessionId = runningSession.id,
                        newGoalMinutes = runningSession.goalMinutes,
                        isResume = true
                    )
                } else {
                    Log.d(
                        TAG,
                        "Null intent restart: no running session in DB, stopping service (sessionId=$sessionId)"
                    )
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }

            return START_STICKY
        }

        when (intent.action) {
            ACTION_START_SESSION -> {
                val requestedId = intent.getLongExtra(
                    EXTRA_SESSION_ID,
                    -1L
                )

                if (requestedId <= 0L) {
                    Log.e(TAG, "Invalid session ID: $requestedId")
                    startForeground(
                        NOTIFICATION_ID,
                        buildNotification(),
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                    )
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                    return START_STICKY
                }

                val requestedGoalMinutes = intent.getIntExtra(EXTRA_GOAL_MINUTES, 0)

                if (sessionId > 0L) {
                    if (requestedId == sessionId) {
                        Log.d(
                            TAG,
                            "START while already running: same sessionId=$sessionId, keeping running"
                        )
                        return START_STICKY
                    } else {
                        Log.d(
                            TAG,
                            "START while running: switching session from oldSessionId=$sessionId to newSessionId=$requestedId"
                        )
                        startOrSwitchSession(
                            newSessionId = requestedId,
                            newGoalMinutes = requestedGoalMinutes,
                            isResume = false
                        )
                        return START_STICKY
                    }
                }

                startForeground(
                    NOTIFICATION_ID,
                    buildNotification(),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )

                startOrSwitchSession(
                    newSessionId = requestedId,
                    newGoalMinutes = requestedGoalMinutes,
                    isResume = false
                )
            }

            ACTION_STOP_SESSION -> {
                val requestedId = intent.getLongExtra(
                    EXTRA_SESSION_ID,
                    -1L
                )

                val receiver = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(
                        EXTRA_RESULT_RECEIVER,
                        ResultReceiver::class.java
                    )
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_RESULT_RECEIVER)
                }

                if (requestedId > 0L && requestedId != sessionId) {
                    Log.w(
                        TAG,
                        "Stop requested for session $requestedId, but current session is $sessionId"
                    )
                    receiver?.send(RESULT_ERROR, Bundle())
                    return START_STICKY
                }

                if (sessionId <= 0L) {
                    Log.d(
                        TAG,
                        "Stop requested when service not running a valid session (sessionId=$sessionId)"
                    )
                    receiver?.send(RESULT_OK, Bundle())
                    stopSelf()
                    return START_STICKY
                }
                if (isStopping) {
                    Log.w(
                        TAG,
                        "Stop requested while already stopping (sessionId=$sessionId)"
                    )
                    receiver?.send(RESULT_OK, Bundle())
                    return START_STICKY
                }

                Log.d(TAG, "Stopping session id=$sessionId")
                isStopping = true
                stopFaceDownSensorSampling()
                val stopSessionId = sessionId
                if (stopSessionId > 0L) {
                    serviceScope.launch {
                        val dao = (applicationContext as FocusTraceApp).database.sessionDao()
                        dao.closeDeviceState(stopSessionId, "FACE_DOWN", System.currentTimeMillis())
                        Log.d(TAG, "Closed FACE_DOWN device state on stop for session $stopSessionId")
                    }
                }
                cancelAutoCompleteAlarm()
                unregisterScreenReceiver()
                unregisterAudioDeviceCallback()

                val finalUnlockTime = lastUnlockTimeMs
                val finalEndTime = System.currentTimeMillis()
                val finalStartFlag = isSessionStartEpisode

                stopRefocusMonitoring(finalEndTime)

                lastUnlockTimeMs = 0L

                serviceScope.launch {
                    try {
                        val jobs = synchronized(pendingAnalyses) {
                            pendingAnalyses.toList()
                        }

                        jobs.forEach { it.join() }

                        analysisMutex.withLock {
                            if (finalUnlockTime != 0L) {
                                performEpisodeAnalysis(
                                    unlockTimeMs = finalUnlockTime,
                                    screenOffTimeMs = finalEndTime,
                                    isStartEpisode = finalStartFlag,
                                    isEndEpisode = true
                                )
                            }
                        }

                        receiver?.send(RESULT_OK, Bundle())
                        Log.d(TAG, "All episodes saved for session id=$sessionId")
                    } catch (e: Exception) {
                        Log.e(TAG, "Failed to save episodes for session id=$sessionId", e)
                        receiver?.send(RESULT_ERROR, Bundle())
                    } finally {
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    }
                }
            }

            ACTION_AUTO_COMPLETE -> {
                startForeground(
                    NOTIFICATION_ID,
                    buildNotification(),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )

                val requestedId = intent.getLongExtra(EXTRA_SESSION_ID, -1L)

                serviceScope.launch {
                    val dao = (applicationContext as FocusTraceApp).database.sessionDao()
                    val runningSession = dao.getRunningSession()

                    val activeId = if (sessionId > 0L) sessionId else runningSession?.id ?: -1L
                    if (activeId <= 0L || runningSession == null) {
                        Log.d(TAG, "AUTO_COMPLETE: No running session in DB or memory")
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                        return@launch
                    }

                    if (requestedId > 0L && requestedId != activeId) {
                        Log.w(
                            TAG,
                            "AUTO_COMPLETE: Session ID mismatch requested=$requestedId active=$activeId"
                        )
                        return@launch
                    }

                    val startAt = runningSession.startAt
                    val gMins = runningSession.goalMinutes
                    val goalTime = startAt + (gMins * 60_000L)
                    val now = System.currentTimeMillis()

                    if (now >= goalTime) {
                        Log.d(TAG, "AUTO_COMPLETE: Goal time reached for session id=$activeId")
                        performAutoComplete(activeId, goalTime, runningSession.subject)
                    } else {
                        Log.d(
                            TAG,
                            "AUTO_COMPLETE: Arrived early for session id=$activeId (now=$now < goalTime=$goalTime); ignoring alarm"
                        )
                        if (sessionId <= 0L) {
                            startOrSwitchSession(
                                newSessionId = runningSession.id,
                                newGoalMinutes = runningSession.goalMinutes,
                                isResume = true
                            )
                        }
                    }
                }
            }
        }

        return START_STICKY
    }

    private fun startOrSwitchSession(
        newSessionId: Long,
        newGoalMinutes: Int,
        isResume: Boolean
    ) {
        val now = System.currentTimeMillis()

        if (lastAudioSessionId > 0L && lastAudioSessionId != newSessionId && earphoneDetector.isEarphoneConnected) {
            val oldId = lastAudioSessionId
            serviceScope.launch {
                val dao = (applicationContext as FocusTraceApp).database.sessionDao()
                dao.closeDeviceState(oldId, "EARPHONE", now)
            }
        }
        earphoneDetector.reset()
        lastAudioSessionId = newSessionId

        stopFaceDownSensorSampling()
        if (lastFaceDownSessionId > 0L && lastFaceDownSessionId != newSessionId) {
            val oldId = lastFaceDownSessionId
            serviceScope.launch {
                val dao = (applicationContext as FocusTraceApp).database.sessionDao()
                dao.closeDeviceState(oldId, "FACE_DOWN", now)
                Log.d(TAG, "Closed FACE_DOWN device state on session switch for old session $oldId at $now")
            }
        }
        lastFaceDownSessionId = newSessionId

        sessionId = newSessionId
        goalMinutes = newGoalMinutes
        isStopping = false
        isSessionStartEpisode = true

        val powerManager = getSystemService(POWER_SERVICE) as? PowerManager
        val keyguardManager = getSystemService(KEYGUARD_SERVICE) as? KeyguardManager
        val isUnlockedAndInteractive = (powerManager?.isInteractive == true) &&
                (keyguardManager?.isKeyguardLocked == false)

        if (isUnlockedAndInteractive) {
            lastUnlockTimeMs = now
        } else {
            lastUnlockTimeMs = 0L
        }

        cancelAutoCompleteAlarm()
        stopRefocusMonitoring(now)

        val dao = (applicationContext as FocusTraceApp).database.sessionDao()

        episodeSink = RoomEpisodeSink(
            sessionDao = dao,
            sessionId = sessionId,
            scope = serviceScope,
            packageManager = packageManager
        )

        serviceScope.launch {
            val runningSession = dao.getRunningSession() ?: dao.getSessionById(sessionId)
            if (runningSession != null) {
                currentSubject = runningSession.subject
                val startAt = runningSession.startAt
                val gMins = runningSession.goalMinutes
                if (gMins > 0) {
                    goalTimeMs = startAt + (gMins * 60_000L)
                } else {
                    goalTimeMs = 0L
                }
            } else {
                currentSubject = ""
                goalTimeMs = 0L
            }

            allowedApps = dao.getAllowedPackages().toSet()

            episodeAnalyzer = EpisodeAnalyzer(
                thisPackageName = packageName,
                homePackageName = homePackageName,
                allowedPackages = allowedApps
            )

            val excludedApps = setOfNotNull(packageName, homePackageName, "com.android.systemui")
            refocusTracker = RefocusTracker(
                refocusLimitMs = REFOCUS_LIMIT_MS,
                allowedApps = allowedApps,
                excludedApps = excludedApps
            )

            registerScreenReceiver()
            registerAudioDeviceCallback()
            updateNotification()

            if (isUnlockedAndInteractive) {
                startRefocusMonitoring(now)
            }

            if (goalTimeMs > 0L) {
                if (System.currentTimeMillis() >= goalTimeMs) {
                    Log.d(TAG, "Session id=$sessionId goal time already reached on start/resume")
                    performAutoComplete(sessionId, goalTimeMs, currentSubject)
                    return@launch
                } else {
                    scheduleAutoCompleteAlarm(goalTimeMs)
                }
            }

            if (isResume) {
                Log.d(TAG, "Resumed session id=$sessionId, goalMinutes=$goalMinutes")
            } else {
                Log.d(TAG, "Started session id=$sessionId, goalMinutes=$goalMinutes")
            }
        }
    }

    private fun scheduleAutoCompleteAlarm(targetGoalTimeMs: Long) {
        cancelAutoCompleteAlarm()
        if (targetGoalTimeMs <= 0L) return

        val delayMs = (targetGoalTimeMs - System.currentTimeMillis()).coerceAtLeast(0L)
        timerAutoCompleteJob = serviceScope.launch {
            delay(delayMs)
            Log.d(TAG, "Timer coroutine auto-completed at goal time ($targetGoalTimeMs)")
            performAutoComplete(sessionId, targetGoalTimeMs, currentSubject)
        }

        val alarmManager = getSystemService(ALARM_SERVICE) as? AlarmManager ?: return
        val intent = Intent(this, FocusService::class.java).apply {
            action = ACTION_AUTO_COMPLETE
            putExtra(EXTRA_SESSION_ID, sessionId)
        }

        val pendingIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            PendingIntent.getForegroundService(
                this,
                ALARM_REQUEST_CODE,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        } else {
            PendingIntent.getService(
                this,
                ALARM_REQUEST_CODE,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                targetGoalTimeMs,
                pendingIntent
            )
        } else {
            alarmManager.set(
                AlarmManager.RTC_WAKEUP,
                targetGoalTimeMs,
                pendingIntent
            )
        }
        Log.d(TAG, "Scheduled auto-complete alarm for session $sessionId at $targetGoalTimeMs")
    }

    private fun cancelAutoCompleteAlarm() {
        timerAutoCompleteJob?.cancel()
        timerAutoCompleteJob = null

        val alarmManager = getSystemService(ALARM_SERVICE) as? AlarmManager ?: return
        val intent = Intent(this, FocusService::class.java).apply {
            action = ACTION_AUTO_COMPLETE
        }

        val pendingIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            PendingIntent.getForegroundService(
                this,
                ALARM_REQUEST_CODE,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        } else {
            PendingIntent.getService(
                this,
                ALARM_REQUEST_CODE,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        alarmManager.cancel(pendingIntent)
        pendingIntent.cancel()
    }

    private fun performAutoComplete(
        targetSessionId: Long,
        targetGoalTimeMs: Long,
        subject: String
    ) {
        if (isStopping) return
        isStopping = true

        Log.d(TAG, "Auto-completing session id=$targetSessionId at goalTime=$targetGoalTimeMs")

        cancelAutoCompleteAlarm()
        unregisterScreenReceiver()
        unregisterAudioDeviceCallback()

        val finalUnlockTime = lastUnlockTimeMs
        val finalStartFlag = isSessionStartEpisode

        stopRefocusMonitoring(targetGoalTimeMs)
        lastUnlockTimeMs = 0L

        serviceScope.launch {
            try {
                val jobs = synchronized(pendingAnalyses) {
                    pendingAnalyses.toList()
                }

                jobs.forEach { it.join() }

                analysisMutex.withLock {
                    if (finalUnlockTime != 0L && finalUnlockTime < targetGoalTimeMs) {
                        performEpisodeAnalysis(
                            unlockTimeMs = finalUnlockTime,
                            screenOffTimeMs = targetGoalTimeMs,
                            isStartEpisode = finalStartFlag,
                            isEndEpisode = true
                        )
                    }
                }

                applicationContext.sessionRepository.endSession(
                    sessionId = targetSessionId,
                    status = SessionStatus.COMPLETED,
                    endAt = targetGoalTimeMs
                )

                showSessionCompleteNotification(targetSessionId, subject)
                Log.d(TAG, "Session id=$targetSessionId auto-completed successfully")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to auto-complete session id=$targetSessionId", e)
            } finally {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private fun closeActiveRefocusAlert(leftAtMs: Long) {
        val alertId = activeAlertId ?: return
        activeAlertId = null
        activeAlertPackageName = null
        activeAlertFiredAt = 0L
        serviceScope.launch {
            val dao = (applicationContext as FocusTraceApp).database.sessionDao()
            dao.updateRefocusAlertLeftAt(alertId, leftAtMs)
        }
    }

    private fun stopRefocusMonitoring(leftAtMs: Long) {
        refocusMonitoringJob?.cancel()
        refocusMonitoringJob = null
        closeActiveRefocusAlert(leftAtMs)
        refocusTracker?.onScreenOff()
    }

    private fun startRefocusMonitoring(unlockTimeMs: Long) {
        refocusMonitoringJob?.cancel()
        lastRefocusCheckTimeMs = unlockTimeMs

        val tracker = refocusTracker ?: return
        tracker.onUnlock(unlockTimeMs)

        refocusMonitoringJob = serviceScope.launch {
            val dao = (applicationContext as FocusTraceApp).database.sessionDao()

            while (isActive) {
                delay(REFOCUS_CHECK_INTERVAL_MS)
                if (!isActive) break

                val now = System.currentTimeMillis()
                val queryStart = (lastRefocusCheckTimeMs - REFOCUS_OVERLAP_MS).coerceAtLeast(0L)
                val events = UsageStatsHelper.queryActivityResumedEvents(
                    context = applicationContext,
                    startTimeMs = queryStart,
                    endTimeMs = now
                )
                lastRefocusCheckTimeMs = now

                val alertPkg = activeAlertPackageName
                if (activeAlertId != null && alertPkg != null) {
                    val leaveEvent = events.firstOrNull {
                        it.packageName != alertPkg && it.timestampMs >= activeAlertFiredAt
                    }
                    if (leaveEvent != null) {
                        closeActiveRefocusAlert(leaveEvent.timestampMs)
                    }
                }

                val alert = tracker.processEvents(events, now)
                if (alert != null && sessionId > 0L) {
                    val alertEntity = RefocusAlertEntity(
                        sessionId = sessionId,
                        packageName = alert.packageName,
                        firedAt = now,
                        usedMsBeforeAlert = alert.durationMs,
                        leftAt = null
                    )
                    val insertedId = dao.insertRefocusAlert(alertEntity)
                    activeAlertId = insertedId
                    activeAlertPackageName = alert.packageName
                    activeAlertFiredAt = now

                    showRefocusNotification(alert.packageName)
                }
            }
        }
    }

    private fun showRefocusNotification(packageName: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val permission = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            )
            if (permission != PackageManager.PERMISSION_GRANTED) {
                Log.d(TAG, "Notification permission not granted, skipping refocus notification")
                return
            }
        }

        val appLabel = try {
            val appInfo = packageManager.getApplicationInfo(packageName, 0)
            packageManager.getApplicationLabel(appInfo).toString()
        } catch (e: Exception) {
            packageName
        }

        val intent = Intent(this, SessionActivity::class.java).apply {
            putExtra(SessionActivity.EXTRA_SESSION_ID, sessionId)
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }

        val pendingIntent = PendingIntent.getActivity(
            this,
            1,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification = NotificationCompat.Builder(this, REFOCUS_CHANNEL_ID)
            .setContentTitle("Back to focus?")
            .setContentText("You've been on $appLabel for 3 min.")
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentIntent(pendingIntent)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .build()

        getSystemService(NotificationManager::class.java)
            ?.notify(REFOCUS_NOTIFICATION_ID, notification)
    }

    private fun showSessionCompleteNotification(
        completedSessionId: Long,
        subject: String
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val permission = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            )
            if (permission != PackageManager.PERMISSION_GRANTED) {
                Log.d(TAG, "Notification permission not granted, skipping completion notification")
                return
            }
        }

        val intent = Intent(this, FinishActivity::class.java).apply {
            putExtra(FinishActivity.EXTRA_SESSION_ID, completedSessionId)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }

        val pendingIntent = PendingIntent.getActivity(
            this,
            2,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val title = if (subject.isNotBlank()) "$subject - Complete" else "Session complete"

        val notification = NotificationCompat.Builder(this, COMPLETE_CHANNEL_ID)
            .setContentTitle(title)
            .setContentText("Focus session finished!")
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentIntent(pendingIntent)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .build()

        getSystemService(NotificationManager::class.java)
            ?.notify(COMPLETE_NOTIFICATION_ID, notification)
    }

    private fun updateNotification() {
        val notificationManager = getSystemService(NotificationManager::class.java)
        notificationManager?.notify(NOTIFICATION_ID, buildNotification())
    }

    private suspend fun performEpisodeAnalysis(
        unlockTimeMs: Long,
        screenOffTimeMs: Long,
        isStartEpisode: Boolean,
        isEndEpisode: Boolean = false
    ) {
        val rawEvents = UsageStatsHelper.queryActivityResumedEvents(
            context = applicationContext,
            startTimeMs = (unlockTimeMs - 1000L).coerceAtLeast(0L),
            endTimeMs = screenOffTimeMs
        )

        val result = episodeAnalyzer.analyze(
            EpisodeInput(
                unlockTimeMs = unlockTimeMs,
                screenOffTimeMs = screenOffTimeMs,
                rawEvents = rawEvents,
                allowedApps = allowedApps,
                isSessionStartEpisode = isStartEpisode,
                isSessionEndEpisode = isEndEpisode
            )
        )

        if (result.shouldSave) {
            episodeSink.onEpisode(result)

            Log.d(
                TAG,
                "Saved episode: ${result.kind}, " +
                        "apps=${result.appUsages.size}"
            )
        }
    }

    private fun registerScreenReceiver() {
        if (isReceiverRegistered) return

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }

        ContextCompat.registerReceiver(
            this,
            screenReceiver,
            filter,
            ContextCompat.RECEIVER_EXPORTED
        )

        isReceiverRegistered = true
    }

    private fun startFaceDownDetection(targetSessionId: Long, screenOffTime: Long) {
        if (targetSessionId <= 0L || isStopping) return

        val sensorManager = getSystemService(SENSOR_SERVICE) as? SensorManager ?: return
        val gravitySensor = sensorManager.getDefaultSensor(Sensor.TYPE_GRAVITY)
        val sensor = gravitySensor ?: sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return

        stopFaceDownSensorSampling()

        val samples = mutableListOf<Float>()
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val z = event.values[2]
                samples.add(z)
                if (faceDownDetector.checkConsecutiveSamples(samples, 5)) {
                    stopFaceDownSensorSampling()

                    serviceScope.launch {
                        val dao = (applicationContext as FocusTraceApp).database.sessionDao()
                        val isOpen = dao.getDeviceStates(targetSessionId).any { it.type == "FACE_DOWN" && it.endAt == null }
                        if (!isOpen) {
                            Log.d(TAG, "Face down detected for session $targetSessionId at $screenOffTime (z=$z)")
                            dao.insertDeviceState(
                                DeviceStateEntity(
                                    sessionId = targetSessionId,
                                    type = "FACE_DOWN",
                                    startAt = screenOffTime
                                )
                            )
                            playShortVibration()
                        }
                    }
                }
            }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }

        activeSensor = sensor
        activeSensorEventListener = listener

        try {
            sensorManager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_NORMAL)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to register face down sensor listener", e)
            activeSensor = null
            activeSensorEventListener = null
            return
        }

        serviceScope.launch {
            try {
                delay(3000L)
            } catch (_: Exception) {}
            finally {
                stopFaceDownSensorSampling()
            }
        }
    }

    private fun stopFaceDownSensorSampling() {
        val sManager = getSystemService(SENSOR_SERVICE) as? SensorManager
        val listener = activeSensorEventListener
        if (sManager != null && listener != null) {
            try {
                sManager.unregisterListener(listener)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to unregister face down sensor listener", e)
            }
        }
        activeSensor = null
        activeSensorEventListener = null
    }

    private fun playShortVibration() {
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vibratorManager = getSystemService(VIBRATOR_MANAGER_SERVICE) as? VibratorManager
            vibratorManager?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(VIBRATOR_SERVICE) as? Vibrator
        }

        if (vibrator?.hasVibrator() == true) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createOneShot(100L, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(100L)
            }
        }
    }

    private fun unregisterScreenReceiver() {
        if (!isReceiverRegistered) return

        try {
            unregisterReceiver(screenReceiver)
        } catch (e: Exception) {
            Log.w(TAG, "Receiver unregister failed", e)
        }

        isReceiverRegistered = false
    }

    private fun checkEarphoneState() {
        val audioManager = getSystemService(AUDIO_SERVICE) as? AudioManager ?: return
        val currentDevices = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val deviceTypes = currentDevices.map { it.type }
        handleEarphoneDeviceTypes(deviceTypes)
    }

    private fun handleEarphoneDeviceTypes(deviceTypes: List<Int>) {
        val activeSessionId = sessionId
        if (activeSessionId <= 0L || isStopping) return

        val now = System.currentTimeMillis()
        val change = earphoneDetector.updateDevices(deviceTypes)

        when (change) {
            EarphoneStateChange.CONNECTED -> {
                Log.d(TAG, "Earphones connected for session $activeSessionId at $now")
                serviceScope.launch {
                    val dao = (applicationContext as FocusTraceApp).database.sessionDao()
                    dao.insertDeviceState(
                        DeviceStateEntity(
                            sessionId = activeSessionId,
                            type = "EARPHONE",
                            startAt = now
                        )
                    )
                }
            }

            EarphoneStateChange.DISCONNECTED -> {
                Log.d(TAG, "Earphones disconnected for session $activeSessionId at $now")
                serviceScope.launch {
                    val dao = (applicationContext as FocusTraceApp).database.sessionDao()
                    dao.closeDeviceState(activeSessionId, "EARPHONE", now)
                }
            }

            EarphoneStateChange.NO_CHANGE -> {
                // No change
            }
        }
    }

    private fun registerAudioDeviceCallback() {
        if (!isAudioCallbackRegistered) {
            val audioManager = getSystemService(AUDIO_SERVICE) as? AudioManager
            if (audioManager != null) {
                audioManager.registerAudioDeviceCallback(audioDeviceCallback, null)
                isAudioCallbackRegistered = true
            }
        }
        checkEarphoneState()
    }

    private fun unregisterAudioDeviceCallback() {
        if (!isAudioCallbackRegistered) return

        val audioManager = getSystemService(AUDIO_SERVICE) as? AudioManager
        try {
            audioManager?.unregisterAudioDeviceCallback(audioDeviceCallback)
        } catch (e: Exception) {
            Log.w(TAG, "Audio device callback unregister failed", e)
        }
        isAudioCallbackRegistered = false
        earphoneDetector.reset()
    }

    override fun onDestroy() {
        stopFaceDownSensorSampling()
        unregisterScreenReceiver()
        unregisterAudioDeviceCallback()
        cancelAutoCompleteAlarm()
        stopRefocusMonitoring(System.currentTimeMillis())
        serviceJob.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createNotificationChannel() {
        val notificationManager = getSystemService(NotificationManager::class.java) ?: return

        val sessionChannel = NotificationChannel(
            CHANNEL_ID,
            "FocusTrace Session",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Phone usage monitoring"
        }

        val refocusChannel = NotificationChannel(
            REFOCUS_CHANNEL_ID,
            "Refocus Alert",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Refocus alerts for non-allowed app usage"
        }

        val completeChannel = NotificationChannel(
            COMPLETE_CHANNEL_ID,
            "FocusTrace Complete",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Notifications for finished focus sessions"
        }

        notificationManager.createNotificationChannel(sessionChannel)
        notificationManager.createNotificationChannel(refocusChannel)
        notificationManager.createNotificationChannel(completeChannel)
    }

    private fun buildNotification(): Notification {
        val intent = Intent(this, SessionActivity::class.java).apply {
            putExtra(SessionActivity.EXTRA_SESSION_ID, sessionId)
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }

        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val title = if (currentSubject.isNotBlank()) currentSubject else "FocusTrace Session Active"

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText("Monitoring phone usage")
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)

        if (goalTimeMs > 0L) {
            builder.setWhen(goalTimeMs)
                .setUsesChronometer(true)
                .setChronometerCountDown(true)
        }

        return builder.build()
    }

    companion object {
        const val ACTION_START_SESSION =
            "com.example.focustrace.action.START_SESSION"

        const val ACTION_STOP_SESSION =
            "com.example.focustrace.action.STOP_SESSION"

        const val ACTION_AUTO_COMPLETE =
            "com.example.focustrace.action.AUTO_COMPLETE"

        const val EXTRA_SESSION_ID = "extra_session_id"
        const val EXTRA_GOAL_MINUTES = "extra_goal_minutes"
        const val EXTRA_RESULT_RECEIVER = "result_receiver"

        const val RESULT_OK = 1
        const val RESULT_ERROR = 0

        private const val ALARM_REQUEST_CODE = 9001
        private const val CHANNEL_ID = "focus_trace_service_channel"
        private const val COMPLETE_CHANNEL_ID = "focus_trace_complete_channel"
        private const val NOTIFICATION_ID = 1001
        private const val COMPLETE_NOTIFICATION_ID = 1002
        private const val REFOCUS_CHANNEL_ID = "refocus_alert_channel"
        private const val REFOCUS_NOTIFICATION_ID = 2002
        private const val REFOCUS_CHECK_INTERVAL_MS = 15_000L
        private const val REFOCUS_LIMIT_MS = 3 * 60 * 1000L
        private const val REFOCUS_OVERLAP_MS = 5_000L
        private const val ANALYSIS_DELAY_MS = 1500L
        private const val TAG = "FocusTrace_Service"

        fun startService(context: Context, sessionId: Long, goalMinutes: Int = 0) {
            val intent = Intent(context, FocusService::class.java).apply {
                action = ACTION_START_SESSION
                putExtra(EXTRA_SESSION_ID, sessionId)
                putExtra(EXTRA_GOAL_MINUTES, goalMinutes)
            }

            ContextCompat.startForegroundService(context, intent)
        }

        fun stopService(context: Context) {
            val intent = Intent(context, FocusService::class.java).apply {
                action = ACTION_STOP_SESSION
            }

            context.startService(intent)
        }

        fun stopService(
            context: Context,
            sessionId: Long,
            receiver: ResultReceiver
        ) {
            val intent = Intent(context, FocusService::class.java).apply {
                action = ACTION_STOP_SESSION
                putExtra(EXTRA_SESSION_ID, sessionId)
                putExtra(EXTRA_RESULT_RECEIVER, receiver)
            }

            context.startService(intent)
        }
    }
}
