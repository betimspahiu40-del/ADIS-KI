param([Parameter(Mandatory=$true)][string]$Project,[string]$Name='')
$ErrorActionPreference='Stop'
$root=[IO.Path]::GetFullPath($Project).TrimEnd('\')
if(-not $root.StartsWith('C:\job\',[StringComparison]::OrdinalIgnoreCase)){throw 'Quellprojekt muss unter C:\job liegen.'}
Add-Type -AssemblyName System.IO.Compression.FileSystem
Add-Type -AssemblyName System.IO.Compression
$stem=([IO.Path]::GetFileName($root) -replace '[^A-Za-z0-9_-]','_')
if($Name -and $Name -notmatch '^[A-Za-z0-9][A-Za-z0-9_-]{0,79}$'){throw 'Ungueltiger ZIP-Dateiname.'}
if(-not $Name){$Name='source-'+$stem+'-'+[Guid]::NewGuid().ToString('N').Substring(0,8)}
$archive=Join-Path 'C:\job\output' ($Name+'.zip')
$stream=[IO.File]::Open($archive,[IO.FileMode]::CreateNew)
$zip=New-Object IO.Compression.ZipArchive($stream,[IO.Compression.ZipArchiveMode]::Create)
try{
    $stack=New-Object 'Collections.Generic.Stack[string]';$stack.Push($root);$total=0L
    while($stack.Count -gt 0){$directory=$stack.Pop();foreach($entry in Get-ChildItem -LiteralPath $directory -Force){
        if($entry.Attributes -band [IO.FileAttributes]::ReparsePoint){continue}
        if($entry.PSIsContainer){if($entry.Name -notin @('build','build-adis','.gradle','.git','output','node_modules','__pycache__')){$stack.Push($entry.FullName)};continue}
        $total+=$entry.Length;if($total -gt 920MB){throw 'Quellprojekt-ZIP übersteigt 920 MiB; Projekt bleibt im Auftrag erhalten.'}
        $relative=$entry.FullName.Substring($root.Length+1).Replace('\','/')
        [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip,$entry.FullName,$relative,[IO.Compression.CompressionLevel]::Fastest) | Out-Null
    }}
}finally{$zip.Dispose();$stream.Dispose()}
Write-Output ('Quellprojekt gespeichert: '+$archive)
