. (Join-Path $PSScriptRoot 'Tools.ps1')
& npm.cmd start
if($LASTEXITCODE -ne 0){throw 'Desktop-Start fehlgeschlagen'}
