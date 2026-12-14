$ErrorActionPreference = 'Stop'
if ($env:USERNAME -ine 'WDAGUtilityAccount' -or
    $PSScriptRoot -ine 'C:\Bootstrap' -or !(Test-Path -LiteralPath 'C:\Control' -PathType Container)) {
    throw 'Die RAM-Überwachung startet nur im verbundenen Windows-Sandbox-Gast.'
}

$threshold = 81
$lastFlush = $null
$lastError = $null
$armed = $true
$report = 'C:\Control\memory-status.json'

while ($true) {
    $system = Get-CimInstance -ClassName Win32_OperatingSystem
    $total = [long]$system.TotalVisibleMemorySize
    $free = [long]$system.FreePhysicalMemory
    $percent = [Math]::Round(100 * ($total - $free) / $total, 1)
    if ($percent -lt 76) { $armed = $true }
    if ($percent -ge $threshold -and $armed) {
        $armed = $false
        try {
            if (-not ('AdisSandboxMemory' -as [type])) {
                Add-Type -TypeDefinition @'
using System;
using System.ComponentModel;
using System.Runtime.InteropServices;

public static class AdisSandboxMemory
{
    [StructLayout(LayoutKind.Sequential)]
    private struct Luid { public uint Low; public int High; }
    [StructLayout(LayoutKind.Sequential)]
    private struct TokenPrivileges { public uint Count; public Luid Id; public uint Attributes; }

    [DllImport("kernel32.dll")] private static extern IntPtr GetCurrentProcess();
    [DllImport("kernel32.dll")] private static extern bool CloseHandle(IntPtr handle);
    [DllImport("advapi32.dll", SetLastError=true)]
    private static extern bool OpenProcessToken(IntPtr process, uint access, out IntPtr token);
    [DllImport("advapi32.dll", CharSet=CharSet.Unicode, SetLastError=true)]
    private static extern bool LookupPrivilegeValue(string system, string name, out Luid id);
    [DllImport("advapi32.dll", SetLastError=true)]
    private static extern bool AdjustTokenPrivileges(IntPtr token, bool disable, ref TokenPrivileges privileges,
        int length, IntPtr previous, IntPtr returnedLength);
    [DllImport("kernel32.dll", SetLastError=true)]
    private static extern bool SetSystemFileCacheSize(UIntPtr min, UIntPtr max, uint flags);

    public static void ReclaimFileCache()
    {
        IntPtr token;
        if (!OpenProcessToken(GetCurrentProcess(), 0x28, out token)) Fail();
        try {
            Luid id;
            if (!LookupPrivilegeValue(null, "SeIncreaseQuotaPrivilege", out id)) Fail();
            var privilege = new TokenPrivileges { Count = 1, Id = id, Attributes = 2 };
            bool adjusted = AdjustTokenPrivileges(token, false, ref privilege, 0, IntPtr.Zero, IntPtr.Zero);
            int error = Marshal.GetLastWin32Error();
            if (!adjusted || error != 0) throw new Win32Exception(error);
            try {
                var flush = new UIntPtr(UIntPtr.Size == 8 ? ulong.MaxValue : uint.MaxValue);
                if (!SetSystemFileCacheSize(flush, flush, 0)) Fail();
            } finally {
                privilege.Attributes = 0;
                AdjustTokenPrivileges(token, false, ref privilege, 0, IntPtr.Zero, IntPtr.Zero);
            }
        } finally { CloseHandle(token); }
    }

    private static void Fail() { throw new Win32Exception(Marshal.GetLastWin32Error()); }
}
'@
            }
            [AdisSandboxMemory]::ReclaimFileCache()
            $lastFlush = [DateTime]::UtcNow.ToString('o')
            $lastError = $null
        } catch { $lastError = $_.Exception.GetBaseException().Message }
    }
    $sample = [ordered]@{
        pid = $PID
        measuredAt = [DateTime]::UtcNow.ToString('o')
        totalMiB = [Math]::Round($total / 1024)
        freeMiB = [Math]::Round($free / 1024)
        usedPercent = $percent
        reclaimAtPercent = $threshold
        lastReclaim = $lastFlush
        lastError = $lastError
    }
    [IO.File]::WriteAllText(($report + '.tmp'), ($sample | ConvertTo-Json -Compress))
    Move-Item -LiteralPath ($report + '.tmp') -Destination $report -Force
    Start-Sleep -Seconds 3
}
