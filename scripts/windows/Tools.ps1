$ErrorActionPreference='Stop'
$DesktopRoot=(Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$installedTools=Join-Path $env:LOCALAPPDATA 'AdisKiDesktopTools'
if(-not(Test-Path -LiteralPath $installedTools)){
    $cachedTools=Join-Path $env:USERPROFILE 'AppData\Local\Packages\OpenAI.Codex_2p2nqsd0c76g0\LocalCache\Local\AdisKiDesktopTools'
    if(Test-Path -LiteralPath $cachedTools){$installedTools=$cachedTools}
}
$nodeFolder=Get-ChildItem -LiteralPath $installedTools -Directory -Filter 'node-v24.*-win-x64' -ErrorAction SilentlyContinue | Sort-Object Name -Descending | Select-Object -First 1
if($nodeFolder){$env:PATH=$nodeFolder.FullName+';'+$env:PATH}
$cargoBin=Join-Path $env:USERPROFILE '.cargo\bin';if(Test-Path -LiteralPath $cargoBin){$env:PATH=$cargoBin+';'+$env:PATH}
$gcc=Join-Path $installedTools 'winlibs-gcc-16.2.0\mingw64\bin'
if(Test-Path -LiteralPath (Join-Path $gcc 'x86_64-w64-mingw32-gcc.exe')){
    $env:PATH=$gcc+';'+$env:PATH
    $env:CARGO_TARGET_X86_64_PC_WINDOWS_GNU_LINKER=Join-Path $gcc 'x86_64-w64-mingw32-gcc.exe'
}
if(-not(Get-Command node.exe -ErrorAction SilentlyContinue)){throw 'Node.js 24 LTS fehlt.'}
if(-not(Get-Command cargo.exe -ErrorAction SilentlyContinue)){throw 'Rust (GNU) fehlt.'}
Set-Location -LiteralPath $DesktopRoot
