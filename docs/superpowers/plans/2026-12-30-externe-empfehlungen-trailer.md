# Externe Empfehlungen und Trailer Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Nova bietet zwei standardmäßig ausgeschaltete Optionen in den Einstellungen: ähnliche Titel von TMDB (Filme), IMDb (Serien, Rückfall TMDB) und AniList (Anime), die vor der Anzeige gegen den eigenen Bestand geprüft werden, sowie Trailer von TMDB/AniList, die erst beim Klick auf den Trailer-Knopf geladen werden.

**Architecture:** `SimilarTitles` (Genre-Seiten der eigenen Quellen) bleibt die lokale Standardvariante und der Rückfall. Für die optionale externe Variante holen `TmdbClient`, `ImdbGraphqlClient` und `AniListClient` nur Titelnamen; `ExternalCatalog` sucht jeden Kandidaten über die bestehenden Quellensuchen (höchstens 4 parallel, höchstens 16 Kandidaten, höchstens 12 s) und behält nur Treffer als `Card`. `ExternalSimilar` wählt den Anbieter nach Art, löst fehlende Kennungen einmal über `MetadataService` auf und cached die bestätigte Reihe 30 Minuten im Speicher. `ExternalTrailer` holt einen YouTube-Link erst auf Knopfdruck (Quell-Trailer hat immer Vorrang) und cached ihn 6 Stunden im Speicher.

**Tech Stack:** Kotlin 17, Jetpack Compose (nur `DetailScreen` und `SettingsScreen`), OkHttp über `Net`, kotlinx.serialization, JUnit 4, kotlinx-coroutines-test. Keine neuen Bibliotheken, keine neuen Abhängigkeiten.

**Spec:** Nutzeranfrage vom 30.12.2026 (dieser Plan, keine separate Designdatei). Bestehende Regeln: `AGENTS.md` (optionale Dienste, Quellen nicht offen benennen), `docs/superpowers/plans/2026-12-28-hd-filme-filmquelle.md` (zweite Filmquelle, TMDB-IDs). Messungen vom 30.12.2026 sind unten festgehalten.

## Ausgangslage und Entscheidungen (vor der Umsetzung lesen)

### Suche: Worauf bauen die Vorschläge auf? (keine Änderung in diesem Plan)

- `HomeScreen` startet nach 350 ms Tipppause ab 2 Zeichen dieselbe Suche wie für die Treffer: `SearchLogic.all` bei „Alle Kategorien“, sonst `SearchLogic.one` für die gewählte Kategorie, mit derselben Einstellung `extraMovieSource`.
- Danach filtert `SearchSuggestLogic.titles(SearchLogic.rank(hits, clean).cards, clean)`: nur Titel, deren Name den Suchtext enthält (exakt, Anfang, ganzes Wort, sonst irgendwo), ohne Dubletten, höchstens 6.
- Kein Verlauf, kein externer Dienst, kein dauerhafter Cache. Das ist so gewollt und bleibt unverändert.

### Anbieter für ähnliche Titel

| Art | Anbieter | Aufruf | Kennung | Messung 30.12.2026 |
|---|---|---|---|---|
| Film | TMDB (offizielle API, eingebauter Token vorhanden) | `GET /movie/{id}/recommendations?language=de-DE&page=1` | `Details.tmdbId` (zweite Filmquelle) oder `ExternalIds.tmdb` aus `MetadataStore`/`MetadataService` | 401 ohne Token in 0,17 s; echte Antwort üblich ~0,2–0,5 s |
| Serie | IMDb GraphQL, danach TMDB als Rückfall | `POST https://api.graphql.imdb.com/` mit `Title.moreLikeThisTitles(first: 20)`; Rückfall `GET /tv/{id}/recommendations` | `Details.imdbId` (Quellseite) oder `ExternalIds.imdb`; TMDB-ID aus `ExternalIds.tmdb` | IMDb 200 in 0,25–0,37 s, 3 KB; deutsche Titel |
| Anime | AniList GraphQL (öffentliche API, kein Schlüssel) | `POST https://graphql.anilist.co`, `Media(idMal).recommendations(sort: RATING_DESC, perPage: 20)` | `ExternalIds.mal` (MAL-ID aus den Metadaten) | 200 in 0,18 s, 4,7 KB |

- **IMDb „Mehr wie diese“:** Der IMDb-GraphQL-Endpunkt ist nicht offiziell dokumentiert. Ohne die Kopfzeilen `x-imdb-client-name: imdb-web-next`, `x-imdb-user-country: DE`, `x-imdb-user-language: de-DE` (plus `Origin`/`Referer` `https://www.imdb.com`) antwortet er mit 403; mit ihnen liefert `moreLikeThisTitles` deutsche Titeln wie „House of the Dragon“ oder „Der Herr der Ringe: Die Ringe der Macht“. Die Antwort enthält den Hinweis, dass keine kommerzielle/öffentliche Nutzung erlaubt ist. Der Endpunkt kann sich ohne Ankündigung ändern oder sperren. Deshalb: IMDb zuerst, bei Fehler oder leerem Ergebnis TMDB für Serien, sonst bleibt die lokale Genre-Reihe. Wenn das Risiko zu groß ist, vor der Umsetzung auf „nur TMDB für Serien“ umstellen; die Tasks 1–6 bleiben fast gleich.
- **Anime mit AniList statt IMDb:** AniList ist auf Anime spezialisiert, liefert Community-Empfehlungen sortiert nach Stimmen, hat eine dokumentierte öffentliche API ohne Schlüssel und liefert im selben Dienst auch den Trailer. IMDb würde für Anime eine eigene Titelsuche oder eine IMDb-ID brauchen und trifft deutsche AniWorld-Titel schlechter. Voraussetzung ist die MAL-ID; fehlt sie (z. B. wenn die Metadaten-Auflösung scheitert), bleibt die lokale Genre-Reihe.
- **TMDB-IDs:** Die zweite Filmquelle trägt die TMDB-ID in der Titel-URL (`Details.tmdbId`). Die erste Filmquelle hat keine TMDB-ID auf der Seite. Serien haben die IMDb-ID auf der Titelseite; MAL-IDs für Anime kommen aus dem Metadatenspeicher. Fehlt eine Kennung, löst `ExternalSimilar`/`ExternalTrailer` sie einmal über `NovaApp.resolveMetadata` auf (TMDB ist eingebaut, MDBList-Schlüssel vorhanden), höchstens 6 s lang; die Abfrage läuft im App-Scope weiter. Nur wenn die jeweilige Option an ist.

### Trailer

- Quell-Trailer (`Details.trailerUrl` von der Titelseite) bleibt immer zuerst: kein Netz, Knopf wie bisher.
- Option „Externe Trailer“ an: Der Knopf erscheint auch ohne Quell-Trailer (online). Beim Klick wird zuerst der Quell-Trailer geöffnet, falls vorhanden; sonst werden Film/Serie über TMDB `/movie|tv/{id}/videos?language=de-DE` (bei leerem Ergebnis einmal `en-US`) und Anime über AniList `Media.trailer` (YouTube, sonst TMDB-Rückfall) gefragt. Bevorzugt wird `official` + `Trailer`, dann `Trailer`, dann `official` + `Teaser`, dann `Teaser`; nur YouTube-Links.
- Kein Abruf beim Öffnen der Detailseite; Zwischenspeicher 6 Stunden im App-Speicher. Offline kein Knopf und keine Abfrage.

### Bestand prüfen: Aufwand

Gemessen am 30.12.2026 in der Testumgebung:

- AniWorld-Suche: 0,73–0,77 s, 40–46 KB HTML pro Anfrage.
- SerienStream-Suche: 1,0 s, 227 KB HTML pro Anfrage.
- Filmo war aus der Testumgebung gesperrt (403); im Betrieb ähnlich wie die anderen Quellen (ca. 0,5–1,5 s, 100–300 KB).
- TMDB/IMDb/AniList: 0,2–0,5 s pro Anfrage.

Festgelegte Grenzen in `ExternalCatalog`:

- `LIMIT = 10` bestätigte Titel, `PROVIDER_LIMIT = 20` Kandidaten vom Anbieter, `MAX_CHECKS = 16` Kandidaten werden höchstens geprüft.
- `WORKERS = 4` Kandidaten gleichzeitig; `SEARCH_TIMEOUT_MS = 6_000`, `TOTAL_TIMEOUT_MS = 12_000` gesamt.
- Prüfung in Wellen zu 4; nach jeder Welle hört die Schleife auf, wenn 10 Treffer erreicht sind oder das Gesamtbudget abgelaufen ist. Ein Suchfehler oder Timeout zählt als „nicht im Bestand“ und blockiert die anderen nicht.
- Filme: zuerst die erste Filmquelle; nur wenn dort kein Treffer und `extraMovieSource` an ist, wird die zweite Filmquelle gefragt. Die zweite Filmquelle wird ohne Personen-Suche aufgerufen (kein zusätzlicher TMDB-Personenabruf).
- Serien: nur Serienquelle. Anime: nur Animequelle (nicht `SearchLogic.one`, das zusätzlich den Serien-Index und IMDb-Abgleich mit bis zu 4 s Budget startet).
- Ergebnis: typisch 2–4 s bis zur externen Reihe (erste Welle nach ~1 s sichtbar, aber die Reihe wird erst als Ganzes gesetzt), hart begrenzt auf ~12 s Prüfung + 6 s Kennungsauflösung. Daten pro ungecachtem Öffnen: Anime ca. 0,4–0,7 MB, Serie ca. 1–3,6 MB, Film dazwischen. Danach 30 Minuten im App-Speicher gecacht; erneutes Öffnen kostet kein Netz. Schalter aus: 0 externe Anfragen.
- Die lokale Genre-Reihe (`SimilarTitles.load`) wird zuerst geladen und bleibt sichtbar, wenn extern nichts oder zu wenig kommt; eine nicht-leere externe Reihe ersetzt sie.

### Einstellungen und Grenzen

- Beide Optionen sind Standard **aus** (`AGENTS.md`: lokale Variante ist Standard). Neue Sektion „Empfehlungen und Trailer“ unter „Dienste & Netz“ (sichtbar auch ohne „Externe Metadaten verwenden“). Beide Werte reisen in der Sicherung mit.
- In UI-Texten keine Namen der Film-, Serien- oder Anime-Quellen. TMDB, IMDb und AniList sind Metadaten-Dienste und werden wie bisher in den Einstellungen genannt.
- Kein Plakatabruf von externen Diensten: angezeigt werden die `Card`s aus der eigenen Quellensuche. Keine neuen Berechtigungen, kein Datenbankschema, keine neue Abhängigkeit, keine Version/kein Release in diesem Plan.
- Grenzen: Zwischenspeicher nur im App-Speicher (nach Neustart neu); Titelsuche nutzt den lokalisierten Haupttitel des Anbieters (alternative Schreibweisen werden nur beim Vergleich geprüft, nicht zusätzlich gesucht); Neuverfilmungen mit gleichem Titel und unbekanntem Jahr auf der Quellkarte können den falschen Titel treffen; AniList und IMDb brauchen eine Kennung, sonst lokale Reihe; IMDb kann ausfallen oder sich ändern; ohne YouTube-Treffer gibt es keinen externen Trailer.

## Global Constraints

- Android `minSdk 22`, `compileSdk 34`, `targetSdk 34`, `jvmTarget 17`; keine neuen Abhängigkeiten, keine SDK-/AGP-Upgrades, Fire TV unverändert.
- Netz nur über `de.nova.player.core.Net`; `CancellationException` wird nie geschluckt und immer weitergeworfen. Tokens, Schlüssel und URLs (außer neutralen Hosts in bestehenden Diagnose-Mustern) nie loggen oder anzeigen.
- Quellen nicht offen benennen: keine Quellnamen, Domains oder Hosts in neuen UI-Texten, Hinweisen, Fehlermeldungen oder Commits. Interne Klassennamen und URLs bleiben unverändert.
- Optionale Dienste nur ausführen, wenn der zugehörige Schalter an ist. Schalter aus heißt: keine Anbieterabfrage, keine Kennungsauflösung für diese Funktion, kein geänderter Ablauf. Externe Abfragen laufen nur für die geöffnete Detailseite; Trailer nur beim Klick.
- Keine Änderung an Suche/Vorschlägen, Startseite, Player, Downloads, Tracking, Datenbankschema oder Sicherungsformat (nur zwei neue optionale Einstellungsfelder in der Sicherung).
- Jeder Task endet mit Tests und einem eigenen Commit auf dem aktuellen Branch. Dieser Plan selbst ändert nur `docs/`.
- Test-Setup für alle Tasks:

```bash
export JAVA_HOME="$PWD/scratch/tools/jdk-17.0.21.1+2" ANDROID_HOME="$PWD/scratch/tools/sdk"
GRADLE="$PWD/scratch/tools/gradle-8.7/bin/gradle"
```

## Review Focus

Diese fünf Fälle sind nicht durch den einfachen Trefferfall abgedeckt. Jeder Fall hat einen Test in dem Task, der den Code besitzt.

1. **Anbieter fällt aus, Kennung fehlt, Abbruch:** Fällt IMDb aus, nutzt die Serie TMDB; fällt beides aus oder fehlt die Kennung, bleibt die lokale Reihe ohne Absturz und ohne wiederholte Auflösung. `CancellationException` wird aus Anbieter-, Such- und Auflöse-Aufrufen weitergereicht. Tests in Task 1 (`imdbInvalidIdMakesNoRequestAndErrorsThrow`), Task 2 (`verifyCancellationIsRethrown`), Task 3 (`seriesFallsBackToTmdbWhenImdbFails`, `animeUsesAniListWithMalIdAndNeedsMalId`, `providerCancellationIsRethrownAndOwnTitleIsDropped`), Task 4 (`cancellationFromAniListIsRethrown`).
2. **Nur abspielbare Titel, Neuverfilmung, Schreibweisen:** Ein externer Titel, der nicht im Bestand ist, erscheint nicht; eine Neuverfilmung mit falschem Jahr wird verworfen; alternative Schreibweisen und Aliasse treffen; kurze Titel treffen nicht in längeren Titeln; die zweite Filmquelle springt nur bei Fehlschlag der ersten ein; Anime fragt nur die Animequelle. Tests in Task 2 (`bestUsesAliasesAndRejectsWrongYear`, `bestDoesNotMatchShortTitleInsideLongTitle`, `verifySkipsUnplayableAndUsesExtraFilmSourceOnlyOnMiss`, `verifyAnimeSearchesOnlyAnimeSource`).
3. **Grenzen und Zeitbudget:** Höchstens 16 Kandidaten, 10 Treffer, 4 parallel, eine hängende Suche blockiert die Welle höchstens bis zum Timeout, das Gesamtbudget beendet die Prüfung mit den bisherigen Treffern. Tests in Task 2 (`verifyStopsAtLimitAndMaxChecks`, `verifyHangingSearchTimesOutForThatCandidateOnly`, `verifyStopsAtTotalBudget`).
4. **Schalter, Sicherung, kein Abruf bei aus:** Beide Optionen sind standardmäßig aus, reisen in der Sicherung mit und werden nur bei an aufgerufen. Tests in Task 4 (`shouldFetchExternalOnlyWithoutLocalLinkWhenEnabledAndOnline`), Task 5 (`externalDiscoverSwitchesDefaultOffAndTravelWithBackup`), Task 3 (`animeUsesAniListWithMalIdAndNeedsMalId`).
5. **Trailer nur auf Klick, Quell-Trailer zuerst, Zwischenspeicher:** Ein vorhandener Quell-Trailer löst keine externe Abfrage aus; ein zweiter Klick nutzt den Zwischenspeicher; abgelaufener Zwischenspeicher fragt erneut; Anime nimmt AniList und fällt nur bei Fehler/leer auf TMDB zurück. Tests in Task 4 (`shouldFetchExternalOnlyWithoutLocalLinkWhenEnabledAndOnline`, `movieTrailerUsesTmdbAndIsCached`, `cachedTrailerExpiresAfterTtl`, `animePrefersAniListAndFallsBackToTmdb`).

---

## File Structure

Neue Dateien:

- `app/src/main/java/de/nova/player/metadata/ExternalTitles.kt` – `ExternalTitle` (Titel, Jahr, Alternativtitel).
- `app/src/main/java/de/nova/player/metadata/ImdbGraphqlClient.kt` – IMDb „Mehr wie diese“ über den GraphQL-Endpunkt.
- `app/src/main/java/de/nova/player/metadata/AniListClient.kt` – AniList-Empfehlungen und -Trailer.
- `app/src/main/java/de/nova/player/data/ExternalCatalog.kt` – Titelmatch, Quellenwahl und Bestandsprüfung mit Grenzen.
- `app/src/main/java/de/nova/player/data/ExternalSimilar.kt` – Anbieterwahl nach Art, Kennungsauflösung, Zwischenspeicher.
- `app/src/main/java/de/nova/player/data/ExternalTrailer.kt` – Trailerwahl nach Art, Zwischenspeicher, `shouldFetchExternal`.
- Tests: `app/src/test/java/de/nova/player/ExternalProvidersTest.kt`, `ExternalCatalogTest.kt`, `ExternalSimilarTest.kt`, `ExternalTrailerTest.kt`.

Geänderte Dateien:

- `app/src/main/java/de/nova/player/source/Trailers.kt` – `youtubeWatch(id)`.
- `app/src/main/java/de/nova/player/metadata/TmdbClient.kt` – `recommendations`, `trailer`.
- `app/src/main/java/de/nova/player/core/Net.kt` – `graphql.anilist.co` in `safeTraceHosts`.
- `app/src/main/java/de/nova/player/data/SettingsStore.kt` – zwei Felder, Schlüssel, Flow, Setter, `applyBackup`.
- `app/src/main/java/de/nova/player/data/BackupLogic.kt` – zwei Felder in `BackupSettings` und `settingsOf`.
- `app/src/main/java/de/nova/player/ui/SettingsScreen.kt` – Sektion „Empfehlungen und Trailer“.
- `app/src/main/java/de/nova/player/NovaApp.kt` – `tmdbClient()`, `externalSimilar`, `externalTrailer`.
- `app/src/main/java/de/nova/player/ui/DetailScreen.kt` – externe ähnliche Titel, Trailer auf Klick, Hinweis „Trailer wird gesucht …“.
- Tests: `app/src/test/java/de/nova/player/BackupLogicTest.kt`.

---

### Task 1: Externe Anbieter und YouTube-Link

**Files:**
- Create: `app/src/main/java/de/nova/player/metadata/ExternalTitles.kt`
- Create: `app/src/main/java/de/nova/player/metadata/ImdbGraphqlClient.kt`
- Create: `app/src/main/java/de/nova/player/metadata/AniListClient.kt`
- Modify: `app/src/main/java/de/nova/player/source/Trailers.kt`
- Modify: `app/src/main/java/de/nova/player/metadata/TmdbClient.kt`
- Modify: `app/src/main/java/de/nova/player/core/Net.kt`
- Test: `app/src/test/java/de/nova/player/ExternalProvidersTest.kt`

**Interfaces:**
- Consumes: `Net.apiText`, `Net.apiPostJson`, `TmdbClient.get`, `MetadataMatcher.isValidImdb`, `MetadataMatcher.parseYear`, `Trailers.normalize`.
- Produces:
  - `data class ExternalTitle(val title: String, val year: Int? = null, val alternativeTitles: List<String> = emptyList())`
  - `Trailers.youtubeWatch(id: String): String?`
  - `TmdbClient.recommendations(tmdbId: Int, kind: Kind, limit: Int = 20): List<ExternalTitle>`
  - `TmdbClient.trailer(tmdbId: Int, kind: Kind): String?`
  - `ImdbGraphqlClient.moreLikeThis(imdbId: String, limit: Int = 20): List<ExternalTitle>`
  - `AniListClient.recommendations(malId: Int, limit: Int = 20): List<ExternalTitle>`
  - `AniListClient.trailer(malId: Int): String?`

- [ ] **Step 1: Failing Tests schreiben**

Neue Testklasse `ExternalProvidersTest.kt`:

```kotlin
package de.nova.player

import de.nova.player.core.Kind
import de.nova.player.core.Net
import de.nova.player.metadata.AniListClient
import de.nova.player.metadata.ImdbGraphqlClient
import de.nova.player.metadata.TmdbClient
import de.nova.player.source.Trailers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException

class ExternalProvidersTest {
    @Before fun setUp() {
        Net.apiTransport = null; Net.jsonTransport = null; TmdbClient.clearCache()
    }
    @After fun tearDown() {
        Net.apiTransport = null; Net.jsonTransport = null; TmdbClient.clearCache()
    }

    @Test fun youtubeWatchTrimsAndRejectsBadIds() {
        assertEquals("https://www.youtube.com/watch?v=LHtdKWJdif4", Trailers.youtubeWatch(" LHtdKWJdif4\t"))
        assertNull(Trailers.youtubeWatch(" kurz "))
        assertNull(Trailers.youtubeWatch("abc/def"))
    }

    @Test fun tmdbRecommendationsUseGermanTitlesAndOriginalAsAlternative() = runBlocking {
        var seen = ""
        Net.apiTransport = { url, _, _ ->
            seen = url
            """{"results":[
              {"id":1,"title":"Der Pate","original_title":"The Godfather","release_date":"1972-03-15"},
              {"id":2,"title":"","original_title":"Heat","release_date":"1995-12-15"}
            ]}"""
        }
        val list = TmdbClient("test-token").recommendations(238, Kind.MOVIE)
        assertTrue(seen.contains("/movie/238/recommendations?language=de-DE"))
        assertEquals(listOf("Der Pate", "Heat"), list.map { it.title })
        assertEquals(listOf("The Godfather"), list[0].alternativeTitles)
        assertEquals(1972, list[0].year)
    }

    @Test fun tmdbTrailerPrefersOfficialTrailerAndRetriesEnglish() = runBlocking {
        Net.apiTransport = { url, _, _ ->
            when {
                url.contains("language=de-DE") -> """{"results":[
                  {"key":"teaserDE123","site":"YouTube","type":"Teaser","official":true},
                  {"key":"trailerDE12","site":"YouTube","type":"Trailer","official":false}
                ]}"""
                else -> """{"results":[]}"""
            }
        }
        assertEquals(
            "https://www.youtube.com/watch?v=trailerDE12",
            TmdbClient("test-token").trailer(949, Kind.MOVIE)
        )
        val urls = mutableListOf<String>()
        TmdbClient.clearCache()
        Net.apiTransport = { url, _, _ ->
            urls += url
            if (url.contains("language=de-DE")) """{"results":[]}"""
            else """{"results":[{"key":"officialEN1","site":"YouTube","type":"Trailer","official":true}]}"""
        }
        assertEquals(
            "https://www.youtube.com/watch?v=officialEN1",
            TmdbClient("test-token").trailer(949, Kind.MOVIE)
        )
        assertEquals(2, urls.size)
        assertTrue(urls[1].contains("language=en-US"))
    }

    @Test fun tmdbTrailerReturnsNullWithoutYouTubeVideo() = runBlocking {
        Net.apiTransport = { _, _, _ ->
            """{"results":[{"key":"abc12345","site":"Vimeo","type":"Trailer","official":true}]}"""
        }
        assertNull(TmdbClient("test-token").trailer(949, Kind.MOVIE))
    }

    @Test fun imdbMoreLikeThisSendsClientHeadersAndReadsGermanTitles() = runBlocking {
        var headers = emptyMap<String, String>()
        var body = ""
        Net.jsonTransport = { url, h, json ->
            assertTrue(url == "https://api.graphql.imdb.com/")
            headers = h; body = json
            """{"data":{"title":{"moreLikeThisTitles":{"edges":[
              {"node":{"id":"tt11198330","titleText":{"text":"House of the Dragon"},"releaseYear":{"year":2022},"titleType":{"id":"tvSeries"}}},
              {"node":{"id":"tt0000001","titleText":{"text":"Ein Film"},"releaseYear":{"year":2000},"titleType":{"id":"movie"}}},
              {"node":{"id":"tt4574334","titleText":{"text":"Stranger Things"},"releaseYear":{"year":2016},"titleType":{"id":"tvSeries"}}}
            ]}}}}"""
        }
        val list = ImdbGraphqlClient().moreLikeThis("tt0944947", 20)
        assertEquals("imdb-web-next", headers["x-imdb-client-name"])
        assertEquals("DE", headers["x-imdb-user-country"])
        assertEquals("de-DE", headers["x-imdb-user-language"])
        assertTrue(body.contains("moreLikeThisTitles(first: 20)"))
        assertTrue(body.contains("tt0944947"))
        assertEquals(listOf("House of the Dragon", "Stranger Things"), list.map { it.title })
        assertEquals(2022, list[0].year)
    }

    @Test fun imdbInvalidIdMakesNoRequestAndErrorsThrow() = runBlocking {
        Net.jsonTransport = { _, _, _ -> throw AssertionError("kein Aufruf bei ungültiger ID") }
        assertTrue(ImdbGraphqlClient().moreLikeThis("bad").isEmpty())
        Net.jsonTransport = { _, _, _ -> """{"errors":[{"message":"blocked"}]}""" }
        try {
            ImdbGraphqlClient().moreLikeThis("tt0944947")
            throw AssertionError("Fehler erwartet")
        } catch (expected: IOException) {
            // erwartet
        }
    }

    @Test fun anilistRecommendationsReadEnglishPrimaryAndRomajiAlternative() = runBlocking {
        var body = ""
        Net.jsonTransport = { url, _, json ->
            assertTrue(url == "https://graphql.anilist.co")
            body = json
            """{"data":{"Media":{"recommendations":{"nodes":[
              {"rating":2948,"mediaRecommendation":{"idMal":37521,"title":{"romaji":"VINLAND SAGA","english":"Vinland Saga","native":"ヴィンランド・サガ"},"format":"TV","startDate":{"year":2019}}},
              {"rating":100,"mediaRecommendation":{"idMal":1,"title":{"romaji":"Lied","english":null,"native":null},"format":"MUSIC","startDate":{"year":2020}}}
            ]}}}}"""
        }
        val list = AniListClient().recommendations(16498)
        assertTrue(body.contains("\"idMal\":16498"))
        assertEquals(1, list.size)
        assertEquals("Vinland Saga", list[0].title)
        assertTrue(list[0].alternativeTitles.contains("VINLAND SAGA"))
        assertEquals(2019, list[0].year)
    }

    @Test fun anilistTrailerTrimsIdAndRejectsNonYouTube() = runBlocking {
        Net.jsonTransport = { _, _, _ ->
            """{"data":{"Media":{"trailer":{"id":"LHtdKWJdif4\t","site":"youtube"}}}}"""
        }
        assertEquals(
            "https://www.youtube.com/watch?v=LHtdKWJdif4",
            AniListClient().trailer(16498)
        )
        Net.jsonTransport = { _, _, _ ->
            """{"data":{"Media":{"trailer":{"id":"x123456","site":"dailymotion"}}}}"""
        }
        assertNull(AniListClient().trailer(16498))
        Net.jsonTransport = { _, _, _ -> """{"errors":[{"message":"rate limited"}]}""" }
        try {
            AniListClient().trailer(16498)
            throw AssertionError("Fehler erwartet")
        } catch (expected: IOException) {
            // erwartet
        }
    }
}
```

- [ ] **Step 2: Tests laufen lassen und Fehlschlag prüfen**

Run: `$GRADLE testDebugUnitTest --tests "de.nova.player.ExternalProvidersTest" --console=plain --no-daemon`
Expected: FAIL (unresolved references: `Trailers.youtubeWatch`, `ImdbGraphqlClient`, `AniListClient`, `TmdbClient.recommendations`, `TmdbClient.trailer`).

- [ ] **Step 3: Implementieren**

- `metadata/ExternalTitles.kt`:
  ```kotlin
  package de.nova.player.metadata

  /** One title from an external recommendation provider. */
  data class ExternalTitle(
      val title: String,
      val year: Int? = null,
      val alternativeTitles: List<String> = emptyList()
  )
  ```
- `source/Trailers.kt`: `private val YOUTUBE_ID = Regex("[A-Za-z0-9_-]{6,}")`; `fun youtubeWatch(id: String): String?` trimmed, `YOUTUBE_ID.matches` prüfen, sonst `null`; `find(text)` nutzt `youtubeWatch(id)`. `Trailers` bleibt `internal object`.
- `core/Net.kt`: `safeTraceHosts` um `"graphql.anilist.co"` ergänzen (`api.graphql.imdb.com` ist schon vorhanden).
- `metadata/TmdbClient.kt`:
  - `private fun tmdbType(kind: Kind): String = if (kind == Kind.MOVIE) "movie" else "tv"` (Anime nutzt diese Methoden nicht; `ANIME` wird wie `tv` behandelt).
  - `recommendations(tmdbId, kind, limit = 20)`: `get("/${tmdbType(kind)}/$tmdbId/recommendations?language=de-DE&page=1")`, `results` als `JsonArray`, maximal `limit.coerceAtLeast(0)` Einträge, `id` Pflicht; lokalisierten Namen (`title`/`name`) nehmen, sonst `original_title`/`original_name`; `alternativeTitles` = original, wenn nicht leer und anders; Jahr über `MetadataMatcher.parseYear(release_date/first_air_date)`; leere Namen überspringen. `HttpError` 401/403 weiterwerfen (macht `get` schon), alle anderen Fehler nicht schlucken (Aufrufer behandelt).
  - `trailer(tmdbId, kind)`: Sprachliste `listOf("de-DE", "en-US")`; für jede Sprache `get("/${tmdbType(kind)}/$tmdbId/videos?language=$lang")`; `results` nach `site == "YouTube"` (ohne Groß-/Kleinschreibung) und `Trailers.youtubeWatch(key)` filtern. Rang: `type == "Trailer" && official == true` → 1, `type == "Trailer"` → 2, `type == "Teaser" && official == true` → 3, `type == "Teaser"` → 4, sonst verwerfen. Ersten Treffer mit kleinstem Rang (bei Gleichstand früherer Eintrag) zurückgeben; erst wenn eine Sprache keinen liefert, die nächste versuchen; sonst `null`.
- `metadata/ImdbGraphqlClient.kt`:
  - `moreLikeThis(imdbId, limit = 20)`: ungültige ID (`MetadataMatcher.isValidImdb`) oder `limit <= 0` → `emptyList()`, kein Aufruf. `n = limit.coerceIn(1, 50)`.
  - POST `https://api.graphql.imdb.com/` mit `Net.apiPostJson` und Headern `Origin: https://www.imdb.com`, `Referer: https://www.imdb.com/`, `x-imdb-client-name: imdb-web-next`, `x-imdb-user-country: DE`, `x-imdb-user-language: de-DE`.
  - Query als JSON-String (ID nur nach `MetadataMatcher.isValidImdb`, also `tt`+Ziffern):
    `query { title(id: "$imdbId") { moreLikeThisTitles(first: $n) { edges { node { id titleText { text } releaseYear { year } titleType { id } } } } } }`
  - Antwort parsen: `errors` vorhanden oder `data.title` fehlt → `throw IOException("IMDb")`; `edges` lesen; `titleText.text` trimmen, leere überspringen; `titleType.id` muss `tvSeries` oder `tvMiniSeries` sein (Serien-Empfehlungen); `year = releaseYear.year`; `ExternalTitle(text, year)`. `CancellationException` von `Net` weiterwerfen.
- `metadata/AniListClient.kt`:
  - Konstante `private const val URL = "https://graphql.anilist.co"`.
  - `recommendations(malId, limit = 20)`: `limit <= 0` → leer. POST per `Net.apiPostJson`; Query mit Variablen:
    ```graphql
    query ($idMal: Int, $perPage: Int) {
      Media(idMal: $idMal, type: ANIME) {
        recommendations(sort: RATING_DESC, perPage: $perPage) {
          nodes { mediaRecommendation { title { romaji english native } format startDate { year } } }
        }
      }
    }
    ```
    Body mit `buildJsonObject` (`query`, `variables { idMal, perPage = limit.coerceIn(1, 50) }`). Antwort: `errors` → `IOException("AniList")`; `data.Media` null → leer. Jeden Knoten: `mediaRecommendation` nicht null, `format` in `setOf("TV","TV_SHORT","MOVIE","OVA","ONA","SPECIAL")`, Titel in Reihenfolge `english`, `romaji`, `native` trimmen, nicht leer, deduplizieren; Haupttitel = erster, Rest `alternativeTitles`; `year = startDate.year`; ohne Haupttitel überspringen.
  - `trailer(malId)`: Query `query ($idMal: Int) { Media(idMal: $idMal, type: ANIME) { trailer { id site } } }`; `errors` → `IOException("AniList")`; `Media`/`trailer` null → `null`; `site.equals("youtube", ignoreCase = true)` und `Trailers.youtubeWatch(id)` zurückgeben, sonst `null`.

- [ ] **Step 4: Tests laufen lassen und Erfolg prüfen**

Run: `$GRADLE testDebugUnitTest --tests "de.nova.player.ExternalProvidersTest" --console=plain --no-daemon`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/de/nova/player/metadata/ExternalTitles.kt \
  app/src/main/java/de/nova/player/metadata/ImdbGraphqlClient.kt \
  app/src/main/java/de/nova/player/metadata/AniListClient.kt \
  app/src/main/java/de/nova/player/source/Trailers.kt \
  app/src/main/java/de/nova/player/metadata/TmdbClient.kt \
  app/src/main/java/de/nova/player/core/Net.kt \
  app/src/test/java/de/nova/player/ExternalProvidersTest.kt
git commit -m "Empfehlungen: Anbieter TMDB, IMDb und AniList anbinden"
```

---

### Task 2: Bestandsabgleich mit Grenzen

**Files:**
- Create: `app/src/main/java/de/nova/player/data/ExternalCatalog.kt`
- Test: `app/src/test/java/de/nova/player/ExternalCatalogTest.kt`

**Interfaces:**
- Consumes: `ExternalTitle`, `Sources.byId`, `HdFilmeSource.searchWithPeople(query) { emptyList() }`, `TitleText.key`, `TitleText.cleanTitle`, `MetadataMatcher.parseYear`, `SearchLogic.titleKey`.
- Produces:
  - `ExternalCatalog.LIMIT = 10`, `MAX_CHECKS = 16`, `WORKERS = 4`, `SEARCH_TIMEOUT_MS = 6_000L`, `TOTAL_TIMEOUT_MS = 12_000L`
  - `ExternalCatalog.sources(kind: Kind, extraMovieSource: Boolean): List<SourceId>`
  - `ExternalCatalog.best(cards: List<Card>, candidate: ExternalTitle): Card?`
  - `ExternalCatalog.verify(kind: Kind, candidates: List<ExternalTitle>, extraMovieSource: Boolean, limit: Int = LIMIT, maxChecks: Int = MAX_CHECKS, searchTimeoutMs: Long = SEARCH_TIMEOUT_MS, totalTimeoutMs: Long = TOTAL_TIMEOUT_MS, now: () -> Long = System::currentTimeMillis, search: suspend (SourceId, String) -> List<Card> = ::searchSource, trace: (String) -> Unit = {}): List<Card>`
  - `ExternalCatalog.searchSource(id: SourceId, query: String): List<Card>` (öffentlich; Standard für `verify` und `ExternalSimilar`).

- [ ] **Step 1: Failing Tests schreiben**

Neue Testklasse `ExternalCatalogTest.kt`:

```kotlin
package de.nova.player

import de.nova.player.core.Card
import de.nova.player.core.Kind
import de.nova.player.core.SourceId
import de.nova.player.data.ExternalCatalog
import de.nova.player.metadata.ExternalTitle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExternalCatalogTest {
    private fun card(title: String, source: SourceId = SourceId.FILMO, note: String? = null) =
        Card(title, "https://example.test/${source.name}/${title.lowercase().replace(' ', '-')}", null, source, Kind.MOVIE, note)

    @Test fun bestUsesAliasesAndRejectsWrongYear() {
        val wrong = card("Dune", note = "1984")
        val right = card("Dune", note = "2021")
        val candidate = ExternalTitle("Dune", 2021, listOf("Dune: Part One"))
        assertEquals(right, ExternalCatalog.best(listOf(wrong, right), candidate))
        assertEquals(right, ExternalCatalog.best(listOf(right), ExternalTitle("Dune: Part One", 2021)))
        assertNull(ExternalCatalog.best(listOf(wrong), candidate))
    }

    @Test fun bestDoesNotMatchShortTitleInsideLongTitle() {
        val cards = listOf(card("Superman"), card("Up"), card("Die Reise ins Ich"))
        assertEquals(cards[1], ExternalCatalog.best(cards, ExternalTitle("Up")))
        assertNull(ExternalCatalog.best(cards, ExternalTitle("Reise")))
        assertEquals(cards[2], ExternalCatalog.best(cards, ExternalTitle("Die Reise ins Ich")))
    }

    @Test fun verifySkipsUnplayableAndUsesExtraFilmSourceOnlyOnMiss() = runBlocking {
        val seen = mutableListOf<Pair<SourceId, String>>()
        val candidates = listOf(ExternalTitle("Heat"), ExternalTitle("Nur Film 2"), ExternalTitle("Nicht da"))
        val found = ExternalCatalog.verify(
            kind = Kind.MOVIE,
            candidates = candidates,
            extraMovieSource = true,
            search = { id, query ->
                seen += id to query
                when {
                    id == SourceId.FILMO && query == "Heat" -> listOf(card("Heat", SourceId.FILMO))
                    id == SourceId.HD_FILME && query == "Nur Film 2" -> listOf(card("Nur Film 2", SourceId.HD_FILME))
                    id == SourceId.FILMO && query == "Nur Film 2" -> listOf(card("Anderer Titel", SourceId.FILMO))
                    else -> emptyList()
                }
            }
        )
        assertEquals(listOf("Heat", "Nur Film 2"), found.map { it.title })
        assertEquals(SourceId.HD_FILME, found[1].source)
        assertEquals(2, seen.count { it.first == SourceId.HD_FILME })
        // "Heat" wird auf der zweiten Quelle nicht mehr gesucht.
        assertTrue(seen.none { it.first == SourceId.HD_FILME && it.second == "Heat" })
    }

    @Test fun verifyAnimeSearchesOnlyAnimeSource() = runBlocking {
        val seen = mutableListOf<SourceId>()
        val found = ExternalCatalog.verify(
            kind = Kind.ANIME,
            candidates = listOf(ExternalTitle("Attack on Titan")),
            extraMovieSource = true,
            search = { id, _ ->
                seen += id
                listOf(Card("Attack on Titan", "https://example.test/a", null, SourceId.ANIWORLD, Kind.ANIME))
            }
        )
        assertEquals(listOf(SourceId.ANIWORLD), seen)
        assertEquals(1, found.size)
    }

    @Test fun verifyStopsAtLimitAndMaxChecks() = runBlocking {
        val searches = mutableListOf<String>()
        val candidates = (1..20).map { ExternalTitle("Titel $it") }
        val found = ExternalCatalog.verify(
            kind = Kind.SERIES,
            candidates = candidates,
            extraMovieSource = false,
            limit = 10,
            maxChecks = 16,
            search = { _, query ->
                searches += query
                listOf(Card(query, "https://example.test/$query", null, SourceId.SERIENSTREAM, Kind.SERIES))
            }
        )
        assertEquals(10, found.size)
        assertTrue(searches.size <= 12) // 4er-Wellen: nach 12 Suchen sind 10 Treffer erreicht
        val limited = mutableListOf<String>()
        val few = ExternalCatalog.verify(
            kind = Kind.SERIES,
            candidates = candidates,
            extraMovieSource = false,
            maxChecks = 2,
            search = { _, query -> limited += query; emptyList() }
        )
        assertEquals(2, limited.size)
        assertTrue(few.isEmpty())
    }

    @Test fun verifyHangingSearchTimesOutForThatCandidateOnly() = runBlocking {
        val found = ExternalCatalog.verify(
            kind = Kind.SERIES,
            candidates = listOf(ExternalTitle("Langsam"), ExternalTitle("Schnell")),
            extraMovieSource = false,
            searchTimeoutMs = 60,
            totalTimeoutMs = 2_000,
            search = { _, query ->
                if (query == "Langsam") delay(500)
                listOf(Card(query, "https://example.test/$query", null, SourceId.SERIENSTREAM, Kind.SERIES))
            }
        )
        assertEquals(listOf("Schnell"), found.map { it.title })
    }

    @Test fun verifyStopsAtTotalBudget() = runBlocking {
        var calls = 0
        val found = ExternalCatalog.verify(
            kind = Kind.SERIES,
            candidates = (1..12).map { ExternalTitle("T $it") },
            extraMovieSource = false,
            searchTimeoutMs = 50,
            totalTimeoutMs = 50,
            search = { _, _ ->
                calls += 1
                delay(200)
                emptyList()
            }
        )
        assertTrue(found.isEmpty())
        assertEquals(4, calls)
    }

    @Test fun verifyCancellationIsRethrown() = runBlocking {
        try {
            ExternalCatalog.verify(
                kind = Kind.SERIES,
                candidates = listOf(ExternalTitle("Dark")),
                extraMovieSource = false,
                search = { _, _ -> throw CancellationException("stop") }
            )
            throw AssertionError("Abbruch erwartet")
        } catch (expected: CancellationException) {
            assertEquals("stop", expected.message)
        }
    }
}
```

- [ ] **Step 2: Tests laufen lassen und Fehlschlag prüfen**

Run: `$GRADLE testDebugUnitTest --tests "de.nova.player.ExternalCatalogTest" --console=plain --no-daemon`
Expected: FAIL (unresolved reference `ExternalCatalog`).

- [ ] **Step 3: Implementieren**

- `ExternalCatalog.kt`:
  - Konstanten wie oben. `sources(kind, extraMovieSource)`: `MOVIE` → `listOf(FILMO, HD_FILME)` bei `extraMovieSource`, sonst `listOf(FILMO)`; `SERIES` → `listOf(SERIENSTREAM)`; `ANIME` → `listOf(ANIWORLD)`.
  - `best(cards, candidate)`:
    - `keys(text) = TitleText.key(TitleText.cleanTitle(text))`.
    - `candKeys = (listOf(candidate.title) + candidate.alternativeTitles).map(::keys).filter { it.length >= 2 }.distinct()`; leer → `null`.
    - Pro Karte: `cardKeys = (listOf(card.title) + card.aliases).map(::keys).filter { it.isNotEmpty() }.distinct()`; leer → überspringen.
    - Rang: `0`, wenn ein `cardKey == candKey`; `1`, wenn ein Schlüssel mit dem anderen beginnt und der kürzere Schlüssel mindestens 4 Zeichen hat; `2`, wenn einer den anderen enthält und der kürzere mindestens 6 Zeichen hat; sonst kein Treffer.
    - Jahr: `cardYear = MetadataMatcher.parseYear(card.note)`; wenn `candidate.year != null && cardYear != null && kotlin.math.abs(candidate.year - cardYear) > 1` → überspringen.
    - Kürzesten Rang gewinnen lassen; bei Gleichstand bleibt die frühere Karte. `null`, wenn keine passt.
  - `searchSource(id, query)`: `when (val source = Sources.byId(id)) { is HdFilmeSource -> source.searchWithPeople(query) { emptyList() }.cards; else -> source.search(query) }`. Damit löst die zweite Filmquelle keine Personen-Abfrage aus.
  - `verify(...)`:
    - Kandidaten bereinigen: `map { it.copy(title = it.title.trim()) }`, leere Titel weg, Dubletten über `TitleText.key(TitleText.cleanTitle(title))` weg, `take(maxChecks.coerceAtLeast(0))`. `limit <= 0` → leer.
    - `sources = sources(kind, extraMovieSource)`; `deadline = now() + totalTimeoutMs.coerceAtLeast(0)`.
    - Solange Kandidaten übrig, `out.size < limit` und `now() < deadline`: nächste Welle mit bis zu `WORKERS` Kandidaten; pro Kandidat `async` (in `coroutineScope`), das die Quellen der Reihe nach fragt:
      - Restzeit `remaining = deadline - now()`; `remaining <= 0` → abbrechen.
      - `withTimeoutOrNull(minOf(searchTimeoutMs.coerceAtLeast(1), remaining)) { search(id, title) }`; Treffer `best(cards, candidate)`; erster Treffer beendet die Quellen-Schleife. Nicht-Abbruch-Fehler: `trace("Bestand: Suche fehlgeschlagen Quelle=${id.name}: ${t.javaClass.simpleName}")`, weiter als kein Treffer; `CancellationException` immer weiterwerfen.
    - `awaitAll()` je Welle, Treffer in Kandidatenreihenfolge sammeln, über `card.url.trim().trimEnd('/')` deduplizieren, bei `limit` stoppen.
    - `trace("Bestand: Art=${kind.name}, Geprüft=$checked, Treffer=${out.size}")` am Ende (keine URLs/Tokens).
  - Alle öffentlichen Methoden ohne Android-Abhängigkeiten, damit JUnit sie direkt testet.

- [ ] **Step 4: Tests laufen lassen und Erfolg prüfen**

Run: `$GRADLE testDebugUnitTest --tests "de.nova.player.ExternalCatalogTest" --console=plain --no-daemon`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/de/nova/player/data/ExternalCatalog.kt \
  app/src/test/java/de/nova/player/ExternalCatalogTest.kt
git commit -m "Empfehlungen: Bestand mit Grenzen und Timeouts prüfen"
```

---

### Task 3: Externe ähnliche Titel zusammenführen

**Files:**
- Create: `app/src/main/java/de/nova/player/data/ExternalSimilar.kt`
- Test: `app/src/test/java/de/nova/player/ExternalSimilarTest.kt`

**Interfaces:**
- Consumes: `ExternalCatalog.verify`, `ExternalCatalog.searchSource`, `ExternalTitle`, `ExternalIds`, `TmdbClient.recommendations`, `ImdbGraphqlClient.moreLikeThis`, `AniListClient.recommendations`, `TitleText.key`, `TitleText.cleanTitle`, `MetadataMatcher.isValidImdb`.
- Produces:
  ```kotlin
  class ExternalSimilar(
      private val imdbMoreLikeThis: suspend (String, Int) -> List<ExternalTitle> =
          { id, limit -> ImdbGraphqlClient().moreLikeThis(id, limit) },
      private val anilistRecommendations: suspend (Int, Int) -> List<ExternalTitle> =
          { id, limit -> AniListClient().recommendations(id, limit) },
      private val search: suspend (SourceId, String) -> List<Card> =
          { id, query -> ExternalCatalog.searchSource(id, query) },
      private val now: () -> Long = System::currentTimeMillis
  ) {
      suspend fun load(
          kind: Kind,
          details: Details,
          ids: ExternalIds?,
          resolveIds: suspend () -> ExternalIds?,
          tmdb: TmdbClient?,
          extraMovieSource: Boolean,
          limit: Int = ExternalCatalog.LIMIT,
          trace: (String) -> Unit = {}
      ): List<Card>

      fun clearCache()

      companion object {
          const val TTL_MS = 30L * 60 * 1000
          const val MAX_ENTRIES = 64
          const val PROVIDER_LIMIT = 20
      }
  }
  ```
  Hinweis: Der Test ersetzt `search` durch einen Fake; `TmdbClient` wird mit `Net.apiTransport` gefüttert. `search` wird in Task 3 nur für Movies/Tests gebraucht und an `ExternalCatalog.verify` weitergereicht; für die zweite Filmquelle muss der Test-Fake beide `SourceId`s beantworten.

- [ ] **Step 1: Failing Tests schreiben**

Neue Testklasse `ExternalSimilarTest.kt`:

```kotlin
package de.nova.player

import de.nova.player.core.Card
import de.nova.player.core.Details
import de.nova.player.core.Kind
import de.nova.player.core.Net
import de.nova.player.core.SourceId
import de.nova.player.data.ExternalSimilar
import de.nova.player.metadata.ExternalIds
import de.nova.player.metadata.ExternalTitle
import de.nova.player.metadata.TmdbClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException

class ExternalSimilarTest {
    @Before fun setUp() { Net.apiTransport = null; TmdbClient.clearCache() }
    @After fun tearDown() { Net.apiTransport = null; TmdbClient.clearCache() }

    private fun movieDetails(tmdbId: Int? = 949) = Details(
        title = "Heat", url = "https://filmo.to/movies/heat", source = SourceId.FILMO,
        kind = Kind.MOVIE, tmdbId = tmdbId
    )

    private fun card(title: String, kind: Kind = Kind.MOVIE, source: SourceId = SourceId.FILMO) =
        Card(title, "https://example.test/$title", null, source, kind)

    private val noIds: suspend () -> ExternalIds? = { null }

    @Test fun movieUsesTmdbRecommendationsAndKeepsOnlyPlayableTitles() = runBlocking {
        var url = ""
        Net.apiTransport = { u, _, _ ->
            url = u
            """{"results":[{"id":1,"title":"Heat","release_date":"1995-12-15"},{"id":2,"title":"Fremder Film","release_date":"2001-01-01"}]}"""
        }
        val similar = ExternalSimilar(
            search = { id, query ->
                if (id == SourceId.FILMO && query == "Heat") listOf(card("Heat"))
                else emptyList()
            }
        )
        val result = similar.load(Kind.MOVIE, movieDetails(), null, noIds, TmdbClient("t"), true)
        assertTrue(url.contains("https://api.themoviedb.org/3/movie/949/recommendations?language=de-DE"))
        assertEquals(listOf("Heat"), result.map { it.title })
        similar.clearCache()
    }

    @Test fun movieResolvesTmdbIdOnlyWhenMissing() = runBlocking {
        var resolved = 0
        Net.apiTransport = { _, _, _ -> """{"results":[]}""" }
        val similar = ExternalSimilar(search = { _, _ -> emptyList() })
        val result = similar.load(
            Kind.MOVIE, movieDetails(tmdbId = null), null,
            resolveIds = { resolved += 1; ExternalIds(tmdb = 949) },
            tmdb = TmdbClient("t"), extraMovieSource = false
        )
        assertTrue(result.isEmpty())
        assertEquals(1, resolved)
        similar.clearCache()
    }

    @Test fun seriesFallsBackToTmdbWhenImdbFails() = runBlocking {
        var tmdbUrl = ""
        Net.apiTransport = { u, _, _ ->
            tmdbUrl = u
            """{"results":[{"id":1,"name":"Dark","first_air_date":"2017-12-01"}]}"""
        }
        var imdbCalled = 0
        val similar = ExternalSimilar(
            imdbMoreLikeThis = { _, _ -> imdbCalled += 1; throw IOException("imdb down") },
            search = { id, query ->
                if (id == SourceId.SERIENSTREAM && query == "Dark")
                    listOf(card("Dark", Kind.SERIES, SourceId.SERIENSTREAM))
                else emptyList()
            }
        )
        val details = Details(
            title = "Dark", url = "https://serienstream.to/serie/dark",
            source = SourceId.SERIENSTREAM, kind = Kind.SERIES, imdbId = "tt5753856"
        )
        val result = similar.load(
            Kind.SERIES, details, ExternalIds(imdb = "tt5753856", tmdb = 70523),
            noIds, TmdbClient("t"), false
        )
        assertEquals(1, imdbCalled)
        assertTrue(tmdbUrl.contains("/tv/70523/recommendations?language=de-DE"))
        assertEquals(listOf("Dark"), result.map { it.title })
        similar.clearCache()
    }

    @Test fun animeUsesAniListWithMalIdAndNeedsMalId() = runBlocking {
        var anilistCalls = 0
        var searchCalls = 0
        val similar = ExternalSimilar(
            anilistRecommendations = { id, _ ->
                anilistCalls += 1
                assertEquals(16498, id)
                listOf(ExternalTitle("Attack on Titan", 2013))
            },
            search = { id, query ->
                searchCalls += 1
                if (id == SourceId.ANIWORLD && query == "Attack on Titan")
                    listOf(card("Attack on Titan", Kind.ANIME, SourceId.ANIWORLD))
                else emptyList()
            }
        )
        val details = Details(
            title = "Attack on Titan", url = "https://aniworld.to/anime/attack-on-titan",
            source = SourceId.ANIWORLD, kind = Kind.ANIME
        )
        val empty = similar.load(Kind.ANIME, details, null, noIds, null, false)
        assertTrue(empty.isEmpty())
        assertEquals(0, anilistCalls)
        assertEquals(0, searchCalls)
        val found = similar.load(Kind.ANIME, details, ExternalIds(mal = 16498), noIds, null, false)
        assertEquals(listOf("Attack on Titan"), found.map { it.title })
        assertEquals(1, anilistCalls)
        similar.clearCache()
    }

    @Test fun providerCancellationIsRethrownAndOwnTitleIsDropped() = runBlocking {
        val similar = ExternalSimilar(
            imdbMoreLikeThis = { _, _ -> throw CancellationException("stop") },
            search = { _, _ -> emptyList() }
        )
        val details = Details(
            title = "Dark", url = "https://serienstream.to/serie/dark",
            source = SourceId.SERIENSTREAM, kind = Kind.SERIES, imdbId = "tt5753856"
        )
        try {
            similar.load(Kind.SERIES, details, null, noIds, null, false)
            throw AssertionError("Abbruch erwartet")
        } catch (expected: CancellationException) {
            assertEquals("stop", expected.message)
        }
        val own = ExternalSimilar(
            anilistRecommendations = { _, _ ->
                listOf(ExternalTitle("Attack on Titan"), ExternalTitle("Attack on Titan"), ExternalTitle("One Piece"))
            },
            search = { _, query ->
                listOf(card(query, Kind.ANIME, SourceId.ANIWORLD))
            }
        )
        val anime = Details(
            title = "Attack on Titan", url = "https://aniworld.to/anime/aot",
            source = SourceId.ANIWORLD, kind = Kind.ANIME
        )
        val result = own.load(Kind.ANIME, anime, ExternalIds(mal = 16498), noIds, null, false)
        assertEquals(listOf("One Piece"), result.map { it.title })
        own.clearCache()
    }

    @Test fun resultIsCachedUntilTtl() = runBlocking {
        var clock = 1_000L
        var providerCalls = 0
        var searches = 0
        val similar = ExternalSimilar(
            imdbMoreLikeThis = { _, _ ->
                providerCalls += 1
                listOf(ExternalTitle("Dark"))
            },
            search = { _, _ ->
                searches += 1
                listOf(card("Dark", Kind.SERIES, SourceId.SERIENSTREAM))
            },
            now = { clock }
        )
        val details = Details(
            title = "Dark", url = "https://serienstream.to/serie/dark",
            source = SourceId.SERIENSTREAM, kind = Kind.SERIES, imdbId = "tt5753856"
        )
        val first = similar.load(Kind.SERIES, details, null, noIds, null, false)
        val second = similar.load(Kind.SERIES, details, null, noIds, null, false)
        assertEquals(first, second)
        assertEquals(1, providerCalls)
        assertEquals(1, searches)
        clock += ExternalSimilar.TTL_MS + 1
        similar.load(Kind.SERIES, details, null, noIds, null, false)
        assertEquals(2, providerCalls)
        similar.clearCache()
    }
}
```

- [ ] **Step 2: Tests laufen lassen und Fehlschlag prüfen**

Run: `$GRADLE testDebugUnitTest --tests "de.nova.player.ExternalSimilarTest" --console=plain --no-daemon`
Expected: FAIL (unresolved reference `ExternalSimilar`).

- [ ] **Step 3: Implementieren**

- Zwischenspeicher: `private data class Cached(val cards: List<Card>, val at: Long)`; `private val cache = object : LinkedHashMap<String, Cached>(16, 0.75f, true) {}`; alle Zugriffe `synchronized(cache)`. Schlüssel `"${kind.name}|${details.url}|${extraMovieSource}|$limit"`. `load` gibt einen frischen Eintrag (`now() - at in 0 until TTL_MS`) sofort zurück. Nur nicht-leere Ergebnisse speichern; beim Einfügen älteste Einträge entfernen, bis `MAX_ENTRIES` passt. `clearCache()` leert.
- Kennungsauflösung: `var resolved = false; var current = ids`; lokale Funktion `suspend fun resolve(): ExternalIds?`: beim ersten Aufruf `resolved = true` und `current = try { resolveIds() } catch (c: CancellationException) { throw c } catch (_: Throwable) { null }`; danach `current`. So wird `resolveIds` höchstens einmal pro `load` gerufen, auch wenn es `null` liefert.
- Anbieterwahl:
  - `MOVIE`: `tmdbId = details.tmdbId ?: ids?.tmdb ?: resolve()?.tmdb`; nur wenn `tmdbId != null && tmdb != null`: `tmdb.recommendations(tmdbId, Kind.MOVIE, PROVIDER_LIMIT)`.
  - `SERIES`: `imdbId = details.imdbId?.takeIf { MetadataMatcher.isValidImdb(it) } ?: ids?.imdb?.takeIf { MetadataMatcher.isValidImdb(it) }`; fehlt sie → `resolve()?.imdb?.takeIf { ... }`. Mit `imdbId`: `imdbMoreLikeThis(imdbId, PROVIDER_LIMIT)`. Ist die Liste leer (auch nach Fehler), `tmdbId = current?.tmdb ?: resolve()?.tmdb`; mit `tmdbId != null && tmdb != null`: `tmdb.recommendations(tmdbId, Kind.SERIES, PROVIDER_LIMIT)`.
  - `ANIME`: `malId = ids?.mal ?: resolve()?.mal`; nur mit `malId != null`: `anilistRecommendations(malId, PROVIDER_LIMIT)`.
  - Jeden Anbieteraufruf in `try/catch` kapseln: `CancellationException` weiterwerfen, andere `Throwable` mit `trace("Empfehlungen: Anbieter ... fehlgeschlagen: ${t.javaClass.simpleName}")` und leerer Liste behandeln (keine URLs/Tokens loggen).
- Bereinigung vor der Prüfung: Titel trimmen, leere weg; eigenen Titel (`TitleText.key(TitleText.cleanTitle(details.title))`) weg; Dubletten über denselben Schlüssel weg; `take(PROVIDER_LIMIT)`.
- `ExternalCatalog.verify(kind, unique, extraMovieSource, limit, search = search, trace = trace)` aufrufen. Bei nicht-leerem Ergebnis cachen. Trace am Ende: `"Empfehlungen: Art=${kind.name}, Kandidaten=${unique.size}, Treffer=${cards.size}, Dauer=${...} ms"`.
- Keine Änderung an `SimilarTitles.kt`.

- [ ] **Step 4: Tests laufen lassen und Erfolg prüfen**

Run: `$GRADLE testDebugUnitTest --tests "de.nova.player.ExternalSimilarTest" --console=plain --no-daemon`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/de/nova/player/data/ExternalSimilar.kt \
  app/src/test/java/de/nova/player/ExternalSimilarTest.kt
git commit -m "Empfehlungen: Anbieter nach Art wählen und Ergebnis cachen"
```

---

### Task 4: Externen Trailer auf Klick vorbereiten

**Files:**
- Create: `app/src/main/java/de/nova/player/data/ExternalTrailer.kt`
- Test: `app/src/test/java/de/nova/player/ExternalTrailerTest.kt`

**Interfaces:**
- Consumes: `TmdbClient.trailer`, `AniListClient.trailer`, `ExternalIds`, `MetadataMatcher.isValidImdb` (nicht nötig), `TitleText` (nicht nötig).
- Produces:
  ```kotlin
  class ExternalTrailer(
      private val anilistTrailer: suspend (Int) -> String? =
          { id -> AniListClient().trailer(id) },
      private val now: () -> Long = System::currentTimeMillis
  ) {
      suspend fun load(
          kind: Kind,
          details: Details,
          ids: ExternalIds?,
          resolveIds: suspend () -> ExternalIds?,
          tmdb: TmdbClient?
      ): String?

      fun clearCache()

      companion object {
          const val TTL_MS = 6L * 60 * 60 * 1000
          const val MAX_ENTRIES = 64
          fun shouldFetchExternal(localUrl: String?, externalEnabled: Boolean, offline: Boolean): Boolean
      }
  }
  ```

- [ ] **Step 1: Failing Tests schreiben**

Neue Testklasse `ExternalTrailerTest.kt`:

```kotlin
package de.nova.player

import de.nova.player.core.Details
import de.nova.player.core.Kind
import de.nova.player.core.Net
import de.nova.player.core.SourceId
import de.nova.player.data.ExternalTrailer
import de.nova.player.metadata.ExternalIds
import de.nova.player.metadata.TmdbClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ExternalTrailerTest {
    @Before fun setUp() { Net.apiTransport = null; TmdbClient.clearCache() }
    @After fun tearDown() { Net.apiTransport = null; TmdbClient.clearCache() }

    private fun movie(tmdbId: Int? = 949) = Details(
        title = "Heat", url = "https://filmo.to/movies/heat", source = SourceId.FILMO,
        kind = Kind.MOVIE, tmdbId = tmdbId
    )

    @Test fun shouldFetchExternalOnlyWithoutLocalLinkWhenEnabledAndOnline() {
        assertTrue(ExternalTrailer.shouldFetchExternal(null, true, false))
        assertTrue(ExternalTrailer.shouldFetchExternal("", true, false))
        assertFalse(ExternalTrailer.shouldFetchExternal("https://www.youtube.com/watch?v=abc123", true, false))
        assertFalse(ExternalTrailer.shouldFetchExternal(null, false, false))
        assertFalse(ExternalTrailer.shouldFetchExternal(null, true, true))
    }

    @Test fun movieTrailerUsesTmdbAndIsCached() = runBlocking {
        var requests = 0
        Net.apiTransport = { url, _, _ ->
            requests += 1
            assertTrue(url.contains("/movie/949/videos"))
            """{"results":[{"key":"officialDE","site":"YouTube","type":"Trailer","official":true}]}"""
        }
        val trailer = ExternalTrailer()
        val local: suspend () -> ExternalIds? = { throw AssertionError("keine Kennungsauflösung nötig") }
        val first = trailer.load(Kind.MOVIE, movie(), null, local, TmdbClient("t"))
        val second = trailer.load(Kind.MOVIE, movie(), null, local, TmdbClient("t"))
        assertEquals("https://www.youtube.com/watch?v=officialDE", first)
        assertEquals(first, second)
        assertEquals(1, requests)
        trailer.clearCache()
    }

    @Test fun seriesWithoutTmdbIdReturnsNullWithoutRequest() = runBlocking {
        Net.apiTransport = { _, _, _ -> throw AssertionError("kein Aufruf ohne Kennung") }
        var resolved = 0
        val trailer = ExternalTrailer()
        val details = Details(
            title = "Dark", url = "https://serienstream.to/serie/dark",
            source = SourceId.SERIENSTREAM, kind = Kind.SERIES
        )
        assertNull(
            trailer.load(Kind.SERIES, details, null, { resolved += 1; null }, TmdbClient("t"))
        )
        assertEquals(1, resolved)
        trailer.clearCache()
    }

    @Test fun animePrefersAniListAndFallsBackToTmdb() = runBlocking {
        var tmdbRequests = 0
        Net.apiTransport = { _, _, _ ->
            tmdbRequests += 1
            """{"results":[{"key":"tmdbTrailer","site":"YouTube","type":"Trailer","official":true}]}"""
        }
        var anilistCalls = 0
        val trailer = ExternalTrailer(anilistTrailer = { id ->
            anilistCalls += 1
            assertEquals(16498, id)
            "https://www.youtube.com/watch?v=anilist123"
        })
        val details = Details(
            title = "Attack on Titan", url = "https://aniworld.to/anime/aot",
            source = SourceId.ANIWORLD, kind = Kind.ANIME
        )
        assertEquals(
            "https://www.youtube.com/watch?v=anilist123",
            trailer.load(Kind.ANIME, details, ExternalIds(mal = 16498, tmdb = 1429), { null }, TmdbClient("t"))
        )
        assertEquals(0, tmdbRequests)
        trailer.clearCache()
        val fallback = ExternalTrailer(anilistTrailer = { null })
        assertEquals(
            "https://www.youtube.com/watch?v=tmdbTrailer",
            fallback.load(Kind.ANIME, details, ExternalIds(mal = 16498, tmdb = 1429), { null }, TmdbClient("t"))
        )
        assertTrue(tmdbRequests >= 1)
        fallback.clearCache()
        trailer.clearCache()
    }

    @Test fun cancellationFromAniListIsRethrown() = runBlocking {
        val trailer = ExternalTrailer(anilistTrailer = { throw CancellationException("stop") })
        val details = Details(
            title = "Attack on Titan", url = "https://aniworld.to/anime/aot",
            source = SourceId.ANIWORLD, kind = Kind.ANIME
        )
        try {
            trailer.load(Kind.ANIME, details, ExternalIds(mal = 16498), { null }, null)
            throw AssertionError("Abbruch erwartet")
        } catch (expected: CancellationException) {
            assertEquals("stop", expected.message)
        }
        trailer.clearCache()
    }

    @Test fun cachedTrailerExpiresAfterTtl() = runBlocking {
        var clock = 10L
        var calls = 0
        Net.apiTransport = { _, _, _ ->
            calls += 1
            """{"results":[{"key":"officialDE","site":"YouTube","type":"Trailer","official":true}]}"""
        }
        val trailer = ExternalTrailer(now = { clock })
        trailer.load(Kind.MOVIE, movie(), null, { null }, TmdbClient("t"))
        trailer.load(Kind.MOVIE, movie(), null, { null }, TmdbClient("t"))
        assertEquals(1, calls)
        clock += ExternalTrailer.TTL_MS + 1
        TmdbClient.clearCache()
        trailer.load(Kind.MOVIE, movie(), null, { null }, TmdbClient("t"))
        assertEquals(2, calls)
        trailer.clearCache()
    }
}
```

- [ ] **Step 2: Tests laufen lassen und Fehlschlag prüfen**

Run: `$GRADLE testDebugUnitTest --tests "de.nova.player.ExternalTrailerTest" --console=plain --no-daemon`
Expected: FAIL (unresolved reference `ExternalTrailer`).

- [ ] **Step 3: Implementieren**

- `shouldFetchExternal(localUrl, externalEnabled, offline) = !offline && externalEnabled && localUrl.isNullOrBlank()`.
- Cache: `LinkedHashMap<String, Pair<String, Long>>` (Link, Zeit) mit `MAX_ENTRIES`, Zugriff `synchronized`; Schlüssel `details.url`; `load` gibt frischen Eintrag (`now() - at in 0 until TTL_MS`) zurück; nur nicht-null Links cachen; `clearCache()` leert.
- Kennungsauflösung wie in Task 3: `resolved`-Flag, `resolveIds` höchstens einmal pro `load`; `CancellationException` weiterwerfen, andere Fehler → `null`.
- Auswahl:
  - `MOVIE`: `tmdbId = details.tmdbId ?: ids?.tmdb ?: resolve()?.tmdb`; `link = tmdb?.trailer(tmdbId, Kind.MOVIE)` bei gesetzter ID.
  - `SERIES`: `tmdbId = ids?.tmdb ?: resolve()?.tmdb`; `link = tmdb?.trailer(tmdbId, Kind.SERIES)`.
  - `ANIME`: `malId = ids?.mal ?: resolve()?.mal`; wenn `malId != null`: `link = try { anilistTrailer(malId) } catch (c: CancellationException) { throw c } catch (_: Throwable) { null }`. Ist `link == null`: `tmdbId = current?.tmdb ?: resolve()?.tmdb`; `link = tmdb?.trailer(tmdbId, if (details.single) Kind.MOVIE else Kind.SERIES)`. (TMDB-Fehler dürfen hier nach oben; die UI zeigt dann „Trailer konnte nicht geladen werden.“)
- Wenn `link != null`, cachen und zurückgeben, sonst `null`.

- [ ] **Step 4: Tests laufen lassen und Erfolg prüfen**

Run: `$GRADLE testDebugUnitTest --tests "de.nova.player.ExternalTrailerTest" --console=plain --no-daemon`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/de/nova/player/data/ExternalTrailer.kt \
  app/src/test/java/de/nova/player/ExternalTrailerTest.kt
git commit -m "Trailer: externe Quelle auf Klick vorbereiten und cachen"
```

---

### Task 5: Einstellungen und Sicherung

**Files:**
- Modify: `app/src/main/java/de/nova/player/data/SettingsStore.kt`
- Modify: `app/src/main/java/de/nova/player/data/BackupLogic.kt`
- Modify: `app/src/main/java/de/nova/player/ui/SettingsScreen.kt`
- Test: `app/src/test/java/de/nova/player/BackupLogicTest.kt`

**Interfaces:**
- Consumes: bestehendes Muster `externalMetadataEnabled` / `setExternalMetadataEnabled` / `BackupSettings`.
- Produces:
  - `Settings.externalRecommendationsEnabled: Boolean = false`
  - `Settings.externalTrailersEnabled: Boolean = false`
  - `SettingsStore.setExternalRecommendationsEnabled(value: Boolean)`
  - `SettingsStore.setExternalTrailersEnabled(value: Boolean)`
  - `BackupSettings.externalRecommendationsEnabled: Boolean? = null`, `BackupSettings.externalTrailersEnabled: Boolean? = null`
  - `@Composable private fun DiscoverSettings(store: SettingsStore, settings: Settings)` in `SettingsScreen.kt`.

- [ ] **Step 1: Failing Test schreiben**

In `BackupLogicTest.kt` ergänzen:

```kotlin
@Test
fun externalDiscoverSwitchesDefaultOffAndTravelWithBackup() {
    assertFalse(Settings().externalRecommendationsEnabled)
    assertFalse(Settings().externalTrailersEnabled)
    val backupSettings = BackupLogic.settingsOf(
        Settings(externalRecommendationsEnabled = true, externalTrailersEnabled = true)
    )
    assertEquals(true, backupSettings.externalRecommendationsEnabled)
    assertEquals(true, backupSettings.externalTrailersEnabled)
    val text = BackupLogic.encode(emptyList(), emptyList(), 1L, backupSettings)
    assertEquals(backupSettings, BackupLogic.parse(text)!!.settings)
    assertNull(BackupSettings().externalRecommendationsEnabled)
    assertNull(BackupSettings().externalTrailersEnabled)
}
```

(`assertFalse`/`assertNull` sind in der Datei schon importiert.)

- [ ] **Step 2: Test laufen lassen und Fehlschlag prüfen**

Run: `$GRADLE testDebugUnitTest --tests "de.nova.player.BackupLogicTest" --console=plain --no-daemon`
Expected: FAIL (unresolved references `externalRecommendationsEnabled`, `externalTrailersEnabled`).

- [ ] **Step 3: Implementieren**

- `SettingsStore.kt`:
  - Am Ende von `data class Settings` (nach `trackingMdbListKey`):
    ```kotlin
    /** Optional external suggestions for the open title. Off = genre-based row. */
    val externalRecommendationsEnabled: Boolean = false,
    /** Optional external trailer lookup on the trailer button. Off = source trailer only. */
    val externalTrailersEnabled: Boolean = false
    ```
  - Schlüssel neben `keyExternalMetadata`: `keyExternalRecommendations = booleanPreferencesKey("external_recommendations_enabled")`, `keyExternalTrailers = booleanPreferencesKey("external_trailers_enabled")`.
  - In `flow`: `externalRecommendationsEnabled = prefs[keyExternalRecommendations] ?: false`, `externalTrailersEnabled = prefs[keyExternalTrailers] ?: false`.
  - In `applyBackup` nach `backup.externalMetadataEnabled`: beide Werte mit `.let { prefs[...] = it; applied++ }` übernehmen.
  - Setter neben `setExternalMetadataEnabled`: `context.dataStore.edit { it[key...] = value }`.
- `BackupLogic.kt`: `BackupSettings` um beide `Boolean? = null` erweitern; `settingsOf` übernimmt beide Felder.
- `SettingsScreen.kt`:
  - In `ServicesSettings` sieht der Block danach so aus (die vorhandenen Divider bleiben, `DiscoverSettings` kommt dazwischen):
    ```kotlin
    MetadataSettings(store, settings)

    SettingsDivider()

    DiscoverSettings(store, settings)

    SettingsDivider()

    TrackingSettings(app, store, library, settings, onOpenTitle)
    ```
  - Neue Composable `DiscoverSettings` (Muster wie `MetadataSettings`):
    - `val scope = rememberCoroutineScope()`
    - `SectionTitle("Empfehlungen und Trailer")`
    - Text (bodySmall, onSurfaceVariant, Padding wie in `MetadataSettings`):
      „Standard: Ähnliche Titel kommen aus den Genres der Quelle, Trailer von der Titelseite. Eingeschaltet fragt Nova für Filme TMDB, für Serien IMDb (Rückfall TMDB) und für Anime AniList. Ähnliche Titel erscheinen nur, wenn sie im Bestand sind. Trailer werden erst beim Klick auf den Knopf geladen; dafür können Kennungen nötig sein.“
    - Zwei Zeilen `Row` mit `Text` (weight 1f) und `Switch`, Muster aus `MetadataSettings`:
      - Label „Externe Empfehlungen“, `checked = settings.externalRecommendationsEnabled`, `onCheckedChange = { scope.launch { store.setExternalRecommendationsEnabled(it) } }`, `focusRing(CircleShape)`, `buttonHint("Externe Empfehlungen", ...)` mit kurzen Hinweisen (an: „Lädt ähnliche Titel von TMDB, IMDb oder AniList. Nur Titel aus dem Bestand werden angezeigt.“ / aus: „Nutzt wieder die Genre-Vorschläge der Quelle.“).
      - Label „Externe Trailer“, `checked = settings.externalTrailersEnabled`, `onCheckedChange = { scope.launch { store.setExternalTrailersEnabled(it) } }`, Hinweise (an: „Sucht Trailer erst beim Klick auf den Trailer-Knopf, wenn die Quelle keinen nennt.“ / aus: „Zeigt nur Trailer von der Titelseite.“).
  - Keine Quellnamen in den Texten; nur Metadaten-Dienste.

- [ ] **Step 4: Test laufen lassen und Erfolg prüfen**

Run: `$GRADLE testDebugUnitTest --tests "de.nova.player.BackupLogicTest" --console=plain --no-daemon`
Expected: PASS (der Task kompiliert zugleich `SettingsScreen.kt` mit).

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/de/nova/player/data/SettingsStore.kt \
  app/src/main/java/de/nova/player/data/BackupLogic.kt \
  app/src/main/java/de/nova/player/ui/SettingsScreen.kt \
  app/src/test/java/de/nova/player/BackupLogicTest.kt
git commit -m "Einstellungen: Optionen für externe Empfehlungen und Trailer"
```

---

### Task 6: Detailseite anbinden

**Files:**
- Modify: `app/src/main/java/de/nova/player/NovaApp.kt`
- Modify: `app/src/main/java/de/nova/player/ui/DetailScreen.kt`

**Interfaces:**
- Consumes: `ExternalSimilar.load`, `ExternalTrailer.load`, `ExternalTrailer.shouldFetchExternal`, `Settings.externalRecommendationsEnabled`, `Settings.externalTrailersEnabled`, `NovaApp.resolveMetadata`, `SimilarTitles.load`, `Diagnose.log/record`.
- Produces:
  - In `NovaApp`: `val externalSimilar = ExternalSimilar()`, `val externalTrailer = ExternalTrailer()`, `suspend fun tmdbClient(): TmdbClient?`.
  - In `DetailScreen`: Zustand `trailerBusy`, lokale Funktion `openTrailer(link: String)`, Parameter `externalTrailer`/`trailerBusy` in `Header`.

- [ ] **Step 1: Implementieren (keine neuen Compose-UI-Tests)**

Das Projekt testet keine Composables; die prüfbaren Entscheidungen stecken in `ExternalTrailer.shouldFetchExternal` und den Data-Klassen aus Task 1–4. Deshalb hier direkt implementieren und Einheitstests als Regressionsschutz laufen lassen.

- **NovaApp.kt**:
  - Bei den Feldern für `metadata`/`metadataService`:
    ```kotlin
    val externalSimilar = ExternalSimilar()
    val externalTrailer = ExternalTrailer()
    ```
  - Neben `resolveMetadata(...)`:
    ```kotlin
    /** TMDB client with the saved token or the built-in token, or null when no token exists. */
    suspend fun tmdbClient(): TmdbClient? {
        val token = settings.flow.first().tmdbToken.ifBlank { EmbeddedSecrets.tmdbToken }.trim()
        return if (token.isEmpty()) null else TmdbClient(token)
    }
    ```
    Imports `ExternalSimilar`, `ExternalTrailer` ergänzen.
- **DetailScreen.kt**:
  - Imports ergänzen: `de.nova.player.data.ExternalTrailer`, `de.nova.player.metadata.ExternalIds`, `kotlinx.coroutines.withTimeoutOrNull`, `kotlinx.coroutines.ensureActive` (falls nicht vorhanden).
  - Datei-Konstante: `private const val ID_WAIT_MS = 6_000L`.
  - Zustand neben `similar`: `var trailerBusy by remember(url) { mutableStateOf(false) }`.
  - Lokale Helfer im Composable-Body (nach `showNote`/`showNote`-Definition):
    ```kotlin
    fun openTrailer(link: String) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(link))
        if (context !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val opened = try { context.startActivity(intent); true } catch (_: Exception) { false }
        if (!opened) showNote("Keine App für Trailer gefunden.")
    }

    suspend fun resolveIdsFor(d: Details): ExternalIds? = try {
        withTimeoutOrNull(ID_WAIT_MS) {
            app.resolveMetadata(kind, d.url, d.title, activeSource.id)
        }?.ids
    } catch (c: CancellationException) {
        throw c
    } catch (_: Throwable) {
        null
    }
    ```
  - **Ähnliche Titel:** Die bestehende `LaunchedEffect(loaded?.url, loaded?.genres, offline, activeSource.id)` erweitern:
    - Keys: `loaded?.url, loaded?.genres, offline, activeSource.id, settings.externalRecommendationsEnabled, settings.extraMovieSource`.
    - Lokale Reihe wie bisher laden und `similar` setzen (inkl. Diagnose-Fehlerbehandlung).
    - Danach, nur wenn `settings.externalRecommendationsEnabled`: `ensureActive()`; `val storedIds = metadata?.get(d.url)?.ids ?: metadata?.get(activeUrl)?.ids`; `val external = app.externalSimilar.load(kind = kind, details = d, ids = storedIds, resolveIds = { resolveIdsFor(d) }, tmdb = app.tmdbClient(), extraMovieSource = settings.extraMovieSource, trace = { Diagnose.log("Ähnliche", it) })`. Ist `external.isNotEmpty()`, `similar = external` setzen. Fehler außer Abbruch mit `Diagnose.record("Ähnliche", "Art=${kind.name}, Quelle=${activeSource.id.name}, Titel-Slug=${TitleDiagnose.slug(activeUrl)}", t)` protokollieren und die lokale Reihe stehen lassen; `CancellationException` weiterwerfen.
  - **Trailer-Aufruf im Header** (bisher `trailerUrl = if (offline) null else d.trailerUrl, onTrailer = { ... }`):
    ```kotlin
    trailerUrl = if (offline) null else d.trailerUrl,
    externalTrailer = !offline && settings.externalTrailersEnabled,
    trailerBusy = trailerBusy,
    onTrailer = {
        val local = d.trailerUrl
        if (!local.isNullOrBlank()) {
            openTrailer(local)
        } else if (ExternalTrailer.shouldFetchExternal(local, settings.externalTrailersEnabled, offline) && !trailerBusy) {
            scope.launch {
                trailerBusy = true
                try {
                    val storedIds = metadata?.get(d.url)?.ids ?: metadata?.get(activeUrl)?.ids
                    val link = app.externalTrailer.load(
                        kind = kind,
                        details = d,
                        ids = storedIds,
                        resolveIds = { resolveIdsFor(d) },
                        tmdb = app.tmdbClient()
                    )
                    if (link != null) openTrailer(link) else showNote("Kein Trailer gefunden.")
                } catch (c: CancellationException) {
                    throw c
                } catch (t: Throwable) {
                    Diagnose.record(
                        "Trailer",
                        "Art=${kind.name}, Quelle=${activeSource.id.name}, " +
                            "Titel-Slug=${TitleDiagnose.slug(activeUrl)}",
                        t
                    )
                    showNote("Trailer konnte nicht geladen werden.")
                } finally {
                    trailerBusy = false
                }
            }
        }
    },
    ```
  - **Header-Signatur und Knopf:** Parameter `externalTrailer: Boolean = false`, `trailerBusy: Boolean = false` ergänzen. Sichtbarkeit: `if (!trailerUrl.isNullOrBlank() || externalTrailer)`; `onClick = { if (!trailerBusy) onTrailer() }` (Knopf bleibt aktiv, damit der Fokus auf Fernbedienung/TV nicht springt). Hinweistext: bei vorhandenem `trailerUrl` wie bisher „Öffnet den Trailer in einer anderen App.“, sonst „Sucht den Trailer und öffnet ihn in einer anderen App.“. Beschriftung bleibt „Trailer“.
  - **Hinweis unten:** Bedingung von `if (markBusy || markNote != null)` auf `if (markBusy || trailerBusy || markNote != null)` erweitern; Text:
    ```kotlin
    text = when {
        markBusy -> "Wird markiert …"
        trailerBusy -> "Trailer wird gesucht …"
        else -> markNote.orEmpty()
    }
    ```
    Farbe: `markBusy || trailerBusy -> onSurfaceVariant`, sonst wie bisher (`markGood` → primary, sonst error).
  - Kein Abruf externer Daten beim bloßen Öffnen der Detailseite für Trailer. `SimilarTitlesRow` bleibt unverändert (Titel „Ähnliche Titel“).

- [ ] **Step 2: Tests und Kompilierung prüfen**

Run: `$GRADLE testDebugUnitTest --tests "de.nova.player.ExternalProvidersTest" --tests "de.nova.player.ExternalCatalogTest" --tests "de.nova.player.ExternalSimilarTest" --tests "de.nova.player.ExternalTrailerTest" --tests "de.nova.player.BackupLogicTest" --tests "de.nova.player.SimilarTitlesTest" --tests "de.nova.player.SearchSuggestLogicTest" --console=plain --no-daemon`
Expected: PASS; der Task kompiliert `NovaApp.kt` und `DetailScreen.kt` mit.

- [ ] **Step 3: Commit**

```bash
git add app/src/main/java/de/nova/player/NovaApp.kt \
  app/src/main/java/de/nova/player/ui/DetailScreen.kt
git commit -m "Detailseite: externe Empfehlungen und Trailer auf Klick"
```

---

## Abschlussprüfung nach Task 6

- `$GRADLE lintDebug testDebugUnitTest --console=plain --no-daemon` muss ohne Fehler durchlaufen.
- Kein neuer UI-Test, kein Geräte-/Emulator-Test: Die Anzeige der externen Reihe, das Erscheinen des Trailer-Knopfs, der Busy-Hinweis und die neuen Schalter sind auf einem Gerät zu prüfen (online/offline, Schalter an/aus, Film/Serie/Anime, Titel mit und ohne Quell-Trailer, TV-Fokus).
- Release (Version, `IDEEN.md`, Tag, Push) ist nicht Teil dieses Plans; er folgt dem geltenden Chat-Modus, wenn die Umsetzung freigegeben ist.
