param([string]$StagePath=(Join-Path $env:LOCALAPPDATA 'AdisKiBuildTools\0.1.5\context'),[string]$GradleCache=(Join-Path $env:LOCALAPPDATA 'AdisKiBuildTools\gradle-home-015\caches'))
$ErrorActionPreference='Stop'
$projectPath=Split-Path (Split-Path $PSScriptRoot -Parent) -Parent
$stageFull=[IO.Path]::GetFullPath($StagePath)
if($stageFull -like '*\Downloads\*'){throw 'Build-Kontext außerhalb von Downloads wählen.'}
New-Item -ItemType Directory -Path (Join-Path $stageFull 'tools') -Force | Out-Null
$toolsPath=Join-Path $stageFull 'tools'
function Copy-ToolTree([string]$Source,[string]$Target){
    if(-not(Test-Path -LiteralPath $Source)){throw ('Werkzeug fehlt: '+$Source)}
    & robocopy.exe $Source $Target /E /R:1 /W:1 /NFL /NDL /NJH /NJS /NP /XJ | Out-Null
    if($LASTEXITCODE -ge 8){throw ('Werkzeugkopie fehlgeschlagen: '+$Source)}
}
$pythonFile=Join-Path $toolsPath 'python-installer.exe'
if(-not(Test-Path -LiteralPath $pythonFile)){Invoke-WebRequest 'https://www.python.org/ftp/python/3.13.17/python-3.13.17-amd64.exe' -OutFile $pythonFile}
$signature=Get-AuthenticodeSignature -LiteralPath $pythonFile
if($signature.Status -ne 'Valid' -or $signature.SignerCertificate.Subject -notlike '*Python Software Foundation*'){throw 'Python-Installersignatur ungültig.'}
$apktool=Join-Path $toolsPath 'apktool.jar'
if(-not(Test-Path -LiteralPath $apktool)){Invoke-WebRequest 'https://github.com/iBotPeaches/Apktool/releases/download/v3.0.3/apktool_3.0.3.jar' -OutFile $apktool}
if((Get-FileHash -LiteralPath $apktool -Algorithm SHA256).Hash.ToLowerInvariant() -ne 'dbf930b076c6b9be08d57c449cacefc3bdd6b71ebd59b3066fc0e1f5b14f9423'){throw 'Apktool-Prüfsumme stimmt nicht.'}
$javaPath=Split-Path (Split-Path (Get-Command java.exe).Source -Parent) -Parent
Copy-ToolTree $javaPath (Join-Path $toolsPath 'jdk')
$sdkPath=Join-Path $env:LOCALAPPDATA 'Android\Sdk'
foreach($sdkPart in @('build-tools\35.0.0','platforms\android-35','licenses')){Copy-ToolTree (Join-Path $sdkPath $sdkPart) (Join-Path $toolsPath ('android\'+$sdkPart))}
$sdkManager=Get-ChildItem -LiteralPath (Join-Path $sdkPath 'cmdline-tools') -Directory | Where-Object {Test-Path -LiteralPath (Join-Path $_.FullName 'bin\sdkmanager.bat')} | Select-Object -First 1
if($sdkManager){Copy-ToolTree $sdkManager.FullName (Join-Path $toolsPath 'android\cmdline-tools\latest')}
$gradleLaunch=Get-ChildItem -LiteralPath (Join-Path $env:USERPROFILE '.gradle\wrapper\dists\gradle-8.11.1-bin') -Filter gradle.bat -Recurse | Select-Object -First 1
if(-not $gradleLaunch){throw 'Gradle 8.11.1 fehlt.'}
Copy-ToolTree (Split-Path (Split-Path $gradleLaunch.FullName -Parent) -Parent) (Join-Path $toolsPath 'gradle')
if(Test-Path -LiteralPath (Join-Path $GradleCache 'modules-2')){Copy-ToolTree (Join-Path $GradleCache 'modules-2') (Join-Path $toolsPath 'gradle-home\caches\modules-2')}
Copy-Item -LiteralPath (Join-Path $projectPath 'windows-container\Dockerfile') -Destination (Join-Path $stageFull 'Dockerfile') -Force
foreach($item in @('Build-Apk.ps1','Build-Exe.ps1','Archive-Project.ps1','Run-SandboxJob.ps1','BUILD-HELP.md')){Copy-Item -LiteralPath (Join-Path $projectPath ('windows-container\'+$item)) -Destination (Join-Path $toolsPath $item) -Force}
[IO.File]::WriteAllText((Join-Path $toolsPath 'requirements.txt'),"pyinstaller==6.22.3`n",(New-Object Text.UTF8Encoding($false)))
$wheelPath=Join-Path $stageFull 'wheels';New-Item -ItemType Directory -Path $wheelPath -Force | Out-Null
& python.exe -m pip download --only-binary=:all: --platform win_amd64 --python-version 3.13 --dest $wheelPath -r (Join-Path $toolsPath 'requirements.txt')
if($LASTEXITCODE -ne 0){throw 'Python-Build-Abhängigkeiten nicht vorbereitet.'}
@{python='3.13.17';pyinstaller='6.22.3';apktool='3.0.3';javaSource=$javaPath;androidPlatform=35;gradle='8.11.1';created=(Get-Date).ToUniversalTime().ToString('o')} | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $toolsPath 'toolchain.json') -Encoding UTF8
Write-Host ('Build-Kontext vorbereitet: '+$stageFull)
