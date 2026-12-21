param(
    [string[]]$BackendUrls = @(),
    [switch]$Remote,
    [switch]$Qa,
    [ValidateSet('Handyupdate','Standard')]
    [string]$Variant = 'Handyupdate'
)
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'Common.ps1')
Protect-Data
$runtime = Read-Runtime
$health = Test-Backend $runtime
if ([version]$health.version -lt [version]'0.1.2') { throw 'Zuerst Backend ab Version 0.1.2 starten.' }
if ($BackendUrls.Count -eq 0) {
    $network = Get-NetIPConfiguration | Where-Object { $_.IPv4DefaultGateway -and $_.IPv4Address } | Select-Object -First 1
    if (-not $network) { throw 'Keine LAN-Adresse gefunden. -BackendUrls https://<Laptop-IP>:8443 angeben.' }
    $BackendUrls = @('https://' + $network.IPv4Address.IPAddress + ':' + $runtime.port)
}
$remoteConfigured = $false
if ($Remote) {
    $remoteFile = Join-Path $DataRoot 'remote-access.json'
    $remoteUrls = @('https://adis-ki:' + $runtime.port)
    if (Test-Path -LiteralPath $remoteFile) {
        $remoteState = Get-Content -LiteralPath $remoteFile -Raw | ConvertFrom-Json
        $remoteConfigured = [bool]$remoteState.configured
        if ($remoteConfigured -and $remoteState.urls) { $remoteUrls = @($remoteState.urls) }
    }
    $BackendUrls = @(@($remoteUrls) + @($BackendUrls) | Select-Object -Unique)
}
foreach ($url in $BackendUrls) {
    $address = [Uri]$url
    if ($address.Scheme -ne 'https' -or $address.UserInfo -or $address.Query -or $address.Fragment -or $address.AbsolutePath -ne '/') { throw 'Nur HTTPS-Backend-Adressen ohne Pfad verwenden.' }
}
$oldCallback = [System.Net.ServicePointManager]::ServerCertificateValidationCallback
try {
    [System.Net.ServicePointManager]::ServerCertificateValidationCallback = New-CertificateValidator ($runtime.certificateThumbprint -replace ' ', '')
    $request = [System.Net.HttpWebRequest]::Create('https://localhost:' + $runtime.port + '/api/v1/pairing/issue')
    $request.Method = 'POST'
    $request.Timeout = 10000
    $request.ContentType = 'application/json'
    $request.Headers.Add('Authorization', 'Bearer ' + (Get-Content (Join-Path $DataRoot 'access.token') -Raw).Trim())
    $payload = [Text.Encoding]::UTF8.GetBytes('{}')
    $request.ContentLength = $payload.Length
    $stream = $request.GetRequestStream()
    try { $stream.Write($payload, 0, $payload.Length) } finally { $stream.Dispose() }
    $response = $request.GetResponse()
    try {
        $reader = New-Object IO.StreamReader($response.GetResponseStream())
        try { $grant = $reader.ReadToEnd() | ConvertFrom-Json } finally { $reader.Dispose() }
    } finally { $response.Dispose() }
} finally { [System.Net.ServicePointManager]::ServerCertificateValidationCallback = $oldCallback }
$sha = [Security.Cryptography.SHA256]::Create()
try { $pin = ([BitConverter]::ToString($sha.ComputeHash([IO.File]::ReadAllBytes((Join-Path $DataRoot 'server.cer'))))).Replace('-', '').ToLowerInvariant() } finally { $sha.Dispose() }
$privateAssets = Join-Path $DataRoot ('personal-apk-' + $grant.id)
New-Item -ItemType Directory -Path $privateAssets | Out-Null
$setup = [ordered]@{ urls=@($BackendUrls); code=$grant.code; fingerprint=$pin; expires=$grant.expires; remoteAccess=$(if($Remote){'tailscale'}else{''}); remoteConfigured=$remoteConfigured }
[IO.File]::WriteAllText((Join-Path $privateAssets 'connection.json'), ($setup | ConvertTo-Json -Compress), (New-Object Text.UTF8Encoding($false)))
$previousAndroidHome = $env:ANDROID_HOME
if (-not $env:ANDROID_HOME) { $env:ANDROID_HOME = Join-Path $env:LOCALAPPDATA 'Android\Sdk' }
Push-Location (Join-Path $ProjectRoot 'android-app')
try {
    $qaProperty=if($Qa){'-PadisContextQa=true'}else{'-PadisContextQa=false'}
    $packageProperty = '-PadisPersonalPackage=' + $Variant.ToLowerInvariant()
    & '.\gradlew.bat' ':app:assembleDebug' ':app:lintDebug' $qaProperty $packageProperty ("-PadisPairingAssets=" + $privateAssets) '--no-daemon'
    if ($LASTEXITCODE -ne 0) { throw 'Android-Build fehlgeschlagen.' }
    $versionText=Get-Content -LiteralPath 'app\build.gradle.kts' -Raw
    $appVersion=[regex]::Match($versionText,'versionName\s*=\s*"([^"]+)"').Groups[1].Value
    if(-not $appVersion){throw 'App-Version fehlt.'}
    $suffix=if($Qa){'-qa.apk'}elseif($Variant -eq 'Standard'){'-personal-standard.apk'}else{'-personal.apk'}
    $destination = Join-Path $ProjectRoot ('releases\ADIS-KI-' + $appVersion + $suffix)
    if($Qa){@{grantId=$grant.id;apk=$destination}|ConvertTo-Json|Set-Content -LiteralPath (Join-Path $DataRoot 'context-qa-build.json') -Encoding UTF8}
    Copy-Item -LiteralPath 'app\build\outputs\apk\debug\app-debug.apk' -Destination $destination -Force
    Write-Host ('Persoenliche APK: ' + $destination)
    if(-not $Qa){
        $packageId = if($Variant -eq 'Standard'){'de.adis.ai'}else{'de.adis.ai.debug.fix'}
        Write-Host ('Android-Paket: ' + $packageId)
    }
    Write-Host ('Erste Kopplung bis ' + $grant.expires + '; nur fuer eine Installation. Bestehende Verbindungsdaten bleiben erhalten.')
    Write-Host 'Diese APK privat halten. Der Backend-Haupttoken ist nicht enthalten.'
} finally { Pop-Location; $env:ANDROID_HOME = $previousAndroidHome }
