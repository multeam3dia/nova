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
   Erkenntnis aus der Recherche am 16.12.2026: Sinnvollster erster Schritt für Nova
   ist FSR 1 (EASU + RCAS) über `androidx.media3:media3-effect` als `GlEffect` mit
   `setVideoEffects`. FSR 1 ist für echtes Filmmaterial gedacht, auch für Live-Action,
   und braucht keinen nativen Code. Standardmäßig aus, per Einstellung an, weil alte
   Fire-TV-Sticks schwach sind. `lossless.dll` ist nur Frame Generation
   (Zwischenbilder), kein Upscaling. Der Android-Port braucht Vulkan 1.2 und neue
   Adreno-GPUs und ist damit für Fire TV und Android 5.1 ungeeignet.
   Erster Ausbau: Zielauflösung höchstens 1080p. FSR 1 nur laufen lassen, wenn die
   Quelle kleiner als die Ausgabe ist (z. B. 720p oder 540p auf 1080p). Bei 1080p
   auf 1080p EASU überspringen; Schärfe (RCAS) allein eventuell später als Option.
   Schärfe niedrig halten (sumi nimmt 50 %). Läuft es nicht flüssig, fällt Nova auf
   normale Skalierung zurück. 1080p hat 4-mal weniger Pixel als 4K und passt besser
   zu schwachen Fire-TV-Sticks. Eigene Messung auf dem Stick steht noch aus.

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

    **Ausbau nach Cloudstream (Notiz 18.12.2026):**
    - Echte Segmente statt nur ein Knopf: Intro, Rückblick, Opening, Ending,
      Credits, Vorschau, Mixed Opening/Ending. Mehrere Segmente pro Folge sind
      möglich. Jedes Segment springt bis `endMs`, nicht pauschal 85 s.
    - Auto-Skip mit Countdown: einstellbar, standardmäßig aus. Tippen, Taste oder
      Pause bricht ab. Ein abgelehnter Zeitstempel wird nicht noch einmal
      automatisch übersprungen.
    - Nächste Folge am Ende: Wenn die Folge fast zu Ende ist und eine nächste
      existiert, heißt der Knopf „Nächste Folge“. Passt zu Novas Autoplay.
    - Provider-Kette mit Typfilter: AniSkip (MAL, Anime/OVA) → TheIntroDB
      (TMDB/IMDb, auch Filme) → IntroDB (IMDb) → AnimeSkip (Konto, optional).
      Nur passende Titeltypen fragen. Ein Fehler bei einem Provider stoppt die
      anderen nicht.
    - Cache pro Folge, auch für leere Ergebnisse mit kurzer Frist.
    - TV-Bedienung: Knopf fokussierbar, verschwindet nach einigen Sekunden.
      Auto-Fokus vorsichtig nutzen, damit die Fernbedienung nicht überraschend
      den Fokus verliert.
    - Episodenlänge an AniSkip übergeben; kurz hinter `endMs` springen, damit die
      letzten Frames nicht sichtbar sind; `confidence` und `submission_count` von
      IntroDB auswerten; Knopftext pro Typ („Intro überspringen“, „Abspann
      überspringen“, „Nächste Folge“).
    - Generischer Rückfall wie Streamflix Reborn: Wenn MAL/IMDb fehlen, keine
      Schlüssel gesetzt sind oder kein Dienst Daten liefert, erscheint ein Knopf
      „Überspringen“ von 3 s bis 120 s. Ein Druck springt 85 s nach vorn, pro Folge
      nur einmal. Keine echte Intro-/Outro-Erkennung.
    - Nicht blind übernehmen: Cloudstream nimmt den ersten Provider mit Treffern.
      Besser sind Zusammenführen oder Auswahl nach Vertrauen. AnimeSkip braucht ein
      Konto und soll kein Zwang sein.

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
    Auswahl der Folgen siehe Idee 71.

22. **Chromecast und Fcast**
    Sozo (`cast_controller.dart`) sendet über einen kleinen Proxy auf dem Handy, weil
    der Fernseher die nötigen Kopfzeilen nicht senden kann. Aufwand hoch.
    VLC for Android als Vorbild: `RendererDelegate.kt` sucht Geräte über libvlc
    `RendererDiscoverer`, `RenderersDialog.kt` wählt das Ziel und
    `PlaybackService.renderer` setzt es. Der Stream läuft über den libvlc-Ausgang
    `modules/stream_out/chromecast` (`cast.cpp`, `chromecast_ctrl.cpp`) mit einem
    lokalen HTTP-Server (`http-port`) auf dem Handy. Der Empfänger holt den Stream
    von dort; kann er ein Format nicht abspielen, wandelt VLC ihn vorher um.
    Steuerung und Verbindung laufen über das Cast-Channel-Protokoll
    (`cast_channel.proto`). Das ist Casten, kein Bildschirm-Spiegeln. Ein
    AirServer-TV meldet sich als Chromecast-Ziel und ließ sich so aus VLC und
    Twitch ansprechen (probiert am 27.12.2026). Für Nova: Google Cast/Media3 plus
    lokaler Proxy mit den nötigen Kopfzeilen und optionaler Umwandlung. Ohne Proxy
    gehen Quellen mit Referer nicht. Noch nicht umgesetzt.

    **Recherche am 29.12.2026 (Cloudstream, Quellcode master):**
    - Cloudstream nutzt das Google-Cast-SDK (`CastOptionsProvider.kt`) mit dem
      Standard-Empfänger (`DEFAULT_MEDIA_RECEIVER_APPLICATION_ID`). Der Cast-Knopf
      sitzt auf der Detailseite (`mediaRouteButton` in `ResultFragmentPhone.kt`),
      nicht im Player; der Knopf im Player-Layout ist auskommentiert („Removed as
      it has no use anymore“).
    - `CastHelper.getMediaInfo` sendet an den Fernseher nur `link.url`, Art
      (HLS/DASH/MP4), Titel, Poster und Untertitelspuren. Kopfzeilen wie Referer
      und User-Agent gehen nicht mit. Bei aktiver Cast-Sitzung schickt ein Tipp
      auf eine Folge die Links an den Fernseher; `ControllerActivity` steuert
      Wiedergabe, ±30 s, nächste Folge und Quellenwechsel mit mehreren Links.
    - Anbieter können Casten über `hasChromecastSupport = false` abschalten
      (Standard in `MainAPI` ist `true`), weil Links mit Referer nicht auf dem
      Chromecast laufen. Für Quellen mit Kopfzeilen ist der Standard-Empfänger
      unbrauchbar.
    - DRM: offener Wunsch #3278. `CastHelper` sendet bei DRM-Links weder
      Lizenz-URL noch Lizenz-Kopfzeilen; der Standard-Empfänger kann beides
      nicht. Vorschlag dort: Empfänger `A12D4273` (Default Media Receiver with
      DRM) und `exoPlayerConfig` in `customData`.
    - Fcast: Cloudstream hat `FcastAction` (unter `actions/temp/fcast`) und
      `FcastManager`. Geräte werden per mDNS (`_fcast._tcp`, Port 46899) gefunden;
      die Aktion erscheint nur, wenn ein Fcast-Empfänger gefunden wird.
      `FcastSession` sendet `PlayMessage` mit URL, MIME-Typ, Startposition und
      Kopfzeilen (`referer`, `user-agent`, `link.headers`). Damit klappen auch
      Quellen mit Kopfzeilen.
    - Fcast ist ein offenes Protokoll von FUTO (fcast.org). Empfänger gibt es für
      Android (nativ), Linux, Windows, macOS, webOS und Tizen; der Empfänger muss
      auf dem Fernseher installiert sein. Eingebaute Chromecast-Geräte erscheinen
      nicht als Fcast-Ziel. Cloudstream kann auch selbst als Fcast-Empfänger
      auftreten.
    - **Entscheidung 29.12.2026:** Vorerst nicht in Nova einbauen. Reines
      Chromecast scheitert bei Novas Quellen zu oft an Kopfzeilen. Sinnvoll nur
      mit lokalem Proxy auf dem Handy (wie Sozo/VLC) plus Google-Cast-SDK;
      Aufwand mehrere Tage und Tests mit echtem Fernseher nötig. Fcast ist als
      Sender einfacher und kann Kopfzeilen direkt, braucht aber die
      Empfänger-App auf dem Fernseher. Falls später gewünscht: zuerst Chromecast
      mit lokalem Proxy als Hauptlösung, Fcast optional für Android-TV mit
      Empfänger-App.

23. **Upscaling per Shader (Anime4K)**
    Sozo (`shader_presets.dart`) nutzt Schärfe-, Entrausch- und Entblur-Stufen. Das
    geht nur mit dem mpv-Player, nicht mit Media3. Für Media3 gibt es eine einfachere
    Variante: Schärfe und Farbvorlagen als `GlEffect` (siehe Idee 51).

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

## Dritter Code-Durchgang: Tiefenprüfung

Geprüft am 16.12.2026 in ganzen Modulen, nicht in Stichproben: Cloudstream, Sozo,
Hikari, Anikku, Streamflix Reborn und stremio-core. Zusätzlich wurde Nova selbst
gegen die Liste geprüft (siehe Abschnitt „Abgleich mit Nova“).

### Neue Ideen

#### Hoher Wert

50. **Spulen, Puffer und Direktdateien robuster machen**
    Cloudstream (`CS3IPlayer.kt:1290-1325`, `UpdatedMatroskaExtractor.kt`) erlaubt beim
    Springen ±0,3 s Abweichung, hält 30 s Rückpuffer und macht RAM-Puffer,
    Pufferlänge und Platten-Cache (LRU) einstellbar. Eigene Extractor-Flags samt
    SeekMap lassen MKV mit Index am Dateiende und fragmentierte MP4 spulen; nach
    `STATE_READY` springt der Player erneut an die gespeicherte Position, wenn der
    erste Sprung vor dem Indexaufbau daneben lag (`1493-1505`). Passt direkt zu
    Novas Media3-Player.

51. **Schärfe und Farbvorlagen direkt in Media3**
    Hikari (`FsrUpscaler.kt`, `ColorGradeEffect.kt`, `EnhancePreset.kt`) baut
    Schärfe als Media3-`GlEffect` (`setVideoEffects`): Stärken 0,8 / 1,5 / 2,4 / 2,1,
    Zielgröße begrenzt, Schärfung auf 75 % des lokalen Kontrasts gedeckelt. Die
    Farbvorlage (Natural, Vibrant, Movie, Cinematic, Warm, Cool, Anime, Bright, eigene)
    ist ein einziger GLSL-Pass mit eigenem Pivot statt Media3-`HslAdjustment`
    (das bei HDR wirft). Damit geht auch auf Nova ohne mpv etwas.

52. **Werbeblöcke in HLS entfernen, getarnte Streams auspacken**
    Hikari (`HlsPlaylistCleaner.kt`, `PlaylistCheck.kt`) entfernt bei VOD nur Blöcke,
    die in `#EXT-X-CUE-OUT..CUE-IN` liegen, Werbewörter in der URL haben oder höchstens
    120 s lang sind und von anderer Quelle als die Hauptgruppe kommen. Nie mehr als
    35 % der Laufzeit entfernen, sonst bleibt alles. `unwrapManifestText` repariert
    BOM, Müll vor `#EXTM3U`, HTML-Fehler und fehlenden Kopf; `unwrapDisguisedMedia`
    findet MPEG-TS/fMP4 hinter gefälschten PNG/GIF/JPEG-Headern. VOD-Playlists unter
    75 s gelten als vermutliche Werbung. Der Interceptor tauscht live im OkHttp-Client.

53. **Software-Decoder als Rückfall (FFmpeg)**
    Cloudstream (`FixedNextRenderersFactory.kt`, `CS3IPlayer.kt:1136-1170`) ergänzt
    Media3 um FFmpeg-Renderer (nextlib) mit vier Modi getrennt für Bild und Ton:
    Automatisch, Hardware, Hardware→Software, Software→Hardware. Automatisch heißt:
    Ton mit FFmpeg-Rückfall, Bild am TV bewusst aus. Der Text-Renderer muss selbst
    gebaut werden, weil der von nextlib `ERROR_CODE_FAILED_RUNTIME_CHECK` wirft.
    Für Nova: Ton-Rückfall (AC3/EAC3/DTS) am Handy, am Fire TV abschaltbar.

54. **Untertitel-Stil mit Vorschau, Hörbeschreibungen entfernen, Cues glätten**
    Cloudstream (`ui/subtitles/SubtitlesFragment.kt`, `CS3IPlayer.kt:1196-1255`,
    `FullScreenPlayer.kt:514-636`) zeigt Stiländerungen in einer Live-Vorschau,
    erlaubt eigene Schriftdatei, Größe 5–60, Kontur, Hintergrund und Ausrichtung,
    und entfernt Hörbeschreibungen wie `[Klopfen]` per Regex. Cues mit gleicher
    Zeilenanker-Position werden zu einem Cue zusammengeführt, doppelte Texte fallen
    raus. Für den Versatz: pausieren, Zeile antippen (setzt exakt), ±100/±1000 ms,
    Hinweis „zu früh/zu spät“, Versatz je Folge auf 0.

55. **Untertitel automatisch synchronisieren**
    Stremio (`subtitle_alignment.rs`, `constants.rs:64-67`) vergleicht eine Signatur
    der eingebetteten Untertitel (bis 6 Spuren, 250-ms-Raster) mit externen Cues.
    Grob −30 s bis +30 s in 1-s-Schritten, dann ±750 ms fein in 250-ms-Schritten.
    Übernommen wird nur ein Vielfaches von 250 ms bis ±30 s. Schwellen: Jaccard
    ≥ 0,85 bei ≥ 30 Rastern und Vorsprung 0,05; wahlweise Enthaltung ≥ 0,90 und
    ≥ 40 Raster; Dialogstart-Erkennung ab 60 Startpunkten (IQR ≤ 1200 ms). Klappt
    der erste Untertitel nicht, bis zu 3 weitere gleicher Sprache versuchen. Der
    Abgleich selbst läuft lokal.

56. **Merkliste mit Status und Dubletten-Warnung**
    Cloudstream (`WatchType.kt`, `ResultViewModel2.kt:1000-1098`) kennt Status wie
    „Schaue gerade“, „Abgeschlossen“, „Pausiert“, „Abgebrochen“, „Geplant“ und
    Filterchips auf dem Startbildschirm. Beim Merken prüft es auf gleiche
    IMDb-/TMDb-/MAL-/AniList-ID oder gleichen normalisierten Titel mit passendem
    Jahr (Jahr darf fehlen): Dialog „Trotzdem hinzufügen / Abbrechen / Ersetzen“;
    Ersetzen übernimmt das ursprüngliche Merk-Datum. Ergänzt Novas Merkliste,
    unabhängig von der Dubletten-Entfernung in der globalen Suche.

57. **„Bis hierher gesehen“ und feste Prozentmarken**
    Cloudstream (`ResultViewModel2.kt:1396-1404, 1586-1610`) markiert alle früheren
    Staffeln und die Folgen bis zur gewählten als gesehen, erneut ausgeführt hebt es
    das wieder auf. `GeneratorPlayer.kt:1746-1840` registriert Marken als
    ExoPlayer-Messages statt bei jedem Positions-Event: 50 % (Skip-Knopf), 80 %
    (nächste Folge vorladen), 90 % (als gesehen, Weiterschauen weiter). Der
    „Folge abspielen“-Knopf zeigt die erste Folge nach der letzten mit ≥ 90 %.

58. **Qualitätsprofil je Netz (Handy)**
    Cloudstream (`QualityDataHelper.kt`, `FullScreenPlayer.kt:1453-1462`,
    `CS3IPlayer.kt:1454-1460`) hat Profile für WLAN, Mobilfunk und Download, wählt
    sie beim Start nach Netz und erlaubt getrennte Maximalauflösung für WLAN und
    Mobilfunk. Eine Quelle mit Priorität ≥ 10 startet sofort, der Rest lädt im
    Hintergrund. Für Nova reicht eine Einstellung „Auf Mobilfunk kleinste/gedeckelte
    Qualität“; am Fire TV wirkungslos.

59. **Nur-Ton im Hintergrund mit Medienbenachrichtigung**
    Cloudstream (`GeneratorPlayer.kt:300-448, 451-470`, `CS3IPlayer.kt:1052-1056,
    1441`) spielt „als Ton“ weiter, wenn die App in den Hintergrund geht.
    Benachrichtigung mit Titel/Folge, Poster (10 Versuche à 1 s), Pause, ±30 s,
    Stop (beendet den Player), Chronometer als Fortschritt. Kopfhörer ziehen pausiert.

60. **Einstellungen ohne Konto vom Handy auf den TV übertragen**
    Hikari (`pair/PairHost.kt`, `PairClient.kt`, `PairProtocol.kt`): Der TV exportiert
    die Sicherung, öffnet einen HTTP-Server auf Port 8787 (20 Ausweichports) mit
    Einmal-Code, sendet ein UDP-Beacon auf 47821 und antwortet auf `HIKARI-PAIR?<code>`.
    Das Handy im selben WLAN holt `/bundle?t=<code>`, Limit 256 MB, falscher Code 403.
    Kein Server, keine Cloud; passt zu Novas vorhandener Sicherung.
    Umgesetzt in 0.9.88 in umgekehrter Richtung: Der TV wartet mit Code und Beacon,
    das Handy sendet die Sicherung per POST.

61. **Quellen-Selbsttest in vier Stufen**
    Sozo (`provider_probe.dart`) prüft Suche → Detail → erste Folge auflösen →
    echter Abruf mit `GET Range: bytes=0-1023`, 12 s Timeout, Erfolg nur bei HTTP
    200/206. Bewusst kein `HEAD`, weil viele CDNs darauf 405 oder einen falschen
    Status liefern. Zwei Suchbegriffe nacheinander; „nichts gefunden“ ist kein Fehler.
    Ein Testlauf bestraft die Quelle nicht. Für Nova: „Quelle testen“ in Einstellungen
    oder Diagnose, Ergebnis ohne Namen der Quelle in der normalen UI.

62. **Kaputte Cover automatisch ersetzen**
    Visionflix (`ArtworkLoader.kt`, `ArtworkRepair.kt`) repariert bei leerer oder
    ungültiger URL, 404 und 401/403 bei bekannten Hosts. Parallele Versuche fürs
    selbe Bild werden zusammengefasst. Erst wird der Titel neu von der Quelle geholt,
    dann TMDB per Titel/Jahr als Cover-Fallback; nur kaputte Felder werden ersetzt.
    Ein Hintergrund-Worker repariert alle gespeicherten Einträge.

63. **Jugendschutz mit Altersfreigabe**
    Visionflix (`ParentalControlUtils.kt`, `TmdbUtils.kt:123-268, 519-610`): maximales
    Alter als Einstellung, Filter auf Listen, Suche und globaler Suche. Unbekannte
    Freigabe = ausblenden. Note über TMDB-ID, sonst Titel+Jahr; Land nach Sprache
    (de→DE), dann US/GB/DE/FR/ES/IT/PT. TV-MA = 18, R = 17, PG-13 = 13, TV-PG = 10,
    TV-Y = 0. Passt zu Novas Profilen (Kinderprofil).

#### Mittlerer Wert

64. **App- und Profil-Sperre mit PIN**
    Sozo (`pin_secrets.dart`, App-Lock-Modul) und Hikari (`AppLock.kt`, `Profiles.kt`)
    speichern die PIN als PBKDF2-HMAC-SHA256 mit 16-Byte-Salt (60.000 bzw. 120.000
    Runden, konstanter Vergleich, außerhalb des Hauptthreads). 5 Fehlversuche frei,
    dann 30 s Sperre, jeweils verdoppelt bis 1 h. Ist der Keystore nicht lesbar, wird
    die Sperre nicht still deaktiviert, sondern der Reset wischt zuerst alle
    geschützten Daten. Optional Biometrie, eigenes Passwort je Profil.

65. **Schaustatistik und Verlauf pausieren**
    Hikari (`WatchStats.kt`, `HistoryScreen.kt`) zählt gesehene Zeit je Tag und Titel,
    zeigt eine 12-Wochen-Heatmap, Tages-/Wochenserien (ein leerer heutiger Tag lässt
    die Serie ab gestern weiterzählen), Ränge von 1 h bis 1000 h (1 XP je 6 min) und
    Lieblingstitel. Im Verlauf gibt es „Verlauf pausieren“ und Löschen einzelner
    Einträge. Ergänzt „Weiterschauen“.

66. **Qualität und Format am Cover zeigen, ohne Quelle**
    Hikari (`TitleQuality.kt`, `ServerMeta.kt`, `DefaultPlayback.kt`) merkt sich die
    beste je gesehene Qualität unter `Titel|Jahr` (Fallback nur Titel, max. 2000
    Einträge): 4K > 1080p > 720p > 480p > DVD > 360p > HDR > Blu-ray > Web > HD > CAM.
    Die Angaben werden nur belegt aus Name, Details und URL gelesen (Auflösung,
    HDR/DV, HEVC/AV1/AVC, WEB-DL/Blu-ray/HDCAM, Audio, Größe). Breite zählt mit
    (`1920×800` = 1080p), „English Sub“ ist keine Tonspur, ISO-639-2/1 werden
    normalisiert; Qualitätswahl nimmt die höchste ≤ Wunsch, sonst die kleinste darüber.

67. **Scrollposition merken, Tab-Klick führt nach oben**
    Hikari (`ScrollKeeper.kt`, `PosterLoader.kt`) merkt Index, Offset und den
    Schlüssel des obersten Eintrags, wartet nach Rückkehr bis 10 s auf den Anker und
    folgt ihm 15 s (z. B. beim Nachladen). Sobald der Nutzer selbst scrollt, wird
    nicht mehr eingegriffen. Ein Tipp auf einen Tab setzt die Positionen für 3 s
    zurück. Während des Scrollens pausieren Laden und Dekodieren der Cover.

68. **Player-Tasten selbst anordnen**
    Hikari (`PlayerControls.kt`, `PlayerUiStyle.kt`) verschiebt 16 Player-Elemente
    (Favorit, PiP, Sperre, Tempo, Folgen, Quellen, Qualität, Ton, Untertitel,
    Intro-Skip usw.) auf vier Ziele: obere Leiste, unten links, unten rechts,
    ausgeblendet. Dazu Größe, Farbe, Hintergrund, Form, Deckkraft 20–100 % und
    Verschiebung ±40 dp je Element.

69. **Merkliste geteilt speichern**
    Stremio (`library_bucket.rs`, `update_library.rs:382-470`) legt die 200 Einträge
    mit jüngstem Änderungsdatum in die Datei `library_recent`, den Rest in `library`.
    Eine Änderung schreibt nur das betroffene Teil; Gleichstände am 200. Platz
    werfen niemanden willkürlich raus. Macht Merkliste und Fortschritt auf Fire TV
    und Handy schneller.

70. **Benachrichtigungen bei neuen Folgen**
    Sozo (`release_entry.dart`, `release_notifier.dart`, `notification_service.dart`)
    nutzt einen Eintrag pro Titel statt pro Folge („10–12“ wächst zu „10–13“),
    stabile FNV-1a-IDs (Dart-`hashCode` ist nicht stabil), Aktionen „Ansehen“ und
    „Als gesehen“, ab 2 Titeln eine Sammelbenachrichtigung, Poster als 2:1-Banner
    und Gruppen „Heute / Gestern / diese Woche / früher“ nach lokalem Kalendertag.
    Feed max. 60 Einträge, 30 Tage. Berechtigungsdialog-Sperre: „Später“ 3/14/30 Tage.

### Regeln und Präzisierungen für bestehende Ideen

- **Fehler und andere Quelle (5, 25):** Cloudstream (`CS3IPlayer.kt:1616-1625`) wechselt
  bei `ERROR_CODE_IO_NETWORK_CONNECTION_FAILED` nach dem ersten Bild nicht die
  Quelle, sondern ruft nur `prepare()` erneut auf und spielt den Puffer weiter; ein
  Wechsel behält Position und Untertitel. Fehlercodes werden in 5 Gruppen geordnet
  (Datei/Quelle, Netz/Fernserver, Decoder/Renderer, Format nicht unterstützt, kaputte
  Kodierung/Manifest). OkHttp-Interceptor wandelt jedes Nicht-`IOException`-`Throwable`
  in `IOException` um, sonst stürzt der OkHttp-Dispatcher ab (`RequestsHelper.kt:44-53`).
- **Quellen-Urteil (5):** Sozo (`source_failure.dart`, `source_check_service.dart`)
  sucht HTTP-Codes nur als eigenes Token (eine 404 in einer Content-ID zählt nicht)
  und kennt gone, blocked, rateLimited, unreachable, incompatible, outdated, broken.
  Todesurteil: 2 Fehler mit ≥ 10 min Abstand, ODER 3 in Folge, ODER 2× 404/410.
  blocked/rateLimited/outdated/incompatible erhöhen den Zähler nicht. Eine leere
  Antwort löscht einen Fehlerstand nicht. Bei ≥ 4 Ergebnissen und ≥ 70 %
  `unreachable` wird nichts gespeichert. Urteile verfallen nach 7 Tagen.
- **Auflösung und tote Hosts (5):** Hikari (`StreamCache.kt`, `StreamProbe.kt`,
  `PlayerHttp.kt`) cached Server-Listen 10 min (max. 40 Titel), nie Abspiel-URLs;
  ein zweiter Play-Tipp auf denselben Titel hängt sich an die laufende Extraktion
  (Anspruch verfällt nach 60 s); Hosts mit 2 Fehlschlägen in Folge bekommen 2 min
  Pause, 403/428-Hosts werden vor dem Abspielen geprüft. Der Player nutzt einen
  eigenen OkHttp-Client mit 15/20/15 s Timeouts, 40 Anfragen gesamt und 10 pro Host.
- **Quellenwechsel (5):** Hikari (`SameVideoGuard.kt`, `EpisodeMatcher.kt`,
  `ServerMemory.kt`) filtert Kandidaten über Staffel+Folge und Titelverträglichkeit
  statt Listenposition, wirft gescheiterte URLs raus und merkt sich pro Anbieter 8
  Servernamen ohne Qualitäts-Tag („1080p“): einmal gespielt → bevorzugt, einmal
  gescheitert → ans Ende. Visionflix (`WebSourceFallback.kt`): Quellen parallel mit
  9 s, Punkte 100 exakt+Jahr, 90 exakt, 75 enthält+Jahr, 60 enthält, Serverliste max.
  12 s, jeder Server max. 15 s, Quell-URLs 15 min gecacht.
- **Header-Leiter (5, 25):** Hikari (`HeaderLadder.kt`) probiert bei 401/403/405/407/
  410/428/451 sieben Varianten: Browser mit Origin/Sec-Fetch, Seiten-Referer,
  Host-Referer, ohne Referer, Player-UA (`ExoPlayerLib`), VLC-UA, eigener Web-Player.
  Die erfolgreiche Stufe wird pro Host dauerhaft gemerkt und zuerst probiert.
  Sozo (`fetch_metadata.dart`) setzt `Sec-Fetch-Dest: empty`, `Mode: cors` und ein aus
  dem Referer berechnetes `Sec-Fetch-Site`, aber nur wenn noch keiner dieser Header
  gesetzt ist. `web_page_sniff.dart` erkennt HTML an den ersten 512 Bytes und
  ignoriert den Content-Type, weil echte TS-Segmente als `text/html` kommen.
  `host_rate_limiter.dart`: nach 429 Mindestabstand 400 ms, verdoppelt bis 3 s,
  `Retry-After` (Sekunden oder HTTP-Datum) sonst 2/4/8 s, Deckel 15 s.
- **Gesperrte Seiten (29):** Sozo (`stream_cloudflare.dart`, `cf_bypass_service.dart`)
  prüft per `Range: bytes=0-16383` (max. 16 KB, 8 s): nur 403/429/503 mit
  Cloudflare-Kennung; Blockseite („you have been blocked“) wird nicht gelöst, nur
  Challenge-Seiten. Vor dem Lösen alte `cf_clearance` löschen, ganzer Cookie-Jar
  mitgeben; Cookie zählt erst, wenn der Seitentitel nicht mehr „Just a moment …“
  steht und `#challenge-running` fehlt; 600-ms-Abfrage, 30 s Timeout, eine Lösung
  pro Host. Visionflix (`WebViewResolver.kt`): Prüfung 1,5 s nach Seitenende, dann
  alle 2 s, max. 80 Runden, gesamt 120 s; Erfolg ohne Challenge-Wort und mit Inhalt
  > 1000 Zeichen oder `cf_clearance`; nach 2 leeren Runden wird der WebView sichtbar.
  Auf dem TV: Software-Ebene, D-Pad bewegt virtuellen Zeiger, OK löst per JS einen
  Mausklick aus, Zurück bricht ab, Cookies werden geteilt.
- **Player-Start (5, 38):** Sozo (`playback_readiness.dart`) gibt dem Start ein Budget
  von 25 s normal, 35 s für geschnüffelte Streams, 30 s live, 90 s Torrent, lokal
  keins; nach Engine-Wechsel neues Budget, höchstens 1 Neustart. Der Bild-Timeout
  startet erst, wenn die Spurenliste schon eine Videospur meldet; Fallback auf den
  Plattform-Player nur bei Decoder-Fehler oder Timeout. `judgeNetworkStall`:
  Wiedergabe endet vor `Dauer − 5 s` = fataler Netzfehler; Playhead > 1 s bewegt
  (auch per Rückspulen) = erholt; pausiert = unentschieden; „Cannot seek in this
  stream“ und einzelne Decoder-Paketfehler sind keine Fehler.
- **Untertitel (3):** Cloudstream (`CustomSubtitleDecoderFactory.kt`) erkennt das
  Format am Inhalt (WEBVTT auch hinter Steuerzeichen, `<?xml` → TTML, `[Script Info]`
  → SSA, `1` → SRT), errät die Kodierung (überschreibbar), entfernt BOM/Zero-Width,
  löst `{\an1..9}` in echte Ausrichtung auf und entfernt OpenSubtitles-Werbezeilen.
  Sozo (`subtitle_parser.dart`) unterscheidet Fehlerarten empty, archive, html,
  unsupportedFormat, noCues; SRT wird an Zeitzeilen normalisiert (Stunden optional,
  `,` oder `.`, Millisekunden rechts aufgefüllt: `5` = 500 ms, Endzeit ≤ Start
  überspringen, sortieren); ASS liest Spalten aus `Format:`, Text ist letztes Feld,
  Vektorzeichnungen fliegen raus; Kodierung UTF-8, sonst ≥ 60 % hohe Bytes → cp1251,
  sonst Latin-1. Cloudstream (`OpenSubtitlesApi.kt`) sperrt nach HTTP 429 für 30 s
  und fragt Anbieter parallel ab; die Listen werden rundenweise gemischt.
- **Untertitel-Versatz (13):** Visionflix (`SubtitleOffsetRenderersFactory.kt:27-73`)
  baut einen `ForwardingRenderer` um den `TextRenderer`: nur die Untertitel-Uhr wird
  verschoben, nie unter 0, Einstellung −10 s bis +10 s in 500-ms-Schritten. Läuft
  mit Media3 ohne Player-Wechsel.
- **Weiterschauen und gesehen (9, Weiterschauen):** Stremio (`constants.rs:72-74`,
  `player.rs`) zählt nur echte Wiedergabezeit (natürliches Vorwärtsspielen; Seek
  zählt nie), „gesehen“ ab 70 % (`WATCHED_THRESHOLD_COEF = 0.7`), Auto-Weiter bei
  > 90 % und nur wenn echte Wiedergabe fortschritt und `playback_failed` falsch ist.
  Nach einem Fehler bleibt der Fortschritt erhalten. `library_item.rs:111-142` setzt
  „zuletzt gesehen“ beim Abhaken auf das Veröffentlichungsdatum der Folge (nur wenn
  neuer), nicht auf die Uhrzeit des Abhakens; nur ganzer Titel = jetzt.
- **Temporäre Weiterschauen-Einträge:** Stremio (`library_item.rs:49-61, 226-246`)
  legt für gespielte Titel außerhalb der Merkliste einen Eintrag mit `removed = true,
  temp = true` an. Er erscheint in „Weiterschauen“, bleibt aber aus Merkliste,
  Neue-Folgen-Prüfung und Abgleich heraus; erst „Zur Merkliste“ setzt `temp = false`.
  Fällt der Fortschritt auf 0, verschwindet der Eintrag.
- **Folgenwechsel (42):** Stremio (`library_item.rs:144-152`) setzt die neue Folge auf
  1 ms Fortschritt, damit sie sofort in „Weiterschauen“ steht; `next_video` nimmt nur
  den unmittelbar folgenden Eintrag, eine unveröffentlichte Folge beendet das
  Auto-Weiter (kein Weiterblättern); normale Staffel → Staffel 0 ist gesperrt,
  Staffel 0 → 1 erlaubt. Visionflix (`PlayerTvFragment.kt:1260-1620`) lädt ab 60 s
  Restzeit vor, zeigt die Karte ab Restzeit ≤ max(30 s, autoplayBuffer, Standard 3 s)
  und merkt sich „Schließen“ für die Folge.
- **Neue Folgen (12):** Sozo (`follow_service.dart`, `release_worker.dart`) nimmt die
  höchste Folgennummer als Stand (nicht Zeilenanzahl oder `total`; Nummern ≤ 0
  ignorieren), senkt den Stand nie und speichert den ersten Stand nur, ohne zu melden.
  3 parallel, 12 s pro Titel, Abbruch bei Profilwechsel, ein Schreibvorgang am Ende.
  Stremio (`update_notifications.rs`) hat einen Schalter pro Titel (`no_notif`);
  Ausblenden oder Player öffnen setzt `last_watched = jetzt`, damit dieselben Folgen
  nicht wiederkommen; ohne bisherigen Stand gelten alle veröffentlichten Folgen als
  neu; Filme, Live, entfernte/temporäre Titel und feste Standardfolgen werden nicht
  geprüft; höchstens alle 6 h, 100 Titel. Cloudstream (`SubscriptionWorkManager.kt`)
  prüft alle 6 h nur mit Netz, 60 s Timeout pro Titel, vergleicht die höchste Folge
  je bevorzugtem Dub-Stand, aktualisiert Daten auch ohne Treffer und meldet nur die
  neueste Folge pro Titel.
- **Folgen-URLs (12, 44):** Anikku (`SyncChaptersWithSource.kt:77-86, 191-252`)
  übernimmt bei einer verschwundenen und mit gleicher Nummer zurückkehrenden Folge
  Gesehen- und Merkstatus und das alte Anzeigedatum, damit sie nicht als „neu“
  erscheint; Dubletten gleicher Nummer werden als gesehen markiert. Eine leere
  Folgenliste ist ein Fehler, kein „0 Folgen“.
- **Suche (19, 31):** Stremio (`local_search.rs:28-31, 116-152`) gewichtet lokale
  Vorschläge mit `exp(normalisierte IMDb-Note × 0,5) × exp(normalisierte Beliebtheit
  × 0,5)` (fehlende Werte Faktor 1), wirft Einträge ohne Namen raus und behält bei
  einem Ladefehler den alten Index. Cloudstream (`SearchViewModel.kt`) schlägt ab
  2 Zeichen nach 300 ms vor, bricht alte Such-Jobs ab und mischt die Quellen
  rundenweise (erst Platz 1 jeder Quelle, dann Platz 2 …); Verlauf: Schlüssel =
  Query-Hash, neueste zuerst. Visionflix (`TmdbUtils.kt:272-507`) bewertet Titel:
  120 exakt, 110 ohne Leerzeichen, 85 Präfix, 70 enthält, 55 Wortüberlappung ≥ 0,8;
  Jahr +20 exakt, +5 bei ±1, sonst −25, Schwelle 60; Varianten entfernen „(Jahr)“
  und Endungen wie `- sub/dub/ita/ger/de/eng/en`, NFD, `&` → `and`.
- **Cover (Serienstream/AniWorld):** Visionflix (`SerienStreamProvider.kt:595-716`)
  liest Cover in dieser Reihenfolge: `img[data-src]` → `data-srcset` →
  `source[data-srcset]` → `img[srcset]` → `img[src]`; aus srcset der erste JPEG-Eintrag.
  Abgelehnt werden `data:`, `javascript:`, `#`, `/backdrop/`, `/assets/`, `/logos/`,
  „placeholder“, „default“, `.svg`; ein Banner braucht `/backdrop/`. Bevorzugt werden
  `.show-cover-mobile picture` und `.backdrop-picture picture`.
- **Staffeln (44):** Sozo (`episode_seasons.dart:10-95`) sortiert bei ≥ 2 Staffeln und
  doppelter Folgennummer die ganze Liste nach Staffel (Specials 0 ganz hinten,
  fehlende Staffel noch danach) und Folge, nummeriert fortlaufend 1…N neu und
  behält die Originalnummer als `numberInSeason`. Ohne Kollision bleibt es; bei nur
  einer Staffel wird das Staffelfeld geleert.
- **Sicherung und Sync (8, 15):** Sozo (`history_trim.dart`, `history_sync_service.dart`)
  begrenzt den Verlauf auf 1500 Zeilen und wirft zuerst die ältesten Zeilen, die
  nicht die neueste ihres Titels sind, dann ganze Titel (älteste zuletzt gesehen zuerst).
  Ein Trim wird nie als Löschung synchronisiert, echtes Löschen mit Grabstein. Der
  Push-Wasserstand ist der höchste `watchedAt` der gesendeten Zeilen, nicht „jetzt“.
  Stremio sendet Grabsteine 365 Tage mit und holt erst alle Zeitstempel, bevor es
  plant. Visionflix (`CloudSyncManager.kt`) nimmt als Vergleich die späteste
  Nutzeraktion (`watchedAt`, `favoritedAt`, `lastEngagementAt`), die Einreihzeit nur
  bei Gleichstand; die Warteschlange lädt erst den Cloudstand und lädt nur Neuere
  hoch, Veraltete werden still gelöscht. Erster Login: Favorit = ODER, „gesehen“
  neuester Stand (auch ungesehen), Position jüngstes Engagement, Metadaten neuester
  mit Fallback auf den ältesten; 500 pro Seite, 250 pro Block. Anikku
  (`SyncManager.kt`, `MangaRestorer.kt`) macht beim Wiederherstellen nie aus
  gesehen → ungesehen, behält lokalen Fortschritt, Favorit = ODER, `sourceOrder = max`
  und `dateUpload = min`; erster Sync mit leerem Zeitstempel lädt nur hoch, leere
  Cloud ist ein Fehler.
- **Profile (Profile):** Stremio (`profile.rs:99-140`) archiviert beim Profilwechsel den
  Stand des alten Profils unter dessen ID; ein neues Profil erbt beim ersten Mal
  dessen Einstellungen. Geräteweite Felder bleiben immer am Gerät (Hardware-Decoder,
  GPU-Verarbeitung, Video-Modus, Bildwiederholrate, Audio-Passthrough, Tonversatz je
  Ausgabegerät, Layout, Absturzberichte). Defekte alte Einträge werden still durch
  Standardwerte ersetzt.
- **Cache (32):** Hikari (`MetaCache.kt`) setzt TTLs: Katalog 6 h, Titel-Meta 3 Tage,
  Folgen 12 h. Jeder Schlüssel enthält `VERSION_CODE`, `sourcesEpoch` und für Folgen
  `episodesEpoch`, damit nach App-Update oder Quellenwechsel sofort neu geladen wird.
  RAM 6 MB gesamt, 2 MB pro Eintrag, 256 Einträge; Platte 1500 Dateien; Schreiben
  über `.tmp` + Umbenennen; `data:`-Bilder über 8 KB wandern in Dateien; der
  Startseiten-Schnappschuss hält 72 h, gilt 12 min als frisch, max. 24 Dateien.
- **Update (37):** Cloudstream (`InAppUpdater.kt:100-150, 265-333`, `ApkUpdater.kt:70-200`)
  liest die Version numerisch aus dem APK-Dateinamen (Major·10⁸ + Minor·10⁴ + Patch),
  nimmt nur Releases mit APK-Asset, merkt „Überspringen“ als Node-ID (blockiert nur
  die Automatik), streamt die APK direkt in eine `PackageInstaller`-Sitzung und
  berechnet dabei einen Digest (Abweichung bricht ab; fehlt der Algorithmus im OS,
  wird der Digest ignoriert). Legacy-Installer als Rückfall, bei MIUI automatisch,
  alte APKs werden vorher gelöscht, Download per Mutex gegen Doppelstart.
- **TV-Fernbedienung (40):** Sozo (`player_page.tv.dart:44-49, 146-270`) lässt Pfeile
  bei ausgeblendeter Steuerung schrittweise spulen (10 s; ab 4 Wiederholungen in
  450 ms 30 s, ab 8 → 60 s) und springt erst 650 ms nach dem letzten Tastendruck;
  OK ist Play/Pause oder der aktive Skip-Knopf; bei sichtbarer Steuerung bewegen
  Pfeile den Fokus, nur die Zeitleiste belegt links/rechts. BACK nimmt genau eine
  Ebene (entsperren → Up-next → Panel → Spulvorgang → Overlay → verlassen) und wird
  beim Laden/Fehler nicht geschluckt. Ein Material-Slider ist auf dem TV ungeeignet
  (10 % pro Druck) → eigener Balken/Stepper. Cloudstream (`CommonActivity.kt:592-600`)
  behandelt auch `KEYCODE_ENTER` wie OK (LG Magic Remote).
- **Intro/Outro (14):** Cloudstream (`GeneratorPlayer.kt:2117-2313`) zeigt einen
  Countdown (Standard 5 s) mit sofortigem Fokus auf dem TV; Pause, Bedienung oder
  neuer Zeitstempel bricht ab und merkt den Zeitstempel als abgelehnt, bis man das
  Segment verlässt oder ≥ 1 s zurückspult; nach dem Sprung 500 ms Marge hinter das
  Segmentende; bereits gezeigte Zeitstempel werden bei Seek/Puffer nicht erneut
  gemeldet; Intro, Rückblick, Outro und Vorschau sind einzeln wählbar. Anikku
  (`PlayerViewModel.kt:2502-2620`) speichert eine eigene Intro-Länge je Merklisten-
  Titel (0 = aus); AniSkip braucht die MAL-ID (AniList per GraphQL), liefert
  `op`, `ed`, `recap`, `mixed-op` und die Folgenlänge als Parameter.
- **Nachtmodus (30):** Cloudstream (`FullScreenPlayer.kt:722-860`) hat drei Presets
  (Leicht −18 dB/+4 dB, Dialog −24/+12, Stark −30/+16) und Regler −30…0 dB /
  0…24 dB mit Vorschau-Snapshot für „Abbrechen“.
- **HLS (39, 47):** Cloudstream (`HlsPlaylistParser.kt:1285-1326`, `M3u8Helper.kt`)
  verwirft I-Frame-/Trick-Play-Varianten, verlangt für eigenständige Wiedergabe eine
  Variante ohne separate Audiogruppe, erkennt ungültige Playlists (weder Master noch
  TS-Segmente) und behandelt kleine ASCII-Antworten (< 128 Bytes) als Fehler statt
  als Videodaten.
- **TV-Reihe „Weiterschauen“:** Cloudstream (`AppContextUtils.kt:151-340`) pflegt
  Androids „Watch Next“ mit Fortschritt und Aufräumen. Nur Android TV/Google TV;
  Fire OS unterstützt `TvProvider` nicht. Deshalb kein Weg für Nova.

### Abgleich mit Nova: konkrete Lücken

Beim Lesen des Nova-Codes gefunden; noch nicht umgesetzt.

1. **Fehlertexte zeigen Quelle, Hoster und URL.** `Net.kt:141` (`HttpError` =
   `HTTP $code for $url`), angezeigt in `DetailScreen.kt:100/132` und
   `PlayerScreen.kt:171/305`; dazu `FilmoSource.kt:139` („Kein Abspiel-Token für …“)
   und `Extractors.kt:54` („Kein Stream gefunden ($hoster)“). Widerspricht der Regel
   „Quelle nie in der UI zeigen“.
2. **Kein Fehlerpfad im laufenden Player.** `PlayerScreen.kt:510-560`: kein
   `onPlayerError`, kein eigenes `LoadErrorHandlingPolicy`, kein Hosterwechsel mitten
   im Abspielen und keine Positionsübernahme. Nur vor dem Start werden Hoster der
   Reihe nach probiert (`148-172`).
3. **Tote Hoster blockieren den Start.** Die Hoster-Schleife probiert nacheinander
   mit bis zu 60 s Timeout je Anfrage (`Net.kt:35-40`), ohne Zeitlimit pro Hoster,
   ohne gemerkten guten Hoster und ohne Frühstart der ersten Quelle.
4. **Player ohne Cookies, Audio-Fokus und PiP.** `Net.kt:33` hat einen CookieJar,
   `PlayerScreen.kt:518` erstellt `DefaultHttpDataSource.Factory` aber nur mit
   User-Agent und Referer; `setAudioAttributes` fehlt; das Manifest erlaubt PiP
   (`supportsPictureInPicture="true"`), es gibt aber keinen PiP-Code.
5. **Sackgassen beim Wiederholen.** `HomeScreen.kt:478`: `ErrorBox(g.message) { }`
   („Nochmal versuchen“ hat eine leere Aktion). `DetailScreen.kt:130-133`: ein
   Fehler der Episodenliste zeigt nur Text, und ein erneuter Tipp auf dieselbe
   Staffel startet nicht neu.
6. **Update-Bereich weicht von der Regel ab.** Der graue Button wird nur bei
   `action != null` erzeugt (`UpdateSection.kt:195-210`) und fehlt damit in Idle,
   Checking und UpToDate; Fokus wird nur für „Nach Update suchen“ wiederhergestellt;
   „Erneut versuchen“ startet eine neue Prüfung statt Download/Installation;
   Release-Hinweise (`Updater.kt:25/87`) werden nie angezeigt. Bitte beim nächsten
   Update prüfen, ob der Button wirklich in allen Zuständen sichtbar sein soll.
7. **Suche ohne Job-Abbruch und Relevanz.** `HomeScreen.kt:87-107`: ein alter
   Such-Job wird nicht abgebrochen, eine späte Antwort kann neue Ergebnisse
   überschreiben. Ergebnisse werden nicht nach Relevanz sortiert oder auf die
   Anfrage geprüft; nur `SearchLogic.merge` entfernt Dubletten.
8. **Sicherung zusammengeführt, Prüfstatus noch grob.** Seit 0.9.7 führt
   `LibraryStore.importBackup` Einträge zusammen (nur neuere/neue) und sichert die
   Einstellungen mit (ohne geräteweites Layout). `NovaApp.runCheck` setzt
   `lastCheckAt` weiterhin auch, wenn alle Abrufe scheitern, und merkt sich den
   Fehler nicht (`NovaApp.kt:103-119`). Ein Film-Detail wird doppelt geladen
   (`DetailScreen.kt:119-130` + `FilmoSource.kt:105`), der 6-h-Cache wird nie im
   Hintergrund aufgefrischt.
9. **Uneinheitliche Fortschrittsschwelle.** Gespeichert wird ab 10 s
   (`LibraryLogic.kt:19`), fortgesetzt aber schon ab 5 s (`PlayerScreen.kt:181`).

Von den Ideen 1–49 sind bereits umgesetzt oder angefangen: 5 (Hoster-Schleife und
„Andere Quelle versuchen“, aber ohne Fehlerarten/Gedächtnis), 9 (umgesetzt:
automatisch gesehen ab 94 %, manuell je Folge, Staffel und „bis hierher“), 11
(Suchverlauf, keine gespeicherten Suchen), 12 (Reiter „Neue Folgen“, keine
Gruppierung/Fehler/Meldungen), 15 (JSON-Sicherung; Zusammenführen und Einstellungen
seit 0.9.7), 19 (Suchverlauf, keine lokalen Vorschläge), 24 (globale Suche führt
zusammen, kein Umziehen), 25 (Referer/UA, keine Cookies), 32 (6-h-Cache, kein
Hintergrund-Auffrischen), 37 (Signatur-/Paketprüfung, kein Überspringen), 40
(OK/Enter im Suchfeld, kein Entprellen), 42 (10-s-Countdown, kein Vorladen), 44
(Staffeln sortieren, kein Dub/Sub-Falten). Der Rest ist offen.

## Stand 0.9.7 (17.12.2026)

Umgesetzt: Abgleich-Punkt 8 (Sicherung zusammenführen, Einstellungen ohne
geräteweites Layout mitsichern), Idee 9 (Folgen einzeln und Staffel als
gesehen/ungesehen), Idee 30 (Nachtmodus für Ton), Idee 35 (Folgenblöcke bei
langen Staffeln), Idee 44 (Staffelsortierung: nummerierte, benannte, Specials
zuletzt). In Teilen umgesetzt: Idee 54 (fünf Größen, Kontur, Hintergrund,
Position; keine Live-Vorschau und kein Versatz) und Idee 57 („Bis hierher
gesehen“ über frühere Staffeln und die gewählte Folge; die 50/80/90-Marken im
Player fehlen noch). Offen bleiben Downloads (21, 71) und der Rest der Liste.

## Stand 0.9.8 (17.12.2026)

Detailseiten: Die Staffelleiste bricht auf die Bildschirmbreite um, statt seitlich
zu scrollen. Beim Öffnen liegt der Fokus auf der zuletzt gesehenen Staffel, sonst
auf Staffel 1; die Auswahl wartet auf den gespeicherten Fortschritt.

## Stand 0.9.9 (17.12.2026)

Detailseiten: Ohne „Weiterschauen“ liegt der Fokus auf der höchsten Staffel mit
einer fertig geschauten Folge, sonst wie bisher. „Meine Liste“ zeigt alle Titel
in „Weiterschauen“ ohne 30er-Limit; die Suche in der Favoritenliste ist entfernt.
Die Buchstabenleisten (#, A–Z) brechen auf die Bildschirmbreite um, statt seitlich
zu scrollen.

## Stand 0.9.10 (17.12.2026)

Update-Prüfung: Ein Fehlversuch beim App-Start (z. B. noch kein Netz) blockiert
die nächste Prüfung nicht mehr für 15 Minuten; der Zeitabstand zählt erst nach
einer erfolgreichen Antwort von GitHub. Nach einem Fehler versucht die App es
bis zu fünfmal erneut (30 s, dann verdoppelt); danach gilt wieder der normale
Abstand. Die Update-Meldung wird während einer Wiedergabe zurückgehalten und
erscheint erst nach dem Verlassen des Players. Auf TV-Geräten (Android TV / Fire TV) prüft die App alle
30 Minuten, auf dem Telefon weiter alle 6 Stunden; die Wartezeit passt sich beim
Umschalten des Layouts an.

## Stand 0.9.11 (17.12.2026)

- Suche: Der Suchtext und die Treffer bleiben nur in der aktuellen Ansicht. Beim Wechsel der Kategorie (Filme, Serien, Anime) oder des Bereichs (Beliebt, A–Z, Genre, Suche) wird das Suchfeld geleert.
- Update-Dialog: Kurze Zusammenfassung der Neuerungen, sauber dargestellt und auf kleinen Bildschirmen scrollbar. Titel und Knöpfe bleiben sichtbar.

## Stand 0.9.12 (17.12.2026)

- Genre: Die Genre-Auswahl bricht auf die Bildschirmbreite um, statt seitlich zu scrollen.
- A–Z: Der Filter „Im Verzeichnis filtern“ ist eingeklappt und öffnet sich über einen Trichter-Knopf in der Buchstabenleiste. Aktiv ist der Knopf orange; beim Wechsel von Kategorie, Bereich oder Buchstabe schließt er sich.
- Suche: Der Suchverlauf bleibt etwa ein Drittel kürzer sichtbar.

## Stand 0.9.13 (17.12.2026)

- Update-Prüfung läuft im App-Prozess weiter, auch wenn der Fire-TV-Bildschirmschoner die App pausiert; die 30-Minuten-Prüfung wird nicht mehr abgebrochen.
- Beim App-Start und bei Rückkehr in die App wird geprüft (höchstens alle 5 Minuten); Fire TV alle 30 Minuten, Telefon alle 6 Stunden, auch nach Layoutwechsel.
- Nach Fehlern: bis zu fünfmal erneut (30 s, dann verdoppelt), danach normaler Abstand.

## Stand 0.9.14 (17.12.2026)

- Beliebt: „Meistgesehen“ bleibt bei Serien und Anime aktiv; der Fokus bleibt auf „Beliebt“.
- Suche: „und“, „&“ und „and“ gelten als gleich, Umlaute und Akzente werden angeglichen. Beide Schreibweisen werden abgefragt und zusammengeführt.
- Einstellungen: In Kategorien geteilt (Wiedergabe, Allgemein, Sicherung & Updates, Diagnose & Info); nur die gewählte Kategorie wird gezeigt.

## Stand 0.9.15 (17.12.2026)

- Update-Prüfung: Schalter für automatische Suche; TV alle 5 Minuten und bei Rückkehr ohne Sperre, Handy höchstens alle 2 Minuten (auch nach Neustart).
- Update-Dialog: „Später“/„Überspringen“ nur im Dialog; alte Blocker werden beim Update zurückgesetzt. Manuelle Suche umgeht beides und zeigt das Update immer; letzte Prüfung sichtbar.
- Diagnose: Jeder automatische Check wird protokolliert.

## Stand 0.9.16 (17.12.2026)

- Wiedergabe: Gewählte Tonspur hat Vorrang vor dem Anbieter; fehlt sie überall, fragt die App vor der Wiedergabe und merkt die Wahl bis zum Ende der Wiedergabe.
- Einstellungen: Haken bei aktiven Auswahlknöpfen entfernt; „Sicherung & Updates“ ordnet Knöpfe, Quelle, Auto-Prüfung; Untertitel ganz unten.

## Stand 0.9.17 (17.12.2026)

- Start: Kategorie-Wechsel lässt den Fokus auf der Kategorie; „Beliebt“ ist nur ausgewählt. Genre startet mit dem ersten Genre, ohne „Alle Genres“.
- Genres: zwei Reihen mit „Mehr“/„Weniger“, alle bleiben erreichbar. Update-Dialog schließt beim Installationsstart und öffnet nicht erneut.

## Stand 0.9.18 (17.12.2026)

- Einstellungen (TV): nur „Laden und installieren“; die installierte Version bleibt sichtbar.
- Genres: „Mehr“ ist als gefüllter Knopf mit Pfeil hervorgehoben; beim Navigieren zu den Covern klappt die Liste zu, das gewählte Genre rutscht hoch.
- Genres: pro Profil und Kategorie stehen häufige Genres oben; gezählt wird erst nach Wahl und Navigation zu den Covern.

## Stand 0.9.19 (17.12.2026)

- „Mehr“ und Filter sind orange mit schwarzer Schrift; Filter klappt wie „Mehr“ bei den Covern zu.
- A–Z: A bis Z, dann #, dann Filter; über zwei Reihen klappt „Mehr“ ein, bei Beliebt schon über einer Reihe.
- Suchverlauf schließt, sobald die Cover angewählt werden.

## Stand 0.9.20 (17.12.2026)

- Update-Dialog (TV): Der Dialog schließt zuerst, danach startet der Installer aus der App wie über den Knopf in den Einstellungen. Fehler zeigen „Erneut versuchen“.
- Beliebt: Die Gruppenreihe füllt den Platz bis „Mehr“ mit allen Knöpfen, die passen; „Mehr“ sitzt am rechten Ende.

## Stand 0.9.21 (17.12.2026)

- „Mehr“ steht wieder direkt mit dem normalen Abstand neben dem letzten Knopf.

## Stand 0.9.22 (17.12.2026)

- Update-Dialog startet den Installer jetzt direkt mit den Fire-TV-Zusatzoptionen aus Streamflix.
- Fallback auf den Paket-Installer und Manifest-Abfrage ergänzt.

## Stand 0.9.23 (17.12.2026)

- Update: Der Installer-Start wird im Diagnose-Protokoll festgehalten, samt gewählter Aktion, Handler und Fehler.
- Player: Neuer Seitenverhältnis-Knopf in der Steuerung, wie bei Streamflix. Er wechselt zwischen 6 Modi am Handy und 3 Modi am TV.

## Stand 0.9.24 (17.12.2026)

- Einstellungen: Neuer Bereich „Speicher“ zeigt App-Daten, Cache und freien Platz. „Cache leeren“ entfernt Cover und alte Update-Dateien; Favoriten und Fortschritt bleiben.
- Alte Update-Dateien über 24 Stunden werden beim App-Start entfernt.

## Stand 0.9.25 (18.12.2026)

- Player: Autoplay speichert den Fortschritt der alten Folge unter der richtigen Folge. Der letzte Stand geht beim Verlassen nicht mehr verloren.
- Weiterschauen: Filme und Specials ohne „S0 · E1“. „Bis hierher“ auf Filmen und Specials markiert nur diese Liste.
- Neue Folgen: Die Prüfung lädt nur die neueste und neue Staffeln, ältere erst nach einem Tag wieder.
- Update: Eine Datei pro Version. Ein Download zählt erst nach der Prüfung als fertig, zwei Downloads stören sich nicht.
- Fehler und Daten: Nur eigene deutsche Meldungen erscheinen; die App-Daten zeigen auch die Datenbank, Sicherungen dürfen höchstens 5 MB groß sein.
- Fernbedienung: Ein langer Druck auf OK löst keinen Klick mehr aus und bleibt nicht hängen. Filme-A–Z merkt sich keine alten Seiten mehr.

## Stand 0.9.26 (18.12.2026)

- Metadaten: Nova ermittelt beim Abspielen IMDb-, TMDB- und MAL-IDs, ordnet Titeljahr, Typ und Folgenzahl ein und speichert das Ergebnis. Quellen sind IMDb-Vorschläge, optional TMDB (Token in den Einstellungen) und MDBList (OAuth oder API-Schlüssel).
- Metadaten: Die Zuordnung zeigt eine Vertrauensstufe, berücksichtigt Korrekturregeln und lässt sich in der Diagnose als Bericht teilen.
- Skip: Echte Segmente für Intro, Rückblick, Credits, Vorschau und Ending statt fester 85 Sekunden. Die Kette nutzt AniSkip, TheIntroDB, IntroDB und optional AnimeSkip, filtert nach Titeltyp und führt Treffer zusammen. Ein Fehler bei einem Anbieter stoppt die anderen nicht; Ergebnisse werden pro Folge zwischengespeichert.
- Player: Skip-Knopf mit passendem Text, optionaler Auto-Skip mit Countdown (Pause oder Tipp bricht ab), „Nächste Folge“ am Ende und generischer Rückfall (3–120 s, einmal 85 s pro Folge). Der Knopf ist auf dem TV fokussierbar und verschwindet nach einigen Sekunden.
- Einstellungen: Neue Bereiche für Metadaten, Skip und Diagnose mit MDBList-Anmeldung, API-Schlüsseln, Anbieterauswahl und Skip-Zeiten.

## Stand 0.9.27 (18.12.2026)

- Metadaten: Die ID-Auflösung ist genauer. Zu kurze oder unvollständige Suchvarianten werden verworfen. Sprach- und Untertitel-Angaben der Quellen gelten nicht mehr als Genres.
- Metadaten: Regie, Besetzung und Produktionsland helfen bei der Zuordnung. Mehr passende Angaben erlauben einen größeren Jahresabstand.
- Metadaten: Gleiche Ziel-IDs auf verschiedenen Seiten einer Quelle werden als Kollision erkannt. Alle betroffenen Einträge werden zur Prüfung markiert.
- Metadaten: TMDB-Treffer ohne IMDb-ID bleiben erhalten und werden als ohne IMDb erkannt gespeichert. TMDB-Antworten werden kurz zwischengespeichert.

## Stand 0.9.28 (18.12.2026)

- Genres: Die Anime-Genreliste kommt vollständig von der Suchseite; Sprach-Chips wie DUB und SUB zählen nicht mehr als Genre. Detailseiten zeigen alle Genres ohne die bisherige Begrenzung auf sechs. Serien- und Filmgenres sind vollständig.
- TV: Die Wiedergabesteuerung wie Pause, Vor- und Zurückspulen bleibt mit der Fernbedienung bedienbar, auch während der Skip-Hinweis erscheint. Der Skip-Knopf liegt in den TV-Steuerungen und nimmt den Fokus nicht mehr weg. Bei ausgeblendeten Steuerungen bleibt der Skip-Hinweis sichtbar.
- Player: Der Knopf für die nächste Folge ist aktiv, sobald eine weitere Folge vorhanden ist, und springt am Staffelende zur ersten Folge der nächsten Staffel.

## Stand 0.9.29 (18.12.2026)

- TV: Der Skip-Knopf liegt jetzt direkt im nativen TV-Steuerungslayout unten rechts, wie bei Streamflix und Cloudstream. Compose zeichnet auf dem TV nicht mehr über den Player.
- TV: Feste Fokuswege führen vom Skip-Knopf zurück zu Pause; Pause, Vor- und Zurückspulen bleiben mit der Fernbedienung erreichbar. Beim Start eines Skip-Segments erscheint die Steuerung mit Fokus auf Play/Pause. Der Skip-Knopf erscheint mit den TV-Steuerungen; Auto-Skip läuft weiter.

## Stand 0.9.30 (18.12.2026)

- TV: Die Wiedergabesteuerung bleibt mit der Fernbedienung erreichbar. Die obere Leiste ist auf dem TV nicht mehr fokussierbar, und der Fokus kehrt nach dem Ausblenden der Steuerung oder einem Fokusverlust automatisch zum Player zurück. Damit öffnet eine D-Pad-Taste das Menü wieder zuverlässiger.
- Weiterschauen: Pro Serie oder Film erscheint nur noch der neueste Eintrag. Ältere Folgen desselben Titels werden ausgeblendet; beim Entfernen verschwindet der Titel aus Weiterschauen, ohne die gesehene Historie zu löschen.
- TMDB: Der TMDB-Schlüssel ist verschlüsselt in der App eingebettet und wird automatisch genutzt. Ein eigener Token in den Einstellungen überschreibt ihn weiterhin. Der Schlüssel erscheint nicht in Fehlermeldungen oder Logs.
- Genres: Genres mit weniger als 10 Titeln werden in der Genre-Auswahl als „Sonstige“ zusammengefasst. Die Karten werden zusammengeführt; die Original-Genres bleiben intern unverändert.

## Stand 0.9.31 (18.12.2026)

- TV: Der Skip-Knopf liegt jetzt in der Mitte bei den Wiedergabeknöpfen zwischen Vorspulen und nächster Folge. Mit der Fernbedienung erreicht man ihn nur noch waagerecht; der Zeitregler wird auf dem Weg nicht mehr versehentlich verschoben.
- Anime: Neues Genre „Deutscher Ton“ für Titel mit deutschem Ton. Es nutzt die „Ger“-Liste des Anime-Katalogs und lädt wie jedes andere Genre. Eine Prüfung jeder einzelnen Tonspur wäre zu langsam.
- Serien: Titel, die es auch bei Anime gibt, werden in Beliebt, A–Z, Genre, Suche und Weiterschauen ausgeblendet. Die Anime-Titelliste wird beim ersten Öffnen einmal geladen und 30 Minuten im Speicher gehalten.

## Stand 0.9.32 (18.12.2026)

- Serien: Bei Titel- oder Alias-Treffern vergleicht der Anime-Filter zusätzlich die IMDb-IDs von Serien- und Anime-Seite. Gleiche ID blendet weiter aus, unterschiedliche ID lässt das Werk stehen (z. B. „One Piece (2023)“). Exakte Titeltreffer blenden ohne Zusatzabfrage aus; gespeicherte IMDb-IDs aus Cache und Metadaten vermeiden weitere Abfragen.
- Serien: AniWorld-Aliase aus dem ersten Suchfeld (Titel und Alias ohne Komma, z. B. „Kimetsu no Yaiba“) werden jetzt korrekt gelesen. Namen, die weder Titel noch Alias treffen, erkennt der Filter nur über bereits gespeicherte IMDb-IDs.

## Stand 0.9.33 (18.12.2026)

- Serien: Serienstream-Titel mit dem Genre „Anime“ werden immer aus den Serien-Ergebnissen entfernt (Suche, Beliebt, A–Z, Genre, Katalog und Weiterschauen). Die alte AniWorld-Vergleichslogik für Serien ist entfernt; die Genre-Liste von Serienstream wird einmal geladen und 30 Minuten im Speicher gehalten.
- Anime-Suche: Die Suche (auch bei ausgewähltem Anime ohne „Alle Kategorien“) sucht zusätzlich Serienstream-Anime. Dubletten zu AniWorld werden über Name/Alias und vorhandene IMDb-IDs erkannt; bei Zweifeln entscheidet die Metadaten-Auflösung wie beim Skip-Feature. AniWorld steht bei Dubletten vorn.
- Anime aus Serienstream: Titel, die nur Serienstream hat, erscheinen als Anime und werden in Detail, Player, Favoriten, Weiterschauen, Neue Folgen und Metadaten wie Anime behandelt.
- Aufgeräumt: Alte Filterfelder und Helfer entfernt, Alias-Lesen vereinheitlicht und Quelle getrennt von der Kategorie geführt.

## Stand 0.9.34 (18.12.2026)

- Anime-Suche: Titel, die nur Serienstream hat, bekommen jetzt ihr Cover aus der Detailseite der Serie. Die Cover werden nebenbei geladen und im Speicher sowie im Metadaten-Cache abgelegt. Pro Suche werden höchstens 12 Detailseiten geladen.

## Stand 0.9.35 (18.12.2026)

- MDBList: Der MDBList-API-Schlüssel ist jetzt fest in der App eingebaut, verschlüsselt wie der TMDB-Token. Ein eigener Schlüssel in den Einstellungen oder OAuth überschreibt ihn. Die Einstellungen zeigen den Status „eingebauter API-Schlüssel aktiv“.

## Stand 0.9.36 (18.12.2026)

- Aufräumen: Das Verschieben alter Serien-Einträge von Serienstream-Anime beim App-Start ist entfernt. Es gab keine alte Version mit solchen Einträgen.

## Stand 0.9.37 (18.12.2026)

- Anime: Folgen von AniWorld und von Serienstream-Anime werden jetzt auf die MAL-Folgenstruktur abgebildet. Die App zählt die Folgen der früheren Staffeln zusammen und nutzt die MAL-Zuordnungsregeln für Anime, deren spätere Staffeln einen eigenen MAL-Eintrag haben. Die Zuordnung wird gespeichert und beim Skip-Feature für AniSkip verwendet. Alte Skip-Cache-Einträge werden einmal verworfen.

## Stand 0.9.38 (18.12.2026)

- Diagnose: Unter „Diagnose“ steht jetzt pro Folge eine Zeile „Skip“ mit der aufgelösten MAL-ID, dem zugeordneten MAL-Eintrag und der Folge sowie dem Dienst, der die Skip-Zeiten geliefert hat (auch aus dem Cache oder „keine“).

## Stand 0.9.39 (19.12.2026)

- Gespeicherte Anime-Einträge ohne MAL-ID holen die MAL-ID jetzt sofort per IMDb-ID bei MDBList nach, statt bis zur täglichen Prüfung zu warten. So bekommt die AniSkip-Zuordnung die MAL-ID auch bei älteren Einträgen.

## Stand 0.9.40 (19.12.2026)

- Eigenes Episodenmapping für TheIntroDB und IntroDB: Aus der absoluten Folge werden die TMDB-Staffel/-Folge für TheIntroDB und die TVDB-Aired-Order-Staffel/-Folge für IntroDB. Die Staffelzahlen werden über TMDB bzw. TVDB geholt und 7 Tage gespeichert. Die Diagnose-Zeile „Skip“ zeigt zusätzlich die Zuordnung für TheIntroDB und IntroDB.

## Stand 0.9.171 (02.01.2027)

- Quellen: Weiterleitungen zu Anbietern laufen jetzt auch dann weiter, wenn die aktuelle Domain gesperrt ist oder eine Prüfung verlangt. Antwortet die aktuelle Domain mit einem Fehler oder einer Sperre, probiert Nova die anderen bekannten Domains mit demselben Weiterleitungslink. Die funktionierende Domain wird behalten.
- Quellen: Verlangt die Weiterleitung eine ALTCHA-Aufgabe, löst Nova die Rechenaufgabe und sendet das Ergebnis einmal mit. Bleibt die Weiterleitung danach gesperrt, versucht Nova die anderen Domains.
- Player: Gibt es Anbieter für die gewählte Spur, aber alle schlagen fehl, zeigt der Player den Abspielfehler statt „Spur nicht verfügbar“. Der Hinweis auf die fehlende Spur erscheint nur, wenn die Spur gar nicht angeboten wird.
- Tracking: Die Konflikt-Anzeige nennt jetzt klar, was verglichen wird: den Namen des Titels, den Bereich (Gesehen, Pausenstand, Status), die betroffene Folge, Staffel oder den Film und lesbare Werte wie „Kein Pausenstand“ oder „Abgeschlossen“ statt „Remote:“ leer und „Schlüssel: a:251“. Der Titelname in jeder Konflikt-Zeile ist antippbar und öffnet die Detailseite wie bei den fehlenden Zuordnungen. Die Knöpfe heißen „Auf Gerät behalten“ und „Von <Dienst> übernehmen“. Erledigte Konflikte werden nicht mehr angezeigt. „Offene Meldungen“ sagt jetzt, ob ein Konflikt oder eine fehlende Zuordnung auf eine Entscheidung wartet oder ob die Meldungen nur auf den nächsten Abgleich warten.
- Tests: Unit-Tests prüfen das Lösen der ALTCHA-Aufgabe, die Weiterleitung mit Seiten-Token und ALTCHA auf der Hauptdomain, den Domain-Rückfall bei Weiterleitungen, die Konflikt-Texte und die Statuszeile zu offenen Meldungen.
- Hinweis: Echte Gerätetests für Quellen-Weiterleitungen und Einstellungen stehen aus; die Änderung ist über Unit-Tests, Lint und den Bau geprüft.

## Stand 0.9.170 (01.01.2027)

- Korrektur zu 0.9.169: Kachel-Wertungen und Altersfreigaben kommen weiterhin auch ohne externe Metadaten aus der Quelle. Die beiden Kachel-Schalter sind wieder frei bedienbar und ihre Hinweise erklären das.
- Ohne externe Metadaten lädt Nova für Kacheln nur die Angaben der Quelle und zeigt sie an. Externe Wertungen und Altersfreigaben werden nur bei eingeschalteten externen Metadaten ergänzt.
- Skip: Im lokalen Modus schreibt der Player die Player-Diagnosezeile weiter, ohne Metadaten abzufragen.
- Tracking: Bereitliegende Änderungen werden je Titel gesammelt an den Dienst gesendet statt einzeln. Ein Fehler oder eine nötige Anmeldung-Erneuerung betrifft nur den jeweiligen Titel; bereits gesendete Änderungen anderer Titel werden nicht erneut gesendet. Fehlgeschlagene Titel bleiben zur späteren Wiederholung offen.
- Empfehlungen: Externe Empfehlungen starten gleichzeitig mit der lokalen Genre-Zeile. Die lokale Zeile bleibt, bis externe Treffer vorliegen, und dient weiter als Rückfall. Leere externe Ergebnisse werden 15 Minuten gespeichert; Fehler nicht.
- Metadaten: TMDB- und MDBList-Suche laufen gleichzeitig, ebenso die Anreicherung der besten TMDB-Treffer. Die Reihenfolge der Treffer bleibt gleich.
- Tests: Unit-Tests prüfen Kachel-Wertung der Quelle ohne externe Metadaten, kurzes Speichern leerer Empfehlungen (nicht bei Anbieter- oder Bestandsfehlern), gleichzeitige TMDB-/MDBList-Suche, gleichzeitige TMDB-Anreicherung sowie gebündeltes Senden von Tracking-Änderungen mit Teilfehler und Anmeldung-Erneuerung.
- Hinweis: Echte Gerätetests für Einstellungen, Kachel-Wertungen, Empfehlungen und Hintergrundabläufe stehen aus; die Änderung ist über Unit-Tests, Lint und den Bau geprüft.

## Stand 0.9.169 (01.01.2027)

- Empfehlungen: Die lokale Genre-Zeile der Quelle ist jetzt Standard. Externe Empfehlungen über TMDB, IMDb oder AniList laufen nur, wenn der Schalter eingeschaltet ist; die Einstellung erklärt beide Wege.
- Metadaten: „Externe Metadaten verwenden“ steuert jetzt allein Wertungen, Altersfreigaben, Personensuche und deren Anzeige. Skip-Dienste und Tracking holen nur noch die nötigen Kennungen, wenn der Schalter aus ist. Die Kachel-Schalter sind ohne externe Metadaten gesperrt und erklärt; im Aus-Zustand wird auch die Kachel-Ladung ganz übersprungen.
- Skip: Ist der lokale Modus gewählt, löst der Player keine Metadaten-Abfrage mehr für den Skip-Pfad aus. Der einfache Knopf bleibt der Standard.
- Metadaten: Ein aktueller gespeicherter Titel führt nicht mehr zu einer MDBList-Token-Erneuerung. Ein Token wird nur einmal gleichzeitig erneuert. TMDB- und TVDB-Staffelzahlen für die Skip-Zuordnung werden parallel geladen.
- Anime-Zuordnung: Kitsu prüft einen zweifelhaften Titel höchstens einmal pro App-Lauf, auch nach einem vorübergehenden Fehler.
- Trailer: Fehler von AniList oder der Kennungsauflösung werden nicht mehr 15 Minuten als leerer Befund gespeichert. Der nächste Klick versucht es erneut und meldet den Fehler.
- Tracking und Hintergrund: Der Tracking-Zeitplan wird nur bei geänderter Tracking-Einstellung neu gesetzt. Wechselt die Einstellung, wird der Suchcache für Personen geleert. Nach einer Hintergrundprüfung entfällt die doppelte Neue-Folgen-Prüfung. Schaltet man das Vorladen von Updates aus, bricht ein laufender Download ab.
- Tests: Unit-Tests prüfen die neuen Standardwerte, Personensuche ohne externe Metadaten, Kitsu ohne Wiederholung, AniList-Fehler ohne Cache, MDBList ohne Token-Abruf bei aktuellem Cache, den Sonderfall Anime ohne MAL-ID mit MDBList und paralleles Laden von TMDB- und TVDB-Staffelzahlen.
- Hinweis: Echte Gerätetests für Einstellungen, Trailer-Knopf und Hintergrundabläufe stehen aus; die Änderung ist über Unit-Tests, Lint und den Bau geprüft.

## Stand 0.9.168 (01.01.2027)

- Trailer: Scheitert der Abruf einer Trailer-Seite, gilt das nicht mehr als Seite ohne Video. Der Fehler wird kurz nicht gespeichert; der nächste Klick versucht die Seite sofort erneut.
- Trailer: Ein echter Seitenfehler zeigt die Fehlermeldung statt „Kein Trailer gefunden“ und öffnet nicht ersatzweise die Seite. Ein leerer Seitenbefund bleibt kurz gespeichert und nutzt weiter den Seiten-Link als Rückfall. Ein externer Trailer wird bei einem Seitenfehler weiterhin genutzt.
- Tests: Unit-Tests prüfen, dass ein Seitenfehler nicht als leerer Befund gespeichert wird, der nächste Klick erneut lädt, ein externer Trailer greift und ein danach gefundenes Video gespeichert wird.
- Hinweis: Echte Gerätetests für den Trailer-Knopf stehen aus; die Änderung ist über Unit-Tests, Lint und den Bau geprüft.

## Stand 0.9.167 (01.01.2027)

- Trailer: Ein auf einer Trailer-Seite gefundenes Video wird kurz gespeichert. Ein erneuter Klick auf denselben Titel liest die Seite nicht noch einmal. Findet der Abruf kein Video oder scheitert er, versucht Nova es nach zehn Minuten erneut.
- Trailer: Braucht das Lesen der Seite länger als etwa anderthalb Sekunden, startet die Suche nach einem externen Trailer parallel. Ihr Ergebnis zählt nur, wenn die Seite kein Video liefert. Antwortet die Seite schnell, entsteht keine externe Abfrage.
- Trailer: Auch ein leerer externer Befund wird kurz gespeichert (15 Minuten), damit nicht jeder Klick dieselben Dienste erneut fragt.
- Trailer: Das Zeitlimit für das Lesen einer Trailer-Seite sinkt von 20 auf 10 Sekunden. So bleibt bei einer langsamen Seite schneller Zeit für den Rückfall.
- Tests: Unit-Tests prüfen den kurzen Video-Cache, den kurzen Leer-Cache für Seite und externe Suche, den parallelen Start bei langsamer Seite und den Abbruch der externen Suche, wenn die Seite doch ein Video liefert.
- Hinweis: Echte Gerätetests für den Trailer-Knopf stehen aus; die Änderung ist über Unit-Tests, Lint und den Bau geprüft.

## Stand 0.9.166 (01.01.2027)

- Trailer: Offizielle Anime-Seiten betten ihre Trailer oft nur über Player-Daten oder Skript-Felder ein. Nova erkennt jetzt zusätzlich YouTube-Kennungen in `data-id`-Feldern von YouTube-/YT-Player-Elementen, in `data-iframe-src`-Attributen und in Skript-Feldern wie `modalYoutubeID`.
- Trailer: Scheitert die Extraktion (z. B. weil die Seite den Abruf mit einem Fehler ablehnt) oder enthält die Seite kein Video, bleibt der Seiten-Link nur der Rückfall, wenn keine externen Trailer aktiv sind oder auch extern kein Video gefunden wird. Ein gefundenes Video hat Vorrang und öffnet die Seite nicht.
- Tests: Unit-Tests prüfen die zusätzlichen Formen offizieller Seiten, den Fehlerfall beim Seitenabruf und die Reihenfolge Video, externer Trailer, Seite.
- Hinweis: Echte Gerätetests für den Trailer-Knopf stehen aus; die Änderung ist über Unit-Tests, Lint und den Bau geprüft.

## Stand 0.9.165 (01.01.2027)

- Trailer: Externe Trailer werden nur genutzt, wenn die Quelle keinen direkten Trailer liefert. Ein Video auf der Titelseite hat Vorrang. Hat die Quelle nur einen Link auf eine Seite, liest Nova zuerst deren eingebettetes Video; erst wenn dabei kein Video herauskommt, ersetzt ein externer Trailer den Seiten-Link.
- Trailer: Bei Anime gilt das auch für Seiten-Links: Bleibt trotz Extraktion nur der Seiten-Aufruf übrig, sucht Nova bei eingeschalteten externen Trailern zuerst einen externen Video-Trailer. Findet sie keinen, öffnet der Knopf wie bisher die Seite. Ohne eingeschaltete externe Trailer bleibt alles wie bisher.
- Tests: Unit-Tests prüfen die Reihenfolge: Quellvideo vor Seitensuche, Seitensuche vor externem Trailer, Seiten-Link als Rückfall und keinen externen Aufruf bei ausgeschalteter Option.
- Hinweis: Echte Gerätetests für den Trailer-Knopf stehen aus; die Änderung ist über Unit-Tests, Lint und den Bau geprüft.

## Stand 0.9.164 (01.01.2027)

- Wertungen: Neue Wertungen und Altersfreigaben werden gebündelt gespeichert. Mehrere Änderungen kurz hintereinander lösen höchstens einen Schreibvorgang des Metadaten-Speichers pro Sekunde aus, statt bei jeder Wertung die ganze Datei neu zu serialisieren. Das gilt vor allem beim Laden der Kacheln.
- Sicherung: Wartende Wertungen werden beim Wechsel in den Hintergrund geschrieben, damit sie nicht verloren gehen. Das Dateiformat des Metadaten-Speichers und die Sicherung bleiben unverändert.
- Tests: Unit-Tests prüfen das gebündelte Speichern, das Schreiben wartender Wertungen und das Laden alter Dateien.
- Hinweis: Die Darstellung auf echten Geräten steht aus; die Änderung ist über Unit-Tests, Lint und den Bau geprüft.

## Stand 0.9.163 (01.01.2027)

- Suche: Die erste Suche nach dem App-Start hing teils lange an der zweiten Filmquelle. Hängt die Seitensuche oder die Ersatz-Abfrage, bricht Nova nach wenigen Sekunden ab. Die andere Quelle und die übrigen Treffer kommen weiterhin. Eine langsame Personensuche bei TMDB hält die Filmtitel nicht mehr auf.
- Suche: Auch die übrigen Quellen haben ein Zeitlimit von 6 Sekunden. Die zweite Filmquelle hat 4 Sekunden. Abgefragt wird weiter nur bei aktivierter Quelle.
- Tests: Unit-Tests prüfen, dass langsame Antworten der zweiten Filmquelle, der Ersatz-Abfrage und der Personensuche die Filmtitel nicht aufhalten.
- Hinweis: Die Darstellung auf echten Geräten steht aus; die Änderung ist über Unit-Tests, Lint und den Bau geprüft.

## Stand 0.9.162 (01.01.2027)

- Altersfreigaben: Gängige Angaben wie „TV-MA“, „TV-14“, „PG-13“, „R“, „12A“ oder „15“ werden auf die FSK-Stufen 0, 6, 12, 16 oder 18 abgebildet. Angaben ohne Altersstufe wie „Unrated“ entfallen. Das gilt auch für schon gespeicherte Werte und braucht keine neuen Abfragen.
- Tests: Unit-Tests prüfen die Zuordnung und die Anzeige gespeicherter US-Angaben.
- Hinweis: Die Darstellung auf echten Geräten steht aus; die Änderung ist über Unit-Tests, Lint und den Bau geprüft.

## Stand 0.9.161 (01.01.2027)

- Cover: Manche Titel hatten in der Kachelansicht nur ein graues Farbverlaufs-Bild, weil die Filmquelle dafür kein echtes Cover liefert. Nova erkennt ein solches Platzhalterbild und lädt einmal das echte Cover von der Titelseite nach.
- Cover: Die zweite Filmquelle liefert Cover teils über einen eigenen Bild-Host. Nova nutzt dieselbe Datei direkt bei TMDB. Damit erscheinen die Cover auch in der Kachelansicht.
- Cover: Fehlt einer Kachel ein Cover oder schlägt das Bild fehl, lädt Nova ebenfalls das Cover der Titelseite nach. Höchstens zwei solcher Nachladevorgänge laufen gleichzeitig.
- Tests: Unit-Tests prüfen die Erkennung des Platzhalterbilds und die Zuordnung der Cover-Adresse.
- Hinweis: Die Darstellung auf echten Geräten steht aus; die Änderung ist über Unit-Tests, Lint und den Bau geprüft.

## Stand 0.9.160 (01.01.2027)

- Altersfreigaben: Nova liest die Altersfreigabe der Quelle (z. B. „FSK 12“) und zeigt sie auf der Detailseite und in der Schnellinfo einheitlich an. Fehlt sie, kommt sie bei eingeschalteten Metadaten von IMDb oder TMDB, in derselben Reihenfolge wie bei den Wertungen. Die Quellangabe hat Vorrang.
- Abfragen: Wertung und Altersfreigabe kommen je Anbieter in einer Abfrage. Anbieter werden nur gefragt, solange ein Wert fehlt; AniList wird ohne Altersfreigabe übersprungen, wenn nur die Altersfreigabe fehlt. Gespeicherte Werte gelten wie bei den Wertungen 12 Stunden.
- Anzeige: Wertung und Altersfreigabe erscheinen zusammen als eine Zeile (z. B. „★ 7,5 · FSK 12“). Die Altersfreigabe steht nicht mehr doppelt in den Metadaten.
- Einstellungen: Neuer Schalter „Altersfreigaben in Kacheln laden“ (standardmäßig aus), wie bei den Wertungen. Eingeschaltet lädt Nova die Altersfreigabe schon beim Anzeigen der Kacheln und zeigt sie auf dem Cover. Der Schalter reist in der Sicherung mit.
- Tests: Unit-Tests prüfen das Lesen und Vereinheitlichen der Altersfreigabe, die Reihenfolge, die Anzeige, die Anbieter-Antworten, den Speicher und die Sicherung.
- Hinweis: Die Darstellung auf echten Geräten steht aus; die Änderung ist über Unit-Tests, Lint und den Bau geprüft.

## Stand 0.9.159 (31.12.2026)

- Wertungen: Externe Anbieter werden nur noch der Reihe nach gefragt, bis einer eine Wertung liefert. Das spart Abfragen und Wartezeit. Eine gespeicherte IMDb-Kennung ohne IMDb-Wertung führt nicht mehr bei jedem Öffnen zu neuen Abfragen.
- Performance: Eine neue Wertung berechnet nur noch die betroffene Kachel oder die geöffnete Detailseite neu, nicht die ganze Ansicht. Die Wertungsanzeige erzeugt den Text ohne Sprachformatierung.
- Protokoll: Die Diagnose kennzeichnet übersprungene Anbieter als „nicht gefragt“ und zeigt nur gültige Werte an.
- Kacheln: Wird „Wertungen in Kacheln laden“ ausgeschaltet, starten wartende Kachel-Abfragen nicht mehr.
- Tests: Unit-Tests prüfen die Anbieter-Reihenfolge, das Zusammenführen der Quellwertung, ungültige gespeicherte Werte und die Formatierung.
- Hinweis: Die Darstellung auf echten Geräten steht aus; die Änderung ist über Unit-Tests, Lint und den Bau geprüft.

## Stand 0.9.158 (31.12.2026)

- Wertungen: Externe Wertungen ergänzen nur noch, wenn die Quelle selbst keine Wertung liefert. Ist eine Quellwertung da, fragt Nova keine externe Wertung ab. Jede angezeigte Wertung erscheint einheitlich als „★ x,x“, ohne Namen der Herkunft. AniList-Werte werden dafür auf die 10er-Skala umgerechnet.
- Protokoll: Die Diagnose hält jetzt bei jeder Wertungsauswahl fest, ob die Quellwertung gilt, gespeicherte Werte genutzt werden oder welche externen Werte gefunden wurden.
- Einstellungen: Neuer Schalter „Wertungen in Kacheln laden“ (standardmäßig aus). Eingeschaltet lädt Nova Wertungen schon beim Anzeigen der Kacheln und zeigt sie auf dem Cover.
- Tests: Unit-Tests prüfen die neue Wertungsauswahl und die einheitliche Anzeige.
- Hinweis: Die Darstellung auf echten Geräten steht aus; die Änderung ist über Unit-Tests, Lint und den Bau geprüft.

## Stand 0.9.157 (31.12.2026)

- Wertungen: Hat ein Titel bei TMDB keine IMDb-Kennung, sucht Nova zusätzlich bei IMDb nach Titel und Jahr. Die IMDb-Wertung wird dadurch auch für Titel wie „Die Prinzessin aus Glas“ gefunden und angezeigt.
- Wertungen: Bei Anime gilt AniList, sonst IMDb. Fehlt die IMDb-Wertung, zeigt Nova die Wertung der Quellseite. TMDB erscheint nur, wenn auch die Quellseite keine Wertung hat.
- Zuordnung: Gespeicherte Titel ohne IMDb-Kennung werden einmal neu geprüft und mit der IMDb-Kennung ergänzt.
- Tests: Unit-Tests prüfen die IMDb-Titelsuche, die Ablehnung falscher Jahre, die einmalige Nachprüfung alter Datensätze und die neue Wertungsauswahl.
- Hinweis: Die Darstellung auf echten Geräten steht aus; die Änderung ist über Unit-Tests, Lint und den Bau geprüft.

## Stand 0.9.156 (31.12.2026)

- Wertungen: Die Filmquelle liefert jetzt die IMDb-Wertung von der Titelseite (z. B. „IMDb 5,7/10“). Damit erscheinen Wertungen der Filmquelle und der zweiten Filmquelle auch bei ausgeschalteten Metadaten.
- Wertungen: Bei eingeschalteten Metadaten zeigt Nova nur noch IMDb (oder AniList bei Anime). TMDB erscheint nur, wenn kein IMDb-Wert vorhanden ist.
- Zuordnung: Hinweise wie „*TS*“ am Titelende werden für Suche und Vergleich entfernt. Titel wie „Avengers: Doomsday *TS*“ werden damit bei TMDB gefunden.
- Zuordnung: Haben zwei Filme mit gleichem Titel und Jahr denselben Titeltreffer, entscheiden weitere passende Angaben (Darsteller, Regie, Laufzeit, Genres). „Bad Day“ wird so dem richtigen Film zugeordnet, statt unaufgelöst zu bleiben.
- Tests: Unit-Tests prüfen das Lesen der Filmquellen-Wertung, die neue Wertungsanzeige, das Entfernen von Titelhänge-Anhängen und die Auflösung der beiden Beispiele.
- Hinweis: Die Darstellung auf echten Geräten steht aus; die Änderung ist über Unit-Tests, Lint und den Bau geprüft.

## Stand 0.9.155 (31.12.2026)

- Empfehlungen: „Externe Empfehlungen“ ist jetzt standardmäßig eingeschaltet. Ähnliche Titel kommen damit für Filme von TMDB, für Serien von IMDb (Rückfall TMDB) und für Anime von AniList. Wer den Schalter ausschaltet, bekommt wieder die Genre-Vorschläge der Quelle. Eine bereits gespeicherte Wahl bleibt erhalten.
- Tests: Der Unit-Test prüft den neuen Standardwert und die Sicherung.

## Stand 0.9.154 (31.12.2026)

- Wertungen: Die Detailseite und der Infodialog zeigen jetzt Bewertungen. Filme und Serien zeigen IMDb (mit Stimmenzahl) und TMDB, Anime AniList (als Prozentwert) und TMDB. Beim Öffnen des Infodialogs und der Detailseite werden die Wertungen sofort mit abgerufen und gespeichert.
- Cover: Geladene Wertungen erscheinen als kurzes Abzeichen oben rechts auf dem Cover (z. B. „★ 8,3“ oder „★ 84 %“).
- Ohne externe Metadaten: Ist „Externe Metadaten verwenden“ aus, fragt Nova nichts ab und nutzt nur eine Wertung, die die Quelle selbst liefert (z. B. als „★ 7,5“).
- Tests: Unit-Tests prüfen das Lesen der Wertungen bei IMDb, TMDB und AniList, die Anzeigeformatierung und das Speichern.
- Hinweis: Die Darstellung auf echten Geräten steht aus; die Änderung ist über Unit-Tests, Lint und den Bau geprüft.

## Stand 0.9.153 (31.12.2026)

- Handy: Die untere Leiste mit „Start“, „Meine Liste“ und „Einstellungen“ ist jetzt flacher. Ihre Höhe richtet sich nach der Bildschirmhöhe und liegt zwischen 48 und 60 dp; die System-Leiste bleibt frei.
- Tests: Ein Unit-Test prüft die Höhe der Leiste für kleine, mittlere und große Bildschirme.
- Hinweis: Die Darstellung auf echten Handys steht aus; die Änderung ist über Unit-Tests, Lint und den Bau geprüft.

## Stand 0.9.152 (30.12.2026)

- Trailer: TV und Handy speichern die Wahl „In Nova“ oder „YouTube/Browser“ jetzt getrennt. Eine Übertragung vom Handy auf den TV ändert die TV-Wahl nicht mehr.
- Trailer: Eine Sicherung nimmt nur die Wahl des Geräts mit, das sie erstellt. Beim Einlesen wird nur die Wahl für den gleichen Gerätetyp übernommen.
- Tests: Die Unit-Tests prüfen die getrennten Werte und die Sicherung pro Gerät.

## Stand 0.9.151 (30.12.2026)

- Trailer: In den Einstellungen unter „Wiedergabe“ gibt es den Punkt „Trailer“. Dort wählt man „In Nova“ oder „YouTube/Browser“. Standard: am TV in Nova, am Handy YouTube oder Browser.
- Trailer: Klappt die Wiedergabe in Nova nicht, öffnet Nova den Trailer in YouTube oder im Browser. Das gilt bei Ladefehlern, bei Player-Fehlern und wenn der Trailer nicht rechtzeitig startet. Eine kurze Meldung erscheint.
- Tests: Die Unit-Tests prüfen die Standardwahl, die Sicherung der Einstellung und die Player-Ziele.
- Hinweis: Ein echter Gerätetest für Player und Rückfall steht aus; die Änderungen sind über Unit-Tests, Lint und den Bau geprüft.

## Stand 0.9.150 (30.12.2026)

- Trailer: Der eingebaute Player am TV und bei gewählter TV-Darstellung zeigt YouTube-Trailer wieder ohne „Fehler 153“ an. Der Player läuft jetzt in einer HTML-Seite mit der App-Kennung als Basis-Adresse, damit YouTube einen gültigen Referer bekommt. Das gilt auch für Vimeo und Dailymotion.
- Tests: Die Unit-Tests prüfen die Basis-Adresse und den Referer-Schutz für den eingebauten Player.
- Hinweis: Ein echter Gerätetest für den Trailer-Player steht aus; die Änderungen sind über Unit-Tests, Lint und den Bau geprüft.

## Stand 0.9.149 (30.12.2026)

- Trailer am TV: Der Trailer läuft jetzt direkt in Nova statt in YouTube oder im Browser. YouTube-, Vimeo- und Dailymotion-Trailer laufen im eingebetteten Player, direkte Videodateien im eingebauten Video-Player, und ein reiner Seiten-Link lädt die Seite in Nova. Die Zurück-Taste beendet den Trailer.
- Trailer am Handy: Dort bleibt es beim bisherigen Verhalten; der Trailer öffnet YouTube oder den Browser.
- Tests: Neue Unit-Tests prüfen die Auswahl des Players für YouTube, Vimeo, Dailymotion, direkte Videodateien und Seiten-Links.
- Hinweis: Echte Gerätetests am TV stehen aus; die Änderungen sind über Unit-Tests, Lint und den Bau geprüft.

## Stand 0.9.148 (30.12.2026)

- Trailer: Hat die Anime-Quelle nur einen Link auf die offizielle Seite, lädt Nova diese Seite und holt den eingebetteten Video-Link heraus. Der Trailer startet dann als Video in einer anderen App, auch bei ausgeschalteten externen Trailern. Findet Nova kein Video, öffnet der Knopf wie bisher die Seite.
- Trailer: Neben YouTube erkennt Nova jetzt auch Vimeo- und Dailymotion-Links sowie direkte Videodateien. Die Erkennung von Videos in Seiten nutzt dieselben Wege wie die Anime-Quelle: Iframes, Video-Elemente, Meta-Angaben, Video-Kennungen in Datenfeldern und Links. Die Seite wird erst beim Klick auf den Trailer-Knopf geladen.
- Tests: Neue Unit-Tests prüfen das Auslesen eingebetteter Videos aus einer Seite und das Auflösen eines Seiten-Links zum Video.
- Hinweis: Echte Gerätetests für den Trailer-Knopf bei Anime mit Seiten-Link stehen aus; die Änderungen sind über Unit-Tests, Lint und den Bau geprüft.

## Stand 0.9.147 (30.12.2026)

- Trailer: Zwischengespeicherte Titelseiten aus Versionen ohne Trailer-Link werden einmal neu geladen. So nutzt Nova den YouTube-Trailer der Anime-Quelle auch bei ausgeschalteten externen Trailern. Alte Einträge bleiben für den Offline-Betrieb erhalten, bis die neuen Daten da sind.
- Tests: Der Zwischenspeicher-Test prüft das Neuladen alter Einträge ohne Trailer-Link.
- Hinweis: Echte Gerätetests für den Trailer-Knopf bei Anime stehen aus; die Änderungen sind über Unit-Tests, Lint und den Bau geprüft.

## Stand 0.9.146 (30.12.2026)

- Trailer: Die Anime-Quelle bietet für viele Titel nur einen Link auf die offizielle Seite statt eines Videos. Dieser Link erscheint jetzt auch bei ausgeschalteten externen Trailern als Trailer-Knopf und öffnet die Seite in einer anderen App. Gibt es zusätzlich einen YouTube-Trailer, hat das Video Vorrang.
- Trailer: Ist „Externe Trailer“ an und die Quelle hat nur einen Seiten-Link, wird zuerst der externe Video-Trailer gesucht. Nur wenn dort nichts gefunden wird, öffnet der Knopf die Seite der Quelle.
- Tests: Die Quellen-Tests prüfen den Seiten-Link der Anime-Quelle und die Annahme von http(s)-Links.
- Hinweis: Echte Gerätetests für den Trailer-Knopf bei Anime stehen aus; die Änderungen sind über Unit-Tests, Lint und den Bau geprüft.

## Stand 0.9.145 (30.12.2026)

- Einstellungen: Neue Sektion „Empfehlungen und Trailer“ mit zwei Schaltern, beide Standard aus. Beide Werte reisen in der Sicherung mit.
- Ähnliche Titel: Ist „Externe Empfehlungen“ an, fragt Nova für Filme TMDB, für Serien IMDb (Rückfall TMDB) und für Anime AniList. Jeder Vorschlag wird vor der Anzeige über die eigenen Quellen geprüft; nur abspielbare Titel erscheinen. Höchstens 16 Kandidaten, 10 Treffer, 4 Suchen gleichzeitig, 6 s je Suche, 12 s gesamt; die bestätigte Reihe wird 30 Minuten im App-Speicher gehalten. Ohne Treffer oder bei Fehlern bleibt die lokale Genre-Reihe.
- Trailer: Ist „Externe Trailer“ an, erscheint der Trailer-Knopf auch ohne Quell-Trailer. Erst ein Klick lädt den Link: Film und Serie über TMDB, Anime über AniList mit TMDB-Rückfall; bevorzugt werden offizielle Trailer, dann Teaser, nur YouTube. Der Quell-Trailer hat immer Vorrang. Zwischenspeicher 6 Stunden; offline kein Knopf und keine Abfrage.
- Hinweis: IMDb und AniList sind optionale externe Dienste; ihre Schnittstellen können sich ändern. Echte Gerätetests für die neuen Schalter, die externe Reihe und den Trailer-Knopf stehen aus; die Änderungen sind über Unit-Tests, Lint und den Bau geprüft.

## Stand 0.9.144 (30.12.2026)

- Suche: Beim Tippen erscheinen nach kurzer Pause Titelvorschläge unter dem Suchfeld. Ein Tipp auf einen Vorschlag trägt den Titel ein und startet die Suche. Die Vorschläge stammen aus derselben Suche wie die Treffer; passt kein Titel zum Text, bleibt die Liste leer.
- Titelseite: Unten stehen jetzt ähnliche Titel aus derselben Quelle. Sie stammen aus den Genres des Titels, werden abwechselnd aus bis zu drei Genres genommen und sind anklickbar.
- Titelseite: Hat eine Quelle einen Trailer, erscheint ein Knopf „Trailer“. Er öffnet das YouTube-Video in einer anderen App. Nur YouTube-Links werden verwendet.
- Tests: Neue Unit-Tests prüfen die Suchvorschläge, die Auswahl ähnlicher Titel und das Auslesen der Trailer-Links. Die Quellen-Tests prüfen die Trailer-Links der Serien- und Filmquelle.
- Hinweis: Echte Gerätetests mit Vorschlägen, ähnlichen Titeln und dem Trailer-Knopf stehen aus; die Änderungen sind über Unit-Tests und den Bau geprüft.

## Stand 0.9.143 (30.12.2026)

- Beschreibungen: Filme, Serien und Anime zeigen auf der Titelseite jetzt die vollständige Beschreibung. Sie ist zuerst auf sechs Zeilen gekürzt und lässt sich mit „Mehr anzeigen“ aufklappen und mit „Weniger anzeigen“ wieder zuklappen. Bisher war sie nach sechs Zeilen dauerhaft abgeschnitten.
- Beschreibungen: Die Anime-Quelle liefert jetzt den vollständigen Beschreibungstext statt der stark gekürzten Kurzbeschreibung aus den Metadaten der Seite. Schon gespeicherte gekürzte Kurzbeschreibungen werden einmal neu geladen.
- Tests: Neue Tests prüfen die vollständige Beschreibung der Anime- und Serien-Quelle und das Neuladen alter gekürzter Anime-Kurzbeschreibungen.
- Hinweis: Echte Gerätetests mit der neuen Aufklapp-Anzeige stehen aus; die Änderungen sind über Unit-Tests und den Bau geprüft.

## Stand 0.9.142 (30.12.2026)

- Tracking: Getrennte Anime-Einträge mit eigener MAL-Kennung werden jetzt auch dann korrekt zugeordnet und gepusht, wenn der Eintrag noch nicht im MAL-Abgleich steht. Geprüft sind außerdem getrennte Serien- und Anime-Einträge mit unterschiedlichen Kennungen für Simkl, MAL und MDBList, einschließlich Abgleich, Ziel-Push und Nachhol-Warteschlange.
- Tests: Neue Unit-Tests decken getrennte MAL-Anime-Einträge, getrennte MDBList-Serieneinträge mit unterschiedlichen Kennungen, MDBList-Anime mit abweichenden Kennungen, Simkl-Serieneinträge mit unterschiedlichen IMDb-Kennungen in der Warteschlange sowie die Kennungen beim Pushen für alle drei Dienste ab.
- Hinweis: Echte Konto- und Gerätetests mit Simkl, MAL und MDBList stehen weiter aus; die Änderungen sind über Unit-Tests mit angenommenen Antworten geprüft.

## Stand 0.9.141 (30.12.2026)

- Tracking: Die Korrekturen für getrennte Einträge gelten jetzt auch für normale Serien und Filme. Fehlende Kennungen werden für alle Titelarten aus vorhandenen Zuordnungen und dem Abgleich ergänzt. Bei Serien gewinnt der Eintrag, der die lokale Staffel abdeckt, auch wenn getrennte Einträge unterschiedliche Kennungen haben.
- Hinweis: Echte Konto- und Gerätetests mit Simkl, MAL und MDBList stehen weiter aus; die Änderungen sind über Unit-Tests mit angenommenen Antworten geprüft.

## Stand 0.9.140 (30.12.2026)

- Tracking: Der Simkl-Abgleich nutzt jetzt auch dann die richtige Staffelzuordnung, wenn die gespeicherten Metadaten nur eine IMDb-Kennung haben. Die MAL- und TVDB-Kennungen aus vorhandenen Zuordnungen und dem Simkl-Abgleich werden dafür ergänzt. So geht zum Beispiel „Black Clover“ Staffel 5 auch dann an den getrennten Simkl-Eintrag, wenn der Eintrag im lokalen Simkl-Abgleich fehlt. Falsche Folgennummern am Haupt-Eintrag werden dabei nicht mehr gesendet.
- Tracking: Anime-Einträge mit eigener MAL-Kennung und getrennte Teile in derselben TVDB-Staffel werden jetzt über die Folgenanzahl und die TVDB-Koordinaten dem richtigen Eintrag zugeordnet, zum Beispiel bei Attack on Titan und JoJo.
- Hinweis: Echte Konto- und Gerätetests mit Simkl, MAL und MDBList stehen weiter aus; die Änderungen sind über Unit-Tests mit angenommenen Antworten geprüft.

## Stand 0.9.139 (30.12.2026)

- Tracking: Simkl ordnet Staffeln jetzt auch dann richtig zu, wenn die Staffelnummern der lokalen Quelle anders zählen als bei Simkl und TVDB. Zum Beispiel geht „Black Clover“ Staffel 5 an den Simkl-Eintrag für Staffel 2, und die früheren Staffeln bleiben beim Haupt-Eintrag. Die Zuordnung nutzt die absolute Folgennummer und die TVDB-Folgenkoordinaten der Simkl-Einträge; das gilt auch für die manuelle Zuordnung. Alte zwischengespeicherte Folgenregeln, die Regeln mit offenem Ende nicht enthielten, werden einmal neu geladen.
- Hinweis: Echte Konto- und Gerätetests mit Simkl, MAL und MDBList stehen weiter aus; die Änderungen sind über Unit-Tests mit angenommenen Antworten geprüft.

## Stand 0.9.138 (29.12.2026)

- Tracking: Bei Abgleichfehlern durch Verbindungsprobleme steht jetzt ein klarer Grund wie „Simkl: Netzwerkfehler“ statt nur „Fehler“. Das gilt für Meldungen im Abgleich, in den Einstellungen, bei der Zuordnung und nach dem Zuordnen.
- Hinweis: Echte Konto- und Gerätetests mit Simkl, MAL und MDBList stehen weiter aus.

## Stand 0.9.137 (29.12.2026)

- Tracking: In der „Filme“-Liste einer Serie oder eines Anime hat jetzt jeder Film einen eigenen Tracking-Eintrag. Die automatische Zuordnung nutzt die Metadaten des jeweiligen Films und gilt für alle Dienste; Anime-Filme werden je nach Dienst als Anime oder Film geführt. Ein kleines Link-Symbol an jeder Filmzeile öffnet die Zuordnung für genau diesen Film und zeigt an, ob er schon zugeordnet ist. Die allgemeinen Tracking-Knöpfe über der Filmliste entfallen, weil sie sonst den ganzen Titel zugeordnet hätten.
- Tracking: Geteilte Einträge und Staffeln werden jetzt generisch für alle Tracking-Dienste und auch für Serien erkannt. Teilen sich mehrere Einträge Kennungen und decken unterschiedliche Staffeln ab, geht jede Folge an den passenden Eintrag. Das betrifft etwa geteilte Simkl-Anime-Staffeln (wie Black Clover Staffel 5) auch ohne lokale TVDB-Daten oder eigene Regeln sowie geteilte Serien-Einträge bei Simkl und MDBList. Mehrere Zuordnungen eines Titels je Dienst werden getrennt gespeichert, und Hinweise nach dem Zuordnen berücksichtigen auch Filme.
- Hinweis: Echte Konto- und Gerätetests mit Simkl, MAL und MDBList stehen weiter aus; die Änderungen sind über Unit-Tests mit angenommenen Antworten geprüft.

## Stand 0.9.136 (29.12.2026)

- Tracking: Nach dem Zuordnen zeigt Nova kurz an, ob der automatische Abgleich die offene Meldung erledigt hat. Während des Abgleichs erscheint „Abgleich läuft …“; danach steht dort zum Beispiel „Abgleich erledigt: Die offene Meldung ist weg.“ oder „Abgleich fehlgeschlagen: …“ mit dem Grund (etwa HTTP-Code, nicht verbunden oder Zuordnung fehlt weiterhin).
- Hinweis: Echte Konto- und Gerätetests stehen weiter aus.

## Stand 0.9.135 (29.12.2026)

- Tracking: Filme in der „Filme“-Liste einer Serie oder eines Anime werden jetzt wie eigene Titel behandelt. Nova lädt ihre Metadaten über den Filmtitel und ordnet sie als Film zu (Anime-Filme mit MAL-Kennung weiter als Anime). Das gilt für Metadaten, Wiedergabe, Verlauf und alle Tracking-Dienste.
- Tracking: Simkl-Einträge, die eine Anime-Staffel als eigenen Titel führen (zum Beispiel Black Clover Staffel 5), werden über die TVDB-Koordinaten der Folgen erkannt und getrennt zugeordnet. Dazu liest Nova jetzt die erweiterte Anime-Season-Zuordnung von Simkl mit. Regeln mit offenem Ende („ab Folge 171“) werden nicht mehr verworfen.
- Hinweis: Echte Konto- und Gerätetests mit Simkl, MAL und MDBList stehen weiter aus; die Änderungen sind über Unit-Tests mit angenommenen Antworten geprüft.

## Stand 0.9.134 (29.12.2026)

- Tracking: Nach dem Zuordnen eines Titels startet Nova den Abgleich sofort selbst im Hintergrund. Er läuft auch weiter, wenn die Detailseite schon geschlossen ist. Die offene Meldung „Zuordnung fehlt“ verschwindet danach, sobald der Dienst den Eintrag angenommen hat.

## Stand 0.9.133 (29.12.2026)

- Tracking-Status: Titel mit fehlender Zuordnung lassen sich jetzt direkt antippen. Die App öffnet die passende Detailseite, wo sich „Zuordnen“ wählen lässt. Die Zeilen zeigen weiter Dienst, Titel und Folge; die Info zu nicht zugeordneten Einträgen bleibt.

## Stand 0.9.132 (29.12.2026)

- Tracking-Status: Fehlende Zuordnungen zeigen jetzt die betroffenen Titel mit Dienst und Folge. Dazu steht dabei, wie man sie zuordnet: Titel öffnen, „Zuordnen“ wählen und danach abgleichen.
- „Nicht zugeordnet“ ist keine Fehlermeldung mehr: Die Zahl erscheint als Info mit dem Hinweis, dass es meist Titel sind, die nur beim Dienst gespeichert sind. Die bisherigen Zahlen und Fehlermeldungen bleiben erhalten.

## Stand 0.9.131 (29.12.2026)

- Einstellungen: Die Bereiche sind klarer aufgeteilt. Statt „Allgemein“ gibt es jetzt „Darstellung“, „Dienste & Netz“ und „Daten & Geräte“. In „Dienste & Netz“ stehen Filmquelle, Neue Folgen, DNS, Skip, Metadaten und Tracking als eigene Bereiche. So sind Funktionen mit externen Diensten und möglichen Auswirkungen auf Daten und Tempo an einem Ort.
- Jede Kategorie zeigt unter den Knöpfen einen kurzen Satz, was sie enthält. Downloads stehen jetzt bei „Wiedergabe“, Profile und Speicher bei „Daten & Geräte“.

## Stand 0.9.130 (29.12.2026)

- Diagnose und Metadaten-Bericht: Quellen erscheinen nur noch als neutrale Bezeichnungen. Namen, Kürzel und Adressen der Quellen werden ersetzt; Titel, Kennungen, Seiten-Slugs und Zeiten bleiben erhalten. Die Hinweise in den Einstellungen sagen das jetzt.

## Stand 0.9.129 (29.12.2026)

- Einstellungen: Die zusätzliche Filmquelle lässt sich jetzt unter „Filmquelle“ abschalten. Mit „Aus“ durchsucht Nova Filme und Personen nur über die erste Filmquelle und lässt die zusätzliche Quelle ganz weg. Das kann die Suche beschleunigen und spart Daten. Standard ist „An“. Die Wahl wird mit der Sicherung übertragen.

## Stand 0.9.128 (29.12.2026)

- Simkl: Ein Titel, den Simkl über die IDs (z. B. TMDB) findet, aber noch nicht im Konto hat, wird jetzt zugeordnet. Bisher galt diese Antwort als „nicht gefunden“, deshalb blieben solche Titel wie „Die Muppets Weihnachtsgeschichte“ ohne Zuordnung.
- Smartphone-Player: Nach dem Sperren verschwindet der Entsperren-Knopf nach kurzer Zeit. Ein Tippen auf das Bild zeigt ihn wieder, entsperrt aber nicht versehentlich.

## Stand 0.9.127 (29.12.2026)

- Diagnose: Ein gespeicherter Absturz von vor einem App-Update wird beim ersten Start gelöscht und nicht mehr angezeigt. Ein neuer Absturz erscheint weiterhin einmal beim direkten nächsten Start.

## Stand 0.9.126 (29.12.2026)

- Build: Die neue Kopfzeilen-Hilfsklasse für den Player ist jetzt für die Media3-API freigegeben, damit Lint durchläuft. Für die App selbst ändert sich gegenüber 0.9.125 nichts.

## Stand 0.9.125 (29.12.2026)

- HD-Filme: Die Wiedergabe über dr0pstream, superplayer und MixDrop klappt jetzt. Der Player hat den User-Agent doppelt gesendet (`setUserAgent` und zusätzlich in den Kopfzeilen); die CDN der Hoster lehnen doppelte Kopfzeilen mit HTTP 403 ab. Jetzt wird er nur einmal gesendet, wie bei Streamflix.
- Doodstream: Neuer Extraktor nach dem Vorbild von Streamflix (`pass_md5`-Ablauf mit Token, Zufallsteil und Ablaufzeit sowie passenden Wiedergabe-Kopfzeilen). Auf einem Server-Anschluss zeigt Doodstream weiterhin die Turnstile-Prüfung; ein Gerätetest steht aus. Die Diagnose schreibt jetzt den Grund, wenn Doodstream scheitert.
- Diagnose: Ein gespeicherter Absturz wird nur noch beim nächsten Start einmal angezeigt und danach gelöscht. Vorher blieb der alte Eintrag (z. B. vom 26.12.) oben im Protokoll, bis man „Protokoll leeren“ drückte.
- Downloads nutzen dieselben Wiedergabe-Kopfzeilen wie der Player.

## Stand 0.9.124 (29.12.2026)

- HD-Filme: Die Wiedergabe über dr0pstream, superplayer und MixDrop funktioniert wieder. Deren Stream-Token verlangt die gleiche Sprachkopfzeile (`Accept-Language`) wie die Embed-Seite; der Player sendet sie jetzt mit. MixDrop schreibt seine MP4-Adresse ohne `https:` (`//...`), sie wird jetzt ergänzt.
- Doodstream bleibt wie bisher eingeschränkt (Cloudflare Turnstile); die anderen Hoster werden weiter versucht.
- Hinweis: Mit Live-Daten über den App-Code geprüft (Playlist, Variante und MP4 lieferten 200). Echte Gerätetests stehen aus.

## Stand 0.9.123 (29.12.2026)

- Film-Suche: HD-Filme benennt Hoster von byse.*-Domains jetzt einheitlich „Byse“ statt „Server N (host)“.

## Stand 0.9.122 (29.12.2026)

- Film-Suche: Die TMDB-Personensuche läuft einmal pro Suche. Vorher lief sie für jede Schreibvariante des Suchtexts einzeln, bis zu vier Mal. Alle Schreibweisen werden weiter durchsucht, Personen erscheinen wie bisher.

## Stand 0.9.121 (28.12.2026)

- Film-Suche: HD-Filme ist als zweite Filmquelle dabei. Filmo bleibt zuerst. Gleiche Filme oder gleiche TMDB-Film-ID erscheinen nur einmal.
- Personen: Filmo- und HD-Filme-Personen stehen als ein Chip in der Suche. Die Personenseite lädt Filme aus beiden Quellen, Filmo zuerst.
- Metadaten: HD-Filme-Filme nutzen die TMDB-Film-ID aus ihrem Link. So werden sie auch bei abweichendem Titel oder Jahr sicher erkannt.
- Merkliste, Fortschritt, Tracking und Downloads speichern HD-Filme-Filme mit eigener Quelle.
- Hinweis: Die Wiedergabe über HD-Filme ist nur mit Testdaten geprüft. Echte Gerätetests stehen aus. Personen bei HD-Filme brauchen TMDB und eingeschaltete Metadaten.

## Stand 0.9.120 (28.12.2026)

- TV: Der „Teilen“-Knopf wird ausgeblendet, wenn kein Teilen-Ziel verfügbar ist. So erscheint kein leerer Teilen-Dialog.
- Hinweis: Echte Gerätetests für den „Teilen“-Knopf auf dem TV stehen aus.

## Stand 0.9.119 (28.12.2026)

- Player: Auch „Teilen“ prüft den Link jetzt vorher wie VLC (ohne Kopfzeilen). Klappt das nicht, erscheint der Hinweis und der Teilen-Dialog bleibt geschlossen. Während der Prüfung erscheint „Link wird geprüft …“.
- Hinweis: Echte Gerätetests für die Teilen-Prüfung, VLC als Ziel, Pause und PiP stehen aus.

## Stand 0.9.118 (28.12.2026)

- Player: Neuer Knopf „Teilen“ öffnet die Android-Auswahl und gibt den aufgelösten Stream-Link als Text weiter. Der Titel wird als Betreff mitgegeben; der Link steht allein im Text, damit VLC ihn erkennt.
- Nach dem Öffnen pausiert Nova die eigene Wiedergabe; PiP wird während der Auswahl ausgeschaltet. Bei Offline-Dateien ist der Knopf ausgeblendet.
- Hinweis: Echte Gerätetests für die Teilen-Auswahl, VLC als Ziel, Pause und PiP stehen aus.

## Stand 0.9.117 (28.12.2026)

- Player: Neuer Knopf „Abspielen mit“ öffnet die Android-Auswahl für andere Player. Er übergibt den aufgelösten Stream-Link mit Titel und Startposition; Kopfzeilen werden zusätzlich mitgegeben.
- Vor der Übergabe prüft Nova den Link wie VLC: ohne Referer, Cookies und Nova-Kopfzeilen. Klappt das nicht, zeigt Nova einen Hinweis und öffnet keinen Player.
- Ist der Link nur eine HTML-Seite, eine Fehlerseite oder braucht er Kopfzeilen, bleibt die Auswahl geschlossen. Bei Offline-Dateien ist der Knopf ausgeblendet. Während der Prüfung erscheint „Link wird geprüft“.
- Hinweis: Echte Gerätetests für VLC, den Player-Dialog, Startposition und PiP stehen aus.

## Stand 0.9.116 (27.12.2026)

- Meine Liste: Der Knopf „Was schaue ich?“ wählt einen zufälligen, noch nicht gesehenen Titel aus der Merkliste und öffnet ihn. Optional begrenzt auf Filme, Serien, Anime oder ein Genre. Genres lassen sich bei Bedarf für Titel ohne gespeicherte Details nachladen.
- Einstellungen: Unter „Allgemein → Weiterschauen“ lässt sich die Höchstzahl getrennt einstellen: für „Meine Liste“ (Standard 50) und für „Beliebt“ (Standard 25).
- Meine Liste: Titel, die über das Limit in „Weiterschauen“ hinausgehen, wandern in die Merkliste. Ihr Fortschritt bleibt erhalten. Die Einstellungen werden in Sicherungen übernommen.
- Hinweis: Echte Gerätetests für die Zufallsauswahl, den Genre-Filter und die Umwandlung stehen aus.

## Stand 0.9.115 (27.12.2026)

- Offline: Nova hält die gespeicherte Detailseite und die Folgenlisten eines Titels fest, solange mindestens ein Download von ihm besteht. Die Einträge werden beim Auffüllen des Caches nicht mehr verdrängt. Erst wenn der letzte Download des Titels entfernt ist, löscht Nova diese Seiten.
- Online: Die gespeicherten Seiten verfallen weiter nach sechs Stunden und werden beim nächsten Öffnen neu geladen, damit neue Folgen erscheinen. Offline bleiben die zuletzt gespeicherten Seiten verfügbar.
- Hinweis: Echte Gerätetests für das Festhalten und Löschen stehen aus.

## Stand 0.9.114 (27.12.2026)

- Tracking: Sobald das Netz nach einer Trennung wieder da ist, gleicht Nova die Tracking-Dienste für Profile mit aktiver automatischer Synchronisierung sofort ab. Das gilt zusätzlich zum 2-Minuten-Job und zum 6-Stunden-Lauf. Ein danach noch wartender 2-Minuten-Job wird verworfen, damit nicht doppelt abgeglichen wird.
- Hinweis: Echte Gerätetests für den Abgleich nach Rückkehr des Netzes stehen aus.

## Stand 0.9.113 (27.12.2026)

- Offline-Modus: Ein Tipp auf „Weiterschauen“ ohne passenden Download öffnet keinen Fehler mehr. Stattdessen erscheint der Hinweis „Nicht offline verfügbar. Für diesen Titel ist kein Download gespeichert.“
- Offline-Modus: Ein Tipp auf einen Merkliste-Titel öffnet die Titelseite aus den gespeicherten Details, auch wenn sie älter als sechs Stunden sind. Ohne gespeicherte Details erscheint ein klarer Hinweis statt einer Fehlerseite. Das gilt auch für Titel im gespeicherten Stand. Fehlen offline gespeicherte Folgen, sagt die Titelseite das jetzt ohne Fehlertext.
- Titelseite: Ohne Netz und im Offline-Modus versucht Nova nicht mehr, Details und Folgen neu zu laden. Sie nutzt den gespeicherten Stand und lädt neu, sobald wieder eine Verbindung da ist.
- Hinweis: Echte Gerätetests für den Offline-Modus stehen aus.

## Stand 0.9.112 (27.12.2026)

- Start: Ohne Netz oder bei langsamem Netz erscheint beim Start ein Dialog, ob Nova in den Offline-Modus wechseln soll. Der Offline-Modus zeigt Weiterschauen, Merkliste, Downloads und den zuletzt geladenen Stand der Startseite. Im Hintergrund wird alles aktualisiert, sobald eine Verbindung da ist.
- Start: Scheitert die Startseite, zeigt Nova den zuletzt gespeicherten Stand statt eines leeren Fehlerbildschirms. Ohne gespeicherten Stand erscheint ein Hinweis mit „Offline-Modus“ und „Nochmal versuchen“.
- Hinweis: Echte Gerätetests für den Offline-Start mit Flugmodus und langsamem Netz stehen aus.

## Stand 0.9.111 (27.12.2026)

- Player: Das Entfernen des gemerkten Anbieters läuft jetzt über einen gemeinsamen Helfer. Er setzt den Zustand zurück, löscht den Eintrag und schreibt die Protokollzeile mit Grund. Die Protokollzeile `Gemerkter Anbieter entfernt` erscheint jetzt auch beim Entfernen nach einem langsamen Start (`Grund=langsamer Start oder langer Puffer`).
- Hinweis: Echte Gerätetests für das Entfernen des gemerkten Anbieters stehen aus.

## Stand 0.9.110 (27.12.2026)

- Player: Scheitert die automatische Wiederaufnahme nach einem Wiedergabefehler an allen Anbietern und startet keiner, wird der gemerkte Eintrag jetzt ebenfalls entfernt, wenn der gemerkte Anbieter für die gewählte Spur im Angebot war. Das Protokoll schreibt dann `Grund=Wiederaufnahme ohne Start`.
- Hinweis: Echte Gerätetests für das Entfernen des gemerkten Anbieters stehen aus.

## Stand 0.9.109 (27.12.2026)

- Player: Scheitert der gemerkte schnelle Anbieter eines Titels beim Auflösen und startet kein Anbieter, weil die gewählte Spur fehlt, wird der Eintrag jetzt ebenfalls entfernt. War der gemerkte Anbieter nicht im Angebot, bleibt er.
- Hinweis: Echte Gerätetests für das Entfernen des gemerkten Anbieters stehen aus.

## Stand 0.9.108 (27.12.2026)

- Player: Scheitert der gemerkte schnelle Anbieter eines Titels beim Auflösen oder verliert er die parallele Prüfung und startet ein anderer Anbieter langsam (mehr als 15 Sekunden bis zum ersten Bild oder mehr als 5 Sekunden Puffer), wird der Eintrag jetzt ebenfalls entfernt. Das gilt auch nach „Trotzdem abspielen“ oder einer Wiederaufnahme auf einer anderen Spur; ein schneller Start auf einer anderen Spur merkt weiterhin nichts. War der gemerkte Anbieter gar nicht im Angebot, bleibt er.
- Hinweis: Echte Gerätetests für das Entfernen des gemerkten Anbieters stehen aus.

## Stand 0.9.107 (26.12.2026)

- Player: Ist der gemerkte schnelle Anbieter eines Titels beim Start langsam oder puffert er lange, wird der Eintrag jetzt entfernt. Der Start gilt als langsam, wenn das erste Bild mehr als 15 Sekunden braucht oder die Wiedergabe bis dahin mehr als 5 Sekunden puffert. Andere Anbieter lösen den Eintrag nicht.
- Hinweis: Echte Gerätetests für das Entfernen des gemerkten Anbieters stehen aus.

## Stand 0.9.106 (26.12.2026)

- Player: Der schnelle Anbieter pro Titel wird nicht mehr nach der Zeit bis zum Abspiel-Link gemerkt. Nova misst jetzt die Zeit bis zum ersten Bild und die Pufferzeit bis dahin. Der Anbieter wird erst gemerkt, wenn das erste Bild erscheint, und nur bei einem schnellen Start: höchstens 15 Sekunden bis zum ersten Bild und höchstens 5 Sekunden Puffer. Sonst bleibt der bisherige Eintrag.
- Hinweis: Echte Gerätetests für die Messung bis zum ersten Bild stehen aus.

## Stand 0.9.105 (26.12.2026)

- Player: Der Start prüft die Anbieter der gewählten Tonspur jetzt gleichzeitig und beginnt mit dem ersten brauchbaren Stream. Die anderen Prüfungen werden dann abgebrochen. Fehlt die gewählte Tonspur überall, bleibt die Frage nach einer anderen Spur wie bisher.
- Player: Der schnellste funktionierende Anbieter wird pro Titel gemerkt und beim nächsten Start zuerst geprüft. „Trotzdem abspielen“ mit einer anderen Spur ändert den gemerkten Anbieter nicht.
- Hinweis: Echte Gerätetests für den schnellen Player-Start stehen aus.

## Stand 0.9.104 (26.12.2026)

- Player (Handy): Fehlt beim Folgenwechsel die bevorzugte Tonspur, hält die App die CPU nicht mehr wach, während die Frage nach einer anderen Spur offen ist. Das Gerät kann schlafen, bis der Nutzer die Folge startet oder abbricht. Beim Start hält die App die CPU wieder wach, bis der neue Player läuft. Fire TV bleibt unverändert.
- Hinweis: Echte Gerätetests für den Fall mit fehlender Spur bei gesperrtem Bildschirm stehen aus.

## Stand 0.9.103 (26.12.2026)

- Player (Handy): Beim Folgenwechsel bleibt die CPU jetzt wach, bis die nächste Folge startet. Das gilt auch bei gesperrtem Bildschirm, wenn die nächste Folge lange lädt. Endet die Wiedergabe ohne nächste Folge, wird die CPU nicht mehr wach gehalten und das Gerät kann schlafen. Fire TV bleibt unverändert.
- Hinweis: Echte Gerätetests für Sperrbildschirm und Folgenwechsel im Hintergrund stehen aus.

## Stand 0.9.102 (26.12.2026)

- Player (Handy): Bei gesperrtem oder ausgeschaltetem Bildschirm läuft der Ton weiter. In der Benachrichtigung und auf dem Sperrbildschirm gibt es Pause, 10 Sekunden zurück, 10 Sekunden vor und „Nächste Folge“; Kopfhörer- und Bluetooth-Tasten steuern die Wiedergabe ebenfalls. Die Steuerung erscheint auch während der Wiedergabe in der App. Fire TV bleibt unverändert.
- Hinweis: Echte Gerätetests für Sperrbildschirm, Benachrichtigungen und Kopfhörertasten stehen aus.

## Stand 0.9.101 (26.12.2026)

- Stabilität: Die App startet wieder zuverlässig. Die 0.9.100 stürzte direkt nach dem Start ab, weil die Verkleinerung der Release-APK eine Compose-Klasse umbenannt hatte, die die App beim Start unter ihrem alten Namen sucht. Eine neue Schutzregel hält diese Klasse jetzt unverändert.
- Hinweis: Wer 0.9.100 nicht starten kann, installiert die neue APK einmal von der Release-Seite. Die Signatur ist gleich, die Daten bleiben erhalten.
- Hinweis: Der Start der Release-Version wurde im Android-Emulator geprüft. Echte Gerätetests für PiP, WLAN-Übertragung, Anmeldungen, Downloads und Update-Installation stehen weiter aus.

## Stand 0.9.100 (25.12.2026)

- Player: Bild-im-Bild (PiP) auf Handys ab Android 8. Beim Verlassen der App läuft das Video im kleinen Fenster weiter; Steuerung und Folge-Hinweis sind dort ausgeblendet. Fire TV hat kein PiP und bleibt unverändert.
- WLAN-Übertragung: Fortschritt, Meine Liste und Einstellungen lassen sich ohne Konto und ohne Server vom Handy auf den TV übertragen. Der TV zeigt einen 16-stelligen Einmalcode; die Übertragung ist verschlüsselt und der Code wird nicht im WLAN gesendet. Beide Geräte brauchen die aktuelle Nova-Version.
- Sicherung: Die Sicherung enthält jetzt auch Direkt-Download und die Skip-Einstellungen. Der Import wartet auf die gespeicherten Listen, übernimmt einen langsamen Import vollständig und meldet einen Fehler, wenn die Listen nicht geladen werden.
- Downloads: Klare HLS-Abschnitte werden direkt in die Datei geschrieben und sind auf 64 MB begrenzt, geschützte auf 16 MB. Der Fortschritt wird nicht mehr nach jedem Abschnitt gespeichert; ein unterbrochener Download setzt an einem ganzen Abschnitt wieder auf.
- Anime und Quellen: Der Serienstream-Anime-Index wird auf dem Gerät gespeichert und im Hintergrund gelesen. Die Neue-Folgen-Prüfung läuft für mehrere Titel parallel und begrenzt die Zahl der gleichzeitigen Abfragen. Filmo speichert Seitenzahl und Buchstaben-Startseiten im Quellobjekt.
- Stabilität und Sicherheit: Zugangsdaten und Metadaten-Anfragen laufen nur noch über HTTPS. Antworten, Sicherungen und Warteschlangen haben Größenlimits; Dateien werden atomar geschrieben. Das Tracking gleicht pro Profil nur einmal gleichzeitig ab. Einstellungen, Listen und Diagnose lesen und schreiben nicht mehr auf dem Hauptthread.
- Updates: Die Release-APK wird mit R8 verkleinert und signiert. Vor der Installation prüft Nova Signatur und Paketname der neuen APK und zeigt sonst eine klare Meldung. Die CI baut auf `main` zusätzlich die Release-APK.
- Hinweis: Sichtprüfung und Gerätetests stehen aus (PiP, WLAN-Übertragung, Anmeldungen, Downloads, Update-Installation).

## Stand 0.9.99 (24.12.2026)

- Schnellinfo und Knopfbeschreibungen: Die Bereichsauswahl in den Einstellungen gilt jetzt nur noch für das automatische Anzeigen nach der Wartezeit. Langer Druck, die Menü-Taste und die gehaltene Auswahltaste funktionieren in allen Bereichen, auch bei ausgeschalteter Wartezeit. Die Hinweise in den Einstellungen sagen das jetzt deutlich.
- Hinweis: Sichtprüfung und Gerätetests stehen aus.

## Stand 0.9.98 (24.12.2026)

- Einstellungen: Die Reihenfolge der Hauptkategorien und Bereiche auf der Startseite bestimmt jetzt auch, was zuerst geöffnet wird. Steht z. B. „Anime“ oder „Suche“ an erster Stelle, öffnet die Startseite damit. Beim Wechsel der Kategorie öffnet sich der erste Bereich in der gewählten Reihenfolge.
- Meine Liste: Die Filter für Filme, Serien und Anime folgen jetzt derselben Reihenfolge wie die Hauptkategorien auf der Startseite. Das gilt für Weiterschauen und für die gemerkten Titel. Ein gewählter Filter bleibt bei einer geänderten Reihenfolge erhalten.
- Hinweis: Sichtprüfung und Gerätetests stehen aus.

## Stand 0.9.97 (24.12.2026)

- Knopfbeschreibungen: Jetzt haben auch die Knöpfe eine Beschreibung, die bisher ganz ohne waren. Die Schalter in den Einstellungen erklären, was sie ein- und ausschalten: Tracking, paralleles Senden, automatischer Abgleich, Pausenstände, Skip-Dienste, automatisches Überspringen und externe Metadaten. Die Chips für Skip-Typen, Importquelle, Anime-Zuordnung und parallele Ziele sagen, was die Auswahl bewirkt. „Trotzdem abspielen“ im Player erklärt, dass eine andere Tonspur gilt, und die Chips der früheren Suchen sagen, dass der Begriff wieder ins Suchfeld kommt. Der Knopf „Abmelden“ bei MAL trennt das Konto mit Hinweis auf die Folge.
- Hinweis: Sichtprüfung und Gerätetests stehen aus.

## Stand 0.9.96 (24.12.2026)

- Knopfbeschreibungen: Texte, die nur die Aktion wiederholt haben, erklären jetzt den Zusammenhang oder die Folge. „Zurück“ sagt, dass die Ansicht geschlossen wird, „Merken“ sagt, dass der Titel in „Meine Liste“ erscheint, und „Gesehene ausblenden“ sagt, dass der Fortschritt bleibt. Auch die übrigen Texte auf Titelseiten, in Listen, im Player und in den Einstellungen sind klarer. Fehlende Beschreibungen im Update-Dialog sind ergänzt.
- Einstellungen: Unter „Allgemein → Darstellung“ lässt sich jetzt wählen, ob die gespeicherten Titel „Merkliste“ oder „Favoritenliste“ heißen. Standard ist „Merkliste“ mit dem Knopf „Merken“ und „In Merkliste“; „Favoritenliste“ nutzt weiter „Favoriten“ und „In Favoriten“. Die Wahl gilt sofort in der ganzen App und wird in Sicherungen übernommen.
- Hinweis: Sichtprüfung und Gerätetests stehen aus.

## Stand 0.9.95 (24.12.2026)

- Schnellinfo: Die Wartezeit bis zur Schnellinfo steht jetzt standardmäßig auf 6 Sekunden. Wer schon eine andere Zeit gewählt hat, behält sie.
- Knopfbeschreibungen: Die Beschreibungen der Auswahl-Knöpfe sagen jetzt, was die Wahl bewirkt, statt nur den Namen zu wiederholen (z. B. „Beliebt“ zeigt die beliebtesten Titel und die Weiterschauen-Reihe). Auch die übrigen Auswahl-Knöpfe auf Start, in Meiner Liste, auf der Titelseite, in der Suche und in den Einstellungen haben eigene Texte.
- Einstellungen: Unter „Allgemein → Schnellinfo“ lässt sich jetzt je Bereich einstellen, wo Knopfbeschreibungen erscheinen: Start, Suche, Personen, Meine Liste, Weiterschauen, Titelseite, Player und Einstellungen. Standardmäßig sind Start und Einstellungen aus. Der alte Ein/Aus-Schalter entfällt; alte Einstellungen und Sicherungen werden übernommen.
- Hinweis: Echte Gerätetests für Fokus, Fernbedienung und Sichtprüfung stehen aus.

## Stand 0.9.94 (24.12.2026)

- Tracking: Beim Senden an Simkl und MDBList wird jetzt die Antwort geprüft. Meldet der Dienst einen Eintrag unter `not_found`, gilt er nicht mehr als übertragen: Die Zeile bleibt offen, steht nicht mehr auf „Gesendet“ und der Fehler erscheint im Abgleichbericht. Bei Simkl gehen für Filme, Serien und Anime zusätzlich `title` und `year` mit, damit der Dienst auch ohne passende ID zuordnen kann.
- Tracking: MAL prüft nach dem Senden die zurückgemeldete Folgenzahl. Hat MAL weniger Folgen übernommen als gesendet, gilt der Eintrag nicht als übertragen.
- Tracking: Anime-Folgen ohne MAL-Episodenzuordnung bleiben nicht mehr dauerhaft auf „Zuordnung fehlt“. Bei Simkl sendet Nova die absolute Folgennummer, wie beim Import auf der Titelseite. Bei MAL geht das nur, wenn die Metadaten keine MAL-ID haben, weil spätere Staffeln sonst ein eigener MAL-Eintrag sein können.
- Hinweis: Echte Konto- und Gerätetests für Simkl, MDBList und MAL stehen weiterhin aus.

## Stand 0.9.93 (23.12.2026)

- Schnellinfo: Unter „Allgemein → Schnellinfo“ ist die Wartezeit wählbar (2, 4, 6 oder 8 Sekunden). Langer Druck und die Menü-Taste öffnen sie weiter sofort. Außerdem lässt sich je Bereich einstellen, wo sie nach der Wartezeit erscheint: Startseite, Suche, Personen, Meine Liste und Weiterschauen-Kacheln.
- Schnellinfo: Sie erscheint jetzt auch in „Meine Liste“ bei Weiterschauen, Favoritenliste und Neuen Folgen sowie bei den Weiterschauen-Kacheln auf der Startseite. Wartezeit, langer Druck, Menü-Taste und Schließen sind wie im Poster-Raster; die Daten kommen aus demselben Cache wie die Titelseite.
- Downloads: Beim Löschen entfernt Nova jetzt auch zurückgebliebene leere Ordner unter „Filme/Nova“, auch wenn Android die Datei über die Medienbibliothek gelöscht hat.
- Handy: Auf schmalen Bildschirmen bricht die Knopfreihe auf der Titelseite um, damit der Favoriten-Knopf nicht abgeschnitten wird. In den Einstellungen nutzen alle Zeilen die volle Breite, und lange Knopfreihen umbrechen.
- Knopfbeschreibungen: Knöpfe zeigen eine kurze Beschreibung mit derselben Wartezeit wie die Schnellinfo, beim langen Drücken und mit der Menü-Taste. Ein Schalter in den Einstellungen schaltet sie an und aus.
- Hinweis: Echte Gerätetests für Fingertipp, langen Druck, Fernbedienung, Sichtprüfung und Ordner-Löschen auf dem Gerät stehen aus.

## Stand 0.9.92 (23.12.2026)

- Titellisten: Hat ein Titel den Fokus, öffnet sich nach 4 Sekunden eine Schnellinfo mit vollem Namen, Beschreibung und Besetzung. Dasselbe passiert beim langen Drücken der Auswahltaste am TV, per Menü-Taste der Fernbedienung und per langem Antippen am Handy. Zurück, OK oder die Menü-Taste schließen sie wieder.
- Titelseite: Zeigt jetzt auch Besetzung und Regie.
- Hinweis: Echte Gerätetests für Fokus, Fernbedienung und Sichtprüfung stehen aus.

## Stand 0.9.91 (23.12.2026)

- TV-Darstellung: Texte ohne eigene Farbe sind im TV-Layout jetzt hell statt dunkel. Das betrifft auch die Namen der Hauptkategorien und Bereiche in der Reihenfolge-Einstellung.
- Hinweis: Echte Gerätetests für die TV-Darstellung stehen aus.

## Stand 0.9.90 (23.12.2026)

- Start: „Mehr laden“ bleibt jetzt auch beim Wechsel zwischen beliebten Gruppen, Buchstaben und Genres erhalten. Wechselt man zurück, stehen die geladenen Titel wieder da. Erst ein Wechsel der Subkategorie (Beliebt, A–Z, Genre, Suche) oder der Hauptkategorie (Filme, Serien, Anime) schließt sie.
- Einstellungen: Unter „Allgemein → Startseite“ lässt sich die Reihenfolge der Hauptkategorien (Filme, Serien, Anime) und der Bereiche (Beliebt, A–Z, Genre, Suche) mit „Hoch“ und „Runter“ selbst festlegen. Die Startseite zeigt sie sofort in dieser Reihenfolge.
- Hinweis: Echte Gerätetests für das Wechseln und Zurückkehren, für die Titelseite und die Bedienung per Fernbedienung stehen aus.

## Stand 0.9.89 (23.12.2026)

- Start: In „Beliebt“, „A–Z“ und „Genre“ bleiben die nach „Mehr laden“ geladenen Titel offen, wenn man eine Titelseite öffnet und zurückkommt. Gruppe, Buchstabe und Genre bleiben dabei erhalten.
- Die geladenen Titel schließen sich erst wieder, wenn man die Subkategorie (Beliebt, A–Z, Genre, Suche) oder die Hauptkategorie (Filme, Serien, Anime) wechselt.
- Hinweis: Echte Gerätetests für das Öffnen einer Titelseite und die Rückkehr stehen aus.

## Stand 0.9.88 (23.12.2026)

- Übertragung: Favoritenliste, Fortschritt und Einstellungen lassen sich im gleichen WLAN von einem Gerät auf das andere übertragen, ohne Konto und ohne Server. Am TV startet man „Vom Handy empfangen“ und sieht einen Code für diese Übertragung; am Handy wählt man „Ans TV senden“. Zugangsdaten und Schlüssel bleiben auf dem Gerät.
- Update: Eine neue Version wird still im Hintergrund geladen, solange die App offen ist und eine Verbindung ohne Datenlimit anliegt (meist WLAN). Der Update-Dialog zeigt dann „Update bereit“ und installiert sofort. Wechselt die Verbindung auf mobile Daten, bricht das Vorladen ab. Der Schalter „Update im Hintergrund laden“ steht in den Einstellungen unter „Sicherung & Updates“.
- Hinweis: Echte Gerätetests für die Übertragung im WLAN und das Vorladen stehen aus. Braucht das WLAN keine Rundrufe (UDP-Broadcast), findet das Handy den TV nicht.

## Stand 0.9.87 (23.12.2026)

- Tracking: Beim Öffnen einer Titelseite fragt Nova den aktuellen Stand jetzt auch bei MDBList und MAL direkt ab. Der zuletzt gespeicherte Stand wird nur genutzt, wenn die Abfrage fehlschlägt oder der Dienst keinen Einzelabruf erlaubt.
- MDBList: Der Einzelabruf liest die gesehenen Folgen und den Pausenstand des Titels. Braucht der Titel eine ID, die der Einzelabruf nicht kennt, liest Nova den ganzen Konto-Stand.
- Hinweis: Der Abruf beim Öffnen braucht eine Verbindung zum Dienst. Echte Konto- und Gerätetests stehen weiter aus.

## Stand 0.9.86 (23.12.2026)

- Tracking: Beim Öffnen einer Titelseite fragt Nova den aktuellen Stand jetzt direkt bei Simkl ab (einzelner Titel-Abruf mit Folgen). Der zuletzt gespeicherte Stand wird nur genutzt, wenn die Abfrage fehlschlägt. Beim Wechsel der Staffel wird nicht erneut abgefragt.
- Simkl: Ist ein Titel nicht mehr im Simkl-Konto, werden alte gesehene Folgen nicht mehr aus dem gespeicherten Stand übernommen.
- Hinweis: Der Abruf beim Öffnen braucht eine Verbindung zu Simkl. Echte Konto- und Gerätetests stehen weiter aus.

## Stand 0.9.85 (23.12.2026)

- Tracking: Beim Öffnen einer Titelseite sucht Nova den Titel jetzt bei der Importquelle (z. B. Simkl), ordnet ihn automatisch zu und übernimmt gesehene Folgen und Pausenstände. Das klappt auch bei Titeln, die nicht in Nova laufen oder nur auf der Merkliste stehen. Beim Wechsel der Staffel wird der Stand ebenfalls übernommen.
- Merkliste und Anime: Simkl-Titel werden auch über Simkl- und TMDB-IDs erkannt. Fehlt die MAL-ID, nutzt Nova die ID aus dem Simkl-Eintrag, damit Folgen zugeordnet werden können.
- Titelseite: „Nicht zugeordnet“ und „Zuordnen“ erscheinen nur noch bei Titeln mit Fortschritt oder auf der Merkliste. Ein gebundener Dienst zeigt seinen Stand weiter.
- Hinweis: Wer Simkl vor 0.9.84 verbunden hatte, tippt einmal auf „Jetzt abgleichen“. Echte Konto- und Gerätetests stehen weiter aus.

## Stand 0.9.84 (23.12.2026)

- Simkl: Die Zuordnung sucht Serien jetzt unter dem richtigen Suchtyp. „Dexter“ und andere Serien erscheinen im Zuordnungsdialog. Treffer mit nur einer Simkl-ID lassen sich zuordnen und senden.
- Simkl: Der Abgleich liest jetzt externe IDs und gesehene Folgen mit ein. Titel aus der eigenen Liste werden damit automatisch zugeordnet, und der Simkl-Stand wird übernommen. Anime wird dabei richtig gelesen.
- Einstellungen: Nach dem Verbinden von Simkl, MDBList oder MAL startet der Abgleich automatisch, wenn „Automatisch abgleichen“ an ist.
- Hinweis: Wer Simkl schon vor diesem Update verbunden hatte, tippt einmal auf „Jetzt abgleichen“, damit der alte Stand neu geladen wird. Echte Konto- und Gerätetests stehen weiter aus.

## Stand 0.9.83 (23.12.2026)

- Suche: Neben dem Suchfeld gibt es jetzt einen Mikrofon-Knopf für die Sprachsuche. Der Knopf erscheint nur, wenn das Gerät einen Sprachdienst hat, und ist auch mit der TV-Fernbedienung erreichbar. Der erkannte Text landet im Suchfeld und startet die Suche; Zwischentexte erscheinen schon während des Sprechens. Beim ersten Druck fragt die App nach der Mikrofon-Berechtigung.
- TV-Fernbedienung: In Textfeldern verlassen Links und Rechts ein nicht bearbeitetes Feld jetzt wieder. Damit bleibt der Mikrofon-Knopf auch bei gefülltem Suchfeld erreichbar.
- Hinweis: Die Sprachsuche ist auf einem Gerät noch nicht getestet.

## Stand 0.9.82 (23.12.2026)

- Tracking: Die Client-IDs für Simkl, MAL und MDBList werden jetzt beim Release aus GitHub-Repository-Variablen gelesen und in die App eingebaut. Eine Codeänderung ist dafür nicht nötig. Fehlen die Variablen oder sind sie leer, bleiben die IDs leer und die App zeigt weiter „Client-ID fehlt“.
- MDBList: Mit eingetragener Client-ID lässt sich MDBList per Gerätecode mit dem eigenen Konto verbinden. Der eingebaute API-Schlüssel für Metadaten und ein eigener MDBList-Schlüssel fürs Tracking bleiben unverändert.
- Hinweis: Echte Konto- und Gerätetests mit Simkl, MAL und MDBList stehen weiter aus.

## Stand 0.9.81 (22.12.2026)

- Tracking (optional, standardmäßig aus): In den Einstellungen lässt sich Tracking einschalten und mit eigenen Konten bei Simkl, MDBList und MAL verbinden. Simkl und MDBList nutzen Gerätecode, MAL eine eingefügte Redirect-URL. MDBList nutzt ein eigenes Konto mit eigenem API-Schlüssel oder OAuth und nie den eingebauten Metadaten-Schlüssel.
- Eine Importquelle je Bereich (Film/Serie und Anime) liefert den Stand; optional lassen sich parallele Ziele einstellen, an die nur gesendet wird. Gesehen-Status und Pausenstände werden abgeglichen; Pausenstände gibt es nur bei Simkl und MDBList, MAL hat keinen. Konflikte werden gespeichert und lassen sich lokal oder remote auflösen.
- Titelseite: Trackervermerk und manuelles Zuordnen über die Dienstsuche. Manuell gebundene Titel bleiben manuell und werden nicht automatisch überschrieben. Falsche oder fehlende Zuordnungen werden nicht in die Bibliothek geschrieben; nicht zugeordnete Einträge stehen im Bericht. Importierte Pausenstände werden beim Öffnen einer Folge übernommen.
- Hinweis: Echte Konto- und Gerätetests mit Simkl, MDBList und MAL stehen noch aus; Tracking ist daher als ungeprüft markiert. Die Simkl- und MAL-Client-IDs sind in diesem Build leer, diese Dienste zeigen „Client-ID fehlt“ und lassen sich nicht verbinden. MDBList funktioniert mit eigenem API-Schlüssel. Einen lokalen Listenstatus (Planen, Pausiert usw.) setzt Nova nicht; Statusangaben werden nur von der Importquelle übernommen.

## Stand 0.9.80 (22.12.2026)

- Direkt-Download: In den Einstellungen unter „Allgemein“ gibt es jetzt den Schalter „Direkt-Download (MP4)“. Ist er an, bevorzugt Nova beim Herunterladen einen direkten MP4-Stream statt TS. Die Auflösung kann kleiner sein, die Datei ist dann oft kleiner. Gibt es keinen passenden MP4-Stream, lädt Nova wie bisher.
- Download-Dialog: Bei Folgen zeigt der Download-Dialog denselben Schalter mit dem Hinweis, dass die Auflösung schlechter sein kann. Die Wahl gilt auch für weitere Downloads.

## Stand 0.9.79 (21.12.2026)

- Pausieren im Reiter „Offline“: Wartende und laufende Downloads haben jetzt einen Pausieren-Knopf. Pausierte Downloads behalten ihre bisher geladenen Daten und lassen sich mit dem Fortsetzen-Knopf später manuell weiterladen. Sie laufen nicht von selbst weiter und halten den Vordergrunddienst nicht wach. Nach einem Neustart der App bleiben pausierte Downloads pausiert.
- Größenanzeige: Laufende und pausierte Downloads zeigen im Reiter „Offline“ und auf der Detailseite die bereits geladene Größe und die Gesamtgröße. Bei HLS wird die Gesamtgröße aus den bisherigen Abschnitten geschätzt und mit „ca.“ gekennzeichnet. Ist keine Gesamtgröße bekannt, wird die geladene Größe angezeigt.
- Dateiformat: HLS-Transportströme werden als .ts (MPEG-Transportstrom) gespeichert, fragmentierte HLS- und direkte Streams als .mp4 bzw. in ihrem Ursprungsformat. Es wird nichts umgerechnet. .ts lässt sich in VLC, Kodi, MX Player, mpv und vielen Fernsehern abspielen; manche eingebauten Galerie- oder Standardplayer benötigen MP4.

## Stand 0.9.78 (21.12.2026)

- HLS-Downloads setzen nach einem Absturz zuverlässig am gespeicherten Stand fort. Der Speicherort der Zieldatei wird schon vor dem ersten Abschnitt gesichert, und nach jedem Abschnitt wird der Fortschritt gespeichert, bevor weitere Daten geladen werden.
- Sind nach einem Absturz schon Abschnitte geschrieben, aber noch nicht gespeichert, wird die Datei auf den letzten gespeicherten Stand gekürzt und von dort weitergeladen. Klappt das Kürzen nicht, werden die restlichen Abschnitte ab dem gespeicherten Stand über die zusätzlichen Bytes geschrieben und die Datei am Ende auf die genaue Größe gebracht. So beginnt der Download nicht komplett von vorn.
- Auch wenn eine HLS-Adresse die Endung .m3u8 nicht zeigt, wird ein vorhandener Teil-Download jetzt beim Fortsetzen berücksichtigt.

## Stand 0.9.77 (21.12.2026)

- Downloads im Hintergrund: Ein Vordergrund-Dienst mit Fortschrittsbenachrichtigung hält laufende Downloads am Leben, wenn die App im Hintergrund ist. Auch bei ausgeschaltetem Bildschirm läuft der Download weiter. Wird der App-Prozess trotzdem beendet, bleiben die Aufgaben gespeichert und laufen beim nächsten Start weiter.
- Fortschritt überall sichtbar: Auf der Detailseite stehen bei Folgen und Filmen Prozentzahl, Balken und Fehlermeldungen direkt an der Zeile bzw. am Knopf. Der Reiter „Offline“ zeigt weiterhin alle Downloads, und die Benachrichtigung zeigt den Fortschritt außerhalb der App. Ab Android 13 fragt Nova beim ersten Download nach der Benachrichtigungs-Erlaubnis.
- Mehr Serien-Streams: AES-128-verschlüsselte HLS-Abschnitte werden entschlüsselt. Master-Listen mit getrenntem Ton nutzen eine Variante mit enthaltenem Ton, wenn es eine gibt. Streams mit getrenntem Ton ohne solche Variante oder mit anderem Schutz werden mit sichtbarer Fehlermeldung abgelehnt.
- Der Offline-Zähler im Reiter „Meine Liste“ zählt jetzt auch wartende, laufende und fehlgeschlagene Downloads mit.

## Stand 0.9.76 (21.12.2026)

- Downloads fortsetzen: Unfertige Serien-Downloads setzen nach einem Absturz auch dann fort, wenn ein Abschnitt schon geschrieben, aber noch nicht gespeichert war. Die unfertige Datei in `Movies/Nova` wird dabei auf den zuletzt gespeicherten Stand gekürzt und ab dem letzten gesicherten Abschnitt weitergeladen, statt komplett von vorn zu beginnen. Kürzt der Speicher die Datei nicht, startet der Download sicher neu.

## Stand 0.9.75 (21.12.2026)

- Downloads fortsetzen: Wartende und angefangene Downloads werden gespeichert. Nach einem App-Abbruch erscheinen sie beim nächsten Start wieder unter „Meine Liste“ im Reiter „Offline“ und laufen automatisch weiter. Angefangene Folgen werden ab dem letzten fertigen Abschnitt fortgesetzt, Filme und andere einzelne Dateien ab der zuletzt geschriebenen Stelle. Unterstützt der Anbieter das Fortsetzen nicht, startet der Download neu. Unfertige Reste alter Läufe werden aufgeräumt; Dateien, die zu gespeicherten Aufgaben gehören, bleiben erhalten.
- Fortschritt: Im Reiter „Offline“ steht jeder laufende Download mit Prozentzahl und Balken. Wartende Downloads zeigen „Wartet“, fehlgeschlagene die Fehlermeldung. Ist die Gesamtgröße unbekannt, läuft der Balken ohne Prozentzahl. Fehlgeschlagene Downloads bleiben nach einem Neustart sichtbar und lassen sich entfernen oder neu starten.
- Speicher: Beim Fortsetzen wird die unfertige Datei in `Movies/Nova` direkt weiterbeschrieben, über die Mediathek ab Android 10 oder die `.part`-Datei auf älteren Geräten. Es entsteht keine zweite Kopie.

## Stand 0.9.74 (21.12.2026)

- Downloads: Filme und Folgen lassen sich in Nova offline speichern. Die Dateien liegen frei zugänglich unter `Movies/Nova` mit Unterordnern je Titel und Staffel. Folgen heißen wie in der Oberfläche mit Staffel, Episode und Titel, Filme mit ihrem Titel.
- Auswahl: Bei Serien und Anime bietet der Download-Knopf je Folge drei Möglichkeiten: nur diese Folge, restliche Folgen der Staffel ab dieser Folge oder die ganze Staffel. Bei Filmen gibt es auf der Detailseite einen einfachen Knopf für den Film.
- Offline abspielen: „Meine Liste“ hat einen Reiter „Offline“. Er zeigt laufende und fertige Downloads nach Titel und Staffel. Tippen spielt eine Datei als „Offline abspielen“ ohne Netz ab; die nächste geladene Folge wird weiter angeboten. Geladene Filme haben auf der Detailseite ebenfalls „Offline abspielen“.
- Löschen und Aufräumen: Einzelne Folgen, Fehler und laufende Downloads lassen sich direkt in der Offline-Liste entfernen, ganze Titel mit einem Knopf. Dateien werden auch im Ordner gelöscht, leere Ordner bleiben nicht zurück. Fehlen Dateien außerhalb von Nova gelöscht, verschwinden sie aus der Liste; abgebrochene Downloads hinterlassen keine Reste.
- Speicher: Ab Android 10 schreibt Nova über die Mediathek, davor direkt in den Ordner. Auf Android 9 und älter fragt Nova nach der Speicherberechtigung. Geschützte, getrennt vertonte oder Live-Streams werden nicht gespeichert.

## Stand 0.9.73 (21.12.2026)

- DNS: Der DNS-Test prüft jetzt nicht nur, ob ein Name aufgelöst wird, sondern auch, ob die Antwort für die Quelle brauchbar ist. Unbrauchbare Adressen wie 0.0.0.0, lokale, private oder reservierte Adressen gelten nicht als Erfolg. Die App lädt die Quellseite über die aufgelöste Adresse und prüft, ob eine echte Quellseite erscheint und keine Sperr- oder Fehlerseite. Der Testtext zeigt an, für wie viele Quellen eine brauchbare Antwort vorliegt.

## Stand 0.9.72 (21.12.2026)

- DNS: Auswahl der DNS-Server und DNS-Test nutzen jetzt in Dialog und Einstellungen dieselbe Oberfläche. Serverliste, Hinweis, Test-Knopf und Ergebnis bleiben dadurch an beiden Stellen gleich. Im Dialog wird die Auswahl weiter erst mit „Übernehmen“ gespeichert, in den Einstellungen weiter sofort.

## Stand 0.9.71 (21.12.2026)

- DNS: In den Einstellungen lässt sich ein anderer DNS-Server wählen. Die Auswahl nutzt DNS über HTTPS und gilt sofort für Quellen, Anbieter, Cover und Wiedergabe. „System“ bleibt Standard; ein Test-Knopf prüft die aktiven Quell-Domains.
- Quellen: Scheitern die Film Quelle, Serien Quelle oder Anime Quelle nur wegen eines DNS-Problems oder einer Sperrseite auf allen Domains, zeigt Nova einen Dialog. Dort lässt sich direkt ein anderer DNS-Server wählen und testen, ohne Umweg über die Einstellungen. Der Dialog erscheint nicht im Player und nicht bei reinen Zeitüberschreitungen.

## Stand 0.9.70 (21.12.2026)

- Quellen: Bei einem Domainwechsel prüft Nova die Alternativdomains gleichzeitig statt nacheinander und wartet nicht auf die Domainliste, wenn eine bekannte Alternative erreichbar ist. Antwortet die Domainliste nicht, laufen ihre Skripte parallel und haben kürzere Zeitlimits. Das normale Laden bleibt unverändert.

## Stand 0.9.69 (21.12.2026)

- Quellen: Beim App-Start prüft Nova die Domains der Film Quelle, Serien Quelle und Anime Quelle. Ist eine Domain nicht erreichbar oder zeigt sie eine falsche Seite, holt Nova die aktuelle Adresse von der öffentlichen Domainliste der jeweiligen Quelle und nutzt die erste erreichbare Domain.
- Quellen: Scheitert später eine Seitenanfrage, probiert Nova die bekannten Alternativdomains. Eine funktionierende Domain wird übernommen; alte gespeicherte Links werden auf die neue Domain umgeschrieben. Umleitungen auf eine neue Domain werden erkannt und übernommen.
- Quellen: Bei der Film Quelle werden nach einem Domainwechsel auch die Anbieter-Kennungen neu geladen. Domainwechsel und Fehler stehen anonym im Protokoll.

## Stand 0.9.68 (21.12.2026)

- Player: Bei einem Wiedergabefehler versucht Nova automatisch weiterzuspielen: zuerst wird derselbe Stream an der letzten Position neu geladen, danach werden die übrigen Anbieter der Reihe nach probiert (die gewählte Spur zuerst). Jeder Versuch, sein Ergebnis und der Grund stehen im Protokoll; die Position wird vorher gespeichert.
- Player: Sind alle Anbieter erfolglos, erscheint die Fehlermeldung mit „Andere Quelle versuchen“.

## Stand 0.9.67 (21.12.2026)

- Player: Das Protokoll schreibt jetzt Pause und Fortsetzen mit Grund (z. B. Benutzer, Audio-Fokus verloren, Audio-Ausgang getrennt, Fernbedienung), angehaltene Wiedergabe mit Unterdrückungsgrund, Pufferstart und Pufferende mit Pufferzeit sowie Fehler mit verständlicher Ursache, Kennung, Meldung, Ursachenkette, Position, Zustand, Anbieter und Pufferstatus.
- Player: Die Gründe sind so formuliert, dass der Protokollfilter sie nicht schwärzt. Links und Zugangsdaten werden weiterhin entfernt.

## Stand 0.9.66 (21.12.2026)

- TV: Die Nächste-Folge-Karte erscheint in den letzten 30 Sekunden weiter als Vorschau, übernimmt dort aber nicht mehr den Remote-Fokus; der Fokus bleibt beim Player. Erst am Ende wird die Karte fokussiert.
- TV: Von beiden Knöpfen der Karte führt D-Pad hoch oder runter zurück zu den TV-Steuerungen. Nach dem Ausblenden der Steuerungen holt D-Pad den Fokus wieder zum Player, statt die Karte zu fokussieren. Dialoge und die Smartphone-Bedienung bleiben unverändert.

## Stand 0.9.65 (21.12.2026)

- Player: Das Angebot für die nächste Folge erscheint wie bei Streamflix Reborn in den letzten 30 Sekunden vor Schluss und bleibt am Ende sichtbar. Bei Autoplay läuft der Countdown mit und die nächste Folge startet am Ende automatisch; ohne Autoplay oder ohne Freigabe der nächsten Staffel steht „Nächste Folge bereit“ mit „Jetzt starten“ bereit. „Abbrechen“ blendet das Angebot aus und stoppt Autoplay für diese Folge.
- Smartphone: Der Player folgt automatisch dem Lagesensor für Hoch- und Querformat, auch wenn die System-Auto-Drehung aus ist. Beim Verlassen wird die vorherige Ausrichtung wiederhergestellt.
- Smartphone: Ein Schloss-Knopf in den Steuerungen sperrt Berührungen und blendet die Steuerungen samt Titel und Skip-Knopf aus. Unten bleibt ein Entsperren-Knopf sichtbar; die Sperre gilt nur für die aktuelle Folge. TV bleibt unverändert.

## Stand 0.9.64 (21.12.2026)

- Anime-Suche: Kitsu wird beim Zusammenführen von Serienstream- und AniWorld-Treffern nicht mehr vorab gefragt. Zweifelhafte Serienstream-Anime-Titel bleiben in der Suche wie bisher stehen; die Suche wird nicht durch Kitsu-Aufrufe belastet.
- Detailseite: Wird ein zweifelhafter Serienstream-Anime-Titel geöffnet, prüft Nova einmalig Kitsu. Bestätigt sich die Dublette, öffnet sich stattdessen die AniWorld-Detailseite; sonst bleibt es bei Serienstream. Das Ergebnis wird für den laufenden App-Prozess gemerkt.
- Hinweis: Diese einzelne Prüfung beim Öffnen ist die einzige Ausnahme von der Regel, dass ausgeschaltete Dienste nicht gefragt werden; sie läuft unabhängig von den Schaltern für Metadaten und Skip-Dienste. Der Text in den Einstellungen nennt sie.

## Stand 0.9.63 (21.12.2026)

- Player: Titelanzeige und Skip-Knopf teilen sich eine obere Reihe. Der Skip-Knopf wird besonders im Smartphone-Hochformat nicht mehr von der Titelanzeige überdeckt; lange Texte werden umbrochen.
- Skip: Der lokale Knopf „Überspringen“ (3–120 s, einmal 85 s nach vorn) ist jetzt Standard und braucht keine externen Dienste. Skip-Dienste (AniSkip, TheIntroDB, IntroDB, AnimeSkip) lassen sich in den Einstellungen einschalten; Auto-Skip und AnimeSkip erscheinen nur bei eingeschalteten Diensten.
- Metadaten: Externe Metadaten (TMDB, MDBList, IMDb, Kitsu) sind standardmäßig aus und in den Einstellungen einschaltbar. Sind Skip-Dienste an, laufen sie als Abhängigkeit automatisch mit.
- Ablauf und Sicherung: Bei ausgeschalteten Diensten werden Metadaten-Abfragen, MAL-/TMDB-/TVDB-Zuordnungen, Skip-Provider, Kitsu-Vergleiche und entfernte Korrekturen ganz übersprungen. Die beiden Schalter werden in der Sicherung mitgesichert.

## Stand 0.9.62 (20.12.2026)

- Hoster: Der Byse-/Filemoon-Weg schreibt jetzt für jeden Schritt eine eigene Protokollzeile samt Fehlergrund: Details, Einstellungen, Challenge, Attest, Captcha, PoW, Verify, Playback, Entschlüsselung und Ergebnis. So ist im Protokoll sofort erkennbar, an welcher Stelle Filemoon scheitert. Alte spekulative Fallbacks für alte Felder und geratene Schlüsselpaare sind entfernt; die Schlüsselwahl folgt dem Player-Skript.
- Hoster: Filemoon und Byse senden die JWK-Koordinaten immer 32 Byte lang, dazu die Byse-Cookies und die Embed-Header. Die Proof-of-Work-Suche nutzt ihre Puffer wieder.
- Player: Auf dem Smartphone werden während der Wiedergabe Status- und Navigationsleiste ausgeblendet; beim Verlassen erscheinen sie wieder. Der Skip-Knopf auf dem Smartphone verschwindet nach sechs Sekunden und kommt bei Berührung mit den Steuerungen zurück; Puffern zählt dabei nicht als Pause.
- Metadaten: Gleichzeitige Abfragen für denselben Titel teilen sich jetzt eine laufende Auflösung. Details- und Folgen-Protokollzeilen erscheinen pro Besuch der Detailseite nur noch einmal, auch nach der Rückkehr aus dem Player.

## Stand 0.9.61 (20.12.2026)

- Hoster: Vidmoly wird jetzt über die Weiterleitung von AniWorld aufgelöst. Die App liest das Weiterleitungsziel und lädt die Vidmoly-Seite direkt mit kurzem Zeitlimit; klappt das nicht, versucht sie das Ziel der Weiterleitung.
- Netz: Die App bevorzugt IPv4-Adressen, damit eine gestörte IPv6-Route den Verbindungsaufbau nicht blockiert. Im Protokoll steht bei Weiterleitungen jetzt auch der Zielhost.

## Stand 0.9.60 (20.12.2026)

- Hoster: Der Filmo-Hoster Byse wird jetzt angeschlossen. Nach der Weiterleitung liest die App den `a.open`-Link aus und nutzt dafür den Byse-Weg.
- Hoster: Filemoon und Byse nutzen jetzt den Embed-/Playback-Weg mit kurzlebiger Anmeldung per Signatur, Proof-of-Work-Prüfung und AES-256-GCM-Entschlüsselung. Der bisherige einfache API-Weg bleibt als Rückfall.
- Player: Der Player nutzt den User-Agent des Streams, wenn der Hoster einen vorgibt. Manche CDNs binden die Wiedergabeadresse daran.

## Stand 0.9.59 (20.12.2026)

- Hoster: Vidmoly wird jetzt direkt erkannt. Die App liest die m3u8-Adresse aus dem `file:`-Muster der Vidmoly-Seite.
- Hoster: Filemoon wird jetzt über die Byse-API aufgelöst. Die verschlüsselten Wiedergabedaten werden mit AES-256-GCM entschlüsselt; als Referer und Origin dient der Player-Rahmen.

## Stand 0.9.58 (20.12.2026)

- Player-Protokoll: Bei der Anbieterwahl stehen jetzt der bevorzugte Hoster, die Tonspur, die Hoster der Seite und die versuchte Reihenfolge im Protokoll.
- Player-Protokoll: Der gewählte Hoster und die Fehlversuche davor stehen sofort beim Start der Wiedergabe im Protokoll, unabhängig von den Metadaten.
- Netz-Protokoll: Bei einer Weiterleitung steht der Zielhost dabei, zum Beispiel `aniworld.to/r → playmogo.com`.

## Stand 0.9.57 (20.12.2026)

- Ideenliste: Die Altcha-Prüfung für Serienstream ist als Idee 81 notiert, mit den Hinweisen zur Umsetzung und zur Abgrenzung zu AniWorld, Filmo, Doodstream und Byse.

## Stand 0.9.56 (20.12.2026)

- Weiterschauen: Nach dem Start einer Wiedergabe führt „Zurück“ jetzt zur Detailseite der Serie, des Anime oder des Films. Ein weiteres „Zurück“ führt dann dorthin, wo Weiterschauen genutzt wurde, also zur Startseite oder zu „Meine Liste“. Das gilt für angefangene und fertige Einträge.
- Updates: Die App lädt jetzt immer die neueste Version. Sie liest alle Releases und wählt die höchste Versionsnummer, statt nur das zuletzt erstellte Release zu nehmen. Entwürfe, Vorabversionen und Releases ohne APK-Datei werden übersprungen.

## Stand 0.9.55 (20.12.2026)

- Suche: Das Personen-Symbol in den Personen-Treffer-Karten ist jetzt schwarz auf hellem Orange, wie bei den anderen orangenen Elementen der App.

## Stand 0.9.54 (20.12.2026)

- Suche: Personen-Treffer sehen jetzt anders aus als die Chips des Suchverlaufs. Es sind kompakte Karten mit rundem orangem Personen-Symbol, fettem Namen, Rolle und Art darunter sowie einem Pfeil. So sind Personen auf einen Blick von Suchbegriffen zu unterscheiden.

## Stand 0.9.53 (19.12.2026)

- Weiterschauen: Ein fertiger Eintrag startet jetzt direkt die Fortsetzung, wie „Weiterspielen“ auf der Titelseite. Eine angefangene Folge wird an ihrer Stelle fortgesetzt; sonst startet die nächste ungesehene Folge, auch am Anfang der nächsten Staffel. Nur wenn alle Folgen fertig sind, öffnet sich die Titelseite.
- Weiterschauen: Die Fortsetzung beginnt bei der angeklickten Staffel. So wird auch bei ungeordnetem Sehen die richtige nächste Folge gefunden (z. B. Staffel 1 nach Staffel 2).

## Stand 0.9.52 (19.12.2026)

- Suche: Filme, Serien und Anime finden auch Personen wie Schauspieler, Regisseure und Produzenten. Personen erscheinen als Chips über den Titeln, mit Rolle und bei „Alle Kategorien“ zusätzlich mit der Art. Eine Suche nur nach Person zeigt keinen „Kein Treffer“-Hinweis; auf dem TV nimmt der erste Chip den Fokus, wenn keine Titel da sind.
- Personenseite: Ein Tipp auf eine Person zeigt ihre Filme, Serien oder Anime als Titel-Karten. Ein Tipp auf eine Karte öffnet die gewohnte Detailseite, Zurück führt zur Suche mit den vorherigen Ergebnissen. Serien-Personenseiten lassen Anime-Titel weiterhin weg.
- Suche: Personen werden aus den Suchvarianten und Kategorien zusammengeführt und ohne Dubletten angezeigt; dieselbe Person in mehreren Rollen bleibt sichtbar. Der Speicher-Cache hält Personen mit, sodass sie nach einem Rückweg sofort wieder da sind.

## Stand 0.9.51 (19.12.2026)

- Suche: Der Suchverlauf zeigt zum Löschen jetzt eine Mülltonne wie in der Favoritenliste statt des Textes „Verlauf löschen“.
- Weiterschauen: Serien und Anime bleiben auch nach einer fast fertigen oder fertigen Folge in der Liste. Eine frisch gestartete nächste Folge zählt ebenfalls. Fertige Filme bleiben draußen.
- Weiterschauen: Ein fertiger Eintrag öffnet die Titelseite, statt die Folge neu zu starten. Entfernen blendet fertige Einträge aus und lässt die gesehene Historie stehen. Die Detailseite bietet „Weiterspielen“ auch für eine frisch gestartete Folge an.

## Stand 0.9.50 (19.12.2026)

- Suche: Ein Antippen des Suchfelds öffnet den Suchverlauf wieder, auch wenn das Feld den Fokus behalten hat (z. B. auf dem Handy beim Öffnen der Tastatur).
- Suche: Suchtext und Ergebnisse bleiben beim Wechsel zwischen „Beliebt“, „A–Z“, „Genre“ und „Suche“ innerhalb der Hauptkategorie erhalten. Nur ein Wechsel zu einer anderen Hauptkategorie löscht sie; erneutes Antippen der aktiven Kategorie nicht. Alte Cover erscheinen nie unter anderem oder leerem Suchtext. Ergebnisse werden im Speicher bis zum App-Ende pro Bereich gehalten; eine Suche mit demselben Text zeigt das Ergebnis sofort, eine Suche mit anderem Text ersetzt es.
- Anime-Filter: Der Serienstream-Anime-Index wird beim App-Start im Hintergrund geladen und bis zum App-Ende im Speicher gehalten. Danach nutzen Serienansichten und die Anime-Suche den geladenen Index ohne erneutes Laden.

## Stand 0.9.49 (19.12.2026)

- Metadaten: TMDB liefert zusätzlich alternative Titel (z. B. „Hiiro no Kakera“, „Arcana Famiglia“, „Goddess Café Terrace“), wenn der Haupttitel vom Seitentitel abweicht. Bei exakter Titelähnlichkeit bleibt der Abruf aus; Fehler stören die Zuordnung nicht.
- Metadaten: Fehlt einem Anime die MAL-ID oder bleibt ein Titel ungelöst, fragt Nova den öffentlichen Kitsu-Katalog nach einer eindeutigen Zuordnung (gleicher Titel, gleiches Jahr, keine Filme) und übernimmt fehlende MAL-/TVDB-IDs aus den Kitsu-Mappings. Widersprechende IDs verwerfen das Mapping; Fehler und Zeitüberschreitung (4 s) sind nicht fatal. Gelöste Titel bekommen die Herkunft „KITSU“, vorhandene Zuordnungen behalten Status und Herkunft.
- Metadaten: Ein Kandidatentitel mit Untertitel nach „:“ oder „ - “ passt exakt zum mehrwortigen Seitentitel, wenn Jahr und Folgenzahl genau übereinstimmen und kein Format-Mismatch vorliegt (z. B. „Detektei Layton“ → „Detektei Layton: Katrielles rätselhafte Fälle“). Falsches Jahr, andere oder fehlende Folgenzahl und Einwort-Titel bleiben ungelöst.
- Bekannter Rest: „Escaflowne“ bekommt über TMDB-Zusatztitel IMDb, TMDB und TVDB, aber Kitsu löst den Kurztitel allein nicht eindeutig auf; die MAL-ID bleibt dort offen.

## Stand 0.9.48 (19.12.2026)

- Anime-Suche: Fehlt auf der AniWorld-Seite die IMDb-ID, prüft Nova jetzt zusätzlich den öffentlichen Kitsu-Katalog. Serienstream- und AniWorld-Titel werden nur ersetzt, wenn beide Titel zum selben eindeutigen Kitsu-Eintrag passen und die bekannten Jahre übereinstimmen (z. B. „Card Captor Sakura“ → „Cardcaptors“). Mehrdeutige Titel, Filme und nicht auflösbare Fälle bleiben als Serienstream-Titel und stehen weiter als zweifelhaft im Protokoll; bei abweichender IMDb-ID oder abweichender Kitsu-ID wird nicht ersetzt (z. B. „.hack//Legend of the Twilight“ → „.hack//SIGN“, „Beyblade: Shogun Steel“ → „Beyblade: Metal Fusion“). Im Live-Audit der 160 Paare ohne vollständigen IMDb-Nachweis ergaben 112 denselben Kitsu-Treffer, 0 einen abweichenden Treffer und 48 blieben unklar.

## Stand 0.9.47 (19.12.2026)

- Anime-Suche: Alias-Treffer, bei denen der AniWorld-Haupttitel anders heißt als der Serienstream-Titel, werden jetzt nur bei gleicher IMDb-ID ersetzt. Die Prüfung der echten Kataloge fand 38 Paare mit abweichender IMDb-ID (z. B. „.hack//Legend of the Twilight“ → „.hack//SIGN“, „Beyblade: Shogun Steel“ → „Beyblade: Metal Fusion“, „Owarimonogatari“ → „Monogatari“) und 160 Paare ohne IMDb auf der AniWorld-Seite. Solche Titel bleiben als Serienstream-Titel; bei fehlender IMDb stehen sie als zweifelhaft im Protokoll. Nur gleiche Haupttitel ersetzen weiter ohne IMDb-Abfrage.

## Stand 0.9.46 (19.12.2026)

- Anime-Suche: Serienstream-Titel, die im AniWorld-Index unter gleichem Namen oder Alias stehen, werden jetzt durch den AniWorld-Titel ersetzt. Das gilt auch, wenn die AniWorld-Suche den Titel nicht findet (z. B. „Shangri-La Frontier“ bei „ige“). Der Suchbegriff-Alias des Serienstream-Titels wandert mit, damit der Treffer sichtbar bleibt. Titel mit gleichem Haupttitel vor „:“ oder „ - “, mehrere Index-Treffer oder abweichende/fehlende Jahresangaben (z. B. Remakes) werden nur bei gleicher IMDb-ID ersetzt; sonst bleibt der Serienstream-Titel. Index-Treffer werden vor dem breiten IMDb-Abgleich geprüft, damit dieser das Zeitbudget nicht vorher aufbraucht.
- Anime-Suche: Der vollständige Metadaten-Resolver wird nicht mehr als Dublettenprüfung aufgerufen. Name/Alias, AniWorld-Index und ein zeitlich begrenzter IMDb-Vergleich entscheiden. Kann die Prüfung nicht entscheiden, bleibt der Serienstream-Titel und wird im Protokoll als „zweifelhaft“ markiert. So kann die Suche nicht mehr an der Dublettenprüfung hängen.
- Diagnose-Protokoll: Der Anime-Filter nennt AniWorld-Index-Treffer, den Grund für „ersetzt“, „entfernt“ oder „behalten“ und die Zahl der zweifelhaften Titel. Jede Ersetzung steht mit Serienstream-Titel, AniWorld-Titel und Beleg im Protokoll.

## Stand 0.9.45 (19.12.2026)

- Suche: Der Anime-Abgleich mit Serienstream bleibt nicht mehr im Laden hängen. Metadaten- und IMDb-Abfragen für die Dublettenprüfung teilen sich jetzt ein Zeitbudget von 4 s (höchstens 3 s je Metadaten-Aufruf, 2,5 s je IMDb-Seite). Cover lädt die Suche höchstens 2 s. Läuft das Budget ab, behält die Suche den Serienstream-Titel vorerst und schreibt den Grund ins Protokoll.
- Diagnose-Protokoll: Neue Zeilen „Netz“ zeigen Start, Ende, Dauer und Fehler jeder Anfrage (ohne Zugangsdaten; Tokens und fremde Stream-Pfade bleiben verborgen). Die Suche protokolliert Grund und Dauer des Starts, Abbrüche durch neue Suche oder Bereichswechsel, Quellabfragen und die Wiederherstellung nach Rückkehr aus Details. Der Anime-Filter zeigt Index-Cache, Budget, Zeitlimits, geprüfte IMDb- und Metadaten-IDs sowie den Grund für „behalten“. Metadaten- und Speicherprotokoll nennen Cache-Alter, Detailschritte, Anbieterdauer und entfernte alte Datensätze.

## Stand 0.9.44 (19.12.2026)

- Diagnose-Protokoll weiter ausgebaut: Jede Zeile hat jetzt eine laufende Nummer für die genaue Reihenfolge. Beim Start werden Version, Gerät, Android und Bildschirm protokolliert. Die Zeilen „Details“ und „Folgen“ zeigen die ausgelesene IMDb-ID der Seite und die Metadaten-IDs.
- Suche, A–Z, Beliebt und Genre protokollieren chronologisch Start, Suchbegriff bzw. Buchstabe/Gruppe/Genre, Seiten, Trefferliste und Fehler. Verworfene Dubletten und die Anime-Zusammenführung von Serienstream und AniWorld stehen mit Grund im Protokoll (Name, Alias, IMDb-ID oder Metadaten-ID).
- Metadaten-Auflösung protokolliert Prüfung, Cache, Anbieter-Versuche und Entscheidung. Der Player protokolliert Wiedergabestart, Ende, Autoplay-Entscheidung, Skip-Einstellungen und jeden ausgeführten Sprung zur nächsten Folge oder an eine neue Position.

## Stand 0.9.43 (19.12.2026)

- Diagnose-Protokoll erweitert und auf 1.000 Zeilen erhöht. Es zeigt Titel, Art, Quelle, alle IDs, Metadaten-Herkunft und Status, Anime-Herkunft inklusive Serien-Migration, Provider-Versuche, MAL/TMDB/TVDB-Zuordnung, Folgen- und Staffelzahlen, Player-Auswahl und Fehlergründe sowie Fehlerkontext. URLs und Zugangsdaten bleiben ausgeblendet.

## Stand 0.9.42 (19.12.2026)

- TheIntroDB bekommt die tatsächliche Videolänge (`duration_ms`) mitgeschickt und wählt damit die passende Fassung. Ein 404 „no submissions“ gilt als „keine Zeiten“ statt als Fehler. Der Skip-Cache wurde geleert (Format 5), damit alte Einträge neu mit Länge geladen werden.

## Stand 0.9.41 (19.12.2026)

- AniSkip wird zuerst ohne Längenfilter abgefragt. Die App wählt die Zeiten selbst nach der tatsächlichen Videolänge aus (±20 s). Wenn ein Eintrag nicht passt oder keiner passt, fragt sie zusätzlich mit der echten Länge ab und führt beide Ergebnisse zusammen. Ein 404 von AniSkip gilt als „keine Zeiten“ und nicht als Fehler.

## Weitere eigene Ideen (17.12.2026)

72. **Update im Hintergrund vorladen**
    Die App lädt eine neue APK still, solange sie offen ist und WLAN anliegt. Der Dialog
    zeigt dann „Update bereit“, und der Installer startet sofort ohne langen Download.
    Umgesetzt in 0.9.88: Schalter in den Einstellungen, nur bei Verbindung ohne
    Datenlimit (meist WLAN), Abbruch bei Wechsel auf mobile Daten.

73. **Diagnose mit Systemdaten**
    Zusätzlich zu Fehlern: Gerät, Fire-OS-/Android-Version, App-Version, Bildschirmgröße,
    freier Speicher und der gefundene Installer. Hilft, Fire-TV-Fehler ohne Gerätezugriff
    einzugrenzen. Noch nicht umgesetzt.

74. **Schnellerer Kaltstart**
    Baseline Profile, letzte Startseite zuerst aus dem Cache zeigen und Netzprüfungen erst
    danach starten. Noch nicht umgesetzt.

75. **Speicher und Cache verwalten**
    Belegten Platz anzeigen, Cache leeren, alte Update-Dateien und Logs begrenzen.
    Teils umgesetzt in 0.9.24: Anzeige, Cache leeren und alte Update-Dateien. Logs sind
    auf 200 Zeilen begrenzt; APK verkleinern (R8) offen.
    Stand 17.12.2026 zurückgestellt: Ein lokaler Test mit R8 machte die Release-APK
    3,1 MB klein statt 15,3 MB. 14,5 MB sind aber schon klein, und der Gewinn beim
    Update ist gering. Dafür steigt das Risiko für Laufzeitfehler, weil umbenannte
    Klassen und Sonderregeln (Sichern, Datenbank, HTML-Parser) erst auf einem Gerät
    geprüft werden können. Nur wieder aufnehmen, wenn es einen konkreten Bedarf gibt.

76. **Datensparen / nur WLAN**
    Update-Download, Cover und automatische Prüfungen nur im WLAN.
    Teilweise umgesetzt in 0.9.88: Vorladen von Updates nur bei Verbindung ohne
    Datenlimit. Der Rest ist offen.

77. **Wiedergabe nach Neustart fortsetzen**
    Letzte Folge und Position merken und nach Update oder Neustart direkt „Weiterschauen“
    anbieten. Noch nicht umgesetzt.

78. **Sleep-Timer**
    Wiedergabe nach wählbarer Zeit stoppen und den Player schließen. Noch nicht umgesetzt.

79. **Weiterschauen aufräumen**
    Einzelne Einträge entfernen oder den Fortschritt eines Titels auf 0 setzen, ohne die
    Merkliste zu ändern. Noch nicht umgesetzt.

## Weitere eigene Idee (17.12.2026)

71. **Downloads mit Auswahl**
    Ergänzt Idee 21 (Offline-Downloads). Vor dem Download wählt man: einzelne
    Folge oder Film, ganze Staffel, alle noch nicht gesehenen Folgen einer Staffel
    oder die ganze Serie. Am Fire TV gelten Speicherplatz und Rechte als Grenze.
    Noch nicht umgesetzt.

## Weitere eigene Idee (17.12.2026)

80. **Quellen und Hoster-Auflösung in ein gemeinsames Repo auslagern**
    Für Android, Desktop und Switch dieselben Quellen (AniWorld, Filmo, Serienstream)
    und dieselbe Hoster-Auflösung nur einmal warten. Analyse am 17.12.2026:
    - Geeignet: `source/` (Aniworld 192, Filmo 234, Serienstream 169, ContentSource
      235 Zeilen) und `stream/Extractors.kt` (175 Zeilen). Dieser Teil ändert sich am
      häufigsten (Seitenumbau, tote Hoster) und ist in allen Versionen gleich.
    - Kaum Android-Bindung: nur `android.util.Log` in `Net.kt` und `Extractors.kt`.
      Der Rest ist OkHttp + jsoup + kotlinx.serialization. HTML-Fixtures für Tests
      sind vorhanden.
    - `Net` nicht mitnehmen, sondern hinter eine kleine Schnittstelle legen
      (`fetch(url)` mit Cookies/Headern). Dann ist die Quellen-Logik reines Parsen.
    - Vorschlag: 1. Android-frei machen (Logger-Schnittstelle, `Net` als Interface,
      reine Datenmodelle ins gemeinsame Modul). 2. Repo `nova-sources` (Kotlin/JVM
      oder Multiplatform) mit `source/`, `stream/` und den Fixtures als Tests.
      Android und Desktop binden es per Gradle-Composite-Build oder Submodul ein,
      feste Version per Tag. 3. Switch: Kotlin/JVM läuft dort nicht. Entweder die
      Logik in C/C++/Rust umsetzen und mit denselben Testdaten prüfen, oder nur den
      Kern (Hoster-Auflösung) in C/C++ schreiben und per JNI nutzen. Die Hoster-
      Extraktoren sind nur Regex + JSON, also gut portierbar.
    - Nicht ins gemeinsame Repo: UI, Player, Update-Code, Keys, Cookies und
      plattformspezifisches Netzwerk. Keine API-Keys in das Repo.
    - Risiko: Quellen sind der instabilste Teil. Jede App pinnt eine feste Version,
      damit ein Quellen-Update nicht alle drei gleichzeitig bricht.
    - Erst angehen, wenn die zweite Version (Desktop oder Switch) die Quellen
      wirklich nutzt. Vorher bleibt der Code in Nova.
    Noch nicht umgesetzt.

## Weitere eigene Idee (20.12.2026)

81. **Altcha-Prüfung für Serienstream (bei Bedarf)**
    Serienstream zeigt IP-Adressen von Rechenzentren, VPNs oder Hotspots eine
    Captcha-Seite (Turnstile/Altcha), bevor der Hoster-Link weiterleitet. Die App
    hat dafür keine Logik; auf normalen Anschlüssen erscheint die Seite nicht.
    Live-Prüfung am 20.12.2026: Die Seite verlangt nur Altcha, Turnstile ist nicht
    nötig. Ablauf: Altcha-Aufgabe von
    `https://serienstream.to/api/inline/verify-init` holen (SHA-256, `salt`,
    `challenge`, `maxnumber` 100000), Zahl bis `maxnumber` suchen mit
    `sha256(salt + Zahl) == challenge`, dann `_token` (aus dem Formular der
    Folgenseite), `t` und `altcha` (Base64-JSON-Lösung) per POST an `/r` senden.
    Die Antwort leitet direkt zum Hoster weiter (VOE, Doodstream). Danach ist die
    Sitzung für weitere `/r`-Aufrufe geprüft. Ergebnis nach der Prüfung: VOE liefert
    nur eine Stufe 1280×720, Doodstream ist weiterhin nicht auslesbar.
    Umsetzung: nur bei erkannter Captcha-Seite ausführen, als allgemeine
    Hoster-Prüfung anlegen, im Normalfall keine Extra-Aufrufe. Lohnt sich als
    kleiner Rückfall für gesperrte IP-Adressen.
    Hinweise: Für AniWorld und Filmo derzeit unnötig, dort erscheint keine solche
    Seite. Doodstream nutzt Cloudflare Turnstile, Byse und Filemoon haben eigene
    JavaScript-Prüfungen; Turnstile lässt sich nicht wie Altcha mit Rechenarbeit
    lösen. Ein allgemeiner Captcha-Löser wäre Wartung ohne aktuellen Nutzen.
    Ändert Serienstream die Prüfung, braucht die App eine Anpassung.
    Noch nicht umgesetzt.

## Weitere eigene Ideen (27.12.2026)

82. **Schlaf-Timer (neu, ergänzt 78)**
    Wiedergabe nach 15, 30, 45 oder 60 Minuten oder am Ende der Folge stoppen.
    Auf Wunsch blendet der Ton vorher sanft aus. Noch nicht umgesetzt.

83. **Benachrichtigung bei neuen Folgen (Idee 70, noch offen)**
    Der Hintergrunddienst erkennt neue Folgen schon, meldet sie aber nicht.
    Eine Benachrichtigung mit „Ansehen“ und „Herunterladen“ zeigt neue Folgen,
    ohne dass man die App öffnen muss. Noch nicht umgesetzt.

84. **Automatische Downloads neuer Folgen im WLAN (neu)**
    Neue Folgen gemerkter Serien werden auf WLAN, optional nur beim Laden, von
    selbst heruntergeladen. Eine Speichergrenze schützt vor vollem Speicher. Für
    Pendler und Reisen ist die Folge offline da, bevor man daran denkt.
    Noch nicht umgesetzt.

85. **Starttest auf Android 5.1 und mit Bildschirmprüfung (neu)**
    Der Starttest in der CI läuft nur auf Android 14 und prüft nicht, ob die
    Startseite wirklich erscheint. Ein Lauf auf Android 5.1 (wie Fire OS 5 auf
    älteren Fire-TV-Sticks) und eine Bildschirm-/UI-Prüfung finden Abstürze auf
    alten Geräten und schwarze Bildschirme vor dem Release. Noch nicht umgesetzt.

86. **Kinder- und Fremdschutz mit PIN und Altersfilter (Ideen 63/64, noch offen)**
    Profile und Einstellungen lassen sich mit einer PIN sperren. Ein Altersfilter
    blendet unpassende Titel in Suche und Listen aus. Das macht Nova am
    gemeinsamen Familien-TV sicherer. Details siehe 63 und 64.
    Noch nicht umgesetzt.

87. **Untertitel-Wunsch merken (teilweise Idee 43)**
    Bevorzugte Untertitelsprache und „Untertitel automatisch an“ je Profil, dazu
    die Wahl je Titel merken. Wer Anime oder Originalton schaut, muss nicht bei
    jeder Folge neu wählen. Noch nicht umgesetzt.

88. **An VLC teilen und dort casten (neu, einfacher Zwischenschritt zu 22)**
    Android-Teilen an VLC ist einfacher als eigenes Casten: VLC nimmt geteilte
    Links an (`ACTION_SEND` mit Text-URL, `StartActivity.kt`) und spielt auch
    direkte `http`/`https`-Links ab (`ACTION_VIEW`). VLC übernimmt dann Wiedergabe
    und Chromecast. Haken: VLC kann aus einem Intent keine Kopfzeilen wie Referer
    mitnehmen. Ein direkter Stream-Link vieler Quellen scheitert deshalb mit 403;
    eine geteilte Webseite hilft nicht, weil VLC sie nicht auswertet. Bei Quellen
    ohne Kopfzeilen kann der direkte Link trotzdem reichen. Ausweg: Nova startet
    einen kleinen lokalen Proxy (wie bei Idee 22), der die Kopfzeilen ergänzt, und
    teilt `http://127.0.0.1:…` an VLC. Ein Vordergrunddienst hält den Proxy am
    Leben, während VLC spielt. VLC castet den lokalen Stream dann an
    AirServer/Chromecast; das Handy kann dabei dunkel bleiben. Geringerer Aufwand
    als eigenes Casten, aber VLC muss installiert sein.
    Streamflix (`PlayerMobileFragment.kt`, `PlayerTvFragment.kt`) hat dafür keinen
    `ACTION_SEND`-Teilen-Knopf, sondern „Abspielen mit“ in der Player-Steuerung:
    `Intent.createChooser` mit `ACTION_VIEW` auf den aufgelösten Stream
    (`video/*`) und den Extras `title`, `position`, `return_result`,
    `extra_headers` (`"Key: Value"`) und `headers` (flaches Paar-Array
    `Key, Value, …`).     Das funktioniert mit Playern, die diese Extras lesen. VLC wertet sie nicht
    aus. Ein Stream ohne erzwungene Kopfzeilen spielt dort trotzdem; ein Test mit
    Streamflix → VLC hat geklappt. Bei Quellen, die Referer erzwingen, bleibt für
    den Weg über VLC der lokale Proxy nötig. Noch nicht umgesetzt.

