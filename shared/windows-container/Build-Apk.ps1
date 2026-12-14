param([Parameter(Mandatory=$true)][string]$Project,[string]$Output='C:\job\output\app.apk',[string]$SourceName='')
$ErrorActionPreference='Stop'
$projectFull=[IO.Path]::GetFullPath($Project)
if(-not $projectFull.StartsWith('C:\job\',[StringComparison]::OrdinalIgnoreCase)){throw 'Projekt muss unter C:\job liegen.'}
if(-not ([IO.Path]::GetFullPath($Output)).StartsWith('C:\job\output\',[StringComparison]::OrdinalIgnoreCase)){throw 'APK-Ausgabe muss in C:\job\output liegen.'}
Push-Location $projectFull
try{
    if((Test-Path -LiteralPath 'build.gradle.kts' -PathType Leaf) -or (Test-Path -LiteralPath 'build.gradle' -PathType Leaf)){
        $appModule=(Test-Path -LiteralPath 'app\build.gradle.kts' -PathType Leaf) -or (Test-Path -LiteralPath 'app\build.gradle' -PathType Leaf)
        $task=if($appModule){':app:assembleDebug'}else{'assembleDebug'}
        & gradle.bat $task --offline --no-daemon --console=plain --max-workers=1 '-Dorg.gradle.jvmargs=-Xmx1536m -Dfile.encoding=UTF-8' '-Pandroid.aapt2FromMavenOverride=C:\tools\android\build-tools\35.0.0\aapt2.exe'
        if($LASTEXITCODE -ne 0){throw 'Gradle-Build fehlgeschlagen. Offline sind nur vorinstallierte Abhängigkeiten verfügbar.'}
        $apkRoot=if($appModule){Join-Path $projectFull 'app\build\outputs\apk\debug'}else{Join-Path $projectFull 'build\outputs\apk\debug'}
        $apks=@(Get-ChildItem -LiteralPath $apkRoot -Filter '*debug.apk' -File -ErrorAction SilentlyContinue)
        if($apks.Count -eq 0){throw 'Gradle hat im tatsächlichen Debug-Ausgabeordner keine APK erzeugt.'}
        if($apks.Count -ne 1){throw 'Mehrere Debug-APKs vorhanden; gewünschte ABI/Variante ausdrücklich auswählen.'}
        Copy-Item -LiteralPath $apks[0].FullName -Destination $Output -Force
        & C:\tools\android\build-tools\35.0.0\apksigner.bat verify --verbose $Output
        if($LASTEXITCODE -ne 0){throw 'Gradle-APK-Signaturprüfung fehlgeschlagen.'}
        & C:\tools\Archive-Project.ps1 -Project $projectFull -Name $SourceName;return
    }
    $build=Join-Path $projectFull 'build-adis';New-Item -ItemType Directory -Path $build,(Join-Path $build 'classes'),(Join-Path $build 'dex') -Force | Out-Null
    $android='C:\tools\android\platforms\android-35\android.jar'
    $bt='C:\tools\android\build-tools\35.0.0'
    $resources=Join-Path $projectFull 'res';$resourcesZip=Join-Path $build 'resources.zip'
    if(Test-Path -LiteralPath $resources){& "$bt\aapt2.exe" compile --dir $resources -o $resourcesZip;if($LASTEXITCODE -ne 0){throw 'Ressourcen nicht kompilierbar.'}}
    $unsigned=Join-Path $build 'unsigned.apk'
    $link=@('link','-o',$unsigned,'-I',$android,'--manifest',(Join-Path $projectFull 'AndroidManifest.xml'),'--java',$build,'--min-sdk-version','26','--target-sdk-version','35','--auto-add-overlay')
    if(Test-Path -LiteralPath $resourcesZip){$link+=$resourcesZip}
    & "$bt\aapt2.exe" @link;if($LASTEXITCODE -ne 0){throw 'Android-Manifest/Ressourcen fehlerhaft.'}
    $sources=@(Get-ChildItem -LiteralPath (Join-Path $projectFull 'src'),$build -Filter '*.java' -Recurse | ForEach-Object {$_.FullName})
    if($sources.Count -eq 0){throw 'Java-Quellcode unter src fehlt.'}
    $arguments=@('-encoding','UTF-8','-source','8','-target','8','-bootclasspath',("$bt\core-lambda-stubs.jar;"+$android),'-d',(Join-Path $build 'classes'))+$sources
    & javac.exe @arguments;if($LASTEXITCODE -ne 0){throw 'Java-Kompilierung fehlgeschlagen.'}
    & jar.exe cf (Join-Path $build 'classes.jar') -C (Join-Path $build 'classes') .;if($LASTEXITCODE -ne 0){throw 'JAR fehlgeschlagen.'}
    & "$bt\d8.bat" --lib $android --min-api 26 --output (Join-Path $build 'dex') (Join-Path $build 'classes.jar');if($LASTEXITCODE -ne 0){throw 'DEX fehlgeschlagen.'}
    & jar.exe uf $unsigned -C (Join-Path $build 'dex') classes.dex;if($LASTEXITCODE -ne 0){throw 'DEX nicht ins APK eingefügt.'}
    $aligned=Join-Path $build 'aligned.apk';& "$bt\zipalign.exe" -f -p 4 $unsigned $aligned;if($LASTEXITCODE -ne 0){throw 'Zipalign fehlgeschlagen.'}
    $keystore=Join-Path $projectFull 'sandbox-build-key.jks'
    if(-not(Test-Path -LiteralPath $keystore)){& keytool.exe -genkeypair -keystore $keystore -storepass android -keypass android -alias androiddebugkey -dname 'CN=ADIS Local Build' -keyalg RSA -keysize 2048 -validity 3650 -noprompt;if($LASTEXITCODE -ne 0){throw 'Build-Schlüssel nicht erzeugt.'}}
    & "$bt\apksigner.bat" sign --ks $keystore --ks-pass pass:android --out $Output $aligned;if($LASTEXITCODE -ne 0){throw 'APK-Signatur fehlgeschlagen.'}
    & "$bt\apksigner.bat" verify --verbose $Output;if($LASTEXITCODE -ne 0){throw 'APK-Prüfung fehlgeschlagen.'}
    Get-FileHash -LiteralPath $Output -Algorithm SHA256
    & C:\tools\Archive-Project.ps1 -Project $projectFull -Name $SourceName
}finally{Pop-Location}
