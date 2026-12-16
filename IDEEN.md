# Featureideen

Notiert am 16.12.2026. Diese Liste ist für spätere Versionen gedacht.

## Eigene Ideen

1. **Intro, Rückblick und Outro überspringen**
   Automatisch oder per Knopf an den Anfang der nächsten Szene springen.

2. **Abgleich mit Simkl und/oder MDBlist in beide Richtungen**
   Merkliste und Fortschritt zwischen Nova und dem Dienst abgleichen, in beide Richtungen.

3. **Untertitel über OpenSubtitles und ähnliche Dienste**
   Untertitel suchen und laden.

4. **Upscaler, eventuell mit Lossless Scaling**
   Filme und Serien hochskalieren, eventuell über Lossless Scaling (`lossless.dll`).

## Ideen aus anderen Apps (Code geprüft)

Geprüft am 16.12.2026 in den Quellcodes von Cloudstream, Streamflix Reborn, Sozo,
Hikari, Anikku, Animiru und stremio-core. Nach Wert sortiert.

### Hoher Wert

5. **Klare Fehlermeldung und „Andere Quelle versuchen“**
   Sozo (`source_ladder.dart`) und Hikari (`PlayerActivity.kt`) merken sich, welche
   Quelle ging, und probieren bei einem Fehler die nächste. Die Meldung sagt, ob die
   Seite fehlt, gesperrt ist oder das Netz klemmt. In Nova ohne Namen der Quelle.

6. **Logs und Diagnose in der App**
   Hikari (`Logs.kt`) und Sozo (`player_log.dart`) schreiben einen Ringpuffer mit
   Fehlern, schwärzen Tokens und Links und bieten einen Teilen-Knopf. Dazu ein
   Absturzprotokoll. Hilft bei Fehlern auf Fire TV und Handy.

7. **Untertitel online suchen und übersetzen**
   Cloudstream (`OpenSubtitlesApi.kt`, `Subdl.kt`, `SubSource.kt`) und Hikari
   (`SubtitleSites.kt`) suchen bei mehreren Diensten und sortieren nach Sprache und
   Downloads. Sozo (`subtitle_auto_translate.dart`) übersetzt Untertitel automatisch.

8. **Abgleich mit Trackern oder eigenem Konto**
   Animiru (`Simkl.kt`) und Hikari (`TrackerSync.kt`) melden gesehene Folgen ab etwa
   90 % an Simkl und andere Dienste. Streamflix (`SupabaseSettingsController.kt`)
   gleicht Merkliste und Fortschritt über ein eigenes Supabase-Konto ab.

9. **Folgen einzeln als gesehen markieren**
   Stremio (`watched_bitfield.rs`, `player.rs`) speichert gesehene Folgen kompakt und
   erlaubt „Staffel als gesehen“. Ergänzt „Weiterschauen“ und „Neue Folgen“.

10. **Kalender für kommende Folgen**
    Anikku (`UpcomingScreenModel.kt`) und Animiru (`UpcomingViewModel.kt`) zeigen einen
    Monatskalender mit den nächsten erwarteten Folgen aus der Merkliste.

11. **Gespeicherte Suchen**
    Anikku (`FeedSavedSearchRepositoryImpl.kt`) speichert Suchtext und Filter und zeigt
    neue Treffer als eigenen Bereich.

12. **Bessere Übersicht bei neuen Folgen**
    Anikku (`UpdatesScreenModel.kt`, `LibraryUpdateErrorScreenModel.kt`) gruppiert neue
    Folgen nach Tag und Titel und zeigt fehlgeschlagene Prüfungen auf einer eigenen
    Seite mit Fehlerart.

### Mittlerer Wert

13. **Mehr Player-Optionen**
    Cloudstream (`SettingsPlayerScreen.kt`) und Sozo (`external_player.dart`) bieten
    Geschwindigkeit, Untertitel-Versatz und Übergabe an einen externen Player. Sozo
    warnt, wenn der externe Player nötige Kopfzeilen nicht senden kann.

14. **Intro/Outro-Skip mit Zeiten**
    Sozo (`aniskip_service.dart`) holt Zeiten von AniSkip für Anime und zeigt einen
    Knopf, automatisches Springen ist abschaltbar. Cloudstream (`SkipAPI.kt`,
    `AnimeSkip.kt`) kennt Intro, Rückblick, Outro und Vorschau.

15. **Bessere Sicherung**
    Sozo (`backup_service.dart`) und Hikari (`BackupManager.kt`) sichern versioniert
    auch Einstellungen und führen beim Einlesen zusammen, statt zu überschreiben.
    Cloudstream (`BackupWorkManager.kt`) kann regelmäßig im Hintergrund sichern.

16. **DNS-over-HTTPS mit Test-Knopf**
    Hikari (`DohDns.kt`) und Cloudstream (`DohProviders.kt`) fragen zuerst das System
    und weichen bei Fehlern auf DoH aus. Der Nutzer wählt den Anbieter und testet ihn.

17. **Stimmsuche**
    Sozo (`voice_search_button.dart`) diktiert in das Suchfeld und ist über die
    Suchtaste der Fernbedienung erreichbar.

18. **Deep Links**
    Animiru (`DeepLinkViewModel.kt`) und Stremio (`deep_links/mod.rs`) öffnen Titel
    oder Folgen direkt aus einem Link und fallen sonst auf die Suche zurück.

19. **Suchverlauf und lokale Vorschläge**
    Stremio (`local_search.rs`, `update_search_history.rs`) merkt sich Suchverlauf und
    schlägt lokal passende Titel vor.

20. **Benachrichtigungen mit „nicht mehr zeigen“**
    Stremio (`update_notifications.rs`, `notifications_bucket.rs`) merkt sich
    gelesene und ausgeblendete Hinweise.

### Hoher Aufwand oder unpassend

21. **Offline-Downloads**
    Cloudstream (`DownloadQueueManager.kt`) und Hikari (`DownloadEngine.kt`) laden mit
    Warteschlange, Pause, Fortsetzen und HLS. Großer Aufwand, viel Speicher und Rechte.

22. **Chromecast**
    Sozo (`cast_controller.dart`) sendet über einen kleinen Proxy auf dem Handy, weil
    der Fernseher die nötigen Kopfzeilen nicht senden kann. Aufwand hoch.

23. **Upscaling per Shader (Anime4K)**
    Sozo (`shader_presets.dart`) nutzt Schärfe-, Entrausch- und Entblur-Stufen. Das
    geht nur mit dem mpv-Player, nicht mit Media3.

24. **Einträge zusammenführen und umziehen**
    Anikku (`MergedSource.kt`, `MigrationListScreenModel.kt`) führt gleiche Titel aus
    mehreren Quellen zusammen und zieht viele Einträge auf einmal um. Aufwand hoch.

25. **Kopfzeilen und lokaler Proxy für Quellen**
    Sozo (`local_hls_proxy.dart`) und Hikari (`PlayerActivity.kt`) senden Kopfzeilen
    der Quelle mit und probieren Varianten durch. Technisch, aber nützlich bei
    geschützten Videos.

26. **Erweiterungen und Addons**
    Cloudstream, Hikari und Stremio (`manifest.rs`) laden Quellen als Plugins. Das
    widerspricht Novas festen Quellen und der Regel, keine Quelle zu zeigen.

27. **Trailer-Shorts, Watch Party, Kommentare, Streaks**
    Sozo bietet das, braucht aber einen eigenen Server und passt wenig zu Nova.

## Zweiter Code-Durchgang: neue Funde

Diese Ideen stammen aus dem Code, nicht aus den READMEs. Geprüft am 16.12.2026.

### Hoher Wert

28. **Filler-Folgen erkennen und überspringen**
    Cloudstream (`utils/FillerEpisodeCheck.kt`) lädt eine lokale Anime-Datenbank und
    ordnet sie über externe IDs oder den normalisierten Titel zu. Filler-Folgen werden
    in der Episodenliste markiert und beim „Weiterspielen“ oder Autoplay übersprungen.

29. **Gesperrte Seiten automatisch laden**
    Cloudstream (`network/CloudflareKiller.kt`, `network/DdosGuardKiller.kt`) lädt die
    Seite bei 403/503 in einem unsichtbaren Browser, übernimmt die frischen Cookies
    und den User-Agent und wiederholt die Anfrage. Fällt weg für Nova: ohne Namen der
    Quelle in der Fehlermeldung.

30. **Dialoge lauter, Action leiser (Nachtmodus)**
    Cloudstream (`ui/player/DynamicRangeCompressor.kt`) baut einen Media3-Audiofilter:
    Schwelle −24 dB, Verhältnis 8:1, Attack 5 ms, Release 400 ms, +12 dB Ausgleich.
    Abschaltbar, setzt bei Sprüngen zurück, damit nichts knackt. Passt direkt zu
    Novas Media3-Player.

31. **Suchtreffer nach Relevanz ordnen und falsche Seiten erkennen**
    Sozo (`search_relevance.dart`) bewertet Titel gegen die Anfrage (exakt, Präfix,
    enthält, Wortteil), löscht aber keine Treffer. Liefert eine Quelle viele Zeilen,
    von denen keine zur Anfrage passt, gilt die Seite als „Startseite statt Suche“ und
    wird verworfen. Hikari (`TitleMatch.kt`) verlangt passendes Jahr und Typ und
    lehnt reine Texttreffer bei kurzen Einzelwörtern ab.

32. **Detailseite sofort aus letztem Stand zeigen**
    Hikari (`DetailSnapshotCache.kt`) hält die letzte Detailansicht für 12 Titel im
    Speicher und 30 auf der Platte, 6 h gültig, Schlüssel mit Einstellungs-Fingerabdruck.
    Erst erscheint der alte Stand, dann überschreibt frische Antwort jeden Bereich.

33. **Player-Gesten und mehr als 100 % (Handy)**
    Cloudstream (`PlayerGestureHelper.kt`) macht Doppeltipp links/rechts zum Spulen,
    Halten für 2× Tempo, senkrechtes Wischen für Lautstärke und Helligkeit, Pinch für
    Zoom. Über 100 % Lautstärke per `LoudnessEnhancer`, Helligkeit per hellem Overlay.

34. **Bild-in-Bild ohne Absturz**
    Cloudstream (`PlayerPipHelper.kt`) prüft die Freigabe per `AppOpsManager`, startet
    PiP ab Android 12 beim Verlassen automatisch, begrenzt das Seitenverhältnis auf
    0,418–2,39 (sonst wirft Android eine Ausnahme) und legt Fernbedienungs-Aktionen
    für Nur-Ton, Pause und +30 s an.

35. **Lange Episodenlisten in Blöcke teilen**
    Cloudstream (`ResultViewModel2.kt`) macht ab etwa 30 Folgen Bereiche „1–20“,
    „21–40“ usw. Beim Öffnen wird der Block mit der zuletzt gesehenen Folge gewählt,
    fehlt er, der nächstliegende. Hält die Detailseite auf dem TV kurz.

36. **Vorschaubilder in der Zeitleiste (Handy)**
    Cloudstream (`PreviewGenerator.kt`, `PlayerView.kt`) erzeugt beim Spulen kleine
    Bilder per `MediaMetadataRetriever`, speichert sie und überbrückt einen
    Quellenwechsel. Auf dem TV wegen Speicher abgeschaltet, am Handy abschaltbar.

37. **Update-Hinweis mit „Version überspringen“ und 24 h**
    Cloudstream (`InAppUpdater.kt`) merkt sich eine übersprungene Version, das manuelle
    Update bleibt möglich. Sozo (`update_checker.dart`) merkt sich „Später“ 24 h, lädt
    nur über HTTPS und prüft vor der Installation den Paketnamen der APK gegen die
    eigene App.

38. **Langsame Verbindung erkennbar anbieten**
    Hikari (`SlowNetTip.kt`) schlägt eine geduldigere Einstellung erst vor, wenn 12 s
    kein Bild kommt oder zwei Server hintereinander scheitern, und nimmt den Vorschlag
    beim ersten Bild zurück. „Jetzt nicht“ schweigt 48 h.

39. **Schutz vor kaputten Videodateien**
    Hikari (`SampleGuard.kt`) begrenzt die Größe einzelner Datenblöcke (16 MB Video,
    2 MB Ton), liest zu große Blöcke aus und verwirft sie und stillt nur eine kaputte
    Neben-Tonspur. Eine beschädigte MKV/MP4 beendet so nicht den Player.

40. **Fernbedienung: Halten und Doppeltipp**
    Hikari (`tv/TvKeys.kt`) schluckt Tastenwiederholungen, damit ein gehaltenes OK
    einen Schalter nicht mehrfach umlegt, entprellt Tipps für 350 ms, erkennt OK als
    Mitte/Enter/Ziffernblock-Enter und trennt Halten von Tippen. In Textfeldern verlässt
    hoch/runter das Feld immer, links/rechts nur bei leerem Feld.

41. **Prüfabstand pro Titel und sparsame Reihenfolge**
    Anikku (`FetchInterval.kt`, `LibraryUpdateJob.kt`) berechnet den Abstand aus dem
    Median der letzten 3–10 Upload-Abstände, begrenzt auf 1–28 Tage und verdoppelt ihn
    nach 10 Prüfungen ohne Neues. Heute fällige, angefangene und zuletzt gesehene Titel
    kommen zuerst. Pro Quelle laufen Abfragen nacheinander, bis zu 5 Quellen parallel.

42. **Nächste Folge vorbereiten und rechtzeitig anbieten**
    Sozo (`prefetch_slot.dart`, `page_upnext.dart`) holt ab 80 % nur die Auflösung der
    nächsten Folge im Hintergrund (Cache 10 min) und zeigt 2 s vor Ende eine Karte mit
    Countdown und „Jetzt spielen“, die auf dem TV sofort Fokus hat. Stremio
    (`player.rs`, `stream.rs`) wählt für die nächste Folge bevorzugt dieselbe Quelle.

### Mittlerer Wert

43. **Tonspur und Untertitel pro Folge mitnehmen**
    Stremio (`streams_item.rs`) übernimmt bei derselben Quelle den vollen Zustand,
    innerhalb derselben Quellgruppe nur eingebettete oder sprachmarkierte Spuren ohne
    Versatz, sonst nur Tempo und Player-Art.

44. **Staffeln richtig sortieren, Dub/Sub-Zeilen falten**
    Streamflix (`TvShowViewModel.kt`) liest „Staffel N“ und „Teil N“ aus dem Titel:
    nummerierte Staffeln zuerst, dann benannte und mehrteilige, Specials zuletzt.
    Hikari (`EpisodeDubSub.kt`) faltet doppelte Dub/Sub-Zeilen je Staffel+Folge und
    behält die Varianten für die Tonspurauswahl.

45. **Merkliste selbst sortieren**
    Streamflix (`FavoritesViewModel.kt`) bietet neben „Zuletzt“ und A–Z eine manuelle
    Reihenfolge. Beim Verschieben wird die ID-Liste gespeichert, entfernte Einträge
    fallen raus, neue kommen hinten dazu.

46. **Schriftgröße unabhängig vom System skalieren**
    Hikari (`UiScale.kt`) bietet 70–130 % in 10er-Schritten, speichert den Wert und
    setzt beim Aktivitäts-Kontext `fontScale` auf 1 statt die Android-Systemschrift zu
    ändern.

47. **Qualitätswahl mit Hardware-Grenze**
    Sozo (`quality_preference.dart`, `hls_variants.dart`) wählt die höchste Auflösung
    bis zum Wunsch (oder die kleinste), entfernt doppelte HLS-Stufen gleicher Höhe und
    verwechselt `BANDWIDTH` nicht mit `AVERAGE-BANDWIDTH`. Hikari (`DeviceDecode.kt`)
    begrenzt „Auto“ auf die größte Auflösung, die ein echter Hardware-Decoder kann.

48. **Virtueller Mauszeiger auf dem TV**
    Hikari (`tv/MouseMode.kt`) bewegt mit den Pfeilen einen Zeiger und schickt OK als
    Berührung, für Bildschirme, die mit Fokus schlecht bedienbar sind.

49. **Suchoperatoren in der Merkliste**
    Anikku (`SearchEngine.kt`) erlaubt `-wort` (ausschließen), `$wort` (exakt),
    `?`/`*` (Platzhalter), `"zitat"` und `genre:` direkt in der lokalen Suche.

## Konkrete Regeln für bestehende Ideen

- **Untertitel (Idee 3):** Cloudstream (`CustomSubtitleDecoderFactory.kt`,
  `PlayerSubtitleHelper.kt`) errät die Kodierung (z. B. Windows-1256), entfernt
  Werbezeilen wie „Please rate this subtitle…“ und ergänzt protokollrelative URLs.
- **Andere Quelle (Idee 5):** Sozo (`source_health_store.dart`) merkt sich ok / langsam
  / defekt für 6 h, gibt defekten Quellen nur 4 s Zeitlimit und verlängert das Limit
  bei einem Tipp des Nutzers. Ein Fehlschlag unter dem kurzen Limit erneuert den alten
  Eintrag nicht. Cloudstream (`GeneratorPlayer.kt`) startet, sobald eine Quelle die
  Prioritätsschwelle erreicht, und lädt den Rest im Hintergrund. Sozo
  (`retry_policy.dart`, `playback_fault.dart`) macht bei Netzabbruch 3 neue Versuche
  (2/4/8 s) auf derselben Quelle, wechselt bei Decoder-Fehlern sofort, höchstens 2
  Versuche pro Quelle und 4 pro Folge. Der Wechsel behält die Position
  (`alternate_source_service.dart`), sucht die Folge zuerst über Staffel+Nummer.
- **Folgenende (Autoplay):** Sozo (`end_of_stream.dart`) erkennt das Ende auch bei
  falscher Dauer: fertig, ≤ 2 s vor Schluss oder Playhead steht in den letzten 5 s
  trotz „spielt“ 3 s lang. Genau einmal; Zurückspulen bewaffnet neu.
- **Weiterschauen:** Cloudstream (`DataStoreHelper.kt`, `ResultViewModel2.kt`) setzt
  ≤ 1 % auf 0, ≤ 5 % auf 5 %, ignoriert Positionen unter 30 s, zeigt ab 90 % die
  nächste Folge und entfernt die letzte Folge. Sozo (`watch_progress.dart`) nimmt eine
  Folge erst nach 10 s echter Wiedergabezeit auf. Hikari (`WatchProgress.kt`) zählt eine
  Folge ab Beginn der Credits als gesehen: `min(5 min, 20 % der Laufzeit)`, mindestens
  10 s. Stremio (`library_item.rs`, `player.rs`) trägt die Folge schon beim Start des
  Streams in „Weiterschauen“ ein und speichert Fortschritt höchstens alle 180 s.
- **Als gesehen (Idee 9):** Stremio (`library_item.rs`) zieht nach dem Abhaken einer
  Folge die Weiterschauen-Position durch bereits gesehene Folgen nach vorn und leert
  sie, wenn nichts mehr offen ist; unveröffentlichte Folgen werden übersprungen.
- **Neue Folgen (Idee 12):** Stremio (`update_notifications.rs`) meldet nur Folgen mit
  `zuletzt gesehen < veröffentlicht ≤ jetzt`; scheitert die Metadaten-Abfrage, bleiben
  alte Hinweise nach derselben Regel gefiltert. Anikku (`LibraryUpdateErrorScreenModel.kt`)
  gruppiert gleiche Fehler mit Zähler und löscht einen Fehler nach erfolgreicher
  Prüfung; `LibraryUpdateNotifier.kt` bietet Aktionen „Als gesehen“ und „Öffnen“.
- **Abgleich (Idee 8):** Streamflix (`CloudSyncManager.kt`, `CloudSyncWorker.kt`)
  übernimmt pro Titel den Stand mit dem neuesten Zeitstempel als Ganzes, „ungesehen“
  bleibt möglich; Änderungen gehen in eine Warteschlange mit Netz-Bedingung.
- **Suche:** Sozo (`title_match.dart`) gewichtet Wortüberlappung mit langen Wörtern
  höher, zieht Zusatzwörter ab, vergleicht vor einem Doppelpunkt und drosselt
  Jahres-Widersprüche statt zu löschen.
- **Prüfung:** Anikku (`LibraryUpdateJob.kt`) ordnet Titel nach Fälligkeit, Start und
  letztem Ansehen und schickt Abfragen an dieselbe Quelle nacheinander.

Hinweis zu Lizenzen: Cloudstream, Sozo und Animiru stehen unter GPL-3.0. Ideen kann
man übernehmen, Code aber nicht ohne Lizenzprüfung kopieren.
