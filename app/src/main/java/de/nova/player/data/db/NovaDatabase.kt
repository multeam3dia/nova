package de.nova.player.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [ProgressEntity::class, WatchEntity::class],
    version = 2,
    exportSchema = true
)
abstract class NovaDatabase : RoomDatabase() {

    abstract fun libraryDao(): LibraryDao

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

        @Volatile
        private var instance: NovaDatabase? = null

        fun get(context: Context): NovaDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    NovaDatabase::class.java,
                    NAME
                ).addMigrations(MIGRATION_1_2).build().also { instance = it }
            }
    }
}
