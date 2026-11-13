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
    $cmd = Get-Command "$Tool.exe" -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }
    if ($env:JAVA_HOME -and (Test-Path (Join-Path $env:JAVA_HOME "bin\$Tool.exe"))) { return (Join-Path $env:JAVA_HOME "bin\$Tool.exe") }
    $roots = @((Join-Path $env:ProgramFiles 'Eclipse Adoptium'), (Join-Path $env:ProgramFiles 'Microsoft'), (Join-Path $env:ProgramFiles 'Java'))
    foreach ($root in $roots) {
        if (Test-Path $root) {
            $found = Get-ChildItem $root -Directory | Where-Object { $_.Name -match 'jdk-?17' } | Sort-Object Name -Descending | ForEach-Object { Join-Path $_.FullName "bin\$Tool.exe" } | Where-Object { Test-Path $_ } | Select-Object -First 1
            if ($found) { return $found }
        }
    }
    throw "JDK 17 fehlt: $Tool.exe wurde nicht gefunden. SETUP-ADIS-KI.cmd ausfuehren."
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
