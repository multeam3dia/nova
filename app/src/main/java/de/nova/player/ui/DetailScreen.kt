package de.nova.player.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import de.nova.player.core.Details
import de.nova.player.core.Episode
import de.nova.player.core.Errors
import de.nova.player.core.Kind
import de.nova.player.data.ContentCache
import de.nova.player.data.Diagnose
import de.nova.player.data.LibraryLogic
import de.nova.player.data.LibraryStore
import de.nova.player.data.ProgressEntry
import de.nova.player.data.Settings
import de.nova.player.data.SettingsStore
import de.nova.player.data.WatchEntry
import de.nova.player.source.Sources
import kotlinx.coroutines.launch

@Composable
fun DetailScreen(
    url: String,
    kindName: String,
    library: LibraryStore,
    settingsStore: SettingsStore,
    cache: ContentCache,
    posterFallback: String? = null,
    onSeen: (String) -> Unit = {},
    onBack: () -> Unit,
    onPlay: (Details, Episode) -> Unit
) {
    val kind = runCatching { Kind.valueOf(kindName) }.getOrDefault(Kind.ANIME)
    val source = Sources.of(kind)
    var details by remember(url) { mutableStateOf<Load<Details>>(Load.Loading) }
    var episodes by remember(url) { mutableStateOf<Load<List<Episode>>>(Load.Idle) }
    // Null until the details are there, so the app never starts on "Filme".
    var seasonIndex by remember(url) { mutableStateOf<Int?>(null) }
    var attempt by remember(url) { mutableStateOf(0) }
    var episodeAttempt by remember(url) { mutableStateOf(0) }
    val progress by library.progress.collectAsState()
    val settings by settingsStore.flow.collectAsState(initial = Settings())
    val scope = rememberCoroutineScope()

    // Opening the title counts as seen, so it leaves the "Neue Folgen" list.
    LaunchedEffect(url) { onSeen(url) }

    LaunchedEffect(url, attempt) {
        val cached = cache.details(url)
        if (cached != null) {
            details = Load.Ok(cached)
            return@LaunchedEffect
        }
        details = Load.Loading
        details = try {
            val fetched = source.details(url)
            cache.putDetails(url, fetched)
            Load.Ok(fetched)
        } catch (t: Throwable) {
            Diagnose.record("Details", t)
            Load.Fail(Errors.message(t))
        }
    }

    val loaded = (details as? Load.Ok)?.value
    // The last started episode or film of this title, if it is not finished.
    val resume = loaded?.let { d ->
        lastProgressFor(d, progress)?.takeIf {
            it.positionMs >= LibraryLogic.MIN_PROGRESS_MS && !it.finished
        }
    }

    // Start on the season of the last episode, else on season 1.
    LaunchedEffect(loaded?.url, progress) {
        val d = loaded ?: return@LaunchedEffect
        if (seasonIndex != null) return@LaunchedEffect
        seasonIndex = startSeasonIndex(d, progress)
    }

    LaunchedEffect(loaded?.url, seasonIndex, episodeAttempt) {
        val d = loaded ?: return@LaunchedEffect
        val index = seasonIndex ?: return@LaunchedEffect
        val season = d.seasons.getOrNull(index) ?: return@LaunchedEffect
        val cached = cache.episodes(season.url)
        if (cached != null) {
            episodes = Load.Ok(cached)
            return@LaunchedEffect
        }
        episodes = Load.Loading
        episodes = try {
            val fetched = source.episodes(season.url)
            cache.putEpisodes(season.url, fetched)
            Load.Ok(fetched)
        } catch (t: Throwable) {
            Diagnose.record("Folgen", t)
            Load.Fail(Errors.message(t))
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 4.dp, top = 4.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.Default.ArrowBack, contentDescription = "Zurück")
            }
            Text(
                text = when (kind) {
                    Kind.MOVIE -> "Film"
                    Kind.SERIES -> "Serie"
                    Kind.ANIME -> "Anime"
                },
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        when (val s = details) {
            Load.Idle, Load.Loading -> LoadingBox()
            is Load.Fail -> ErrorBox(s.message) { attempt++ }
            is Load.Ok -> {
                val d = s.value
                val listState = rememberLazyListState()
                // A focus jump up from the episodes scrolls right to the top,
                // so the cover is fully visible again, not only the first button.
                val toTop: () -> Unit = {
                    if (listState.firstVisibleItemIndex > 0 ||
                        listState.firstVisibleItemScrollOffset > 0
                    ) {
                        scope.launch { listState.scrollToItem(0) }
                    }
                }
                LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                    item(key = "header") {
                        Header(d, posterFallback, library, resume, onPlay, onFocus = toTop)
                    }
                    if (!d.single && d.seasons.isNotEmpty()) {
                        item(key = "seasons") {
                            ChipRow(
                                labels = d.seasons.map { it.label },
                                selected = seasonIndex ?: 0,
                                onSelect = { index ->
                                    // A second press on the same season reloads the
                                    // list after an error.
                                    if (index == seasonIndex) episodeAttempt++
                                    else {
                                        seasonIndex = index
                                        episodeAttempt = 0
                                    }
                                },
                                focusSelected = LocalIsTv.current
                            )
                        }
                    }
                    when (val e = episodes) {
                        Load.Idle, Load.Loading -> item(key = "episodes-loading") { InlineSpinner() }
                        is Load.Fail -> item(key = "episodes-error") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp)
                            ) {
                                Text(
                                    text = e.message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Row(modifier = Modifier.padding(top = 6.dp)) {
                                    FilledTonalButton(
                                        onClick = { episodeAttempt++ },
                                        modifier = Modifier.focusRing(RoundedCornerShape(24.dp))
                                    ) { Text("Nochmal versuchen") }
                                }
                            }
                        }
                        is Load.Ok -> {
                            val list = e.value
                            if (!d.single && list.isNotEmpty()) {
                                val watched = LibraryLogic.watchedCount(list, progress)
                                val next = LibraryLogic.nextUnwatched(list, progress)
                                item(key = "episode-controls") {
                                    EpisodeControls(
                                        watched = watched,
                                        total = list.size,
                                        next = next,
                                        hideWatched = settings.hideWatched,
                                        onToggleHide = {
                                            scope.launch {
                                                settingsStore.setHideWatched(!settings.hideWatched)
                                            }
                                        },
                                        onPlay = { onPlay(d, it) }
                                    )
                                }
                            }
                            val shown = when {
                                d.single -> list
                                settings.hideWatched -> LibraryLogic.unwatched(list, progress)
                                else -> list
                            }
                            if (!d.single && list.isNotEmpty() && shown.isEmpty()) {
                                item(key = "all-watched") {
                                    Text(
                                        text = "Alle Folgen gesehen.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                                    )
                                }
                            }
                            items(shown, key = { it.url }) { episode ->
                                val entry = progress[episode.url]
                                EpisodeRow(
                                    episode = episode,
                                    progress = entry?.takeIf { !it.finished }
                                        ?.percent?.takeIf { it > 0f },
                                    watched = entry?.finished == true,
                                    onClick = { onPlay(d, episode) }
                                )
                            }
                        }
                    }
                    item(key = "bottom-space") { Spacer(Modifier.height(24.dp)) }
                }
            }
        }
    }
}

@Composable
private fun Header(
    d: Details,
    posterFallback: String?,
    library: LibraryStore,
    resume: ProgressEntry?,
    onPlay: (Details, Episode) -> Unit,
    onFocus: () -> Unit = {}
) {
    val scope = rememberCoroutineScope()
    // The watchlist is a flow, so the button changes colour right away.
    val watchlist by library.watchlist.collectAsState()
    val saved = watchlist.containsKey(d.url)
    val detailPoster = d.poster?.takeIf { it.isNotBlank() }
    val fallback = posterFallback?.takeIf { it.isNotBlank() }
    var broken by remember(detailPoster) { mutableStateOf(false) }
    // A cover that does not load falls back to the picture from the search list.
    val poster = if (broken) fallback else detailPoster ?: fallback

    Column(
        Modifier
            .onFocusChanged { if (it.hasFocus) onFocus() }
            .padding(horizontal = 14.dp, vertical = 6.dp)
    ) {
        Row {
            Box(
                modifier = Modifier
                    .width(110.dp)
                    .height(165.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
            ) {
                if (poster != null) {
                    AsyncImage(
                        model = poster,
                        contentDescription = d.title,
                        contentScale = ContentScale.Crop,
                        onError = { broken = true },
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
            Column(Modifier.padding(start = 14.dp)) {
                Text(
                    text = d.title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground
                )
                val meta = listOfNotNull(d.year, d.rating, d.extra)
                    .filter { it.isNotBlank() }
                    .joinToString(" · ")
                if (meta.isNotBlank()) {
                    Text(
                        text = meta,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
                if (d.genres.isNotEmpty()) {
                    Text(
                        text = d.genres.joinToString(", "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                }
                if (resume != null) {
                    Row(modifier = Modifier.padding(top = 10.dp)) {
                        FilledTonalButton(
                            modifier = Modifier.focusRing(RoundedCornerShape(24.dp)),
                            onClick = {
                                onPlay(
                                    d,
                                    Episode(
                                        title = resume.title,
                                        url = resume.url,
                                        number = resume.number,
                                        season = resume.season,
                                        isMovie = d.single
                                    )
                                )
                            }
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text(resumeLabel(d, resume))
                        }
                    }
                }
                Row(
                    modifier = Modifier.padding(top = if (resume != null) 8.dp else 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (d.single) {
                        FilledTonalButton(
                            modifier = Modifier.focusRing(RoundedCornerShape(24.dp)),
                            onClick = { onPlay(d, Episode(d.title, d.url, 1, 0, true)) }
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Ansehen")
                        }
                    }
                    // A plain icon button is hard to hit with a remote, so this is a
                    // full button with a label next to the play button.
                    val toggle: () -> Unit = {
                        scope.launch {
                            library.toggleWatch(d.url) {
                                WatchEntry(
                                    url = d.url,
                                    title = d.title,
                                    poster = detailPoster,
                                    source = d.source.name,
                                    kind = d.kind.name,
                                    addedAt = System.currentTimeMillis()
                                )
                            }
                        }
                    }
                    val shape = RoundedCornerShape(24.dp)
                    // One button, only its colours and its label change. Two
                    // different buttons would drop the focus of the remote
                    // every time the user presses it.
                    FilledTonalButton(
                        onClick = toggle,
                        colors = if (saved) {
                            ButtonDefaults.filledTonalButtonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            )
                        } else ButtonDefaults.filledTonalButtonColors(),
                        modifier = Modifier
                            .padding(start = 12.dp)
                            .focusRing(shape)
                    ) {
                        Icon(
                            if (saved) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                            contentDescription = null
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(if (saved) "In Favoriten" else "Favoriten")
                    }
                }
            }
        }
        if (!d.description.isNullOrBlank()) {
            Text(
                text = d.description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 6,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 12.dp)
            )
        }
    }
}

@Composable
private fun EpisodeControls(
    watched: Int,
    total: Int,
    next: Episode?,
    hideWatched: Boolean,
    onToggleHide: () -> Unit,
    onPlay: (Episode) -> Unit
) {
    Column(Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "$watched von $total gesehen",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            FilterChip(
                selected = hideWatched,
                onClick = onToggleHide,
                label = { Text("Gesehene ausblenden") },
                leadingIcon = if (hideWatched) {
                    {
                        Icon(
                            Icons.Filled.Check,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                } else null,
                modifier = Modifier.focusRing(CircleShape)
            )
        }
        if (next != null) {
            val label = if (next.number > 0) "Nächste Folge (E${next.number})"
            else "Nächste Folge"
            Row(modifier = Modifier.padding(top = 6.dp)) {
                FilledTonalButton(
                    onClick = { onPlay(next) },
                    modifier = Modifier.focusRing(RoundedCornerShape(24.dp))
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(label)
                }
            }
        }
    }
}

@Composable
private fun EpisodeRow(
    episode: Episode,
    progress: Float?,
    watched: Boolean = false,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .focusRing(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = if (episode.isMovie) "Film" else "E${episode.number}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.width(46.dp)
            )
            Text(
                text = episode.title,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (watched) {
                Icon(
                    Icons.Filled.Check,
                    contentDescription = "Gesehen",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
            } else {
                Icon(
                    Icons.Default.PlayArrow,
                    contentDescription = "Abspielen",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
        if (progress != null) {
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp)
                    .height(3.dp),
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}

/**
 * The season of the last watched episode, else season 1. "Filme" never wins:
 * the user picks the films by hand.
 */
/** The newest progress entry that belongs to this title. */
private fun lastProgressFor(d: Details, progress: Map<String, ProgressEntry>): ProgressEntry? {
    val prefix = d.url.trimEnd('/') + "/"
    return progress.values
        .filter { it.kind == d.kind.name }
        .filter { it.showTitle == d.title || it.url == d.url || it.url.startsWith(prefix) }
        .maxByOrNull { it.updatedAt }
}

private fun resumeLabel(d: Details, entry: ProgressEntry): String {
    if (d.single) return "Weiterspielen"
    val parts = listOfNotNull(
        entry.season.takeIf { it > 0 }?.let { "S$it" },
        entry.number.takeIf { it > 0 }?.let { "E$it" }
    )
    return if (parts.isEmpty()) "Weiterspielen" else "Weiterspielen (${parts.joinToString(" · ")})"
}

private fun startSeasonIndex(d: Details, progress: Map<String, ProgressEntry>): Int {
    if (d.seasons.isEmpty()) return 0
    val watched = lastProgressFor(d, progress)?.season
    if (watched != null && watched > 0) {
        val index = d.seasons.indexOfFirst { it.number == watched }
        if (index >= 0) return index
    }
    val first = d.seasons.indexOfFirst { it.number == 1 }
    if (first >= 0) return first
    return d.seasons.indexOfFirst { it.number != null }.takeIf { it >= 0 } ?: 0
}

