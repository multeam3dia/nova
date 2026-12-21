package de.nova.player.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

/** One finished offline file in the public Movies/Nova folder. */
@Entity(tableName = "downloads")
data class DownloadEntity(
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
    val localUri: String,
    val relativePath: String,
    val fileName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val addedAt: Long
)
