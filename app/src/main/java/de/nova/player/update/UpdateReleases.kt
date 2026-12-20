package de.nova.player.update

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
private data class GitHubAsset(
    val name: String? = null,
    @SerialName("browser_download_url") val url: String? = null,
    val size: Long? = null
)

@Serializable
private data class GitHubRelease(
    @SerialName("tag_name") val tagName: String? = null,
    val name: String? = null,
    val body: String? = null,
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    val assets: List<GitHubAsset>? = null
)

/**
 * Pure rules for the GitHub release list. Separated from the network and
 * Android code, so the choice of the newest version stays easy to test.
 */
object UpdateReleases {
    /** Releases per GitHub page. */
    const val PAGE_SIZE = 100

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    /** One parsed page. [rawCount] counts all releases on the page. */
    data class Page(val rawCount: Int, val releases: List<UpdateRelease>)

    /**
     * Reads the releases of one GitHub answer. Drafts, pre-releases and
     * releases without an APK asset are dropped, because they cannot be
     * installed.
     */
    fun parsePage(body: String): Page {
        val raw = runCatching { json.decodeFromString<List<GitHubRelease>>(body) }.getOrNull()
            ?: return Page(0, emptyList())
        val releases = raw.mapNotNull { release ->
            if (release.draft || release.prerelease) return@mapNotNull null
            val asset = release.assets.orEmpty()
                .firstOrNull { it.name.orEmpty().endsWith(".apk", ignoreCase = true) }
                ?: return@mapNotNull null
            val url = asset.url.orEmpty()
            if (url.isBlank()) return@mapNotNull null
            val tag = release.tagName.orEmpty().ifBlank { release.name.orEmpty() }
            UpdateRelease(
                tag = tag,
                name = release.name.orEmpty().ifBlank { tag },
                apkUrl = url,
                apkSize = asset.size ?: 0L,
                notes = release.body.orEmpty().take(ReleaseNotes.MAX_RAW_CHARS)
            )
        }
        return Page(raw.size, releases)
    }

    /**
     * The release with the highest version tag. GitHub lists releases by
     * creation date, so the first release is not always the newest version.
     */
    fun newest(releases: List<UpdateRelease>): UpdateRelease? =
        releases.reduceOrNull { best, candidate ->
            if (Version.isNewer(candidate.tag, best.tag)) candidate else best
        }
}
