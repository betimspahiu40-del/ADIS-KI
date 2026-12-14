. (Join-Path $PSScriptRoot 'Common.ps1')
$taskName=Get-BackendTaskName
$mutex=New-Object Threading.Mutex($false,('Local\'+$taskName))
$ownsMutex=$false;$exitCode=1
$lifecycle=Join-Path $DataRoot 'backend-lifecycle.jsonl'
function Write-Lifecycle([string]$Event,$Details){
    $record=[ordered]@{at=(Get-Date).ToUniversalTime().ToString('o');event=$Event;details=$Details}
    ($record | ConvertTo-Json -Compress -Depth 4) | Add-Content -LiteralPath $lifecycle -Encoding UTF8
}
function Get-BackendArchiveHash([string]$Path){
    $stream=[IO.File]::OpenRead($Path)
    $digest=[Security.Cryptography.SHA256]::Create()
    try {return [BitConverter]::ToString($digest.ComputeHash($stream)).Replace('-','')}
    finally {$digest.Dispose();$stream.Dispose()}
}
function Install-PendingBackend {
    $jar=Join-Path $ProjectRoot 'backend\build\adis-backend.jar'
    $manifestPath=$jar+'.pending.json'
    if(-not (Test-Path -LiteralPath $manifestPath)){return}
    try {
        $manifestFile=Get-Item -LiteralPath $manifestPath -ErrorAction Stop
        if($manifestFile.PSIsContainer -or $manifestFile.Length -gt 4096 -or
            ($manifestFile.Attributes -band [IO.FileAttributes]::ReparsePoint)){
            throw 'Die vorbereitete Update-Beschreibung ist ungültig.'
        }
        $manifest=Get-Content -LiteralPath $manifestPath -Raw -Encoding UTF8 | ConvertFrom-Json -ErrorAction Stop
        if($manifest.previousSha256 -notmatch '^[a-fA-F0-9]{64}$' -or
            $manifest.sha256 -notmatch '^[a-fA-F0-9]{64}$'){
            throw 'Die Prüfsummen des vorbereiteten Backends sind ungültig.'
        }
        $current=Get-Item -LiteralPath $jar -ErrorAction Stop
        if($current.PSIsContainer -or ($current.Attributes -band [IO.FileAttributes]::ReparsePoint)){
            throw 'Das aktuelle Backend-Archiv ist ungültig.'
        }
        $currentHash=Get-BackendArchiveHash $jar
        if($currentHash -ne $manifest.sha256){
            if($currentHash -ne $manifest.previousSha256){
                throw 'Seit der Vorbereitung wurde bereits ein anderes Backend eingespielt.'
            }
            $pending=Get-Item -LiteralPath ($jar+'.pending') -ErrorAction Stop
            if($pending.PSIsContainer -or ($pending.Attributes -band [IO.FileAttributes]::ReparsePoint) -or
                (Get-BackendArchiveHash $pending.FullName) -ne $manifest.sha256){
                throw 'Das vorbereitete Backend-Archiv hat eine ungültige Prüfsumme.'
            }
            $backup='adis-backend.previous-'+[Guid]::NewGuid().ToString('N')+'.jar'
            [IO.File]::Replace($pending.FullName,$jar,(Join-Path $current.DirectoryName $backup))
            Write-Lifecycle 'update-installed' @{sha256=$manifest.sha256;priorSha256=$currentHash;backup=$backup}
        }
        Remove-Item -LiteralPath $manifestPath -ErrorAction Stop
    } catch {
        Write-Lifecycle 'update-skipped' @{reason=$_.Exception.Message}
    }
}
function Invoke-BackendOnce {
    $process=$null;$stdout=$null;$stderr=$null
    try {
    $logs=Join-Path $DataRoot 'logs';New-Item -ItemType Directory -Path $logs -Force | Out-Null
    $stamp=(Get-Date).ToUniversalTime().ToString('yyyyMMddTHHmmssfffZ')
    foreach($name in @('backend.log','backend-error.log')){
        $path=Join-Path $DataRoot $name
        if(Test-Path -LiteralPath $path){Copy-Item -LiteralPath $path -Destination (Join-Path $logs ($stamp+'-'+$name))}
    }
    $startInfo=New-Object Diagnostics.ProcessStartInfo
    $startInfo.FileName=Find-JavaTool 'java'
    $jar=Join-Path $ProjectRoot 'backend\build\adis-backend.jar'
    $startInfo.Arguments='-Xmx768m -XX:ErrorFile="'+(Join-Path $logs 'hs_err_pid%p.log')+'" -jar "'+$jar+'"'
    $startInfo.WorkingDirectory=$ProjectRoot;$startInfo.UseShellExecute=$false;$startInfo.CreateNoWindow=$true
    $startInfo.RedirectStandardOutput=$true;$startInfo.RedirectStandardError=$true
    $startInfo.EnvironmentVariables['ADIS_DATA']=$DataRoot;$startInfo.EnvironmentVariables['ADIS_CONFIG']=$RuntimeConfig
    $stdout=[IO.File]::Open((Join-Path $DataRoot 'backend.log'),[IO.FileMode]::Create,[IO.FileAccess]::Write,[IO.FileShare]::ReadWrite)
    $stderr=[IO.File]::Open((Join-Path $DataRoot 'backend-error.log'),[IO.FileMode]::Create,[IO.FileAccess]::Write,[IO.FileShare]::ReadWrite)
    $process=New-Object Diagnostics.Process;$process.StartInfo=$startInfo
    if(-not $process.Start()){throw 'Java process did not start'}
    $process.Id | Set-Content -LiteralPath (Join-Path $DataRoot 'backend.pid')
    Write-Lifecycle 'started' @{pid=$process.Id;runnerPid=$PID;heapMiB=768}
    $outTask=$process.StandardOutput.BaseStream.CopyToAsync($stdout);$errTask=$process.StandardError.BaseStream.CopyToAsync($stderr)
    $process.WaitForExit()
    [void]$outTask.GetAwaiter().GetResult()
    [void]$errTask.GetAwaiter().GetResult()
    $code=[int]$process.ExitCode
    Write-Lifecycle 'exited' @{pid=$process.Id;exitCode=$code;stopRequested=(Test-Path -LiteralPath (Join-Path $DataRoot 'backend.stop'))}
    return $code
    } finally {
        if($stdout){$stdout.Dispose()};if($stderr){$stderr.Dispose()};if($process){$process.Dispose()}
    }
}
try {
    try{$ownsMutex=$mutex.WaitOne(0)}catch [Threading.AbandonedMutexException]{$ownsMutex=$true}
    if(-not $ownsMutex){exit 0}
    if(Test-Path -LiteralPath (Join-Path $DataRoot 'backend.stop')){exit 0}
    $config=Read-Runtime
    try{Invoke-RestMethod 'http://127.0.0.1:11434/api/version' -TimeoutSec 3 | Out-Null}catch{
        $ollamaProcess=Start-Process (Find-Ollama) -ArgumentList 'serve' -PassThru -WindowStyle Hidden
        $ollamaProcess.Id | Set-Content -LiteralPath (Join-Path $DataRoot 'ollama.pid')
    }
    try{Test-Backend $config | Out-Null;Write-Lifecycle 'already-running' @{};exit 0}catch{}
    Install-PendingBackend
    $failures=0
    while(-not(Test-Path -LiteralPath (Join-Path $DataRoot 'backend.stop'))){
        $started=Get-Date
        try{$exitCode=Invoke-BackendOnce}catch{Write-Lifecycle 'launcher-error' @{type=$_.Exception.GetType().FullName;message=$_.Exception.Message};$exitCode=1}
        if($exitCode -eq 0 -or (Test-Path -LiteralPath (Join-Path $DataRoot 'backend.stop'))){$exitCode=0;break}
        if(((Get-Date)-$started).TotalMinutes -ge 5){$failures=0}
        $failures++
        if($failures -gt 3){Write-Lifecycle 'recovery-limit' @{failures=$failures};break}
        Write-Lifecycle 'restart-scheduled' @{attempt=$failures;delaySeconds=5}
        for($i=0;$i -lt 5;$i++){if(Test-Path -LiteralPath (Join-Path $DataRoot 'backend.stop')){break};Start-Sleep -Seconds 1}
    }
}catch{
    Write-Lifecycle 'launcher-error' @{type=$_.Exception.GetType().FullName;message=$_.Exception.Message}
    $exitCode=1
}finally{
    if($ownsMutex){$mutex.ReleaseMutex()};$mutex.Dispose()
}
exit $exitCode
