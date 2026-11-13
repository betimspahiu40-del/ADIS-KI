param([switch]$NoOpen,[switch]$NewPairing)
$ErrorActionPreference='Stop'
. (Join-Path $PSScriptRoot 'Common.ps1')
Protect-Data
$runtime=Read-Runtime
$health=Test-Backend $runtime
$base=if($health.localWebUrl){$health.localWebUrl}else{'https://localhost:'+$runtime.port}
$cachedPath=Join-Path $DataRoot 'web-launch.json'
if(-not $NewPairing -and (Test-Path -LiteralPath $cachedPath)){
 try{
  $cached=Get-Content -LiteralPath $cachedPath -Raw|ConvertFrom-Json
  if(([DateTimeOffset]$cached.expires -gt [DateTimeOffset]::UtcNow) -and ([Uri]$cached.url).GetLeftPart([UriPartial]::Authority) -eq $base){
   if(-not $NoOpen){Start-Process $cached.url}
   Write-Output 'Vorhandener privater Web-Start wiederverwendet.'
   return
  }
 }catch{}
}

$old=[Net.ServicePointManager]::ServerCertificateValidationCallback
try{
 [Net.ServicePointManager]::ServerCertificateValidationCallback=New-CertificateValidator $runtime.certificateThumbprint
 $request=[Net.HttpWebRequest]::Create('https://localhost:'+$runtime.port+'/api/v1/pairing/issue');$request.Method='POST';$request.ContentType='application/json';$request.ContentLength=2
 $request.Headers.Add('Authorization','Bearer '+(Get-Content -LiteralPath (Join-Path $DataRoot 'access.token') -Raw).Trim());$body=$request.GetRequestStream();$body.Write([Text.Encoding]::UTF8.GetBytes('{}'),0,2);$body.Dispose()
 $response=$request.GetResponse();try{$reader=New-Object IO.StreamReader($response.GetResponseStream());try{$grant=$reader.ReadToEnd()|ConvertFrom-Json}finally{$reader.Dispose()}}finally{$response.Dispose()}
}finally{[Net.ServicePointManager]::ServerCertificateValidationCallback=$old}
$base=if($health.localWebUrl){$health.localWebUrl}else{'https://localhost:'+$runtime.port}
$url=$base+'/#code='+$grant.code
@{url=$url;expires=$grant.expires;grantId=$grant.id}|ConvertTo-Json|Set-Content -LiteralPath (Join-Path $DataRoot 'web-launch.json') -Encoding UTF8
if(-not $NoOpen){Start-Process $url}
Write-Output 'Privater Web-Start eingerichtet. Der Kopplungscode bleibt in der lokalen Verbindungsdatei.'
