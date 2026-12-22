package de.nova.player.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        ProgressEntity::class,
        WatchEntity::class,
        DownloadEntity::class,
        DownloadQueueEntity::class,
        TrackingBindingEntity::class,
        TrackingRemoteEntity::class,
        TrackingBaselineEntity::class,
        TrackingResumeEntity::class,
        TrackingOutboxEntity::class,
        TrackingConflictEntity::class,
        TrackingSyncStateEntity::class
    ],
    version = 5,
    exportSchema = true
)
abstract class NovaDatabase : RoomDatabase() {

    abstract fun libraryDao(): LibraryDao

    abstract fun downloadDao(): DownloadDao

    abstract fun trackingDao(): TrackingDao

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

        // Version 5 stores optional tracking bindings, remote cache, baselines,
        // resume points, outbox, conflicts and per-service sync state.
        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `tracking_bindings` (" +
                        "`profile` TEXT NOT NULL, " +
                        "`titleKey` TEXT NOT NULL, " +
                        "`service` TEXT NOT NULL, " +
                        "`bucket` TEXT NOT NULL, " +
                        "`remoteId` TEXT NOT NULL, " +
                        "`manual` INTEGER NOT NULL, " +
                        "`numbering` TEXT NOT NULL, " +
                        "`title` TEXT NOT NULL, " +
                        "`updatedAt` INTEGER NOT NULL, " +
                        "`kind` TEXT NOT NULL, " +
                        "`source` TEXT NOT NULL, " +
                        "`remoteKind` TEXT NOT NULL, " +
                        "`remoteIds` TEXT NOT NULL, " +
                        "PRIMARY KEY(`profile`, `titleKey`, `service`, `bucket`))"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `tracking_remote` (" +
                        "`profile` TEXT NOT NULL, " +
                        "`service` TEXT NOT NULL, " +
                        "`remoteId` TEXT NOT NULL, " +
                        "`payload` TEXT NOT NULL, " +
                        "`fetchedAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`profile`, `service`, `remoteId`))"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `tracking_baselines` (" +
                        "`profile` TEXT NOT NULL, " +
                        "`titleKey` TEXT NOT NULL, " +
                        "`service` TEXT NOT NULL, " +
                        "`bucket` TEXT NOT NULL, " +
                        "`payload` TEXT NOT NULL, " +
                        "`updatedAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`profile`, `titleKey`, `service`, `bucket`))"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `tracking_resumes` (" +
                        "`profile` TEXT NOT NULL, " +
                        "`episodeKey` TEXT NOT NULL, " +
                        "`service` TEXT NOT NULL, " +
                        "`percent` INTEGER NOT NULL, " +
                        "`updatedAt` INTEGER NOT NULL, " +
                        "`consumed` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`profile`, `episodeKey`, `service`))"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `tracking_outbox` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`profile` TEXT NOT NULL, " +
                        "`service` TEXT NOT NULL, " +
                        "`coalesceKey` TEXT, " +
                        "`intentKey` TEXT NOT NULL, " +
                        "`payload` TEXT NOT NULL, " +
                        "`state` TEXT NOT NULL, " +
                        "`attempts` INTEGER NOT NULL, " +
                        "`nextAttemptAt` INTEGER NOT NULL, " +
                        "`lastError` TEXT, " +
                        "`createdAt` INTEGER NOT NULL, " +
                        "`updatedAt` INTEGER NOT NULL)"
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_tracking_outbox_profile_service_intentKey` " +
                        "ON `tracking_outbox` (`profile`, `service`, `intentKey`)"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `tracking_conflicts` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`profile` TEXT NOT NULL, " +
                        "`service` TEXT NOT NULL, " +
                        "`titleKey` TEXT NOT NULL, " +
                        "`bucket` TEXT NOT NULL, " +
                        "`mediaKey` TEXT, " +
                        "`field` TEXT NOT NULL, " +
                        "`localValue` TEXT NOT NULL, " +
                        "`remoteValue` TEXT NOT NULL, " +
                        "`createdAt` INTEGER NOT NULL, " +
                        "`resolvedAt` INTEGER)"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `tracking_sync_state` (" +
                        "`profile` TEXT NOT NULL, " +
                        "`service` TEXT NOT NULL, " +
                        "`lastSuccessAt` INTEGER NOT NULL, " +
                        "`lastError` TEXT, " +
                        "`reportJson` TEXT, " +
                        "`updatedAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`profile`, `service`))"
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
                ).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
                    .build().also { instance = it }
            }
    }
}
