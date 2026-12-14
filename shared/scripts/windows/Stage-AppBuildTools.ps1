param(
    [Parameter(Mandatory=$true)][string]$StagePath,
    [switch]$SkipPyInstaller
)
$ErrorActionPreference='Stop'
$source=Join-Path $PSScriptRoot '..\..\windows-container'
$tools=Join-Path $StagePath 'tools'
$wheels=Join-Path $StagePath 'wheels'
New-Item -ItemType Directory -Path $tools,$wheels -Force | Out-Null
foreach($name in @('Build-Apk.ps1','Build-Exe.ps1','Archive-Project.ps1','Run-SandboxJob.ps1','BUILD-HELP.md')){
    Copy-Item -LiteralPath (Join-Path $source $name) -Destination $tools -Force
}
$requirements=Join-Path $tools 'requirements.txt'
$packages=Get-Content -LiteralPath (Join-Path $source 'requirements.txt')
if($SkipPyInstaller){$packages=$packages | Where-Object {$_ -notlike 'pyinstaller==*'}}
$packages | Set-Content -LiteralPath $requirements -Encoding ascii
& python.exe -m pip download --disable-pip-version-check --only-binary=:all: --platform win_amd64 --python-version 3.13 --dest $wheels -r $requirements
if($LASTEXITCODE){throw 'Python-Build-Werkzeuge konnten nicht vorbereitet werden.'}

$cache=Join-Path $env:LOCALAPPDATA 'AdisKiBuildTools\app-builder-0.1.20'
New-Item -ItemType Directory -Path $cache -Force | Out-Null
$node='node-v24.22.3-win-x64'
$zip=Join-Path $cache "$node.zip"
if(-not(Test-Path -LiteralPath $zip)){
    $download="$zip.part"
    & curl.exe --fail --silent --show-error --location --output $download "https://nodejs.org/dist/v24.22.3/$node.zip"
    if($LASTEXITCODE){throw 'Node.js-Download fehlgeschlagen.'}
    Move-Item -LiteralPath $download -Destination $zip
}
if((Get-FileHash -LiteralPath $zip -Algorithm SHA256).Hash -ne 'e612af99f626ab415ea225af6bce5c971feb448cb5cae250bb1c3fa50c5f7d9f'){
    throw 'Node.js-Pruefsumme ungueltig.'
}
$unpacked=Join-Path $cache 'node-unpacked'
Expand-Archive -LiteralPath $zip -DestinationPath $unpacked -Force
$nodeTools=Join-Path $tools 'node'
New-Item -ItemType Directory -Path $nodeTools -Force | Out-Null
& robocopy.exe (Join-Path $unpacked $node) $nodeTools /E /R:1 /W:1 /NFL /NDL /NJH /NJS /NP /XJ | Out-Null
if($LASTEXITCODE -ge 8){throw 'Node.js konnte nicht bereitgestellt werden.'}
