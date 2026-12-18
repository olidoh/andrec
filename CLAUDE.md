# Hinweise für Claude

Android-App „Diktat“ (Repo andrec, Paket `de.olidoh.diktat`): Sprechen → Text → teilen. Spracherkennung per Android oder OpenAI (`gpt-4o-transcribe`), Füllwörter und Sprachbefehle offline, KI-Korrektur/Aufbereiten wahlweise mit Claude, ChatGPT oder Langdock.
Optik im Rotton wie Passwort Modifizierer, Symbol im Stil der anderen Apps.

- Lokal liegt der Klon in `HiDrive\Sync\Android\andrec`, der Schlüssel in `HiDrive\Sync\Schluessel\andrec`.
- Veröffentlichung intern (Intune / Managed Google Play): `docs/Veroeffentlichung.md` und Skill `.claude/skills/andrec-veroeffentlichen`. Nur über den Workflow `release-intern.yml`; Tags und Releases legt der Workflow an.
- Niemals ändern: `applicationId`, `signingConfigs`, `PACKAGE_NAME` und `EXPECTED_CERT_SHA256` im Workflow.
- Niemals lesen, ausgeben oder committen: `keystore.properties`, `*.jks`, Dienstkonto-JSON, API-Schlüssel. Das Repo ist öffentlich.
- API-Schlüssel der Nutzer bleiben im Android-Keystore verschlüsselt; niemals Schlüssel fest einbauen oder loggen.
- Schlägt die Signaturprüfung fehl: abbrechen und dem Nutzer melden, nichts „reparieren“. Play App Signing nicht einschalten.
- `gh workflow run` geht nicht (GraphQL gesperrt), REST nutzen.
- Neue Funktionen auch in `README.md` und den Seiten in `pages/` nachziehen (Datenschutz: Übertragung an KI-Anbieter).
