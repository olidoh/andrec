# Andrec intern veröffentlichen (Managed Google Play / Intune)

Neue Versionen von `de.olidoh.diktat` gehen nur über den GitHub-Workflow **Release intern (Managed Google Play)**
(`.github/workflows/release-intern.yml`). Er baut, prüft Paketname, Version und Signatur, lädt zu Google Play hoch
und legt das APK zusätzlich als GitHub-Release ab. Vorlage ist easyTDD.

## Einmalige Einrichtung

1. **Signaturschlüssel:** `tools\release-schluessel-erstellen.ps1` im eigenen Terminal ausführen.
   Ergebnis: `HiDrive\Sync\Schluessel\andrec\andrec-release.jks` und `keystore.properties` (nicht im Git).
   Den ausgegebenen Wert `EXPECTED_CERT_SHA256` im Workflow eintragen – danach nie mehr ändern.
2. **Google Cloud:** eigenes Projekt für Andrec, darin *Google Play Android Developer API* aktivieren,
   Dienstkonto anlegen, JSON-Schlüssel als `HiDrive\Sync\Schluessel\andrec\andrec-publish.json` ablegen.
3. **Play Console:** App `de.olidoh.diktat` als private App für die eigene Organisation anlegen (wie bei den
   anderen Apps) und das Dienstkonto unter „Nutzer und Berechtigungen“ für die App berechtigen.
4. **GitHub-Secrets** im Repo `olidoh/andrec`:
   - `KEYSTORE_BASE64` – Inhalt von `andrec-release.jks` als Base64
   - `KEYSTORE_PASSWORD`, `KEY_PASSWORD` – das Passwort aus Schritt 1
   - `KEY_ALIAS` – `andrec`
   - `PLAY_SERVICE_ACCOUNT_JSON` – kompletter Inhalt von `andrec-publish.json`
5. **Intune:** App in Managed Google Play genehmigen und zuweisen.

## Neue Version veröffentlichen

1. In `app/build.gradle.kts` `versionCode` erhöhen und `versionName` anpassen, auf `main` pushen.
2. Actions › **Release intern (Managed Google Play)** › Run workflow (Track `production`).
   Der Workflow legt Tag `v<versionName>` und das GitHub-Release selbst an.
