# Personensuche Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Nova findet in der Suche bei Filmen, Serien und Anime zusätzlich Personen und zeigt deren Werke als Titel-Karten auf einer Personenseite.

**Architecture:** Die drei Quellen lesen Personen aus derselben Suchseiten-Antwort wie die Titel und bieten eine Methode für die Titel einer Personenseite. `SearchLogic` führt Titel und Personen aus Varianten und Kategorien zusammen und hält beides im Speicher-Cache. Die Suche zeigt Personen-Chips über dem Titelraster; ein Tipp öffnet `PersonScreen`, die die Werke lädt und als `PosterGrid` zeigt.

**Tech Stack:** Kotlin, Jetpack Compose, Jsoup, OkHttp über `Net`, JUnit 4, kotlinx-coroutines-test. Keine neuen Abhängigkeiten.

**Spec:** [docs/superpowers/specs/2026-12-19-personensuche-design.md](../specs/2026-12-19-personensuche-design.md)

## Global Constraints

- Android `minSdk = 22`, `compileSdk = 34`, `jvmTarget = 17`; keine neuen Bibliotheken.
- Testumgebung:
  `export JAVA_HOME=$PWD/scratch/tools/jdk-17.0.21.1+2 ANDROID_HOME=$PWD/scratch/tools/sdk; GRADLE=$PWD/scratch/tools/gradle-8.7/bin/gradle`
  Jeder Testlauf nutzt `$GRADLE testDebugUnitTest --tests "<Klasse>" --console=plain --no-daemon`.
- Quelle, Hoster und URLs nie in der UI. Kategorien heißen „Film“, „Serie“, „Anime“.
- `CancellationException` wird nie geschluckt. Netz nur über `Net`.
- Die Personensuche ist Teil der bestehenden Suche; kein neuer Umschalter und keine zusätzliche Suche für Personen.
- Keine Änderungen an Datenbank, Sicherung, Einstellungen oder am Player.
- Keine Version erhöhen, kein Commit, kein Push und kein Release im Rahmen dieses Plans.
- Jeder Task endet mit Tests und einem Commit.

## Review Focus

Diese Fälle sind in der Anfrage angelegt und nicht durch den einfachen Trefferfall abgedeckt:

1. **Nur Personen, keine Titel:** Die Suche darf nicht „Kein Treffer“ zeigen. Der erste Personen-Chip muss auf dem TV den Fokus bekommen. Tests in Task 1 (`serienstreamSearchReturnsPeople`), Task 2 (`allKeepsPeopleWhenNoTitlesMatch`), Task 3 (`personLabel…`, Fokusregel als reine Funktion).
2. **Doppelte Personen:** Serienstream liefert dieselbe Person und Rolle doppelt; Suchvarianten liefern dieselbe Person mehrfach. Gleiche `Quelle + Art + URL + Rolle` bleibt einmal, dieselbe Person in zwei Rollen bleibt zweimal. Tests in Task 1 (`serienstreamSearchDeduplicatesPeople`) und Task 2 (`variantsMergePeopleOnce`).
3. **Personenseite mit Quellfilter:** Serienstream-Personenseiten dürfen keine Serienstream-Anime als Serien anzeigen. Test in Task 1 (`serienstreamPersonWorksFilterAnime`).
4. **Fehler auf der Personenseite:** Ein Netzfehler darf die App nicht abstürzen lassen; `PersonScreen` zeigt Fehlertext und „Nochmal versuchen“, und `CancellationException` bleibt Abbruch. Prüfung in Task 4 (Code-Review und Build; kein Compose-Test im Projekt).
5. **Suchvarianten und Cache:** `Dick und Doof`/`Dick & Doof` führt Personen nur einmal zusammen; der Cache pro Bereich speichert Personen mit und gibt sie nach einem Rückweg wieder. Tests in Task 2 (`variantsMergePeopleOnce`, `searchCacheKeepsHitsPerScope`).
6. **Fremde Kategorie:** Ein Wechsel der Hauptkategorie löscht weiterhin Text und Ergebnisse samt Personen; „Alle Kategorien“ zeigt die Art am Personen-Chip. Tests in Task 3 (`personLabelShowsKindOnlyForAllCategories`) und bestehende `SearchSessionLogicTest`.
7. **Personen-Links:** Personen werden auf absolute URLs gebracht; leere oder fremde Links werden verworfen; `titleKey`/Relevanz werden auf Karten angewandt und entfernen keine Personen. Tests in Task 1 (`peopleLinksAreAbsoluteAndBlankLinksDropped`) und Task 2 (`rankKeepsPeopleWhenTitlesAreFiltered`).

---

### Task 1: Personen aus Quellen lesen

**Files:**
- Modify: `app/src/main/java/de/nova/player/core/Models.kt`
- Modify: `app/src/main/java/de/nova/player/source/ContentSource.kt`
- Modify: `app/src/main/java/de/nova/player/source/AniworldSource.kt`
- Modify: `app/src/main/java/de/nova/player/source/SerienstreamSource.kt`
- Modify: `app/src/main/java/de/nova/player/source/FilmoSource.kt`
- Create fixtures:
  - `app/src/test/resources/fixtures/aniworld_search_people.html` (Live-Suche nach `kishimoto`)
  - `app/src/test/resources/fixtures/aniworld_person.html` (`https://aniworld.to/schauspieler/moeka-kishimoto`)
  - `app/src/test/resources/fixtures/st_person.html` (`https://serienstream.to/schauspieler/darko-peric`)
  - `app/src/test/resources/fixtures/fi_person.html` (`https://filmo.to/people/tom-hanks`)
- Test: `app/src/test/java/de/nova/player/SourceParsingTest.kt`

**Interfaces:**
- Consumes: vorhandene Parser `cards(...)`, `FilteredCards` in `SerienstreamSource`, `Net.absolute(base, href)`.
- Produces:
  - `PersonHit(name: String, url: String, role: String? = null, source: SourceId, kind: Kind)`
  - `SearchHits(cards: List<Card> = emptyList(), people: List<PersonHit> = emptyList())`
  - `ContentSource.search(query: String): List<Card> = searchWithPeople(query).cards`
  - `ContentSource.searchWithPeople(query: String): SearchHits`
  - `ContentSource.personWorks(url: String): List<Card>`

- [ ] **Step 1: Failing Tests schreiben**

In `SourceParsingTest.page(url)` die neuen Fixtures vor den allgemeinen Regeln zuordnen:

```kotlin
url.contains("aniworld.to/suche") && url.contains("kishimoto") -> "aniworld_search_people.html"
url.contains("filmo.to/people/") -> "fi_person.html"
url.contains("serienstream.to/schauspieler/") ||
    url.contains("serienstream.to/regisseur/") ||
    url.contains("serienstream.to/produzent/") -> "st_person.html"
url.contains("aniworld.to/schauspieler/") ||
    url.contains("aniworld.to/regisseur/") ||
    url.contains("aniworld.to/produzent/") -> "aniworld_person.html"
```

Tests ergänzen:

```kotlin
@Test
fun filmoSearchReturnsPeople() = runBlocking {
    val hits = FilmoSource().searchWithPeople("heat")
    assertTrue(hits.cards.isNotEmpty())
    val person = hits.people.first { it.name == "Heather Burridge" }
    assertEquals("https://filmo.to/people/heather-burridge", person.url)
    assertNull(person.role)
    assertEquals(Kind.MOVIE, person.kind)
    assertEquals(SourceId.FILMO, person.source)
}

@Test
fun serienstreamSearchReturnsPeople() = runBlocking {
    val hits = SerienstreamSource().searchWithPeople("dark")
    val person = hits.people.first { it.name == "Darko Peric" }
    assertEquals("https://serienstream.to/schauspieler/darko-peric", person.url)
    assertEquals("Schauspieler", person.role)
    assertEquals(Kind.SERIES, person.kind)
}

@Test
fun serienstreamSearchDeduplicatesPeople() = runBlocking {
    val hits = SerienstreamSource().searchWithPeople("dark")
    assertEquals(1, hits.people.count { it.name == "Wendy Darke" && it.role == "Produzent" })
}

@Test
fun aniworldSearchReturnsPerson() = runBlocking {
    val hits = AniworldSource().searchWithPeople("kishimoto")
    val person = hits.people.first { it.name == "Moeka Kishimoto" }
    assertEquals("https://aniworld.to/schauspieler/moeka-kishimoto", person.url)
    assertEquals("Schauspieler", person.role)
    assertEquals(Kind.ANIME, person.kind)
}

@Test
fun personPagesReturnTitles() = runBlocking {
    val filmo = FilmoSource().personWorks("https://filmo.to/people/tom-hanks")
    assertTrue(filmo.any { it.title == "Forrest Gump" && it.url == "https://filmo.to/movies/forrest-gump" })
    val series = SerienstreamSource().personWorks("https://serienstream.to/schauspieler/darko-peric")
    assertTrue(series.any { it.title == "Haus des Geldes" && it.url == "https://serienstream.to/serie/haus-des-geldes" })
    val anime = AniworldSource().personWorks("https://aniworld.to/schauspieler/moeka-kishimoto")
    assertTrue(anime.any { it.title == "How a Realist Hero Rebuilt the Kingdom" })
}

@Test
fun peopleLinksAreAbsoluteAndBlankLinksDropped() = runBlocking {
    Net.transport = { url ->
        when {
            url.contains("filmo.to/search") ->
                """<a class="search-link-results__link" href="/people/alpha">Alpha</a>""" +
                    """<a class="search-link-results__link" href="">Leer</a>"""
            url.contains("filmo.to/people/") -> ""
            else -> ""
        }
    }
    val people = FilmoSource().searchWithPeople("alpha").people
    assertEquals(listOf("https://filmo.to/people/alpha"), people.map { it.url })
}
```

- [ ] **Step 2: Tests laufen lassen und Fehlschlag prüfen**

Run: `$GRADLE testDebugUnitTest --tests "de.nova.player.SourceParsingTest" --console=plain --no-daemon`
Expected: FAIL (compile error: `PersonHit`, `SearchHits`, `searchWithPeople`, `personWorks` fehlen).

- [ ] **Step 3: Implementieren**

- In `core/Models.kt` die beiden Datenklassen `PersonHit` und `SearchHits` anlegen (exakt wie unter Interfaces).
- In `ContentSource.kt`:
  - `search(query)` durch die Default-Methode `= searchWithPeople(query).cards` ersetzen.
  - `searchWithPeople(query)` und `personWorks(url)` in das Interface aufnehmen.
- In allen drei Quellen das bisherige `override suspend fun search` in `searchWithPeople` umbauen:
  - Suchseite einmal laden (`Net.doc`), Titel mit dem bisherigen Parser lesen, Personen aus dem Personen-Abschnitt lesen.
  - **Filmo:** `doc.select("a.search-link-results__link[href*=/people/]")`; Name = Text; Rolle = `null`; Ziel mit `Net.absolute(base, href)`; leere Links/leere Namen verwerfen.
  - **Serienstream:** `doc.select(".search-section--people a[href]")`; Name = Linktext ohne `<small>`; Rolle = Text in `<small>` ohne Klammern, sonst `null`; Ziel mit `Net.absolute`; nur Links, die auf `/schauspieler/`, `/regisseur/` oder `/produzent/` zeigen; nach `url + "|" + role` deduplizieren (erster gewinnt).
  - **AniWorld:** Personen-Abschnitt mit Überschrift „Personen“ (bzw. dem Personen-Container der Seite) lesen; Name, Rolle und Link wie bei Serienstream, Ziel mit `Net.absolute`; nach `url + "|" + role` deduplizieren.
  - Titel bleiben exakt wie bisher (gleiche Filterung bei Serienstream).
- `personWorks(url)`:
  - **AniWorld:** `cards(Net.doc(url))`.
  - **Serienstream:** Seite laden, `SeriesAnimeFilter.prepare()` abwarten (wie `filteredCards`), Karten parsen und `SeriesAnimeFilter.filterCards` anwenden. Dafür die bestehende Doc-Verarbeitung aus `filteredCards` in eine private Funktion `cardsFrom(doc)` ziehen.
  - **Filmo:** `cards(Net.doc(url))`.
- Fixtures wie oben von den Live-Seiten speichern; keine erfundenen Seiten.

- [ ] **Step 4: Tests laufen lassen**

Run: wie Step 2. Expected: PASS. Bestehende Tests in `SourceParsingTest`, `SearchLogicTest` und `SeriesAnimeFilterTest`, die `source.search(...)` aufrufen, bleiben durch die Default-Methode gültig.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/de/nova/player/core/Models.kt \
  app/src/main/java/de/nova/player/source/ContentSource.kt \
  app/src/main/java/de/nova/player/source/AniworldSource.kt \
  app/src/main/java/de/nova/player/source/SerienstreamSource.kt \
  app/src/main/java/de/nova/player/source/FilmoSource.kt \
  app/src/test/resources/fixtures/aniworld_search_people.html \
  app/src/test/resources/fixtures/aniworld_person.html \
  app/src/test/resources/fixtures/st_person.html \
  app/src/test/resources/fixtures/fi_person.html \
  app/src/test/java/de/nova/player/SourceParsingTest.kt
git commit -m "Suche: Personen aus den Quellen lesen"
```

---

### Task 2: Suchlogik und Cache mit Personen

**Files:**
- Modify: `app/src/main/java/de/nova/player/data/SearchLogic.kt`
- Modify: `app/src/main/java/de/nova/player/ui/HomeScreen.kt` (Datentyp der Suche; UI zeigt in diesem Task weiter nur Titel)
- Modify: `app/src/main/java/de/nova/player/ui/SearchScreen.kt` (Parameter `results: Load<SearchHits>`, Anzeige zunächst nur `results.value.cards`)
- Test: `app/src/test/java/de/nova/player/SearchLogicTest.kt`
- Test: `app/src/test/java/de/nova/player/SeriesAnimeFilterTest.kt` (Aufrufe auf `.cards` umstellen)

**Interfaces:**
- Consumes: `ContentSource.searchWithPeople`, `PersonHit`, `SearchHits`, `SearchLogic.merge`, `SearchLogic.relevance`, `SeriesAnimeFilter.mergeAnimeSearch`.
- Produces:
  - `SearchLogic.all(query, trace): SearchHits`
  - `SearchLogic.one(kind, query, trace): SearchHits`
  - `SearchLogic.remember(scope: Int, query: String, hits: SearchHits)`
  - `SearchLogic.cached(scope: Int, query: String): SearchHits?`
  - `SearchLogic.mergePeople(lists: List<List<PersonHit>>, trace: (String) -> Unit = {}): List<PersonHit>`
  - `SearchLogic.rank(hits: SearchHits, query: String): SearchHits`

- [ ] **Step 1: Failing Tests schreiben**

In `SearchLogicTest` bestehende Cache-Tests auf `SearchHits(cards = …)` umstellen und ergänzen:

```kotlin
@Test
fun allCollectsPeopleFromAllCatalogsInOrder() = runBlocking {
    Net.transport = { url ->
        when {
            url.contains("filmo.to/search") ->
                """<a class="search-link-results__link" href="/people/film-person">Film Person</a>"""
            url.contains("serienstream.to/suche") ->
                """<div class="search-section search-section--people"><a href="/schauspieler/serie-person">Serie Person <small>(Schauspieler)</small></a></div>"""
            url.contains("aniworld.to/suche") ->
                """<h2>Personen</h2><a href="/schauspieler/anime-person">Anime Person <small>(Schauspieler)</small></a>"""
            else -> ""
        }
    }
    try {
        val hits = SearchLogic.all("person")
        assertEquals(
            listOf(Kind.MOVIE, Kind.SERIES, Kind.ANIME),
            hits.people.map { it.kind }
        )
        assertEquals(
            listOf("Film Person", "Serie Person", "Anime Person"),
            hits.people.map { it.name }
        )
    } finally {
        Net.transport = null
    }
}

@Test
fun variantsMergePeopleOnce() = runBlocking {
    Net.transport = { url ->
        if (url.contains("aniworld.to/suche")) {
            """<h2>Personen</h2><a href="/schauspieler/moeka-kishimoto">Moeka Kishimoto <small>(Schauspieler)</small></a>"""
        } else ""
    }
    try {
        val hits = SearchLogic.one(Kind.ANIME, "Moeka und Kishimoto")
        assertEquals(1, hits.people.count { it.name == "Moeka Kishimoto" })
    } finally {
        Net.transport = null
    }
}

@Test
fun rankKeepsPeopleWhenTitlesAreFiltered() {
    val person = PersonHit("Heath Ledger", "https://filmo.to/people/heath-ledger", null, SourceId.FILMO, Kind.MOVIE)
    val other = card("Ganz anderes", "x", Kind.MOVIE)
    val hits = SearchLogic.rank(SearchHits(cards = listOf(other), people = listOf(person)), "Heath")
    assertTrue(hits.cards.isEmpty())
    assertEquals(listOf(person), hits.people)
}

@Test
fun allKeepsPeopleWhenNoTitlesMatch() = runBlocking {
    Net.transport = { url ->
        if (url.contains("filmo.to/search")) {
            """<a class="search-link-results__link" href="/people/heath-ledger">Heath Ledger</a>"""
        } else ""
    }
    try {
        val hits = SearchLogic.all("Heath Ledger")
        assertTrue(hits.cards.isEmpty())
        assertEquals("Heath Ledger", hits.people.single().name)
    } finally {
        Net.transport = null
    }
}

@Test
fun searchCacheKeepsHitsPerScope() {
    val naruto = SearchHits(
        cards = listOf(card("Naruto", "a1", Kind.ANIME)),
        people = listOf(PersonHit("Naruto Person", "https://aniworld.to/schauspieler/naruto", null, SourceId.ANIWORLD, Kind.ANIME))
    )
    SearchLogic.remember(2, "Naruto", naruto)
    assertEquals(naruto, SearchLogic.cached(2, " naruto "))
    assertNull(SearchLogic.cached(1, "Naruto"))
    assertNull(SearchLogic.cached(2, "One Piece"))
    SearchLogic.clearCache()
    assertNull(SearchLogic.cached(2, "Naruto"))
}
```

Bestehende `SearchLogic.one(...)`-Aufrufe in `SearchLogicTest` und `SeriesAnimeFilterTest` auf `.cards` umstellen; das bisherige Verhalten bleibt gleich. Die bisherigen Tests `searchCacheKeepsTheLastResultPerScopeUntilOtherText` entsprechend auf `SearchHits` anpassen.

- [ ] **Step 2: Tests laufen lassen und Fehlschlag prüfen**

Run: `$GRADLE testDebugUnitTest --tests "de.nova.player.SearchLogicTest" --tests "de.nova.player.SeriesAnimeFilterTest" --console=plain --no-daemon`
Expected: FAIL (Signaturen fehlen).

- [ ] **Step 3: Implementieren**

- `SearchLogic`:
  - `CachedResult(query, hits: SearchHits)`, Cache-Methoden auf `SearchHits` umstellen.
  - `searchKind` ruft `source.searchWithPeople(variant)` auf, sammelt pro Variante `SearchHits`; Titel mit `merge(...)`, Personen mit `mergePeople(...)` zusammenführen.
  - `all`: weiter pro `Kind` parallel; nach `mergeAnime` die Titellisten mit `merge`, die Personenlisten in der Reihenfolge `Kind.entries` mit `mergePeople` zusammenführen. Trace um `Personen=<Anzahl>` ergänzen.
  - `one`: wie bisher eine Kategorie, bei Anime `mergeAnime` auf die Titel, Personen unverändert zusammenführen; gibt `SearchHits` zurück.
  - `mergePeople`: Liste für Liste durchgehen; Key `kind.name + "|" + source.name + "|" + url.trim() + "|" + role.orEmpty().trim().lowercase()`; leere Namen oder URLs verwerfen; ersten Treffer behalten; Dubletten mit Trace melden.
  - `rank(hits, query) = hits.copy(cards = relevance(hits.cards, query))`.
  - `relevance(cards, query)` bleibt unverändert.
- `HomeScreen`:
  - `results` und `shownResults` auf `Load<SearchHits>` umstellen; `SearchLogic.cached/remember` mit `SearchHits` aufrufen; `SearchLogic.rank(found, clean)` verwenden.
  - Diagnose um `Titel=<Anzahl>, Personen=<Anzahl>` erweitern.
  - `SearchSection` erhält `results: Load<SearchHits>`; in diesem Task nur `results.value.cards` an `PosterGrid` geben; Leer-Prüfung auf `cards.isEmpty() && people.isEmpty()` vorbereiten (Personen kommen in Task 3 sichtbar dazu).
- `SearchSection`: Signatur auf `Load<SearchHits>` ändern; bestehende Titel-Anzeige und Fehlermeldungen kompilieren lassen.

- [ ] **Step 4: Tests laufen lassen**

Run: wie Step 2 und zusätzlich `$GRADLE compileDebugKotlin --console=plain --no-daemon`.
Expected: PASS und Compile erfolgreich.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/de/nova/player/data/SearchLogic.kt \
  app/src/main/java/de/nova/player/ui/HomeScreen.kt \
  app/src/main/java/de/nova/player/ui/SearchScreen.kt \
  app/src/test/java/de/nova/player/SearchLogicTest.kt \
  app/src/test/java/de/nova/player/SeriesAnimeFilterTest.kt
git commit -m "Suche: Personen und Titel zusammenführen und cachen"
```

---

### Task 3: Personen-Chips in der Suche

**Files:**
- Modify: `app/src/main/java/de/nova/player/data/SearchSessionLogic.kt`
- Modify: `app/src/main/java/de/nova/player/ui/HomeScreen.kt` (Callback `onOpenPerson`)
- Modify: `app/src/main/java/de/nova/player/ui/SearchScreen.kt`
- Modify: `app/src/main/java/de/nova/player/ui/App.kt` (Home-Aufruf erhält `onOpenPerson`; Navigation folgt in Task 4, bis dahin `{}`)
- Test: `app/src/test/java/de/nova/player/SearchSessionLogicTest.kt`

**Interfaces:**
- Consumes: `PersonHit`, `SearchHits`, `Load<SearchHits>`, `LocalIsTv`, `focusRing`, `FilterChip`, `LazyRow`.
- Produces:
  - `SearchSessionLogic.personLabel(person: PersonHit, showKind: Boolean): String`
  - `SearchSessionLogic.showsPersonFocus(isTv: Boolean, cards: Int, people: Int): Boolean`
  - `SearchSection(..., results: Load<SearchHits>, ..., onOpenPerson: (PersonHit) -> Unit)`
  - `HomeScreen(..., onOpenPerson: (PersonHit) -> Unit)`

- [ ] **Step 1: Failing Tests schreiben**

In `SearchSessionLogicTest`:

```kotlin
@Test
fun personLabelShowsRoleAndKindOnlyWhenWanted() {
    val person = PersonHit(
        name = "Darko Peric",
        url = "https://serienstream.to/schauspieler/darko-peric",
        role = "Schauspieler",
        source = SourceId.SERIENSTREAM,
        kind = Kind.SERIES
    )
    assertEquals("Darko Peric · Schauspieler", SearchSessionLogic.personLabel(person, false))
    assertEquals("Darko Peric · Schauspieler · Serie", SearchSessionLogic.personLabel(person, true))
    val film = person.copy(name = "Heath Ledger", role = null, kind = Kind.MOVIE)
    assertEquals("Heath Ledger · Film", SearchSessionLogic.personLabel(film, true))
    assertEquals("Heath Ledger", SearchSessionLogic.personLabel(film, false))
}

@Test
fun firstPersonTakesFocusOnlyWithoutTitlesOnTv() {
    assertTrue(SearchSessionLogic.showsPersonFocus(isTv = true, cards = 0, people = 2))
    assertFalse(SearchSessionLogic.showsPersonFocus(isTv = true, cards = 1, people = 2))
    assertFalse(SearchSessionLogic.showsPersonFocus(isTv = false, cards = 0, people = 2))
    assertFalse(SearchSessionLogic.showsPersonFocus(isTv = true, cards = 0, people = 0))
}
```

- [ ] **Step 2: Tests laufen lassen und Fehlschlag prüfen**

Run: `$GRADLE testDebugUnitTest --tests "de.nova.player.SearchSessionLogicTest" --console=plain --no-daemon`
Expected: FAIL (Funktionen fehlen).

- [ ] **Step 3: Implementieren**

- `SearchSessionLogic`:
  - `personLabel`: `name`, dann optional `role` (nur wenn nicht blank), dann optional `kind.single` (nur wenn `showKind`), verbunden mit `" · "`.
  - `showsPersonFocus(isTv, cards, people) = isTv && cards == 0 && people > 0`.
- `HomeScreen`:
  - Parameter `onOpenPerson: (PersonHit) -> Unit` ergänzen; `onOpenPerson` an `SearchSection` durchreichen.
- `SearchSection`:
  - Parameter `onOpenPerson: (PersonHit) -> Unit`.
  - Eingabe-Label `"Titel oder Person suchen"`, Leerhinweis `"Tippe einen Titel oder eine Person ein."`, Fehlermeldung bei leerem Ergebnis weiter `"Kein Treffer für …"` nur wenn `cards.isEmpty() && people.isEmpty()`.
  - Bei `Load.Ok(hits)`:
    - wenn beide leer: bisheriger `EmptyBox`.
    - sonst `Column`: oben `PersonChipRow` (nur wenn `people.isNotEmpty()`), darunter falls `cards.isNotEmpty()` `Box(Modifier.weight(1f)) { PosterGrid(cards, focusFirst = isTv && people.isEmpty(), ...) }`.
  - `PersonChipRow` als `LazyRow` mit `FilterChip`s (wie `HistoryRow`, `focusRing(CircleShape)`, Label `SearchSessionLogic.personLabel(person, showKind = allCategories)`, Key `"p_${person.source.name}_${person.url}_${person.role.orEmpty()}"`). Erster Chip bekommt `FocusRequester` und `LaunchedEffect(showFocus)` mit `withFrameNanos { runCatching { focus.requestFocus() } }`, wenn `SearchSessionLogic.showsPersonFocus(isTv, cards.size, people.size)`.
  - Klick auf Chip: `closeHistory(); onOpenPerson(person)`.
  - `PersonChipRow` mit `contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp)` und `Arrangement.spacedBy(8.dp)`, maxLines 1, Ellipsis.
- `App.kt` Home-Aufruf: `onOpenPerson = {}` als Übergang, bis Task 4 die Navigation verdrahtet.

- [ ] **Step 4: Tests laufen lassen**

Run: wie Step 2 und `$GRADLE compileDebugKotlin --console=plain --no-daemon`.
Expected: PASS und Compile erfolgreich.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/de/nova/player/data/SearchSessionLogic.kt \
  app/src/main/java/de/nova/player/ui/HomeScreen.kt \
  app/src/main/java/de/nova/player/ui/SearchScreen.kt \
  app/src/main/java/de/nova/player/ui/App.kt \
  app/src/test/java/de/nova/player/SearchSessionLogicTest.kt
git commit -m "Suche: Personen-Chips mit Fokus und Art-Anzeige"
```

---

### Task 4: Personenseite und Navigation

**Files:**
- Create: `app/src/main/java/de/nova/player/ui/PersonScreen.kt`
- Modify: `app/src/main/java/de/nova/player/ui/App.kt`
- Test: keiner (Compose-UI hat im Projekt keine Testinfrastruktur); Prüfung über Build und die Parser-Tests aus Task 1.

**Interfaces:**
- Consumes: `ContentSource.personWorks(url)`, `Sources.byId`, `SourceId`, `Kind`, `PosterGrid`, `Load`, `LoadingBox`, `ErrorBox`, `EmptyBox`, `detailRoute`.
- Produces:
  - `@Composable fun PersonScreen(url: String, name: String, role: String?, kindName: String, sourceName: String, onOpen: (Card) -> Unit, onBack: () -> Unit)`
  - `private fun personRoute(person: PersonHit): String` in `App.kt`
  - Route `person?url={url}&name={name}&role={role}&kind={kind}&source={source}`

- [ ] **Step 1: PersonScreen anlegen**

`PersonScreen`:
- Argumente wie unter Interfaces; `kind = runCatching { Kind.valueOf(kindName) }.getOrDefault(Kind.SERIES)`, `source = runCatching { Sources.byId(SourceId.valueOf(sourceName)) }.getOrNull() ?: Sources.of(kind)`.
- `var attempt by remember(url) { mutableStateOf(0) }`, `var state by remember(url) { mutableStateOf<Load<List<Card>>>(Load.Loading) }`.
- `LaunchedEffect(url, attempt)`: `state = Load.Loading`; `state = try { Load.Ok(source.personWorks(url)) } catch (c: CancellationException) { throw c } catch (t: Throwable) { Diagnose.record("Person", "Name=…, URL=…", t); Load.Fail(Errors.message(t)) }`.
- UI: `Column(Modifier.fillMaxSize())` mit Kopfzeile `Row`: `IconButton(onBack)` mit `Icons.Default.ArrowBack` (contentDescription „Zurück“) und `Column` mit `Text(name, titleLarge/titleMedium)`, optional `Text(role)`; darunter `when (state)`: Loading → `LoadingBox()`, Fail → `ErrorBox(message) { attempt++ }`, Ok leer → `EmptyBox("Keine Titel gefunden.")`, Ok → `PosterGrid(cards, onOpen, focusFirst = LocalIsTv.current)`.
- Keine Änderungen an `SeriesAnimeFilter` nötig; die Filterung steckt in `SerienstreamSource.personWorks`.

- [ ] **Step 2: Navigation in App.kt verdrahten**

- `personRoute(person)`:
  ```kotlin
  private fun personRoute(person: PersonHit): String =
      "person?url=${Uri.encode(person.url)}&name=${Uri.encode(person.name)}" +
          "&role=${Uri.encode(person.role.orEmpty())}&kind=${person.kind.name}" +
          "&source=${person.source.name}"
  ```
- Im `HomeScreen`-Aufruf: `onOpenPerson = { person -> nav.navigate(personRoute(person)) }` (ersetzt das `{}` aus Task 3).
- Neuen `composable`-Eintrag im `NavHost` neben `detail`:
  ```kotlin
  composable(
      "person?url={url}&name={name}&role={role}&kind={kind}&source={source}"
  ) { entry ->
      val args = entry.arguments
      PersonScreen(
          url = args?.getString("url").orEmpty(),
          name = args?.getString("name").orEmpty(),
          role = args?.getString("role")?.takeIf { it.isNotBlank() },
          kindName = args?.getString("kind").orEmpty(),
          sourceName = args?.getString("source").orEmpty(),
          onOpen = { card ->
              nav.navigate(detailRoute(card.url, card.kind.name, card.poster, card.source.name))
          },
          onBack = { nav.popBackStack() }
      )
  }
  ```
- Der neue Eintrag liegt nicht in `mainRoutes`, daher bleiben Navigationsleiste/Rail wie bei `detail` ausgeblendet.
- Diagnose: Fehler werden in `PersonScreen` mit Bereich „Person“ und Name/URL aufgezeichnet; keine Quell-/Hoster-Namen in der UI.

- [ ] **Step 3: Build prüfen**

Run: `$GRADLE testDebugUnitTest --tests "de.nova.player.SourceParsingTest" --tests "de.nova.player.SearchLogicTest" --tests "de.nova.player.SearchSessionLogicTest" --console=plain --no-daemon`
Expected: PASS.

Run: `$GRADLE assembleDebug --console=plain --no-daemon`
Expected: BUILD SUCCESSFUL.

- [ ] **Step 4: Commit**

```bash
git add app/src/main/java/de/nova/player/ui/PersonScreen.kt \
  app/src/main/java/de/nova/player/ui/App.kt
git commit -m "Suche: Personenseite mit Werken und Navigation"
```

---

### Abschlussprüfung

- [ ] **Alle Tests und Build**

Run: `$GRADLE testDebugUnitTest assembleDebug --console=plain --no-daemon`
Expected: BUILD SUCCESSFUL, 0 Fehler/Errors/Übersprungen.

- [ ] **Geräteprüfung (nicht automatisiert)**

Auf Handy und TV prüfen und im Abschlussbericht nur tatsächlich Gesehenes nennen:

1. Film-Suche nach einer Person (z. B. „Tom Hanks“): Personen-Chip erscheint, Tipp öffnet die Filme.
2. Serien-Suche nach einer Person (z. B. „Darko Peric“): Rolle und Serie erscheinen.
3. Anime-Suche nach einer Person (z. B. „Moeka Kishimoto“): Anime erscheint.
4. „Alle Kategorien“: Personen aus mehreren Quellen mit Art-Label, keine doppelten Chips.
5. Person nur als Treffer ohne Titel: kein „Kein Treffer“, erster Chip mit Fernbedienung erreichbar.
6. Zurück von der Personenseite und von einer Detailseite: vorherige Suchergebnisse samt Personen sind wieder da.
7. Netzfehler auf der Personenseite: Fehlermeldung und „Nochmal versuchen“ funktionieren.

- [ ] **Kein Release in diesem Plan**

Version, `IDEEN.md`, Commit-Push, Tag und GitHub-Release folgen erst nach separater Freigabe bzw. im `#review-release`-Ablauf.
