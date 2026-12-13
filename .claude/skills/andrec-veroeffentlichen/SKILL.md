---
name: andrec-veroeffentlichen
description: Veröffentlicht eine neue Version der Android-App Andrec (Diktat, de.olidoh.diktat) intern (Intune / Managed Google Play) über den GitHub-Workflow im Repo olidoh/andrec. Auch zum reinen Bauen eines signierten APK.
---

# Andrec intern veröffentlichen

Die App `de.olidoh.diktat` wird ausschließlich über den GitHub-Workflow `.github/workflows/release-intern.yml`
im Repo `olidoh/andrec` veröffentlicht. Er baut, prüft Signatur/Paketname/versionCode, lädt zu Managed Google Play
hoch (Intune holt die App von dort) und legt Tag + GitHub-Release mit APK an. Läuft in einer Cloud-Sitzung
mit dem Repo `olidoh/andrec`.

## Ablauf

1. Prüfen, dass die gewünschten Änderungen auf `main` bei GitHub liegen (`git log origin/main`).
   Liegen sie nur lokal auf dem PC des Nutzers (`C:\Users\claude\HiDrive\Sync\Android\andrec`), den Nutzer bitten,
   sie zu pushen. Signaturschlüssel liegt in `HiDrive\Sync\Schluessel\andrec` (nur dort, nie im Repo).
2. Version erhöhen in `app/build.gradle.kts`: `versionCode` um 1, `versionName` anpassen (z. B. 2.1 → 2.2).
   Commit `Version X.Y (CODE)` und `git push origin HEAD:main`. Keine Tags selbst anlegen – der Workflow macht es.
3. Workflow starten (REST, nicht `gh workflow run`):
   `gh api -X POST repos/olidoh/andrec/actions/workflows/release-intern.yml/dispatches -f ref=main -f 'inputs[upload]=true' -f 'inputs[track]=production'`
   Nur bauen/prüfen (signiertes APK als Artefakt, keine Veröffentlichung): `inputs[upload]=false`.
   Interner Test: `inputs[track]=internal`.
4. Lauf verfolgen: neueste Run-ID über `gh api 'repos/olidoh/andrec/actions/runs?per_page=1'`, Status regelmäßig
   abfragen, dann Schritte über `.../runs/<id>/jobs` und Fehlermeldungen über
   `gh api repos/olidoh/andrec/check-runs/<job-id>/annotations`.
5. Kurz berichten: Version, Track, Link zum Release `https://github.com/olidoh/andrec/releases/tag/vX.Y`
   (dort liegt das signierte APK) oder die Fehlermeldung. Bei `upload=false` den Link zum Lauf nennen;
   das APK liegt dort unter „Artifacts“.

## Feste Regeln

- Niemals ändern: `applicationId`, `signingConfigs`, `EXPECTED_CERT_SHA256` (0c7f9b35…34a27192) und `PACKAGE_NAME`
  im Workflow.
- Niemals lesen, ausgeben oder committen: `keystore.properties`, `*.jks`, Dienstkonto-JSON. Secrets kann nur der
  Nutzer in GitHub setzen.
- Play App Signing nicht einschalten.
- Schlägt die Signaturprüfung fehl: abbrechen und melden, nichts „reparieren“.
- Bringt eine Version neue Android-Berechtigungen mit (z. B. Mikrofon, Internet), den Nutzer daran erinnern,
  die App in Managed Google Play (Intune) neu zu genehmigen.
- Details: `docs/Veroeffentlichung.md` im Repo.
