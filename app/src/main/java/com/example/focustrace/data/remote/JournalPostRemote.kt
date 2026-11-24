package com.example.focustrace.data.remote

import com.example.focustrace.data.model.JournalPost
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

class JournalPostRemote(
    private val firestore: FirebaseFirestore = FirebaseFirestore.getInstance()
) {
    suspend fun getPosts(uid: String): List<JournalPost>? {
        return suspendCancellableCoroutine { continuation ->
            firestore.collection("users")
                .document(uid)
                .collection("posts")
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .get()
                .addOnCompleteListener { task ->
                    if (continuation.isActive) {
                        if (task.isSuccessful) {
                            val snapshot = task.result
                            val list = snapshot?.documents?.map { doc ->
                                JournalPost(
                                    id = doc.id,
                                    sessionId = doc.getLong("sessionId"),
                                    sessionStartAt = doc.getLong("sessionStartAt"),
                                    subject = doc.getString("subject") ?: "",
                                    focusMinutes = (doc.getLong("focusMinutes") ?: 0L).toInt(),
                                    text = doc.getString("text") ?: "",
                                    createdAt = doc.getLong("createdAt") ?: 0L,
                                    updatedAt = doc.getLong("updatedAt") ?: 0L
                                )
                            } ?: emptyList()
                            continuation.resume(list)
                        } else {
                            continuation.resume(null)
                        }
                    }
                }
        }
    }

    suspend fun addPost(uid: String, post: JournalPost): String? {
        val data = hashMapOf(
            "sessionId" to post.sessionId,
            "sessionStartAt" to post.sessionStartAt,
            "subject" to post.subject,
            "focusMinutes" to post.focusMinutes,
            "text" to post.text,
            "createdAt" to post.createdAt,
            "updatedAt" to post.updatedAt
        )
        val docRef = firestore.collection("users")
            .document(uid)
            .collection("posts")
            .document()

        return suspendCancellableCoroutine { continuation ->
            docRef.set(data).addOnCompleteListener { task ->
                if (continuation.isActive) {
                    if (task.isSuccessful) {
                        continuation.resume(docRef.id)
                    } else {
                        continuation.resume(null)
                    }
                }
            }
        }
    }

    suspend fun updatePostText(uid: String, postId: String, text: String, updatedAt: Long): Boolean {
        val updates = mapOf(
            "text" to text,
            "updatedAt" to updatedAt
        )
        return suspendCancellableCoroutine { continuation ->
            firestore.collection("users")
                .document(uid)
                .collection("posts")
                .document(postId)
                .update(updates)
                .addOnCompleteListener { task ->
                    if (continuation.isActive) {
                        if (task.isSuccessful) {
                            continuation.resume(true)
                        } else {
                            continuation.resume(false)
                        }
                    }
                }
        }
    }

    suspend fun deletePost(uid: String, postId: String): Boolean {
        return suspendCancellableCoroutine { continuation ->
            firestore.collection("users")
                .document(uid)
                .collection("posts")
                .document(postId)
                .delete()
                .addOnCompleteListener { task ->
                    if (continuation.isActive) {
                        if (task.isSuccessful) {
                            continuation.resume(true)
                        } else {
                            continuation.resume(false)
                        }
                    }
                }
        }
    }
}
