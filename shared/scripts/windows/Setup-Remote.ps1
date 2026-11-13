$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'Common.ps1')
$identity = [Security.Principal.WindowsIdentity]::GetCurrent()
if (-not ([Security.Principal.WindowsPrincipal]$identity).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
    throw 'FERNZUGRIFF-EINRICHTEN.cmd mit Rechtsklick als Administrator starten.'
}
$tailscale = Join-Path $env:ProgramFiles 'Tailscale\tailscale.exe'
if (-not (Test-Path -LiteralPath $tailscale)) {
    Write-Host 'Tailscale fuer Windows zuerst vom Hersteller installieren: https://tailscale.com/download/windows'
    throw 'Tailscale fehlt. Es wurde noch kein Fernzugang aktiviert.'
}
Protect-Data
$runtime = Read-Runtime
& $tailscale up --hostname=adis-ki --accept-routes=false --accept-dns=true --timeout=60s
if ($LASTEXITCODE -ne 0) { throw 'Tailscale-Anmeldung nicht abgeschlossen. Mit demselben Konto wie auf dem Handy anmelden und erneut starten.' }
$status = (& $tailscale status --json | ConvertFrom-Json)
if ($LASTEXITCODE -ne 0 -or $status.BackendState -ne 'Running') { throw 'Tailscale ist noch nicht verbunden.' }
& $tailscale set --unattended=true
if ($LASTEXITCODE -ne 0) { throw 'Unbeaufsichtigter Betrieb konnte nicht aktiviert werden.' }
$addresses = @($status.TailscaleIPs) + @($status.Self.TailscaleIPs)
$vpnIp = $addresses | Where-Object { $_ -match '^100\.' } | Select-Object -First 1
if (-not $vpnIp) { throw 'Keine private Tailscale-IPv4-Adresse vorhanden.' }
$vpnAddress = Get-NetIPAddress -AddressFamily IPv4 -IPAddress $vpnIp -ErrorAction Stop | Select-Object -First 1
$ruleName = 'AdisKiTailscaleHttps' + $runtime.port
Get-NetFirewallRule -Name $ruleName -ErrorAction SilentlyContinue | Remove-NetFirewallRule
New-NetFirewallRule -Name $ruleName -DisplayName 'ADIS KI - privates Tailscale HTTPS' -Direction Inbound -Action Allow -Protocol TCP -LocalPort $runtime.port -LocalAddress $vpnIp -RemoteAddress '100.64.0.0/10' -InterfaceAlias $vpnAddress.InterfaceAlias -Program (Find-JavaTool 'java') -Profile Any | Out-Null
# Backend and Ollama run in this user's existing profile after Windows sign-in.
$startScript = Join-Path $PSScriptRoot 'Start.ps1'
& (Join-Path $PSScriptRoot 'Install-Startup.ps1')
& powershell.exe -NoProfile -ExecutionPolicy Bypass -File $startScript
if ($LASTEXITCODE -ne 0) { throw 'Backend konnte nicht gestartet werden.' }
$health = Test-Backend $runtime
$urls = @('https://' + $vpnIp + ':' + $runtime.port)
$dnsName = [string]$status.Self.DNSName
if ($dnsName) { $urls += 'https://' + $dnsName.TrimEnd('.') + ':' + $runtime.port }
$state = [ordered]@{ provider='tailscale'; configured=$true; urls=$urls; updated=[DateTime]::UtcNow.ToString('o'); backendReady=($health.storage -eq 'ready') }
[IO.File]::WriteAllText((Join-Path $DataRoot 'remote-access.json'), ($state | ConvertTo-Json -Depth 5), (New-Object Text.UTF8Encoding($false)))
Write-Host ('Private Backend-Adresse: ' + $urls[0])
Write-Host 'Auf dem Handy Tailscale installieren, dasselbe Konto nutzen und den VPN-Schalter aktivieren.'
Write-Host 'Die persoenliche APK wird mit den tatsaechlichen VPN-Adressen gebaut.'
& (Join-Path $PSScriptRoot 'Build-PersonalAndroid.ps1') -Remote
Write-Host 'Die Verbindung ueber mobile Daten jetzt auf dem Handy pruefen. Laptop eingeschaltet und online lassen.'
