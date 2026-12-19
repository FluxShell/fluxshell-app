using System.Collections.Concurrent;
using System.Text;
using System.Text.Json;
using System.Text.Json.Nodes;

namespace FluxShell.Desktop.Services;

/// <summary>Viewer side of FluxShell Remote: sends E2EE remote envelopes over LAN (batched long-poll) or Relay (WebSocket) and raises decrypted payloads.</summary>
internal sealed class RemoteClientService : IDisposable
{
    readonly MainWindow shell;
    readonly SyncV2Runtime runtime;
    readonly SyncDevice device;
    readonly V2Identity identity;
    readonly V2ReplayGuard replay;
    readonly V2Engine engine;
    readonly ConcurrentQueue<JsonObject> outbox = new();
    readonly CancellationTokenSource cts = new();
    readonly string[] initialCaps;
    readonly bool initialViewOnly;
    Task? loop;
    int relayFailures, lanFailures;
    bool disposed, transportAnnounced;

    internal string DeviceId => device.Id;
    internal SyncDevice Device => device;
    internal string SessionId { get; } = V2Crypto.NewId();
    internal string Transport { get; private set; } = "";
    internal string State { get; private set; } = "connecting";
    internal string LastError { get; private set; } = "";
    internal long FramesReceived;
    internal long BytesReceived;
    internal long BytesSent;
    internal int PendingCount => outbox.Count;

    internal event Action<string>? OnTransport;
    internal event Action<JsonObject>? OnMessage;
    internal event Action<string>? OnClosed;

    internal RemoteClientService(MainWindow shell, SyncV2Runtime runtime, SyncDevice device, string[] requestedCaps, bool viewOnly)
    {
        this.shell = shell; this.runtime = runtime; this.device = device; identity = runtime.Identity; replay = runtime.Replay; engine = runtime.Engine;
        initialCaps = requestedCaps; initialViewOnly = viewOnly;
    }

    internal void Start(string? forceTransport = null)
    {
        string mode = shell.State.SyncTransportMode;
        bool canLan = !string.IsNullOrWhiteSpace(device.EffectiveLanHost) && device.EffectiveRemotePort > 0 && mode is "lan" or "auto";
        string relayUrl = runtime.ConfiguredRelayUrlEffective(out _);
        bool canRelay = runtime.RelayConnected && relayUrl.Length > 0;
        Transport = forceTransport ?? (canLan ? "lan" : canRelay ? "relay" : "lan");
        var hello = new JsonObject
        {
            ["t"] = "hello", ["sessionId"] = SessionId, ["deviceName"] = shell.State.DeviceName, ["appVersion"] = MainWindow.AppVersion,
            ["caps"] = new JsonArray(initialCaps.Select(c => (JsonNode)JsonValue.Create(c)!).ToArray()), ["viewOnly"] = initialViewOnly
        };
        outbox.Enqueue(hello);
        runtime.SetActiveRemoteClient(this);
        loop = Task.Run(() => RunAsync(cts.Token));
    }

    void AnnounceTransport()
    {
        if (transportAnnounced && Transport == announcedFor) return;
        transportAnnounced = true; announcedFor = Transport;
        OnTransport?.Invoke(Transport);
    }
    string announcedFor = "";

    void Enqueue(JsonObject payload)
    {
        if (disposed) return;
        if (payload["sessionId"] is null) payload["sessionId"] = SessionId;
        if (outbox.Count > 200) return; // backpressure: drop new inputs rather than growing without bound
        outbox.Enqueue(payload);
    }

    internal void Send(JsonObject payload) => Enqueue(payload);

    List<string> SealOutbox()
    {
        var envelopes = new List<string>();
        while (outbox.TryDequeue(out var payload))
        {
            try
            {
                var env = engine.SealFor(device, V2Crypto.PurposeRemote, Encoding.UTF8.GetBytes(payload.ToJsonString()));
                envelopes.Add(env.ToJson());
            }
            catch { /* skip unsealable */ }
        }
        return envelopes;
    }

    async Task RunAsync(CancellationToken ct)
    {
        while (!ct.IsCancellationRequested && !disposed)
        {
            try
            {
                if (Transport == "lan")
                {
                    AnnounceTransport();
                    var envelopes = SealOutbox();
                    var request = new JsonObject
                    {
                        ["op"] = "remote",
                        ["envelopes"] = new JsonArray(envelopes.Select(e => (JsonNode)JsonNode.Parse(e)!).ToArray())
                    };
                    string response;
                    try
                    {
                        // Remote sessions always use the dedicated Remote port (47824), advertised at pairing as remotePort.
                        response = await LanV2.SendAsync(device.EffectiveLanHost, device.EffectiveRemotePort, device.SignPub, request.ToJsonString(), TimeSpan.FromSeconds(4), ct);
                    }
                    catch (V2Exception e)
                    {
                        lanFailures++; LastError = e.Code;
                        if (lanFailures >= 2 && runtime.RelayConnected) { await SwitchToRelayAsync("lan_failed", ct); continue; }
                        if (lanFailures >= 6) { FailAndClose(e.Code); return; }
                        await Task.Delay(250, ct); continue;
                    }
                    using var doc = JsonDocument.Parse(response);
                    var root = doc.RootElement;
                    if (!root.TryGetProperty("ok", out var ok) || ok.ValueKind != JsonValueKind.True)
                    {
                        string err = root.TryGetProperty("error", out var ee) ? ee.GetString() ?? "lan_error" : "lan_error";
                        lanFailures++;
                        if (err == "untrusted_device") { FailAndClose("untrusted_device"); return; }
                        if (lanFailures >= 2 && runtime.RelayConnected) { await SwitchToRelayAsync(err, ct); continue; }
                        await Task.Delay(250, ct); continue;
                    }
                    lanFailures = 0;
                    BytesSent += envelopes.Sum(e => (long)e.Length);
                    if (root.TryGetProperty("envelopes", out var arr) && arr.ValueKind == JsonValueKind.Array)
                    {
                        foreach (var envEl in arr.EnumerateArray())
                        {
                            string json = envEl.GetRawText();
                            BytesReceived += json.Length;
                            ProcessHostEnvelope(json);
                        }
                    }
                    await Task.Delay(35, ct);
                }
                else
                {
                    if (!runtime.RelayConnected) { await Task.Delay(150, ct); continue; }
                    string? target = await runtime.ResolveRelayTargetForAsync(device, ct);
                    if (string.IsNullOrEmpty(target)) { FailAndClose("peer_not_registered_on_relay"); return; }
                    AnnounceTransport();
                    var envelopes = SealOutbox();
                    foreach (var envJson in envelopes)
                    {
                        byte[] bytes = Encoding.UTF8.GetBytes(envJson);
                        try { await runtime.Relay!.SendAsync(target, bytes, store: false, ct); BytesSent += bytes.Length; relayFailures = 0; }
                        catch (RelayException e) { relayFailures++; LastError = e.Code; if (relayFailures >= 10) { FailAndClose(e.Code); return; } break; }
                    }
                    await Task.Delay(30, ct);
                }
            }
            catch (OperationCanceledException) { break; }
            catch (Exception) { await Task.Delay(200, ct); }
        }
    }

    async Task SwitchToRelayAsync(string reason, CancellationToken ct)
    {
        LastError = reason;
        Transport = "relay";
        if (!runtime.RelayConnected)
        {
            for (int i = 0; i < 80 && !runtime.RelayConnected && !ct.IsCancellationRequested; i++) await Task.Delay(100, ct);
        }
    }

    void FailAndClose(string error)
    {
        if (disposed) return;
        State = "error"; LastError = error;
        OnClosed?.Invoke(error);
    }

    /// <summary>Called by SyncV2Runtime when a Relay delivery carries a remote-purpose envelope for this viewer session.</summary>
    internal void HandleIncomingRelay(string envelopeJson)
    {
        BytesReceived += envelopeJson.Length;
        ProcessHostEnvelope(envelopeJson);
    }

    void ProcessHostEnvelope(string envJson)
    {
        var env = V2Envelope.TryParse(envJson);
        if (env is null || env.V != 2 || env.Purpose != V2Crypto.PurposeRemote) return;
        if (env.From != device.Id || env.To != identity.DeviceId) return;
        byte[] plain;
        try { plain = V2Crypto.Open(identity, env, device.SignPub); }
        catch (V2Exception) { return; }
        if (!replay.TryAccept(env.From, V2Crypto.PurposeRemote, env.Seq, env.Id)) return;
        JsonObject? payload;
        try { payload = JsonNode.Parse(Encoding.UTF8.GetString(plain)) as JsonObject; } catch { return; }
        if (payload is null) return;
        string t = payload["t"]?.GetValue<string>() ?? "";
        string sid = payload["sessionId"]?.GetValue<string>() ?? SessionId;
        if (sid != SessionId && t is not ("end" or "auth-result")) return;
        if (t == "auth-result")
        {
            if (payload["ok"]?.GetValue<bool>() != true)
            {
                string err = payload["error"]?.GetValue<string>() ?? "denied";
                State = "error"; LastError = err;
                OnMessage?.Invoke(payload);
                OnClosed?.Invoke(err);
                return;
            }
            State = "active";
        }
        if (t == "frame") Interlocked.Increment(ref FramesReceived);
        OnMessage?.Invoke(payload);
        if (t == "end")
        {
            State = "closed"; LastError = payload["reason"]?.GetValue<string>() ?? "ended";
            OnClosed?.Invoke(LastError);
        }
    }

    public void Dispose()
    {
        if (disposed) return;
        disposed = true;
        try { cts.Cancel(); } catch { }
        try { loop?.Wait(500); } catch { }
        runtime.ClearActiveRemoteClient(this);
        cts.Dispose();
    }
}
