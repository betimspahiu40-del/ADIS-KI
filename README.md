# ADIS KI

A local-first AI workspace for Android, Windows, Linux and the web. Use the same backend for conversations, voice, file tools and isolated application builds.

[Download releases](https://github.com/betimspahiu40-del/ADIS-KI/releases) · [What's changed](docs/RELEASE.md) · [Apple builds](docs/CODEMAGIC.md)

## Choose a client

| Platform | Package | Source |
| --- | --- | --- |
| Android | Regular APK for a new installation. Use **Handyupdate** only to update the matching existing package. | `shared/android-app` |
| Windows x64 | Desktop installer or portable executable, with a local Rust tool runner | `src`, `crates`, `resources` |
| Linux x64 | Extract the whole Flutter bundle and run `adis_ki` alongside its libraries and data | `clients/flutter` |
| Web | Static Flutter build with locally packaged rendering assets | `clients/flutter` |
| Admin Controll | Windows companion for local Windows Sandbox and container sessions | `shared/admin-controll` |

The repository includes the Java 17 backend, client source and build tools. Model weights, private chats, personal pairing data and signing keys stay on your machine. GitHub's automatically generated source archives do not include the application packages.

## Get started

1. Set up Java 17 and a compatible model runtime. On Windows, run `shared/SETUP-ADIS-KI.cmd` from the extracted source tree. Check `shared/config/server.example.json` before customizing server settings. Start the server with `shared/START-ADIS-KI.cmd`.
2. Connect Desktop to your local ADIS KI project. The server and credentials are managed separately from chat settings. A disconnected client retries when the backend becomes reachable again.
3. On Android, install the package that matches the phone. For hands-free setup, build a **private** APK on the PC with `shared/scripts/windows/Build-PersonalAndroid.ps1`. Add `-Remote` only if you configured your private VPN. Open it within seven days on the intended phone. The app exchanges its one-time grant over pinned HTTPS. Never share this APK. The downloads on GitHub contain no personal credentials. The standard APK can use a temporary backend QR code for its first pairing. Phone Connect is a separate way to follow Desktop work.
4. Start a chat. Set the model, context window and custom system prompt in chat settings. Larger context windows require additional memory. A local server still needs power, a working network route and a running model.

Build jobs require the corresponding isolated build tools. Android UI checks additionally require a configured test emulator. Check the command status, test report and actual downloadable files before relying on any generated app.

## Connection and language

- Windows keeps the connection in the user's protected app profile across normal upgrades and uninstall/reinstall. It can rediscover a local backend when the port or access token changes and the certificate still matches. Removing the profile, revoking credentials or replacing the server certificate can require a new setup.
- Android checks the existing local vault first. On supported devices with Google Play services and [Backup enabled](https://developer.android.com/identity/block-store#same-device-uninstall-and-reinstall), it can recover a previously saved device session on the same phone after reinstalling the same signed package. This app opts out of Block Store cloud backups. Revoked or expired access stays revoked. If the phone has no saved session, use a fresh personal APK or a valid backend pairing code.
- Desktop, Android, Linux and web retry after interruptions. Power, network reachability and a running backend are still required. A failed connection never disables certificate checks.
- The interface follows the device locale. Missing labels fall back to English. Some translations are automated. Tool output and existing messages keep their original language. The backend passes the requested language to the model for each turn.

## Build and test

Run commands in the directory in the first column. Use the Gradle wrapper for Android and the pinned dependency files for the other clients.

| Directory | Commands |
| --- | --- |
| Repository root on Windows | `npm ci`, `npm run runner:build`, `npm run typecheck`, `npm run lint`, `npm test`, `npm run build`, `npm run package` |
| `shared` | `TEST-BACKEND.cmd` on Windows or `sh backend/build.sh test` with a JDK 17 toolchain |
| `shared/android-app` | `./gradlew :app:testDebugUnitTest :app:lintRelease :app:assembleDebug` or `gradlew.bat` on Windows |
| `clients/flutter` | `flutter pub get`, `flutter analyze`, `flutter test`, then `flutter build web --release --no-web-resources-cdn` or `flutter build linux --release` on Linux |
| `shared/admin-controll` | Install .NET 10 and Go, then run `dotnet publish -c Release -r win-x64` on Windows. The embedded sandbox SSH package is optional. |

The Windows desktop build also needs Rust and the Windows native build toolchain. The Android release task produces a package that must be signed with your own trusted key. Add `-PadisPhoneUpdate=true` to `:app:assembleRelease` for the legacy phone application ID. Keep the existing signing identity for updates. The Apple workflows need macOS and separate signing credentials. See [Codemagic](docs/CODEMAGIC.md) for details.

## Release archive

- [Android through 0.1.26](https://github.com/betimspahiu40-del/ADIS-KI/releases/tag/archive-android-0.1.0-0.1.26) includes a build index with package names and signing information.
- [Windows through 0.6.9](https://github.com/betimspahiu40-del/ADIS-KI/releases/tag/archive-desktop-0.1.0-0.6.9) contains installers and portable builds.
- [Linux, web and companion builds](https://github.com/betimspahiu40-del/ADIS-KI/releases/tag/archive-platforms-2026-12-12) includes backend and Admin Controll builds.

Use the current release for everyday use. Older builds are archived for comparison and may contain known bugs. Files marked `sanitized` have had bundled personal connection settings removed and were signed again. Compare file hashes against the corresponding release checksums.

## License

See [LICENSE](LICENSE) and [third-party notices](resources/THIRD-PARTY-NOTICES.txt). External model weights and development tools have separate terms.

