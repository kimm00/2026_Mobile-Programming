package com.example.focustrace.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews
import com.example.focustrace.R
import com.example.focustrace.data.model.PeriodType
import com.example.focustrace.reportRepository
import com.example.focustrace.sessionRepository
import com.example.focustrace.ui.LoginActivity
import com.example.focustrace.ui.SessionActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId

class FocusWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        val pendingResult = goAsync()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope.launch {
            try {
                val running = context.sessionRepository.observeRunningSession().firstOrNull()
                val todayChecks = try {
                    val zoneId = ZoneId.systemDefault()
                    val today = LocalDate.now(zoneId)
                    val startOfDay = today.atStartOfDay(zoneId).toInstant().toEpochMilli()
                    val endOfDay = today.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli() - 1
                    val report = context.reportRepository.getReport(PeriodType.DAY, startOfDay, endOfDay, zoneId)
                    report.summary.totalCheckCount
                } catch (e: Exception) {
                    0
                }

                for (appWidgetId in appWidgetIds) {
                    val views = RemoteViews(context.packageName, R.layout.widget_focus)

                    if (running != null) {
                        views.setViewVisibility(R.id.layout_widget_idle, View.GONE)
                        views.setViewVisibility(R.id.layout_widget_running, View.VISIBLE)
                        views.setViewVisibility(R.id.layout_widget_status, View.VISIBLE)
                        views.setImageViewResource(R.id.iv_widget_stone, R.drawable.stone_reading)
                        views.setTextViewText(R.id.tv_widget_subject, running.subject)

                        val remainingMs = (running.startAt + running.goalMinutes * 60_000L - System.currentTimeMillis()).coerceAtLeast(0L)
                        views.setChronometer(R.id.chrono_widget_remaining, SystemClock.elapsedRealtime() + remainingMs, null, true)
                        views.setChronometerCountDown(R.id.chrono_widget_remaining, true)

                        val intent = Intent(context, SessionActivity::class.java).apply {
                            putExtra(SessionActivity.EXTRA_SESSION_ID, running.id)
                        }
                        val pendingIntent = PendingIntent.getActivity(
                            context,
                            1,
                            intent,
                            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                        )
                        views.setOnClickPendingIntent(R.id.btn_widget_open, pendingIntent)
                    } else {
                        views.setViewVisibility(R.id.layout_widget_idle, View.VISIBLE)
                        views.setViewVisibility(R.id.layout_widget_running, View.GONE)
                        views.setViewVisibility(R.id.layout_widget_status, View.GONE)
                        views.setImageViewResource(R.id.iv_widget_stone, R.drawable.stone_calm)
                        views.setTextViewText(R.id.tv_widget_today_checks, todayChecks.toString())

                        views.setChronometer(R.id.chrono_widget_remaining, SystemClock.elapsedRealtime(), null, false)

                        val intent = Intent(context, LoginActivity::class.java).apply {
                            putExtra(LoginActivity.EXTRA_OPEN_PREPARE, true)
                        }
                        val pendingIntent = PendingIntent.getActivity(
                            context,
                            0,
                            intent,
                            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                        )
                        views.setOnClickPendingIntent(R.id.btn_widget_start, pendingIntent)
                    }

                    appWidgetManager.updateAppWidget(appWidgetId, views)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        fun requestUpdate(context: Context) {
            val appWidgetManager = AppWidgetManager.getInstance(context)
            val ids = appWidgetManager.getAppWidgetIds(ComponentName(context, FocusWidgetProvider::class.java))
            if (ids.isNotEmpty()) {
                val intent = Intent(context, FocusWidgetProvider::class.java).apply {
                    action = AppWidgetManager.ACTION_APPWIDGET_UPDATE
                    putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
                }
                context.sendBroadcast(intent)
            }
        }
    }
}
