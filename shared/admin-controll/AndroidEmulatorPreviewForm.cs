using System.Buffers.Binary;
using System.Diagnostics;
using System.Reflection;
using System.Text;

namespace Adis.AdminControll;

internal sealed class AndroidEmulatorPreviewForm : Form
{
    private const int MaxFrameBytes = 4_000_000;
    private static readonly TimeSpan FrameTimeout = TimeSpan.FromSeconds(25);
    private readonly CancellationTokenSource stop = new();
    private readonly PictureBox screen = new()
    {
        Dock = DockStyle.Fill,
        SizeMode = PictureBoxSizeMode.Zoom,
        BackColor = Color.FromArgb(12, 20, 32),
        AccessibleName = Ui.T("Android-Livebild")
    };
    private readonly Label status = new()
    {
        Dock = DockStyle.Bottom,
        Height = 34,
        Padding = new Padding(12, 8, 12, 0),
        AutoEllipsis = true,
        Text = Ui.T("Verbinde mit dem Android-Testemulator …")
    };

    public AndroidEmulatorPreviewForm()
    {
        Text = Ui.T("Admin Controll · Android-Emulator live");
        ClientSize = new Size(480, 740);
        MinimumSize = new Size(340, 420);
        StartPosition = FormStartPosition.CenterParent;
        Font = new Font("Segoe UI", 10);
        BackColor = Color.FromArgb(20, 28, 40);
        ForeColor = Color.FromArgb(231, 238, 246);
        Controls.Add(screen);
        Controls.Add(status);
        Shown += async (_, _) => await ShowFrames();
        FormClosed += (_, _) =>
        {
            stop.Cancel();
            stop.Dispose();
            screen.Image?.Dispose();
            screen.Image = null;
        };
    }

    private async Task ShowFrames()
    {
        CancellationToken token = stop.Token;
        try
        {
            using var worker = StartCapture();
            Task<string> errors = worker.StandardError.ReadToEndAsync();
            Stream frames = worker.StandardOutput.BaseStream;
            byte[] length = new byte[4];
            try
            {
                while (!token.IsCancellationRequested)
                {
                    using var frameDeadline = CancellationTokenSource.CreateLinkedTokenSource(token);
                    frameDeadline.CancelAfter(FrameTimeout);
                    await frames.ReadExactlyAsync(length, frameDeadline.Token);
                    int count = BinaryPrimitives.ReadInt32LittleEndian(length);
                    if (count < 24 || count > MaxFrameBytes)
                        throw new InvalidDataException(Ui.T("Ungültige Bildgröße vom Android-Testemulator."));
                    byte[] png = new byte[count];
                    await frames.ReadExactlyAsync(png, frameDeadline.Token);
                    if (token.IsCancellationRequested) return;
                    SetFrame(png);
                }
            }
            catch (EndOfStreamException)
            {
                var detail = (await errors.WaitAsync(TimeSpan.FromSeconds(2), token)).Trim().Replace("\0", "");
                status.Text = detail.Length is > 0 and <= 240 ? detail : Ui.T("Die Live-Verbindung wurde beendet.");
            }
            finally
            {
                if (!worker.HasExited)
                {
                    try { worker.Kill(entireProcessTree: true); }
                    catch (InvalidOperationException) { }
                    catch (System.ComponentModel.Win32Exception) when (worker.HasExited) { }
                }
            }
        }
        catch (Exception error)
        {
            if (token.IsCancellationRequested) return;
            status.Text = error switch
            {
                OperationCanceledException => Ui.T("Zeitüberschreitung beim Android-Livebild."),
                System.ComponentModel.Win32Exception => Ui.T("Die lokale WSL-Verbindung konnte nicht gestartet werden."),
                _ => error.Message
            };
        }
    }

    private void SetFrame(byte[] png)
    {
        ReadOnlySpan<byte> header = png;
        uint width = BinaryPrimitives.ReadUInt32BigEndian(header[16..20]);
        uint height = BinaryPrimitives.ReadUInt32BigEndian(header[20..24]);
        if (!header[..8].SequenceEqual(new byte[] { 137, 80, 78, 71, 13, 10, 26, 10 }) ||
            !header[12..16].SequenceEqual("IHDR"u8) || width is 0 or > 4096 || height is 0 or > 4096)
            throw new InvalidDataException(Ui.T("Ungültiges Bild vom Android-Testemulator."));
        using var buffer = new MemoryStream(png, writable: false);
        using var image = Image.FromStream(buffer, false, true);
        var old = screen.Image;
        screen.Image = new Bitmap(image);
        old?.Dispose();
        status.Text = $"Android-Testemulator · Livebild {DateTime.Now:HH:mm:ss}";
    }

    private static Process StartCapture()
    {
        using var script = Assembly.GetExecutingAssembly().GetManifestResourceStream("Adis.AdminControll.AndroidEmulatorPreview.py")
            ?? throw new InvalidOperationException(Ui.T("Die Android-Livebild-Komponente fehlt."));
        using var reader = new StreamReader(script, Encoding.UTF8);
        // Using a single base64 argument preserves newlines and quotes across Windows and WSL.
        string payload = Convert.ToBase64String(Encoding.UTF8.GetBytes(reader.ReadToEnd()));
        var info = new ProcessStartInfo(Path.Combine(Environment.SystemDirectory, "wsl.exe"))
        {
            UseShellExecute = false,
            CreateNoWindow = true,
            RedirectStandardOutput = true,
            RedirectStandardError = true,
            StandardErrorEncoding = Encoding.UTF8
        };
        foreach (var argument in new[]
        {
            "--distribution", "Ubuntu", "--user", "root", "--exec", "/usr/bin/python3", "-I", "-u", "-c",
            "import base64,sys;exec(compile(base64.b64decode(sys.argv[1]),'AndroidEmulatorPreview.py','exec'))", payload
        }) info.ArgumentList.Add(argument);
        return Process.Start(info) ?? throw new InvalidOperationException(Ui.T("WSL lieferte keinen Prozess für das Android-Livebild."));
    }
}
