package com.example.focustrace.data.model

data class JournalPost(
    val id: String = "",
    val sessionId: Long? = null,
    val sessionStartAt: Long? = null,
    val subject: String,
    val focusMinutes: Int,
    val text: String,
    val createdAt: Long,
    val updatedAt: Long
)
