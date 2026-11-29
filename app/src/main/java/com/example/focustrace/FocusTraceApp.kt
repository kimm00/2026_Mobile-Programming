package com.example.focustrace

import android.app.Application
import android.content.Context
import com.example.focustrace.data.db.AppDatabase
import com.example.focustrace.data.remote.JournalPostRemote
import com.example.focustrace.data.remote.SessionBackupRemote
import com.example.focustrace.data.repo.AuthRepository
import com.example.focustrace.data.repo.FirebaseAuthRepository
import com.example.focustrace.data.repo.FirestoreJournalRepository
import com.example.focustrace.data.repo.JournalRepository
import com.example.focustrace.data.repo.ReportRepository
import com.example.focustrace.data.repo.RoomReportRepository
import com.example.focustrace.data.repo.RoomSessionRepository
import com.example.focustrace.data.repo.SessionRepository
import com.example.focustrace.sample.DemoDataSeeder
import com.example.focustrace.widget.FocusWidgetProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class FocusTraceApp : Application() {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val database: AppDatabase by lazy {
        AppDatabase.get(this)
    }

    val sessionRepository: SessionRepository by lazy {
        RoomSessionRepository(
            context = this,
            dao = database.sessionDao(),
            database = database,
            backupRemote = SessionBackupRemote(),
            authRepository = authRepository,
            demoSessionIdsProvider = { DemoDataSeeder.getDemoSessionIds(this) }
        )
    }

    val reportRepository: ReportRepository by lazy {
        RoomReportRepository(database, sessionRepository)
    }

    val authRepository: AuthRepository by lazy {
        FirebaseAuthRepository()
    }

    val journalRepository: JournalRepository by lazy {
        FirestoreJournalRepository(JournalPostRemote(), authRepository)
    }

    override fun onCreate() {
        super.onCreate()
        appScope.launch {
            sessionRepository.observeRunningSession()
                .map { it?.id }
                .distinctUntilChanged()
                .collect {
                    FocusWidgetProvider.requestUpdate(this@FocusTraceApp)
                }
        }
        if (authRepository.isSignedIn()) {
            sessionRepository.launchSync()
        }
    }
}

val Context.sessionRepository: SessionRepository
    get() = (applicationContext as FocusTraceApp).sessionRepository

val Context.reportRepository: ReportRepository
    get() = (applicationContext as FocusTraceApp).reportRepository

val Context.authRepository: AuthRepository
    get() = (applicationContext as FocusTraceApp).authRepository

val Context.journalRepository: JournalRepository
    get() = (applicationContext as FocusTraceApp).journalRepository
