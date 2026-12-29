package de.nova.player.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface TrackingDao {

    @Query("SELECT * FROM tracking_bindings WHERE profile = :profile")
    fun bindingFlow(profile: String): Flow<List<TrackingBindingEntity>>

    @Query("SELECT * FROM tracking_bindings WHERE profile = :profile")
    suspend fun bindings(profile: String): List<TrackingBindingEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putBinding(entity: TrackingBindingEntity)

    @Query("DELETE FROM tracking_bindings WHERE profile = :profile AND titleKey = :titleKey AND service = :service AND bucket = :bucket")
    suspend fun deleteBinding(profile: String, titleKey: String, service: String, bucket: String)

    @Query("SELECT * FROM tracking_remote WHERE profile = :profile AND service = :service LIMIT 1")
    suspend fun remote(profile: String, service: String): TrackingRemoteEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putRemote(entity: TrackingRemoteEntity)

    @Query("DELETE FROM tracking_remote WHERE profile = :profile AND service = :service")
    suspend fun deleteRemote(profile: String, service: String)

    @Query("SELECT * FROM tracking_baselines WHERE profile = :profile AND titleKey = :titleKey AND service = :service AND bucket = :bucket")
    suspend fun baseline(profile: String, titleKey: String, service: String, bucket: String): TrackingBaselineEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putBaseline(entity: TrackingBaselineEntity)

    @Query("SELECT * FROM tracking_resumes WHERE profile = :profile AND episodeKey = :episodeKey AND consumed = 0 ORDER BY updatedAt DESC LIMIT 1")
    suspend fun resume(profile: String, episodeKey: String): TrackingResumeEntity?

    @Query("SELECT * FROM tracking_resumes WHERE profile = :profile AND episodeKey = :episodeKey AND service = :service AND consumed = 0 LIMIT 1")
    suspend fun resumeForService(profile: String, episodeKey: String, service: String): TrackingResumeEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putResume(entity: TrackingResumeEntity)

    @Query("UPDATE tracking_resumes SET consumed = 1 WHERE profile = :profile AND episodeKey = :episodeKey")
    suspend fun consumeResume(profile: String, episodeKey: String)

    @Query("SELECT * FROM tracking_outbox WHERE profile = :profile AND service = :service AND state IN ('PENDING', 'NEEDS_BINDING') ORDER BY id ASC")
    suspend fun pending(profile: String, service: String): List<TrackingOutboxEntity>

    @Query("SELECT COUNT(*) FROM tracking_outbox WHERE profile = :profile AND state IN ('PENDING', 'NEEDS_BINDING')")
    fun pendingCount(profile: String): Flow<Int>

    @Query("SELECT * FROM tracking_outbox WHERE profile = :profile AND state = 'NEEDS_BINDING' ORDER BY id ASC")
    fun needsBinding(profile: String): Flow<List<TrackingOutboxEntity>>

    @Query("SELECT * FROM tracking_outbox WHERE profile = :profile AND service = :service AND coalesceKey = :coalesceKey AND state IN ('PENDING', 'NEEDS_BINDING') ORDER BY id DESC LIMIT 1")
    suspend fun lastPendingPlayback(profile: String, service: String, coalesceKey: String): TrackingOutboxEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertOutbox(entity: TrackingOutboxEntity): Long

    @Query("UPDATE tracking_outbox SET intentKey = :intentKey, payload = :payload, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updatePlayback(id: Long, intentKey: String, payload: String, updatedAt: Long): Int

    @Query("DELETE FROM tracking_outbox WHERE profile = :profile AND service = :service AND intentKey = :intentKey AND state IN ('PENDING', 'NEEDS_BINDING') AND id != :keepId")
    suspend fun deletePendingIntentKey(profile: String, service: String, intentKey: String, keepId: Long)

    @Query("DELETE FROM tracking_outbox WHERE profile = :profile AND service = :service AND intentKey = :intentKey AND state != 'PENDING'")
    suspend fun deleteNonPendingIntentKey(profile: String, service: String, intentKey: String)

    @Query("DELETE FROM tracking_outbox WHERE profile = :profile AND service = :service AND intentKey = :intentKey")
    suspend fun deleteIntentKey(profile: String, service: String, intentKey: String)

    @Query("UPDATE tracking_outbox SET state = :state, attempts = attempts + CASE WHEN :state = 'PENDING' THEN 1 ELSE 0 END, nextAttemptAt = :nextAttemptAt, lastError = :lastError, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateOutbox(id: Long, state: String, nextAttemptAt: Long, lastError: String?, updatedAt: Long): Int

    @Insert
    suspend fun insertConflict(entity: TrackingConflictEntity): Long

    @Query("SELECT * FROM tracking_conflicts WHERE profile = :profile ORDER BY id ASC")
    fun conflicts(profile: String): Flow<List<TrackingConflictEntity>>

    @Query("SELECT * FROM tracking_conflicts WHERE profile = :profile AND id = :id")
    suspend fun conflict(profile: String, id: Long): TrackingConflictEntity?

    @Query("UPDATE tracking_conflicts SET resolvedAt = :resolvedAt WHERE profile = :profile AND id = :id")
    suspend fun resolveConflict(profile: String, id: Long, resolvedAt: Long): Int

    @Upsert
    suspend fun putSyncState(entity: TrackingSyncStateEntity)

    @Query("SELECT * FROM tracking_sync_state WHERE profile = :profile AND service = :service")
    suspend fun syncState(profile: String, service: String): TrackingSyncStateEntity?

    @Query("SELECT * FROM tracking_sync_state WHERE profile = :profile ORDER BY service ASC")
    fun syncStates(profile: String): Flow<List<TrackingSyncStateEntity>>

    @Query("DELETE FROM tracking_bindings WHERE profile = :profile AND service = :service")
    suspend fun deleteBindings(profile: String, service: String)

    @Query("DELETE FROM tracking_baselines WHERE profile = :profile AND service = :service")
    suspend fun deleteBaselines(profile: String, service: String)

    @Query("DELETE FROM tracking_resumes WHERE profile = :profile AND service = :service")
    suspend fun deleteResumes(profile: String, service: String)

    @Query("DELETE FROM tracking_outbox WHERE profile = :profile AND service = :service")
    suspend fun deleteOutbox(profile: String, service: String)

    @Query("DELETE FROM tracking_conflicts WHERE profile = :profile AND service = :service")
    suspend fun deleteConflicts(profile: String, service: String)

    @Query("DELETE FROM tracking_sync_state WHERE profile = :profile AND service = :service")
    suspend fun deleteSyncState(profile: String, service: String)
}
