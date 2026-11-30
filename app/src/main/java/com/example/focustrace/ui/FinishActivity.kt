package com.example.focustrace.ui

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import android.media.ExifInterface
import androidx.lifecycle.lifecycleScope
import java.io.File
import com.example.focustrace.MainActivity
import com.example.focustrace.R
import com.example.focustrace.data.db.entity.SessionEntity
import com.example.focustrace.data.repo.JournalRepository
import com.example.focustrace.data.repo.SessionRepository
import com.example.focustrace.databinding.ActivityFinishBinding
import com.example.focustrace.journalRepository
import com.example.focustrace.sessionRepository
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.LinearLayout
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.Looper
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import com.example.focustrace.mission.StretchMotionDetector
import com.example.focustrace.data.db.entity.StretchMissionEntity
import com.example.focustrace.data.db.entity.AppUsageEntity
import com.google.android.material.snackbar.Snackbar
import com.example.focustrace.data.repo.BackupState
import java.util.Locale

class FinishActivity : AppCompatActivity(), SensorEventListener {

    companion object {
        const val EXTRA_SESSION_ID = "extra_session_id"
        const val EXTRA_IS_HISTORICAL = "extra_is_historical"

        // Debug test flag to force sensor unavailable in emulator/debug builds (set to false after testing)
        private const val FORCE_SENSOR_UNAVAILABLE_FOR_TEST = false
        private const val KEY_MISSION_FINISHED = "key_mission_finished"
        private const val KEY_CHOSEN_SKIP = "key_chosen_skip"
        private const val KEY_PHOTO_FINISHED = "key_photo_finished"
        private const val KEY_CHOSEN_PHOTO_SKIP = "key_chosen_photo_skip"
        private const val KEY_SHOWN_BACKUP_STATE = "key_shown_backup_state"
        private const val KEY_IS_HISTORICAL = "key_is_historical"
    }

    private lateinit var binding: ActivityFinishBinding
    private val repository: SessionRepository by lazy { sessionRepository }
    private val journalRepo: JournalRepository by lazy { journalRepository }
    private var savedPostId: String? = null

    private var targetSessionId: Long = -1L
    private var isHistoricalView: Boolean = false
    private var currentSession: SessionEntity? = null
    private var missionFinishedOrExited = false
    private var hasChosenSkip = false
    private var photoFinishedOrExited = false
    private var hasChosenPhotoSkip = false
    private var shownBackupState: String? = null
    private lateinit var backPressedCallback: OnBackPressedCallback

    private var lastVibratedCount = 0

    private val vibrator: Vibrator? by lazy {
        @Suppress("DEPRECATION")
        getSystemService(VIBRATOR_SERVICE) as? Vibrator
    }

    private fun vibrateShort() {
        try {
            val vib = vibrator ?: return
            if (!vib.hasVibrator()) return

            val durationMs = 120L
            val effect = VibrationEffect.createOneShot(durationMs, 255)
            val attrs = VibrationAttributes.createForUsage(VibrationAttributes.USAGE_MEDIA)
            vib.vibrate(effect, attrs)
        } catch (_: Exception) {
            // Ignored if device does not support vibration or haptics are disabled
        }
    }

    private lateinit var sensorManager: SensorManager
    private var linearAccelerationSensor: Sensor? = null
    private var stretchDetector: StretchMotionDetector? = null
    private var isStretchInitialized = false
    private val stretchHandler = Handler(Looper.getMainLooper())
    private val stretchTimerRunnable = object : Runnable {
        override fun run() {
            stretchDetector?.checkTimer()
            if (stretchDetector?.missionState == StretchMotionDetector.MissionState.IN_PROGRESS) {
                stretchHandler.postDelayed(this, 100L)
            }
        }
    }

    private val cameraFlowLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val skipped = result.data?.getBooleanExtra("photo_skipped", false) == true
            if (skipped) {
                savePhotoSkip()
            } else {
                val photoUriStr = result.data?.getStringExtra("photo_uri")
                if (photoUriStr != null) {
                    val uri = Uri.parse(photoUriStr)
                    saveAndDisplayPhoto(uri)
                }
            }
        }
    }

    private val galleryLauncher = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            lifecycleScope.launch {
                val copiedUri = copyAndStampGalleryUriToAppStorage(uri, targetSessionId)
                if (copiedUri != null) {
                    saveAndDisplayPhoto(copiedUri)
                } else {
                    Toast.makeText(this@FinishActivity, "Failed to copy photo", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun showPhotoSourceSheet() {
        val sessionId = targetSessionId
        if (sessionId <= 0L) {
            Toast.makeText(this, "Session ID not available", Toast.LENGTH_SHORT).show()
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.photo_source_dialog_title)
            .setItems(arrayOf(getString(R.string.photo_source_take_photo), getString(R.string.photo_source_gallery))) { _, which ->
                when (which) {
                    0 -> {
                        val intent = Intent(this, CameraActivity::class.java).apply {
                            putExtra(CameraActivity.EXTRA_SESSION_ID, sessionId)
                        }
                        cameraFlowLauncher.launch(intent)
                    }
                    1 -> {
                        galleryLauncher.launch(
                            androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    }
                }
            }
            .show()
    }

    private suspend fun copyAndStampGalleryUriToAppStorage(sourceUri: Uri, sessionId: Long): Uri? = withContext(Dispatchers.IO) {
        try {
            val photoDir = File(filesDir, "photos")
            if (!photoDir.exists()) photoDir.mkdirs()
            val photoFile = File(photoDir, "session_$sessionId.jpg")
            contentResolver.openInputStream(sourceUri)?.use { input ->
                photoFile.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
            val session = currentSession
            val focusMins = (session?.focusMs ?: 0L) / 60_000L
            val subject = session?.subject ?: "Study"
            val stampText = "FocusTrace · $subject · ${focusMins}m"
            stampAndNormalizePhotoFile(this@FinishActivity, photoFile, stampText)
            Uri.fromFile(photoFile)
        } catch (e: Exception) {
            null
        }
    }

    private fun savePhotoSkip() {
        hasChosenPhotoSkip = true
        photoFinishedOrExited = true
        val sessionId = targetSessionId
        if (sessionId > 0L) {
            lifecycleScope.launch {
                withContext(Dispatchers.IO) {
                    repository.savePhoto(sessionId, "SKIPPED")
                }
                updatePhotoUi("SKIPPED")
                updateBackAndNavigationState()
            }
        } else {
            updatePhotoUi("SKIPPED")
            updateBackAndNavigationState()
        }
    }

    private fun saveAndDisplayPhoto(uri: Uri) {
        val sessionId = targetSessionId
        if (sessionId <= 0L) return
        photoFinishedOrExited = true
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                repository.savePhoto(sessionId, uri.toString())
            }
            updatePhotoUi(uri.toString())
        }
    }

    private fun updatePhotoUi(photoUri: String?) {
        when {
            photoUri == "SKIPPED" || (!isHistoricalView && hasChosenPhotoSkip) -> {
                binding.tvSkipPhoto.visibility = View.GONE
                binding.ivCompletionPhoto.visibility = View.GONE
                binding.btnSharePhoto.visibility = View.GONE
                binding.tvPhotoStatusNote.text = getString(R.string.photo_status_skipped)
                binding.btnAddPhoto.visibility = View.GONE
            }
            photoUri == "REMOTE" -> {
                binding.tvSkipPhoto.visibility = View.GONE
                binding.ivCompletionPhoto.visibility = View.GONE
                binding.btnSharePhoto.visibility = View.GONE
                binding.tvPhotoStatusNote.text = "The photo is on the device that took it"
                binding.btnAddPhoto.visibility = View.GONE
            }
            !photoUri.isNullOrEmpty() -> {
                binding.tvSkipPhoto.visibility = View.GONE
                val path = try { Uri.parse(photoUri).path } catch (e: Exception) { null }
                val file = if (path != null) java.io.File(path) else null
                if (isHistoricalView && (file == null || !file.exists())) {
                    binding.ivCompletionPhoto.visibility = View.GONE
                    binding.btnSharePhoto.visibility = View.GONE
                    binding.tvPhotoStatusNote.text = "The photo is on the device that took it"
                    binding.btnAddPhoto.visibility = View.GONE
                } else {
                    binding.tvPhotoStatusNote.text = getString(R.string.photo_card_status_saved)
                    if (isHistoricalView) {
                        binding.btnAddPhoto.visibility = View.GONE
                    } else {
                        binding.btnAddPhoto.text = getString(R.string.photo_button_change)
                        binding.btnAddPhoto.isEnabled = true
                    }
                    displayPhoto(Uri.parse(photoUri))
                }
            }
            else -> {
                if (isHistoricalView) {
                    binding.tvSkipPhoto.visibility = View.GONE
                    binding.btnAddPhoto.visibility = View.GONE
                    binding.ivCompletionPhoto.visibility = View.GONE
                    binding.btnSharePhoto.visibility = View.GONE
                    binding.tvPhotoStatusNote.text = "No photo recorded"
                } else {
                    binding.tvSkipPhoto.visibility = View.VISIBLE
                    binding.tvSkipPhoto.isEnabled = true
                    binding.ivCompletionPhoto.visibility = View.GONE
                    binding.btnSharePhoto.visibility = View.GONE
                    binding.tvPhotoStatusNote.text = ""
                    binding.btnAddPhoto.text = getString(R.string.photo_button_add)
                    binding.btnAddPhoto.isEnabled = true
                }
            }
        }
        updateBackAndNavigationState()
    }

    private fun displayPhoto(uri: Uri) {
        lifecycleScope.launch {
            val cardWidth = binding.ivCompletionPhoto.width.takeIf { it > 0 } ?: 1080
            val cardHeight = binding.ivCompletionPhoto.height.takeIf { it > 0 } ?: 720

            val bitmap = loadRotatedAndResizedBitmap(uri, cardWidth, cardHeight)
            if (bitmap != null) {
                binding.ivCompletionPhoto.setImageBitmap(bitmap)
                binding.ivCompletionPhoto.visibility = View.VISIBLE
                binding.tvPhotoStatusNote.text = getString(R.string.photo_card_status_saved)
                binding.btnSharePhoto.visibility = View.VISIBLE
            } else {
                Toast.makeText(this@FinishActivity, "Failed to load photo", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private suspend fun loadRotatedAndResizedBitmap(uri: Uri, targetWidth: Int, targetHeight: Int): Bitmap? = withContext(Dispatchers.IO) {
        try {
            val rotationDegrees = getExifRotation(uri)

            val bitmap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val source = ImageDecoder.createSource(contentResolver, uri)
                ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    val sampleSize = calculateSampleSize(info.size.width, info.size.height, targetWidth, targetHeight)
                    decoder.setTargetSampleSize(sampleSize)
                }
            } else {
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, options)
                }
                val sampleSize = calculateSampleSize(options.outWidth, options.outHeight, targetWidth, targetHeight)
                val decodeOptions = BitmapFactory.Options().apply { inSampleSize = sampleSize }
                contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, decodeOptions)
                }
            } ?: return@withContext null

            if (rotationDegrees != 0f) {
                val matrix = Matrix().apply { postRotate(rotationDegrees) }
                Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true).also {
                    if (it != bitmap) bitmap.recycle()
                }
            } else {
                bitmap
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun calculateSampleSize(width: Int, height: Int, reqWidth: Int, reqHeight: Int): Int {
        var inSampleSize = 1
        if (height > reqHeight || width > reqWidth) {
            val halfHeight = height / 2
            val halfWidth = width / 2
            while ((halfHeight / inSampleSize) >= reqHeight && (halfWidth / inSampleSize) >= reqWidth) {
                inSampleSize *= 2
            }
        }
        return inSampleSize
    }

    private fun getExifRotation(uri: Uri): Float {
        try {
            val inputStream = contentResolver.openInputStream(uri) ?: return 0f
            val exifInterface = ExifInterface(inputStream)
            val orientation = exifInterface.getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
            return when (orientation) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        } catch (e: Exception) {
            return 0f
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        binding = ActivityFinishBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.finishRoot) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }

        if (savedInstanceState != null) {
            missionFinishedOrExited = savedInstanceState.getBoolean(KEY_MISSION_FINISHED, false)
            hasChosenSkip = savedInstanceState.getBoolean(KEY_CHOSEN_SKIP, false)
            photoFinishedOrExited = savedInstanceState.getBoolean(KEY_PHOTO_FINISHED, false)
            hasChosenPhotoSkip = savedInstanceState.getBoolean(KEY_CHOSEN_PHOTO_SKIP, false)
            shownBackupState = savedInstanceState.getString(KEY_SHOWN_BACKUP_STATE)
            isHistoricalView = savedInstanceState.getBoolean(KEY_IS_HISTORICAL, false)
        }

        targetSessionId = intent.getLongExtra(EXTRA_SESSION_ID, -1L)
        if (!isHistoricalView) {
            isHistoricalView = intent.getBooleanExtra(EXTRA_IS_HISTORICAL, false)
        }

        backPressedCallback = object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (isNavigationAllowed()) {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                } else {
                    showNavigationBlockedMessage()
                }
            }
        }
        onBackPressedDispatcher.addCallback(this, backPressedCallback)

        if (targetSessionId > 0L) {
            observeBackup(targetSessionId)
        }

        sensorManager = getSystemService(SENSOR_SERVICE) as SensorManager
        val rawSensor = sensorManager.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
        linearAccelerationSensor = if (com.example.focustrace.BuildConfig.DEBUG && FORCE_SENSOR_UNAVAILABLE_FOR_TEST) null else rawSensor

        setupListeners()
        loadSessionData()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_MISSION_FINISHED, missionFinishedOrExited)
        outState.putBoolean(KEY_CHOSEN_SKIP, hasChosenSkip)
        outState.putBoolean(KEY_PHOTO_FINISHED, photoFinishedOrExited)
        outState.putBoolean(KEY_CHOSEN_PHOTO_SKIP, hasChosenPhotoSkip)
        outState.putString(KEY_SHOWN_BACKUP_STATE, shownBackupState)
        outState.putBoolean(KEY_IS_HISTORICAL, isHistoricalView)
    }

    private fun observeBackup(sessionId: Long) {
        lifecycleScope.launch {
            repository.observeBackupState(sessionId).collect { state ->
                if (state == BackupState.NONE || state == BackupState.UPLOADING) {
                    return@collect
                }
                if (state.name == shownBackupState) {
                    return@collect
                }
                shownBackupState = state.name
                when (state) {
                    BackupState.SUCCESS -> {
                        Snackbar.make(binding.root, "Session backed up", Snackbar.LENGTH_SHORT).show()
                    }
                    BackupState.FAILED -> {
                        Snackbar.make(binding.root, "Backup failed", Snackbar.LENGTH_LONG)
                            .setAction("Retry") {
                                shownBackupState = null
                                lifecycleScope.launch {
                                    repository.retryBackup(sessionId)
                                }
                            }
                            .show()
                    }
                    else -> {}
                }
            }
        }
    }

    private fun setupListeners() {
        binding.btnBack.setOnClickListener {
            if (isNavigationAllowed()) {
                finish()
            } else {
                showNavigationBlockedMessage()
            }
        }

        binding.btnSaveReflection.setOnClickListener {
            val reflectionText = binding.etReflection.text?.toString()?.trim().orEmpty()
            val sid = targetSessionId
            if (sid > 0L && reflectionText.isNotBlank()) {
                lifecycleScope.launch {
                    withContext(Dispatchers.IO) {
                        repository.updateSessionReflection(sid, reflectionText)
                    }

                    if (!journalRepo.isSignedIn()) {
                        Toast.makeText(this@FinishActivity, "Saved on this phone. Sign in to add it to your Journal.", Toast.LENGTH_SHORT).show()
                        return@launch
                    }

                    val session = currentSession
                    if (session == null) {
                        Toast.makeText(this@FinishActivity, "Reflection saved", Toast.LENGTH_SHORT).show()
                        return@launch
                    }

                    val existingId = savedPostId ?: session.journalPostId
                    val success: Boolean
                    if (existingId != null) {
                        val ok = withContext(Dispatchers.IO) {
                            journalRepo.updatePost(existingId, reflectionText)
                        }
                        if (ok) {
                            Toast.makeText(this@FinishActivity, "Journal post updated", Toast.LENGTH_SHORT).show()
                            success = true
                        } else {
                            success = false
                        }
                    } else {
                        val focusMins = (session.focusMs / 60000).toInt()
                        val newId = withContext(Dispatchers.IO) {
                            journalRepo.createPost(
                                sessionId = session.id,
                                subject = session.subject,
                                focusMinutes = focusMins,
                                text = reflectionText,
                                sessionStartAt = session.startAt
                            )
                        }
                        if (newId != null) {
                            withContext(Dispatchers.IO) {
                                repository.saveJournalPostId(session.id, newId)
                            }
                            savedPostId = newId
                            Toast.makeText(this@FinishActivity, "Saved to Journal", Toast.LENGTH_SHORT).show()
                            success = true
                        } else {
                            success = false
                        }
                    }

                    if (!success) {
                        Toast.makeText(this@FinishActivity, "Saved on this phone, but couldn't add it to your Journal. Try again.", Toast.LENGTH_SHORT).show()
                    } else {
                        binding.btnSaveReflection.text = "Saved to Journal"
                    }
                }
            } else if (reflectionText.isBlank()) {
                Toast.makeText(this, "Reflection text cannot be blank", Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnAddPhoto.setOnClickListener {
            showPhotoSourceSheet()
        }

        binding.tvSkipPhoto.setOnClickListener {
            savePhotoSkip()
        }

        binding.btnSharePhoto.setOnClickListener {
            val photoUriStr = currentSession?.photoUri ?: return@setOnClickListener
            val uri = Uri.parse(photoUriStr)
            val file = File(uri.path ?: return@setOnClickListener)
            if (!file.exists()) {
                Toast.makeText(this, "Photo file not found", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val contentUri = FileProvider.getUriForFile(this, "${packageName}.fileprovider", file)

            val subject = currentSession?.subject ?: "Study"
            val focusMins = (currentSession?.focusMs ?: 0L) / 60_000L
            val shareText = getString(R.string.share_photo_text, focusMins, subject)

            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "image/jpeg"
                putExtra(Intent.EXTRA_STREAM, contentUri)
                putExtra(Intent.EXTRA_TEXT, shareText)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(shareIntent, "Share Completion Photo"))
        }

        binding.btnDone.setOnClickListener {
            if (isHistoricalView) {
                finish()
            } else {
                if (isNavigationAllowed()) {
                    val intent = Intent(this, MainActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
                    }
                    startActivity(intent)
                    finish()
                } else {
                    showNavigationBlockedMessage()
                }
            }
        }
    }

    private fun loadSessionData() {
        lifecycleScope.launch {
            if (targetSessionId <= 0L) {
                // If not passed in Intent, fetch most recent session
                val recentSessions = withContext(Dispatchers.IO) {
                    repository.getSessionsByPeriod(0L, System.currentTimeMillis())
                }
                val recent = recentSessions.firstOrNull { it.status != "RUNNING" }
                if (recent != null) {
                    targetSessionId = recent.id
                    isHistoricalView = true
                }
            }

            val sid = targetSessionId
            if (sid > 0L) {
                repository.observeSession(sid).collect { detail ->
                    if (detail != null) {
                        bindSessionDetail(detail.session, detail.events.flatMap { it.usages })
                    }
                }
            } else {
                binding.tvHeroSubtext.text = "No session data found"
            }
        }
    }

    private fun formatShortTime(ms: Long): String {
        return com.example.focustrace.ui.report.TimeFormatter.formatDuration(ms)
    }

    private fun formatLongFocusedText(ms: Long): String {
        val totalSecs = (ms.coerceAtLeast(0L)) / 1000L
        if (totalSecs == 0L) return "0 seconds"

        val mins = totalSecs / 60L
        val secs = totalSecs % 60L

        val minPart = when (mins) {
            0L -> null
            1L -> "1 minute"
            else -> "$mins minutes"
        }

        val secPart = when (secs) {
            0L -> null
            1L -> "1 second"
            else -> "$secs seconds"
        }

        return when {
            minPart != null && secPart != null -> "$minPart $secPart"
            minPart != null -> minPart
            secPart != null -> secPart
            else -> "0 seconds"
        }
    }

    private fun bindSessionDetail(
        session: SessionEntity,
        usages: List<com.example.focustrace.data.db.entity.AppUsageEntity>
    ) {
        currentSession = session

        // Calculate total displayed phone usage seconds by summing truncated seconds of each distraction app
        val nonAllowedAppSeconds = usages
            .filter { it.isCounted && !it.isAllowed && it.durationMs > 0L }
            .groupBy { it.packageName }
            .values
            .sumOf { appUsages -> appUsages.sumOf { it.durationMs } / 1000L }

        val dispPhoneMins = nonAllowedAppSeconds / 60L
        val dispPhoneSecs = nonAllowedAppSeconds % 60L

        val isCompleted = session.status == "COMPLETED"
        binding.ivHeroMascot.setImageResource(
            if (isCompleted) R.drawable.ic_trace_finish_stone else R.drawable.ic_trace_distracted_stone
        )

        binding.tvHeroHeading.text = if (isCompleted) "Nice work!" else "Session Ended"
        binding.tvHeroSubtext.text = "You stayed focused for ${formatLongFocusedText(session.focusMs)}."

        binding.tvStatusBadge.text = when (session.status) {
            "COMPLETED" -> "Completed"
            "EARLY_STOP" -> "Early Stopped (${session.stopReason ?: "User choice"})"
            else -> session.status
        }

        val planText = if (!session.plan.isNullOrBlank()) " · Plan: ${session.plan}" else ""
        binding.tvSessionMeta.text = "Subject: ${session.subject}$planText"

        binding.tvMetricFocus.text = formatShortTime(session.focusMs)
        binding.tvMetricChecks.text = session.checkCount.toString()
        binding.tvMetricLongest.text = formatShortTime(session.longestFocusMs)
        binding.tvMetricPhoneUse.text = if (dispPhoneMins > 0L) "${dispPhoneMins}m ${dispPhoneSecs}s" else "${dispPhoneSecs}s"

        // Reflection
        if (!session.reflection.isNullOrBlank()) {
            binding.etReflection.setText(session.reflection)
        } else if (!session.stopMemo.isNullOrBlank()) {
            binding.etReflection.setText(session.stopMemo)
        }

        // F-08 Completion Photo (Only if COMPLETED)
        if (session.status == "COMPLETED") {
            binding.cardPhotoVerification.visibility = View.VISIBLE
            if (session.photoUri == "SKIPPED") {
                hasChosenPhotoSkip = true
                photoFinishedOrExited = true
            } else if (!session.photoUri.isNullOrEmpty()) {
                photoFinishedOrExited = true
            }
            updatePhotoUi(session.photoUri)
        } else {
            binding.cardPhotoVerification.visibility = View.GONE
        }

        // Timeline Summary
        bindTimeline(session, usages)

        // Top Distractions
        bindDistractions(usages)

        // Session Summary
        binding.tvAiSummaryContent.text = if (session.status == "COMPLETED") {
            "You completed your ${formatShortTime(session.focusMs)} session as planned for ${session.subject}."
        } else {
            "Session stopped early (${session.stopReason ?: "User choice"}). Try shorter intervals next time."
        }

        // F-12 Stretching Mission (Only if COMPLETED)
        if (session.status == "COMPLETED") {
            setupStretchMission(session.id)
        } else {
            binding.cardStretchMission.visibility = View.GONE
        }
        updateBackAndNavigationState()
    }

    private fun formatTimelineTime(ms: Long): String {
        val seconds = ms.coerceAtLeast(0L) / 1000L
        return String.format(
            Locale.US,
            "%d:%02d",
            seconds / 60L,
            seconds % 60L
        )
    }

    private fun formatTimelineMinutes(ms: Long): String {
        val minutes = ms.coerceAtLeast(0L) / 60_000.0
        return String.format(Locale.US, "%.1f", minutes)
            .removeSuffix(".0")
    }

    private fun bindTimeline(
        session: SessionEntity,
        usages: List<AppUsageEntity>
    ) {
        val bar = binding.timelineBar
        bar.removeAllViews()

        val start = session.startAt
        val end = session.endAt

        if (end == null || end <= start) {
            bar.visibility = View.GONE
            binding.tvTimelineMiddle.text = ""
            binding.tvTimelineEnd.text = ""
            binding.tvTimelineSummary.text =
                "Timeline is unavailable for this session."
            return
        }

        bar.visibility = View.VISIBLE

        val totalMs = end - start

        binding.tvTimelineMiddle.text = formatTimelineMinutes(totalMs / 2)
        binding.tvTimelineEnd.text = "${formatTimelineMinutes(totalMs)} min"

        val focusColor = Color.parseColor("#88C46A")
        val phoneColor = Color.parseColor("#FFAE8C")

        bar.background = GradientDrawable().apply {
            setColor(focusColor)
            cornerRadius = 8f * resources.displayMetrics.density
        }
        bar.clipToOutline = true

        val borderColor = Color.parseColor("#45593A")
        val borderWidth =
            (1.5f * resources.displayMetrics.density).toInt().coerceAtLeast(1)

        // Draw the outline above the colored segments.
        bar.foreground = GradientDrawable().apply {
            setColor(Color.TRANSPARENT)
            cornerRadius = 8f * resources.displayMetrics.density
            setStroke(borderWidth, borderColor)
        }

        val countedUsages = usages.filter {
            it.isCounted && !it.isAllowed && it.durationMs > 0L
        }

        val intervals = countedUsages.mapNotNull { usage ->
            val intervalStart = maxOf(start, usage.startAt)
            val intervalEnd = minOf(
                end,
                usage.startAt + usage.durationMs
            )

            if (intervalEnd > intervalStart) {
                intervalStart to intervalEnd
            } else {
                null
            }
        }.sortedBy { it.first }

        val merged = mutableListOf<Pair<Long, Long>>()

        for (interval in intervals) {
            val previous = merged.lastOrNull()

            if (previous != null && interval.first <= previous.second) {
                merged[merged.lastIndex] =
                    previous.first to maxOf(previous.second, interval.second)
            } else {
                merged.add(interval)
            }
        }

        fun addSegment(
            segmentStart: Long,
            segmentEnd: Long,
            isPhone: Boolean
        ) {
            if (segmentEnd <= segmentStart) return

            val weight =
                ((segmentEnd - segmentStart).toDouble() / totalMs).toFloat()

            val segment = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    weight
                )

                background = GradientDrawable().apply {
                    setColor(if (isPhone) phoneColor else focusColor)

                    // Outline phone segments without changing their time proportions.
                    if (isPhone) {
                        setStroke(borderWidth, borderColor)
                    }
                }
            }

            if (isPhone) {
                val range =
                    "${formatTimelineTime(segmentStart - start)} – " +
                            formatTimelineTime(segmentEnd - start)

                segment.contentDescription = "Phone use: $range"
                segment.isFocusable = true

                segment.setOnClickListener {
                    val appLines = countedUsages
                        .mapNotNull { usage ->
                            val overlapStart =
                                maxOf(segmentStart, usage.startAt)
                            val overlapEnd = minOf(
                                segmentEnd,
                                usage.startAt + usage.durationMs
                            )

                            if (overlapEnd > overlapStart) {
                                val appName =
                                    usage.appLabel.ifBlank { usage.packageName }

                                "$appName: " +
                                        formatTimelineTime(overlapEnd - overlapStart)
                            } else {
                                null
                            }
                        }
                        .joinToString("\n")

                    MaterialAlertDialogBuilder(this@FinishActivity)
                        .setTitle("Phone use")
                        .setMessage(
                            "Session time: $range\n" +
                                    "Duration: ${
                                        formatTimelineTime(segmentEnd - segmentStart)
                                    }\n\n$appLines"
                        )
                        .setPositiveButton("OK", null)
                        .show()
                }
            }

            bar.addView(segment)
        }

        var cursor = start

        for ((phoneStart, phoneEnd) in merged) {
            addSegment(cursor, phoneStart, isPhone = false)
            addSegment(phoneStart, phoneEnd, isPhone = true)
            cursor = phoneEnd
        }

        addSegment(cursor, end, isPhone = false)

        binding.tvTimelineSummary.text = if (merged.isEmpty()) {
            "No counted phone usage recorded during this session."
        } else {
            "Tap a phone segment to see details."
        }
    }

    private data class AppUsageSummary(
        val packageName: String,
        val appLabel: String,
        val totalMs: Long,
        val seconds: Long
    )

    private fun bindDistractions(usages: List<AppUsageEntity>) {
        val container = binding.layoutDistractions
        container.removeAllViews()

        fun dp(value: Int): Int =
            (value * resources.displayMetrics.density).toInt()

        val textColor = Color.parseColor("#45593A")

        // Group non-allowed distractions by package name
        val allDistractions = usages
            .filter { it.isCounted && !it.isAllowed && it.durationMs > 0L }
            .groupBy { it.packageName }
            .entries
            .map { entry ->
                val appLabel = entry.value.firstOrNull { it.appLabel.isNotBlank() }?.appLabel ?: entry.key
                val totalMs = entry.value.sumOf { it.durationMs }
                AppUsageSummary(
                    packageName = entry.key,
                    appLabel = appLabel,
                    totalMs = totalMs,
                    seconds = totalMs / 1000L
                )
            }
            .sortedWith(compareByDescending<AppUsageSummary> { it.totalMs }.thenByDescending { it.seconds })

        // Group allowed apps by package name
        val allowedApps = usages
            .filter { it.isAllowed && it.durationMs > 0L }
            .groupBy { it.packageName }
            .entries
            .map { entry ->
                val appLabel = entry.value.firstOrNull { it.appLabel.isNotBlank() }?.appLabel ?: entry.key
                val totalMs = entry.value.sumOf { it.durationMs }
                AppUsageSummary(
                    packageName = entry.key,
                    appLabel = appLabel,
                    totalMs = totalMs,
                    seconds = totalMs / 1000L
                )
            }
            .sortedByDescending { it.totalMs }

        if (allDistractions.isEmpty() && allowedApps.isEmpty()) {
            container.addView(
                android.widget.TextView(this).apply {
                    text = "Nothing pulled you away this time."
                    textSize = 13f
                    setTextColor(textColor)
                }
            )
            return
        }

        var rankCounter = 1

        val maxDistractionMs = allDistractions.maxOfOrNull { it.totalMs }?.coerceAtLeast(1L) ?: 1L

        // Render all distraction apps
        allDistractions.forEach { summary ->
            addAppUsageRow(
                container = container,
                rank = rankCounter++,
                packageName = summary.packageName,
                appName = summary.appLabel,
                durationMs = summary.totalMs,
                maxDistractionMs = maxDistractionMs,
                isAllowed = false,
                dp = ::dp,
                textColor = textColor
            )
        }

        // Render all allowed apps
        allowedApps.forEach { summary ->
            addAppUsageRow(
                container = container,
                rank = rankCounter++,
                packageName = summary.packageName,
                appName = summary.appLabel,
                durationMs = summary.totalMs,
                maxDistractionMs = maxDistractionMs,
                isAllowed = true,
                dp = ::dp,
                textColor = textColor
            )
        }
    }

    private fun addAppUsageRow(
        container: LinearLayout,
        rank: Int,
        packageName: String,
        appName: String,
        durationMs: Long,
        maxDistractionMs: Long,
        isAllowed: Boolean,
        dp: (Int) -> Int,
        textColor: Int
    ) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL

            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )

            setPadding(0, dp(10), 0, dp(10))
        }

        val rankView = android.widget.TextView(this).apply {
            text = rank.toString()
            textSize = 14f
            setTextColor(if (isAllowed) Color.parseColor("#555555") else textColor)
            gravity = android.view.Gravity.CENTER

            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (isAllowed) Color.parseColor("#E0E0E0") else Color.parseColor("#FFAE8C"))
            }

            layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
        }

        val iconView = android.widget.ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                dp(40),
                dp(40)
            ).apply {
                marginStart = dp(12)
                marginEnd = dp(12)
            }

            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        val appIcon = try {
            packageManager.getApplicationIcon(packageName)
        } catch (e: android.content.pm.PackageManager.NameNotFoundException) {
            packageManager.defaultActivityIcon
        }

        iconView.setImageDrawable(appIcon)

        val textColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
            )
        }

        val nameView = android.widget.TextView(this).apply {
            text = appName
            textSize = 16f
            setTextColor(textColor)
            setTypeface(null, android.graphics.Typeface.BOLD)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }

        val durationView = android.widget.TextView(this).apply {
            text = if (isAllowed) {
                "${formatTimelineTime(durationMs)} · not counted"
            } else {
                formatTimelineTime(durationMs)
            }
            textSize = 13f
            setTextColor(if (isAllowed) Color.parseColor("#777777") else textColor)

            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(4)
            }
        }

        textColumn.addView(nameView)
        textColumn.addView(durationView)

        row.addView(rankView)
        row.addView(iconView)
        row.addView(textColumn)

        if (!isAllowed) {
            val trackWidthDp = 72
            val fillRatio = (durationMs.toDouble() / maxDistractionMs).coerceIn(0.1, 1.0)
            val fillWidthDp = (trackWidthDp * fillRatio).toInt().coerceAtLeast(6)

            val barTrack = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(dp(trackWidthDp), dp(8)).apply {
                    marginStart = dp(8)
                    marginEnd = dp(8)
                }
                background = GradientDrawable().apply {
                    cornerRadius = dp(4).toFloat()
                    setColor(Color.parseColor("#C2E3A4"))
                }
                clipToOutline = true

                val barFill = View(this@FinishActivity).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(fillWidthDp), LinearLayout.LayoutParams.MATCH_PARENT)
                    background = GradientDrawable().apply {
                        cornerRadius = dp(4).toFloat()
                        setColor(Color.parseColor("#FFAE8C"))
                    }
                }
                addView(barFill)
            }
            row.addView(barTrack)
        } else {
            val barIndicator = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(50), dp(8)).apply {
                    marginStart = dp(8)
                    marginEnd = dp(8)
                }
                background = GradientDrawable().apply {
                    cornerRadius = dp(4).toFloat()
                    setColor(Color.parseColor("#D8E5D0"))
                }
            }
            row.addView(barIndicator)
        }

        if (isAllowed) {
            val allowedBadge = android.widget.TextView(this).apply {
                text = "Allowed"
                textSize = 12f
                setTextColor(textColor)
                setTypeface(null, android.graphics.Typeface.BOLD)
                setPadding(dp(10), dp(4), dp(10), dp(4))

                background = GradientDrawable().apply {
                    cornerRadius = dp(12).toFloat()
                    setColor(Color.parseColor("#E2E7DE"))
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginStart = dp(4)
                }
            }
            row.addView(allowedBadge)
        }

        container.addView(row)
    }

    override fun onResume() {
        super.onResume()
        if (!isHistoricalView) {
            stretchDetector?.resume()
            if (stretchDetector?.missionState == StretchMotionDetector.MissionState.IN_PROGRESS) {
                linearAccelerationSensor?.let { sensor ->
                    sensorManager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME)
                }
                stretchHandler.removeCallbacks(stretchTimerRunnable)
                stretchHandler.post(stretchTimerRunnable)
            }
        }
    }

    override fun onPause() {
        super.onPause()
        stretchDetector?.pause()
        sensorManager.unregisterListener(this)
        stretchHandler.removeCallbacks(stretchTimerRunnable)
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type != Sensor.TYPE_LINEAR_ACCELERATION) return
        stretchDetector?.processSensorEvent(event.values[0], event.values[1], event.values[2])
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    private fun setupStretchMission(sessionId: Long) {
        if (isStretchInitialized) return
        isStretchInitialized = true

        lifecycleScope.launch {
            val existing = withContext(Dispatchers.IO) {
                repository.getStretchMission(sessionId)
            }
            if (existing != null) {
                binding.cardStretchMission.visibility = View.VISIBLE
                lastVibratedCount = existing.doneReps
                binding.tvStretchCount.text = "${existing.doneReps} / ${existing.targetReps}"
                binding.progressStretch.progress = existing.doneReps
                binding.tvStretchStatus.text = "Result: ${existing.result}"
                binding.btnStartStretch.text = when (existing.result) {
                    "SUCCESS" -> "Mission Completed"
                    "SKIPPED" -> "Mission Skipped"
                    "FAILED" -> "Mission Failed"
                    else -> "Mission Ended"
                }
                binding.btnStartStretch.isEnabled = false
                binding.tvSkipStretch.visibility = View.GONE
                missionFinishedOrExited = true
                updateBackAndNavigationState()
                return@launch
            }

            if (isHistoricalView) {
                binding.cardStretchMission.visibility = View.GONE
                return@launch
            }
            binding.cardStretchMission.visibility = View.VISIBLE
            updateStretchUi(StretchMotionDetector.MissionState.NOT_STARTED, 0, 0L, 0f)
            updateBackAndNavigationState()
            if (linearAccelerationSensor == null) {
                binding.tvStretchStatus.text = "This device does not support the stretching mission."
                binding.btnStartStretch.isEnabled = false
                binding.tvSkipStretch.isEnabled = true
            }
        }

        if (isHistoricalView) return

        stretchDetector = StretchMotionDetector(
            targetCount = 10,
            totalTimeMs = 60000L
        ) { state, count, remainingMs, magnitude ->
            updateStretchUi(state, count, remainingMs, magnitude)
        }

        binding.btnStartStretch.setOnClickListener {
            if (linearAccelerationSensor == null) {
                Toast.makeText(this, "This device does not support the stretching mission.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            lastVibratedCount = 0
            stretchDetector?.startMission()
            stretchHandler.removeCallbacks(stretchTimerRunnable)
            stretchHandler.post(stretchTimerRunnable)
            linearAccelerationSensor?.let { sensor ->
                sensorManager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME)
            }
        }

        binding.tvSkipStretch.setOnClickListener {
            lastVibratedCount = stretchDetector?.count ?: 0
            stretchDetector?.skipMission()
            stretchHandler.removeCallbacks(stretchTimerRunnable)
            sensorManager.unregisterListener(this)
            hasChosenSkip = true
            missionFinishedOrExited = true
            updateBackAndNavigationState()

            lifecycleScope.launch {
                withContext(Dispatchers.IO) {
                    val existing = repository.getStretchMission(sessionId)
                    if (existing == null) {
                        repository.saveStretchMission(
                            StretchMissionEntity(
                                sessionId = sessionId,
                                startedAt = System.currentTimeMillis() - 60_000L,
                                endedAt = System.currentTimeMillis(),
                                targetReps = 10,
                                doneReps = stretchDetector?.count ?: 0,
                                result = "SKIPPED"
                            )
                        )
                    }
                }
                updateStretchUi(StretchMotionDetector.MissionState.SKIPPED, stretchDetector?.count ?: 0, 0L, 0f)
                binding.btnStartStretch.isEnabled = false
                binding.tvSkipStretch.isEnabled = false
            }
        }
    }

    private fun updateStretchUi(
        state: StretchMotionDetector.MissionState,
        count: Int,
        remainingMs: Long,
        magnitude: Float
    ) {
        if (count in (lastVibratedCount + 1)..10) {
            if (state == StretchMotionDetector.MissionState.IN_PROGRESS || state == StretchMotionDetector.MissionState.SUCCESS) {
                vibrateShort()
            }
            lastVibratedCount = count
        }

        binding.tvStretchCount.text = "$count / 10"
        binding.progressStretch.progress = count

        val statusText = when (state) {
            StretchMotionDetector.MissionState.NOT_STARTED -> {
                binding.btnStartStretch.text = "Start stretching"
                binding.btnStartStretch.isEnabled = true
                "⏱ Ready to start · counted with the accelerometer"
            }
            StretchMotionDetector.MissionState.IN_PROGRESS -> {
                binding.btnStartStretch.text = "Stretching in progress..."
                binding.btnStartStretch.isEnabled = false
                val secs = remainingMs / 1000L
                val mins = secs / 60
                val remSecs = secs % 60
                String.format("⏱ %d:%02d left · counted with the accelerometer", mins, remSecs)
            }
            StretchMotionDetector.MissionState.SUCCESS -> {
                stretchHandler.removeCallbacks(stretchTimerRunnable)
                sensorManager.unregisterListener(this)
                saveStretchResult(targetSessionId, "SUCCESS", count)
                missionFinishedOrExited = true
                updateBackAndNavigationState()
                binding.btnStartStretch.text = "Mission Completed"
                binding.btnStartStretch.isEnabled = false
                binding.tvSkipStretch.isEnabled = false
                "🎉 MISSION SUCCESS!"
            }
            StretchMotionDetector.MissionState.FAILED -> {
                stretchHandler.removeCallbacks(stretchTimerRunnable)
                sensorManager.unregisterListener(this)
                saveStretchResult(targetSessionId, "FAILED", count)
                missionFinishedOrExited = true
                updateBackAndNavigationState()
                binding.btnStartStretch.text = "Mission Failed"
                binding.btnStartStretch.isEnabled = false
                binding.tvSkipStretch.isEnabled = false
                "❌ MISSION FAILED (Time Limit)"
            }
            StretchMotionDetector.MissionState.SKIPPED -> {
                missionFinishedOrExited = true
                updateBackAndNavigationState()
                binding.btnStartStretch.text = "Mission Skipped"
                binding.btnStartStretch.isEnabled = false
                binding.tvSkipStretch.isEnabled = false
                "⏭ MISSION SKIPPED"
            }
        }
        binding.tvStretchStatus.text = statusText
    }

    private fun saveStretchResult(sessionId: Long, result: String, doneReps: Int) {
        if (sessionId <= 0L) return
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                val existing = repository.getStretchMission(sessionId)
                if (existing == null) {
                    repository.saveStretchMission(
                        StretchMissionEntity(
                            sessionId = sessionId,
                            startedAt = System.currentTimeMillis() - 60_000L,
                            endedAt = System.currentTimeMillis(),
                            targetReps = 10,
                            doneReps = doneReps,
                            result = result
                        )
                    )
                }
            }
        }
    }

    private fun isPhotoDecided(): Boolean {
        if (binding.cardPhotoVerification.visibility != View.VISIBLE) {
            return true
        }
        return photoFinishedOrExited || hasChosenPhotoSkip
    }

    private fun isStretchDecided(): Boolean {
        if (binding.cardStretchMission.visibility != View.VISIBLE) {
            return true
        }
        return missionFinishedOrExited || hasChosenSkip
    }

    private fun isNavigationAllowed(): Boolean {
        if (isHistoricalView) {
            return true
        }
        return isStretchDecided() && isPhotoDecided()
    }

    private fun showNavigationBlockedMessage() {
        val stretchNeeded = !isStretchDecided()
        val photoNeeded = !isPhotoDecided()
        val msg = when {
            stretchNeeded && photoNeeded -> "Complete or skip stretching, and add a photo or skip it first."
            stretchNeeded -> "Please complete or skip the stretching mission first."
            photoNeeded -> "Add a photo or skip it first."
            else -> "Please complete all requirements first."
        }
        Snackbar.make(binding.root, msg, Snackbar.LENGTH_SHORT).show()
    }

    private fun updateBackAndNavigationState() {
        val allowed = isNavigationAllowed()
        if (::backPressedCallback.isInitialized) {
            backPressedCallback.isEnabled = !allowed
        }
    }
}
