$ErrorActionPreference='Stop'
if([Security.Principal.WindowsIdentity]::GetCurrent().Name.Split('\')[-1] -ne 'WDAGUtilityAccount'){throw 'Dieser Runner darf ausschließlich in Microsoft Windows Sandbox laufen.'}
$utf8=New-Object Text.UTF8Encoding($false)
[IO.File]::WriteAllText('C:\job\.adis-started','ready',$utf8)
$OutputEncoding=[Console]::OutputEncoding=$utf8
$env:JAVA_HOME='C:\tools\jdk';$env:GRADLE_HOME='C:\tools\gradle';$env:ANDROID_HOME='C:\tools\android';$env:ANDROID_SDK_ROOT=$env:ANDROID_HOME
$env:DOTNET_ROOT='C:\dotnet';$env:DOTNET_CLI_TELEMETRY_OPTOUT='1';$env:DOTNET_SKIP_FIRST_TIME_EXPERIENCE='1';$env:PYTHONUTF8='1';$env:PYTHONDONTWRITEBYTECODE='1';$env:JAVA_TOOL_OPTIONS='-Xmx1024m'
$env:PATH='C:\tools\node;C:\tools\python;C:\tools\python\Scripts;C:\tools\jdk\bin;C:\tools\android\build-tools\35.0.0;C:\tools\gradle\bin;C:\dotnet;'+$env:PATH
$env:GRADLE_USER_HOME='C:\job\.gradle-home'
$process=$null;$exitCode=-1;$output=''
try{
    New-Item -ItemType Directory -Path 'C:\job\output',$env:GRADLE_USER_HOME -Force | Out-Null
    $cache='C:\tools\gradle-home\caches\modules-2'
    if(Test-Path -LiteralPath $cache){& robocopy.exe $cache (Join-Path $env:GRADLE_USER_HOME 'caches\modules-2') /E /R:0 /W:0 /NFL /NDL /NJH /NJS /NP /XJ | Out-Null;if($LASTEXITCODE -ge 8){throw 'Offline-Gradle-Cache konnte nicht bereitgestellt werden.'}}
    $apiJar='C:\tools\gradle-home\caches\8.11.1\generated-gradle-jars\gradle-api-8.11.1.jar'
    if(Test-Path -LiteralPath $apiJar -PathType Leaf){$apiTarget=Join-Path $env:GRADLE_USER_HOME 'caches\8.11.1\generated-gradle-jars';New-Item -ItemType Directory -Path $apiTarget -Force | Out-Null;Copy-Item -LiteralPath $apiJar -Destination $apiTarget}
    $job=Get-Content -LiteralPath C:\job\.adis-job.json -Raw | ConvertFrom-Json
    switch($job.language){
        'powershell' {$exe='powershell.exe';$arguments=@('-NoLogo','-NoProfile','-NonInteractive','-ExecutionPolicy','Bypass','-File','C:\job\main.ps1')}
        'cmd' {$exe='cmd.exe';$arguments=@('/D','/C','C:\job\main.cmd')}
        'python' {$exe='C:\tools\python\python.exe';$arguments=@('-u','C:\job\main.py')}
        default {throw 'Ungültige Skriptsprache'}
    }
    $startInfo=New-Object Diagnostics.ProcessStartInfo
    $startInfo.FileName=$exe;$startInfo.Arguments=$arguments -join ' ';$startInfo.WorkingDirectory='C:\job\input';$startInfo.UseShellExecute=$false;$startInfo.CreateNoWindow=$true;$startInfo.RedirectStandardOutput=$true;$startInfo.RedirectStandardError=$true
    $process=New-Object Diagnostics.Process;$process.StartInfo=$startInfo
    $stdout=[IO.File]::Open('C:\job\.adis-stdout',[IO.FileMode]::Create,[IO.FileAccess]::Write,[IO.FileShare]::ReadWrite)
    $stderr=[IO.File]::Open('C:\job\.adis-stderr',[IO.FileMode]::Create,[IO.FileAccess]::Write,[IO.FileShare]::ReadWrite)
    if(-not $process.Start()){throw 'Skriptprozess konnte nicht gestartet werden.'}
    $stdoutTask=$process.StandardOutput.BaseStream.CopyToAsync($stdout);$stderrTask=$process.StandardError.BaseStream.CopyToAsync($stderr)
    $watch=[Diagnostics.Stopwatch]::StartNew()
    while(-not $process.HasExited){
        $bytes=0L;foreach($file in @('C:\job\.adis-stdout','C:\job\.adis-stderr')){if(Test-Path -LiteralPath $file){$bytes+=(Get-Item -LiteralPath $file).Length}}
        if((Test-Path -LiteralPath C:\job\.adis-cancel) -or $watch.Elapsed.TotalSeconds -gt 900 -or $bytes -gt 262144){& taskkill.exe /PID $process.Id /T /F | Out-Null;throw 'Auftrag abgebrochen, Zeit- oder Ausgabelimit erreicht.'}
        Start-Sleep -Milliseconds 200;$process.Refresh()
    }
    $process.WaitForExit();$stdoutTask.GetAwaiter().GetResult();$stderrTask.GetAwaiter().GetResult();$stdout.Dispose();$stderr.Dispose();$exitCode=[int]$process.ExitCode
    $output=[IO.File]::ReadAllText('C:\job\.adis-stdout',$utf8)+[IO.File]::ReadAllText('C:\job\.adis-stderr',$utf8)
    if($output.Length -gt 262144){$output=$output.Substring(0,262144);$exitCode=-1}
}catch{$output=$_.Exception.Message;$exitCode=-1}
finally{
    if($process -and -not $process.HasExited){& taskkill.exe /PID $process.Id /T /F | Out-Null}
    if($stdout){$stdout.Dispose()};if($stderr){$stderr.Dispose()}
    [IO.File]::WriteAllText('C:\job\.adis-result.part',(@{exitCode=$exitCode;output=$output}|ConvertTo-Json -Compress),$utf8)
    Move-Item -LiteralPath C:\job\.adis-result.part -Destination C:\job\.adis-result.json -Force
    # This file is guarded above against execution on the real host.
    & shutdown.exe /s /t 0
}
