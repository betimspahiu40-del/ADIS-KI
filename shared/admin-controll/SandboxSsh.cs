using System.IO.Compression;
using System.Reflection;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;

namespace Adis.AdminControll;

internal sealed partial class ControlWindow
{
    private const string OpenSshZipHash = "B67FF8BECD203502190EC42AC7787C24C2CD3325ED7700485FE7A1C83D2A7957";
    private const string GuestPowerShell = @"C:\Windows\System32\WindowsPowerShell\v1.0\powershell.exe";

    private async Task<(int ExitCode, string Output)> ExecuteSandboxSsh(string shell, string script)
    {
        string channel = RequireSandboxSession().Channel;
        if (Encoding.UTF8.GetByteCount(script) > 1024 * 1024)
            throw new InvalidOperationException(Ui.T("Das Skript darf höchstens 1 MiB groß sein."));

        string wsb = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "Microsoft", "WindowsApps", "wsb.exe");
        if (!File.Exists(wsb)) throw new InvalidOperationException(Ui.T("Die Windows-Sandbox-Befehlszeile fehlt."));
        var environments = await Run(wsb, TimeSpan.FromSeconds(15), "list", "--raw");
        if (environments.ExitCode != 0) throw new InvalidOperationException(environments.Output);
        using var list = JsonDocument.Parse(environments.Output);
        var sessions = list.RootElement.GetProperty("WindowsSandboxEnvironments");
        if (sessions.GetArrayLength() != 1 || !Guid.TryParse(sessions[0].GetProperty("Id").GetString(), out var id))
            throw new InvalidOperationException(Ui.T("Die verbundene Sandbox-Sitzung ist nicht eindeutig."));

        string job = Guid.NewGuid().ToString("N");
        var staging = Directory.CreateDirectory(Path.Combine(channel, "ssh-" + job));
        string marker = Path.Combine(staging.FullName, "session");
        string input = Path.Combine(staging.FullName, shell == "cmd" ? "script.cmd" : "script.ps1");
        string receipt = Path.Combine(staging.FullName, "result.json");
        try
        {
            File.WriteAllText(marker, job);
            string probe = $"if ((Get-Content -LiteralPath 'C:\\Control\\ssh-{job}\\session' -Raw) -ceq '{job}') {{ exit 0 }} exit 2";
            string probeCommand = $"{GuestPowerShell} -NoProfile -NonInteractive -EncodedCommand {Convert.ToBase64String(Encoding.Unicode.GetBytes(probe))}";
            int probeCode = await RunSandboxCli(wsb, id, "ExistingLogin", probeCommand, TimeSpan.FromSeconds(20));
            if (probeCode != 0) throw new InvalidOperationException(Ui.T("Die Sandbox hat den eigenen Arbeitsordner nicht bestätigt."));

            var bootstrap = new DirectoryInfo(Path.Combine(Path.GetDirectoryName(channel)!, "bootstrap"));
            if (!bootstrap.Exists || (bootstrap.Attributes & FileAttributes.ReparsePoint) != 0)
                throw new InvalidOperationException(Ui.T("Sandbox-Startordner fehlt."));
            await Task.Run(() => PrepareSandboxSsh(bootstrap.FullName));
            await File.WriteAllTextAsync(input, shell == "cmd" ? "@echo off\r\nchcp 65001 >nul\r\n" + script : script,
                new UTF8Encoding(shell == "powershell"));
            string start = $"{GuestPowerShell} -NoProfile -NonInteractive -ExecutionPolicy Bypass -File C:\\Bootstrap\\SandboxSsh.ps1 -Job {job} -Shell {shell}";
            int launch = await RunSandboxCli(wsb, id, "System", start, TimeSpan.FromMinutes(4));
            var info = new FileInfo(receipt);
            if (launch != 0 || !info.Exists || info.Length > 256_000 || (info.Attributes & FileAttributes.ReparsePoint) != 0)
                throw new InvalidOperationException(Ui.T("Die Sandbox hat kein prüfbares SSH-Ergebnis geliefert."));
            using var result = JsonDocument.Parse(await File.ReadAllTextAsync(receipt));
            return (result.RootElement.GetProperty("exitCode").GetInt32(), result.RootElement.GetProperty("output").GetString() ?? "");
        }
        finally
        {
            foreach (string file in new[] { marker, input, receipt }) File.Delete(file);
            try { staging.Delete(); } catch (IOException) { }
        }
    }

    private static async Task<int> RunSandboxCli(string wsb, Guid id, string account, string command, TimeSpan timeout)
    {
        var result = await Run(wsb, timeout, "exec", "--raw", "--id", id.ToString(), "--run-as", account, "--command", command);
        if (result.ExitCode != 0) throw new InvalidOperationException(result.Output);
        using var output = JsonDocument.Parse(result.Output);
        return output.RootElement.GetProperty("ExitCode").GetInt32();
    }

    private static void PrepareSandboxSsh(string bootstrap)
    {
        var assembly = Assembly.GetExecutingAssembly();
        using var package = assembly.GetManifestResourceStream("Adis.AdminControll.SandboxOpenSSH.zip")
            ?? throw new InvalidOperationException(Ui.T("Das geprüfte OpenSSH-Paket fehlt in diesem Build."));
        if (Convert.ToHexString(SHA256.HashData(package)) != OpenSshZipHash)
            throw new InvalidOperationException(Ui.T("Die OpenSSH-Prüfsumme stimmt nicht."));
        package.Position = 0;
        using var archive = new ZipArchive(package, ZipArchiveMode.Read);
        string target = Path.Combine(bootstrap, "openssh-10.4");
        if (!Directory.Exists(target)) archive.ExtractToDirectory(target);
        else
        {
            foreach (var item in archive.Entries.Where(item => item.Name.Length > 0))
            {
                string path = Path.Combine(target, item.FullName);
                using var shipped = item.Open();
                using var extracted = File.OpenRead(path);
                if (!SHA256.HashData(shipped).SequenceEqual(SHA256.HashData(extracted)))
                    throw new InvalidOperationException(Ui.T("Die OpenSSH-Dateien der Sandbox wurden verändert."));
            }
        }
        using var bootstrapScript = assembly.GetManifestResourceStream("Adis.AdminControll.SandboxSsh.ps1")
            ?? throw new InvalidOperationException(Ui.T("Sandbox-SSH-Startdatei fehlt."));
        using var script = new StreamReader(bootstrapScript);
        File.WriteAllText(Path.Combine(bootstrap, "SandboxSsh.ps1"), script.ReadToEnd(), new UTF8Encoding(true));
    }
}
