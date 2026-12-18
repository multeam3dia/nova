# IMDb- und MAL-IDs auf Abruf – Design

Stand: 18.12.2026

## Ziel

Nova ermittelt für Titel, die tatsächlich abgespielt werden, eine IMDb-ID und bei Anime zusätzlich eine MAL-ID. Optional verbessern TMDB und MDBList die Treffer: TMDB liefert Suche, IMDb-/TVDB-IDs und Episodenzahl, MDBList liefert MAL- und weitere IDs. Die Kennungen dienen später Simkl, MDBList und MAL; die MAL-ID ist Voraussetzung für AniSkip.

## Anforderungen

- Kein Crawl des ganzen Katalogs. Ermittlung erst, wenn wirklich etwas abgespielt wird.
- Ergebnisse für Titel mit fehlender oder falscher hinterlegter IMDb-ID sollen für Debugzwecke gesammelt werden.
- Verifizierte Korrekturen sollen fest wiederverwendet werden.
- TMDB ist optional und nutzt einen eigenen API Read Access Token.
- MDBList ist optional und nutzt OAuth per Device-Code; ein eigener API-Schlüssel bleibt als Rückfall.
- Ohne MDBList bleibt TMDB mit IMDb- und TVDB-IDs nutzbar, aber ohne MAL-ID und ohne AniSkip.
- Ohne TMDB bleibt MDBList nutzbar; ohne beide bleibt die IMDb-Vorschlags-API als Rückfall.
- Echte Skip-Segmente (Intro, Rückblick, Opening, Ending, Credits, Vorschau, Mixed) werden über eine Provider-Kette mit Typfilter geladen und pro Folge gecacht.
- Der Player zeigt echte Segmente mit passendem Text, kann sie optional per Countdown automatisch überspringen und springt am Ende zur nächsten Folge.
- Fehlen MAL/IMDb, sind keine Schlüssel gesetzt oder liefert kein Skip-Dienst Daten, gibt es einen generischen Skip-Knopf wie bei Streamflix Reborn: sichtbar ab 3 s bis 120 s, ein Druck springt 85 s nach vorn. Das ist ein Rückfall, keine echte Intro-/Outro-Erkennung.

## Entscheidungen

### 1. Zeitpunkt: beim ersten echten Abspielen

Die Ermittlung startet, wenn der Player das erste Mal `isPlaying = true` meldet, nicht beim Öffnen von Liste, Suche oder Detailseite. Sie läuft im Hintergrund im App-Scope und blockiert die Wiedergabe nicht.

Das ist nicht zu spät: Jeder Titel wird nur einmal aufgelöst und dauerhaft gespeichert. Beim ersten Abspielen läuft die Abfrage parallel zum Video; für AniSkip ist der Vorspann meist erst nach etwa einer Minute relevant. Ab der nächsten Folge greift der gespeicherte Wert sofort. Ein Katalog-Crawl entfällt.

Schlüssel ist die kanonische Titel-URL der Quelle, nicht die Folgen-URL. So wird eine Serie mit vielen Folgen nur einmal ermittelt. Die Detailseite wird aus dem vorhandenen Cache gelesen; fehlt sie, wird sie einmal geladen.

### 2. Hinterlegte IMDb-ID

AniWorld und Serienstream verlinken auf der Titelseite bereits IMDb. Dieser Link wird als `Details.imdbId` gelesen. Filmo hat keinen solchen Link; dort ist die Quelle leer. Eine alte Cache-Datei ohne das neue Feld gilt als „fehlt“ und wird einmal frisch geladen.

### 3. Ermittlung und Prüfung

Vorbild ist der Identity-Resolver im Coverage-Modus aus `german_scraper_stremio_x` (`feature/aniworld-integration`). GSX prüft vorhandene IMDb-IDs nicht; seine Regeln liefern aber die Bausteine für Prüfung und Nachreichen.

**Anbieter und Reihenfolge:**

- **TMDB (optional, API Read Access Token):** Suche über `GET https://api.themoviedb.org/3/search/{tv|movie}?query=<Titel>&language=de-DE&include_adult=false`; bei leerem Ergebnis oder bester Titelähnlichkeit unter 0.78 einmal auf `en-US` wiederholen. Kein harter Jahr-Filter. Für die besten Treffer werden `/tv/{id}/external_ids` bzw. `/movie/{id}/external_ids` für IMDb/TVDB und `/tv/{id}` für `number_of_episodes` geladen. Vorhandene Quell-IMDb-IDs werden direkt über `GET https://api.themoviedb.org/3/find/<imdbId>?external_source=imdb_id&language=de-DE` geprüft. TMDB liefert IMDb-, TMDB- und TVDB-IDs, aber keine MAL-ID. Der Token wird nur als `Authorization: Bearer <Token>` gesendet, nie in der URL.
- **MDBList (optional, OAuth oder API-Schlüssel):** Suche über `GET https://api.mdblist.com/search/any?query=<Titel>&limit=10`. Das Ergebnis enthält IMDb-, MAL-, TMDb-, Trakt- und TVDB-IDs. Fehlt die Quell-ID in den Suchtreffern, wird sie zusätzlich über `GET https://api.mdblist.com/imdb/<show|movie>/<imdbId>` geprüft; bei Anime werden `show` und `movie` probiert. Mit OAuth wird `Authorization: Bearer <Access-Token>` gesendet; mit API-Schlüssel bleibt `apikey=<Key>` in der URL. MDBList liefert die MAL-ID.
- **IMDb-Vorschläge (immer verfügbar, ohne Schlüssel):** `GET https://v3.sg.media-imdb.com/suggestion/titles/x/<titel>.json?includeVideos=0`. Das liefert nur die IMDb-ID, keine MAL-ID.

**Kombination:**

- Sind TMDB und MDBList eingerichtet, werden beide Suchen ausgeführt und die Kandidaten über IMDb-ID bzw. TMDB-ID zusammengeführt. TMDB liefert Titel, Jahr, Episodenzahl und IMDb/TMDB/TVDB; MDBList ergänzt MAL, Trakt, MDBList und fehlende IDs. Ein MDBList-Treffer mit derselben IMDb-ID wird also mit dem TMDB-Treffer verschmolzen.
- Fällt ein eingerichteter Anbieter aus, wird der andere genutzt; fallen beide aus oder sind beide nicht eingerichtet, folgt die IMDb-Vorschlags-API. Eine erfolgreiche leere Suche ist ein gültiges „kein Treffer“ und löst keinen IMDb-Rückfall aus.
- Ohne MDBList bleibt TMDB mit IMDb/TVDB; MAL fehlt. Ohne TMDB bleibt MDBList; ohne beide bleibt IMDb.
- Die Quell-IMDb-ID wird zuerst über TMDB `/find` geprüft, danach über MDBList `/imdb`, falls die Suche sie nicht enthielt. Die Ergebnisse werden wie normale Kandidaten behandelt.

**Normierung und Ähnlichkeit:** Titel werden wie in `SearchLogic.titleKey` normalisiert (Kleinschreibung, Satzzeichen, `&`/`+`/`and` → `und`, Umlaute, Akzente, ß → ss; ein abschließendes Jahr in Klammern wird vorher entfernt). Gleicher Schlüssel ergibt Ähnlichkeit 1.0. Sonst zählt eine Zeichenpaar-Ähnlichkeit (Bigramme: 2 × gemeinsame / Summe aller Bigramme). Es zählen ganze Titel, nicht nur ein gemeinsamer Anfang: „Shakespeare & Hathaway“ ist gleich „Shakespeare und Hathaway“ (1.0), aber „Shakespeare“ ist „Shakespeare & Hathaway“ nicht ähnlich (unter 0.78). Ab 0.78 gilt ein Titel als ähnlich.

**Jahr und Score:** Das Jahr ist ein Rang-Signal, kein harter Filter (wie GSX). Bonus für den Jahresabstand: 0 Jahre +0.20, 1 Jahr +0.16, 2 Jahre +0.12, 3 Jahre +0.05, sonst 0. „Nahes Jahr“ heißt Abstand ≤ 2. `score = min(1.0, Ähnlichkeit + Jahresbonus + 0.04)` bei Struktur-Treffer; bei Struktur-Widerspruch `score = min(1.0, Ähnlichkeit + Jahresbonus) − 0.05` (Titelähnlichkeit ≥ 0.94) bzw. `− 0.10`. `margin` ist der Abstand des besten zum zweitbesten Rohscore (mit Bonus und Abzug); bei einem einzigen Kandidaten ist der zweite Score 0.

**Coverage-Entscheidung (wie GSX `_coverage_decision`, ohne Metadaten-Score):** `high` (Score ≥ 0.94 und Abstand ≥ 0.08) → zuordnen; `medium` (Score ≥ 0.82, Abstand ≥ 0.04, Titelähnlichkeit ≥ 0.78) → zuordnen; `low` (Score ≥ 0.72, Abstand ≥ 0.02, nahes Jahr und Titelähnlichkeit ≥ 0.78) → zuordnen; sonst `review`. Bei `review` ist das Band `low` (Score < 0.82) oder `medium` (Score ≥ 0.82). GSX-Metadatenbelege (Besetzung, Studio usw.) fehlen hier; die Bedingung „Metadaten ≥ 0.45“ entfällt. TMDB-Beschreibung und Genres werden nicht als Metadaten-Score gewertet; die Episodenzahl geht als Strukturbeleg ein.

**Einordnung:** Bei vorhandener Quell-ID: gleiche ID im Kandidaten mit exaktem Titel und passendem Jahr (Jahr fehlt oder Abstand ≤ 1) ergibt `CONFIRMED`; sonst nur `CORRECTED`, wenn die Entscheidung `assign` und das Band `high` ist und das Jahr exakt passt. Sonst bleibt die Quell-ID als `KEPT` (Band und Bericht bleiben). Bei fehlender Quell-ID: `assign` ergibt `FILLED`, `review` ergibt `UNRESOLVED`. Bei `KEPT` werden, falls die Quell-ID in einem Kandidaten enthalten ist (z. B. lokalisierter Titel), dessen IDs wie MAL übernommen.

**Struktur und Schutz (aus GSX):** Bei Anime mit mehreren Folgen wird ein Film-Treffer nicht genommen; bei Namensgleichheit ohne Jahr wird nichts geraten. Kurze Ein-Wort-Titel (≤ 6 Zeichen) mit mehreren Treffern brauchen ein exaktes Jahr. Episodenzahl wird nur als Widerspruch gewertet, wenn sie stark abweicht (≥ 5 Folgen und ≥ 25 %); ein Widerspruch senkt den Rang (Punktabzug, wie GSX) und steht als Beleg im Bericht, schließt aber nicht hart aus. Namensgleichheit mehrerer Quellseiten auf dieselbe Kennung bleibt offen.

- Die Quell-ID bleibt erhalten, wenn die Prüfung mehrdeutig ist oder der Anbieter ausfällt. Es gibt keine automatische Korrektur auf Verdacht.
- Gespeichert werden alle gelieferten Kennungen: `imdb`, `mal`, `tmdb`, `trakt`, `tvdb`, `mdblist`. Die Coverage-Stufe, Belege und Abstand werden im Bericht festgehalten (nicht als endgültige Kennung).
- **Verbesserung gegenüber GSX:** Die aufwendige TMDB-Suche mit Besetzung, Studio und Episodentiteln entfällt weiterhin. TMDB wird optional für lokalisierte Suche, `/find`-Prüfung, externe IDs und Episodenzahl genutzt; MDBList liefert MAL und Gegenprüfung. So bleibt die Auflösung auf Abruf klein und ohne festen Schlüssel.

### 4. Zugänge: TMDB, MDBList und AnimeSkip

**TMDB:** Der API Read Access Token ist optional und wird in den Einstellungen eingegeben. Er wird nur lokal in DataStore gespeichert, nicht in Sicherungen übernommen und nie protokolliert. Für die Metadatensuche ist keine TMDB-Nutzeranmeldung nötig; OAuth für TMDB-Konten (Watchlist, Bewertungen) wird nicht eingebaut. Ein gemeinsamer Schlüssel kommt nicht in die App.

**MDBList:** Bevorzugt wird OAuth per Device-Code, weil TV-Geräte keinen Redirect empfangen können. Die App ist dafür im MDBList-Developer-Portal als Device-Code-App registriert; die Client-ID ist öffentlich und kein Geheimnis. Ablauf:

1. `POST https://api.mdblist.com/oauth/device-authorization/` mit `client_id` und `scope=write`.
2. Die App zeigt `user_code` und `verification_uri` (oder `verification_uri_complete`) an.
3. Die App fragt `POST https://api.mdblist.com/oauth/token/` mit `grant_type=urn:ietf:params:oauth:grant-type:device_code`, `device_code` und `client_id` im Abstand von `interval` Sekunden ab. `authorization_pending` wartet weiter, `slow_down` erhöht den Abstand um 5 Sekunden, `access_denied` und `expired_token` beenden den Versuch.
4. Nach Freigabe liefert MDBList `access_token` (30 Tage), `refresh_token` und `expires_in`. Die App erneuert den Token mit `grant_type=refresh_token`, bevor er abläuft.
5. Abmelden löscht die Tokens lokal und versucht `POST https://api.mdblist.com/oauth/revoke_token/`.

Access-Token, Refresh-Token und Ablaufzeit werden nur lokal in DataStore gespeichert, nicht in Sicherungen übernommen und nie protokolliert. Zusätzlich kann ein eigener API-Schlüssel eingegeben werden; er dient als Rückfall, wenn OAuth fehlt oder die Erneuerung scheitert. Ein gemeinsamer Schlüssel darf nicht in die App. Ohne MDBList bleibt TMDB mit IMDb/TVDB nutzbar; MAL und AniSkip brauchen MDBList.

**AnimeSkip (optional):** In den Einstellungen kann eine eigene AnimeSkip-Client-ID eingetragen werden (Konto unter `https://anime-skip.com/account/api-clients`). Die Client-ID ist kein Geheimnis, wird aber wie ein Schlüssel behandelt: nur lokal in DataStore, nicht in Sicherungen, nicht in Logs. Kein Passwort und kein Konto-Login. Leer = Provider aus. Der Provider fragt `https://api.anime-skip.com/graphql` mit `X-Client-ID` ab und braucht keine MAL-/IMDb-ID; die Zuordnung läuft über Titel und Episodenstaffel bzw. absolute Nummer. Die gemeinsame, stark begrenzte Test-Client-ID wird nicht fest eingebaut.

### 5. Debug-Berichte

Die App legt für jeden auffälligen Titel einen lokalen Bericht an:

- Quelle hatte eine IMDb-ID, die Prüfung wählte eine andere (`CORRECTED`).
- Quelle hatte keine IMDb-ID, die Prüfung füllte sie (`FILLED`).
- Quelle hatte eine IMDb-ID, die Prüfung konnte sie nicht bestätigen (`KEPT`).
- Quelle hatte keine IMDb-ID, die Prüfung fand keinen eindeutigen Treffer (`UNRESOLVED`).

Ein Bericht enthält Titel, Jahr, Art, Quell-ID, gewählte Kennungen, Herkunft, Status, Coverage-Stufe, Abstand und Belege, höchstens fünf Kandidaten und den internen Titel-Schlüssel (Titel-URL der Quelle), damit eine geprüfte Korrektur direkt eingetragen werden kann. API-Schlüssel, OAuth-Tokens und andere Links werden nicht gespeichert. Die Berichte bleiben lokal (höchstens 200) und werden nicht automatisch hochgeladen: Es gibt keinen Server, und die Liste enthält gesehene Titel. In der Diagnose gibt es einen Knopf „Metadaten-Bericht teilen“, der die gesammelten Berichte als JSON über das Teilen-Menü weitergibt. Ein späterer automatischer Upload kann denselben Text an einen Empfänger senden, ohne das Format zu ändern.

### 6. Verifizierte Korrekturen

Die Datei `app/src/main/assets/metadata/corrections.json` enthält geprüfte Korrekturen:

```json
{
  "format": 1,
  "titles": [
    {
      "key": "https://aniworld.to/anime/solo-leveling",
      "ids": { "imdb": "tt21209876", "mal": 52299 },
      "note": "geprüft am 18.12.2026"
    }
  ]
}
```

Die App liest die eingebaute Datei und eine zuletzt gespeicherte Kopie. Beim App-Start wird dieselbe Datei aus `main` des Update-Repos geladen (einmal pro Prozess, Fehler werden ignoriert) und lokal zwischengespeichert. So wirken neue geprüfte Korrekturen ohne App-Update. Eine Korrektur geht vor jeder Ermittlung und vor alten Ergebnissen und spart die Netzabfrage.

### 7. Ablauf von Bericht zu Korrektur

1. Der geteilte Bericht enthält `record.key` (Titel-URL) und die Kennungen.
2. Nach der Prüfung wird der Eintrag mit `key` und `ids` in `app/src/main/assets/metadata/corrections.json` unter `titles` aufgenommen und committet.
3. Die App lädt die Datei beim nächsten Start aus `main` und ersetzt die alte Ermittlung durch `CURATED`. Der Abgleich läuft über denselben Schlüssel; ein Test in `MetadataCorrectionsTest` prüft das Einlesen einer Korrektur mit `tt…` und MAL-ID.

### 8. Vorspann-/Abspann-Skip, Auto-Skip und Rückfall

**Vorbilder:**
- **Streamflix Reborn:** kein echtes Intro-/Outro-Erkennen und keine IDs/Schlüssel. Ein fester Knopf erscheint von 3 s bis 120 s; ein Druck springt `currentPosition + 85 s`.
- **CloudStream:** kein generischer Rückfall. `SkipAPI.videoStamps` probiert `AniSkip`, `TheIntroDBSkip`, `IntroDbSkip` und `AnimeSkip` nacheinander. Fehlt die Voraussetzung, gibt der Dienst `null` zurück. CloudStream setzt IDs über die Extension (`addMalId`, `addImdbId`, `addAniListId`, `addTMDbId`, `addKitsuId`), oft über Tracker/MAL-Sync/AniList. CloudStream kennt mehrere Skip-Typen, mehrere Segmente pro Folge, Auto-Skip mit Countdown, „Nächste Folge“ am Ende und eine Provider-Kette mit Typfilter.
- **Phisher Aniworld:** Die Extension liest `data-imdb` von der Aniworld-Seite, fragt `https://api.ani.zip/mappings?imdb_id=…` ab und setzt `mal_id` sowie `anilist_id`. IMDb/TMDB werden nicht am `LoadResponse` gesetzt; bei Serienstream werden keine IDs gesetzt. AniSkip funktioniert damit bei Aniworld-Anime mit Mapping, IntroDB/TheIntroDB nicht.

#### 8.1 Echte Segmente

Nova nutzt zuerst echte Zeitstempel: `SkipStamp(type, startMs, endMs)` mit `SkipType` = `INTRO`, `RECAP`, `OPENING`, `ENDING`, `CREDITS`, `PREVIEW`, `MIXED_OPENING`, `MIXED_ENDING`. Eine Folge kann mehrere Segmente haben. Sie werden nach `startMs` sortiert und einzeln angezeigt. Ein Segment ist sichtbar, solange `startMs <= Position < endMs`. Ein Druck springt auf `endMs + 500 ms`, damit die letzten Frames nicht sichtbar sind. Überlappende Segmente werden nicht gemischt: das früheste passende Segment gewinnt.

Knopftexte: „Intro überspringen“, „Rückblick überspringen“, „Opening überspringen“, „Abspann überspringen“, „Credits überspringen“, „Vorschau überspringen“, „Mixed Opening überspringen“, „Mixed Ending überspringen“. Ist die Folge fast zu Ende und gibt es eine nächste Folge, heißt der Knopf „Nächste Folge“; ein Druck startet die nächste Folge statt zu springen. „Fast zu Ende“ heißt `durationMs - endMs < 20_000 ms`.

#### 8.2 Provider-Kette mit Typfilter

Reihenfolge und Voraussetzungen:

1. **AniSkip:** nur `ANIME`; braucht MAL-ID. `GET https://api.aniskip.com/v2/skip-times/{malId}/{episode}?types[]=op&types[]=ed&types[]=mixed-op&types[]=mixed-ed&types[]=recap&episodeLength={durationSec}`. Für Anime wird die absolute Episodennummer genutzt, sonst die Folgennummer. Antwort `op`/`ed`/`recap`/`mixed-*` wird auf die Skip-Typen abgebildet.
2. **TheIntroDB:** `MOVIE`, `SERIES`, `ANIME`; braucht TMDB- oder IMDb-ID. `GET https://api.theintrodb.org/v4/media?tmdb_id=…` bzw. `imdb_id=…`; bei Filmen ohne Staffel/Folge, sonst mit `&season=…&episode=…`. Liefert `intro`, `credits`, `recap`, `preview`.
3. **IntroDB:** `SERIES`, `ANIME`; braucht IMDb-ID und bei Serien eine Staffel. `GET https://api.introdb.app/segments?imdb_id=…&season=…&episode=…`. Liefert `intro`, `recap`, `outro`. Treffer mit `confidence < 0.5` werden verworfen; fehlt `confidence`, gilt der Treffer.
4. **AnimeSkip (optional, nur mit Client-ID):** nur `ANIME`; braucht keine MAL-/IMDb-ID, aber eine eingetragene Client-ID. GraphQL `searchShows(search: "<Titel>", limit: 1)` mit `X-Client-ID`; Show über ASCII-normalisierten Titel gegen `name` oder `originalName` zuordnen, Episode über `absoluteNumber` oder `number`. Zeitstempel: `Intro`/`New Intro` → `INTRO`, `Recap` → `RECAP`, `Credits` → `CREDITS`, `Preview` → `PREVIEW`, `Mixed Credits` → `MIXED_ENDING`; `Filler`, `Transition`, `Branding`, `Canon`, `Title Card` ignorieren. Ende eines Zeitstempels ist der Start des nächsten; der letzte endet bei `durationMs`. Die Show-Antwort wird im Speicher pro Titel kurz gecacht, damit nicht jede Folge die ganze Show neu lädt.

Nur Provider mit passendem Titeltyp und nötigen IDs bzw. Client-ID werden gefragt. AnimeSkip ist standardmäßig aus, bis eine Client-ID eingetragen ist. Ein Fehler bei einem Provider beendet die Kette nicht; `CancellationException` wird weitergeworfen. Die erste Quelle mit gültigen Segmenten gewinnt; verschiedene Quellen werden nicht blind gemischt. Ist eine Quelle leer, wird die nächste gefragt.

#### 8.3 Cache

Die App speichert Skip-Ergebnisse in `skip.json` im `filesDir`. Schlüssel ist Titel-URL + Staffel + Folge (Film: Staffel 0). Gespeichert werden Segmente und `fetchedAt`. Nicht-leere Ergebnisse gelten 7 Tage, leere Ergebnisse 6 Stunden. Höchstens 500 Einträge; alte Einträge werden zuerst entfernt. Eine kaputte Datei gilt als leer. Fehler werden nicht als leeres Ergebnis gecacht. Tokens und Schlüssel kommen nicht in die Datei.

#### 8.4 Player: Auto-Skip, Abbruch und TV-Fokus

- **Anzeige:** Der Player liest die Position etwa alle 500 ms. Ein bereits gezeigtes Segment wird bei Seek oder Puffer nicht erneut gemeldet. Verlässt die Position das Segment, verschwindet der Knopf.
- **Auto-Skip:** In den Einstellungen abschaltbar; Standard ist aus. Countdown 0 bis 10 s, Standard 5 s. Der Nutzer wählt die Typen, die automatisch übersprungen werden dürfen (Standard: alle). Der Knopf zeigt den Countdown, z. B. „Intro überspringen (5)“. Bei 0 springt Nova wie beim manuellen Druck. „Nächste Folge“ wird bei Auto-Skip genauso behandelt.
- **Abbruch:** Tippen, Taste, Pause oder Seek während des Countdowns bricht den Countdown ab und merkt sich das Segment als abgelehnt. Es wird nicht noch einmal automatisch übersprungen, bis die Position das Segment verlässt oder mindestens 1 s davor zurückspringt. Der Knopf bleibt manuell nutzbar.
- **TV-Fokus:** Auf TV bekommt der Skip-Knopf Fokus, wenn er erscheint und kein Dialog/Overlay offen ist. Danach geht der Fokus zurück an den Player. Auf Handy gibt es keinen Auto-Fokus. Der Knopf ist mit der Fernbedienung erreichbar.
- **Nächste Folge:** Nur bei echten Segmenten und wenn eine nächste Folge existiert. Der Sprung startet die nächste Folge sofort, ohne Autoplay-Countdown.

#### 8.5 Generischer Rückfall

Der Streamflix-Knopf ist nur der Rückfall, wenn die Skip-Abfrage abgeschlossen ist und keine echten Segmente liefert: IDs fehlen, keine Schlüssel, kein Treffer oder Fehler. Während die Abfrage läuft, erscheint kein Rückfall; nach höchstens 5 s ohne Ergebnis gilt sie als leer. Der Knopf „Überspringen“ erscheint von 3 s bis 120 s, ein Druck springt `currentPosition + 85 s`, pro Folge nur einmal. Er wird nicht automatisch ausgelöst, heißt nicht „Intro“ oder „Outro“ und zeigt kein „Nächste Folge“. Gibt es echte Segmente, wird der Rückfall nie gezeigt.

### 9. Abgrenzung

- Keine Anzeige der Kennungen in der Oberfläche.
- Echte Skip-Segmente nur mit passenden IDs; ohne IDs oder ohne Treffer greift der generische Skip-Knopf. Die MAL-ID gilt pro Anime-Eintrag; bei Anime, deren Staffeln eigene MAL-Einträge haben, braucht AniSkip später zusätzlich die Zuordnung Staffel/Folge → MAL-Eintrag/Folge (z. B. über AniSkip-Regeln). Die gespeicherte MAL-ID ist die Grundlage dafür.
- AnimeSkip ist optional und nur mit eigener Client-ID aktiv; kein Passwort, kein Konto-Login, keine gemeinsame Test-Client-ID in der App.
- Skip-Quellen werden nicht blind gemischt; die erste Quelle mit gültigen Segmenten gewinnt.
- Kein automatisches Hochladen von Berichten (dafür fehlt ein Empfänger), kein Simkl-Abgleich.
- Keine TMDB-Nutzeranmeldung und keine TMDB-Watchlist; nur der API Read Access Token für Metadaten.
- Kein fester TMDB- oder MDBList-Schlüssel in der App.

## Quellen

- Identity-Resolver mit Coverage-Modus: `https://github.com/multeam3dia/german_scraper_stremio_x/blob/feature/aniworld-integration/identity_resolver.py` (Funktionen `_coverage_decision`, `_is_short_ambiguous_title`, `_structure_comparison`) und `tests/test_identity_resolver.py`.
- TMDB API: `https://developer.themoviedb.org/docs/authentication-application`, Suche `/3/search/{tv|movie}`, `/3/find/{external_id}`, `/3/tv/{id}/external_ids`, `/3/movie/{id}/external_ids`, `/3/tv/{id}`.
- MDBList API: `https://api.mdblist.com/search/{movie|show|any}` und `https://api.mdblist.com/{imdb|tmdb|trakt|tvdb|mal|mdblist}/{movie|show}/{id}`; OAuth Device-Code `https://api.mdblist.com/docs/authentication`; Nutzung `https://docs.mdblist.com/docs/api_usage`.
- IMDb-Vorschläge: `https://v3.sg.media-imdb.com/suggestion/titles/x/<query>.json`.
- AniSkip: `GET https://api.aniskip.com/v2/skip-times/{malId}/{episode}?types[]=op&types[]=ed&types[]=mixed-op&types[]=mixed-ed&types[]=recap&episodeLength={durationSec}` und `GET https://api.aniskip.com/v2/relation-rules/{malId}`.
- TheIntroDB: `https://theintrodb.org/docs` und `GET https://api.theintrodb.org/v4/media`.
- IntroDB: `GET https://api.introdb.app/segments?imdb_id=…&season=…&episode=…`.
- Streamflix Reborn Skip: `https://git.gay/streamflix-reborn2/streamflix/raw/branch/main/app/src/main/java/com/streamflix/player/ui/fragments/player/PlayerMobileFragment.kt` und `PlayerTvFragment.kt` (`currentPosition in 3000..120000`, `seekTo(currentPosition + 85000)`).
- CloudStream Skip: `https://github.com/recloudstream/cloudstream/tree/master/app/src/main/java/com/lagradost/cloudstream3/utils/videoskip` (`SkipAPI.kt`, `AniSkip.kt`, `TheIntroDBSkip.kt`, `IntroDbSkip.kt`, `AnimeSkip.kt`).
- CloudStream Auto-Skip und Einstellungen: `GeneratorPlayer.kt` (`startAutoSkipCountdown`, `declinedTimestamp`, `skipToNextEpisode`), `strings.xml` (`auto_skip_popup_settings`, `auto_skip_countdown_settings`).
- AnimeSkip API: `https://anime-skip.com/scalar` (GraphQL, `X-Client-ID`), Client-IDs unter `https://anime-skip.com/account/api-clients`.
- Aniworld-Quelle im öffentlichen Fork: `https://github.com/multeam3dia/cloudstream-extensions-aniworld/blob/master/Aniworld/src/main/kotlin/com/Aniworld/Aniworld.kt`.
