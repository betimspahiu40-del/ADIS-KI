# Apple-Builds vorbereiten

1. In Codemagic mit GitHub verbinden und dieses private Repository freigeben.
2. Branch `main` und YAML-Konfiguration `codemagic.yaml` im Repository-Stamm auswählen.
3. Zunächst Workflow `apple-preview` starten. Er führt Analyse/Tests aus, kompiliert iOS ohne Codesigning und erstellt macOS-App-/DMG-/PKG-Artefakte, die ausdrücklich als unsigniert benannt werden.
4. Für ein signiertes iPhone-/iPad-IPA die Apple-Entwicklerzugehörigkeit und Provisionierung konfigurieren. Workflow `ios-signed` verwendet die geheime Variablengruppe `adis_apple_signing`.

Erforderliche Geheimnisnamen: `APP_STORE_CONNECT_ISSUER_ID`, `APP_STORE_CONNECT_KEY_IDENTIFIER`, `APP_STORE_CONNECT_PRIVATE_KEY`, `CERTIFICATE_PRIVATE_KEY`. Werte ausschließlich im CI-Geheimnisspeicher hinterlegen. Bundle-ID: `de.adis.adisKi`.

Auf diesem Windows-Rechner wurden keine iOS-/macOS-Binärdateien gebaut. Erst ein erfolgreicher macOS-CI-Lauf bestätigt die Apple-Kompilierbarkeit. Ein unsigniertes iOS-App-Verzeichnis ist kein installierbares IPA; ein unsigniertes macOS-Paket ist kein notarisiertes Release.

Primärdokumentation: https://docs.codemagic.io/yaml-quick-start/building-a-flutter-app/ und https://docs.codemagic.io/yaml-code-signing/signing-ios/.
