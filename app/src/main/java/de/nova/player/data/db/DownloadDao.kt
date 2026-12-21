package de.nova.player.data.db

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface DownloadDao {

    @Query("SELECT * FROM downloads")
    fun downloads(): Flow<List<DownloadEntity>>

    @Query("SELECT * FROM downloads")
    suspend fun all(): List<DownloadEntity>

    @Upsert
    suspend fun upsert(entry: DownloadEntity)

    @Query("DELETE FROM downloads WHERE `key` = :key")
    suspend fun delete(key: String)

    @Query("SELECT * FROM download_queue ORDER BY sequence ASC")
    suspend fun queueRows(): List<DownloadQueueEntity>

    @Upsert
    suspend fun upsertQueue(entry: DownloadQueueEntity)

    @Query("DELETE FROM download_queue WHERE `key` = :key")
    suspend fun deleteQueue(key: String)
}
