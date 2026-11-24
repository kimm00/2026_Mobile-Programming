package com.example.focustrace.ui

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.focustrace.MainActivity
import com.example.focustrace.data.model.JournalPost
import com.example.focustrace.data.repo.JournalRepository
import com.example.focustrace.data.repo.SessionRepository
import com.example.focustrace.databinding.ActivityJournalBinding
import com.example.focustrace.databinding.DialogWriteReflectionBinding
import com.example.focustrace.databinding.ItemJournalCardBinding
import com.example.focustrace.journalRepository
import com.example.focustrace.sessionRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

class JournalActivity : AppCompatActivity() {

    private lateinit var binding: ActivityJournalBinding
    private val journalRepo: JournalRepository by lazy { journalRepository }
    private val repository: SessionRepository by lazy { sessionRepository }
    private val zoneId = ZoneId.systemDefault()

    private var posts = listOf<JournalPost>()
    private lateinit var journalAdapter: JournalAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        binding = ActivityJournalBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.journalRoot) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }

        setupRecyclerView()
        setupListeners()
    }

    override fun onResume() {
        super.onResume()
        loadReflections()
    }

    private fun setupRecyclerView() {
        journalAdapter = JournalAdapter(
            onItemClick = { post -> showReflectionDetailDialog(post) }
        )
        binding.rvReflections.apply {
            layoutManager = LinearLayoutManager(this@JournalActivity)
            adapter = journalAdapter
        }
    }

    private fun setupListeners() {
        binding.btnWriteReflection.setOnClickListener {
            showWriteReflectionDialog()
        }

        binding.btnNavHome.setOnClickListener {
            startActivity(Intent(this, MainActivity::class.java))
            finish()
        }

        binding.btnNavReport.setOnClickListener {
            startActivity(Intent(this, ReportActivity::class.java))
            finish()
        }

        binding.btnNavJournal.setOnClickListener {
            // Already on Journal
        }
    }

    private fun loadReflections() {
        lifecycleScope.launch {
            if (!journalRepo.isSignedIn()) {
                binding.layoutEmptyState.visibility = View.VISIBLE
                binding.rvReflections.visibility = View.GONE
                Toast.makeText(this@JournalActivity, "Sign in to use your Journal", Toast.LENGTH_SHORT).show()
                return@launch
            }

            val result = withContext(Dispatchers.IO) {
                journalRepo.getMyPosts()?.sortedByDescending { it.sessionStartAt ?: it.createdAt }
            }

            if (result == null) {
                binding.layoutEmptyState.visibility = View.VISIBLE
                binding.rvReflections.visibility = View.GONE
                Toast.makeText(this@JournalActivity, "Couldn't load your Journal", Toast.LENGTH_SHORT).show()
            } else {
                posts = result
                if (result.isEmpty()) {
                    binding.layoutEmptyState.visibility = View.VISIBLE
                    binding.rvReflections.visibility = View.GONE
                } else {
                    binding.layoutEmptyState.visibility = View.GONE
                    binding.rvReflections.visibility = View.VISIBLE
                    journalAdapter.submitList(result)
                }
            }
        }
    }

    private fun showWriteReflectionDialog() {
        if (!journalRepo.isSignedIn()) {
            Toast.makeText(this@JournalActivity, "Sign in to use your Journal", Toast.LENGTH_SHORT).show()
            return
        }

        lifecycleScope.launch {
            val sevenDaysAgo = System.currentTimeMillis() - 7L * 24 * 60 * 60 * 1000
            val candidates = withContext(Dispatchers.IO) {
                repository.getSessionsByPeriod(sevenDaysAgo, Long.MAX_VALUE)
                    .filter { it.journalPostId == null }
                    .sortedByDescending { it.startAt }
            }

            if (candidates.isEmpty()) {
                Toast.makeText(this@JournalActivity, "No sessions from the last 7 days to write about", Toast.LENGTH_SHORT).show()
                return@launch
            }

            val dialogBinding = DialogWriteReflectionBinding.inflate(layoutInflater)
            dialogBinding.tvDialogSubtitle.text = "Choose a session"
            dialogBinding.layoutSessionPicker.visibility = View.VISIBLE

            val formatter = DateTimeFormatter.ofPattern("MMM d, HH:mm", Locale.ENGLISH)
            val labels = candidates.map { session ->
                val timeStr = formatter.format(Instant.ofEpochMilli(session.startAt).atZone(zoneId))
                "${session.subject} · $timeStr"
            }

            dialogBinding.spinnerSession.adapter = android.widget.ArrayAdapter(
                this@JournalActivity,
                android.R.layout.simple_spinner_dropdown_item,
                labels
            )

            AlertDialog.Builder(this@JournalActivity)
                .setView(dialogBinding.root)
                .setPositiveButton("Save") { _, _ ->
                    val text = dialogBinding.etReflection.text?.toString()?.trim().orEmpty()
                    if (text.isNotBlank()) {
                        val selected = candidates[dialogBinding.spinnerSession.selectedItemPosition]
                        lifecycleScope.launch {
                            val focusMins = (selected.focusMs / 60000).toInt()
                            val postId = withContext(Dispatchers.IO) {
                                journalRepo.createPost(
                                    sessionId = selected.id,
                                    subject = selected.subject,
                                    focusMinutes = focusMins,
                                    text = text,
                                    sessionStartAt = selected.startAt
                                )
                            }
                            if (postId != null) {
                                withContext(Dispatchers.IO) {
                                    repository.saveJournalPostId(selected.id, postId)
                                }
                                Toast.makeText(this@JournalActivity, "Reflection saved", Toast.LENGTH_SHORT).show()
                            } else {
                                Toast.makeText(this@JournalActivity, "Couldn't save. Try again.", Toast.LENGTH_SHORT).show()
                            }
                            loadReflections()
                        }
                    }
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }

    private fun showReflectionDetailDialog(post: JournalPost) {
        val postDate = post.sessionStartAt ?: post.createdAt
        val dateStr = DateTimeFormatter.ofPattern("EEEE, MMMM d, yyyy", Locale.ENGLISH)
            .format(Instant.ofEpochMilli(postDate).atZone(zoneId).toLocalDate())
        val text = post.text

        AlertDialog.Builder(this)
            .setTitle(post.subject)
            .setMessage("$dateStr\n\nReflection:\n$text")
            .setPositiveButton("OK", null)
            .setNegativeButton("Edit") { _, _ ->
                showEditReflectionDialog(post)
            }
            .setNeutralButton("Delete") { _, _ ->
                showDeleteConfirmDialog(post)
            }
            .show()
    }

    private fun showEditReflectionDialog(post: JournalPost) {
        val dialogBinding = DialogWriteReflectionBinding.inflate(layoutInflater)
        dialogBinding.tvDialogTitle.text = "Edit reflection"
        dialogBinding.tvDialogSubtitle.text = "Session: ${post.subject}"
        dialogBinding.etReflection.setText(post.text)

        AlertDialog.Builder(this)
            .setView(dialogBinding.root)
            .setPositiveButton("Save") { _, _ ->
                val text = dialogBinding.etReflection.text?.toString()?.trim().orEmpty()
                if (text.isNotBlank()) {
                    lifecycleScope.launch {
                        val ok = withContext(Dispatchers.IO) {
                            journalRepo.updatePost(post.id, text)
                        }
                        if (ok) {
                            Toast.makeText(this@JournalActivity, "Reflection updated", Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(this@JournalActivity, "Couldn't update. Try again.", Toast.LENGTH_SHORT).show()
                        }
                        loadReflections()
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showDeleteConfirmDialog(post: JournalPost) {
        AlertDialog.Builder(this)
            .setTitle("Delete this reflection?")
            .setMessage("It will be removed from your Journal.")
            .setPositiveButton("Delete") { _, _ ->
                lifecycleScope.launch {
                    val ok = withContext(Dispatchers.IO) {
                        journalRepo.deletePost(post.id)
                    }
                    if (ok) {
                        if (post.sessionId != null) {
                            withContext(Dispatchers.IO) {
                                repository.saveJournalPostId(post.sessionId, null)
                            }
                        }
                        Toast.makeText(this@JournalActivity, "Reflection deleted", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(this@JournalActivity, "Couldn't delete. Try again.", Toast.LENGTH_SHORT).show()
                    }
                    loadReflections()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private inner class JournalAdapter(
        private val onItemClick: (JournalPost) -> Unit
    ) : RecyclerView.Adapter<JournalAdapter.ViewHolder>() {

        private var items = listOf<JournalPost>()

        fun submitList(newItems: List<JournalPost>) {
            items = newItems
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val itemBinding = ItemJournalCardBinding.inflate(
                LayoutInflater.from(parent.context), parent, false
            )
            return ViewHolder(itemBinding)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            holder.bind(items[position])
        }

        override fun getItemCount(): Int = items.size

        inner class ViewHolder(
            private val itemBinding: ItemJournalCardBinding
        ) : RecyclerView.ViewHolder(itemBinding.root) {

            fun bind(post: JournalPost) {
                val postDate = post.sessionStartAt ?: post.createdAt
                val date = Instant.ofEpochMilli(postDate).atZone(zoneId).toLocalDate()
                val dateStr = DateTimeFormatter.ofPattern("EEE, MMM d", Locale.ENGLISH).format(date)

                itemBinding.tvJournalDate.text = dateStr
                itemBinding.tvJournalFocusTag.text = "⏱ ${post.focusMinutes} min focus"
                itemBinding.tvJournalSubject.text = post.subject
                itemBinding.tvJournalBody.text = post.text

                itemBinding.root.setOnClickListener {
                    onItemClick(post)
                }
            }
        }
    }
}
