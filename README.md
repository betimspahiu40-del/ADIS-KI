# ADIS KI
I DO THIS ON GERMAN THE TEXT ENGLISH VERSION COMMING SOON
Privates Quellrepository für ADIS KI Desktop, den Flutter-Client und das gemeinsame Backend.

| Verzeichnis | Inhalt |
|---|---|
| `src`, `crates`, `resources` | Windows Desktop 0.4.0: Electron, React, TypeScript und Rust |
| `clients/flutter` | Web, Linux, iOS/iPadOS und macOS, Version 0.4.0 |
| `shared/android-app` | Bestehende native Android-App 0.1.8 |
| `shared/backend` | Java-17-Backend mit Ollama, Dateien, Kontext und Werkzeugen |
| `shared/scripts`, `shared/windows-container` | Lokales Windows-Setup und Container-/Sandbox-Buildwerkzeuge |

Enthalten: `/fast`, `/fastdai`, einmaliger Blitzmodus, Leicht/Mittel/Hoch/Ultra und gebündelte Dateiaktionen. Schnellprofile garantieren weder doppelte Geschwindigkeit noch fehlerfreie Modellantworten.

## Apple mit Codemagic

`codemagic.yaml` liegt direkt im Repository-Stamm. In Codemagic dieses Repository und Branch **main** auswählen, anschließend den YAML-Workflow **apple-preview** verwenden. Er baut auf macOS iOS ohne Signierung und macOS-Pakete mit expliziter Kennzeichnung als unsigniert. Das Ergebnis ist noch keine auf beliebigen iPhones installierbare IPA.

Für eine signierte IPA ist **ios-signed** vorbereitet. Dafür müssen Apple-Zertifikate/Provisionierung und die geheime Codemagic-Gruppe `adis_apple_signing` eingerichtet sein. Details: [docs/CODEMAGIC.md](docs/CODEMAGIC.md). Es wird kein bereits erfolgreicher Apple-Build behauptet.

## Lokal bauen

- Windows Desktop: Node und Rust bereitstellen; `npm ci`, `npm run runner:build`, `npm run build`, `npm run package`.
- Flutter: Flutter 3.50.0; `cd clients/flutter`, `flutter pub get`, `flutter analyze`, `flutter test`. Danach `flutter build web --release --no-web-resources-cdn` oder auf Linux `flutter build linux --release`.
- Backend: JDK 17; `sh shared/backend/build.sh test` oder das Windows-Skript `shared/scripts/windows/Build-Backend.ps1` verwenden.
- Android: JDK 17 und Android SDK; im Verzeichnis `shared/android-app` `./gradlew assembleDebug` ausführen. Eigene Signierung separat einrichten.

Die Clients benötigen das laufende Backend und ein geeignetes Ollama-Modell. Desktop-Werkzeuge laufen lokal; Android/Web verwenden Backend-Workspace und vorhandene Container-/Sandbox-Werkzeuge. Linux unterstützt lokale Projektdateien und freigegebene Shell-Aufträge; Windows-MCP/Computer-Use ist dort nicht portiert.

## Private Daten

Dieses Repository enthält **keine** persönliche APK, Kopplungsassets, Zugriffstokens, Zertifikatschlüssel, Chats, lokale Einstellungen, Test-Screenshots oder alte lokale Git-Historie. Verbindung und Signierung werden auf dem jeweiligen Gerät bzw. im CI-Konto eingerichtet. Keine Geheimnisse einchecken.

Der Quellstand wurde lokal unter Windows, Android und Linux geprüft. Die tatsächliche Ausführung in Codemagic sowie signierte Apple-Releases stehen noch aus. Die Veröffentlichung selbst startet keinen kostenpflichtigen Apple-Build.
