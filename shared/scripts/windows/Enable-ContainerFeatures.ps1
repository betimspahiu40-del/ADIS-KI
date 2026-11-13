$ErrorActionPreference = 'Stop'
$identity = [Security.Principal.WindowsPrincipal] [Security.Principal.WindowsIdentity]::GetCurrent()
if (-not $identity.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) { throw 'Dieses Skript in einer PowerShell als Administrator ausfuehren.' }
Write-Host 'Aktiviert Hyper-V und die Windows-Containerfunktion. Ein Neustart kann erforderlich sein.'
if ((Read-Host 'Fortfahren? [j/N]') -notmatch '^(j|ja|y|yes)$') { exit 0 }
Enable-WindowsOptionalFeature -Online -FeatureName Microsoft-Hyper-V -All -NoRestart | Out-Host
Enable-WindowsOptionalFeature -Online -FeatureName Containers -All -NoRestart | Out-Host
Write-Host 'Danach Windows neu starten. Docker Desktop oeffnen und auf Windows-Container umschalten. Kein automatischer Neustart.'
