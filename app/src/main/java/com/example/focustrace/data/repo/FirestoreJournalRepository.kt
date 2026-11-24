package com.example.focustrace.data.repo

import com.example.focustrace.data.model.JournalPost
import com.example.focustrace.data.remote.JournalPostRemote
import kotlinx.coroutines.withTimeoutOrNull

class FirestoreJournalRepository(
    private val remote: JournalPostRemote,
    private val authRepository: AuthRepository
) : JournalRepository {

    override fun isSignedIn(): Boolean {
        return authRepository.isSignedIn()
    }

    override suspend fun getMyPosts(): List<JournalPost>? {
        val uid = authRepository.currentUserId() ?: return null
        return withTimeoutOrNull(10_000L) {
            remote.getPosts(uid)
        }
    }

    override suspend fun createPost(
        sessionId: Long?,
        subject: String,
        focusMinutes: Int,
        text: String,
        sessionStartAt: Long?
    ): String? {
        val uid = authRepository.currentUserId() ?: return null
        val now = System.currentTimeMillis()
        val post = JournalPost(
            sessionId = sessionId,
            sessionStartAt = sessionStartAt,
            subject = subject,
            focusMinutes = focusMinutes,
            text = text,
            createdAt = now,
            updatedAt = now
        )
        return withTimeoutOrNull(10_000L) {
            remote.addPost(uid, post)
        }
    }

    override suspend fun updatePost(postId: String, text: String): Boolean {
        val uid = authRepository.currentUserId() ?: return false
        val now = System.currentTimeMillis()
        return withTimeoutOrNull(10_000L) {
            remote.updatePostText(uid, postId, text, now)
        } ?: false
    }

    override suspend fun deletePost(postId: String): Boolean {
        val uid = authRepository.currentUserId() ?: return false
        return withTimeoutOrNull(10_000L) {
            remote.deletePost(uid, postId)
        } ?: false
    }
}
