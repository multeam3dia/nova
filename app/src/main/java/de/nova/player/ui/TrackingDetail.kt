package de.nova.player.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import de.nova.player.NovaApp
import de.nova.player.core.Episode
import de.nova.player.core.Kind
import de.nova.player.core.SourceId
import de.nova.player.tracking.RemoteItem
import de.nova.player.tracking.TrackKind
import de.nova.player.tracking.TrackingBinding
import de.nova.player.tracking.TrackingDetailLogic
import de.nova.player.tracking.TrackingErrors
import de.nova.player.tracking.TrackingService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private val SERVICE_ORDER = listOf(
    TrackingService.SIMKL,
    TrackingService.MDBLIST,
    TrackingService.MAL
)

@Composable
fun TrackingChipRow(
    services: Set<TrackingService>,
    watched: Map<TrackingService, Int>,
    total: Int?,
    titleKey: String,
    bindings: List<TrackingBinding>,
    onBind: (TrackingService) -> Unit,
    modifier: Modifier = Modifier,
    showUnbound: Boolean = true
) {
    val ordered = SERVICE_ORDER.filter { it in services }
    if (ordered.isEmpty()) return
    val localBindings = bindings.filter { it.titleKey == titleKey }
    val visible = ordered.filter {
        TrackingDetailLogic.visible(it, titleKey, localBindings, showUnbound)
    }
    if (visible.isEmpty()) return
    val unbound = ordered.filter { !TrackingDetailLogic.bound(it, titleKey, localBindings) }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        for (service in visible) {
            FilterChip(
                selected = false,
                onClick = { onBind(service) },
                label = {
                    Text(
                        text = TrackingDetailLogic.label(
                            service = service,
                            watched = watched[service] ?: 0,
                            total = total,
                            bound = TrackingDetailLogic.bound(service, titleKey, localBindings)
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                modifier = Modifier
                    .heightIn(min = 44.dp)
                    .focusRing(CircleShape)
                    .buttonHint("Zuordnen", "Öffnet die Zuordnung des Titels zu diesem Dienst.")
            )
        }
        if (showUnbound && unbound.isNotEmpty()) {
            FilledTonalButton(
                onClick = { onBind(unbound.first()) },
                modifier = Modifier
                    .heightIn(min = 44.dp)
                    .focusRing(RoundedCornerShape(24.dp))
                    .buttonHint("Zuordnen", "Ordnet den Titel beim ersten offenen Dienst zu.")
            ) {
                Text("Zuordnen")
            }
        }
    }
}

@Composable
fun TrackingBindDialog(
    profile: String,
    kind: Kind,
    titleKey: String,
    title: String,
    source: SourceId,
    services: Set<TrackingService>,
    initialService: TrackingService,
    episodes: List<Episode>,
    trackingEnabled: Boolean,
    film: Boolean = false,
    onDismiss: () -> Unit,
    onBound: (List<Episode>) -> Unit
) {
    val context = LocalContext.current
    val app = context.applicationContext as NovaApp
    val scope = rememberCoroutineScope()
    val ordered = remember(services) { SERVICE_ORDER.filter { it in services } }
    var service by remember(initialService, services) {
        mutableStateOf(
            if (initialService in services) initialService else ordered.firstOrNull() ?: initialService
        )
    }
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<RemoteItem>>(emptyList()) }
    var note by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var binding by remember { mutableStateOf(false) }
    var searched by remember { mutableStateOf(false) }

    LaunchedEffect(service) {
        results = emptyList()
        note = null
        searched = false
    }

    LaunchedEffect(services) {
        if (ordered.isNotEmpty() && service !in ordered) {
            service = ordered.first()
        }
        if (ordered.isEmpty()) {
            results = emptyList()
            note = "Kein Dienst verfügbar."
            searched = false
        }
    }

    fun search() {
        if (!trackingEnabled || loading || ordered.isEmpty() || service !in ordered) return
        val text = query.trim()
        if (text.isEmpty()) {
            note = "Suchbegriff eingeben."
            results = emptyList()
            searched = false
            return
        }
        scope.launch {
            loading = true
            note = null
            results = emptyList()
            try {
                if (!trackingEnabled) return@launch
                if (!app.tracking.connected(profile, service)) {
                    note = "Nicht verbunden."
                    return@launch
                }
                if (!trackingEnabled) return@launch
                val found = if (film && kind == Kind.ANIME) {
                    when (service) {
                        TrackingService.MDBLIST ->
                            app.tracking.search(service, text, TrackKind.MOVIE)
                        TrackingService.SIMKL ->
                            (app.tracking.search(service, text, TrackKind.ANIME) +
                                app.tracking.search(service, text, TrackKind.MOVIE))
                                .distinctBy { it.remoteId }
                        else -> app.tracking.search(service, text, TrackKind.ANIME)
                    }
                } else app.tracking.search(service, text, kind.toTrackKind())
                if (!trackingEnabled) return@launch
                results = found
                searched = true
                if (found.isEmpty()) note = "Keine Treffer."
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                results = emptyList()
                note = TrackingErrors.publicMessage(service, t)
            } finally {
                loading = false
            }
        }
    }

    fun bind(item: RemoteItem) {
        if (!trackingEnabled || binding || ordered.isEmpty() || service !in ordered) return
        scope.launch {
            binding = true
            note = null
            try {
                if (!trackingEnabled) return@launch
                val ok = app.tracking.bind(
                    profile = profile,
                    service = service,
                    titleKey = titleKey,
                    kind = kind,
                    title = title,
                    source = source,
                    remote = item
                )
                if (ok) {
                    onBound(episodes)
                    onDismiss()
                } else {
                    note = "Zuordnung fehlgeschlagen."
                }
            } catch (c: CancellationException) {
                throw c
            } catch (_: Throwable) {
                note = "Zuordnung fehlgeschlagen."
            } finally {
                binding = false
            }
        }
    }

    if (!trackingEnabled) return

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        BoxWithConstraints(contentAlignment = Alignment.Center) {
            val maxDialogWidth = minOf(560.dp, maxWidth * 0.92f)
            val maxDialogHeight = (maxHeight * 0.88f).coerceAtLeast(220.dp)
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 6.dp,
                modifier = Modifier
                    .widthIn(max = maxDialogWidth)
                    .fillMaxWidth()
                    .heightIn(max = maxDialogHeight)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(20.dp)
                ) {
                    Text(
                        text = "Zuordnung",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = title.ifBlank { titleKey },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                    if (ordered.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(top = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            for (candidate in ordered) {
                                FilterChip(
                                    selected = candidate == service,
                                    onClick = {
                                        service = candidate
                                        query = ""
                                    },
                                    label = { Text(serviceName(candidate)) },
                                    modifier = Modifier
                                        .heightIn(min = 44.dp)
                                        .focusRing(CircleShape)
                                        .buttonHint(
                                            serviceName(candidate),
                                            "Legt fest, bei welchem Dienst die Suche und Zuordnung läuft."
                                        )
                                )
                            }
                        }
                    } else {
                        Text(
                            text = "Kein Dienst verfügbar.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 10.dp)
                        )
                    }
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        label = { Text("Titel suchen") },
                        singleLine = true,
                        enabled = ordered.isNotEmpty(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 12.dp)
                    )
                    Row(
                        modifier = Modifier.padding(top = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { search() },
                            enabled = trackingEnabled && ordered.isNotEmpty() &&
                                service in ordered && !loading && !binding,
                            modifier = Modifier
                                .heightIn(min = 44.dp)
                                .focusRing(RoundedCornerShape(24.dp))
                                .buttonHint("Suchen", "Startet die Suche nach dem eingegebenen Titel beim gewählten Dienst.")
                        ) {
                            Text(if (loading) "Suche …" else "Suchen")
                        }
                        TextButton(
                            onClick = onDismiss,
                            modifier = Modifier
                                .heightIn(min = 44.dp)
                                .focusRing(RoundedCornerShape(24.dp))
                                .buttonHint("Abbrechen", "Schließt den Dialog, ohne zu speichern.")
                        ) {
                            Text("Abbrechen")
                        }
                    }
                    if (note != null) {
                        Text(
                            text = note.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 8.dp)
                        )
                    }
                    if (results.isNotEmpty()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            for (item in results) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .background(
                                            MaterialTheme.colorScheme.surfaceVariant,
                                            RoundedCornerShape(10.dp)
                                        )
                                        .focusRing(RoundedCornerShape(10.dp))
                                        .clickable(
                                            enabled = trackingEnabled && ordered.isNotEmpty() &&
                                                service in ordered && !binding
                                        ) {
                                            bind(item)
                                        }
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            text = item.title,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        val year = item.year?.toString()
                                        if (year != null) {
                                            Text(
                                                text = year,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun serviceName(service: TrackingService): String = when (service) {
    TrackingService.SIMKL -> "Simkl"
    TrackingService.MDBLIST -> "MDBList"
    TrackingService.MAL -> "MAL"
}

private fun Kind.toTrackKind(): TrackKind = when (this) {
    Kind.MOVIE -> TrackKind.MOVIE
    Kind.SERIES -> TrackKind.SHOW
    Kind.ANIME -> TrackKind.ANIME
}
