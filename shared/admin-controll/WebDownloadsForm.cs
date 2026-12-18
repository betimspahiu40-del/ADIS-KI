using Microsoft.Web.WebView2.Core;
using Microsoft.Web.WebView2.WinForms;

namespace Adis.AdminControll;

internal sealed class WebDownloadsForm : Form
{
    private readonly WebView2 view = new() { Dock = DockStyle.Fill };
    private readonly TextBox address = new() { Dock = DockStyle.Fill };
    private readonly Label status = new() { Dock = DockStyle.Fill, Padding = new Padding(6) };
    private readonly string root;
    private readonly string destination;
    private readonly Func<Task<Func<string, Task>>> bindInstaller;
    private readonly Uri homePage;
    private readonly Func<string, Uri, bool> approveDownload;
    private CoreWebView2DownloadOperation? activeDownload;
    private bool downloading;

    public WebDownloadsForm(string root, string destination, Func<Task<Func<string, Task>>> bindInstaller,
        Uri? homePage = null, Func<string, Uri, bool>? approveDownload = null)
    {
        this.root = root;
        this.destination = destination;
        this.bindInstaller = bindInstaller;
        this.homePage = homePage ?? new Uri("https://www.google.com/");
        this.approveDownload = approveDownload ?? ((file, source) => ConfirmInstall(file, source.Host));
        Text = "Admin Controll · Web";
        Width = 1080;
        Height = 750;
        MinimumSize = new Size(620, 420);
        StartPosition = FormStartPosition.CenterParent;
        Font = new Font("Segoe UI", 10);
        var layout = new TableLayoutPanel { Dock = DockStyle.Fill, ColumnCount = 1, RowCount = 3 };
        layout.RowStyles.Add(new RowStyle(SizeType.Absolute, 35));
        layout.RowStyles.Add(new RowStyle(SizeType.Percent, 100));
        layout.RowStyles.Add(new RowStyle(SizeType.Absolute, 35));
        layout.Controls.Add(address);
        layout.Controls.Add(view);
        layout.Controls.Add(status);
        Controls.Add(layout);
        status.Text = $"Installationsziel · {destination}";
        address.PlaceholderText = Ui.T("Adresse eingeben");
        address.KeyDown += (_, e) =>
        {
            if (e.KeyCode != Keys.Enter) return;
            e.SuppressKeyPress = true;
            string input = address.Text.Trim();
            if (view.CoreWebView2 is not null && TryHttpAddress(input, out var url))
                view.CoreWebView2.Navigate(url.AbsoluteUri);
        };
        Shown += async (_, _) => await StartBrowser();
        FormClosing += (_, e) =>
        {
            if (!downloading) return;
            e.Cancel = true;
            activeDownload?.Cancel();
        };
    }

    private async Task StartBrowser()
    {
        try
        {
            var environment = await CoreWebView2Environment.CreateAsync(userDataFolder: Path.Combine(root, "web-profile"));
            if (IsDisposed) return;
            await view.EnsureCoreWebView2Async(environment);
            if (IsDisposed) return;
            var browser = view.CoreWebView2;
            browser.Settings.IsWebMessageEnabled = false;
            browser.Settings.AreHostObjectsAllowed = false;
            browser.SourceChanged += (_, _) => address.Text = browser.Source;
            browser.NewWindowRequested += (_, e) =>
            {
                e.Handled = true;
                if (TryHttpAddress(e.Uri, out var url)) browser.Navigate(url.AbsoluteUri);
            };
            browser.DownloadStarting += DownloadStarting;
            browser.Navigate(homePage.AbsoluteUri);
        }
        catch (Exception error) { if (!IsDisposed) status.Text = error.Message; }
    }

    private static bool TryHttpAddress(string value, out Uri address)
    {
        if (!value.Contains("://", StringComparison.Ordinal)) value = "https://" + value;
        if (Uri.TryCreate(value, UriKind.Absolute, out var found) && found.Scheme is "http" or "https")
        {
            address = found;
            return true;
        }
        address = null!;
        return false;
    }

    private async void DownloadStarting(object? sender, CoreWebView2DownloadStartingEventArgs e)
    {
        string file = Path.GetFileName(e.ResultFilePath);
        if (!Path.GetExtension(file).Equals(".exe", StringComparison.OrdinalIgnoreCase)) return;
        if (downloading)
        {
            e.Handled = true;
            e.Cancel = true;
            return;
        }
        var deferral = e.GetDeferral();
        bool accepted = false;
        downloading = true;
        try
        {
            await Task.Yield();
            if (!Uri.TryCreate(e.DownloadOperation.Uri, UriKind.Absolute, out var source) ||
                source.Scheme is not ("http" or "https"))
            {
                status.Text = Ui.T("Für diese Downloadadresse ist die Sandbox-Installation nicht verfügbar.");
                return;
            }
            if (!approveDownload(file, source))
            {
                status.Text = Ui.T("Download abgebrochen.");
                return;
            }
            var install = await bindInstaller();
            string folder = Path.Combine(root, "web-downloads", Guid.NewGuid().ToString("N"));
            Directory.CreateDirectory(folder);
            string path = Path.Combine(folder, file);
            e.ResultFilePath = path;
            TrackDownload(e.DownloadOperation, path, file, install);
            accepted = true;
        }
        catch (Exception error) { status.Text = error.Message; }
        finally
        {
            e.Handled = !accepted;
            e.Cancel = !accepted;
            if (!accepted) downloading = false;
            deferral.Complete();
        }
    }

    private void TrackDownload(CoreWebView2DownloadOperation download, string path, string file, Func<string, Task> install)
    {
        activeDownload = download;
        status.Text = $"Lade {file} für {destination} …";
        async void OnStateChanged(object? _, object __)
        {
            if (download.State == CoreWebView2DownloadState.InProgress) return;
            download.StateChanged -= OnStateChanged;
            activeDownload = null;
            try
            {
                if (download.State != CoreWebView2DownloadState.Completed)
                    throw new IOException($"Download unterbrochen ({download.InterruptReason}).");
                if (view.CoreWebView2.IsDefaultDownloadDialogOpen)
                    view.CoreWebView2.CloseDefaultDownloadDialog();
                var downloaded = new FileInfo(path);
                if (!downloaded.Exists || downloaded.Length == 0 || (downloaded.Attributes & FileAttributes.ReparsePoint) != 0)
                    throw new IOException(Ui.T("Die heruntergeladene Datei ist nicht verfügbar."));
                status.Text = $"Installiere {file} in {destination} …";
                await install(path);
                status.Text = $"{file} wurde in {destination} ausgeführt. Ergebnis im Admin-Fenster.";
            }
            catch (Exception error) { status.Text = error.Message; }
            finally { downloading = false; }
        }
        download.StateChanged += OnStateChanged;
    }

    private bool ConfirmInstall(string file, string host)
    {
        using var prompt = new Form
        {
            Text = Ui.T("Datei in isolierter Umgebung installieren"),
            Width = 492, Height = 205,
            StartPosition = FormStartPosition.CenterParent,
            FormBorderStyle = FormBorderStyle.FixedDialog,
            MaximizeBox = false, MinimizeBox = false,
            ShowInTaskbar = false
        };
        var context = new Label
        {
            Text = $"{file}\r\nQuelle {host}\r\nZiel {destination}",
            Dock = DockStyle.Fill, Padding = new Padding(15)
        };
        var buttons = new FlowLayoutPanel { Dock = DockStyle.Bottom, Height = 52, Padding = new Padding(10) };
        var confirm = new Button { AutoSize = true, Text = Ui.T("EXE-Download und installieren"), DialogResult = DialogResult.OK };
        var cancel = new Button { AutoSize = true, Text = Ui.T("Abbrechen"), DialogResult = DialogResult.Cancel };
        buttons.Controls.Add(confirm);
        buttons.Controls.Add(cancel);
        prompt.CancelButton = cancel;
        prompt.Controls.Add(context);
        prompt.Controls.Add(buttons);
        return prompt.ShowDialog(this) == DialogResult.OK;
    }
}
