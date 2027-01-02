package de.nova.player

import de.nova.player.core.Kind
import de.nova.player.core.SourceId
import de.nova.player.tracking.MediaKey
import de.nova.player.tracking.OutboxState
import de.nova.player.tracking.ServiceReport
import de.nova.player.tracking.TrackingBinding
import de.nova.player.tracking.TrackingConfig
import de.nova.player.tracking.TrackingConflict
import de.nova.player.tracking.TrackingIntent
import de.nova.player.tracking.TrackingOutboxRow
import de.nova.player.tracking.TrackingSelection
import de.nova.player.tracking.TrackingService
import de.nova.player.tracking.TrackingSettingsLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class TrackingSettingsLogicTest {
    @Test fun accountStatusExplainsMissingClientId() {
        assertEquals("Verbunden", TrackingSettingsLogic.accountStatus(TrackingService.SIMKL, true, true))
        assertEquals("Nicht verbunden", TrackingSettingsLogic.accountStatus(TrackingService.SIMKL, false, true))
        assertEquals("Client-ID fehlt", TrackingSettingsLogic.accountStatus(TrackingService.SIMKL, false, false))
    }

    @Test fun importChoicesNeverContainMal() {
        val all = setOf(TrackingService.SIMKL, TrackingService.MDBLIST, TrackingService.MAL)
        assertEquals(listOf(TrackingService.SIMKL, TrackingService.MDBLIST), TrackingSettingsLogic.importServices(all))
    }

    @Test fun syncBlockedMessageExplainsMissingImportSource() {
        val both = TrackingConfig(
            enabled = true,
            connected = setOf(TrackingService.SIMKL, TrackingService.MDBLIST),
            importService = null
        )
        assertEquals(
            "Bitte eine Importquelle wählen.",
            TrackingSettingsLogic.syncBlockedMessage(both, TrackingSelection.plan(both))
        )
        val picked = both.copy(importService = TrackingService.SIMKL)
        assertNull(TrackingSettingsLogic.syncBlockedMessage(picked, TrackingSelection.plan(picked)))
        val none = TrackingConfig(enabled = true)
        assertEquals(
            "Kein Dienst verbunden.",
            TrackingSettingsLogic.syncBlockedMessage(none, TrackingSelection.plan(none))
        )
    }

    @Test fun reportTextIsShortAndContainsNoSecrets() {
        val lines = TrackingSettingsLogic.reportLines(listOf(
            ServiceReport("SIMKL", 1L, true, imported = 2, pushed = 3, failed = 0, unassigned = 4),
            ServiceReport("MDBLIST", 2L, false, failed = 1, error = "HTTP 401")
        ))
        assertEquals("Simkl: 2 importiert, 3 gesendet, 0 Fehler", lines[0])
        assertEquals("MDBList: 0 importiert, 0 gesendet, 1 Fehler", lines[1])
        assertFalse(lines.joinToString().contains("token"))
    }

    @Test fun reportMessagesAddSafeErrorsAfterCounts() {
        val messages = TrackingSettingsLogic.reportMessages(listOf(
            ServiceReport("SIMKL", 1L, true, imported = 2, pushed = 3),
            ServiceReport("MDBLIST", 2L, false, failed = 1, error = "HTTP 429"),
            ServiceReport("MAL", 3L, false, failed = 1, error = "MAL hat keinen Pausenstand")
        ))
        assertEquals(
            listOf(
                "Simkl: 2 importiert, 3 gesendet, 0 Fehler",
                "MDBList: 0 importiert, 0 gesendet, 1 Fehler",
                "MAL: 0 importiert, 0 gesendet, 1 Fehler",
                "MDBList: HTTP 429",
                "MAL hat keinen Pausenstand"
            ),
            messages
        )
    }

    @Test fun reportMessagesMarkUnassignedEntriesAsHarmlessInfo() {
        val messages = TrackingSettingsLogic.reportMessages(listOf(
            ServiceReport("SIMKL", 1L, true, unassigned = 988)
        ))
        assertEquals(
            listOf(
                "Simkl: 0 importiert, 0 gesendet, 0 Fehler",
                "Info: 988 Simkl-Einträge nicht zugeordnet. Meist sind das Titel, " +
                    "die nur bei Simkl gespeichert sind. Das ist kein Fehler."
            ),
            messages
        )
        assertFalse(messages.joinToString().contains("token"))
    }

    @Test fun missingBindingLinesNameTitlesAndEpisodes() {
        val rows = listOf(
            pendingRow(1L, "Serie B", Kind.SERIES, 1, 2, "b"),
            pendingRow(2L, "Film A", Kind.MOVIE, 0, 0, "a"),
            pendingRow(3L, "Serie A", Kind.SERIES, 2, 1, "c"),
            pendingRow(4L, "Serie A", Kind.SERIES, 2, 3, "c"),
            pendingRow(5L, "Serie C", Kind.SERIES, 1, 1, "d", TrackingService.MDBLIST)
        )
        val titles = TrackingSettingsLogic.missingBindingTitles(rows)
        assertEquals(
            listOf(
                "MDBList: „Serie C“ (Staffel 1, Folge 1) – Titel öffnen, „Zuordnen“ wählen, dann abgleichen.",
                "Simkl: „Film A“ (Film) – Titel öffnen, „Zuordnen“ wählen, dann abgleichen.",
                "Simkl: „Serie A“ (Staffel 2, Folge 1, Staffel 2, Folge 3) – " +
                    "Titel öffnen, „Zuordnen“ wählen, dann abgleichen.",
                "Simkl: „Serie B“ (Staffel 1, Folge 2) – Titel öffnen, „Zuordnen“ wählen, dann abgleichen."
            ),
            titles.map { it.line }
        )
        assertEquals("d", titles[0].titleKey)
        assertEquals("a", titles[1].titleKey)
        assertEquals(Kind.MOVIE, titles[1].kind)
        assertEquals(SourceId.ANIWORLD, titles[1].source)
        assertEquals("c", titles[2].titleKey)
        assertEquals(listOf("Staffel 2, Folge 1", "Staffel 2, Folge 3"), titles[2].episodes)
        assertEquals(titles.map { it.line }, TrackingSettingsLogic.missingBindingLines(rows))
    }

    @Test fun conflictTextsNameFieldTargetAndReadableValues() {
        assertEquals("Gesehen", TrackingSettingsLogic.conflictFieldLabel("WATCHED"))
        assertEquals("Pausenstand", TrackingSettingsLogic.conflictFieldLabel("RESUME"))
        assertEquals("Status", TrackingSettingsLogic.conflictFieldLabel("STATUS"))
        assertEquals("Film", TrackingSettingsLogic.conflictTargetLabel(MediaKey.MOVIE, "RESUME"))
        assertEquals(
            "Staffel 1, Folge 2",
            TrackingSettingsLogic.conflictTargetLabel(MediaKey(1, 2), "RESUME")
        )
        assertEquals(
            "Folge 251 (über alle Staffeln gezählt)",
            TrackingSettingsLogic.conflictTargetLabel(MediaKey(null, 251), "RESUME")
        )
        assertEquals(
            "Status des Titels",
            TrackingSettingsLogic.conflictTargetLabel(null, "STATUS")
        )
        assertEquals("40 % gesehen", TrackingSettingsLogic.conflictValueLabel("RESUME", "40"))
        assertEquals("Kein Pausenstand", TrackingSettingsLogic.conflictValueLabel("RESUME", ""))
        assertEquals("Gesehen", TrackingSettingsLogic.conflictValueLabel("WATCHED", "true"))
        assertEquals("Nicht gesehen", TrackingSettingsLogic.conflictValueLabel("WATCHED", "false"))
        assertEquals("Abgeschlossen", TrackingSettingsLogic.conflictValueLabel("STATUS", "COMPLETED"))
        assertEquals("Schaue ich gerade", TrackingSettingsLogic.conflictValueLabel("STATUS", "WATCHING"))
        assertEquals("Unbekannt", TrackingSettingsLogic.conflictValueLabel("STATUS", ""))
    }

    @Test fun conflictTitleComesFromBindingOfAffectedService() {
        val conflict = TrackingConflict(
            id = 1L,
            service = TrackingService.SIMKL,
            titleKey = "https://example.invalid/serie/a",
            bucket = "title",
            mediaKey = MediaKey(1, 2),
            field = "RESUME",
            localValue = "40",
            remoteValue = ""
        )
        val bindings = listOf(
            conflictBinding(TrackingService.MDBLIST, conflict.titleKey, "title", "Serie A bei MDBList"),
            conflictBinding(TrackingService.SIMKL, conflict.titleKey, "remote:7", "Anderer Name"),
            conflictBinding(TrackingService.SIMKL, conflict.titleKey, "title", "Serie A")
        )
        fun titleOf(choices: List<TrackingBinding>) =
            TrackingSettingsLogic.conflictTitleInfo(conflict, choices).title
        val info = TrackingSettingsLogic.conflictTitleInfo(conflict, bindings)
        assertEquals("Serie A", info.title)
        assertEquals(Kind.SERIES, info.kind)
        assertEquals(SourceId.ANIWORLD, info.source)
        assertEquals(
            "Serie A bei MDBList",
            titleOf(bindings.filter { it.service == TrackingService.MDBLIST })
        )
        assertEquals("Ohne Titel", titleOf(emptyList()))
        val withoutBinding = TrackingSettingsLogic.conflictTitleInfo(conflict, emptyList())
        assertEquals("Ohne Titel", withoutBinding.title)
        assertNull(withoutBinding.kind)
        assertNull(withoutBinding.source)
        assertEquals(
            "Ohne Titel",
            titleOf(listOf(conflictBinding(TrackingService.SIMKL, conflict.titleKey, "title", " ")))
        )
    }

    @Test fun pendingStatusExplainsWhetherADecisionIsNeeded() {
        assertEquals(
            "Nichts wartet auf eine Entscheidung.",
            TrackingSettingsLogic.pendingStatus(0, 0, 0)
        )
        assertEquals(
            "Nichts wartet auf eine Entscheidung. " +
                "Die offenen Meldungen gehen beim nächsten Abgleich an die Dienste.",
            TrackingSettingsLogic.pendingStatus(3, 0, 0)
        )
        assertEquals(
            "1 Konflikt wartet auf deine Entscheidung. Siehe unten.",
            TrackingSettingsLogic.pendingStatus(0, 1, 0)
        )
        assertEquals(
            "1 fehlende Zuordnung wartet auf deine Entscheidung. Siehe unten.",
            TrackingSettingsLogic.pendingStatus(1, 0, 1)
        )
        assertEquals(
            "2 Konflikte und 1 fehlende Zuordnung warten auf deine Entscheidung. Siehe unten.",
            TrackingSettingsLogic.pendingStatus(4, 2, 1)
        )
    }

    private fun conflictBinding(
        service: TrackingService,
        titleKey: String,
        bucket: String,
        title: String
    ) = TrackingBinding(
        profile = "p",
        titleKey = titleKey,
        service = service,
        bucket = bucket,
        remoteId = "r-$service-$bucket",
        manual = false,
        numbering = "STANDARD",
        title = title,
        updatedAt = 0L,
        kind = Kind.SERIES,
        source = SourceId.ANIWORLD
    )

    private fun pendingRow(
        id: Long,
        title: String,
        kind: Kind,
        season: Int,
        number: Int,
        titleKey: String,
        service: TrackingService = TrackingService.SIMKL
    ) = TrackingOutboxRow(
        id = id,
        profile = "p",
        service = service,
        intent = TrackingIntent.Watch(
            titleKey = titleKey,
            kind = kind,
            title = title,
            source = SourceId.ANIWORLD,
            season = season,
            number = number,
            episodeKey = "$titleKey-$season-$number",
            eventId = "e$id",
            at = 0L
        ),
        state = OutboxState.NEEDS_BINDING,
        attempts = 0,
        nextAttemptAt = 0L,
        lastError = "Zuordnung fehlt"
    )
}
