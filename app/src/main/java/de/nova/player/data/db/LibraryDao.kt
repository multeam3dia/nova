package de.nova.player.data.db

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface LibraryDao {

    @Query("SELECT * FROM progress WHERE profile = :profile")
    fun progress(profile: String): Flow<List<ProgressEntity>>

    @Query("SELECT * FROM watchlist WHERE profile = :profile")
    fun watchlist(profile: String): Flow<List<WatchEntity>>

    @Query("SELECT * FROM progress WHERE profile = :profile AND episode_key = :episodeKey")
    suspend fun progressFor(profile: String, episodeKey: String): ProgressEntity?

    @Upsert
    suspend fun upsertProgress(entries: List<ProgressEntity>)

    @Upsert
    suspend fun upsertProgress(entry: ProgressEntity)

    @Upsert
    suspend fun upsertWatch(entries: List<WatchEntity>)

    @Upsert
    suspend fun upsertWatch(entry: WatchEntity)

    @Query("DELETE FROM progress WHERE profile = :profile AND episode_key = :episodeKey")
    suspend fun deleteProgress(profile: String, episodeKey: String)

    @Query("DELETE FROM progress WHERE profile = :profile AND episode_key IN (:keys)")
    suspend fun deleteProgress(profile: String, keys: List<String>)

    @Query("UPDATE progress SET hidden = 1 WHERE profile = :profile AND episode_key IN (:keys)")
    suspend fun hideProgress(profile: String, keys: List<String>)

    @Query("DELETE FROM watchlist WHERE profile = :profile AND url = :url")
    suspend fun deleteWatch(profile: String, url: String)

    @Query("SELECT COUNT(*) FROM progress WHERE profile = :profile")
    suspend fun countProgress(profile: String): Int
}
