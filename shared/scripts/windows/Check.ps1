. (Join-Path $PSScriptRoot 'Common.ps1')
$config = Read-Runtime
if(Get-Command Get-ScheduledTask -ErrorAction SilentlyContinue){
    $task=Get-ScheduledTask -TaskName (Get-BackendTaskName) -ErrorAction SilentlyContinue
    if($task){$info=Get-ScheduledTaskInfo -TaskName $task.TaskName;Write-Host ('Backend-Aufgabe: '+$task.State+'; letzter Exit: '+$info.LastTaskResult)}
}
try { $health = Test-Backend $config; $health | ConvertTo-Json; Write-Host 'Backend erreichbar.' -ForegroundColor Green } catch { Write-Warning ('Backend nicht erreichbar: ' + $_.Exception.Message) }
try { & (Find-Ollama) list } catch { Write-Warning $_.Exception.Message }
if (Get-Command docker.exe -ErrorAction SilentlyContinue) {
    & docker.exe version --format '{{.Server.Os}}'
    Write-Host 'Fuer echte Windows-Jobs muss oben windows stehen.'
    & docker.exe image inspect adis-sandbox:ltsc2022 --format '{{.Os}}'
} else { Write-Host 'Docker nicht installiert. Chat funktioniert auch ohne Container.' }
Write-Host ('Logs und Daten: ' + $DataRoot)
