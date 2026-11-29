package com.example.focustrace.data.remote

import com.example.focustrace.data.db.dao.PhoneEventWithUsages
import com.example.focustrace.data.db.entity.DeviceStateEntity
import com.example.focustrace.data.db.entity.SessionEntity
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

data class BackupAppUsage(
    val packageName: String,
    val appLabel: String,
    val startAt: Long,
    val durationMs: Long,
    val isAllowed: Boolean,
    val isAuto: Boolean,
    val isCounted: Boolean
)

data class BackupPhoneEvent(
    val startAt: Long,
    val endAt: Long,
    val kind: String,
    val usages: List<BackupAppUsage> = emptyList()
)

data class BackupDeviceState(
    val type: String,
    val startAt: Long,
    val endAt: Long?
)

data class BackupStretchMission(
    val result: String,
    val doneReps: Int,
    val targetReps: Int,
    val startedAt: Long,
    val endedAt: Long?
)

data class BackupSessionEntry(
    val session: SessionEntity,
    val hasFullSummary: Boolean,
    val hasDetails: Boolean = false,
    val events: List<BackupPhoneEvent> = emptyList(),
    val deviceStates: List<BackupDeviceState> = emptyList(),
    val stretchMission: BackupStretchMission? = null,
    val photoState: String = "NONE"
)

class SessionBackupRemote(
    private val firestore: FirebaseFirestore = FirebaseFirestore.getInstance()
) {
    suspend fun uploadSession(
        uid: String,
        session: SessionEntity,
        events: List<PhoneEventWithUsages> = emptyList(),
        deviceStates: List<DeviceStateEntity> = emptyList(),
        stretchMission: com.example.focustrace.data.db.entity.StretchMissionEntity? = null,
        photoState: String = "NONE",
        hasDetails: Boolean = true
    ): Boolean {
        val eventsData = events.map { eventWithUsages ->
            hashMapOf(
                "startAt" to eventWithUsages.event.startAt,
                "endAt" to eventWithUsages.event.endAt,
                "kind" to eventWithUsages.event.kind,
                "usages" to eventWithUsages.usages.map { usage ->
                    hashMapOf(
                        "packageName" to usage.packageName,
                        "appLabel" to usage.appLabel,
                        "startAt" to usage.startAt,
                        "durationMs" to usage.durationMs,
                        "isAllowed" to usage.isAllowed,
                        "isAuto" to usage.isAuto,
                        "isCounted" to usage.isCounted
                    )
                }
            )
        }

        val deviceStatesData = deviceStates.map { state ->
            hashMapOf(
                "type" to state.type,
                "startAt" to state.startAt,
                "endAt" to state.endAt
            )
        }

        val stretchMissionMap = stretchMission?.let { sm ->
            hashMapOf(
                "result" to sm.result,
                "doneReps" to sm.doneReps,
                "targetReps" to sm.targetReps,
                "startedAt" to sm.startedAt,
                "endedAt" to sm.endedAt
            )
        }

        val data = hashMapOf(
            "subject" to session.subject,
            "plan" to session.plan,
            "goalMinutes" to session.goalMinutes,
            "startAt" to session.startAt,
            "endAt" to session.endAt,
            "status" to session.status,
            "stopReason" to session.stopReason,
            "stopMemo" to session.stopMemo,
            "reflection" to session.reflection,
            "suggestedMinutes" to session.suggestedMinutes,
            "acceptedAiSuggestion" to session.acceptedAiSuggestion,
            "focusMs" to session.focusMs,
            "checkCount" to session.checkCount,
            "earphoneMs" to session.earphoneMs,
            "longestFocusMs" to session.longestFocusMs,
            "phoneUseMs" to session.phoneUseMs,
            "unlockOnlyCount" to session.unlockOnlyCount,
            "faceDownMs" to session.faceDownMs,
            "hasDetails" to hasDetails,
            "events" to eventsData,
            "deviceStates" to deviceStatesData,
            "stretchMission" to stretchMissionMap,
            "photoState" to photoState,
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
                                val plan = doc.getString("plan")
                                val goalMinutes = (doc.getLong("goalMinutes") ?: 0).toInt()
                                val endAt = doc.getLong("endAt")
                                val status = doc.getString("status") ?: "COMPLETED"
                                val stopReason = doc.getString("stopReason")
                                val stopMemo = doc.getString("stopMemo")
                                val reflection = doc.getString("reflection")
                                val suggestedMinutes = doc.getLong("suggestedMinutes")?.toInt()
                                val acceptedAiSuggestion = doc.getBoolean("acceptedAiSuggestion") ?: false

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

                                val hasDetails = doc.getBoolean("hasDetails") ?: false
                                val photoState = doc.getString("photoState") ?: "NONE"
                                val rawSm = doc.get("stretchMission") as? Map<*, *>
                                val stretchMission = rawSm?.let { sm ->
                                    BackupStretchMission(
                                        result = sm["result"] as? String ?: "SUCCESS",
                                        doneReps = (sm["doneReps"] as? Number)?.toInt() ?: 10,
                                        targetReps = (sm["targetReps"] as? Number)?.toInt() ?: 10,
                                        startedAt = (sm["startedAt"] as? Number)?.toLong() ?: 0L,
                                        endedAt = (sm["endedAt"] as? Number)?.toLong()
                                    )
                                }

                                val eventsList = mutableListOf<BackupPhoneEvent>()
                                if (hasDetails) {
                                    val rawEvents = doc.get("events") as? List<*>
                                    if (rawEvents != null) {
                                        for (item in rawEvents) {
                                            val map = item as? Map<*, *> ?: continue
                                            val eStartAt = (map["startAt"] as? Number)?.toLong() ?: 0L
                                            val eEndAt = (map["endAt"] as? Number)?.toLong() ?: 0L
                                            val kind = map["kind"] as? String ?: "CHECK"

                                            val usagesList = mutableListOf<BackupAppUsage>()
                                            val rawUsages = map["usages"] as? List<*>
                                            if (rawUsages != null) {
                                                for (uItem in rawUsages) {
                                                    val uMap = uItem as? Map<*, *> ?: continue
                                                    val packageName = uMap["packageName"] as? String ?: ""
                                                    val appLabel = uMap["appLabel"] as? String ?: ""
                                                    val uStartAt = (uMap["startAt"] as? Number)?.toLong() ?: 0L
                                                    val durationMs = (uMap["durationMs"] as? Number)?.toLong() ?: 0L
                                                    val isAllowed = uMap["isAllowed"] as? Boolean ?: false
                                                    val isAuto = uMap["isAuto"] as? Boolean ?: false
                                                    val isCounted = uMap["isCounted"] as? Boolean ?: false

                                                    usagesList.add(
                                                        BackupAppUsage(
                                                            packageName = packageName,
                                                            appLabel = appLabel,
                                                            startAt = uStartAt,
                                                            durationMs = durationMs,
                                                            isAllowed = isAllowed,
                                                            isAuto = isAuto,
                                                            isCounted = isCounted
                                                        )
                                                    )
                                                }
                                            }
                                            eventsList.add(
                                                BackupPhoneEvent(
                                                    startAt = eStartAt,
                                                    endAt = eEndAt,
                                                    kind = kind,
                                                    usages = usagesList
                                                )
                                            )
                                        }
                                    }
                                }

                                val deviceStatesList = mutableListOf<BackupDeviceState>()
                                if (hasDetails) {
                                    val rawStates = doc.get("deviceStates") as? List<*>
                                    if (rawStates != null) {
                                        for (item in rawStates) {
                                            val map = item as? Map<*, *> ?: continue
                                            val type = map["type"] as? String ?: continue
                                            val sStartAt = (map["startAt"] as? Number)?.toLong() ?: 0L
                                            val sEndAt = (map["endAt"] as? Number)?.toLong()

                                            deviceStatesList.add(
                                                BackupDeviceState(
                                                    type = type,
                                                    startAt = sStartAt,
                                                    endAt = sEndAt
                                                )
                                            )
                                        }
                                    }
                                }

                                val session = SessionEntity(
                                    subject = subject,
                                    plan = plan,
                                    goalMinutes = goalMinutes,
                                    startAt = startAt,
                                    endAt = endAt,
                                    status = status,
                                    stopReason = stopReason,
                                    stopMemo = stopMemo,
                                    reflection = reflection,
                                    suggestedMinutes = suggestedMinutes,
                                    acceptedAiSuggestion = acceptedAiSuggestion,
                                    focusMs = focusMs,
                                    checkCount = checkCount,
                                    earphoneMs = earphoneMs,
                                    longestFocusMs = longestFocusMs,
                                    phoneUseMs = phoneUseMs,
                                    unlockOnlyCount = unlockOnlyCount,
                                    faceDownMs = faceDownMs
                                )

                                entries.add(
                                    BackupSessionEntry(
                                        session = session,
                                        hasFullSummary = hasFullSummary,
                                        hasDetails = hasDetails,
                                        events = eventsList,
                                        deviceStates = deviceStatesList,
                                        stretchMission = stretchMission,
                                        photoState = photoState
                                    )
                                )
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
