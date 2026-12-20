using System.IO;
using System.Net.Http;
using System.Net.Http.Headers;
using System.Net.WebSockets;
using System.Text;
using System.Text.Json;

namespace FluxShell.Desktop.Services;

internal sealed class RelayException : Exception
{
    internal string Code { get; }
    internal int Status { get; }
    internal RelayException(string code, int status = 0) : base(code) { Code = code; Status = status; }
}

internal sealed record RelayDirectoryDevice(string Id, string DeviceKeyId, string Name, string Platform, string AppVersion, string SignPub, string KexPub, long LastSeen);

/// <summary>REST client for FluxShell Relay (accounts, device registration, directory). HTTPS with system certificate validation is enforced.</summary>
internal sealed class RelayApi
{
    static readonly HttpClient Http = new() { Timeout = TimeSpan.FromSeconds(15) };
    static readonly JsonSerializerOptions Json = V2Json.Options;

    internal static string OfficialCloudUrl { get; set; } = ""; // set by build/deployment configuration; empty means not available in this build

    internal static Uri NormalizeBaseUrl(string url, bool allowLoopbackHttp = false)
    {
        string trimmed = (url ?? "").Trim().TrimEnd('/');
        if (!Uri.TryCreate(trimmed, UriKind.Absolute, out var uri)) throw new RelayException("bad_url");
        if (uri.Scheme == Uri.UriSchemeHttps) return uri;
        if (uri.Scheme == Uri.UriSchemeHttp && (allowLoopbackHttp || uri.IsLoopback) && (uri.IsLoopback || uri.Host == "localhost"))
            return uri;
        throw new RelayException("https_required");
    }

    internal static bool IsOfficialCloud(string url)
    {
        if (string.IsNullOrWhiteSpace(OfficialCloudUrl)) return false;
        try { return string.Equals(NormalizeBaseUrl(url).GetLeftPart(UriPartial.Authority), NormalizeBaseUrl(OfficialCloudUrl, true).GetLeftPart(UriPartial.Authority), StringComparison.OrdinalIgnoreCase); }
        catch { return false; }
    }

    static async Task<JsonElement> RequestAsync(HttpMethod method, string baseUrl, string path, object? body, string? bearer, CancellationToken ct)
    {
        var uri = NormalizeBaseUrl(baseUrl);
        using var req = new HttpRequestMessage(method, new Uri(uri, path));
        if (body is not null) req.Content = new StringContent(JsonSerializer.Serialize(body, Json), Encoding.UTF8, "application/json");
        if (!string.IsNullOrEmpty(bearer)) req.Headers.Authorization = new AuthenticationHeaderValue("Bearer", bearer);
        HttpResponseMessage res;
        try { res = await Http.SendAsync(req, HttpCompletionOption.ResponseHeadersRead, ct); }
        catch (HttpRequestException) { throw new RelayException("network_error"); }
        catch (TaskCanceledException) when (!ct.IsCancellationRequested) { throw new RelayException("timeout"); }
        string text = await res.Content.ReadAsStringAsync(ct);
        JsonElement root = default;
        try { root = JsonDocument.Parse(text).RootElement.Clone(); } catch { /* handled below */ }
        if (!res.IsSuccessStatusCode || (root.ValueKind == JsonValueKind.Object && root.TryGetProperty("ok", out var ok) && ok.ValueKind == JsonValueKind.False))
        {
            string code = root.ValueKind == JsonValueKind.Object && root.TryGetProperty("error", out var e) ? e.GetString() ?? "relay_error" : "relay_error";
            throw new RelayException(code, (int)res.StatusCode);
        }
        return root;
    }

    internal static string GetString(JsonElement root, string name) => root.TryGetProperty(name, out var v) && v.ValueKind == JsonValueKind.String ? v.GetString() ?? "" : "";

    internal static async Task<(string Status, string Version, string RegistrationMode)> HealthAsync(string baseUrl, CancellationToken ct = default)
    {
        var root = await RequestAsync(HttpMethod.Get, baseUrl, "/healthz", null, null, ct);
        return (GetString(root, "status"), GetString(root, "version"), "");
    }

    internal static async Task<(string RegistrationMode, string Version)> MetaAsync(string baseUrl, CancellationToken ct = default)
    {
        var root = await RequestAsync(HttpMethod.Get, baseUrl, "/api/v1/meta", null, null, ct);
        return (GetString(root, "registrationMode"), GetString(root, "version"));
    }

    internal static Task<JsonElement> RegisterAsync(string baseUrl, string username, string password, string invite, CancellationToken ct = default) =>
        RequestAsync(HttpMethod.Post, baseUrl, "/api/v1/auth/register", new Dictionary<string, string> { ["username"] = username, ["password"] = password, ["invite"] = invite ?? "" }, null, ct);

    internal static Task<JsonElement> LoginAsync(string baseUrl, string username, string password, CancellationToken ct = default) =>
        RequestAsync(HttpMethod.Post, baseUrl, "/api/v1/auth/login", new Dictionary<string, string> { ["username"] = username, ["password"] = password }, null, ct);

    internal static Task<JsonElement> LoginMfaAsync(string baseUrl, string ticket, string code, CancellationToken ct = default) =>
        RequestAsync(HttpMethod.Post, baseUrl, "/api/v1/auth/login/mfa", new Dictionary<string, string> { ["ticket"] = ticket, ["code"] = code }, null, ct);

    internal static Task<JsonElement> LogoutAsync(string baseUrl, string sessionToken, CancellationToken ct = default) =>
        RequestAsync(HttpMethod.Post, baseUrl, "/api/v1/auth/logout", new Dictionary<string, string>(), sessionToken, ct);

    internal static Task<JsonElement> MeAsync(string baseUrl, string sessionToken, CancellationToken ct = default) =>
        RequestAsync(HttpMethod.Get, baseUrl, "/api/v1/me", null, sessionToken, ct);

    internal static Task<JsonElement> MfaEnrollAsync(string baseUrl, string sessionToken, CancellationToken ct = default) =>
        RequestAsync(HttpMethod.Post, baseUrl, "/api/v1/mfa/enroll", new Dictionary<string, string>(), sessionToken, ct);

    internal static Task<JsonElement> MfaActivateAsync(string baseUrl, string sessionToken, string code, CancellationToken ct = default) =>
        RequestAsync(HttpMethod.Post, baseUrl, "/api/v1/mfa/activate", new Dictionary<string, string> { ["code"] = code }, sessionToken, ct);

    internal static Task<JsonElement> RegisterDeviceAsync(string baseUrl, string sessionToken, string name, string appVersion, string deviceKeyId, string signPub, string kexPub, CancellationToken ct = default) =>
        RequestAsync(HttpMethod.Post, baseUrl, "/api/v1/devices", new Dictionary<string, string>
        {
            ["name"] = name, ["platform"] = "windows", ["appVersion"] = appVersion, ["deviceKeyId"] = deviceKeyId, ["signPub"] = signPub, ["kexPub"] = kexPub
        }, sessionToken, ct);

    internal static async Task<List<RelayDirectoryDevice>> DirectoryAsync(string baseUrl, string sessionToken, CancellationToken ct = default)
    {
        var root = await RequestAsync(HttpMethod.Get, baseUrl, "/api/v1/directory", null, sessionToken, ct);
        var list = new List<RelayDirectoryDevice>();
        if (root.TryGetProperty("devices", out var arr) && arr.ValueKind == JsonValueKind.Array)
        {
            foreach (var d in arr.EnumerateArray())
                list.Add(new RelayDirectoryDevice(GetString(d, "id"), GetString(d, "deviceKeyId"), GetString(d, "name"), GetString(d, "platform"), GetString(d, "appVersion"), GetString(d, "signPub"), GetString(d, "kexPub"),
                    d.TryGetProperty("lastSeen", out var ls) && ls.TryGetInt64(out long l) ? l : 0));
        }
        return list;
    }

    internal static async Task<List<JsonElement>> DevicesAsync(string baseUrl, string sessionToken, CancellationToken ct = default)
    {
        var root = await RequestAsync(HttpMethod.Get, baseUrl, "/api/v1/devices", null, sessionToken, ct);
        var list = new List<JsonElement>();
        if (root.TryGetProperty("devices", out var arr) && arr.ValueKind == JsonValueKind.Array) foreach (var d in arr.EnumerateArray()) list.Add(d.Clone());
        return list;
    }

    internal static Task RevokeDeviceAsync(string baseUrl, string sessionToken, string relayDeviceId, CancellationToken ct = default) =>
        RequestAsync(HttpMethod.Delete, baseUrl, "/api/v1/devices/" + Uri.EscapeDataString(relayDeviceId), null, sessionToken, ct);
}

internal sealed record RelayDelivery(string MessageId, string FromRelayDeviceId, byte[] Payload);

/// <summary>Persistent WebSocket device channel to the Relay. Receives opaque envelope payloads and reconnects automatically.</summary>
internal sealed class RelayChannel : IAsyncDisposable
{
    readonly string baseUrl;
    readonly string deviceToken;
    readonly string deviceId;
    readonly SemaphoreSlim sendLock = new(1, 1);
    readonly object ackLock = new();
    readonly Dictionary<string, TaskCompletionSource<(bool Delivered, bool Stored)>> acks = new(StringComparer.Ordinal);
    readonly CancellationTokenSource lifetime = new();
    readonly SemaphoreSlim reconnectWake = new(0, 1);
    ClientWebSocket? socket;
    Task? loop;
    long bytesSent, bytesReceived;
    int rttMs;

    internal bool Connected { get; private set; }
    internal bool Revoked { get; private set; }
    internal string LastError { get; private set; } = "";
    internal long BytesSent => Interlocked.Read(ref bytesSent);
    internal long BytesReceived => Interlocked.Read(ref bytesReceived);
    internal int RttMs => Volatile.Read(ref rttMs);
    internal string DeviceId => deviceId;

    internal event Action<RelayDelivery>? Delivered;
    internal event Action? StateChanged;

    internal RelayChannel(string baseUrl, string deviceToken, string deviceId)
    {
        this.baseUrl = baseUrl.TrimEnd('/'); this.deviceToken = deviceToken; this.deviceId = deviceId;
    }

    internal void Start() { loop ??= Task.Run(() => RunAsync(lifetime.Token)); }

    /// <summary>Interrupts the reconnect backoff so the next connection attempt starts immediately.</summary>
    internal void Wake()
    {
        try { if (reconnectWake.CurrentCount == 0) reconnectWake.Release(); } catch (SemaphoreFullException) { } catch (ObjectDisposedException) { }
    }

    /// <summary>Waits until the channel has received the server "hello" (authenticated) or the timeout expires.</summary>
    internal async Task<bool> WaitConnectedAsync(TimeSpan timeout, CancellationToken ct = default)
    {
        if (Connected) return true;
        if (loop is null) Start();
        Wake();
        var deadline = DateTime.UtcNow + timeout;
        var lastWake = DateTime.UtcNow;
        while (!Connected && !Revoked && DateTime.UtcNow < deadline && !ct.IsCancellationRequested)
        {
            try { await Task.Delay(100, ct); }
            catch (OperationCanceledException) { break; }
            if ((DateTime.UtcNow - lastWake).TotalSeconds >= 1) { lastWake = DateTime.UtcNow; Wake(); }
        }
        return Connected;
    }

    Uri BuildWsUri()
    {
        var uri = RelayApi.NormalizeBaseUrl(baseUrl);
        var builder = new UriBuilder(uri) { Scheme = uri.Scheme == Uri.UriSchemeHttps ? "wss" : "ws", Path = "/ws/device", Query = "" };
        return builder.Uri;
    }

    async Task RunAsync(CancellationToken ct)
    {
        int delayMs = 1000;
        while (!ct.IsCancellationRequested && !Revoked)
        {
            var ws = new ClientWebSocket();
            ws.Options.KeepAliveInterval = TimeSpan.FromSeconds(20);
            socket = ws;
            try
            {
                using var connectCts = CancellationTokenSource.CreateLinkedTokenSource(ct); connectCts.CancelAfter(TimeSpan.FromSeconds(12));
                await ws.ConnectAsync(BuildWsUri(), connectCts.Token);
                await SendFrameAsync(new Dictionary<string, object?> { ["type"] = "auth", ["token"] = deviceToken }, connectCts.Token);
                delayMs = 1000;
                await ReceiveLoopAsync(ws, ct);
            }
            catch (OperationCanceledException) when (ct.IsCancellationRequested) { break; }
            catch (Exception e)
            {
                if (!Revoked) LastError = e is WebSocketException ? "relay_unreachable" : e.Message;
            }
            finally
            {
                Connected = false; StateChanged?.Invoke();
                FailPendingAcks();
                try { ws.Dispose(); } catch { }
                if (ReferenceEquals(socket, ws)) socket = null;
            }
            if (ct.IsCancellationRequested || Revoked) break;
            try { await reconnectWake.WaitAsync(delayMs, ct); } catch (OperationCanceledException) { break; }
            delayMs = Math.Min(delayMs * 2, 30000);
        }
    }

    async Task ReceiveLoopAsync(ClientWebSocket ws, CancellationToken ct)
    {
        byte[] buffer = new byte[64 * 1024];
        using var ms = new MemoryStream();
        while (ws.State == WebSocketState.Open && !ct.IsCancellationRequested)
        {
            ms.SetLength(0);
            WebSocketReceiveResult result;
            do
            {
                result = await ws.ReceiveAsync(buffer, ct);
                if (result.MessageType == WebSocketMessageType.Close) { try { await ws.CloseOutputAsync(WebSocketCloseStatus.NormalClosure, "", CancellationToken.None); } catch { } return; }
                if (ms.Length + result.Count > 2 * 1024 * 1024) throw new WebSocketException("frame too large");
                ms.Write(buffer, 0, result.Count);
            } while (!result.EndOfMessage);
            Interlocked.Add(ref bytesReceived, ms.Length);
            using var doc = JsonDocument.Parse(ms.ToArray());
            var root = doc.RootElement;
            string type = RelayApi.GetString(root, "type");
            switch (type)
            {
                case "hello":
                    Connected = true; LastError = ""; StateChanged?.Invoke();
                    while (reconnectWake.Wait(0)) { /* drain stale wake-ups after a successful connect */ }
                    _ = MeasureRttAsync(ws);
                    break;
                case "deliver":
                    if (root.TryGetProperty("payload", out var p) && p.ValueKind == JsonValueKind.String)
                    {
                        try
                        {
                            byte[] payload = Convert.FromBase64String(p.GetString() ?? "");
                            Delivered?.Invoke(new RelayDelivery(RelayApi.GetString(root, "id"), RelayApi.GetString(root, "from"), payload));
                        }
                        catch { /* ignore malformed base64 */ }
                    }
                    break;
                case "ack":
                    CompleteAck(RelayApi.GetString(root, "id"), (root.TryGetProperty("delivered", out var d) && d.ValueKind == JsonValueKind.True,
                        root.TryGetProperty("stored", out var s) && s.ValueKind == JsonValueKind.True));
                    break;
                case "error":
                    string id = RelayApi.GetString(root, "id");
                    string code = RelayApi.GetString(root, "error");
                    if (!string.IsNullOrEmpty(id)) CompleteAck(id, (false, false), code);
                    else if (code is "unauthorized" or "revoked") { Revoked = true; LastError = code; }
                    else if (!string.IsNullOrEmpty(code)) { LastError = code; StateChanged?.Invoke(); }
                    break;
                case "pong":
                    if (root.TryGetProperty("ts", out var tsEl) && tsEl.TryGetInt64(out long sent))
                        Volatile.Write(ref rttMs, (int)Math.Max(0, DateTimeOffset.UtcNow.ToUnixTimeMilliseconds() - sent));
                    break;
                case "event":
                    if (RelayApi.GetString(root, "event") == "force-disconnect")
                    {
                        // Terminal reasons stop reconnecting; admin_disconnect (temporary kick/reload) must reconnect automatically.
                        string reason = RelayApi.GetString(root, "reason");
                        bool terminal = reason is "revoked" or "keys_rotated" or "account_deleted" or "unauthorized";
                        if (terminal) { Revoked = true; LastError = reason == "unauthorized" ? "unauthorized" : "revoked"; }
                        else { LastError = ""; }
                    }
                    break;
            }
        }
    }

    async Task MeasureRttAsync(ClientWebSocket ws)
    {
        try
        {
            await sendLock.WaitAsync(lifetime.Token);
            try { if (ws.State == WebSocketState.Open) await SendFrameAsync(new Dictionary<string, object?> { ["type"] = "ping", ["ts"] = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds() }, lifetime.Token); }
            finally { sendLock.Release(); }
        }
        catch { /* ignore */ }
    }

    internal async Task PingAsync(CancellationToken ct = default)
    {
        if (!Connected || socket is not { State: WebSocketState.Open }) throw new RelayException("relay_offline");
        await sendLock.WaitAsync(ct);
        try { await SendFrameAsync(new Dictionary<string, object?> { ["type"] = "ping", ["ts"] = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds() }, ct); }
        finally { sendLock.Release(); }
    }

    void CompleteAck(string id, (bool Delivered, bool Stored) result, string? error = null)
    {
        TaskCompletionSource<(bool, bool)>? tcs;
        lock (ackLock) { if (!acks.Remove(id, out tcs)) return; }
        if (error is not null) tcs.TrySetException(new RelayException(error)); else tcs.TrySetResult(result);
    }

    void FailPendingAcks()
    {
        List<TaskCompletionSource<(bool, bool)>> pending;
        lock (ackLock) { pending = acks.Values.ToList(); acks.Clear(); }
        foreach (var tcs in pending) tcs.TrySetException(new RelayException("relay_offline"));
    }

    async Task SendFrameAsync(Dictionary<string, object?> frame, CancellationToken ct)
    {
        if (socket is not { State: WebSocketState.Open } ws) throw new RelayException("relay_offline");
        byte[] bytes = JsonSerializer.SerializeToUtf8Bytes(frame, V2Json.Options);
        await ws.SendAsync(bytes, WebSocketMessageType.Text, true, ct);
    }

    internal async Task SendAsync(string toRelayDeviceId, byte[] envelopeBytes, bool store, CancellationToken ct = default)
    {
        if (!Connected) throw new RelayException("relay_offline");
        string id = V2Crypto.NewId();
        var tcs = new TaskCompletionSource<(bool, bool)>(TaskCreationOptions.RunContinuationsAsynchronously);
        lock (ackLock) acks[id] = tcs;
        string payload = Convert.ToBase64String(envelopeBytes);
        await sendLock.WaitAsync(ct);
        try
        {
            await SendFrameAsync(new Dictionary<string, object?> { ["type"] = "send", ["id"] = id, ["to"] = toRelayDeviceId, ["payload"] = payload, ["store"] = store }, ct);
        }
        catch { lock (ackLock) acks.Remove(id); throw; }
        finally { sendLock.Release(); }
        Interlocked.Add(ref bytesSent, envelopeBytes.Length);
        using var timeout = CancellationTokenSource.CreateLinkedTokenSource(ct); timeout.CancelAfter(TimeSpan.FromSeconds(10));
        try { await tcs.Task.WaitAsync(timeout.Token); }
        catch (OperationCanceledException) { lock (ackLock) acks.Remove(id); throw new RelayException("relay_timeout"); }
    }

    internal async Task AcknowledgeAsync(string messageId, CancellationToken ct = default)
    {
        if (!Connected) return;
        await sendLock.WaitAsync(ct);
        try { await SendFrameAsync(new Dictionary<string, object?> { ["type"] = "recv", ["id"] = messageId }, ct); }
        catch { /* at-least-once delivery: duplicates are rejected by replay guard */ }
        finally { sendLock.Release(); }
    }

    public async ValueTask DisposeAsync()
    {
        lifetime.Cancel();
        try { socket?.Abort(); } catch { }
        if (loop is not null) { try { await loop.WaitAsync(TimeSpan.FromSeconds(2)); } catch { } }
        lifetime.Dispose(); sendLock.Dispose(); reconnectWake.Dispose();
    }
}
