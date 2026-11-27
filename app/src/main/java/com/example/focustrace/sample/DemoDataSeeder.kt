package com.example.focustrace.sample

import android.content.Context
import androidx.room.withTransaction
import com.example.focustrace.data.db.AppDatabase
import com.example.focustrace.data.db.entity.AppUsageEntity
import com.example.focustrace.data.db.entity.PhoneEventEntity
import com.example.focustrace.data.db.entity.SessionEntity
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.random.Random

object DemoDataSeeder {
    private const val PREF_NAME = "demo_data_prefs"
    private const val KEY_SESSION_IDS = "demo_session_ids"

    fun isSeeded(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        return prefs.contains(KEY_SESSION_IDS)
    }

    suspend fun loadDemoData(context: Context) {
        if (isSeeded(context)) return

        val database = AppDatabase.get(context)
        val dao = database.sessionDao()
        val zoneId = ZoneId.systemDefault()
        val yesterday = LocalDate.now(zoneId).minusDays(1)
        val random = Random(42)

        val subjects = listOf(
            "Algorithm Study",
            "Android Architecture",
            "Mobile Programming",
            "English Reading",
            "Database Schema",
            "UI Design",
            "Coroutines & Flow"
        )

        val stopReasons = listOf("TIRED", "INTERRUPTED", "DISTRACTED", "OTHER")
        val stopMemos = mapOf(
            "TIRED" to listOf("Felt exhausted after an intensive study block", "Felt tired after lunch"),
            "INTERRUPTED" to listOf("Received urgent call", "Family emergency"),
            "DISTRACTED" to listOf("Opened Instagram accidentally", "Got distracted by chat messages"),
            "OTHER" to listOf("Needed a break", "Schedule changed")
        )

        val apps = listOf(
            Triple("com.instagram.android", "Instagram", false),
            Triple("com.google.android.youtube", "YouTube", false),
            Triple("com.kakao.talk", "KakaoTalk", false),
            Triple("com.naver.android.dict", "Naver Dictionary", true)
        )

        val insertedIds = mutableListOf<Long>()

        database.withTransaction {
            // 4 weeks = 28 days ending yesterday
            for (dayOffset in 0..27) {
                val date = yesterday.minusDays((27 - dayOffset).toLong())
                // 1-3 sessions per day, some days empty
                val sessionCount = random.nextInt(0, 4) // 0, 1, 2, 3
                if (sessionCount == 0) continue

                var currentHour = 9
                repeat(sessionCount) {
                    val subject = subjects[random.nextInt(subjects.size)]
                    val goalMinutes = listOf(30, 60, 90, 120)[random.nextInt(4)]
                    val startZdt = ZonedDateTime.of(date, java.time.LocalTime.of(currentHour, random.nextInt(0, 30)), zoneId)
                    val startAt = startZdt.toInstant().toEpochMilli()

                    val isCompleted = random.nextFloat() > 0.35f
                    val actualMinutes = if (isCompleted) goalMinutes else random.nextInt(15, goalMinutes.coerceAtLeast(16))
                    val endAt = startAt + actualMinutes * 60 * 1000L

                    val status = if (isCompleted) "COMPLETED" else "EARLY_STOP"
                    val stopReason = if (!isCompleted) stopReasons[random.nextInt(stopReasons.size)] else null
                    val stopMemo = stopReason?.let { reason ->
                        val memos = stopMemos[reason] ?: listOf("Stopped early")
                        memos[random.nextInt(memos.size)]
                    }

                    // Create 0–4 episodes inside [startAt, endAt]
                    val episodeCount = random.nextInt(0, 5) // 0, 1, 2, 3, 4
                    val sessionEpisodes = mutableListOf<Pair<PhoneEventEntity, AppUsageEntity?>>()

                    var eventCurrentStart = startAt + random.nextInt(5, 15) * 60 * 1000L
                    repeat(episodeCount) {
                        if (eventCurrentStart >= endAt) return@repeat

                        val durationMinutes = random.nextInt(1, 9) // 1 to 8 minutes
                        val durationMs = durationMinutes * 60 * 1000L
                        val eventEnd = eventCurrentStart + durationMs

                        // None after endAt; skip episodes that do not fit in short sessions
                        if (eventEnd > endAt) {
                            eventCurrentStart += 20 * 60 * 1000L
                            return@repeat
                        }

                        // Pick the app first / decide episode type
                        val isUnlockOnly = random.nextInt(4) == 0
                        val kind: String
                        val app: Triple<String, String, Boolean>?

                        if (isUnlockOnly) {
                            kind = "UNLOCK_ONLY"
                            app = null
                        } else {
                            val chosenApp = apps[random.nextInt(apps.size)]
                            // Allowed app (Naver Dictionary) -> kind ALLOWED_ONLY; other apps -> CHECK
                            kind = if (chosenApp.third) "ALLOWED_ONLY" else "CHECK"
                            app = chosenApp
                        }

                        val eventEntity = PhoneEventEntity(
                            sessionId = 0L,
                            startAt = eventCurrentStart,
                            endAt = eventEnd,
                            kind = kind
                        )

                        val usageEntity = if (app != null) {
                            AppUsageEntity(
                                eventId = 0L,
                                sessionId = 0L,
                                packageName = app.first,
                                appLabel = app.second,
                                startAt = eventCurrentStart,
                                durationMs = durationMs,
                                isAllowed = app.third,
                                isAuto = false,
                                isCounted = !app.third
                            )
                        } else {
                            null
                        }

                        sessionEpisodes.add(eventEntity to usageEntity)

                        eventCurrentStart = eventEnd + random.nextInt(15, 35) * 60 * 1000L
                    }

                    // Compute summary from episodes matching RoomSessionRepository logic
                    val checkCount = sessionEpisodes.count { it.first.kind == "CHECK" }
                    val unlockOnlyCount = sessionEpisodes.count { it.first.kind == "UNLOCK_ONLY" }

                    val countedUsages = sessionEpisodes.mapNotNull { it.second }.filter { it.isCounted && !it.isAllowed }
                    val mergedIntervals = mergeIntervals(countedUsages, startAt, endAt)
                    val phoneUseMs = mergedIntervals.sumOf { it.second - it.first }
                    val focusMs = ((endAt - startAt) - phoneUseMs).coerceAtLeast(0L)
                    val longestFocusMs = calculateLongestFocus(startAt, endAt, mergedIntervals)

                    val maxSessionLen = endAt - startAt
                    val earphoneMs = if (maxSessionLen > 0 && random.nextBoolean()) {
                        minOf(random.nextLong(5L, 30L) * 60 * 1000L, maxSessionLen)
                    } else 0L
                    val faceDownMs = if (maxSessionLen > 0 && random.nextBoolean()) {
                        minOf(random.nextLong(5L, 30L) * 60 * 1000L, maxSessionLen)
                    } else 0L

                    val sessionEntity = SessionEntity(
                        subject = subject,
                        plan = "Study $subject efficiently",
                        goalMinutes = goalMinutes,
                        startAt = startAt,
                        endAt = endAt,
                        status = status,
                        stopReason = stopReason,
                        stopMemo = stopMemo,
                        isSample = false,
                        focusMs = focusMs,
                        phoneUseMs = phoneUseMs,
                        checkCount = checkCount,
                        unlockOnlyCount = unlockOnlyCount,
                        longestFocusMs = longestFocusMs,
                        earphoneMs = earphoneMs,
                        faceDownMs = faceDownMs
                    )

                    val sessionId = dao.insertSession(sessionEntity)
                    insertedIds.add(sessionId)

                    for ((event, usage) in sessionEpisodes) {
                        val eventId = dao.insertPhoneEvent(event.copy(sessionId = sessionId))
                        if (usage != null) {
                            dao.insertAppUsages(listOf(usage.copy(sessionId = sessionId, eventId = eventId)))
                        }
                    }

                    currentHour += random.nextInt(3, 5)
                    if (currentHour >= 22) return@repeat
                }
            }
        }

        saveSessionIds(context, insertedIds)
    }

    private fun mergeIntervals(
        usages: List<AppUsageEntity>,
        sessionStart: Long,
        sessionEnd: Long,
    ): List<Pair<Long, Long>> {
        val intervals = usages.mapNotNull { usage ->
            val start = maxOf(usage.startAt, sessionStart)
            val end = minOf(
                usage.startAt + usage.durationMs,
                sessionEnd,
            )

            if (end > start) {
                start to end
            } else {
                null
            }
        }.sortedBy { it.first }

        if (intervals.isEmpty()) return emptyList()

        val merged = mutableListOf<Pair<Long, Long>>()
        var currentStart = intervals[0].first
        var currentEnd = intervals[0].second

        for (i in 1 until intervals.size) {
            val (start, end) = intervals[i]

            if (start <= currentEnd) {
                currentEnd = maxOf(currentEnd, end)
            } else {
                merged.add(currentStart to currentEnd)
                currentStart = start
                currentEnd = end
            }
        }

        merged.add(currentStart to currentEnd)
        return merged
    }

    private fun calculateLongestFocus(
        sessionStart: Long,
        sessionEnd: Long,
        phoneIntervals: List<Pair<Long, Long>>,
    ): Long {
        var previousEnd = sessionStart
        var longest = 0L

        for ((start, end) in phoneIntervals) {
            longest = maxOf(
                longest,
                (start - previousEnd).coerceAtLeast(0L),
            )
            previousEnd = maxOf(previousEnd, end)
        }

        longest = maxOf(
            longest,
            (sessionEnd - previousEnd).coerceAtLeast(0L),
        )

        return longest
    }

    suspend fun clearDemoData(context: Context) {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val idString = prefs.getString(KEY_SESSION_IDS, null) ?: return
        val ids = idString.split(",").mapNotNull { it.toLongOrNull() }

        if (ids.isNotEmpty()) {
            val database = AppDatabase.get(context)
            val dao = database.sessionDao()
            database.withTransaction {
                for (id in ids) {
                    dao.deleteSession(id)
                }
            }
        }

        prefs.edit().remove(KEY_SESSION_IDS).apply()
    }

    private fun saveSessionIds(context: Context, ids: List<Long>) {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_SESSION_IDS, ids.joinToString(",")).apply()
    }

    fun getDemoSessionIds(context: Context): Set<Long> {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val idString = prefs.getString(KEY_SESSION_IDS, null) ?: return emptySet()
        return idString.split(",").mapNotNull { it.toLongOrNull() }.toSet()
    }
}
