package com.example.focustrace.data.remote

import com.example.focustrace.data.db.entity.SessionEntity
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

class SessionBackupRemote(
    private val firestore: FirebaseFirestore = FirebaseFirestore.getInstance()
) {
    suspend fun uploadSession(uid: String, session: SessionEntity): Boolean {
        val data = hashMapOf(
            "subject" to session.subject,
            "goalMinutes" to session.goalMinutes,
            "startAt" to session.startAt,
            "endAt" to session.endAt,
            "status" to session.status,
            "stopReason" to session.stopReason,
            "focusMs" to session.focusMs,
            "checkCount" to session.checkCount,
            "earphoneMs" to session.earphoneMs,
            "backedUpAt" to FieldValue.serverTimestamp()
        )

        return suspendCancellableCoroutine { continuation ->
            firestore.collection("users")
                .document(uid)
                .collection("sessions")
                .document(session.id.toString())
                .set(data)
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
