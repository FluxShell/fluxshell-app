using System.IO;
using System.Net;
using System.Net.Http;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.RegularExpressions;

namespace FluxShell.Desktop.Services;

internal sealed record DesktopUpdateInfo(string Channel, string Version, string Url, string ReleaseUrl, string Sha256, long Size, string Notes);

/// <summary>
/// Safe update check for FluxShell Desktop: HTTPS-only manifest on the official GitHub Pages origin,
/// strict schema/URL/size/hash validation, SHA-256 verification of the downloaded installer.
/// It never installs or runs anything automatically; the user decides what to download and run.
/// </summary>
internal static class UpdateService
{
    internal const string AlphaChannel = "alpha";
    internal const string StableChannel = "stable";
    internal const string AlphaManifestUrl = "https://fluxshell.github.io/fluxshell-repository/desktop-update-alpha.json";
    internal const string StableManifestUrl = "https://fluxshell.github.io/fluxshell-repository/desktop-update-stable.json";
    internal const string OfficialManifestPrefix = "https://fluxshell.github.io/fluxshell-repository/";
    internal const string OfficialDownloadPrefix = "https://github.com/FluxShell/fluxshell-releases/releases/download/";
    internal const string OfficialReleasePrefix = "https://github.com/FluxShell/fluxshell-releases/releases/tag/";
    const long MaxInstaller = 512L * 1024 * 1024;
    const int MaxManifestBytes = 65536;
    static readonly HttpClient ManifestHttp = CreateClient(false);
    static readonly HttpClient DownloadHttp = CreateClient(true);

    static HttpClient CreateClient(bool redirects)
    {
        var handler = new HttpClientHandler { AllowAutoRedirect = redirects, AutomaticDecompression = DecompressionMethods.None };
        var client = new HttpClient(handler) { Timeout = TimeSpan.FromSeconds(20) };
        client.DefaultRequestHeaders.UserAgent.ParseAdd("FluxShell-Desktop-UpdateCheck");
        return client;
    }

    internal static string ManifestUrl(string? channel) => string.Equals(channel, StableChannel, StringComparison.Ordinal) ? StableManifestUrl : AlphaManifestUrl;
    internal static string NormalizeChannel(string? channel) => string.Equals(channel?.Trim(), StableChannel, StringComparison.OrdinalIgnoreCase) ? StableChannel : AlphaChannel;

    internal static async Task<DesktopUpdateInfo?> CheckAsync(string channel, string currentVersion, CancellationToken ct = default)
    {
        channel = NormalizeChannel(channel);
        using var req = new HttpRequestMessage(HttpMethod.Get, ManifestUrl(channel));
        using var res = await ManifestHttp.SendAsync(req, HttpCompletionOption.ResponseHeadersRead, ct);
        if (res.StatusCode != HttpStatusCode.OK) throw new HttpRequestException("update_manifest_unavailable");
        var uri = res.RequestMessage?.RequestUri;
        if (uri is null || uri.Scheme != Uri.UriSchemeHttps || !uri.AbsoluteUri.StartsWith(OfficialManifestPrefix, StringComparison.Ordinal)) throw new InvalidDataException("unexpected_manifest_url");
        using var stream = await res.Content.ReadAsStreamAsync(ct);
        using var ms = new MemoryStream();
        var buf = new byte[4096]; int n;
        while ((n = await stream.ReadAsync(buf, ct)) > 0) { if (ms.Length + n > MaxManifestBytes) throw new InvalidDataException("manifest_too_large"); ms.Write(buf, 0, n); }
        return ParseManifest(Encoding.UTF8.GetString(ms.ToArray()), channel, currentVersion);
    }

    internal static DesktopUpdateInfo? ParseManifest(string json, string expectedChannel, string currentVersion)
    {
        expectedChannel = NormalizeChannel(expectedChannel);
        using var doc = JsonDocument.Parse(json);
        var root = doc.RootElement;
        if (root.ValueKind != JsonValueKind.Object) throw new InvalidDataException("bad_manifest");
        if (!root.TryGetProperty("schema", out var schema) || schema.ValueKind != JsonValueKind.Number || !schema.TryGetInt32(out int schemaValue) || schemaValue != 1) throw new InvalidDataException("bad_schema");
        if (GetString(root, "product") != "FluxShell.Desktop") throw new InvalidDataException("bad_product");
        if (GetString(root, "channel") != expectedChannel) throw new InvalidDataException("bad_channel");
        if (!root.TryGetProperty("available", out var available) || (available.ValueKind != JsonValueKind.True && available.ValueKind != JsonValueKind.False)) throw new InvalidDataException("bad_available");
        if (!available.GetBoolean()) return null;
        string version = GetString(root, "version");
        string url = GetString(root, "url");
        string releaseUrl = GetString(root, "releaseUrl");
        string sha256 = GetString(root, "sha256");
        string notes = GetString(root, "notes");
        if (!IsValidVersion(version)) throw new InvalidDataException("bad_version");
        if (!url.StartsWith(OfficialDownloadPrefix, StringComparison.Ordinal) || url.Contains("..", StringComparison.Ordinal) || !Uri.TryCreate(url, UriKind.Absolute, out var u) || u.Scheme != Uri.UriSchemeHttps || !u.AbsolutePath.EndsWith(".exe", StringComparison.OrdinalIgnoreCase)) throw new InvalidDataException("bad_url");
        if (!releaseUrl.StartsWith(OfficialReleasePrefix, StringComparison.Ordinal) || !Uri.TryCreate(releaseUrl, UriKind.Absolute, out var ru) || ru.Scheme != Uri.UriSchemeHttps) throw new InvalidDataException("bad_release_url");
        string expectedName = $"FluxShell-{version}-Setup-x64.exe";
        if (!string.Equals(Path.GetFileName(u.LocalPath), expectedName, StringComparison.Ordinal)) throw new InvalidDataException("bad_url");
        if (!Regex.IsMatch(sha256, "^[a-f0-9]{64}$")) throw new InvalidDataException("bad_sha256");
        if (!root.TryGetProperty("size", out var sizeEl) || sizeEl.ValueKind != JsonValueKind.Number || !sizeEl.TryGetInt64(out long size) || size <= 0 || size > MaxInstaller) throw new InvalidDataException("bad_size");
        if (notes.Length > 8192) throw new InvalidDataException("bad_notes");
        if (CompareVersions(version, currentVersion) <= 0) return null;
        return new DesktopUpdateInfo(expectedChannel, version, url, releaseUrl, sha256, size, notes);
    }

    internal static string GetString(JsonElement root, string name) => root.TryGetProperty(name, out var v) && v.ValueKind == JsonValueKind.String ? v.GetString() ?? "" : "";

    internal static bool IsValidVersion(string v) => Regex.IsMatch(v ?? "", "^[0-9]+\\.[0-9]+\\.[0-9]+(?:-alpha\\.[0-9]+(?:\\.[0-9]+)*)?$") && v!.Length <= 64;

    // Returns >0 when a is newer than b. Stable (no prerelease) > prerelease; alpha numbers compared numerically.
    internal static int CompareVersions(string a, string b)
    {
        var ma = Regex.Match(a ?? "", "^([0-9]+)\\.([0-9]+)\\.([0-9]+)(?:-alpha\\.([0-9]+(?:\\.[0-9]+)*))?$");
        var mb = Regex.Match(b ?? "", "^([0-9]+)\\.([0-9]+)\\.([0-9]+)(?:-alpha\\.([0-9]+(?:\\.[0-9]+)*))?$");
        if (!ma.Success || !mb.Success) return string.CompareOrdinal(a, b);
        for (int i = 1; i <= 3; i++)
        {
            int x = int.Parse(ma.Groups[i].Value), y = int.Parse(mb.Groups[i].Value);
            if (x != y) return x.CompareTo(y);
        }
        bool sa = ma.Groups[4].Success, sb = mb.Groups[4].Success;
        if (!sa && !sb) return 0;
        if (!sa) return 1;
        if (!sb) return -1;
        var pa = ma.Groups[4].Value.Split('.').Select(int.Parse).ToArray();
        var pb = mb.Groups[4].Value.Split('.').Select(int.Parse).ToArray();
        for (int i = 0; i < Math.Min(pa.Length, pb.Length); i++) if (pa[i] != pb[i]) return pa[i].CompareTo(pb[i]);
        return pa.Length.CompareTo(pb.Length);
    }

    internal static string UpdatesDirectory => Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "FluxShell", "updates");

    internal static async Task<string> DownloadAndVerifyAsync(DesktopUpdateInfo update, IProgress<int>? progress = null, CancellationToken ct = default)
    {
        if (!update.Url.StartsWith(OfficialDownloadPrefix, StringComparison.Ordinal) || !Uri.TryCreate(update.Url, UriKind.Absolute, out var start) || start.Scheme != Uri.UriSchemeHttps) throw new InvalidDataException("bad_url");
        string expectedName = $"FluxShell-{update.Version}-Setup-x64.exe";
        if (!string.Equals(Path.GetFileName(start.LocalPath), expectedName, StringComparison.Ordinal)) throw new InvalidDataException("bad_url");
        Directory.CreateDirectory(UpdatesDirectory);
        string final = Path.Combine(UpdatesDirectory, expectedName);
        string part = final + ".part";
        try
        {
            using var req = new HttpRequestMessage(HttpMethod.Get, start);
            using var res = await DownloadHttp.SendAsync(req, HttpCompletionOption.ResponseHeadersRead, ct);
            if (res.StatusCode != HttpStatusCode.OK) throw new HttpRequestException("update_download_failed");
            var finalUri = res.RequestMessage?.RequestUri;
            if (finalUri is null || finalUri.Scheme != Uri.UriSchemeHttps) throw new InvalidDataException("bad_redirect");
            if (res.Content.Headers.ContentLength is long declared && declared != update.Size) throw new InvalidDataException("size_mismatch");
            using (var input = await res.Content.ReadAsStreamAsync(ct))
            using (var output = new FileStream(part, FileMode.Create, FileAccess.Write, FileShare.None))
            using (var sha = IncrementalHash.CreateHash(HashAlgorithmName.SHA256))
            {
                var buf = new byte[81920]; long total = 0; int n;
                while ((n = await input.ReadAsync(buf, ct)) > 0)
                {
                    total += n;
                    if (total > update.Size) throw new InvalidDataException("size_mismatch");
                    output.Write(buf, 0, n);
                    sha.AppendData(buf, 0, n);
                    if (update.Size > 0) progress?.Report((int)Math.Min(100, total * 100 / update.Size));
                }
                await output.FlushAsync(ct);
                if (total != update.Size) throw new InvalidDataException("size_mismatch");
                string digest = Convert.ToHexString(sha.GetHashAndReset()).ToLowerInvariant();
                if (!string.Equals(digest, update.Sha256, StringComparison.Ordinal)) throw new InvalidDataException("checksum_mismatch");
            }
            File.Move(part, final, true);
            return final;
        }
        catch
        {
            try { if (File.Exists(part)) File.Delete(part); } catch { }
            throw;
        }
    }

    /// <summary>True when Windows can read an Authenticode certificate from the file. Unsigned alpha builds return false; SHA-256 is always verified separately.</summary>
    internal static bool HasAuthenticodeSignature(string path)
    {
        try { using var _ = System.Security.Cryptography.X509Certificates.X509Certificate.CreateFromSignedFile(path); return true; }
        catch { return false; }
    }
}
