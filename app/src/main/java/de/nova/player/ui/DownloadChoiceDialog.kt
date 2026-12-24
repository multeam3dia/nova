package de.nova.player.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.nova.player.data.DownloadChoice

/** Offers the three download options for one episode. */
@Composable
fun DownloadChoiceDialog(
    title: String,
    episodeLabel: String,
    singleCount: Int,
    restCount: Int,
    seasonCount: Int,
    seasonLabel: String,
    directDownload: Boolean,
    onDirectDownloadChange: (Boolean) -> Unit,
    onPick: (DownloadChoice) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = if (title.isNotBlank()) title else "Herunterladen",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Column(Modifier.fillMaxWidth()) {
                Text(
                    text = episodeLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 10.dp)
                )
                Text(
                    text = "Direkt-Download (MP4)",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                ChipRow(
                    labels = listOf("An", "Aus"),
                    selected = if (directDownload) 0 else 1,
                    onSelect = { onDirectDownloadChange(it == 0) },
                    hint = { index, _ ->
                        if (index == 0) "Lädt HLS-Streams bevorzugt als direkte MP4-Datei. " +
                            "Die Auflösung kann schlechter sein, die Datei ist oft kleiner."
                        else "Lädt wie bisher. Es wird kein direkter MP4-Download versucht."
                    },
                    markSelected = true
                )
                Text(
                    text = "Die Auflösung kann schlechter sein. Die Datei ist dann oft " +
                        "kleiner. Die Wahl gilt auch für weitere Downloads.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp, bottom = 10.dp)
                )
                DownloadChoiceButton(
                    label = "Nur diese Folge ($singleCount)",
                    hint = "Speichert nur die geöffnete Folge. Weitere Folgen werden nicht geladen.",
                    onClick = { onPick(DownloadChoice.SINGLE) }
                )
                Spacer(Modifier.height(8.dp))
                DownloadChoiceButton(
                    label = "Restliche Folgen der Staffel ($restCount)",
                    hint = "Speichert die geöffnete Folge und alle späteren Folgen dieser Staffel.",
                    onClick = { onPick(DownloadChoice.REST_OF_SEASON) }
                )
                Spacer(Modifier.height(8.dp))
                DownloadChoiceButton(
                    label = "Ganze $seasonLabel ($seasonCount)",
                    hint = "Speichert alle Folgen der Staffel, auch die vor der geöffneten Folge.",
                    onClick = { onPick(DownloadChoice.WHOLE_SEASON) }
                )
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.buttonHint("Abbrechen", "Schließt den Dialog, ohne etwas herunterzuladen.")
            ) { Text("Abbrechen") }
        }
    )
}

@Composable
private fun DownloadChoiceButton(label: String, hint: String, onClick: () -> Unit) {
    FilledTonalButton(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .focusRing(RoundedCornerShape(24.dp))
            .buttonHint(label, hint)
    ) {
        Text(label)
    }
}
