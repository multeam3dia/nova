package de.nova.player.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity

/**
 * One resume position. The profile column is already there so that several
 * profiles can share one database later.
 */
@Entity(tableName = "progress", primaryKeys = ["profile", "episode_key"])
data class ProgressEntity(
    val profile: String,
    @ColumnInfo(name = "episode_key") val episodeKey: String,
    val title: String,
    val showTitle: String,
    val url: String,
    val source: String,
    val kind: String,
    val poster: String?,
    val season: Int,
    val number: Int,
    val positionMs: Long,
    val durationMs: Long,
    val updatedAt: Long,
    @ColumnInfo(defaultValue = "0") val hidden: Boolean = false
)

@Entity(tableName = "watchlist", primaryKeys = ["profile", "url"])
data class WatchEntity(
    val profile: String,
    val url: String,
    val title: String,
    val poster: String?,
    val source: String,
    val kind: String,
    val addedAt: Long
)
