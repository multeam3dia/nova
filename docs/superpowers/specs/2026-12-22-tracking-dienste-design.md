# Tracking mit Simkl, MDBList und MAL – Design

**Stand:** 22.12.2026  
**Status:** Entwurf, noch keine Umsetzung

## 1. Ziel

Nova gleicht optional gesehenen Status, Folgenfortschritt und Pausenstand mit Simkl, MDBList und MyAnimeList (MAL) ab. Der Abgleich ist zweiseitig: Nova liest von genau einer Importquelle und sendet lokale Änderungen an die Importquelle und optional an weitere Ziele.

Der Nutzer entscheidet:

- ob Tracking überhaupt läuft (Standard: aus),
- welche verbundenen Konten es gibt,
- welche eine Simkl-/MDBList-Quelle importiert,
- ob Anime über MAL oder über Simkl/MDBList laufen,
- ob zusätzlich parallel an weitere Dienste gesendet wird (Standard: aus).

## 2. Umfang

### In der ersten Fassung

- Gesehen/Ungesehen für Filme, Serien und Anime.
- Folgenfortschritt (Staffel/Folge und Anime-Zählung).
- Listenstatus, wo der Dienst ihn kennt: Simkl und MAL. MDBList hat keinen vergleichbaren Status.
- Pausenstand in Prozent für Simkl und MDBList; nicht für MAL.
- Import von genau einer Quelle je Bereich.
- Versand an die Importquelle und optionale parallele Einweg-Ziele.
- Manuelles Markieren, „bis hierher“, ganze Staffel und Abspielen im Player.
- Warteschlange, Wiederholung, Offline-Betrieb, Konfliktanzeige, Abgleichbericht.
- Wiederverwendung der vorhandenen Metadaten- und ID-Auflösung.

### Nicht in der ersten Fassung

- Bewertungen, Kommentare, Start-/Enddaten, Rewatch-Zähler, Notizen.
- Merkliste/Favoriten, Sammlung und eigene Listen als Tracking-Daten.
- Anlegen neuer lokaler Titel aus Remote-Daten.
- Globale Titelsuche oder Katalog-Crawl für den Abgleich.
- Hintergrundabgleich ohne verbundenes Konto oder bei ausgeschaltetem Tracking.
- Sicherung von Bindungen, Warteschlange oder Tokens.

## 3. Begriffe

- **Import:** Dienst → Nova.
- **Versand:** Nova → Dienst.
- **Importquelle:** Der eine Dienst, der für einen Bereich nach Nova liefert. Die Importquelle ist immer auch ein Versandziel.
- **Paralleles Ziel:** Ein zusätzlicher Dienst, der nur Meldungen erhält. Er liefert nie Daten nach Nova und kann den Import nicht ändern.
- **Bereich:** `VIDEO` für Filme und Serien, `ANIME` für Anime.
- **Bindung:** Zuordnung eines lokalen Titels zu einem Remote-Titel eines Dienstes. Anime können je Dienst mehrere Remote-Einträge haben, weil Staffeln auf verschiedene MAL-Einträge verteilt sein können.
- **Basis:** Der zuletzt abgeglichene Stand. Basis, lokal und remote bilden den Drei-Stände-Abgleich.
- **Pausenstand:** Prozentwert innerhalb einer Folge oder eines Films. Er wird nie als Millisekunde gespeichert oder geraten.

## 4. Entscheidungen

### 4.1 Schalter

- Tracking ist standardmäßig aus.
- Bei aus: keine Tracking-Anfrage, kein Tracking-Job, keine Zuordnung nur für Tracking, keine neuen Warteschlangeneinträge. Bestehende Einträge bleiben liegen und werden nicht gesendet.
- Skip und Metadaten laufen weiter nach ihren eigenen Einstellungen.
- Metadaten-Auflösung ist aktiv, wenn externe Metadaten, Skip-Dienste oder Tracking mit mindestens einem verbundenen Konto sie brauchen.
- Der Hauptschalter ist in den Einstellungen immer sichtbar. Konten und Auswahl erscheinen erst, wenn Tracking an ist.

### 4.2 Auswahlregeln

- Importquelle für `VIDEO` ist genau ein verbundenes Konto aus Simkl und MDBList. Sind beide verbunden, muss der Nutzer eines wählen. Ist nur eines verbunden, gilt es automatisch als Importquelle. MAL ist hier nie wählbar.
- Anime laufen entweder über MAL oder über dieselbe Simkl-/MDBList-Importquelle.
  - Über MAL: Import und normaler Versand gehen an MAL. Die Simkl-/MDBList-Quelle bleibt für Filme und Serien zuständig. Ist MAL nicht verbunden, bleibt Anime in diesem Modus ohne Import; kein stiller Wechsel zu Simkl/MDBList.
  - Über Simkl/MDBList: Anime nutzen die Simkl-/MDBList-Importquelle.
- Ein Bereich ohne Importquelle wird nicht abgeglichen. Es gibt keine parallelen Ziele ohne Basisquelle.
- Parallele Ziele:
  - eigener Schalter, Standard aus,
  - nur verbundene Dienste wählbar,
  - MAL nur für Anime,
  - ein Ziel kann für Anime parallel sein, obwohl es für Filme und Serien Importquelle ist,
  - Ziele werden nie als Import gelesen und nicht in den Import gemischt,
  - Fehler und Wiederholungen werden je Ziel getrennt geführt,
  - ein Fehler bei einem Ziel blockiert weder die Importquelle noch andere Ziele.

### 4.3 Eigene Konten

- Simkl, MDBList und MAL werden mit eigenen Konten des Nutzers verbunden. Es gibt keine geteilten Konten.
- MDBList-Tracking nutzt ausschließlich einen eigenen Tracking-Zugang:
  - OAuth-Gerätecode oder eigener API-Schlüssel, gespeichert in eigenen Tracking-Feldern,
  - niemals den eingebauten Schlüssel (`EmbeddedSecrets.mdbListKey`),
  - niemals den Metadaten-Schlüssel `settings.mdbListKey` als stillen Rückfall,
  - vorhandenes eigenes Metadaten-OAuth nur nach ausdrücklicher Aktion „Für Tracking übernehmen“.
- Die bestehende Metadaten-Funktion `NovaApp.mdbListAuth()` bleibt unverändert und darf weiter den eingebauten Schlüssel für Metadaten verwenden. Tracking hat einen getrennten Zugangspfad ohne diesen Rückfall.
- Konten und Tokens gehören zum Profil. Zwei Profile mischen weder Tokens noch Bindungen.

### 4.4 Abgleich

- Jeder Abgleich liest die vollständige Remote-Liste. Es gibt keine Abhängigkeit von nicht dokumentierten Journal- oder Aktivitäts-Endpunkten.
- Der Abgleich läuft nur bei aktivem Tracking und Plan mit mindestens einer Importquelle.
- Er liest zuerst. Ein Push an die Importquelle oder an ein paralleles Ziel erfolgt erst nach frischem Lesen des Ziels im selben Abgleich.
- Remote-Importe werden mit Herkunft `REMOTE` gespeichert und erzeugen keine neue Meldung.
- Ein Titel ohne lokale Zuordnung wird nicht in die Bibliothek geschrieben. Er erscheint nur im Bericht.
- Remote-Importe werden nur auf bekannte lokale Folgen angewendet. Kennt Nova die Folgen-URLs noch nicht, werden die Remote-Daten zwischengespeichert und beim Öffnen der Titelseite auf die geladenen Folgen angewendet. Es gibt keinen Katalog-Crawl.
- Der Abgleich ist idempotent: Eine wiederholte Meldung oder ein abgebrochener Lauf erzeugt keinen doppelten Fortschritt.

## 5. Geprüfte Annahmen

Geprüft am 22.12.2026 an der öffentlichen Dokumentation und am vorhandenen Code. Nicht mit echten Konten geprüft; siehe Abschnitt 12.

| Annahme | Ergebnis | Folge für den Plan |
| --- | --- | --- |
| Simkl nutzt `/oauth/*` | Falsch. AUTH V2 nutzt `/oauth2/*` auf `https://api.simkl.com`; Autorisierung auf `https://simkl.com/oauth2/authorize`. | Endpunkte exakt `/oauth2/device`, `/oauth2/token`, `/oauth2/revoke`. |
| Simkl-Gerätecode braucht PKCE | Nein. Gerätecode hat kein PKCE; Autorisierungscode nutzt S256. | Für Handy und TV Gerätecode verwenden; kein Autorisierungscode nötig. |
| Simkl-Scopes | `media:read`, `media:write`; ohne Scope nur Lesen. | Beide Scopes anfordern. |
| Simkl-Tokenlaufzeit | Access 7 Tage, Refresh 180 Tage, Refresh rotiert nicht. | Frühzeitig erneuern; Refresh-Token behalten. |
| Simkl-Pflichtangaben | Jede API-Anfrage braucht `client_id`, `app-name`, `app-version` als Query und einen `User-Agent`. | Provider hängt alle drei an jede Anfrage. |
| Simkl-Endpunkte | Lesen: `/sync/all-items/{movies,shows,anime}`, `/sync/playback`; Schreiben: `/sync/history`, `/sync/history/remove`, `/sync/add-to-list`, `/scrobble/start|pause|stop`. | Nur diese dokumentierten Endpunkte verwenden. |
| Simkl-Anime | Anime-Schreibweg: `anime[]` mit flachem `episodes[]` und IDs `mal/anilist/anidb/kitsu`; Scrobble singular `anime`/`show`/`movie`. | Anime absolut und flach senden; Filme/Serien mit Staffel/Folge. |
| Simkl-Limits | 10 GET/s, 1 POST/s und Tageskontingent je Nutzer; `Retry-After` beachten. | Sequenziell je Konto senden; 429 mit Wartezeit. |
| MDBList-OAuth-Pfade | Trailing Slash: `/oauth/device-authorization/`, `/oauth/token/`, `/oauth/revoke_token/`; Scope `write`; Access 30 Tage. | Vorhandene `MdbListOAuth` nutzen. |
| MDBList-Sync-Endpunkte | Dokumentiert: `/sync/watched` (Cursor, `limit<=1000`, `next_cursor`), `/sync/playback`, `/sync/watched/remove`; Scrobble `/v2/scrobble/start|pause|stop`. | Vollständig lesen, nicht auf Journal-Endpunkte stützen. |
| MDBList-Inkrementalendpunkte | `/sync/last_activities`, `/sync/journal`, `/sync/dropped` werden von anderen Clients genutzt, stehen aber nicht in der hier geprüften offiziellen Doku. | Nicht verwenden. Jeder Abgleich liest vollständig. |
| MDBList-Scrobble | v2 verlangt `app_name` und `app_version`; Folge liegt verschachtelt unter `show.season.episode`; Pause markiert nie gesehen; Stop ab 80 % markiert gesehen; 409 bei Doppelung von Stop/Watched. | Pause nur unterhalb des Nova-Schwellwerts; Stop nur bei „gesehen“; 409 nur bei Watched/Stop als Erfolg, bei Start/Pause als Fehler. |
| MDBList-Watched-Antwort | Filme unter `movies`, einzelne Folgen unter `episodes`, Serienzusammenfassungen unter `shows`/`seasons`; `pagination.next_cursor`. | Nur ausdrückliche Folgen markieren. Eine Serienzusammenfassung ohne Folgenliste markiert keine Folge. |
| MDBList-IDs | Sync akzeptiert für Filme u. a. `imdb`, `tmdb`, `mdblist`, `kitsu`; für Serien `imdb`, `tmdb`, `tvdb`, `mdblist`. MAL-ID ist kein belastbarer Sync-Schlüssel. | Anime über TVDB/TMDB/IMDb/Kitsu oder MDBList-Suche auflösen; MAL nie als Sync-ID senden. |
| MDBList-Suche nach MAL | Mediensuche unterstützt `mal` (u. a. `/mal/any/{id}`). | Die erste Fassung nutzt dafür keine zusätzliche Suche. Fehlen TVDB/TMDB/IMDb-IDs aus der vorhandenen Metadaten-Auflösung, bleibt MDBList-Anime ungebunden. Kein Raten. |
| MDBList-Limits | Frei 1000 Anfragen/Tag; 1000 Lesen/300 Schreiben je 5 Minuten; `Retry-After`. | Bericht und Backoff; keine Abfrageflut. |
| MAL-PKCE | MAL unterstützt nur `plain`, nicht S256. | `code_challenge = code_verifier`, 43–128 Zeichen. |
| MAL-Token | Access 1 Stunde, Refresh 1 Monat; kein Gerätecode. | Früh erneuern. Anmeldung über URL und manuelles Einfügen des Redirect-URL/Code. |
| MAL-Schreibmethode | Doku-Beispiel nutzt `PUT` auf `/v2/anime/{id}/my_list_status`; `PATCH` wird ebenfalls akzeptiert. | `PUT` verwenden. Test pinnt Methode und Formular. |
| MAL-Folgenfeld | Anfrage `num_watched_episodes`, Antwort `num_episodes_watched`. | Getrennte Feldnamen in Parser und Request. |
| MAL-Liste | `GET /v2/users/@me/animelist?fields=list_status&limit=1000`; `paging.next` ist absolute URL. | Alle Seiten folgen. |
| MAL-Limits | Nicht dokumentiert. | Höchstens 1 Anfrage/s; 429/403 mit Backoff. |
| MDBList-Rückfall im Code | `NovaApp.mdbListAuth()` fällt auf eigenen Schlüssel und dann auf `EmbeddedSecrets.mdbListKey` zurück. | Für Tracking eigener Zugangspfad; Test sichert fehlenden Rückfall. |
| Metadaten-Schranke | `Settings.metadataServicesEnabled` prüft nur externe Metadaten und Skip. | Tracking mit Konto ergänzen; bei Tracking aus bleibt die Schranke unverändert. |
| ID-Modell | `ExternalIds` hat IMDb, TMDB, Trakt, TVDB, MAL, MDBList; Kitsu fehlt. | Kitsu ergänzen und in `MdbListClient` parsen. |
| Anime-Nummerierung | `AnimeEpisodeMapper` liefert MAL-Eintrag und absolute MAL-Folge, inklusive Regeln für geteilte Staffeln. `SkipEpisodeMapper` ordnet absolute Folgen TMDB/TVDB zu. | Beide vorhandenen Mapper werden für Tracking genutzt. Keine zweite Zuordnung. |
| Player-Haken | `onPlaybackStarted`, `onPlayingChanged`, `onEnded`, `onProgressFinal` existieren; Fortschritt wird alle 4 s gespeichert. | Nur wenige Tracking-Ereignisse senden, nicht bei jedem 4-s-Speichern. |

## 6. Dienste

### 6.1 Simkl

- **Basis:** `https://api.simkl.com`; Doku unter `api.simkl.org`.
- **Anmeldung:** Gerätecode für Handy und TV:
  - Start `POST https://api.simkl.com/oauth2/device`
  - Token `POST https://api.simkl.com/oauth2/token`
  - Widerruf `POST https://api.simkl.com/oauth2/revoke`
  - Scopes `media:read media:write`.
  - Jede API-Anfrage: `client_id`, `app-name`, `app-version` als Query und `User-Agent`; mit Bearer-Token.
- **Lesen:** `/sync/all-items/movies`, `/sync/all-items/shows`, `/sync/all-items/anime`, `/sync/playback`.
- **Schreiben:**
  - Gesehen: `/sync/history` mit `movies[]`, `shows[]` oder `anime[]`.
  - Entfernen: `/sync/history/remove`.
  - Status: `/sync/add-to-list`.
  - Scrobble: `/scrobble/start`, `/scrobble/pause`, `/scrobble/stop`; singular `movie`, `show` oder `anime`; Anime mit `episode`.
- **Anime:** Anime-Typ, MAL-ID bevorzugt, absolute Folge flach. Bestehende Regeln aus `AnimeEpisodeMapper`.
- **Pausenstand:** `/sync/playback` und Scrobble.
- **Fehler:** 409 bei doppeltem Scrobble = Erfolg; 429 mit `Retry-After`.

### 6.2 MDBList

- **Basis:** `https://api.mdblist.com`.
- **Eigener Zugang:** OAuth-Gerätecode mit Scope `write` (Access 30 Tage) oder eigener API-Schlüssel (`?apikey=`).
- **Lesen:**
  - `GET /sync/watched?limit=1000` und alle Folgeseiten über `cursor`/`next_cursor`.
  - `GET /sync/playback`.
- **Schreiben:**
  - Gesehen: `POST /sync/watched`.
  - Entfernen: `POST /sync/watched/remove`.
  - Scrobble v2: `POST /v2/scrobble/start|pause|stop`, `app_name=Nova`, `app_version=<Version>`;
    - Film: `{"movie":{"ids":{...}},"progress":P}`
    - Folge: `{"show":{"ids":{...},"season":{"number":S,"episode":{"number":E}}},"progress":P}`
- **Watched-Antwort:** getrennte Listen `movies`, `episodes`, `shows`, `seasons`. Nur ausdrückliche Film- und Folgeneinträge zählen. Eine Serienzeile allein zählt nicht als alle Folgen gesehen.
- **IDs:** Provider filtern auf akzeptierte IDs. Für Serien bevorzugt TVDB, sonst TMDB, IMDb oder MDBList. Für Filme IMDb, TMDB, MDBList, Kitsu. MAL-ID wird nie als Sync-ID gesendet.
- **Anime:** Serien über TVDB/TMDB mit gemappten Staffel-/Folgenkoordinaten aus `SkipEpisodeMapper`; Filme über Film-IDs. Ohne belastbare Zuordnung bleibt der Titel ungebunden.
- **Pausenstand:** `/sync/playback` und Scrobble.
- **Fehler:** 409 bei `Watched` oder Scrobble `stop` = Erfolg; 409 bei `start`/`pause` = Fehler. 429 mit `Retry-After`.

### 6.3 MAL

- **Basis:** `https://api.myanimelist.net/v2`.
- **Anmeldung:** Autorisierungscode mit PKCE `plain`:
  - Autorisierung: `https://myanimelist.net/v1/oauth2/authorize`
  - Token: `https://myanimelist.net/v1/oauth2/token`
  - Access 1 Stunde, Refresh 1 Monat.
  - Kein Gerätecode, kein S256. Öffentlicher Client ohne eingebettetes Secret; `client_secret` bleibt leer. Das ist mit einem echten Entwicklerkonto zu bestätigen.
- **Anmeldung auf TV/Handy:** Nova zeigt die Autorisierungs-URL. Der Code-Verifier bleibt in der App. Nutzer meldet sich im Browser an und fügt die finale Redirect-URL zurück in Nova ein. Nova prüft `state` und tauscht den Code. Kein Deep-Link, kein lokaler Server.
- **Lesen:** `GET /users/@me/animelist?fields=list_status&limit=1000`; alle `paging.next`-Seiten.
- **Schreiben:**
  - Status/Folgen: `PUT /anime/{id}/my_list_status`, form-encoded, Anfragefeld `num_watched_episodes`.
  - Antwortfeld `num_episodes_watched`.
  - Entfernen: `DELETE /anime/{id}/my_list_status`.
- **Status:** `watching`, `completed`, `on_hold`, `dropped`, `plan_to_watch`.
- **Zählung:** MAL kennt nur eine Folgeanzahl, keine Lücken. Import erzeugt die Folgen 1..N. Beim Versand wird der höchste lückenlose Anfang 1..K gesendet; ein lokales „Ungesehen“ mitten in der Liste senkt den MAL-Stand entsprechend.
- **Kein Pausenstand.**
- **Nur Anime.** Nicht-Anime wird nie an MAL gesendet.

## 7. Datenmodell

Novas Tabellen `progress` und `watchlist` bleiben die lokale Wahrheit für die Oberfläche.

| Tabelle | Inhalt |
| --- | --- |
| `tracking_bindings` | Profil, lokaler Titel, Dienst, Bucket (`title` oder `mal:<id>`), Remote-ID, manuell/automatisch, Nummerierung, Titel, Zeitpunkt |
| `tracking_remote` | Zwischengespeicherter Remote-Stand je Profil und Dienst, damit Titelseiten ohne neue Netzabfrage importieren können |
| `tracking_baselines` | Drei-Stände-Basis je Profil, Titel, Dienst und Bucket als JSON |
| `tracking_resumes` | Remote-Pausenstand je Profil, lokaler Folgen-URL und Dienst in Prozent; `consumed` |
| `tracking_outbox` | Lokale Versandabsichten mit Ziel, Zustand, Versuchen, nächstem Versuch, Fehler; eine Pausenabsicht je Folge und Ziel wird zusammengefasst |
| `tracking_conflicts` | Offene Konflikte mit lokalem und Remote-Wert |
| `tracking_sync_state` | Letzter Erfolg, letzter Fehler und Bericht je Profil und Dienst |
| DataStore | Schalter, Auswahl, Tokens und eigene MDBList-Schlüssel je Profil; Tokens nie in Logs oder Sicherung |

Regeln:

- **Migration:** Datenbankversion 5 mit Migration 4→5. Bestehende Tabellen und Daten bleiben unverändert.
- **Bindung pro Remote-Titel:** `title` für Filme/Serien und MDBList-Anime; `mal:<id>` für MAL und Simkl-Anime, weil eine Quellstaffel auf verschiedene MAL-Einträge zeigen kann.
- **Keine stillen Remote-Titel:** `tracking_remote` erzeugt keine Einträge in `progress` oder `watchlist`.
- **Herkunft:** Jeder Schreibvorgang in `LibraryStore` trägt `MANUAL`, `PLAYBACK` oder `REMOTE`. Nur `MANUAL` und Player-Ereignisse erzeugen Outbox-Einträge; `REMOTE` nie.
- **Pausenstand:** Prozent als Zahl 0..100. Beim Abspielen wird er nur angewendet, wenn kein lokaler unfertiger Fortschritt für die Folge existiert.
- **Profilwechsel:** Bindungen, Basis, Outbox, Berichte und Tokens sind je Profil getrennt.
- **Abmelden:** löscht Tokens, Remote-Zwischenspeicher, Basis und offene Meldungen des Dienstes für das Profil. Lokaler Fortschritt bleibt.

## 8. Abgleichsregeln

### 8.1 Drei-Stände-Abgleich der Importquelle

Je Bindung, Folge und Feld werden Basis, lokal und remote verglichen.

**Gesehen:**

- lokal = remote: keine Änderung.
- nur lokal geändert: lokal gilt, Versand vorbereiten.
- nur remote geändert: remote gilt, lokal mit Herkunft `REMOTE` anwenden.
- beide geändert und gleich: Basis aktualisieren.
- beide geändert und verschieden: lokal bleibt, Konflikt speichern, nichts senden und Basis für dieses Feld nicht aktualisieren, bis der Nutzer entscheidet.

**Pausenstand:**

- Fehlt ein Wert, gilt „kein Pausenstand“.
- Unterschiede bis einschließlich 2 Prozentpunkte gelten als gleich.
- Sonst wie bei „Gesehen“.
- Ein lokales Ende oder eine gesehene Folge entfernt den Pausenstand lokal; der Gesehen-Versand deckt das Remote ab.

**Listenstatus:**

- Wie „Gesehen“; verschiedene Änderungen seit der Basis ergeben einen Konflikt.

**Konfliktauflösung:**

- „Lokal“: Versand vorbereiten, Basis nach Erfolg auf lokal setzen.
- „Remote“: Remote-Wert lokal mit Herkunft `REMOTE` anwenden, Basis auf remote setzen.
- Ein Konflikt wird nicht erneut angelegt, solange er offen ist.

**Wichtig:** Remote-Import ist kein Beweis für „alles gesehen“. Status `completed` allein markiert keine Folge. Nur ausdrückliche Folgen- oder Zähldaten zählen.

### 8.2 Parallele Ziele

- Ein paralleles Ziel wird im selben Abgleich gelesen, aber nie importiert.
- Für jede Folge und jedes Feld:
  - Ziel = lokal: nichts senden, Basis aktualisieren.
  - Ziel = Basis und lokal anders: lokale Änderung senden.
  - Ziel seit Basis anders und nicht = lokal: Konflikt im Bericht, Ziel nicht überschreiben.
- Nach erfolgreichem Versand wird die Basis auf den gesendeten Stand gesetzt. Bei Fehler bleibt die alte Basis; der nächste Lauf sendet idempotent erneut.
- Ein Fehler bei einem Ziel ändert weder die Importquelle noch andere Ziele.

### 8.3 Ablauf eines Abgleichs

1. Einstellungen und Plan laden. Ohne aktive Importquelle abbrechen.
2. Ziel-Dienste bestimmen: Importquellen und aktive parallele Ziele.
3. Für jeden Dienst Zugang holen und vollständigen Remote-Stand lesen. Fehler je Dienst sammeln. Bei 401 einmal Token erneuern. Schlägt das Lesen der Importquelle fehl, wird für sie in diesem Lauf nicht geschrieben.
4. Remote-Stände in `tracking_remote` speichern.
5. Für die Importquelle: bekannte lokale Fortschritte über den Resolver zuordnen, `TrackingMerge` anwenden, Remote-Änderungen mit Herkunft `REMOTE` schreiben, Basis speichern, Konflikte speichern. Lokale Änderungen, die noch nicht in der Outbox stehen, als Absichten vormerken.
6. Für parallele Ziele: `TrackingMerge.mergeTarget` je Bindung anwenden und sichere Versandbefehle bilden.
7. Outbox je Dienst sequenziell abarbeiten. Zuerst sichere Ziel-Leseergebnisse aus Schritt 3/6 verwenden. Befehle mit Konflikt oder fehlender Zuordnung nicht senden.
8. Ergebnisse, Fehler und Zähler in Bericht speichern.

### 8.4 Wiederholung und Fehler

- Netzfehler, Timeout und 5xx: erneut mit wachsender Pause (1 min, 2 min, … höchstens 6 h), Zustand bleibt offen.
- 401: einmal Token erneuern und erneut versuchen; danach Anmeldung als fehlerhaft melden.
- 429: `Retry-After` abwarten; kein sofortiger neuer Versuch.
- 409 bei Scrobble/Watched: als Erfolg behandeln.
- 400/404: sachlicher Fehler, nicht endlos wiederholen; als „nicht zugeordnet/ungültig“ im Bericht.
- Fehlende ID oder unklare Nummerierung: Eintrag bleibt liegen und wird als „Zuordnung fehlt“ gemeldet. Er wird nach manuellem Binden oder neuer Metadaten-Auflösung erneut versucht.
- Ausgeschaltetes Tracking: kein Lauf, keine Wiederholung, kein Versand. Offene Einträge bleiben.

## 9. Zuordnung und Nummerierung

### 9.1 Wiederverwendung

- `MetadataService`, `MetadataResolver`, `MetadataStore` und `MetadataMatcher` liefern die IDs. Es gibt keine zweite Titelsuche.
- Auflösung startet nur bei Bedarf: beim Abspielen, beim manuellen Markieren, beim Öffnen der Titelseite mit Tracking oder beim manuellen Binden.
- `AnimeEpisodeMapper.map` liefert MAL-Eintrag und absolute MAL-Folge.
- `AnimeEpisodeMapper.absoluteEpisode` und `SkipEpisodeMapper.map` liefern TMDB/TVDB-Staffel und -Folge für MDBList-Anime.
- `ExternalIds` bekommt `kitsu`; `MdbListClient` liest Kitsu aus Antworten. Keine neue Bibliothek.

### 9.2 Regeln je Dienst und Typ

| Lokaler Typ | MAL | Simkl | MDBList |
| --- | --- | --- | --- |
| Film | nicht unterstützt | Film-IDs, Film-Schlüssel | Film-IDs, Film-Schlüssel |
| Serie | nicht unterstützt | TVDB/TMDB/IMDb, Staffel/Folge | TVDB/TMDB/IMDb, Staffel/Folge |
| Anime-Serie | gemappter MAL-Eintrag, MAL-Folge | gemappter MAL-Eintrag, absolute Folge, `anime[]` | TVDB oder TMDB plus gemappte Staffel/Folge |
| Anime-Film | MAL-Eintrag als 1-Folgen-Anime, falls MAL-ID | Film-IDs | Film-IDs |

- **Automatisch:** nur bei exakter Kennung und passendem Typ. Titelähnlichkeit allein bindet nie automatisch.
- **Manuell:** Suche beim Dienst, Auswahl durch den Nutzer, Bindung `manual = true`. Sie wird nie automatisch überschrieben.
- **Unklar:** Specials (`season = 0`, `number > 0`), fehlende MAL-/TVDB-/TMDB-Mappings, OVAs ohne klaren Eintrag und unbekannte Nummern bleiben ungebunden und erscheinen im Bericht.
- **MAL-Zählung:** nur lückenloser Anfang zählt. Siehe Abschnitt 6.3.
- **MDBList-Anime:** MDBList wird als Serie angesprochen. Die Kennung und die Staffel-/Folgenkoordinaten müssen aus demselben Anbieter stammen (TVDB zu TVDB, TMDB zu TMDB). Nicht mischen.

## 10. Player und Warteschlange

### 10.1 Ereignisse

- Nach `playbackStarted`: `START`.
- Bei Pause, App in den Hintergrund oder Verlassen unter dem Fertig-Schwellwert: `PAUSE` mit Prozent.
- Bei `onEnded` oder lokal fertig (über 94 %): `STOP` und „gesehen“.
- Manuelles Markieren, „bis hierher“ und Staffel: `WATCH`; Entfernen einer gesehenen Folge oder eines gesehenen Titels: `UNWATCH`.
- Kein Netzwerk im Player. Der Player schreibt nur Absichten in die Outbox und stößt höchstens einen verzögerten Abgleich an.
- Ein 4-s-Fortschrittsspeichern erzeugt kein Tracking-Ereignis.

### 10.2 Outbox

- `WATCH` und `UNWATCH` werden nie zusammengefasst.
- Pro Folge und Ziel bleibt höchstens eine offene Pausen-/Start-/Stop-Absicht. Die neueste ersetzt die ältere; nach gesendetem `STOP` beginnt eine neue Folge-Absicht eine neue Zeile.
- Jede Absicht hat eine Ereignis-ID. Doppelte Ereignisse werden nicht doppelt versendet.
- Ziele werden beim Einreihen aus dem aktuellen Plan bestimmt. Wird ein Ziel entfernt, wird dessen offene Absicht beim nächsten Lauf als übersprungen markiert, nicht an einen anderen Dienst umgeleitet.
- Offline-Wiedergabe nutzt dieselbe Outbox.
- Vor dem Senden wird die Zuordnung mit dem vorhandenen Resolver ermittelt. Fehlt sie, bleibt die Absicht mit „Zuordnung fehlt“ liegen.

### 10.3 Pausenstand anwenden

- Vor dem Player-Start wird geprüft: lokaler unfertiger Fortschritt für diese Folge? Dann lokaler Millisekundenwert.
- Sonst, falls ein Remote-Pausenstand für die Folge vorliegt: `startPercent`. Nach bekannter Dauer wird einmal dorthin gesprungen, sobald der Player bereit ist und der Nutzer noch nicht selbst gesucht hat.
- Nach Übernahme wird der Pausenstand als verbraucht markiert, sobald lokaler Fortschritt gespeichert ist.

## 11. Oberfläche

- Neuer Einstellungsbereich **Tracking**:
  - Schalter „Tracking“ (Standard aus).
  - Bei aus nur Schalter und Hinweis.
  - Bei an: Kontokarten, Importquelle, Anime-Weg, Schalter „Parallel an weitere Dienste senden“ mit Zielauswahl, „Automatisch abgleichen“, „Pausenstände übertragen“, „Jetzt abgleichen“, Bericht, offene Konflikte.
  - MDBList-Hinweis: eigenes Konto nötig, eingebauter Schlüssel wird nicht verwendet.
  - Aktion „Eigenes MDBList-OAuth für Tracking übernehmen“, falls Metadaten-OAuth vorhanden.
  - Hinweis: Tokens bleiben auf dem Gerät und sind nicht in der Sicherung.
- **Anmeldung:**
  - Simkl und MDBList: Gerätecode; URL und Code sichtbar und kopierbar.
  - MAL: Autorisierungs-URL und Feld für die eingefügte Redirect-URL; der Code-Verifier bleibt intern; `state` wird geprüft. Hinweis, dass MAL keinen Pausenstand und keinen Gerätecode hat.
- **Titelseite:**
  - Trackervermerk, z. B. „Simkl: 7/12“; bei fehlender Zuordnung „Nicht zugeordnet“.
  - Knopf „Zuordnen“ öffnet die Suche des Dienstes; Binden ist manuell. Ein Tipp auf einen ungebundenen Vermerk öffnet denselben Dialog.
  - Ist Tracking aus, erscheint kein Trackervermerk und keine Suche.
  - Geladene Folgen werden mit dem zwischengespeicherten Remote-Stand abgeglichen und gesehene Folgen lokal mit Herkunft `REMOTE` gespeichert.
- **Barrierefreiheit/TV:** vorhandene Fokusringe und großen Schaltflächen verwenden; keine QR-Bibliothek ergänzen.

## 12. Nicht ohne echte Konten prüfbar

Diese Punkte bleiben Annahmen, bis ein Testkonto sie bestätigt. Der Plan kapselt sie in Providern und pinnt die dokumentierten Formen in Tests.

1. MAL-Token-Tausch mit leerem `client_secret` und PKCE `plain`.
2. MAL-TV-Anmeldung per eingefügter Redirect-URL; Methode `PUT` und Formularfeld `num_watched_episodes` im echten Konto.
3. Simkl-Gerätecode mit `client_id`, Scopes und Token-Refresh; Schreibantworten für `anime[]` und `/sync/history`.
4. MDBList-Tracking mit eigenem API-Schlüssel und mit eigenem OAuth; akzeptierte IDs für Anime-Serien; genaue Antwortform von `/sync/watched` und `/sync/playback`.
5. Rate-Limits und `Retry-After` in der Praxis.
6. Simkl- und MAL-Client-IDs sowie erlaubte Redirect-URLs in den Entwicklerportalen.

Vor einem Release mit Tracking müssen diese Punkte mit Testkonten geprüft und im Ergebnisbericht genannt werden. Ohne diese Prüfung bleibt Tracking als ungeprüft markiert; Gerätetests werden nicht als bestanden behauptet.

## 13. Abnahme

- Hauptschalter aus: keine Tracking-Anfrage, kein Worker, keine neuen Outbox-Einträge; offene Einträge bleiben erhalten.
- Auswahlregeln: beide Dienste, nur einer, MAL für Anime, MAL aus, Importquelle fehlt, nur MAL verbunden.
- Parallele Ziele: aus sendet nur an die Quelle; an sendet nur an gewählte Ziele; Ziel wird nie Import; Fehler blockiert Hauptweg nicht; Anime über MAL mit Simkl/MDBList parallel.
- MDBList-Tracking nutzt nie den eingebauten Schlüssel und nie still den Metadaten-Schlüssel.
- Drei-Stände-Abgleich: nur lokal, nur remote, beide gleich, beide verschieden, Konflikt, Konfliktauflösung, kleiner Pausenunterschied.
- Remote-Import erzeugt keine Rücksendung; Serienzusammenfassung ohne Folgen markiert keine Folge.
- Outbox: Pausen zusammenfassen, Gesehen/Ungesehen nicht zusammenfassen, Reihenfolge je Konto, Retry, 409, 401 einmal, 429, 4xx.
- Zuordnung: Filme, Serien, Anime absolut, geteilte MAL-Staffeln, MDBList TVDB/TMDB, fehlende IDs, Specials, manuelle Bindung.
- Player: Start/Pause/Stop, kein Ereignis pro 4-s-Speichern, Remote-Prozent wird nur ohne lokalen Fortschritt angewendet.
- Tokens fehlen in Logs, Diagnose, Berichten und Sicherung.
- Unit-Tests und Build laufen; Geräte- und Testkonto-Prüfung werden getrennt und ehrlich berichtet.

## 14. Quellen

- Simkl: [OAuth2](https://api.simkl.org/api-reference/oauth2-device), [Auth V2](https://api.simkl.org/auth-v2), [Anime](https://api.simkl.org/guides/anime), [Sync](https://api.simkl.org/guides/sync), [Rate Limits](https://api.simkl.org/resources/rate-limits)
- MDBList: [API](https://docs.mdblist.com/docs/api), [Authentication](https://api.mdblist.com/docs/authentication), [OpenAPI](https://raw.githubusercontent.com/linaspurinis/api.mdblist.com/master/openapi.json), [Watched-Beispiel](https://mdblist.docs.apiary.io/reference/sync/watched-history/add-or-update-watched-history)
- MAL: [Authorization](https://myanimelist.net/apiconfig/references/authorization), [API v2](https://myanimelist.net/apiconfig/references/api/v2)
- Referenzierte Clients nur zur Einordnung, nicht als Quelle für Pflichtendpunkte: [Nuvio](https://github.com/NuvioMedia/NuvioTV), [Animiru](https://github.com/animiruorg/Animiru), [Anikku](https://anikku-app.github.io/docs/guides/tracking)
