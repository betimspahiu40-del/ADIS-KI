. (Join-Path $PSScriptRoot 'Common.ps1')
$javac = Find-JavaTool 'javac'
$jar = Find-JavaTool 'jar'
$classes = Join-Path $ProjectRoot 'backend\build\classes'
New-Item $classes -ItemType Directory -Force | Out-Null
$sources = @(Get-ChildItem (Join-Path $ProjectRoot 'backend\src\main\java') -Recurse -Filter '*.java' | ForEach-Object { $_.FullName })
& $javac '--release' '17' '-encoding' 'UTF-8' '-d' $classes @sources
if ($LASTEXITCODE -ne 0) { throw 'Backend-Kompilierung fehlgeschlagen.' }
& $jar '--create' '--file' (Join-Path $ProjectRoot 'backend\build\adis-backend.jar') '--main-class' 'de.adis.ai.Main' '-C' $classes '.'
if ($LASTEXITCODE -ne 0) { throw 'Backend-JAR konnte nicht erstellt werden.' }
Write-Host 'Backend erfolgreich kompiliert.' -ForegroundColor Green
