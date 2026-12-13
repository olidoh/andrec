# Diktat (andrec)

Kleine Android-App: Sprechen → Text → teilen.

- **Erst aufnehmen, dann transkribieren (wie Plaud, beste Qualität):** lückenlose Aufnahme; nach dem Stopp wird die ganze Aufnahme am Stück von OpenAI transkribiert (lange Aufnahmen in Stücken bis 4 min, geschnitten an der leisesten Stelle, mit Pegelausgleich). Scheitert die Übertragung, bleibt die Aufnahme gespeichert und lässt sich später transkribieren. Danach wie gewohnt Füllwörter/Sprachbefehle, KI-Korrektur, Aufbereiten.
- **Abschnittsweise (OpenAI):** Die App nimmt selbst durchgehend auf (keine Lücken), gleicht leise Sprache automatisch an, schneidet bei Sprechpausen und lässt jeden Abschnitt von OpenAI (`gpt-4o-transcribe`) umschreiben – mit dem bisherigen Text als Kontext. Nutzt den ChatGPT-Schlüssel; kostet pro Minute Audio. Einschalten in den Einstellungen unter „Spracherkennung“.
- **Spracherkennung** (Standard) über die Android-Spracherkennung des Geräts (Standard: Deutsch, `de-DE`), mit Live-Vorschau und Dauer-Diktat, bis du Stopp drückst.
- **Mikrofon-Empfindlichkeit einstellbar** (Einstellungen, Schieberegler): niedrig = nur deutliche, nahe Sprache, Hintergrund wird ignoriert; hoch = auch leise Sprache. In den Einstellungen gibt es dazu einen „Testen“-Knopf mit Pegelbalken und Schwellen-Strich: sprechen, Regler verschieben, sehen ob der Satz übernommen würde. Beim Diktieren zeigt ein Pegelbalken, ob gerade übernommen wird (rot) oder es zu leise ist (grau).
- **Füllwörter weg, sofort und ohne Internet:** „äh“, „ähm“, „öhm“, „ehm“, „hm“, „hmm“ (auch gedehnt wie „ähhhm“) verschwinden schon in der Live-Vorschau. Echte Wörter wie „mhm“ (= ja) oder „eh“ bleiben stehen. In den Einstellungen abschaltbar.
- **Korrekturen sofort, ohne Internet** – Sprachbefehle:
  - „lösche das letzte Wort“ / „letztes Wort löschen“
  - „lösche den letzten Satz“ / „letzten Satz löschen“
  - „streich das“ – verwirft die letzte Aufnahme (bzw. das bisher Gesagte im aktuellen Satz)
  - „neuer Absatz“, „neue Zeile“
  - optional (Einstellungen): „Punkt“, „Komma“, „Fragezeichen“, „Ausrufezeichen“, „Doppelpunkt“
- **KI-Korrektur** (optional, nach dem Diktat automatisch oder per Knopf „KI“): setzt Versprecher wie „am Dienstag, nein, am Mittwoch“ um, entfernt Füllwörter, korrigiert Zeichensetzung und Erkennungsfehler – ohne Inhalt zu ändern. „Original“ schaltet zwischen Rohtext und korrigiertem Text um.
  - Anbieter wählbar: **Claude (Anthropic)**, **ChatGPT (OpenAI)**, **Langdock** (OpenAI-kompatibler Endpunkt, Region eu/us)
  - je Anbieter eigener API-Schlüssel und eigenes Modell; Schlüssel werden mit dem Android-Keystore verschlüsselt gespeichert
- **Aufbereiten** (KI): gliedert den Text in Absätze, setzt bei längeren Texten Zwischenüberschriften und Listen und glättet Formulierungen behutsam. Kurze Nachrichten bekommen keine Überschriften.
- **Markdown-Umschalter** (ohne Internet): wandelt den Text zwischen Markdown (`# Überschrift`, `- Liste`) und schlichtem Text (Überschrift als eigene Zeile, `•`-Liste) hin und her – je nachdem, wohin geteilt wird.
- **Teilen** (Android-Teilen-Menü), **Kopieren**, **Leeren** (mit Rückgängig). Der Text bleibt beim Schließen erhalten.

## Standard-Modelle (in den Einstellungen änderbar)

| Anbieter | Endpunkt | Modell |
|---|---|---|
| Claude | `https://api.anthropic.com/v1/messages` | `claude-haiku-5-5` |
| ChatGPT | `https://api.openai.com/v1/chat/completions` | `gpt-5.4-mini` |
| Langdock | `https://api.langdock.com/openai/{eu\|us}/v1/chat/completions` | `gpt-5-mini` (verfügbare Modelle hängen vom Workspace ab) |

## Bauen

```
./gradlew assembleDebug
```
APK: `app/build/outputs/apk/debug/app-debug.apk`

GitHub Actions baut bei jedem Push auf `main` und hängt die APKs als Artefakt an; bei einem Tag `v*` entsteht ein Release.
Für signierte Release-Builds die Secrets `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD` setzen (lokal alternativ `keystore.properties` im Projektordner).

## Datenschutz

- Standard: Die Audioverarbeitung übernimmt der Spracherkennungsdienst des Geräts (meist Google).
- Nur in den OpenAI-Modi („Erst aufnehmen, dann transkribieren“, „Abschnittsweise“) und nur mit eingetragenem ChatGPT-Schlüssel wird **Audio** an OpenAI gesendet.
- Nur wenn ein API-Schlüssel hinterlegt ist, wird der erkannte **Text** zur KI-Korrektur/zum Aufbereiten an den gewählten Anbieter geschickt.
- Datenschutzerklärung: https://olidoh.github.io/andrec/datenschutz/
- Paketname: `de.olidoh.diktat`

## Lizenz

Apache 2.0
