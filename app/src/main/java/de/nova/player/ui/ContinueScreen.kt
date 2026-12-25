package de.nova.player.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import de.nova.player.core.Details
import de.nova.player.core.Episode
import de.nova.player.core.Errors
import de.nova.player.core.Kind
import de.nova.player.core.SourceId
import de.nova.player.data.ContentCache
import de.nova.player.data.ContinueLogic
import de.nova.player.data.ContinueTarget
import de.nova.player.data.Diagnose
import de.nova.player.data.LibraryStore
import de.nova.player.data.TitleDiagnose
import de.nova.player.source.Sources
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Resolves a finished "Weiterschauen" entry like the "Weiterspielen" button on
 * the title page: resume an unfinished episode or start the next unwatched one.
 */
@Composable
fun ContinueScreen(
    url: String,
    kindName: String,
    sourceName: String,
    startSeason: Int,
    library: LibraryStore,
    cache: ContentCache,
    onPlay: (Details, Episode) -> Unit,
    onOpenTitle: () -> Unit,
    onBack: () -> Unit
) {
    val kind = runCatching { Kind.valueOf(kindName) }.getOrDefault(Kind.SERIES)
    val source = runCatching { SourceId.valueOf(sourceName) }.getOrNull()
        ?.let { Sources.byId(it) } ?: Sources.of(kind)
    val progressLoaded by library.progressLoaded.collectAsState()
    var attempt by remember(url) { mutableStateOf(0) }
    var error by remember(url) { mutableStateOf<String?>(null) }

    LaunchedEffect(url, attempt, progressLoaded) {
        if (!progressLoaded) return@LaunchedEffect
        error = null
        try {
            val (details, target) = withContext(Dispatchers.IO) {
                val cached = cache.details(url)
                val raw = cached ?: source.details(url)
                val details = if (raw.kind == kind) raw else raw.copy(kind = kind)
                if (details != cached) cache.putDetails(url, details)
                val progress = library.progress.value
                val target = ContinueLogic.resolve(details, progress, startSeason) { season ->
                    cache.episodes(season.url)
                        ?: source.episodes(season.url).also { cache.putEpisodes(season.url, it) }
                }
                details to target
            }
            when (target) {
                is ContinueTarget.Play -> onPlay(details, target.episode)
                ContinueTarget.OpenTitle -> onOpenTitle()
            }
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            Diagnose.record(
                "Weiterschauen",
                "Art=${kind.name}, Quelle=${source.id.name}, Slug=${TitleDiagnose.slug(url)}",
                t
            )
            error = Errors.message(t)
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 4.dp, top = 4.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.buttonHint("Zurück", "Schließt diese Ansicht und kehrt zur vorherigen zurück.")
            ) {
                Icon(Icons.Default.ArrowBack, contentDescription = "Zurück")
            }
        }
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            val message = error
            if (message == null) {
                LoadingBox("Wird fortgesetzt …")
            } else {
                ErrorBox(message) { attempt++ }
            }
        }
    }
}
