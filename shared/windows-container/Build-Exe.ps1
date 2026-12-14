param(
    [Parameter(Mandatory=$true)][string]$Project,
    [ValidateSet('python','dotnet','winforms')][string]$Kind='python',
    [ValidatePattern('^[A-Za-z0-9_-]{1,50}$')][string]$Name='AdisApp',
    [switch]$Gui
)
$ErrorActionPreference='Stop'
$projectFull=[IO.Path]::GetFullPath($Project)
if(-not $projectFull.StartsWith('C:\job\',[StringComparison]::OrdinalIgnoreCase)){throw 'Projekt muss unter C:\job liegen.'}
if($Name -match '^(CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])$'){throw 'Reservierter Windows-Dateiname.'}
$output='C:\job\output'
New-Item -ItemType Directory -Path $output -Force | Out-Null
$exePath=Join-Path $output "$Name.exe"
if($Kind -eq 'python'){
    $mode=if($Gui){'--windowed'}else{'--console'}
    & python.exe -m PyInstaller --noconfirm --clean --onefile $mode --name $Name --distpath $output --workpath C:\job\pyinstaller-work --specpath C:\job $projectFull
}elseif($Kind -eq 'winforms'){
    $framework=Join-Path $env:windir 'Microsoft.NET\Framework64\v4.0.30319'
    [string[]]$sources=if(Test-Path -LiteralPath $projectFull -PathType Leaf){$projectFull}else{
        @(Get-ChildItem -LiteralPath $projectFull -Filter '*.cs' -File -Recurse | ForEach-Object FullName)
    }
    if(-not $sources){throw 'C#-Quelldateien fehlen.'}
    & (Join-Path $framework 'csc.exe') /nologo /target:winexe /platform:anycpu /optimize+ "/out:$exePath" /reference:System.Windows.Forms.dll /reference:System.Drawing.dll @sources
}else{
    $properties=@()
    if($Gui){$properties+=("-p:AssemblyName=$Name")}
    & dotnet.exe publish $projectFull -c Release --no-self-contained -r win-x64 -o $output --disable-build-servers '-p:NuGetAudit=false' '--ignore-failed-sources' @properties
}
if($LASTEXITCODE -ne 0){throw 'EXE-Build fehlgeschlagen.'}
if($Gui -or $Kind -eq 'winforms'){
    $reader=New-Object IO.BinaryReader([IO.File]::OpenRead($exePath))
    try{
        if($reader.ReadUInt16() -ne 0x5a4d){throw 'Keine Windows-EXE erzeugt.'}
        $reader.BaseStream.Position=0x3c
        $peOffset=$reader.ReadInt32()
        $reader.BaseStream.Position=$peOffset
        if($reader.ReadUInt32() -ne 0x4550){throw 'Ungueltiger PE-Header.'}
        $reader.BaseStream.Position=$peOffset+24+68
        if($reader.ReadUInt16() -ne 2){throw 'GUI-Build braucht eine Windows-GUI-EXE. Im .csproj OutputType WinExe verwenden.'}
    }finally{$reader.Dispose()}
    Write-Output ('Windows-GUI-EXE geprueft: '+[IO.Path]::GetFileName($exePath))
}
Get-ChildItem -LiteralPath $output -File | Select-Object Name,Length
