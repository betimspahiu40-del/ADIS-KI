param([Parameter(Mandatory=$true)][string]$RunDirectory)
$ErrorActionPreference='Stop'
$run=(Resolve-Path -LiteralPath $RunDirectory).Path
$allowed=[IO.Path]::GetFullPath((Join-Path $env:LOCALAPPDATA 'AdisKiTraining'))+[IO.Path]::DirectorySeparatorChar
if(-not $run.StartsWith($allowed,[StringComparison]::OrdinalIgnoreCase)){throw 'Run is outside the owned training cache.'}
$cache=(Resolve-Path -LiteralPath (Join-Path $run 'model-transfer-cache')).Path
for($node=Get-Item -LiteralPath $cache;$null -ne $node -and $node.FullName.StartsWith($allowed,[StringComparison]::OrdinalIgnoreCase);$node=$node.Parent){
    if($node.Attributes -band [IO.FileAttributes]::ReparsePoint){throw 'Cache path contains a reparse point.'}
}
$project=(Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '..\..\..')).Path
$modelRoot=Join-Path $project 'models\adis20_8b\artifacts\qwen-adapter-20261120'
$registry=Get-Content -LiteralPath (Join-Path $modelRoot 'local-runtime.json') -Raw | ConvertFrom-Json
if(-not ($registry.inferenceVerified -and $registry.visionVerified -and $registry.toolsVerified)){throw 'Native model validation is not complete.'}
$manifest=Get-Content -LiteralPath (Join-Path $cache 'transfer-manifest.json') -Raw | ConvertFrom-Json
$candidates=[Collections.Generic.List[object]]::new()
foreach($model in $manifest.files){
    if([IO.Path]::GetFileName($model.name) -cne $model.name -or $model.sha256 -notmatch '^[0-9a-f]{64}$'){throw 'Invalid model transfer entry.'}
    $installed=Join-Path (Join-Path $modelRoot 'gguf') $model.name
    if((Get-FileHash -LiteralPath $installed -Algorithm SHA256).Hash -ine $model.sha256){throw 'Installed model copy differs; cache retained.'}
    $candidates.Add([pscustomobject]@{Path=(Join-Path $cache $model.name);Bytes=[long]$model.bytes;Sha=$model.sha256})
    foreach($part in $model.parts){
        if([IO.Path]::GetFileName($part.name) -cne $part.name -or $part.sha256 -notmatch '^[0-9a-f]{64}$'){throw 'Invalid transfer part.'}
        $candidates.Add([pscustomobject]@{Path=(Join-Path $cache $part.name);Bytes=[long]$part.bytes;Sha=$part.sha256})
    }
}
if($candidates.Count -eq 0 -or @($candidates.Path | Select-Object -Unique).Count -ne $candidates.Count){throw 'Missing or duplicate cache entries.'}
foreach($candidate in $candidates){
    $item=Get-Item -LiteralPath $candidate.Path
    if($item.PSIsContainer -or ($item.Attributes -band [IO.FileAttributes]::ReparsePoint) -or $item.Directory.FullName -ine $cache -or $item.Length -ne $candidate.Bytes){throw 'Cache file scope or size differs.'}
    if((Get-FileHash -LiteralPath $item.FullName -Algorithm SHA256).Hash -ine $candidate.Sha){throw 'Cache SHA-256 differs.'}
}
$before=[long](Get-PSDrive C).Free
$removed=[long]0
foreach($candidate in $candidates){
    Remove-Item -LiteralPath $candidate.Path
    if(Test-Path -LiteralPath $candidate.Path){throw 'Cache removal failed.'}
    $removed += $candidate.Bytes
}
$after=[long](Get-PSDrive C).Free
$report=[ordered]@{status='verified-transfer-cache-cleared';filesRemoved=$candidates.Count;bytesRemoved=$removed;freeBytesBefore=$before;freeBytesAfter=$after;measuredFreeIncrease=$after-$before;installedModelPreserved=$true;downloadsAndAppsPreserved=$true;cache=$cache}
$report | ConvertTo-Json -Depth 4 | Set-Content -LiteralPath (Join-Path $run 'cache-cleanup-result.json') -Encoding UTF8
$report | ConvertTo-Json -Depth 4
