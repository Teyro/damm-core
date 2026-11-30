# damm-core

Gemeinsame Quellen der Damm-Schul-Apps (DammBoard, DammTable, DammZeit, DammZahlen, DammLauncher, DammAPP, DammBlitz, DammKeyboard).
Reiner Kotlin-Quellcode im neutralen Paket `de.oejendorferdamm.core`, als **Git-Submodul** in jede App
eingebunden (`core/`). So bleibt jede App ein eigenes, F-Droid-taugliches Repo mit eigenem Release –
die gemeinsamen Teile liegen nur einmal hier.

## Einbinden in eine App
```
git submodule add https://github.com/Teyro/damm-core.git core
```
In `app/build.gradle.kts` (im `android { }`-Block):
```
// Compose-App:
    sourceSets["main"].java.srcDirs("../core/src-core", "../core/src-compose")
    // App ohne Compose (nur gemeinsame Logik): nur
    // sourceSets["main"].java.srcDir("../core/src-core")
```
In den GitHub-Workflows beim Checkout `submodules: recursive` setzen.

## Inhalt
- `src-core/update/Versionen.kt` – Versionsvergleich (Datumsschema und Semver).
- `src-core/update/UpdateZeit.kt` – wann automatisch nach Updates gesucht wird (nur Pausen, vor 8, nach 13:30).
- `src-compose/update/GithubUpdate.kt` – Update aus den GitHub-Releases: Abruf, Download nur von GitHub, Größenschutz,
  Signaturprüfung, Installer-Intent. Braucht androidx (FileProvider `<paket>.fileprovider` mit `cache/update/`).
- `src-compose/m3/M3Einstellungen.kt` – Material-3-Einstellungsgerüst (EinstellungenThema, M3Kopf, M3Gruppe, M3Feld,
  M3Bereich, M3Schalter, M3Auswahl, M3Knopf, LokalEinstellungen). Braucht Compose + Material 3 in der App.

Als Nächstes: Hintergrund-Job-Muster und M3-Farbrollen für den DammLauncher (siehe ROADMAP.md).
