. (Join-Path $PSScriptRoot 'Common.ps1')
$taskName=Get-BackendTaskName
$runner=Join-Path $PSScriptRoot 'Run-Backend.ps1'
$existing=Get-ScheduledTask -TaskName $taskName -ErrorAction SilentlyContinue
if($existing -and -not (@($existing.Actions | Where-Object {$_.Arguments -like ('*"'+$runner+'"*')}).Count)){throw 'Task name belongs to a different launcher; refusing to overwrite it.'}
$shell=Join-Path $env:SystemRoot 'System32\WindowsPowerShell\v1.0\powershell.exe'
$action=New-ScheduledTaskAction -Execute $shell -Argument ('-NoLogo -NoProfile -NonInteractive -WindowStyle Hidden -ExecutionPolicy Bypass -File "'+$runner+'"') -WorkingDirectory $ProjectRoot
$identity=[Security.Principal.WindowsIdentity]::GetCurrent().Name
$principal=New-ScheduledTaskPrincipal -UserId $identity -LogonType Interactive -RunLevel Limited
$settings=New-ScheduledTaskSettingsSet -ExecutionTimeLimit ([TimeSpan]::Zero) -MultipleInstances IgnoreNew -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries -StartWhenAvailable
Register-ScheduledTask -TaskName $taskName -Action $action -Principal $principal -Settings $settings -Description 'ADIS KI backend on demand after the sign-in question. Independent hidden supervisor, up to three Java recovery attempts with five-second delays. No stored password.' -Force | Out-Null
Write-Host ('Unabhaengiger Backend-Start eingerichtet: '+$taskName)
