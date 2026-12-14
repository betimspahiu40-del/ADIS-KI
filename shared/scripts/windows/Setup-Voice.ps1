. (Join-Path $PSScriptRoot 'Common.ps1')
$voiceRoot=Join-Path $env:LOCALAPPDATA 'AdisKiVoice'
$voicePython=Join-Path $voiceRoot 'venv\Scripts\python.exe'
if(-not(Test-Path -LiteralPath $voicePython)){
    & python -m venv (Join-Path $voiceRoot 'venv')
    if($LASTEXITCODE -ne 0){throw 'Python 3.11+ muss installiert sein.'}
}
& $voicePython -m pip install 'piper-tts==1.8.0'
if($LASTEXITCODE -ne 0){throw 'Piper konnte nicht installiert werden.'}
$models=Join-Path $voiceRoot 'models'
& $voicePython -m piper.download_voices --download-dir $models 'de_DE-thorsten-high' 'de_DE-kerstin-medium' 'de_DE-thorsten_emotional-medium'
if($LASTEXITCODE -ne 0){throw 'Piper-Stimme konnte nicht geladen werden.'}
$configureArgs=@($ProjectRoot,(Join-Path $models 'de_DE-thorsten-high.onnx'))
$ffmpeg=Get-Command ffmpeg.exe -ErrorAction SilentlyContinue
if($ffmpeg){$configureArgs+=$ffmpeg.Source}
& $voicePython (Join-Path $ProjectRoot 'scripts\voice\configure.py') @configureArgs
if($LASTEXITCODE -ne 0){throw 'Piper-Konfiguration fehlgeschlagen.'}
Write-Host 'Lokale deutsche Piper-Stimme eingerichtet.'
