package com.example.focustrace.ui

import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.example.focustrace.ai.AiInsightService
import com.example.focustrace.ai.RoomAiFocusInputBuilder
import com.example.focustrace.data.db.AppDatabase
import com.example.focustrace.databinding.ActivityAiInsightTestBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AiInsightTestActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAiInsightTestBinding
    private val aiService by lazy { AiInsightService() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        binding = ActivityAiInsightTestBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.aiInsightRoot) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }

        setupListeners()
        runInsightGeneration()
    }

    private fun setupListeners() {
        binding.btnBack.setOnClickListener {
            finish()
        }

        binding.btnStartFocusInsight.setOnClickListener {
            val goalMins = binding.btnStartFocusInsight.tag as? Int ?: 25
            val intent = Intent(this, PrepareActivity::class.java).apply {
                putExtra("extra_goal_minutes", goalMins)
            }
            startActivity(intent)
        }
    }

    private fun runInsightGeneration() {
        binding.progressLoading.visibility = View.VISIBLE
        binding.layoutInsufficientData.visibility = View.GONE
        binding.layoutInsightContent.visibility = View.GONE

        lifecycleScope.launch {
            try {
                val input = withContext(Dispatchers.IO) {
                    val dao = AppDatabase.get(applicationContext).sessionDao()
                    RoomAiFocusInputBuilder.buildFromDao(dao)
                }
                val result = aiService.generateInsights(input, forceFallback = false)

                binding.progressLoading.visibility = View.GONE

                if (result.source == "INSUFFICIENT_DATA") {
                    binding.layoutInsufficientData.visibility = View.VISIBLE
                    binding.layoutInsightContent.visibility = View.GONE

                    binding.tvFocusTimeProgress.text = "Focus time: ${result.actualFocusMinutes} / 40 min"
                    binding.tvSessionCountProgress.text = "Focus sessions: ${result.actualSessionsCount} / 3"

                    binding.btnStartFocusInsufficient.setOnClickListener {
                        startActivity(Intent(this@AiInsightTestActivity, PrepareActivity::class.java))
                    }
                } else {
                    binding.layoutInsufficientData.visibility = View.GONE
                    binding.layoutInsightContent.visibility = View.VISIBLE

                    if (result.source == "AI") {
                        binding.tvInsightSourceBadge.text = "AI-powered insights"
                        binding.tvInsightSubtitle.text = "Based on your recent focus history"
                    } else {
                        binding.tvInsightSourceBadge.text = "Basic Insights"
                        binding.tvInsightSubtitle.text = "AI insights are temporarily unavailable. Showing insights based on your focus history."
                    }

                    binding.tvRecommendedDurationChip.text = "${result.recommendedDurationMinutes} min duration"

                    if (result.insights.isNotEmpty()) {
                        binding.tvRecommendedStep.text = result.insights[0]
                        if (result.insights.size > 1) {
                            binding.tvSupportingInsight.text = result.insights[1]
                        }
                        if (result.insights.size > 2) {
                            binding.tvCompletionObservation.text = result.insights[2]
                        }
                    }

                    val buttonText = "Start ${result.recommendedDurationMinutes}-Min Session"
                    binding.tvStartSessionButtonText.text = buttonText
                    binding.btnStartFocusInsight.tag = result.recommendedDurationMinutes
                }
            } catch (e: Exception) {
                binding.progressLoading.visibility = View.GONE
                binding.layoutInsufficientData.visibility = View.VISIBLE
                binding.layoutInsightContent.visibility = View.GONE
            }
        }
    }
}
