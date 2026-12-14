# ADIS Windows Builder

Windows Server Core / Hyper-V, ContainerUser, PowerShell 5, CMD, Python 3.13.17,
Pip, PyInstaller 6.22.3, Pillow, Requests, pytest, Ruff, Node.js 24 with npm,
.NET SDK 10, .NET Framework C# compiler, JDK 17, Gradle 8.11.1,
Android SDK 35, Build Tools 34.0.0 and 35.0.0 (aapt2, D8, zipalign, apksigner), Apktool 3.0.3.

Runtime: 4 GiB RAM, 2 CPUs, 15 minutes, no network. Image/tool installation is
separate from user file transfers (920 MiB per file, 4 GiB workspace).
Complex builds can exceed RAM/time. Offline Gradle only resolves cached dependencies.

Inputs: C:\job\input. Create project directories under C:\job.
GRADLE_HOME=C:\tools\gradle; Gradle launcher=C:\tools\gradle\bin\gradle.bat.
ANDROID_HOME/ANDROID_SDK_ROOT=C:\tools\android; JAVA_HOME=C:\tools\jdk.
These values are already configured. Do not replace them with guessed laptop paths.
Outputs: regular files directly in C:\job\output. Preserve project sources and
the build signing key in an output ZIP if another job should continue the project.
Every job uses a new ephemeral container. The laptop is not a build target.
Build-Apk.ps1 also exports a source ZIP with the signing key for later jobs.
Keep this ZIP private and reuse its key for app updates.

APK without Gradle: create AndroidManifest.xml, src\package\MainActivity.java,
and optional res\values\strings.xml / layouts. Then:
  powershell -File C:\tools\Build-Apk.ps1 -Project C:\job\myapp -Output C:\job\output\MyApp.apk -SourceName MyApp

APK with Gradle: put a complete build.gradle.kts project under C:\job\myapp.
Build-Apk.ps1 uses preinstalled Gradle with --offline, --no-daemon, one worker.
If a dependency is missing, report the concrete error; do not claim an APK exists.
AGP may select Build Tools 34.0.0 by default; both 34.0.0 and 35.0.0 are installed.
The generated Gradle 8.11.1 API JAR is cached, avoiding regeneration for every new job.
The APK helper uses the installed SDK AAPT2 executable, avoiding an uncached Maven
download of AAPT2 while the runtime has no network.
Use the installed helper instead of invoking gradlew.bat. Do not create empty XML
resources or guess APK output names. Include all referenced source classes and resources.

ADIS managed Android projects are complete ZIP snapshots, including their private
development signing key. Extract the selected snapshot from C:\job\input into
C:\job\project and call Build-Apk.ps1 with that exact project directory.
For a conventional Gradle app module, the helper builds :app:assembleDebug and
reads app\build\outputs\apk\debug. It rejects ambiguous APK variants.
An APK is only successful after the compiler and apksigner both succeed.

Windows app with a window, C# WinForms (.NET Framework 4.x, single EXE):
  powershell -File C:\tools\Build-Exe.ps1 -Project C:\job\myapp -Kind winforms -Name MyApp
Use C# 5 syntax and an [STAThread] entry point that calls Application.Run(form).
Provide the requested controls and functionality. The builder checks the PE
subsystem. To export source files too, run Archive-Project.ps1 with -Project
C:\job\myapp -Name MyApp.

Python GUI EXE (one file, no Python required on target):
  powershell -File C:\tools\Build-Exe.ps1 -Project C:\job\myapp\main.py -Kind python -Name MyApp -Gui
Implement a GUI using Tkinter. Omit -Gui only for a requested console program:
  powershell -File C:\tools\Build-Exe.ps1 -Project C:\job\main.py -Kind python

.NET EXE (requires the matching .NET runtime unless separately packaged):
  powershell -File C:\tools\Build-Exe.ps1 -Project C:\job\myapp\myapp.csproj -Kind dotnet
For GUI .NET projects use WinExe and -Gui -Name MyApp. Keep required published
sidecar files together with the EXE.

Run JavaScript with node.exe and use npm.cmd for project scripts. Jobs are offline.

APK inspection/rebuild: java -jar C:\tools\apktool.jar --help
Never install or launch generated EXEs automatically on the host. APK installation
is a separate user action through the Android installer. No cheats/illegal tasks.

The initial working directory is C:\job\input. Relative names refer to the explicitly selected frozen inputs. Build a complete project tree under C:\job before invoking the APK helper; do not simulate Gradle wrappers. Use installed gradle.bat when no real wrapper exists. Output files must be in C:\job\output.
