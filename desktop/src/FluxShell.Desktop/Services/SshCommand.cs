using System.Diagnostics;
using System.Globalization;
using System.IO;
using System.Text;

namespace FluxShell.Desktop.Services;

internal sealed record SshLaunch(string[] Arguments, string? ConfigPath, IReadOnlyDictionary<string, string> Environment)
{
    internal void Apply(ProcessStartInfo psi)
    {
        foreach (var arg in Arguments) psi.ArgumentList.Add(arg);
        foreach (var pair in Environment) psi.Environment[pair.Key] = pair.Value;
    }

    internal void Cleanup() => SshCommand.CleanupConfig(ConfigPath);
}

internal static class SshCommand
{
    internal static string OpenSshDirectory => Path.Combine(Environment.SystemDirectory, "OpenSSH");
    internal static string SshExe => Path.Combine(OpenSshDirectory, "ssh.exe");
    internal static string SshKeygenExe => Path.Combine(OpenSshDirectory, "ssh-keygen.exe");
    internal static string SshKeyscanExe => Path.Combine(OpenSshDirectory, "ssh-keyscan.exe");

    internal static Profile? ResolveJump(Profile profile, DesktopState? state)
    {
        if (profile.JumpProfileId is null || state is null) return null;
        var jump = state.Profiles.FirstOrDefault(p => p.Id == profile.JumpProfileId);
        if (jump is null) throw new FormatException("ProxyJump profile not found / Профиль ProxyJump не найден");
        if (jump.JumpProfileId is not null) throw new FormatException("Nested ProxyJump is not supported / Вложенный ProxyJump не поддерживается");
        jump.Validate();
        return jump;
    }

    internal static string JumpSpec(Profile jump)
    {
        string host = jump.Host.Contains(':') && !jump.Host.StartsWith('[') ? "[" + jump.Host + "]" : jump.Host;
        return (string.IsNullOrWhiteSpace(jump.User) ? "" : jump.User + "@") + host + ":" + jump.Port.ToString(CultureInfo.InvariantCulture);
    }

    /// <summary>
    /// Builds a private per-connection OpenSSH config. Each hop gets its own Host block so the
    /// target and the ProxyJump bastion can use completely independent keys, agent modes,
    /// usernames and passwords/passphrases. Only the target alias is passed on the command line.
    /// </summary>
    internal static SshLaunch BuildLaunch(
        Profile profile,
        DesktopState? state,
        bool interactive,
        string? remoteCommand = null,
        bool sftpSubsystem = false,
        string? knownHostsPath = null,
        int? connectTimeoutOverride = null)
    {
        profile.Validate();
        var jump = ResolveJump(profile, state);
        string? configDirectory = ResolveConfigDirectory(knownHostsPath);
        Directory.CreateDirectory(configDirectory);
        CleanupStaleConfigs(configDirectory);

        var askPassEnvironment = SshCredentialResolver.BuildAskPassEnvironment(profile, state, knownHostsPath, interactive);
        bool useAskPass = askPassEnvironment is not null;

        string token = Guid.NewGuid().ToString("N")[..12];
        string targetAlias = "fluxshell-target-" + token;
        string? jumpAlias = jump is null ? null : "fluxshell-jump-" + token;
        string configPath = Path.Combine(configDirectory, token + ".conf");

        string strict = interactive ? "ask" : "yes";
        var sb = new StringBuilder();
        AppendHostBlock(sb, targetAlias, profile, strict, interactive, useAskPass, knownHostsPath, connectTimeoutOverride, jumpAlias);
        if (jump is not null) AppendHostBlock(sb, jumpAlias!, jump, strict, interactive, useAskPass, knownHostsPath, null, null);
        File.WriteAllText(configPath, sb.ToString(), new UTF8Encoding(false));

        var args = new List<string> { "-F", configPath };
        if (interactive && !string.IsNullOrWhiteSpace(remoteCommand)) args.Add("-tt");
        if (sftpSubsystem) args.Add("-s");
        args.Add(targetAlias);
        if (sftpSubsystem) args.Add("sftp");
        else if (!string.IsNullOrWhiteSpace(remoteCommand)) args.Add(remoteCommand);

        var environment = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
        if (askPassEnvironment is not null)
            foreach (var pair in askPassEnvironment) environment[pair.Key] = pair.Value;
        environment["FLUXSHELL_SSH_CONFIG_PATH"] = configPath;
        return new SshLaunch(args.ToArray(), configPath, environment);
    }

    static string ResolveConfigDirectory(string? knownHostsPath)
    {
        if (!string.IsNullOrWhiteSpace(knownHostsPath))
        {
            string? stateDir = Path.GetDirectoryName(knownHostsPath);
            if (!string.IsNullOrEmpty(stateDir)) return Path.Combine(stateDir, ".ssh-config");
        }
        return Path.Combine(Path.GetTempPath(), "FluxShell-ssh-config");
    }

    static void AppendHostBlock(
        StringBuilder sb,
        string alias,
        Profile profile,
        string strictHostKeyChecking,
        bool interactive,
        bool useAskPass,
        string? knownHostsPath,
        int? connectTimeoutOverride,
        string? proxyJumpAlias)
    {
        string mode = SshAuthMode.Effective(profile);
        sb.Append("Host ").Append(alias).Append('\n');
        sb.Append("  HostName ").Append(profile.Host).Append('\n');
        if (!string.IsNullOrWhiteSpace(profile.User)) sb.Append("  User ").Append(profile.User).Append('\n');
        sb.Append("  Port ").Append(profile.Port.ToString(CultureInfo.InvariantCulture)).Append('\n');
        sb.Append("  StrictHostKeyChecking ").Append(strictHostKeyChecking).Append('\n');
        if (!string.IsNullOrWhiteSpace(knownHostsPath))
        {
            sb.Append("  UserKnownHostsFile ").Append(QuotePath(knownHostsPath)).Append('\n');
            sb.Append("  GlobalKnownHostsFile NUL\n");
        }
        sb.Append("  ConnectTimeout ").Append((connectTimeoutOverride ?? profile.ConnectTimeout).ToString(CultureInfo.InvariantCulture)).Append('\n');
        sb.Append("  ServerAliveInterval ").Append(Math.Clamp(profile.KeepAlive, 5, 120).ToString(CultureInfo.InvariantCulture)).Append('\n');
        sb.Append("  ServerAliveCountMax 3\n");
        // BatchMode disables askpass prompts in OpenSSH. It is used only when no remembered
        // password/passphrase is available, so noninteractive connections fail fast instead of hanging.
        if (!interactive && !useAskPass) sb.Append("  BatchMode yes\n");
        else if (useAskPass) sb.Append("  NumberOfPasswordPrompts 1\n");

        if (mode == "password")
        {
            sb.Append("  PubkeyAuthentication no\n");
            sb.Append("  PreferredAuthentications password,keyboard-interactive\n");
            sb.Append("  KbdInteractiveAuthentication yes\n");
        }
        else if (mode == "key")
        {
            sb.Append("  IdentitiesOnly yes\n");
            sb.Append("  IdentityFile ").Append(QuotePath(profile.Key)).Append('\n');
            sb.Append("  PreferredAuthentications publickey\n");
        }
        else
        {
            // SSH Agent and keys from the default OpenSSH locations stay available.
            sb.Append("  PreferredAuthentications publickey\n");
        }
        if (!string.IsNullOrWhiteSpace(proxyJumpAlias))
            sb.Append("  ProxyJump ").Append(proxyJumpAlias).Append('\n');
        sb.Append('\n');
    }

    static string QuotePath(string path)
    {
        string normalized = path.Replace('\\', '/').Replace("\"", "");
        return "\"" + normalized + "\"";
    }

    internal static void CleanupStaleConfigs(string? directory)
    {
        if (string.IsNullOrWhiteSpace(directory)) return;
        try
        {
            if (!Directory.Exists(directory)) return;
            DateTime cutoff = DateTime.UtcNow.AddHours(-24);
            foreach (string file in Directory.EnumerateFiles(directory, "*.conf"))
            {
                try { if (File.GetLastWriteTimeUtc(file) < cutoff) File.Delete(file); } catch { }
            }
        }
        catch { }
    }

    internal static void CleanupConfig(string? configPath)
    {
        if (string.IsNullOrWhiteSpace(configPath)) return;
        try
        {
            if (File.Exists(configPath) && configPath.EndsWith(".conf", StringComparison.OrdinalIgnoreCase))
                File.Delete(configPath);
        }
        catch { }
    }

    internal static string? ConfigPathFromEnvironment(IDictionary<string, string?> environment) =>
        environment.TryGetValue("FLUXSHELL_SSH_CONFIG_PATH", out string? path) ? path : null;

    internal static string[] BuildArguments(
        Profile profile,
        DesktopState? state,
        bool interactive,
        string? remoteCommand = null,
        bool sftpSubsystem = false,
        string? knownHostsPath = null,
        int? connectTimeoutOverride = null) =>
        BuildLaunch(profile, state, interactive, remoteCommand, sftpSubsystem, knownHostsPath, connectTimeoutOverride).Arguments;

    internal static string InteractiveTmuxCommand(Profile profile)
    {
        string session = string.IsNullOrWhiteSpace(profile.TmuxSession)
            ? Profile.DefaultTmuxSession(profile.Name)
            : profile.TmuxSession;
        return "exec tmux new-session -A -s '" + session.Replace("'", "'\\''") + "'";
    }

    internal static string ShellSingleQuote(string value) => "'" + value.Replace("'", "'\\''") + "'";
}
