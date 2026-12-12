package de.nova.player.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [ProgressEntity::class, WatchEntity::class],
    version = 1,
    exportSchema = true
)
abstract class NovaDatabase : RoomDatabase() {

    abstract fun libraryDao(): LibraryDao

    companion object {
        private const val NAME = "nova.db"

        @Volatile
        private var instance: NovaDatabase? = null

        fun get(context: Context): NovaDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    NovaDatabase::class.java,
                    NAME
                ).build().also { instance = it }
            }
    }
}
