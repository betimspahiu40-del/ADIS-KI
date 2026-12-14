param([string]$Python = '', [switch]$CheckOnly)
$ErrorActionPreference='Stop'
$project=(Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
$modelRoot=Join-Path $env:LOCALAPPDATA 'AdisKiModels'
$runtime=Join-Path $modelRoot 'runtime-media'
$runtimePython=Join-Path $runtime 'Scripts/python.exe'
$cache=Join-Path $modelRoot 'cache'
$manifest=Join-Path $modelRoot 'manifest.json'
$worker=Join-Path $project 'scripts/generation/worker.py'
$ffmpeg=(Get-Command ffmpeg -ErrorAction Stop).Source
$ffprobe=(Get-Command ffprobe -ErrorAction Stop).Source
if(-not $CheckOnly){
    if(-not (Test-Path -LiteralPath $runtimePython)){
        if(-not $Python){$Python=Join-Path $env:LOCALAPPDATA 'Programs/Python/Python311/python.exe'}
        if(-not (Test-Path -LiteralPath $Python)){throw 'Python 3.11 fehlt. Mit -Python den vorhandenen Python-3.11-Pfad angeben.'}
        & $Python -m venv $runtime
        if($LASTEXITCODE){throw 'Isolierte Python-Umgebung konnte nicht angelegt werden'}
    }
    & $runtimePython -m pip install --disable-pip-version-check -r (Join-Path $project 'scripts/generation/requirements-lock.txt')
    if($LASTEXITCODE){throw 'Medien-Abhängigkeiten konnten nicht installiert werden'}
    & $runtimePython (Join-Path $project 'scripts/generation/download_models.py') --cache $cache --manifest $manifest
    if($LASTEXITCODE){throw 'Mindestens ein Modell ist nicht vollständig heruntergeladen und geprüft'}
    $config=[ordered]@{python=$runtimePython;worker=$worker;cacheDir=$cache;modelManifest=$manifest;ffmpeg=$ffmpeg;ffprobe=$ffprobe;plannerModel='qwen3.5:4b';imageSteps=20;videoFrames=16;videoFps=4;videoSteps=20;videoWidth=576;videoHeight=320;audioSteps=10;narrationEnabled=$true;audioEnabled=$true;maxJobSeconds=14400}
    $data=Join-Path $project '.data';New-Item -ItemType Directory -Path $data -Force | Out-Null
    $destination=Join-Path $data 'generation-runtime.json'
    if(Test-Path -LiteralPath $destination){Copy-Item -LiteralPath $destination -Destination ($destination+'.before-'+(Get-Date -Format yyyyMMdd-HHmmss))}
    [IO.File]::WriteAllText($destination,($config|ConvertTo-Json -Depth 4),[Text.UTF8Encoding]::new($false))
}
if(-not (Test-Path -LiteralPath $runtimePython)){throw 'Medien-Laufzeit fehlt'}
& $runtimePython -c 'import torch,diffusers,transformers; print({"torch":torch.__version__,"diffusers":diffusers.__version__,"transformers":transformers.__version__,"cudaAvailable":torch.cuda.is_available()})'
if($LASTEXITCODE){throw 'Medien-Laufzeit konnte nicht importiert werden'}
if(-not (Test-Path -LiteralPath $manifest)){throw 'Geprüftes Modellmanifest fehlt'}
$state=Get-Content -LiteralPath $manifest -Raw | ConvertFrom-Json
foreach($kind in @('image','video','audio')){if(-not $state.models.$kind.ready){throw "Modell noch nicht bereit: $kind"}}
Write-Output 'Bild-, Video- und Audiogewichte geprüft. Das bestätigt Einrichtung; eine echte Generierung bleibt ein eigener Laufzeittest.'
