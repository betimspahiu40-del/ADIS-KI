[CmdletBinding(DefaultParameterSetName='Host')]
param(
    [Parameter(Mandatory)][string]$Apk,
    [Parameter(Mandatory, ParameterSetName='Host')][ValidatePattern('^emulator-[0-9]{4,5}$')][string]$Serial,
    [Parameter(Mandatory, ParameterSetName='Container')][switch]$Container,
    [Parameter(Mandatory)][string]$ReportDirectory,
    [string]$Sdk = (Join-Path $env:LOCALAPPDATA 'Android\Sdk'),
    [string]$TapResourceId,
    [string]$TapText,
    [string]$ExpectedText,
    [string]$UiCheckFile,
    [switch]$Preview,
    [switch]$StartEmulator
)
$ErrorActionPreference = 'Stop'
$stopRequest = Join-Path $ReportDirectory 'cancel.requested'
function Assert-TestActive {
    if (Test-Path -LiteralPath $stopRequest -PathType Leaf) {
        throw [System.OperationCanceledException]::new('APK-Test abgebrochen.')
    }
}
Assert-TestActive
$adb = Join-Path $Sdk 'platform-tools\adb.exe'
$aapt = Join-Path $Sdk 'build-tools\35.0.0\aapt2.exe'
$apkPath = (Resolve-Path -LiteralPath $Apk).Path
if ([IO.Path]::GetExtension($apkPath) -ne '.apk') { throw 'APK-Datei erwartet.' }
$steps = @()
if ($UiCheckFile) {
    if ($TapResourceId -or $TapText -or $ExpectedText) { throw 'Für den Klicktest ist genau eine Eingabequelle erlaubt.' }
    $check = Get-Content -LiteralPath $UiCheckFile -Raw -Encoding UTF8 | ConvertFrom-Json
    $steps = if ($null -ne $check.steps) { @($check.steps) } else { @($check) }
    $steps = @($steps)
    if (!$steps.Count -or $steps.Count -gt 8) { throw 'Ein Testablauf braucht zwischen einem und acht Bedienschritten.' }
    foreach ($step in $steps) {
        $fields = @($step.PSObject.Properties.Name)
        if ($fields -contains 'relaunch') {
            if ($fields.Count -ne 2 -or $step.relaunch -isnot [bool] -or !$step.relaunch -or
                $step.expectedText -isnot [string] -or [string]::IsNullOrWhiteSpace($step.expectedText) -or $step.expectedText.Length -gt 180) {
                throw 'Ein Neustart-Schritt braucht relaunch=true und den erwarteten Text.'
            }
            continue
        }
        $selectedByText = $fields -contains 'tapText'
        $selectedById = $fields -contains 'resourceId'
        $target = if ($selectedByText) { $step.tapText } else { $step.resourceId }
        if ($selectedByText -eq $selectedById -or $target -isnot [string] -or
            [string]::IsNullOrWhiteSpace($target) -or $target.Length -gt 180 -or
            $step.expectedText -isnot [string] -or [string]::IsNullOrWhiteSpace($step.expectedText) -or
            $step.expectedText.Length -gt 180 -or @($fields | Where-Object { $_ -notin @('tapText','resourceId','inputText','expectedText') }).Count) {
            throw 'Der Bedienschritt braucht ein eindeutiges Ziel und einen erwarteten sichtbaren Text.'
        }
        if ($selectedById -and $target -cnotmatch '\A[A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z][A-Za-z0-9_]*)*:id/[A-Za-z][A-Za-z0-9_]*\z') {
            throw 'Ungültige Ressourcen-ID für den Android-Test.'
        }
        if ($fields -contains 'inputText') {
            if ($step.inputText -isnot [string] -or $step.inputText.Length -gt 120 -or
                $step.inputText -cnotmatch '\A[A-Za-z0-9._@-]+(?: [A-Za-z0-9._@-]+)*\z') {
                throw 'Ungültige Testeingabe. Verwende ASCII-Buchstaben, Ziffern, Leerzeichen oder ._@-.'
            }
        }
    }
}
if ($TapResourceId -and $TapText) { throw 'Wähle für den Klicktest eine Ressourcen-ID oder einen sichtbaren Text.' }
if ($TapResourceId -or $TapText) {
    if (!$ExpectedText) { throw 'Für einen Klicktest ist der erwartete Text erforderlich.' }
    $steps = @(@{ resourceId = $TapResourceId; tapText = $TapText; expectedText = $ExpectedText })
}
function Invoke-WslCommand {
    $workerInput.WriteLine((ConvertTo-Json -InputObject ([string[]]$args) -Compress))
    $line = $worker.StandardOutput.ReadLine()
    if (!$line) { throw 'Verbindung zum Android-Testcontainer wurde beendet.' }
    $result = $line | ConvertFrom-Json
    if ($result.exitCode -ne 0) { throw ('Android-Testcontainer: ' + $result.error + ' ' + ($result.output -join ' ')) }
    return $result.output
}
function Invoke-Podman {
    return Invoke-WslCommand podman @args
}
function Get-WslPath([string]$Path) {
    $absolute = [IO.Path]::GetFullPath($Path).Replace('\', '/')
    $pathInUbuntu = Invoke-WslCommand wslpath -a -u $absolute
    if ($pathInUbuntu -notmatch '^/') {
        throw 'WSL konnte den Pfad zur Testdatei nicht auflösen.'
    }
    return $pathInUbuntu
}
function Invoke-Adb {
    $ErrorActionPreference = 'Continue'
    if ($Container) {
        return Invoke-Podman exec $testContainerId /android/sdk/platform-tools/adb -s $Serial @args
    }
    $result = & $adb -s $Serial @args 2>&1
    if ($LASTEXITCODE -ne 0) { throw ('ADB fehlgeschlagen: ' + ($result -join ' ')) }
    return $result | Where-Object { $_ -is [string] }
}
function Test-EmulatorReady {
    # sys.boot_completed can be set before the services used to put Android offline exist.
    $state = @(Invoke-Adb shell 'getprop sys.boot_completed; service check phone; service check connectivity; service check wifi')
    return ($state -contains '1' -and $state -contains 'Service phone: found' -and
        $state -contains 'Service connectivity: found' -and $state -contains 'Service wifi: found')
}
if ($Container) {
    $wsl = Join-Path $env:SystemRoot 'System32\wsl.exe'
    $containerName = 'adis-android-apk-qa'
    $image = 'us-docker.pkg.dev/android-emulator-268719/images/30-google-x64-no-metrics@sha256:6038625bebef907fded8d53cfc7b98fcbbb37fe8910f4c92030943ed61d9cd8b'
    $Serial = 'emulator-5556'
    $info = New-Object Diagnostics.ProcessStartInfo
    $info.FileName = $wsl
    $info.Arguments = '--distribution Ubuntu --user root --cd "' + $PSScriptRoot + '" --exec /usr/bin/python3 -u android-qa-wsl.py'
    $info.CreateNoWindow = $true
    $info.UseShellExecute = $false
    $info.RedirectStandardInput = $true
    $info.RedirectStandardOutput = $true
    $info.RedirectStandardError = $true
    $worker = [Diagnostics.Process]::Start($info)
    $workerInput = New-Object IO.StreamWriter($worker.StandardInput.BaseStream, (New-Object Text.UTF8Encoding($false)))
    $workerInput.AutoFlush = $true
    $workerErrors = $worker.StandardError.ReadToEndAsync()
    $greeting = $worker.StandardOutput.ReadLineAsync()
    if (!$greeting.Wait(30000) -or $greeting.Result -ne 'adis-android-qa') {
        if (!$worker.HasExited) { $worker.Kill() }
        $workerInput.Dispose()
        $reason = if ($workerErrors.Wait(1000)) { $workerErrors.Result -replace '\x00', '' }
        $worker.Dispose()
        throw "Android-Testcontainer konnte nicht verbunden werden. $reason"
    }
    $expectedImage = Invoke-Podman image inspect --format '{{.Id}}' $image
    $existing = Invoke-Podman ps -a --filter "name=^$containerName$" --format '{{.Names}}'
    if ($existing -notcontains $containerName) {
        if (!$StartEmulator) { throw 'Android-Testcontainer läuft noch nicht.' }
        Invoke-Podman run --detach --pull=never --name $containerName --label 'de.adis.role=apk-qa' `
            --network none --device /dev/kvm --memory 3g --cpus 2 --cap-drop all --security-opt no-new-privileges `
            --env 'EMULATOR_PARAMS=-memory 1536 -no-snapshot -read-only -no-audio -gpu swiftshader_indirect -accel on' $image | Out-Null
    }
    $instance = (Invoke-Podman container inspect $containerName | Out-String | ConvertFrom-Json)[0]
    $testContainerId = [string]$instance.Id
    if ($testContainerId -notmatch '^[a-f0-9]{64}$' -or
        ($instance.Image -replace '^sha256:', '') -ne ($expectedImage -replace '^sha256:', '') -or
        $instance.Config.Labels.'de.adis.role' -ne 'apk-qa' -or $instance.HostConfig.Privileged -or
        $instance.HostConfig.NetworkMode -ne 'none' -or @($instance.Mounts | Where-Object { $_.Type -eq 'bind' }).Count -ne 0) {
        throw 'Der vorhandene Container entspricht nicht der isolierten ADIS-Testumgebung.'
    }
    if (!$instance.State.Running) {
        if (!$StartEmulator) { throw 'Android-Testcontainer läuft noch nicht.' }
        Invoke-Podman start $testContainerId | Out-Null
    }
    if ($StartEmulator) {
        $bootTimer = [Diagnostics.Stopwatch]::StartNew()
        while ($bootTimer.Elapsed.TotalSeconds -lt 265) {
            Assert-TestActive
            try { if (Test-EmulatorReady) { break } } catch {
                if ((Invoke-Podman container inspect --format '{{.State.Running}}' $testContainerId) -ne 'true') { throw }
            }
            Start-Sleep -Seconds 2
        }
    }
} elseif ($StartEmulator) {
    if ($Serial -ne 'emulator-5564') { throw 'Automatischer Start ist für den ADIS-Testport 5564 reserviert.' }
    $devices = & $adb devices
    if (!($devices -match '^emulator-5564\s')) {
        $emulator = Join-Path $Sdk 'emulator\emulator.exe'
        if ((& $emulator -list-avds) -notcontains 'ADIS_Generated_QA') { throw 'Der Test-AVD ADIS_Generated_QA fehlt.' }
        New-Item -ItemType Directory -Force -Path $ReportDirectory | Out-Null
        Start-Process -FilePath $emulator -ArgumentList @('-avd','ADIS_Generated_QA','-port','5564','-no-snapshot','-no-audio','-no-window','-memory','1536','-gpu','swiftshader') -WindowStyle Hidden -RedirectStandardOutput (Join-Path $ReportDirectory 'emulator.out') -RedirectStandardError (Join-Path $ReportDirectory 'emulator.err')
    }
    for ($attempt=0; $attempt -lt 90; $attempt++) {
        Assert-TestActive
        try { if (Test-EmulatorReady) { break } } catch { Write-Verbose $_ }
        Start-Sleep -Seconds 2
    }
}
$avdName = (Invoke-Adb emu avd name | Select-Object -First 1).Trim()
$expectedAvds = if ($Container) { @('Pixel2') } else { @('ADIS_Generated_QA', 'AdisNested') }
if ($avdName -notin $expectedAvds) { throw 'Nur ein dedizierter ADIS-Testemulator wird akzeptiert.' }
if (!(Test-EmulatorReady)) { throw 'Testemulator bootet noch oder Android-Dienste sind nicht startbereit.' }
# One fixed ADB request avoids several round trips to the isolated container.
if ($Container) {
    $configure = 'wm size 720x1280; wm density 320; cmd connectivity airplane-mode enable; svc wifi disable; svc data disable; settings get global airplane_mode_on; getprop ro.build.version.sdk'
    $result = @(Invoke-Adb shell $configure)
    if ($result.Count -lt 2 -or $result[-2].Trim() -ne '1' -or $result[-1].Trim() -notmatch '^\d+$') {
        throw 'Der Testemulator konnte nicht offline geschaltet werden.'
    }
    $androidApi = [int]$result[-1]
} else {
    $androidApi = [int](Invoke-Adb shell getprop ro.build.version.sdk | Select-Object -First 1)
    Invoke-Adb shell cmd connectivity airplane-mode enable | Out-Null
    Invoke-Adb shell svc wifi disable | Out-Null
    Invoke-Adb shell svc data disable | Out-Null
    if ((Invoke-Adb shell settings get global airplane_mode_on | Select-Object -First 1) -ne '1') { throw 'Der Testemulator konnte nicht offline geschaltet werden.' }
}
$metadata = (& $aapt dump badging $apkPath) -join "`n"
if ($LASTEXITCODE) { throw 'APK-Metadaten sind nicht lesbar.' }
$package = [regex]::Match($metadata, "(?m)^package: name='([a-zA-Z0-9_.]+)'").Groups[1].Value
$activity = [regex]::Match($metadata, "(?m)^launchable-activity: name='([a-zA-Z0-9_.$]+)'").Groups[1].Value
if (!$package -or !$activity) { throw 'APK besitzt keine bestätigte Start-Activity.' }
if ($package -notmatch '^[a-zA-Z][a-zA-Z0-9_]*(\.[a-zA-Z][a-zA-Z0-9_]*)+$') { throw 'Ungültiges APK-Paket.' }

New-Item -ItemType Directory -Force -Path $ReportDirectory | Out-Null
$qaRun = [guid]::NewGuid().ToString('N')
$prefix = '/sdcard/adis-qa-' + $qaRun
$containerPath = '/tmp/' + ($prefix.Split('/')[-1])
$installed = $false
$stage = 'installation'
$stepsPassed = 0
$actions = @()
$verifiedText = $ExpectedText
$ui = $null
$failedCheck = $null
$crashBaseline = $null
$crash = $null
function Read-CrashLog {
    Invoke-Adb logcat -b crash -d -t 300 -v threadtime -s 'AndroidRuntime:E'
}
function Find-AppCrash([string[]]$Lines, [string[]]$Baseline, [string]$PackageName) {
    $byProcess = @{}
    $latest = $null
    foreach ($line in $Lines) {
        if ($line -notmatch '^\d{2}-\d{2}\s+\d{2}:\d{2}:\d{2}\.\d+\s+(\d+)\s+\d+\s+E AndroidRuntime:\s*(.*)$') { continue }
        $processId = $Matches[1]
        $entry = $Matches[2]
        if ($entry.StartsWith('FATAL EXCEPTION:')) {
            $byProcess.Remove($processId)
            if ($Baseline -cnotcontains $line) {
                $byProcess[$processId] = @{process=''; exception=''; frames=[Collections.Generic.List[string]]::new(); appFrames=[Collections.Generic.List[string]]::new()}
            }
            continue
        }
        $current = $byProcess[$processId]
        if (!$current) { continue }
        if ($entry -match '^Process: ([\w.]+(?::[\w.]+)?), PID: (\d+)$') {
            $processName = $Matches[1]
            if ($Matches[2] -eq $processId -and ($processName.Split(':')[0] -ceq $PackageName)) {
                $current.process = $processName
            } else { $byProcess.Remove($processId) }
            continue
        }
        if (!$current.process) { continue }
        if ($entry -match '^(?:Caused by: )?((?:[\w$]+\.)+[\w$]+)(?::|$)' -and $Matches[1].Length -le 160) {
            $current.exception = $Matches[1]
            $latest = $current
        }
        if ($entry -match '^at ([\w.$<>-]+\([\w.$-]+\.(?:java|kt):\d+\))$' -and $Matches[1].Length -le 220) {
            $frame = $Matches[1]
            if ($current.frames.Count -lt 4) { $current.frames.Add($frame) }
            if ($current.appFrames.Count -lt 12 -and $frame.StartsWith($PackageName+'.',[StringComparison]::Ordinal)) {
                $current.appFrames.Add($frame)
            }
        }
    }
    if ($latest) {
        $frames = if ($latest.appFrames.Count) { $latest.appFrames.ToArray() } else { $latest.frames.ToArray() }
        return [ordered]@{process=$latest.process; exception=$latest.exception; frames=@($frames)}
    }
}
function Read-DeviceUi([string]$Destination) {
    if ($Container) {
        $frame = Invoke-WslCommand 'qa-ui' $testContainerId $qaRun
        [IO.File]::WriteAllBytes($Destination, [Convert]::FromBase64String($frame))
    } else {
        $dump = Invoke-Adb shell uiautomator dump "$prefix.xml"
        if (($dump -join "`n") -notmatch 'dumped to:') { throw ('Android-Oberfläche konnte nicht gelesen werden: ' + ($dump -join ' ')) }
        Invoke-Adb pull "$prefix.xml" $Destination | Out-Null
    }
    return [xml](Get-Content -LiteralPath $Destination -Raw -Encoding UTF8)
}
function Invoke-UiTap($Element, [string]$ErrorMessage) {
    Assert-TestActive
    if ($Element.bounds -notmatch '^\[(\d+),(\d+)\]\[(\d+),(\d+)\]$') { throw $ErrorMessage }
    $x = [int](([int]$Matches[1] + [int]$Matches[3]) / 2)
    $y = [int](([int]$Matches[2] + [int]$Matches[4]) / 2)
    Invoke-Adb shell input tap $x $y | Out-Null
}
function Save-DeviceScreen([string]$Destination = (Join-Path $ReportDirectory 'screen.png')) {
    if ($Container) {
        $frame = Invoke-WslCommand 'qa-screen' $testContainerId
        [IO.File]::WriteAllBytes($Destination, [Convert]::FromBase64String($frame))
    } else {
        Invoke-Adb shell screencap -p "$prefix.png" | Out-Null
        Invoke-Adb pull "$prefix.png" $Destination | Out-Null
    }
}
function Publish-TestPreview([int]$CompletedSteps, [string]$Screenshot) {
    if (!$Preview) { return }
    $capture = Join-Path $ReportDirectory 'preview-capture.png'
    $staging = Join-Path $ReportDirectory 'preview-next.jpg'
    try {
        if (!$Screenshot) { Save-DeviceScreen $capture; $Screenshot = $capture }
        Add-Type -AssemblyName System.Drawing
        $image = [Drawing.Image]::FromFile($Screenshot)
        try {
            $scale = [Math]::Min(1.0, [Math]::Min(384.0 / $image.Width, 640.0 / $image.Height))
            $width = [Math]::Max(1, [int]($image.Width * $scale))
            $height = [Math]::Max(1, [int]($image.Height * $scale))
            $thumbnail = New-Object Drawing.Bitmap($image, $width, $height)
            try { $thumbnail.Save($staging, [Drawing.Imaging.ImageFormat]::Jpeg) }
            finally { $thumbnail.Dispose() }
        } finally { $image.Dispose() }
        [IO.File]::Move($staging, (Join-Path $ReportDirectory "preview-$CompletedSteps.jpg"))
    } catch { Write-Verbose 'Das Vorschaubild konnte nicht gesendet werden.' }
    finally {
        Remove-Item -LiteralPath $capture,$staging -ErrorAction SilentlyContinue
    }
}
try {
    Assert-TestActive
    $minimumSdk = [regex]::Match($metadata, "(?m)^sdkVersion:'(\d+)'")
    if ($minimumSdk.Success -and [int]$minimumSdk.Groups[1].Value -gt $androidApi) {
        $stage = 'emulator'
        throw "APK benötigt Android-API $($minimumSdk.Groups[1].Value). Der Testemulator hat API $androidApi."
    }
    if ((Invoke-Adb shell pm list packages --user 0 $package) -contains "package:$package") {
        throw 'Das Paket ist auf dem Testemulator bereits installiert. Nutze einen frischen Testemulator.'
    }
    $installPath = $apkPath
    if ($Container) {
        Invoke-Podman exec $testContainerId mkdir -- $containerPath | Out-Null
        $installPath = "$containerPath/app.apk"
        Invoke-Podman cp (Get-WslPath $apkPath) "${testContainerId}:$installPath" | Out-Null
    }
    Assert-TestActive
    $install = Invoke-Adb install --user 0 $installPath
    if ($install -notcontains 'Success') { throw ($install -join ' ') }
    $installed = $true
    Assert-TestActive
    $stage = 'launch'
    try { $crashBaseline = @(Read-CrashLog | Where-Object { $_ -match 'E AndroidRuntime:\s*FATAL EXCEPTION:' }) }
    catch { Write-Verbose 'Android-Absturzprotokoll ist vor dem Start nicht verfügbar.' }
    Assert-TestActive
    $launch = Invoke-Adb shell am start -n "$package/$activity"
    if (($launch -join "`n") -match '(?m)^\s*(Error|Exception)') { throw ($launch -join ' ') }
    $launchUi = Join-Path $ReportDirectory 'launch.xml'
    $ready = $false
    $closedSystemDialog = $false
    $launchTimer = [Diagnostics.Stopwatch]::StartNew()
    do {
        Assert-TestActive
        Start-Sleep -Seconds 2
        try { $ui = Read-DeviceUi $launchUi } catch { Write-Verbose $_; continue }
        $ready = $null -ne $ui.SelectSingleNode("//node[@package='$package']")
        if ($ready) { break }
        if ($Container -and $ui.SelectSingleNode("//node[@package='android' and @resource-id='android:id/alertTitle' and @text=`"System UI isn't responding`"]")) {
            $stage = 'emulator'
            $close = $ui.SelectSingleNode("//node[@package='android' and @resource-id='android:id/aerr_close']")
            if ($closedSystemDialog -or !$close) { throw 'Android-Systemdialog blockiert den Testemulator.' }
            Invoke-UiTap $close 'Android-Systemdialog blockiert den Testemulator.'
            $closedSystemDialog = $true
            $stage = 'launch'
            Invoke-Adb shell am start -n "$package/$activity" | Out-Null
        }
    } while ($launchTimer.Elapsed.TotalSeconds -lt 55)
    if (!$ready) {
        throw 'Nach dem Start war keine testbare Oberfläche des Pakets im Vordergrund.'
    }
    $stage = 'user-interface'
    if ($steps.Count) { Publish-TestPreview 0 }
    foreach ($step in $steps) {
        Assert-TestActive
        $number = $stepsPassed + 1
        $outcome = [string]$step.expectedText
        $action = if ($step.relaunch) { 'relaunch' } elseif ($step.inputText) { 'input' } else { 'tap' }
        $failedCheck = @{ step=$number; action=$action; tapText=$step.tapText; resourceId=$step.resourceId; expectedText=$outcome }
        if ($step.relaunch) {
            Invoke-Adb shell am force-stop --user 0 $package | Out-Null
            Assert-TestActive
            $started = (Invoke-Adb shell am start -W --user 0 -n "$package/$activity") -join "`n"
            if ($started -notmatch '(?m)^Status:\s*ok\s*$' -or $started -match '(?m)^\s*(Error|Exception|Warning: Activity not started)') {
                throw "Schritt ${number}: Die getestete App konnte nicht neu gestartet werden."
            }
        } else {
            if (@($ui.SelectNodes('//node') | Where-Object { $_.package -eq $package -and $_.text -eq $outcome }).Count) {
                throw "Schritt ${number}: Der erwartete Text ist bereits vor der Aktion sichtbar."
            }
            $elements = @($ui.SelectNodes('//node') | Where-Object {
                $_.package -eq $package -and
                    (($step.resourceId -and $_.'resource-id' -eq $step.resourceId) -or ($step.tapText -and $_.text -eq $step.tapText))
            })
            if ($elements.Count -ne 1) { throw "Schritt ${number}: Testelement fehlt oder ist nicht eindeutig." }
            $editClasses = @('android.widget.EditText','android.widget.AutoCompleteTextView','android.widget.MultiAutoCompleteTextView')
            $editor = $elements[0]
            if ($step.inputText -and $editor.class -notin $editClasses) { throw "Schritt ${number}: Das Ziel ist kein Eingabefeld." }
            Invoke-UiTap $elements[0] "Schritt ${number}: Testelement hat keine gültige Bildschirmposition."
            if ($step.inputText) {
                $focusState = Read-DeviceUi (Join-Path $ReportDirectory "focus-${number}.xml")
                $focused = @($focusState.SelectNodes('//node') | Where-Object {
                    $_.package -eq $package -and $_.focused -eq 'true' -and $_.class -in $editClasses -and
                        $(if ($editor.'resource-id') { $_.'resource-id' -eq $editor.'resource-id' } else { $_.text -eq $editor.text })
                })
                if ($focused.Count -ne 1) { throw "Schritt ${number}: Das Testfeld hat den Eingabefokus nicht erhalten." }
                Assert-TestActive
                # ADB's input command treats %s as a space. The validated alphabet has no shell operators.
                Invoke-Adb shell input text ($step.inputText.Replace(' ','%s')) | Out-Null
            }
        }
        $file = if ($steps.Count -eq 1) { 'after-action.xml' } else { "after-action-${number}.xml" }
        $destination = Join-Path $ReportDirectory $file
        for ($attempt=0; $attempt -lt 3; $attempt++) {
            Assert-TestActive
            $ui = Read-DeviceUi $destination
            if (@($ui.SelectNodes('//node') | Where-Object { $_.package -eq $package -and $_.text -eq $outcome }).Count) { break }
        }
        if ($attempt -eq 3) {
            $failedCheck.outcomeMissing = $true
            throw "Schritt ${number}: Erwarteter Text erschien nach der Aktion nicht."
        }
        $stepsPassed++
        $actions += $action
        $verifiedText = $outcome
        $failedCheck = $null
        if ($stepsPassed -lt $steps.Count) { Publish-TestPreview $stepsPassed }
    }
    if (!$steps.Count -and $ExpectedText -and @($ui.SelectNodes('//node') | Where-Object { $_.package -eq $package -and $_.text -eq $ExpectedText }).Count -eq 0) {
        throw 'Erwarteter Text fehlt auf der geprüften Oberfläche.'
    }
    if ($null -ne $crashBaseline) {
        try { $crash = Find-AppCrash -Lines @(Read-CrashLog) -Baseline $crashBaseline -PackageName $package }
        catch { Write-Verbose 'Android-Absturzprotokoll konnte nicht gelesen werden.' }
        if ($crash) { throw "Android meldet einen App-Absturz: $($crash.exception)." }
    }
    $stage = 'report'
    Assert-TestActive
    Save-DeviceScreen
    Publish-TestPreview $stepsPassed (Join-Path $ReportDirectory 'screen.png')
    $stream = [IO.File]::OpenRead($apkPath)
    $sha256 = [Security.Cryptography.SHA256]::Create()
    try { $hash = [BitConverter]::ToString($sha256.ComputeHash($stream)).Replace('-', '') }
    finally { $sha256.Dispose(); $stream.Dispose() }
    Assert-TestActive
    [ordered]@{
        package = $package
        activity = $activity
        apkSha256 = $hash
        avd = $avdName
        androidApi = $androidApi
        environment = if ($Container) { 'container' } else { 'host' }
        installation = 'passed'
        launch = 'passed'
        uiAction = if ($stepsPassed) { 'passed' } else { 'not-requested' }
        uiStepsPassed = $stepsPassed
        uiActions = $actions
        verifiedText = $verifiedText
    } | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $ReportDirectory 'report.json') -Encoding UTF8
    Get-Content -LiteralPath (Join-Path $ReportDirectory 'report.json')
} catch {
    $failure = $_
    if ($failure.Exception -is [System.OperationCanceledException]) { throw $failure }
    if (!$crash -and $null -ne $crashBaseline -and $stage -in @('launch','user-interface')) {
        try { $crash = Find-AppCrash -Lines @(Read-CrashLog) -Baseline $crashBaseline -PackageName $package }
        catch { Write-Verbose 'Android-Absturzprotokoll konnte nicht gelesen werden.' }
    }
    $report = [ordered]@{package=$package;activity=$activity;avd=$avdName;androidApi=$androidApi;environment=if ($Container) { 'container' } else { 'host' };stage=$stage;uiStepsPassed=$stepsPassed;error=$failure.Exception.Message}
    if ($failedCheck) { $report.failedCheck = $failedCheck }
    if ($crash) {
        $report.stage = 'app-crash'
        $report.crashDuring = $stage
        $report.crash = $crash
        $report.error = "Android meldet einen App-Absturz: $($crash.exception)."
    }
    $appNodes = @()
    if ($stage -eq 'user-interface' -and $ui) {
        $appNodes = @($ui.SelectNodes('//node') | Where-Object package -eq $package)
        $report.visibleText = @($appNodes |
            ForEach-Object { $_.GetAttribute('text').Trim() } |
            Where-Object { $_.Length } |
            ForEach-Object { $_.Substring(0, [Math]::Min(140, $_.Length)) } |
            Select-Object -Unique -First 16)
    }
    if ($report.stage -eq 'app-crash' -or $appNodes.Count) {
        try { Save-DeviceScreen } catch { Write-Verbose 'Der Screenshot zum fehlgeschlagenen Test war nicht verfügbar.' }
    }
    $report | ConvertTo-Json -Depth 4 | Set-Content -LiteralPath (Join-Path $ReportDirectory 'failure.json') -Encoding UTF8
    throw $failure
} finally {
    if ($installed) {
        try { Invoke-Adb uninstall $package | Out-Null } catch { Write-Verbose $_ }
    }
    try { Invoke-Adb shell rm -f "$prefix.xml" "$prefix.png" | Out-Null } catch { Write-Verbose $_ }
    if ($Container) {
        try {
            Invoke-Podman exec $testContainerId rm -f "$containerPath/app.apk" | Out-Null
            Invoke-Podman exec $testContainerId rmdir -- $containerPath | Out-Null
        } catch { Write-Verbose $_ }
        $workerInput.Dispose()
        if (!$worker.WaitForExit(3000)) { $worker.Kill() }
        $worker.Dispose()
    }
}
