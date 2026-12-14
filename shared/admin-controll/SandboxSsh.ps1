param(
    [Parameter(Mandatory)][ValidatePattern('^[a-f0-9]{32}$')][string]$Job,
    [Parameter(Mandatory)][ValidateSet('cmd','powershell')][string]$Shell
)

$ErrorActionPreference = 'Stop'
$guestJob = "C:\Control\ssh-$Job"
$systemProfile = Join-Path $env:SystemRoot 'System32\config\systemprofile'
$private = Join-Path $systemProfile "AdisSsh-$Job"
$tools = 'C:\Bootstrap\openssh-10.4\OpenSSH-Win64'
$daemon = $null
$client = $null
$exitCode = 1
$output = ''
$ownedDirectory = $false

function Protect-KeyFile([string]$Path, [switch]$Administrators) {
    $rules = @('/inheritance:r', '/grant:r', '*S-1-5-18:(F)')
    if ($Administrators) { $rules += '*S-1-5-32-544:(F)' }
    & icacls.exe $Path @rules | Out-Null
    if ($LASTEXITCODE) { throw 'SSH-Schlüsselrechte konnten nicht gesetzt werden.' }
}

try {
    if (![Security.Principal.WindowsIdentity]::GetCurrent().IsSystem -or $PSScriptRoot -ine 'C:\Bootstrap' -or
        !(Test-Path -LiteralPath $guestJob -PathType Container)) {
        throw 'SSH braucht die verbundene Windows Sandbox.'
    }
    if ($Shell -eq 'cmd') {
        $command = "cmd.exe /D /C $guestJob\script.cmd"
    } else {
        $command = "powershell.exe -NoProfile -NonInteractive -ExecutionPolicy Bypass -File $guestJob\script.ps1"
    }
    New-Item -ItemType Directory -Path $private | Out-Null
    $ownedDirectory = $true
    foreach ($name in @('host', 'client')) {
        $path = Join-Path $private $name
        $generate = Start-Process -FilePath (Join-Path $tools 'ssh-keygen.exe') -ArgumentList "-q -t ed25519 -N `"`" -f `"$path`"" -WindowStyle Hidden -PassThru
        try {
            [void]$generate.Handle
            if (!$generate.WaitForExit(10000)) { if (!$generate.HasExited) { $generate.Kill() }; throw 'SSH-Schlüsselgenerierung dauerte zu lange.' }
            if ($generate.ExitCode -ne 0) { throw 'SSH-Schlüssel konnten nicht generiert werden.' }
        } finally { $generate.Dispose() }
        Protect-KeyFile $path
    }
    $key = (Get-Content -LiteralPath (Join-Path $private 'client.pub') -Raw).Trim()
    $auth = Join-Path $private 'authorized_keys'
    [IO.File]::WriteAllText($auth, "restrict $key`n")
    Protect-KeyFile $auth -Administrators

    $reservation = [Net.Sockets.TcpListener]::new([Net.IPAddress]::Loopback, 0)
    try { $reservation.Start(); $port = $reservation.LocalEndpoint.Port }
    finally { $reservation.Stop() }
    $homeForSsh = $private.Replace('\', '/')
    $config = Join-Path $private 'sshd_config'
    @("Port $port", 'ListenAddress 127.0.0.1', "HostKey $homeForSsh/host", "PidFile $homeForSsh/sshd.pid",
        "AuthorizedKeysFile $homeForSsh/authorized_keys", 'AllowUsers wdagutilityaccount', 'AuthenticationMethods publickey',
        'PasswordAuthentication no', 'KbdInteractiveAuthentication no', 'PermitEmptyPasswords no',
        'DisableForwarding yes', 'PermitTTY no') | Set-Content -LiteralPath $config -Encoding Ascii

    $log = Join-Path $private 'daemon.err'
    $daemon = Start-Process -FilePath (Join-Path $tools 'sshd.exe') -ArgumentList @('-D','-e','-f',"`"$config`"") -WindowStyle Hidden -PassThru -RedirectStandardError $log -RedirectStandardOutput (Join-Path $private 'daemon.out')
    [void]$daemon.Handle
    for ($i=0; $i -lt 20; $i++) {
        Start-Sleep -Milliseconds 300
        if ($daemon.HasExited) { throw "OpenSSH-Start fehlgeschlagen. $(Get-Content -LiteralPath $log -Raw)" }
        if (Select-String -Quiet -SimpleMatch "Server listening on 127.0.0.1 port $port." -LiteralPath $log) { break }
    }
    if ($i -eq 20) { throw 'OpenSSH hat den lokalen Listener nicht bestätigt.' }

    $known = Join-Path $private 'known_hosts'
    $publicHost = (Get-Content -LiteralPath (Join-Path $private 'host.pub') -Raw).Trim()
    [IO.File]::WriteAllText($known, "[127.0.0.1]:$port $publicHost`n")
    $sshOptions = @('-F','none','-o','BatchMode=yes','-o','ConnectTimeout=6','-o','StrictHostKeyChecking=yes',
        '-o',"UserKnownHostsFile=`"$known`"",'-o','IdentitiesOnly=yes','-i',("`""+(Join-Path $private 'client')+"`""),
        '-p',[string]$port,'-l','wdagutilityaccount','127.0.0.1',$command)
    $stdout = Join-Path $private 'client.out'
    $stderr = Join-Path $private 'client.err'
    $client = Start-Process -FilePath (Join-Path $tools 'ssh.exe') -ArgumentList $sshOptions -WindowStyle Hidden -PassThru -RedirectStandardOutput $stdout -RedirectStandardError $stderr
    [void]$client.Handle
    $stop = [Diagnostics.Stopwatch]::StartNew()
    while (!$client.WaitForExit(250)) {
        if ($stop.Elapsed.TotalSeconds -ge 180) { throw 'SSH-Befehl lief länger als drei Minuten.' }
        if ((Get-Item -LiteralPath $stdout).Length + (Get-Item -LiteralPath $stderr).Length -gt 1048576) {
            throw 'SSH-Ausgabe überschreitet 1 MiB.'
        }
    }
    $exitCode = $client.ExitCode
    $output = ([string](Get-Content -LiteralPath $stdout -Raw -Encoding UTF8) +
        [string](Get-Content -LiteralPath $stderr -Raw -Encoding UTF8)).Trim()
} catch {
    $exitCode = 1
    $output = $_.Exception.Message
} finally {
    foreach ($process in @($client, $daemon)) {
        if ($process) {
            if (!$process.HasExited) { $process.Kill(); [void]$process.WaitForExit(1000) }
            $process.Dispose()
        }
    }
    if ($ownedDirectory) {
        foreach ($name in @('host','host.pub','client','client.pub','authorized_keys','sshd_config','sshd.pid','known_hosts','daemon.err','daemon.out','client.out','client.err')) {
            Remove-Item -LiteralPath (Join-Path $private $name) -Force -ErrorAction SilentlyContinue
        }
        Remove-Item -LiteralPath $private -ErrorAction SilentlyContinue
    }
}
if ($output.Length -gt 30000) { $output = $output.Substring($output.Length - 30000) }
[IO.File]::WriteAllText((Join-Path $guestJob 'result.json'), (@{ exitCode = $exitCode; output = $output } | ConvertTo-Json -Compress))
