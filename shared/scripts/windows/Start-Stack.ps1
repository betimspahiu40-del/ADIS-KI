param([switch]$NoPopup)
. (Join-Path $PSScriptRoot 'Common.ps1')
$states=[ordered]@{};$started=Get-Date
$statusFile=Join-Path $DataRoot 'startup-status.json'
function Save-Status([string]$State,[string]$ErrorText=''){
    [ordered]@{started=$started.ToUniversalTime().ToString('o');updated=(Get-Date).ToUniversalTime().ToString('o');state=$State;components=$states;error=$ErrorText} | ConvertTo-Json -Depth 6 | Set-Content -LiteralPath $statusFile -Encoding UTF8
}
function Invoke-LocalApi([string]$Path,$Body){
    $old=[Net.ServicePointManager]::ServerCertificateValidationCallback
    try{
        [Net.ServicePointManager]::ServerCertificateValidationCallback=New-CertificateValidator $runtime.certificateThumbprint
        $request=[Net.HttpWebRequest]::Create('https://localhost:'+$runtime.port+'/api/v1'+$Path)
        $request.Method='POST';$request.Timeout=1000000;$request.ReadWriteTimeout=1000000;$request.ContentType='application/json'
        $request.Headers.Add('Authorization','Bearer '+(Get-Content -LiteralPath (Join-Path $DataRoot 'access.token') -Raw).Trim())
        $bytes=[Text.Encoding]::UTF8.GetBytes(($Body|ConvertTo-Json -Depth 5 -Compress));$request.ContentLength=$bytes.Length
        $stream=$request.GetRequestStream();try{$stream.Write($bytes,0,$bytes.Length)}finally{$stream.Dispose()}
        $response=$request.GetResponse();try{$reader=New-Object IO.StreamReader($response.GetResponseStream());try{return ($reader.ReadToEnd()|ConvertFrom-Json)}finally{$reader.Dispose()}}finally{$response.Dispose()}
    }finally{[Net.ServicePointManager]::ServerCertificateValidationCallback=$old}
}
try{
    Save-Status 'starting'
    $registered=(Get-ItemProperty -LiteralPath 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Run' -Name 'ADIS KI Startabfrage' -ErrorAction SilentlyContinue).'ADIS KI Startabfrage'
    if($registered -notlike ('*'+(Join-Path $ProjectRoot 'ADIS-KI-AUTOSTART.vbs')+'*')){throw 'Die Anmeldeabfrage ist in diesem Windows-Benutzerkonto noch nicht registriert.'}
    $states.startupQuestion='registered in actual Windows user profile'
    $tailscale=Join-Path $env:ProgramFiles 'Tailscale\tailscale.exe'
    if(-not(Test-Path -LiteralPath $tailscale)){throw 'Tailscale ist nicht installiert.'}
    $vpn=(& $tailscale status --json 2>$null | ConvertFrom-Json)
    if($vpn.BackendState -ne 'Running'){
        & $tailscale up --hostname=adis-ki --accept-routes=false --accept-dns=true --unattended=true --timeout=30s | Out-Null
        if($LASTEXITCODE -ne 0){throw 'Tailscale bitte oeffnen und mit dem vorhandenen Konto verbinden.'}
        $vpn=(& $tailscale status --json | ConvertFrom-Json)
    }
    if($vpn.BackendState -ne 'Running'){throw 'Tailscale ist noch nicht verbunden.'}
    $states.tailscale='ready';Save-Status 'starting'
    try{$engine=(& docker.exe version --format '{{.Server.Os}}' 2>$null | Out-String).Trim()}catch{$engine=''}
    if(-not $engine){
        $docker=Get-Command docker.exe -ErrorAction Stop
        $process=Start-Process -FilePath $docker.Source -ArgumentList @('desktop','start','--detach') -WindowStyle Hidden -PassThru
        if(-not $process.WaitForExit(60000)){throw 'Docker Desktop startet noch. Nach der Anmeldung erneut probieren.'}
        for($i=0;$i -lt 60;$i++){
            try{$engine=(& docker.exe version --format '{{.Server.Os}}' 2>$null | Out-String).Trim()}catch{$engine=''}
            if($engine){break};Start-Sleep -Seconds 1
        }
    }
    if($engine -ne 'windows'){throw 'Docker Desktop muss die Windows-Container-Engine verwenden.'}
    & docker.exe image inspect adis-sandbox:ltsc2022 --format '{{.Id}}' | Out-Null
    if($LASTEXITCODE -ne 0){throw 'Das ADIS-Sandbox-Image fehlt.'}
    $states.docker='ready';Save-Status 'starting'
    & powershell.exe -NoLogo -NoProfile -NonInteractive -ExecutionPolicy Bypass -File (Join-Path $PSScriptRoot 'Start.ps1') | Out-Null
    if($LASTEXITCODE -ne 0){throw 'Backend konnte nicht gestartet werden.'}
    $runtime=Read-Runtime
    for($i=0;$i -lt 30;$i++){$health=Test-Backend $runtime;if($health.ollama){break};Start-Sleep -Seconds 1}
    if(-not $health.ollama){throw 'Ollama ist nicht bereit.'}
    $states.backend='ready';$states.ollama='ready';Save-Status 'checking'
    if($health.activeStreams -gt 0){
        $states.container='ready; active AI request';$states.windowsSandbox='configured; active AI request'
    }else{
        foreach($runner in @('container','windows_sandbox')){
            $marker='ADIS_LOGIN_READY_'+$runner
            $approval=Invoke-LocalApi '/sandbox/prepare' @{language='python';script=('print("'+$marker+'")');inputFiles=@();runner=$runner}
            $result=Invoke-LocalApi '/sandbox/execute' @{approvalId=$approval.id}
            if($result.output -notlike ('*'+$marker+'*')){throw ('Startpruefung fehlgeschlagen: '+$runner)}
            $states[$runner]='started and checked; fresh job environments ready';Save-Status 'checking'
        }
    }
    $states.backend='ready';Save-Status 'ready'
    if(-not $NoPopup){$popup=New-Object -ComObject WScript.Shell;[void]$popup.Popup('ADIS KI ist bereit. Backend, Ollama, Tailscale, Container und Windows Sandbox sind geprueft. Neue KI-Auftraege starten eigene isolierte Umgebungen.',10,'ADIS KI',64)}
    Write-Host 'ADIS KI: Dienste und isolierte Ausfuehrungsumgebungen bereit.'
}catch{
    Save-Status 'failed' $_.Exception.Message
    if(-not $NoPopup){$popup=New-Object -ComObject WScript.Shell;[void]$popup.Popup(('Der KI-Start ist noch nicht vollstaendig: '+$_.Exception.Message),20,'ADIS KI',48)}
    throw
}
