param([switch]$NonInteractive,[string]$StagePath=(Join-Path $env:LOCALAPPDATA 'AdisKiBuildTools\0.1.5\context'))
. (Join-Path $PSScriptRoot 'Common.ps1')
$engine = & docker.exe info --format '{{.OSType}}'
if ($LASTEXITCODE -ne 0 -or $engine.Trim() -ne 'windows') { throw 'Docker muss laufen und Windows-Container verwenden.' }
if (-not $NonInteractive -and -not (Ask-Yes 'Windows-Builder mit Python, .NET, JDK und Android-Werkzeugen bauen (mehrere GB)?')) { exit 0 }
& (Join-Path $PSScriptRoot 'Prepare-Builder.ps1') -StagePath $StagePath
& docker.exe build --isolation=hyperv -t adis-builder:0.1.5 $StagePath
if ($LASTEXITCODE -ne 0) { throw 'Windows-Image nicht gebaut. Host/Windows-Build/Hyper-V-Kompatibilitaet pruefen.' }
& docker.exe run --rm --isolation=hyperv --network=none --memory=2g --cpu-count=2 --user ContainerUser adis-builder:0.1.5 python.exe -c "import PyInstaller; print('ADIS_BUILDER_READY')"
if($LASTEXITCODE -ne 0){throw 'Builder-Test fehlgeschlagen; bisheriges Sandbox-Image bleibt erhalten.'}
& docker.exe tag adis-builder:0.1.5 adis-sandbox:ltsc2022
if($LASTEXITCODE -ne 0){throw 'Builder konnte nicht als Sandbox aktiviert werden.'}
if(Test-Path -LiteralPath (Join-Path $env:SystemRoot 'System32\WindowsSandbox.exe')){& (Join-Path $PSScriptRoot 'Setup-WindowsSandbox.ps1')}
Write-Host 'Builder und 2-GiB-RAM-Limit geprüft. Dateitransfers unterstützen 920 MiB pro Datei. Script-Freigaben bleiben erforderlich.'
