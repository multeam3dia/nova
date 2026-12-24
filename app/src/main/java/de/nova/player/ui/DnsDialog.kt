package de.nova.player.ui

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import de.nova.player.data.SettingsStore
import kotlinx.coroutines.launch

/**
 * Shows up after the sources fail because names cannot be resolved. The DNS
 * server can be chosen right here, so the user needs no detour through the
 * settings. The full section with the same choice stays in the settings.
 */
@Composable
fun DnsDialog(
    store: SettingsStore,
    currentProvider: String,
    onClose: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var selected by remember { mutableStateOf(DnsProviders.parse(currentProvider)) }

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
                        DnsControls(
                            provider = selected,
                            onProviderSelected = { selected = it },
                            focusSelected = true,
                            contentPadding = PaddingValues(vertical = 4.dp),
                            testButtonModifier = Modifier.widthIn(max = maxButtonWidth),
                            leadingActions = {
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
                                        .buttonHint(
                                            "Übernehmen",
                                            "Speichert den gewählten DNS-Server und schließt den Dialog."
                                        )
                                ) {
                                    Text(
                                        "Übernehmen",
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            },
                            trailingActions = {
                                FilledTonalButton(
                                    onClick = onClose,
                                    modifier = Modifier
                                        .widthIn(max = maxButtonWidth)
                                        .focusRing(RoundedCornerShape(24.dp))
                                        .buttonHint("Später", "Schließt den Dialog, ohne den DNS-Server zu ändern.")
                                ) {
                                    Text(
                                        "Später",
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}
