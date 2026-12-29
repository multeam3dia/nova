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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.nova.player.core.Card
import de.nova.player.core.Errors
import de.nova.player.core.Kind
import de.nova.player.core.PersonHit
import de.nova.player.core.SourceId
import de.nova.player.data.Diagnose
import de.nova.player.data.PersonWorks
import de.nova.player.data.QuickInfoArea
import de.nova.player.data.SettingsStore
import de.nova.player.data.TitleDiagnose
import de.nova.player.source.Sources
import kotlinx.coroutines.CancellationException

/**
 * Shows the titles of one person. The person comes from a search result chip.
 */
@Composable
fun PersonScreen(
    url: String,
    name: String,
    role: String?,
    kindName: String,
    sourceName: String,
    settingsStore: SettingsStore,
    onOpen: (Card) -> Unit,
    onBack: () -> Unit,
    extraLinksRaw: String = ""
) {
    // Wait for the stored setting before the first request, so an "off"
    // never asks the extra film source once by accident.
    val settings by settingsStore.flow.collectAsState(initial = null)
    val extraMovieSource = settings?.extraMovieSource
    val kind = runCatching { Kind.valueOf(kindName) }.getOrDefault(Kind.SERIES)
    val source = runCatching { Sources.byId(SourceId.valueOf(sourceName)) }.getOrNull()
        ?: Sources.of(kind)
    var attempt by remember(url) { mutableStateOf(0) }
    var state by remember(url) { mutableStateOf<Load<List<Card>>>(Load.Loading) }

    LaunchedEffect(url, extraLinksRaw, extraMovieSource, attempt) {
        val useExtra = extraMovieSource ?: return@LaunchedEffect
        state = Load.Loading
        val extraLinks = PersonWorks.decodeExtra(extraLinksRaw).filter {
            useExtra || it.source != SourceId.HD_FILME
        }
        val person = PersonHit(
            name = name,
            url = url,
            role = role,
            source = source.id,
            kind = kind,
            extraLinks = extraLinks
        )
        state = try {
            Load.Ok(PersonWorks.load(person, useExtra) { Diagnose.log("Person", it) })
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            val urls = (listOf(url) + extraLinks.map { it.url })
                .filter { it.isNotBlank() }
                .joinToString(", ")
            Diagnose.record(
                "Person",
                "Name=${TitleDiagnose.quoted(name)}, Art=${kind.name}, " +
                    "Quelle=${source.id.name}, URLs=$urls",
                t
            )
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
            IconButton(
                onClick = onBack,
                modifier = Modifier.buttonHint("Zurück", "Schließt diese Ansicht und kehrt zur vorherigen zurück.")
            ) {
                Icon(Icons.Default.ArrowBack, contentDescription = "Zurück")
            }
            Column(
                Modifier
                    .weight(1f)
                    .padding(bottom = 4.dp)
            ) {
                Text(
                    text = name.ifBlank { kind.single },
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!role.isNullOrBlank()) {
                    Text(
                        text = role,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            when (val s = state) {
                Load.Idle, Load.Loading -> LoadingBox()
                is Load.Fail -> ErrorBox(s.message) { attempt++ }
                is Load.Ok -> if (s.value.isEmpty()) {
                    EmptyBox("Keine Titel gefunden.")
                } else {
                    PosterGrid(
                        cards = s.value,
                        onOpen = onOpen,
                        focusFirst = LocalIsTv.current,
                        quickInfoArea = QuickInfoArea.PERSON
                    )
                }
            }
        }
    }
}
