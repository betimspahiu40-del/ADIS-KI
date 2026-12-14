$ErrorActionPreference = 'Stop'
$directory = 'C:\Control'
Set-Location $env:USERPROFILE
$memoryMonitor = 'C:\Bootstrap\SandboxMemoryMonitor.ps1'
$monitorRunning = Get-CimInstance Win32_Process -Filter "Name='powershell.exe'" |
    Where-Object { $_.CommandLine -match ('(?i)\s-File\s+"?' + [regex]::Escape($memoryMonitor) + '"?(?:\s|$)') }
if (!$monitorRunning) {
    Start-Process powershell.exe -ArgumentList @('-NoProfile','-NonInteractive','-File',$memoryMonitor) -WindowStyle Hidden
}
[IO.File]::WriteAllText((Join-Path $directory 'ready'), $env:COMPUTERNAME)
while ($true) {
    foreach ($request in Get-ChildItem -LiteralPath $directory -Filter '*.request' -File) {
        $id = $request.BaseName
        if ($id -notmatch '^[a-f0-9]{32}$') { continue }
        $output = Join-Path $directory ($id + '.result')
        $working = Join-Path $directory ($id + '.started')
        if (Test-Path -LiteralPath $working) { continue }
        Move-Item -LiteralPath $request.FullName -Destination $working
        try {
            $job = Get-Content -LiteralPath $working -Raw -Encoding UTF8 | ConvertFrom-Json
            $code = 0
            $result = switch ($job.kind) {
                'powershell' {
                    $body = '$ProgressPreference = "SilentlyContinue"; [Console]::OutputEncoding = New-Object Text.UTF8Encoding($false)' + [Environment]::NewLine + [string]$job.command
                    $encoded = [Convert]::ToBase64String([Text.Encoding]::Unicode.GetBytes($body))
                    $stdout = Join-Path $directory ($id + '.out')
                    $stderr = Join-Path $directory ($id + '.err')
                    $child = Start-Process powershell.exe -ArgumentList @('-NoProfile','-NonInteractive','-EncodedCommand',$encoded) -WindowStyle Hidden -PassThru -RedirectStandardOutput $stdout -RedirectStandardError $stderr
                    try {
                        [void]$child.Handle
                        if (!$child.WaitForExit(285000)) {
                            if (!$child.HasExited) { $child.Kill() }
                            throw 'Der Sandbox-Auftrag hat nach knapp fünf Minuten kein Ergebnis geliefert.'
                        }
                        if ($null -eq $child.ExitCode) { throw 'Windows meldete keinen Exitcode zum Sandbox-Auftrag.' }
                        $code = $child.ExitCode
                    } finally {
                        $child.Dispose()
                    }
                    foreach ($log in @($stdout, $stderr)) { Get-Content -LiteralPath $log -Raw -Encoding UTF8 }
                }
                'cmd' {
                    & cmd.exe /D /C ([string]$job.command) 2>&1
                    $code = $LASTEXITCODE
                }
                'install' {
                    $staged = Join-Path $directory ($id + '.exe')
                    $installer = Join-Path $env:TEMP ($id + '.exe')
                    Copy-Item -LiteralPath $staged -Destination $installer
                    $process = Start-Process -FilePath $installer -Wait -PassThru
                    $code = $process.ExitCode
                    "Installer in Windows Sandbox beendet. Exitcode $code."
                }
                'studio' {
                    $studio = 'C:\AndroidStudio\bin\studio64.exe'
                    if (!(Test-Path -LiteralPath $studio)) { throw 'Android Studio ist über die Sandbox nicht erreichbar.' }
                    $env:ANDROID_HOME = 'C:\AndroidSdk'
                    $env:ANDROID_SDK_ROOT = $env:ANDROID_HOME
                    $process = Start-Process -FilePath $studio -PassThru
                    "Android-Studio-Start in Windows Sandbox angefordert (PID $($process.Id))."
                }
                default { throw 'Unbekannter Auftrag' }
            }
            $text = ($result | Out-String)
        } catch { $text = $_.Exception.Message; $code = 1 }
        if ($text.Length -gt 30000) { $text = $text.Substring($text.Length - 30000) }
        $data = @{ output = $text; exitCode = $code } | ConvertTo-Json -Compress
        [IO.File]::WriteAllText(($output + '.tmp'), $data)
        Move-Item -LiteralPath ($output + '.tmp') -Destination $output
    }
    Start-Sleep -Milliseconds 350
}
