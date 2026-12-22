[CmdletBinding()]
param(
    [ValidateSet('Status','Enable','Disable','RunNow','Check','InstallDesktop','Desktop')]
    [string]$Mode = 'Status',
    [datetime]$FirstRun = (Get-Date).Date.AddDays(7).AddHours(3),
    [string]$PythonPath
)

$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'Common.ps1')
$maintenanceScript = $PSCommandPath
$taskName = (Get-BackendTaskName).Replace('-Backend-', '-Model-Maintenance-')
$output = Join-Path $DataRoot 'model-maintenance'
$report = Join-Path $output 'last-run.json'
$source = Join-Path $ProjectRoot 'models/adis20_8b/finetune/maintenance.py'
if ($Mode -eq 'InstallDesktop') {
    $folder = [Environment]::GetFolderPath('DesktopDirectory')
    if (!$folder -or !(Test-Path -LiteralPath $folder -PathType Container)) { throw 'Windows desktop unavailable.' }
    $target = Join-Path $folder 'ADIS KI - Modell optimieren.cmd'
    $marker = 'rem ADIS KI model maintenance launcher ' + $taskName
    if (Test-Path -LiteralPath $target) {
        $file = Get-Item -LiteralPath $target -Force
        if (($file.Attributes -band [IO.FileAttributes]::ReparsePoint) -or
            ((Get-Content -LiteralPath $target -TotalCount 2 -Encoding UTF8)[1] -ne $marker)) {
            throw 'Die Desktop-Datei existiert bereits und wurde nicht ersetzt.'
        }
    }
    $lines = @(
        '@echo off'
        $marker
        'setlocal DisableDelayedExpansion'
        'chcp 65001 >nul'
        'title ADIS KI - Modell optimieren'
        ('"%SystemRoot%\System32\WindowsPowerShell\v1.0\powershell.exe" -NoLogo -NoProfile -ExecutionPolicy Bypass -File "' +
            $maintenanceScript.Replace('%', '%%') + '" -Mode Desktop')
        'set "rc=%ERRORLEVEL%"'
        'echo.'
        'if not defined ADIS_MAINTENANCE_NO_PAUSE pause'
        'exit /b %rc%'
    )
    [IO.File]::WriteAllLines($target, $lines, [Text.UTF8Encoding]::new($false))
    Write-Output $target
    return
}
if ($Mode -eq 'Desktop') {
    [Console]::OutputEncoding = [Text.UTF8Encoding]::new($false)
    Write-Host 'ADIS KI    Modell optimieren' -ForegroundColor Cyan
    Write-Host 'Die Tests und das Training laufen lokal. Bitte dieses Fenster offen lassen.'
    try {
        $lastId = if (Test-Path -LiteralPath $report) {
            (Get-Content -LiteralPath $report -Raw -Encoding UTF8 | ConvertFrom-Json).run
        }
        Write-Host 'Ich pruefe das Modell, die Bildverarbeitung und die Werkzeuge ...'
        & $maintenanceScript -Mode RunNow | ForEach-Object {
            if ($_ -match '^\{"name":') {
                $test = $_ | ConvertFrom-Json
                $label = if ($test.passed) { '[OK]' } else { '[FEHLER]' }
                Write-Host "$label $($test.name)"
            } elseif ($_ -match '^ADIS> (.+)$') { Write-Host $Matches[1] }
        }
        $result = Get-Content -LiteralPath $report -Raw -Encoding UTF8 | ConvertFrom-Json
        if (!$result.finished -or $result.run -eq $lastId -or $result.evaluation -ne 'passed') {
            throw 'Kein abgeschlossenes, erfolgreiches Testergebnis.'
        }
        Write-Host ('Modelltests bestanden    {0}/{1}' -f $result.passed,$result.cases) -ForegroundColor Green
        if ($result.optimizerSteps) {
            Write-Host ('Trainingsschritte        {0}' -f $result.optimizerSteps)
        }
        if ($result.testCases) {
            Write-Host ('Werkzeugwahl vorher      {0}/{1}' -f $result.baselineCorrect,$result.testCases)
            Write-Host ('Werkzeugwahl nachher     {0}/{1}' -f $result.candidateCorrect,$result.testCases)
        }
        switch ($result.training) {
            'adapter-approved' { Write-Host 'Werkzeuganpassung freigegeben. Sie wird beim naechsten Modellstart geladen.' -ForegroundColor Green }
            'previous-adapter-retained' { Write-Host 'Die vorhandene Werkzeuganpassung bleibt der beste gepruefte Stand.' }
            'candidate-ready' { Write-Host 'Trainingskandidat zur separaten Abnahme gespeichert.' }
            'candidate-already-evaluated' { Write-Host 'Diese Version und dieselben Trainingsdaten wurden bereits ausgewertet.' }
            'dataset-already-used' { Write-Host 'Diese Trainingsdaten wurden bereits verwendet.' }
            'candidate-quality-gate-failed' { Write-Host 'Der Kandidat bestand den Vergleich nicht. Bisheriges Modell bleibt aktiv.' -ForegroundColor Yellow }
            'insufficient-vram' { Write-Host 'Kein Training. Der grosse Trainingslauf passt nicht in den Grafikspeicher.' -ForegroundColor Yellow }
            'gpu-busy' { Write-Host 'Grafikkarte belegt. Bitte spaeter nochmals versuchen.' -ForegroundColor Yellow }
            'insufficient-disk' { Write-Host 'Zu wenig Speicherplatz. Kein Training gestartet.' -ForegroundColor Yellow }
            default { Write-Host "Trainingsstatus    $($result.training)" -ForegroundColor Yellow }
        }
        Write-Host 'Das Originalmodell bleibt erhalten.'
        Write-Host "Bericht    $report"
    } catch {
        Write-Host "Angehalten    $($_.Exception.Message)" -ForegroundColor Yellow
        Write-Host "Berichte    $output"
        exit 1
    }
    return
}
$task = Get-ScheduledTask -TaskName $taskName -TaskPath '\' -ErrorAction SilentlyContinue
if ($task -and (@($task.Actions).Count -ne 1 -or
    !$task.Actions[0].Arguments.Contains('-File "' + $maintenanceScript + '" -Mode RunNow'))) {
    throw 'This task name is already in use by a different Windows task.'
}

if ($Mode -eq 'Status') {
    $nextRun = $null
    if ($task) {
        $nextTime = (Get-ScheduledTaskInfo -InputObject $task).NextRunTime
        if ($nextTime) { $nextRun = $nextTime.ToString('o') }
    }
    $last = if (Test-Path -LiteralPath $report) { Get-Content -LiteralPath $report -Raw -Encoding UTF8 | ConvertFrom-Json }
    $prerequisites = Join-Path $output 'prerequisites.json'
    $check = if (Test-Path -LiteralPath $prerequisites) {
        Get-Content -LiteralPath $prerequisites -Raw -Encoding UTF8 | ConvertFrom-Json
    }
    if ($last -and $last.evaluation -eq 'prerequisites-only') {
        if (!$check) { $check = $last }
        $last = $null
    }
    [ordered]@{
        task = $taskName
        enabled = [bool]($task -and $task.State -ne 'Disabled')
        nextRun = $nextRun
        intervalDays = 7
        lastRun = $last
        prerequisites = $check
    } | ConvertTo-Json -Depth 5
    return
}

if ($Mode -eq 'Disable') {
    if ($task) { Disable-ScheduledTask -InputObject $task | Out-Null }
    return
}

$trainer = Join-Path $output 'trainer/Scripts/python.exe'
if (Test-Path -LiteralPath $trainer -PathType Leaf) {
    # Older weekly tasks contain the absolute path of the system interpreter.
    # Their PATH may have no Python or a different Windows Store alias.
    $cfg = Join-Path $output 'trainer/pyvenv.cfg'
    $parentPython = $null
    if (Test-Path -LiteralPath $cfg -PathType Leaf) {
        foreach ($line in Get-Content -LiteralPath $cfg -Encoding UTF8) {
            if ($line -match '^executable\s*=\s*(.+)$') { $parentPython = $Matches[1].Trim() }
        }
    }
    if (!$PythonPath -or ($parentPython -and $PythonPath -eq $parentPython)) {
        $PythonPath = $trainer
    }
}
if (!$PythonPath) {
    $python = Get-Command python.exe -CommandType Application -ErrorAction Stop
    $PythonPath = @($python)[0].Source
}
$PythonPath = (Resolve-Path -LiteralPath $PythonPath).Path
if (!(Test-Path -LiteralPath $PythonPath -PathType Leaf) -or
    [IO.Path]::GetFileName($PythonPath) -ne 'python.exe') {
    throw 'Choose the python.exe from your local ADIS Python environment.'
}
if (!(Test-Path -LiteralPath $source -PathType Leaf)) { throw 'ADIS maintenance script is missing.' }

if ($Mode -eq 'Enable') {
    if ($FirstRun -le (Get-Date)) { throw 'Choose a future time for the first weekly run.' }
    $shell = Join-Path $env:SystemRoot 'System32/WindowsPowerShell/v1.0/powershell.exe'
    $arguments = '-NoLogo -NoProfile -NonInteractive -WindowStyle Hidden -ExecutionPolicy Bypass -File "' +
        $maintenanceScript + '" -Mode RunNow -PythonPath "' + $PythonPath + '"'
    $action = New-ScheduledTaskAction -Execute $shell -Argument $arguments -WorkingDirectory $ProjectRoot
    $trigger = New-ScheduledTaskTrigger -Weekly -WeeksInterval 1 -DaysOfWeek $FirstRun.DayOfWeek -At $FirstRun
    $identity = [Security.Principal.WindowsIdentity]::GetCurrent().Name
    $principal = New-ScheduledTaskPrincipal -UserId $identity -LogonType Interactive -RunLevel Limited
    $settings = New-ScheduledTaskSettingsSet -ExecutionTimeLimit ([TimeSpan]::FromHours(4)) `
        -MultipleInstances IgnoreNew -StartWhenAvailable
    Register-ScheduledTask -TaskName $taskName -TaskPath '\' -Action $action -Trigger $trigger -Settings $settings `
        -Principal $principal -Description 'Verify the local ADIS model weekly. Train an offline candidate on supported hardware.' -Force | Out-Null
    & $maintenanceScript -Mode Status
    return
}

$mutex = [Threading.Mutex]::new($false, ('Local\' + $taskName))
$locked = $false
try {
    try { $locked = $mutex.WaitOne(0) } catch [Threading.AbandonedMutexException] { $locked = $true }
    if (!$locked) { throw 'Eine ADIS-Modellpruefung laeuft bereits.' }
    if ($Mode -eq 'RunNow') {
        $health = $null
        if (Test-Path -LiteralPath $RuntimeConfig) {
            try { $health = Test-Backend (Read-Runtime) } catch [System.Net.WebException] {
                if ($_.Exception.Status -ne [System.Net.WebExceptionStatus]::ConnectFailure) { throw }
            }
        }
        if ($health -and $health.activeStreams -gt 0) { throw 'ADIS bearbeitet einen Auftrag. Nach dessen Abschluss erneut starten.' }
        if ((Get-CimInstance Win32_OperatingSystem).FreePhysicalMemory -lt 6 * 1024 * 1024) {
            throw 'Fuer die Modellpruefung werden 6 GiB freier Arbeitsspeicher benoetigt.'
        }
    }
    $env:PYTHONUTF8 = '1'
    $options = @($source, '--output', $output)
    if ($Mode -eq 'Check') { $options += '--check-prerequisites' }
    $env:OPENBLAS_NUM_THREADS = '2'
    & $PythonPath -u @options
    if ($LASTEXITCODE -ne 0) { throw 'Modellpruefung nicht bestanden. Details stehen im aktuellen Bericht.' }
} finally {
    if ($locked) { $mutex.ReleaseMutex() }
    $mutex.Dispose()
}
