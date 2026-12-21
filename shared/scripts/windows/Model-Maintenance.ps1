[CmdletBinding()]
param(
    [ValidateSet('Status','Enable','Disable','RunNow','Check')]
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
    if (!$locked) { throw 'An ADIS model check already runs.' }
    if ($Mode -eq 'RunNow') {
        $health = $null
        if (Test-Path -LiteralPath $RuntimeConfig) {
            try { $health = Test-Backend (Read-Runtime) } catch [System.Net.WebException] {
                if ($_.Exception.Status -ne [System.Net.WebExceptionStatus]::ConnectFailure) { throw }
            }
        }
        if ($health -and $health.activeStreams -gt 0) { throw 'ADIS is busy with an active job.' }
        if ((Get-CimInstance Win32_OperatingSystem).FreePhysicalMemory -lt 6 * 1024 * 1024) {
            throw 'The model check needs at least 6 GiB free system memory.'
        }
    }
    $env:PYTHONUTF8 = '1'
    $options = @($source, '--output', $output)
    if ($Mode -eq 'Check') { $options += '--check-prerequisites' }
    & $PythonPath @options
    if ($LASTEXITCODE -ne 0) { throw 'ADIS maintenance failed. See the latest report in .data/model-maintenance.' }
} finally {
    if ($locked) { $mutex.ReleaseMutex() }
    $mutex.Dispose()
}
