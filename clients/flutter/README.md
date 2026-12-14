# ADIS KI: Web, Linux und Apple-Quellprojekt

Flutter 3.50.0 / Dart 3.14.0. Vollständige Plattformvorlagen für Web, Linux, iOS und macOS. Gemeinsamer Client für das vorhandene ADIS-Backend; keine Modellgewichte und keine Zugangsdaten enthalten.

`flutter pub get`, `flutter analyze`, `flutter test`, `flutter build web --release --no-web-resources-cdn`. Unter Linux: `flutter build linux --release`; GTK-3-/libsecret-Entwicklungspakete werden zum Bauen benötigt. Der Linux-Release enthält die Flutter-Laufzeit, keine komplette Buildtoolchain für beliebige Nutzerprojekte.

Für Apple `codemagic.yaml` aus dem übergeordneten Desktop-Repository verwenden. iOS/macOS wurden auf diesem Windows-Host nicht kompiliert. Zugang und Signierung müssen im CI-Konto eingerichtet werden. Siehe [Plattformdokumentation](../../docs/PLATTFORMEN-0.4.md).

Desktop-Ausführung erfolgt nur im freigegebenen lokalen Projekt. Dateien werden mit Hashkonfliktprüfung und Backups bearbeitet. Shell- und Schreibaufträge verlangen eine sichtbare Freigabe. Web/iOS verwenden die bestehenden Backend-Datei-/Sandbox-APIs. Der Token ist weder im Quelltext noch in den Web-Assets enthalten. Eigene Backend-Zertifikate werden in nativen Clients ausschließlich bei passendem SHA-256-Pin akzeptiert.
