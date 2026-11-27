package com.example.focustrace.data.remote

import com.example.focustrace.data.db.entity.SessionEntity
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

data class BackupSessionEntry(
    val session: SessionEntity,
    val hasFullSummary: Boolean
)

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
            "longestFocusMs" to session.longestFocusMs,
            "phoneUseMs" to session.phoneUseMs,
            "unlockOnlyCount" to session.unlockOnlyCount,
            "faceDownMs" to session.faceDownMs,
            "backedUpAt" to FieldValue.serverTimestamp()
        )

        return withTimeoutOrNull(15_000L) {
            suspendCancellableCoroutine { continuation ->
                firestore.collection("users")
                    .document(uid)
                    .collection("sessions")
                    .document(session.startAt.toString())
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
        } ?: false
    }

    suspend fun getAllBackups(uid: String): List<BackupSessionEntry> {
        return withTimeoutOrNull(15_000L) {
            suspendCancellableCoroutine { continuation ->
                firestore.collection("users")
                    .document(uid)
                    .collection("sessions")
                    .get()
                    .addOnSuccessListener { querySnapshot ->
                        val entries = mutableListOf<BackupSessionEntry>()
                        for (doc in querySnapshot.documents) {
                            try {
                                val startAt = doc.getLong("startAt") ?: 0L
                                if (startAt == 0L) continue

                                val subject = doc.getString("subject") ?: ""
                                val goalMinutes = (doc.getLong("goalMinutes") ?: 0).toInt()
                                val endAt = doc.getLong("endAt")
                                val status = doc.getString("status") ?: "COMPLETED"
                                val stopReason = doc.getString("stopReason")
                                val focusMs = doc.getLong("focusMs") ?: 0L
                                val checkCount = (doc.getLong("checkCount") ?: 0).toInt()
                                val earphoneMs = doc.getLong("earphoneMs") ?: 0L

                                val hasLongestFocus = doc.contains("longestFocusMs")
                                val hasPhoneUse = doc.contains("phoneUseMs")
                                val hasUnlockOnly = doc.contains("unlockOnlyCount")
                                val hasFaceDown = doc.contains("faceDownMs")
                                val hasFullSummary = hasLongestFocus && hasPhoneUse && hasUnlockOnly && hasFaceDown

                                val longestFocusMs = doc.getLong("longestFocusMs") ?: 0L
                                val phoneUseMs = doc.getLong("phoneUseMs") ?: 0L
                                val unlockOnlyCount = (doc.getLong("unlockOnlyCount") ?: 0L).toInt()
                                val faceDownMs = doc.getLong("faceDownMs") ?: 0L

                                val session = SessionEntity(
                                    subject = subject,
                                    goalMinutes = goalMinutes,
                                    startAt = startAt,
                                    endAt = endAt,
                                    status = status,
                                    stopReason = stopReason,
                                    focusMs = focusMs,
                                    checkCount = checkCount,
                                    earphoneMs = earphoneMs,
                                    longestFocusMs = longestFocusMs,
                                    phoneUseMs = phoneUseMs,
                                    unlockOnlyCount = unlockOnlyCount,
                                    faceDownMs = faceDownMs
                                )

                                entries.add(BackupSessionEntry(session, hasFullSummary))
                            } catch (e: Exception) {
                                android.util.Log.e("SessionBackupRemote", "Error parsing backup doc", e)
                            }
                        }
                        if (continuation.isActive) {
                            continuation.resume(entries)
                        }
                    }
                    .addOnFailureListener { exception ->
                        if (continuation.isActive) {
                            android.util.Log.e("SessionBackupRemote", "Error getting backups", exception)
                            continuation.resume(emptyList())
                        }
                    }
            }
        } ?: emptyList()
    }

    suspend fun deleteSessionBackup(uid: String, startAt: Long): Boolean {
        return withTimeoutOrNull(15_000L) {
            suspendCancellableCoroutine { continuation ->
                val userRef = firestore.collection("users").document(uid)
                val sessionCol = userRef.collection("sessions")
                val deletedCol = userRef.collection("deleted")

                sessionCol.document(startAt.toString()).delete()

                val tombstoneData = hashMapOf(
                    "startAt" to startAt,
                    "deletedAt" to FieldValue.serverTimestamp()
                )
                deletedCol.document(startAt.toString()).set(tombstoneData)

                sessionCol.whereEqualTo("startAt", startAt).get()
                    .addOnSuccessListener { querySnapshot ->
                        val batch = firestore.batch()
                        for (doc in querySnapshot.documents) {
                            batch.delete(doc.reference)
                        }
                        batch.commit().addOnCompleteListener { task ->
                            if (continuation.isActive) {
                                continuation.resume(task.isSuccessful)
                            }
                        }
                    }
                    .addOnFailureListener {
                        if (continuation.isActive) {
                            continuation.resume(false)
                        }
                    }
            }
        } ?: false
    }

    suspend fun getDeletedStartAts(uid: String): List<Long> {
        return withTimeoutOrNull(15_000L) {
            suspendCancellableCoroutine { continuation ->
                firestore.collection("users")
                    .document(uid)
                    .collection("deleted")
                    .get()
                    .addOnSuccessListener { querySnapshot ->
                        val list = mutableListOf<Long>()
                        for (doc in querySnapshot.documents) {
                            val startAt = doc.getLong("startAt") ?: doc.id.toLongOrNull() ?: 0L
                            if (startAt != 0L) {
                                list.add(startAt)
                            }
                        }
                        if (continuation.isActive) {
                            continuation.resume(list)
                        }
                    }
                    .addOnFailureListener {
                        if (continuation.isActive) {
                            continuation.resume(emptyList())
                        }
                    }
            }
        } ?: emptyList()
    }
}
