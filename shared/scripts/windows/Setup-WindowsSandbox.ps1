param([string]$Image='adis-builder:0.1.5')
. (Join-Path $PSScriptRoot 'Common.ps1')
if(-not(Test-Path -LiteralPath (Join-Path $env:SystemRoot 'System32\WindowsSandbox.exe'))){throw 'Microsoft Windows Sandbox fehlt.'}
if(-not(Test-Path -LiteralPath (Join-Path $env:ProgramFiles 'dotnet\sdk'))){throw '.NET SDK auf dem Host fehlt.'}
$target=Join-Path $DataRoot 'windows-sandbox-image'
New-Item -ItemType Directory -Path $target -Force | Out-Null
if((Get-Item -LiteralPath $target).Attributes -band [IO.FileAttributes]::ReparsePoint){throw 'Werkzeugziel darf keine Verknüpfung sein.'}
$container='adis-tool-export-'+[guid]::NewGuid().ToString('N')
try {
    & docker.exe create --name $container --isolation=hyperv --network=none --memory=2g --cpu-count=2 --user ContainerUser $Image cmd.exe /D /C exit 0 | Out-Null
    if($LASTEXITCODE -ne 0){throw 'Werkzeug-Exportcontainer konnte nicht angelegt werden.'}
    # Ausschließlich installierte Werkzeuge, keine privaten Backend-Daten.
    & docker.exe cp ($container+':C:\tools') $target
    if($LASTEXITCODE -ne 0){throw 'Werkzeuge konnten nicht exportiert werden.'}
    foreach($file in @('python\python.exe','jdk\bin\javac.exe','android\build-tools\35.0.0\aapt2.exe','Run-SandboxJob.ps1','Build-Apk.ps1','Build-Exe.ps1')){
        if(-not(Test-Path -LiteralPath (Join-Path $target ('tools\'+$file)))){throw ('Exportiertes Werkzeug fehlt: '+$file)}
    }
} finally { & docker.exe rm $container 2>$null | Out-Null }
Write-Host 'Separate Windows Sandbox vorbereitet: Werkzeuge nur lesbar, eigener Jobordner, 2 GiB RAM, Netzwerk aus.'
