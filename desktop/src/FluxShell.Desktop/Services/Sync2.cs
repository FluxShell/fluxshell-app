using System.IO;
using System.Text.Json;
using System.Text.Json.Serialization;

namespace FluxShell.Desktop.Services;

internal sealed class Sync2Item
{
    [JsonPropertyName("key")] public string Key { get; set; } = "";
    [JsonPropertyName("cat")] public string Cat { get; set; } = "";
    [JsonPropertyName("data")] public string Data { get; set; } = "";
    [JsonPropertyName("updatedAt")] public long UpdatedAt { get; set; }
    [JsonPropertyName("updatedBy")] public string UpdatedBy { get; set; } = "";
    [JsonPropertyName("deleted")] public bool Deleted { get; set; }

    internal Sync2Item Clone() => new() { Key = Key, Cat = Cat, Data = Data, UpdatedAt = UpdatedAt, UpdatedBy = UpdatedBy, Deleted = Deleted };
}

internal sealed class Sync2Doc
{
    public string SenderDeviceId { get; set; } = "";
    public string SenderName { get; set; } = "";
    public string Platform { get; set; } = "windows";
    public string AppVersion { get; set; } = "";
    public long GeneratedAt { get; set; }
    public List<string> Categories { get; set; } = [];
    public List<Sync2Item> Items { get; set; } = [];
}

internal sealed class Sync2Payload
{
    public string Kind { get; set; } = ""; // sync-offer | sync-ack
    public string RequestId { get; set; } = "";
    public int Protocol { get; set; } = 2;
    public Sync2Doc? Doc { get; set; }
}

internal sealed class Sync2Conflict
{
    public string Key { get; set; } = "";
    public string Cat { get; set; } = "";
    public Sync2Item? Local { get; set; }
    public Sync2Item? Remote { get; set; }
    public string Reason { get; set; } = "";
}

internal sealed class Sync2MergePlan
{
    internal List<Sync2Item> Items { get; init; } = [];
    internal List<Sync2Conflict> Pending { get; init; } = [];
    internal List<Sync2Item> HeldTombstones { get; init; } = [];
    internal List<string> MassDeletionHeld { get; init; } = [];
    internal int ResolvedConflicts { get; init; }
    internal int Added { get; init; }
    internal int Updated { get; init; }
    internal int Removed { get; init; }
    internal int HeldDeletions { get; init; }
    internal int Conflicts => Pending.Count + ResolvedConflicts;
}

internal static class Sync2Merge
{
    internal const string CatProfiles = "profiles";
    internal const string CatSettings = "settings";
    internal const string CatSecrets = "secrets";
    internal const string CatKeyMeta = "keymeta";
    internal static readonly long TombstoneRetentionMs = 30L * 24 * 3600 * 1000;
    internal const long ConcurrentWindowMs = 10 * 60 * 1000;

    internal static readonly string[] SelectableCategories = [CatProfiles, CatSettings, CatSecrets];

    internal static string EffectiveCategory(string cat) => cat == CatKeyMeta ? CatProfiles : cat;

    internal static bool IsAllowed(string cat, IReadOnlySet<string> allowed) =>
        cat == CatKeyMeta ? allowed.Contains(CatProfiles) : allowed.Contains(cat);

    internal static bool IsValidItem(Sync2Item? item)
    {
        if (item is null) return false;
        if (item.Key.Length is < 3 or > 160 || item.Data.Length > 64 * 1024) return false;
        if (item.UpdatedBy.Length > 64) return false;
        if (item.Deleted && item.Data.Length > 0) return false;
        switch (item.Cat)
        {
            case CatProfiles: return System.Text.RegularExpressions.Regex.IsMatch(item.Key, @"\Aprofile:[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}\z");
            case CatSecrets: return System.Text.RegularExpressions.Regex.IsMatch(item.Key, @"\Asecret:profile:[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}:(password|passphrase)\z");
            case CatSettings: return item.Key == "settings:terminal";
            case CatKeyMeta: return System.Text.RegularExpressions.Regex.IsMatch(item.Key, @"\Akeymeta:[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}\z");
            default: return false;
        }
    }

    static string HashOf(Sync2Item i) =>
        Convert.ToHexString(System.Security.Cryptography.SHA256.HashData(System.Text.Encoding.UTF8.GetBytes(i.UpdatedBy + "\n" + i.Data + "\n" + (i.Deleted ? "1" : "0"))));

    static bool IsConcurrent(Sync2Item a, Sync2Item b) => Math.Abs(a.UpdatedAt - b.UpdatedAt) <= ConcurrentWindowMs;

    /// <summary>
    /// Deterministic three-way merge of local items against a remote item set.
    /// Significant conflicts (delete-vs-modify within 10 minutes, concurrent secret edits) are held for the user.
    /// Mass deletion (>50% and >3 items of a category) is held until the user confirms.
    /// </summary>
    internal static Sync2MergePlan Merge(IReadOnlyDictionary<string, Sync2Item> local, IEnumerable<Sync2Item> remoteItems, long nowMs,
        IReadOnlySet<string> allowedCategories, IReadOnlySet<string> acceptMassDeletionCategories)
    {
        var result = local.ToDictionary(kv => kv.Key, kv => kv.Value.Clone(), StringComparer.Ordinal);
        var remote = new Dictionary<string, Sync2Item>(StringComparer.Ordinal);
        foreach (var raw in remoteItems)
        {
            if (!IsValidItem(raw)) continue;
            if (!IsAllowed(raw.Cat, allowedCategories)) continue;
            var item = raw.Clone();
            if (item.Deleted) item.Data = "";
            if (!remote.TryGetValue(item.Key, out var existing) || item.UpdatedAt > existing.UpdatedAt) remote[item.Key] = item;
        }

        // Pass 1: which remote tombstones would delete a live local item, and does any category trip the mass-deletion guard?
        var deletionCandidates = new Dictionary<string, List<Sync2Item>>(StringComparer.Ordinal);
        foreach (var r in remote.Values.Where(r => r.Deleted))
        {
            if (result.TryGetValue(r.Key, out var l) && !l.Deleted && r.UpdatedAt >= l.UpdatedAt)
            {
                string cat = r.Cat;
                if (!deletionCandidates.TryGetValue(cat, out var list)) deletionCandidates[cat] = list = [];
                list.Add(r);
            }
        }
        var heldCategories = new HashSet<string>(StringComparer.Ordinal);
        foreach (var (cat, list) in deletionCandidates)
        {
            int liveLocal = result.Values.Count(i => i.Cat == cat && !i.Deleted);
            if (list.Count > 3 && list.Count * 2 > liveLocal && !acceptMassDeletionCategories.Contains(cat)) heldCategories.Add(cat);
        }

        var pending = new List<Sync2Conflict>();
        var heldTombstones = new List<Sync2Item>();
        int added = 0, updated = 0, removed = 0, resolved = 0, heldDeletions = 0;

        foreach (var key in remote.Keys.OrderBy(k => k, StringComparer.Ordinal))
        {
            var r = remote[key];
            result.TryGetValue(key, out var l);
            if (r.Deleted && heldCategories.Contains(r.Cat))
            {
                // keep local; hold the tombstone for explicit user confirmation
                if (l is not null && !l.Deleted && r.UpdatedAt >= l.UpdatedAt) { heldTombstones.Add(r); heldDeletions++; }
                continue;
            }
            if (l is null)
            {
                result[key] = r.Clone();
                if (!r.Deleted) added++;
                continue;
            }
            if (r.Deleted && l.Deleted)
            {
                if (r.UpdatedAt > l.UpdatedAt) result[key] = r.Clone();
                continue;
            }
            if (r.Deleted != l.Deleted)
            {
                // Delete-vs-modify: the live record was changed AFTER the deletion was recorded, but only recently
                // (within the concurrency window) → the user must decide. Older re-creations simply win by timestamp;
                // a deletion that is newer than the last record change applies cleanly.
                var live = r.Deleted ? l : r;
                var tomb = r.Deleted ? r : l;
                bool liveIsNewer = live.UpdatedAt > tomb.UpdatedAt;
                if (liveIsNewer && live.UpdatedAt - tomb.UpdatedAt <= ConcurrentWindowMs)
                {
                    pending.Add(new Sync2Conflict { Key = key, Cat = r.Cat, Local = l.Clone(), Remote = r.Clone(), Reason = "delete-vs-modify" });
                    continue;
                }
                if (r.Deleted)
                {
                    if (!liveIsNewer) { result[key] = r.Clone(); removed++; }
                }
                else if (liveIsNewer) { result[key] = r.Clone(); updated++; }
                continue;
            }
            // both live
            if (string.Equals(l.Data, r.Data, StringComparison.Ordinal))
            {
                if (r.UpdatedAt > l.UpdatedAt) result[key] = r.Clone();
                continue;
            }
            bool secretConcurrent = r.Cat == CatSecrets && IsConcurrent(l, r);
            if (secretConcurrent)
            {
                pending.Add(new Sync2Conflict { Key = key, Cat = r.Cat, Local = l.Clone(), Remote = r.Clone(), Reason = "secret-concurrent" });
                continue;
            }
            if (r.UpdatedAt > l.UpdatedAt) { result[key] = r.Clone(); updated++; }
            else if (r.UpdatedAt < l.UpdatedAt) { /* local wins */ }
            else
            {
                // deterministic tie-break for non-significant conflicts
                resolved++;
                if (string.CompareOrdinal(HashOf(r), HashOf(l)) > 0) { result[key] = r.Clone(); updated++; }
            }
        }

        // Expire old tombstones; keep pending/recent ones.
        foreach (var key in result.Where(kv => kv.Value.Deleted && nowMs - kv.Value.UpdatedAt > TombstoneRetentionMs).Select(kv => kv.Key).ToList())
            result.Remove(key);

        return new Sync2MergePlan
        {
            Items = result.Values.OrderBy(i => i.Key, StringComparer.Ordinal).ToList(),
            Pending = pending,
            HeldTombstones = heldTombstones,
            MassDeletionHeld = heldCategories.OrderBy(c => c, StringComparer.Ordinal).ToList(),
            ResolvedConflicts = resolved, Added = added, Updated = updated, Removed = removed, HeldDeletions = heldDeletions
        };
    }
}

/// <summary>Converts DesktopState sections to/from Sync2Item records. Secrets are decrypted only inside this process for E2EE transport and re-protected on arrival.</summary>
internal static class Sync2Items
{
    internal static string ProfileKey(Guid id) => "profile:" + id.ToString();
    internal static string SecretKey(Guid id, string kind) => "secret:profile:" + id + ":" + kind;

    internal static HashSet<string> EffectiveCategories(DesktopState state)
    {
        var set = new HashSet<string>(StringComparer.Ordinal);
        foreach (var c in state.SyncCategories ?? [])
        {
            if (c == Sync2Merge.CatProfiles || c == Sync2Merge.CatSettings) set.Add(c);
            else if (c == Sync2Merge.CatSecrets && state.SyncSecretsEnabled) set.Add(c);
        }
        return set;
    }

    static long T(long value) => value > 0 ? value : 1;

    internal static Dictionary<string, Sync2Item> FromState(DesktopState state, string ownDeviceId, IReadOnlySet<string> categories)
    {
        var items = new Dictionary<string, Sync2Item>(StringComparer.Ordinal);
        long now = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        if (categories.Contains(Sync2Merge.CatProfiles))
        {
            foreach (var profile in state.Profiles)
            {
                var sanitized = profile with { EncryptedPassword = "", EncryptedPassphrase = "" };
                items[ProfileKey(profile.Id)] = new Sync2Item
                {
                    Key = ProfileKey(profile.Id), Cat = Sync2Merge.CatProfiles, Data = JsonSerializer.Serialize(sanitized),
                    UpdatedAt = T(profile.UpdatedAt), UpdatedBy = ownDeviceId
                };
                if (!string.IsNullOrWhiteSpace(profile.Key))
                {
                    string fileName;
                    try { fileName = Path.GetFileName(profile.Key.Replace('/', Path.DirectorySeparatorChar)); } catch { fileName = ""; }
                    items["keymeta:" + profile.Id] = new Sync2Item
                    {
                        Key = "keymeta:" + profile.Id, Cat = Sync2Merge.CatKeyMeta,
                        Data = JsonSerializer.Serialize(new Dictionary<string, string> { ["profileId"] = profile.Id.ToString(), ["fileName"] = fileName }),
                        UpdatedAt = T(profile.UpdatedAt), UpdatedBy = ownDeviceId
                    };
                }
            }
            foreach (var (key, ts) in state.DeletedProfiles)
            {
                if (!Guid.TryParse(key, out _)) continue;
                string itemKey = "profile:" + key.ToLowerInvariant();
                if (items.ContainsKey(itemKey)) continue; // an existing live profile supersedes an older deletion tombstone
                items[itemKey] = new Sync2Item { Key = itemKey, Cat = Sync2Merge.CatProfiles, UpdatedAt = Math.Max(1, ts), UpdatedBy = ownDeviceId, Deleted = true };
            }
        }
        if (categories.Contains(Sync2Merge.CatSettings))
        {
            var settings = new SyncedSettings
            {
                DefaultShell = state.DefaultShell, FontSize = state.FontSize, ConfirmDelete = state.ConfirmDelete, UpdatedAt = state.SettingsUpdatedAt
            };
            items["settings:terminal"] = new Sync2Item
            {
                Key = "settings:terminal", Cat = Sync2Merge.CatSettings, Data = JsonSerializer.Serialize(settings),
                UpdatedAt = T(state.SettingsUpdatedAt), UpdatedBy = ownDeviceId
            };
        }
        if (categories.Contains(Sync2Merge.CatSecrets))
        {
            foreach (var profile in state.Profiles)
            {
                AddSecret(items, profile, "password", profile.EncryptedPassword, ownDeviceId, state);
                AddSecret(items, profile, "passphrase", profile.EncryptedPassphrase, ownDeviceId, state);
            }
            foreach (var (key, ts) in state.SyncTombstones)
            {
                if (!key.StartsWith("secret:profile:", StringComparison.Ordinal) || items.ContainsKey(key)) continue;
                items[key] = new Sync2Item { Key = key, Cat = Sync2Merge.CatSecrets, UpdatedAt = Math.Max(1, ts), UpdatedBy = ownDeviceId, Deleted = true };
            }
        }
        // Tombstones for non-profile keys (secret tombstones when secrets disabled are dropped from the plan; they stay in state).
        foreach (var (key, ts) in state.SyncTombstones)
        {
            if (items.ContainsKey(key)) continue;
            if (key.StartsWith("secret:profile:", StringComparison.Ordinal) && !categories.Contains(Sync2Merge.CatSecrets)) continue;
            items[key] = new Sync2Item { Key = key, Cat = Sync2Merge.CatSecrets, UpdatedAt = Math.Max(1, ts), UpdatedBy = ownDeviceId, Deleted = true };
        }
        _ = now;
        return items;
    }

    static void AddSecret(Dictionary<string, Sync2Item> items, Profile profile, string kind, string encrypted, string ownDeviceId, DesktopState state)
    {
        string key = SecretKey(profile.Id, kind);
        if (!string.IsNullOrEmpty(encrypted))
        {
            try
            {
                string plaintext = SecretProtector.Unprotect(encrypted);
                items[key] = new Sync2Item
                {
                    Key = key, Cat = Sync2Merge.CatSecrets, Data = JsonSerializer.Serialize(new Dictionary<string, string> { ["value"] = plaintext }),
                    UpdatedAt = T(profile.UpdatedAt), UpdatedBy = ownDeviceId
                };
                return;
            }
            catch { return; } // never export undecryptable blobs
        }
        if (state.SyncTombstones.TryGetValue(key, out long ts))
            items[key] = new Sync2Item { Key = key, Cat = Sync2Merge.CatSecrets, UpdatedAt = Math.Max(1, ts), UpdatedBy = ownDeviceId, Deleted = true };
    }

    static Profile? ValidateSyncedProfile(Profile p, Guid expectedId)
    {
        if (p.Id != expectedId) return null;
        if (string.IsNullOrWhiteSpace(p.Name) || p.Name.Length > 64) return null;
        if (string.IsNullOrEmpty(p.Host) || p.Host.Length > 255 || p.Host.StartsWith('-') || !System.Text.RegularExpressions.Regex.IsMatch(p.Host, @"\A[a-zA-Z0-9:.\-]+\z")) return null;
        if (p.User.Length > 64 || !System.Text.RegularExpressions.Regex.IsMatch(p.User, @"\A[a-zA-Z0-9_.-]*\z")) return null;
        if (p.Port is < 1 or > 65535) return null;
        if (p.KeepAlive is < 5 or > 120 || p.ConnectTimeout is < 3 or > 60 || p.ReconnectAttempts is < 0 or > 10) return null;
        if ((p.Group?.Length ?? 0) > 48 || (p.Group ?? "").Any(char.IsControl)) return null;
        string key = p.Key ?? "";
        bool localKeyPath = key.Length <= 512 && Path.IsPathFullyQualified(key) && !key.Any(char.IsControl) && !key.Contains('%') && !key.Contains('"');
        string tmux = string.IsNullOrWhiteSpace(p.TmuxSession) ? Profile.DefaultTmuxSession(p.Name) : p.TmuxSession;
        if (p.PersistentTmux && !System.Text.RegularExpressions.Regex.IsMatch(tmux, @"\A[A-Za-z0-9_-]{1,48}\z")) return null;
        string auth = p.AuthMode is "agent" or "key" or "password" ? p.AuthMode : "agent";
        return p with
        {
            Key = localKeyPath ? key : "", EncryptedPassword = "", EncryptedPassphrase = "", AuthMode = auth,
            TmuxSession = p.PersistentTmux ? tmux : "", Group = p.Group ?? "", Favorite = p.Favorite
        };
    }

    /// <summary>Apply merged items to DesktopState for the effective categories. Other sections are left untouched.</summary>
    internal static void ApplyToState(DesktopState state, IReadOnlyList<Sync2Item> items, string ownDeviceId, IReadOnlySet<string> effectiveCategories)
    {
        _ = ownDeviceId;
        var existingSecrets = state.Profiles.ToDictionary(p => p.Id, p => (p.EncryptedPassword, p.EncryptedPassphrase));
        var tombstones = new Dictionary<string, long>(state.SyncTombstones, StringComparer.Ordinal);
        var touchedTombstoneKeys = new HashSet<string>(StringComparer.Ordinal);

        if (effectiveCategories.Contains(Sync2Merge.CatProfiles))
        {
            var profiles = new List<Profile>();
            var deleted = new Dictionary<string, long>(StringComparer.Ordinal);
            var secretUpdates = new Dictionary<string, string?>(StringComparer.Ordinal);
            bool secretsApplied = effectiveCategories.Contains(Sync2Merge.CatSecrets) && state.SyncSecretsEnabled;

            foreach (var item in items)
            {
                if (item.Cat == Sync2Merge.CatSecrets && secretsApplied && item.Key.StartsWith("secret:profile:", StringComparison.Ordinal))
                {
                    touchedTombstoneKeys.Add(item.Key);
                    if (item.Deleted) { secretUpdates[item.Key] = null; tombstones[item.Key] = Math.Max(1, item.UpdatedAt); continue; }
                    try
                    {
                        var value = JsonSerializer.Deserialize<Dictionary<string, string>>(item.Data);
                        if (value is null || !value.TryGetValue("value", out string? plain) || plain is null || plain.Length > 8192) continue;
                        secretUpdates[item.Key] = plain;
                        tombstones.Remove(item.Key);
                    }
                    catch { /* malformed secret ignored */ }
                    continue;
                }
                if (item.Cat != Sync2Merge.CatProfiles) continue;
                if (!Guid.TryParse(item.Key.AsSpan("profile:".Length), out Guid id)) continue;
                if (item.Deleted)
                {
                    string key = id.ToString();
                    deleted[key] = Math.Max(state.DeletedProfiles.TryGetValue(key, out long old) ? old : 0, item.UpdatedAt);
                    continue;
                }
                try
                {
                    var parsed = JsonSerializer.Deserialize<Profile>(item.Data);
                    if (parsed is null) continue;
                    var valid = ValidateSyncedProfile(parsed, id);
                    if (valid is null) continue;
                    if (existingSecrets.TryGetValue(id, out var sec))
                        valid = valid with { EncryptedPassword = sec.EncryptedPassword, EncryptedPassphrase = sec.EncryptedPassphrase };
                    profiles.Add(valid);
                }
                catch { /* skip invalid profile */ }
            }
            if (secretsApplied)
            {
                for (int i = 0; i < profiles.Count; i++)
                {
                    var p = profiles[i];
                    if (secretUpdates.TryGetValue(SecretKey(p.Id, "password"), out string? pw))
                        p = pw is null ? p with { EncryptedPassword = "" } : p with { EncryptedPassword = SecretProtector.Protect(pw) };
                    if (secretUpdates.TryGetValue(SecretKey(p.Id, "passphrase"), out string? pp))
                        p = pp is null ? p with { EncryptedPassphrase = "" } : p with { EncryptedPassphrase = SecretProtector.Protect(pp) };
                    profiles[i] = p;
                }
            }
            state.Profiles = profiles.OrderBy(p => p.Group, StringComparer.OrdinalIgnoreCase).ThenBy(p => p.Name, StringComparer.OrdinalIgnoreCase).ToList();
            state.DeletedProfiles = deleted;
            state.Recent = state.Recent.Where(k => DesktopState.Shells.Contains(k) || state.Profiles.Any(p => p.Id.ToString() == k)).ToList();
            state.Workspaces = state.Workspaces.Select(w => w with
            {
                Sessions = w.Sessions.Where(k => DesktopState.Shells.Contains(k) || state.Profiles.Any(p => p.Id.ToString() == k)).ToArray()
            }).Where(w => w.Sessions.Length > 0).ToList();
        }

        // Non-profile tombstones (e.g. secret tombstones when profile category is unavailable).
        if (effectiveCategories.Contains(Sync2Merge.CatSecrets) && state.SyncSecretsEnabled)
        {
            foreach (var item in items.Where(i => i.Cat == Sync2Merge.CatSecrets && !touchedTombstoneKeys.Contains(i.Key)))
            {
                if (item.Deleted) { tombstones[item.Key] = Math.Max(1, item.UpdatedAt); }
                else tombstones.Remove(item.Key);
            }
        }
        foreach (var key in tombstones.Keys.Where(k => !k.StartsWith("secret:profile:", StringComparison.Ordinal) && !touchedTombstoneKeys.Contains(k)).ToList())
            tombstones.Remove(key);
        state.SyncTombstones = tombstones;

        if (effectiveCategories.Contains(Sync2Merge.CatSettings))
        {
            var item = items.FirstOrDefault(i => i.Key == "settings:terminal" && i.Cat == Sync2Merge.CatSettings);
            if (item is not null && !item.Deleted)
            {
                try
                {
                    var s = JsonSerializer.Deserialize<SyncedSettings>(item.Data);
                    if (s is not null)
                    {
                        state.DefaultShell = DesktopState.Shells.Contains(s.DefaultShell) ? s.DefaultShell : state.DefaultShell;
                        state.FontSize = Math.Clamp(s.FontSize, 10, 32);
                        state.ConfirmDelete = s.ConfirmDelete;
                        state.SettingsUpdatedAt = Math.Max(state.SettingsUpdatedAt, Math.Max(s.UpdatedAt, item.UpdatedAt));
                    }
                }
                catch { /* ignore malformed settings */ }
            }
        }
    }

    /// <summary>Resolve a pending significant conflict by choosing local or remote.</summary>
    internal static void Resolve(DesktopState state, Sync2Conflict conflict, bool chooseRemote, string ownDeviceId, IReadOnlySet<string> effectiveCategories, long nowMs)
    {
        var items = FromState(state, ownDeviceId, effectiveCategories);
        var remote = conflict.Remote;
        if (remote is not null && Sync2Merge.IsValidItem(remote) && chooseRemote)
        {
            // Bump slightly if needed so the explicit choice wins deterministically on this device.
            var chosen = remote.Clone();
            if (chosen.UpdatedAt <= (conflict.Local?.UpdatedAt ?? 0))
            {
                chosen.UpdatedAt = Math.Max(conflict.Local?.UpdatedAt ?? 0, nowMs) + 1;
                chosen.UpdatedBy = ownDeviceId;
            }
            items[chosen.Key] = chosen;
        }
        ApplyToState(state, items.Values.ToList(), ownDeviceId, effectiveCategories);
        state.SyncPendingConflicts.RemoveAll(c => c.Key == conflict.Key && c.Remote?.UpdatedAt == conflict.Remote?.UpdatedAt);
    }
}
