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

Hinweis zu Lizenzen: Cloudstream, Sozo und Animiru stehen unter GPL-3.0. Ideen kann
man übernehmen, Code aber nicht ohne Lizenzprüfung kopieren.
