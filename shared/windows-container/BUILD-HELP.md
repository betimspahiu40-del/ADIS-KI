# ADIS Windows Builder

Windows Server Core / Hyper-V, ContainerUser, PowerShell 5, CMD, Python 3.13.17,
Pip, PyInstaller 6.22.3, .NET SDK 10, JDK 17, Gradle 8.11.1,
Android SDK 35 (aapt2, D8, zipalign, apksigner), Apktool 3.0.3.

Runtime: 2 GiB RAM, 2 CPUs, 15 minutes, no network. Image/tool installation is
separate from user file transfers (920 MiB per file, 4 GiB workspace).
Complex builds can exceed RAM/time. Offline Gradle only resolves cached dependencies.

Inputs: C:\job\input. Create project directories under C:\job.
Outputs: regular files directly in C:\job\output. Preserve project sources and
the build signing key in an output ZIP if another job should continue the project.
Every job uses a new ephemeral container. The laptop is not a build target.
Build-Apk.ps1 also exports a source ZIP with the signing key for later jobs.
Keep this ZIP private and reuse its key for app updates.

APK without Gradle: create AndroidManifest.xml, src\package\MainActivity.java,
and optional res\values\strings.xml / layouts. Then:
  powershell -File C:\tools\Build-Apk.ps1 -Project C:\job\myapp

APK with Gradle: put a complete build.gradle.kts project under C:\job\myapp.
Build-Apk.ps1 uses preinstalled Gradle with --offline, --no-daemon, one worker.
If a dependency is missing, report the concrete error; do not claim an APK exists.

Python EXE (one file, no Python required on target):
  powershell -File C:\tools\Build-Exe.ps1 -Project C:\job\main.py -Kind python

.NET EXE (requires the matching .NET runtime unless separately packaged):
  powershell -File C:\tools\Build-Exe.ps1 -Project C:\job\myapp\myapp.csproj -Kind dotnet

APK inspection/rebuild: java -jar C:\tools\apktool.jar --help
Never install or launch generated EXEs automatically on the host. APK installation
is a separate user action through the Android installer. No cheats/illegal tasks.
