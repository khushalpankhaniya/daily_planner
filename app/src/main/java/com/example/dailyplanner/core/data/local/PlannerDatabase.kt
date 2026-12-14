/**
 * Configures the single Room database instance and schema migrations for Daily Planner.
 * Hosts templates, planners, reminders, outbox queue, and planner_history snapshot tables.
 */
package com.example.dailyplanner.core.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Central Room database (version 7) managing offline-first planner data and sync state.
 * Why: provides transactional storage and reactive Flows across all features without network stalls.
 * How: declares explicit migrations 1->2->3->4->5->6->7 and provides DAO accessors.
 */
@Database(
    entities = [
        TemplateEntity::class,
        PlannerEntity::class,
        ReminderEntity::class,
        OutboxEntity::class,
        PlannerHistoryEntity::class
    ],
    version = 7,
    exportSchema = false
)
abstract class PlannerDatabase : RoomDatabase() {
    abstract fun templateDao(): TemplateDao
    abstract fun plannerDao(): PlannerDao
    abstract fun reminderDao(): ReminderDao
    abstract fun outboxDao(): OutboxDao
    abstract fun plannerHistoryDao(): PlannerHistoryDao

    companion object {
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE templates ADD COLUMN cached_json TEXT")
                db.execSQL("ALTER TABLE templates ADD COLUMN cached_json_version INTEGER")
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS planners (
                        id TEXT NOT NULL PRIMARY KEY,
                        template_id TEXT NOT NULL,
                        template_version INTEGER NOT NULL,
                        title TEXT NOT NULL,
                        planner_date TEXT NOT NULL,
                        canvas_json TEXT NOT NULL,
                        elements_json TEXT NOT NULL,
                        revision INTEGER NOT NULL,
                        updated_at INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE planners ADD COLUMN created_at INTEGER NOT NULL DEFAULT 0"
                )
                db.execSQL(
                    "UPDATE planners SET created_at = updated_at WHERE created_at = 0"
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS reminders (
                        id TEXT NOT NULL PRIMARY KEY,
                        planner_id TEXT,
                        element_id TEXT,
                        title TEXT NOT NULL,
                        description TEXT,
                        scheduled_at INTEGER NOT NULL,
                        time_zone_id TEXT NOT NULL,
                        repeat_type TEXT NOT NULL,
                        repeat_interval INTEGER NOT NULL,
                        is_notification_enabled INTEGER NOT NULL,
                        is_completed INTEGER NOT NULL,
                        is_active INTEGER NOT NULL,
                        created_at INTEGER NOT NULL,
                        updated_at INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS outbox (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        entity TEXT NOT NULL,
                        entity_id TEXT NOT NULL,
                        operation TEXT NOT NULL,
                        payload_json TEXT,
                        created_at INTEGER NOT NULL,
                        attempts INTEGER NOT NULL,
                        last_error TEXT,
                        failed_permanent INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_outbox_entity_entity_id ON outbox(entity, entity_id)"
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS planner_history (
                        id TEXT NOT NULL PRIMARY KEY,
                        planner_id TEXT NOT NULL,
                        revision INTEGER NOT NULL,
                        content_json TEXT NOT NULL,
                        saved_at INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_planner_history_planner_id_saved_at ON planner_history(planner_id, saved_at)"
                )
            }
        }

        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE templates ADD COLUMN aspect_ratio REAL")
                db.execSQL(
                    "ALTER TABLE planners ADD COLUMN is_committed INTEGER NOT NULL DEFAULT 1"
                )
                db.execSQL(
                    "ALTER TABLE planners ADD COLUMN baseline_snapshot_json TEXT"
                )
            }
        }

        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Rebuild reminders without legacy element_id while preserving all existing reminder rows.
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS reminders_new (
                        id TEXT NOT NULL PRIMARY KEY,
                        planner_id TEXT,
                        title TEXT NOT NULL,
                        description TEXT,
                        scheduled_at INTEGER NOT NULL,
                        time_zone_id TEXT NOT NULL,
                        repeat_type TEXT NOT NULL,
                        repeat_interval INTEGER NOT NULL,
                        is_notification_enabled INTEGER NOT NULL,
                        is_completed INTEGER NOT NULL,
                        is_active INTEGER NOT NULL,
                        created_at INTEGER NOT NULL,
                        updated_at INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO reminders_new (
                        id, planner_id, title, description, scheduled_at, time_zone_id,
                        repeat_type, repeat_interval, is_notification_enabled, is_completed,
                        is_active, created_at, updated_at
                    )
                    SELECT
                        id, planner_id, title, description, scheduled_at, time_zone_id,
                        repeat_type, repeat_interval, is_notification_enabled, is_completed,
                        is_active, created_at, updated_at
                    FROM reminders
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE reminders")
                db.execSQL("ALTER TABLE reminders_new RENAME TO reminders")
            }
        }

        @Volatile
        private var instance: PlannerDatabase? = null

        fun getInstance(context: Context): PlannerDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    PlannerDatabase::class.java,
                    "daily_planner.db"
                )
                    .addMigrations(
                        MIGRATION_1_2,
                        MIGRATION_2_3,
                        MIGRATION_3_4,
                        MIGRATION_4_5,
                        MIGRATION_5_6,
                        MIGRATION_6_7
                    )
                    .build()
                    .also { instance = it }
            }
        }
    }
}
