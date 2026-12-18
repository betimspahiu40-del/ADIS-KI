using System.Diagnostics;
using System.Reflection;
using System.Runtime.InteropServices;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.RegularExpressions;
using System.Xml.Linq;

namespace Adis.AdminControll;

internal static class Program
{
    [STAThread]
    private static void Main()
    {
        ApplicationConfiguration.Initialize();
        Application.Run(new ControlWindow());
    }
}

internal sealed partial class ControlWindow : Form
{
    private const string ContainerImage = "adis-sandbox:ltsc2022";
    private const string ContainerName = "adis-admin-controll";
    private const string OwnerLabel = "de.adis.admin-controll";
    private const int WindowsSandboxMemoryMiB = 8704;
    private static readonly string Sessions = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "AdisAdminControll");
    private static readonly string ContainerInbox = Path.Combine(Sessions, "container-inbox");
    private static readonly string ToolchainProfile = Path.Combine(Sessions, "container-toolchain.json");
    private readonly ComboBox target = new() { DropDownStyle = ComboBoxStyle.DropDownList, Width = 205 };
    private readonly Label status = new() { AutoSize = true, Padding = new Padding(0, 7, 0, 8) };
    private readonly TextBox command = new() { Multiline = true, Dock = DockStyle.Fill, ScrollBars = ScrollBars.Vertical };
    private readonly TextBox output = new() { Multiline = true, ReadOnly = true, Dock = DockStyle.Fill, ScrollBars = ScrollBars.Vertical };
    private readonly FlowLayoutPanel controls = new() { Dock = DockStyle.Fill, AutoSize = true, WrapContents = true };
    private readonly System.Windows.Forms.Timer connectionTimer = new() { Interval = 5000 };
    private AndroidEmulatorPreviewForm? emulatorPreview;
    private bool busy;
    private bool checkingConnections;

    public ControlWindow()
    {
        Text = "Admin Controll";
        Width = 880;
        Height = 580;
        MinimumSize = new Size(620, 480);
        StartPosition = FormStartPosition.CenterScreen;
        Font = new Font("Segoe UI", 10);
        BackColor = Color.FromArgb(20, 28, 40);
        ForeColor = Color.FromArgb(231, 238, 246);
        command.Font = output.Font = new Font("Consolas", 11);
        output.BackColor = Color.FromArgb(12, 20, 32);
        output.ForeColor = ForeColor;
        command.BackColor = Color.FromArgb(34, 46, 63);
        command.ForeColor = ForeColor;
        command.PlaceholderText = Ui.T("Befehl für die ausgewählte Umgebung");
        target.Items.AddRange(["Windows Sandbox", Ui.T("Docker-Container")]);
        target.SelectedIndex = 0;
        controls.Controls.Add(target);
        AddButton(Ui.T("Verbinden"), async () => { if (IsContainer) await ConnectContainer(); else await OpenSandbox(); await RefreshStatus(); });
        AddButton(Ui.T("Bildschirmfreigabe"), OpenSandboxScreen);
        AddButton(Ui.T("Android-Emulator live"), OpenAndroidEmulatorPreview);
        AddButton(Ui.T("Sandbox-Fenster"), () => { ShowSandbox(); return Task.CompletedTask; });
        AddButton(Ui.T("Android Studio in Sandbox"), () => SendSandbox("studio", ""));
        AddButton("Web", OpenWeb);
        AddButton(Ui.T("EXE auswählen und installieren"), Install);
        AddButton(Ui.T("KI-Werkzeuge übernehmen"), PublishContainerToolchain);
        AddButton(Ui.T("KI-Werkzeuge zurücksetzen"), ResetContainerToolchain);
        AddButton("CMD Control", () => Execute("cmd"));
        AddButton("PowerShell Control", () => Execute("powershell"));
        AddButton(Ui.T("Status aktualisieren"), RefreshStatus);
        var layout = new TableLayoutPanel { Dock = DockStyle.Fill, Padding = new Padding(18), ColumnCount = 1, RowCount = 5 };
        layout.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        layout.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        layout.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        layout.RowStyles.Add(new RowStyle(SizeType.Absolute, 100));
        layout.RowStyles.Add(new RowStyle(SizeType.Percent, 100));
        layout.Controls.Add(new Label { Text = "Admin Controll", AutoSize = true, Font = new Font("Segoe UI", 24, FontStyle.Bold) });
        layout.Controls.Add(controls);
        layout.Controls.Add(status);
        layout.Controls.Add(command);
        layout.Controls.Add(output);
        Controls.Add(layout);
        Shown += async (_, _) =>
        {
            await Guard(ConnectOnOpen);
            if (!IsDisposed) connectionTimer.Start();
        };
        connectionTimer.Tick += async (_, _) => { if (!busy) await RefreshStatus(); };
        FormClosed += (_, _) => connectionTimer.Dispose();
    }

    private bool IsContainer => target.SelectedIndex == 1;

    private void AddButton(string label, Func<Task> action)
    {
        var button = new Button { Text = label, AutoSize = true, Height = 34, FlatStyle = FlatStyle.Flat };
        button.BackColor = Color.FromArgb(40, 59, 78);
        button.FlatAppearance.BorderColor = Color.FromArgb(79, 111, 130);
        button.Click += async (_, _) => await Guard(action);
        controls.Controls.Add(button);
    }

    private async Task Guard(Func<Task> action)
    {
        if (busy) return;
        busy = true;
        controls.Enabled = false;
        try { await action(); }
        catch (Exception error) { WriteOutput(error.Message); }
        finally { if (!IsDisposed) controls.Enabled = true; busy = false; }
    }

    private void WriteOutput(string value)
    {
        if (IsDisposed) return;
        output.Text = value;
        output.SelectionStart = output.TextLength;
        output.ScrollToCaret();
    }

    private async Task ConnectOnOpen()
    {
        status.Text = Ui.T("Windows Sandbox und Docker-Verbindung werden geprüft …");
        var connections = await Task.WhenAll(
            ConnectAtStartup("Windows Sandbox", async () =>
            {
                await OpenSandbox(showExisting: false);
                _ = RequireSandboxSession();
            }),
            ConnectAtStartup(Ui.T("Docker-Container"), async () => { await ConnectContainer(); }));
        WriteOutput(string.Join(Environment.NewLine, connections));
        await RefreshStatus();
    }

    private static async Task<string> ConnectAtStartup(string name, Func<Task> connect)
    {
        try
        {
            await connect();
            return $"{name} verbunden.";
        }
        catch (Exception error)
        {
            return $"{name}: {error.Message}";
        }
    }

    private async Task RefreshStatus()
    {
        if (checkingConnections || IsDisposed) return;
        checkingConnections = true;
        string sandboxStatus = Ui.T("wird geprüft");
        try
        {
            var window = SandboxWindow();
            var session = FindOwnedSandbox(ReadSandboxOwner(window));
            sandboxStatus = window == IntPtr.Zero ? "geschlossen" : session is null ? "offen" : Ui.T("verbunden") + ReadSandboxMemory(session.Channel);
            var connections = await Run("docker.exe", TimeSpan.FromSeconds(10), "ps", "--filter", $"ancestor={ContainerImage}", "--format", "{{.Names}}");
            string dockerStatus = Ui.T("Docker nicht erreichbar");
            if (connections.ExitCode == 0)
            {
                var matching = await InspectAdminContainer();
                var jobs = connections.Output.Split(['\r','\n'], StringSplitOptions.RemoveEmptyEntries)
                    .Count(name => name != ContainerName);
                dockerStatus = matching?.Running == true ? Ui.T("Docker verbunden") : Ui.T("Docker bereit");
                if (jobs > 0) dockerStatus += $" · aktive KI-Aufträge {jobs}";
            }
            if (!IsDisposed)
                status.Text = $"Windows Sandbox {sandboxStatus} · {dockerStatus}" +
                    (File.Exists(ToolchainProfile) ? Ui.T(" · KI-Werkzeuge freigegeben") : "");
        }
        catch (InvalidOperationException error)
        {
            if (!IsDisposed) status.Text = $"Windows Sandbox {sandboxStatus} · {error.Message}";
        }
        catch
        {
            if (!IsDisposed) status.Text = $"Windows Sandbox {sandboxStatus} · Docker nicht erreichbar";
        }
        finally { checkingConnections = false; }
    }

    private static string ReadSandboxMemory(string channel)
    {
        string path = Path.Combine(channel, "memory-status.json");
        try
        {
            var file = new FileInfo(path);
            if (!file.Exists || file.Length > 8192 || DateTime.UtcNow - file.LastWriteTimeUtc > TimeSpan.FromSeconds(15)) return "";
            using var json = JsonDocument.Parse(File.ReadAllText(path));
            if (!json.RootElement.TryGetProperty("usedPercent", out var usage) ||
                !json.RootElement.TryGetProperty("totalMiB", out var total)) return "";
            return $" · RAM {usage.GetDouble():0.#} % von {total.GetInt32()} MiB";
        }
        catch (IOException) { return ""; }
        catch (JsonException) { return ""; }
        catch (InvalidOperationException) { return ""; }
    }

    private sealed record DockerSession(string Id, string Image, bool Running, bool AutoRemove);

    private static async Task<DockerSession?> InspectAdminContainer()
    {
        var result = await Run("docker.exe", TimeSpan.FromSeconds(10), "container", "inspect", "--format", "{{json .}}", ContainerName);
        if (result.ExitCode != 0) return null;
        using var inspection = JsonDocument.Parse(result.Output);
        var container = inspection.RootElement;
        var config = container.GetProperty("Config");
        var host = container.GetProperty("HostConfig");
        string? id = container.GetProperty("Id").GetString();
        string? image = container.GetProperty("Image").GetString();
        bool owned = container.GetProperty("Name").GetString() == "/" + ContainerName &&
            config.GetProperty("Image").GetString() == ContainerImage &&
            config.TryGetProperty("Labels", out var labels) && labels.ValueKind == JsonValueKind.Object &&
            labels.TryGetProperty(OwnerLabel, out var owner) && owner.GetString() == "1";
        var mounts = container.GetProperty("Mounts");
        if (!owned || id is null || !Regex.IsMatch(id, @"\A[a-f0-9]{64}\z") ||
            image is null || !IsImageId(image) || host.GetProperty("NetworkMode").GetString() != "none" ||
            host.GetProperty("Isolation").GetString() != "hyperv" || host.GetProperty("Privileged").GetBoolean() ||
            mounts.ValueKind != JsonValueKind.Array || mounts.GetArrayLength() != 1)
            throw new InvalidOperationException(Ui.T("Docker-Container gehört nicht zur isolierten Admin-Sitzung."));
        var mount = mounts[0];
        if (mount.GetProperty("Type").GetString() != "bind" || mount.GetProperty("RW").GetBoolean() ||
            !string.Equals(mount.GetProperty("Source").GetString(), ContainerInbox, StringComparison.OrdinalIgnoreCase) ||
            !string.Equals(mount.GetProperty("Destination").GetString(), @"C:\Control", StringComparison.OrdinalIgnoreCase))
            throw new InvalidOperationException(Ui.T("Die Docker-Freigabe der Admin-Sitzung wurde verändert."));
        return new DockerSession(id, image, container.GetProperty("State").GetProperty("Running").GetBoolean(),
            host.GetProperty("AutoRemove").GetBoolean());
    }

    private async Task<DockerSession> ConnectContainer()
    {
        var existing = await InspectAdminContainer();
        if (existing?.Running == true) return existing;
        if (existing is not null) await RequireDocker("start", existing.Id);
        else
        {
            var inbox = Directory.CreateDirectory(ContainerInbox);
            if ((inbox.Attributes & FileAttributes.ReparsePoint) != 0)
                throw new InvalidOperationException(Ui.T("Der Container-Eingabeordner ist eine Verknüpfung."));
            await RequireDocker("run", "-d", "--name", ContainerName, "--label", OwnerLabel + "=1",
                "--isolation=hyperv", "--network=none", "--memory=4g", "--cpu-count=2",
                "--mount", $"type=bind,source={inbox.FullName},target=C:\\Control,readonly",
                ContainerImage, "powershell.exe", "-NoProfile", "-Command", "while ($true) { Start-Sleep -Seconds 30 }");
        }
        var confirmed = await InspectAdminContainer();
        return confirmed?.Running == true
            ? confirmed
            : throw new InvalidOperationException(Ui.T("Docker hat die laufende Admin-Sitzung noch nicht bestätigt."));
    }

    private async Task PublishContainerToolchain()
    {
        if (!IsContainer) throw new InvalidOperationException(Ui.T("Wähle Docker-Container aus."));
        var session = await InspectAdminContainer()
            ?? throw new InvalidOperationException(Ui.T("Verbinde zuerst den Docker-Container von Admin Controll."));
        if (session.AutoRemove)
            throw new InvalidOperationException(Ui.T("Diese ältere Sitzung ist unter Docker als temporär eingerichtet. Nutze eine dauerhafte Admin-Controll-Sitzung für KI-Werkzeuge."));
        if (MessageBox.Show(this, Ui.T("Den installierten Stand des Admin-Containers für künftige KI-Aufträge freigeben? Dabei wird der Admin-Container kurz angehalten."),
            Ui.T("KI-Werkzeuge übernehmen"), MessageBoxButtons.YesNo, MessageBoxIcon.Question) != DialogResult.Yes) return;

        WriteOutput(Ui.T("Docker erstellt das Werkzeug-Image …"));
        await SaveContainerToolchain(session);
        await RefreshStatus();
        WriteOutput(Ui.T("Werkzeuge für neue KI-Aufträge im Docker-Container freigegeben."));
    }

    private static async Task SaveContainerToolchain(DockerSession session)
    {
        string image;
        if (session.Running) await RequireDocker("stop", session.Id);
        try
        {
            string tag = "adis-sandbox-tools:" + Guid.NewGuid().ToString("N");
            var result = await Run("docker.exe", TimeSpan.FromMinutes(8), "container", "commit",
                "--change", "LABEL de.adis.admin-controll.toolchain=1",
                "--change", "LABEL de.adis.admin-controll.base=" + session.Image, session.Id, tag);
            image = result.Output.Trim();
            if (result.ExitCode != 0 || !IsImageId(image))
                throw new InvalidOperationException(Ui.T("Docker konnte den Werkzeugstand nicht übernehmen. ") + result.Output);
        }
        finally
        {
            if (session.Running) await RequireDocker("start", session.Id);
        }

        Directory.CreateDirectory(Sessions);
        string staging = ToolchainProfile + "." + Guid.NewGuid().ToString("N");
        try
        {
            await File.WriteAllTextAsync(staging, JsonSerializer.Serialize(new { image, baseImage = session.Image }));
            File.Move(staging, ToolchainProfile, overwrite: true);
        }
        finally { File.Delete(staging); }
    }

    private async Task ResetContainerToolchain()
    {
        File.Delete(ToolchainProfile);
        await RefreshStatus();
        WriteOutput(Ui.T("Neue KI-Aufträge verwenden wieder das Standard-Image."));
    }

    private static bool IsImageId(string value) => Regex.IsMatch(value, @"\Asha256:[a-f0-9]{64}\z");

    private static XElement Folder(string host, string guest, bool readOnly) => new("MappedFolder",
        new XElement("HostFolder", host), new XElement("SandboxFolder", guest), new XElement("ReadOnly", readOnly ? "true" : "false"));

    private async Task OpenSandbox(bool showExisting = true)
    {
        if (SandboxWindow() != IntPtr.Zero)
        {
            if (showExisting) ShowSandbox();
            return;
        }
        string root = Path.Combine(Sessions, Guid.NewGuid().ToString("N"));
        string bootstrap = Directory.CreateDirectory(Path.Combine(root, "bootstrap")).FullName;
        string exchange = Directory.CreateDirectory(Path.Combine(root, "exchange")).FullName;
        foreach (string script in new[] { "SandboxControl.ps1", "SandboxMemoryMonitor.ps1" })
        {
            using var source = Assembly.GetExecutingAssembly().GetManifestResourceStream($"Adis.AdminControll.{script}")
                ?? throw new InvalidOperationException($"Sandbox-Startdatei {script} fehlt.");
            using var file = File.Create(Path.Combine(bootstrap, script));
            source.CopyTo(file);
        }
        var folders = new XElement("MappedFolders", Folder(bootstrap, @"C:\Bootstrap", true), Folder(exchange, @"C:\Control", false));
        string studio = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles), "Android", "Android Studio");
        string sdk = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "Android", "Sdk");
        if (File.Exists(Path.Combine(studio, "bin", "studio64.exe"))) folders.Add(Folder(studio, @"C:\AndroidStudio", true));
        if (File.Exists(Path.Combine(sdk, "platform-tools", "adb.exe"))) folders.Add(Folder(sdk, @"C:\AndroidSdk", true));
        var config = new XElement("Configuration", new XElement("MemoryInMB", WindowsSandboxMemoryMiB),
            new XElement("Networking", "Disable"), new XElement("VGpu", "Disable"), new XElement("ClipboardRedirection", "Disable"),
            new XElement("AudioInput", "Disable"), new XElement("VideoInput", "Disable"), new XElement("PrinterRedirection", "Disable"),
            folders,
            new XElement("LogonCommand", new XElement("Command", @"powershell.exe -WindowStyle Hidden -NoProfile -ExecutionPolicy Bypass -File C:\Bootstrap\SandboxControl.ps1")));
        string profile = Path.Combine(root, "admin-controll.wsb");
        config.Save(profile);
        Process.Start(new ProcessStartInfo(profile) { UseShellExecute = true });
        WriteOutput(Ui.T("Windows Sandbox startet. Auf den Sandbox-Desktop warten."));
        for (int attempt = 0; attempt < 75; attempt++)
        {
            await Task.Delay(1000);
            if (!File.Exists(Path.Combine(exchange, "ready"))) continue;
            var owner = ReadSandboxOwner(SandboxWindow());
            if (owner is null) continue;
            File.WriteAllText(Path.Combine(root, "session.json"),
                JsonSerializer.Serialize(owner));
            WriteOutput(Ui.T("Windows Sandbox verbunden. CMD und PowerShell sind bereit."));
            return;
        }
        WriteOutput(Ui.T("Windows Sandbox hat die Steuerung noch nicht bestätigt."));
    }

    private sealed record SandboxOwner(int Pid, long Started);
    private sealed record SandboxSession(SandboxOwner Owner, string Channel);

    private static SandboxOwner? ReadSandboxOwner(IntPtr window)
    {
        if (window == IntPtr.Zero) return null;
        GetWindowThreadProcessId(window, out int pid);
        if (pid == 0) return null;
        try
        {
            using var process = Process.GetProcessById(pid);
            return new SandboxOwner(pid, process.StartTime.ToUniversalTime().Ticks);
        }
        catch (ArgumentException) { return null; }
        catch (InvalidOperationException) { return null; }
        catch (System.ComponentModel.Win32Exception) { return null; }
    }

    private static SandboxSession? FindOwnedSandbox(SandboxOwner? current)
    {
        if (current is null || !Directory.Exists(Sessions)) return null;
        foreach (var directory in new DirectoryInfo(Sessions).EnumerateDirectories())
        {
            try
            {
                if (!Guid.TryParseExact(directory.Name, "N", out _) ||
                    (directory.Attributes & FileAttributes.ReparsePoint) != 0) continue;
                var record = new FileInfo(Path.Combine(directory.FullName, "session.json"));
                var channel = new DirectoryInfo(Path.Combine(directory.FullName, "exchange"));
                var ready = new FileInfo(Path.Combine(channel.FullName, "ready"));
                if (!record.Exists || record.Length > 4096 || (record.Attributes & FileAttributes.ReparsePoint) != 0 ||
                    !channel.Exists || (channel.Attributes & FileAttributes.ReparsePoint) != 0 ||
                    !ready.Exists || (ready.Attributes & FileAttributes.ReparsePoint) != 0) continue;
                var owner = JsonSerializer.Deserialize<SandboxOwner>(File.ReadAllText(record.FullName));
                if (current == owner) return new SandboxSession(current, channel.FullName);
            }
            catch (IOException) {}
            catch (JsonException) {}
        }
        return null;
    }

    private static SandboxSession RequireSandboxSession() =>
        FindOwnedSandbox(ReadSandboxOwner(SandboxWindow())) ??
        throw new InvalidOperationException(Ui.T("Starte die Windows Sandbox mit „Verbinden“ in Admin Controll und warte auf den Desktop."));

    private static IntPtr SandboxWindow()
    {
        foreach (string name in new[] { "WindowsSandboxClient", "WindowsSandboxRemoteSession", "WindowsSandbox" })
        foreach (var process in Process.GetProcessesByName(name))
        {
            using (process) if (process.MainWindowHandle != IntPtr.Zero) return process.MainWindowHandle;
        }
        return IntPtr.Zero;
    }

    private void ShowSandbox()
    {
        IntPtr window = SandboxWindow();
        if (window == IntPtr.Zero) throw new InvalidOperationException(Ui.T("Windows Sandbox ist geschlossen."));
        ShowWindow(window, 9);
        if (!SetForegroundWindow(window)) WriteOutput(Ui.T("Die Sandbox ist offen. Wähle ihr Fenster in der Taskleiste."));
    }

    private async Task OpenSandboxScreen()
    {
        if (IsContainer) throw new InvalidOperationException(Ui.T("Das Livebild gehört zum Desktop der Windows Sandbox."));
        var session = RequireSandboxSession();
        string id = "screen-" + Guid.NewGuid().ToString("N");
        string folder = Directory.CreateDirectory(Path.Combine(session.Channel, id)).FullName;
        File.WriteAllText(Path.Combine(folder, "view.pulse"), "");
        using (var resource = Assembly.GetExecutingAssembly().GetManifestResourceStream("Adis.AdminControll.SandboxScreen.ps1")
            ?? throw new InvalidOperationException(Ui.T("Bildschirmfreigabe-Komponente fehlt.")))
        using (var script = File.Create(Path.Combine(folder, "capture.ps1"))) resource.CopyTo(script);
        try
        {
            string guest = @"C:\Control\" + id + @"\capture.ps1";
            string launch = $"$ErrorActionPreference='Stop'; Start-Process powershell.exe -ArgumentList '-NoProfile -NonInteractive -ExecutionPolicy Bypass -File {guest}' -WindowStyle Hidden";
            await SendSandbox("powershell", launch, expectedSandbox: session);
            using var preview = new SandboxScreenForm(folder);
            preview.ShowDialog(this);
        }
        finally
        {
            File.WriteAllText(Path.Combine(folder, "stop"), "");
        }
    }

    private Task OpenAndroidEmulatorPreview()
    {
        if (emulatorPreview is not null)
        {
            if (emulatorPreview.WindowState == FormWindowState.Minimized)
                emulatorPreview.WindowState = FormWindowState.Normal;
            emulatorPreview.Activate();
            return Task.CompletedTask;
        }

        emulatorPreview = new AndroidEmulatorPreviewForm();
        emulatorPreview.FormClosed += (_, _) => emulatorPreview = null;
        emulatorPreview.Show(this);
        return Task.CompletedTask;
    }

    private async Task Execute(string shell)
    {
        if (string.IsNullOrWhiteSpace(command.Text)) throw new InvalidOperationException("Gib einen Befehl für die Sandbox oder den Container ein.");
        WriteOutput($"SSH-Verbindung zu {target.Text} wird geöffnet …");
        if (!IsContainer)
        {
            var sandbox = await ExecuteSandboxSsh(shell, command.Text);
            WriteOutput($"SSH · Exitcode {sandbox.ExitCode}\r\n{sandbox.Output}");
            return;
        }
        var container = await ConnectContainer();
        var result = await RunWithInput(PrepareSshBridge(), TimeSpan.FromMinutes(4), command.Text,
            "client", "container", ContainerInbox, shell, container.Id);
        WriteOutput($"SSH · Exitcode {result.ExitCode}\r\n{result.Output}");
    }

    private static string PrepareSshBridge()
    {
        using var resource = Assembly.GetExecutingAssembly().GetManifestResourceStream("Adis.AdminControll.AdisSshBridge.exe")
            ?? throw new InvalidOperationException("Die SSH-Komponente fehlt in diesem Build.");
        using var image = new MemoryStream();
        resource.CopyTo(image);
        byte[] binary = image.ToArray();
        string checksum = Convert.ToHexString(SHA256.HashData(binary));
        var programs = Directory.CreateDirectory(Path.Combine(Sessions, "bin"));
        if ((programs.Attributes & FileAttributes.ReparsePoint) != 0)
            throw new InvalidOperationException("Der SSH-Programmordner ist eine Verknüpfung.");
        string path = Path.Combine(programs.FullName, $"adis-ssh-{checksum[..16]}.exe");
        if (!File.Exists(path))
        {
            string staging = Path.Combine(programs.FullName, Guid.NewGuid().ToString("N") + ".tmp");
            try
            {
                File.WriteAllBytes(staging, binary);
                try { File.Move(staging, path); }
                catch (IOException) when (File.Exists(path)) {}
            }
            finally { File.Delete(staging); }
        }
        if ((File.GetAttributes(path) & FileAttributes.ReparsePoint) != 0)
            throw new InvalidOperationException("Die SSH-Komponente ist eine Verknüpfung.");
        using var installed = File.OpenRead(path);
        if (!Convert.ToHexString(SHA256.HashData(installed)).Equals(checksum, StringComparison.Ordinal))
            throw new InvalidOperationException("Die SSH-Komponente hat eine ungültige Prüfsumme.");
        return path;
    }

    private async Task Install()
    {
        using var picker = new OpenFileDialog { Filter = "Windows-Installer (*.exe)|*.exe", CheckFileExists = true,
            InitialDirectory = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.UserProfile), "Downloads") };
        if (picker.ShowDialog(this) != DialogResult.OK) return;
        if (!Path.GetExtension(picker.FileName).Equals(".exe", StringComparison.OrdinalIgnoreCase)) throw new InvalidOperationException("Bitte eine EXE-Datei auswählen.");
        if (MessageBox.Show(this, $"Installer {Path.GetFileName(picker.FileName)} in {target.Text} starten?", "Installation", MessageBoxButtons.YesNo) != DialogResult.Yes) return;
        var install = await BindInstaller(IsContainer);
        await install(picker.FileName);
    }

    private Task OpenWeb()
    {
        bool container = IsContainer;
        using var web = new WebDownloadsForm(Sessions, target.Text, () => BindInstaller(container));
        web.ShowDialog(this);
        return Task.CompletedTask;
    }

    private async Task<Func<string, Task>> BindInstaller(bool container)
    {
        if (!container)
        {
            var sandbox = RequireSandboxSession();
            return file => SendSandbox("install", "", file, sandbox);
        }
        var docker = await ConnectContainer();
        return async file =>
        {
            var current = await InspectAdminContainer();
            if (current is null || current.Id != docker.Id || !current.Running)
                throw new InvalidOperationException("Die ausgewählte Docker-Sitzung wurde inzwischen geschlossen oder gewechselt.");
            await InstallInContainer(file, docker.Id);
        };
    }

    private async Task InstallInContainer(string fileName, string containerId)
    {
        string file = Guid.NewGuid().ToString("N") + ".exe";
        string staged = Path.Combine(ContainerInbox, file);
        await Task.Run(() => File.Copy(fileName, staged));
        try
        {
            string installer = @"C:\Windows\Temp\" + file;
            string source = @"C:\Control\" + file;
            string script = "$ErrorActionPreference='Stop'; $ProgressPreference='SilentlyContinue'; try { " +
                $"Copy-Item -LiteralPath '{source}' -Destination '{installer}'; " +
                $"$p = Start-Process -FilePath '{installer}' -Wait -PassThru; exit $p.ExitCode }} " +
                $"finally {{ Remove-Item -LiteralPath '{installer}' -ErrorAction SilentlyContinue }}";
            var result = await Run("docker.exe", TimeSpan.FromMinutes(5), "exec", "--user", "ContainerAdministrator", containerId, "powershell.exe",
                "-NoProfile", "-NonInteractive", "-EncodedCommand", Convert.ToBase64String(Encoding.Unicode.GetBytes(script)));
            string detail = $"Installer-Exitcode {result.ExitCode}.\r\n{result.Output}";
            if (result.ExitCode != 0) throw new InvalidOperationException(detail);
            WriteOutput(detail + "\r\nMit „KI-Werkzeuge übernehmen“ steht der installierte Stand neuen KI-Aufträgen zur Verfügung.");
        }
        finally { File.Delete(staged); }
    }

    private async Task SendSandbox(string kind, string script, string? installer = null, SandboxSession? expectedSandbox = null)
    {
        var session = RequireSandboxSession();
        if (expectedSandbox is not null && session != expectedSandbox)
            throw new InvalidOperationException("Die Windows Sandbox wurde inzwischen gewechselt.");
        string id = Guid.NewGuid().ToString("N"), file = Path.Combine(session.Channel, id);
        if (installer is not null) await Task.Run(() => File.Copy(installer, file + ".exe"));
        await File.WriteAllTextAsync(file + ".tmp", JsonSerializer.Serialize(new { kind, command = script }));
        File.Move(file + ".tmp", file + ".request");
        for (int attempt = 0; attempt < 600; attempt++)
        {
            await Task.Delay(500);
            if (File.Exists(file + ".result"))
            {
                var info = new FileInfo(file + ".result");
                if (info.Length > 256_000 || (info.Attributes & FileAttributes.ReparsePoint) != 0)
                    throw new InvalidOperationException("Ungültige Sandbox-Antwort.");
                using var result = JsonDocument.Parse(await File.ReadAllTextAsync(info.FullName));
                int exitCode = result.RootElement.GetProperty("exitCode").GetInt32();
                string detail = $"Exitcode {exitCode}\r\n{result.RootElement.GetProperty("output").GetString()}";
                if (exitCode != 0) throw new InvalidOperationException(detail);
                WriteOutput(detail);
                return;
            }
            if (ReadSandboxOwner(SandboxWindow()) != session.Owner)
                throw new InvalidOperationException("Die Windows Sandbox wurde während des Auftrags geschlossen oder gewechselt.");
        }
        throw new TimeoutException("Die Sandbox hat nach fünf Minuten kein Ergebnis geliefert.");
    }

    private static async Task RequireDocker(params string[] args)
    {
        var result = await Run("docker.exe", TimeSpan.FromMinutes(2), args);
        if (result.ExitCode != 0) throw new InvalidOperationException(result.Output);
    }

    private static Task<(int ExitCode, string Output)> Run(string program, TimeSpan timeout, params string[] args) =>
        RunWithInput(program, timeout, null, args);

    private static async Task<(int ExitCode, string Output)> RunWithInput(string program, TimeSpan timeout, string? input, params string[] args)
    {
        var options = new ProcessStartInfo(program) { UseShellExecute = false, CreateNoWindow = true, RedirectStandardOutput = true, RedirectStandardError = true };
        if (input is not null)
        {
            options.RedirectStandardInput = true;
            options.StandardInputEncoding = new UTF8Encoding(false);
            options.StandardOutputEncoding = Encoding.UTF8;
            options.StandardErrorEncoding = Encoding.UTF8;
        }
        foreach (string argument in args) options.ArgumentList.Add(argument);
        using var process = Process.Start(options) ?? throw new InvalidOperationException(program + " konnte nicht starten.");
        using var deadline = new CancellationTokenSource(timeout);
        var standard = process.StandardOutput.ReadToEndAsync(deadline.Token);
        var errors = process.StandardError.ReadToEndAsync(deadline.Token);
        try
        {
            if (input is not null)
            {
                try { await process.StandardInput.WriteAsync(input.AsMemory(), deadline.Token); }
                finally { process.StandardInput.Close(); }
            }
            await process.WaitForExitAsync(deadline.Token);
        }
        catch (OperationCanceledException) { if (!process.HasExited) process.Kill(); throw new TimeoutException(program + " antwortete nicht rechtzeitig."); }
        return (process.ExitCode, (await standard + await errors).Trim());
    }

    [DllImport("user32.dll")] private static extern bool SetForegroundWindow(IntPtr window);
    [DllImport("user32.dll")] private static extern bool ShowWindow(IntPtr window, int command);
    [DllImport("user32.dll")] private static extern uint GetWindowThreadProcessId(IntPtr window, out int processId);
}
