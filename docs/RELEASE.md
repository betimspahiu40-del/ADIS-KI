# Release notes

## Chat recovery and pairing

- Android now opens chats containing incomplete build approvals, legacy message formats and repeated message IDs. Failed jobs stay visible without exposing actions that cannot be executed.
- Desktop and Android protect a working backend connection against accidental changes. Recovery uses a short-lived pairing QR from the local HTTPS backend. A clean reinstall requires a fresh pairing if the operating system removed the device credentials.
- The backend reuses the project bound to an interrupted Android turn for explicit repair requests. A previously failed build is reported as failed on replay.
- App icons now use the new black-and-white ADIS mark. Supported clients pass their device language to the model. The saved custom system prompt remains part of the chat.

## Coding, tools and testing

- Task progress groups related operations and displays commands, elapsed time and file results. Generated downloads come from actual output files.
- Chat settings keep the selected context window and custom prompt across restarts. Repetition checks and bounded history handling reduce runaway responses.
- Windows Desktop can use the selected display for verified pointer movement and Paint drawing. Active screen sharing, focus and permission checks still apply.
- Admin Controll connects to configured guest environments. It provides separate controls for guest terminals, screen previews and the web download workflow.
- Configured APK jobs use an isolated emulator for installation, launch and optional interaction checks. Compiler errors, failed steps and runtime diagnostics are available for repair. Building an APK and passing its runtime checks are reported separately.

## Compatibility

Android packages with different application IDs or signatures do not update each other. Preserve your existing installation and choose the matching update. The Linux archive includes a full application bundle. The web archive must be served from a web server. The backend JAR requires Java 17 and separate local configuration.

