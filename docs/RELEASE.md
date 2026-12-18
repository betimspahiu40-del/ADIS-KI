# Release notes

## December 18, 2026

This release includes Android 0.1.28, Windows Desktop 0.6.10, Linux and web 0.4.1, the Java backend 0.1.19 and Admin Controll. Android 0.1.27 is included for users comparing the chat crash fix with this update. Use 0.1.28 for daily work.

- **TLS and streaming.** Windows now stops the handshake timer when the pinned connection is ready. Longer model responses, build streams and downloads use their own time limits. The backend keeps idle streams alive while work continues.
- **Automatic recovery.** Android can restore a local device session after reinstall and retry a slow storage service. A successful exchange survives a temporary settings outage. Existing active phone sessions can renew against backend 0.1.19. Windows can reconnect after local port or token changes when the certificate still matches.
- **Language.** Clients use the device language and send a language preference with requests. This release adds language catalogs, adjusts text direction and provides an English fallback. Translation coverage varies. Saved messages, filenames and command output are preserved.
- **App creation.** Android project checks catch conflicting layout content, missing resources and low-contrast text in supported cases. An interrupted repair can continue in the original project.
- **Web and Linux.** The web build serves rendering assets locally. The client handles temporary outages, missing history entries and malformed approval cards. The Linux package includes its runtime files.

## Chat recovery and pairing

- Android now opens chats containing incomplete build approvals, legacy message formats and repeated message IDs. Failed jobs stay visible without exposing actions that cannot be executed.
- Desktop and Android protect a working backend connection against accidental changes. Private Android builds can perform first setup without scanning a code. To recover after reinstall on the same phone, use the same signed package and keep Google Backup enabled. If device access has expired or been removed, a new pairing is required.
- The backend reuses the project bound to an interrupted Android turn for explicit repair requests. A previously failed build is reported as failed on replay.
- App icons now use the new black-and-white ADIS mark. Supported clients pass their device language to the model. The saved custom system prompt remains part of the chat.

## Coding, tools and testing

- Task progress groups related operations and displays commands, elapsed time and file results. Generated downloads come from actual output files.
- Chat settings keep the selected context window and custom prompt across restarts. Repetition checks and bounded history handling reduce runaway responses.
- Windows Desktop can use the selected display for verified pointer movement and Paint drawing. Active screen sharing, focus and permission checks still apply.
- Admin Controll connects to configured guest environments. It provides separate controls for guest terminals, screen previews and the web download workflow.
- Configured APK jobs use an isolated emulator for installation, launch and optional interaction checks. Compiler errors, failed steps and runtime diagnostics are available for repair. Building an APK and passing its runtime checks are reported separately.

## Compatibility

Android packages with different application IDs or signatures do not update each other. Preserve your existing installation and choose the matching update. The Linux archive includes a full application bundle. The web archive must be served from a web server. The backend JAR requires Java 17 and separate local configuration. Personal setup files and model weights are excluded. The APKs use the project’s existing development certificate for update compatibility. Windows packages are not Authenticode-signed. Compare the SHA-256 digests with the release manifest.

