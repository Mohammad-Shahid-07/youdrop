package com.youdrop.app.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [DownloadTaskEntity::class],
    version = 9,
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

        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "youdrop_queue.db"
                )
                    .addMigrations(MIGRATION_8_9)
                    .fallbackToDestructiveMigration()
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
