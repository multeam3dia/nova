# Tracking mit Simkl, MDBList und MAL Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Nova gleicht optional gesehenen Status, Folgenfortschritt und Pausenstand mit Simkl, MDBList und MAL ab, mit genau einer Importquelle je Bereich und optionalen parallelen Einweg-Zielen.

**Architecture:** Die Fachlogik (Auswahl, Drei-Stände-Abgleich, Zuordnung, Outbox) liegt in reinen Kotlin-Klassen unter `tracking/`. Drei Provider übersetzen die Dienst-APIs hinter einer gemeinsamen Schnittstelle. Ein Abgleichsmanager verbindet Provider, Room-Store, vorhandene Metadaten-Auflösung und `LibraryStore`. Remote-Importe tragen die Herkunft `REMOTE` und erzeugen keine neue Meldung. Der Player und die Titelseite lösen nur wenige Ereignisse aus.

**Tech Stack:** Kotlin 17, Jetpack Compose, Room 2.6.1, DataStore, WorkManager 2.9.1, OkHttp 4.12, kotlinx.serialization, JUnit 4 und kotlinx-coroutines-test. Keine neue Bibliothek.

**Spec:** [docs/superpowers/specs/2026-12-22-tracking-dienste-design.md](../specs/2026-12-22-tracking-dienste-design.md)

## Global Constraints

- `minSdk 22`, `compileSdk 34`, `targetSdk 34`, `jvmTarget 17`. Keine neuen Abhängigkeiten.
- Alle Netzaufrufe laufen über `de.nova.player.core.Net` und dessen Test-Schnittstellen. Kein direktes OkHttp in `tracking/`.
- Tracking ist standardmäßig aus. Bei aus: keine Tracking-Anfrage, kein Worker, keine Zuordnung nur für Tracking und keine neuen Outbox-Einträge.
- MDBList-Tracking nutzt nie `EmbeddedSecrets.mdbListKey` und nie still `settings.mdbListKey`. `NovaApp.mdbListAuth()` bleibt für Metadaten unverändert.
- Tokens und Schlüssel erscheinen nie in Logs, Diagnose, Berichten, Fehlermeldungen oder Sicherungen.
- Keine Watchlist-, Bewertungs-, Kommentar- oder Rewatch-Synchronisation. Keine Remote-Titel in der lokalen Bibliothek.
- Datenbankmigration 4→5 erhält alle vorhandenen Daten. Sicherungsformat 1 bleibt lesbar.
- UI-Texte sind deutsch, kurz und einfach. Vorhandene `focusRing`-Muster für TV-Fernbedienung verwenden.
- Tests nutzen JUnit 4, `runBlocking` und vorhandene `Net`-Attrappen. Keine neuen Testframeworks.
- Kein Versionssprung und kein Release durch diese Tasks. Jeder Task endet mit einem eigenen Commit auf dem aktuellen Branch.

Test-Setup für alle Tasks:

```bash
export JAVA_HOME="$PWD/scratch/tools/jdk-17.0.21.1+2" ANDROID_HOME="$PWD/scratch/tools/sdk"
GRADLE="$PWD/scratch/tools/gradle-8.7/bin/gradle"
```

## Review Focus

Diese fünf Fälle sind wahrscheinlich teuer, wenn sie unbemerkt bleiben. Jeder Fall hat einen Test im genannten Task.

1. **Tracking aus, aber offene Outbox oder Metadaten-Schalter an:** Es darf keine Tracking-Anfrage, kein Sync-Lauf und kein Tracking-Hinweis entstehen; Skip und Metadaten dürfen weiterlaufen. Tests in Task 1, 5 und 11.
2. **MDBList mit eingebautem oder Metadaten-Schlüssel:** Wenn nur der Metadaten-Schlüssel oder der eingebaute Schlüssel existiert, muss Tracking ohne Zugang bleiben und darf keine Anfrage senden. Test in Task 6 und 7.
3. **Serienzusammenfassung oder Status `completed` ohne Folgen:** Eine Remote-Zeile für eine ganze Serie darf nicht alle Folgen als gesehen erfinden. Nur ausdrückliche Folgen oder ein Folgenzähler zählen. Tests in Task 7, 8 und 9.
4. **Geteilte Anime-Staffeln und gemischte Nummerierung:** Dieselbe Quellstaffel kann auf mehrere MAL-Einträge zeigen; MDBList darf TVDB-Kennung und TMDB-Koordinaten nicht mischen; fehlende Zuordnung bleibt ungebunden. Tests in Task 4, 9 und 10.
5. **Paralleles Ziel weicht ab oder fällt aus:** Ein parallel geändertes Ziel darf nicht überschrieben oder importiert werden; ein Fehler dort darf Importquelle und andere Ziele nicht blockieren. Tests in Task 3 und 10.

---

## File Structure

Neue Dateien:

- `app/src/main/java/de/nova/player/tracking/TrackingModels.kt` – Typen, Einstellungsmodell, Plan, IDs, Remote-Antworten.
- `app/src/main/java/de/nova/player/tracking/TrackingSelection.kt` – reine Auswahlregeln.
- `app/src/main/java/de/nova/player/tracking/TrackingMerge.kt` – Drei-Stände-Abgleich und Zielregeln.
- `app/src/main/java/de/nova/player/tracking/TrackingIdentity.kt` – Zuordnung lokaler Titel/Folgen zu Diensten.
- `app/src/main/java/de/nova/player/tracking/TrackingOutbox.kt` – Absichten, Zusammenfassen, Wiederholung.
- `app/src/main/java/de/nova/player/tracking/TrackingRepository.kt` – Room-Zugriff und JSON-Codec.
- `app/src/main/java/de/nova/player/tracking/TrackingRecorder.kt` – lokale Änderungen und Player-Ereignisse in die Outbox.
- `app/src/main/java/de/nova/player/tracking/TrackingAccess.kt` – Token-Store, Refresh, eigener MDBList-Zugang.
- `app/src/main/java/de/nova/player/tracking/SimklOAuth.kt` – Simkl-Gerätecode und Refresh.
- `app/src/main/java/de/nova/player/tracking/MalOAuth.kt` – MAL-PKCE `plain`, Redirect-Prüfung, Refresh.
- `app/src/main/java/de/nova/player/tracking/TrackerProvider.kt` – Providerschnittstelle und Befehle.
- `app/src/main/java/de/nova/player/tracking/MdbListTracker.kt` – MDBList-Provider.
- `app/src/main/java/de/nova/player/tracking/SimklTracker.kt` – Simkl-Provider.
- `app/src/main/java/de/nova/player/tracking/MalTracker.kt` – MAL-Provider.
- `app/src/main/java/de/nova/player/tracking/TrackingManager.kt` – Abgleich, Konflikte, manuelles Binden, Titel-Anwendung.
- `app/src/main/java/de/nova/player/tracking/TrackingCoordinator.kt` – Zugang für UI, Player und Detailseite.
- `app/src/main/java/de/nova/player/tracking/TrackingPlayback.kt` – Player-Ereignisse und Startentscheidung.
- `app/src/main/java/de/nova/player/tracking/TrackingDetailLogic.kt` – reine Anzeige- und Auswahlregeln der Titelseite.
- `app/src/main/java/de/nova/player/tracking/TrackingSettingsLogic.kt` – reine Status- und Berichtstexte der Einstellungen.
- `app/src/main/java/de/nova/player/tracking/TrackingErrors.kt` – sichere Fehlermeldungen ohne Zugangsdaten.
- `app/src/main/java/de/nova/player/tracking/TrackingDisconnect.kt` – Abmelden und Scheduler-Entscheidung.
- `app/src/main/java/de/nova/player/data/db/TrackingEntities.kt` – Room-Tabellen.
- `app/src/main/java/de/nova/player/data/db/TrackingDao.kt` – DAO.
- `app/src/main/java/de/nova/player/work/TrackingWorker.kt` – Worker, Scheduler und reine Arbeitsregel.
- `app/src/main/java/de/nova/player/ui/TrackingSettings.kt` – Einstellungsbereich und Anmeldedialoge.
- `app/src/main/java/de/nova/player/ui/TrackingDetail.kt` – Trackervermerk und Bindungsdialog.
- Tests unter `app/src/test/java/de/nova/player/`: `TrackingSelectionTest.kt`, `TrackingPersistenceTest.kt`, `TrackingMergeTest.kt`, `TrackingIdentityTest.kt`, `TrackingRecorderTest.kt`, `TrackingAccessTest.kt`, `MdbListTrackerTest.kt`, `SimklTrackerTest.kt`, `MalTrackerTest.kt`, `TrackingManagerTest.kt`, `TrackingWorkTest.kt`, `TrackingPlaybackTest.kt`, `TrackingDetailLogicTest.kt`, `TrackingSettingsLogicTest.kt`, `TrackingBackupTest.kt`.

Geänderte Dateien:

- `app/build.gradle.kts` – BuildConfig-Felder für Simkl/MAL.
- `app/src/main/java/de/nova/player/data/SettingsStore.kt` – Tracking-Felder, profilbezogene Schlüssel und Methoden.
- `app/src/main/java/de/nova/player/data/db/NovaDatabase.kt` – Version 5 und Migration.
- `app/src/main/java/de/nova/player/data/LibraryStore.kt` – Schreibherkunft und Änderungs-Callback.
- `app/src/main/java/de/nova/player/data/BackupLogic.kt` – nicht geheime Tracking-Auswahl.
- `app/src/main/java/de/nova/player/core/Net.kt` – Hosts, Retry-After, PUT/DELETE-Schnittstelle.
- `app/src/main/java/de/nova/player/metadata/MetadataModels.kt` – Kitsu-ID.
- `app/src/main/java/de/nova/player/metadata/MetadataResolver.kt` – Kitsu übernehmen.
- `app/src/main/java/de/nova/player/metadata/MdbListClient.kt` – Kitsu lesen.
- `app/src/main/java/de/nova/player/NovaApp.kt` – Tracking-Komponenten verdrahten, Metadaten-Schranke.
- `app/src/main/java/de/nova/player/ui/PlayerScreen.kt` – Start/Pause/Stop und Remote-Prozent.
- `app/src/main/java/de/nova/player/ui/DetailScreen.kt` – Remote anwenden, Trackervermerk, Binden.
- `app/src/main/java/de/nova/player/ui/SettingsScreen.kt` – Bereich Tracking einhängen.

---

### Task 1: Schalter, Einstellungen und Auswahlregeln

**Files:**
- Create: `app/src/main/java/de/nova/player/tracking/TrackingModels.kt`
- Create: `app/src/main/java/de/nova/player/tracking/TrackingSelection.kt`
- Modify: `app/src/main/java/de/nova/player/data/SettingsStore.kt`
- Test: `app/src/test/java/de/nova/player/TrackingSelectionTest.kt`

**Interfaces:**
- Produces: `TrackingService`, `MediaScope`, `AnimeTrackingMode`, `TrackKind`, `WatchStatus`, `MediaKey`, `TrackingIds`, `RemoteItem`, `RemoteResume`, `RemoteSnapshot`, `RemoteRef`, `TrackerAuth`, `StoredTokens`, `TrackingState`, `ServiceReport`, `TrackingReport`, `TrackingConfig`, `TrackingPlan`.
- Produces: `TrackingSelection.plan(config: TrackingConfig): TrackingPlan`; `Settings.trackingConfig(): TrackingConfig`; `Settings.trackingConnectedServices: Set<TrackingService>`.
- Produces: `suspend fun trackingTokens(profile, service): StoredTokens?`, `suspend fun saveTrackingTokens(profile, service, tokens)`, `suspend fun clearTrackingTokens(profile, service)`, `suspend fun trackingMdbListKey(profile): String?`, `suspend fun saveTrackingMdbListKey(profile, key)`, `suspend fun trackingConfigFor(profile): TrackingConfig`, `suspend fun trackingPlaybackProgressFor(profile): Boolean`.
- Produces Settings fields: `trackingEnabled=false`, `trackingImportService=""`, `trackingAnimeMode="SIMKL_MDBLIST"`, `trackingParallelEnabled=false`, `trackingParallelTargets=""`, `trackingAutoSync=true`, `trackingPlaybackProgress=true`, `trackingSimklAccessToken`, `trackingSimklRefreshToken`, `trackingSimklExpiresAt`, `trackingMalAccessToken`, `trackingMalRefreshToken`, `trackingMalExpiresAt`, `trackingMdbListAccessToken`, `trackingMdbListRefreshToken`, `trackingMdbListExpiresAt`, `trackingMdbListKey`.

- [ ] **Step 1: Write the failing test**

```kotlin
class TrackingSelectionTest {
    private fun config(
        connected: Set<TrackingService> = setOf(TrackingService.SIMKL, TrackingService.MDBLIST),
        import: TrackingService? = TrackingService.SIMKL,
        anime: AnimeTrackingMode = AnimeTrackingMode.SIMKL_MDBLIST,
        parallel: Set<TrackingService> = emptySet()
    ) = TrackingConfig(true, connected, import, anime, parallel.isNotEmpty(), parallel)

    @Test fun offIgnoresAccounts() {
        val plan = TrackingSelection.plan(config().copy(enabled = false))
        assertFalse(plan.active)
        assertTrue(plan.importSource.values.all { it == null })
        assertTrue(plan.pushTargets.values.all { it.isEmpty() })
    }

    @Test fun simklImportSendsOnlyToSimklWithoutParallel() {
        val plan = TrackingSelection.plan(config())
        assertEquals(TrackingService.SIMKL, plan.importSource[MediaScope.VIDEO])
        assertEquals(setOf(TrackingService.SIMKL), plan.pushTargets[MediaScope.VIDEO])
        assertEquals(TrackingService.SIMKL, plan.importSource[MediaScope.ANIME])
    }

    @Test fun malAnimeCanSendInParallelToSimklButNotVideo() {
        val plan = TrackingSelection.plan(
            config(
                connected = setOf(TrackingService.SIMKL, TrackingService.MDBLIST, TrackingService.MAL),
                anime = AnimeTrackingMode.MAL,
                parallel = setOf(TrackingService.SIMKL)
            )
        )
        assertEquals(TrackingService.SIMKL, plan.importSource[MediaScope.VIDEO])
        assertEquals(TrackingService.MAL, plan.importSource[MediaScope.ANIME])
        assertEquals(setOf(TrackingService.SIMKL), plan.pushTargets[MediaScope.VIDEO])
        assertEquals(setOf(TrackingService.MAL, TrackingService.SIMKL), plan.pushTargets[MediaScope.ANIME])
    }

    @Test fun malOnlyConnectsNoVideoArea() {
        val plan = TrackingSelection.plan(
            config(connected = setOf(TrackingService.MAL), import = null, anime = AnimeTrackingMode.MAL)
        )
        assertTrue(plan.active)
        assertNull(plan.importSource[MediaScope.VIDEO])
        assertTrue(plan.pushTargets[MediaScope.VIDEO].orEmpty().isEmpty())
        assertEquals(TrackingService.MAL, plan.importSource[MediaScope.ANIME])
    }

    @Test fun parallelNeverWorksWithoutBaseSource() {
        val plan = TrackingSelection.plan(
            config(import = null, parallel = setOf(TrackingService.MDBLIST))
        )
        assertFalse(plan.active)
        assertTrue(plan.pushTargets.values.all { it.isEmpty() })
    }

    @Test fun malAnimeModeWithoutMalConnectionLeavesAnimeInactive() {
        val plan = TrackingSelection.plan(
            config(connected = setOf(TrackingService.SIMKL), import = TrackingService.SIMKL, anime = AnimeTrackingMode.MAL)
        )
        assertTrue(plan.active)
        assertEquals(TrackingService.SIMKL, plan.importSource[MediaScope.VIDEO])
        assertNull(plan.importSource[MediaScope.ANIME])
        assertTrue(plan.pushTargets[MediaScope.ANIME].orEmpty().isEmpty())
    }

    @Test fun malIsRejectedAsImportAndInVideoTargets() {
        val plan = TrackingSelection.plan(
            config(import = TrackingService.MAL, parallel = setOf(TrackingService.MAL))
        )
        assertFalse(plan.active)
        assertTrue(plan.pushTargets[MediaScope.VIDEO].orEmpty().isEmpty())
    }

    @Test fun singleConnectedVideoServiceIsUsedWithoutStoredChoice() {
        val plan = TrackingSelection.plan(config(connected = setOf(TrackingService.MDBLIST), import = null))
        assertTrue(plan.active)
        assertEquals(TrackingService.MDBLIST, plan.importSource[MediaScope.VIDEO])
        assertEquals(setOf(TrackingService.MDBLIST), plan.pushTargets[MediaScope.VIDEO])
    }

    @Test fun trackingGateNeedsEnabledAndConnectedAccount() {
        assertFalse(Settings().trackingEnabled)
        assertFalse(Settings().metadataServicesEnabled)
        assertTrue(Settings(trackingEnabled = true, trackingSimklAccessToken = "t").metadataServicesEnabled)
        assertFalse(Settings(trackingEnabled = false, trackingSimklAccessToken = "t").metadataServicesEnabled)
        assertTrue(Settings(externalMetadataEnabled = true).metadataServicesEnabled)
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `$GRADLE -p "$PWD" testDebugUnitTest --tests "de.nova.player.TrackingSelectionTest" --console=plain`  
Expected: FAIL, classes and members do not exist.

- [ ] **Step 3: Implement models, selection and settings**

Define `MediaKey(season: Int?, number: Int)` with `MediaKey.MOVIE = MediaKey(null, 0)`, `isMovie`, `wire()` (`"movie"`, `"a:<number>"`, `"s:<season>:e:<number>"`), and parser `MediaKey.parse(String)`.

Define these exact data shapes (all later tasks use them):

```kotlin
data class TrackingIds(val imdb: String? = null, val tmdb: Int? = null, val tvdb: Int? = null, val mal: Int? = null, val kitsu: Int? = null, val mdblist: String? = null)
data class RemoteResume(val key: MediaKey, val percent: Int, val pausedAt: Long)
data class RemoteItem(val remoteId: String, val kind: TrackKind, val ids: TrackingIds, val title: String, val year: Int? = null, val bucket: String = "title", val status: WatchStatus? = null, val watched: Set<MediaKey> = emptySet(), val watchedAt: Map<MediaKey, Long> = emptyMap(), val resume: List<RemoteResume> = emptyList())
data class RemoteRef(val kind: TrackKind, val ids: TrackingIds, val bucket: String, val title: String, val year: Int? = null)
data class RemoteSnapshot(val service: TrackingService, val items: List<RemoteItem>, val fetchedAt: Long)
enum class WatchStatus { UNKNOWN, PLAN_TO_WATCH, WATCHING, ON_HOLD, DROPPED, COMPLETED }
data class TrackingState(val watched: Set<MediaKey> = emptySet(), val resume: Map<MediaKey, Int> = emptyMap(), val status: WatchStatus = WatchStatus.UNKNOWN)
data class ServiceReport(val service: String, val at: Long, val ok: Boolean, val imported: Int = 0, val pushed: Int = 0, val failed: Int = 0, val error: String? = null)
data class TrackingReport(val at: Long, val services: List<ServiceReport> = emptyList(), val unassigned: Int = 0)
data class TrackingConfig(val enabled: Boolean = false, val connected: Set<TrackingService> = emptySet(), val importService: TrackingService? = null, val animeMode: AnimeTrackingMode = AnimeTrackingMode.SIMKL_MDBLIST, val parallelEnabled: Boolean = false, val parallelTargets: Set<TrackingService> = emptySet())
data class TrackingPlan(val active: Boolean = false, val importSource: Map<MediaScope, TrackingService?> = emptyMap(), val pushTargets: Map<MediaScope, Set<TrackingService>> = emptyMap()) { fun imports(scope: MediaScope): TrackingService? = importSource[scope]; fun targets(scope: MediaScope): Set<TrackingService> = pushTargets[scope].orEmpty() }
```

`TrackingService` has `SIMKL, MDBLIST, MAL`; `MediaScope` has `VIDEO, ANIME`; `TrackKind` has `MOVIE, SHOW, ANIME`; `AnimeTrackingMode` has `SIMKL_MDBLIST, MAL`.

`TrackerAuth` has `Bearer(accessToken)` and `MdbListKey(key)`. `StoredTokens(accessToken, refreshToken, expiresAt)`.

`TrackingPlan.importSource` has entries for both scopes when `active`; use `TrackingPlan.imports(scope)` and `targets(scope)` helpers with empty defaults.

Implement `TrackingSelection.plan` exactly:

- `!enabled` → empty plan.
- `videoChoices = connected` filtered to `SIMKL`/`MDBLIST`. `videoImport` = `importService` when it is in `videoChoices`; if that is null and `videoChoices.size == 1`, use the single connected service; otherwise null. Thus both connected with blank choice stays inactive, while a single connected service works without a stored choice.
- `animeImport = MAL` if `animeMode == MAL` and MAL connected; if `animeMode == MAL` and MAL is not connected, anime import is null (no silent fallback to Simkl/MDBList); otherwise `videoImport`.
- Base targets include the import service. Parallel targets are added only when a base import exists, the target is connected, and for `VIDEO` it is not MAL.
- Active when at least one scope has an import.

In `Settings`, implement `trackingConnectedServices`: SIMKL when access or refresh token is non-blank; MDBLIST when an access/refresh token or the own tracking key is non-blank; MAL when access or refresh token is non-blank. Implement `trackingConfig()` from `trackingEnabled`, that connected set, valid `trackingImportService` (`SIMKL`/`MDBLIST`), `trackingAnimeMode` (`SIMKL_MDBLIST`/`MAL`), `trackingParallelEnabled`, and comma-split valid `trackingParallelTargets`.

In `SettingsStore`, store every tracking setting and token under profile-suffixed keys (`tracking_<field>_<profile>`). `flow` reads the current profile. Expose the methods from the Interfaces block; `trackingConfigFor(profile)` reads all selection fields and credentials for that profile, and `trackingPlaybackProgressFor(profile)` reads only its playback switch (default true). `Settings.metadataServicesEnabled` becomes `externalMetadataEnabled || skipServicesEnabled || (trackingEnabled && trackingConnectedServices.isNotEmpty())`. Add `setTrackingEnabled`, `setTrackingImportService`, `setTrackingAnimeMode`, `setTrackingParallelEnabled`, `setTrackingParallelTargets`, `setTrackingAutoSync`, `setTrackingPlaybackProgress`; each writes the current profile. Empty or unknown service names are cleared, never stored as valid values.

- [ ] **Step 4: Run test to verify it passes**

Run: `$GRADLE -p "$PWD" testDebugUnitTest --tests "de.nova.player.TrackingSelectionTest" --console=plain`  
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/de/nova/player/tracking/TrackingModels.kt \
  app/src/main/java/de/nova/player/tracking/TrackingSelection.kt \
  app/src/main/java/de/nova/player/data/SettingsStore.kt \
  app/src/test/java/de/nova/player/TrackingSelectionTest.kt
git commit -m "feat: add tracking switches and selection rules"
```

---

### Task 2: Datenbanktabellen, Codec und Outbox

**Files:**
- Create: `app/src/main/java/de/nova/player/data/db/TrackingEntities.kt`
- Create: `app/src/main/java/de/nova/player/data/db/TrackingDao.kt`
- Create: `app/src/main/java/de/nova/player/tracking/TrackingOutbox.kt`
- Create: `app/src/main/java/de/nova/player/tracking/TrackingRepository.kt`
- Modify: `app/src/main/java/de/nova/player/data/db/NovaDatabase.kt`
- Test: `app/src/test/java/de/nova/player/TrackingPersistenceTest.kt`

**Interfaces:**
- Produces Room tables: `tracking_bindings`, `tracking_remote`, `tracking_baselines`, `tracking_resumes`, `tracking_outbox`, `tracking_conflicts`, `tracking_sync_state`. Database version 5 with `MIGRATION_4_5` and `trackingDao()`.
- Produces `TrackingBinding(profile: String, titleKey: String, service: TrackingService, bucket: String, remoteId: String, manual: Boolean, numbering: String, title: String, updatedAt: Long)`.
- Produces `TrackingOutboxRow(id, profile, service, intent, state, attempts, nextAttemptAt, lastError)` and `TrackingConflict(id, service, titleKey, bucket, mediaKey: MediaKey?, field: String, localValue: String, remoteValue: String, resolvedAt: Long?)`.
- Produces `ConflictSpec(service, titleKey, bucket, key: MediaKey?, field: MergeField, localValue, remoteValue)` and `MergeField = WATCHED, RESUME, STATUS`.
- Produces `TrackingIntent` sealed variants `Watch`, `Unwatch`, `Playback`, `Status` with `titleKey`, `kind: Kind`, `title`, `source: SourceId`, `season`, `number`, `episodeKey`, `eventId`, `at`; `Playback` adds `signal: PlaybackSignal` and `percent: Int`; `Status` adds `status: WatchStatus`. `PlaybackSignal = START, PAUSE, STOP`.
- Produces `OutboxState = PENDING, SENT, FAILED, SKIPPED, NEEDS_BINDING`.
- Produces `TrackingOutboxPolicy.coalesceKey(intent): String?`, `TrackingOutboxPolicy.apply(existing: List<TrackingIntent>, incoming: TrackingIntent): List<TrackingIntent>`, `TrackingOutboxPolicy.retryDelayMs(attempt: Int): Long`.
- Produces `TrackingRepository` and `interface TrackingStore`: `fun bindingFlow(profile): Flow<List<TrackingBinding>>`, `suspend fun bindings(profile): List<TrackingBinding>`, `suspend fun putBinding(binding)`, `suspend fun deleteBinding(profile, titleKey, service, bucket)`, `suspend fun remote(profile, service): RemoteSnapshot?`, `suspend fun saveRemote(profile, snapshot)`, `suspend fun baseline(profile, titleKey, service, bucket): TrackingState`, `suspend fun saveBaseline(profile, titleKey, service, bucket, state)`, `suspend fun saveResume(profile, episodeKey, service, percent, at)`, `suspend fun resumePercent(profile, episodeKey): Int?`, `suspend fun consumeResume(profile, episodeKey)`, `suspend fun enqueue(profile, plan, intent): Boolean`, `suspend fun pending(profile, service): List<TrackingOutboxRow>`, `suspend fun updateOutbox(id, state, nextAttemptAt, lastError)`, `fun pendingCount(profile): Flow<Int>`, `suspend fun saveConflict(profile, conflict: TrackingConflict): Long`, `fun conflicts(profile): Flow<List<TrackingConflict>>`, `suspend fun conflict(profile, id): TrackingConflict?`, `suspend fun resolveConflict(profile, id, resolvedAt: Long)`, `suspend fun saveServiceReport(profile, report)`, `fun reports(profile): Flow<List<ServiceReport>>`, `suspend fun clearService(profile, service)`.

- [ ] **Step 1: Write the failing test**

```kotlin
class TrackingPersistenceTest {
    private fun watch(id: String, n: Int = 0) = TrackingIntent.Watch(
        titleKey = "show", kind = Kind.SERIES, title = "Show", source = SourceId.ANIWORLD,
        season = 1, number = 1, episodeKey = "ep-$n", eventId = id, at = 100L + n
    )
    private fun pause(id: String, percent: Int) = TrackingIntent.Playback(
        titleKey = "show", kind = Kind.SERIES, title = "Show", source = SourceId.ANIWORLD,
        season = 1, number = 1, episodeKey = "ep-1", eventId = id, at = 200L,
        signal = PlaybackSignal.PAUSE, percent = percent
    )

    @Test fun retryDelayDoublesAndCapsAtSixHours() {
        assertEquals(60_000L, TrackingOutboxPolicy.retryDelayMs(0))
        assertEquals(120_000L, TrackingOutboxPolicy.retryDelayMs(1))
        assertEquals(21_600_000L, TrackingOutboxPolicy.retryDelayMs(20))
    }

    @Test fun watchAndUnwatchAreNeverCombined() {
        val watch = watch("w1")
        val unwatch = TrackingIntent.Unwatch("show", Kind.SERIES, "Show", SourceId.ANIWORLD, 1, 1, "ep-1", "u1", 300L)
        val result = TrackingOutboxPolicy.apply(listOf(watch), unwatch)
        assertEquals(listOf(watch, unwatch), result)
    }

    @Test fun newerPauseReplacesOlderPauseForSameEpisode() {
        val result = TrackingOutboxPolicy.apply(listOf(pause("p1", 10)), pause("p2", 45))
        assertEquals(1, result.size)
        assertEquals(45, (result.single() as TrackingIntent.Playback).percent)
        assertEquals("p2", result.single().eventId)
    }

    @Test fun stopThenStartKeepsStopAndAppendsStart() {
        val stop = pause("s1", 100).copy(signal = PlaybackSignal.STOP)
        val start = pause("s2", 0).copy(signal = PlaybackSignal.START)
        assertEquals(listOf(stop, start), TrackingOutboxPolicy.apply(listOf(stop), start))
    }

    @Test fun repositoryCodecRoundTripsAllMediaKeyForms() {
        val state = TrackingState(
            watched = setOf(MediaKey.MOVIE, MediaKey(2, 4), MediaKey(null, 7)),
            resume = mapOf(MediaKey(1, 3) to 42),
            status = WatchStatus.WATCHING
        )
        assertEquals(state, TrackingCodec.decodeState(TrackingCodec.encodeState(state)))
        assertEquals(MediaKey(null, 7), MediaKey.parse("a:7"))
        assertEquals("s:2:e:4", MediaKey(2, 4).wire())
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `$GRADLE -p "$PWD" testDebugUnitTest --tests "de.nova.player.TrackingPersistenceTest" --console=plain`  
Expected: FAIL, outbox types do not exist.

- [ ] **Step 3: Implement tables, migration, codec and outbox**

Create Room entities:

- `tracking_bindings(profile, titleKey, service, bucket, remoteId, manual, numbering, title, updatedAt)` PK `(profile,titleKey,service,bucket)`.
- `tracking_remote(profile, service, remoteId, payload, fetchedAt)` PK `(profile,service,remoteId)`.
- `tracking_baselines(profile, titleKey, service, bucket, payload, updatedAt)` PK first four.
- `tracking_resumes(profile, episodeKey, service, percent, updatedAt, consumed)` PK `(profile,episodeKey,service)`.
- `tracking_outbox(id AUTOINCREMENT, profile, service, coalesceKey TEXT NULL, intentKey, payload, state, attempts, nextAttemptAt, lastError, createdAt, updatedAt)`; unique index `(profile,service,intentKey)`.
- `tracking_conflicts(id AUTOINCREMENT, profile, service, titleKey, bucket, mediaKey TEXT NULL, field, localValue, remoteValue, createdAt, resolvedAt)`.
- `tracking_sync_state(profile, service, lastSuccessAt, lastError, reportJson, updatedAt)` PK `(profile,service)`.

`MIGRATION_4_5` creates exactly these tables and indices with `CREATE TABLE IF NOT EXISTS`; add it to `addMigrations`.

`TrackingCodec` encodes `TrackingState` as JSON with `watched` list of wire strings, `resume` list of `{key, percent}`, `status`; encodes intents with `type` discriminator. Round-trip tests must pass.

`TrackingOutboxPolicy`:

- `coalesceKey` returns `"<titleKey>\u0000<episodeKey>"` for `Playback`, null otherwise.
- `apply` appends when the key is null (all non-Playback variants, including Status), when no pending playback has the key, or when the last pending playback is `STOP` and incoming is `START`/`PAUSE`. Otherwise it replaces the last same-key playback with incoming; if another pending intent has the same `intentKey`, remove the older one so the newest remains. Preserve order of other intents.
- `retryDelayMs(attempt) = min(60_000L << attempt.coerceIn(0, 9), 21_600_000L)`.
- `intentKey`: `Playback` uses `playback:<titleKey>:<episodeKey>:<signal>`; Watch/Unwatch/Status use `<eventId>`, so identical events collide and different events do not.

`TrackingRepository` expands an intent into the plan's push targets for its scope. For `Playback`, it loads the last PENDING row with the same `(profile,service,coalesceKey)` and uses `TrackingOutboxPolicy.apply`; replace deletes any older PENDING row with the same `(profile,service,intentKey)` and updates the loaded row, append inserts. For all other intents, insert with `ON CONFLICT IGNORE` on the unique intent key. `enqueue` returns true when at least one row was inserted or updated. `updateOutbox` sets state, nextAttemptAt and lastError, and increments `attempts` by one when the new state is `PENDING`. All writes are Room transactions. `resumePercent(profile, episodeKey)` returns the percent of the newest non-consumed resume row for that episode (only the active import source writes rows); `consumeResume(profile, episodeKey)` marks all rows for that episode consumed. `saveResume` upserts on `(profile, episodeKey, service)` with `consumed = false`.

- [ ] **Step 4: Run test to verify it passes**

Run: `$GRADLE -p "$PWD" testDebugUnitTest --tests "de.nova.player.TrackingPersistenceTest" --console=plain`  
Expected: PASS. Then compile Room: `$GRADLE -p "$PWD" compileDebugKotlin --console=plain`; expected BUILD SUCCESSFUL.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/de/nova/player/data/db/TrackingEntities.kt \
  app/src/main/java/de/nova/player/data/db/TrackingDao.kt \
  app/src/main/java/de/nova/player/data/db/NovaDatabase.kt \
  app/src/main/java/de/nova/player/tracking/TrackingOutbox.kt \
  app/src/main/java/de/nova/player/tracking/TrackingRepository.kt \
  app/schemas/de.nova.player.data.db.NovaDatabase/5.json \
  app/src/test/java/de/nova/player/TrackingPersistenceTest.kt
git commit -m "feat: add tracking persistence and outbox"
```

---

### Task 3: Drei-Stände-Abgleich

**Files:**
- Create: `app/src/main/java/de/nova/player/tracking/TrackingMerge.kt`
- Test: `app/src/test/java/de/nova/player/TrackingMergeTest.kt`

**Interfaces:**
- Produces `ApplyAction(key, watched: Boolean? = null, resumePercent: Int? = null, clearResume: Boolean = false, status: WatchStatus? = null, applyStatus: Boolean = false)`.
- Produces `PushChange(key, watched: Boolean? = null, resumePercent: Int? = null, status: WatchStatus? = null)`.
- Produces `ImportMergeResult(nextBase: TrackingState, apply: List<ApplyAction>, push: List<PushChange>, conflicts: List<ConflictSpec>)`.
- Produces `TargetMergeResult(push: List<PushChange>, conflicts: List<ConflictSpec>, nextBase: TrackingState, canCommitBase: Boolean)`.
- Produces `TrackingMerge.RESUME_EPSILON = 2`, `TrackingMerge.merge(base, local, remote, service, titleKey, bucket)`, `TrackingMerge.mergeTarget(...)` with the same first three state parameters.

- [ ] **Step 1: Write the failing test**

```kotlin
class TrackingMergeTest {
    private val s = TrackingService.SIMKL
    private fun state(w: Set<MediaKey> = emptySet(), r: Map<MediaKey, Int> = emptyMap(), st: WatchStatus = WatchStatus.UNKNOWN) =
        TrackingState(w, r, st)
    private fun merge(base: TrackingState, local: TrackingState, remote: TrackingState) =
        TrackingMerge.merge(base, local, remote, s, "title", "title")

    @Test fun remoteOnlyWatchIsAppliedLocallyWithoutPush() {
        val k = MediaKey(1, 1)
        val r = merge(state(), state(), state(w = setOf(k)))
        assertEquals(listOf(ApplyAction(k, watched = true)), r.apply)
        assertTrue(r.push.isEmpty())
        assertTrue(r.conflicts.isEmpty())
    }

    @Test fun localOnlyWatchIsPushed() {
        val k = MediaKey(1, 1)
        val r = merge(state(), state(w = setOf(k)), state())
        assertEquals(listOf(PushChange(k, watched = true)), r.push)
        assertTrue(r.apply.isEmpty())
    }

    @Test fun localOnlyUnwatchIsPushedWhenRemoteIsStillWatched() {
        val k = MediaKey(1, 1)
        val r = merge(state(w = setOf(k)), state(), state(w = setOf(k)))
        assertTrue(r.conflicts.isEmpty())
        assertEquals(listOf(PushChange(k, watched = false)), r.push)
        assertTrue(r.apply.isEmpty())
        assertFalse(k in r.nextBase.watched)
    }

    @Test fun conflictingStatusKeepsLocalAndOldBase() {
        val r = merge(state(st = WatchStatus.WATCHING), state(st = WatchStatus.COMPLETED), state(st = WatchStatus.ON_HOLD))
        assertEquals(1, r.conflicts.size)
        assertEquals(MergeField.STATUS, r.conflicts.single().field)
        assertEquals(WatchStatus.WATCHING, r.nextBase.status)
        assertTrue(r.apply.isEmpty())
        assertTrue(r.push.isEmpty())
    }

    @Test fun disjointLocalAndRemoteWatchesMergeWithoutConflict() {
        val a = MediaKey(1, 1)
        val b = MediaKey(1, 2)
        val r = merge(state(), state(w = setOf(a)), state(w = setOf(b)))
        assertEquals(listOf(PushChange(a, watched = true)), r.push)
        assertEquals(listOf(ApplyAction(b, watched = true)), r.apply)
        assertTrue(r.conflicts.isEmpty())
        assertTrue(r.nextBase.watched.containsAll(listOf(a, b)))
    }

    @Test fun resumeWithinTwoPointsIsEqualButThreeIsConflict() {
        val k = MediaKey(1, 1)
        val same = merge(state(r = mapOf(k to 40)), state(r = mapOf(k to 42)), state(r = mapOf(k to 41)))
        assertTrue(same.conflicts.isEmpty())
        assertTrue(same.push.isEmpty())
        val diff = merge(state(r = mapOf(k to 40)), state(r = mapOf(k to 50)), state(r = mapOf(k to 45)))
        assertEquals(MergeField.RESUME, diff.conflicts.single().field)
        assertEquals(40, diff.nextBase.resume[k])
        assertTrue(diff.push.isEmpty())
        assertTrue(diff.apply.isEmpty())
    }

    @Test fun remoteResumeClearIsAppliedWhenLocalUnchanged() {
        val k = MediaKey(1, 1)
        val r = merge(state(r = mapOf(k to 40)), state(r = mapOf(k to 40)), state())
        assertEquals(listOf(ApplyAction(k, clearResume = true)), r.apply)
    }

    @Test fun completedStatusAloneDoesNotInventWatchedEpisodes() {
        val r = merge(state(), state(), state(st = WatchStatus.COMPLETED))
        assertTrue(r.apply.all { it.watched == null })
        assertEquals(WatchStatus.COMPLETED, r.apply.single().status)
    }

    @Test fun targetChangedKeyGetsConflictWhileSafeLocalDeltaStillPushes() {
        val k = MediaKey(1, 1)
        val changed = MediaKey(1, 2)
        val target = TrackingMerge.mergeTarget(
            state(), state(w = setOf(k)), state(w = setOf(changed)), s, "title", "title"
        )
        assertEquals(listOf(PushChange(k, watched = true)), target.push)
        assertTrue(target.push.none { it.key == changed })
        assertEquals(1, target.conflicts.size)
        assertEquals(changed, target.conflicts.single().key)
        assertFalse(target.canCommitBase)
    }

    @Test fun unchangedTargetGetsLocalDeltaAndEqualTargetCommitsBase() {
        val k = MediaKey(1, 1)
        val push = TrackingMerge.mergeTarget(state(), state(w = setOf(k)), state(), s, "title", "title")
        assertEquals(listOf(PushChange(k, watched = true)), push.push)
        assertFalse(push.canCommitBase)
        val equal = TrackingMerge.mergeTarget(state(w = setOf(k)), state(w = setOf(k)), state(w = setOf(k)), s, "title", "title")
        assertTrue(equal.push.isEmpty())
        assertTrue(equal.canCommitBase)
    }

    @Test fun remoteRemovalAppliesOnlyWhenLocalDidNotChange() {
        val k = MediaKey(1, 1)
        val removed = merge(state(w = setOf(k)), state(w = setOf(k)), state())
        assertEquals(listOf(ApplyAction(k, watched = false)), removed.apply)
        val localAdded = merge(state(), state(w = setOf(k)), state())
        assertTrue(localAdded.push.any { it.key == k && it.watched == true })
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `$GRADLE -p "$PWD" testDebugUnitTest --tests "de.nova.player.TrackingMergeTest" --console=plain`  
Expected: FAIL, merge classes do not exist.

- [ ] **Step 3: Implement `TrackingMerge`**

Use these field rules for `merge(base, local, remote)` over the union of keys in all three states:

- **Watched:** equal → no action; only local differs from base → push local and put it in `nextBase`; only remote differs → add `ApplyAction(watched = remote)` and put remote in `nextBase`; both differ and equal → put value in `nextBase`; both differ and unequal → keep local value for the field, add conflict, keep old base value for that field in `nextBase`, no apply and no push.
- **Resume:** treat missing as null. Two non-null values within `RESUME_EPSILON` (inclusive) are equal. Use the same three-way cases; remote win of null produces `clearResume = true`; both non-null but within epsilon updates base to the local value without conflict. Push only non-null resume values.
- **Status:** treat null as a value. Same three-way rules; remote win produces `applyStatus = true` with the remote value. Only push a status when it differs and local changed.

`nextBase` starts from the local state and replaces individual fields according to the rules; conflicted fields keep the old base value. For watched keys present only in `nextBase` but no longer local, remove them when a remote win removes them; implement by building each field explicitly per key.

`mergeTarget(base, local, target)`: never emits apply actions. For each field and key:

- target equals local → no push; that field can be committed to the local value.
- target equals base and local differs → emit push for the local value.
- target differs from both → emit conflict and do not push that field.
- `nextBase` is the local state for accepted fields and the old base for conflicted fields; `canCommitBase = push.isEmpty() && conflicts.isEmpty()`. The manager commits `nextBase` after all pushes succeed.

- [ ] **Step 4: Run test to verify it passes**

Run: `$GRADLE -p "$PWD" testDebugUnitTest --tests "de.nova.player.TrackingMergeTest" --console=plain`  
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/de/nova/player/tracking/TrackingMerge.kt \
  app/src/test/java/de/nova/player/TrackingMergeTest.kt
git commit -m "feat: add three-way tracking merge"
```

---

### Task 4: Zuordnung über vorhandene Metadaten und Anime-Mapper

**Files:**
- Create: `app/src/main/java/de/nova/player/tracking/TrackingIdentity.kt`
- Modify: `app/src/main/java/de/nova/player/metadata/MetadataModels.kt`
- Modify: `app/src/main/java/de/nova/player/metadata/MdbListClient.kt`
- Modify: `app/src/main/java/de/nova/player/metadata/MetadataResolver.kt`
- Test: `app/src/test/java/de/nova/player/TrackingIdentityTest.kt`
- Test: `app/src/test/java/de/nova/player/MetadataProvidersTest.kt` (add Kitsu test only)

**Interfaces:**
- Produces `TrackingMediaLookup` with suspend `metadata(kind, titleUrl, title, source): TitleMetadata?`, suspend `malEpisode(titleUrl, source, malId, season, number): MappedMalEpisode?`, suspend `absoluteEpisode(titleUrl, source, season, number): Int?`, suspend `skipEpisodes(absolute, tmdbId, tvdbId): MappedSkipEpisodes?`.
- Produces `TrackingTitle(titleKey, title, kind, source, year, ids: TrackingIds, malId: Int?)`.
- Produces `TrackingTarget(service, ref: RemoteRef, key: MediaKey)`.
- Produces `TrackingResolver(lookup)` with suspend `resolveTitle(profile, kind, titleUrl, title, source): TrackingTitle?` and suspend `target(title, service, season, number): TrackingTarget?`.
- Produces `ExternalIds.kitsu: Int?`; `MdbListClient` fills it from `ids.kitsu` (number or numeric string); resolver merge preserves existing Kitsu when candidate lacks it.

- [ ] **Step 1: Write the failing test**

```kotlin
class TrackingIdentityTest {
    private class FakeLookup(
        var meta: TitleMetadata?,
        var mal: MappedMalEpisode? = null,
        var absolute: Int? = 16,
        var skip: MappedSkipEpisodes? = MappedSkipEpisodes(
            tmdb = ServiceEpisode(1, 3), tvdb = ServiceEpisode(2, 4)
        )
    ) : TrackingMediaLookup {
        var metadataCalls = 0
        override suspend fun metadata(kind: Kind, titleUrl: String, title: String, source: SourceId): TitleMetadata? {
            metadataCalls++; return meta
        }
        override suspend fun malEpisode(titleUrl: String, source: SourceId, malId: Int, season: Int, number: Int) = mal
        override suspend fun absoluteEpisode(titleUrl: String, source: SourceId, season: Int, number: Int) = absolute
        override suspend fun skipEpisodes(absolute: Int, tmdbId: Int?, tvdbId: Int?) = skip
    }

    private fun meta(kind: Kind, mal: Int? = 16498, tvdb: Int? = 267440, tmdb: Int? = 1429, imdb: String? = "tt2560140") =
        TitleMetadata("title", "Anime", 2013, kind, SourceId.ANIWORLD, imdb,
            ExternalIds(imdb = imdb, tmdb = tmdb, tvdb = tvdb, mal = mal), MetadataStatus.FILLED,
            MetadataOrigin.MDBLIST, 1L, null, null)

    @Test fun splitSeasonUsesMappedMalEntryAndEpisode() = runBlocking {
        val lookup = FakeLookup(meta(Kind.ANIME), mal = MappedMalEpisode(25777, 4, 28, 2, 4, true))
        val resolver = TrackingResolver(lookup)
        val title = resolver.resolveTitle("p", Kind.ANIME, "/aot", "AoT", SourceId.ANIWORLD)!!
        val target = resolver.target(title, TrackingService.SIMKL, 2, 4)!!
        assertEquals("mal:25777", target.ref.bucket)
        assertEquals(MediaKey(null, 4), target.key)
        assertEquals(25777, target.ref.ids.mal)
        assertEquals(TrackKind.ANIME, target.ref.kind)
        assertEquals(1, lookup.metadataCalls)
    }

    @Test fun otherSeasonCanUseDifferentMalEntry() = runBlocking {
        val lookup = FakeLookup(meta(Kind.ANIME), mal = MappedMalEpisode(35760, 2, 26, 3, 2, true))
        val resolver = TrackingResolver(lookup)
        val title = resolver.resolveTitle("p", Kind.ANIME, "/aot", "AoT", SourceId.ANIWORLD)!!
        val target = resolver.target(title, TrackingService.MAL, 3, 2)!!
        assertEquals("mal:35760", target.ref.bucket)
        assertEquals(MediaKey(null, 2), target.key)
    }

    @Test fun mdbListAnimeKeepsIdAndCoordinateFromSameProviderAndNeverSendsMal() = runBlocking {
        val lookup = FakeLookup(meta(Kind.ANIME), mal = MappedMalEpisode(16498, 1, 1, 1, 1, false))
        val resolver = TrackingResolver(lookup)
        val title = resolver.resolveTitle("p", Kind.ANIME, "/aot", "AoT", SourceId.ANIWORLD)!!
        val tvdb = resolver.target(title, TrackingService.MDBLIST, 1, 3)!!
        assertEquals(MediaKey(2, 4), tvdb.key)
        assertEquals(267440, tvdb.ref.ids.tvdb)
        assertNull(tvdb.ref.ids.mal)
        assertNull(tvdb.ref.ids.tmdb)
        assertEquals(TrackKind.SHOW, tvdb.ref.kind)
        assertEquals("title", tvdb.ref.bucket)
    }

    @Test fun mdbListAnimeUsesTmdbOnlyWhenTvdbMappingIsMissing() = runBlocking {
        val lookup = FakeLookup(
            meta(Kind.ANIME, tvdb = null),
            skip = MappedSkipEpisodes(tmdb = ServiceEpisode(1, 3), tvdb = ServiceEpisode(2, 4))
        )
        val title = TrackingResolver(lookup).resolveTitle("p", Kind.ANIME, "/aot", "AoT", SourceId.ANIWORLD)!!
        val target = TrackingResolver(lookup).target(title, TrackingService.MDBLIST, 1, 3)!!
        assertEquals(MediaKey(1, 3), target.key)
        assertEquals(1429, target.ref.ids.tmdb)
        assertNull(target.ref.ids.tvdb)
    }

    @Test fun missingMappingSpecialAndWrongTypeStayUnbound() = runBlocking {
        val resolver = TrackingResolver(FakeLookup(meta(Kind.ANIME), mal = null, skip = null))
        val title = resolver.resolveTitle("p", Kind.ANIME, "/aot", "AoT", SourceId.ANIWORLD)!!
        assertNull(resolver.target(title, TrackingService.MAL, 1, 1))
        assertNull(resolver.target(title, TrackingService.MDBLIST, 1, 1))
        assertNull(resolver.target(title, TrackingService.MAL, 0, 1))
    }

    @Test fun malRejectsSeriesAndMovieMapsToMovieKey() = runBlocking {
        val seriesResolver = TrackingResolver(FakeLookup(meta(Kind.SERIES, mal = null)))
        val series = seriesResolver.resolveTitle("p", Kind.SERIES, "/dark", "Dark", SourceId.SERIENSTREAM)!!
        assertNull(seriesResolver.target(series, TrackingService.MAL, 1, 2))
        assertEquals(MediaKey(1, 2), seriesResolver.target(series, TrackingService.MDBLIST, 1, 2)!!.key)
        val movie = TrackingResolver(FakeLookup(meta(Kind.MOVIE, mal = null)))
            .resolveTitle("p", Kind.MOVIE, "/film", "Film", SourceId.SERIENSTREAM)!!
        assertEquals(MediaKey.MOVIE, TrackingResolver(FakeLookup(meta(Kind.MOVIE, mal = null))).target(movie, TrackingService.SIMKL, 0, 0)!!.key)
    }

    @Test fun animeFilmCanUseMalAsOneEpisodeAnime() = runBlocking {
        val resolver = TrackingResolver(FakeLookup(meta(Kind.ANIME)))
        val title = resolver.resolveTitle("p", Kind.ANIME, "/film", "Film", SourceId.ANIWORLD)!!
        val target = resolver.target(title, TrackingService.MAL, 1, 0)!!
        assertEquals(MediaKey(null, 1), target.key)
        assertEquals(16498, target.ref.ids.mal)
    }

    @Test fun mdbListClientReadsKitsuId() = runBlocking {
        Net.apiTransport = { url, _, _ ->
            assertTrue(url.contains("/imdb/show/tt2560140"))
            """{"title":"Attack on Titan","type":"show","ids":{"imdb":"tt2560140","tmdb":1429,"tvdb":267440,"mal":16498,"kitsu":7442}}"""
        }
        val candidate = MdbListClient(MdbListAuth.ApiKey("k")).byImdb("tt2560140", Kind.ANIME)!!
        assertEquals(7442, candidate.ids.kitsu)
    }
}
```

Reset `Net.apiTransport = null` in `@After`.

- [ ] **Step 2: Run test to verify it fails**

Run: `$GRADLE -p "$PWD" testDebugUnitTest --tests "de.nova.player.TrackingIdentityTest" --console=plain`  
Expected: FAIL, Kitsu and resolver do not exist.

- [ ] **Step 3: Implement resolver and Kitsu field**

`ExternalIds` gets `val kitsu: Int? = null`. Add `fun ExternalIds.toTrackingIds()`.

`MdbListClient.parseCandidate` reads `kitsu` with existing `int()` helper. In `MetadataResolver`, wherever candidate IDs are merged into an existing record, add `kitsu = existing.kitsu ?: candidate.kitsu`. Add the Kitsu test to `MetadataProvidersTest` (or the test file already created) and keep existing tests green.

`TrackingResolver.resolveTitle` calls `lookup.metadata` once and returns null when it is null; copy IDs through `toTrackingIds()`. `malId = ids.mal`.

`TrackingResolver.target(title, service, season, number)`:

- `isMovie = title.kind == Kind.MOVIE || (title.kind == Kind.ANIME && number <= 0)`. If `isMovie` and service is MAL: require kind ANIME, `ids.mal != null`; return `TrackKind.ANIME`, key `MediaKey(null, 1)`, bucket `mal:<id>`, ids containing only `mal`.
- If movie and service is SIMKL/MDBLIST: require at least one accepted ID (`imdb`, `tmdb`, `tvdb`, `kitsu`, `mdblist`; for SIMKL no `mdblist` required), key `MediaKey.MOVIE`, kind `TrackKind.MOVIE`, bucket `title`.
- Anime series (`title.kind == Kind.ANIME && number > 0`): reject `season <= 0`. For MAL/SIMKL require `malId != null` and `lookup.malEpisode(...) != null`; use mapped MAL ID/episode, ids only `mal`, bucket `mal:<mappedId>`, kind `ANIME`, key `MediaKey(null, mapped.episode)`. For MDBLIST require `absoluteEpisode` and `skipEpisodes`; prefer TVDB if `ids.tvdb != null && mapped.tvdb != null`, else TMDB if `ids.tmdb != null && mapped.tmdb != null`; else return null. Return kind `SHOW`, key `MediaKey(mapped.season, mapped.episode)`, bucket `title`, ids with only that provider ID (and `mdblist` if available), never `mal`.
- Series (`title.kind == Kind.SERIES`): reject MAL and `season <= 0`, require at least one of `tvdb`, `tmdb`, `imdb`, use key `MediaKey(season, number)`, kind `SHOW`, bucket `title`.
- Everything else returns null. Never use title text as a fallback.

- [ ] **Step 4: Run tests to verify they pass**

Run: `$GRADLE -p "$PWD" testDebugUnitTest --tests "de.nova.player.TrackingIdentityTest" --tests "de.nova.player.MetadataProvidersTest" --console=plain`  
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/de/nova/player/tracking/TrackingIdentity.kt \
  app/src/main/java/de/nova/player/metadata/MetadataModels.kt \
  app/src/main/java/de/nova/player/metadata/MdbListClient.kt \
  app/src/main/java/de/nova/player/metadata/MetadataResolver.kt \
  app/src/test/java/de/nova/player/TrackingIdentityTest.kt \
  app/src/test/java/de/nova/player/MetadataProvidersTest.kt
git commit -m "feat: resolve tracking identities from existing metadata"
```

---

### Task 5: Schreibherkunft und Ereignisse aus Bibliothek und Player

**Files:**
- Create: `app/src/main/java/de/nova/player/tracking/TrackingRecorder.kt`
- Modify: `app/src/main/java/de/nova/player/data/LibraryStore.kt`
- Modify: `app/src/main/java/de/nova/player/ui/PlayerScreen.kt` (`ProgressSink` only)
- Test: `app/src/test/java/de/nova/player/TrackingRecorderTest.kt`

**Interfaces:**
- Produces `WriteSource = MANUAL, PLAYBACK, REMOTE`; `LibraryChange(source, saved: List<ProgressEntry> = emptyList(), removed: List<ProgressEntry> = emptyList())`.
- Produces `LibraryStore(context, profile = DEFAULT_PROFILE, onChange: (LibraryChange) -> Unit = {})`; `saveProgress(entry, source = MANUAL)`, `saveProgress(entries, source = MANUAL)`, `removeProgress(key, source = MANUAL)`, `removeProgress(keys, source = MANUAL)`. Callback fires only for `MANUAL`. `REMOTE`/`PLAYBACK` writes never call it.
- Produces `TrackingRecorder(planForProfile: suspend (String) -> TrackingPlan, playbackProgressForProfile: suspend (String) -> Boolean, enqueue: suspend (String, TrackingPlan, TrackingIntent) -> Boolean, onQueued: (String) -> Unit = {}, now: () -> Long = ..., newId: () -> String = ...)` with suspend `onLibraryChange(profile, change)` and suspend `onPlayback(profile, event: PlaybackEvent)`.
- Produces `PlaybackEvent(titleKey, kind, title, source, season, number, episodeKey, signal, percent, at)`.

- [ ] **Step 1: Write the failing test**

```kotlin
class TrackingRecorderTest {
    private val calls = mutableListOf<TrackingIntent>()
    private var active = true
    private var playback = true
    private var queued = 0
    private val recorder = TrackingRecorder(
        planForProfile = {
            if (active) TrackingPlan(
                active = true,
                importSource = mapOf(MediaScope.VIDEO to TrackingService.SIMKL, MediaScope.ANIME to TrackingService.MAL),
                pushTargets = mapOf(
                    MediaScope.VIDEO to setOf(TrackingService.SIMKL),
                    MediaScope.ANIME to setOf(TrackingService.MAL, TrackingService.SIMKL)
                )
            ) else TrackingPlan()
        },
        playbackProgressForProfile = { playback },
        enqueue = { _, _, intent -> calls += intent; true },
        onQueued = { queued++ },
        now = { 1000L },
        newId = { "id-1" }
    )

    private fun entry(key: String, url: String, finished: Boolean) = ProgressEntry(
        key = key, title = "Folge", showTitle = "Serie", url = url, source = SourceId.ANIWORLD.name,
        kind = Kind.ANIME.name, season = 1, number = 1,
        positionMs = if (finished) 1L else 1000L, durationMs = if (finished) 1L else 100_000L
    )

    @Test fun trackingOffQueuesNothing() = runBlocking {
        active = false
        recorder.onLibraryChange("p", LibraryChange(WriteSource.MANUAL, saved = listOf(entry("e", "/e", true))))
        assertTrue(calls.isEmpty())
        assertEquals(0, queued)
    }

    @Test fun manualFinishedAnimeSaveQueuesWatch() = runBlocking {
        recorder.onLibraryChange("p", LibraryChange(WriteSource.MANUAL, saved = listOf(entry("e", "/e", true))))
        val intent = calls.single() as TrackingIntent.Watch
        assertEquals("e", intent.episodeKey)
        assertEquals(Kind.ANIME, intent.kind)
        assertEquals(1, queued)
    }

    @Test fun removedUnfinishedEntryDoesNotSendUnwatch() = runBlocking {
        recorder.onLibraryChange("p", LibraryChange(WriteSource.MANUAL, removed = listOf(entry("e", "/e", false))))
        assertTrue(calls.isEmpty())
    }

    @Test fun removedWatchedEntryQueuesUnwatch() = runBlocking {
        recorder.onLibraryChange("p", LibraryChange(WriteSource.MANUAL, removed = listOf(entry("e", "/e", true))))
        assertTrue(calls.single() is TrackingIntent.Unwatch)
    }

    @Test fun playbackOriginIsIgnoredAndDisabledProgressStillQueuesStop() = runBlocking {
        recorder.onLibraryChange("p", LibraryChange(WriteSource.PLAYBACK, saved = listOf(entry("e", "/e", true))))
        assertTrue(calls.isEmpty())
        playback = false
        val ctx = PlaybackEvent("/t", Kind.ANIME, "T", SourceId.ANIWORLD, 1, 1, "/e", PlaybackSignal.PAUSE, 40, 1L)
        recorder.onPlayback("p", ctx)
        assertTrue(calls.isEmpty())
        recorder.onPlayback("p", ctx.copy(signal = PlaybackSignal.STOP, percent = 100))
        assertEquals(PlaybackSignal.STOP, (calls.single() as TrackingIntent.Playback).signal)
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `$GRADLE -p "$PWD" testDebugUnitTest --tests "de.nova.player.TrackingRecorderTest" --console=plain`  
Expected: FAIL, `WriteSource` and recorder do not exist.

- [ ] **Step 3: Implement origin-aware writes and recorder**

In `LibraryStore` add `WriteSource` and `LibraryChange`. Overloads keep source as the last parameter with default `MANUAL`, so existing `DetailScreen` calls compile. For `saveProgress`, update the DAO and call `onChange` only for `MANUAL` with the saved entries. For `removeProgress`, capture the old entries from `_progress.value` before removing; call `onChange` only for `MANUAL` and only for entries that existed. `hideProgress`, `importBackup`, and load migration never call `onChange`. In `ProgressSink.save`, call `library.saveProgress(entry, WriteSource.PLAYBACK)`.

`TrackingRecorder.onLibraryChange`:

- Return without touching the sink if `change.source != MANUAL`, `change.saved/removed` empty, or the profile plan is not active.
- For each saved entry with `entry.finished == true`, build `TrackingIntent.Watch`. Ignore saved entries that are not finished (partial playback writes never arrive here anyway).
- For each removed entry with `entry.finished == true`, build `TrackingIntent.Unwatch`. Ignore unfinished removals.
- Derive `titleKey` with `Sources.byId(source).titleUrl(entry.url)`. If this fails, skip that entry (log only the URL host via existing diagnostics; no token).
- `episodeKey = entry.key`, `kind = Kind.valueOf(entry.kind)`, `season`, `number`, `source`, `title = entry.showTitle.ifBlank { entry.title }`.
- Call `enqueue(profile, plan, intent)` for each; call `onQueued(profile)` once if any returned true.

`TrackingRecorder.onPlayback`:

- Return if plan inactive.
- `START` and `PAUSE`: return if `playbackProgressForProfile(profile)` is false. Coerce percent to 0..100.
- `STOP`: always queue; this represents finished/watched.
- Build `TrackingIntent.Playback` with `event.eventId = newId()` and the event's `at`.

- [ ] **Step 4: Run test to verify it passes**

Run: `$GRADLE -p "$PWD" testDebugUnitTest --tests "de.nova.player.TrackingRecorderTest" --console=plain`  
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/de/nova/player/tracking/TrackingRecorder.kt \
  app/src/main/java/de/nova/player/data/LibraryStore.kt \
  app/src/main/java/de/nova/player/ui/PlayerScreen.kt \
  app/src/test/java/de/nova/player/TrackingRecorderTest.kt
git commit -m "feat: enqueue tracking intent from local changes"
```

---

### Task 6: Eigene Konten, Tokens und Anmeldeabläufe

**Files:**
- Create: `app/src/main/java/de/nova/player/tracking/TrackingAccess.kt`
- Create: `app/src/main/java/de/nova/player/tracking/SimklOAuth.kt`
- Create: `app/src/main/java/de/nova/player/tracking/MalOAuth.kt`
- Modify: `app/src/main/java/de/nova/player/data/SettingsStore.kt`
- Modify: `app/build.gradle.kts`
- Modify: `app/src/main/java/de/nova/player/core/Net.kt` (safe hosts only in this task)
- Test: `app/src/test/java/de/nova/player/TrackingAccessTest.kt`

**Interfaces:**
- Produces `TrackingTokenStore` with suspend `load(profile, service)`, suspend `save(profile, service, tokens)`, suspend `clear(profile, service)`, suspend `loadMdbListKey(profile)`, suspend `saveMdbListKey(profile, key)`.
- Produces `SettingsTrackingTokenStore(settings)` implementing that interface using only tracking keys.
- Produces `TokenRefresher` with `suspend fun refresh(refreshToken): StoredTokens`.
- Produces `TrackingAuthManager(store, refreshers: Map<TrackingService, TokenRefresher>, now, skewMs = 60_000)` with `auth(profile, service): TrackerAuth?` and `refresh(profile, service): TrackerAuth?`.
- Produces `TrackingAccessPolicy.mdbListKey(trackingKey: String?, metadataKey: String?, embeddedKey: String?): String?`.
- Produces `SimklOAuth(clientId, appName="Nova", appVersion, now)` with nested `DeviceCode(deviceCode, userCode, verificationUri, verificationUriComplete: String?, expiresIn: Int, interval: Int)`, `Tokens(accessToken, refreshToken, expiresAt)`, sealed `PollResult` (`Pending(interval)`, `Approved(tokens)`, `Denied`, `Expired`) and `suspend startDevice(): DeviceCode`, `suspend poll(deviceCode, interval): PollResult`, `suspend refresh(refreshToken): Tokens`, `suspend revoke(token)`.
- Produces `MalAuthRequest(url, state, verifier)` and `MalOAuth(clientId, redirectUri, now, newState, newVerifier)` with `request(): MalAuthRequest`, `exchange(pasted: String, request): StoredTokens?`, `refresh(refreshToken)`.
- Produces `SettingsStore.copyMdbListOAuthToTracking(profile): Boolean` (copies only non-blank metadata OAuth tokens; explicit user action).

- [ ] **Step 1: Write the failing test**

```kotlin
class TrackingAccessTest {
    private class FakeStore(
        var tokens: MutableMap<Pair<String, TrackingService>, StoredTokens> = mutableMapOf(),
        var keys: MutableMap<String, String> = mutableMapOf(),
        var metadataMdbListKey: String = "metadata-key",
        var embeddedKey: String = "embedded-key"
    ) : TrackingTokenStore {
        override suspend fun load(profile: String, service: TrackingService) = tokens[profile to service]
        override suspend fun save(profile: String, service: TrackingService, tokens: StoredTokens) { this.tokens[profile to service] = tokens }
        override suspend fun clear(profile: String, service: TrackingService) { tokens.remove(profile to service) }
        override suspend fun loadMdbListKey(profile: String) = keys[profile]
        override suspend fun saveMdbListKey(profile: String, key: String) { keys[profile] = key }
    }

    @Test fun mdbListTrackingNeverUsesMetadataOrEmbeddedKey() {
        assertNull(TrackingAccessPolicy.mdbListKey(null, "metadata-key", "embedded-key"))
        assertNull(TrackingAccessPolicy.mdbListKey("  ", "metadata-key", "embedded-key"))
        assertEquals("own-key", TrackingAccessPolicy.mdbListKey(" own-key ", "metadata-key", "embedded-key"))
    }

    @Test fun authWithoutOwnTrackingCredentialsReturnsNull() = runBlocking {
        val store = FakeStore()
        val manager = TrackingAuthManager(store, emptyMap(), now = { 1_000L })
        assertNull(manager.auth("p", TrackingService.MDBLIST))
        assertNull(manager.auth("p", TrackingService.SIMKL))
        assertNull(manager.auth("p", TrackingService.MAL))
    }

    @Test fun expiredAccessTokenRefreshesOnceAndSaves() = runBlocking {
        val store = FakeStore()
        store.tokens["p" to TrackingService.SIMKL] = StoredTokens("old", "refresh", 1_000L)
        var calls = 0
        val refresher = object : TokenRefresher {
            override suspend fun refresh(refreshToken: String): StoredTokens {
                calls++; assertEquals("refresh", refreshToken)
                return StoredTokens("new", "refresh2", 100_000L)
            }
        }
        val manager = TrackingAuthManager(store, mapOf(TrackingService.SIMKL to refresher), now = { 5_000L })
        assertEquals(TrackerAuth.Bearer("new"), manager.auth("p", TrackingService.SIMKL))
        assertEquals(1, calls)
        assertEquals("refresh2", store.tokens["p" to TrackingService.SIMKL]?.refreshToken)
    }

    @Test fun validOwnMdbListKeyIsReturned() = runBlocking {
        val store = FakeStore(keys = mutableMapOf("p" to "own-key"))
        val manager = TrackingAuthManager(store, emptyMap(), now = { 1_000L })
        assertEquals(TrackerAuth.MdbListKey("own-key"), manager.auth("p", TrackingService.MDBLIST))
        assertNull(manager.auth("other", TrackingService.MDBLIST))
    }

    @Test fun simklDeviceFlowUsesOAuth2AndRefresh() = runBlocking {
        val forms = mutableListOf<Map<String, String>>()
        Net.apiTransport = { url, _, form ->
            forms += form.orEmpty()
            when {
                url == "https://api.simkl.com/oauth2/device" -> """{"device_code":"dev","user_code":"ABCD","verification_uri":"https://simkl.com/pin","expires_in":900,"interval":5}"""
                url == "https://api.simkl.com/oauth2/token" && form?.get("grant_type") == "refresh_token" -> """{"access_token":"a2","refresh_token":"r2","expires_in":604800}"""
                else -> error("unerwartet: $url")
            }
        }
        val oauth = SimklOAuth("cid", appVersion = "1.0", now = { 1_000L })
        assertEquals("ABCD", oauth.startDevice().userCode)
        assertEquals("media:read media:write", forms.first()["scope"])
        assertEquals("cid", forms.first()["client_id"])
        val tokens = oauth.refresh("r1")
        assertEquals("a2", tokens.accessToken)
        assertEquals(1_000L + 604_800_000L, tokens.expiresAt)
    }

    @Test fun malPkceIsPlainAndStateIsChecked() = runBlocking {
        val oauth = MalOAuth("cid", "nova://oauth/mal", now = { 1_000L }, newState = { "state-1" }, newVerifier = { "v".repeat(50) })
        val req = oauth.request()
        assertTrue(req.url.contains("code_challenge=${"v".repeat(50)}"))
        assertTrue(req.url.contains("code_challenge_method=plain"))
        var form: Map<String, String> = emptyMap()
        Net.apiTransport = { url, _, f ->
            form = f.orEmpty()
            assertEquals("https://myanimelist.net/v1/oauth2/token", url)
            """{"access_token":"ma","refresh_token":"mr","expires_in":3600}"""
        }
        assertNull(oauth.exchange("nova://oauth/mal?code=c&state=wrong", req))
        val tokens = oauth.exchange("nova://oauth/mal?code=c&state=state-1", req)!!
        assertEquals("ma", tokens.accessToken)
        assertEquals("c", form["code"])
        assertEquals("v".repeat(50), form["code_verifier"])
        assertNull(form["client_secret"])
    }
}
```

Reset `Net.apiTransport` and `Net.jsonTransport` in `@After`.

- [ ] **Step 2: Run test to verify it fails**

Run: `$GRADLE -p "$PWD" testDebugUnitTest --tests "de.nova.player.TrackingAccessTest" --console=plain`  
Expected: FAIL, auth classes do not exist.

- [ ] **Step 3: Implement access manager and OAuth flows**

`TrackingAccessPolicy.mdbListKey` returns the trimmed tracking key only; it never falls back. `TrackingAuthManager`:

- For MDBLIST: valid Bearer first, refresh once if expired and refresh token present, then own tracking key via the policy. Never read metadata fields.
- For SIMKL/MAL: load token; if valid within `skewMs`, return Bearer; if expired, refresh once and save; return null on failure. `refresh(profile, service)` forces one refresh and clears tokens if refresh fails.
- A refresher that throws `CancellationException` propagates; other errors clear nothing and return null. Never include token text in an exception message.

`SettingsTrackingTokenStore` delegates to `SettingsStore.trackingTokens/saveTrackingTokens/clearTrackingTokens/trackingMdbListKey/saveTrackingMdbListKey`. `copyMdbListOAuthToTracking` copies non-blank metadata OAuth access, refresh, and expiry into the tracking fields; it never copies `mdbListKey`.

Add to `app/build.gradle.kts`:

```kotlin
buildConfigField("String", "SIMKL_CLIENT_ID", "\"\"")
buildConfigField("String", "MAL_CLIENT_ID", "\"\"")
buildConfigField("String", "MAL_REDIRECT_URI", "\"nova://oauth/mal\"")
```

Add `api.simkl.com`, `simkl.com`, `api.myanimelist.net`, `myanimelist.net` to `Net.safeTraceHosts`.

`SimklOAuth` endpoints: device `https://api.simkl.com/oauth2/device`; token `https://api.simkl.com/oauth2/token`; revoke `https://api.simkl.com/oauth2/revoke`. Device form fields: `client_id`, `scope=media:read media:write`. Token forms include `client_id` and `grant_type`; refresh includes `refresh_token`. Poll posts form `client_id`, `grant_type=urn:ietf:params:oauth:grant-type:device_code`, `device_code` and handles `authorization_pending`, `slow_down` (increase interval), `access_denied`, `expired_token`. Token/refresh forms include `client_id` and `grant_type`; refresh includes `refresh_token`. Never put token text in errors.

`MalOAuth`: authorization URL `https://myanimelist.net/v1/oauth2/authorize` with `response_type=code`, `client_id`, `redirect_uri`, `state`, `code_challenge=<verifier>`, `code_challenge_method=plain`; verifier uses 43–128 unreserved chars. `exchange` accepts a full redirect URL or raw code; for a redirect URL it requires matching `state` and extracts `code`; raw code is accepted only if the server returns a token (the request still sends verifier). Token form: `client_id`, `grant_type=authorization_code`, `code`, `redirect_uri`, `code_verifier`; no `client_secret` field. Refresh form: `client_id`, `grant_type=refresh_token`, `refresh_token`. Parse `expires_in` with now.

- [ ] **Step 4: Run test to verify it passes**

Run: `$GRADLE -p "$PWD" testDebugUnitTest --tests "de.nova.player.TrackingAccessTest" --console=plain`  
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/de/nova/player/tracking/TrackingAccess.kt \
  app/src/main/java/de/nova/player/tracking/SimklOAuth.kt \
  app/src/main/java/de/nova/player/tracking/MalOAuth.kt \
  app/src/main/java/de/nova/player/data/SettingsStore.kt \
  app/build.gradle.kts app/src/main/java/de/nova/player/core/Net.kt \
  app/src/test/java/de/nova/player/TrackingAccessTest.kt
git commit -m "feat: add tracking credentials and oauth flows"
```

---

### Task 7: Provider-Schnittstelle und MDBList-Provider

**Files:**
- Create: `app/src/main/java/de/nova/player/tracking/TrackerProvider.kt`
- Create: `app/src/main/java/de/nova/player/tracking/MdbListTracker.kt`
- Modify: `app/src/main/java/de/nova/player/core/Net.kt` (Retry-After in `HttpError`)
- Test: `app/src/test/java/de/nova/player/MdbListTrackerTest.kt`

**Interfaces:**
- Produces `TrackerCapabilities(kinds: Set<TrackKind>, status: Boolean, resume: Boolean)`.
- Produces `PushOutcome(status: PushStatus, retryAfterMs: Long? = null, message: String? = null)`, `PushStatus = OK, DUPLICATE, AUTH, RATE_LIMIT, RETRY, NOT_FOUND, INVALID`.
- Produces `PushCommand` variants `Watched(ref, key, watchedAt, count: Int? = null)`, `Unwatched(ref, key)`, `Playback(ref, key, signal, percent, watched)`, `Status(ref, status)`.
- Produces `TrackerProvider` with `service`, `capabilities`, suspend `pull(auth): RemoteSnapshot`, suspend `push(auth, commands): List<PushOutcome>`, suspend `search(auth, query, kind): List<RemoteItem>`.
- Produces `TrackingApiException(status, retryAfterSeconds, message)` and `HttpError.retryAfterSeconds: Long?` default null.
- Produces `MdbListTracker(apiVersion: String, now: () -> Long = ...)` with `capabilities = kinds(MOVIE, SHOW, ANIME)`, `status=false`, `resume=true`.

- [ ] **Step 1: Write the failing test**

```kotlin
class MdbListTrackerTest {
    private val auth = TrackerAuth.MdbListKey("own-key")

    @Test fun pullFollowsCursorAndDoesNotInventEpisodesFromShowSummary() = runBlocking {
        val urls = mutableListOf<String>()
        Net.apiTransport = { url, _, _ ->
            urls += url
            if (url.contains("/sync/watched") && !url.contains("cursor=")) {
                """{"movies":[{"watched_at":"2026-01-01T00:00:00Z","movie":{"title":"Film","ids":{"imdb":"tt1","tmdb":1}}}],
                   "shows":[{"show":{"title":"Serie","ids":{"tmdb":2}},"watched_episodes":1}],
                   "episodes":[{"watched_at":"2026-01-02T00:00:00Z","episode":{"season":1,"number":2,"show":{"title":"Serie","ids":{"tvdb":22}}}}],
                   "pagination":{"next_cursor":"c2"}}"""
            } else if (url.contains("cursor=c2")) {
                """{"movies":[],"episodes":[],"shows":[],"pagination":{}}"""
            } else if (url.contains("/sync/playback")) {
                """[{"movie":{"title":"Film","ids":{"imdb":"tt1","tmdb":1}},"progress":42.6,"paused_at":"2026-01-03T00:00:00Z"}]"""
            } else error("unerwartet: $url")
        }
        val snapshot = MdbListTracker("1.0", now = { 10L }).pull(auth)
        assertEquals(2, urls.count { it.contains("/sync/watched") })
        assertTrue(urls.first { it.contains("/sync/watched") }.contains("limit=1000"))
        assertTrue(urls.first { it.contains("/sync/watched") }.contains("apikey=own-key"))
        assertEquals(setOf(MediaKey.MOVIE), snapshot.items.first { it.ids.imdb == "tt1" }.watched)
        val series = snapshot.items.first { it.ids.tvdb == 22 }
        assertEquals(setOf(MediaKey(1, 2)), series.watched)
        assertEquals(43, snapshot.items.first { it.ids.imdb == "tt1" }.resume.single().percent)
    }

    @Test fun bearerUsesHeaderAndSearchFindsItems() = runBlocking {
        Net.apiTransport = { url, headers, _ ->
            assertEquals("Bearer oauth", headers["Authorization"])
            assertFalse(url.contains("apikey="))
            """{"search":[{"title":"Anime","type":"show","ids":{"tvdb":5,"tmdb":6,"kitsu":7}}]}"""
        }
        val items = MdbListTracker("1.0").search(TrackerAuth.Bearer("oauth"), "Anime", TrackKind.SHOW)
        assertEquals(5, items.single().ids.tvdb)
        assertEquals(7, items.single().ids.kitsu)
    }

    @Test fun pushWatchedBatchesAndScrobbleUsesV2NestedEpisode() = runBlocking {
        val posts = mutableListOf<Pair<String, String>>()
        Net.jsonTransport = { url, _, body ->
            posts += url to body
            if (url.contains("/v2/scrobble/")) """{"action":"start"}""" else "{}"
        }
        val ref = RemoteRef(TrackKind.SHOW, TrackingIds(tvdb = 22, mal = 99), "title", "Serie", 2020)
        val tracker = MdbListTracker("1.0")
        val outcomes = tracker.push(auth, listOf(
            PushCommand.Watched(ref, MediaKey(1, 1), 10L),
            PushCommand.Watched(ref, MediaKey(1, 2), 11L),
            PushCommand.Playback(ref, MediaKey(1, 3), PlaybackSignal.PAUSE, 45, false)
        ))
        assertTrue(outcomes.take(2).all { it.status == PushStatus.OK })
        assertEquals(2, posts.size)
        assertTrue(posts.all { it.first.contains("apikey=own-key") })
        val watched = posts.first { it.first.substringBefore("?").endsWith("/sync/watched") }.second
        assertTrue(watched.contains("\"seasons\""))
        assertTrue(watched.contains("\"number\":2"))
        assertFalse(watched.contains("99"))
        val scrobble = posts.first { it.first.substringBefore("?").endsWith("/v2/scrobble/pause") }.second
        assertTrue(scrobble.contains("\"app_name\":\"Nova\""))
        assertTrue(scrobble.contains("\"app_version\":\"1.0\""))
        assertTrue(scrobble.contains("\"season\":{\"number\":1,\"episode\":{\"number\":3}}"))
    }

    @Test fun duplicate409IsSuccessAnd429KeepsRetryAfter() = runBlocking {
        var code = 409
        var retry: Long? = null
        Net.jsonTransport = { _, _, _ ->
            if (code == 409) throw HttpError(409, "https://api.mdblist.com/sync/watched")
            throw HttpError(429, "https://api.mdblist.com/sync/watched", 17L)
        }
        val ref = RemoteRef(TrackKind.MOVIE, TrackingIds(imdb = "tt1"), "title", "Film", 2020)
        val tracker = MdbListTracker("1.0")
        val ok = tracker.push(auth, listOf(PushCommand.Watched(ref, MediaKey.MOVIE, 10L))).single()
        assertEquals(PushStatus.OK, ok.status)
        code = 429
        val limited = tracker.push(auth, listOf(PushCommand.Watched(ref, MediaKey.MOVIE, 10L))).single()
        assertEquals(PushStatus.RATE_LIMIT, limited.status)
        assertEquals(17_000L, limited.retryAfterMs)
    }

    @Test fun duplicate409FailsForPauseButSucceedsForWatched() = runBlocking {
        Net.jsonTransport = { url, _, _ -> throw HttpError(409, url) }
        val ref = RemoteRef(TrackKind.MOVIE, TrackingIds(imdb = "tt1"), "title", "Film", 2020)
        val tracker = MdbListTracker("1.0")
        assertEquals(PushStatus.OK, tracker.push(auth, listOf(PushCommand.Watched(ref, MediaKey.MOVIE, 10L))).single().status)
        val pause = tracker.push(auth, listOf(PushCommand.Playback(ref, MediaKey.MOVIE, PlaybackSignal.PAUSE, 40, false))).single()
        assertEquals(PushStatus.INVALID, pause.status)
    }
}
```

Reset `Net.apiTransport` and `Net.jsonTransport` in `@After`.

- [ ] **Step 2: Run test to verify it fails**

Run: `$GRADLE -p "$PWD" testDebugUnitTest --tests "de.nova.player.MdbListTrackerTest" --console=plain`  
Expected: FAIL, provider interface does not exist.

- [ ] **Step 3: Implement provider contract, Retry-After and MDBList provider**

`Net`: add `val retryAfterSeconds: Long? = null` to `HttpError`; in `execute`, parse `Retry-After` as seconds or HTTP date and pass it. Do not change existing callers. Add hosts for MDBList already present.

`MdbListTracker`:

- Base `https://api.mdblist.com`. Auth: `Bearer` header for OAuth; `apikey` query for `MdbListKey` (own key only). Every error is converted to `TrackingApiException` or `PushOutcome`; no token in message.
- `pull`: GET `/sync/watched?limit=1000`, append `&cursor=<encoded>` while `pagination.next_cursor` is present and not seen before. Parse:
  - `movies[]` with `movie.ids/title/year` → `RemoteItem` kind MOVIE, `watched += MediaKey.MOVIE`, `watchedAt` epoch from `watched_at` or entry `watched_at`.
  - `episodes[]` with explicit `episode.season`, `episode.number`, nested `episode.show` (or `show`) → add key `(season, number)`.
  - `shows[]` and `seasons[]` only when they contain explicit nested episode numbers; never add a key from a show summary or `watched_episodes` count.
  - Group by primary ID (`mdblist`, then `imdb`, then `tmdb`, then `tvdb`), preserving title/ids. `remoteId = "mdblist:<primary>"`, bucket `"title"`.
  - GET `/sync/playback`: array; movie item → key `MOVIE`; show item requires explicit `episode.season`/`number` (if absent, ignore resume); percent = round(progress.coerceIn(0,100)); `paused_at` or `updated_at` epoch. Attach to matching item or create a resume-only item with IDs.
- `push`: keep command order. Group consecutive `Watched` (and separately `Unwatched`) with the same ref and action into one request:
  - Watched movie: `POST /sync/watched` body `{"movies":[{"ids":{...}}]}`.
  - Unwatched: `POST /sync/watched/remove` same shape.
  - Watched show/ANIME: `POST /sync/watched` body `{"shows":[{"ids":{...},"seasons":[{"number":S,"episodes":[{"number":E}]}]}]}`; for MAL keys (`season == null`) never occur for MDBList (resolver maps to SHOW S/E).
  - IDs filtered: movies `imdb,tmdb,trakt,mdblist,kitsu`; shows `imdb,tmdb,trakt,tvdb,mdblist`; never `mal`. If no accepted ID, return `INVALID`.
  - `Playback`: one request per command to `/v2/scrobble/{start|pause|stop}` with body:
    - movie `{"movie":{"ids":{...}},"progress":P,"app_name":"Nova","app_version":version}`
    - episode `{"show":{"ids":{...},"season":{"number":S,"episode":{"number":E}}},"progress":P,"app_name":"Nova","app_version":version}`.
    - percent coerce 0..100; send `stop` only when `command.signal == STOP`; never turn a pause into stop.
  - `Status`: MDBList has no list status → `INVALID` (manager never sends it to MDBList).
  - HTTP mapping: 409 on `Watched` or Playback `STOP` = OK/DUPLICATE; 409 on playback `START`/`PAUSE` = INVALID; 401 = AUTH; 429 = RATE_LIMIT with retryAfterMs; 404 = NOT_FOUND; other 4xx = INVALID; IOException/5xx = RETRY. All outcomes align with commands; a batched request outcome applies to all commands in that request.
- `search`: GET `/search/any?query=<q>&limit=10`; parse `search[]` items with `title`, `year`, `type`, `ids`; return RemoteItem with kind from type (movie→MOVIE, show→SHOW); bucket `title`; no watched/resume. There is no extra MAL-ID lookup in this first version; missing IDs stay unbound.

- [ ] **Step 4: Run test to verify it passes**

Run: `$GRADLE -p "$PWD" testDebugUnitTest --tests "de.nova.player.MdbListTrackerTest" --console=plain`  
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/de/nova/player/tracking/TrackerProvider.kt \
  app/src/main/java/de/nova/player/tracking/MdbListTracker.kt \
  app/src/main/java/de/nova/player/core/Net.kt \
  app/src/test/java/de/nova/player/MdbListTrackerTest.kt
git commit -m "feat: add mdblist tracking provider"
```

---

### Task 8: Simkl-Provider

**Files:**
- Create: `app/src/main/java/de/nova/player/tracking/SimklTracker.kt`
- Test: `app/src/test/java/de/nova/player/SimklTrackerTest.kt`

**Interfaces:**
- Produces `SimklTracker(clientId, appName = "Nova", appVersion, now)` implementing `TrackerProvider`; capabilities kinds `MOVIE, SHOW, ANIME`, status true, resume true.

- [ ] **Step 1: Write the failing test**

```kotlin
class SimklTrackerTest {
    private val tracker = SimklTracker("cid", appVersion = "1.0", now = { 10L })
    private val auth = TrackerAuth.Bearer("token")

    @Test fun everyRequestCarriesClientAppAndUserAgent() = runBlocking {
        val seen = mutableListOf<Pair<String, Map<String, String>>>()
        Net.apiTransport = { url, headers, _ ->
            seen += url to headers
            when {
                url.contains("/sync/all-items/") -> """{"movies":[],"shows":[]}"""
                else -> "[]"
            }
        }
        tracker.pull(auth)
        assertTrue(seen.isNotEmpty())
        for ((url, headers) in seen) {
            assertTrue(url.contains("client_id=cid"))
            assertTrue(url.contains("app-name=Nova"))
            assertTrue(url.contains("app-version=1.0"))
            assertEquals("Nova/1.0", headers["User-Agent"])
            assertEquals("Bearer token", headers["Authorization"])
        }
    }

    @Test fun statusAloneDoesNotMarkEpisodesAndAnimeUsesFlatAbsoluteNumbers() = runBlocking {
        Net.apiTransport = { url, _, _ ->
            when {
                url.contains("/sync/all-items/movies") -> """{"movies":[{"title":"Film","ids":{"imdb":"tt1","tmdb":1},"status":"completed"}]}"""
                url.contains("/sync/all-items/shows") -> """{"shows":[{"title":"Serie","ids":{"tvdb":22},"status":"completed","seasons":[{"number":1,"episodes":[{"number":1},{"number":2,"watched_at":"2026-01-02T00:00:00Z"}]}]}]}"""
                url.contains("/sync/all-items/anime") -> """{"anime":[{"title":"Anime","ids":{"mal":16498},"episodes":[{"number":3,"watched_at":"2026-01-03T00:00:00Z"}]}]}"""
                url.contains("/sync/playback") -> "[]"
                else -> error("unerwartet: $url")
            }
        }
        val snapshot = tracker.pull(auth)
        assertEquals(setOf(MediaKey.MOVIE), snapshot.items.first { it.ids.imdb == "tt1" }.watched)
        assertEquals(setOf(MediaKey(1, 2)), snapshot.items.first { it.ids.tvdb == 22 }.watched)
        val anime = snapshot.items.first { it.ids.mal == 16498 }
        assertEquals("mal:16498", anime.bucket)
        assertEquals(setOf(MediaKey(null, 3)), anime.watched)
        assertEquals(TrackKind.ANIME, anime.kind)
    }

    @Test fun animeHistoryUsesAnimeArrayAndFlatEpisodes() = runBlocking {
        var body = ""
        Net.jsonTransport = { url, _, json ->
            assertTrue(url.contains("/sync/history"))
            body = json
            "{}"
        }
        val ref = RemoteRef(TrackKind.ANIME, TrackingIds(mal = 25777), "mal:25777", "AoT", 2017)
        val out = tracker.push(auth, listOf(PushCommand.Watched(ref, MediaKey(null, 4), 10L))).single()
        assertEquals(PushStatus.OK, out.status)
        assertTrue(body.contains("\"anime\":["))
        assertTrue(body.contains("\"mal\":25777"))
        assertTrue(body.contains("\"episodes\":[{\"number\":4}]"))
        assertFalse(body.contains("\"seasons\""))
    }

    @Test fun showScrobbleHasSeasonAndAnimeScrobbleHasNativeEpisode() = runBlocking {
        val bodies = mutableListOf<String>()
        Net.jsonTransport = { url, _, json ->
            bodies += json
            "{}"
        }
        val show = RemoteRef(TrackKind.SHOW, TrackingIds(tvdb = 22), "title", "Serie", 2020)
        val anime = RemoteRef(TrackKind.ANIME, TrackingIds(mal = 16498), "mal:16498", "Anime", 2013)
        tracker.push(auth, listOf(
            PushCommand.Playback(show, MediaKey(1, 3), PlaybackSignal.PAUSE, 40, false),
            PushCommand.Playback(anime, MediaKey(null, 4), PlaybackSignal.STOP, 100, true)
        ))
        assertTrue(bodies[0].contains("\"show\""))
        assertTrue(bodies[0].contains("\"episode\":{\"season\":1,\"number\":3}"))
        assertTrue(bodies[1].contains("\"anime\""))
        assertTrue(bodies[1].contains("\"episode\":{\"number\":4}"))
    }

    @Test fun http409IsSuccessAndStatusUsesAddToList() = runBlocking {
        var paths = mutableListOf<String>()
        val bodies = mutableListOf<String>()
        Net.jsonTransport = { url, _, json ->
            paths += url.substringBefore("?").substringAfter("api.simkl.com")
            bodies += json
            if (url.contains("/scrobble/stop")) throw HttpError(409, "https://api.simkl.com/scrobble/stop")
            "{}"
        }
        val ref = RemoteRef(TrackKind.MOVIE, TrackingIds(imdb = "tt1"), "title", "Film", 2020)
        assertEquals(PushStatus.OK, tracker.push(auth, listOf(PushCommand.Playback(ref, MediaKey.MOVIE, PlaybackSignal.STOP, 100, true))).single().status)
        assertEquals(PushStatus.OK, tracker.push(auth, listOf(PushCommand.Status(ref, WatchStatus.WATCHING))).single().status)
        assertTrue(paths.any { it == "/sync/add-to-list" })
        assertTrue(bodies.any { it.contains("\"to\":\"watching\"") })
    }
}
```

Reset `Net.apiTransport` and `Net.jsonTransport` in `@After`.

- [ ] **Step 2: Run test to verify it fails**

Run: `$GRADLE -p "$PWD" testDebugUnitTest --tests "de.nova.player.SimklTrackerTest" --console=plain`  
Expected: FAIL, Simkl provider does not exist.

- [ ] **Step 3: Implement Simkl provider**

`SimklTracker`:

- Base `https://api.simkl.com`. Every request URL gets `client_id`, `app-name`, `app-version`; headers include `Authorization: Bearer ...`, `User-Agent: Nova/<version>`, `Accept: application/json`. Do not log the token. `app-name` and `app-version` use those exact hyphenated names.
- `pull`: GET `/sync/all-items/movies`, `/sync/all-items/shows`, `/sync/all-items/anime` in order, then `/sync/playback`. Follow documented pagination if the response contains a next page; stop on missing/seen cursor. Parse direct title objects and nested `movie`/`show`/`anime` objects. For movies, `status == completed` or `last_watched_at` marks `MediaKey.MOVIE`. For shows/anime, only explicit episode entries with a watched timestamp/flag count; `completed` alone adds no episode. Shows use nested `seasons[].episodes[]` keys `(season, number)`. Anime uses flat `episodes[]` keys `(null, number)`; anime item bucket `mal:<ids.mal>` and ids only `mal` when MAL exists, otherwise `simkl:<ids.simkl>` (unassigned by Nova). Map statuses `watching`, `completed`, `hold`/`on_hold`, `dropped`, `plantowatch`/`plan_to_watch` to `WatchStatus`. `/sync/playback` items: movie → MOVIE; show → explicit episode S/E; anime → flat number (`MediaKey(null, n)`); progress 0..100 round to Int; missing timestamps use 0. Ignore playback without an episode for a show/anime.
- `push`: group consecutive Watched (and separately Unwatched) by ref. Use `POST /sync/history` and `/sync/history/remove` JSON:
  - movie: `movies:[{"ids":{...},"watched_at":ISO}]` (Unwatched omits watched_at)
  - show: `shows:[{"ids":{...},"seasons":[{"number":S,"episodes":[{"number":E}]}]}]`
  - anime: `anime:[{"ids":{"mal":id},"episodes":[{"number":N}]}]` (flat; no `seasons`)
  - accepted IDs: `imdb`, `tmdb`, `tvdb`, `mal`, `kitsu`; send `ids` integers/strings exactly as given; never invent a Simkl ID.
  - Status: `POST /sync/add-to-list` with one item in `movies`/`shows`/`anime` and `"to"` mapped: WATCHING→`watching`, COMPLETED→`completed`, ON_HOLD→`hold`, DROPPED→`dropped`, PLAN_TO_WATCH→`plantowatch`. `"to"` sits inside each item if the endpoint requires per-item (send per-item `to`). Never chain add-to-list after history.
  - Playback: `POST /scrobble/start|pause|stop`; body `{"progress":P,"movie":{"ids":...}}` or `{"progress":P,"show":{"ids":...,"title":...,"year":...},"episode":{"season":S,"number":E}}` or `{"progress":P,"anime":{"ids":{"mal":...}},"episode":{"number":N}}`. `STOP` only for STOP signal. 409 = OK; 401 AUTH; 429 RATE_LIMIT with Retry-After; 400/404 INVALID/NOT_FOUND; 5xx/network RETRY.
- `search`: GET `/search/{movie|show|anime}?q=<q>&limit=10&extended=full` (use `/search/show` for SHOW; `/search/anime` for ANIME); map returned title objects to RemoteItems. If search shape lacks IDs, return empty; never fabricate IDs.

- [ ] **Step 4: Run test to verify it passes**

Run: `$GRADLE -p "$PWD" testDebugUnitTest --tests "de.nova.player.SimklTrackerTest" --console=plain`  
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/de/nova/player/tracking/SimklTracker.kt \
  app/src/test/java/de/nova/player/SimklTrackerTest.kt
git commit -m "feat: add simkl tracking provider"
```

---

### Task 9: MAL-Provider und PUT/DELETE im Netz

**Files:**
- Create: `app/src/main/java/de/nova/player/tracking/MalTracker.kt`
- Modify: `app/src/main/java/de/nova/player/core/Net.kt` (PUT/DELETE via `apiSend`)
- Test: `app/src/test/java/de/nova/player/MalTrackerTest.kt`

**Interfaces:**
- Produces `Net.apiSend(method: String, url: String, headers: Map<String, String> = emptyMap(), form: Map<String, String>? = null): String` and test seam `Net.apiSendTransport: (suspend (method, url, headers, form) -> String)?`.
- Produces `MalTracker(now: () -> Long = System::currentTimeMillis, throttle: suspend () -> Unit = { delay(1100) })` implementing `TrackerProvider`; capabilities kinds `ANIME`, status true, resume false.
- Produces `MalTracker` companion object function `contiguousPrefix(watched: Set<MediaKey>): Int` (highest K such that `MediaKey(null, 1..K)` are all present).

- [ ] **Step 1: Write the failing test**

```kotlin
class MalTrackerTest {
    private val tracker = MalTracker(now = { 10L }, throttle = {})
    private val auth = TrackerAuth.Bearer("mal-token")

    @Test fun pullFollowsNextPagesAndExpandsCountToPrefix() = runBlocking {
        val urls = mutableListOf<String>()
        Net.apiTransport = { url, _, _ ->
            urls += url
            if (!url.contains("offset=1000")) {
                """{"data":[{"node":{"id":16498,"title":"Anime","main_picture":{"medium":"p"}},"list_status":{"status":"watching","num_episodes_watched":3}}],"paging":{"next":"https://api.myanimelist.net/v2/users/@me/animelist?fields=list_status&limit=1000&offset=1000"}}"""
            } else {
                """{"data":[{"node":{"id":2,"title":"Zwei"},"list_status":{"status":"completed","num_episodes_watched":0}}],"paging":{}}"""
            }
        }
        val snap = tracker.pull(auth)
        assertEquals(2, urls.size)
        assertTrue(urls.first().contains("fields=list_status"))
        val item = snap.items.single()
        assertEquals("mal:16498", item.bucket)
        assertEquals(setOf(MediaKey(null, 1), MediaKey(null, 2), MediaKey(null, 3)), item.watched)
        assertEquals(WatchStatus.WATCHING, item.status)
        assertTrue(item.resume.isEmpty())
    }

    @Test fun watchedUsesPutFormFieldAndUnwatchDeletes() = runBlocking {
        val calls = mutableListOf<Triple<String, String, Map<String, String>>>()
        Net.apiSendTransport = { method, url, _, form ->
            calls += Triple(method, url, form.orEmpty())
            """{"status":"watching","num_episodes_watched":5}"""
        }
        val ref = RemoteRef(TrackKind.ANIME, TrackingIds(mal = 16498), "mal:16498", "Anime", 2013)
        val outcomes = tracker.push(auth, listOf(
            PushCommand.Watched(ref, MediaKey(null, 5), 10L, count = 5),
            PushCommand.Unwatched(ref, MediaKey(null, 1)),
            PushCommand.Status(ref, WatchStatus.COMPLETED)
        ))
        assertTrue(outcomes.all { it.status == PushStatus.OK })
        assertEquals("PUT", calls[0].first)
        assertEquals("num_watched_episodes", calls[0].third.entries.single().key)
        assertEquals("5", calls[0].third["num_watched_episodes"])
        assertEquals("DELETE", calls[1].first)
        assertEquals("completed", calls[2].third["status"])
        assertTrue(calls.all { it.second == "https://api.myanimelist.net/v2/anime/16498/my_list_status" })
    }

    @Test fun malRejectsNonAnimeAndHasNoResumeCommands() = runBlocking {
        val ref = RemoteRef(TrackKind.SHOW, TrackingIds(tvdb = 22), "title", "Serie", 2020)
        assertTrue(tracker.push(auth, listOf(PushCommand.Watched(ref, MediaKey(1, 1), 1L))).single().status == PushStatus.INVALID)
        assertEquals(2, MalTracker.contiguousPrefix(setOf(MediaKey(null, 1), MediaKey(null, 2), MediaKey(null, 4))))
        assertEquals(0, MalTracker.contiguousPrefix(setOf(MediaKey(null, 2))))
        assertTrue(tracker.push(auth, listOf(PushCommand.Playback(ref, MediaKey(null, 1), PlaybackSignal.PAUSE, 30, false))).single().status == PushStatus.INVALID)
    }

    @Test fun rateLimitAnd401MapToOutcomes() = runBlocking {
        Net.apiSendTransport = { _, _, _, _ -> throw HttpError(401, "https://api.myanimelist.net/v2/anime/1/my_list_status") }
        val ref = RemoteRef(TrackKind.ANIME, TrackingIds(mal = 1), "mal:1", "A", 2020)
        assertEquals(PushStatus.AUTH, tracker.push(auth, listOf(PushCommand.Watched(ref, MediaKey(null, 1), 1L))).single().status)
        Net.apiSendTransport = { _, _, _, _ -> throw HttpError(429, "https://api.myanimelist.net/v2/anime/1/my_list_status", 12L) }
        val limited = tracker.push(auth, listOf(PushCommand.Watched(ref, MediaKey(null, 1), 1L))).single()
        assertEquals(PushStatus.RATE_LIMIT, limited.status)
        assertEquals(12_000L, limited.retryAfterMs)
    }
}
```

Reset both seams in `@After`.

- [ ] **Step 2: Run test to verify it fails**

Run: `$GRADLE -p "$PWD" testDebugUnitTest --tests "de.nova.player.MalTrackerTest" --console=plain`  
Expected: FAIL, MAL provider and `apiSend` do not exist.

- [ ] **Step 3: Implement `apiSend` and MAL provider**

`Net.apiSend`: if `apiSendTransport != null`, call it and return its value. Otherwise build an OkHttp request with method PUT/POST/DELETE; add form body for PUT/POST when `form != null` (`application/x-www-form-urlencoded`), add headers and `User-Agent`, use `execute`, and throw `HttpError` as other API methods do. Do not route PUT/DELETE through `apiTransport` so existing tests stay unchanged. Trace safe hosts already include MAL.

`MalTracker`:

- Base `https://api.myanimelist.net/v2`. Headers: `Authorization: Bearer ...`, `Accept: application/json`. Call `throttle()` before every request (default delay 1100 ms). Never log/return the token.
- `pull`: GET `/users/@me/animelist?fields=list_status&limit=1000`; follow `paging.next` absolute URLs until absent/seen (up to 10,000 pages guard). For each `data[]`: `node.id`, title, `list_status.status`, `list_status.num_episodes_watched`. Map statuses `watching→WATCHING`, `completed→COMPLETED`, `on_hold→ON_HOLD`, `dropped→DROPPED`, `plan_to_watch→PLAN_TO_WATCH`. Skip entries with `num_episodes_watched <= 0`; otherwise add `MediaKey(null, 1..N)`, cap at 100000 for bad data. `remoteId = "mal:<id>"`, bucket `mal:<id>`, kind ANIME, ids only mal. Watch timestamps unknown → use 0 values or leave empty. No resume.
- `push`: process commands in order, one request per command; only consecutive `Watched` commands for the same ref may be combined by max `count`:
  - Reject non-ANIME or refs without `mal` as INVALID. Reject Playback as INVALID (MAL has no pause position).
  - `Watched`: count = `command.count ?: command.key.number`; if <=0 INVALID. PUT `/anime/{malId}/my_list_status` form `num_watched_episodes=<count>`. Response parse `num_episodes_watched` for sanity; 200 OK.
  - `Unwatched`: DELETE `/anime/{malId}/my_list_status`; 200/204 OK; 404 NOT_FOUND.
  - `Status`: PUT same path form `status=<wire>`; wire names are `watching`, `completed`, `on_hold`, `dropped`, `plan_to_watch`.
  - Map 200/201/204 OK; 401 AUTH; 429 RATE_LIMIT with retry; 403 RETRY (possible throttling); 404 NOT_FOUND; 400/422 INVALID; 5xx/IOException RETRY.
- `search`: GET `/anime?q=<q>&limit=10&fields=id,title,main_picture,alternative_titles`; return RemoteItems kind ANIME, bucket `mal:<id>`, ids only mal; no watched/resume/status. Return empty on non-2xx after mapping errors via exception.
- `contiguousPrefix`: sort episode keys with null season, count consecutive from 1; ignore any other keys.

- [ ] **Step 4: Run test to verify it passes**

Run: `$GRADLE -p "$PWD" testDebugUnitTest --tests "de.nova.player.MalTrackerTest" --console=plain`  
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/de/nova/player/tracking/MalTracker.kt \
  app/src/main/java/de/nova/player/core/Net.kt \
  app/src/test/java/de/nova/player/MalTrackerTest.kt
git commit -m "feat: add mal tracking provider"
```

---

### Task 10: Abgleichsmanager, Konflikte und manuelles Binden

**Files:**
- Create: `app/src/main/java/de/nova/player/tracking/TrackingManager.kt`
- Test: `app/src/test/java/de/nova/player/TrackingManagerTest.kt`

**Interfaces:**
- Consumes `TrackingStore` from Task 2. The manager uses: `bindings(profile)`, `putBinding`, `remote(profile, service)`, `saveRemote`, `baseline`, `saveBaseline`, `saveResume`, `resumePercent`, `consumeResume`, `enqueue`, `pending(profile, service)`, `updateOutbox`, `saveConflict`, `conflict`, `resolveConflict`, `saveServiceReport`, `reports`, `clearService`.
- Produces `TrackingLibraryPort` with suspend `progress(profile): List<ProgressEntry>`, suspend `watchlist(profile): List<WatchEntry>`, suspend `saveRemote(profile, entries)`, suspend `removeRemote(profile, keys)`.
- Produces `LibraryTrackingPort(libraryFor: (String) -> LibraryStore)` implementing that port with `WriteSource.REMOTE`.
- Produces `TrackingManager(configForProfile, store, providers, auth, resolver, libraryPort, now, newId)` with:
  - `sync(profile): TrackingReport`
  - `applyRemoteToEpisodes(profile, titleKey, kind, title, source, episodes: List<Episode>): Int`
  - `searchForBinding(profile, service, query, kind): List<RemoteItem>`
  - `bindManually(profile, service, titleKey, kind, title, source, remote: RemoteItem)`
  - `resolveConflict(profile, conflictId, chooseLocal: Boolean)`
  - `resumePercent(profile, episodeKey): Int?` and `consumeResume(profile, episodeKey)`.
- All `TrackingManager` methods are `suspend`.
- Produces `TrackingReport` persistence through `ServiceReport` per service; no tokens in errors.

- [ ] **Step 1: Write the failing test**

```kotlin
class TrackingManagerTest {
    private class Tokens : TrackingTokenStore {
        override suspend fun load(profile: String, service: TrackingService) =
            StoredTokens("access-${service.name}", "refresh", Long.MAX_VALUE)
        override suspend fun save(profile: String, service: TrackingService, tokens: StoredTokens) = Unit
        override suspend fun clear(profile: String, service: TrackingService) = Unit
        override suspend fun loadMdbListKey(profile: String): String? = "own-key"
        override suspend fun saveMdbListKey(profile: String, key: String) = Unit
    }

    private class Provider(override val service: TrackingService) : TrackerProvider {
        override val capabilities = TrackerCapabilities(setOf(TrackKind.MOVIE, TrackKind.SHOW, TrackKind.ANIME), true, true)
        var snapshot = RemoteSnapshot(service, emptyList(), 0L)
        var pullError: Throwable? = null
        val pulled = mutableListOf<TrackerAuth>()
        val pushed = mutableListOf<PushCommand>()
        override suspend fun pull(auth: TrackerAuth): RemoteSnapshot {
            pulled += auth
            pullError?.let { throw it }
            return snapshot
        }
        override suspend fun push(auth: TrackerAuth, commands: List<PushCommand>): List<PushOutcome> {
            pushed += commands
            return commands.map { PushOutcome(PushStatus.OK) }
        }
        override suspend fun search(auth: TrackerAuth, query: String, kind: TrackKind) = emptyList<RemoteItem>()
    }

    private class ProgressPort(initial: List<ProgressEntry>) : TrackingLibraryPort {
        var progress = initial
        val saved = mutableListOf<ProgressEntry>()
        val removed = mutableListOf<String>()
        override suspend fun progress(profile: String) = progress
        override suspend fun watchlist(profile: String) = emptyList<WatchEntry>()
        override suspend fun saveRemote(profile: String, entries: List<ProgressEntry>) {
            saved += entries
            progress = progress.filterNot { old -> entries.any { it.key == old.key } } + entries
        }
        override suspend fun removeRemote(profile: String, keys: Set<String>) {
            removed += keys
            progress = progress.filterNot { it.key in keys }
        }
    }

    private class MemoryStore : TrackingStore {
        val bindings = mutableListOf<TrackingBinding>()
        val remotes = mutableMapOf<TrackingService, RemoteSnapshot>()
        val baselines = mutableMapOf<String, TrackingState>()
        val outbox = mutableListOf<TrackingOutboxRow>()
        val conflicts = mutableListOf<TrackingConflict>()
        val reports = mutableListOf<ServiceReport>()
        private var nextId = 1L

        override fun bindingFlow(profile: String) = flowOf(bindings.filter { it.profile == profile })
        override suspend fun bindings(profile: String) = bindings.filter { it.profile == profile }
        override suspend fun putBinding(binding: TrackingBinding) {
            bindings.removeAll { it.profile == binding.profile && it.titleKey == binding.titleKey && it.service == binding.service && it.bucket == binding.bucket }
            bindings += binding
        }
        override suspend fun deleteBinding(profile: String, titleKey: String, service: TrackingService, bucket: String) {
            bindings.removeAll { it.profile == profile && it.titleKey == titleKey && it.service == service && it.bucket == bucket }
        }
        override suspend fun remote(profile: String, service: TrackingService) = remotes[service]
        override suspend fun saveRemote(profile: String, snapshot: RemoteSnapshot) { remotes[snapshot.service] = snapshot }
        override suspend fun baseline(profile: String, titleKey: String, service: TrackingService, bucket: String) =
            baselines["$profile|$titleKey|${service.name}|$bucket"] ?: TrackingState()
        override suspend fun saveBaseline(profile: String, titleKey: String, service: TrackingService, bucket: String, state: TrackingState) {
            baselines["$profile|$titleKey|${service.name}|$bucket"] = state
        }
        override suspend fun saveResume(profile: String, episodeKey: String, service: TrackingService, percent: Int, at: Long) = Unit
        override suspend fun resumePercent(profile: String, episodeKey: String): Int? = null
        override suspend fun consumeResume(profile: String, episodeKey: String) = Unit
        override suspend fun enqueue(profile: String, plan: TrackingPlan, intent: TrackingIntent): Boolean {
            val scope = if (intent.kind == Kind.ANIME) MediaScope.ANIME else MediaScope.VIDEO
            val targets = plan.targets(scope)
            targets.forEach { service ->
                outbox += TrackingOutboxRow(nextId++, profile, service, intent, OutboxState.PENDING, 0, 0L, null)
            }
            return targets.isNotEmpty()
        }
        override suspend fun pending(profile: String, service: TrackingService) =
            outbox.filter { it.profile == profile && it.service == service && it.state == OutboxState.PENDING }
        override suspend fun updateOutbox(id: Long, state: OutboxState, nextAttemptAt: Long, lastError: String?) {
            val index = outbox.indexOfFirst { it.id == id }
            if (index >= 0) outbox[index] = outbox[index].copy(
                state = state,
                attempts = if (state == OutboxState.PENDING) outbox[index].attempts + 1 else outbox[index].attempts,
                nextAttemptAt = nextAttemptAt,
                lastError = lastError
            )
        }
        override fun pendingCount(profile: String) = flowOf(outbox.count { it.profile == profile && it.state == OutboxState.PENDING })
        override suspend fun saveConflict(profile: String, conflict: TrackingConflict): Long {
            val id = nextId++
            conflicts += conflict.copy(id = id)
            return id
        }
        override fun conflicts(profile: String) = flowOf(conflicts.toList())
        override suspend fun conflict(profile: String, id: Long) = conflicts.firstOrNull { it.id == id }
        override suspend fun resolveConflict(profile: String, id: Long, resolvedAt: Long) {
            val index = conflicts.indexOfFirst { it.id == id }
            if (index >= 0) conflicts[index] = conflicts[index].copy(resolvedAt = resolvedAt)
        }
        override suspend fun saveServiceReport(profile: String, report: ServiceReport) { reports += report }
        override fun reports(profile: String) = flowOf(reports.toList())
        override suspend fun clearService(profile: String, service: TrackingService) = Unit
    }

    private class Lookup : TrackingMediaLookup {
        override suspend fun metadata(kind: Kind, titleUrl: String, title: String, source: SourceId) =
            TitleMetadata(titleUrl, "Show", 2020, kind, source, "tt1",
                ExternalIds(imdb = "tt1", tmdb = 1, tvdb = 22), MetadataStatus.FILLED,
                MetadataOrigin.MDBLIST, 1L, null, null)
        override suspend fun malEpisode(titleUrl: String, source: SourceId, malId: Int, season: Int, number: Int) =
            MappedMalEpisode(malId, number, number, season, number, false)
        override suspend fun absoluteEpisode(titleUrl: String, source: SourceId, season: Int, number: Int) = number
        override suspend fun skipEpisodes(absolute: Int, tmdbId: Int?, tvdbId: Int?) =
            MappedSkipEpisodes(ServiceEpisode(1, absolute), ServiceEpisode(1, absolute))
    }

    private fun entry() = ProgressEntry(
        key = "ep-1", title = "Folge 1", showTitle = "Show", url = "/show/staffel-1/episode-1",
        source = SourceId.ANIWORLD.name, kind = Kind.SERIES.name, season = 1, number = 1,
        positionMs = 1_000L, durationMs = 100_000L
    )

    private fun snapshot(service: TrackingService, watched: Set<MediaKey>) =
        RemoteSnapshot(service, listOf(RemoteItem(
            remoteId = "simkl:1", kind = TrackKind.SHOW, ids = TrackingIds(imdb = "tt1", tmdb = 1, tvdb = 22),
            title = "Show", watched = watched
        )), 1L)

    private fun manager(config: TrackingConfig, store: MemoryStore, providers: List<Provider>, library: ProgressPort): TrackingManager =
        TrackingManager(
            configForProfile = { config }, store = store, providers = providers.associateBy { it.service },
            auth = TrackingAuthManager(Tokens(), emptyMap(), now = { 0L }),
            resolver = TrackingResolver(Lookup()), libraryPort = library, now = { 1_000L }, newId = { "id" }
        )

    private fun plan() = TrackingPlan(
        active = true,
        importSource = mapOf(MediaScope.VIDEO to TrackingService.SIMKL, MediaScope.ANIME to TrackingService.SIMKL),
        pushTargets = mapOf(MediaScope.VIDEO to setOf(TrackingService.SIMKL), MediaScope.ANIME to setOf(TrackingService.SIMKL))
    )

    @Test fun disabledTrackingMakesNoProviderCalls() = runBlocking {
        val source = Provider(TrackingService.SIMKL)
        val store = MemoryStore(); val library = ProgressPort(listOf(entry()))
        val report = manager(TrackingConfig(enabled = false, connected = setOf(TrackingService.SIMKL), importService = TrackingService.SIMKL), store, listOf(source), library).sync("p")
        assertTrue(source.pulled.isEmpty())
        assertTrue(source.pushed.isEmpty())
        assertTrue(report.services.isEmpty())
    }

    @Test fun remoteWatchIsSavedWithoutOutboxEcho() = runBlocking {
        val source = Provider(TrackingService.SIMKL).apply { snapshot = snapshot(TrackingService.SIMKL, setOf(MediaKey(1, 1))) }
        val store = MemoryStore(); val library = ProgressPort(listOf(entry()))
        val report = manager(TrackingConfig(true, setOf(TrackingService.SIMKL), TrackingService.SIMKL), store, listOf(source), library).sync("p")
        assertEquals(1, library.saved.size)
        assertTrue(library.saved.single().finished)
        assertTrue(source.pushed.isEmpty())
        assertEquals(1, store.bindings.size)
        assertTrue(report.services.single().ok)
    }

    @Test fun remoteWatchForUnknownEpisodeDoesNotCreateProgress() = runBlocking {
        val source = Provider(TrackingService.SIMKL).apply { snapshot = snapshot(TrackingService.SIMKL, setOf(MediaKey(9, 9))) }
        val store = MemoryStore(); val library = ProgressPort(listOf(entry()))
        val report = manager(TrackingConfig(true, setOf(TrackingService.SIMKL), TrackingService.SIMKL), store, listOf(source), library).sync("p")
        assertTrue(library.saved.isEmpty())
        assertTrue(source.pushed.isEmpty())
        assertEquals(1, report.unassigned)
    }

    @Test fun targetFailureDoesNotBlockSourcePush() = runBlocking {
        val source = Provider(TrackingService.SIMKL)
        val target = Provider(TrackingService.MDBLIST).apply { pullError = TrackingApiException(500, null, "down") }
        val store = MemoryStore(); val library = ProgressPort(listOf(entry()))
        val config = TrackingConfig(true, setOf(TrackingService.SIMKL, TrackingService.MDBLIST), TrackingService.SIMKL, parallelEnabled = true, parallelTargets = setOf(TrackingService.MDBLIST))
        val intent = TrackingIntent.Watch("/show", Kind.SERIES, "Show", SourceId.ANIWORLD, 1, 1, "ep-1", "w1", 100L)
        assertTrue(store.enqueue("p", TrackingSelection.plan(config), intent))
        val report = manager(config, store, listOf(source, target), library).sync("p")
        assertTrue(source.pushed.any { it is PushCommand.Watched })
        assertTrue(target.pushed.isEmpty())
        assertTrue(store.pending("p", TrackingService.MDBLIST).isNotEmpty())
        assertTrue(report.services.any { !it.ok })
    }

    @Test fun sourcePullFailureSkipsSourceWritesButKeepsOutbox() = runBlocking {
        val source = Provider(TrackingService.SIMKL).apply { pullError = TrackingApiException(500, null, "down") }
        val store = MemoryStore(); val library = ProgressPort(listOf(entry()))
        val intent = TrackingIntent.Watch("/show", Kind.SERIES, "Show", SourceId.ANIWORLD, 1, 1, "ep-1", "w1", 100L)
        assertTrue(store.enqueue("p", plan(), intent))
        manager(TrackingConfig(true, setOf(TrackingService.SIMKL), TrackingService.SIMKL), store, listOf(source), library).sync("p")
        assertTrue(source.pushed.isEmpty())
        assertTrue(store.pending("p", TrackingService.SIMKL).isNotEmpty())
    }
}
```

Further manager tests that must exist in the same file before commit: `pendingOutboxIsResolvedPushedAndNotDuplicated` (second sync sends no new command), `twoAnimeBucketsStaySeparate` (S1E1 untouched when only `mal:2` is watched remotely), `conflictResolveLocalQueuesPushAndRemoteAppliesWithoutEcho`, and `malPushReceivesContiguousPrefixCount` (local 1,2,4 → `PushCommand.Watched.count == 2`). Each uses the same fakes and asserts exact command counts, not comments.

- [ ] **Step 2: Run test to verify it fails**

Run: `$GRADLE -p "$PWD" testDebugUnitTest --tests "de.nova.player.TrackingManagerTest" --console=plain`  
Expected: FAIL, manager classes do not exist.

- [ ] **Step 3: Implement `TrackingManager`**

Algorithm for `sync(profile)`:

1. `config = configForProfile(profile)`; `plan = TrackingSelection.plan(config)`; return `TrackingReport(now)` with no calls if `!plan.active`.
2. Services = distinct import sources in both scopes plus push targets. For each service:
   - Get auth via `auth.auth(profile, service)`. If null: report error "Nicht verbunden" and skip service.
   - Pull with provider. On `TrackingApiException(401)` call `auth.refresh(profile, service)` once and retry. On success save `store.saveRemote(profile, snapshot)`. On failure record failure and mark service unavailable for this run. Source failure also blocks pushes to that source.
3. For each service that is an import source for at least one scope:
   - Load bindings for profile matching service and cached remote items. If no binding exists, match remote items to local titles by exact IDs using resolver titles for local progress/watchlist; save auto bindings (`manual=false`, numbering derived from keys: `ANIME_ABSOLUTE` if kind ANIME and key season null, else `STANDARD`).
   - For each remote item with a binding: build remote state for the binding bucket using remote watched/resume/status. Build local state from local `ProgressEntry` finished flags mapped through the resolver to that binding's bucket and keys. Use baseline state. Run `TrackingMerge.merge`.
   - Apply remote wins via library port (`saveRemote` for watched, `removeRemote` for unwatched) and save remote resume rows for local episode keys when remote resume wins. Save conflicts via store: convert `ConflictSpec` to `TrackingConflict` with `field.name`, serialized local/remote values, and dedupe open conflicts for same profile/service/titleKey/bucket/key/field. Save `nextBase`.
   - For merge push changes: enqueue corresponding intents only for that source service (use a single-service `TrackingPlan` whose `pushTargets` has only this service for the intent's scope, never the parallel targets), and only if no equivalent pending intent exists; use helper `intentFor(change)`. Parallel targets are handled only in step 4 or by rows already in the outbox.
   - Never apply remote data to unknown local episodes; count such remote entries as `unassigned`.
4. For each parallel target:
   - Auto-bind local progress/watchlist titles to target remote items by exact resolver IDs when no binding exists (same rules as step 3; never overwrite manual bindings).
   - For each parallel target binding, build local state, target state, baseline and run `TrackingMerge.mergeTarget`.
   - Save conflicts. Push safe `PushChange`s as commands (Watched/Unwatched/Status; resume as Playback PAUSE unless rounded percent is 0; use provider coordinate and resolve local target; never send a conflicted field). Skip a `PushChange` when an equivalent PENDING outbox row for that service and intent already exists; that row is sent in step 5 with the same target-safety check. If all pushes for that target binding succeed (or are deferred to the outbox), save baseline = `mergeTarget` result `nextBase` (accepted local fields, old base for conflicted fields). If any fails, leave old baseline and mark report failed; do not touch source. A binding with no pushes and no conflicts saves `nextBase` directly.
5. Drain outbox per service sequentially:
   - For each row in `PENDING` with `nextAttemptAt <= now`: if service is no longer an allowed target for the intent's scope, set SKIPPED. If service unavailable, leave PENDING.
   - Load plan targets; reject if not allowed.
   - Resolve title via `resolver.resolveTitle`; `resolver.target(title, service, season, number)`; if null set NEEDS_BINDING with error "Zuordnung fehlt".
   - Check capabilities first: if `Playback` and provider `capabilities.resume` is false, or `Status` and `capabilities.status` is false, set SKIPPED and continue.
  - Convert intent to PushCommand: Watch → Watched; Unwatch → Unwatched; Playback → Playback (START/PAUSE/STOP preserved); Status → Status. For MAL, any Watched/Unwatched must use `count = contiguousPrefix` from local/merged watched state for that MAL bucket; for Unwatched with prefix 0 → Unwatched, else Watched(count=prefix).
   - Before pushing watched/unwatched to a target, use the target snapshot pulled in step 2/3; if no fresh snapshot or target changed since baseline and differs, do not overwrite and record conflict. For source, fresh snapshot exists; checks already handled by merge; outbox intent still only sends if no conflict blocks its key.
   - Call provider.push once per row or grouped; map outcome:
     - OK/DUPLICATE → SENT; update the baseline field for the pushed key and field to the pushed value (for source local pushes and resolved conflicts). On AUTH call `auth.refresh` once and retry once, then FAILED with "Anmeldung erneuern".
     - RATE_LIMIT → PENDING, nextAttemptAt = now + retryAfterMs ?: 5 min, attempts+1.
     - RETRY → PENDING, nextAttemptAt = now + `retryDelayMs(attempts)`, attempts+1.
     - NOT_FOUND/INVALID → FAILED (no endless retry), error short text; if missing identity → NEEDS_BINDING.
   - Save service report counts. Do not include tokens in errors; strip query strings from messages.
6. Update bindings for manual binds; never overwrite manual bindings automatically.
7. Return aggregate `TrackingReport` with one `ServiceReport` per service and unassigned count. Save each `ServiceReport` via store.

`applyRemoteToEpisodes`:

- If config/plan inactive or no cached remote snapshot, return 0.
- Resolve each episode to remote target keys via resolver, match cached remote items for the import source only (never parallel targets), applying watched/resume only for matching bindings; for watched build finished `ProgressEntry` with remote watchedAt (or now) and save through `libraryPort.saveRemote`; do not overwrite local newer unfinished progress; for resume, store percent only if local entry is absent or below `MIN_PROGRESS_MS` and percent > 0 and < 94. Use `store.saveResume(profile, episode.url, service, percent, now)`. Return number of local entries changed. No outbox rows.
- If remote item has no explicit episode and only a show summary/status, apply nothing.

`bindManually`: verify service target capability for kind, require remote ids/bucket; resolve local title; upsert binding with `manual=true`, `remoteId=remote.remoteId`, `numbering` from remote keys; do not delete baselines. `searchForBinding` checks plan service/kind capability and calls provider.search with auth; returns empty without auth.

`resolveConflict(profile, conflictId, chooseLocal)`: load conflict record. If chooseLocal, enqueue the matching intent (Watch/Unwatch for WATCHED, Playback with PAUSE for RESUME and a percent, Status for STATUS) with a new event id using a single-service plan for the conflict's service only (not parallel targets), mark the conflict resolved, and leave that baseline field unchanged until the push succeeds (the outbox OK handler updates the baseline field to the pushed value). If remote, apply the remote value via the library port, update the baseline field to the remote value, and mark resolved. No outbox for the remote choice.

`TrackingRepository` implements `TrackingStore`; `LibraryTrackingPort` wraps `LibraryStore` and calls `saveProgress(entries, REMOTE)` / `removeProgress(keys, REMOTE)`.

- [ ] **Step 4: Run tests to verify they pass**

Run: `$GRADLE -p "$PWD" testDebugUnitTest --tests "de.nova.player.TrackingManagerTest" --console=plain`  
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/de/nova/player/tracking/TrackingManager.kt \
  app/src/main/java/de/nova/player/tracking/TrackingRepository.kt \
  app/src/test/java/de/nova/player/TrackingManagerTest.kt
git commit -m "feat: orchestrate tracking sync and conflicts"
```

---

### Task 11: Worker, Scheduler und Verdrahtung in `NovaApp`

**Files:**
- Create: `app/src/main/java/de/nova/player/work/TrackingWorker.kt`
- Create: `app/src/main/java/de/nova/player/tracking/TrackingCoordinator.kt`
- Modify: `app/src/main/java/de/nova/player/NovaApp.kt`
- Modify: `app/src/main/java/de/nova/player/tracking/TrackingModels.kt` (Ruling R16: add `autoSync: Boolean = true` to `TrackingConfig`)
- Modify: `app/src/main/java/de/nova/player/data/SettingsStore.kt` (Ruling R16: populate `autoSync` in `trackingConfigFrom` and `Settings.trackingConfig`)
- Test: `app/src/test/java/de/nova/player/TrackingWorkTest.kt`

**Interfaces:**
- Produces `TrackingWorkPolicy.shouldSync(trackingEnabled: Boolean, autoSync: Boolean, plan: TrackingPlan): Boolean`, `shouldSchedule(enabled, autoSync, plan)`, `decision(enabled, autoSync, plan): TrackingWorkDecision` (`CANCEL`, `MANUAL_ONLY`, `SCHEDULE`), and `decision(configs: List<TrackingConfig>): TrackingWorkDecision` (SCHEDULE if any profile is SCHEDULE, else CANCEL if all CANCEL, else MANUAL_ONLY).
- Produces `TrackingScheduler.sync(context, configs: List<TrackingConfig>, workManager: WorkManager? = null)` and `TrackingScheduler.requestSync(context)`; scheduler uses `TrackingWorkPolicy.decision(configs)` where SCHEDULE wins if any profile has SCHEDULE, CANCEL only if all are CANCEL, otherwise MANUAL_ONLY.
- Produces `TrackingCoordinator` with exact methods used by UI/Detail/Player: `suspend fun config(profile): TrackingConfig`, `suspend fun plan(profile): TrackingPlan`, `bindingFlow(profile): Flow<List<TrackingBinding>>`, `conflicts(profile): Flow<List<TrackingConflict>>`, `reports(profile): Flow<List<ServiceReport>>`, `pendingCount(profile): Flow<Int>`, `sync(profile): TrackingReport`, `syncNow(profile): TrackingReport`, `search(service, query, kind): List<RemoteItem>`, `bind(profile, service, titleKey, kind, title, source, remote: RemoteItem): Boolean`, `applyRemoteToEpisodes(profile, titleKey, kind, title, source, episodes: List<Episode>): Int`, `resolveConflict(profile, conflictId: Long, chooseLocal: Boolean)`, `resumePercent(profile, episodeKey): Int?`, `consumeResume(profile, episodeKey)`, `disconnect(profile, service)`, `copyMdbListOAuth(profile): Boolean`, `saveMdbListKey(profile, key)`, `serviceConfigured(service): Boolean`, `connected(profile, service): Boolean`, `startSimklDevice(): SimklOAuth.DeviceCode?`, `pollSimkl(deviceCode, interval): SimklOAuth.PollResult?`, `saveSimklTokens(profile, tokens: SimklOAuth.Tokens)`, `startMdbListDevice(): MdbListOAuth.DeviceCode?`, `pollMdbList(deviceCode, interval): MdbListOAuth.PollResult?`, `saveMdbListTokens(profile, tokens: MdbListOAuth.Tokens)`, `startMalAuth(profile): MalAuthRequest?`, `completeMalAuth(profile, pasted): Boolean`. Every method is `suspend` except `bindingFlow`, `conflicts`, `reports`, `pendingCount`, and `serviceConfigured`. The UI uses `settings.trackingConnectedServices` for the connected display.
- `NovaApp` exposes `lateinit var tracking: TrackingCoordinator` and `lateinit var trackingRecorder: TrackingRecorder` and wires `TrackingRepository`, `TrackingAuthManager`, providers, resolver lookup, manager, recorder, scheduler. `LibraryStore` in `libraryFor` receives a callback that launches `trackingRecorder.onLibraryChange(profile, change)` in app scope.

- [ ] **Step 1: Write the failing test**

```kotlin
class TrackingWorkTest {
    @Test fun trackingOffNeverSyncsOrSchedulesEvenWithPlanLeftOver() {
        val leftover = TrackingPlan(active = true, importSource = mapOf(MediaScope.VIDEO to TrackingService.SIMKL))
        assertFalse(TrackingWorkPolicy.shouldSync(false, true, leftover))
        assertFalse(TrackingWorkPolicy.shouldSchedule(false, true, leftover))
    }

    @Test fun autoSyncOffAllowsManualSyncButNoBackgroundSchedule() {
        val plan = TrackingSelection.plan(TrackingConfig(true, setOf(TrackingService.SIMKL), TrackingService.SIMKL))
        assertFalse(TrackingWorkPolicy.shouldSync(true, false, plan))
        assertFalse(TrackingWorkPolicy.shouldSchedule(true, false, plan))
        assertEquals(TrackingWorkDecision.MANUAL_ONLY, TrackingWorkPolicy.decision(true, false, plan))
    }

    @Test fun activeAutoSyncSchedules() {
        val plan = TrackingSelection.plan(TrackingConfig(true, setOf(TrackingService.SIMKL), TrackingService.SIMKL))
        assertTrue(TrackingWorkPolicy.shouldSync(true, true, plan))
        assertTrue(TrackingWorkPolicy.shouldSchedule(true, true, plan))
    }

    @Test fun schedulerCancelsWhenOff() {
        assertEquals(TrackingWorkDecision.CANCEL, TrackingWorkPolicy.decision(false, true, TrackingPlan(active = true)))
        assertEquals(TrackingWorkDecision.SCHEDULE, TrackingWorkPolicy.decision(true, true, plan()))
    }

    private fun plan() = TrackingPlan(active = true, importSource = mapOf(MediaScope.VIDEO to TrackingService.SIMKL))
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `$GRADLE -p "$PWD" testDebugUnitTest --tests "de.nova.player.TrackingWorkTest" --console=plain`  
Expected: FAIL, worker policy does not exist.

- [ ] **Step 3: Implement worker, scheduler, coordinator and wiring**

`TrackingWorkPolicy`:

- `shouldSync(enabled, autoSync, plan) = enabled && autoSync && plan.active` (gate for the background worker).
- `decision(enabled, autoSync, plan)` → `CANCEL` when disabled or `!plan.active`, `MANUAL_ONLY` when enabled and `!autoSync`, `SCHEDULE` when enabled, autoSync, plan active. The list overload maps every config through `decision(it.enabled, it.autoSync, TrackingSelection.plan(it))` and aggregates as stated in Interfaces.
- `shouldSchedule` = decision == SCHEDULE.

`TrackingWorker.doWork()`: get `NovaApp`; `val current = app.settings.flow.first()`; for each `profile` in `current.profiles`, `val cfg = app.settings.trackingConfigFor(profile)` and `val plan = TrackingSelection.plan(cfg)`; call `app.tracking.sync(profile)` only when `TrackingWorkPolicy.shouldSync(cfg.enabled, cfg.autoSync, plan)` is true. Catch per-profile exceptions (cancel rethrow), return success. Work name `tracking_sync`. Constraints: network connected. Periodic 6 hours, existing periodic work `UPDATE`. On `TrackingScheduler.sync`: cancel if decision CANCEL/MANUAL_ONLY; schedule periodic with `ExistingPeriodicWorkPolicy.UPDATE` if SCHEDULE. `requestSync`: enqueue unique one-time work with 2 minute initial delay, network connected, `ExistingWorkPolicy.REPLACE`. Off in all profiles cancels both names. Scheduler uses WorkManager only after policy says schedule/request; coordinator checks the queued profile plan before calling `requestSync`.

`NovaApp` wiring:

- After `metadataService`/mappers are created, create `trackingStore = TrackingRepository(NovaDatabase.get(this))`.
- `authStore = SettingsTrackingTokenStore(settings)`; `tokenRefreshers`: MDBList (wrapping `MdbListOAuth` with `BuildConfig.MDBLIST_CLIENT_ID`), Simkl (`SimklOAuth(BuildConfig.SIMKL_CLIENT_ID, appVersion = BuildConfig.VERSION_NAME)`), MAL (`MalOAuth(BuildConfig.MAL_CLIENT_ID, BuildConfig.MAL_REDIRECT_URI)`). Only add a refresher when the client ID is non-blank.
- `providers`: MDBList (`MdbListTracker(BuildConfig.VERSION_NAME)`), Simkl and MAL only when their client ID is non-blank; omit a missing provider from the map. Manager/coordinator treat a missing provider as not configured and never call it; coordinator reports "Client-ID fehlt".
- `TrackingResolver` lookup implementation calls `metadataService.resolve(...)`, `animeEpisodeMapper.map(...)`, `animeEpisodeMapper.absoluteEpisode(...)`, `skipEpisodeMapper.map(...)`. It must not call `metadataService.ensure` in a loop or scan catalogs.
- `TrackingManager` gets `configForProfile = { settings.trackingConfigFor(it) }`, store, providers, auth manager, resolver, `LibraryTrackingPort(::libraryFor)`.
- In `libraryFor(profile)`, pass `onChange = { change -> scope.launch { trackingRecorder.onLibraryChange(profile, change) } }`. Create `trackingRecorder = TrackingRecorder(planForProfile = { settings.trackingConfigFor(it).let(TrackingSelection::plan) }, playbackProgressForProfile = { settings.trackingPlaybackProgressFor(it) }, enqueue = { p, plan, intent -> trackingStore.enqueue(p, plan, intent) }, onQueued = { queuedProfile -> scope.launch { val cfg = settings.trackingConfigFor(queuedProfile); if (TrackingWorkPolicy.shouldSync(cfg.enabled, cfg.autoSync, TrackingSelection.plan(cfg))) TrackingScheduler.requestSync(this@NovaApp) } })`. With autoSync off, queued rows wait for manual sync.
- Observe `settings.flow` in app scope and call `TrackingScheduler.sync(this, emitted.profiles.map { settings.trackingConfigFor(it) })` for each emitted `Settings` value (and once at startup). This cancels work only when no profile has an active auto-sync plan.
- Coordinator exposes the store flows `bindingFlow`, `conflicts`, `reports` and `pendingCount` directly; they read only local Room data. It holds `SimklOAuth`, `MalOAuth`, `MdbListOAuth` factories plus auth store and settings so UI can start/poll/complete login. `search`/`bind` use `manager.searchForBinding`/`bindManually`; `applyRemoteToEpisodes` returns the manager change count. `disconnect` uses `TrackingDisconnect` to clear tokens, key, remote cache, baseline, conflicts, pending rows for that service for the profile and leaves local progress; it then schedules from the settings-flow observer over all profiles, so another active profile keeps its worker. `sync` returns an empty report without provider calls when tracking is off; `syncNow` checks the plan and can run when autoSync is off.
- `NovaApp.mdbListAuth()` must remain byte-for-byte equivalent in behavior; add no tracking fallback there.

- [ ] **Step 4: Run tests and compile**

Run: `$GRADLE -p "$PWD" testDebugUnitTest --tests "de.nova.player.TrackingWorkTest" --console=plain`  
Expected: PASS. Then `$GRADLE -p "$PWD" compileDebugKotlin --console=plain`; expected BUILD SUCCESSFUL.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/de/nova/player/work/TrackingWorker.kt \
  app/src/main/java/de/nova/player/tracking/TrackingCoordinator.kt \
  app/src/main/java/de/nova/player/NovaApp.kt \
  app/src/main/java/de/nova/player/tracking/TrackingModels.kt \
  app/src/main/java/de/nova/player/data/SettingsStore.kt \
  app/src/test/java/de/nova/player/TrackingWorkTest.kt
git commit -m "feat: schedule tracking sync and wire app components"
```

---

### Task 12: Player-Ereignisse und Remote-Pausenstand

**Files:**
- Create: `app/src/main/java/de/nova/player/tracking/TrackingPlayback.kt`
- Modify: `app/src/main/java/de/nova/player/ui/PlayerScreen.kt`
- Test: `app/src/test/java/de/nova/player/TrackingPlaybackTest.kt`

**Interfaces:**
- Produces `TrackingPlaybackReporter(profile, recorder: TrackingRecorder, now: () -> Long = System::currentTimeMillis)` with suspend `started(context)`, `paused(context, positionMs, durationMs)`, `stopped(context, positionMs, durationMs)`.
- Produces `PlaybackContext(titleKey, kind, title, source, season, number, episodeKey)`.
- Produces `sealed interface PlaybackStart { data class Local(val positionMs: Long); data class Percent(val percent: Int) }` and `PlaybackStart.choose(local: ProgressEntry?, remotePercent: Int?): PlaybackStart?`.
- Produces `VideoSurface(..., startPercent: Float? = null)` one-time seek behavior.

- [ ] **Step 1: Write the failing test**

```kotlin
class TrackingPlaybackTest {
    private val calls = mutableListOf<TrackingIntent>()
    private val recorder = TrackingRecorder(
        planForProfile = { TrackingPlan(true, mapOf(MediaScope.VIDEO to TrackingService.SIMKL), mapOf(MediaScope.VIDEO to setOf(TrackingService.SIMKL))) },
        playbackProgressForProfile = { true },
        enqueue = { _, _, intent -> calls += intent; true }
    )
    private val reporter = TrackingPlaybackReporter("p", recorder, now = { 1000L })
    private val ctx = PlaybackContext("/show", Kind.SERIES, "Show", SourceId.SERIENSTREAM, 1, 2, "/ep2")

    @Test fun startPauseAndStopUseCorrectSignalsAndPercents() = runBlocking {
        reporter.started(ctx)
        reporter.paused(ctx, 42_000L, 100_000L)
        reporter.stopped(ctx, 97_000L, 100_000L)
        val events = calls.map { it as TrackingIntent.Playback }
        assertEquals(listOf(PlaybackSignal.START, PlaybackSignal.PAUSE, PlaybackSignal.STOP), events.map { it.signal })
        assertEquals(listOf(0, 42, 97), events.map { it.percent })
        assertEquals("/show", calls[0].titleKey)
    }

    @Test fun zeroOrUnknownDurationDoesNotCreatePauseOrStop() = runBlocking {
        reporter.started(ctx)
        reporter.paused(ctx, 10_000L, 0L)
        reporter.stopped(ctx, 10_000L, 0L)
        assertEquals(listOf(PlaybackSignal.START), calls.map { (it as TrackingIntent.Playback).signal })
    }

    @Test fun pauseAtOrAboveFinishedThresholdQueuesStop() = runBlocking {
        reporter.started(ctx)
        reporter.paused(ctx, 95_000L, 100_000L)
        assertEquals(listOf(PlaybackSignal.START, PlaybackSignal.STOP), calls.map { (it as TrackingIntent.Playback).signal })
    }

    @Test fun localResumeWinsOverRemotePercent() {
        val local = ProgressEntry("e", "t", "s", "u", "ANIWORLD", "ANIME", season = 1, number = 1, positionMs = 30_000L, durationMs = 100_000L)
        assertEquals(PlaybackStart.Local(30_000L), PlaybackStart.choose(local, 80))
    }

    @Test fun remotePercentUsedOnlyWithoutUsableLocalProgress() {
        assertEquals(PlaybackStart.Percent(40), PlaybackStart.choose(null, 40))
        assertEquals(PlaybackStart.Percent(40), PlaybackStart.choose(localAt(2_000L), 40))
        assertNull(PlaybackStart.choose(null, 0))
        assertNull(PlaybackStart.choose(localFinished(), 40))
        assertNull(PlaybackStart.choose(null, 120))
    }

    private fun localAt(ms: Long) = ProgressEntry("e", "t", "s", "u", "ANIWORLD", "ANIME", season = 1, number = 1, positionMs = ms, durationMs = 100_000L)
    private fun localFinished() = ProgressEntry("e", "t", "s", "u", "ANIWORLD", "ANIME", season = 1, number = 1, positionMs = 99_000L, durationMs = 100_000L)
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `$GRADLE -p "$PWD" testDebugUnitTest --tests "de.nova.player.TrackingPlaybackTest" --console=plain`  
Expected: FAIL, playback classes do not exist.

- [ ] **Step 3: Implement playback logic and wire the player**

`TrackingPlaybackReporter`: build a `PlaybackEvent` and call `recorder.onPlayback(profile, event)`. `percent = ((positionMs.toDouble() / durationMs) * 100).roundToInt().coerceIn(0, 100)`. `started` sends START with percent 0 when the plan is active. `paused` does nothing when `durationMs <= 0` or `positionMs <= 0`; when computed percent is >= 94 (the library finished threshold), it sends STOP instead of PAUSE; otherwise it sends PAUSE with computed percent. `stopped` does nothing when `durationMs <= 0`, otherwise sends STOP with computed percent (clamped to 100 when position reaches duration).

`PlaybackStart.choose`: If local entry exists and is unfinished and `positionMs >= LibraryLogic.MIN_PROGRESS_MS`, return `Local(positionMs)`; if local is finished return null (start from 0, don't apply remote on rewatch); if local exists but below minimum, treat as no local and use remote. Remote percent must be in 1..93 (never apply remote 94+ or 0); then `Percent(percent)`. Otherwise null.

Wire `PlayerScreen`:

- Read `prefs.trackingEnabled` and compute `val trackingPlan = if (prefs.trackingEnabled) TrackingSelection.plan(prefs.trackingConfig()) else TrackingPlan()`. Do not call `app.tracking.plan` from composition because that function is suspend.
- Build current `PlaybackContext` when `playbackStarted` becomes true: titleKey from `Sources.byId(source.id).titleUrl(now.url)`; episodeKey `now.url`; title `showTitle.ifBlank { now.title }`; kind, source, season, number.
- `val reporter = remember(prefs.profile, now.url) { TrackingPlaybackReporter(prefs.profile, app.trackingRecorder) }`; use only when `trackingPlan.active`.
- In `LaunchedEffect(now.url, playbackStarted)`: if started, launch reporter.started(ctx).
- In `onPlayingChanged = { isPlaying, buffering -> ... }`: after existing logic, if `playbackStarted && !playbackEnded && !isPlaying && !buffering && durationMs > 0 && positionMs > 0` (online and offline), call `scope.launch { reporter.paused(ctx, positionMs, durationMs) }`; use current `positionMs`/`durationMs` state.
- In `onEnded`: call `reporter.stopped(ctx, position, duration)` before autoplay switch; `stop` generated even if autoplay moves on.
- In `onProgressFinal`: after `saveProgress`, if `playbackStarted && !playbackEnded && duration > 0`, call `reporter.paused(ctx, position, duration)` (covers leaving). Add a lifecycle observer with `LocalLifecycleOwner` and `LifecycleEventObserver`: on `ON_PAUSE`/`ON_STOP`, if `playbackStarted && !playbackEnded && durationMs > 0`, call `reporter.paused(ctx, positionMs, durationMs)` once per pause (reset the flag on `ON_RESUME`). Offline playback follows the same rule. Keep duplicates harmless through outbox coalescing.
- Remote resume: before stream state starts, compute `remotePercent` by launching `app.tracking.resumePercent(prefs.profile, now.url)`; store in state keyed by `now.url`. `resumeMs` stays local. Add `startPercent` to `VideoSurface`:
  - Pass `PlaybackStart.choose(local = library.progress.value[now.url], remotePercent)`.
  - If Local → use existing `startMs`; if Percent → pass `startPercent = percent / 100f` and `startMs = 0`.
  - In `VideoSurface`, add `LaunchedEffect(player, stream, startPercent)`: if `startPercent != null` and player duration > 0, wait until `STATE_READY` and duration known, and if `player.currentPosition < 1_000L`, call `player.seekTo((duration * startPercent).toLong())` once; guard against repeat with a `remember(stream)` flag. Do not override a local startMs or a user seek (`player.currentPosition` check; call before user interaction).
  - After applying a remote `Percent`, call `scope.launch { app.tracking.consumeResume(prefs.profile, now.url) }`. Also add a `LaunchedEffect(now.url, positionMs > LibraryLogic.MIN_PROGRESS_MS)` that consumes the remote resume once when local progress crosses the minimum. This only touches local Room data, never the network.
- Tracking disabled: no reporter calls, no resume lookup, no startPercent. Keep existing skip/metadata code unchanged.

- [ ] **Step 4: Run test to verify it passes**

Run: `$GRADLE -p "$PWD" testDebugUnitTest --tests "de.nova.player.TrackingPlaybackTest" --console=plain`  
Expected: PASS. Compile with `$GRADLE -p "$PWD" compileDebugKotlin --console=plain`; expected BUILD SUCCESSFUL.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/de/nova/player/tracking/TrackingPlayback.kt \
  app/src/main/java/de/nova/player/ui/PlayerScreen.kt \
  app/src/test/java/de/nova/player/TrackingPlaybackTest.kt
git commit -m "feat: report playback and apply remote resume"
```

---

### Task 13: Titelseite, Trackervermerk, Remote-Anwendung und manuelles Binden

**Files:**
- Create: `app/src/main/java/de/nova/player/tracking/TrackingDetailLogic.kt`
- Create: `app/src/main/java/de/nova/player/ui/TrackingDetail.kt`
- Modify: `app/src/main/java/de/nova/player/ui/DetailScreen.kt`
- Test: `app/src/test/java/de/nova/player/TrackingDetailLogicTest.kt`

**Interfaces:**
- Produces `TrackingDetailLogic.services(plan, kind): Set<TrackingService>` (import + push targets for scope; empty when inactive).
- Produces `TrackingDetailLogic.label(service, watched: Int, total: Int?, bound: Boolean): String` (`"Simkl: 2/12"`, `"MAL: 2/12"`, or `"Nicht zugeordnet"`).
- Produces `TrackingDetailLogic.bound(service, bindings): Boolean` (`bindings.any { it.service == service }`).
- `TrackingDetail.kt` composables: `TrackingChipRow(...)` and `TrackingBindDialog(...)`, using `app.tracking` via `LocalContext`.

- [ ] **Step 1: Write the failing test**

```kotlin
class TrackingDetailLogicTest {
    private val plan = TrackingPlan(
        active = true,
        importSource = mapOf(MediaScope.VIDEO to TrackingService.SIMKL, MediaScope.ANIME to TrackingService.MAL),
        pushTargets = mapOf(
            MediaScope.VIDEO to setOf(TrackingService.SIMKL),
            MediaScope.ANIME to setOf(TrackingService.MAL, TrackingService.SIMKL)
        )
    )

    @Test fun animeShowsMalAndParallelSimklButNeverParallelOnVideo() {
        assertEquals(setOf(TrackingService.MAL, TrackingService.SIMKL), TrackingDetailLogic.services(plan, Kind.ANIME))
        assertEquals(setOf(TrackingService.SIMKL), TrackingDetailLogic.services(plan, Kind.SERIES))
        assertEquals(emptySet<TrackingService>(), TrackingDetailLogic.services(TrackingPlan(), Kind.ANIME))
    }

    @Test fun labelShowsProgressOrUnboundState() {
        assertEquals("Simkl: 2/12", TrackingDetailLogic.label(TrackingService.SIMKL, 2, 12, true))
        assertEquals("MAL: 2/12", TrackingDetailLogic.label(TrackingService.MAL, 2, 12, true))
        assertEquals("Nicht zugeordnet", TrackingDetailLogic.label(TrackingService.MAL, 0, 12, false))
        assertEquals("Simkl: 0/12", TrackingDetailLogic.label(TrackingService.SIMKL, 0, 12, true))
        assertEquals("Simkl: 2", TrackingDetailLogic.label(TrackingService.SIMKL, 2, null, true))
    }

    @Test fun boundDetectsServiceBinding() {
        val binding = TrackingBinding("p", "/aot", TrackingService.SIMKL, "title", "r1", true, "STANDARD", "AoT", 1L)
        assertFalse(TrackingDetailLogic.bound(TrackingService.SIMKL, emptyList()))
        assertTrue(TrackingDetailLogic.bound(TrackingService.SIMKL, listOf(binding)))
        assertFalse(TrackingDetailLogic.bound(TrackingService.MAL, listOf(binding)))
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `$GRADLE -p "$PWD" testDebugUnitTest --tests "de.nova.player.TrackingDetailLogicTest" --console=plain`  
Expected: FAIL, logic class does not exist.

- [ ] **Step 3: Implement logic and Detail UI**

`TrackingDetailLogic` implements the functions above with these rules: `services` returns `plan.targets(scope)` if plan active, with scope ANIME for `Kind.ANIME`, else VIDEO. `label` trims; unbound returns "Nicht zugeordnet"; bound with total returns `"<Service>: <watched>/<total>"`; bound without total returns `"<Service>: <watched>"`; service label `SIMKL→Simkl`, `MDBLIST→MDBList`, `MAL→MAL`.

`DetailScreen`:

- At top of composable, obtain `val app = LocalContext.current.applicationContext as NovaApp`, `val profile = settings.profile`. Compute `val plan = if (settings.trackingEnabled) TrackingSelection.plan(settings.trackingConfig()) else TrackingPlan()`. Collect `val bindings by remember(settings.trackingEnabled, profile) { if (settings.trackingEnabled) app.tracking.bindingFlow(profile) else flowOf(emptyList()) }.collectAsState(initial = emptyList())` and keep `var trackingVersion by remember { mutableStateOf(0) }` as a refresh trigger. Do not collect tracking flows when tracking is off.
- Add a `LaunchedEffect(activeUrl, kind, loadedEpisodes, settings.trackingEnabled, trackingVersion)` where loaded episode list is available from `episodes` state (`Load.Ok`): call `val changed = app.tracking.applyRemoteToEpisodes(profile, activeUrl, kind, title, sourceId, list)` and increment `trackingVersion` if `changed > 0`. Never call this when tracking is off. Use the title URL (`activeUrl` for details page; episodes belong to it) and only the currently loaded season's episodes; do not fetch episode lists just for tracking.
- Header: when tracking on and plan active, show a compact `TrackingChipRow` under title metadata. For each service in `TrackingDetailLogic.services(plan, kind)`: watched = count of current loaded/displayed episodes with `progress.finished == true`; total = number of loaded numbered episodes or null; bound = `TrackingDetailLogic.bound(service, bindings)`. Label via logic. If a service has no binding, its chip reads "Nicht zugeordnet"; tapping it opens the bind dialog for that service. When at least one service is unbound, also show a small "Zuordnen" button that opens the same dialog. When tracking off, render nothing.
- `TrackingBindDialog`: Compose dialog with service chips, search text field, "Suchen" button, results list (title/year, tap to bind), "Abbrechen". Search calls `app.tracking.search(service, query, kind)`; empty query or no auth shows short note. Binds via `app.tracking.bind(...)`. Use `focusRing` and big touch targets. Never call search when tracking off. On success close the dialog, call `app.tracking.syncNow(profile)` when tracking is on, then call `applyRemoteToEpisodes` for the loaded episodes. Refresh bindings through the flow.
- All existing mark/remove calls in Detail use `LibraryStore` default `MANUAL`, so Task 5 records them without new hooks. Do not add duplicate tracking calls there.
- Ensure `app.tracking` calls occur only if `settings.trackingEnabled`; no tracking code path runs before `settings` loads (use `settings.trackingEnabled` guard).

- [ ] **Step 4: Run test and compile**

Run: `$GRADLE -p "$PWD" testDebugUnitTest --tests "de.nova.player.TrackingDetailLogicTest" --console=plain`  
Expected: PASS. Then `$GRADLE -p "$PWD" compileDebugKotlin --console=plain`; expected BUILD SUCCESSFUL.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/de/nova/player/tracking/TrackingDetailLogic.kt \
  app/src/main/java/de/nova/player/ui/TrackingDetail.kt \
  app/src/main/java/de/nova/player/ui/DetailScreen.kt \
  app/src/test/java/de/nova/player/TrackingDetailLogicTest.kt
git commit -m "feat: show tracking state and manual binding on details"
```

---

### Task 14: Einstellungsbereich Tracking

**Files:**
- Create: `app/src/main/java/de/nova/player/ui/TrackingSettings.kt`
- Modify: `app/src/main/java/de/nova/player/ui/SettingsScreen.kt`
- Create: `app/src/main/java/de/nova/player/tracking/TrackingSettingsLogic.kt`
- Test: `app/src/test/java/de/nova/player/TrackingSettingsLogicTest.kt`

**Interfaces:**
- Produces `TrackingSettingsLogic.accountStatus(service, connected, configured): String` (`"Verbunden"`, `"Nicht verbunden"`, `"Client-ID fehlt"`).
- Produces `TrackingSettingsLogic.importServices(connected): List<TrackingService>` (only SIMKL/MDBLIST, in that order).
- Produces `TrackingSettingsLogic.reportLines(reports): List<String>` with no token text, e.g. `"Simkl: 2 importiert, 3 gesendet, 1 Fehler"`.

- [ ] **Step 1: Write the failing test**

```kotlin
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

    @Test fun reportTextIsShortAndContainsNoSecrets() {
        val lines = TrackingSettingsLogic.reportLines(listOf(
            ServiceReport("SIMKL", 1L, true, imported = 2, pushed = 3, failed = 0),
            ServiceReport("MDBLIST", 2L, false, failed = 1, error = "HTTP 401")
        ))
        assertEquals("Simkl: 2 importiert, 3 gesendet, 0 Fehler", lines[0])
        assertEquals("MDBList: 0 importiert, 0 gesendet, 1 Fehler", lines[1])
        assertFalse(lines.joinToString().contains("token"))
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `$GRADLE -p "$PWD" testDebugUnitTest --tests "de.nova.player.TrackingSettingsLogicTest" --console=plain`  
Expected: FAIL, logic class does not exist.

- [ ] **Step 3: Implement settings UI and logic**

`TrackingSettingsLogic`:

- `accountStatus`: connected → "Verbunden"; not connected and build/client configured → "Nicht verbunden"; not configured → "Client-ID fehlt". For MDBList own key, configured true even without client ID (key works).
- `importServices`: filter connected to SIMKL/MDBLIST in fixed order.
- `reportLines`: format each `ServiceReport` with service label and counts; keep the line short and counts-only. Detailed errors come from `ServiceReport.error` via `TrackingErrors.publicMessage` (Task 15). No secrets.

UI in `TrackingSettings.kt`:

- Add `SettingsCategory.TRACKING("Tracking")` between GENERAL and DATA in `SettingsScreen.kt`; obtain `val app = LocalContext.current.applicationContext as NovaApp` there and route the new category to `TrackingSettings(app = app, store = store, library = library, settings = settings)`. Add the required `LocalContext` import.
- Section layout:
  - SectionTitle "Tracking"; switch "Tracking" bound to `settings.trackingEnabled`; onChange `store.setTrackingEnabled`.
  - If off: one hint text: "Tracking ist aus. Es werden keine Daten an Dienste gesendet oder von dort gelesen. Offene Meldungen bleiben gespeichert." and stop.
  - If on:
    - Account cards for Simkl, MDBList, MAL:
      - Simkl: config check via `app.tracking.serviceConfigured(service)`; button "Mit Simkl verbinden" → start device flow (`app.tracking.startSimklDevice()`), show `verificationUriComplete ?: verificationUri` and `userCode` in selectable text (`SelectionContainer`, copyable), launch browser intent if available, poll every interval via coroutine with cancel button, save tokens on approval via `app.tracking.saveSimklTokens(profile, tokens)`. Disconnect button if connected.
      - MDBList: if existing own metadata OAuth and no tracking tokens, show button "Eigenes MDBList-OAuth für Tracking übernehmen" → `app.tracking.copyMdbListOAuth(profile)`. Device login uses `MdbListOAuth` with `BuildConfig.MDBLIST_CLIENT_ID` and saves to tracking fields. Own key field + "Schlüssel speichern". Text: "Tracking braucht dein eigenes MDBList-Konto. Der eingebaute Schlüssel wird dafür nicht verwendet." Disconnect clears tracking tokens/key.
      - MAL: button "Mit MAL verbinden" → `app.tracking.startMalAuth(profile)` returns URL + stores pending request (state/verifier in memory, not on disk). Show URL and a text field "Redirect-URL oder Code einfügen"; button "Abschließen" calls `app.tracking.completeMalAuth(profile, pasted)`; on failure show "Anmeldung nicht abgeschlossen." and keep field; no token display. Hint: "MAL kann keinen Pausenstand speichern und hat keinen Gerätecode."
    - "Importquelle Simkl/MDBList": chips from `importServices(settings.trackingConnectedServices)`; selecting writes `setTrackingImportService`. If only one of Simkl/MDBList is connected, show it as selected automatically (the selection rule already uses it, no setter call needed). If both are connected and `settings.trackingImportService` does not name a connected one, show no selection and the note "Bitte eine Importquelle wählen."
    - "Anime": chips "Über MAL" and "Über Simkl/MDBList"; MAL chip disabled if MAL not connected. Write `setTrackingAnimeMode`.
    - Switch "Parallel an weitere Dienste senden" (default off); if on show chips for all connected services; MAL chip only applies to anime (label "MAL (nur Anime)"). Write `setTrackingParallelTargets`.
    - Switch "Automatisch abgleichen" (default on); switch "Pausenstände übertragen" (default on; hint MAL hat keinen Pausenstand).
    - Button "Jetzt abgleichen": runs `app.tracking.syncNow(profile)` in scope, shows "Abgleich läuft …" and report note; if tracking off or plan inactive, show "Kein Dienst verbunden." and do nothing else.
    - Collect `app.tracking.pendingCount(profile)`, `app.tracking.conflicts(profile)`, and `app.tracking.reports(profile)` while tracking is on; show pending count and conflicts with buttons "Lokal" / "Remote" for each conflict; calls `app.tracking.resolveConflict(profile, id, true/false)`. Labels for conflict field/key/local/remote from store; no tokens.
    - Show `reportLines(reports)`. Per-service error text in `ServiceReport.error` is rendered through `TrackingErrors.publicMessage` starting in Task 15.
    - Hint: "Zugangsdaten bleiben auf diesem Gerät und sind nicht in der Sicherung."
- Use `focusRing(RoundedCornerShape(24.dp))` on all buttons. The existing settings chip helpers are private in `SettingsScreen.kt`; add a small private `TrackingChipRow` with Material `FilterChip` in `TrackingSettings.kt`. Do not add libraries. Keep all UI strings short.

Coordinator methods from Task 11 are wired here. They return null/false for missing client IDs; the UI then shows "Client-ID fehlt". MDBList device flow uses the existing `MdbListOAuth` class and `BuildConfig.MDBLIST_CLIENT_ID`; no embedded key is involved.

- [ ] **Step 4: Run test and compile**

Run: `$GRADLE -p "$PWD" testDebugUnitTest --tests "de.nova.player.TrackingSettingsLogicTest" --console=plain`  
Expected: PASS. Then `$GRADLE -p "$PWD" compileDebugKotlin --console=plain`; expected BUILD SUCCESSFUL.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/de/nova/player/tracking/TrackingSettingsLogic.kt \
  app/src/main/java/de/nova/player/ui/TrackingSettings.kt \
  app/src/main/java/de/nova/player/ui/SettingsScreen.kt \
  app/src/main/java/de/nova/player/tracking/TrackingCoordinator.kt \
  app/src/test/java/de/nova/player/TrackingSettingsLogicTest.kt
git commit -m "feat: add tracking settings screen"
```

---

### Task 15: Sicherung, Datenschutz, Abmelden und Abschlussprüfung

**Files:**
- Create: `app/src/main/java/de/nova/player/tracking/TrackingErrors.kt`
- Create: `app/src/main/java/de/nova/player/tracking/TrackingDisconnect.kt`
- Modify: `app/src/main/java/de/nova/player/data/BackupLogic.kt`
- Modify: `app/src/main/java/de/nova/player/data/SettingsStore.kt`
- Modify: `app/src/main/java/de/nova/player/tracking/TrackingCoordinator.kt`
- Modify: `app/src/main/java/de/nova/player/tracking/TrackingManager.kt` (Ruling R21: use `TrackingErrors.publicMessage` for thrown errors)
- Modify: `app/src/main/java/de/nova/player/NovaApp.kt` (Ruling R20: pass coordinator `applyScheduler` callback)
- Modify: `app/src/main/java/de/nova/player/tracking/TrackingRepository.kt` (verify only; already transactional from Task 2, Ruling R22)
- Modify: `app/src/main/java/de/nova/player/ui/TrackingSettings.kt`
- Test: `app/src/test/java/de/nova/player/TrackingBackupTest.kt`

**Interfaces:**
- Produces `TrackingErrors.publicMessage(service, throwable): String` with HTTP code/service only, never query, token, key, or exception architecture details.
- Produces non-secret nullable `BackupSettings` fields (default null, so old backups keep local values): `trackingEnabled: Boolean? = null`, `trackingImportService: String? = null`, `trackingAnimeMode: String? = null`, `trackingParallelEnabled: Boolean? = null`, `trackingParallelTargets: String? = null`, `trackingAutoSync: Boolean? = null`, `trackingPlaybackProgress: Boolean? = null`. No tokens or keys in `BackupSettings`.
- Produces `BackupLogic.settingsOf` and `SettingsStore.applyBackup` handling those fields. Invalid/unknown service names are ignored.
- Produces `TrackingDisconnect(clearTokens, clearKey, clearService, config, decision, applyScheduler)` with suspend `run(profile, service): TrackingWorkDecision`; calls suspend `clearTokens`, clears the own MDBList key for MDBLIST, calls suspend `clearService`, evaluates `TrackingWorkPolicy.decision` on the remaining accounts, and calls `applyScheduler`. `TrackingCoordinator.disconnect` delegates to it. Local progress is not touched.

- [ ] **Step 1: Write the failing test**

```kotlin
class TrackingBackupTest {
    @Test fun backupIncludesSelectionButNoSecrets() {
        val settings = Settings(
            trackingEnabled = true,
            trackingImportService = "SIMKL",
            trackingAnimeMode = "MAL",
            trackingParallelEnabled = true,
            trackingParallelTargets = "SIMKL,MDBLIST",
            trackingAutoSync = false,
            trackingPlaybackProgress = false,
            trackingSimklAccessToken = "secret-simkl",
            trackingSimklRefreshToken = "secret-refresh",
            trackingMalAccessToken = "secret-mal",
            trackingMdbListAccessToken = "secret-mdblist",
            trackingMdbListKey = "secret-key"
        )
        val backup = BackupLogic.settingsOf(settings)
        val encoded = BackupLogic.encode(emptyList(), emptyList(), 1L, backup)
        assertFalse(encoded.contains("secret"))
        assertTrue(encoded.contains("\"trackingEnabled\":true"))
        assertTrue(encoded.contains("\"trackingAnimeMode\":\"MAL\""))
        assertEquals("SIMKL,MDBLIST", backup.trackingParallelTargets)
        assertEquals(false, backup.trackingAutoSync)
        val old = BackupLogic.parse("""{"format":1,"progress":[],"watchlist":[]}""")
        assertNotNull(old)
        assertNull(old!!.settings)
    }

    @Test fun errorsNeverExposeTokensOrQuery() {
        val message = TrackingErrors.publicMessage(
            TrackingService.MDBLIST,
            HttpError(401, "https://api.mdblist.com/sync/watched?apikey=secret&cursor=x")
        )
        assertEquals("MDBList: HTTP 401", message)
        assertFalse(message.contains("secret"))
        assertFalse(message.contains("cursor"))
        val auth = TrackingErrors.publicMessage(
            TrackingService.SIMKL,
            IllegalStateException("Bearer secret-token failed at https://api.simkl.com?client_id=cid")
        )
        assertFalse(auth.contains("secret"))
        assertFalse(auth.contains("client_id"))
    }

    @Test fun disconnectClearsServiceStateAndCancelsWhenNoAccountRemains() = runBlocking {
        val connected = mutableSetOf(TrackingService.SIMKL, TrackingService.MDBLIST)
        val log = mutableListOf<String>()
        val decisions = mutableListOf<TrackingWorkDecision>()
        val disconnect = TrackingDisconnect(
            clearTokens = { profile, service -> log += "tokens:$profile:${service.name}"; connected -= service },
            clearKey = { profile -> log += "key:$profile" },
            clearService = { profile, service -> log += "service:$profile:${service.name}" },
            config = { TrackingConfig(true, connected.toSet(), TrackingService.SIMKL, parallelEnabled = true, parallelTargets = setOf(TrackingService.MDBLIST)) },
            decision = { TrackingWorkPolicy.decision(it.enabled, it.autoSync, TrackingSelection.plan(it)) },
            applyScheduler = { decisions += it }
        )
        assertEquals(TrackingWorkDecision.SCHEDULE, disconnect.run("p", TrackingService.MDBLIST))
        assertEquals(listOf("tokens:p:MDBLIST", "key:p", "service:p:MDBLIST"), log)
        assertEquals(TrackingWorkDecision.CANCEL, disconnect.run("p", TrackingService.SIMKL))
        assertEquals(listOf(TrackingWorkDecision.SCHEDULE, TrackingWorkDecision.CANCEL), decisions)
        assertEquals(listOf("tokens:p:MDBLIST", "key:p", "service:p:MDBLIST", "tokens:p:SIMKL", "service:p:SIMKL"), log)
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `$GRADLE -p "$PWD" testDebugUnitTest --tests "de.nova.player.TrackingBackupTest" --console=plain`  
Expected: FAIL, tracking backup fields and error helper do not exist.

- [ ] **Step 3: Implement backup fields, error text and disconnect**

`BackupSettings`: add the seven non-secret fields from the spec; `BackupLogic.settingsOf` copies them from `Settings`. `SettingsStore.applyBackup`: inside the existing `context.dataStore.edit { prefs -> ... }` block, read the current profile from `prefs[keyProfile]` (or default profile) and write the seven tracking keys with the profile key helper; do not call suspend setters inside the edit block. Accept `trackingImportService` only in `""|SIMKL|MDBLIST`, `trackingAnimeMode` only in `SIMKL_MDBLIST|MAL`, `trackingParallelTargets` split by comma and filter valid service names. Never touch token/key fields in applyBackup. Keep format constant 1 and `ignoreUnknownKeys` behavior.

`TrackingErrors.publicMessage`: service labels are `SIMKL→Simkl`, `MDBLIST→MDBList`, `MAL→MAL`. Use `HttpError.code` and `TrackingApiException.status` to return `"<Label>: HTTP <code>"`; for all other errors return `"<Label>: Fehler"` (fixed short text). Do not include `throwable.message`, URLs, headers, or stack traces. Use in manager/coordinator reports and diagnostics.

`TrackingDisconnect` und `TrackingCoordinator.disconnect(profile, service)`:

- `TrackingDisconnect.run` löscht die Tracking-Tokens des Dienstes, bei MDBList zusätzlich den eigenen Schlüssel, und ruft `clearService`. Danach berechnet es mit dem verbleibenden Konto-Set `TrackingWorkPolicy.decision` und wendet das Ergebnis über `applyScheduler` an.
- `clearService` löscht transaktional Remote-Zwischenspeicher, Bindings, Baselines, Resumes, Konflikte, offene Outbox und Bericht für Profil und Dienst. Lokaler Fortschritt bleibt unberührt.
- Vor dem Löschen versucht der Coordinator einen Widerruf (Simkl `/oauth2/revoke`, MDBList `/oauth/revoke_token/`) in `runCatching`; ein Fehler blockiert das Löschen nicht. Niemals Token loggen.
- Der Abmelden-Knopf ruft diese Methode. Bei nur noch einem verbundenen Dienst bleibt der Plan aktiv. Der Coordinator plant danach über alle Profile neu; der Worker wird nur abgebrochen, wenn kein Profil mehr einen aktiven Auto-Abgleich hat.

`TrackingRepository.clearService(profile, service)` löscht transaktional `tracking_conflicts` (offen und erledigt), `tracking_outbox`, `tracking_sync_state`, `tracking_remote`, `tracking_bindings`, `tracking_baselines` und `tracking_resumes` für Profil und Dienst. Danach zeigt `TrackingSettings` Fehler nur noch über `TrackingErrors.publicMessage` an; keine Token-Zeichenkette erscheint in Bericht oder Sicherung.

- [ ] **Step 4: Run test and full verification**

Run: `$GRADLE -p "$PWD" testDebugUnitTest --tests "de.nova.player.TrackingBackupTest" --console=plain`  
Expected: PASS.

Then run all unit tests and assemble the debug APK:

```bash
export JAVA_HOME="$PWD/scratch/tools/jdk-17.0.21.1+2" ANDROID_HOME="$PWD/scratch/tools/sdk"
"$PWD/scratch/tools/gradle-8.7/bin/gradle" -p "$PWD" testDebugUnitTest assembleDebug --console=plain
```

Expected: BUILD SUCCESSFUL, all unit tests pass, APK built. Report only what the output actually shows. Do not claim device or live-account checks; those remain in the spec's Abschnitt 12 and need a separate manual report.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/de/nova/player/tracking/TrackingErrors.kt \
  app/src/main/java/de/nova/player/tracking/TrackingDisconnect.kt \
  app/src/main/java/de/nova/player/data/BackupLogic.kt \
  app/src/main/java/de/nova/player/data/SettingsStore.kt \
  app/src/main/java/de/nova/player/tracking/TrackingCoordinator.kt \
  app/src/main/java/de/nova/player/tracking/TrackingManager.kt \
  app/src/main/java/de/nova/player/NovaApp.kt \
  app/src/main/java/de/nova/player/ui/TrackingSettings.kt \
  app/src/test/java/de/nova/player/TrackingBackupTest.kt
git commit -m "feat: harden tracking backup and disconnect"
```

---

## Self-Review

**Spec coverage:**

- Schalter, Auswahlregeln, eigene Konten: Tasks 1, 6, 11, 14.
- Datenmodell, Migration, Outbox, Profile: Tasks 1, 2, 5.
- Drei-Stände-Abgleich und Konflikte: Tasks 3, 10.
- ID-Auflösung, Anime-Mapper, Kitsu, MDBList-TVDB/TMDB: Task 4.
- Provider Simkl/MDBList/MAL inklusive Auth, Pagination, Scrobble, Fehler: Tasks 6–9.
- Player, Remote-Prozent, kein Netz pro 4-s-Speichern: Task 12.
- Titelseite, Remote-Anwendung, manuelles Binden: Task 13.
- Einstellungen, Anmeldung, Bericht: Task 14.
- Sicherung, Datenschutz, Abmelden: Task 15.
- Nicht umgesetzt und bewusst außerhalb des Umfangs: Watchlist/Bewertungen/Notizen/Rewatches; siehe Spec Abschnitt 2.

**Risks checked before implementation:**

- Simkl anime response wrappers are tolerated in both direct and nested form; the provider tests pin the documented `/sync/history` anime shape and flat episodes. Live shapes still need test accounts.
- MDBList `/sync/watched` returns lists that vary between responses; parser only accepts explicit movie/episode entries and ignores show summaries for watched episodes.
- MDBList 409 is success only for `Watched` and scrobble `stop`; `start`/`pause` 409 stays `INVALID`. The tests pin both sides.
- With two Simkl/MDBList accounts the user must choose an import source; with one connected it is selected automatically. The scheduler evaluates every profile and only cancels when no profile has an active auto-sync plan.
- MAL public client token exchange without `client_secret` is not live-verified; the test pins no secret in the form, but a real MAL app check can require a follow-up.
- `tracking_resumes` is keyed by local episode URL for direct player use; mapping to the remote bucket happens in `TrackingManager.applyRemoteToEpisodes`.
- Simkl/MAL client IDs are build-time values. Missing IDs must leave login disabled and show "Client-ID fehlt", not crash.

**Step scan:** Every task has a failing test or explicit compile check, an implementation step, a passing check, and a commit. No step says "handle edge cases" without a concrete rule or test. The callback and error rules are named with exact values.

**Type consistency:** `MediaKey`, `TrackingTarget`, `RemoteRef`, `PushCommand`, `TrackingState`, `TrackingReport`, `ServiceReport`, `TrackingStore`, `TrackingLibraryPort`, and `TrackingRecorder` keep the same names and signatures across tasks. `Watched.count` is used only by MAL and ignored by Simkl/MDBList.

## Execution Handoff

Plan complete and saved to `docs/superpowers/plans/2026-12-22-tracking-dienste.md`. Please review the plan. Which execution approach would you prefer?

- **Subagent-driven** – A fresh subagent implements each task and a fresh reviewer checks it before the next one starts, then a whole-branch review at the end. Most thorough; costs a fresh context per task and per review.
- **Native** – I implement every task myself in this session, then one fresh reviewer checks the whole branch. Cheapest and fastest; no independent review until the end.

For this plan I recommend **Subagent-driven**, because the 15 tasks build on shared interfaces (`TrackingState`, `RemoteRef`, `TrackerProvider`), and independent review between provider and manager tasks catches mismatched API shapes before they spread. Does the plan capture what you want, and which approach should we use?
