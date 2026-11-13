. (Join-Path $PSScriptRoot 'Common.ps1')
& (Join-Path $PSScriptRoot 'Build-Backend.ps1')
$classes = Join-Path $ProjectRoot 'backend\build\classes'
$testClasses = Join-Path $ProjectRoot 'backend\build\test-classes'
New-Item $testClasses -ItemType Directory -Force | Out-Null
$sources = @(Get-ChildItem (Join-Path $ProjectRoot 'backend\src\test\java') -Recurse -Filter '*.java' | ForEach-Object { $_.FullName })
& (Find-JavaTool 'javac') '--release' '17' '-encoding' 'UTF-8' '-cp' $classes '-d' $testClasses @sources
if ($LASTEXITCODE -ne 0) { throw 'Tests konnten nicht kompiliert werden.' }
& (Find-JavaTool 'java') '-cp' ($classes + ';' + $testClasses) 'de.adis.ai.CoreTests'
if ($LASTEXITCODE -ne 0) { throw 'Backend-Test fehlgeschlagen.' }
