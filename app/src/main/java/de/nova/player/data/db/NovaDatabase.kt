package de.nova.player.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [ProgressEntity::class, WatchEntity::class, DownloadEntity::class, DownloadQueueEntity::class],
    version = 4,
    exportSchema = true
)
abstract class NovaDatabase : RoomDatabase() {

    abstract fun libraryDao(): LibraryDao

    abstract fun downloadDao(): DownloadDao

    companion object {
        private const val NAME = "nova.db"

        // Version 2 hides entries removed from "Weiterschauen" without
        // deleting the watched history.
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE progress ADD COLUMN hidden INTEGER NOT NULL DEFAULT 0"
                )
            }
        }

        // Version 3 stores saved offline files in Movies/Nova.
        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `downloads` (" +
                        "`key` TEXT NOT NULL, " +
                        "`showTitle` TEXT NOT NULL, " +
                        "`title` TEXT NOT NULL, " +
                        "`kind` TEXT NOT NULL, " +
                        "`source` TEXT NOT NULL, " +
                        "`poster` TEXT, " +
                        "`season` INTEGER NOT NULL, " +
                        "`number` INTEGER NOT NULL, " +
                        "`seasonLabel` TEXT NOT NULL, " +
                        "`pageUrl` TEXT NOT NULL, " +
                        "`localUri` TEXT NOT NULL, " +
                        "`relativePath` TEXT NOT NULL, " +
                        "`fileName` TEXT NOT NULL, " +
                        "`mimeType` TEXT NOT NULL, " +
                        "`sizeBytes` INTEGER NOT NULL, " +
                        "`addedAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`key`))"
                )
            }
        }

        // Version 4 saves waiting and started downloads across app restarts.
        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `download_queue` (" +
                        "`key` TEXT NOT NULL, " +
                        "`showTitle` TEXT NOT NULL, " +
                        "`title` TEXT NOT NULL, " +
                        "`kind` TEXT NOT NULL, " +
                        "`source` TEXT NOT NULL, " +
                        "`poster` TEXT, " +
                        "`season` INTEGER NOT NULL, " +
                        "`number` INTEGER NOT NULL, " +
                        "`seasonLabel` TEXT NOT NULL, " +
                        "`pageUrl` TEXT NOT NULL, " +
                        "`sequence` INTEGER NOT NULL, " +
                        "`state` TEXT NOT NULL, " +
                        "`message` TEXT, " +
                        "`partialUri` TEXT, " +
                        "`partialBytes` INTEGER NOT NULL, " +
                        "`partialSegments` INTEGER NOT NULL, " +
                        "`partialTag` TEXT NOT NULL, " +
                        "PRIMARY KEY(`key`))"
                )
            }
        }

        @Volatile
        private var instance: NovaDatabase? = null

        fun get(context: Context): NovaDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    NovaDatabase::class.java,
                    NAME
                ).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                    .build().also { instance = it }
            }
    }
}
