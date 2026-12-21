package de.nova.player.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * One waiting or started download. The row is written when the user starts a
 * download and removed when it is finished, failed or cancelled. After an app
 * crash the row brings the task back on the next start.
 */
@Entity(tableName = "download_queue")
data class DownloadQueueEntity(
    @PrimaryKey val key: String,
    val showTitle: String,
    val title: String,
    val kind: String,
    val source: String,
    val poster: String?,
    val season: Int,
    val number: Int,
    val seasonLabel: String,
    val pageUrl: String,
    val sequence: Long,
    val state: String,
    val message: String?,
    val partialUri: String?,
    val partialBytes: Long,
    val partialSegments: Int,
    val partialTag: String
)
