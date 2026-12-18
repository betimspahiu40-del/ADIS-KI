namespace Adis.AdminControll;

internal sealed class SandboxScreenForm : Form
{
    private const int FrameTimeoutMs = 5000;
    private readonly string channel;
    private readonly PictureBox screen = new() { Dock = DockStyle.Fill, SizeMode = PictureBoxSizeMode.Zoom, BackColor = Color.FromArgb(17, 24, 35) };
    private readonly CheckBox inputEnabled = new() { Text = Ui.T("Sandbox bedienen"), AutoSize = true, Padding = new Padding(6), Enabled = false };
    private readonly TextBox keyboard = new() { Width = 260, PlaceholderText = Ui.T("Text an das Sandbox-Fenster senden") };
    private readonly Label status = new() { Dock = DockStyle.Top, Height = 32, AutoEllipsis = true, Padding = new Padding(8, 6, 8, 5), Text = Ui.T("Warte auf das erste Sandbox-Bild …") };
    private readonly System.Windows.Forms.Timer frames = new() { Interval = 190 };
    private long frameNumber = -1;
    private long nextHeartbeat;
    private long lastFrameAt = Environment.TickCount64;

    public SandboxScreenForm(string channel)
    {
        this.channel = channel;
        Text = Ui.T("Admin Controll · Sandbox-Livebild");
        Width = 1060;
        Height = 720;
        MinimumSize = new Size(620, 420);
        StartPosition = FormStartPosition.CenterParent;
        Font = new Font("Segoe UI", 10);
        var actions = new FlowLayoutPanel { Dock = DockStyle.Top, AutoSize = true, WrapContents = true, Padding = new Padding(8) };
        var insert = new Button { AutoSize = true, Text = Ui.T("Text senden"), Enabled = false };
        var enter = new Button { AutoSize = true, Text = "Enter", Enabled = false };
        var escape = new Button { AutoSize = true, Text = "Esc", Enabled = false };
        keyboard.Enabled = false;
        inputEnabled.CheckedChanged += (_, _) =>
        {
            insert.Enabled = enter.Enabled = escape.Enabled = keyboard.Enabled = inputEnabled.Checked;
            screen.Cursor = inputEnabled.Checked ? Cursors.Cross : Cursors.Default;
        };
        insert.Click += (_, _) =>
        {
            if (keyboard.Text.Length == 0) return;
            Send(new { kind = "text", text = keyboard.Text });
            keyboard.Clear();
        };
        enter.Click += (_, _) => Send(new { kind = "key", key = 13 });
        escape.Click += (_, _) => Send(new { kind = "key", key = 27 });
        screen.MouseClick += ScreenClick;
        actions.Controls.AddRange([inputEnabled, keyboard, insert, enter, escape]);
        Controls.Add(screen);
        Controls.Add(status);
        Controls.Add(actions);
        frames.Tick += (_, _) => ReadLatestFrame();
        Shown += (_, _) => frames.Start();
        FormClosed += (_, _) =>
        {
            frames.Dispose();
            screen.Image?.Dispose();
            screen.Image = null;
        };
    }

    private void ReadLatestFrame()
    {
        try
        {
            long now = Environment.TickCount64;
            if (now >= nextHeartbeat)
            {
                File.SetLastWriteTimeUtc(Path.Combine(channel, "view.pulse"), DateTime.UtcNow);
                nextHeartbeat = now + 3000;
            }
            string state = Path.Combine(channel, "screen.error");
            if (File.Exists(state))
            {
                var error = new FileInfo(state);
                DisconnectInput();
                if (error.Length <= 32000) status.Text = ReadSharedText(state);
                frames.Stop();
                return;
            }
            if (now - lastFrameAt >= FrameTimeoutMs)
            {
                DisconnectInput();
                status.Text = frameNumber < 0
                    ? Ui.T("Die Sandbox liefert noch kein Bild …")
                    : Ui.T("Livebild unterbrochen · Warte auf die Sandbox …");
            }
            string pointer = Path.Combine(channel, "frame");
            bool inputUnavailable = File.Exists(Path.Combine(channel, "input-unavailable"));
            if (inputUnavailable) DisconnectInput();
            if (!File.Exists(pointer) || !long.TryParse(ReadSharedText(pointer), out long next) || next <= frameNumber) return;
            string jpeg = Path.Combine(channel, $"image-{next % 3}.jpg");
            using var input = new FileStream(jpeg, FileMode.Open, FileAccess.Read, FileShare.ReadWrite | FileShare.Delete);
            if (input.Length <= 4 || input.Length > 4_000_000) return;
            using var nextImage = Image.FromStream(input);
            var previous = screen.Image;
            screen.Image = new Bitmap(nextImage);
            previous?.Dispose();
            frameNumber = next;
            lastFrameAt = now;
            inputEnabled.Enabled = !inputUnavailable;
            string acknowledgement = Path.Combine(channel, "input-result");
            string inputStatus = File.Exists(acknowledgement) && new FileInfo(acknowledgement).Length <= 32000
                ? " · " + ReadSharedText(acknowledgement)
                : "";
            status.Text = inputUnavailable ? Ui.T("Windows Sandbox · Livebild verfügbar. Eingaben gesperrt.") : Ui.T("Windows Sandbox · Live") + inputStatus;
        }
        catch (IOException) { /* A new frame may replace the old one while it is being read. */ }
        catch (ArgumentException) { /* The next complete JPEG supersedes an incomplete frame. */ }
    }

    private static string ReadSharedText(string path)
    {
        using var file = new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.ReadWrite | FileShare.Delete);
        using var reader = new StreamReader(file);
        return reader.ReadToEnd();
    }

    private void DisconnectInput()
    {
        inputEnabled.Checked = false;
        inputEnabled.Enabled = false;
    }

    private void ScreenClick(object? sender, MouseEventArgs click)
    {
        if (!inputEnabled.Checked || screen.Image is null || click.Button is not (MouseButtons.Left or MouseButtons.Right)) return;
        double scale = Math.Min((double)screen.Width / screen.Image.Width, (double)screen.Height / screen.Image.Height);
        double width = screen.Image.Width * scale, height = screen.Image.Height * scale;
        double x = (click.X - (screen.Width - width) / 2) / width;
        double y = (click.Y - (screen.Height - height) / 2) / height;
        if (x >= 0 && x < 1 && y >= 0 && y < 1)
            Send(new { kind = "click", x, y, right = click.Button == MouseButtons.Right });
    }

    private void Send(object action)
    {
        if (!inputEnabled.Checked || frameNumber < 0 || Environment.TickCount64 - lastFrameAt >= FrameTimeoutMs) return;
        try
        {
            string path = Path.Combine(channel, $"input-{Guid.NewGuid():N}");
            File.WriteAllText(path + ".tmp", System.Text.Json.JsonSerializer.Serialize(action));
            File.Move(path + ".tmp", path + ".request");
        }
        catch (IOException error) { status.Text = error.Message; }
    }
}
