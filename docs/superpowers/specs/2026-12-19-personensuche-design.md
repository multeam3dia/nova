# Personensuche für Filme, Serien und Anime – Design

Stand: 19.12.2026

## Ziel

Nova findet in der Suche nicht nur Titel, sondern auch Personen (z. B. Schauspieler, Regisseure und Produzenten). Ein Tipp auf eine Person zeigt ihre Filme, Serien oder Anime als gewohnte Titel-Karten. Das funktioniert in den Kategorien „Filme“, „Serien“ und „Anime“ sowie in „Alle Kategorien“.

## Was die Quellen liefern

Geprüft am 19.12.2026 auf den Live-Seiten:

- **Filmo:** `/search?q=…` enthält einen Abschnitt „Personen“ mit Links auf `/people/<slug>`. Die Personenseite (z. B. `/people/tom-hanks`) listet die Filme der Person mit den vorhandenen Titelkarten.
- **Serienstream:** `/suche?term=…` enthält einen Abschnitt „Personen“ mit Rollen wie Schauspieler, Regisseur und Produzent und Links auf `/schauspieler/…`, `/regisseur/…` oder `/produzent/…`. Die Personenseite listet die Serien der Person. Doppelte Einträge derselben Person und Rolle kommen auf der Suchseite vor.
- **AniWorld:** `/suche?term=…` enthält bei Treffern einen Abschnitt „Personen“ (z. B. Moeka Kishimoto, Schauspieler) mit Links auf `/schauspieler/…`. Die Personenseite listet die Anime der Person.

Die Personensuche braucht damit keine eigene Anfrage: Die Personen stehen schon in der HTML-Antwort der Titelsuche.

## Entscheidungen

### 1. Kein Umschalter, sondern eine gemeinsame Suche

Die Eingabe sucht weiterhin nach Titeln und liest zusätzlich die Personen aus derselben Antwort. Unter dem Suchfeld und dem Suchverlauf erscheint eine waagerechte Reihe mit Personen-Chips, darunter wie gewohnt das Titelraster. So wie auf den Quellseiten muss man nicht erst einen Modus wählen.

- Ein Chip zeigt den Namen und, wenn vorhanden, die Rolle, z. B. „Darko Peric · Schauspieler“.
- In „Alle Kategorien“ steht zusätzlich die Art dahinter, z. B. „· Serie“. Die Art ist erlaubt; Quellnamen erscheinen nie in der UI.
- Gibt es nur Personen und keine Titel, erscheint kein „Kein Treffer“, sondern die Personenreihe.
- Auf dem TV nimmt der erste Personen-Chip den Fokus, wenn keine Titel da sind. Sind Titel da, nimmt wie bisher das erste Cover den Fokus; die Personenchips bleiben mit der Fernbedienung nach oben erreichbar.

### 2. Personen öffnen eine eigene Seite mit ihren Werken

Ein Tipp auf einen Chip öffnet eine neue Seite `PersonScreen`. Sie lädt die Werke der Person von der Personenseite und zeigt sie als Titel-Karten. Ein Tipp auf eine Karte öffnet wie gewohnt die bestehende Detailseite. Zurück führt zur Suche mit den vorherigen Ergebnissen.

Die Personenauswahl wird nicht dauerhaft gespeichert. Beim Zurückkehren von einer Detailseite startet die Suche mit dem Suchtext neu, wie bisher; der Speicher-Cache liefert die Ergebnisse mit Personen sofort.

### 3. Personen werden nicht über Quellen hinweg verschmolzen

Gleiche Namen auf verschiedenen Quellen bleiben getrennte Personen, weil ihre Werke verschieden sind. Innerhalb einer Quelle werden gleiche Personen mit gleicher Rolle und gleicher URL nur einmal gezeigt. Dieselbe Person in zwei Rollen (z. B. Regisseur und Produzent) bleibt zweimal sichtbar.

### 4. Anime-Kategorie

In der Kategorie „Anime“ kommen die Personen aus der AniWorld-Suche. Serienstream-Titel, die nur dort als Anime geführt werden, werden weiterhin wie bisher über den Anime-Index ergänzt; deren Personen erscheinen in „Alle Kategorien“ über die Serien-Suche. Eine zusätzliche Serienstream-Suche nur für Anime-Personen kommt nicht dazu.

### 5. Datenmodell und Quellen

Neu sind zwei Modelle in `core/Models.kt`:

```kotlin
data class PersonHit(
    val name: String,
    val url: String,
    val role: String? = null,
    val source: SourceId,
    val kind: Kind
)

data class SearchHits(
    val cards: List<Card> = emptyList(),
    val people: List<PersonHit> = emptyList()
)
```

`ContentSource` bekommt eine gemeinsame Suchantwort und eine Methode für die Werke einer Person:

```kotlin
suspend fun search(query: String): List<Card> = searchWithPeople(query).cards
suspend fun searchWithPeople(query: String): SearchHits
suspend fun personWorks(url: String): List<Card>
```

- Die drei Quellen holen die Suchseite einmal und lesen daraus Titel und Personen.
- `personWorks` liest die Titel von der Personenseite. AniWorld und Filmo nutzen ihre vorhandenen Karten-Parser; Serienstream filtert wie bei den anderen Serienlisten die Anime-Titel über `SeriesAnimeFilter` heraus.
- Personen-Links werden mit `Net.absolute` auf absolute URLs gebracht.

### 6. Suchlogik und Cache

`SearchLogic` liefert künftig `SearchHits` statt nur `List<Card>`. Suchvarianten (`und`/`&`/`and`) werden wie bei Titeln zusammengeführt; Personen werden nach `Quelle + Art + URL + Rolle` dedupliziert. Der Titel-Relevanzfilter arbeitet weiter nur auf den Titeln und lässt Personen unangetastet. Der Speicher-Cache pro Bereich hält `SearchHits`, damit nach einem Rückweg auch die Personen sofort wieder da sind.

### 7. Nicht in dieser Runde

- Episoden-, FAQ-, Genre- und Länder-Suchergebnisse der Quellen.
- Filter, Sortierung oder Seitenblättern auf der Personenseite; es wird die erste Seite der Werke geladen.
- Personen als Favoriten, Merkliste oder für Metadaten.
- Datenbank, Sicherung oder Einstellungen.
- Neue Bibliotheken oder Test-Frameworks.

## Erfolgskriterien

- Suche nach einer Person in Film, Serie und Anime zeigt die Person und öffnet ihre Werke.
- „Alle Kategorien“ führt Personen und Titel aus allen Quellen ohne Dubletten zusammen.
- Titel-Suche, Suchverlauf, Ergebnis-Cache, Serien-Anime-Filter und bestehende Tests bleiben unverändert nutzbar.
- Ein Personen-Treffer ohne Titel führt nicht zu „Kein Treffer“ und ist mit der Fernbedienung erreichbar.
