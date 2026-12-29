# HD-Filme als zweite Filmquelle Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Nova findet Filme zusätzlich über HD-Filme, ohne Filmo zu verdrängen, und zeigt HD-Filme bei der Personensuche sowie in allen bestehenden Nova-Funktionen ein.

**Architecture:** `HdFilmeSource` ist eine zweite `ContentSource` für `Kind.MOVIE`. `Sources.of(Kind.MOVIE)` bleibt Filmo; HD-Filme wird nur über `Sources.byId(SourceId.HD_FILME)` genutzt. Die Film-Suche führt Filmo- und HD-Filme-Treffer je Suchvariante zusammen: Filmo gewinnt bei gleicher TMDB-Film-ID oder gleichem Titel, HD-Filme ergänzt. Die TMDB-Film-ID von HD-Filme steht im Titel-Link (`/filme1/<tmdbId>-<slug>-stream`, live geprüft: `949-heat-stream` = Heat, TMDB 949); Filmo-Titel- und Personenseiten liefern keine TMDB-ID. HD-Filme-Titel reichen ihre TMDB-ID an die Metadaten weiter und werden dort direkt per ID aufgelöst. Personen kommen bei HD-Filme nicht aus der Seitensuche, sondern über die eingebaute TMDB-Personensuche und die TMDB-IDs aus den HD-Filme-Personenlinks (`/actors/<slug>-<tmdbId>`, `/director/<slug>-<tmdbId>`). Filmo- und HD-Filme-Personen werden zu **einem** Chip je Person verschmolzen; der Chip trägt beide Links. Die Personenseite lädt die Werke beider Quellen parallel und führt sie wie die Filmsuche zusammen. Wiedergabe und Download laufen über die bestehende `hosters`/`resolve`-Schnittstelle; Details, Metadaten, Tracking, Merkliste, Fortschritt und Offline nutzen wie bisher `source`.

**Tech Stack:** Kotlin 17, Jetpack Compose (nur bestehende Aufrufer), Jsoup, OkHttp über `Net`, kotlinx.serialization, JUnit 4, kotlinx-coroutines-test. Keine neuen Bibliotheken.

**Spec:** Nutzeranfrage vom 28.12.2026 (dieser Plan, keine separate Designdatei). Bestehende Personenregeln: [docs/superpowers/specs/2026-12-19-personensuche-design.md](../specs/2026-12-19-personensuche-design.md). Abweichung zur bestehenden Regel „Personen werden nicht über Quellen hinweg verschmolzen“: Filmo und HD-Filme teilen sich einen Personen-Chip (Nutzerentscheidung vom 28.12.2026). Nutzerentscheidung vom 28.12.2026: TMDB-IDs für Titel und Personen nutzen. Geprüft am 28.12.2026: HD-Filme-Titellinks enthalten die TMDB-Film-ID; Filmo-Titel- und Personenseiten enthalten keine TMDB-ID. Vorlage für HD-Filme: Streamflix-Adapter `scratch/hdfilme/HDFilmeTodayAdapter.kt` und `scratch/hdfilme/HDFilmeProvider.kt`.

## Global Constraints

- Android `minSdk 22`, `compileSdk 34`, `targetSdk 34`, `jvmTarget 17`; keine neuen Abhängigkeiten, keine SDK-/AGP-Upgrades, Fire TV unverändert.
- Quelle, Hoster und URLs nie in der UI. Kategorien heißen „Film“, „Serie“, „Anime“; Fehlertexte sind deutsch, kurz und ohne Werbetext der Quelle (kein „VPN“-Text).
- Netz nur über `de.nova.player.core.Net`; `CancellationException` wird nie geschluckt und immer weitergeworfen.
- Nur Filme von HD-Filme (`/filme1/...`); Serien-Links (`/serie/...`, `/serien/...`) werden verworfen.
- `Sources.of(Kind.MOVIE)` bleibt Filmo. HD-Filme ist Zusatzquelle über `Sources.byId(SourceId.HD_FILME)`.
- Personen erscheinen als ein Chip je Person, auch wenn Filmo und HD-Filme dieselbe Person liefern. Die Personenseite führt die Werke beider Quellen zusammen (Filmo zuerst, HD-Filme ergänzt).
- Titel werden über die TMDB-Film-ID zusammengeführt, wenn beide Seiten eine liefern; sonst über den normalisierten Titel. Filmo bleibt zuerst.
- Keine Änderungen an Startseite, Popular-, Genre- oder A–Z-Listen, Player-UI, Datenbankschema, Sicherungsformat, Einstellungs-UI, Version oder Release.
- Jeder Task endet mit Tests und einem eigenen Commit auf dem aktuellen Branch. Dieser Plan selbst ändert nur `docs/`.
- Test-Setup für alle Tasks:

```bash
export JAVA_HOME="$PWD/scratch/tools/jdk-17.0.21.1+2" ANDROID_HOME="$PWD/scratch/tools/sdk"
GRADLE="$PWD/scratch/tools/gradle-8.7/bin/gradle"
```

## Probleme und Grenzen (vor der Umsetzung lesen)

1. **Keine Personensuche bei HD-Filme.** `/suche`, `/api/suche`, `/discover`, Sitemap und Robots enthalten keine Personensuche und keinen Personenindex. Personen erscheinen nur als Links auf Detail- und Personenseiten: `/actors/<name>-<tmdbId>` und `/director/<name>-<tmdbId>`; die Zahl ist die TMDB-Personen-ID (z. B. Al Pacino 1158, Michael Mann 638). Die HD-Filme-Detailseite liefert diese IDs also mit (live geprüft: `movie_heat.html` verlinkt `/actors/al-pacino-1158` und `/director/michael-mann-638`). Der Plan nutzt deshalb die vorhandene TMDB-Anbindung: `TmdbClient.searchPeople` liefert ID, Name und `known_for_department`, daraus entsteht die HD-Filme-Personen-URL. Grenzen: nur Schauspieler und Regisseure; TMDB-Token und aktivierte Metadaten-Dienste nötig; der Slug wird aus dem Namen erzeugt (Umlaute als `ae/oe/ue`, wie auf der Seite); ob die Seite jeden Slug akzeptiert, ist nicht geprüft. Fällt TMDB aus, bleiben Titelsuche und Filmo-Personen unverändert (dann gibt es nur den Filmo-Chip).
2. **Wiedergabe ist nicht live geprüft.** Die Detailseite enthält nur den Play-Link `/filme1/dl/<id>`. Dieser Link lieferte aus der Testumgebung die Seite „Fehler – VPN Zugang nötig“ (Geo-/VPN-Sperre); die gespeicherte HTML-Seite enthält weder `self.__next_f` noch IMDb-ID noch eine devideosrc-URL. Der Plan folgt der Streamflix-Kette: zuerst direkte devideosrc-URL/IMDb aus der Seite, sonst Play-Link folgen, iframe/devideosrc laden, `main[data-resolve-token][data-id]` an `https://devideosrc.co/api/resolve` senden und `sources[]` als Hoster anbieten. Das ist ein Entwurf aus dem Streamflix-Code, kein verifizierter Live-Ablauf. Auf einem Gerät im Zielmarkt (ggf. mit VPN) muss Task 4 vor einer Freigabe geprüft werden. Ist der Play-Link gesperrt und fehlt die devideosrc-Angabe, ist HD-Filme nur durchsuchbar, aber nicht abspielbar; der Plan liefert dann nur eine saubere Meldung „Kein Anbieter auf dieser Seite.“ Die TMDB-Titel-ID aus dem Link wird für die Wiedergabe nicht genutzt und ersetzt keine fehlende IMDb- oder Player-Angabe.
3. **Cloudflare und Domains.** Das JSON `/api/suche?q=…&g=1` liefert aus der Testumgebung 403 („error code: 1006“ oder „Just a moment…“). Die HTML-Suche `/suche?q=…` liefert 200. Deshalb ist die HTML-Suche die erste Wahl, JSON nur der Rückfall. Bekannte Domains: `https://hdfilme.to` (Standard, liefert die geprüften Seiten), `https://hd-filme.today`, `https://hd-filme.stream`. Es gibt keine Domainliste wie `filmo.domains`; neue Domains werden erst mit einem App-Update bekannt. Fremde Hosts werden nicht übernommen.
4. **Feste Schlüssel-URL.** Karten- und Detail-URLs werden auf `https://hdfilme.to/...` normalisiert. Der Abruf geht über die aktive Domain (`SourceDomains.rewrite`). So bleiben Fortschritt, Merkliste, Suchcache und Tracking-Schlüssel bei einem Domainwechsel gleich. Alte gespeicherte Einträge mit `hd-filme.today` oder `hd-filme.stream` werden auf `hdfilme.to` normalisiert.
5. **Dubletten nach TMDB-Film-ID und Titel.** HD-Filme liefert die TMDB-Film-ID direkt: Die Zahl im Titelpfad `/filme1/<tmdbId>-<slug>-stream` ist die TMDB-Film-ID (live geprüft: TMDB 949 ist Heat und passt zu `949-heat-stream`; weitere Beispiele von der Al-Pacino-Seite: 238 = Der Pate, 398978 = The Irishman). Auch der JSON-Rückfall nutzt diese ID in `id` und `url`. Filmo liefert in Titel- und Personenseiten **keine** TMDB-ID: `data-movie-id="4514"` für Sleeping with Other People ist eine interne Filmo-Nummer (TMDB 302699), für Inception `6697` (TMDB 27205); im HTML stehen weder `tmdb`/`themoviedb` noch IMDb-Links oder `tt…`-IDs (live geprüft am 28.12.2026). Deshalb gilt: gleiche TMDB-ID (beide gesetzt und gleich), gleiche URL oder – wenn mindestens eine Seite keine TMDB-ID hat – gleicher normalisierter Titel. Filmo bleibt zuerst. Zwei verschiedene gesetzte TMDB-IDs sind nie eine Dublette, auch bei gleichem Titel (Neuverfilmung). Grenze: Filmo-Titel haben in der Suche keine TMDB-ID; ein Remake mit gleichem deutschem Titel wird deshalb weiterhin als Dublette verworfen, solange nur der Titel vergleichbar ist. Eine Filmo-TMDB-ID über zusätzliche Abfragen zu holen ist nicht Teil dieses Plans.
6. **Ein gemeinsamer Personen-Chip, Abgleich über Name und Rolle.** Filmo und HD-Filme zeigen **einen** Chip je Person. HD-Filme liefert die TMDB-Personen-ID im Personenlink (`/actors/al-pacino-1158`). Die Filmo-Suche liefert nur `/people/al-pacino` ohne TMDB-ID; auch die Filmo-Detailseite enthält keine TMDB-ID (live geprüft am 28.12.2026). Deshalb wird eine Filmo-Person mit der TMDB-Person verbunden, wenn der normalisierte Name gleich ist und die Rolle passt (Filmo nennt keine Rolle, HD-Filme schon). Der Chip behält den Filmo-Link als ersten Link und trägt den HD-Filme-Link samt TMDB-ID als zweiten Link. Ohne TMDB-Treffer bleibt der Filmo-Chip allein. Grenzen: Gleichnamige Personen lassen sich ohne Filmo-ID nicht sicher trennen; eine falsche Zusammenführung ist möglich. HD-Filme-Personen ohne Filmo-Treffer bleiben ein eigener Chip.
7. **Personenseite.** Ein Tipp auf den gemeinsamen Chip lädt die Personen-Seiten von Filmo und HD-Filme parallel. Die Werke werden wie die Filmsuche zusammengeführt: Filmo zuerst, HD-Filme ergänzt; gleiche TMDB-ID oder gleicher Titel nur einmal; nur Filme, nur die erste Seite. Fällt eine Quelle aus, bleiben die Werke der anderen sichtbar. Fallen beide aus, zeigt die bestehende `PersonScreen`-Meldung mit „Nochmal versuchen“. `CancellationException` wird nie geschluckt.
8. **Metadaten mit TMDB-Titel-ID.** HD-Filme-Titel tragen ihre TMDB-Film-ID aus dem Link. `Details.tmdbId` geht als `MetadataQuery.sourceTmdb` in die Metadaten; `TmdbClient.byTmdb` lädt den Film direkt per ID, der Matcher bestätigt ihn über die TMDB-ID auch bei abweichendem deutschem Titel oder Jahr. Ohne TMDB-Token oder bei einem Fehler läuft die bisherige Suche über Titel, Jahr, Genres, Laufzeit und Besetzung weiter; die bekannte TMDB-ID bleibt als Quell-ID erhalten. Filmo hat keine Quell-TMDB-ID und bleibt bei der bisherigen Titelsuche. IMDb-IDs werden nur genutzt, wenn sie in Seite oder Skripten stehen. Der Quellname erscheint nur in Diagnose/Logs, nie in der UI.
9. **Alte App-Versionen und Sicherungen.** Neue Einträge speichern `source = "HD_FILME"`. Ältere App-Versionen kennen diesen Wert nicht und ordnen ihn an einigen Stellen AniWorld zu. Sicherungen mit HD-Filme-Einträgen sind deshalb erst mit der neuen Version sinnvoll lesbar.

## Review Focus

Diese fünf Fälle sind nicht durch den einfachen Trefferfall abgedeckt. Jeder Fall hat einen Test in dem Task, der den Code besitzt.

1. **HTML-Suche durch Cloudflare gesperrt, JSON erlaubt / beide Quellen verschieden:** Die Filmsuche muss HD-Filme-Treffer über JSON nachladen; fällt HD-Filme ganz aus, bleiben Filmo-Treffer sichtbar; fällt Filmo aus, bleiben HD-Filme-Treffer sichtbar. Tests in Task 1 (`searchFallsBackToJsonWhenHtmlFails`) und Task 2 (`hdFilmeFailureLeavesFilmoResults`, `filmoFailureStillShowsHdFilme`).
2. **Gleiche Titel, TMDB-IDs und Suchvarianten:** HD-Filme darf keinen Filmo-Titel doppeln; gleiche TMDB-ID ergibt nur einen Treffer, auch bei abweichendem Titel; verschiedene TMDB-IDs bleiben auch bei gleichem Titel getrennt (Neuverfilmung); „Dick und Doof“, „Dick & Doof“ und „Dick and Doof“ dürfen denselben HD-Filme-Film nur einmal liefern; Serien- und Anime-Suche dürfen HD-Filme nicht anfragen. Tests in Task 2 (`movieSearchAddsHdFilmeAfterFilmoWithoutDuplicateTitle`, `movieVariantsDoNotDuplicateHdFilme`, `mergeDropsSameTmdbIdEvenWithDifferentTitle`, `mergeKeepsRemakeWithDifferentTmdbId`, `seriesSearchDoesNotAskHdFilme`).
3. **Ein Personen-Chip, Quellenausfall, ausgeschaltete Metadaten, Abbruch:** Filmo- und HD-Filme-Personen mit gleichem Namen werden zu einem Chip mit beiden Links; ohne TMDB bleibt der Filmo-Chip allein, ohne Filmo bleibt der HD-Filme-Chip. Die Personenseite führt Werke beider Quellen zusammen; bei einem Quellenfehler bleiben die Werke der anderen Quelle sichtbar. Unpassende Personen und Produzenten werden verworfen; `CancellationException` wird weitergereicht; Personensuche und Personenwerke funktionieren auch, wenn die Titelsuche oder eine Quelle scheitert. Tests in Task 3 (`movieSearchMergesPersonChipsAcrossSources`, `personChipStaysFilmoOnlyWithoutTmdb`, `personChipStaysHdFilmeOnlyWhenFilmoFails`, `personWorksCombinesBothSourcesFilmoFirst`, `personWorksKeepsOtherSourceWhenOneFails`, `personWorksCancellationIsRethrown`, `searchStillHasCardsWhenPeopleLookupFails`, `personStillFoundWhenTitleSearchFails`, `peopleCancellationIsRethrown`) und Task 5 (`installWithoutMetadataReturnsNoPeople`, `installTurnsLookupErrorsIntoEmptyPeople`, `installKeepsCancellation`).
4. **Gesperrter Player-Link, VPN-Seite, kaputte devideosrc-Antwort, unbekannter Hoster:** `hosters` liefert dann eine leere Liste statt Werbetext oder Absturz; direkte HLS-/MP4-Links werden ohne Extraktor geöffnet; Hosterseiten laufen über `Extractors`; bekannte Hoster werden auf die Einstellungsnamen abgebildet (`VOE`, `Doodstream`, `Filemoon`, `Vidmoly`), damit die Anbieter-Reihenfolge der Einstellungen auch bei HD-Filme greift, unbekannte bleiben `Server N (host)`; Abbruch wird weitergereicht. Tests in Task 4 (`hostersFollowsPlayLinkWhenNoEmbedOnPage`, `hostersMapKnownHostsToSettingsNames`, `hostersRejectsVpnPageWithNeutralResult`, `hostersUsesEmbedFromPageWhenPresent`, `resolveDirectHlsIsReturnedWithoutExtractor`, `resolveEmbedUsesExtractors`, `hostersCancellationIsRethrown`).
5. **Domainwechsel, TMDB-Titel-ID und alle Nova-Pfade:** Karten-URLs bleiben auf `hdfilme.to`, der Abruf wechselt auf die aktive Domain; die TMDB-Film-ID kommt aus dem Titel-Link und geht als `sourceTmdb` in die Metadaten; Metadaten bekommen `source = HD_FILME`; Tracking-Codec, Download-Anfrage, Pins und Bibliothek behalten `HD_FILME`. Tests in Task 1 (`hdFilmeDomainSwitchKeepsCanonicalLink`, `tmdbIdComesFromTitleUrl`), Task 5 (`hdFilmeSourceIsPassedToLoadDetailsAndRecord`, `sourceTmdbConfirmsCandidateEvenWithDifferentTitle`, `sourceTmdbIsKeptWhenNoCandidateMatches`, `intentCodecKeepsHdFilmeFilmSource`, `hdFilmeDownloadUsesSourceAndCanonicalTitle`, `libraryKnowsHdFilmeSource`).

---

## File Structure

Neue Dateien:

- `app/src/main/java/de/nova/player/source/HdFilmeParser.kt` – reine Parser: HTML/JSON-Suche, Personenkarten, Details, Play-Links, devideosrc-Nutzlast und -Quellen, direkte Medien-URLs, Sperrseiten.
- `app/src/main/java/de/nova/player/source/HdFilmeSource.kt` – `ContentSource` für HD-Filme: Suche, Personen-Werke, Details, Folgen, Weiterleitung an Wiedergabe; feste kanonische URLs.
- `app/src/main/java/de/nova/player/source/HdFilmePeople.kt` – TMDB-Personen auf HD-Filme-URLs abbilden, Zugang einhängen, Fehler und Abbruch behandeln.
- `app/src/main/java/de/nova/player/data/PersonWorks.kt` – Personen-Links (Hauptlink + Zusatzlinks) für die Navigation kodieren und die Werke mehrerer Quellen parallel laden und zusammenführen.
- `app/src/main/java/de/nova/player/source/HdFilmePlayback.kt` – Play-Link/iframe/devideosrc-Kette, Hosterliste, Stream-Auflösung.
- Tests: `app/src/test/java/de/nova/player/HdFilmeTest.kt`, `HdFilmeSearchTest.kt`, `HdFilmePeopleTest.kt`, `HdFilmePlaybackTest.kt`, `HdFilmeWiringTest.kt`.
- Fixtures unter `app/src/test/resources/fixtures/`:
  - `hf_search_heat.html` – Kopie von `scratch/hdfilme/search_heat.html`.
  - `hf_movie_heat.html` – Kopie von `scratch/hdfilme/movie_heat.html`.
  - `hf_actor_al_pacino.html` – Kopie von `scratch/hdfilme/actors_al.html`.
  - `hf_play_vpn.html` – Kopie von `scratch/hdfilme/dl_heat.html` (VPN-Sperrseite).
  - `hf_search_api.json` – kleine JSON-Antwort mit einem Film und einer Serie (Inhalt in Task 1).

Geänderte Dateien:

- `core/Models.kt` – `SourceId.HD_FILME`, `Card.tmdbId`, `Details.tmdbId`, `PersonLink`, `PersonHit` um `tmdbId` und `extraLinks` erweitert.
- `source/ContentSource.kt` – `Sources.hdFilme`, `byId`.
- `source/SourceDomains.kt` – Site, bekannte Hosts, leerer Info-Link, Host-Prüfungen.
- `core/Net.kt` – bekannte Diagnose-Hosts.
- `data/SearchLogic.kt` – Film-Zusammenführung über TMDB-ID und Titel sowie ein Personen-Chip je Person (Filmo + HD-Filme).
- `metadata/TmdbClient.kt` – `searchPeople`, `byTmdb`.
- `metadata/MetadataModels.kt`, `metadata/MetadataProvider.kt`, `metadata/MetadataResolver.kt`, `metadata/MetadataMatcher.kt`, `metadata/MetadataService.kt` – `sourceTmdb` aus `Details.tmdbId` und direkte TMDB-Auflösung per ID.
- `ui/App.kt`, `ui/PersonScreen.kt` – Zusatzlinks im Personen-Ziel und Werke beider Quellen laden.
- `NovaApp.kt` – `HdFilmePeople.install`.
- Tests: `SourceDomainsTest.kt`, `MetadataServiceTest.kt`, `MetadataMatcherTest.kt`, `TrackingPersistenceTest.kt`, `DownloadLogicTest.kt`.

Zusammenführungsregel für Filme (gilt für jede Suchvariante und für „Alle Kategorien“):

1. Filmo wird zuerst gelistet, HD-Filme danach.
2. Beide Quellen laufen je Variante parallel. Scheitert eine Quelle, liefert die andere weiter; scheitern beide, scheitert die Variante wie bisher.
3. Gleiche TMDB-Film-ID (beide gesetzt und gleich), gleiche URL oder gleicher normalisierter Titel (`SearchLogic.titleKey`), sofern nicht beide TMDB-IDs gesetzt und verschieden: der erste Treffer bleibt (Filmo vor HD-Filme). Sind beide TMDB-IDs gesetzt und verschieden, bleiben beide auch bei gleichem Titel. Filmo-Karten haben keine TMDB-ID; dort entscheidet der Titel.
4. Personen: Filmo- und HD-Filme-Personen mit gleichem normalisiertem Namen und passender Rolle werden zu **einem** Chip verschmolzen. Der Chip behält den Filmo-Link als Hauptlink, bekommt den HD-Filme-Link als Zusatzlink und die TMDB-ID. Ohne Treffer in der anderen Quelle bleibt ein Chip dieser Quelle. Innerhalb einer Quelle bleibt die bisherige Deduplizierung; dieselbe Person in zwei Rollen bleibt zweimal sichtbar.
5. Nur `Kind.MOVIE` nutzt HD-Filme. Serien- und Anime-Suche bleiben unverändert.

---

### Task 1: Quelle, Domain und Parser für Suche, Details und Personen-Werke

**Files:**
- Modify: `app/src/main/java/de/nova/player/core/Models.kt`
- Modify: `app/src/main/java/de/nova/player/source/ContentSource.kt`
- Modify: `app/src/main/java/de/nova/player/source/SourceDomains.kt`
- Modify: `app/src/main/java/de/nova/player/core/Net.kt`
- Create: `app/src/main/java/de/nova/player/source/HdFilmeParser.kt`
- Create: `app/src/main/java/de/nova/player/source/HdFilmeSource.kt`
- Create fixtures: `hf_search_heat.html`, `hf_movie_heat.html`, `hf_actor_al_pacino.html`, `hf_search_api.json`
- Test: `app/src/test/java/de/nova/player/HdFilmeTest.kt`
- Test: `app/src/test/java/de/nova/player/SourceDomainsTest.kt` (anpassen)

**Interfaces:**
- Consumes: `ContentSource`, `SourceDomains.html`, `SourceDomains.follow`, `SourceDomains.rewrite`, `SourceDomains.base`, `Cards.poster`, `Net.absolute`.
- Produces:
  - `SourceId.HD_FILME`
  - `Sources.hdFilme: ContentSource`; `Sources.byId(SourceId.HD_FILME) -> hdFilme`
  - `HdFilmeSource.CANONICAL_ORIGIN = "https://hdfilme.to"`; `HdFilmeSource.canonicalUrl(url: String): String`
  - `HdFilmeSource.tmdbId(url: String): Int?` liest die TMDB-Film-ID aus `/filme1/<id>-…`.
  - `Card.tmdbId: Int? = null`; `Details.tmdbId: Int? = null`.
  - `class HdFilmeSource : ContentSource` mit `id = HD_FILME`, `kind = Kind.MOVIE`, `titleUrl`, `searchWithPeople` (in diesem Task nur Karten), `personWorks`, `details`, `episodes`; `hosters` liefert `emptyList()`, `resolve` wirft `IllegalStateException("Kein Stream gefunden.")` (wird in Task 4 ersetzt).
  - `internal object HdFilmeParser`:
    - `fun searchCards(doc: org.jsoup.nodes.Element, base: String): List<Card>`
    - `fun searchCardsFromJson(raw: String, base: String): List<Card>`
    - `fun personCards(doc: org.jsoup.nodes.Element, base: String): List<Card>`
    - `fun details(doc: org.jsoup.nodes.Document, url: String): Details`

- [ ] **Step 1: Failing Tests schreiben**

Fixtures anlegen:

```bash
cp scratch/hdfilme/search_heat.html app/src/test/resources/fixtures/hf_search_heat.html
cp scratch/hdfilme/movie_heat.html app/src/test/resources/fixtures/hf_movie_heat.html
cp scratch/hdfilme/actors_al.html app/src/test/resources/fixtures/hf_actor_al_pacino.html
```

`app/src/test/resources/fixtures/hf_search_api.json`:

```json
{"righe":[
  {"id":949,"tipo":"movie","titolo":"Heat","anno":1995,"voto":"8,3","poster":"https://image.tmdb.org/t/p/w342/9fMjOLFXGGRcrazhstY8VzpFPm5.jpg","url":"/filme1/949-heat-stream"},
  {"id":2,"tipo":"tv","titolo":"Heat","anno":2020,"voto":"6,0","poster":"https://image.tmdb.org/t/p/w342/x.jpg","url":"/serie/123-heat-stream"}
]}
```

Neue Testklasse `HdFilmeTest.kt`:

```kotlin
package de.nova.player

import de.nova.player.core.HttpError
import de.nova.player.core.Kind
import de.nova.player.core.Net
import de.nova.player.core.SourceId
import de.nova.player.source.HdFilmeSource
import de.nova.player.source.SourceDomains
import de.nova.player.source.Sources
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.UnknownHostException

class HdFilmeTest {
    @Before fun setUp() {
        SourceDomains.resetForTests(); Net.transport = null; Net.followTransport = null; Net.apiTransport = null
    }
    @After fun tearDown() {
        SourceDomains.resetForTests(); Net.transport = null; Net.followTransport = null; Net.apiTransport = null
    }

    private fun fixture(name: String): String =
        checkNotNull(javaClass.classLoader?.getResourceAsStream("fixtures/$name")) { "missing fixture $name" }
            .bufferedReader().use { it.readText() }

    private val moviePage = "https://hdfilme.to/filme1/949-heat-stream"

    private fun page(url: String): String = when {
        url.startsWith("https://hdfilme.to/suche") -> fixture("hf_search_heat.html")
        url.startsWith("https://hdfilme.to/actors/") -> fixture("hf_actor_al_pacino.html")
        url.startsWith("https://hdfilme.to/filme1/949-heat-stream") -> fixture("hf_movie_heat.html")
        else -> throw IllegalArgumentException("No fixture for $url")
    }

    @Test fun sourceRegistrationKeepsFilmoAsPrimary() {
        assertEquals(SourceId.HD_FILME, Sources.byId(SourceId.HD_FILME).id)
        assertEquals(Kind.MOVIE, Sources.byId(SourceId.HD_FILME).kind)
        assertEquals(SourceId.FILMO, Sources.of(Kind.MOVIE).id)
    }

    @Test fun searchReturnsOnlyMoviesFromHtml() = runBlocking {
        Net.transport = { page(it) }
        val hits = HdFilmeSource().searchWithPeople("Heat")
        assertTrue(hits.cards.size > 20)
        assertTrue(hits.cards.all { it.url.startsWith("https://hdfilme.to/filme1/") })
        assertTrue(hits.cards.all { it.kind == Kind.MOVIE && it.source == SourceId.HD_FILME })
        val heat = hits.cards.first { it.url == moviePage }
        assertEquals("Heat", heat.title)
        assertEquals("https://image.tmdb.org/t/p/w342/9fMjOLFXGGRcrazhstY8VzpFPm5.jpg", heat.poster)
        assertEquals(949, heat.tmdbId)
        assertTrue(hits.cards.none { it.url.contains("/serie/") })
    }

    @Test fun searchFallsBackToJsonWhenHtmlFails() = runBlocking {
        Net.transport = { url ->
            when {
                url.startsWith("https://hdfilme.to/suche") -> throw HttpError(403, url)
                url.startsWith("https://hdfilme.to/api/suche") -> fixture("hf_search_api.json")
                url.startsWith("https://hd-filme.") -> throw UnknownHostException("down")
                else -> throw IllegalArgumentException("No fixture for $url")
            }
        }
        val hits = HdFilmeSource().searchWithPeople("Heat")
        assertEquals(listOf(moviePage), hits.cards.map { it.url })
        assertEquals("Heat", hits.cards.single().title)
        assertEquals("https://image.tmdb.org/t/p/w342/9fMjOLFXGGRcrazhstY8VzpFPm5.jpg", hits.cards.single().poster)
        assertEquals(949, hits.cards.single().tmdbId)
    }

    @Test fun jsonFallbackDropsSeriesRows() {
        val cards = de.nova.player.source.HdFilmeParser.searchCardsFromJson(
            fixture("hf_search_api.json"), "https://hdfilme.to"
        )
        assertEquals(listOf("https://hdfilme.to/filme1/949-heat-stream"), cards.map { it.url })
        assertEquals(949, cards.single().tmdbId)
    }

    @Test fun detailsReadHeatPage() = runBlocking {
        Net.transport = { page(it) }
        val d = HdFilmeSource().details("https://hd-filme.stream/filme1/949-heat-stream?x=1")
        assertEquals("Heat", d.title)
        assertEquals(moviePage, d.url)
        assertEquals(SourceId.HD_FILME, d.source)
        assertEquals(Kind.MOVIE, d.kind)
        assertEquals("1995", d.year)
        assertEquals("170 Min.", d.extra)
        assertEquals("8,3", d.rating)
        assertEquals(listOf("Action", "Drama", "Krimi"), d.genres)
        assertEquals(listOf("USA"), d.countries)
        assertEquals(listOf("Michael Mann"), d.directors)
        assertTrue(d.actors.contains("Al Pacino"))
        assertTrue(d.actors.size >= 10)
        assertTrue(d.description.orEmpty().startsWith("In Los Angeles"))
        assertEquals("https://image.tmdb.org/t/p/w342/9fMjOLFXGGRcrazhstY8VzpFPm5.jpg", d.poster)
        assertEquals("https://image.tmdb.org/t/p/w1280/huRbbX6oQjlMD35TWpmcCyrxOMY.jpg", d.backdrop)
        assertEquals(949, d.tmdbId)
        assertNull(d.imdbId)
        assertTrue(d.single)
        assertEquals(listOf("Film"), d.seasons.map { it.label })
        assertEquals(listOf(moviePage), d.seasons.map { it.url })
    }

    @Test fun personWorksKeepsOnlyMovies() = runBlocking {
        Net.transport = { page(it) }
        val cards = HdFilmeSource().personWorks("https://hdfilme.to/actors/al-pacino-1158")
        assertTrue(cards.size > 10)
        assertTrue(cards.all { it.url.startsWith("https://hdfilme.to/filme1/") })
        assertTrue(cards.all { it.kind == Kind.MOVIE && it.source == SourceId.HD_FILME })
        assertTrue(cards.any { it.url == moviePage && it.title == "Heat" })
        assertEquals(949, cards.first { it.url == moviePage }.tmdbId)
        assertTrue(cards.none { it.url.contains("/serie/") })
    }

    @Test fun tmdbIdComesFromTitleUrl() {
        assertEquals(949, HdFilmeSource.tmdbId("https://hdfilme.to/filme1/949-heat-stream"))
        assertEquals(398978, HdFilmeSource.tmdbId("https://hd-filme.today/filme1/398978-the-irishman-stream?x=1"))
        assertNull(HdFilmeSource.tmdbId("https://hdfilme.to/filme1/kein-praefix-stream"))
        assertNull(HdFilmeSource.tmdbId("https://hdfilme.to/actors/al-pacino-1158"))
    }

    @Test fun canonicalUrlIgnoresDomainAndQuery() {
        assertEquals(moviePage, HdFilmeSource.canonicalUrl("https://hd-filme.stream/filme1/949-heat-stream?x=1#y"))
        assertEquals(moviePage, HdFilmeSource().titleUrl("https://hd-filme.today/filme1/949-heat-stream/"))
    }

    @Test fun episodesReturnTheSingleMovie() = runBlocking {
        Net.transport = { page(it) }
        val episodes = HdFilmeSource().episodes(moviePage)
        assertEquals(1, episodes.size)
        assertEquals("Heat", episodes.single().title)
        assertEquals(moviePage, episodes.single().url)
        assertTrue(episodes.single().isMovie)
    }
}
```

In `SourceDomainsTest.kt` anpassen:

```kotlin
// dnsTestHostsUseDomainNames
assertEquals(4, hosts.size)

// dnsTestCountsUsableSourcePages ergänzen
url.contains("hdfilme") || url.contains("hd-filme") -> validHome("filme1")
// und
assertEquals(4, result.usable)

// dnsTestRejectsBlockPageThatNamesTheSource: hdfilme/hd-filme im Titel und Text ergänzen

@Test fun hdFilmeDomainSwitchKeepsCanonicalLink() = runBlocking {
    Net.transport = { url ->
        when (url) {
            "https://hdfilme.to/filme1/949-heat-stream" -> throw UnknownHostException("down")
            "https://hd-filme.today/filme1/949-heat-stream" ->
                """<html><body><a href="/filme1/x">HDfilme</a></body></html>"""
            else -> throw IllegalArgumentException("No fixture for $url")
        }
    }
    SourceDomains.doc(SourceId.HD_FILME, "https://hdfilme.to/filme1/949-heat-stream")
    assertEquals("https://hd-filme.today", SourceDomains.base(SourceId.HD_FILME))
    assertEquals(
        "https://hd-filme.today/filme1/949-heat-stream",
        SourceDomains.rewrite(SourceId.HD_FILME, "https://hdfilme.to/filme1/949-heat-stream")
    )
    assertEquals(false, SourceDomains.isSourceUrl(SourceId.HD_FILME, "https://hd-filme.example/filme1/x"))
}
```

- [ ] **Step 2: Tests laufen lassen und Fehlschlag prüfen**

Run: `$GRADLE testDebugUnitTest --tests "de.nova.player.HdFilmeTest" --tests "de.nova.player.SourceDomainsTest" --console=plain --no-daemon`
Expected: FAIL (compile error: `HD_FILME`, `HdFilmeSource`, `HdFilmeParser` fehlen).

- [ ] **Step 3: Implementieren**

- `Models.kt`: `enum class SourceId { ANIWORLD, SERIENSTREAM, FILMO, HD_FILME }`; `Card` und `Details` erhalten `tmdbId: Int? = null` (Default hält alte Caches und Sicherungen lesbar).
- `ContentSource.kt`:
  - `val hdFilme: ContentSource by lazy { HdFilmeSource() }`.
  - `byId`: `SourceId.HD_FILME -> hdFilme`. `of(Kind.MOVIE)` bleibt `filmo`.
- `SourceDomains.kt`:
  - `SourceId.HD_FILME to Site(label = "Film Quelle 2", defaultBase = "https://hdfilme.to", infoUrl = "", known = listOf("https://hdfilme.to", "https://hd-filme.today", "https://hd-filme.stream"), markers = listOf("/filme1/", "/api/suche", "hdfilme"))`.
  - `fetchFromInfo`: wenn `info.infoUrl.isBlank()` sofort `emptyList()` zurückgeben.
  - Neue private Menge `hdFilmeHosts = setOf("hdfilme.to", "hd-filme.today", "hd-filme.stream")`.
  - `familyHost` und `belongs` für `SourceId.HD_FILME`: `h in hdFilmeHosts` (keine Wildcard, damit fremde Klone nicht übernommen werden). `belongs` prüft weiterhin zuerst `known`/`discovered`.
- `Net.kt`: `safeTraceHosts` um `hdfilme.to`, `hd-filme.today`, `hd-filme.stream` ergänzen; `traceLabel` `knownSource` um `host == "hdfilme.to" || host.startsWith("hd-filme.")`.
- `HdFilmeParser.kt` anlegen:
  - `searchCards`: nur `a.cv[href], a.cw[href]` mit `/filme1/`; Titel `.cv-t, .cw-t` oder `title`; Poster `img` über `Cards.poster`; absolute URL mit `base`, danach `HdFilmeSource.canonicalUrl`; `tmdbId = HdFilmeSource.tmdbId(canonicalUrl)`; nach URL deduplizieren, Reihenfolge behalten.
  - `searchCardsFromJson`: `Json { ignoreUnknownKeys = true }`; `righe`; `tipo` muss fehlen oder `"movie"` sein; `url` muss `/filme1/` enthalten; `titolo` nicht leer; `poster` absolut; kanonische URL; `tmdbId = HdFilmeSource.tmdbId(canonicalUrl) ?: id` (nur numerische `id` > 0).
  - `personCards`: gleiche Kartenlesung wie `searchCards`, aber nur `/filme1/` (Serien verwerfen); `tmdbId` wie bei `searchCards`.
  - `details(doc, url)`: Titel `h1.dh1, h1`; alle Metadaten nur aus `.dmeta` lesen (nicht aus Menü-Panels): Jahr `\b(19|20)\d{2}\b`, Laufzeit `(\d{1,3})\s*Min` → `extra = "$n Min."`, Bewertung `★\s*([\d.,]+)`; Genres `.dmeta a[href*=/genre/]`; Länder `.dmeta a[href*=/land/]`; Regie `.dati a[href*=/director/]`; Schauspieler `.dati a[href*=/actors/]`; Beschreibung `.dsyn`; Poster `.scheda .poster img` (absolut über `doc.location()`, leer → `HdFilmeSource.CANONICAL_ORIGIN`); Backdrop `meta[property=og:image]`; IMDb `Cards.imdbId(doc)` oder `"imdb":"tt…"` in `doc.html()`; `tmdbId = HdFilmeSource.tmdbId(url)`. `Details(... source = HD_FILME, kind = MOVIE, single = true, seasons = listOf(Season("Film", url, 1)))`.
  - `url` in `Details` ist die übergebene kanonische URL.
- `HdFilmeSource.kt` anlegen:
  - `companion object { const val CANONICAL_ORIGIN = "https://hdfilme.to"; fun canonicalUrl(url: String): String; fun tmdbId(url: String): Int? }`: `canonicalUrl` bildet Pfad `/filme1/<slug>` (erster Pfadteil nach `/filme1/`, ohne Query/Fragment) auf `CANONICAL_ORIGIN + "/filme1/" + slug` ab; bei Personenpfaden `/actors/` oder `/director/` bleibt der Pfad unter `CANONICAL_ORIGIN`; sonst unverändert. `tmdbId` liest bei Pfad `/filme1/<id>-…` die führende Ziffernfolge vor dem ersten `-` als `Int` (> 0), sonst `null`.
  - `titleUrl(pageUrl)`: `canonicalUrl(pageUrl)`; `base` = `SourceDomains.base(id)`.
  - `popular`, `catalog`, `byGenre`, `genres` liefern leere Listen; `popularRows`/`popularPage` bleiben Interface-Default.
  - `searchCards(query)`: URL `"$base/suche?q=" + URLEncoder.encode(query.trim(), "UTF-8")`; `SourceDomains.html(id, url) { doc -> HdFilmeParser.searchCards(doc, base) }`. Fängt nur Nicht-Abbruch-Fehler und versucht JSON `"$base/api/suche?q=…&g=1"` über `SourceDomains.follow(id, apiUrl)` + `HdFilmeParser.searchCardsFromJson`; scheitert auch JSON, wird der erste Fehler geworfen. `CancellationException` immer weiterwerfen.
  - `searchWithPeople(query)`: leer → `SearchHits()`; sonst `SearchHits(cards = searchCards(query))` (Personen kommen in Task 3 dazu).
  - `personWorks(url)`: `SourceDomains.html(id, url) { doc -> HdFilmeParser.personCards(doc, base) }`.
  - `details(url)`: kanonisch normalisieren; `SourceDomains.html(id, canonical) { doc -> HdFilmeParser.details(doc, canonical) }`.
  - `episodes(seasonUrl)`: `details(seasonUrl)` laden und `listOf(Episode(d.title, d.url, 1, 0, true))` zurückgeben.
  - `hosters(pageUrl)` = `emptyList()`, `resolve(hoster, pageUrl)` wirft `IllegalStateException("Kein Stream gefunden.")`.

- [ ] **Step 4: Tests laufen lassen und Erfolg prüfen**

Run: `$GRADLE testDebugUnitTest --tests "de.nova.player.HdFilmeTest" --tests "de.nova.player.SourceDomainsTest" --console=plain --no-daemon`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/de/nova/player/core/Models.kt \
  app/src/main/java/de/nova/player/core/Net.kt \
  app/src/main/java/de/nova/player/source/ContentSource.kt \
  app/src/main/java/de/nova/player/source/SourceDomains.kt \
  app/src/main/java/de/nova/player/source/HdFilmeParser.kt \
  app/src/main/java/de/nova/player/source/HdFilmeSource.kt \
  app/src/test/java/de/nova/player/HdFilmeTest.kt \
  app/src/test/java/de/nova/player/SourceDomainsTest.kt \
  app/src/test/resources/fixtures/hf_search_heat.html \
  app/src/test/resources/fixtures/hf_movie_heat.html \
  app/src/test/resources/fixtures/hf_actor_al_pacino.html \
  app/src/test/resources/fixtures/hf_search_api.json
git commit -m "Filmquelle: HD-Filme-Seite, Suche und Details lesen"
```

---

### Task 2: Film-Suche zusammenführen

**Files:**
- Modify: `app/src/main/java/de/nova/player/data/SearchLogic.kt`
- Test: `app/src/test/java/de/nova/player/HdFilmeSearchTest.kt`

**Interfaces:**
- Consumes: `Sources.of(Kind.MOVIE)`, `Sources.byId(SourceId.HD_FILME)`, `Card.tmdbId`, `SearchLogic.merge`, `SearchLogic.mergePeople`, `SearchLogic.queries`.
- Produces: unveränderte öffentliche Methoden `all`, `one`, `rank`, `merge`, `mergePeople`, `queries`, `remember`, `cached`, `clearCache`; intern sucht `Kind.MOVIE` je Variante Filmo und HD-Filme parallel und führt die Treffer in dieser Reihenfolge zusammen; `merge` nutzt dabei `Card.tmdbId`.

- [ ] **Step 1: Failing Tests schreiben**

Neue Testklasse `HdFilmeSearchTest.kt`:

```kotlin
package de.nova.player

import de.nova.player.core.Card
import de.nova.player.core.Kind
import de.nova.player.core.Net
import de.nova.player.core.SourceId
import de.nova.player.data.SearchLogic
import de.nova.player.source.SourceDomains
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.UnknownHostException

class HdFilmeSearchTest {
    @Before fun setUp() { SourceDomains.resetForTests(); Net.transport = null; SearchLogic.clearCache() }
    @After fun tearDown() { SourceDomains.resetForTests(); Net.transport = null; SearchLogic.clearCache() }

    private fun fixture(name: String): String =
        checkNotNull(javaClass.classLoader?.getResourceAsStream("fixtures/$name")) { "missing fixture $name" }
            .bufferedReader().use { it.readText() }

    private fun filmoHtml(vararg titles: String): String =
        """<html><body><h1>Filmo Suche</h1>""" +
            titles.joinToString("") { t ->
                """<a href="/movies/${t.lowercase().replace(' ', '-')}"><img alt="$t" src="https://img.test/$t.jpg"></a>"""
            } + "</body></html>"

    private fun hdHtml(vararg rows: Pair<String, String>): String =
        """<html><head><title>HDfilme</title></head><body>""" +
            rows.joinToString("") { (slug, title) ->
                """<a class="cv" href="/filme1/$slug" title="$title">""" +
                    """<div class="cv-art"><img src="https://img.test/$slug.jpg"/></div>""" +
                    """<div class="cv-t">$title</div><div class="cv-m">2024</div></a>"""
            } + "</body></html>"

    private val down: suspend (String) -> String = { throw UnknownHostException("down") }

    @Test fun movieSearchAddsHdFilmeAfterFilmoWithoutDuplicateTitle() = runBlocking {
        Net.transport = { url ->
            when {
                url.startsWith("https://filmo.to/search") -> filmoHtml("Heat")
                url.startsWith("https://hdfilme.to/suche") ->
                    hdHtml("949-heat-stream" to "Heat", "777-hd-nur-film-stream" to "Hd Nur Film")
                else -> down(url)
            }
        }
        val hits = SearchLogic.one(Kind.MOVIE, "Heat")
        assertEquals(
            listOf("https://filmo.to/movies/heat", "https://hdfilme.to/filme1/777-hd-nur-film-stream"),
            hits.cards.map { it.url }
        )
        assertEquals(listOf(SourceId.FILMO, SourceId.HD_FILME), hits.cards.map { it.source })
        assertEquals(listOf(null, 777), hits.cards.map { it.tmdbId })
    }

    @Test fun hdFilmeFailureLeavesFilmoResults() = runBlocking {
        Net.transport = { url ->
            when {
                url.startsWith("https://filmo.to/search") -> filmoHtml("Heat")
                else -> down(url)
            }
        }
        val hits = SearchLogic.one(Kind.MOVIE, "Heat")
        assertEquals(listOf("https://filmo.to/movies/heat"), hits.cards.map { it.url })
        assertEquals(listOf(SourceId.FILMO), hits.cards.map { it.source })
    }

    @Test fun filmoFailureStillShowsHdFilme() = runBlocking {
        Net.transport = { url ->
            when {
                url.startsWith("https://hdfilme.to/suche") ->
                    hdHtml("777-hd-nur-film-stream" to "Hd Nur Film")
                else -> down(url)
            }
        }
        val hits = SearchLogic.one(Kind.MOVIE, "Nur Film")
        assertEquals(listOf("https://hdfilme.to/filme1/777-hd-nur-film-stream"), hits.cards.map { it.url })
        assertEquals(listOf(SourceId.HD_FILME), hits.cards.map { it.source })
        assertEquals(777, hits.cards.single().tmdbId)
    }

    @Test fun movieVariantsDoNotDuplicateHdFilme() = runBlocking {
        Net.transport = { url ->
            when {
                url.startsWith("https://filmo.to/search") -> filmoHtml()
                url.startsWith("https://hdfilme.to/suche") ->
                    hdHtml("777-hd-nur-film-stream" to "Hd Nur Film")
                else -> down(url)
            }
        }
        val hits = SearchLogic.one(Kind.MOVIE, "Dick und Doof")
        assertEquals(listOf("https://hdfilme.to/filme1/777-hd-nur-film-stream"), hits.cards.map { it.url })
        assertTrue(SearchLogic.queries("Dick und Doof").size >= 2)
    }

    @Test fun mergeDropsSameTmdbIdEvenWithDifferentTitle() {
        val first = Card(
            title = "Heat", url = "https://hdfilme.to/filme1/949-heat-stream",
            source = SourceId.HD_FILME, kind = Kind.MOVIE, tmdbId = 949
        )
        val second = Card(
            title = "Heat (1995)", url = "https://hdfilme.to/filme1/949-heat-1995-stream",
            source = SourceId.HD_FILME, kind = Kind.MOVIE, tmdbId = 949
        )
        assertEquals(listOf(first), SearchLogic.merge(listOf(listOf(first), listOf(second))))
    }

    @Test fun mergeKeepsRemakeWithDifferentTmdbId() {
        val original = Card(
            title = "Heat", url = "https://hdfilme.to/filme1/949-heat-stream",
            source = SourceId.HD_FILME, kind = Kind.MOVIE, tmdbId = 949
        )
        val remake = Card(
            title = "Heat", url = "https://hdfilme.to/filme1/9604-red-heat-stream",
            source = SourceId.HD_FILME, kind = Kind.MOVIE, tmdbId = 9604
        )
        assertEquals(listOf(original, remake), SearchLogic.merge(listOf(listOf(original), listOf(remake))))
    }

    @Test fun seriesSearchDoesNotAskHdFilme() = runBlocking {
        Net.transport = { url ->
            when {
                url.startsWith("https://serienstream.to/suche") -> fixture("st_search.html")
                url.contains("hdfilme") || url.contains("hd-filme") ->
                    throw AssertionError("HD-Filme must not be asked for series: $url")
                else -> down(url)
            }
        }
        val hits = SearchLogic.one(Kind.SERIES, "dark")
        assertTrue(hits.cards.isNotEmpty())
        assertTrue(hits.cards.none { it.source == SourceId.HD_FILME })
    }
}
```

- [ ] **Step 2: Tests laufen lassen und Fehlschlag prüfen**

Run: `$GRADLE testDebugUnitTest --tests "de.nova.player.HdFilmeSearchTest" --console=plain --no-daemon`
Expected: FAIL (`movieSearchAddsHdFilmeAfterFilmoWithoutDuplicateTitle` findet den HD-Filme-Titel nicht; Filmo-Ausfall liefert keinen HD-Filme-Titel).

- [ ] **Step 3: Implementieren**

- In `SearchLogic.searchKind` die Varianten weiterhin parallel starten. Für `kind != Kind.MOVIE` den bisherigen Ablauf in `searchSource(kind, source, variant, trace): Result<SearchHits>` auslagern.
- Für `Kind.MOVIE` je Variante `searchMovieVariant(variant, trace)`:
  - Zwei `async`-Aufrufe: `searchSource(Kind.MOVIE, Sources.of(Kind.MOVIE), variant, trace)` und `searchSource(Kind.MOVIE, Sources.byId(SourceId.HD_FILME), variant, trace)`.
  - Beide Ergebnisse abwarten. Sind beide Fehler, `Result.failure` mit dem ersten Fehler. Sonst `Result.success(SearchHits(cards = merge(listOfNotNull(primaryCards, hdCards), trace), people = mergePeople(listOfNotNull(primaryPeople, hdPeople), trace)))`.
  - Scheitert eine Quelle allein, ihren Fehler als Trace-Zeile mit Quelle und Fehlerklasse ausgeben und mit der anderen weiterarbeiten. `CancellationException` wird von `searchSource` weitergereicht und nie in ein `Result` verpackt.
- Die Trace-Zeilen von `searchSource` bleiben im bisherigen Format (`Art=…, Quelle=…, Suchbegriff=…`), damit Diagnose und bestehende Tests lesbar bleiben.
- `SearchLogic.merge` nutzt zusätzlich `Card.tmdbId`; die bisherige URL- und Anime-/Serienregel bleibt davor:
  - `seenTmdb` merkt `kind|tmdbId`. Ist die TMDB-ID der eingehenden Karte schon gesehen, ist sie eine Dublette (`Dublette entfernt (gleiche TMDB-ID): …`).
  - Hat die eingehende Karte eine `tmdbId`, gegen vorhandene Karten mit gleichem `kind|titleKey` prüfen: Gibt es eine ohne `tmdbId` oder mit gleicher `tmdbId` → Dublette. Haben alle vorhandenen eine andere `tmdbId` → beide bleiben (Neuverfilmung).
  - Karte ohne `tmdbId`: gleicher Titel → Dublette wie bisher.
- Äußere Zusammenführung in `searchKind` und `all` bleibt für Serien/Anime unverändert; bei Filmen entfernt sie Dubletten über Varianten. In Task 2 liefert HD-Filme noch keine Personen; `mergePeople` bleibt unverändert. Task 3 erweitert `mergePeople` für Filme um den gemeinsamen Chip aus Filmo- und HD-Filme-Personen.

- [ ] **Step 4: Tests laufen lassen und Erfolg prüfen**

Run: `$GRADLE testDebugUnitTest --tests "de.nova.player.HdFilmeSearchTest" --tests "de.nova.player.SearchLogicTest" --console=plain --no-daemon`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/de/nova/player/data/SearchLogic.kt \
  app/src/test/java/de/nova/player/HdFilmeSearchTest.kt
git commit -m "Filmsuche: HD-Filme als zweite Quelle zusammenführen"
```

---

### Task 3: Gemeinsame Personen-Chips und Personenwerke aus Filmo und HD-Filme

**Files:**
- Modify: `app/src/main/java/de/nova/player/core/Models.kt`
- Modify: `app/src/main/java/de/nova/player/metadata/TmdbClient.kt`
- Modify: `app/src/main/java/de/nova/player/data/SearchLogic.kt`
- Create: `app/src/main/java/de/nova/player/source/HdFilmePeople.kt`
- Modify: `app/src/main/java/de/nova/player/source/HdFilmeSource.kt`
- Create: `app/src/main/java/de/nova/player/data/PersonWorks.kt`
- Modify: `app/src/main/java/de/nova/player/ui/App.kt`
- Modify: `app/src/main/java/de/nova/player/ui/PersonScreen.kt`
- Test: `app/src/test/java/de/nova/player/HdFilmePeopleTest.kt`

**Interfaces:**
- Consumes: `TmdbClient.get` (privat), `TmdbClient.clearCache`, `Net.apiTransport`, `TitleText.words`, `HdFilmeSource.CANONICAL_ORIGIN`, `Sources.byId`, `SearchLogic.merge`, `Diagnose.log`.
- Produces:
  - `data class PersonLink(val source: SourceId, val url: String)` in `de.nova.player.core`.
  - `PersonHit` zusätzlich `val tmdbId: Int? = null, val extraLinks: List<PersonLink> = emptyList()`. Der Hauptlink bleibt `source` + `url`; `extraLinks` trägt die Links weiterer Quellen.
  - `data class TmdbPerson(val id: Int, val name: String, val department: String?)` im Paket `de.nova.player.metadata`.
  - `TmdbClient.searchPeople(query: String): List<TmdbPerson>`.
  - `internal data class DirectoryPerson(val id: Int, val name: String, val department: String?)` im Paket `de.nova.player.source`.
  - `internal object HdFilmePeople`:
    - `@Volatile var lookup: (suspend (String) -> List<DirectoryPerson>)?`
    - `@Volatile var onTrace: ((String) -> Unit)?`
    - `suspend fun search(query: String): List<PersonHit>`
    - `fun clear()`
    - `internal fun slug(name: String): String`, `internal fun roleOf(department: String?): String?`, `internal fun personUrl(person: DirectoryPerson): String`, `internal fun matchesName(name: String, query: String): Boolean`
  - `SearchLogic.mergePeople`: für `Kind.MOVIE` ein Chip je Person. Filmo- und HD-Filme-Personen mit gleichem normalisiertem Namen, passender Rolle und passender TMDB-ID werden zusammengeführt; der Chip behält Position und Hauptlink der ersten Person, bekommt Rolle, TMDB-ID und Zusatzlink der zweiten. Serien/Anime bleiben unverändert.
  - `internal object PersonWorks` in `de.nova.player.data`:
    - `suspend fun load(person: PersonHit, trace: (String) -> Unit = {}): List<Card>` (nutzt `SearchLogic.merge`, also `Card.tmdbId` der HD-Filme-Werke)
    - `fun encodeExtra(links: List<PersonLink>): String`, `fun decodeExtra(raw: String): List<PersonLink>`
  - `HdFilmeSource.searchWithPeople`: Karten und Personen parallel; Personenfehler bricht Karten nicht ab; Kartensuche-Fehler bricht Personen nicht ab.
  - `PersonScreen` zusätzlich `extraLinksRaw: String = ""`; `App.personRoute` hängt die Zusatzlinks als `more` an.

- [ ] **Step 1: Failing Tests schreiben**

Neue Testklasse `HdFilmePeopleTest.kt`:

```kotlin
package de.nova.player

import de.nova.player.core.Kind
import de.nova.player.core.Net
import de.nova.player.core.PersonHit
import de.nova.player.core.PersonLink
import de.nova.player.core.SourceId
import de.nova.player.data.PersonWorks
import de.nova.player.data.SearchLogic
import de.nova.player.metadata.TmdbClient
import de.nova.player.source.DirectoryPerson
import de.nova.player.source.HdFilmePeople
import de.nova.player.source.HdFilmeSource
import de.nova.player.source.SourceDomains
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.net.UnknownHostException

class HdFilmePeopleTest {
    @Before fun setUp() {
        SourceDomains.resetForTests(); Net.transport = null; Net.apiTransport = null
        HdFilmePeople.clear(); TmdbClient.clearCache(); SearchLogic.clearCache()
    }
    @After fun tearDown() {
        SourceDomains.resetForTests(); Net.transport = null; Net.apiTransport = null
        HdFilmePeople.clear(); TmdbClient.clearCache(); SearchLogic.clearCache()
    }

    private fun fixture(name: String): String =
        checkNotNull(javaClass.classLoader?.getResourceAsStream("fixtures/$name")) { "missing fixture $name" }
            .bufferedReader().use { it.readText() }

    private val noHits = """<html><head><title>HDfilme</title></head><body><p>Keine Treffer</p></body></html>"""

    private fun alPacinoSearch(url: String): String = when {
        url.startsWith("https://filmo.to/search") ->
            """<html><body><h1>Filmo Suche</h1><a class="search-link-results__link" href="/people/al-pacino">Al Pacino</a></body></html>"""
        url.startsWith("https://hdfilme.to/suche") -> noHits
        else -> throw IllegalArgumentException("No fixture for $url")
    }

    @Test fun tmdbSearchPeopleReadsNameAndDepartment() = runBlocking {
        Net.apiTransport = { url, _, _ ->
            assertTrue(url.contains("https://api.themoviedb.org/3/search/person"))
            assertTrue(url.contains("query=Al+Pacino") || url.contains("query=Al%20Pacino"))
            """{"results":[
              {"id":1158,"name":"Al Pacino","known_for_department":"Acting"},
              {"id":638,"name":"Michael Mann","known_for_department":"Directing"},
              {"id":9,"name":"Nur Produktion","known_for_department":"Production"}
            ]}"""
        }
        val people = TmdbClient("token").searchPeople("Al Pacino")
        assertEquals(3, people.size)
        assertEquals(1158, people[0].id)
        assertEquals("Al Pacino", people[0].name)
        assertEquals("Acting", people[0].department)
    }

    @Test fun searchMapsOnlyMatchingActorsAndDirectors() = runBlocking {
        HdFilmePeople.lookup = {
            listOf(
                DirectoryPerson(1158, "Al Pacino", "Acting"),
                DirectoryPerson(9, "Ally Produktion", "Production"),
                DirectoryPerson(10, "Unpassend", "Acting")
            )
        }
        val hits = HdFilmePeople.search("Al Pacino")
        assertEquals(
            listOf("https://hdfilme.to/actors/al-pacino-1158"),
            hits.map { it.url }
        )
        assertEquals("Schauspieler", hits.single().role)
        assertEquals(SourceId.HD_FILME, hits.single().source)
        assertEquals(Kind.MOVIE, hits.single().kind)

        HdFilmePeople.lookup = { listOf(DirectoryPerson(638, "Michael Mann", "Directing")) }
        val director = HdFilmePeople.search("Michael Mann").single()
        assertEquals("https://hdfilme.to/director/michael-mann-638", director.url)
        assertEquals("Regisseur", director.role)
    }

    @Test fun slugUsesGermanTransliteration() {
        assertEquals("al-pacino", HdFilmePeople.slug("Al Pacino"))
        assertEquals("juergen-vogel", HdFilmePeople.slug("Jürgen Vogel"))
        assertEquals(
            "https://hdfilme.to/actors/juergen-vogel-123",
            HdFilmePeople.personUrl(DirectoryPerson(123, "Jürgen Vogel", "Acting"))
        )
        assertNull(HdFilmePeople.roleOf("Production"))
    }

    @Test fun searchStillHasCardsWhenPeopleLookupFails() = runBlocking {
        Net.transport = { url ->
            when {
                url.startsWith("https://hdfilme.to/suche") -> fixture("hf_search_heat.html")
                else -> throw IllegalArgumentException("No fixture for $url")
            }
        }
        HdFilmePeople.lookup = { throw IOException("offline") }
        val hits = HdFilmeSource().searchWithPeople("Heat")
        assertTrue(hits.cards.isNotEmpty())
        assertTrue(hits.people.isEmpty())
    }

    @Test fun personStillFoundWhenTitleSearchFails() = runBlocking {
        Net.transport = { url ->
            if (url.contains("hdfilme") || url.contains("hd-filme")) {
                throw java.net.UnknownHostException("down")
            } else throw IllegalArgumentException("No fixture for $url")
        }
        HdFilmePeople.lookup = { listOf(DirectoryPerson(1158, "Al Pacino", "Acting")) }
        val hits = HdFilmeSource().searchWithPeople("Al Pacino")
        assertTrue(hits.cards.isEmpty())
        assertEquals(
            listOf("https://hdfilme.to/actors/al-pacino-1158"),
            hits.people.map { it.url }
        )
    }

    @Test fun peopleCancellationIsRethrown() = runBlocking {
        HdFilmePeople.lookup = { throw CancellationException("stop") }
        val error = runCatching { HdFilmePeople.search("Al Pacino") }.exceptionOrNull()
        assertTrue(error is CancellationException)
    }

    @Test fun movieSearchMergesPersonChipsAcrossSources() = runBlocking {
        Net.transport = { url -> alPacinoSearch(url) }
        HdFilmePeople.lookup = { listOf(DirectoryPerson(1158, "Al Pacino", "Acting")) }
        val hits = SearchLogic.one(Kind.MOVIE, "Al Pacino")
        assertEquals(1, hits.people.size)
        val person = hits.people.single()
        assertEquals("Al Pacino", person.name)
        assertEquals(SourceId.FILMO, person.source)
        assertEquals("https://filmo.to/people/al-pacino", person.url)
        assertEquals("Schauspieler", person.role)
        assertEquals(1158, person.tmdbId)
        assertEquals(
            listOf(PersonLink(SourceId.HD_FILME, "https://hdfilme.to/actors/al-pacino-1158")),
            person.extraLinks
        )
        assertTrue(hits.cards.isEmpty())
    }

    @Test fun personChipStaysFilmoOnlyWithoutTmdb() = runBlocking {
        Net.transport = { url -> alPacinoSearch(url) }
        HdFilmePeople.lookup = { throw IOException("offline") }
        val hits = SearchLogic.one(Kind.MOVIE, "Al Pacino")
        val person = hits.people.single()
        assertEquals(SourceId.FILMO, person.source)
        assertEquals("https://filmo.to/people/al-pacino", person.url)
        assertNull(person.role)
        assertNull(person.tmdbId)
        assertTrue(person.extraLinks.isEmpty())
    }

    @Test fun personChipStaysHdFilmeOnlyWhenFilmoFails() = runBlocking {
        Net.transport = { url ->
            when {
                url.startsWith("https://hdfilme.to/suche") -> noHits
                else -> throw UnknownHostException("down")
            }
        }
        HdFilmePeople.lookup = { listOf(DirectoryPerson(1158, "Al Pacino", "Acting")) }
        val hits = SearchLogic.one(Kind.MOVIE, "Al Pacino")
        val person = hits.people.single()
        assertEquals(SourceId.HD_FILME, person.source)
        assertEquals("https://hdfilme.to/actors/al-pacino-1158", person.url)
        assertEquals("Schauspieler", person.role)
        assertEquals(1158, person.tmdbId)
        assertTrue(person.extraLinks.isEmpty())
    }

    private val alPacino = PersonHit(
        name = "Al Pacino",
        url = "https://filmo.to/people/al-pacino",
        role = "Schauspieler",
        source = SourceId.FILMO,
        kind = Kind.MOVIE,
        tmdbId = 1158,
        extraLinks = listOf(PersonLink(SourceId.HD_FILME, "https://hdfilme.to/actors/al-pacino-1158"))
    )

    private fun worksPage(url: String): String = when (url) {
        "https://filmo.to/people/al-pacino" -> """<html><body>
            <a href="/movies/heat"><img alt="Heat"></a>
            <a href="/movies/oceans-thirteen"><img alt="Ocean's Thirteen"></a>
            </body></html>"""
        "https://hdfilme.to/actors/al-pacino-1158" -> """<html><head><title>HDfilme</title></head><body>
            <a class="cv" href="/filme1/949-heat-stream" title="Heat"><div class="cv-art"><img src="https://img.test/heat.jpg"/></div><div class="cv-t">Heat</div></a>
            <a class="cv" href="/filme1/398978-the-irishman-stream" title="The Irishman"><div class="cv-art"><img src="https://img.test/irishman.jpg"/></div><div class="cv-t">The Irishman</div></a>
            </body></html>"""
        else -> throw IllegalArgumentException("No fixture for $url")
    }

    @Test fun personWorksCombinesBothSourcesFilmoFirst() = runBlocking {
        Net.transport = { url -> worksPage(url) }
        val cards = PersonWorks.load(alPacino)
        assertEquals(listOf("Heat", "Ocean's Thirteen", "The Irishman"), cards.map { it.title })
        assertEquals(
            listOf(SourceId.FILMO, SourceId.FILMO, SourceId.HD_FILME),
            cards.map { it.source }
        )
        assertEquals(listOf(null, null, 398978), cards.map { it.tmdbId })
    }

    @Test fun personWorksKeepsOtherSourceWhenOneFails() = runBlocking {
        Net.transport = { url ->
            if (url.startsWith("https://filmo.to/")) throw UnknownHostException("down")
            worksPage(url)
        }
        val cards = PersonWorks.load(alPacino)
        assertEquals(
            listOf(
                "https://hdfilme.to/filme1/949-heat-stream",
                "https://hdfilme.to/filme1/398978-the-irishman-stream"
            ),
            cards.map { it.url }
        )
    }

    @Test fun personWorksFailsWhenBothSourcesFail() = runBlocking {
        Net.transport = { throw UnknownHostException("down") }
        val error = runCatching { PersonWorks.load(alPacino) }.exceptionOrNull()
        assertTrue(error is UnknownHostException)
    }

    @Test fun personWorksCancellationIsRethrown() = runBlocking {
        Net.transport = { throw CancellationException("stop") }
        val error = runCatching { PersonWorks.load(alPacino) }.exceptionOrNull()
        assertTrue(error is CancellationException)
    }

    @Test fun extraLinksRoundTrip() {
        val links = alPacino.extraLinks
        assertEquals(links, PersonWorks.decodeExtra(PersonWorks.encodeExtra(links)))
        assertTrue(PersonWorks.decodeExtra("").isEmpty())
    }
}
```

- [ ] **Step 2: Tests laufen lassen und Fehlschlag prüfen**

Run: `$GRADLE testDebugUnitTest --tests "de.nova.player.HdFilmePeopleTest" --console=plain --no-daemon`
Expected: FAIL (compile error: `searchPeople`, `HdFilmePeople`, `DirectoryPerson`, `PersonLink`, `PersonWorks` fehlen).

- [ ] **Step 3: Implementieren**

- `Models.kt`: `data class PersonLink(val source: SourceId, val url: String)` ergänzen; `PersonHit` um `tmdbId: Int? = null` und `extraLinks: List<PersonLink> = emptyList()` erweitern. Alle bestehenden Aufrufer mit fünf Argumenten bleiben gültig.
- `SearchLogic.mergePeople`:
  - Für `kind != Kind.MOVIE` bleibt alles wie bisher (Schlüssel `kind|source|url|role`).
  - Für `Kind.MOVIE` die Ausgabeliste durchgehen und nur mit vorhandenen Film-Chips (`kind == Kind.MOVIE`) vergleichen. Zwei Film-Personen passen zusammen, wenn `TitleText.words(name).joinToString(" ")` gleich ist, die Rollen passen (eine ist leer oder beide sind gleich, Groß-/Kleinschreibung egal) und die TMDB-IDs passen (eine ist `null` oder beide sind gleich).
  - Passt eine neue Person zu einer vorhandenen: vorhandenen Chip an seiner Position behalten; Rolle auffüllen, wenn leer; `tmdbId` auffüllen, wenn leer; Hauptlink der neuen Person (falls abweichend) und ihre `extraLinks` als `PersonLink` anhängen, ohne doppelte `source|url`. Trace `"Person zusammengeführt: …"` schreiben.
  - Kein Treffer: Chip anhängen. Gleichnamige Personen mit verschiedenen TMDB-IDs bleiben getrennt; dieselbe Person in zwei Rollen bleibt zweimal sichtbar.
- `TmdbClient.kt`:
  - `data class TmdbPerson(val id: Int, val name: String, val department: String?)`.
  - `suspend fun searchPeople(query: String): List<TmdbPerson>`: `URLEncoder.encode(query.trim(), "UTF-8")`; `get("/search/person?query=$encoded&language=de-DE&include_adult=false")`; `results` lesen; pro Objekt `id` (`intOrNull`), `name` (`contentOrNull`, getrimmt, nicht leer), `known_for_department` als `department`; ungültige Zeilen überspringen. `get` nutzt vorhandenen `TmdbResponseCache` und wirft bei Fehlern wie bisher; keine neue Abhängigkeit.
- `HdFilmePeople.kt` anlegen:
  - `DirectoryPerson` wie unter Interfaces.
  - `roleOf`: `"Acting"` → `"Schauspieler"`, `"Directing"` → `"Regisseur"`, sonst `null`.
  - `slug(name)`: `TitleText.words(name).joinToString("-")` (klein, Umlaute als `ae/oe/ue`, Akzente entfernt).
  - `personUrl`: Pfad `director` bei `"Directing"`, sonst `actors`; `"${HdFilmeSource.CANONICAL_ORIGIN}/$path/${slug(name)}-${person.id}"`.
  - `matchesName`: alle Wörter aus `TitleText.words(query)` kommen als Wörter in `TitleText.words(name)` vor; leere Anfrage → `false`.
  - `search(query)`: `lookup ?: return emptyList()`; Aufruf in `try/catch` (Abbruch weiterwerfen, sonst `onTrace` und `emptyList()`); filtern nach `roleOf != null` und `matchesName`; `distinctBy { "${it.department}|${it.id}" }`; `take(6)`; `PersonHit(name.trim(), personUrl(it), roleOf(it.department), SourceId.HD_FILME, Kind.MOVIE, tmdbId = it.id)`.
  - `clear()`: `lookup = null`, `onTrace = null`.
- `HdFilmeSource.searchWithPeople(query)`:
  - Leer → `SearchHits()`.
  - `coroutineScope`: `async` für `searchCards(query)` mit `Result`-Fang (Abbruch weiterwerfen) und `async` für `HdFilmePeople.search(query)`.
  - Beide abwarten. Sind Karten Fehler und Personen leer, den Kartenfehler werfen. Sonst `SearchHits(cards = Karten oder emptyList(), people = Personen)`.
- `PersonWorks.kt` anlegen (Paket `de.nova.player.data`):
  - `links(person)`: Hauptlink `PersonLink(person.source, person.url)` (wenn URL nicht leer) plus `person.extraLinks` (nicht leere URLs), nach `source|url` dedupliziert, Reihenfolge behalten.
  - `load(person, trace)`: `coroutineScope`; je Link ein `async`, der `Sources.byId(link.source).personWorks(link.url)` lädt, `CancellationException` weiterwirft, andere Fehler mit `trace("Person-Werke: Quelle=…, URL=…, Fehler=…")` notiert und `Result.failure` liefert. Alle abwarten. Sind alle Links gescheitert, den ersten Fehler werfen. Sonst die erfolgreichen Listen in Link-Reihenfolge mit `SearchLogic.merge(lists, trace)` zusammenführen (Filmo zuerst, HD-Filme ergänzt; gleiche TMDB-ID oder gleicher Titel nur einmal).
  - `encodeExtra(links)`: je Link `"${link.source.name}|${link.url}"`, verbunden mit `\n`; leere URLs überspringen. `decodeExtra(raw)`: Zeilen trennen, am ersten `|` teilen, `SourceId` über `name` suchen, nur `http://`/`https://`-URLs behalten, nach `source|url` deduplizieren; ungültige Zeilen still überspringen.
- `ui/App.kt`: `personRoute(person)` hängt `&more=${Uri.encode(PersonWorks.encodeExtra(person.extraLinks))}` an. Das Personen-Ziel wird `"person?url={url}&name={name}&role={role}&kind={kind}&source={source}&more={more}"`; `PersonScreen` bekommt `extraLinksRaw = args?.getString("more").orEmpty()`.
- `ui/PersonScreen.kt`: Parameter `extraLinksRaw: String = ""` ergänzen. In `LaunchedEffect(url, extraLinksRaw, attempt)` aus den Argumenten einen `PersonHit` bauen (`PersonHit(name, url, role, source, kind, extraLinks = PersonWorks.decodeExtra(extraLinksRaw))`) und `PersonWorks.load(person) { Diagnose.log("Person", it) }` aufrufen. Bei Fehler weiter `Diagnose.record("Person", …)` mit Name, Art, Quelle und allen URLs sowie `Load.Fail(Errors.message(t))`; Abbruch weiterwerfen. Anzeige, „Keine Titel gefunden.“, „Nochmal versuchen“ und `onOpen` bleiben sonst unverändert.

- [ ] **Step 4: Tests laufen lassen und Erfolg prüfen**

Run: `$GRADLE testDebugUnitTest --tests "de.nova.player.HdFilmePeopleTest" --tests "de.nova.player.HdFilmeSearchTest" --tests "de.nova.player.SearchLogicTest" --console=plain --no-daemon`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/de/nova/player/core/Models.kt \
  app/src/main/java/de/nova/player/metadata/TmdbClient.kt \
  app/src/main/java/de/nova/player/data/SearchLogic.kt \
  app/src/main/java/de/nova/player/data/PersonWorks.kt \
  app/src/main/java/de/nova/player/source/HdFilmePeople.kt \
  app/src/main/java/de/nova/player/source/HdFilmeSource.kt \
  app/src/main/java/de/nova/player/ui/App.kt \
  app/src/main/java/de/nova/player/ui/PersonScreen.kt \
  app/src/test/java/de/nova/player/HdFilmePeopleTest.kt
git commit -m "Personensuche: gemeinsame Personen-Chips und Werke zusammenführen"
```

---

### Task 4: Wiedergabe über Play-Link, devideosrc und Extractors

**Files:**
- Modify: `app/src/main/java/de/nova/player/source/HdFilmeParser.kt`
- Create: `app/src/main/java/de/nova/player/source/HdFilmePlayback.kt`
- Modify: `app/src/main/java/de/nova/player/source/HdFilmeSource.kt`
- Create fixture: `hf_play_vpn.html` (Kopie von `scratch/hdfilme/dl_heat.html`)
- Test: `app/src/test/java/de/nova/player/HdFilmePlaybackTest.kt`

**Interfaces:**
- Consumes: `SourceDomains.html`, `SourceDomains.rewrite`, `Net.follow`, `Net.apiPostJson`, `Net.jsonTransport` (Test), `Extractors.resolve`, `Net.absolute`.
- Produces:
  - `HdFilmeParser` zusätzlich:
    - `data class PlayLinks(val playUrl: String?, val embedUrl: String?)`
    - `fun playLinks(doc: Document, base: String): PlayLinks`
    - `fun blockedPage(html: String): Boolean`
    - `fun resolvePayload(embedUrl: String, embedHtml: String): String?`
    - `fun resolveSources(raw: String): List<Hoster>`
    - `fun isDirectMedia(url: String): Boolean`
  - `internal object HdFilmePlayback`:
    - `const val DEVIDEOSRC = "https://devideosrc.co"`
    - `suspend fun hosters(pageUrl: String): List<Hoster>`
    - `suspend fun resolve(hoster: Hoster, pageUrl: String): Stream`
  - `HdFilmeSource.hosters` → `HdFilmePlayback.hosters(pageUrl)`; `HdFilmeSource.resolve` → `HdFilmePlayback.resolve(hoster, pageUrl)`.

- [ ] **Step 1: Failing Tests schreiben**

```bash
cp scratch/hdfilme/dl_heat.html app/src/test/resources/fixtures/hf_play_vpn.html
```

Neue Testklasse `HdFilmePlaybackTest.kt`:

```kotlin
package de.nova.player

import de.nova.player.core.Hoster
import de.nova.player.core.Net
import de.nova.player.core.SourceId
import de.nova.player.source.HdFilmeSource
import de.nova.player.source.SourceDomains
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class HdFilmePlaybackTest {
    @Before fun setUp() {
        SourceDomains.resetForTests(); Net.transport = null; Net.followTransport = null
        Net.jsonTransport = null; Net.apiTransport = null
    }
    @After fun tearDown() {
        SourceDomains.resetForTests(); Net.transport = null; Net.followTransport = null
        Net.jsonTransport = null; Net.apiTransport = null
    }

    private fun fixture(name: String): String =
        checkNotNull(javaClass.classLoader?.getResourceAsStream("fixtures/$name")) { "missing fixture $name" }
            .bufferedReader().use { it.readText() }

    private val page = "https://hdfilme.to/filme1/949-heat-stream"
    private val embed = "https://devideosrc.co/custom/movie/tt0113277"

    private fun mainPage() = """<html><body>HDfilme<main data-resolve-token="tok123" data-id="56744623" data-type="movie" data-mode="hd"></main></body></html>"""

    @Test fun hostersFollowsPlayLinkWhenNoEmbedOnPage() = runBlocking {
        Net.transport = { url ->
            when (url) {
                page -> fixture("hf_movie_heat.html")
                "https://hdfilme.to/filme1/dl/56744623" ->
                    """<html><body><iframe src="$embed"></iframe></body></html>"""
                embed -> mainPage()
                else -> throw IllegalArgumentException("No fixture for $url")
            }
        }
        Net.jsonTransport = { url, headers, json ->
            assertEquals("https://devideosrc.co/api/resolve", url)
            assertEquals("https://devideosrc.co", headers["Origin"])
            val body = Json.parseToJsonElement(json).jsonObject
            assertEquals("tok123", body["token"]?.jsonPrimitive?.content)
            assertEquals("56744623", body["id"]?.jsonPrimitive?.content)
            assertEquals("movie", body["type"]?.jsonPrimitive?.content)
            assertEquals("hd", body["mode"]?.jsonPrimitive?.content)
            assertNull(body["season"])
            """{"ok":true,"sources":[
              {"url":"https://voe.sx/e/abc"},
              {"url":"https://voe.sx/e/abc"},
              {"url":"https://filemoon.sx/e/xyz"},
              {"url":"javascript:alert(1)"}
            ]}"""
        }
        val hosters = HdFilmeSource().hosters(page)
        assertEquals(listOf("VOE", "Filemoon"), hosters.map { it.name })
        assertEquals(listOf("https://voe.sx/e/abc", "https://filemoon.sx/e/xyz"), hosters.map { it.url })
        assertTrue(hosters.all { it.trackLabel == "Deutsch" })
    }

    @Test fun hostersMapKnownHostsToSettingsNames() = runBlocking {
        Net.transport = { url ->
            when (url) {
                page -> fixture("hf_movie_heat.html")
                "https://hdfilme.to/filme1/dl/56744623" ->
                    """<html><body><iframe src="$embed"></iframe></body></html>"""
                embed -> mainPage()
                else -> throw IllegalArgumentException("No fixture for $url")
            }
        }
        Net.jsonTransport = { _, _, _ ->
            """{"ok":true,"sources":[
              {"url":"https://voe.sx/e/one"},
              {"url":"https://doodstream.com/e/two"},
              {"url":"https://filemoon.sx/e/three"},
              {"url":"https://vidmoly.to/e/four"},
              {"url":"https://stream.test/e/five"},
              {"url":"https://other.test/e/six"}
            ]}"""
        }
        val hosters = HdFilmeSource().hosters(page)
        assertEquals(
            listOf("VOE", "Doodstream", "Filemoon", "Vidmoly", "Server 1 (stream.test)", "Server 2 (other.test)"),
            hosters.map { it.name }
        )
        assertEquals(
            listOf(
                "https://voe.sx/e/one",
                "https://doodstream.com/e/two",
                "https://filemoon.sx/e/three",
                "https://vidmoly.to/e/four",
                "https://stream.test/e/five",
                "https://other.test/e/six"
            ),
            hosters.map { it.url }
        )
    }

    @Test fun hostersRejectsVpnPageWithNeutralResult() = runBlocking {
        Net.transport = { url ->
            when (url) {
                page -> fixture("hf_movie_heat.html")
                "https://hdfilme.to/filme1/dl/56744623" -> fixture("hf_play_vpn.html")
                else -> throw IllegalArgumentException("No fixture for $url")
            }
        }
        val hosters = HdFilmeSource().hosters(page)
        assertTrue(hosters.isEmpty())
    }

    @Test fun hostersUsesEmbedFromPageWhenPresent() = runBlocking {
        Net.transport = { url ->
            when (url) {
                page -> """<html><body>HDfilme<script>{"src":"https:\/\/devideosrc.co\/custom\/movie\/tt0113277"}</script></body></html>"""
                embed -> mainPage()
                "https://hdfilme.to/filme1/dl/56744623" ->
                    throw AssertionError("play link must not be opened when page has embed")
                else -> throw IllegalArgumentException("No fixture for $url")
            }
        }
        Net.jsonTransport = { _, _, _ ->
            """{"ok":true,"sources":[{"url":"https://stream.test/e/one"}]}"""
        }
        val hosters = HdFilmeSource().hosters(page)
        assertEquals(listOf("Server 1 (stream.test)"), hosters.map { it.name })
    }

    @Test fun resolveDirectHlsIsReturnedWithoutExtractor() = runBlocking {
        Net.transport = { url -> throw AssertionError("direct stream must not fetch: $url") }
        val hoster = Hoster("Server 1 (cdn.test)", "Deutsch", "https://cdn.test/master.m3u8?x=1")
        val stream = HdFilmeSource().resolve(hoster, page)
        assertEquals("https://cdn.test/master.m3u8?x=1", stream.url)
        assertEquals(page, stream.referer)
    }

    @Test fun resolveEmbedUsesExtractors() = runBlocking {
        val url = "https://stream.test/e/abc"
        Net.transport = { requested ->
            assertEquals(url, requested)
            """<html><body><script>var file = "https://cdn.test/hls/master.m3u8";</script></body></html>"""
        }
        val hoster = Hoster("Server 1 (stream.test)", "Deutsch", url)
        val stream = HdFilmeSource().resolve(hoster, page)
        assertEquals("https://cdn.test/hls/master.m3u8", stream.url)
        assertEquals(url, stream.referer)
    }

    @Test fun hostersCancellationIsRethrown() = runBlocking {
        Net.transport = { throw CancellationException("stop") }
        val error = runCatching { HdFilmeSource().hosters(page) }.exceptionOrNull()
        assertTrue(error is CancellationException)
    }
}
```

- [ ] **Step 2: Tests laufen lassen und Fehlschlag prüfen**

Run: `$GRADLE testDebugUnitTest --tests "de.nova.player.HdFilmePlaybackTest" --console=plain --no-daemon`
Expected: FAIL (`hostersFollowsPlayLinkWhenNoEmbedOnPage` bekommt eine leere Liste).

- [ ] **Step 3: Implementieren**

- `HdFilmeParser` ergänzen:
  - `PlayLinks(playUrl: String?, embedUrl: String?)`.
  - `playLinks(doc, base)`:
    - `val html = doc.html().replace("\\/", "/")`.
    - `embedUrl`: erst `https?://devideosrc\.co/custom/movie/tt\d+` in `html`, sonst `"imdb"\s*:\s*"(tt\d+)"` → `"https://devideosrc.co/custom/movie/$imdb"`.
    - `playUrl`: erster `a[href*=/filme1/dl/]`, absolut über `Net.absolute(base, href)`.
  - `blockedPage(html)`: kleingeschrieben enthält `"kein vpn"` oder `"vpn zugang"`.
  - `resolvePayload(embedUrl, embedHtml)`: `Jsoup.parse(embedHtml, embedUrl)`; `main = doc.selectFirst("main[data-resolve-token][data-id]")`; fehlt `token` oder `id` → `null`. JSON mit `token`, `id` und allen nicht leeren Attributen `type`, `id`, `season`, `episode`, `mode` (aus `data-…`) bauen; leere Felder weglassen.
  - `resolveSources(raw)`: JSON-Objekt; nur bei `ok == true`; `sources`-Array; jede URL muss mit `http://` oder `https://` beginnen; Host über `toHttpUrlOrNull()?.host?.lowercase() ?: ""`; Duplikate nach URL entfernen; Name über `hosterName(host)`; `trackLabel = "Deutsch"`.
  - `hosterName(host)`: `host.startsWith("voe.")` → `"VOE"`, `host.startsWith("doodstream.")` → `"Doodstream"`, `host.startsWith("filemoon.")` → `"Filemoon"`, `host.startsWith("vidmoly.")` → `"Vidmoly"`; sonst fortlaufend `"Server N ($host)"`, wobei N nur die unbenannten Server zählt (`"Server 1 (stream.test)"`, danach `"Server 2 (other.test)"`). Die Namen entsprechen `SettingsChoices.hosters`, damit `PlaybackChoice` den bevorzugten Hoster auch bei HD-Filme nach vorn sortiert.
  - `isDirectMedia(url)`: Pfad vor `?`/`#` endet auf `.m3u8` oder `.mp4`.
- `HdFilmePlayback.kt` anlegen:
  - `hosters(pageUrl)` komplett in `try/catch`: `CancellationException` weiterwerfen, jeder andere Fehler → `emptyList()`. Ablauf:
    1. `SourceDomains.html(SourceId.HD_FILME, pageUrl) { doc -> HdFilmeParser.playLinks(doc, SourceDomains.base(SourceId.HD_FILME)) }`.
    2. Falls `embedUrl` vorhanden: diesen nutzen. Sonst falls `playUrl` vorhanden: `Net.follow(SourceDomains.rewrite(SourceId.HD_FILME, playUrl), pageUrl)`; bei `blockedPage(body)` → `emptyList()`; `iframe[src]` absolut über `finalUrl` → `embedUrl`; sonst falls `finalUrl` mit `devideosrc.co` und `resolvePayload` nicht null → `finalUrl`; sonst `emptyList()`.
    3. Ohne `embedUrl` → `emptyList()`.
    4. `val (finalEmbed, embedHtml) = Net.follow(embedUrl, pageUrl)`; `resolvePayload` mit finaler URL bauen; bei `null` → `emptyList()`.
    5. `Net.apiPostJson("$DEVIDEOSRC/api/resolve", payload, mapOf("Referer" to finalEmbed, "Origin" to DEVIDEOSRC))`; `HdFilmeParser.resolveSources(raw)`.
  - `resolve(hoster, pageUrl)`: bei `isDirectMedia(hoster.url)` → `Stream(hoster.url, pageUrl)`; sonst `Extractors.resolve(hoster.name, hoster.url, pageUrl)`.
- `HdFilmeSource`: `hosters`/`resolve` an `HdFilmePlayback` delegieren; Stub aus Task 1 entfernen.

- [ ] **Step 4: Tests laufen lassen und Erfolg prüfen**

Run: `$GRADLE testDebugUnitTest --tests "de.nova.player.HdFilmePlaybackTest" --console=plain --no-daemon`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/de/nova/player/source/HdFilmeParser.kt \
  app/src/main/java/de/nova/player/source/HdFilmePlayback.kt \
  app/src/main/java/de/nova/player/source/HdFilmeSource.kt \
  app/src/test/java/de/nova/player/HdFilmePlaybackTest.kt \
  app/src/test/resources/fixtures/hf_play_vpn.html
git commit -m "HD-Filme: Wiedergabe über Play-Link und devideosrc auflösen"
```

---

### Task 5: Personen-Zugang und TMDB-Titel-Metadaten verdrahten

**Files:**
- Modify: `app/src/main/java/de/nova/player/source/HdFilmePeople.kt`
- Modify: `app/src/main/java/de/nova/player/metadata/MetadataModels.kt`
- Modify: `app/src/main/java/de/nova/player/metadata/MetadataProvider.kt`
- Modify: `app/src/main/java/de/nova/player/metadata/TmdbClient.kt`
- Modify: `app/src/main/java/de/nova/player/metadata/MetadataResolver.kt`
- Modify: `app/src/main/java/de/nova/player/metadata/MetadataMatcher.kt`
- Modify: `app/src/main/java/de/nova/player/metadata/MetadataService.kt`
- Modify: `app/src/main/java/de/nova/player/NovaApp.kt`
- Test: `app/src/test/java/de/nova/player/HdFilmeWiringTest.kt`
- Test: `app/src/test/java/de/nova/player/MetadataServiceTest.kt`
- Test: `app/src/test/java/de/nova/player/MetadataMatcherTest.kt`
- Test: `app/src/test/java/de/nova/player/TrackingPersistenceTest.kt`
- Test: `app/src/test/java/de/nova/player/DownloadLogicTest.kt`

**Interfaces:**
- Consumes: `Settings.flow`, `Settings.metadataServicesEnabled`, `Settings.tmdbToken`, `EmbeddedSecrets.tmdbToken`, `Diagnose.log`, `TmdbClient.searchPeople`, `Details.tmdbId`, `Sources.byId(SourceId.HD_FILME)`, `LibraryStore.sourceOf`, `TrackingCodec`, `DownloadLogic`.
- Produces:
  - `MetadataQuery` zusätzlich `val sourceTmdb: Int? = null` am Ende (Default hält bestehende Aufrufer und gespeicherte Daten gültig).
  - `MetadataProvider.byTmdb(tmdbId: Int, kind: Kind): MetadataCandidate? = null`; `TmdbClient.byTmdb` lädt einen Film direkt per TMDB-ID.
  - `MetadataResolver` nutzt `byTmdb` bei gesetztem `sourceTmdb`; `MetadataMatcher.decide` bestätigt den Kandidaten mit gleicher TMDB-ID unabhängig von Titel/Jahr und behält sonst die Quell-ID.
  - `MetadataService` reicht `details?.tmdbId` als `sourceTmdb` weiter und schreibt `Quell-TMDB=…` in den Trace.
  - `HdFilmePeople.install(settings: Flow<Settings>, embeddedToken: String, trace: (String) -> Unit = {})` setzt `onTrace` und `lookup`.
  - Verdrahtung in `NovaApp.onCreate` nach `settings = SettingsStore(this)` (und nach den vorhandenen `SeriesAnimeFilter`-Hooks): `HdFilmePeople.install(settings.flow, EmbeddedSecrets.tmdbToken) { Diagnose.log("Film Quelle 2", it) }`.

- [ ] **Step 1: Failing Tests schreiben**

Neue Testklasse `HdFilmeWiringTest.kt`:

```kotlin
package de.nova.player

import de.nova.player.core.Kind
import de.nova.player.core.Net
import de.nova.player.core.SourceId
import de.nova.player.data.LibraryStore
import de.nova.player.data.Settings
import de.nova.player.metadata.TmdbClient
import de.nova.player.source.HdFilmePeople
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException

class HdFilmeWiringTest {
    @Before fun setUp() { HdFilmePeople.clear(); TmdbClient.clearCache(); Net.apiTransport = null }
    @After fun tearDown() { HdFilmePeople.clear(); TmdbClient.clearCache(); Net.apiTransport = null }

    @Test fun installWithoutMetadataReturnsNoPeople() = runBlocking {
        Net.apiTransport = { _, _, _ -> throw AssertionError("TMDB must not be called") }
        HdFilmePeople.install(
            flowOf(Settings(externalMetadataEnabled = false, tmdbToken = "settings-token")),
            embeddedToken = "embedded-token"
        )
        assertTrue(HdFilmePeople.search("Al Pacino").isEmpty())
    }

    @Test fun installUsesSettingsTokenAndEmbeddedTokenAsFallback() = runBlocking {
        var auth: String? = null
        Net.apiTransport = { url, headers, _ ->
            assertTrue(url.contains("https://api.themoviedb.org/3/search/person"))
            assertTrue(url.contains("query=Al+Pacino") || url.contains("query=Al%20Pacino"))
            auth = headers["Authorization"]
            """{"results":[{"id":1158,"name":"Al Pacino","known_for_department":"Acting"}]}"""
        }
        HdFilmePeople.install(
            flowOf(Settings(externalMetadataEnabled = true, tmdbToken = "settings-token")),
            embeddedToken = "embedded-token"
        )
        val hit = HdFilmePeople.search("Al Pacino").single()
        assertEquals("https://hdfilme.to/actors/al-pacino-1158", hit.url)
        assertEquals("Bearer settings-token", auth)

        TmdbClient.clearCache()
        auth = null
        HdFilmePeople.install(
            flowOf(Settings(externalMetadataEnabled = true, tmdbToken = "")),
            embeddedToken = "embedded-token"
        )
        assertEquals(1, HdFilmePeople.search("Al Pacino").size)
        assertEquals("Bearer embedded-token", auth)
    }

    @Test fun installTurnsLookupErrorsIntoEmptyPeople() = runBlocking {
        Net.apiTransport = { _, _, _ -> throw IOException("offline") }
        HdFilmePeople.install(
            flowOf(Settings(externalMetadataEnabled = true, tmdbToken = "settings-token")),
            embeddedToken = "embedded-token"
        )
        assertTrue(HdFilmePeople.search("Al Pacino").isEmpty())
    }

    @Test fun installKeepsCancellation() = runBlocking {
        Net.apiTransport = { _, _, _ -> throw CancellationException("stop") }
        HdFilmePeople.install(
            flowOf(Settings(externalMetadataEnabled = true, tmdbToken = "settings-token")),
            embeddedToken = "embedded-token"
        )
        val error = runCatching { HdFilmePeople.search("Al Pacino") }.exceptionOrNull()
        assertTrue(error is CancellationException)
    }

    @Test fun libraryKnowsHdFilmeSource() {
        assertEquals(SourceId.HD_FILME, LibraryStore.sourceOf("HD_FILME"))
        assertEquals(Kind.MOVIE, Kind.valueOf("MOVIE"))
    }
}
```

In `MetadataServiceTest.kt` ergänzen:

```kotlin
@Test
fun hdFilmeSourceIsPassedToLoadDetailsAndRecord() = runBlocking {
    val store = MetadataStore({ null }, {})
    var searchCalls = 0
    val provider = object : MetadataProvider {
        override val origin = MetadataOrigin.TMDB
        override suspend fun search(title: String, year: Int?, kind: Kind?): List<MetadataCandidate> {
            searchCalls += 1
            return emptyList()
        }
        override suspend fun byTmdb(tmdbId: Int, kind: Kind): MetadataCandidate? {
            assertEquals(949, tmdbId)
            assertEquals(Kind.MOVIE, kind)
            return MetadataCandidate(
                "Heat", 1995, MediaType.MOVIE, ExternalIds(imdb = "tt0113277", tmdb = 949),
                genres = listOf("Action", "Drama", "Krimi"), runtimeMinutes = 170
            )
        }
    }
    val url = "https://hdfilme.to/filme1/949-heat-stream"
    var seenSource: SourceId? = null
    val details = Details(
        title = "Heat", url = url, source = SourceId.HD_FILME, kind = Kind.MOVIE, tmdbId = 949,
        year = "1995", genres = listOf("Action", "Drama", "Krimi"), extra = "170 Min.",
        directors = listOf("Michael Mann"), actors = listOf("Al Pacino")
    )
    val service = MetadataService(
        CoroutineScope(SupervisorJob()), store, { MetadataCorrections() },
        { _, source, _ -> seenSource = source; details },
        { "tmdb-token" }, { null },
        { _, _, corrections -> MetadataResolver(provider, null, corrections, store, tmdb = provider) },
        now = { 1000L }
    )
    val rec = service.resolve(Kind.MOVIE, url, "Heat", SourceId.HD_FILME)
    assertEquals(SourceId.HD_FILME, seenSource)
    assertEquals(SourceId.HD_FILME, rec?.source)
    assertEquals(949, rec?.ids?.tmdb)
    assertEquals("tt0113277", rec?.ids?.imdb)
    assertEquals(MetadataStatus.CONFIRMED, rec?.status)
    assertEquals(0, searchCalls)
}
```

In `MetadataMatcherTest.kt` ergänzen:

```kotlin
@Test
fun sourceTmdbConfirmsCandidateEvenWithDifferentTitle() {
    val query = MetadataQuery(
        "https://hdfilme.to/filme1/949-heat-stream", "Heat", 1995, Kind.MOVIE,
        SourceId.HD_FILME, null, sourceTmdb = 949
    )
    val candidate = MetadataCandidate(
        "Heat – Jagd auf den Tod", 1996, MediaType.MOVIE, ExternalIds(tmdb = 949)
    )
    val r = MetadataMatcher.decide(query, listOf(candidate))
    assertEquals(MetadataStatus.CONFIRMED, r.status)
    assertEquals(949, r.ids.tmdb)
}

@Test
fun sourceTmdbIsKeptWhenNoCandidateMatches() {
    val query = MetadataQuery(
        "https://hdfilme.to/filme1/949-heat-stream", "Heat", 1995, Kind.MOVIE,
        SourceId.HD_FILME, null, sourceTmdb = 949
    )
    val other = MetadataCandidate(
        "Heat", 1995, MediaType.MOVIE, ExternalIds(imdb = "tt0097351", tmdb = 9604)
    )
    val r = MetadataMatcher.decide(query, listOf(other))
    assertEquals(MetadataStatus.KEPT, r.status)
    assertEquals(949, r.ids.tmdb)
    assertNull(r.ids.imdb)
}
```

In `TrackingPersistenceTest.kt` ergänzen:

```kotlin
@Test fun intentCodecKeepsHdFilmeFilmSource() {
    val url = "https://hdfilme.to/filme1/949-heat-stream"
    val watch = TrackingIntent.Watch("w-hf", Kind.MOVIE, "Heat", SourceId.HD_FILME, 0, 0, url, "w-hf", 500L)
    assertEquals(watch, TrackingCodec.decodeIntent(TrackingCodec.encodeIntent(watch)))
}
```

In `DownloadLogicTest.kt` ergänzen:

```kotlin
@Test fun hdFilmeDownloadUsesSourceAndCanonicalTitle() {
    val url = "https://hdfilme.to/filme1/949-heat-stream"
    val details = Details(
        title = "Heat", url = url, source = SourceId.HD_FILME, kind = Kind.MOVIE,
        single = true, seasons = listOf(Season("Film", url, 1))
    )
    val request = DownloadLogic.request(details, Episode("Heat", url, 1, 0, true), "")
    assertEquals(SourceId.HD_FILME, request.source)
    assertEquals(Kind.MOVIE, request.kind)
    assertEquals(url, request.key)
    val entry = DownloadEntry(
        key = url, showTitle = "Heat", title = "Heat", kind = Kind.MOVIE,
        source = SourceId.HD_FILME, pageUrl = url, localUri = "content://heat",
        relativePath = "Nova/Heat", fileName = "Heat.mp4"
    )
    val pins = DownloadLogic.pinnedTitles(listOf(entry)) { key -> if (key == url) details else null }
    assertEquals(setOf(url), pins.keys)
    assertEquals(listOf(url), pins[url])
}
```

- [ ] **Step 2: Tests laufen lassen und Fehlschlag prüfen**

Run: `$GRADLE testDebugUnitTest --tests "de.nova.player.HdFilmeWiringTest" --tests "de.nova.player.MetadataServiceTest" --tests "de.nova.player.TrackingPersistenceTest" --tests "de.nova.player.DownloadLogicTest" --console=plain --no-daemon`
Expected: FAIL (compile error: `HdFilmePeople.install`, `MetadataQuery.sourceTmdb` und `MetadataProvider.byTmdb` fehlen).

- [ ] **Step 3: Implementieren**

- `HdFilmePeople.install` ergänzen:
  - `onTrace = trace`.
  - `lookup = { query -> ... }`: `val prefs = settings.first()`; wenn `!prefs.metadataServicesEnabled` → `emptyList()`; `val token = prefs.tmdbToken.ifBlank { embeddedToken }.trim()`; leer → `emptyList()`; sonst `TmdbClient(token).searchPeople(query).map { DirectoryPerson(it.id, it.name, it.department) }`.
  - `HdFilmePeople.search` fängt Fehler daraus wie in Task 3 (Abbruch weiterwerfen, sonst Trace + leer).
- `MetadataModels.kt`: `MetadataQuery` um `val sourceTmdb: Int? = null` am Ende erweitern; alle vorhandenen Konstruktoraufrufe mit sechs Argumenten bleiben gültig.
- `MetadataProvider.kt`: `suspend fun byTmdb(tmdbId: Int, kind: Kind): MetadataCandidate? = null` ergänzen.
- `TmdbClient.kt`: `override suspend fun byTmdb(tmdbId: Int, kind: Kind): MetadataCandidate?`: für `Kind.MOVIE` `get("/movie/$tmdbId?language=de-DE")`, sonst `null`; `title`/`original_title`, `release_date`, `ExternalIds(tmdb = tmdbId)` und alternative Titel lesen, dann `enrich(candidate)` zurückgeben. `CancellationException` läuft über `get`/`enrich` weiter.
- `MetadataResolver.kt`: wenn `query.sourceTmdb != null && tmdb != null`, zuerst `tmdb.byTmdb(query.sourceTmdb, query.kind)` versuchen (Abbruch weiterwerfen, andere Fehler `onError` und Trace). Bei Treffer nur diesen Kandidaten nutzen, `origin = MetadataOrigin.TMDB`, keine Titelsuche bei TMDB/MDBList. Bei `null` oder Fehler den bisherigen Ablauf über Titel/Jahr fortsetzen.
- `MetadataMatcher.kt`: `sourceTmdb = query.sourceTmdb`. Ein Kandidat mit `ids.tmdb == sourceTmdb` und erlaubtem `MediaType` ergibt `CONFIRMED` mit seinen IDs, unabhängig von abweichendem Titel oder Jahr. Gibt es keinen solchen Kandidaten, bleibt die Quell-ID erhalten: `KEPT` mit `ExternalIds(imdb = gültige sourceImdb, tmdb = sourceTmdb)`; kein anderer Film wird als `FILLED` oder `CORRECTED` zugeordnet. `early` und `sourceIds` berücksichtigen `sourceTmdb`; ohne `sourceTmdb` bleibt alles wie bisher.
- `MetadataService.kt`: Trace `Quell-TMDB=${details?.tmdbId ?: "keine"}` ergänzen; `MetadataQuery(..., sourceTmdb = details?.tmdbId)`. Bei Quellen ohne `Details.tmdbId` bleibt `sourceTmdb` `null`.
- `NovaApp.kt`: Import `de.nova.player.source.HdFilmePeople`; in `onCreate` nach den `SeriesAnimeFilter`-Hooks:
  ```kotlin
  HdFilmePeople.install(
      settings = settings.flow,
      embeddedToken = EmbeddedSecrets.tmdbToken,
      trace = { Diagnose.log("Film Quelle 2", it) }
  )
  ```
  Sonst keine Änderungen an `NovaApp`.
- Prüfen, dass alle bestehenden Aufrufer `source` weitergeben: `DetailScreen`, `PlayerScreen`, `OfflineDownloads`, `MetadataService`, `TrackingManager` bleiben unverändert; `MetadataService` setzt `sourceTmdb` nur aus `Details.tmdbId`, also bei HD-Filme; `PersonScreen` lädt seit Task 3 über `PersonWorks.load` auch die HD-Filme-Werke. Die neuen Tests sichern die Pfade ab. Fehlt irgendwo eine Weitergabe von `source`, wird sie an der Aufrufstelle ergänzt (nicht die Voreinstellung `Sources.of(kind)` ändern).

- [ ] **Step 4: Tests laufen lassen und Erfolg prüfen**

Run: `$GRADLE testDebugUnitTest --tests "de.nova.player.HdFilmeWiringTest" --tests "de.nova.player.MetadataServiceTest" --tests "de.nova.player.MetadataMatcherTest" --tests "de.nova.player.TrackingPersistenceTest" --tests "de.nova.player.DownloadLogicTest" --console=plain --no-daemon`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/de/nova/player/source/HdFilmePeople.kt \
  app/src/main/java/de/nova/player/metadata/MetadataModels.kt \
  app/src/main/java/de/nova/player/metadata/MetadataProvider.kt \
  app/src/main/java/de/nova/player/metadata/TmdbClient.kt \
  app/src/main/java/de/nova/player/metadata/MetadataResolver.kt \
  app/src/main/java/de/nova/player/metadata/MetadataMatcher.kt \
  app/src/main/java/de/nova/player/metadata/MetadataService.kt \
  app/src/main/java/de/nova/player/NovaApp.kt \
  app/src/test/java/de/nova/player/HdFilmeWiringTest.kt \
  app/src/test/java/de/nova/player/MetadataServiceTest.kt \
  app/src/test/java/de/nova/player/MetadataMatcherTest.kt \
  app/src/test/java/de/nova/player/TrackingPersistenceTest.kt \
  app/src/test/java/de/nova/player/DownloadLogicTest.kt
git commit -m "HD-Filme: Personen-Zugang, TMDB-Metadaten und Nova-Pfade verdrahten"
```

---

## Abschlussprüfung

- [ ] **Gezielte Tests und Build**

Run:

```bash
$GRADLE testDebugUnitTest \
  --tests "de.nova.player.HdFilmeTest" \
  --tests "de.nova.player.HdFilmeSearchTest" \
  --tests "de.nova.player.HdFilmePeopleTest" \
  --tests "de.nova.player.HdFilmePlaybackTest" \
  --tests "de.nova.player.HdFilmeWiringTest" \
  --tests "de.nova.player.SourceDomainsTest" \
  --tests "de.nova.player.SearchLogicTest" \
  --tests "de.nova.player.MetadataServiceTest" \
  --tests "de.nova.player.MetadataMatcherTest" \
  --tests "de.nova.player.TrackingPersistenceTest" \
  --tests "de.nova.player.DownloadLogicTest" \
  --console=plain --no-daemon
$GRADLE assembleDebug --console=plain --no-daemon
```

Expected: BUILD SUCCESSFUL.

- [ ] **Geräteprüfung (nicht automatisiert, nur tatsächlich Gesehenes berichten)**

1. Film „Heat“ in der Film-Suche: HD-Filme-Treffer erscheint, wenn Filmo ihn nicht liefert; gleicher Titel steht nicht doppelt; HD-Filme-Karten tragen die TMDB-ID aus dem Link (in der Diagnose/Logs prüfen, nicht in der UI); Detailseite zeigt Titel, Jahr, Genres, Regie und Besetzung.
2. Person „Al Pacino“ in der Film-Suche: genau ein Chip erscheint. Tipp öffnet die Personenseite mit Filmen aus Filmo und HD-Filme (Filmo zuerst, doppelte Titel nur einmal); Zurück zeigt die Suche wieder. In „Alle Kategorien“ steht „· Film“ am Chip. Mit ausgeschalteten Metadaten oder ohne TMDB erscheint nur der Filmo-Chip. Fällt eine Quelle auf der Personenseite aus, bleiben die Filme der anderen sichtbar.
3. Metadaten: HD-Filme-Film nutzt die TMDB-ID aus dem Link (Diagnose `Quell-TMDB=949`, keine Titelsuche) und erhält IMDb-ID/weitere IDs; Tracking bindet den Titel mit Quelle `HD_FILME`; Fortschritt und Merkliste bleiben nach Neustart erhalten.
4. Wiedergabe: Film starten, Hosterauswahl/Ersatzhoster prüfen, pausieren/fortsetzen; Download starten, offline abspielen. Wenn die Wiedergabe „Kein Anbieter auf dieser Seite.“ zeigt, die Diagnose prüfen und dies als offenen Fehler melden; die Wiedergabe nicht als geprüft bezeichnen.
5. Domainwechsel: In der Diagnose prüfen, dass Abrufe über die aktive Domain laufen und Karten-URLs `hdfilme.to` behalten.
6. Serien- und Anime-Suche bleiben unverändert; HD-Filme-Serien erscheinen nicht.

- [ ] **Kein Release in diesem Plan**

Version, `IDEEN.md`, Tag, Push und GitHub-Release folgen erst nach separater Freigabe bzw. im `#review-release`-Ablauf.

---

## Self-Review

- **Spec-Abdeckung:** Film-Suche mit HD-Filme (Task 1, 2), TMDB-Film-ID für Titel-Dubletten und Metadaten (Task 1, 2, 3, 5), Regeln wie Bevorzugung von Filmo/Dubletten (Task 2), ein gemeinsamer Personen-Chip aus Filmo und HD-Filme samt zusammengeführter Personenwerke (Task 3, 5), Details/Metadaten/Tracking/Downloads/Bibliothek (Task 1, 5), Wiedergabe (Task 4), Probleme und Grenzen (Abschnitt „Probleme und Grenzen“, besonders: Filmo liefert weder Titel- noch Personen-TMDB-IDs; Abgleich dort über Titel bzw. Name/Rolle).
- **Schritt-Scan:** Jeder Task hat einen roten Testlauf, eine konkrete Implementierung und einen grünen Testlauf. Keine offenen „TBD“-Schritte; die nicht verifizierbare Wiedergabe ist als Geräteprüfung und Grenze benannt.
- **Typkonsistenz:** `SourceId.HD_FILME`, `HdFilmeSource.CANONICAL_ORIGIN`, `HdFilmeSource.canonicalUrl`, `HdFilmeSource.tmdbId`, `Card.tmdbId`, `Details.tmdbId`, `MetadataQuery.sourceTmdb`, `MetadataProvider.byTmdb`, `HdFilmePeople.lookup/search/install`, `DirectoryPerson`, `TmdbPerson`, `PersonLink`, `PersonHit.tmdbId/extraLinks`, `PersonWorks.load/encodeExtra/decodeExtra`, `HdFilmePlayback.hosters/resolve`, `HdFilmeParser.playLinks/resolvePayload/resolveSources` werden in allen Tasks gleich benutzt.
- **Review Focus:** Jede der fünf Zeilen nennt Tests in dem Task, der den Code besitzt; die Tests sind oben ausformuliert.
- **Verhältnis:** Der Plan beschreibt Signaturen, Regeln und Tests; nur die beiden neuen Parser-/Playback-Ketten brauchen konkrete Ablaufbeschreibungen, weil die Selektoren und die devideosrc-Nutzlast nicht aus den Signaturen hervorgehen.
