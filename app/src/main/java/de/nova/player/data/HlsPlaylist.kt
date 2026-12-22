package de.nova.player.data

/**
 * Reads HLS playlists for offline downloads. VOD streams with clear segments
 * or AES-128 encryption are supported. Separate audio tracks and other
 * encryption methods are marked so the downloader can reject them safely.
 * A test can check the parser without a network.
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

    data class MediaKey(val uri: String, val iv: ByteArray? = null)

    data class Media(
        val segments: List<String>,
        val initUrl: String?,
        val encrypted: Boolean,
        val fmp4: Boolean,
        val complete: Boolean,
        val byteRange: Boolean,
        val keys: List<MediaKey?> = emptyList(),
        val mediaSequence: Long = 0L,
        val unsupportedEncryption: Boolean = false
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

    /** The best variant that already contains audio, or null when all are separate. */
    fun bestMuxedVariant(master: Master): Variant? =
        master.variants.filter { !it.separateAudio }.maxWithOrNull(
            compareBy<Variant> { it.width.toLong() * it.height.toLong() }
                .thenBy { it.bandwidth }
        )

    /**
     * Variants the downloader may use, best quality first. Variants with
     * separate audio are skipped when any other variant exists.
     */
    fun downloadVariants(master: Master): List<Variant> {
        val pool = if (master.separateAudio) {
            master.variants.filter { !it.separateAudio }
        } else {
            master.variants
        }
        return pool.sortedWith(
            compareByDescending<Variant> { it.width.toLong() * it.height.toLong() }
                .thenByDescending { it.bandwidth }
        )
    }

    /** True when a media playlist can be saved without protection or missing parts. */
    fun downloadable(media: Media): Boolean =
        !media.unsupportedEncryption &&
            media.complete &&
            !media.byteRange &&
            media.segments.isNotEmpty() &&
            (!media.encrypted || media.keys.size == media.segments.size)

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
        val keys = ArrayList<MediaKey?>()
        var initUrl: String? = null
        var encrypted = false
        var unsupportedEncryption = false
        var complete = false
        var byteRange = false
        var mediaSequence = 0L
        var currentKey: MediaKey? = null
        for (line in lines) {
            when {
                line.startsWith("#EXT-X-MEDIA-SEQUENCE:") -> {
                    mediaSequence = line.substringAfter(':').trim().toLongOrNull() ?: 0L
                }
                line.startsWith("#EXT-X-BYTERANGE:") -> byteRange = true
                line.startsWith("#EXT-X-KEY:") -> {
                    val method = attribute(line, "METHOD")?.trim()?.uppercase()
                    when (method) {
                        null, "NONE" -> currentKey = null
                        "AES-128" -> {
                            val uri = attribute(line, "URI")?.let { resolve(baseUrl, it) }
                            val format = attribute(line, "KEYFORMAT")?.trim()
                            val ivValue = attribute(line, "IV")?.trim()
                            val iv = parseIv(ivValue)
                            val identity = format == null || format.equals("identity", ignoreCase = true)
                            if (uri.isNullOrBlank() || !identity ||
                                (ivValue != null && iv == null)
                            ) {
                                encrypted = true
                                unsupportedEncryption = true
                                currentKey = null
                            } else {
                                encrypted = true
                                currentKey = MediaKey(uri, iv)
                            }
                        }
                        else -> {
                            encrypted = true
                            unsupportedEncryption = true
                            currentKey = null
                        }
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
                else -> resolve(baseUrl, line)?.let { url ->
                    segments.add(url)
                    keys.add(currentKey)
                }
            }
        }
        val withoutQuery = segments.map { it.substringBefore('?').lowercase() }
        val fmp4 = initUrl != null || withoutQuery.any {
            it.endsWith(".m4s") || it.endsWith(".mp4") || it.endsWith(".m4v") ||
                it.endsWith(".m4a") || it.endsWith(".cmfv")
        }
        if (fmp4 && keys.any { it != null }) unsupportedEncryption = true
        return Media(
            segments = segments,
            initUrl = initUrl,
            encrypted = encrypted,
            fmp4 = fmp4,
            complete = complete,
            byteRange = byteRange,
            keys = keys,
            mediaSequence = mediaSequence,
            unsupportedEncryption = unsupportedEncryption
        )
    }

    private fun parseIv(value: String?): ByteArray? {
        if (value == null) return null
        val raw = value.removePrefix("0x").removePrefix("0X")
        if (raw.length != 32 || raw.any { it.digitToIntOrNull(16) == null }) return null
        return ByteArray(16) { index ->
            raw.substring(index * 2, index * 2 + 2).toInt(16).toByte()
        }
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
