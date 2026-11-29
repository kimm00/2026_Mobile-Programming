package com.example.focustrace.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.focustrace.data.db.dao.SessionDao
import com.example.focustrace.data.db.entity.AiInsightEntity
import com.example.focustrace.data.db.entity.AllowedAppEntity
import com.example.focustrace.data.db.entity.AppUsageEntity
import com.example.focustrace.data.db.entity.DeviceStateEntity
import com.example.focustrace.data.db.entity.PhoneEventEntity
import com.example.focustrace.data.db.entity.RefocusAlertEntity
import com.example.focustrace.data.db.entity.SessionEntity
import com.example.focustrace.data.db.entity.StretchMissionEntity

@Database(
    entities = [
        SessionEntity::class,
        PhoneEventEntity::class,
        AppUsageEntity::class,
        AllowedAppEntity::class,
        RefocusAlertEntity::class,
        StretchMissionEntity::class,
        AiInsightEntity::class,
        DeviceStateEntity::class,
    ],
    version = 3,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {

    abstract fun sessionDao(): SessionDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sessions ADD COLUMN hasDetails INTEGER NOT NULL DEFAULT 1")
                db.execSQL("""
                    UPDATE sessions 
                    SET hasDetails = 0 
                    WHERE (checkCount > 0 OR phoneUseMs > 0) 
                      AND id NOT IN (SELECT DISTINCT sessionId FROM phone_events)
                """)
                db.execSQL("""
                    UPDATE sessions 
                    SET hasDetails = 0 
                    WHERE phoneUseMs > 0 
                      AND id NOT IN (SELECT DISTINCT sessionId FROM app_usages)
                """)
                db.execSQL("""
                    UPDATE sessions 
                    SET hasDetails = 0 
                    WHERE (earphoneMs > 0 OR faceDownMs > 0) 
                      AND id NOT IN (SELECT DISTINCT sessionId FROM device_states)
                """)
            }
        }

        fun get(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "focustrace.db",
                )
                    .addMigrations(MIGRATION_2_3)
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
