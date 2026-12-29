package de.nova.player.player

import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import de.nova.player.core.Net
import de.nova.player.core.Stream

/**
 * Headers for ExoPlayer's HTTP data source. A separate setUserAgent call
 * would add a second User-Agent line next to this map, and some hoster CDNs
 * answer duplicate User-Agent headers with HTTP 403.
 */
internal fun playbackHeaders(stream: Stream, defaultUserAgent: String = Net.UA): Map<String, String> =
    buildMap {
        val streamAgent = stream.headers.entries
            .firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }
            ?.value
            ?.takeIf { it.isNotBlank() }
        put("User-Agent", streamAgent ?: defaultUserAgent)
        stream.referer?.takeIf { it.isNotBlank() }?.let { put("Referer", it) }
        stream.headers.forEach { (name, value) ->
            if (!name.equals("User-Agent", ignoreCase = true)) put(name, value)
        }
    }

/** Builds the player data source with one User-Agent header only. */
@androidx.annotation.OptIn(UnstableApi::class)
internal fun playbackDataSourceFactory(stream: Stream): OkHttpDataSource.Factory =
    OkHttpDataSource.Factory(Net.streamClient)
        .setDefaultRequestProperties(playbackHeaders(stream))
