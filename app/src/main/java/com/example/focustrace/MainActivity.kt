package com.example.focustrace

import android.Manifest
import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.example.focustrace.ai.AiInsightService
import com.example.focustrace.ai.RoomAiFocusInputBuilder
import com.example.focustrace.data.model.PeriodType
import com.example.focustrace.data.repo.ReportRepository
import com.example.focustrace.databinding.ActivityMainBinding
import com.example.focustrace.databinding.BottomSheetProfileBinding
import com.example.focustrace.detection.EarphoneSuggestionPrefs
import com.example.focustrace.detection.FocusService
import com.example.focustrace.detection.UsageStatsHelper
import com.example.focustrace.domain.StoneGrowth
import com.example.focustrace.ui.AiInsightTestActivity
import com.example.focustrace.ui.BottomNavHelper
import com.example.focustrace.ui.PermissionHelper
import com.example.focustrace.ui.PrepareActivity
import com.example.focustrace.ui.ReportActivity
import com.example.focustrace.ui.SessionActivity
import com.example.focustrace.ui.UsagePermissionActivity
import com.example.focustrace.ui.report.FocusBarChartBinder
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val zoneId: ZoneId = ZoneId.systemDefault()
    private val permissionHelper = PermissionHelper(this)

    private val reportRepo: ReportRepository by lazy {
        reportRepository
    }

    private val aiInsightService by lazy {
        AiInsightService()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (isTaskRoot()) {
                    moveTaskToBack(true)
                } else {
                    finish()
                }
            }
        })

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.mainRoot) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, 0)
            insets
        }

        setupHeaderAndGreeting()
        setupClickListeners()
        observeStoneGrowth()
    }

    private fun observeStoneGrowth() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                // Update text on every total change
                launch {
                    sessionRepository.observeTotalFocusMs().collect { totalMs ->
                        val level = StoneGrowth.levelFor(totalMs)
                        val hours = totalMs / 3_600_000L
                        val minutes = (totalMs % 3_600_000L) / 60_000L
                        val nextAt = StoneGrowth.nextLevelAtMs(level)
                        if (nextAt != null) {
                            val nextHours = nextAt / 3_600_000L
                            binding.tvStoneProgress.text = getString(R.string.stone_progress_format, hours, minutes, nextHours)
                        } else {
                            binding.tvStoneProgress.text = getString(R.string.stone_fully_grown_format, hours, minutes)
                        }
                    }
                }

                // Update image and check level-up with distinctUntilChanged on level
                launch {
                    val prefs = getSharedPreferences("focustrace_prefs", MODE_PRIVATE)
                    sessionRepository.observeTotalFocusMs()
                        .map { StoneGrowth.levelFor(it) }
                        .distinctUntilChanged()
                        .collect { level ->
                            val drawableRes = when (level) {
                                0 -> R.drawable.stone_grow_0
                                1 -> R.drawable.stone_grow_1
                                2 -> R.drawable.stone_grow_2
                                else -> R.drawable.stone_grow_3
                            }
                            binding.ivMascot.setImageResource(drawableRes)

                            val savedLevel = prefs.getInt("pref_last_stone_level", -1)
                            if (savedLevel == -1) {
                                prefs.edit().putInt("pref_last_stone_level", level).apply()
                            } else if (level > savedLevel) {
                                prefs.edit().putInt("pref_last_stone_level", level).apply()
                                binding.ivMascot.animate()
                                    .scaleX(1.15f)
                                    .scaleY(1.15f)
                                    .setDuration(150)
                                    .withEndAction {
                                        binding.ivMascot.animate()
                                            .scaleX(1.0f)
                                            .scaleY(1.0f)
                                            .setDuration(150)
                                            .start()
                                    }
                                    .start()

                                Snackbar.make(binding.mainRoot, getString(R.string.stone_grow_celebration), Snackbar.LENGTH_LONG).show()
                            }
                        }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        checkRunningSession()
        val now = System.currentTimeMillis()
        lifecycleScope.launch {
            val lastSync = withContext(Dispatchers.IO) { sessionRepository.getLastSyncTime() }
            if (now - lastSync > 60_000L) {
                withContext(Dispatchers.IO) { sessionRepository.updateLastSyncTime(now) }
                sessionRepository.launchSync()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        setupHeaderAndGreeting()
        loadTodaySummary()
        loadWeeklyProgress()
        loadAiRecommendation()
    }

    private fun checkRunningSession() {
        lifecycleScope.launch {
            val runningSession = sessionRepository.observeRunningSession().firstOrNull()
            if (runningSession != null) {
                FocusService.startService(
                    context = this@MainActivity,
                    sessionId = runningSession.id,
                    goalMinutes = runningSession.goalMinutes
                )
                val intent = Intent(this@MainActivity, SessionActivity::class.java).apply {
                    putExtra(SessionActivity.EXTRA_SESSION_ID, runningSession.id)
                }
                startActivity(intent)
                finish()
            }
        }
    }

    private fun setupHeaderAndGreeting() {
        val now = LocalTime.now(zoneId)
        val greetingStr = when (now.hour) {
            in 5..11 -> "Good morning"
            in 12..17 -> "Good afternoon"
            else -> "Good evening"
        }
        binding.tvGreeting.text = greetingStr

        val todayDate = LocalDate.now(zoneId)
        val dateFormatter = DateTimeFormatter.ofPattern("EEEE, MMMM d, yyyy", Locale.ENGLISH)
        binding.tvCurrentDate.text = todayDate.format(dateFormatter)

        val email = authRepository.currentUserEmail()
        if (email != null) {
            val initial = email.substringBefore("@").take(1).uppercase()
            binding.tvHeaderAvatarInitial.text = initial
        }
    }

    private fun setupClickListeners() {
        binding.btnProfile.setOnClickListener {
            showProfileBottomSheet()
        }

        binding.btnStartFocus.setOnClickListener {
            if (UsageStatsHelper.hasUsageStatsPermission(this)) {
                startActivity(Intent(this, PrepareActivity::class.java))
            } else {
                startActivity(Intent(this, UsagePermissionActivity::class.java))
            }
        }

        binding.btnAiInsightCard.setOnClickListener {
            startActivity(Intent(this, AiInsightTestActivity::class.java))
        }

        BottomNavHelper.setup(this, binding.bottomNav, BottomNavHelper.Tab.HOME)
    }

    private fun loadTodaySummary() {
        lifecycleScope.launch {
            try {
                val today = LocalDate.now(zoneId)
                val startOfDay = today.atStartOfDay(zoneId).toInstant().toEpochMilli()
                val endOfDay = today.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli() - 1

                val report = withContext(Dispatchers.IO) {
                    reportRepo.getReport(PeriodType.DAY, startOfDay, endOfDay, zoneId)
                }

                val totalMinutes = report.summary.totalFocusMs / 60000
                val hours = totalMinutes / 60
                val mins = totalMinutes % 60
                val formattedFocusTime = if (hours > 0L) "${hours}h ${mins}m" else "${mins}m"

                binding.tvTodayFocusTotal.text = formattedFocusTime
                binding.tvTodayCheckCount.text = report.summary.totalCheckCount.toString()

                val longestMins = report.summary.longestFocusMs / 60000
                binding.tvTodayLongestFocus.text = "${longestMins} min"
            } catch (e: Exception) {
                // Fallback on error
                binding.tvTodayFocusTotal.text = "0m"
                binding.tvTodayCheckCount.text = "0"
                binding.tvTodayLongestFocus.text = "0 min"
            }
        }
    }

    private fun loadWeeklyProgress() {
        lifecycleScope.launch {
            try {
                val today = LocalDate.now(zoneId)
                val startOfWeek = today.minusDays(6).atStartOfDay(zoneId).toInstant().toEpochMilli()
                val endOfWeek = today.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli() - 1

                val report = withContext(Dispatchers.IO) {
                    reportRepo.getReport(PeriodType.WEEK, startOfWeek, endOfWeek, zoneId)
                }

                val totalMinutes = report.summary.totalFocusMs / 60000
                val hours = totalMinutes / 60
                val mins = totalMinutes % 60
                binding.tvWeeklyTotal.text = "${hours}h ${mins}m"

                FocusBarChartBinder.bindChart(binding.chartWeeklyFocus, report.dailyStats)

                val startLabel = today.minusDays(6).format(DateTimeFormatter.ofPattern("MMM d", Locale.ENGLISH))
                val endLabel = today.format(DateTimeFormatter.ofPattern("d", Locale.ENGLISH))
                binding.tvWeeklyChartSubtext.text = "$startLabel–$endLabel · focus minutes per day"
            } catch (e: Exception) {
                binding.tvWeeklyTotal.text = "0h 0m"
            }
        }
    }

    private fun loadAiRecommendation() {
        lifecycleScope.launch {
            try {
                val sessions = withContext(Dispatchers.IO) {
                    sessionRepository.getSessionsByPeriod(0L, System.currentTimeMillis())
                }
                val input = RoomAiFocusInputBuilder.buildFromSessions(sessions)
                val insight = aiInsightService.generateInsights(input)

                binding.tvRecommendedDuration.text = "Recommended: ${insight.recommendedDurationMinutes}-min session"

                if (insight.insights.isNotEmpty()) {
                    binding.tvAiInsightRecommendation.text = insight.insights[0]
                    if (insight.insights.size > 1) {
                        binding.tvAiInsightSupporting.text = insight.insights[1]
                    }
                }
            } catch (e: Exception) {
                binding.tvRecommendedDuration.text = "Recommended: 45-min session"
            }
        }
    }

    private fun showProfileBottomSheet() {
        val dialog = BottomSheetDialog(this)
        val sheetBinding = BottomSheetProfileBinding.inflate(layoutInflater)
        dialog.setContentView(sheetBinding.root)

        val email = authRepository.currentUserEmail()
        if (email != null) {
            val name = email.substringBefore("@")
            sheetBinding.tvProfileEmail.text = email
            sheetBinding.tvProfileName.text = name
            sheetBinding.tvProfileAvatar.text = name.take(1).uppercase()
        } else {
            // Existing profile info (or guest default)
            sheetBinding.tvProfileName.text = "Maya"
            sheetBinding.tvProfileEmail.text = "maya@example.com"
            sheetBinding.tvProfileAvatar.text = "M"
        }

        sheetBinding.tvSignOutLabel.text = "Sign out"

        val isEnabled = EarphoneSuggestionPrefs.isEnabled(this)
        var isProgrammaticUpdate = true
        sheetBinding.switchEarphoneSuggestion.isChecked = isEnabled
        isProgrammaticUpdate = false

        sheetBinding.btnProfileEarphoneSuggestion.setOnClickListener {
            sheetBinding.switchEarphoneSuggestion.toggle()
        }

        sheetBinding.switchEarphoneSuggestion.setOnCheckedChangeListener { _, isChecked ->
            if (isProgrammaticUpdate) return@setOnCheckedChangeListener
            if (isChecked) {
                permissionHelper.request(
                    listOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.POST_NOTIFICATIONS)
                ) { result ->
                    val btGranted = result[Manifest.permission.BLUETOOTH_CONNECT] != false
                    val notifGranted = result[Manifest.permission.POST_NOTIFICATIONS] != false

                    if (!btGranted || !notifGranted) {
                        isProgrammaticUpdate = true
                        sheetBinding.switchEarphoneSuggestion.isChecked = false
                        isProgrammaticUpdate = false
                        EarphoneSuggestionPrefs.setEnabled(this, false)
                    } else {
                        EarphoneSuggestionPrefs.setEnabled(this, true)
                    }
                }
            } else {
                EarphoneSuggestionPrefs.setEnabled(this, false)
            }
        }

        sheetBinding.btnProfilePermissions.setOnClickListener {
            dialog.dismiss()
            startActivity(Intent(this, UsagePermissionActivity::class.java))
        }

        val showDebug = com.example.focustrace.BuildConfig.DEBUG
        sheetBinding.btnLoadDemoData.visibility = if (showDebug) View.VISIBLE else View.GONE
        sheetBinding.dividerLoadDemo.visibility = if (showDebug) View.VISIBLE else View.GONE
        sheetBinding.btnClearDemoData.visibility = if (showDebug) View.VISIBLE else View.GONE
        sheetBinding.dividerClearDemo.visibility = if (showDebug) View.VISIBLE else View.GONE

        sheetBinding.btnLoadDemoData.setOnClickListener {
            dialog.dismiss()
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                com.example.focustrace.sample.DemoDataSeeder.loadDemoData(this@MainActivity)
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    com.google.android.material.snackbar.Snackbar.make(
                        binding.root,
                        "Demo data loaded",
                        com.google.android.material.snackbar.Snackbar.LENGTH_SHORT
                    ).show()
                }
            }
        }

        sheetBinding.btnClearDemoData.setOnClickListener {
            dialog.dismiss()
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                com.example.focustrace.sample.DemoDataSeeder.clearDemoData(this@MainActivity)
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    com.google.android.material.snackbar.Snackbar.make(
                        binding.root,
                        "Demo data cleared",
                        com.google.android.material.snackbar.Snackbar.LENGTH_SHORT
                    ).show()
                }
            }
        }

        sheetBinding.btnProfileSignOut.setOnClickListener {
            dialog.dismiss()
            lifecycleScope.launch {
                val running = withContext(Dispatchers.IO) {
                    (application as? FocusTraceApp)?.database?.sessionDao()?.getRunningSession()
                }
                if (running != null) {
                    Snackbar.make(binding.root, getString(R.string.sign_out_running_session_error), Snackbar.LENGTH_SHORT).show()
                    return@launch
                }

                com.google.android.material.dialog.MaterialAlertDialogBuilder(this@MainActivity)
                    .setMessage(R.string.sign_out_dialog_message)
                    .setPositiveButton(R.string.sign_out_confirm) { _, _ ->
                        lifecycleScope.launch {
                            val success = kotlinx.coroutines.withTimeoutOrNull(15_000L) {
                                sessionRepository.syncWithBackup()
                            } ?: false

                            if (!success) {
                                com.google.android.material.dialog.MaterialAlertDialogBuilder(this@MainActivity)
                                    .setMessage(R.string.sign_out_sync_failed_message)
                                    .setPositiveButton(R.string.sign_out_anyway) { _, _ ->
                                        performSignOut()
                                    }
                                    .setNegativeButton(R.string.cancel, null)
                                    .show()
                            } else {
                                performSignOut()
                            }
                        }
                    }
                    .setNegativeButton(R.string.cancel, null)
                    .show()
            }
        }

        dialog.show()
    }

    private fun performSignOut() {
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                sessionRepository.clearLocalAccountData()
                authRepository.signOut()
            }
            val intent = Intent(this@MainActivity, com.example.focustrace.ui.LoginActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            }
            startActivity(intent)
            finish()
        }
    }
}
