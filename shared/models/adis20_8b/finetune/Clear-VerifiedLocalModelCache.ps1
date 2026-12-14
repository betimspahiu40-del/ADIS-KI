param([Parameter(Mandatory=$true)][string]$RunDirectory)
$ErrorActionPreference='Stop'
$run=(Resolve-Path -LiteralPath $RunDirectory).Path
$allowed=[IO.Path]::GetFullPath((Join-Path $env:LOCALAPPDATA 'AdisKiTraining'))+'\'
if(-not $run.StartsWith($allowed,[StringComparison]::OrdinalIgnoreCase)){throw 'Not an owned training cache.'}
$cache=(Resolve-Path -LiteralPath (Join-Path $run 'local-export-cache')).Path
$ancestor=$cache
while($ancestor.StartsWith($allowed.TrimEnd('\'),[StringComparison]::OrdinalIgnoreCase)){
    if(([IO.File]::GetAttributes('\\?\'+$ancestor) -band [IO.FileAttributes]::ReparsePoint) -ne 0){throw 'Training cache ancestry contains a reparse point.'}
    if($ancestor -ieq $allowed.TrimEnd('\')){break}
    $ancestor=[IO.Path]::GetDirectoryName($ancestor)
}
$project=(Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '..\..\..')).Path
$artifacts=Join-Path $project 'models\adis20_8b\artifacts\qwen-adapter-20261120'
$registration=Get-Content -LiteralPath (Join-Path $artifacts 'local-runtime.json') -Raw | ConvertFrom-Json
$native=Get-Content -LiteralPath (Join-Path $artifacts 'native-inference-results.json') -Raw | ConvertFrom-Json
if(-not ($registration.inferenceVerified -and $registration.visionVerified -and $registration.toolsVerified -and $native.allPassed) -or @($native.cases).Count -ne 6 -or @($native.cases | Where-Object {-not $_.passed}).Count){throw 'Native verification is incomplete; cache retained.'}
$manifest=Get-Content -LiteralPath (Join-Path $cache 'export_manifest.json') -Raw | ConvertFrom-Json
$ready=Get-Content -LiteralPath (Join-Path $cache 'pinned-base-ready.json') -Raw | ConvertFrom-Json
$merge=Get-Content -LiteralPath (Join-Path $cache 'merge-complete.json') -Raw | ConvertFrom-Json
if(-not $merge.all720SavedTensorsApplied -or $manifest.optimizerSteps -ne 256 -or -not $manifest.domainQualityGatePassed -or $ready.revision -ne $manifest.upstreamRevision){throw 'Training/export provenance is incomplete.'}
$files=[Collections.Generic.List[object]]::new()
function Add-OwnedCandidate([string]$Path,[long]$Bytes,[string]$Sha){
    $full=[IO.Path]::GetFullPath($Path)
    if(-not $full.StartsWith($cache+'\',[StringComparison]::OrdinalIgnoreCase) -or $Sha -notmatch '^[0-9a-f]{64}$'){throw 'Invalid cache scope or checksum.'}
    $files.Add([pscustomobject]@{Path=$full;Bytes=$Bytes;Sha=$Sha})
}
function Assert-RegularHash([string]$Path,[long]$Bytes,[string]$Sha){
    $extended='\\?\'+[IO.Path]::GetFullPath($Path)
    if(([IO.File]::GetAttributes($extended) -band ([IO.FileAttributes]::ReparsePoint -bor [IO.FileAttributes]::Directory)) -ne 0){throw 'Expected a regular file.'}
    $fileStream=[IO.File]::OpenRead($extended)
    try{
        if($Bytes -gt 0 -and $fileStream.Length -ne $Bytes){throw 'File size differs.'}
        $actualBytes=$fileStream.Length
        $hash=(Get-FileHash -InputStream $fileStream -Algorithm SHA256).Hash
        if($hash -ine $Sha){throw 'File SHA-256 differs; cache retained.'}
        return $actualBytes
    }finally{$fileStream.Dispose()}
}
foreach($entry in $manifest.ggufFiles){
    if([IO.Path]::GetFileName($entry.name) -cne $entry.name){throw 'Invalid GGUF name.'}
    $installed=Join-Path (Join-Path $artifacts 'gguf') $entry.name
    [void](Assert-RegularHash $installed $entry.bytes $entry.sha256)
    Add-OwnedCandidate (Join-Path (Join-Path $cache 'gguf') $entry.name) $entry.bytes $entry.sha256
}
$original=Get-Content -LiteralPath (Join-Path $cache 'original-shards-verification.json') -Raw | ConvertFrom-Json
if(@($original).Count -ne 4 -or @($merge.shards.PSObject.Properties).Count -ne 4){throw 'Unexpected original or merged shard count.'}
foreach($entry in $original){
    if($entry.name -notmatch '^model-\d{5}-of-\d{5}\.safetensors$'){throw 'Invalid original shard name.'}
    Add-OwnedCandidate (Join-Path $ready.path $entry.name) $entry.bytes $entry.sha256
}
foreach($entry in $merge.shards.PSObject.Properties){
    if($entry.Name -notmatch '^model-\d{5}-of-\d{5}\.safetensors$'){throw 'Invalid merged shard name.'}
    Add-OwnedCandidate (Join-Path (Join-Path $cache 'merged') $entry.Name) 0 $entry.Value.mergedSha256
}
$f16=Join-Path (Join-Path $cache 'gguf') 'ADIS-8B.F16.gguf'
$marker=Get-Content -LiteralPath ($f16+'.verified.json') -Raw | ConvertFrom-Json
Add-OwnedCandidate $f16 $marker.bytes $marker.sha256
if($files.Count -ne 11 -or @($files.Path | Select-Object -Unique).Count -ne 11){throw 'Unexpected or duplicate cache candidates.'}
foreach($entry in $files){
    $parent=[IO.Path]::GetDirectoryName($entry.Path)
    while($parent.StartsWith($cache,[StringComparison]::OrdinalIgnoreCase)){
        if(([IO.File]::GetAttributes('\\?\'+$parent) -band [IO.FileAttributes]::ReparsePoint) -ne 0){throw 'Cache path contains a reparse point.'}
        if($parent -ieq $cache){break}
        $parent=[IO.Path]::GetDirectoryName($parent)
    }
    $entry.Bytes=Assert-RegularHash $entry.Path $entry.Bytes $entry.Sha
}
$before=[long](Get-PSDrive C).Free
$removed=[long]0
foreach($entry in $files){
    Remove-Item -LiteralPath ('\\?\'+$entry.Path)
    if([IO.File]::Exists('\\?\'+$entry.Path)){throw 'Cache file was not removed.'}
    $removed+=$entry.Bytes
}
$after=[long](Get-PSDrive C).Free
$report=[ordered]@{status='verified-local-model-cache-cleared';filesRemoved=$files.Count;bytesRemoved=$removed;freeBytesBefore=$before;freeBytesAfter=$after;measuredFreeIncrease=$after-$before;installedModelPreserved=$true;trainedAdapterPreserved=$true;downloadsAndAppsPreserved=$true;cache=$cache}
$report | ConvertTo-Json -Depth 4 | Set-Content -LiteralPath (Join-Path $run 'cache-cleanup-result.json') -Encoding UTF8
$report | ConvertTo-Json -Depth 4
