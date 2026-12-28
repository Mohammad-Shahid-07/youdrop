package com.youdrop.app.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [DownloadTaskEntity::class],
    version = 13,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {

    abstract fun downloadDao(): DownloadDao

    companion object {
        /**
         * v9 adds the direct-source metadata and persisted diagnostics timeline. Additive only,
         * so existing queued/paused downloads survive the update without a destructive wipe.
         */
        private val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE download_tasks ADD COLUMN directVideoClientKey TEXT")
                db.execSQL("ALTER TABLE download_tasks ADD COLUMN directVideoFormatId TEXT")
                db.execSQL("ALTER TABLE download_tasks ADD COLUMN directVideoContainer TEXT")
                db.execSQL("ALTER TABLE download_tasks ADD COLUMN directVideoCodec TEXT")
                db.execSQL("ALTER TABLE download_tasks ADD COLUMN directAudioClientKey TEXT")
                db.execSQL("ALTER TABLE download_tasks ADD COLUMN directAudioFormatId TEXT")
                db.execSQL("ALTER TABLE download_tasks ADD COLUMN directAudioContainer TEXT")
                db.execSQL("ALTER TABLE download_tasks ADD COLUMN directAudioCodec TEXT")
                db.execSQL("ALTER TABLE download_tasks ADD COLUMN diagnosticsLog TEXT NOT NULL DEFAULT ''")
            }
        }

        /**
         * v10 adds persisted subtitle language/auto-fallback/sidecar flags so yt-dlp flags are
         * reproducible per task independently of later default changes. Additive only.
         */
        private val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE download_tasks ADD COLUMN subtitleLanguages TEXT")
                db.execSQL("ALTER TABLE download_tasks ADD COLUMN writeAutoSubtitles INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE download_tasks ADD COLUMN saveSubtitleFile INTEGER NOT NULL DEFAULT 0")
            }
        }

        /**
         * v11 stores the resolved English caption track so the native subtitle fetcher can embed
         * it directly and only re-mint when the signed timedtext URL has expired. Additive only.
         */
        private val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE download_tasks ADD COLUMN subtitleUrl TEXT")
                db.execSQL("ALTER TABLE download_tasks ADD COLUMN subtitleLanguage TEXT")
                db.execSQL("ALTER TABLE download_tasks ADD COLUMN subtitleIsAuto INTEGER NOT NULL DEFAULT 0")
            }
        }

        /**
         * v12 records whether a subtitle was genuinely attached to the task (embedded in the
         * media or exported as a validated .vtt sidecar), instead of inferring it from the
         * user's subtitle preference. Additive only.
         */
        private val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE download_tasks ADD COLUMN subtitlesAttached INTEGER NOT NULL DEFAULT 0")
            }
        }

        /**
         * v13 stores the resolved media runtime so download cards can render a YouTube-style
         * length pill on the thumbnail without re-resolving metadata. Additive only; existing
         * rows start at 0 (badge hidden) and are backfilled from completed media when available.
         */
        private val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE download_tasks ADD COLUMN durationSeconds INTEGER NOT NULL DEFAULT 0")
            }
        }

        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "youdrop_queue.db"
                )
                    .addMigrations(
                        MIGRATION_8_9,
                        MIGRATION_9_10,
                        MIGRATION_10_11,
                        MIGRATION_11_12,
                        MIGRATION_12_13
                    )
                    .fallbackToDestructiveMigration()
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
