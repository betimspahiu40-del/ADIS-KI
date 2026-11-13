# Run by the Windows task service so packaged-terminal registry redirection cannot hide the entry.
. (Join-Path $PSScriptRoot 'Common.ps1')
$runKey='HKCU:\Software\Microsoft\Windows\CurrentVersion\Run'
$prompt=Join-Path $ProjectRoot 'ADIS-KI-AUTOSTART.vbs'
New-Item -Path $runKey -Force | Out-Null
$old=(Get-ItemProperty -LiteralPath $runKey -Name 'ADIS KI Backend' -ErrorAction SilentlyContinue).'ADIS KI Backend'
$current=(Get-ItemProperty -LiteralPath $runKey -Name 'ADIS KI Startabfrage' -ErrorAction SilentlyContinue).'ADIS KI Startabfrage'
if($old -and $old -notlike ('*'+(Join-Path $PSScriptRoot 'Start.ps1')+'*')){throw 'Backend-Autostart gehoert zu einem anderen Projekt.'}
if($current -and $current -notlike ('*'+$prompt+'*')){throw 'Startabfrage gehoert zu einem anderen Projekt.'}
$backup=Join-Path $DataRoot 'autostart-real-registry-before.json'
if(-not(Test-Path -LiteralPath $backup)){[ordered]@{backendRun=$old;promptRun=$current} | ConvertTo-Json | Set-Content -LiteralPath $backup -Encoding UTF8}
$command='"'+(Join-Path $env:SystemRoot 'System32\wscript.exe')+'" "'+$prompt+'"'
New-ItemProperty -Path $runKey -Name 'ADIS KI Startabfrage' -Value $command -PropertyType String -Force | Out-Null
if($old){Remove-ItemProperty -LiteralPath $runKey -Name 'ADIS KI Backend'}
$verified=(Get-ItemProperty -LiteralPath $runKey -Name 'ADIS KI Startabfrage').'ADIS KI Startabfrage'
if($verified -ne $command){throw 'Windows-Autostart konnte nicht gelesen werden.'}
[ordered]@{at=(Get-Date).ToUniversalTime().ToString('o');entry=$verified;oldDirectBackendEntryRemoved=[bool]$old} | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $DataRoot 'startup-registry-registered.json') -Encoding UTF8
