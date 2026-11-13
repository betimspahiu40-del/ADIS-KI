. (Join-Path $PSScriptRoot 'Common.ps1')
Write-Host 'ADIS KI - Einrichtung fuer Windows 11 Pro' -ForegroundColor Cyan
$os = Get-CimInstance Win32_OperatingSystem
$computer = Get-CimInstance Win32_ComputerSystem
Write-Host ('Windows: ' + $os.Caption + ' Build ' + $os.BuildNumber)
if ([int]$os.BuildNumber -lt 22000 -or $os.Caption -notmatch 'Pro|Enterprise|Education') { throw 'Dieses Setup erwartet Windows 11 Pro, Enterprise oder Education.' }
Write-Host ('RAM: {0:N1} GB | Hypervisor aktiv: {1}' -f ($computer.TotalPhysicalMemory / 1GB), $computer.HypervisorPresent)
Get-CimInstance Win32_Processor | Select-Object Name, VirtualizationFirmwareEnabled, SecondLevelAddressTranslationExtensions | Format-List
$drive = Get-PSDrive -Name ([IO.Path]::GetPathRoot($ProjectRoot).Substring(0,1))
if ($drive.Free -lt 10GB) { throw 'Mindestens 10 GB freier Speicher fuer App, Modell und Build erforderlich. Windows-Images benoetigen deutlich mehr.' }
if (-not (Get-Command winget.exe -ErrorAction SilentlyContinue)) { Write-Host 'WinGet fehlt. JDK 17 und Ollama bitte manuell aus offiziellen Quellen installieren (docs/INSTALLATION.md).' }
$installs = @(@{ id='EclipseAdoptium.Temurin.17.JDK'; name='JDK 17'; test={ try { Find-JavaTool 'javac' | Out-Null; $true } catch { $false } } }, @{ id='Ollama.Ollama'; name='Ollama'; test={ try { Find-Ollama | Out-Null; $true } catch { $false } } })
foreach ($item in $installs) {
    if (-not (& $item.test)) {
        if ((Get-Command winget.exe -ErrorAction SilentlyContinue) -and (Ask-Yes ($item.name + ' aus dem offiziellen WinGet-Katalog installieren?'))) {
            & winget.exe install --id $item.id --exact --source winget --accept-package-agreements --accept-source-agreements
            if ($LASTEXITCODE -ne 0) { throw ($item.name + ' konnte nicht installiert werden. Setup nach manueller Installation erneut starten.') }
        }
    }
}
Protect-Data
& (Join-Path $PSScriptRoot 'Build-Backend.ps1')
$java = Find-JavaTool 'java'
$keytool = Find-JavaTool 'keytool'
$certificate = Join-Path $DataRoot 'server.cer'
$keystore = Join-Path $DataRoot 'server.p12'
if (-not (Test-Path $RuntimeConfig)) {
    $random = New-Object byte[] 32; $rng = [Security.Cryptography.RandomNumberGenerator]::Create(); $rng.GetBytes($random)
    $password = [Convert]::ToBase64String($random); $rng.GetBytes($random)
    [IO.File]::WriteAllText((Join-Path $DataRoot 'access.token'), [Convert]::ToBase64String($random))
    $rng.Dispose()
    $env:ADIS_KEYSTORE_PASSWORD = $password
    try {
        & $keytool -genkeypair -alias adis -keyalg RSA -keysize 3072 -validity 825 -dname 'CN=ADIS KI Local Backend' -ext 'SAN=dns:localhost,ip:127.0.0.1' -storetype PKCS12 -keystore $keystore -storepass:env ADIS_KEYSTORE_PASSWORD
        if ($LASTEXITCODE -ne 0) { throw 'TLS-Zertifikat konnte nicht erstellt werden.' }
        & $keytool -exportcert -alias adis -keystore $keystore -storepass:env ADIS_KEYSTORE_PASSWORD -file $certificate
        if ($LASTEXITCODE -ne 0) { throw 'TLS-Zertifikat konnte nicht exportiert werden.' }
    } finally { Remove-Item Env:ADIS_KEYSTORE_PASSWORD -ErrorAction SilentlyContinue }
    $cert = New-Object Security.Cryptography.X509Certificates.X509Certificate2($certificate)
    $config = [ordered]@{ bind='0.0.0.0'; port=8443; ollamaUrl='http://127.0.0.1:11434'; tlsKeyStore=$keystore; tlsPassword=$password; certificateThumbprint=$cert.Thumbprint; outlookClientId=''; sandboxEnabled=$false; mcpServers=@() }
    $config | ConvertTo-Json -Depth 20 | Set-Content $RuntimeConfig -Encoding UTF8
    # Windows PowerShell 5.1 writes a UTF-8 BOM; Java config reader accepts it explicitly.
}
$runtime = Read-Runtime
$cert = New-Object Security.Cryptography.X509Certificates.X509Certificate2($certificate)
$sha = [Security.Cryptography.SHA256]::Create(); $fingerprint = [BitConverter]::ToString($sha.ComputeHash($cert.RawData)).Replace('-','').ToLowerInvariant(); $sha.Dispose()
$physicalInterfaces = @(Get-NetAdapter -Physical | Where-Object { $_.Status -eq 'Up' } | Select-Object -ExpandProperty InterfaceIndex)
$ips = @(Get-NetIPAddress -AddressFamily IPv4 |
    Where-Object { $_.AddressState -eq 'Preferred' -and $_.IPAddress -ne '127.0.0.1' -and $_.IPAddress -notlike '169.254.*' } |
    Sort-Object @{ Expression = { if ($_.InterfaceIndex -in $physicalInterfaces) { 0 } else { 1 } } }, InterfaceIndex |
    Select-Object -ExpandProperty IPAddress)
$connectionFile = Join-Path $DataRoot 'VERBINDUNG-NICHT-TEILEN.txt'
@('ADIS KI - Android-Verbindung', ('Backend: https://' + ($ips | Select-Object -First 1) + ':' + $runtime.port), ('Weitere IPv4-Adressen: ' + ($ips -join ', ')), ('Token: ' + (Get-Content (Join-Path $DataRoot 'access.token') -Raw).Trim()), ('SHA-256: ' + $fingerprint), 'Diese Datei nicht weitergeben. Adresse der aktiven WLAN-Verbindung verwenden.') | Set-Content $connectionFile -Encoding UTF8
Write-Host "Verbindungsdaten: $connectionFile" -ForegroundColor Green
Write-Host 'Fuer das Handy ggf. Firewall-Port 8443 nur im privaten Netzwerk erlauben (docs/INSTALLATION.md).'
if (Ask-Yes 'Docker Desktop und echte Windows-Container jetzt vorbereiten?') {
    if (-not (Get-Command docker.exe -ErrorAction SilentlyContinue)) {
        if (Ask-Yes 'Docker Desktop installieren? Lizenzbedingungen beim Hersteller pruefen.') {
            & winget.exe install --id Docker.DockerDesktop --exact --source winget --accept-package-agreements --accept-source-agreements
            if ($LASTEXITCODE -ne 0) { Write-Warning 'Docker-Installation fehlgeschlagen. Manuelle Einrichtung siehe Dokumentation.' }
        }
    }
    Write-Host 'Windows-Funktionen und Neustarts separat bestaetigen. ENABLE-CONTAINERS.cmd ausfuehren und danach Docker auf Windows-Container umschalten.'
}
if (Ask-Yes 'Ollama starten und qwen3:4b herunterladen (mehrere GB)?') {
    $ollama = Find-Ollama
    try { Invoke-RestMethod 'http://127.0.0.1:11434/api/version' -TimeoutSec 3 | Out-Null } catch {
        $p = Start-Process $ollama -ArgumentList 'serve' -PassThru -WindowStyle Hidden
        $p.Id | Set-Content (Join-Path $DataRoot 'ollama.pid')
        Start-Sleep -Seconds 3
    }
    & $ollama pull 'qwen3:4b'
    if ($LASTEXITCODE -ne 0) { Write-Warning 'Modelldownload fehlgeschlagen. Spaeter im Model Hub wiederholen.' }
}
Write-Host 'Einrichtung beendet. Jetzt START-ADIS-KI.cmd starten.' -ForegroundColor Green
