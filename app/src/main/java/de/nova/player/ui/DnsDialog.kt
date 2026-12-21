package de.nova.player.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import de.nova.player.core.DnsProviders
import de.nova.player.core.DnsResolver
import de.nova.player.data.SettingsStore
import de.nova.player.source.SourceDomains
import kotlinx.coroutines.launch

/**
 * Shows up after the sources fail because names cannot be resolved. The DNS
 * server can be chosen right here, so the user needs no detour through the
 * settings. The full section with the same choice stays in the settings.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DnsDialog(
    store: SettingsStore,
    currentProvider: String,
    onClose: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val providers = DnsProviders.all
    var selected by remember { mutableStateOf(DnsProviders.parse(currentProvider)) }
    var testing by remember { mutableStateOf(false) }
    var testRun by remember { mutableStateOf(0) }
    var note by remember { mutableStateOf<String?>(null) }
    val selectedIndex = providers.indexOfFirst { it.id == selected }.coerceAtLeast(0)

    fun testDns() {
        if (testing) return
        testing = true
        note = "DNS wird getestet …"
        val run = ++testRun
        val provider = selected
        scope.launch {
            val result = DnsResolver.test(provider, SourceDomains.dnsTestHosts())
            if (run != testRun) return@launch
            note = when {
                result.allAnswered -> "DNS antwortet für alle Quellen."
                result.answered > 0 ->
                    "DNS antwortet nur für ${result.answered} von ${result.total} Quellen."
                else -> "Keine Antwort. Bitte einen anderen Server wählen oder die Verbindung prüfen."
            }
            testing = false
        }
    }

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        BoxWithConstraints(contentAlignment = Alignment.Center) {
            val maxDialogWidth = minOf(520.dp, maxWidth * 0.92f)
            val maxDialogHeight = (maxHeight * 0.88f).coerceAtLeast(180.dp)
            val maxButtonWidth = (maxDialogWidth - 40.dp).coerceAtLeast(0.dp)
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
                        .padding(20.dp)
                ) {
                    Text(
                        text = "Quellen nicht erreichbar",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Column(
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                    ) {
                        Text(
                            text = "Das kann an einer DNS-Sperre liegen. Wähle einen anderen " +
                                "DNS-Server. Nova nutzt dann DNS über HTTPS.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 12.dp)
                        )
                        Text(
                            text = "DNS-Server",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(top = 14.dp)
                        )
                        ChipFlow(
                            labels = providers.map { it.label },
                            selected = selectedIndex,
                            onSelect = { index ->
                                providers.getOrNull(index)?.let {
                                    testRun++
                                    testing = false
                                    selected = it.id
                                    note = null
                                }
                            },
                            modifier = Modifier.padding(top = 4.dp),
                            focusSelected = true,
                            markSelected = true
                        )
                        Text(
                            text = "„System“ nutzt den DNS-Server des Geräts. Nach dem Wechsel " +
                                "die Seite neu laden.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 8.dp)
                        )
                        note?.let { text ->
                            Text(
                                text = text,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(top = 8.dp)
                            )
                        }
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(top = 14.dp)
                    ) {
                        Button(
                            onClick = {
                                scope.launch {
                                    store.setDnsProvider(selected)
                                    onClose()
                                }
                            },
                            modifier = Modifier
                                .widthIn(max = maxButtonWidth)
                                .focusRing(RoundedCornerShape(24.dp))
                        ) {
                            Text(
                                "Übernehmen",
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        FilledTonalButton(
                            onClick = { testDns() },
                            modifier = Modifier
                                .widthIn(max = maxButtonWidth)
                                .focusRing(RoundedCornerShape(24.dp))
                        ) {
                            Text(
                                if (testing) "Test läuft …" else "DNS testen",
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        FilledTonalButton(
                            onClick = onClose,
                            modifier = Modifier
                                .widthIn(max = maxButtonWidth)
                                .focusRing(RoundedCornerShape(24.dp))
                        ) {
                            Text(
                                "Später",
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}
