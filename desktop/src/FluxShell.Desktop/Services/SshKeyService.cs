using System.Diagnostics;
using System.IO;
using System.Text;
using System.Text.RegularExpressions;

namespace FluxShell.Desktop.Services;

internal sealed record SshKeyInfo(string Name, string Path, string PublicKey, bool Encrypted, string Algorithm);

internal sealed record HostKeyInfo(string Host, int Port, string KeyType, string Fingerprint, string RawLine);

internal static class SshKeyService
{
    static readonly Regex ValidName = new(@"\A[A-Za-z0-9_][A-Za-z0-9_.-]{0,63}\z");

    internal static string KeysDirectory(string stateDirectory) => Path.Combine(stateDirectory, "keys");
    internal static string KnownHosts(string stateDirectory) => Path.Combine(stateDirectory, "known_hosts");

    static void PrepareDirectory(string dir)
    {
        Directory.CreateDirectory(dir);
        var info = new DirectoryInfo(dir);
        if (info.LinkTarget is not null) throw new IOException("Key directory must not be a symlink");
    }

    internal static string ValidateName(string name)
    {
        name = name.Trim();
        if (!ValidName.IsMatch(name) || name.EndsWith(".pub", StringComparison.OrdinalIgnoreCase))
            throw new FormatException("Invalid key name / Недопустимое имя ключа");
        return name;
    }

    static async Task<(int Code, string Output, string Error)> RunAsync(string exe, IEnumerable<string> args, string? stdin = null, int timeoutMs = 15000)
    {
        var psi = new ProcessStartInfo(exe)
        {
            UseShellExecute = false,
            RedirectStandardOutput = true,
            RedirectStandardError = true,
            RedirectStandardInput = true,
            CreateNoWindow = true
        };
        foreach (var a in args) psi.ArgumentList.Add(a);
        using var proc = Process.Start(psi) ?? throw new IOException("Cannot start " + Path.GetFileName(exe));
        var errTask = proc.StandardError.ReadToEndAsync();
        var outTask = proc.StandardOutput.ReadToEndAsync();
        if (stdin is not null) await proc.StandardInput.WriteAsync(stdin);
        proc.StandardInput.Close();
        using var cts = new CancellationTokenSource(timeoutMs);
        try { await proc.WaitForExitAsync(cts.Token); }
        catch (OperationCanceledException) { try { proc.Kill(true); } catch { } throw new TimeoutException("ssh-keygen timeout"); }
        return (proc.ExitCode, await outTask, await errTask);
    }

    internal static async Task<SshKeyInfo> GenerateAsync(string directory, string name, string comment = "FluxShell")
    {
        name = ValidateName(name);
        PrepareDirectory(directory);
        string keyPath = Path.Combine(directory, name);
        if (File.Exists(keyPath) || File.Exists(keyPath + ".pub")) throw new IOException("Key already exists / Ключ уже существует");
        var (code, _, error) = await RunAsync(SshCommand.SshKeygenExe,
            ["-q", "-t", "ed25519", "-f", keyPath, "-N", "", "-C", comment]);
        if (code != 0 || !File.Exists(keyPath)) { try { File.Delete(keyPath); } catch { } throw new IOException("Key generation failed / Не удалось создать ключ: " + error.Trim()); }
        RestrictPermissions(keyPath);
        return Inspect(directory, name)!;
    }

    internal static async Task<SshKeyInfo> ImportAsync(string directory, string sourcePath, string name)
    {
        name = ValidateName(name);
        PrepareDirectory(directory);
        if (string.IsNullOrWhiteSpace(sourcePath) || !File.Exists(sourcePath)) throw new FileNotFoundException("Key file not found");
        var info = new FileInfo(sourcePath);
        if (info.Length is <= 0 or > 65536) throw new IOException("Key file size is not supported");
        string text = await File.ReadAllTextAsync(sourcePath);
        if (!text.Contains("PRIVATE KEY-----", StringComparison.Ordinal)) throw new IOException("Not a private key / Файл не является закрытым ключом");
        string dest = Path.Combine(directory, name);
        if (File.Exists(dest) || File.Exists(dest + ".pub")) throw new IOException("Key already exists / Ключ уже существует");
        string? temp = null;
        try
        {
            string normalized = text.Replace("\r\n", "\n");
            if (!normalized.EndsWith('\n')) normalized += "\n";
            temp = Path.Combine(directory, "." + name + "." + Guid.NewGuid().ToString("N") + ".tmp");
            await File.WriteAllTextAsync(temp, normalized, new UTF8Encoding(false));
            File.Move(temp, dest, false);
            temp = null;
            RestrictPermissions(dest);
            // Public keys are not secret. Prefer an adjacent .pub, otherwise extract the public
            // blob from OpenSSH private key format even when the private section is encrypted.
            string? publicLine = null;
            string sourcePub = sourcePath + ".pub";
            if (File.Exists(sourcePub))
            {
                try
                {
                    string candidate = (await File.ReadAllTextAsync(sourcePub)).Trim();
                    string[] parts = candidate.Split(' ', StringSplitOptions.RemoveEmptyEntries);
                    if (parts.Length >= 2 && IsPublicKeyLine(candidate)) publicLine = parts[0] + " " + parts[1];
                }
                catch { }
            }
            if (publicLine is null && TryReadOpenSshPublicKey(dest, out string derived)) publicLine = derived;
            if (publicLine is null)
            {
                try
                {
                    var (code, output, _) = await RunAsync(SshCommand.SshKeygenExe, ["-y", "-P", "", "-f", dest], timeoutMs: 5000);
                    if (code == 0 && IsPublicKeyLine(output.Trim())) publicLine = output.Trim();
                }
                catch { }
            }
            if (publicLine is not null)
                await File.WriteAllTextAsync(dest + ".pub", publicLine + " " + name + "\n", new UTF8Encoding(false));
            return Inspect(directory, name)!;
        }
        catch
        {
            if (temp is not null) try { File.Delete(temp); } catch { }
            throw;
        }
    }

    static void RestrictPermissions(string path)
    {
        if (!OperatingSystem.IsWindows()) { try { File.SetUnixFileMode(path, UnixFileMode.UserRead | UnixFileMode.UserWrite); } catch { } return; }
        try
        {
            var psi = new ProcessStartInfo(Path.Combine(Environment.SystemDirectory, "icacls.exe"))
            {
                UseShellExecute = false,
                CreateNoWindow = true,
                RedirectStandardOutput = true,
                RedirectStandardError = true
            };
            string user = Environment.UserDomainName + "\\" + Environment.UserName;
            psi.ArgumentList.Add(path);
            psi.ArgumentList.Add("/inheritance:r");
            psi.ArgumentList.Add("/grant:r");
            psi.ArgumentList.Add(user + ":(R)");
            using var proc = Process.Start(psi);
            if (proc is not null)
            {
                if (!proc.WaitForExit(5000)) { try { proc.Kill(true); } catch { } }
            }
        }
        catch { }
    }

    internal static SshKeyInfo? Inspect(string directory, string name)
    {
        string keyPath = Path.Combine(directory, name);
        if (!File.Exists(keyPath)) return null;
        string pub = "";
        string pubPath = keyPath + ".pub";
        if (File.Exists(pubPath))
        {
            try
            {
                string candidate = File.ReadAllText(pubPath).Trim();
                if (IsPublicKeyLine(candidate)) pub = candidate;
            }
            catch { }
        }
        string header = "";
        bool encrypted = false;
        try
        {
            string text = File.ReadAllText(keyPath);
            header = text.Split('\n', 2)[0].Trim();
            encrypted = header.Contains("ENCRYPTED", StringComparison.OrdinalIgnoreCase);
            if (text.Contains("BEGIN OPENSSH PRIVATE KEY", StringComparison.Ordinal))
            {
                if (TryParseOpenSshPrivate(text, out string cipher, out string derivedPublic))
                {
                    if (!string.Equals(cipher, "none", StringComparison.OrdinalIgnoreCase)) encrypted = true;
                    if (pub.Length == 0 && derivedPublic.Length > 0) pub = derivedPublic;
                }
            }
        }
        catch { }
        string algorithm = pub.Split(' ', 2)[0];
        if (string.IsNullOrEmpty(algorithm)) algorithm = "ssh-key";
        return new SshKeyInfo(name, keyPath, pub, encrypted, algorithm);
    }

    static bool IsPublicKeyLine(string value) =>
        value.StartsWith("ssh-", StringComparison.Ordinal) ||
        value.StartsWith("ecdsa-", StringComparison.Ordinal) ||
        value.StartsWith("sk-", StringComparison.Ordinal);

    static byte[]? DecodeOpenSshBody(string text)
    {
        var lines = text.Split('\n', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries);
        var body = new StringBuilder();
        bool inside = false;
        foreach (string line in lines)
        {
            if (line.StartsWith("-----BEGIN OPENSSH PRIVATE KEY-----", StringComparison.Ordinal)) { inside = true; continue; }
            if (line.StartsWith("-----END OPENSSH PRIVATE KEY-----", StringComparison.Ordinal)) break;
            if (inside) body.Append(line);
        }
        if (body.Length == 0) return null;
        return Convert.FromBase64String(body.ToString());
    }

    static bool TryReadOpenSshPublicKey(string path, out string publicKey)
    {
        publicKey = "";
        try
        {
            if (!File.Exists(path)) return false;
            if (!TryParseOpenSshPrivate(File.ReadAllText(path), out _, out string derived)) return false;
            publicKey = derived;
            return publicKey.Length > 0;
        }
        catch { return false; }
    }

    /// <summary>
    /// Parses the OpenSSH private key container enough to read cipher state and the embedded
    /// public key blob. The private section is never decrypted or modified here.
    /// </summary>
    static bool TryParseOpenSshPrivate(string text, out string cipher, out string publicKey)
    {
        cipher = "";
        publicKey = "";
        try
        {
            byte[] data = DecodeOpenSshBody(text) ?? [];
            byte[] magic = Encoding.ASCII.GetBytes("openssh-key-v1\0");
            if (data.Length < magic.Length || !data.AsSpan(0, magic.Length).SequenceEqual(magic)) return false;
            int pos = magic.Length;
            bool ReadBlob(out byte[] value)
            {
                value = [];
                if (pos + 4 > data.Length) return false;
                int len = (data[pos] << 24) | (data[pos + 1] << 16) | (data[pos + 2] << 8) | data[pos + 3];
                pos += 4;
                if (len < 0 || len > data.Length - pos) return false;
                value = data.AsSpan(pos, len).ToArray();
                pos += len;
                return true;
            }
            if (!ReadBlob(out byte[] cipherBytes)) return false;
            cipher = Encoding.ASCII.GetString(cipherBytes);
            if (!ReadBlob(out _)) return false; // kdfname
            if (!ReadBlob(out _)) return false; // kdfoptions
            if (pos + 4 > data.Length) return false;
            uint keyCount = (uint)((data[pos] << 24) | (data[pos + 1] << 16) | (data[pos + 2] << 8) | data[pos + 3]);
            pos += 4;
            if (keyCount == 0 || !ReadBlob(out byte[] publicBlob) || publicBlob.Length < 4) return false;
            int algLen = (publicBlob[0] << 24) | (publicBlob[1] << 16) | (publicBlob[2] << 8) | publicBlob[3];
            if (algLen <= 0 || 4 + algLen > publicBlob.Length) return false;
            string algorithm = Encoding.ASCII.GetString(publicBlob, 4, algLen);
            if (!(algorithm.StartsWith("ssh-", StringComparison.Ordinal) ||
                  algorithm.StartsWith("ecdsa-", StringComparison.Ordinal) ||
                  algorithm.StartsWith("sk-", StringComparison.Ordinal))) return false;
            publicKey = algorithm + " " + Convert.ToBase64String(publicBlob);
            return true;
        }
        catch { return false; }
    }

    internal static List<SshKeyInfo> List(string directory)
    {
        if (!Directory.Exists(directory)) return [];
        var result = new List<SshKeyInfo>();
        foreach (string file in Directory.EnumerateFiles(directory).OrderBy(f => f, StringComparer.OrdinalIgnoreCase))
        {
            string name = Path.GetFileName(file);
            if (name.StartsWith('.') || name.EndsWith(".pub")) continue;
            if (Inspect(directory, name) is { } info) result.Add(info);
        }
        return result;
    }

    internal static async Task<string> ReadPublicKeyAsync(SshKeyInfo key)
    {
        if (!string.IsNullOrWhiteSpace(key.PublicKey)) return key.PublicKey;
        string? directory = Path.GetDirectoryName(key.Path);
        if (!string.IsNullOrEmpty(directory) && Inspect(directory, key.Name) is { PublicKey.Length: > 0 } refreshed)
            return refreshed.PublicKey;
        var (code, output, _) = await RunAsync(SshCommand.SshKeygenExe, ["-y", "-P", "", "-f", key.Path], timeoutMs: 5000);
        if (code != 0 || !IsPublicKeyLine(output.Trim()))
            throw new IOException("Public key unavailable for this encrypted legacy key / Публичный ключ недоступен для зашифрованного ключа без .pub");
        return output.Trim();
    }

    internal static async Task<List<HostKeyInfo>> ScanHostAsync(string host, int port, int timeoutSeconds = 5)
    {
        if (string.IsNullOrWhiteSpace(host) || host.StartsWith('-') || !Regex.IsMatch(host, @"\A[a-zA-Z0-9:.\-]+\z"))
            throw new FormatException("Invalid host");
        if (port is < 1 or > 65535) throw new FormatException("Invalid port");
        var result = new List<HostKeyInfo>();
        var types = new[] { "ed25519", "ecdsa-sha2-nistp256", "rsa" };
        foreach (var type in types)
        {
            var psi = new ProcessStartInfo(SshCommand.SshKeyscanExe)
            {
                UseShellExecute = false,
                RedirectStandardOutput = true,
                RedirectStandardError = true,
                CreateNoWindow = true
            };
            psi.ArgumentList.Add("-T");
            psi.ArgumentList.Add(timeoutSeconds.ToString());
            psi.ArgumentList.Add("-p");
            psi.ArgumentList.Add(port.ToString());
            psi.ArgumentList.Add("-t");
            psi.ArgumentList.Add(type);
            psi.ArgumentList.Add(host);
            using var proc = Process.Start(psi);
            if (proc is null) continue;
            string output = await proc.StandardOutput.ReadToEndAsync();
            try { await proc.WaitForExitAsync().WaitAsync(TimeSpan.FromSeconds(timeoutSeconds + 3)); } catch { try { proc.Kill(true); } catch { } }
            foreach (string line in output.Split('\n', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries))
            {
                if (line.StartsWith('#') || string.IsNullOrWhiteSpace(line)) continue;
                string fp = await FingerprintAsync(line);
                if (fp.Length == 0) continue;
                var parts = line.Split(' ', 3);
                result.Add(new HostKeyInfo(host, port, parts.Length > 1 ? parts[1] : type, fp, line));
                break;
            }
        }
        if (result.Count == 0)
        {
            // Some Windows OpenSSH builds ship an older ssh-keyscan that cannot negotiate modern KEX
            // with newer servers. Fetch the host key with ssh.exe (host key exchange happens before auth).
            string tempKnown = Path.Combine(Path.GetTempPath(), "fluxshell-keyscan-" + Guid.NewGuid().ToString("N"));
            try
            {
                var psi = new ProcessStartInfo(SshCommand.SshExe)
                {
                    UseShellExecute = false,
                    RedirectStandardOutput = true,
                    RedirectStandardError = true,
                    CreateNoWindow = true
                };
                foreach (string arg in new[] { "-F", "none", "-o", "StrictHostKeyChecking=accept-new", "-o", "UserKnownHostsFile=" + tempKnown,
                    "-o", "BatchMode=yes", "-o", "ConnectTimeout=" + timeoutSeconds, "-p", port.ToString(), "-l", Environment.UserName,
                    host, "true" }) psi.ArgumentList.Add(arg);
                using var proc = Process.Start(psi);
                if (proc is not null)
                {
                    try { await proc.WaitForExitAsync().WaitAsync(TimeSpan.FromSeconds(timeoutSeconds + 4)); } catch { try { proc.Kill(true); } catch { } }
                }
                if (File.Exists(tempKnown))
                {
                    foreach (string line in File.ReadAllLines(tempKnown))
                    {
                        if (string.IsNullOrWhiteSpace(line) || line.StartsWith('#')) continue;
                        var parts = line.Split(' ', 3);
                        if (parts.Length < 3) continue;
                        string fp = await FingerprintAsync(line);
                        if (fp.Length == 0) continue;
                        result.Add(new HostKeyInfo(host, port, parts[1], fp, line));
                    }
                }
            }
            finally { try { File.Delete(tempKnown); } catch { } }
        }
        // Deduplicate while preserving useful key types.
        return result.GroupBy(r => r.RawLine).Select(g => g.First()).ToList();
    }

    static async Task<string> FingerprintAsync(string knownHostLine)
    {
        try
        {
            var psi = new ProcessStartInfo(SshCommand.SshKeygenExe)
            {
                UseShellExecute = false,
                RedirectStandardInput = true,
                RedirectStandardOutput = true,
                RedirectStandardError = true,
                CreateNoWindow = true
            };
            psi.ArgumentList.Add("-lf");
            psi.ArgumentList.Add("-");
            using var proc = Process.Start(psi);
            if (proc is null) return "";
            await proc.StandardInput.WriteAsync(knownHostLine + "\n");
            proc.StandardInput.Close();
            string output = await proc.StandardOutput.ReadToEndAsync();
            await proc.WaitForExitAsync();
            var parts = output.Trim().Split(' ', StringSplitOptions.RemoveEmptyEntries);
            return parts.Length >= 2 ? parts[1] : output.Trim();
        }
        catch { return ""; }
    }

    internal static void TrustHostKeys(string stateDirectory, IEnumerable<HostKeyInfo> keys)
    {
        string path = KnownHosts(stateDirectory);
        Directory.CreateDirectory(stateDirectory);
        var existing = File.Exists(path) ? File.ReadAllLines(path).ToHashSet(StringComparer.Ordinal) : new HashSet<string>();
        foreach (var key in keys)
        {
            if (string.IsNullOrWhiteSpace(key.RawLine) || key.RawLine.Any(c => c < 32) || !existing.Add(key.RawLine)) continue;
            File.AppendAllText(path, key.RawLine + "\n");
        }
    }

    internal static bool IsHostTrusted(string stateDirectory, string host, int port)
    {
        string path = KnownHosts(stateDirectory);
        if (!File.Exists(path)) return false;
        string needle = port == 22 ? host : "[" + host + "]:" + port;
        return File.ReadLines(path).Any(l => l.StartsWith(needle + " ", StringComparison.Ordinal));
    }
}
