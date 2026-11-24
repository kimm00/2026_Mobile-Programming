package com.example.focustrace.data.repo

import com.example.focustrace.data.model.JournalPost

interface JournalRepository {

    /** Returns whether the user is currently signed in. */
    fun isSignedIn(): Boolean

    /** Retrieves the current user's journal posts from Firestore. */
    suspend fun getMyPosts(): List<JournalPost>?

    /** Creates a new journal post in Firestore and returns its ID, with an optional session start time. */
    suspend fun createPost(
        sessionId: Long?,
        subject: String,
        focusMinutes: Int,
        text: String,
        sessionStartAt: Long? = null
    ): String?

    /** Updates the text of an existing journal post in Firestore. */
    suspend fun updatePost(postId: String, text: String): Boolean

    /** Deletes an existing journal post from Firestore. */
    suspend fun deletePost(postId: String): Boolean
}
