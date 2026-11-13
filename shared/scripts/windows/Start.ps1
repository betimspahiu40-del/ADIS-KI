. (Join-Path $PSScriptRoot 'Common.ps1')
$config = Read-Runtime
try { $health = Test-Backend $config; Write-Host 'ADIS KI laeuft bereits.' -ForegroundColor Green; Write-Host ('Ollama bereit: ' + $health.ollama); exit 0 } catch { }
$jar = Join-Path $ProjectRoot 'backend\build\adis-backend.jar'
if (-not (Test-Path $jar)) { & (Join-Path $PSScriptRoot 'Build-Backend.ps1') }
& (Join-Path $PSScriptRoot 'Install-BackendTask.ps1')
Remove-Item -LiteralPath (Join-Path $DataRoot 'backend.stop') -Force -ErrorAction SilentlyContinue
Start-ScheduledTask -TaskName (Get-BackendTaskName)
$ready = $false
for ($i=0; $i -lt 30; $i++) {
    Start-Sleep -Seconds 1
    try { $health = Test-Backend $config; $ready=$true; break } catch { }
}
if (-not $ready) { throw 'Backend antwortet noch nicht. Logs pruefen und CHECK-ADIS-KI.cmd starten.' }
Write-Host 'ADIS KI bereit.' -ForegroundColor Green
Write-Host ('Ollama erreichbar: ' + $health.ollama)
Write-Host ('Android-Verbindungsdaten: ' + (Join-Path $DataRoot 'VERBINDUNG-NICHT-TEILEN.txt'))
