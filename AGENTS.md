# Agents

## Modus-Kürzel

Diese Kürzel gelten in allen Chats dieses Projekts. Ein Kürzel am Anfang einer Nachricht oder allein in einer Nachricht setzt den Modus für den ganzen Chat. Ohne ein neues Kürzel bleibt er gültig; `#normal` beendet ihn.

- `#review`: Codereview-Schleife ohne Release. Autonom arbeiten. Nachfragen nur bei größeren oder riskanten Auswirkungen. Gewünschte Änderungen umsetzen, bauen und testen, Code-Review bis keine blockierenden Findings bleiben, Ergebnis berichten. Keine Version erhöhen, kein Commit, kein Push, kein Release.
- `#review-release`: Codereview-Schleife mit Release. Autonom arbeiten. Nachfragen nur bei größeren oder riskanten Auswirkungen. Wie `#review`; wenn keine blockierenden Findings bleiben, das Release nur dann durchführen, wenn sich das Programm selbst geändert hat (Code, Ressourcen, Manifest oder Build-Dateien der App unter `app/`, die in die App einfließen). Haben sich nur Dokumente oder Hilfsdateien geändert (z. B. `IDEEN.md`, `AGENTS.md`, `docs/`, `.agents/`, `scratch/`), gibt es kein Release: keine Version erhöhen, kein `## Stand`, kein Tag, kein Release. Dann wie `#review` verfahren (kein Commit, kein Push) und das Ergebnis berichten. Beim Release:
  1. Version in `app/build.gradle.kts` erhöhen und `## Stand <version>` in `IDEEN.md` ergänzen (der Text wird zum Release-Text).
  2. Bau und Unit-Tests lokal prüfen.
  3. Commit auf `main`, leichten Tag `v<version>` setzen, beides pushen.
  4. CI prüfen (Build auf `main` und Tag-Lauf), Release `Nova <version>` samt APK und Release-Text prüfen.
  5. Endstand mit den tatsächlich gesehenen Prüfungen berichten; Geräte-Verhalten nicht als geprüft ausgeben.
- `#normal`: Beendet den Modus für den Chat. Es gelten wieder die normalen Regeln: keine automatische Codereview-Schleife und kein automatisches Release; Commit, Push und Release nur auf ausdrückliche Anfrage.

## Optionale Dienste

Funktionen, die keine Kernfunktion sind und zusätzliche externe Dienste brauchen
(z. B. Skip-Zeiten, Metadaten), müssen in den Einstellungen umschaltbar sein. Gibt
es eine lokale Variante ohne externen Dienst, ist sie Standard (z. B. der einfache
Skip-Knopf) und der externe Ablauf ist nur einschaltbar. Ist eine Funktion aus,
werden ihre Abfragen, Zuordnungen und Hilfsabläufe ganz übersprungen. Nur
Abhängigkeiten für andere beim Nutzer eingeschaltete Funktionen dürfen dann laufen.
Die einzige Ausnahme ist eine Prüfung, die erst beim Öffnen eines einzelnen Titels
nötig wird: Der Kitsu-Vergleich eines zweifelhaften Serienstream-Anime-Titels läuft
erst beim Öffnen der Detailseite, nie vorab in der Suche, und höchstens einmal pro
Titel im App-Lauf.

## Quellen nicht offen benennen

Film-, Serien- und Anime-Quellen werden in der App und in Commits nicht offen benannt.
- In der App erscheinen keine Namen, Domains oder Hosts der Quellen in Texten, Hinweisen, Fehlermeldungen oder Einstellungen.
- In Commits, Tags und Release-Texten werden sie nicht genannt. Allgemein schreiben, z. B. „Filmquelle“ oder „weitere Quelle“.
- Interne Klassennamen, URLs und Hosts im Code bleiben unverändert.

## Android skills

The Android skills live in `.agents/skills/`, and each skill folder has a `SKILL.md`.
Read the matching `SKILL.md` before any Android or Jetpack Compose work, then follow its rules.
Treat the vendored skill folders as read-only.
