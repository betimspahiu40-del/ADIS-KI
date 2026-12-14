$ErrorActionPreference = 'Stop'
$directory = $PSScriptRoot

try {
    Add-Type -AssemblyName System.Drawing,System.Windows.Forms
    $allowInput = $true
    try {
        Add-Type -TypeDefinition @'
using System;
using System.Runtime.InteropServices;
public static class AdisGuestInput {
    [DllImport("user32.dll")] public static extern bool SetCursorPos(int x, int y);
    [DllImport("user32.dll")] public static extern IntPtr SetThreadDpiAwarenessContext(IntPtr context);
    [DllImport("user32.dll")] private static extern uint SendInput(uint count, Input[] input, int size);
    [StructLayout(LayoutKind.Sequential)] private struct Input { public uint Type; public Data InputData; }
    [StructLayout(LayoutKind.Explicit)] private struct Data {
        [FieldOffset(0)] public Mouse MouseData;
        [FieldOffset(0)] public Keyboard KeyboardData;
    }
    [StructLayout(LayoutKind.Sequential)] private struct Mouse {
        public int X, Y;
        public uint Data, Flags, Time;
        public UIntPtr Extra;
    }
    [StructLayout(LayoutKind.Sequential)] private struct Keyboard {
        public ushort Key, Scan;
        public uint Flags, Time;
        public UIntPtr Extra;
    }
    public static bool Click(int x, int y, bool right) {
        if (!SetCursorPos(x, y)) return false;
        uint down = right ? 8u : 2u;
        var pair = new[] {
            new Input { InputData = new Data { MouseData = new Mouse { Flags = down } } },
            new Input { InputData = new Data { MouseData = new Mouse { Flags = down * 2 } } }
        };
        return SendInput((uint)pair.Length, pair, Marshal.SizeOf(typeof(Input))) == pair.Length;
    }
    public static bool Key(ushort key, ushort scan, uint flags) {
        var pair = new[] {
            new Input { Type = 1, InputData = new Data { KeyboardData = new Keyboard { Key = key, Scan = scan, Flags = flags } } },
            new Input { Type = 1, InputData = new Data { KeyboardData = new Keyboard { Key = key, Scan = scan, Flags = flags | 2 } } }
        };
        return SendInput((uint)pair.Length, pair, Marshal.SizeOf(typeof(Input))) == pair.Length;
    }
}
'@
    } catch {
        $allowInput = $false
        [IO.File]::WriteAllText((Join-Path $directory 'input-unavailable'), $_.Exception.Message)
    }
    if ($allowInput) { [void][AdisGuestInput]::SetThreadDpiAwarenessContext([IntPtr]::new(-4)) }
    $number = 0L
    $bounds = [System.Windows.Forms.Screen]::PrimaryScreen.Bounds
    $scale = [Math]::Min(1.0, 1100.0 / $bounds.Width)
    $bitmap = [System.Drawing.Bitmap]::new($bounds.Width, $bounds.Height)
    $drawing = [System.Drawing.Graphics]::FromImage($bitmap)
    $framePath = Join-Path $directory 'frame'
    $stopPath = Join-Path $directory 'stop'
    $pulse = Join-Path $directory 'view.pulse'
    try {
        while (!(Test-Path -LiteralPath $stopPath) -and ([DateTime]::UtcNow - [IO.File]::GetLastWriteTimeUtc($pulse)).TotalSeconds -lt 60) {
            foreach ($request in Get-ChildItem -LiteralPath $directory -Filter 'input-*.request' -File | Sort-Object CreationTimeUtc) {
                try {
                    if ($request.Name -notmatch '^input-[a-f0-9]{32}\.request$' -or $request.Length -gt 16384) { continue }
                    if (([DateTime]::UtcNow - $request.LastWriteTimeUtc).TotalSeconds -ge 5) { continue }
                    $action = Get-Content -LiteralPath $request.FullName -Raw -Encoding UTF8 | ConvertFrom-Json
                    if (!$allowInput) { continue }
                    switch ($action.kind) {
                        'click' {
                            if ($action.x -lt 0 -or $action.x -ge 1 -or $action.y -lt 0 -or $action.y -ge 1) { break }
                            $x = $bounds.X + [int][Math]::Floor($bounds.Width * [double]$action.x)
                            $y = $bounds.Y + [int][Math]::Floor($bounds.Height * [double]$action.y)
                            $sent = [AdisGuestInput]::Click($x, $y, [bool]$action.right)
                            [IO.File]::WriteAllText((Join-Path $directory 'input-result'), $(if ($sent) { 'Mausklick gesendet' } else { 'Mausklick wurde vom Gast abgewiesen' }))
                        }
                        'text' {
                            $text = [string]$action.text
                            if ($text.Length -le 4000) {
                                $sent = $true
                                foreach ($character in $text.ToCharArray()) {
                                    if (![AdisGuestInput]::Key(0, [System.UInt16][char]$character, 4)) { $sent = $false; break }
                                }
                                [IO.File]::WriteAllText((Join-Path $directory 'input-result'), $(if ($sent) { 'Text gesendet' } else { 'Texteingabe wurde vom Gast abgewiesen' }))
                            }
                        }
                        'key' {
                            if ($action.key -in @(13, 27)) {
                                $sent = [AdisGuestInput]::Key([System.UInt16]$action.key, 0, 0)
                                [IO.File]::WriteAllText((Join-Path $directory 'input-result'), $(if ($sent) { 'Taste gesendet' } else { 'Taste wurde vom Gast abgewiesen' }))
                            }
                        }
                    }
                } catch {
                    [IO.File]::WriteAllText((Join-Path $directory 'input-result'), "Eingabe fehlgeschlagen: $($_.Exception.Message)")
                } finally {
                    if ($request.Name -match '^input-[a-f0-9]{32}\.request$') { Remove-Item -LiteralPath $request.FullName }
                }
            }
            $drawing.CopyFromScreen($bounds.Location, [System.Drawing.Point]::Empty, $bounds.Size)
            $preview = [System.Drawing.Bitmap]::new($bitmap, [int]($scale * $bounds.Width), [int]($scale * $bounds.Height))
            try {
                $imagePath = Join-Path $directory ("image-" + ($number % 3) + ".jpg")
                $imageFile = [IO.File]::Open($imagePath, [IO.FileMode]::Create, [IO.FileAccess]::Write, [IO.FileShare]::ReadWrite)
                try { $preview.Save($imageFile, [System.Drawing.Imaging.ImageFormat]::Jpeg) }
                finally { $imageFile.Dispose() }
                [IO.File]::WriteAllText($framePath, [string]$number)
                $number++
            } catch [IO.IOException] {
                # Another reader may still hold the previous image. Capture again.
            } finally { $preview.Dispose() }
            Start-Sleep -Milliseconds 180
        }
    } finally { $drawing.Dispose(); $bitmap.Dispose() }
} catch {
    [IO.File]::WriteAllText((Join-Path $directory 'screen.error'), $_.Exception.Message)
}
