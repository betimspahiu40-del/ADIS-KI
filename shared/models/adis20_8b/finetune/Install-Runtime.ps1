$ErrorActionPreference='Stop'
$ProgressPreference='SilentlyContinue'
$release='b12558'
$runtimeRoot=Join-Path $env:LOCALAPPDATA ('AdisKiModels\llama-'+$release+'-cuda12')
$assets=@(
 @{Name='llama-b12558-bin-win-cuda-12.4-x64.zip';Sha='91d66417510bbfc85636dec254218f8c3197729b52a3faac3298d268d24e3873'},
 @{Name='cudart-llama-bin-win-cuda-12.4-x64.zip';Sha='8c79a9b226de4b3cacfd1f83d24f962d0773be79f1e7b75c6af4ded7e32ae1d6'}
)
New-Item -ItemType Directory -Path $runtimeRoot -Force | Out-Null
foreach($asset in $assets){
 $zip=Join-Path $runtimeRoot $asset.Name
 $uri='https://github.com/ggml-org/llama.cpp/releases/download/'+$release+'/'+$asset.Name
 if(-not (Test-Path -LiteralPath $zip)){Invoke-WebRequest -Uri $uri -OutFile $zip}
 if((Get-FileHash -LiteralPath $zip -Algorithm SHA256).Hash.ToLowerInvariant() -ne $asset.Sha){throw 'Official release SHA-256 mismatch'}
 $archive=[IO.Compression.ZipFile]::OpenRead($zip)
 try{foreach($entry in $archive.Entries){$resolved=[IO.Path]::GetFullPath((Join-Path $runtimeRoot $entry.FullName));if(-not $resolved.StartsWith($runtimeRoot+[IO.Path]::DirectorySeparatorChar,[StringComparison]::OrdinalIgnoreCase)){throw 'Archive path escapes runtime folder'}}}finally{$archive.Dispose()}
 Expand-Archive -LiteralPath $zip -DestinationPath $runtimeRoot -Force
}
$server=Get-ChildItem -LiteralPath $runtimeRoot -Recurse -Filter llama-server.exe -File | Select-Object -First 1
if(-not $server){throw 'Official runtime did not include llama-server.exe'}
& $server.FullName --version
if($LASTEXITCODE){throw 'Native runtime verification failed'}
$manifest=@{source='Official ggml-org/llama.cpp GitHub release';release=$release;server=$server.FullName;serverSha256=(Get-FileHash -LiteralPath $server.FullName -Algorithm SHA256).Hash;assets=$assets;modelInstalled=$false}
$manifest|ConvertTo-Json -Depth 5|Set-Content -LiteralPath (Join-Path $runtimeRoot 'adis-runtime-provenance.json') -Encoding utf8
$manifest|ConvertTo-Json -Depth 5
