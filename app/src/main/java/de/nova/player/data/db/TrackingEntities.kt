package de.nova.player.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "tracking_bindings",
    primaryKeys = ["profile", "titleKey", "service", "bucket"]
)
data class TrackingBindingEntity(
    val profile: String,
    val titleKey: String,
    val service: String,
    val bucket: String,
    val remoteId: String,
    val manual: Boolean,
    val numbering: String,
    val title: String,
    val updatedAt: Long,
    val kind: String = "",
    val source: String = "",
    val remoteKind: String = "",
    val remoteIds: String = ""
)

@Entity(
    tableName = "tracking_remote",
    primaryKeys = ["profile", "service", "remoteId"]
)
data class TrackingRemoteEntity(
    val profile: String,
    val service: String,
    val remoteId: String,
    val payload: String,
    val fetchedAt: Long
)

@Entity(
    tableName = "tracking_baselines",
    primaryKeys = ["profile", "titleKey", "service", "bucket"]
)
data class TrackingBaselineEntity(
    val profile: String,
    val titleKey: String,
    val service: String,
    val bucket: String,
    val payload: String,
    val updatedAt: Long
)

@Entity(
    tableName = "tracking_resumes",
    primaryKeys = ["profile", "episodeKey", "service"]
)
data class TrackingResumeEntity(
    val profile: String,
    val episodeKey: String,
    val service: String,
    val percent: Int,
    val updatedAt: Long,
    val consumed: Boolean
)

@Entity(
    tableName = "tracking_outbox",
    indices = [Index(value = ["profile", "service", "intentKey"], unique = true)]
)
data class TrackingOutboxEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val profile: String,
    val service: String,
    val coalesceKey: String?,
    val intentKey: String,
    val payload: String,
    val state: String,
    val attempts: Int,
    val nextAttemptAt: Long,
    val lastError: String?,
    val createdAt: Long,
    val updatedAt: Long
)

@Entity(tableName = "tracking_conflicts")
data class TrackingConflictEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val profile: String,
    val service: String,
    val titleKey: String,
    val bucket: String,
    val mediaKey: String?,
    val field: String,
    val localValue: String,
    val remoteValue: String,
    val createdAt: Long,
    val resolvedAt: Long?
)

@Entity(
    tableName = "tracking_sync_state",
    primaryKeys = ["profile", "service"]
)
data class TrackingSyncStateEntity(
    val profile: String,
    val service: String,
    val lastSuccessAt: Long,
    val lastError: String?,
    val reportJson: String?,
    val updatedAt: Long
)
