package de.nova.player.metadata

import de.nova.player.core.Kind
import java.net.URLEncoder

interface MetadataProvider {
    val origin: MetadataOrigin
    suspend fun search(title: String, year: Int? = null, kind: Kind? = null): List<MetadataCandidate>
    suspend fun byImdb(imdbId: String, kind: Kind): MetadataCandidate? = null
    suspend fun byTmdb(tmdbId: Int, kind: Kind): MetadataCandidate? = null
}

sealed interface MdbListAuth {
    data class ApiKey(val key: String) : MdbListAuth
    data class Bearer(val accessToken: String) : MdbListAuth
}

internal fun enc(value: String): String =
    URLEncoder.encode(value, "UTF-8").replace("+", "%20")
