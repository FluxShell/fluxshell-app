using System.Collections.Concurrent;
using System.IO;
using System.Text;
using System.Text.Json;
using System.Text.RegularExpressions;

namespace FluxShell.Desktop.Services;

/// <summary>Normalizes legacy and current SSH profile authentication modes.</summary>
internal static class SshAuthMode
{
    internal static string Effective(Profile profile)
    {
        if (string.Equals(profile.AuthMode, "password", StringComparison.OrdinalIgnoreCase)) return "password";
        if (!string.IsNullOrWhiteSpace(profile.Key)) return "key";
        return "agent";
    }
}

internal sealed record SessionSecret(string Password, string Passphrase);

/// <summary>
/// Holds secrets entered by the user with "Remember ..." disabled. They are never written to disk
/// and disappear when the process exits; remembered secrets live DPAPI-protected in desktop.json.
/// </summary>
internal static class SessionSecretStore
{
    static readonly ConcurrentDictionary<Guid, SessionSecret> Secrets = new();

    internal static void Set(Guid id, string? password, string? passphrase)
    {
        password ??= "";
        passphrase ??= "";
        if (password.Length == 0 && passphrase.Length == 0) Secrets.TryRemove(id, out _);
        else Secrets[id] = new SessionSecret(password, passphrase);
    }

    internal static SessionSecret? Get(Guid id) => Secrets.TryGetValue(id, out var secret) ? secret : null;
    internal static void Remove(Guid id) => Secrets.TryRemove(id, out _);
    internal static void Clear() => Secrets.Clear();

    internal static (string Password, string Passphrase) Resolve(Profile profile)
    {
        string password = SecretProtector.Unprotect(profile.EncryptedPassword);
        string passphrase = SecretProtector.Unprotect(profile.EncryptedPassphrase);
        if (Secrets.TryGetValue(profile.Id, out var transient))
        {
            if (password.Length == 0) password = transient.Password;
            if (passphrase.Length == 0) passphrase = transient.Passphrase;
        }
        return (password ?? "", passphrase ?? "");
    }
}

internal sealed class SshAskPassHop
{
    public string Role { get; set; } = "";
    public string Host { get; set; } = "";
    public string User { get; set; } = "";
    public int Port { get; set; }
    public string KeyPath { get; set; } = "";
    public string Password { get; set; } = "";
    public string Passphrase { get; set; } = "";
}

internal sealed class SshAskPassPayload
{
    public List<SshAskPassHop> Hops { get; set; } = [];
}

/// <summary>
/// Resolves SSH server passwords and private-key passphrases separately, builds the encrypted
/// askpass payload passed to child OpenSSH processes, and answers OpenSSH askpass prompts.
/// </summary>
internal static class SshCredentialResolver
{
    const string PayloadVariable = "FLUXSHELL_ASKPASS_PAYLOAD";
    static readonly Regex SingleQuoted = new(@"'([^']+)'", RegexOptions.Compiled);
    static readonly Regex DoubleQuoted = new("\"([^\"]+)\"", RegexOptions.Compiled);

    /// <summary>Test hook: use the freshly built FluxShell.Desktop.exe as askpass from Checks.exe.</summary>
    internal static string? AskPassExecutableOverride { get; set; }

    internal static string AskPassExecutable =>
        !string.IsNullOrWhiteSpace(AskPassExecutableOverride)
            ? AskPassExecutableOverride!
            : Environment.ProcessPath ?? "";

    static SshAskPassHop BuildHop(string role, Profile profile)
    {
        var (password, passphrase) = SessionSecretStore.Resolve(profile);
        string mode = SshAuthMode.Effective(profile);
        bool hasKey = !string.IsNullOrEmpty(profile.Key);
        return new SshAskPassHop
        {
            Role = role,
            Host = profile.Host,
            User = profile.User,
            Port = profile.Port,
            KeyPath = profile.Key,
            Password = mode == "password" ? password : "",
            Passphrase = mode == "key" && hasKey ? passphrase : ""
        };
    }

    internal static SshAskPassPayload BuildPayload(Profile profile, DesktopState? state)
    {
        var payload = new SshAskPassPayload();
        Profile? jump = null;
        if (profile.JumpProfileId is Guid jumpId && state is not null)
            jump = state.Profiles.FirstOrDefault(p => p.Id == jumpId);
        if (jump is not null) payload.Hops.Add(BuildHop("jump", jump));
        payload.Hops.Add(BuildHop("target", profile));
        return payload;
    }

    internal static bool HasSecret(SshAskPassPayload payload) =>
        payload.Hops.Any(h => h.Password.Length > 0 || h.Passphrase.Length > 0);

    internal static bool IsHostTrusted(string? knownHostsPath, Profile profile, DesktopState? state)
    {
        if (string.IsNullOrWhiteSpace(knownHostsPath)) return false;
        string stateDir = Path.GetDirectoryName(knownHostsPath) ?? "";
        if (stateDir.Length == 0) return false;
        if (!SshKeyService.IsHostTrusted(stateDir, profile.Host, profile.Port)) return false;
        if (profile.JumpProfileId is Guid jumpId && state?.Profiles.FirstOrDefault(p => p.Id == jumpId) is { } jump)
            return SshKeyService.IsHostTrusted(stateDir, jump.Host, jump.Port);
        return true;
    }

    /// <summary>
    /// Creates askpass environment variables only when a usable secret exists. In interactive mode
    /// askpass is forced only for already trusted hosts, so an unknown host key is still confirmed
    /// by the user in the terminal and is never auto-accepted.
    /// </summary>
    internal static Dictionary<string, string>? BuildAskPassEnvironment(
        Profile profile, DesktopState? state, string? knownHostsPath, bool interactive)
    {
        var payload = BuildPayload(profile, state);
        if (!HasSecret(payload)) return null;
        if (interactive && !IsHostTrusted(knownHostsPath, profile, state)) return null;
        string exe = AskPassExecutable;
        if (string.IsNullOrWhiteSpace(exe) || !File.Exists(exe)) return null;
        string protectedPayload;
        try { protectedPayload = SecretProtector.Protect(JsonSerializer.Serialize(payload)); }
        catch { return null; }
        if (protectedPayload.Length == 0) return null;

        var env = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase)
        {
            ["SSH_ASKPASS"] = exe,
            ["SSH_ASKPASS_REQUIRE"] = "force",
            ["DISPLAY"] = "fluxshell",
            ["FLUXSHELL_ASKPASS"] = "1",
            [PayloadVariable] = protectedPayload,
            ["FLUXSHELL_ASKPASS_PROFILE"] = profile.Id.ToString()
        };
        if (profile.JumpProfileId is Guid jumpId) env["FLUXSHELL_ASKPASS_JUMP"] = jumpId.ToString();
        if (!string.IsNullOrWhiteSpace(knownHostsPath))
        {
            string? dir = Path.GetDirectoryName(knownHostsPath);
            if (!string.IsNullOrEmpty(dir)) env["FLUXSHELL_ASKPASS_STATE"] = Path.Combine(dir, "desktop.json");
        }
        return env;
    }

    internal static string ResolvePrompt(string? prompt, SshAskPassPayload payload)
    {
        string p = (prompt ?? "").Trim();
        string lower = p.ToLowerInvariant();
        // Host-key confirmation must always be answered by the user, never by askpass.
        if (lower.Contains("yes/no") || lower.Contains("continue connecting") || lower.Contains("fingerprint") ||
            lower.Contains("are you sure"))
            return "";

        bool passphrasePrompt = lower.Contains("passphrase") || lower.Contains("парольная фраза") ||
            (lower.Contains("private key") && lower.Contains("пароль"));
        if (passphrasePrompt)
        {
            string path = ExtractQuotedPath(p);
            var withPass = payload.Hops.Where(h => h.Passphrase.Length > 0).ToList();
            if (path.Length > 0)
            {
                var exact = payload.Hops.FirstOrDefault(h => SamePath(h.KeyPath, path) && h.Passphrase.Length > 0);
                if (exact is not null) return exact.Passphrase;
                if (payload.Hops.Any(h => SamePath(h.KeyPath, path))) return "";
                string fileName = Path.GetFileName(NormalizePath(path));
                var byName = withPass.Where(h => string.Equals(
                    Path.GetFileName(NormalizePath(h.KeyPath)), fileName, StringComparison.OrdinalIgnoreCase)).ToList();
                if (byName.Count == 1) return byName[0].Passphrase;
                return "";
            }
            return withPass.Count == 1 ? withPass[0].Passphrase : "";
        }

        bool passwordPrompt = lower.Contains("password") || lower.Contains("пароль") || lower.Contains("passcode");
        if (passwordPrompt)
        {
            var withPassword = payload.Hops.Where(h => h.Password.Length > 0).ToList();
            if (withPassword.Count == 0) return "";
            foreach (var hop in withPassword)
            {
                string target = (hop.User.Length > 0 ? hop.User + "@" : "") + hop.Host;
                if (target.Length > 1 && p.Contains(target, StringComparison.OrdinalIgnoreCase)) return hop.Password;
            }
            foreach (var hop in withPassword)
                if (hop.Host.Length > 0 && p.Contains(hop.Host, StringComparison.OrdinalIgnoreCase)) return hop.Password;
            if (withPassword.Count == 1) return withPassword[0].Password;
            foreach (var hop in withPassword)
                if (hop.User.Length > 0 && p.Contains(hop.User, StringComparison.OrdinalIgnoreCase)) return hop.Password;
            // A generic prompt while ProxyJump authenticates the bastion first.
            var jump = withPassword.FirstOrDefault(h => h.Role == "jump");
            if (jump is not null) return jump.Password;
            return withPassword[0].Password;
        }
        return "";
    }

    static string ExtractQuotedPath(string prompt)
    {
        var m = SingleQuoted.Match(prompt);
        if (m.Success) return m.Groups[1].Value.Trim();
        m = DoubleQuoted.Match(prompt);
        return m.Success ? m.Groups[1].Value.Trim() : "";
    }

    static string NormalizePath(string path) => (path ?? "").Trim().Replace('/', '\\');

    static bool SamePath(string a, string b)
    {
        string na = NormalizePath(a), nb = NormalizePath(b);
        if (na.Length == 0 || nb.Length == 0) return false;
        if (string.Equals(na, nb, StringComparison.OrdinalIgnoreCase)) return true;
        try
        {
            return string.Equals(Path.GetFullPath(na), Path.GetFullPath(nb), StringComparison.OrdinalIgnoreCase);
        }
        catch { return false; }
    }

    internal static int RunAskPass(string[] args)
    {
        try
        {
            string prompt = args.FirstOrDefault(a => !string.IsNullOrWhiteSpace(a) && !a.StartsWith("--", StringComparison.Ordinal)) ?? "";
            SshAskPassPayload? payload = null;
            string protectedPayload = Environment.GetEnvironmentVariable(PayloadVariable) ?? "";
            if (protectedPayload.Length > 0)
            {
                string json = SecretProtector.Unprotect(protectedPayload);
                if (json.Length > 0) payload = JsonSerializer.Deserialize<SshAskPassPayload>(json);
            }
            payload ??= LoadFallbackPayload();
            if (payload is null || payload.Hops.Count == 0) return 1;
            string secret = ResolvePrompt(prompt, payload);
            if (secret.Length == 0) return 1;
            WriteStandardOutput(secret);
            return 0;
        }
        catch { return 1; }
    }

    static SshAskPassPayload? LoadFallbackPayload()
    {
        string? statePath = Environment.GetEnvironmentVariable("FLUXSHELL_ASKPASS_STATE");
        string? profileId = Environment.GetEnvironmentVariable("FLUXSHELL_ASKPASS_PROFILE");
        if (string.IsNullOrWhiteSpace(statePath) || string.IsNullOrWhiteSpace(profileId) || !File.Exists(statePath)) return null;
        var state = DesktopState.Load(statePath);
        var profile = state.Profiles.FirstOrDefault(p => p.Id.ToString() == profileId);
        if (profile is null) return null;
        var payload = new SshAskPassPayload();
        string? jumpId = Environment.GetEnvironmentVariable("FLUXSHELL_ASKPASS_JUMP");
        var jump = jumpId is not null
            ? state.Profiles.FirstOrDefault(p => p.Id.ToString() == jumpId)
            : profile.JumpProfileId is Guid jid ? state.Profiles.FirstOrDefault(p => p.Id == jid) : null;
        if (jump is not null) payload.Hops.Add(BuildHop("jump", jump));
        payload.Hops.Add(BuildHop("target", profile));
        return payload;
    }

    static void WriteStandardOutput(string secret)
    {
        using var stdout = Console.OpenStandardOutput();
        byte[] bytes = new UTF8Encoding(false).GetBytes(secret + "\n");
        try
        {
            stdout.Write(bytes, 0, bytes.Length);
            stdout.Flush();
        }
        finally { Array.Clear(bytes); }
    }
}
