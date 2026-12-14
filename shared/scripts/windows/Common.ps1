$ErrorActionPreference = 'Stop'
$ProjectRoot = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$DataRoot = Join-Path $ProjectRoot '.data'
$RuntimeConfig = Join-Path $DataRoot 'runtime.json'
function Get-BackendTaskName {
    $hash=[Security.Cryptography.SHA256]::Create()
    try{$digest=[BitConverter]::ToString($hash.ComputeHash([Text.Encoding]::UTF8.GetBytes($ProjectRoot.ToLowerInvariant()))).Replace('-','').Substring(0,12)}finally{$hash.Dispose()}
    return ('ADIS-KI-Backend-'+$digest)
}
function Find-JavaTool([string]$Tool) {
    $homes = @()
    if ($env:JAVA_HOME) { $homes += $env:JAVA_HOME }
    $roots = @((Join-Path $env:ProgramFiles 'Eclipse Adoptium'), (Join-Path $env:ProgramFiles 'Microsoft'), (Join-Path $env:ProgramFiles 'Java'))
    foreach ($root in $roots) {
        if (Test-Path $root) {
            $homes += @(Get-ChildItem -LiteralPath $root -Directory | Sort-Object Name -Descending | ForEach-Object {$_.FullName})
        }
    }
    $cmd = Get-Command "$Tool.exe" -ErrorAction SilentlyContinue
    if ($cmd) { $homes += Split-Path (Split-Path $cmd.Source -Parent) -Parent }
    foreach ($candidateHome in ($homes | Select-Object -Unique)) {
        $executable = Join-Path $candidateHome "bin\$Tool.exe"
        $release = Join-Path $candidateHome 'release'
        if (-not (Test-Path -LiteralPath $executable) -or -not (Test-Path -LiteralPath $release)) { continue }
        $version = [regex]::Match((Get-Content -LiteralPath $release -Raw), 'JAVA_VERSION\s*=\s*"(\d+)(?:\.(\d+))?')
        if (-not $version.Success) { continue }
        $major = [int]$version.Groups[1].Value
        if ($major -eq 1) { $major = [int]$version.Groups[2].Value }
        if ($major -ge 17) { return $executable }
    }
    throw "JDK 17 oder neuer fehlt: $Tool.exe wurde nicht kompatibel gefunden. SETUP-ADIS-KI.cmd ausfuehren."
}
function Ask-Yes([string]$Question) { return ((Read-Host "$Question [j/N]") -match '^(j|ja|y|yes)$') }
function Protect-Data {
    New-Item $DataRoot -ItemType Directory -Force | Out-Null
    $identity = [Security.Principal.WindowsIdentity]::GetCurrent().Name
    & icacls.exe $DataRoot /inheritance:r /grant:r "${identity}:(OI)(CI)F" 'SYSTEM:(OI)(CI)F' | Out-Null
    if ($LASTEXITCODE -ne 0) { throw 'Dateiberechtigungen konnten nicht eingeschraenkt werden.' }
}
function Read-Runtime {
    if (-not (Test-Path $RuntimeConfig)) { throw 'Setup fehlt. SETUP-ADIS-KI.cmd starten.' }
    return (Get-Content $RuntimeConfig -Raw | ConvertFrom-Json)
}
function Test-Backend($Config) {
    # Certificate pin on the Android client; local Windows health check trusts only this setup certificate.
    $expected = ($Config.certificateThumbprint -replace ' ', '')
    $oldCallback = [System.Net.ServicePointManager]::ServerCertificateValidationCallback
    try {
        [System.Net.ServicePointManager]::ServerCertificateValidationCallback = New-CertificateValidator $expected
        $request = [System.Net.HttpWebRequest]::Create('https://localhost:' + $Config.port + '/api/v1/health')
        $request.Proxy = $null # Loopback stays local; the setup certificate pin still applies.
        $request.Timeout = 8000
        $request.Headers.Add('Authorization', 'Bearer ' + (Get-Content (Join-Path $DataRoot 'access.token') -Raw).Trim())
        $response = $request.GetResponse()
        try { $reader = New-Object System.IO.StreamReader($response.GetResponseStream()); try { return ($reader.ReadToEnd() | ConvertFrom-Json) } finally { $reader.Dispose() } } finally { $response.Dispose() }
    } finally { [System.Net.ServicePointManager]::ServerCertificateValidationCallback = $oldCallback }
}
function New-CertificateValidator([string]$Thumbprint) {
    if (-not ('AdisCertificatePin' -as [type])) {
        Add-Type -TypeDefinition @'
using System;
using System.Net.Security;
public static class AdisCertificatePin {
    public static RemoteCertificateValidationCallback Create(string expected) {
        return (sender, cert, chain, errors) => cert != null && String.Equals(cert.GetCertHashString(), expected, StringComparison.OrdinalIgnoreCase);
    }
}
'@
    }
    return [AdisCertificatePin]::Create($Thumbprint)
}
function Find-Ollama {
    $cmd = Get-Command ollama.exe -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }
    $path = Join-Path $env:LOCALAPPDATA 'Programs\Ollama\ollama.exe'
    if (Test-Path $path) { return $path }
    throw 'Ollama fehlt. Setup erneut ausfuehren.'
}
