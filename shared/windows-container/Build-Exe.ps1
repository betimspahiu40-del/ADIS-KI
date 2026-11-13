param([Parameter(Mandatory=$true)][string]$Project,[ValidateSet('python','dotnet')][string]$Kind='python',[string]$Name='AdisApp')
$ErrorActionPreference='Stop'
$projectFull=[IO.Path]::GetFullPath($Project)
if(-not $projectFull.StartsWith('C:\job\',[StringComparison]::OrdinalIgnoreCase)){throw 'Projekt muss unter C:\job liegen.'}
if($Name -notmatch '^[A-Za-z0-9_-]{1,50}$'){throw 'Ungültiger EXE-Name.'}
if($Kind -eq 'python'){
    & python.exe -m PyInstaller --noconfirm --clean --onefile --name $Name --distpath C:\job\output --workpath C:\job\pyinstaller-work --specpath C:\job $projectFull
}else{
    & dotnet.exe publish $projectFull -c Release --no-self-contained -r win-x64 -o C:\job\output --disable-build-servers '-p:NuGetAudit=false' '--ignore-failed-sources'
}
if($LASTEXITCODE -ne 0){throw 'EXE-Build fehlgeschlagen.'}
Get-ChildItem -LiteralPath C:\job\output -File | Select-Object Name,Length
