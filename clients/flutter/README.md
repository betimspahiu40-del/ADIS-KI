# Gemeinsamer Flutter-Client

Flutter 3.50.0 / Dart 3.14.0. Quellen für Web, Linux, iOS/iPadOS und macOS. Keine Modellgewichte oder Verbindungsdaten enthalten.

`flutter pub get`, `flutter analyze`, `flutter test`. Web: `flutter build web --release --no-web-resources-cdn`; Linux: `flutter build linux --release` auf einem Linux-Host mit GTK-3-Entwicklungspaketen.

Für Apple die Datei `codemagic.yaml` im Repository-Stamm und [die Anleitung](../../docs/CODEMAGIC.md) verwenden. Apple-Builds/Signierung stehen noch aus. Native Clients verwenden einen verfügbaren Betriebssystem-Schlüsselbund; Linux ohne Secret-Service bleibt bei einer Anmeldung für die Sitzung. Backend und Verbindung werden separat eingerichtet.
