. (Join-Path $PSScriptRoot 'Common.ps1')
$runKey='HKCU:\Software\Microsoft\Windows\CurrentVersion\Run'
$prompt=Join-Path $ProjectRoot 'ADIS-KI-AUTOSTART.vbs'
$taskName=(Get-BackendTaskName).Replace('Backend-','StartStack-')
$runner=Join-Path $PSScriptRoot 'Start-Stack.ps1'
if(-not(Test-Path -LiteralPath $prompt)-or -not(Test-Path -LiteralPath $runner)){throw 'Startdateien fehlen.'}
$existing=Get-ScheduledTask -TaskName $taskName -ErrorAction SilentlyContinue
if($existing -and -not(@($existing.Actions | Where-Object {$_.Arguments -like ('*"'+$runner+'"*')}).Count)){throw 'Aufgabenname gehoert zu einem anderen Starter.'}
New-Item -Path $runKey -Force | Out-Null
$old=(Get-ItemProperty -LiteralPath $runKey -Name 'ADIS KI Backend' -ErrorAction SilentlyContinue).'ADIS KI Backend'
if($old -and $old -notlike ('*'+(Join-Path $PSScriptRoot 'Start.ps1')+'*')){throw 'Bestehender Backend-Autostart gehoert zu einem anderen Projekt.'}
$current=(Get-ItemProperty -LiteralPath $runKey -Name 'ADIS KI Startabfrage' -ErrorAction SilentlyContinue).'ADIS KI Startabfrage'
if($current -and $current -notlike ('*'+$prompt+'*')){throw 'Bestehende Startabfrage gehoert zu einem anderen Projekt.'}
New-Item -ItemType Directory -Path $DataRoot -Force | Out-Null
$backup=Join-Path $DataRoot 'autostart-before-question.json'
if(-not(Test-Path -LiteralPath $backup)){
    [ordered]@{backendRun=$old;promptRun=$current;backendTaskXml=(Export-ScheduledTask -TaskName (Get-BackendTaskName) -ErrorAction SilentlyContinue)} | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath $backup -Encoding UTF8
}
$shell=Join-Path $env:SystemRoot 'System32\WindowsPowerShell\v1.0\powershell.exe'
$action=New-ScheduledTaskAction -Execute $shell -Argument ('-NoLogo -NoProfile -NonInteractive -WindowStyle Hidden -ExecutionPolicy Bypass -File "'+$runner+'"') -WorkingDirectory $ProjectRoot
$principal=New-ScheduledTaskPrincipal -UserId ([Security.Principal.WindowsIdentity]::GetCurrent().Name) -LogonType Interactive -RunLevel Limited
$settings=New-ScheduledTaskSettingsSet -ExecutionTimeLimit (New-TimeSpan -Minutes 20) -MultipleInstances IgnoreNew -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries
Register-ScheduledTask -TaskName $taskName -Action $action -Principal $principal -Settings $settings -Description 'Starts ADIS KI only after Yes in the sign-in question; includes isolated execution checks.' -Force | Out-Null
[IO.File]::WriteAllText((Join-Path $DataRoot 'start-stack-task.txt'),$taskName,[Text.Encoding]::ASCII)
& (Join-Path $PSScriptRoot 'Install-BackendTask.ps1')
if($old){Remove-ItemProperty -LiteralPath $runKey -Name 'ADIS KI Backend'}
$command='"'+(Join-Path $env:SystemRoot 'System32\wscript.exe')+'" "'+$prompt+'"'
New-ItemProperty -Path $runKey -Name 'ADIS KI Startabfrage' -Value $command -PropertyType String -Force | Out-Null
$helperName=(Get-BackendTaskName).Replace('Backend-','StartupRegistration-')
$helperScript=Join-Path $PSScriptRoot 'Register-StartupEntry.ps1'
$helperAction=New-ScheduledTaskAction -Execute $shell -Argument ('-NoLogo -NoProfile -NonInteractive -WindowStyle Hidden -ExecutionPolicy Bypass -File "'+$helperScript+'"') -WorkingDirectory $ProjectRoot
$helperSettings=New-ScheduledTaskSettingsSet -ExecutionTimeLimit (New-TimeSpan -Minutes 2) -MultipleInstances IgnoreNew -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries
$existingHelper=Get-ScheduledTask -TaskName $helperName -ErrorAction SilentlyContinue
if($existingHelper -and -not(@($existingHelper.Actions | Where-Object {$_.Arguments -like ('*"'+$helperScript+'"*')}).Count)){throw 'Registrierungsaufgabe gehoert zu einem anderen Projekt.'}
Register-ScheduledTask -TaskName $helperName -Action $helperAction -Principal $principal -Settings $helperSettings -Description 'One-shot ADIS KI registration in the real Windows user registry.' -Force | Out-Null
$registrationStarted=(Get-Date).ToUniversalTime()
Start-ScheduledTask -TaskName $helperName
$registered=$false
for($i=0;$i -lt 30;$i++){
    Start-Sleep -Seconds 1
    $proof=Join-Path $DataRoot 'startup-registry-registered.json'
    if(Test-Path -LiteralPath $proof){$record=Get-Content -LiteralPath $proof -Raw | ConvertFrom-Json;if(([DateTime]$record.at).ToUniversalTime() -ge $registrationStarted){$registered=$true;break}}
}
if(-not $registered){throw 'Windows-Registrierung wurde nicht bestaetigt. Registrierungsaufgabe pruefen.'}
for($i=0;$i -lt 10 -and (Get-ScheduledTask -TaskName $helperName).State -eq 'Running';$i++){Start-Sleep -Milliseconds 200}
if((Get-ScheduledTaskInfo -TaskName $helperName).LastTaskResult -ne 0){throw 'Windows-Registrierungsaufgabe meldet einen Fehler.'}
Unregister-ScheduledTask -TaskName $helperName -Confirm:$false
[ordered]@{installed=(Get-Date).ToUniversalTime().ToString('o');question=$prompt;startTask=$taskName;backendTask=(Get-BackendTaskName);startAfter='Windows user sign-in';backendLoginTrigger=$false} | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $DataRoot 'startup-question.json') -Encoding UTF8
Write-Host 'ADIS KI: Ja/Nein-Abfrage nach Windows-Anmeldung eingerichtet.'
