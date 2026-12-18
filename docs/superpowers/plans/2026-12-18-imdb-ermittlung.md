# IMDb- und MAL-IDs auf Abruf Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Nova ermittelt beim ersten echten Abspielen eines Titels die IMDb-ID und bei Anime zusätzlich die MAL-ID, speichert alle Kennungen und sammelt auffällige Fälle für die Prüfung. TMDB und MDBList sind optional: TMDB liefert IMDb/TVDB und Episodenzahl, MDBList liefert MAL; ohne MDBList bleibt TMDB ohne MAL nutzbar. Der Player nutzt echte Skip-Segmente über eine Provider-Kette mit Typfilter und Cache, kann sie optional per Countdown automatisch überspringen und am Ende zur nächsten Folge springen. Fehlen IDs oder Schlüssel, greift ein generischer Skip-Knopf wie bei Streamflix Reborn (3 s bis 120 s, +85 s).

**Architecture:** `MetadataResolver` prüft eine Titel-URL gegen TMDB (optionaler API Read Access Token), MDBList (optional OAuth oder API-Schlüssel) und die IMDb-Vorschlags-API als Rückfall. `MetadataMatcher` entscheidet rein aus Titel, Jahr, Art, Episodenzahl und Kandidaten; `MetadataStore` hält Ergebnisse und Berichte in einer JSON-Datei; `MetadataCorrections` liefert geprüfte Korrekturen. `MetadataService` stößt die Auflösung beim Wiedergabestart an; `NovaApp` verdrahtet ihn. `PlayerScreen` und die Quellen liefern Titel-URL und hinterlegte IMDb-ID. `SkipRepository` fragt typgefiltert AniSkip, TheIntroDB, IntroDB und optional AnimeSkip (mit eigener Client-ID) ab und cacht pro Folge; `SkipController` steuert echte Segmente, Auto-Skip, Abbruch und „Nächste Folge“; `SkipFallback` bleibt der generische Rückfall.

**Tech Stack:** Kotlin, Jetpack Compose, DataStore, OkHttp über `Net`, kotlinx.serialization, JUnit 4, kotlinx-coroutines-test. Keine neuen Abhängigkeiten.

**Spec:** [docs/superpowers/specs/2026-12-18-imdb-ermittlung-design.md](../specs/2026-12-18-imdb-ermittlung-design.md)

## Global Constraints

- Android `minSdk = 22`, `compileSdk = 34`, `jvmTarget = 17`; keine neuen Bibliotheken.
- Testumgebung in diesem Workspace:
  `export JAVA_HOME=$PWD/scratch/tools/jdk-17.0.21.1+2 ANDROID_HOME=$PWD/scratch/tools/sdk; GRADLE=$PWD/scratch/tools/gradle-8.7/bin/gradle`
  Jeder Testlauf nutzt `$GRADLE testDebugUnitTest --tests "<Klasse>" --console=plain --no-daemon`.
- Kein Katalog-Crawl. Auflösung erst nach dem ersten `isPlaying = true` im Player, im Hintergrund, pro Titel-URL höchstens einmal gleichzeitig.
- `CancellationException` wird nie geschluckt. Netz nur über `Net` (IMDb über `Net.transport`, TMDB/MDBList/OAuth und Skip-Dienste über `Net.apiTransport`/`Net.apiPostJson`).
- Quelle, Hoster und URLs nie in der UI. TMDB-Token, MDBList-API-Schlüssel und OAuth-Tokens nie in Logs, Diagnose, Sicherung oder Antworttexten; kein gemeinsamer Schlüssel in der App.
- TMDB-Token, MDBList-API-Schlüssel, MDBList-OAuth-Tokens und AnimeSkip-Client-ID nur in DataStore. `BackupSettings` bleibt unverändert. TMDB-Token nur im `Authorization`-Header, nie in der URL. MDBList-API-Schlüssel nur als `apikey`-Parameter im Rückfallmodus. AnimeSkip-Client-ID nur im `X-Client-ID`-Header; leer = Provider aus; keine gemeinsame Test-Client-ID in der App.
- TMDB ist optional; MDBList ist optional. Ohne MDBList bleibt TMDB mit IMDb/TVDB nutzbar, aber ohne MAL. Ohne TMDB bleibt MDBList nutzbar; ohne beide bleibt IMDb.
- Auto-Skip ist standardmäßig aus; Countdown 0–10 s, Standard 5 s; Typen einzeln wählbar (Standard: alle). Der generische Skip-Rückfall wird nie automatisch ausgelöst.
- Generischer Skip-Rückfall: sichtbar von 3 s bis 120 s, ein Druck springt 85 s nach vorn, pro Folge nur einmal. Kein Ersatz für AniSkip/IntroDB und keine echte Intro-/Outro-Erkennung.
- MDBList-OAuth nutzt Device-Code mit öffentlicher Client-ID (`BuildConfig.MDBLIST_CLIENT_ID`); kein Client-Secret in der App. TMDB nutzt keinen Nutzer-OAuth.
- Korrekturdatei: `app/src/main/assets/metadata/corrections.json`, Format `1`.
- Berichte bleiben lokal; kein automatisches Hochladen. Teilen nur über Android-Teilen-Menü.
- Keine Version erhöhen, kein Release.
- Jeder Task endet mit Tests und einem Commit.

## Review Focus

Diese Fälle sind in der Anfrage angelegt, aber nicht durch die happy paths abgedeckt:

1. **Gleichnamige Neuverfilmung mit anderem Jahr:** Der falsche Jahrgang darf nicht gewählt und eine vorhandene Quell-ID nicht auf Verdacht ersetzt werden. Test in Task 2 (`sourceIdWinsOnlyWhenTitleAndYearMatch`, `yearPicksTheRightRemake`).
2. **Lokalisierter Titel bei korrekter Quell-ID:** Weicht der Anbietertitel ab, bleibt die Quell-ID erhalten und wird als `KEPT` gemeldet, nicht als falsch ersetzt. Test in Task 2 (`localizedTitleKeepsSourceUnconfirmed`).
3. **TMDB allein ohne MDBList:** TMDB liefert IMDb/TVDB und Episodenzahl, aber keine MAL-ID; AniSkip bleibt ohne MDBList aus, der generische Skip-Knopf bleibt. Test in Task 5 (`tmdbOnlyFillsImdbAndTvdbWithoutMal`).
4. **TMDB und MDBList zusammen:** Ein MDBList-Treffer mit derselben IMDb-ID wird mit dem TMDB-Treffer verschmolzen; MAL kommt von MDBList, TVDB/Episodenzahl von TMDB. Test in Task 5 (`tmdbAndMdbMergeMalIntoBestCandidate`).
5. **Ausfall und Rückfall:** Fällt TMDB aus, wird MDBList bzw. IMDb genutzt; fällt MDBList aus, TMDB bzw. IMDb; fallen beide aus, IMDb. Tokens und Schlüssel tauchen nicht in Fehlern auf. Tests in Task 3 (`tmdbErrorDoesNotExposeToken`, `mdbListErrorDoesNotExposeKey`) und Task 5 (`tmdbFailureFallsBackToMdb`, `tmdbAndMdbFailureFallsBackToImdb`, `bothProvidersFailKeepsSourceAndRetries`).
6. **MDBList-OAuth:** Device-Code zeigt Code und URL, wartet bei `authorization_pending`, beendet bei `access_denied`/`expired_token`, erneuert Tokens per Refresh und nutzt Bearer-Header; API-Schlüssel bleibt Rückfall. Tests in Task 3 (`mdbListOAuthUsesBearerHeader`) und Task 6 (`MdbListOAuthTest`).
7. **Satzzeichen, Umlaute, `&`/`und`/`and`:** Titel wie „Pokémon: Reise“ und „Pokemon Reise“ müssen übereinstimmen. Test in Task 2 (`punctuationUmlautsAndConnectorsMatch`).
8. **Defekte oder alte gespeicherte Daten:** Kaputte Metadaten-/Korrekturdateien dürfen nicht abstürzen; alte `Details` ohne `imdbId` müssen als fehlend gelten. Tests in Task 1 (`oldDetailsWithoutImdbStillLoad`) und Task 4 (`brokenFileGivesEmptyStore`, `correctionsParseRejectsBrokenData`).
9. **Kurzer Titel oder Anime wider Film-Treffer:** „Dune“ ohne Jahr bleibt offen; ein Anime mit 12 Folgen nimmt keinen Film-Treffer; ein Struktur-Widerspruch kostet im Ranking Punkte und steht als Beleg im Bericht. Tests in Task 2 (`shortTitleCollisionWithoutYearStaysUnresolved`, `seriesWithManyEpisodesRejectsMovieCandidate`, `structureMismatchLowersTheRankOfASecondCandidate`).
10. **Coverage-Grenzen und Shakespeare-Fall:** `review` mit Score ≥ 0.82 ist Band `medium` (nicht `low`); `medium`/`low` ersetzen keine Quell-ID; „Shakespeare“ wird nicht mit „Shakespeare & Hathaway“ gleichgesetzt, aber `&`/`und` sind gleich. Tests in Task 2 (`coverageFollowsGsxPolicyAndReviewBand`, `mediumBandDoesNotReplaceExistingSourceId`, `shakespeareQuestionKeepsPrefixAndExtensionApart`).
11. **Skip:** Echte Segmente werden nach Typ gefiltert, die Provider-Kette isoliert Fehler und die erste Quelle mit gültigen Segmenten gewinnt. AnimeSkip ist optional, nur mit eigener Client-ID aktiv und braucht keine MAL-/IMDb-ID. Der Cache trennt nicht-leer (7 Tage) und leer (6 Stunden), cacht Fehler nicht. Auto-Skip zählt herunter, bricht bei Bedienung/Pause ab und überspringt ein abgelehntes Segment nicht erneut. „Nächste Folge“ greift nur bei echten Segmenten und `durationMs - endMs < 20_000`. Der generische Knopf erscheint nur als Rückfall zwischen 3 s und 120 s, springt +85 s und erscheint pro Folge nur einmal. Tests in Task 8 (`SkipProvidersTest`, `SkipRepositoryTest`, `SkipStoreTest`) und Task 9 (`SkipControllerTest`, `SkipFallbackTest`).

---

### Task 1: Titel-URL und hinterlegte IMDb-ID aus den Quellen

**Files:**
- Modify: `app/src/main/java/de/nova/player/core/Models.kt` (`Details`)
- Modify: `app/src/main/java/de/nova/player/source/ContentSource.kt` (`ContentSource`, `Cards`)
- Modify: `app/src/main/java/de/nova/player/source/AniworldSource.kt`
- Modify: `app/src/main/java/de/nova/player/source/SerienstreamSource.kt`
- Modify: `app/src/main/java/de/nova/player/source/FilmoSource.kt`
- Test: `app/src/test/java/de/nova/player/SourceParsingTest.kt`, `app/src/test/java/de/nova/player/ContentCacheTest.kt`

**Interfaces:**
- Consumes: vorhandene Parser und Fixtures `aniworld_series.html`, `st_series.html`, `fi_movie.html`.
- Produces:
  - `Details.imdbId: String? = null`
  - `ContentSource.titleUrl(pageUrl: String): String`
  - `Cards.imdbId(doc: Document): String?`

- [ ] **Step 1: Failing Tests schreiben**

In `SourceParsingTest`:

```kotlin
@Test
fun detailsCarrySourceImdbId() = runBlocking {
    assertEquals("tt21209876", AniworldSource().details("https://aniworld.to/anime/solo-leveling").imdbId)
    assertEquals("tt5753856", SerienstreamSource().details("https://serienstream.to/serie/dark").imdbId)
    assertNull(FilmoSource().details("https://filmo.to/movies/bad-day").imdbId)
}

@Test
fun titleUrlStripsSeasonEpisodeAndFilmSuffix() {
    assertEquals(
        "https://aniworld.to/anime/solo-leveling",
        AniworldSource().titleUrl("https://aniworld.to/anime/solo-leveling/staffel-1/episode-1")
    )
    assertEquals(
        "https://aniworld.to/anime/solo-leveling",
        AniworldSource().titleUrl("https://aniworld.to/anime/solo-leveling/filme/film-1")
    )
    assertEquals(
        "https://serienstream.to/serie/dark",
        SerienstreamSource().titleUrl("https://serienstream.to/serie/dark/staffel-1/episode-1")
    )
    assertEquals(
        "https://filmo.to/movies/bad-day",
        FilmoSource().titleUrl("https://filmo.to/movies/bad-day")
    )
}
```

In `ContentCacheTest`:

```kotlin
@Test
fun oldDetailsWithoutImdbStillLoad() {
    file = """{"details":{"u":{"details":{"title":"T","url":"u","source":"ANIWORLD","kind":"ANIME"},"savedAt":1000}}}"""
    assertNull(cache().savedDetails("u")?.imdbId)
}
```

- [ ] **Step 2: Tests laufen lassen und Fehlschlag prüfen**

Run: `$GRADLE testDebugUnitTest --tests "de.nova.player.SourceParsingTest" --tests "de.nova.player.ContentCacheTest" --console=plain --no-daemon`
Expected: FAIL (compile error: `imdbId`/`titleUrl` fehlen).

- [ ] **Step 3: Implementieren**

- `Details` bekommt `val imdbId: String? = null` (Default hält alten Cache lesbar).
- `ContentSource` bekommt `fun titleUrl(pageUrl: String): String`. Jede Quelle delegiert an ihr vorhandenes `trim`:
  - AniWorld/Serienstream entfernen Staffel-/Folgen-/Film-Pfad, Filmo lässt die Film-URL stehen.
- `Cards.imdbId(doc)`: ersten Link `a[href*=imdb.com/title/tt]` lesen, Regex `imdb\.com/title/(tt\d+)`, Gruppe 1 zurückgeben, sonst `null`.
- Alle drei `details()`-Methoden setzen `imdbId = Cards.imdbId(doc)`.

- [ ] **Step 4: Tests laufen lassen**

Run: wie Step 2.
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/de/nova/player/core/Models.kt \
  app/src/main/java/de/nova/player/source/ContentSource.kt \
  app/src/main/java/de/nova/player/source/AniworldSource.kt \
  app/src/main/java/de/nova/player/source/SerienstreamSource.kt \
  app/src/main/java/de/nova/player/source/FilmoSource.kt \
  app/src/test/java/de/nova/player/SourceParsingTest.kt \
  app/src/test/java/de/nova/player/ContentCacheTest.kt
git commit -m "Metadaten: IMDb-Link und Titel-URL aus Quellen lesen"
```

---

### Task 2: Entscheidungsregeln für Kennungen

**Files:**
- Create: `app/src/main/java/de/nova/player/metadata/MetadataModels.kt`
- Create: `app/src/main/java/de/nova/player/metadata/MetadataMatcher.kt`
- Create: `app/src/main/java/de/nova/player/metadata/MetadataPolicy.kt`
- Test: `app/src/test/java/de/nova/player/MetadataMatcherTest.kt`

**Interfaces:**
- Consumes: `Kind`, `SourceId`, `SearchLogic.titleKey`, `SearchLogic.titleKey` already normalizes case, punctuation, `&`/`und`/`and`, umlauts and accents.
- Produces:
  - `enum class MediaType { MOVIE, SHOW }`
  - `data class ExternalIds(val imdb: String? = null, val tmdb: Int? = null, val trakt: Int? = null, val tvdb: Int? = null, val mal: Int? = null, val mdblist: String? = null)`
  - `data class MetadataQuery(val key: String, val title: String, val year: Int?, val kind: Kind, val source: SourceId, val sourceImdb: String?)`
  - `data class MetadataCandidate(val title: String, val year: Int?, val type: MediaType, val ids: ExternalIds, val episodeCount: Int? = null)`
  - `enum class MetadataStatus { CONFIRMED, CORRECTED, FILLED, KEPT, UNRESOLVED, FAILED, CURATED }`
  - `enum class MetadataOrigin { SOURCE, IMDB, MDBLIST, TMDB, CORRECTION }`
  - `enum class ConfidenceBand { HIGH, MEDIUM, LOW }`
  - `data class CoverageDecision(val band: ConfidenceBand, val assign: Boolean)`
  - `data class TitleMetadata(val key: String, val title: String, val year: Int?, val kind: Kind, val source: SourceId, val sourceImdb: String?, val ids: ExternalIds, val status: MetadataStatus, val origin: MetadataOrigin, val checkedAt: Long, val note: String?, val band: ConfidenceBand? = null, val margin: Double? = null, val evidence: List<String> = emptyList())`
  - `@Serializable` auf `ConfidenceBand`; alte gespeicherte Einträge ohne `band`/`margin`/`evidence` laden mit Standardwerten.
  - `data class MetadataReport(val record: TitleMetadata, val candidates: List<MetadataCandidate> = emptyList())`
  - `data class MetadataCorrection(val key: String, val ids: ExternalIds, val note: String? = null)`
  - Coverage-Stufe, Abstand und Belege liegen direkt in `TitleMetadata` (`band`, `margin`, `evidence`), nicht in einer eigenen Klasse.
  - `data class MatchResult(val status: MetadataStatus, val ids: ExternalIds, val candidate: MetadataCandidate? = null, val note: String? = null, val band: ConfidenceBand? = null, val margin: Double? = null, val evidence: List<String> = emptyList(), val assign: Boolean = false)`
  - `MetadataMatcher.decide(query: MetadataQuery, candidates: List<MetadataCandidate>, episodeCount: Int? = null): MatchResult`
  - `MetadataMatcher.coverage(score: Double, margin: Double, titleScore: Double, nearYear: Boolean): CoverageDecision`
  - `MetadataMatcher.similarity(a: String, b: String): Double` (Bigramme nach `titleKey`; exakt gleich → 1.0; zu kurzer Schlüssel → 0.0)
  - `MetadataMatcher.parseYear(text: String?): Int?`
  - `MetadataMatcher.isValidImdb(id: String?): Boolean`
  - `MetadataPolicy.isDue(record: TitleMetadata?, now: Long, hasMdbList: Boolean): Boolean`
  - `MetadataPolicy.RECHECK_MS = 30L * 24 * 60 * 60 * 1000`, `RETRY_FAILED_MS = 60L * 60 * 1000`, `RETRY_UNRESOLVED_MS = 24L * 60 * 60 * 1000`
  - `@Serializable` auf allen Datenklassen und Enums, die in Dateien gespeichert werden (`ExternalIds`, `MetadataCandidate`, `TitleMetadata`, `MetadataReport`, `MetadataCorrection`, Status/Origin/MediaType).

- [ ] **Step 1: Failing Tests schreiben**

```kotlin
@Test fun coverageFollowsGsxPolicyAndReviewBand() {
    val high = MetadataMatcher.coverage(score = 0.95, margin = 0.09, titleScore = 1.0, nearYear = true)
    assertEquals(ConfidenceBand.HIGH, high.band)
    assertTrue(high.assign)
    val medium = MetadataMatcher.coverage(score = 0.86, margin = 0.05, titleScore = 0.90, nearYear = true)
    assertEquals(ConfidenceBand.MEDIUM, medium.band)
    assertTrue(medium.assign)
    val low = MetadataMatcher.coverage(score = 0.75, margin = 0.03, titleScore = 0.82, nearYear = true)
    assertEquals(ConfidenceBand.LOW, low.band)
    assertTrue(low.assign)
    // GSX: ohne nahes Jahr ist low nur review; hoher Score ohne Abstand ist medium/review.
    val noYear = MetadataMatcher.coverage(score = 0.78, margin = 0.05, titleScore = 0.99, nearYear = false)
    assertEquals(ConfidenceBand.LOW, noYear.band)
    assertFalse(noYear.assign)
    val noGap = MetadataMatcher.coverage(score = 0.96, margin = 0.01, titleScore = 1.0, nearYear = true)
    assertEquals(ConfidenceBand.MEDIUM, noGap.band)
    assertFalse(noGap.assign)
}

@Test fun mediumBandDoesNotReplaceExistingSourceId() {
    // Titelähnlichkeit 0.80 + Jahr ±3 (0.05) = 0.85: medium/assign, aber keine Korrektur.
    val r = MetadataMatcher.decide(q(title = "Solo Leveling", imdb = "tt0000001"), listOf(c(title = "Solo Leveling: Arise", year = 2021)))
    assertEquals(MetadataStatus.KEPT, r.status)
    assertEquals("tt0000001", r.ids.imdb)
    assertEquals(ConfidenceBand.MEDIUM, r.band)
}

@Test fun shortTitleCollisionWithoutYearStaysUnresolved() {
    val r = MetadataMatcher.decide(q(title = "Dune", year = null, kind = Kind.MOVIE, imdb = null),
        listOf(c(title = "Dune", year = 1984, type = MediaType.MOVIE, imdb = "tt0087182"), c(title = "Dune", year = 2021, type = MediaType.MOVIE, imdb = "tt1160419")))
    assertEquals(MetadataStatus.UNRESOLVED, r.status)
    assertNull(r.ids.imdb)
    assertEquals("short_title_collision", r.note)
}

@Test fun seriesWithManyEpisodesRejectsMovieCandidate() {
    val r = MetadataMatcher.decide(q(title = "Dune", year = 2021, kind = Kind.ANIME, imdb = null),
        listOf(c(title = "Dune", year = 2021, type = MediaType.MOVIE, imdb = "tt1160419")), episodeCount = 12)
    assertEquals(MetadataStatus.UNRESOLVED, r.status)
    assertNull(r.ids.imdb)
    assertEquals("movie_for_multi_episode", r.note)
}

@Test fun strongStructureMismatchIsRecordedAsEvidence() {
    val r = MetadataMatcher.decide(q(title = "Dune", year = 2021, kind = Kind.ANIME, imdb = null),
        listOf(c(title = "Dune", year = 2021, type = MediaType.SHOW, imdb = "tt1160419", episodeCount = 6)), episodeCount = 24)
    assertEquals(ConfidenceBand.HIGH, r.band)
    assertTrue(r.evidence.contains("structure_mismatch"))
}

@Test fun structureMismatchLowersTheRankOfASecondCandidate() {
    val r = MetadataMatcher.decide(q(title = "Dune", year = 2021, kind = Kind.ANIME, imdb = null),
        listOf(c(title = "Dune", year = 2021, type = MediaType.SHOW, imdb = "tt1160419", episodeCount = 6),
               c(title = "Dune", year = 2018, type = MediaType.SHOW, imdb = "tt0000009", episodeCount = null)), episodeCount = 24)
    // Nur der erste Kandidat hat einen Struktur-Widerspruch: 1.20 − 0.05 gegen 1.05, Abstand 0.10.
    assertEquals("tt1160419", r.ids.imdb)
    assertEquals(ConfidenceBand.HIGH, r.band)
}

@Test fun bigramSimilarityMatchesNearTitles() {
    assertEquals(1.0, MetadataMatcher.similarity("Solo Leveling", "Solo Leveling"))
    assertTrue(MetadataMatcher.similarity("Solo Leveling", "Solo Leveling: Arise") >= 0.78)
    assertTrue(MetadataMatcher.similarity("Solo Leveling", "Ganz Anderer Titel") < 0.5)
}

@Test fun shakespeareQuestionKeepsPrefixAndExtensionApart() {
    assertEquals(1.0, MetadataMatcher.similarity("Shakespeare & Hathaway", "Shakespeare und Hathaway"))
    assertTrue(MetadataMatcher.similarity("Shakespeare", "Shakespeare & Hathaway") < 0.78)
}

private fun q(title: String = "Solo Leveling", year: Int? = 2024, kind: Kind = Kind.ANIME, imdb: String? = "tt21209876") =
    MetadataQuery("https://aniworld.to/anime/solo-leveling", title, year, kind, SourceId.ANIWORLD, imdb)

private fun c(title: String = "Solo Leveling", year: Int? = 2024, type: MediaType = MediaType.SHOW, imdb: String = "tt21209876", mal: Int? = 52299, episodeCount: Int? = null) =
    MetadataCandidate(title, year, type, ExternalIds(imdb = imdb, mal = mal), episodeCount)

@Test fun sourceIdWinsOnlyWhenTitleAndYearMatch() {
    val r = MetadataMatcher.decide(q(), listOf(c(year = 2020, imdb = "tt0000002", mal = null), c()))
    assertEquals(MetadataStatus.CONFIRMED, r.status)
    assertEquals("tt21209876", r.ids.imdb)
    assertEquals(52299, r.ids.mal)
}

@Test fun localizedTitleKeepsSourceUnconfirmed() {
    val r = MetadataMatcher.decide(q(title = "Haus des Geldes", imdb = "tt6468322"), listOf(c(title = "Money Heist", imdb = "tt6468322")))
    assertEquals(MetadataStatus.KEPT, r.status)
    assertEquals("tt6468322", r.ids.imdb)
    assertEquals(52299, r.ids.mal)
}

@Test fun yearPicksTheRightRemake() {
    val r = MetadataMatcher.decide(q(title = "Dune", year = 2021, kind = Kind.MOVIE, imdb = null),
        listOf(c(title = "Dune", year = 1984, type = MediaType.MOVIE, imdb = "tt0087182"), c(title = "Dune", year = 2021, type = MediaType.MOVIE, imdb = "tt1160419")))
    assertEquals(MetadataStatus.FILLED, r.status)
    assertEquals("tt1160419", r.ids.imdb)
}

@Test fun wrongSourceIsCorrectedOnlyWithExactYear() {
    val wrong = MetadataMatcher.decide(q(imdb = "tt0000001"), listOf(c(year = 2024, imdb = "tt0000002", mal = null)))
    assertEquals(MetadataStatus.CORRECTED, wrong.status)
    assertEquals("tt0000002", wrong.ids.imdb)
    val noYear = MetadataMatcher.decide(q(year = null, imdb = "tt0000001"), listOf(c(year = 2024, imdb = "tt0000002", mal = null)))
    assertEquals(MetadataStatus.KEPT, noYear.status)
    assertEquals("tt0000001", noYear.ids.imdb)
    val wrongYear = MetadataMatcher.decide(q(imdb = "tt0000001"), listOf(c(year = 2020, imdb = "tt0000002", mal = null)))
    assertEquals(MetadataStatus.KEPT, wrongYear.status)
    assertEquals("tt0000001", wrongYear.ids.imdb)
}

@Test fun punctuationUmlautsAndConnectorsMatch() {
    val r = MetadataMatcher.decide(q(title = "Pokémon: Reise & Abenteuer", year = 2020, imdb = null), listOf(c(title = "Pokemon Reise und Abenteuer", year = 2020)))
    assertEquals(MetadataStatus.FILLED, r.status)
}

@Test fun ambiguousWithoutYearStaysUnresolved() {
    val r = MetadataMatcher.decide(q(title = "Dark", year = null, kind = Kind.SERIES, imdb = null),
        listOf(c(title = "Dark", year = 2017, imdb = "tt5753856", mal = null), c(title = "Dark", year = 2020, imdb = "tt0000003", mal = null)))
    assertEquals(MetadataStatus.UNRESOLVED, r.status)
    assertNull(r.ids.imdb)
}

@Test fun kindFiltersCandidateType() {
    val series = MetadataMatcher.decide(q(title = "Dune", year = 2021, kind = Kind.SERIES, imdb = null), listOf(c(title = "Dune", year = 2021, type = MediaType.MOVIE, imdb = "tt1160419")))
    assertEquals(MetadataStatus.UNRESOLVED, series.status)
    val anime = MetadataMatcher.decide(q(), listOf(c(type = MediaType.SHOW)))
    assertEquals(MetadataStatus.CONFIRMED, anime.status)
}

@Test fun duePolicyRetriesFailuresAndMissingMal() {
    val rec = TitleMetadata("k", "T", 2024, Kind.ANIME, SourceId.ANIWORLD, "tt21209876",
        ExternalIds(imdb = "tt21209876"), MetadataStatus.CONFIRMED, MetadataOrigin.MDBLIST, 1000, null)
    assertFalse(MetadataPolicy.isDue(rec, 2000, true))
    assertTrue(MetadataPolicy.isDue(rec.copy(ids = ExternalIds(imdb = "tt21209876")), 1000 + MetadataPolicy.RETRY_UNRESOLVED_MS, true))
    assertFalse(MetadataPolicy.isDue(rec.copy(ids = ExternalIds(imdb = "tt21209876")), 1000 + MetadataPolicy.RETRY_UNRESOLVED_MS, false))
    assertTrue(MetadataPolicy.isDue(rec.copy(status = MetadataStatus.FAILED), 1000 + MetadataPolicy.RETRY_FAILED_MS, true))
    assertTrue(MetadataPolicy.isDue(rec.copy(status = MetadataStatus.CURATED), Long.MAX_VALUE / 2, true))
    assertTrue(MetadataPolicy.isDue(null, 0, false))
}
```

- [ ] **Step 2: Tests laufen lassen und Fehlschlag prüfen**

Run: `$GRADLE testDebugUnitTest --tests "de.nova.player.MetadataMatcherTest" --console=plain --no-daemon`
Expected: FAIL (Klassen fehlen).

- [ ] **Step 3: Implementieren**

`MetadataMatcher.decide(query, candidates, episodeCount: Int? = null)` in dieser Reihenfolge (GSX-Regeln aus `_coverage_decision`, `_is_short_ambiguous_title`, `_structure_comparison`):
1. Kandidaten filtern: gültige IMDb-ID (`tt` + mindestens 5 Ziffern), erlaubter Typ (MOVIE nur `MOVIE`, SERIES nur `SHOW`, ANIME beide), nach IMDb-ID dedupliziert. Bei `kind == ANIME` und `episodeCount != null && episodeCount > 1` Film-Kandidaten verwerfen; bleibt dadurch keiner übrig → `UNRESOLVED`, Note `"movie_for_multi_episode"`. Sonst ohne Kandidaten → `UNRESOLVED`, Note `"no_match"`.
2. Titelähnlichkeit: `titleScore = MetadataMatcher.similarity(query.title, candidate.title)`. `similarity` vergleicht `titleKey(a)` und `titleKey(b)`: gleich → 1.0; sonst Bigramm-Ähnlichkeit `2 * gemeinsame / (Anzahl a + Anzahl b)`; bei weniger als 2 Zeichen → 0.0. Ab 0.78 gilt der Titel als ähnlich. Es zählen ganze Titel: „Shakespeare“ und „Shakespeare & Hathaway“ bleiben unter 0.78; „Shakespeare & Hathaway“ und „Shakespeare und Hathaway“ sind 1.0.
3. Jahr und Score (wie GSX, Jahr ist kein harter Filter): Jahresbonus 0 Jahre +0.20, 1 Jahr +0.16, 2 Jahre +0.12, 3 Jahre +0.05, sonst 0; fehlt ein Jahr, 0. `nearYear = beide Jahre vorhanden && abs(a - b) <= 2`. Struktur, falls `episodeCount` und `candidate.episodeCount` bekannt: Treffer +0.04, Widerspruch −0.05 bei `titleScore >= 0.94` bzw. −0.10 darunter; Widerspruch = `abs(a - b) >= max(5, (max(a, b) * 0.25).toInt())`. `score = min(1.0, titleScore + yearBonus + structureMatchBonus)`; bei Widerspruch `score = min(1.0, titleScore + yearBonus) - penalty`. `margin = scoreRoh(best) - scoreRoh(second)` (Rohscore mit Bonus/Abzug; zweiter Score 0 bei nur einem Kandidaten).
4. Coverage über `coverage(score, margin, titleScore, nearYear)` wie GSX `_coverage_decision` ohne Metadaten-Score: `HIGH` wenn `score >= 0.94 && margin >= 0.08`; `MEDIUM` wenn `score >= 0.82 && margin >= 0.04 && titleScore >= 0.78`; `LOW` wenn `score >= 0.72 && margin >= 0.02 && nearYear && titleScore >= 0.78`; das sind die Fälle mit `assign = true`. Sonst `review`: Band `LOW` wenn `score < 0.82`, sonst `MEDIUM`, und `assign = false`. Die Felder `band`, `margin`, `assign` landen im `MatchResult`; `evidence` enthält `"title_exact"`/`"title_similar"`, `"year_exact"`/`"year_near"`, `"structure_mismatch"` und `"coverage_assign"`/`"coverage_review"`.
5. Schutz vor der Einordnung: Kurze Ein-Wort-Titel (`<= 6` Zeichen nach `titleKey`) mit mehreren Kandidaten brauchen ein exaktes Jahr; ohne → `UNRESOLVED`, Note `"short_title_collision"`. Ohne Jahr und mit mehr als einem exakten Titelkandidaten → `UNRESOLVED`, Note `"ambiguous"`.
6. Einordnung:
   - `sourceImdb` vorhanden: Kandidat mit gleicher ID, exaktem Titel und passendem Jahr (Jahr fehlt oder Abstand ≤ 1) → `CONFIRMED` mit den IDs des Kandidaten.
   - Sonst `CORRECTED`, wenn `sourceImdb` vorhanden und verschieden, `assign == true`, `band == HIGH` und das Jahr exakt passt.
   - Sonst `KEPT` mit Quell-ID; Band, Abstand und Belege bleiben erhalten, Note `"coverage_review"` bei `review`, sonst `"source_not_confirmed"`. Ist die Quell-ID in einem Kandidaten enthalten (z. B. lokalisierter Titel), dessen IDs übernehmen (MAL bleibt), sonst `ExternalIds(imdb = query.sourceImdb)`.
   - Ohne `sourceImdb`: `assign == true` → `FILLED` mit den IDs des besten Kandidaten; `review` → `UNRESOLVED`, Note `"coverage_review"`.
   `MatchResult` trägt `band`, `margin`, `evidence`, `assign`; `decide` gibt `band`, `margin`, `evidence` in `TitleMetadata` weiter, damit der Bericht sie zeigt.

`MetadataPolicy.isDue`: `null` → `true`; `CURATED` → `true` (der Auflöser prüft die Korrektur vorher, sodass eine entfernte Korrektur wieder eine normale Ermittlung erlaubt); `FAILED` → `now - checkedAt >= RETRY_FAILED_MS`; `KEPT`/`UNRESOLVED` → `>= RETRY_UNRESOLVED_MS`; `CONFIRMED`/`CORRECTED`/`FILLED` → bei Anime ohne MAL und vorhandenem MDBList-Zugang `>= RETRY_UNRESOLVED_MS`, sonst `>= RECHECK_MS`. Ohne MDBList (nur TMDB oder IMDb) wird nicht alle 24 Stunden auf MAL nachgeprüft; der normale Abstand gilt.

`parseYear` nimmt die erste Zahl `(?:19|20)\d{2}` aus dem Text. `isValidImdb` prüft `Regex("tt\\d{5,}")`.

- [ ] **Step 4: Tests laufen lassen**

Run: wie Step 2. Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/de/nova/player/metadata/MetadataModels.kt \
  app/src/main/java/de/nova/player/metadata/MetadataMatcher.kt \
  app/src/main/java/de/nova/player/metadata/MetadataPolicy.kt \
  app/src/test/java/de/nova/player/MetadataMatcherTest.kt
git commit -m "Metadaten: Entscheidungsregeln für Kennungen"
```

---

### Task 3: Anbieter IMDb, TMDB und MDBList

**Files:**
- Modify: `app/src/main/java/de/nova/player/core/Net.kt` (`apiText`, `apiPostForm`, `apiTransport`)
- Create: `app/src/main/java/de/nova/player/metadata/MetadataProvider.kt`
- Create: `app/src/main/java/de/nova/player/metadata/ImdbSuggestionClient.kt`
- Create: `app/src/main/java/de/nova/player/metadata/TmdbClient.kt`
- Create: `app/src/main/java/de/nova/player/metadata/MdbListClient.kt`
- Test: `app/src/test/java/de/nova/player/MetadataProvidersTest.kt`

**Interfaces:**
- Consumes: `Net.text`, `Net.apiText`, `Net.apiPostForm`, `HttpError`, `MetadataCandidate`, `ExternalIds`, `MediaType`, `MetadataOrigin`, `Kind`, `MetadataMatcher.parseYear`.
- Produces:
  - `interface MetadataProvider { val origin: MetadataOrigin; suspend fun search(title: String, year: Int? = null, kind: Kind? = null): List<MetadataCandidate>; suspend fun byImdb(imdbId: String, kind: Kind): MetadataCandidate? = null }`
  - `sealed interface MdbListAuth { data class ApiKey(val key: String) : MdbListAuth; data class Bearer(val accessToken: String) : MdbListAuth }`
  - `class ImdbSuggestionClient : MetadataProvider`
  - `class TmdbClient(private val token: String) : MetadataProvider`
  - `class MdbListClient(private val auth: MdbListAuth) : MetadataProvider`
  - `Net.apiTransport: (suspend (url: String, headers: Map<String, String>, form: Map<String, String>?) -> String)?`
  - `Net.apiText(url: String, headers: Map<String, String> = emptyMap()): String`
  - `Net.apiPostForm(url: String, fields: Map<String, String>, headers: Map<String, String> = emptyMap()): String`

- [ ] **Step 1: Failing Tests schreiben**

`MetadataProvidersTest` setzt in `@Before` `Net.transport = null` und `Net.apiTransport = null`; in `@After` beide `null`. IMDb nutzt `Net.transport`, TMDB/MDBList nutzen `Net.apiTransport`.

```kotlin
@Test fun imdbSuggestionMapsTitlesAndSkipsPeople() = runBlocking {
    var seen = ""
    Net.transport = { url ->
        seen = url
        """{"d":[{"id":"tt5753856","l":"Dark","y":2017,"qid":"tvSeries"},{"id":"nm123","l":"Dark","qid":"name"},{"id":"tt0000002","l":"Dark","y":2020,"qid":"movie"}]}"""
    }
    val list = ImdbSuggestionClient().search("Dark")
    assertTrue(seen.contains("/suggestion/titles/x/dark.json"))
    assertEquals(listOf("tt5753856", "tt0000002"), list.map { it.ids.imdb })
    assertEquals(listOf(MediaType.SHOW, MediaType.MOVIE), list.map { it.type })
}

@Test fun mdbListSearchParsesIdsAndSendsKey() = runBlocking {
    var seen = ""
    Net.apiTransport = { url, _, _ ->
        seen = url
        """{"search":[{"title":"Solo Leveling","year":2024,"type":"show","ids":{"imdbid":"tt21209876","tmdbid":127532,"traktid":1,"malid":52299,"tvdbid":null}}],"total":1}"""
    }
    val list = MdbListClient(MdbListAuth.ApiKey("test-key")).search("Solo Leveling")
    assertTrue(seen.contains("/search/any?"))
    assertTrue(seen.contains("query=Solo%20Leveling"))
    assertTrue(seen.contains("limit=10"))
    assertTrue(seen.contains("apikey=test-key"))
    assertEquals(52299, list.single().ids.mal)
    assertEquals(127532, list.single().ids.tmdb)
}

@Test fun mdbListOAuthUsesBearerHeader() = runBlocking {
    var seenUrl = ""
    var seenHeaders: Map<String, String> = emptyMap()
    Net.apiTransport = { url, headers, _ ->
        seenUrl = url
        seenHeaders = headers
        """{"search":[{"title":"Dark","year":2017,"type":"show","ids":{"imdbid":"tt5753856","malid":null}}],"total":1}"""
    }
    val list = MdbListClient(MdbListAuth.Bearer("oauth-token")).search("Dark")
    assertEquals("tt5753856", list.single().ids.imdb)
    assertEquals("Bearer oauth-token", seenHeaders["Authorization"])
    assertFalse(seenUrl.contains("apikey"))
    assertFalse(seenUrl.contains("oauth-token"))
}

@Test fun mdbListByImdbFallsBackToMovieForAnime() = runBlocking {
    val urls = mutableListOf<String>()
    Net.apiTransport = { url, _, _ ->
        urls += url
        if (url.contains("/imdb/show/")) throw HttpError(404, url)
        """{"title":"Solo Leveling","year":2024,"type":"movie","ids":{"imdb":"tt21209876","mal":52299}}"""
    }
    val hit = MdbListClient(MdbListAuth.ApiKey("k")).byImdb("tt21209876", Kind.ANIME)
    assertEquals("tt21209876", hit?.ids?.imdb)
    assertEquals(52299, hit?.ids?.mal)
    assertTrue(urls[0].contains("/imdb/show/tt21209876"))
    assertTrue(urls[1].contains("/imdb/movie/tt21209876"))
}

@Test fun mdbListErrorDoesNotExposeKey() = runBlocking {
    Net.apiTransport = { url, _, _ -> throw HttpError(401, url) }
    val error = runCatching { MdbListClient(MdbListAuth.ApiKey("geheim-key")).search("Dark") }.exceptionOrNull()
    assertTrue(error is HttpError)
    assertFalse(error?.message.orEmpty().contains("geheim-key"))
    assertFalse((error as? HttpError)?.url.orEmpty().contains("geheim-key"))
}

@Test fun tmdbSearchMapsTvMovieAndFetchesIdsAndEpisodes() = runBlocking {
    val seen = mutableListOf<Pair<String, Map<String, String>>>()
    Net.apiTransport = { url, headers, _ ->
        seen += url to headers
        when {
            url.contains("/search/tv?") -> """{"results":[{"id":1,"name":"Solo Leveling","first_air_date":"2024-01-07"}]}"""
            url.contains("/search/movie?") -> """{"results":[]}"""
            url.contains("/tv/1/external_ids") -> """{"imdb_id":"tt21209876","tvdb_id":12345}"""
            url.contains("/tv/1?") -> """{"id":1,"number_of_episodes":12}"""
            else -> error("unerwartet: $url")
        }
    }
    val list = TmdbClient("tmdb-token").search("Solo Leveling", 2024, Kind.ANIME)
    val c = list.single()
    assertEquals("tt21209876", c.ids.imdb)
    assertEquals(1, c.ids.tmdb)
    assertEquals(12345, c.ids.tvdb)
    assertEquals(12, c.episodeCount)
    assertTrue(seen.all { it.second["Authorization"] == "Bearer tmdb-token" })
    assertFalse(seen.any { it.first.contains("tmdb-token") })
}

@Test fun tmdbSearchRetriesEnglishWhenGermanHasNoHit() = runBlocking {
    val langs = mutableListOf<String>()
    Net.apiTransport = { url, _, _ ->
        when {
            url.contains("/search/tv?") -> {
                langs += if (url.contains("language=de-DE")) "de" else "en"
                if (url.contains("language=de-DE")) """{"results":[]}"""
                else """{"results":[{"id":2,"name":"Dark","first_air_date":"2017-12-01"}]}"""
            }
            url.contains("/tv/2/external_ids") -> """{"imdb_id":"tt5753856"}"""
            url.contains("/tv/2?") -> """{"id":2,"number_of_episodes":26}"""
            else -> error("unerwartet: $url")
        }
    }
    val list = TmdbClient("t").search("Dark", 2017, Kind.SERIES)
    assertEquals(listOf("de", "en"), langs)
    assertEquals("tt5753856", list.single().ids.imdb)
}

@Test fun tmdbFindVerifiesImdbId() = runBlocking {
    Net.apiTransport = { url, _, _ ->
        when {
            url.contains("/find/tt21209876?") -> """{"tv_results":[{"id":1,"name":"Solo Leveling","first_air_date":"2024-01-07"}],"movie_results":[]}"""
            url.contains("/tv/1/external_ids") -> """{"imdb_id":"tt21209876","tvdb_id":12345}"""
            url.contains("/tv/1?") -> """{"id":1,"number_of_episodes":12}"""
            else -> error("unerwartet: $url")
        }
    }
    val hit = TmdbClient("t").byImdb("tt21209876", Kind.ANIME)
    assertEquals("tt21209876", hit?.ids?.imdb)
    assertEquals(12345, hit?.ids?.tvdb)
    assertEquals(12, hit?.episodeCount)
}

@Test fun tmdbErrorDoesNotExposeToken() = runBlocking {
    Net.apiTransport = { url, _, _ -> throw HttpError(401, url) }
    val error = runCatching { TmdbClient("geheim-token").search("Dark", null, Kind.SERIES) }.exceptionOrNull()
    assertTrue(error is HttpError)
    assertFalse(error?.message.orEmpty().contains("geheim-token"))
    assertFalse((error as? HttpError)?.url.orEmpty().contains("geheim-token"))
}
```

- [ ] **Step 2: Tests laufen lassen und Fehlschlag prüfen**

Run: `$GRADLE testDebugUnitTest --tests "de.nova.player.MetadataProvidersTest" --console=plain --no-daemon`
Expected: FAIL (Klassen/Net-Erweiterung fehlen).

- [ ] **Step 3: Implementieren**

- `Net`: `apiTransport` als Test-Seam für Anfragen mit Headern/Formular. `apiText(url, headers)` und `apiPostForm(url, fields, headers)` nutzen `apiTransport?.invoke(url, headers, null)` bzw. `apiTransport?.invoke(url, headers, fields)`. Ohne Test-Seam: OkHttp-Request mit `User-Agent`, `Accept: application/json`, den übergebenen Headern und bei `apiPostForm` `FormBody`. `transport` bleibt für bestehende Aufrufe unverändert.
- Gemeinsamer Helfer in `MetadataProvider.kt`: `internal fun enc(value: String) = URLEncoder.encode(value, "UTF-8").replace("+", "%20")`. Alle Clients nutzen ihn; damit wird `Solo Leveling` zu `Solo%20Leveling`.
- `ImdbSuggestionClient.search(title, year, kind)`:
  - URL `https://v3.sg.media-imdb.com/suggestion/titles/x/{slug}.json?includeVideos=0`.
  - `slug`: `title.trim().lowercase(Locale.ROOT).replace(Regex("\\s+"), "_")`, danach `enc(slug)`.
  - JSON `d[]`: `id` gültig `tt`+Ziffern, `l` nicht leer, `y` optional; `qid` `movie`/`tvMovie`/`short`/`tvShort`/`video` → `MOVIE`, `tvSeries`/`tvMiniSeries` → `SHOW`, alles andere überspringen. `ids = ExternalIds(imdb = id)`.
- `TmdbClient(token)`:
  - `origin = MetadataOrigin.TMDB`. Token nur als Header `Authorization: Bearer $token`; nie in die URL.
  - `search(title, year, kind)`: Typen je `kind`: `MOVIE → ["movie"]`, `SERIES → ["tv"]`, `ANIME` oder `null → ["tv", "movie"]`. Pro Typ `GET https://api.themoviedb.org/3/search/{tv|movie}?query=${enc(title)}&language=de-DE&include_adult=false&page=1`. Kein Jahr-Filter. Ergebnisse sammeln; wenn leer oder beste Titelähnlichkeit `< 0.78`, einmal mit `language=en-US` wiederholen. Nach TMDB-ID deduplizieren, höchstens 10.
  - Anreicherung für die ersten 5: `/tv/{id}/external_ids` bzw. `/movie/{id}/external_ids` für `imdb_id`/`tvdb_id`; bei TV zusätzlich `/tv/{id}` für `number_of_episodes`. Fehler bei der Anreicherung werden pro Kandidat ignoriert; Kandidaten ohne gültige IMDb-ID werden verworfen. `ExternalIds(imdb, tmdb = id, tvdb)`; `episodeCount` nur bei TV.
  - `byImdb(imdbId, kind)`: `GET https://api.themoviedb.org/3/find/${enc(imdbId)}?external_source=imdb_id&language=de-DE`. `tv_results`/`movie_results` passend zu `kind` wählen (`ANIME`: erst TV, dann Film; `SERIES`: TV; `MOVIE`: Film). Ersten Treffer wie oben anreichern und zurückgeben; ohne gültige IMDb-ID `null`.
  - `HttpError` mit `HttpError(error.code, "https://api.themoviedb.org")` neu werfen, damit weder Nachricht noch URL den Token enthalten.
- `MdbListClient(auth)`:
  - `origin = MetadataOrigin.MDBLIST`.
  - `search(title, year, kind)`: `GET https://api.mdblist.com/search/any?query=${enc(title)}&limit=10`; bei `MdbListAuth.ApiKey` zusätzlich `&apikey=${enc(key)}`; bei `MdbListAuth.Bearer` Header `Authorization: Bearer $accessToken`.
  - JSON `search[]`: `title`, `year`, `type` (`movie`→`MOVIE`, `show`→`SHOW`, sonst überspringen), `ids`: `imdbid` oder `imdb`, `tmdbid`/`tmdb`, `traktid`/`trakt`, `tvdbid`/`tvdb`, `malid`/`mal`, `mdblist`; Zahlen dürfen als JSON-Zahl oder String kommen.
  - `byImdb(imdbId, kind)`: Typen `MOVIE → ["movie"]`, `SERIES → ["show"]`, `ANIME → ["show", "movie"]`; URL `https://api.mdblist.com/imdb/$type/${enc(imdbId)}` plus `?apikey=...` nur bei API-Key, sonst Bearer-Header. Pro Typ: `HttpError` mit Code 404 oder leeres Ergebnis → nächster Typ; alle anderen Fehler werfen. JSON-Objekt wie oben; `ids.imdb` muss gültig sein.
  - `HttpError` mit `HttpError(error.code, "https://api.mdblist.com")` neu werfen, damit weder Nachricht noch URL Schlüssel oder Token enthalten.

- [ ] **Step 4: Tests laufen lassen**

Run: wie Step 2. Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/de/nova/player/core/Net.kt \
  app/src/main/java/de/nova/player/metadata/MetadataProvider.kt \
  app/src/main/java/de/nova/player/metadata/ImdbSuggestionClient.kt \
  app/src/main/java/de/nova/player/metadata/TmdbClient.kt \
  app/src/main/java/de/nova/player/metadata/MdbListClient.kt \
  app/src/test/java/de/nova/player/MetadataProvidersTest.kt
git commit -m "Metadaten: IMDb-, TMDB- und MDBList-Abfragen"
```

---

### Task 4: Speicher, Berichte und Korrekturliste

**Files:**
- Create: `app/src/main/java/de/nova/player/metadata/MetadataStore.kt`
- Create: `app/src/main/java/de/nova/player/metadata/MetadataCorrections.kt`
- Create: `app/src/main/assets/metadata/corrections.json`
- Test: `app/src/test/java/de/nova/player/MetadataStoreTest.kt`, `app/src/test/java/de/nova/player/MetadataCorrectionsTest.kt`

**Interfaces:**
- Consumes: `TitleMetadata`, `MetadataReport`, `MetadataCorrection` aus Task 2.
- Produces:
  - `class MetadataStore(private val read: () -> String?, private val write: (String) -> Unit)` mit `get(key): TitleMetadata?`, `put(record)`, `reports(): List<MetadataReport>`, `putReport(report)`, `reportText(): String`, `MAX_RECORDS = 500`, `MAX_REPORTS = 200`.
  - `class MetadataCorrections(private val entries: Map<String, MetadataCorrection> = emptyMap())` mit `get(key): MetadataCorrection?`, `companion object { const val FORMAT = 1; fun parse(text: String?): MetadataCorrections?; fun load(assetText: String?, cachedText: String?): MetadataCorrections }`.
  - `app/src/main/assets/metadata/corrections.json` mit `{"format":1,"titles":[]}`.

- [ ] **Step 1: Failing Tests schreiben**

```kotlin
// MetadataStoreTest
@Test fun recordsAndReportsSurviveReload() {
    var file: String? = null
    fun store() = MetadataStore(read = { file }, write = { file = it })
    val rec = TitleMetadata("k", "Titel", 2024, Kind.ANIME, SourceId.ANIWORLD, null,
        ExternalIds(imdb = "tt21209876", mal = 52299), MetadataStatus.FILLED, MetadataOrigin.MDBLIST, 100, null)
    store().put(rec)
    store().putReport(MetadataReport(rec))
    val again = store()
    assertEquals("tt21209876", again.get("k")?.ids?.imdb)
    assertEquals(52299, again.reports().single().record.ids.mal)
    assertTrue(again.reportText().contains("Titel"))
    assertTrue(again.reportText().contains("https://aniworld.to/anime/solo-leveling"))
}

@Test fun brokenFileGivesEmptyStore() {
    var file = "{ kaputt"
    val store = MetadataStore(read = { file }, write = { file = it })
    assertNull(store.get("k"))
    store.put(TitleMetadata("k", "T", null, Kind.MOVIE, SourceId.FILMO, null, ExternalIds(),
        MetadataStatus.FAILED, MetadataOrigin.SOURCE, 1, null))
    assertEquals("k", MetadataStore(read = { file }, write = {}).get("k")?.key)
}

@Test fun reportIsReplacedByKeyAndListsAreCapped() {
    var file: String? = null
    val store = MetadataStore(read = { file }, write = { file = it })
    fun rec(i: Int) = TitleMetadata("k$i", "T$i", null, Kind.MOVIE, SourceId.FILMO, null,
        ExternalIds(), MetadataStatus.UNRESOLVED, MetadataOrigin.IMDB, i.toLong(), null)
    for (i in 0..MetadataStore.MAX_REPORTS) store.putReport(MetadataReport(rec(i)))
    assertEquals(MetadataStore.MAX_REPORTS, store.reports().size)
    assertNull(store.reports().firstOrNull { it.record.key == "k0" })
    store.putReport(MetadataReport(rec(1).copy(status = MetadataStatus.KEPT)))
    assertEquals(MetadataStatus.KEPT, store.reports().first { it.record.key == "k1" }.record.status)
}

// MetadataCorrectionsTest
@Test fun correctionsLoadCachedOverAssetAndKeepValidIds() {
    val asset = """{"format":1,"titles":[{"key":"a","ids":{"imdb":"tt1111111","mal":10}},{"key":"onlyAsset","ids":{"imdb":"tt3333333"}}]}"""
    val cached = """{"format":1,"titles":[{"key":"a","ids":{"imdb":"tt2222222","mal":20}},{"key":"bad","ids":{"imdb":"nope","mal":-1}},{"key":"onlyMal","ids":{"imdb":"bad","mal":52299}}]}"""
    val c = MetadataCorrections.load(asset, cached)
    assertEquals("tt2222222", c.get("a")?.ids?.imdb)
    assertEquals(20, c.get("a")?.ids?.mal)
    assertEquals("tt3333333", c.get("onlyAsset")?.ids?.imdb)
    assertNull(c.get("bad"))
    assertEquals(52299, c.get("onlyMal")?.ids?.mal)
    assertNull(c.get("onlyMal")?.ids?.imdb)
}

@Test fun correctionsParseRejectsBrokenData() {
    assertNull(MetadataCorrections.parse("{ kaputt"))
    assertNull(MetadataCorrections.parse("""{"format":2,"titles":[]}"""))
    assertTrue(MetadataCorrections.load("kein json", null).get("a") == null)
}
```

- [ ] **Step 2: Tests laufen lassen und Fehlschlag prüfen**

Run: `$GRADLE testDebugUnitTest --tests "de.nova.player.MetadataStoreTest" --tests "de.nova.player.MetadataCorrectionsTest" --console=plain --no-daemon`
Expected: FAIL (Klassen fehlen).

- [ ] **Step 3: Implementieren**

- `MetadataStore` wie `ContentCache`: JSON `{records, reports}`, `ignoreUnknownKeys = true`, lazy laden, kaputte Datei → leer. Schreiben über den übergebenen Writer. `put` ersetzt nach Key; bei mehr als `MAX_RECORDS` die kleinsten `checkedAt` entfernen. `putReport` ersetzt nach Key `record.key`; bei mehr als `MAX_REPORTS` die kleinsten `record.checkedAt` entfernen. `reports()` neueste zuerst (`record.checkedAt` absteigend). `reportText()` serialisiert die Berichtsliste als Pretty-JSON: enthält den Titel-Schlüssel aus `record.key` für die Korrektur, aber keine API-Schlüssel oder zusätzlichen Notizen.
- `MetadataCorrections` parst:
  `{"format":1,"titles":[{"key":"...","ids":{...},"note":"..."}]}`.
  - Falsches JSON oder `format != 1` → `null`; gültiges Format ohne Titel → leere Sammlung.
  - `key` trimmen, leere Keys verwerfen; doppelte Keys: letzter gewinnt.
  - IDs validieren: IMDb `MetadataMatcher.isValidImdb`; `mal`/`tmdb`/`trakt`/`tvdb` nur > 0; `mdblist` nicht leer. Ungültige Felder auf `null`, Eintrag verwerfen, wenn keine ID übrig bleibt.
  - `load(assetText, cachedText)`: beide parsen und die Maps zusammenführen, Cache gewinnt je Schlüssel (`assetEntries + cachedEntries`); kaputte oder fehlende Texte liefern leere Maps. So verdeckt ein alter Cache keine neuen eingebauten Korrekturen.
- Asset-Datei mit leerer Titel-Liste anlegen.

- [ ] **Step 4: Tests laufen lassen**

Run: wie Step 2. Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/de/nova/player/metadata/MetadataStore.kt \
  app/src/main/java/de/nova/player/metadata/MetadataCorrections.kt \
  app/src/main/assets/metadata/corrections.json \
  app/src/test/java/de/nova/player/MetadataStoreTest.kt \
  app/src/test/java/de/nova/player/MetadataCorrectionsTest.kt
git commit -m "Metadaten: Speicher, Berichte und Korrekturliste"
```

---

### Task 5: Auflöser mit TMDB, MDBList, Rückfall und Berichten

**Files:**
- Create: `app/src/main/java/de/nova/player/metadata/MetadataResolver.kt`
- Test: `app/src/test/java/de/nova/player/MetadataResolverTest.kt`

**Interfaces:**
- Consumes: `MetadataProvider`, `MetadataMatcher.decide`, `MetadataPolicy.isDue`, `MetadataStore`, `MetadataCorrections`, `MetadataOrigin.TMDB`.
- Produces:
  - `class MetadataResolver(private val imdb: MetadataProvider, private val mdb: MetadataProvider?, private val corrections: MetadataCorrections, private val store: MetadataStore, private val tmdb: MetadataProvider? = null, private val now: () -> Long = System::currentTimeMillis, private val onError: (Throwable) -> Unit = {}, private val episodeCount: (String) -> Int? = { null })`
  - `suspend fun resolve(query: MetadataQuery, force: Boolean = false): TitleMetadata`
  - `internal fun mergeCandidates(primary: List<MetadataCandidate>, secondary: List<MetadataCandidate>): List<MetadataCandidate>`

- [ ] **Step 1: Failing Tests schreiben**

```kotlin
private class FakeProvider(
    override val origin: MetadataOrigin,
    var hits: List<MetadataCandidate> = emptyList(),
    var byId: MetadataCandidate? = null,
    var error: Throwable? = null
) : MetadataProvider {
    var searches = 0
    var lookups = 0
    override suspend fun search(title: String, year: Int?, kind: Kind?): List<MetadataCandidate> {
        searches++; error?.let { throw it }; return hits
    }
    override suspend fun byImdb(imdbId: String, kind: Kind): MetadataCandidate? {
        lookups++; error?.let { throw it }; return byId
    }
}

private fun query(imdb: String? = "tt21209876", year: Int? = 2024) =
    MetadataQuery("https://aniworld.to/anime/solo-leveling", "Solo Leveling", year, Kind.ANIME, SourceId.ANIWORLD, imdb)

@Test fun curatedCorrectionWinsWithoutNetwork() = runBlocking {
    val imdb = FakeProvider(MetadataOrigin.IMDB)
    val mdb = FakeProvider(MetadataOrigin.MDBLIST, error = error("darf nicht laufen"))
    val tmdb = FakeProvider(MetadataOrigin.TMDB, error = error("darf nicht laufen"))
    val corrections = MetadataCorrections.parse("""{"format":1,"titles":[{"key":"https://aniworld.to/anime/solo-leveling","ids":{"imdb":"tt21209876","mal":52299}}]}""")!!
    var file: String? = null
    val store = MetadataStore({ file }, { file = it })
    val result = MetadataResolver(imdb, mdb, corrections, store, tmdb = tmdb).resolve(query())
    assertEquals(MetadataStatus.CURATED, result.status)
    assertEquals(MetadataOrigin.CORRECTION, result.origin)
    assertEquals(52299, result.ids.mal)
    assertEquals(0, imdb.searches + mdb.searches + tmdb.searches)
}

@Test fun sourceImdbIsConfirmedByMdbAndGetsMal() = runBlocking {
    val imdb = FakeProvider(MetadataOrigin.IMDB, error = error("darf nicht laufen"))
    val mdb = FakeProvider(MetadataOrigin.MDBLIST, hits = listOf(MetadataCandidate("Solo Leveling", 2024, MediaType.SHOW, ExternalIds(imdb = "tt21209876", mal = 52299))))
    var file: String? = null
    val store = MetadataStore({ file }, { file = it })
    val result = MetadataResolver(imdb, mdb, MetadataCorrections(), store).resolve(query())
    assertEquals(MetadataStatus.CONFIRMED, result.status)
    assertEquals(52299, result.ids.mal)
    assertEquals(MetadataOrigin.MDBLIST, result.origin)
    assertTrue(store.reports().isEmpty())
}

@Test fun wrongSourceIsCorrectedAndReported() = runBlocking {
    val mdb = FakeProvider(MetadataOrigin.MDBLIST, hits = listOf(MetadataCandidate("Solo Leveling", 2024, MediaType.SHOW, ExternalIds(imdb = "tt21209876", mal = 52299))))
    var file: String? = null
    val store = MetadataStore({ file }, { file = it })
    val result = MetadataResolver(FakeProvider(MetadataOrigin.IMDB), mdb, MetadataCorrections(), store).resolve(query(imdb = "tt0000001"))
    assertEquals(MetadataStatus.CORRECTED, result.status)
    assertEquals("tt21209876", result.ids.imdb)
    assertEquals(MetadataStatus.CORRECTED, store.reports().single().record.status)
}

@Test fun missingSourceUsesImdbWithoutKeyAndReportsFilled() = runBlocking {
    val imdb = FakeProvider(MetadataOrigin.IMDB, hits = listOf(MetadataCandidate("Solo Leveling", 2024, MediaType.SHOW, ExternalIds(imdb = "tt21209876"))))
    var file: String? = null
    val store = MetadataStore({ file }, { file = it })
    val result = MetadataResolver(imdb, null, MetadataCorrections(), store).resolve(query(imdb = null))
    assertEquals(MetadataStatus.FILLED, result.status)
    assertEquals(MetadataOrigin.IMDB, result.origin)
    assertEquals(MetadataStatus.FILLED, store.reports().single().record.status)
}

@Test fun tmdbOnlyFillsImdbAndTvdbWithoutMal() = runBlocking {
    val tmdb = FakeProvider(MetadataOrigin.TMDB, hits = listOf(MetadataCandidate("Solo Leveling", 2024, MediaType.SHOW,
        ExternalIds(imdb = "tt21209876", tmdb = 127532, tvdb = 12345), episodeCount = 12)))
    val imdb = FakeProvider(MetadataOrigin.IMDB, error = error("darf nicht laufen"))
    var file: String? = null
    val store = MetadataStore({ file }, { file = it })
    val result = MetadataResolver(imdb, null, MetadataCorrections(), store, tmdb = tmdb).resolve(query(imdb = null))
    assertEquals(MetadataStatus.FILLED, result.status)
    assertEquals(MetadataOrigin.TMDB, result.origin)
    assertEquals("tt21209876", result.ids.imdb)
    assertEquals(12345, result.ids.tvdb)
    assertNull(result.ids.mal)
}

@Test fun tmdbAndMdbMergeMalIntoBestCandidate() = runBlocking {
    val tmdb = FakeProvider(MetadataOrigin.TMDB, hits = listOf(MetadataCandidate("Solo Leveling", 2024, MediaType.SHOW,
        ExternalIds(imdb = "tt21209876", tmdb = 127532, tvdb = 12345), episodeCount = 12)))
    val mdb = FakeProvider(MetadataOrigin.MDBLIST, hits = listOf(MetadataCandidate("Solo Leveling", 2024, MediaType.SHOW,
        ExternalIds(imdb = "tt21209876", mal = 52299))))
    var file: String? = null
    val store = MetadataStore({ file }, { file = it })
    val result = MetadataResolver(FakeProvider(MetadataOrigin.IMDB, error = error("darf nicht laufen")), mdb,
        MetadataCorrections(), store, tmdb = tmdb).resolve(query())
    assertEquals(MetadataStatus.CONFIRMED, result.status)
    assertEquals(MetadataOrigin.TMDB, result.origin)
    assertEquals(52299, result.ids.mal)
    assertEquals(12345, result.ids.tvdb)
}

@Test fun tmdbFindVerifiesSourceImdb() = runBlocking {
    val tmdb = FakeProvider(MetadataOrigin.TMDB, byId = MetadataCandidate("Solo Leveling", 2024, MediaType.SHOW,
        ExternalIds(imdb = "tt21209876", tmdb = 127532, tvdb = 12345), episodeCount = 12))
    val imdb = FakeProvider(MetadataOrigin.IMDB, error = error("darf nicht laufen"))
    var file: String? = null
    val store = MetadataStore({ file }, { file = it })
    val result = MetadataResolver(imdb, null, MetadataCorrections(), store, tmdb = tmdb).resolve(query())
    assertEquals(MetadataStatus.CONFIRMED, result.status)
    assertEquals(MetadataOrigin.TMDB, result.origin)
    assertEquals(1, tmdb.lookups)
}

@Test fun tmdbFailureFallsBackToMdb() = runBlocking {
    val tmdb = FakeProvider(MetadataOrigin.TMDB, error = HttpError(401, "https://api.themoviedb.org"))
    val mdb = FakeProvider(MetadataOrigin.MDBLIST, hits = listOf(MetadataCandidate("Solo Leveling", 2024, MediaType.SHOW,
        ExternalIds(imdb = "tt21209876", mal = 52299))))
    var file: String? = null
    val errors = mutableListOf<Throwable>()
    val result = MetadataResolver(FakeProvider(MetadataOrigin.IMDB, error = error("darf nicht laufen")), mdb,
        MetadataCorrections(), MetadataStore({ file }, { file = it }), tmdb = tmdb, onError = { errors += it }).resolve(query())
    assertEquals(MetadataStatus.CONFIRMED, result.status)
    assertEquals(MetadataOrigin.MDBLIST, result.origin)
    assertEquals(1, errors.size)
}

@Test fun tmdbAndMdbFailureFallsBackToImdb() = runBlocking {
    val tmdb = FakeProvider(MetadataOrigin.TMDB, error = HttpError(401, "https://api.themoviedb.org"))
    val mdb = FakeProvider(MetadataOrigin.MDBLIST, error = HttpError(401, "https://api.mdblist.com"))
    val imdb = FakeProvider(MetadataOrigin.IMDB, hits = listOf(MetadataCandidate("Solo Leveling", 2024, MediaType.SHOW,
        ExternalIds(imdb = "tt21209876"))))
    var file: String? = null
    val errors = mutableListOf<Throwable>()
    val result = MetadataResolver(imdb, mdb, MetadataCorrections(), MetadataStore({ file }, { file = it }),
        tmdb = tmdb, onError = { errors += it }).resolve(query())
    assertEquals(MetadataStatus.CONFIRMED, result.status)
    assertEquals(MetadataOrigin.IMDB, result.origin)
    assertEquals(2, errors.size)
}

@Test fun mdbFailureFallsBackToImdb() = runBlocking {
    val imdb = FakeProvider(MetadataOrigin.IMDB, hits = listOf(MetadataCandidate("Solo Leveling", 2024, MediaType.SHOW, ExternalIds(imdb = "tt21209876"))))
    val mdb = FakeProvider(MetadataOrigin.MDBLIST, error = HttpError(401, "https://api.mdblist.com/x?apikey=geheim"))
    var file: String? = null
    val errors = mutableListOf<Throwable>()
    val result = MetadataResolver(imdb, mdb, MetadataCorrections(), MetadataStore({ file }, { file = it }), onError = { errors += it }).resolve(query())
    assertEquals(MetadataStatus.CONFIRMED, result.status)
    assertEquals(MetadataOrigin.IMDB, result.origin)
    assertEquals(1, errors.size)
    assertFalse(errors.single().message.orEmpty().contains("geheim"))
}

@Test fun bothProvidersFailKeepsSourceAndRetries() = runBlocking {
    val imdb = FakeProvider(MetadataOrigin.IMDB, error = error("kein Netz"))
    var file: String? = null
    val store = MetadataStore({ file }, { file = it })
    val resolver = MetadataResolver(imdb, null, MetadataCorrections(), store, now = { 1000L })
    val result = resolver.resolve(query())
    assertEquals(MetadataStatus.FAILED, result.status)
    assertEquals("tt21209876", result.ids.imdb)
    assertTrue(store.reports().isEmpty())
    assertTrue(MetadataPolicy.isDue(result, 1000 + MetadataPolicy.RETRY_FAILED_MS, false))
}

@Test fun freshRecordSkipsNetworkAndForceRepeats() = runBlocking {
    val mdb = FakeProvider(MetadataOrigin.MDBLIST, hits = listOf(MetadataCandidate("Solo Leveling", 2024, MediaType.SHOW, ExternalIds(imdb = "tt21209876", mal = 52299))))
    var file: String? = null
    val store = MetadataStore({ file }, { file = it })
    val resolver = MetadataResolver(FakeProvider(MetadataOrigin.IMDB), mdb, MetadataCorrections(), store, now = { 1000L })
    resolver.resolve(query())
    resolver.resolve(query())
    assertEquals(1, mdb.searches)
    resolver.resolve(query(), force = true)
    assertEquals(2, mdb.searches)
}
```

- [ ] **Step 2: Tests laufen lassen und Fehlschlag prüfen**

Run: `$GRADLE testDebugUnitTest --tests "de.nova.player.MetadataResolverTest" --console=plain --no-daemon`
Expected: FAIL (Klasse fehlt).

- [ ] **Step 3: Implementieren**

`resolve` in dieser Reihenfolge:
1. `corrections.get(query.key)` ist gesetzt → `TitleMetadata` mit `status = CURATED`, `origin = CORRECTION`, `ids = correction.ids`, `sourceImdb = query.sourceImdb`, `checkedAt = now()`, `note = correction.note`; speichern und zurückgeben. Keine Netzabfrage.
2. Vorhandenen Eintrag holen. Ist `!force` und `!MetadataPolicy.isDue(existing, now(), hasMdbList = mdb != null)` → `existing` zurückgeben.
3. Suchen: `tmdbHits` und `mdbHits` getrennt versuchen, sofern der jeweilige Anbieter gesetzt ist. Jeden Fehler (außer `CancellationException`) an `onError` geben und den Anbieter als `null` behandeln. Sind TMDB und/oder MDBList eingerichtet und mindestens eine Suche war erfolgreich, `candidates = mergeCandidates(tmdbHits.orEmpty(), mdbHits.orEmpty())`; `searchOrigin` ist `TMDB`, wenn `tmdbHits` nicht leer ist, sonst `MDBLIST`, wenn `mdbHits` nicht leer ist, sonst der erfolgreiche Anbieter (TMDB vor MDBList). Waren alle eingerichteten Anbieter nicht erfolgreich oder ist keiner eingerichtet, `imdb.search(query.title, query.year, query.kind)` versuchen; Fehler → `FAILED` mit `ids = ExternalIds(imdb = query.sourceImdb)`, `origin = MetadataOrigin.IMDB`, `note = "lookup_failed"` speichern und zurückgeben; kein Bericht. Eine erfolgreiche leere Suche ist gültig und löst keinen IMDb-Rückfall aus.
4. Quell-ID ergänzen: Ist `query.sourceImdb` gesetzt und kein Kandidat hat diese IMDb-ID, zuerst `tmdb?.byImdb(query.sourceImdb, query.kind)` versuchen, danach `mdb?.byImdb(...)`, falls weiterhin keiner die ID hat. Treffer anhängen; Fehler nur `onError`, nicht abbrechen. War die Kandidatenliste vorher leer und kommt der Treffer von TMDB bzw. MDBList, wird `origin` entsprechend gesetzt.
5. `mergeCandidates(primary, secondary)`: Schlüssel ist `imdb:<id>` (gültige IMDb-ID), sonst `tmdb:<id>`, sonst `title:<titleKey>|<year>|<type>`. Primärliste nach Schlüssel deduplizieren; für jeden Primärkandidaten einen Sekundärkandidaten mit gleichem Schlüssel suchen und IDs zusammenführen: `imdb`, `tmdb`, `tvdb`, `trakt`, `mal`, `mdblist` jeweils primär, sonst sekundär; `episodeCount` primär, sonst sekundär; Titel/Jahr/Typ vom Primärkandidaten. Nur sekundäre Kandidaten werden angehängt. So liefert TMDB die Struktur und MDBList die MAL-ID.
6. `val match = MetadataMatcher.decide(query, candidates, episodeCount)`. `MetadataResolver` bekommt dafür Konstruktor-Parameter `episodeCount: (String) -> Int? = { null }` (holt die Zahl aus den gecachten Details/Episoden zur Titel-URL, kein Netz). Kandidaten-Episodenzahl kommt aus `MetadataCandidate.episodeCount` (TMDB); MDBList/IMDb liefern keine.
7. `origin`: `KEPT` → `SOURCE`; `FAILED` → zuletzt versuchter Anbieter; sonst `searchOrigin` bzw. der Anbieter aus Schritt 4. Bei `UNRESOLVED` derselbe Suchanbieter.
8. `TitleMetadata` mit `checkedAt = now()` sowie `band = match.band`, `margin = match.margin`, `evidence = match.evidence` speichern. Bei Status `CORRECTED`, `FILLED`, `KEPT` oder `UNRESOLVED` `store.putReport(MetadataReport(record, candidates.take(5)))` aufrufen. Bei `CONFIRMED` keinen neuen Bericht anlegen und vorhandene Berichte nicht löschen. Ein neuer Bericht ersetzt den alten Report zu derselben Titel-URL (siehe `MetadataStore.putReport`).

- [ ] **Step 4: Tests laufen lassen**

Run: wie Step 2. Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/de/nova/player/metadata/MetadataResolver.kt \
  app/src/test/java/de/nova/player/MetadataResolverTest.kt
git commit -m "Metadaten: Auflöser mit TMDB, MDBList und Rückfall"
```

---

### Task 6: TMDB-Token, MDBList-OAuth, App-Verdrahtung und Start beim Abspielen

**Files:**
- Create: `app/src/main/java/de/nova/player/metadata/MetadataService.kt`
- Create: `app/src/main/java/de/nova/player/metadata/MdbListOAuth.kt`
- Create: `app/src/main/java/de/nova/player/player/PlaybackStartGate.kt`
- Modify: `app/src/main/java/de/nova/player/data/SettingsStore.kt`
- Modify: `app/src/main/java/de/nova/player/ui/Tv.kt` (`TvTextField` optionale Maskierung)
- Modify: `app/src/main/java/de/nova/player/ui/SettingsScreen.kt` (Abschnitt „Metadaten“ in `GeneralSettings`)
- Modify: `app/src/main/java/de/nova/player/NovaApp.kt`
- Modify: `app/src/main/java/de/nova/player/ui/PlayerScreen.kt` (`PlayerScreen`, `VideoSurface`)
- Modify: `app/build.gradle.kts` (`MDBLIST_CLIENT_ID`)
- Test: `app/src/test/java/de/nova/player/MetadataServiceTest.kt`, `app/src/test/java/de/nova/player/MdbListOAuthTest.kt`, `app/src/test/java/de/nova/player/PlaybackStartGateTest.kt`, `app/src/test/java/de/nova/player/BackupLogicTest.kt`

**Interfaces:**
- Consumes: Task 1–5.
- Produces:
  - `class MetadataService(private val scope: CoroutineScope, private val store: MetadataStore, private val corrections: () -> MetadataCorrections, private val loadDetails: suspend (Kind, String) -> Details?, private val tmdbToken: suspend () -> String, private val mdbAuth: suspend () -> MdbListAuth?, private val newResolver: (MetadataProvider?, MetadataProvider?, MetadataCorrections) -> MetadataResolver, private val now: () -> Long = System::currentTimeMillis, private val onError: (Throwable) -> Unit = {})` mit `fun ensure(kind: Kind, pageUrl: String, title: String)` und `suspend fun resolve(kind: Kind, titleUrl: String, title: String): TitleMetadata?`.
  - `Settings.tmdbToken: String = ""`, `Settings.mdbListKey: String = ""`, `Settings.mdbListAccessToken: String = ""`, `Settings.mdbListRefreshToken: String = ""`, `Settings.mdbListExpiresAt: Long = 0`; `SettingsStore.setTmdbToken`, `setMdbListKey`, `setMdbListTokens(accessToken, refreshToken, expiresAt)`, `clearMdbListTokens()`; DataStore-Keys `"tmdb_token"`, `"mdblist_key"`, `"mdblist_access_token"`, `"mdblist_refresh_token"`, `"mdblist_expires_at"`.
  - `class MdbListOAuth(private val clientId: String, private val now: () -> Long = System::currentTimeMillis)` mit `start(): DeviceCode`, `poll(deviceCode: String, interval: Int): PollResult`, `refresh(refreshToken: String): Tokens`, `revoke(token: String)`; `DeviceCode(deviceCode, userCode, verificationUri, verificationUriComplete, expiresIn, interval)`, `Tokens(accessToken, refreshToken, expiresAt)`, `PollResult.Pending(interval)`, `Approved(tokens)`, `Denied`, `Expired`.
  - `BuildConfig.MDBLIST_CLIENT_ID` (öffentliche Client-ID, leerer Platzhalter bis zur Registrierung im MDBList-Developer-Portal).
  - `NovaApp.mdbListAuth(): MdbListAuth?` (OAuth-Token, Refresh, API-Key-Rückfall).
  - `TvTextField(..., secret: Boolean = false)`.
  - `NovaApp.metadata: MetadataStore` (lateinit, `private set`).
  - `NovaApp.ensureMetadata(kind: Kind, pageUrl: String, title: String)` (nicht suspendierend, delegiert an `MetadataService.ensure`).
  - `class PlaybackStartGate { fun onPlayingChanged(isPlaying: Boolean): Boolean }`.
  - `VideoSurface(..., onPlaybackStarted: () -> Unit = {})`.

- [ ] **Step 1: Failing Tests schreiben**

In `MetadataServiceTest`:

```kotlin
@Test fun ensureRunsOncePerTitleAtATime() = runBlocking {
    val gate = CompletableDeferred<Unit>()
    var loads = 0
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    val store = MetadataStore({ null }, {})
    val service = MetadataService(scope, store, { MetadataCorrections() },
        { _, _ -> loads++; gate.await(); null }, { "" }, { null }, { _, _, _ -> error("nicht erreicht") })
    service.ensure(Kind.ANIME, "https://aniworld.to/anime/x/staffel-1/episode-1", "X")
    service.ensure(Kind.ANIME, "https://aniworld.to/anime/x/staffel-1/episode-2", "X")
    assertEquals(1, loads)
    scope.cancel()
    gate.complete(Unit)
}

@Test fun resolveSkipsFreshRecord() = runBlocking {
    val store = MetadataStore({ null }, {})
    val rec = TitleMetadata("https://aniworld.to/anime/x", "X", 2024, Kind.ANIME, SourceId.ANIWORLD,
        "tt21209876", ExternalIds(imdb = "tt21209876", mal = 52299), MetadataStatus.CONFIRMED, MetadataOrigin.MDBLIST, 1000, null)
    store.put(rec)
    var called = 0
    val service = MetadataService(CoroutineScope(SupervisorJob()), store, { MetadataCorrections() },
        { _, _ -> error("Details darf nicht laden") }, { "" }, { MdbListAuth.ApiKey("key") },
        { _, _, _ -> called++; error("nicht erreicht") }, now = { 2000L })
    assertEquals(rec, service.resolve(Kind.ANIME, rec.key, "X"))
    assertEquals(0, called)
}

@Test fun tmdbOnlyResolvesWithoutMdb() = runBlocking {
    Net.transport = { """{"d":[]}""" }
    Net.apiTransport = { _, _, _ -> """{"results":[]}""" }
    val store = MetadataStore({ null }, {})
    var gotTmdb: MetadataProvider? = null
    var gotMdb: MetadataProvider? = null
    val service = MetadataService(CoroutineScope(SupervisorJob()), store, { MetadataCorrections() },
        { _, _ -> null }, { "tmdb-token" }, { null },
        { tmdb, mdb, corrections ->
            gotTmdb = tmdb; gotMdb = mdb
            MetadataResolver(ImdbSuggestionClient(), mdb, corrections, store, tmdb = tmdb)
        }, now = { 1000L })
    service.resolve(Kind.ANIME, "https://aniworld.to/anime/x", "X")
    assertNotNull(gotTmdb)
    assertNull(gotMdb)
    Net.transport = null
    Net.apiTransport = null
}
```

In `MdbListOAuthTest` (setzt `Net.apiTransport` und räumt ihn in `@After` auf):

```kotlin
@Test fun deviceFlowStartsAndPollsPendingThenApproved() = runBlocking {
    val forms = mutableListOf<Map<String, String>>()
    var tokenCalls = 0
    Net.apiTransport = { url, _, form ->
        forms += form.orEmpty()
        when {
            url.endsWith("/oauth/device-authorization/") -> """{"device_code":"dev","user_code":"WDJB-MJHT","verification_uri":"https://mdblist.com/oauth/device/","verification_uri_complete":"https://mdblist.com/oauth/device/?user_code=WDJB-MJHT","expires_in":300,"interval":5}"""
            url.endsWith("/oauth/token/") && form?.get("grant_type") == "urn:ietf:params:oauth:grant-type:device_code" -> {
                tokenCalls++
                if (tokenCalls == 1) """{"error":"authorization_pending"}"""
                else """{"access_token":"access","token_type":"Bearer","expires_in":2592000,"refresh_token":"refresh","scope":"write"}"""
            }
            else -> error("unerwartet: $url")
        }
    }
    val oauth = MdbListOAuth("client-id", now = { 1000L })
    val code = oauth.start()
    assertEquals("WDJB-MJHT", code.userCode)
    assertEquals("dev", code.deviceCode)
    assertTrue(oauth.poll(code.deviceCode, code.interval) is MdbListOAuth.PollResult.Pending)
    val approved = oauth.poll(code.deviceCode, code.interval)
    assertTrue(approved is MdbListOAuth.PollResult.Approved)
    val tokens = (approved as MdbListOAuth.PollResult.Approved).tokens
    assertEquals("access", tokens.accessToken)
    assertEquals("refresh", tokens.refreshToken)
    assertEquals(1000L + 2592000_000L, tokens.expiresAt)
    assertEquals("client-id", forms.first()["client_id"])
    assertEquals("write", forms.first()["scope"])
}

@Test fun deviceFlowHandlesDeniedAndExpired() = runBlocking {
    Net.apiTransport = { url, _, form ->
        when (form?.get("device_code")) {
            "denied" -> """{"error":"access_denied"}"""
            "expired" -> """{"error":"expired_token"}"""
            else -> error("unerwartet: $url")
        }
    }
    val oauth = MdbListOAuth("client-id")
    assertEquals(MdbListOAuth.PollResult.Denied, oauth.poll("denied", 5))
    assertEquals(MdbListOAuth.PollResult.Expired, oauth.poll("expired", 5))
}

@Test fun refreshTokenUsesClientId() = runBlocking {
    var form: Map<String, String> = emptyMap()
    Net.apiTransport = { _, _, f ->
        form = f.orEmpty()
        """{"access_token":"neu","token_type":"Bearer","expires_in":2592000,"refresh_token":"refresh2","scope":"write"}"""
    }
    val tokens = MdbListOAuth("client-id", now = { 5000L }).refresh("refresh1")
    assertEquals("neu", tokens.accessToken)
    assertEquals("refresh2", tokens.refreshToken)
    assertEquals("refresh_token", form["grant_type"])
    assertEquals("refresh1", form["refresh_token"])
    assertEquals("client-id", form["client_id"])
}
```

In `PlaybackStartGateTest`:

```kotlin
@Test fun gateOpensOnlyOnFirstPlayingTrue() {
    val gate = PlaybackStartGate()
    assertFalse(gate.onPlayingChanged(false))
    assertTrue(gate.onPlayingChanged(true))
    assertFalse(gate.onPlayingChanged(true))
    assertFalse(gate.onPlayingChanged(false))
    assertFalse(gate.onPlayingChanged(true))
}
```

In `BackupLogicTest`:

```kotlin
@Test fun metadataTokensAreNotInBackup() {
    val text = BackupLogic.encode(emptyList(), emptyList(), 1L, BackupLogic.settingsOf(Settings(
        tmdbToken = "tmdb-geheim", mdbListKey = "key-geheim",
        mdbListAccessToken = "access-geheim", mdbListRefreshToken = "refresh-geheim", mdbListExpiresAt = 123L)))
    assertFalse(text.contains("geheim"))
    assertFalse(text.contains("tmdbToken"))
    assertFalse(text.contains("mdbListAccessToken"))
}
```

- [ ] **Step 2: Tests laufen lassen und Fehlschlag prüfen**

Run: `$GRADLE testDebugUnitTest --tests "de.nova.player.MetadataServiceTest" --tests "de.nova.player.MdbListOAuthTest" --tests "de.nova.player.PlaybackStartGateTest" --tests "de.nova.player.BackupLogicTest" --console=plain --no-daemon`
Expected: FAIL (Klassen/Felder fehlen).

- [ ] **Step 3: Implementieren**

- `MetadataService`:
  - `ensure(kind, pageUrl, title)`: `titleUrl = Sources.of(kind).titleUrl(pageUrl)` (Fehler → return). Ein `HashSet<String>` hält laufende Jobs, synchronized; pro `titleUrl` nur einen Job im übergebenen `scope` starten; im `finally` entfernen. `CancellationException` weiterwerfen, andere Fehler an `onError`.
  - `resolve(kind, titleUrl, title)`: `val token = tmdbToken()` und `val auth = mdbAuth()` einmal lesen (Cancellation weiterwerfen; Fehler → leer/`null`). Korrektur und alten Eintrag holen; wenn `corrections().get(titleUrl) == null` und `old != null` und `!MetadataPolicy.isDue(old, now(), hasMdbList = auth != null)` → `old` zurückgeben. Sonst Details über `loadDetails(kind, titleUrl)` holen (Cancellation weiterwerfen; Fehler → `onError`, `null`). `MetadataQuery(titleUrl, details?.title?.takeIf { it.isNotBlank() } ?: title, MetadataMatcher.parseYear(details?.year), kind, Sources.of(kind).id, details?.imdbId)` bauen. `tmdb = token.trim().takeIf { it.isNotBlank() }?.let(::TmdbClient)`; `mdb = auth?.let(::MdbListClient)`; `newResolver(tmdb, mdb, corrections()).resolve(query)`.
- `MdbListOAuth`:
  - `start()`: `POST https://api.mdblist.com/oauth/device-authorization/` mit Formular `client_id`, `scope=write`; JSON `device_code`, `user_code`, `verification_uri`, `verification_uri_complete` (optional), `expires_in`, `interval`.
  - `poll(deviceCode, interval)`: `POST https://api.mdblist.com/oauth/token/` mit `grant_type=urn:ietf:params:oauth:grant-type:device_code`, `device_code`, `client_id`. JSON `error`: `authorization_pending` → `Pending(interval)`; `slow_down` → `Pending(interval + 5)`; `access_denied` → `Denied`; `expired_token` → `Expired`; anderer Fehler → werfen. Erfolg: `Approved(Tokens(access_token, refresh_token, now() + expires_in * 1000L))`.
  - `refresh(refreshToken)`: `POST /oauth/token/` mit `grant_type=refresh_token`, `refresh_token`, `client_id`; Tokens wie oben.
  - `revoke(token)`: `POST /oauth/revoke_token/` mit `token`, `client_id`; Fehler ignorieren. Alle Aufrufe über `Net.apiPostForm`; keine Tokens in URLs oder Fehlermeldungen.
- `app/build.gradle.kts`: in `defaultConfig` `buildConfigField("String", "MDBLIST_CLIENT_ID", "\"\"")` ergänzen. Kommentar: Client-ID aus dem MDBList-Developer-Portal (Device-Code-App) eintragen; sie ist öffentlich, kein Secret. Leer → OAuth-Schaltfläche in der UI deaktiviert.
- `NovaApp`:
  - `metadata` mit Datei `metadata.json` im `filesDir` wie `ContentCache` über `cacheWriter` initialisieren.
  - Korrekturen beim Start: Asset `metadata/corrections.json` als Text lesen und mit `filesDir/metadata_corrections.json` über `MetadataCorrections.load(assetText, cachedText)` laden; `@Volatile private var metadataCorrections`.
  - Einmal pro Prozess im `scope`: `updateRepo` lesen; wenn nicht leer, `https://raw.githubusercontent.com/${repo.trim().trim('/')}/main/app/src/main/assets/metadata/corrections.json` holen, mit `MetadataCorrections.load(assetText, remoteText)` prüfen/mergen, bei Erfolg per `cacheWriter` als `metadata_corrections.json` schreiben und `metadataCorrections` ersetzen. Fehler still ignorieren. GSX-Aliaslisten (`VERIFIED_ANIWORLD_TITLE_ALIASES`) kommen erst als Korrekturen in `corrections.json`.
  - `mdbListAuth()`: Einstellungen lesen. Gültiges OAuth-Access-Token (nicht leer, `expiresAt == 0L` oder `now < expiresAt - 60_000`) → `MdbListAuth.Bearer`. Sonst Refresh-Token und `BuildConfig.MDBLIST_CLIENT_ID` nicht leer → `MdbListOAuth(...).refresh(...)` versuchen; Erfolg → Tokens speichern und `Bearer`; Fehler → `Diagnose.record("Metadaten", it)` und weiter. Danach API-Schlüssel nicht leer → `MdbListAuth.ApiKey`; sonst `null`. Keine Tokens/Schlüssel loggen.
  - `metadataService = MetadataService(scope, metadata, { metadataCorrections }, { kind, titleUrl -> ... }, { settings.flow.first().tmdbToken }, { mdbListAuth() }, { tmdb, mdb, corrections -> MetadataResolver(ImdbSuggestionClient(), mdb, corrections, metadata, tmdb = tmdb, onError = { Diagnose.record("Metadaten", it) }, episodeCount = { key -> cache.savedDetails(key)?.seasons?.sumOf { season -> cache.episodes(season.url)?.episodes?.size ?: 0 }?.takeIf { it > 0 } }) })`.
  - `loadDetails`: `cache.savedDetails(titleUrl)`; wenn `null` oder (bei `kind != MOVIE` und `imdbId == null`) frisch `Sources.of(kind).details(titleUrl)` holen und `cache.putDetails`; Fehler tolerieren und auf vorhandene Details bzw. `null` zurückfallen.
  - `fun ensureMetadata(kind: Kind, pageUrl: String, title: String) = metadataService.ensure(kind, pageUrl, title)`.
- `SettingsStore`: Felder und DataStore-Keys wie in den Interfaces; Flow liest `tmdbToken`, `mdbListKey`, `mdbListAccessToken`, `mdbListRefreshToken` als `orEmpty()`, `mdbListExpiresAt` als `toLongOrNull() ?: 0L`. `setTmdbToken`/`setMdbListKey` trimmen und auf 500 bzw. 200 Zeichen begrenzen. `setMdbListTokens` speichert Access/Refresh/Ablauf; `clearMdbListTokens` entfernt die drei OAuth-Keys. Nichts davon in `BackupSettings`/`settingsOf`/`applyBackup` aufnehmen.
- `TvTextField`: Parameter `secret: Boolean = false`; `visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None` (Importe `androidx.compose.ui.text.input`).
- `GeneralSettings` in `SettingsScreen`: eigener Abschnitt `SettingsDivider()` + `SectionTitle("Metadaten")`.
  - TMDB: `TvTextField` mit `remember(settings.tmdbToken)` und `secret = true`, Label „TMDB API Read Access Token (optional)“, `FilledTonalButton` „Speichern“. Text: „Optional. Mit Token liefert TMDB IMDb- und TVDB-IDs sowie die Episodenzahl. Ohne Token bleiben MDBList und IMDb.“
  - MDBList-Status: „MDBList: OAuth verbunden“ / „MDBList: API-Schlüssel gesetzt“ / „MDBList: nicht verbunden“. Wenn `BuildConfig.MDBLIST_CLIENT_ID` leer: Hinweis „OAuth nicht verfügbar: Client-ID fehlt.“; sonst `FilledTonalButton` „Mit MDBList anmelden“. Beim Klick `MdbListOAuth(BuildConfig.MDBLIST_CLIENT_ID).start()`, `user_code` und `verification_uri` (bzw. `verification_uri_complete`) anzeigen, dann in einer Coroutine mit `delay(interval * 1000L)` pollen, bis `Approved` (Tokens speichern, Status „Verbunden.“), `Denied` („Abgebrochen.“) oder `Expired` („Code abgelaufen.“). Bei `Pending` neuen Intervallwert übernehmen. „Abmelden“ löscht Tokens lokal und ruft best-effort `revoke(accessToken)` auf.
  - API-Schlüssel-Rückfall: `TvTextField` mit `remember(settings.mdbListKey)` und `secret = true`, Label „MDBList API-Schlüssel (Fallback, optional)“, `FilledTonalButton` „Speichern“. Text: „OAuth ist der empfohlene Weg. Der API-Schlüssel ist der Rückfall, wenn OAuth fehlt oder nicht erneuert werden kann. Ohne MDBList gibt es keine MAL-ID und kein AniSkip; der generische Skip-Knopf bleibt. Tokens und Schlüssel bleiben auf diesem Gerät und sind nicht in der Sicherung.“ Nach Speichern „Gespeichert.“ / bei leerem Feld „Schlüssel entfernt.“; keine Tokens/Schlüssel loggen.
- `PlaybackStartGate`: merkt sich `started`; `onPlayingChanged(isPlaying)` gibt nur beim ersten `true` `true` zurück. `VideoSurface` legt `val gate = remember(stream) { PlaybackStartGate() }` an und ruft im Listener `if (gate.onPlayingChanged(isPlaying)) onPlaybackStarted()` auf; Pause/Resume löst nicht erneut aus. In `PlayerScreen` im `key(now.url)`-Block `onPlaybackStarted = { app.ensureMetadata(kind, active.url, showTitle) }` setzen. Keine Ermittlung beim Öffnen von Detailseite/Liste oder bei fehlgeschlagenem Streamstart.

- [ ] **Step 4: Tests und Build prüfen**

Run: `$GRADLE testDebugUnitTest --tests "de.nova.player.MetadataServiceTest" --tests "de.nova.player.MdbListOAuthTest" --tests "de.nova.player.PlaybackStartGateTest" --tests "de.nova.player.BackupLogicTest" --tests "de.nova.player.MetadataMatcherTest" --tests "de.nova.player.MetadataResolverTest" --console=plain --no-daemon`
Expected: PASS. Zusätzlich `$GRADLE compileDebugKotlin --console=plain --no-daemon` → BUILD SUCCESSFUL. Der UI-Trigger und der OAuth-Dialog sind nur verdrahtet, nicht auf Gerät/TV geprüft.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/de/nova/player/metadata/MetadataService.kt \
  app/src/main/java/de/nova/player/metadata/MdbListOAuth.kt \
  app/src/main/java/de/nova/player/player/PlaybackStartGate.kt \
  app/src/main/java/de/nova/player/data/SettingsStore.kt \
  app/src/main/java/de/nova/player/ui/Tv.kt \
  app/src/main/java/de/nova/player/ui/SettingsScreen.kt \
  app/src/main/java/de/nova/player/NovaApp.kt \
  app/src/main/java/de/nova/player/ui/PlayerScreen.kt \
  app/build.gradle.kts \
  app/src/test/java/de/nova/player/MetadataServiceTest.kt \
  app/src/test/java/de/nova/player/MdbListOAuthTest.kt \
  app/src/test/java/de/nova/player/PlaybackStartGateTest.kt \
  app/src/test/java/de/nova/player/BackupLogicTest.kt
git commit -m "Metadaten: TMDB-Token, MDBList-OAuth und Start beim Abspielen"
```

---

### Task 7: Bericht in der Diagnose teilbar machen

**Files:**
- Modify: `app/src/main/java/de/nova/player/ui/SettingsScreen.kt` (`SettingsScreen`, `InfoSettings`, `DiagnoseSection`)
- Modify: `app/src/main/java/de/nova/player/ui/App.kt` (Aufruf von `SettingsScreen`)
- Test: `app/src/test/java/de/nova/player/MetadataStoreTest.kt` (nur falls `reportText` noch nicht geprüft)

**Interfaces:**
- Consumes: `MetadataStore.reports()`, `MetadataStore.reportText()`, `NovaApp.metadata`.
- Produces: `SettingsScreen(store: SettingsStore, library: LibraryStore, metadata: MetadataStore)`; Diagnose-Knopf „Metadaten-Bericht teilen“.

- [ ] **Step 1: Implementieren**

- `AppNavHost` in `App.kt` übergibt `app.metadata` an `SettingsScreen`; `SettingsScreen` reicht es bis `InfoSettings(metadata)` und `DiagnoseSection(metadata)` durch.
- In `DiagnoseSection` im vorhandenen `FlowRow` zusätzlich einen `FilledTonalButton` anzeigen, wenn `metadata.reports().isNotEmpty()`:
  - Text „Metadaten-Bericht teilen“.
  - Baut wie der Protokoll-Knopf einen `Intent(Intent.ACTION_SEND)` mit `type = "text/plain"`, `EXTRA_SUBJECT = "Nova Metadaten-Bericht"`, `EXTRA_TEXT = metadata.reportText()`; `Intent.createChooser(..., "Metadaten-Bericht teilen")`, `FLAG_ACTIVITY_NEW_TASK`, `runCatching { context.startActivity(pick) }`.
  - Hinweis unter dem Abschnitt: „Der Metadaten-Bericht enthält Titel, Jahre, Kennungen, Coverage-Stufe, Abstand, Belege und den Quell-Schlüssel, aber keine Tokens oder API-Schlüssel. Er wird nur geteilt, wenn du ihn sendest.“
  - Kein automatisches Senden, kein Löschen der Berichte durch das Teilen.
- `wrapLog` bleibt für das Protokoll; Berichtstext nicht kürzen.
- Die Übernahme eines geteilten Berichts in `app/src/main/assets/metadata/corrections.json` folgt dem Ablauf in der Spec Abschnitt 7; die Datei bleibt in diesem Task zunächst leer.

- [ ] **Step 2: Tests und Build prüfen**

Run: `$GRADLE testDebugUnitTest --console=plain --no-daemon`
Expected: alle Unit-Tests PASS.
Run: `$GRADLE assembleDebug --console=plain --no-daemon`
Expected: BUILD SUCCESSFUL.
Hinweis: UI auf Gerät/TV nicht automatisch testbar; nicht als geprüft melden.

- [ ] **Step 3: Commit**

```bash
git add app/src/main/java/de/nova/player/ui/SettingsScreen.kt \
  app/src/main/java/de/nova/player/ui/App.kt
git commit -m "Metadaten: Bericht in der Diagnose teilen"
```

---

### Task 8: Skip-Daten, Provider-Kette, Typfilter und Cache

**Files:**
- Create: `app/src/main/java/de/nova/player/skip/SkipModels.kt`
- Create: `app/src/main/java/de/nova/player/skip/SkipStore.kt`
- Create: `app/src/main/java/de/nova/player/skip/SkipProviders.kt`
- Create: `app/src/main/java/de/nova/player/skip/SkipRepository.kt`
- Modify: `app/src/main/java/de/nova/player/core/Net.kt` (`apiPostJson`, `jsonTransport`)
- Test: `app/src/test/java/de/nova/player/SkipProvidersTest.kt`, `app/src/test/java/de/nova/player/SkipStoreTest.kt`, `app/src/test/java/de/nova/player/SkipRepositoryTest.kt`

**Interfaces:**
- Consumes: `Kind`, `Net.apiText`, `Net.apiTransport`, `Net.apiPostJson`, `Net.jsonTransport`, `HttpError`.
- Produces:
  - `Net.jsonTransport: (suspend (url: String, headers: Map<String, String>, json: String) -> String)?` und `Net.apiPostJson(url: String, json: String, headers: Map<String, String> = emptyMap()): String` (POST mit `Content-Type: application/json`; Test-Seam sonst OkHttp).
  - `enum class SkipType { INTRO, RECAP, OPENING, ENDING, CREDITS, PREVIEW, MIXED_OPENING, MIXED_ENDING }`
  - `data class SkipStamp(val type: SkipType, val startMs: Long, val endMs: Long)`
  - `data class SkipQuery(val titleKey: String, val title: String, val year: Int?, val kind: Kind, val season: Int?, val episode: Int, val absoluteEpisode: Int?, val durationMs: Long, val imdbId: String?, val tmdbId: Int?, val malId: Int?)`
  - `interface SkipProvider { val name: String; val supportedKinds: Set<Kind>; suspend fun fetch(query: SkipQuery): List<SkipStamp> }`
  - `class AniSkipProvider`, `class TheIntroDbProvider`, `class IntroDbProvider`, `class AnimeSkipProvider(private val clientId: suspend () -> String)`
  - `class SkipStore(private val read: () -> String?, private val write: (String) -> Unit)` mit `get(key: String, now: Long): List<SkipStamp>?`, `put(key: String, stamps: List<SkipStamp>, now: Long)`, `companion object { fun key(query: SkipQuery): String; const val NON_EMPTY_TTL_MS = 7L * 24 * 60 * 60 * 1000; const val EMPTY_TTL_MS = 6L * 60 * 60 * 1000; const val MAX_RECORDS = 500 }`
  - `class SkipRepository(private val providers: List<SkipProvider>, private val store: SkipStore, private val now: () -> Long = System::currentTimeMillis, private val onError: (Throwable) -> Unit = {})` mit `suspend fun load(query: SkipQuery): SkipResult`
  - `data class SkipResult(val stamps: List<SkipStamp>, val source: String?, val cached: Boolean)`

- [ ] **Step 1: Failing Tests schreiben**

In `SkipProvidersTest` (`Net.apiTransport` und `Net.jsonTransport` in `@Before`/`@After` zurücksetzen):

```kotlin
@Test fun aniSkipNeedsMalIdAndAnime() = runBlocking {
    var calls = 0
    Net.apiTransport = { _, _, _ -> calls++; "{\"found\":false,\"results\":[]}" }
    val provider = AniSkipProvider()
    val base = SkipQuery("key", "Solo Leveling", 2024, Kind.ANIME, 1, 1, 1, 1_400_000, null, null, null)
    assertTrue(provider.fetch(base).isEmpty())
    assertEquals(0, calls)
    assertTrue(provider.fetch(base.copy(kind = Kind.SERIES, malId = 52299)).isEmpty())
    assertEquals(0, calls)
    provider.fetch(base.copy(malId = 52299))
    assertEquals(1, calls)
}

@Test fun aniSkipMapsIntervals() = runBlocking {
    Net.apiTransport = { url, _, _ ->
        assertTrue(url.startsWith("https://api.aniskip.com/v2/skip-times/52299/1?"))
        assertTrue(url.contains("types[]=op"))
        assertTrue(url.contains("episodeLength=1400"))
        """{"found":true,"results":[{"interval":{"startTime":10.0,"endTime":100.0},"skipType":"op","skipId":"1","episodeLength":1400.0}]}"""
    }
    val stamps = AniSkipProvider().fetch(SkipQuery("key", "X", null, Kind.ANIME, 1, 1, 1, 1_400_000, null, null, 52299))
    assertEquals(listOf(SkipStamp(SkipType.OPENING, 10_000, 100_000)), stamps)
}

@Test fun introDbSkipsLowConfidenceAndUsesFallbackIds() = runBlocking {
    Net.apiTransport = { url, _, _ ->
        assertTrue(url.startsWith("https://api.introdb.app/segments?imdb_id=tt1&season=1&episode=2"))
        """{"intro":{"start_ms":1000,"end_ms":5000,"confidence":0.4},"recap":{"start_sec":10.0,"end_sec":20.0},"outro":{"start_ms":90000,"end_ms":95000,"confidence":0.9}}"""
    }
    val stamps = IntroDbProvider().fetch(SkipQuery("key", "X", null, Kind.SERIES, 1, 2, 2, 1_400_000, "tt1", 5, null))
    assertEquals(listOf(SkipStamp(SkipType.RECAP, 10_000, 20_000), SkipStamp(SkipType.ENDING, 90_000, 95_000)), stamps)
}
```

```kotlin
@Test fun animeSkipDisabledWithoutClientId() = runBlocking {
    var calls = 0
    Net.jsonTransport = { _, _, _ -> calls++; "{}" }
    val query = SkipQuery("key", "Solo Leveling", 2024, Kind.ANIME, 1, 1, 1, 1_400_000, null, null, null)
    assertTrue(AnimeSkipProvider { "" }.fetch(query).isEmpty())
    assertEquals(0, calls)
}

@Test fun animeSkipUsesClientIdAndMapsTimestamps() = runBlocking {
    Net.jsonTransport = { url, headers, json ->
        assertEquals("https://api.anime-skip.com/graphql", url)
        assertEquals("client-123", headers["X-Client-ID"])
        assertTrue(json.contains("searchShows"))
        """{\"data\":{\"searchShows\":[{\"name\":\"Solo Leveling\",\"originalName\":null,\"seasonCount\":1,\"episodeCount\":1,\"baseDuration\":24.0,\"episodes\":[{\"number\":\"1\",\"absoluteNumber\":\"1\",\"season\":\"1\",\"timestamps\":[{\"at\":10.0,\"type\":{\"name\":\"Intro\"}},{\"at\":40.0,\"type\":{\"name\":\"Recap\"}},{\"at\":1300.0,\"type\":{\"name\":\"Credits\"}}]}]}]}}"""
    }
    val stamps = AnimeSkipProvider { "client-123" }.fetch(SkipQuery("key", "Solo Leveling", 2024, Kind.ANIME, 1, 1, 1, 1_400_000, null, null, null))
    assertEquals(listOf(SkipStamp(SkipType.INTRO, 10_000, 40_000), SkipStamp(SkipType.RECAP, 40_000, 1_300_000), SkipStamp(SkipType.CREDITS, 1_300_000, 1_400_000)), stamps)
}
```

In `SkipRepositoryTest`:

```kotlin
private class FakeSkipProvider(override val name: String, override val supportedKinds: Set<Kind>, var result: List<SkipStamp> = emptyList(), var error: Throwable? = null) : SkipProvider {
    var calls = 0
    override suspend fun fetch(query: SkipQuery): List<SkipStamp> { calls++; error?.let { throw it }; return result }
}

@Test fun firstNonEmptyWinsAndTypeFilterSkipsUnsupported() = runBlocking {
    val ani = FakeSkipProvider("AniSkip", setOf(Kind.ANIME), listOf(SkipStamp(SkipType.OPENING, 0, 1000)))
    val intro = FakeSkipProvider("IntroDB", setOf(Kind.SERIES), listOf(SkipStamp(SkipType.INTRO, 0, 2000)))
    val repo = SkipRepository(listOf(ani, intro), SkipStore({ null }, {}))
    val result = repo.load(SkipQuery("key", "X", null, Kind.SERIES, 1, 1, 1, 1000, "tt1", null, null))
    assertEquals(listOf(SkipStamp(SkipType.INTRO, 0, 2000)), result.stamps)
    assertEquals("IntroDB", result.source)
    assertEquals(0, ani.calls)
}

@Test fun providerErrorContinuesAndEmptyErrorIsNotCached() = runBlocking {
    val bad = FakeSkipProvider("AniSkip", setOf(Kind.ANIME), error = HttpError(500, "x"))
    val good = FakeSkipProvider("IntroDB", setOf(Kind.ANIME), listOf(SkipStamp(SkipType.INTRO, 0, 1000)))
    var file: String? = null
    val repo = SkipRepository(listOf(bad, good), SkipStore({ file }, { file = it }))
    val query = SkipQuery("key", "X", null, Kind.ANIME, 1, 1, 1, 1000, "tt1", null, null)
    assertEquals("IntroDB", repo.load(query).source)
    val emptyBad = FakeSkipProvider("AniSkip", setOf(Kind.ANIME), error = HttpError(500, "x"))
    val empty = SkipRepository(listOf(emptyBad), SkipStore({ file }, { file = it }))
    assertTrue(empty.load(query.copy(episode = 2)).stamps.isEmpty())
    assertEquals(1, emptyBad.calls) // file did not get an empty entry for episode 2
    empty.load(query.copy(episode = 2))
    assertEquals(2, emptyBad.calls)
}

@Test fun cacheHitAvoidsNetwork() = runBlocking {
    var file: String? = null
    val store = SkipStore({ file }, { file = it })
    store.put(SkipStore.key(SkipQuery("key", "X", null, Kind.ANIME, 1, 1, 1, 1000, null, null, null)), listOf(SkipStamp(SkipType.INTRO, 0, 1000)), 1000)
    val provider = FakeSkipProvider("AniSkip", setOf(Kind.ANIME), listOf(SkipStamp(SkipType.OPENING, 0, 2000)))
    val repo = SkipRepository(listOf(provider), store, now = { 2000 })
    val result = repo.load(SkipQuery("key", "X", null, Kind.ANIME, 1, 1, 1, 1000, null, null, 52299))
    assertTrue(result.cached)
    assertEquals(0, provider.calls)
}
```

In `SkipStoreTest`: TTL 7 Tage für nicht-leer, 6 Stunden für leer, `MAX_RECORDS`-Kürzung, kaputtes JSON → leer, Schlüssel enthält Staffel und Folge.

- [ ] **Step 2: Implementieren**

- `SkipModels.kt`: `@Serializable` für `SkipType`, `SkipStamp`, `SkipQuery`.
- `SkipStore.kt`: JSON-Datei `{"format":1,"entries":[{"key":...,"stamps":[...],"fetchedAt":...}]}`; `get` prüft `now - fetchedAt <= (if (stamps.isEmpty()) EMPTY_TTL_MS else NON_EMPTY_TTL_MS)`; `put` ersetzt gleichen Schlüssel, entfernt die ältesten Einträge über `MAX_RECORDS`; kaputte Daten → leer; `write` bei Änderung; keine Tokens/Schlüssel.
- `SkipProviders.kt`: AniSkip/TheIntroDB/IntroDB über `Net.apiText(url)`, AnimeSkip über `Net.apiPostJson(...)`. Ungültige Segmente (`startMs < 0`, `endMs <= startMs`) verwerfen und nach `startMs` sortieren. AniSkip: `supportedKinds = setOf(Kind.ANIME)`, ohne `malId` leer, Episode `absoluteEpisode ?: episode`, URL wie Spec 8.2, `op → OPENING`, `ed → ENDING`, `recap → RECAP`, `mixed-op → MIXED_OPENING`, `mixed-ed → MIXED_ENDING`. TheIntroDB: `supportedKinds = setOf(Kind.MOVIE, Kind.SERIES, Kind.ANIME)`, ohne `tmdbId` und `imdbId` leer, bei Nicht-Film ohne `season` leer, URL `v4/media`, Felder `intro`, `credits`, `recap`, `preview`. IntroDB: `supportedKinds = setOf(Kind.SERIES, Kind.ANIME)`, braucht `imdbId` und `season`, `confidence < 0.5` verwerfen, `start_ms`/`end_ms` oder `start_sec * 1000`/`end_sec * 1000`, `intro → INTRO`, `recap → RECAP`, `outro → ENDING`.

- `Net.kt`: `jsonTransport` als Test-Seam; `apiPostJson` nutzt `jsonTransport?.invoke(url, headers, json)` und sonst OkHttp `POST` mit `MediaType "application/json"`, `User-Agent`, `Accept: application/json` und den übergebenen Headern.
- `AnimeSkipProvider`: `supportedKinds = setOf(Kind.ANIME)`. `val id = clientId().trim()`; ist `id` leer, leer zurückgeben, ohne Anfrage. GraphQL per `Net.apiPostJson("https://api.anime-skip.com/graphql", json, mapOf("X-Client-ID" to id, "Accept" to "*/*"))`: `searchShows(search: "<Titel>", limit: 1)` mit `name`, `originalName`, `seasonCount`, `episodeCount`, `baseDuration`, `episodes { number absoluteNumber season baseDuration timestamps { at type { name } } }`. Show zuordnen über `asciiName` (nur `a-z0-9`, Kleinschreibung) von `name`/`originalName` gegen `query.title`; keine passende Show → leer. Episode über `absoluteNumber == (absoluteEpisode ?: episode)` oder `number == episode`. Zeitstempel: `Intro`/`New Intro` → `INTRO`, `Recap` → `RECAP`, `Credits` → `CREDITS`, `Preview` → `PREVIEW`, `Mixed Credits` → `MIXED_ENDING`; andere Namen ignorieren. Ende = nächster gültiger Zeitstempel oder `query.durationMs`. Segmente validieren und sortieren. Show-Antwort im Speicher pro normalisiertem Titel 1 Stunde cachen; kein Cache bei Fehler.
- `SkipRepository.kt`: `SkipStore.key(query)` = `"${query.titleKey}|${query.season ?: 0}|${query.episode}"`. `load`: Cache-Treffer → `SkipResult(stamps, null, true)`. Sonst Provider der Reihe nach, nur wenn `query.kind in provider.supportedKinds`; `try { fetch } catch (c: CancellationException) throw c catch (t: Throwable) { hadError = true; onError(t); continue }`. Nicht-leer → sortiert cachen und zurückgeben. Nach der Kette: wenn `!hadError` leer cachen; immer leeres `SkipResult` zurückgeben. Fehler nicht cachen.

- [ ] **Step 3: Tests und Build prüfen**

Run: `$GRADLE testDebugUnitTest --tests "de.nova.player.SkipProvidersTest" --tests "de.nova.player.SkipStoreTest" --tests "de.nova.player.SkipRepositoryTest" --console=plain --no-daemon`
Expected: PASS. Zusätzlich `$GRADLE compileDebugKotlin --console=plain --no-daemon` → BUILD SUCCESSFUL.

- [ ] **Step 4: Commit**

```bash
git add app/src/main/java/de/nova/player/skip/SkipModels.kt \
  app/src/main/java/de/nova/player/skip/SkipStore.kt \
  app/src/main/java/de/nova/player/skip/SkipProviders.kt \
  app/src/main/java/de/nova/player/skip/SkipRepository.kt \
  app/src/main/java/de/nova/player/core/Net.kt \
  app/src/test/java/de/nova/player/SkipProvidersTest.kt \
  app/src/test/java/de/nova/player/SkipStoreTest.kt \
  app/src/test/java/de/nova/player/SkipRepositoryTest.kt
git commit -m "Skip: echte Segmente, Provider-Kette, Typfilter und Cache"
```

---

### Task 9: Player: echte Segmente, Auto-Skip, Nächste Folge, TV-Fokus und Rückfall

**Files:**
- Create: `app/src/main/java/de/nova/player/player/SkipController.kt`
- Create: `app/src/main/java/de/nova/player/player/SkipFallback.kt`
- Modify: `app/src/main/java/de/nova/player/ui/PlayerScreen.kt`
- Modify: `app/src/main/java/de/nova/player/data/SettingsStore.kt`
- Modify: `app/src/main/java/de/nova/player/ui/SettingsScreen.kt`
- Modify: `app/src/main/java/de/nova/player/NovaApp.kt`
- Test: `app/src/test/java/de/nova/player/SkipControllerTest.kt`, `app/src/test/java/de/nova/player/SkipFallbackTest.kt`

**Interfaces:**
- Consumes: Task 6 und Task 8, `MetadataStore`, `MetadataService.resolve`, `Sources.of(kind).titleUrl`, `ContentCache`.
- Produces:
  - `data class SkipSettings(val autoEnabled: Boolean = false, val countdownSeconds: Int = 5, val autoTypes: Set<SkipType> = SkipType.entries.toSet())`
  - `data class SkipUiState(val visible: Boolean, val stamp: SkipStamp?, val label: String, val countdownSeconds: Int?, val nextEpisode: Boolean, val fallback: Boolean)`
  - `sealed interface SkipAction { data object None; data class SeekTo(val positionMs: Long); data object NextEpisode }`
  - `data class SkipSeek(val id: Int, val positionMs: Long)`
  - `class SkipController(private val settings: SkipSettings, private val now: () -> Long = System::currentTimeMillis, private val skipMarginMs: Long = 500L, private val nextEpisodeThresholdMs: Long = 20_000L)` mit `fun setStamps(stamps: List<SkipStamp>, fallback: Boolean)`, `fun onPosition(positionMs: Long, durationMs: Long, hasNextEpisode: Boolean): SkipUiState`, `fun onSkipPressed(): SkipAction`, `fun onUserInteraction()`, `fun onPause()`, `fun onSeek(positionMs: Long)`, `fun consumeAutoAction(): SkipAction`.
  - `object SkipFallback { fun shouldShow(positionMs: Long, alreadySkipped: Boolean): Boolean; fun target(positionMs: Long): Long }`
  - `Settings.skipAutoEnabled: Boolean = false`, `Settings.skipAutoCountdownSeconds: Int = 5`, `Settings.skipAutoTypes: Set<String> = SkipType.entries.map { it.name }.toSet()`, `Settings.animeSkipClientId: String = ""`; DataStore-Keys `"skip_auto_enabled"`, `"skip_auto_countdown"`, `"skip_auto_types"`, `"animeskip_client_id"`.
  - `NovaApp.skipRepository: SkipRepository`, `NovaApp.resolveMetadata(kind: Kind, pageUrl: String, title: String): TitleMetadata?`, `NovaApp.absoluteEpisode(kind: Kind, pageUrl: String, season: Int, number: Int): Int`.

- [ ] **Step 1: Failing Tests schreiben**

In `SkipControllerTest`:

```kotlin
private val intro = SkipStamp(SkipType.INTRO, 10_000, 40_000)
private val ending = SkipStamp(SkipType.ENDING, 1_380_000, 1_400_000)

@Test fun showsSegmentOnlyInsideAndNextEpisodeNearEnd() {
    var clock = 0L
    val c = SkipController(SkipSettings(autoEnabled = false), now = { clock })
    c.setStamps(listOf(intro, ending), fallback = false)
    assertFalse(c.onPosition(9_999, 1_400_000, true).visible)
    val state = c.onPosition(10_000, 1_400_000, true)
    assertTrue(state.visible); assertEquals("Intro überspringen", state.label); assertFalse(state.nextEpisode)
    val end = c.onPosition(1_380_000, 1_400_000, true)
    assertTrue(end.nextEpisode); assertEquals("Nächste Folge", end.label)
    assertFalse(c.onPosition(1_400_000, 1_400_000, true).visible)
}

@Test fun autoSkipCountsDownAndCancelDeclines() {
    var clock = 0L
    val c = SkipController(SkipSettings(autoEnabled = true, countdownSeconds = 5), now = { clock })
    c.setStamps(listOf(intro), fallback = false)
    val first = c.onPosition(10_000, 1_400_000, false)
    assertEquals(5, first.countdownSeconds)
    clock = 5_000
    c.onPosition(10_500, 1_400_000, false)
    assertEquals(SkipAction.SeekTo(40_500), c.consumeAutoAction())

    val c2 = SkipController(SkipSettings(autoEnabled = true, countdownSeconds = 5), now = { 0L })
    c2.setStamps(listOf(intro), fallback = false)
    c2.onPosition(10_000, 1_400_000, false)
    c2.onUserInteraction()
    assertNull(c2.consumeAutoAction())
    c2.onPosition(10_000, 1_400_000, false)
    assertNull(c2.onPosition(10_000, 1_400_000, false).countdownSeconds)
}
```

In `SkipFallbackTest`: `shouldShow(2_999, false) == false`, `3_000`/`120_000` true, `120_001` false, `alreadySkipped` false, `target(10_000) == 95_000`.

- [ ] **Step 2: Implementieren**

- `SkipFallback`: `START_MS = 3_000L`, `END_MS = 120_000L`, `JUMP_MS = 85_000L`; `shouldShow(positionMs, alreadySkipped) = !alreadySkipped && positionMs in START_MS..END_MS`; `target(positionMs) = positionMs + JUMP_MS`.
- `SkipController`: Segmente nach `startMs` sortieren; aktives Segment ist das erste mit `startMs <= position < endMs`. Labeltabelle: `INTRO → „Intro überspringen“`, `RECAP → „Rückblick überspringen“`, `OPENING → „Opening überspringen“`, `ENDING → „Abspann überspringen“`, `CREDITS → „Credits überspringen“`, `PREVIEW → „Vorschau überspringen“`, `MIXED_OPENING → „Mixed Opening überspringen“`, `MIXED_ENDING → „Mixed Ending überspringen“`; bei `hasNextEpisode && durationMs > 0 && durationMs - stamp.endMs < 20_000` Label „Nächste Folge“. `onSkipPressed` gibt `NextEpisode` bzw. `SeekTo(endMs + 500)`; nach dem Sprung Segment als erledigt merken. Auto-Skip nur bei `autoEnabled`, `stamp.type in autoTypes`, nicht abgelehnt und nicht Fallback: Deadline beim ersten Aktivwerden setzen; `countdownSeconds` = aufgerundete Restzeit; bei Restzeit 0 `SeekTo`/`NextEpisode` als Auto-Aktion. `onUserInteraction`/`onPause` während des Countdowns: Deadline löschen, Segment in `declined` aufnehmen. `onSeek`: aktives Segment und Aktion zurücksetzen; bei `position < stamp.startMs - 1_000` Segment aus `declined` entfernen. Fallback-Modus: `SkipFallback.shouldShow`, Label „Überspringen“, einmal pro Folge, kein Auto-Skip und kein `NextEpisode`. Dasselbe aktive Segment startet den Countdown bei Positions-Updates nicht neu.
- `NovaApp`: `skipStore = SkipStore({ lese filesDir/skip.json }, { schreibe filesDir/skip.json })`, `skipRepository = SkipRepository(listOf(AniSkipProvider(), TheIntroDbProvider(), IntroDbProvider(), AnimeSkipProvider { settings.flow.first().animeSkipClientId }), skipStore, onError = { Diagnose.record("Skip", it) })`. `resolveMetadata(kind, pageUrl, title) = metadataService.resolve(kind, Sources.of(kind).titleUrl(pageUrl), title)`. `absoluteEpisode(kind, pageUrl, season, number)`: aus `cache.savedDetails(titleUrl)` und `cache.episodes` die Folgen früherer Staffeln zählen und `number` addieren; ohne Daten `number`.
- `SettingsStore`: Felder und DataStore-Keys wie oben; `skipAutoCountdownSeconds` auf `0..10` begrenzen; `skipAutoTypes` als `Set<String>` speichern, unbekannte Namen ignorieren, leer = keine automatischen Typen; `animeSkipClientId` trimmen und auf 200 Zeichen begrenzen. Nicht geheim, aber Client-ID nicht in Sicherung/Logs.
- `SettingsScreen` in `GeneralSettings`: Abschnitt „Skip“ mit `Switch` „Automatisch überspringen“ (Standard aus), Countdown `TvTextField` oder Slider 0–10 s (Standard 5), und `FlowRow` mit auswählbaren Typen („Intro“, „Rückblick“, „Opening“, „Abspann“, „Credits“, „Vorschau“, „Mixed Opening“, „Mixed Ending“). Text: „Ohne Auswahl wird nichts automatisch übersprungen. Der generische Knopf überspringt nie automatisch.“ Dazu `TvTextField` mit `secret = true`, Label „AnimeSkip Client-ID (optional)“, `FilledTonalButton` „Speichern“. Text: „Optional. Ohne Client-ID ist AnimeSkip aus. Client-ID unter anime-skip.com/account/api-clients erstellen. Bleibt auf diesem Gerät und nicht in der Sicherung.“ Nach Speichern „Gespeichert.“ / leer „AnimeSkip aus.“; keine Client-ID loggen.
- `PlayerScreen`: pro Folge `var skipStamps by remember(now.url) { mutableStateOf<List<SkipStamp>?>(null) }` und `var durationMs by remember(now.url) { mutableStateOf(0L) }` (im `onPosition` setzen). Nach Wiedergabestart und `durationMs > 0`: `val meta = withTimeoutOrNull(5_000) { app.resolveMetadata(kind, now.url, showTitle) }`; `SkipQuery(titleKey = Sources.of(kind).titleUrl(now.url), title = meta?.title ?: showTitle, year = meta?.year, kind = kind, season = if (kind == Kind.MOVIE) null else now.season, episode = now.number, absoluteEpisode = app.absoluteEpisode(kind, now.url, now.season, now.number), durationMs = durationMs, imdbId = meta?.ids?.imdb, tmdbId = meta?.ids?.tmdb, malId = meta?.ids?.mal)`; `skipStamps = try { app.skipRepository.load(query).stamps } catch (c: kotlinx.coroutines.CancellationException) { throw c } catch (t: Throwable) { Diagnose.record("Skip", t); emptyList() }`. Timeout/Fehler → leer → Fallback. Solange `skipStamps == null`, kein Fallback.
- `SkipController` mit `settings` aus `Settings` bauen; nach Laden `setStamps(skipStamps, fallback = skipStamps.isEmpty())`.
- `VideoSurface`: Parameter `onPosition: (Long, Long) -> Unit = { _, _ -> }`, `onSeek: (Long) -> Unit = {}` und `skipSeek: SkipSeek? = null`. Im 500-ms-Loop `onPosition(player.currentPosition, player.duration.coerceAtLeast(0))`. `LaunchedEffect(skipSeek)` springt bei != null auf `min(skipSeek.positionMs, duration)` (wenn `duration > 0`) und ruft `onSeek(neuePosition)`; `PlayerScreen` gibt `controller.onSeek(positionMs)` weiter. `onUserInteraction` und `onPlayingChanged(false)` an Controller melden.
- Overlay oben rechts: `FilledTonalButton` mit `ui.label` und ` (${ui.countdownSeconds})`, wenn Countdown läuft; `onClick` → `controller.onSkipPressed()` → Aktion ausführen. Nach `onPosition` `controller.consumeAutoAction()` prüfen und ausführen. `SeekTo` setzt `skipSeek = SkipSeek(++seekId, positionMs)`. `NextEpisode` nutzt denselben Weg wie Autoplay (`nextEpisode(source, active.url, active.number)`), setzt `now = NowPlaying(...)` sofort und ohne Countdown; `advancing` schützt vor Doppelstart.
- TV-Fokus: `FocusRequester` für den Skip-Knopf; auf TV bei Wechsel `visible=false → true` `requestFocus()`, wenn kein Dialog/Overlay offen ist; beim Ausblenden `playerFocusRequest++`. Auf Handy kein Auto-Fokus. Knopf bleibt fokussierbar.
- Fallback: `skipStamps?.isEmpty() == true` → `SkipController` im Fallback-Modus; Knopf „Überspringen“ von 3 s bis 120 s, einmal, +85 s, kein Auto-Skip, kein „Nächste Folge“. Gibt es echte Segmente, nie Fallback.

- [ ] **Step 3: Tests und Build prüfen**

Run: `$GRADLE testDebugUnitTest --tests "de.nova.player.SkipControllerTest" --tests "de.nova.player.SkipFallbackTest" --console=plain --no-daemon`
Expected: PASS. Zusätzlich `$GRADLE compileDebugKotlin --console=plain --no-daemon` → BUILD SUCCESSFUL. UI, Auto-Fokus und Fernbedienung sind nur verdrahtet, nicht auf Gerät/TV geprüft; nicht als geprüft melden.

- [ ] **Step 4: Commit**

```bash
git add app/src/main/java/de/nova/player/player/SkipController.kt \
  app/src/main/java/de/nova/player/player/SkipFallback.kt \
  app/src/main/java/de/nova/player/ui/PlayerScreen.kt \
  app/src/main/java/de/nova/player/data/SettingsStore.kt \
  app/src/main/java/de/nova/player/ui/SettingsScreen.kt \
  app/src/main/java/de/nova/player/NovaApp.kt \
  app/src/test/java/de/nova/player/SkipControllerTest.kt \
  app/src/test/java/de/nova/player/SkipFallbackTest.kt
git commit -m "Player: echte Skip-Segmente, Auto-Skip, Nächste Folge und TV-Fokus"
```
