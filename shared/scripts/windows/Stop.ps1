. (Join-Path $PSScriptRoot 'Common.ps1')
New-Item -ItemType Directory -Path $DataRoot -Force | Out-Null
[IO.File]::WriteAllText((Join-Path $DataRoot 'backend.stop'),'intentional-stop')
try {
    $config = Read-Runtime
    $oldCallback = [System.Net.ServicePointManager]::ServerCertificateValidationCallback
    try {
        [System.Net.ServicePointManager]::ServerCertificateValidationCallback = New-CertificateValidator $config.certificateThumbprint
        $request = [System.Net.HttpWebRequest]::Create('https://localhost:' + $config.port + '/api/v1/shutdown')
        $request.Proxy = $null
        $request.Method = 'POST'; $request.ContentLength = 0; $request.Timeout = 8000
        $request.Headers.Add('Authorization', 'Bearer ' + (Get-Content (Join-Path $DataRoot 'access.token') -Raw).Trim())
        $response = $request.GetResponse(); $response.Dispose()
        Write-Host 'Backend wird kontrolliert beendet.'
        $backendPid = Join-Path $DataRoot 'backend.pid'
        if (Test-Path $backendPid) { $processId = [int](Get-Content $backendPid -Raw).Trim(); Wait-Process -Id $processId -Timeout 12 -ErrorAction SilentlyContinue }
    } finally { [System.Net.ServicePointManager]::ServerCertificateValidationCallback = $oldCallback }
} catch { Write-Host 'Backend antwortet nicht; pruefe nur die von ADIS KI gestarteten Prozesse.' }
foreach ($service in @('backend','ollama')) {
    $pidPath = Join-Path $DataRoot ($service + '.pid')
    if (Test-Path $pidPath) {
        $processId = [int](Get-Content $pidPath -Raw).Trim()
        $process = Get-CimInstance Win32_Process -Filter "ProcessId=$processId" -ErrorAction SilentlyContinue
        $owned = $process -and (($service -eq 'backend' -and $process.CommandLine -like ('*' + (Join-Path $ProjectRoot 'backend\build\adis-backend.jar') + '*')) -or ($service -eq 'ollama' -and $process.CommandLine -match 'ollama.+serve'))
        if ($owned) {
            # Stop-Process on Windows is a termination. In-flight jobs are marked interrupted on restart.
            Stop-Process -Id $processId -ErrorAction SilentlyContinue
            Write-Host ($service + ' beendet.')
        } else { Write-Host ($service + ': Prozess laeuft nicht oder gehoert nicht zu diesem Projekt.') }
        Remove-Item $pidPath -Force
    }
}
