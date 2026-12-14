param([switch]$NonInteractive,[string]$StagePath=(Join-Path $env:LOCALAPPDATA 'AdisKiBuildTools\0.1.5\context'))
. (Join-Path $PSScriptRoot 'Common.ps1')
$engine = & docker.exe version --format '{{.Server.Os}}'
if ($LASTEXITCODE -ne 0 -or $engine.Trim() -ne 'windows') { throw 'Docker muss laufen und Windows-Container verwenden.' }
if (-not $NonInteractive -and -not (Ask-Yes 'Windows-Builder mit Python, Node.js, .NET, JDK und Android-Werkzeugen bauen (mehrere GB)?')) { exit 0 }
$image = 'adis-builder:0.1.20'
& (Join-Path $PSScriptRoot 'Prepare-Builder.ps1') -StagePath $StagePath
& docker.exe build --isolation=hyperv -t $image $StagePath
if ($LASTEXITCODE -ne 0) { throw 'Windows-Image nicht gebaut. Host/Windows-Build/Hyper-V-Kompatibilitaet pruefen.' }
& docker.exe run --rm --isolation=hyperv --network=none --memory=4g --cpu-count=2 --user ContainerUser $image python.exe -c "import subprocess, PyInstaller, PIL, requests, pytest; subprocess.run(['node.exe', '--version'], check=True); subprocess.run(['ruff.exe', '--version'], check=True)"
if($LASTEXITCODE -ne 0){throw 'Builder-Test fehlgeschlagen; bisheriges Sandbox-Image bleibt erhalten.'}
& docker.exe tag $image adis-sandbox:ltsc2022
if($LASTEXITCODE -ne 0){throw 'Builder konnte nicht als Sandbox aktiviert werden.'}
if(Test-Path -LiteralPath (Join-Path $env:SystemRoot 'System32\WindowsSandbox.exe')){& (Join-Path $PSScriptRoot 'Setup-WindowsSandbox.ps1')}
Write-Host 'Builder und 4-GiB-RAM-Limit geprüft. Dateitransfers unterstützen 920 MiB pro Datei. Script-Freigaben bleiben erforderlich.'
