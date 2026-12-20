using System.Diagnostics;
using System.IO;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Windows.Threading;

namespace FluxShell.Desktop.Services;

internal sealed class SyncTransportStats
{
    internal string DeviceName { get; set; } = "";
    internal string Transport { get; set; } = "—";
    internal string State { get; set; } = "idle";
    internal int LatencyMs { get; set; }
    internal long BytesSent { get; set; }
    internal long BytesReceived { get; set; }
    internal double SpeedBps { get; set; }
    internal long LastSyncAt { get; set; }
    internal string LastSummary { get; set; } = "";
}

internal sealed class SyncOutcome
{
    internal bool Ok { get; init; }
    internal string Transport { get; init; } = "";
    internal string Summary { get; init; } = "";
    internal int Added { get; init; }
    internal int Updated { get; init; }
    internal int Removed { get; init; }
    internal int Conflicts { get; init; }
    internal bool NeedsAttention { get; init; }
    internal string Error { get; init; } = "";
}

internal sealed class RelayLoginResult
{
    internal bool Ok { get; init; }
    internal bool MfaRequired { get; init; }
    internal string Ticket { get; init; } = "";
    internal string Error { get; init; } = "";
}

/// <summary>UI-thread orchestrator for Sync 2.0: LAN + Relay transports, AUTO fallback, auto/on-change sync, conflicts, stats.</summary>
internal sealed class SyncV2Runtime : IAsyncDisposable
{
    internal const int DefaultLanPort = 47823;
    readonly MainWindow shell;
    readonly V2Identity identity;
    readonly V2ReplayGuard replay;
    readonly V2SequenceStore sequences;
    readonly V2Engine engine;
    readonly LanV2Listener listener;
    readonly Dictionary<string, SyncTransportStats> stats = new(StringComparer.Ordinal);
    readonly SemaphoreSlim syncGate = new(1, 1);
    readonly DispatcherTimer changeTimer = new() { Interval = TimeSpan.FromSeconds(5) };
    RelayChannel? relay;
    RemoteClientService? activeRemoteClient;
    string relayChannelKey = "";
    [ThreadStatic] static string? currentTransport;
    int suppressDirty;
    bool disposed;

    internal V2Identity Identity => identity;
    internal V2ReplayGuard Replay => replay;
    internal V2Engine Engine => engine;
    internal RemoteHostService? Remote { get; private set; }
    internal int LanPort => listener.Port;
    internal RelayChannel? Relay => relay;
    internal bool RelayConnected => relay?.Connected == true;
    internal string RelayStatus => relay is null ? "not_configured" : relay.Revoked ? "revoked" : relay.Connected ? "connected" : relay.LastError.Length > 0 ? relay.LastError : "connecting";
    internal event Action? Changed;
    internal event Action? RelayStateChanged;

    internal string T(string ru, string en) => shell.T(ru, en);

    internal SyncV2Runtime(MainWindow shell)
    {
        this.shell = shell;
        string stateDirectory = shell.StateDirectory;
        identity = V2Identity.LoadOrCreate(stateDirectory, shell.State.DeviceId);
        replay = V2ReplayGuard.Load(stateDirectory);
        sequences = V2SequenceStore.Load(stateDirectory);
        engine = new V2Engine(identity, replay, sequences, shell.State.DeviceName, "windows", MainWindow.AppVersion, 0,
            id => LookupTrusted(id),
            device => RunOnUi(() => OnTrustedDevice(device)),
            (device, doc) =>
            {
                string transport = currentTransport ?? "lan";
                return RunOnUi(() =>
                {
                    var fb = MergeDocument(device, doc, transport);
                    if (fb.Ok) { RecordHistory(device, "incoming", transport, "ok", fb.Summary, fb.Conflicts); MarkStats(device, transport, "connected", fb.Summary, 0, true); }
                    return fb;
                });
            },
            (device, doc) => RunOnUi(() => MergeDocument(device, doc, currentTransport ?? "lan")));
        RelayApi.OfficialCloudUrl = OfficialCloudUrl;
        var tlsCertificate = LanV2.LoadOrCreateCertificate(identity, stateDirectory);
        // Remote host listens on its own port (47824 by default) - it must never share the sync port 47823.
        Remote = new RemoteHostService(shell, identity, replay, engine, tlsCertificate, id => LookupTrusted(id));
        engine.RemoteLanPort = Remote.Port;
        try { listener = new LanV2Listener(tlsCertificate, DefaultLanPort, OnLanRequest); }
        catch (SocketException) { listener = new LanV2Listener(tlsCertificate, 0, OnLanRequest); }
        engine.UpdateLanPort(listener.Port);
        Remote.RelaySender = async (device, envJson) =>
        {
            if (relay is not { Connected: true }) return;
            string? target = await ResolveRelayTargetAsync(device, CancellationToken.None);
            if (!string.IsNullOrEmpty(target)) await relay.SendAsync(target, Encoding.UTF8.GetBytes(envJson), store: false);
        };
        Remote.SessionsChanged += () => RunOnUi(() => Changed?.Invoke());
        engine.PairingRequested += p => RunOnUi(() =>
        {
            shell.Notify(T("Запрос на привязку", "Pairing request"), $"{p.DeviceName} · SAS {V2Crypto.FormatSas(p.Sas)}");
            Changed?.Invoke();
        });
        engine.Changed += () => RunOnUi(() => Changed?.Invoke());
        changeTimer.Tick += async (_, _) => { changeTimer.Stop(); await AutoSyncAsync(); };
        shell.State.SyncCategories ??= ["profiles", "settings"];
        EnsureRelayChannel();
    }

    /// <summary>Public HTTPS address of the official cloud relay. Configured by the FluxShell owner at build time; empty means not deployed.</summary>
    internal static string OfficialCloudUrl { get; set; } = Environment.GetEnvironmentVariable("FLUXSHELL_CLOUD_URL") ?? "";

    string OnLanRequest(string json, string remoteHost)
    {
        currentTransport = "lan";
        try { return engine.HandleRequest(json, remoteHost); }
        catch { return "{\"ok\":false,\"error\":\"internal_error\"}"; }
    }

    T RunOnUi<T>(Func<T> func)
    {
        if (shell.Dispatcher.CheckAccess()) return func();
        return shell.Dispatcher.Invoke(func);
    }
    void RunOnUi(Action action)
    {
        if (shell.Dispatcher.CheckAccess()) action(); else shell.Dispatcher.Invoke(action);
    }

    SyncDevice? LookupTrusted(string id) => RunOnUi(() => shell.State.SyncDevices.FirstOrDefault(d => d.Id == id));

    void OnTrustedDevice(SyncDevice device)
    {
        var s = shell.State;
        int before = suppressDirty; suppressDirty++;
        try
        {
            s.SyncDevices.RemoveAll(d => d.Id == device.Id);
            s.SyncDevices.Insert(0, device);
            shell.SaveState();
        }
        finally { suppressDirty = before; }
        Changed?.Invoke();
    }

    void UpdateDevice(SyncDevice device)
    {
        var s = shell.State;
        int idx = s.SyncDevices.FindIndex(d => d.Id == device.Id);
        if (idx < 0) return;
        if (s.SyncDevices[idx] == device) return;
        int before = suppressDirty; suppressDirty++;
        try { s.SyncDevices[idx] = device; shell.SaveState(); }
        finally { suppressDirty = before; }
    }

    void SaveSuppressed()
    {
        int before = suppressDirty; suppressDirty++;
        try { shell.SaveState(); } finally { suppressDirty = before; }
    }

    internal void NotifyLocalChanged()
    {
        if (disposed || suppressDirty > 0) return;
        var s = shell.State;
        if (!s.SyncAuto || !s.SyncOnChange) return;
        if (!s.SyncDevices.Any(d => d.HasV2Keys && d.AutoSync)) return;
        changeTimer.Stop(); changeTimer.Start();
    }

    // ---------- pairing ----------
    internal string PairingCode => engine.CurrentPairingCode;
    internal long PairingExpiresAt => engine.PairingExpiresAt;
    internal string QrPayload(string host) => engine.QrPayload(host);
    internal string RotatePairingCode() { string code = engine.RotatePairingCode(); Changed?.Invoke(); return code; }
    internal IReadOnlyList<PairingPending> PendingPairings => engine.PendingPairings();
    internal bool ApprovePending(string deviceId, bool approve) => engine.ApprovePending(deviceId, approve);
    internal Task<PairAttempt> BeginPairAsync(string host, int port, string code, string expectedFingerprint, CancellationToken ct = default) => engine.BeginPairAsync(host, port, code, expectedFingerprint, ct);
    internal async Task<SyncDevice> FinishPairAsync(PairAttempt attempt, CancellationToken ct = default)
    {
        var device = await engine.FinishPairAsync(attempt, ct);
        RunOnUi(() =>
        {
            OnTrustedDevice(device);
            RecordHistory(device, "pair", "lan", "ok", T("Привязано (E2EE v2)", "Paired (E2EE v2)"), 0);
            shell.Notify(T("Устройство привязано", "Device paired"), $"{device.Name} · {V2Crypto.DisplayFingerprint(device.Fingerprint)}");
        });
        return device;
    }
    internal void RejectPending(string deviceId) { if (engine.ApprovePending(deviceId, false)) Changed?.Invoke(); }

    // ---------- merge ----------
    Sync2Doc BuildDoc(IReadOnlySet<string> categories, IReadOnlyDictionary<string, Sync2Item> items, long now) => new()
    {
        SenderDeviceId = identity.DeviceId, SenderName = shell.State.DeviceName, Platform = "windows", AppVersion = MainWindow.AppVersion,
        GeneratedAt = now, Categories = categories.OrderBy(c => c, StringComparer.Ordinal).ToList(), Items = items.Values.OrderBy(i => i.Key, StringComparer.Ordinal).ToList()
    };

    MergeFeedback MergeDocument(SyncDevice device, Sync2Doc doc, string transport)
    {
        try
        {
            var state = shell.State;
            var effective = Sync2Items.EffectiveCategories(state);
            if (effective.Count == 0) return new MergeFeedback { Ok = false, Error = "no_categories" };
            long now = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
            var local = Sync2Items.FromState(state, identity.DeviceId, effective);
            var plan = Sync2Merge.Merge(local, doc.Items, now, effective, new HashSet<string>(StringComparer.Ordinal));

            // Pending conflicts: keep older unresolved ones for keys not present in this document; replace for keys present.
            var remoteKeys = doc.Items.Where(Sync2Merge.IsValidItem).Select(i => i.Key).ToHashSet(StringComparer.Ordinal);
            var pending = state.SyncPendingConflicts.Where(c => !remoteKeys.Contains(c.Key)).ToList();
            pending.AddRange(plan.Pending);
            state.SyncPendingConflicts = pending.GroupBy(c => c.Key, StringComparer.Ordinal).Select(g => g.Last()).ToList();

            // Held mass-deletions are kept until the user confirms.
            foreach (var tomb in plan.HeldTombstones)
            {
                state.SyncHeldTombstones.RemoveAll(t => t.Key == tomb.Key);
                state.SyncHeldTombstones.Add(tomb.Clone());
            }
            state.SyncHeldTombstones = state.SyncHeldTombstones.Where(t => Sync2Merge.IsValidItem(t) && t.Deleted)
                .GroupBy(t => t.Key, StringComparer.Ordinal).Select(g => g.OrderByDescending(t => t.UpdatedAt).First()).ToList();

            Sync2Items.ApplyToState(state, plan.Items, identity.DeviceId, effective);
            var updated = device with { LastSeen = now, Protocol = 2 };
            int idx = state.SyncDevices.FindIndex(d => d.Id == device.Id);
            if (idx >= 0) state.SyncDevices[idx] = updated;
            SaveSuppressed();

            string summary = T($"Добавлено {plan.Added}, изменено {plan.Updated}, удалено {plan.Removed}, конфликтов {plan.Conflicts}",
                $"Added {plan.Added}, updated {plan.Updated}, removed {plan.Removed}, conflicts {plan.Conflicts}");
            if (plan.Pending.Count > 0) summary += T($", ожидают решения {plan.Pending.Count}", $", awaiting decision {plan.Pending.Count}");
            if (plan.MassDeletionHeld.Count > 0) summary += T($", массовое удаление приостановлено ({plan.HeldDeletions})", $", mass deletion held ({plan.HeldDeletions})");
            bool attention = plan.Pending.Count > 0 || plan.MassDeletionHeld.Count > 0;
            if (attention)
                shell.Notify(T("Синхронизация требует внимания", "Sync needs attention"), $"{device.Name}: {summary}");
            Changed?.Invoke();
            return new MergeFeedback
            {
                Ok = true, AckDoc = BuildDoc(effective, plan.Items.ToDictionary(i => i.Key, StringComparer.Ordinal), now), Summary = summary, Conflicts = plan.Conflicts, NeedsAttention = attention
            };
        }
        catch (Exception e)
        {
            return new MergeFeedback { Ok = false, Error = "merge_error: " + e.GetType().Name };
        }
    }

    internal void RecordHistory(SyncDevice device, string direction, string transport, string status, string summary, int conflicts)
    {
        var s = shell.State;
        s.SyncHistory.Insert(0, new SyncHistoryEntry(DateTimeOffset.UtcNow.ToUnixTimeMilliseconds(), device.Name, direction, status, summary, conflicts, transport));
        if (s.SyncHistory.Count > 100) s.SyncHistory.RemoveRange(100, s.SyncHistory.Count - 100);
        SaveSuppressed();
    }

    void MarkStats(SyncDevice device, string transport, string state, string summary, int latencyMs, bool received, long sentBytes = 0, long receivedBytes = 0)
    {
        if (!stats.TryGetValue(device.Id, out var st)) stats[device.Id] = st = new SyncTransportStats();
        st.DeviceName = device.Name;
        if (!string.IsNullOrEmpty(transport)) st.Transport = transport;
        st.State = state; st.LastSummary = summary;
        if (latencyMs > 0) st.LatencyMs = latencyMs;
        if (sentBytes > 0) st.BytesSent += sentBytes;
        if (receivedBytes > 0) st.BytesReceived += receivedBytes;
        st.LastSyncAt = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        st.SpeedBps = sentBytes + receivedBytes;
        _ = received;
    }

    internal SyncTransportStats StatsFor(SyncDevice device)
    {
        if (stats.TryGetValue(device.Id, out var st))
            return new SyncTransportStats { DeviceName = device.Name, Transport = st.Transport, State = st.State, LatencyMs = st.LatencyMs, BytesSent = st.BytesSent, BytesReceived = st.BytesReceived, SpeedBps = st.SpeedBps, LastSyncAt = st.LastSyncAt, LastSummary = st.LastSummary };
        return new SyncTransportStats { DeviceName = device.Name, Transport = device.HasV2Keys ? "—" : "v1", State = "idle" };
    }

    // ---------- sync ----------
    internal async Task<SyncOutcome> SyncDeviceAsync(SyncDevice device, bool manual, CancellationToken ct = default)
    {
        if (!device.HasV2Keys)
            return Fail(device, "", manual, "legacy_v1_requires_repair");
        if (!await syncGate.WaitAsync(manual ? 30000 : 0, ct))
            return new SyncOutcome { Ok = false, Error = "sync_busy" };
        try
        {
            var state = shell.State;
            var effective = Sync2Items.EffectiveCategories(state);
            if (effective.Count == 0) return Fail(device, "", manual, "no_categories");
            long now = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
            var local = Sync2Items.FromState(state, identity.DeviceId, effective);
            string requestId = V2Crypto.NewId();
            var payload = new Sync2Payload { Kind = "sync-offer", RequestId = requestId, Protocol = 2, Doc = BuildDoc(effective, local, now) };
            byte[] plain = Encoding.UTF8.GetBytes(JsonSerializer.Serialize(payload, V2Json.Options));
            V2Envelope env;
            try { env = engine.SealFor(device, V2Crypto.PurposeSync, plain); }
            catch (V2Exception e) { return Fail(device, "", manual, e.Code); }
            string envJson = env.ToJson();
            byte[] envBytes = Encoding.UTF8.GetBytes(envJson);

            string mode = string.IsNullOrEmpty(state.SyncTransportMode) ? "auto" : state.SyncTransportMode;
            bool tryLan = mode is "lan" or "auto";
            string errors = "";

            if (tryLan)
            {
                string host = device.EffectiveLanHost;
                if (!string.IsNullOrWhiteSpace(host))
                {
                    var sw = Stopwatch.StartNew();
                    try
                    {
                        string request = JsonSerializer.Serialize(new Dictionary<string, object?> { ["op"] = "envelope", ["envelope"] = JsonDocument.Parse(envJson).RootElement });
                        string response = await LanV2.SendAsync(host, device.EffectiveLanPort, device.SignPub, request, TimeSpan.FromSeconds(mode == "lan" ? 15 : 5), ct);
                        using var doc = JsonDocument.Parse(response);
                        var root = doc.RootElement;
                        if (root.TryGetProperty("ok", out var ok) && ok.ValueKind == JsonValueKind.True && root.TryGetProperty("envelope", out var ackEl) && ackEl.ValueKind == JsonValueKind.Object)
                        {
                            sw.Stop();
                            int latency = (int)Math.Min(int.MaxValue, sw.ElapsedMilliseconds);
                            long receivedBytes = Encoding.UTF8.GetByteCount(response);
                            MarkStats(device, "lan", "connected", "", latency, true, envBytes.Length, receivedBytes);
                            int beforeConflicts = state.SyncHistory.Count;
                            SyncOperationResult proc;
                            try { proc = engine.ProcessEnvelope(ackEl.GetRawText(), out _); }
                            catch (Exception) { return Fail(device, "lan", manual, "ack_failed"); }
                            if (!proc.Ok) return Fail(device, "lan", manual, proc.Error);
                            string summary = proc.Summary.Length > 0 ? proc.Summary : T("Синхронизировано", "Synced");
                            if (proc.Conflicts > 0) { /* summary already includes */ }
                            RecordHistory(device, "outgoing", "lan", proc.NeedsAttention ? "attention" : "ok", summary, proc.Conflicts);
                            UpdateDevice(device with { LastSeen = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds(), Protocol = 2 });
                            Changed?.Invoke();
                            return new SyncOutcome { Ok = true, Transport = "lan", Summary = summary, Conflicts = proc.Conflicts, NeedsAttention = proc.NeedsAttention };
                        }
                        errors = root.TryGetProperty("error", out var errEl) ? errEl.GetString() ?? "lan_error" : "lan_error";
                    }
                    catch (V2Exception e) { errors = e.Code; }
                    if (mode == "lan") return Fail(device, "lan", manual, errors);
                }
                else if (mode == "lan") return Fail(device, "lan", manual, "lan_not_configured");
            }

            // Relay path (cloud / self-hosted / AUTO fallback)
            string relayUrl = EffectiveRelayUrl(out bool official);
            if (string.IsNullOrEmpty(relayUrl)) return Fail(device, "", manual, errors.Length > 0 ? errors + ",relay_not_configured" : "relay_not_configured");
            if (mode == "auto" && official && !state.AllowCloudInAuto) return Fail(device, "", manual, errors.Length > 0 ? errors + ",cloud_not_allowed_in_auto" : "cloud_not_allowed_in_auto");
            if (official && string.IsNullOrEmpty(RelayApi.OfficialCloudUrl)) return Fail(device, "", manual, "cloud_not_configured");
            EnsureRelayChannel();
            var channel = relay;
            if (channel is null)
                return Fail(device, "relay", manual, errors.Length > 0 ? errors + ",not_signed_in" : "not_signed_in");
            if (!await channel.WaitConnectedAsync(TimeSpan.FromSeconds(12), ct))
            {
                string reason = channel.Revoked || channel.LastError is "unauthorized" or "revoked"
                    ? (channel.LastError == "unauthorized" ? "unauthorized" : "revoked")
                    : channel.LastError is "too_many_connections" or "auth_failed" or "auth_required" ? channel.LastError : "relay_offline";
                return Fail(device, "relay", manual, errors.Length > 0 ? errors + "," + reason : reason);
            }

            string? relayTarget = await ResolveRelayTargetAsync(device, ct);
            if (string.IsNullOrEmpty(relayTarget)) return Fail(device, "relay", manual, "peer_not_registered_on_relay");
            var waiter = engine.RegisterAckWaiter(requestId);
            var swRelay = Stopwatch.StartNew();
            try
            {
                await channel.SendAsync(relayTarget, envBytes, store: true, ct);
            }
            catch (RelayException e)
            {
                engine.CancelAckWaiter(requestId);
                return Fail(device, "relay", manual, e.Code);
            }
            MarkStats(device, "relay", "connected", "", channel.RttMs, true, envBytes.Length, 0);
            try
            {
                var fb = await waiter.WaitAsync(TimeSpan.FromSeconds(20), ct);
                swRelay.Stop();
                if (!fb.Ok) return Fail(device, "relay", manual, fb.Error.Length > 0 ? fb.Error : "merge_failed");
                MarkStats(device, "relay", "connected", fb.Summary, (int)Math.Min(int.MaxValue, swRelay.ElapsedMilliseconds), true);
                string summary = fb.Summary.Length > 0 ? fb.Summary : T("Синхронизировано через Relay", "Synced via Relay");
                RecordHistory(device, "outgoing", "relay", fb.NeedsAttention ? "attention" : "ok", summary, fb.Conflicts);
                UpdateDevice(device with { LastSeen = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds(), Protocol = 2 });
                Changed?.Invoke();
                return new SyncOutcome { Ok = true, Transport = "relay", Summary = summary, Conflicts = fb.Conflicts, NeedsAttention = fb.NeedsAttention };
            }
            catch (TimeoutException)
            {
                engine.CancelAckWaiter(requestId);
                string summary = T("Зашифрованные данные доставлены на Relay, ответ ожидается", "Encrypted data delivered to Relay, awaiting response");
                RecordHistory(device, "outgoing", "relay", "sent", summary, 0);
                MarkStats(device, "relay", "delivered", summary, channel.RttMs, true);
                Changed?.Invoke();
                return new SyncOutcome { Ok = true, Transport = "relay", Summary = summary };
            }
        }
        catch (OperationCanceledException) { return Fail(device, "", manual, "cancelled"); }
        catch (Exception e) { return Fail(device, "", manual, e is V2Exception v ? v.Code : e.GetType().Name); }
        finally { syncGate.Release(); }
    }

    SyncOutcome Fail(SyncDevice device, string transport, bool manual, string error)
    {
        RunOnUi(() =>
        {
            MarkStats(device, transport, "error", error, 0, false);
            RecordHistory(device, manual || transport.Length > 0 ? "outgoing" : "auto", transport, "error", error, 0);
            Changed?.Invoke();
        });
        return new SyncOutcome { Ok = false, Error = error, Transport = transport };
    }

    internal async Task AutoSyncAsync()
    {
        if (disposed) return;
        var devices = shell.State.SyncDevices.Where(d => d.HasV2Keys && d.AutoSync).ToList();
        foreach (var device in devices)
        {
            if (disposed) return;
            await SyncDeviceAsync(device, false);
        }
    }

    /// <summary>Rotates the device E2EE keys on disk. Takes effect after restart; all peers must re-pair (fingerprint changes).</summary>
    internal void PrepareKeyRotation()
    {
        var rotated = V2Identity.Rotate(shell.StateDirectory, shell.State.DeviceId);
        rotated.Dispose();
        var s = shell.State;
        s.SyncDevices.Clear();
        s.EncryptedRelayDeviceToken = ""; s.RelayDeviceId = ""; s.RelayDeviceName = "";
        s.SyncPendingConflicts.Clear(); s.SyncHeldTombstones.Clear();
        s.SyncHistory.Insert(0, new SyncHistoryEntry(DateTimeOffset.UtcNow.ToUnixTimeMilliseconds(), Environment.MachineName, "local", "ok", T("Ключи устройства изменены; требуется перепривязка", "Device keys rotated; re-pairing required"), 0, ""));
        SaveSuppressed();
        Changed?.Invoke();
    }

    internal void ResolveConflict(Sync2Conflict conflict, bool chooseRemote)
    {
        var state = shell.State;
        var effective = Sync2Items.EffectiveCategories(state);
        Sync2Items.Resolve(state, conflict, chooseRemote, identity.DeviceId, effective, DateTimeOffset.UtcNow.ToUnixTimeMilliseconds());
        SaveSuppressed();
        state.SyncResolvedConflictsLog.Insert(0, $"{DateTimeOffset.UtcNow:u} {conflict.Key} -> {(chooseRemote ? "remote" : "local")}");
        if (state.SyncResolvedConflictsLog.Count > 50) state.SyncResolvedConflictsLog.RemoveRange(50, state.SyncResolvedConflictsLog.Count - 50);
        SaveSuppressed();
        Changed?.Invoke();
    }

    internal void AcceptHeldDeletions()
    {
        var state = shell.State;
        if (state.SyncHeldTombstones.Count == 0) return;
        var effective = Sync2Items.EffectiveCategories(state);
        var held = state.SyncHeldTombstones.ToList();
        var accept = held.Select(t => t.Cat).ToHashSet(StringComparer.Ordinal);
        var local = Sync2Items.FromState(state, identity.DeviceId, effective);
        var plan = Sync2Merge.Merge(local, held, DateTimeOffset.UtcNow.ToUnixTimeMilliseconds(), effective, accept);
        Sync2Items.ApplyToState(state, plan.Items, identity.DeviceId, effective);
        var remaining = plan.HeldTombstones.Select(t => t.Key).ToHashSet(StringComparer.Ordinal);
        state.SyncHeldTombstones = held.Where(t => remaining.Contains(t.Key)).ToList();
        SaveSuppressed();
        Changed?.Invoke();
    }

    // ---------- Relay ----------
    string EffectiveRelayUrl(out bool official)
    {
        official = false;
        var state = shell.State;
        string mode = string.IsNullOrEmpty(state.SyncTransportMode) ? "auto" : state.SyncTransportMode;
        string url = "";
        if (mode == "cloud") url = RelayApi.OfficialCloudUrl;
        else if (mode == "selfhosted") url = state.RelayUrl ?? "";
        else if (mode == "auto") url = !string.IsNullOrWhiteSpace(state.RelayUrl) ? state.RelayUrl! : (state.AllowCloudInAuto ? RelayApi.OfficialCloudUrl : "");
        url = (url ?? "").Trim();
        if (url.Length == 0) return "";
        official = RelayApi.IsOfficialCloud(url);
        return url;
    }

    internal string ConfiguredRelayUrl
    {
        get
        {
            string mode = shell.State.SyncTransportMode;
            return mode == "cloud" ? RelayApi.OfficialCloudUrl : (shell.State.RelayUrl ?? "");
        }
    }

    string? SessionToken()
    {
        string enc = shell.State.EncryptedRelaySessionToken;
        if (string.IsNullOrEmpty(enc)) return null;
        try { return SecretProtector.Unprotect(enc); } catch { return null; }
    }
    string? DeviceToken()
    {
        string enc = shell.State.EncryptedRelayDeviceToken;
        if (string.IsNullOrEmpty(enc)) return null;
        try { return SecretProtector.Unprotect(enc); } catch { return null; }
    }

    internal async Task<(bool Ok, string Message)> CheckServerAsync(string url, CancellationToken ct = default)
    {
        try
        {
            var meta = await RelayApi.MetaAsync(url, ct);
            ReturnMeta = meta;
            return (true, $"{meta.Version} · {meta.RegistrationMode}");
        }
        catch (RelayException e) { return (false, e.Code); }
        catch (Exception) { return (false, "network_error"); }
    }
    internal (string RegistrationMode, string Version) ReturnMeta { get; private set; }

    void EnsureRelayChannel()
    {
        if (disposed) return;
        string? url = EffectiveRelayUrl(out _);
        string? token = DeviceToken();
        string deviceId = shell.State.RelayDeviceId ?? "";
        if (string.IsNullOrEmpty(url) || string.IsNullOrEmpty(token) || string.IsNullOrEmpty(deviceId)) { DisposeRelay(); return; }
        string key = url + "|" + deviceId + "|" + Convert.ToHexString(SHA256.HashData(Encoding.UTF8.GetBytes(token)));
        if (relay is not null && relayChannelKey == key) return;
        DisposeRelay();
        relayChannelKey = key;
        var channel = new RelayChannel(url, token, deviceId);
        relay = channel;
        channel.Delivered += delivery => RunOnUi(() => { _ = ProcessRelayDeliveryAsync(delivery); });
        channel.StateChanged += () => RunOnUi(() =>
        {
            RelayStateChanged?.Invoke();
            if (relay == channel && channel.Revoked && channel.LastError == "revoked")
                shell.Dispatcher.BeginInvoke(new Action(() => shell.Notify(T("Relay отозвал устройство", "Relay revoked this device"), T("Зарегистрируйте устройство заново в разделе сервера подключения.", "Register the device again in the server connection section."))));
        });
        channel.Start();
    }

    void DisposeRelay()
    {
        var old = relay; relay = null; relayChannelKey = "";
        if (old is not null) _ = old.DisposeAsync().AsTask();
    }

    internal void ReloadRelaySettings() { EnsureRelayChannel(); RelayStateChanged?.Invoke(); }

    async Task ProcessRelayDeliveryAsync(RelayDelivery delivery)
    {
        try
        {
            currentTransport = "relay";
            string json = Encoding.UTF8.GetString(delivery.Payload);
            var env = V2Envelope.TryParse(json);
            if (env is not null && env.Purpose == V2Crypto.PurposeRemote && env.V == 2)
            {
                // Remote-control envelopes are handled by the host service (incoming session) or by the active outgoing viewer session.
                try
                {
                    if (activeRemoteClient is not null && env.From == activeRemoteClient.DeviceId && env.To == identity.DeviceId)
                        activeRemoteClient.HandleIncomingRelay(json);
                    else
                        Remote?.HandleRelayEnvelope(json);
                }
                catch { /* ignore malformed remote envelopes */ }
                if (relay is { Connected: true }) await relay.AcknowledgeAsync(delivery.MessageId);
                Changed?.Invoke();
                return;
            }
            SyncOperationResult result;
            string? reply = null;
            try { result = engine.ProcessEnvelope(json, out reply); }
            catch { result = new SyncOperationResult { Ok = false, Error = "internal_error" }; }
            if (reply is not null && env is not null)
            {
                var sender = shell.State.SyncDevices.FirstOrDefault(d => d.Id == env.From);
                if (sender is not null && relay is { Connected: true })
                {
                    string? target = await ResolveRelayTargetAsync(sender, CancellationToken.None);
                    if (!string.IsNullOrEmpty(target))
                    {
                        try { await relay.SendAsync(target, Encoding.UTF8.GetBytes(reply), store: true); }
                        catch (RelayException) { /* sender will retry; offer replay is rejected safely */ }
                    }
                }
            }
            else if (reply is null && env is null && relay is { Connected: true })
            {
                // Still acknowledge so a poison message cannot block the mailbox.
            }
            if (relay is { Connected: true }) await relay.AcknowledgeAsync(delivery.MessageId);
            if (!result.Ok && result.Error is not ("untrusted_device" or "replayed" or "bad_envelope" or "stale_timestamp"))
                MarkRelayError(delivery.FromRelayDeviceId, result.Error);
            Changed?.Invoke();
        }
        catch { /* never crash on malformed relay data */ }
    }

    void MarkRelayError(string fromRelayId, string error)
    {
        var device = shell.State.SyncDevices.FirstOrDefault(d => d.RelayDeviceId == fromRelayId);
        if (device is not null) MarkStats(device, "relay", "error", error, 0, false);
    }

    internal Task<string?> ResolveRelayTargetForAsync(SyncDevice device, CancellationToken ct) => ResolveRelayTargetAsync(device, ct);
    internal void SetActiveRemoteClient(RemoteClientService client) { activeRemoteClient = client; }
    internal void ClearActiveRemoteClient(RemoteClientService client) { if (ReferenceEquals(activeRemoteClient, client)) activeRemoteClient = null; }
    internal string ConfiguredRelayUrlEffective(out bool official) => EffectiveRelayUrl(out official);

    async Task<string?> ResolveRelayTargetAsync(SyncDevice device, CancellationToken ct)
    {
        if (!string.IsNullOrEmpty(device.RelayDeviceId)) return device.RelayDeviceId;
        string? session = SessionToken();
        string url = EffectiveRelayUrl(out _);
        if (session is null || string.IsNullOrEmpty(url) || string.IsNullOrEmpty(device.SignPub)) return null;
        try
        {
            var dir = await RelayApi.DirectoryAsync(url, session, ct);
            var match = dir.FirstOrDefault(d => d.SignPub == device.SignPub && d.KexPub == device.KexPub);
            if (match is null || string.IsNullOrEmpty(match.Id)) return null;
            var updated = device with { RelayDeviceId = match.Id };
            UpdateDevice(updated);
            return match.Id;
        }
        catch (RelayException) { return null; }
    }

    internal async Task<RelayLoginResult> RelayRegisterAsync(string username, string password, string invite, CancellationToken ct = default)
    {
        string url = EffectiveRelayUrl(out _); if (string.IsNullOrEmpty(url)) return new RelayLoginResult { Error = "relay_not_configured" };
        try { await RelayApi.RegisterAsync(url, username.Trim(), password, invite ?? "", ct); return new RelayLoginResult { Ok = true }; }
        catch (RelayException e) { return new RelayLoginResult { Error = e.Code }; }
    }

    internal async Task<RelayLoginResult> RelayLoginAsync(string username, string password, string? mfaTicket = null, string? mfaCode = null, CancellationToken ct = default)
    {
        string url = EffectiveRelayUrl(out _); if (string.IsNullOrEmpty(url)) return new RelayLoginResult { Error = "relay_not_configured" };
        try
        {
            JsonElement root;
            if (!string.IsNullOrEmpty(mfaTicket))
            {
                root = await RelayApi.LoginMfaAsync(url, mfaTicket, mfaCode ?? "", ct);
            }
            else
            {
                root = await RelayApi.LoginAsync(url, username.Trim(), password, ct);
                if (root.TryGetProperty("mfaRequired", out var mfa) && mfa.ValueKind == JsonValueKind.True)
                    return new RelayLoginResult { MfaRequired = true, Ticket = RelayApi.GetString(root, "ticket") };
            }
            string token = RelayApi.GetString(root, "token");
            if (string.IsNullOrEmpty(token)) return new RelayLoginResult { Error = "invalid_response" };
            shell.State.EncryptedRelaySessionToken = SecretProtector.Protect(token);
            shell.State.RelayUsername = username.Trim();
            SaveSuppressed();
            return await EnsureRelayDeviceAsync(mfaTicket is not null ? null : password, ct);
        }
        catch (RelayException e) { return new RelayLoginResult { Error = e.Code }; }
        catch (Exception) { return new RelayLoginResult { Error = "network_error" }; }
    }

    internal async Task<RelayLoginResult> EnsureRelayDeviceAsync(string? passwordForMfaFallback = null, CancellationToken ct = default)
    {
        _ = passwordForMfaFallback;
        string url = EffectiveRelayUrl(out _); if (string.IsNullOrEmpty(url)) return new RelayLoginResult { Error = "relay_not_configured" };
        string? session = SessionToken(); if (session is null) return new RelayLoginResult { Error = "not_signed_in" };
        if (!string.IsNullOrEmpty(shell.State.RelayDeviceId) && DeviceToken() is not null)
        {
            EnsureRelayChannel();
            return new RelayLoginResult { Ok = true };
        }
        try
        {
            var root = await RelayApi.RegisterDeviceAsync(url, session, string.IsNullOrWhiteSpace(shell.State.DeviceName) ? Environment.MachineName : shell.State.DeviceName,
                MainWindow.AppVersion, identity.DeviceId, identity.SignPublicSpki, identity.KexPublicSpki, ct);
            string deviceId = RelayApi.GetString(root, "deviceId"), deviceToken = RelayApi.GetString(root, "deviceToken");
            if (deviceId.Length == 0 || deviceToken.Length == 0) return new RelayLoginResult { Error = "invalid_response" };
            shell.State.RelayDeviceId = deviceId;
            shell.State.RelayDeviceName = shell.State.DeviceName;
            shell.State.EncryptedRelayDeviceToken = SecretProtector.Protect(deviceToken);
            SaveSuppressed();
            EnsureRelayChannel();
            return new RelayLoginResult { Ok = true };
        }
        catch (RelayException e) { return new RelayLoginResult { Error = e.Code }; }
        catch (Exception) { return new RelayLoginResult { Error = "network_error" }; }
    }

    internal async Task RelaySignOutAsync()
    {
        string url = EffectiveRelayUrl(out _);
        string? session = SessionToken();
        DisposeRelay();
        if (!string.IsNullOrEmpty(url) && session is not null) { try { await RelayApi.LogoutAsync(url, session); } catch { /* local sign-out must still work */ } }
        shell.State.EncryptedRelaySessionToken = ""; shell.State.EncryptedRelayDeviceToken = ""; shell.State.RelayDeviceId = ""; shell.State.RelayDeviceName = "";
        SaveSuppressed();
        RelayStateChanged?.Invoke();
        Changed?.Invoke();
    }

    internal async Task<(bool Ok, string Error, List<RelayDirectoryDevice> Devices)> RelayDirectoryAsync(CancellationToken ct = default)
    {
        string url = EffectiveRelayUrl(out _); string? session = SessionToken();
        if (string.IsNullOrEmpty(url) || session is null) return (false, "not_signed_in", []);
        try { return (true, "", await RelayApi.DirectoryAsync(url, session, ct)); }
        catch (RelayException e) { return (false, e.Code, []); }
    }

    /// <summary>Trusts a device from the Relay account directory. Caller must have shown and confirmed its fingerprint with the user.</summary>
    internal SyncDevice AddRelayPeer(RelayDirectoryDevice d)
    {
        if (!V2Crypto.IsLowerHex(d.DeviceKeyId, 32)) throw new V2Exception("bad_device_id");
        if (d.DeviceKeyId == identity.DeviceId) throw new V2Exception("cannot_pair_self");
        try
        {
            using var ecdsa = ECDsa.Create(); ecdsa.ImportSubjectPublicKeyInfo(Convert.FromBase64String(d.SignPub), out _);
            using var ecdh = ECDiffieHellman.Create(); ecdh.ImportSubjectPublicKeyInfo(Convert.FromBase64String(d.KexPub), out _);
        }
        catch { throw new V2Exception("bad_public_key"); }
        var existing = shell.State.SyncDevices.FirstOrDefault(x => x.Id == d.DeviceKeyId);
        if (existing is not null && existing.HasV2Keys && (existing.SignPub != d.SignPub || existing.KexPub != d.KexPub)) throw new V2Exception("device_id_conflict");
        long now = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        string fingerprint = V2Crypto.Fingerprint(d.DeviceKeyId, d.SignPub, d.KexPub);
        var device = (existing ?? new SyncDevice(d.DeviceKeyId, d.Name, "", "", 0, now, now)) with
        {
            Name = d.Name.Length > 0 ? d.Name : d.DeviceKeyId, SignPub = d.SignPub, KexPub = d.KexPub, Protocol = 2, Platform = d.Platform, AppVersion = d.AppVersion,
            Fingerprint = fingerprint, RelayDeviceId = d.Id, LastSeen = d.LastSeen > 0 ? d.LastSeen : now, TrustedAt = existing?.TrustedAt ?? now
        };
        RunOnUi(() =>
        {
            OnTrustedDevice(device);
            RecordHistory(device, "pair", "relay", "ok", T("Доверенное устройство добавлено через Relay (проверен отпечаток)", "Trusted device added via Relay (fingerprint verified)"), 0);
        });
        return device;
    }

    public async ValueTask DisposeAsync()
    {
        if (disposed) return;
        disposed = true;
        changeTimer.Stop();
        DisposeRelay();
        try { activeRemoteClient?.Dispose(); } catch { /* ignore */ }
        try { Remote?.Dispose(); } catch { /* ignore */ }
        replay.Flush();
        listener.Dispose();
        try { identity.Dispose(); } catch { /* ignore */ }
        syncGate.Dispose();
        await Task.CompletedTask;
    }
}
