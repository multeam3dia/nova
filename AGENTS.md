# Agents

## Modus-Kürzel

Diese Kürzel gelten in allen Chats dieses Projekts. Ein Kürzel am Anfang einer Nachricht oder allein in einer Nachricht setzt den Modus für den ganzen Chat. Ohne ein neues Kürzel bleibt er gültig; `#normal` beendet ihn.

- `#review`: Codereview-Schleife ohne Release. Autonom arbeiten. Nachfragen nur bei größeren oder riskanten Auswirkungen. Gewünschte Änderungen umsetzen, bauen und testen, Code-Review bis keine blockierenden Findings bleiben, Ergebnis berichten. Keine Version erhöhen, kein Commit, kein Push, kein Release.
- `#review-release`: Codereview-Schleife mit Release. Autonom arbeiten. Nachfragen nur bei größeren oder riskanten Auswirkungen. Wie `#review`; wenn keine blockierenden Findings bleiben, das Release durchführen:
  1. Version in `app/build.gradle.kts` erhöhen und `## Stand <version>` in `IDEEN.md` ergänzen (der Text wird zum Release-Text).
  2. Bau und Unit-Tests lokal prüfen.
  3. Commit auf `main`, leichten Tag `v<version>` setzen, beides pushen.
  4. CI prüfen (Build auf `main` und Tag-Lauf), Release `Nova <version>` samt APK und Release-Text prüfen.
  5. Endstand mit den tatsächlich gesehenen Prüfungen berichten; Geräte-Verhalten nicht als geprüft ausgeben.
- `#normal`: Beendet den Modus für den Chat. Es gelten wieder die normalen Regeln: keine automatische Codereview-Schleife und kein automatisches Release; Commit, Push und Release nur auf ausdrückliche Anfrage.

## Android skills

The Android skills live in `.agents/skills/`, and each skill folder has a `SKILL.md`.
Read the matching `SKILL.md` before any Android or Jetpack Compose work, then follow its rules.
Treat the vendored skill folders as read-only.
