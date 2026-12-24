package de.nova.player.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.nova.player.core.DnsProviders
import de.nova.player.core.DnsTestResult
import de.nova.player.source.SourceDomains
import kotlinx.coroutines.launch

/**
 * Shared DNS choice and test for the settings and the DNS help dialog. The
 * parent decides whether a choice is stored at once or only after a confirm
 * button. A provider change clears a running or finished test.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DnsControls(
    provider: String,
    onProviderSelected: (String) -> Unit,
    modifier: Modifier = Modifier,
    focusSelected: Boolean = false,
    contentPadding: PaddingValues = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
    testButtonModifier: Modifier = Modifier,
    leadingActions: (@Composable () -> Unit)? = null,
    trailingActions: (@Composable () -> Unit)? = null
) {
    val scope = rememberCoroutineScope()
    val providers = DnsProviders.all
    val selectedId = DnsProviders.parse(provider)
    val selectedIndex = providers.indexOfFirst { it.id == selectedId }.coerceAtLeast(0)
    var testing by remember(selectedId) { mutableStateOf(false) }
    var testRun by remember(selectedId) { mutableStateOf(0) }
    var note by remember(selectedId) { mutableStateOf<String?>(null) }

    fun clearTest() {
        testRun++
        testing = false
        note = null
    }

    fun testDns() {
        if (testing) return
        testing = true
        note = "DNS wird getestet …"
        val run = ++testRun
        scope.launch {
            val result = SourceDomains.testDns(selectedId)
            if (run != testRun) return@launch
            note = dnsTestNote(result)
            testing = false
        }
    }

    Column(modifier) {
        ChipFlow(
            labels = providers.map { it.label },
            selected = selectedIndex,
            onSelect = { index ->
                val next = providers.getOrNull(index) ?: return@ChipFlow
                clearTest()
                onProviderSelected(next.id)
            },
            hint = { index, _ ->
                val choice = providers.getOrNull(index)
                when {
                    choice == null -> "Nutzt diesen DNS-Server für alle Quellen der App."
                    choice.id == DnsProviders.SYSTEM -> "Nutzt den DNS-Server dieses Geräts."
                    else -> "Nutzt ${choice.label} über DNS über HTTPS. Das kann DNS-Sperren umgehen."
                }
            },
            focusSelected = focusSelected,
            markSelected = true
        )
        Text(
            text = "„System“ nutzt den DNS-Server des Geräts. Die anderen Server nutzen " +
                "DNS über HTTPS und können DNS-Sperren umgehen.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(contentPadding)
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(contentPadding)
        ) {
            leadingActions?.invoke()
            FilledTonalButton(
                onClick = { testDns() },
                modifier = testButtonModifier
                    .focusRing(RoundedCornerShape(24.dp))
                    .buttonHint(
                        "DNS testen",
                        "Prüft, ob der gewählte DNS-Server für die Quellen brauchbare Antworten liefert."
                    )
            ) {
                Text(
                    if (testing) "Test läuft …" else "DNS testen",
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
            trailingActions?.invoke()
        }
        note?.let { text ->
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(contentPadding)
            )
        }
    }
}

private fun dnsTestNote(result: DnsTestResult): String = when {
    result.allUsable -> "DNS liefert für alle Quellen eine brauchbare Antwort."
    result.usable > 0 -> "DNS liefert nur für ${result.usable} von ${result.total} Quellen eine brauchbare Antwort."
    else -> "DNS liefert keine brauchbare Antwort. Bitte einen anderen Server wählen oder die Verbindung prüfen."
}
