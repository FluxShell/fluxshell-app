using System.Globalization;
using System.IO;
using System.Text.Json;
using System.Text.RegularExpressions;
using FluxShell.Desktop.Services;

namespace FluxShell.Desktop;

internal sealed record Profile(Guid Id, string Name, string Host, string User, int Port, string Key)
{
    public string Group { get; init; } = "";
    public string AuthMode { get; init; } = "agent";
    public Guid? JumpProfileId { get; init; }
    public int KeepAlive { get; init; } = 30;
    public int ConnectTimeout { get; init; } = 10;
    public int ReconnectAttempts { get; init; } = 3;
    public bool PersistentTmux { get; init; }
    public string TmuxSession { get; init; } = "";
    public string EncryptedPassword { get; init; } = "";
    public string EncryptedPassphrase { get; init; } = "";
    public bool Favorite { get; init; }
    public long UpdatedAt { get; init; }

    internal string Target => (string.IsNullOrWhiteSpace(User) ? "" : User + "@") + Host + ":" + Port;
    public override string ToString() => Name;

    internal void Validate()
    {
        if (string.IsNullOrWhiteSpace(Name) || Name.Length > 64 || Host.StartsWith('-') ||
            Uri.CheckHostName(Host) == UriHostNameType.Unknown ||
            !Regex.IsMatch(Host, @"\A[a-zA-Z0-9:.\-]+\z") ||
            !Regex.IsMatch(User, @"\A[a-zA-Z0-9_.-]*\z") || Port is < 1 or > 65535)
            throw new FormatException("Invalid SSH profile / Некорректный профиль SSH");
        if (KeepAlive is < 5 or > 120 || ConnectTimeout is < 3 or > 60 || ReconnectAttempts is < 0 or > 10)
            throw new FormatException("Invalid SSH timings / Некорректные параметры SSH");
        if (Group.Length > 48 || Group.Any(char.IsControl))
            throw new FormatException("Invalid group / Некорректная группа");
        if (PersistentTmux)
        {
            string session = string.IsNullOrWhiteSpace(TmuxSession) ? DefaultTmuxSession(Name) : TmuxSession;
            if (!Regex.IsMatch(session, @"\A[A-Za-z0-9_-]{1,48}\z"))
                throw new FormatException("Invalid tmux session name / Некорректное имя tmux");
        }
        if (Key.Length > 0)
        {
            if (!Path.IsPathFullyQualified(Key) || Key.Any(char.IsControl) || Key.Contains('%') || Key.Contains('"'))
                throw new FormatException("Invalid key path / Некорректный путь к ключу");
        }
    }

    internal static string DefaultTmuxSession(string name)
    {
        var cleaned = Regex.Replace(name, @"[^A-Za-z0-9_-]+", "_").Trim('_');
        if (cleaned.Length == 0) cleaned = "workspace";
        return ("flux_" + cleaned).Length > 48 ? ("flux_" + cleaned)[..48] : "flux_" + cleaned;
    }

    internal string[] Arguments() => SshCommand.BuildArguments(this, null, interactive: true);

    internal Profile SanitizedForSync() => this with
    {
        Key = "",
        EncryptedPassword = "",
        EncryptedPassphrase = ""
    };
}

internal static class WindowsArguments
{
    internal static string Encode(IEnumerable<string> args) => string.Join(" ", args.Select(s =>
        "\"" + Regex.Replace(s, @"(\\*)(\""|$)", m => new string('\\', m.Groups[1].Length * 2) + (m.Groups[2].Length > 0 ? "\\\"" : "")) + "\""));
}

internal sealed record Workspace(string Name, string[] Sessions);

internal sealed record ConnectionHistoryEntry(
    string ProfileId,
    string ProfileName,
    string Target,
    long StartedAt,
    string Status,
    string Detail = "");

internal sealed record SyncDevice(
    string Id,
    string Name,
    string PublicKey,
    string Host,
    int Port,
    long TrustedAt,
    long LastSeen,
    bool AutoSync = false,
    string SignPub = "",
    string KexPub = "",
    int Protocol = 0,
    string Platform = "",
    string AppVersion = "",
    string Fingerprint = "",
    string LanHost = "",
    int LanPort = 0,
    string[]? Permissions = null,
    long PermissionsUpdatedAt = 0,
    string RelayDeviceId = "",
    bool RemoteAllowed = false,
    int RemotePort = 0)
{
    internal bool HasV2Keys => Protocol == 2 && !string.IsNullOrEmpty(SignPub) && !string.IsNullOrEmpty(KexPub);
    internal int EffectiveLanPort => LanPort > 0 ? LanPort : Port > 0 ? Port : 47823;
    /// <summary>Dedicated FluxShell Remote LAN port (47824 by default), advertised during pairing; never the sync port 47823.</summary>
    internal int EffectiveRemotePort => RemotePort > 0 ? RemotePort : 47824;
    internal string EffectiveLanHost => !string.IsNullOrWhiteSpace(LanHost) ? LanHost : Host;
    internal bool HasPermission(string permission) => Permissions is not null && Permissions.Contains(permission, StringComparer.Ordinal);
}

internal sealed record SyncHistoryEntry(
    long Time,
    string DeviceName,
    string Direction,
    string Status,
    string Summary,
    int Conflicts = 0,
    string Transport = "");

internal sealed record RemoteHistoryEntry(
    long Time,
    string DeviceName,
    string Direction,
    string Result,
    string Capabilities,
    long DurationSeconds = 0,
    long Bytes = 0,
    string Transport = "");

internal static class RemotePermissions
{
    internal static readonly string[] All = ["screen", "input", "terminal", "files-read", "files-write", "clipboard", "programs", "power", "monitoring"];
    internal static readonly string[] DefaultNone = [];
    internal static bool IsKnown(string permission) => Array.IndexOf(All, permission) >= 0;
}

internal sealed record AiConversation(
    string Id,
    string Title,
    string Provider,
    string Target,
    string Project,
    string SessionId,
    long UpdatedAt,
    string EncryptedTranscript);

internal sealed class SyncedSettings
{
    public string DefaultShell { get; set; } = "PowerShell";
    public int FontSize { get; set; } = 15;
    public bool ConfirmDelete { get; set; } = true;
    public long UpdatedAt { get; set; }
}

internal sealed class SyncPayload
{
    public string DeviceId { get; set; } = "";
    public string DeviceName { get; set; } = "";
    public long Timestamp { get; set; }
    public List<Profile> Profiles { get; set; } = [];
    public Dictionary<string, long> DeletedProfiles { get; set; } = [];
    public SyncedSettings Settings { get; set; } = new();
}

internal sealed record SyncMergeResult(
    List<Profile> Profiles,
    Dictionary<string, long> DeletedProfiles,
    SyncedSettings Settings,
    int Conflicts,
    int Added,
    int Updated,
    int Removed);

internal sealed class DesktopState
{
    internal static readonly string[] Shells = ["PowerShell", "CMD", "WSL"];
    public bool Russian { get; set; } = CultureInfo.CurrentUICulture.TwoLetterISOLanguageName == "ru";
    public string DefaultShell { get; set; } = "PowerShell";
    public int FontSize { get; set; } = 15;
    public bool ConfirmDelete { get; set; } = true;
    public string UpdateChannel { get; set; } = "alpha";
    public long SettingsUpdatedAt { get; set; }
    public List<Profile> Profiles { get; set; } = [];
    public List<string> Recent { get; set; } = [];
    public List<Workspace> Workspaces { get; set; } = [];
    public List<ConnectionHistoryEntry> ConnectionHistory { get; set; } = [];
    public List<SyncDevice> SyncDevices { get; set; } = [];
    public List<SyncHistoryEntry> SyncHistory { get; set; } = [];
    public Dictionary<string, long> DeletedProfiles { get; set; } = [];
    // ---- Sync 2.0 / Remote (additive, safe defaults; missing fields in old state files keep these values) ----
    public List<string> SyncCategories { get; set; } = ["profiles", "settings"];
    public bool SyncSecretsEnabled { get; set; }
    public bool SyncOnChange { get; set; } = true;
    public string SyncTransportMode { get; set; } = "auto";
    public string RelayUrl { get; set; } = "";
    public string RelayUsername { get; set; } = "";
    public string EncryptedRelaySessionToken { get; set; } = "";
    public string EncryptedRelayDeviceToken { get; set; } = "";
    public string RelayDeviceId { get; set; } = "";
    public string RelayDeviceName { get; set; } = "";
    public bool AllowCloudInAuto { get; set; }
    public bool LegacyV1Enabled { get; set; }
    public Dictionary<string, long> SyncTombstones { get; set; } = [];
    public List<Sync2Conflict> SyncPendingConflicts { get; set; } = [];
    public List<Sync2Item> SyncHeldTombstones { get; set; } = [];
    public bool RemoteEnabled { get; set; }
    public List<RemoteHistoryEntry> RemoteHistory { get; set; } = [];
    public List<string> SyncResolvedConflictsLog { get; set; } = [];
    public long SyncOnChangeUpdatedAt { get; set; }
    public string DeviceId { get; set; } = Guid.NewGuid().ToString("N");
    public string DeviceName { get; set; } = Environment.MachineName;
    public bool SyncAuto { get; set; }
    public int SyncIntervalMinutes { get; set; } = 5;
    public string AiProvider { get; set; } = "codex";
    public string AiTarget { get; set; } = "local";
    public string AiProject { get; set; } = "";
    public string AiModel { get; set; } = "";
    public string AiBaseUrl { get; set; } = "https://api.openai.com/v1";
    public string EncryptedAiKey { get; set; } = "";
    public double AiInputPricePerMillion { get; set; }
    public double AiOutputPricePerMillion { get; set; }
    public long AiTotalInputTokens { get; set; }
    public long AiTotalOutputTokens { get; set; }
    public double AiTotalCostUsd { get; set; }
    public List<AiConversation> AiHistory { get; set; } = [];

    internal static DesktopState Load(string path) => File.Exists(path)
        ? JsonSerializer.Deserialize<DesktopState>(File.ReadAllText(path)) ?? throw new InvalidDataException(path)
        : new();

    internal void Save(string path)
    {
        Directory.CreateDirectory(Path.GetDirectoryName(path)!);
        string temp = path + "." + Guid.NewGuid() + ".tmp";
        try { File.WriteAllText(temp, JsonSerializer.Serialize(this)); File.Move(temp, path, true); }
        finally { File.Delete(temp); }
    }

    internal void TouchSettings() => SettingsUpdatedAt = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();

    internal void Forget(Guid id)
    {
        string key = id.ToString();
        Profiles.RemoveAll(p => p.Id == id);
        Recent.Remove(key);
        Workspaces = Workspaces.Select(w => w with { Sessions = w.Sessions.Where(s => s != key).ToArray() })
            .Where(w => w.Sessions.Length > 0).ToList();
        DeletedProfiles[key] = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        // Profiles that used the removed profile as their jump host are detached instead of left broken.
        for (int i = 0; i < Profiles.Count; i++)
        {
            if (Profiles[i].JumpProfileId == id)
                Profiles[i] = Profiles[i] with { JumpProfileId = null, UpdatedAt = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds() };
        }
        SyncDevices = SyncDevices.ToList();
    }

    internal SyncPayload ToSyncPayload() => new()
    {
        DeviceId = DeviceId,
        DeviceName = DeviceName,
        Timestamp = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds(),
        Profiles = Profiles.Select(p => p.SanitizedForSync()).ToList(),
        DeletedProfiles = new Dictionary<string, long>(DeletedProfiles),
        Settings = new SyncedSettings
        {
            DefaultShell = DefaultShell,
            FontSize = FontSize,
            ConfirmDelete = ConfirmDelete,
            UpdatedAt = SettingsUpdatedAt
        }
    };

    internal SyncMergeResult MergeWith(SyncPayload remote, long now)
    {
        var mergedProfiles = Profiles.Select(p => p).ToDictionary(p => p.Id.ToString(), p => p);
        var touched = new HashSet<string>();
        var deleted = new Dictionary<string, long>(DeletedProfiles, StringComparer.Ordinal);
        int conflicts = 0, added = 0, updated = 0, removed = 0;

        foreach (var kv in remote.DeletedProfiles ?? [])
        {
            if (!deleted.TryGetValue(kv.Key, out long current) || kv.Value > current) deleted[kv.Key] = kv.Value;
        }
        var remoteProfiles = new Dictionary<string, Profile>(StringComparer.Ordinal);
        foreach (var profile in remote.Profiles ?? [])
        {
            string id = profile.Id.ToString();
            if (remoteProfiles.ContainsKey(id)) continue;
            var safe = profile.SanitizedForSync();
            safe = safe with { UpdatedAt = Math.Max(0, safe.UpdatedAt) };
            remoteProfiles[id] = safe;
        }

        foreach (var id in mergedProfiles.Keys.Concat(remoteProfiles.Keys).Distinct().ToList())
        {
            mergedProfiles.TryGetValue(id, out var local);
            remoteProfiles.TryGetValue(id, out var fromRemote);
            long localTomb = DeletedProfiles.TryGetValue(id, out long lt) ? lt : 0;
            long remoteTomb = remote.DeletedProfiles != null && remote.DeletedProfiles.TryGetValue(id, out long rt) ? rt : 0;
            long tomb = Math.Max(localTomb, remoteTomb);
            long localTime = local?.UpdatedAt ?? 0;
            long remoteTime = fromRemote?.UpdatedAt ?? 0;

            if (tomb > 0 && tomb >= Math.Max(localTime, remoteTime))
            {
                if (local is not null) { mergedProfiles.Remove(id); touched.Add(id); removed++; }
                deleted[id] = tomb;
                continue;
            }

            if (local is null && fromRemote is null) continue;
            Profile chosen;
            if (local is null) { chosen = fromRemote!; added++; touched.Add(id); }
            else if (fromRemote is null) { chosen = local; }
            else
            {
                if (localTime != remoteTime)
                {
                    chosen = localTime > remoteTime ? local : fromRemote;
                    if (localTime > remoteTime) { touched.Add(id); }
                    else { updated++; touched.Add(id); }
                }
                else
                {
                    string left = JsonSerializer.Serialize(local.SanitizedForSync());
                    string right = JsonSerializer.Serialize(fromRemote);
                    if (left == right) chosen = local;
                    else
                    {
                        conflicts++;
                        chosen = string.CompareOrdinal(left, right) >= 0 ? local : fromRemote;
                        if (!ReferenceEquals(chosen, local)) { updated++; touched.Add(id); }
                    }
                }
            }
            mergedProfiles[id] = chosen;
        }

        var settings = new SyncedSettings
        {
            DefaultShell = DefaultShell,
            FontSize = FontSize,
            ConfirmDelete = ConfirmDelete,
            UpdatedAt = SettingsUpdatedAt
        };
        if (remote.Settings is not null && remote.Settings.GlobalUpdatedAt() > settings.UpdatedAt)
        {
            settings = new SyncedSettings
            {
                DefaultShell = DesktopState.Shells.Contains(remote.Settings.DefaultShell) ? remote.Settings.DefaultShell : settings.DefaultShell,
                FontSize = Math.Clamp(remote.Settings.FontSize, 10, 32),
                ConfirmDelete = remote.Settings.ConfirmDelete,
                UpdatedAt = remote.Settings.GlobalUpdatedAt()
            };
        }

        // Include remote profiles without local timestamp changes in the merged result. The caller updates state from this result.
        var resultProfiles = mergedProfiles.Values
            .OrderBy(p => p.Group, StringComparer.OrdinalIgnoreCase)
            .ThenBy(p => p.Name, StringComparer.OrdinalIgnoreCase)
            .ToList();
        return new SyncMergeResult(resultProfiles, deleted, settings, conflicts, added, updated, removed);
    }

    internal void ApplyMerge(SyncMergeResult merge)
    {
        Profiles = merge.Profiles;
        DeletedProfiles = merge.DeletedProfiles;
        DefaultShell = merge.Settings.DefaultShell;
        FontSize = merge.Settings.FontSize;
        ConfirmDelete = merge.Settings.ConfirmDelete;
        SettingsUpdatedAt = Math.Max(SettingsUpdatedAt, merge.Settings.UpdatedAt);
        Recent = Recent.Where(k => Shells.Contains(k) || Profiles.Any(p => p.Id.ToString() == k)).ToList();
        Workspaces = Workspaces.Select(w => w with
        {
            Sessions = w.Sessions.Where(k => Shells.Contains(k) || Profiles.Any(p => p.Id.ToString() == k)).ToArray()
        }).Where(w => w.Sessions.Length > 0).ToList();
    }
}

internal static class SyncedSettingsExtensions
{
    internal static long GlobalUpdatedAt(this SyncedSettings settings) => settings.UpdatedAt;
}

internal static class LocalFiles
{
    internal static string Child(string dir, string name)
    {
        if (string.IsNullOrWhiteSpace(name) || name.EndsWith('.') || name.EndsWith(' ') ||
            name.IndexOfAny(Path.GetInvalidFileNameChars()) >= 0 ||
            Regex.IsMatch(name, @"^(CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])(\.|$)", RegexOptions.IgnoreCase))
            throw new IOException("Invalid name / Недопустимое имя");
        return Path.Combine(dir, name);
    }

    internal static void Create(string dir, string name)
    {
        var path = Child(dir, name);
        if (Directory.Exists(path)) throw new IOException(path);
        Directory.CreateDirectory(path);
    }

    internal static void CreateFile(string dir, string name)
    {
        var path = Child(dir, name);
        if (File.Exists(path) || Directory.Exists(path)) throw new IOException(path);
        using var stream = new FileStream(path, FileMode.CreateNew);
    }

    internal static void Rename(string path, string name)
    {
        var dest = Child(Path.GetDirectoryName(path)!, name);
        if (Directory.Exists(path)) Directory.Move(path, dest);
        else File.Move(path, dest);
    }

    internal static void Delete(string path)
    {
        if (Directory.Exists(path)) Directory.Delete(path, true);
        else File.Delete(path);
    }
}
