using FluxShell.Desktop.Services;

internal partial class Program
{
    static string UpdateManifest(string channel, string version, string url, string sha, long size, bool available = true) =>
        "{\"schema\":1,\"product\":\"FluxShell.Desktop\",\"channel\":\"" + channel + "\",\"available\":" + (available ? "true" : "false") +
        ",\"version\":\"" + version + "\",\"url\":\"" + url + "\",\"releaseUrl\":\"https://github.com/FluxShell/fluxshell-releases/releases/tag/desktop-v" + version +
        "\",\"sha256\":\"" + sha + "\",\"size\":" + size + ",\"notes\":\"test notes\"}";

    static void RunUpdateChecks()
    {
        const string sha = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
        string url = "https://github.com/FluxShell/fluxshell-releases/releases/download/desktop-v0.1.0-alpha.8.4/FluxShell-0.1.0-alpha.8.4-Setup-x64.exe";
        string alpha = UpdateManifest("alpha", "0.1.0-alpha.8.4", url, sha, 47916452);
        Check(UpdateService.CompareVersions("0.1.0-alpha.8.4", "0.1.0-alpha.8.3") > 0, "desktop update: alpha.8.4 newer than alpha.8.3");
        Check(UpdateService.CompareVersions("0.1.0-alpha.8.10", "0.1.0-alpha.8.9") > 0, "desktop update: numeric prerelease comparison");
        Check(UpdateService.CompareVersions("0.1.0", "0.1.0-alpha.9.99") > 0, "desktop update: stable newer than prerelease");
        Check(UpdateService.CompareVersions("0.1.0-alpha.8.4", "0.1.0-alpha.8.4") == 0, "desktop update: equal versions");
        var info = UpdateService.ParseManifest(alpha, "alpha", "0.1.0-alpha.8.3");
        Check(info is not null && info.Version == "0.1.0-alpha.8.4" && info.Sha256 == sha && info.Size == 47916452, "desktop update: valid alpha manifest parsed");
        Check(UpdateService.ParseManifest(alpha, "alpha", "0.1.0-alpha.8.4") is null, "desktop update: up-to-date version reports no update");
        string stable = UpdateManifest("stable", "", "", "", 0, available: false);
        Check(UpdateService.ParseManifest(stable, "stable", "0.1.0-alpha.8.4") is null, "desktop update: stable channel without release reports no update");
        Check(Throws<InvalidDataException>(() => UpdateService.ParseManifest(alpha, "stable", "0.1.0-alpha.8.3")), "desktop update: channel mismatch rejected");
        Check(Throws<InvalidDataException>(() => UpdateService.ParseManifest(alpha.Replace("https://github.com/FluxShell/fluxshell-releases/releases/download/", "https://evil.example/"), "alpha", "0.1.0-alpha.8.3")), "desktop update: non-official download URL rejected");
        Check(Throws<InvalidDataException>(() => UpdateService.ParseManifest(alpha.Replace("http://", "https://").Replace(url, url.Replace("FluxShell-0.1.0-alpha.8.4-Setup-x64.exe", "other.exe")), "alpha", "0.1.0-alpha.8.3")), "desktop update: unexpected installer filename rejected");
        Check(Throws<InvalidDataException>(() => UpdateService.ParseManifest(alpha.Replace(sha, "abc"), "alpha", "0.1.0-alpha.8.3")), "desktop update: invalid SHA-256 rejected");
        Check(Throws<InvalidDataException>(() => UpdateService.ParseManifest(alpha.Replace("\"size\":47916452", "\"size\":0"), "alpha", "0.1.0-alpha.8.3")), "desktop update: invalid size rejected");
        Check(UpdateService.AlphaManifestUrl.StartsWith("https://fluxshell.github.io/fluxshell-repository/"), "desktop update: official HTTPS manifest URL");
        Console.WriteLine("PASS desktop updater (manifest validation, channel split, version ordering, SHA-256/URL rules)");
    }

    static bool Throws<T>(Action action) where T : Exception
    {
        try { action(); return false; }
        catch (T) { return true; }
        catch { return false; }
    }
}
