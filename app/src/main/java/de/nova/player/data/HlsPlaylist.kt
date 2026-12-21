package de.nova.player.data

/**
 * Reads HLS playlists for offline downloads. Only plain VOD streams are
 * supported: no encryption and no separate audio tracks. A test can check the
 * parser without a network.
 */
object HlsPlaylist {

    data class Variant(
        val url: String,
        val bandwidth: Long,
        val width: Int,
        val height: Int,
        val separateAudio: Boolean
    )

    data class Master(
        val variants: List<Variant>,
        val separateAudio: Boolean
    )

    data class Media(
        val segments: List<String>,
        val initUrl: String?,
        val encrypted: Boolean,
        val fmp4: Boolean,
        val complete: Boolean,
        val byteRange: Boolean
    )

    sealed interface Parsed {
        data class MasterList(val master: Master) : Parsed
        data class MediaList(val media: Media) : Parsed
        data object Invalid : Parsed
    }

    fun isPlaylist(text: String): Boolean =
        text.trimStart('\uFEFF', ' ', '\r', '\n', '\t').startsWith("#EXTM3U")

    fun parse(text: String, baseUrl: String): Parsed {
        val body = text.trimStart('\uFEFF')
        if (!body.trimStart().startsWith("#EXTM3U")) return Parsed.Invalid
        val lines = body.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        return if (lines.any { it.startsWith("#EXT-X-STREAM-INF:") }) {
            val parsed = parseMaster(lines, baseUrl) ?: return Parsed.Invalid
            Parsed.MasterList(parsed)
        } else {
            val media = parseMedia(lines, baseUrl)
            if (media.segments.isEmpty()) Parsed.Invalid else Parsed.MediaList(media)
        }
    }

    /** The variant with the most pixels, then the highest bandwidth. */
    fun bestVariant(master: Master): Variant? =
        master.variants.maxWithOrNull(
            compareBy<Variant> { it.width.toLong() * it.height.toLong() }
                .thenBy { it.bandwidth }
        )

    private fun parseMaster(lines: List<String>, baseUrl: String): Master? {
        val variants = ArrayList<Variant>()
        var pending: String? = null
        var separateAudio = lines.any {
            it.startsWith("#EXT-X-MEDIA:") && it.contains("TYPE=AUDIO", ignoreCase = true)
        }
        for (line in lines) {
            if (line.startsWith("#EXT-X-STREAM-INF:")) {
                pending = line
                continue
            }
            if (line.startsWith("#")) continue
            val info = pending ?: continue
            pending = null
            val resolution = Regex("""RESOLUTION=(\d+)x(\d+)""").find(info)
            val bandwidth = Regex("""BANDWIDTH=(\d+)""").find(info)?.groupValues?.get(1)?.toLongOrNull()
            val audio = Regex("""(?:^|[:,])\s*AUDIO=("[^"]*"|[^,\s]+)""").containsMatchIn(info)
            val url = resolve(baseUrl, line) ?: continue
            val variant = Variant(
                url = url,
                bandwidth = bandwidth ?: 0L,
                width = resolution?.groupValues?.get(1)?.toIntOrNull() ?: 0,
                height = resolution?.groupValues?.get(2)?.toIntOrNull() ?: 0,
                separateAudio = audio
            )
            if (audio) separateAudio = true
            variants.add(variant)
        }
        if (variants.isEmpty()) return null
        return Master(variants, separateAudio)
    }

    private fun parseMedia(lines: List<String>, baseUrl: String): Media {
        val segments = ArrayList<String>()
        var initUrl: String? = null
        var encrypted = false
        var complete = false
        var byteRange = false
        for (line in lines) {
            when {
                line.startsWith("#EXT-X-BYTERANGE:") -> byteRange = true
                line.startsWith("#EXT-X-KEY:") -> {
                    val method = Regex("""METHOD=([^,\s]+)""").find(line)
                        ?.groupValues?.get(1)?.trim('"')?.uppercase()
                    if (method != null && method != "NONE" && method != "IDENTITY") {
                        encrypted = true
                    }
                }
                line.startsWith("#EXT-X-MAP:") -> {
                    val uri = attribute(line, "URI")
                    if (!uri.isNullOrBlank()) initUrl = resolve(baseUrl, uri)
                }
                line.startsWith("#EXT-X-ENDLIST") -> complete = true
                line.startsWith("#EXT-X-PLAYLIST-TYPE:") &&
                    line.contains("VOD", ignoreCase = true) -> complete = true
                line.startsWith("#") -> Unit
                else -> resolve(baseUrl, line)?.let { segments.add(it) }
            }
        }
        val withoutQuery = segments.map { it.substringBefore('?').lowercase() }
        val fmp4 = initUrl != null || withoutQuery.any {
            it.endsWith(".m4s") || it.endsWith(".mp4") || it.endsWith(".m4v") ||
                it.endsWith(".m4a") || it.endsWith(".cmfv")
        }
        return Media(
            segments = segments,
            initUrl = initUrl,
            encrypted = encrypted,
            fmp4 = fmp4,
            complete = complete,
            byteRange = byteRange
        )
    }

    private fun attribute(line: String, name: String): String? {
        val match = Regex("""(?:^|[:,])\s*$name=("[^"]*"|[^,\s]+)""").find(line) ?: return null
        return match.groupValues[1].trim('"')
    }

    private fun resolve(baseUrl: String, reference: String): String? {
        val ref = reference.trim()
        if (ref.isEmpty()) return null
        if (ref.startsWith("http://") || ref.startsWith("https://")) return ref
        if (ref.startsWith("//")) return "https:$ref"
        return runCatching { java.net.URI(baseUrl).resolve(ref).toString() }.getOrNull()
            ?: run {
                val cut = baseUrl.substringBefore('?').substringBeforeLast('/')
                "$cut/$ref"
            }
    }
}
