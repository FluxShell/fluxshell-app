using System.IO;
using System.Net;
using System.Net.Security;
using System.Net.Sockets;
using System.Security.Authentication;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Text;
using System.Text.Json;

namespace FluxShell.Desktop.Services;

internal sealed class PairingPending
{
    public string PairId { get; set; } = "";
    public long CreatedAt { get; set; }
    public string Code { get; set; } = "";
    public string DeviceId { get; set; } = "";
    public string DeviceName { get; set; } = "";
    public string Platform { get; set; } = "";
    public string AppVersion { get; set; } = "";
    public string SignPub { get; set; } = "";
    public string KexPub { get; set; } = "";
    public string Fingerprint { get; set; } = "";
    public string Sas { get; set; } = "";
    public string Host { get; set; } = "";
    public int LanPort { get; set; }
    public int RemotePort { get; set; } = 47824;
    public long ExpiresAt { get; set; }
    public bool Confirmed { get; set; }
}

internal sealed class PairAttempt
{
    public string Host { get; set; } = "";
    public int Port { get; set; }
    public string Code { get; set; } = "";
    public string ResponderId { get; set; } = "";
    public string ResponderName { get; set; } = "";
    public string SignPub { get; set; } = "";
    public string KexPub { get; set; } = "";
    public string Fingerprint { get; set; } = "";
    public string Sas { get; set; } = "";
    public int LanPort { get; set; }
    public int RemotePort { get; set; } = 47824;
    public string AppVersion { get; set; } = "FluxShell Android";
    public string PairId { get; set; } = "";
}

internal sealed class MergeFeedback
{
    internal bool Ok { get; init; } = true;
    internal string Error { get; init; } = "";
    internal Sync2Doc? AckDoc { get; init; }
    internal string Summary { get; init; } = "";
    internal int Conflicts { get; init; }
    internal bool NeedsAttention { get; init; }
}

internal sealed class SyncOperationResult
{
    internal bool Ok { get; init; }
    internal string Error { get; init; } = "";
    internal string RequestId { get; init; } = "";
    internal string Summary { get; init; } = "";
    internal int Added { get; init; }
    internal int Updated { get; init; }
    internal int Removed { get; init; }
    internal int Conflicts { get; init; }
    internal bool NeedsAttention { get; init; }
}

/// <summary>Pure protocol engine (no UI dependencies): pair-v2 handshake, E2EE sync envelopes, merge callbacks. Testable on net10.0.</summary>
internal sealed class V2Engine
{
    internal V2Identity Identity { get; }
    readonly V2ReplayGuard replay;
    readonly V2SequenceStore sequences;
    readonly string deviceName, platform, appVersion;
    int lanPort;
    readonly Func<string, SyncDevice?> lookupTrusted;
    readonly Action<SyncDevice> trustDevice;
    readonly Func<SyncDevice, Sync2Doc, MergeFeedback> mergeOffer;
    readonly Func<SyncDevice, Sync2Doc, MergeFeedback> mergeAck;
    readonly object pairLock = new();
    string pairingCode = "";
    long pairingExpiresAt;
    int pairingAttempts;
    readonly Dictionary<string, PairingPending> pending = new(StringComparer.Ordinal);
    readonly object ackLock = new();
    readonly Dictionary<string, TaskCompletionSource<MergeFeedback>> pendingAcks = new(StringComparer.Ordinal);
    readonly object sequencesLock = new();

    internal event Action<PairingPending>? PairingRequested;
    internal event Action? Changed;

    internal V2Engine(V2Identity identity, V2ReplayGuard replay, V2SequenceStore sequences, string deviceName, string platform, string appVersion, int lanPort,
        Func<string, SyncDevice?> lookupTrusted, Action<SyncDevice> trustDevice,
        Func<SyncDevice, Sync2Doc, MergeFeedback> mergeOffer, Func<SyncDevice, Sync2Doc, MergeFeedback> mergeAck)
    {
        Identity = identity; this.replay = replay; this.sequences = sequences; this.deviceName = deviceName; this.platform = platform;
        this.appVersion = appVersion; this.lanPort = lanPort; this.lookupTrusted = lookupTrusted; this.trustDevice = trustDevice;
        this.mergeOffer = mergeOffer; this.mergeAck = mergeAck;
        RotatePairingCode();
    }

    internal void UpdateLanPort(int port) { lanPort = port; }
    /// <summary>LAN port of the Remote host listener (47824), advertised in pairing ack/confirm devices. Separate from the sync port 47823.</summary>
    internal int RemoteLanPort { get; set; } = 47824;

    // ---------- pairing code ----------
    internal string PairingCodeExpiryText() => "";
    internal string RotatePairingCode()
    {
        lock (pairLock)
        {
            pairingCode = RandomNumberGenerator.GetInt32(0, 1_000_000).ToString("D6");
            pairingExpiresAt = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds() + 5 * 60 * 1000;
            pairingAttempts = 0;
            return pairingCode;
        }
    }
    internal string CurrentPairingCode { get { lock (pairLock) { if (DateTimeOffset.UtcNow.ToUnixTimeMilliseconds() > pairingExpiresAt) RotatePairingCode(); return pairingCode; } } }
    internal long PairingExpiresAt { get { lock (pairLock) { if (DateTimeOffset.UtcNow.ToUnixTimeMilliseconds() > pairingExpiresAt) RotatePairingCode(); return pairingExpiresAt; } } }
    /// <summary>Compact QR payload (fits QR v6 ECC-L): the initiator pins the responder key bundle by fingerprint; keys are returned in the signed pair-v2-ack.</summary>
    internal string QrPayload(string host) =>
        $"fluxshell://pair?v=2&h={Uri.EscapeDataString(host)}&p={lanPort}&c={CurrentPairingCode}&f={Identity.Fingerprint}";

    internal List<PairingPending> PendingPairings()
    {
        lock (pairLock) { PrunePending(); return pending.Values.Select(ClonePending).ToList(); }
    }
    static PairingPending ClonePending(PairingPending p) => new()
    {
        PairId = p.PairId, CreatedAt = p.CreatedAt,
        Code = p.Code, DeviceId = p.DeviceId, DeviceName = p.DeviceName, Platform = p.Platform, AppVersion = p.AppVersion, SignPub = p.SignPub, KexPub = p.KexPub,
        Fingerprint = p.Fingerprint, Sas = p.Sas, Host = p.Host, LanPort = p.LanPort, RemotePort = p.RemotePort, ExpiresAt = p.ExpiresAt, Confirmed = p.Confirmed
    };
    void PrunePending()
    {
        long now = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        foreach (var key in pending.Where(kv => kv.Value.ExpiresAt < now).Select(kv => kv.Key).ToList()) pending.Remove(key);
    }
    internal bool ApprovePending(string deviceId, bool approve)
    {
        lock (pairLock)
        {
            PrunePending();
            var matches = pending.Values.Where(p => p.DeviceId == deviceId).OrderByDescending(p => p.CreatedAt).ToList();
            if (matches.Count == 0) return false;
            if (!approve)
            {
                foreach (var m in matches) pending.Remove(m.PairId);
                Changed?.Invoke();
                return true;
            }
            var latest = matches[0];
            foreach (var older in matches.Skip(1)) pending.Remove(older.PairId);
            latest.Confirmed = true;
            Changed?.Invoke();
            return true;
        }
    }

    PairingPending? FindPending(string? pairId, string deviceId)
    {
        if (!string.IsNullOrEmpty(pairId)) return pending.TryGetValue(pairId, out var byId) && byId.DeviceId == deviceId ? byId : null;
        return pending.Values.Where(p => p.DeviceId == deviceId).OrderByDescending(p => p.CreatedAt).FirstOrDefault();
    }

    static bool TryImportPublicKey(string spkiB64, out string normalized)
    {
        normalized = "";
        try
        {
            byte[] spki = Convert.FromBase64String(spkiB64);
            if (spki.Length is < 80 or > 200) return false;
            using var ecdsa = ECDsa.Create(); ecdsa.ImportSubjectPublicKeyInfo(spki, out _);
            using var ecdh = ECDiffieHellman.Create(); ecdh.ImportSubjectPublicKeyInfo(spki, out _);
            normalized = Convert.ToBase64String(spki);
            return true;
        }
        catch { return false; }
    }

    static string RandomNonce() => Convert.ToHexString(RandomNumberGenerator.GetBytes(16)).ToLowerInvariant();

    // ---------- LAN request dispatcher ----------
    internal string HandleRequest(string requestJson, string remoteHost)
    {
        try
        {
            using var doc = JsonDocument.Parse(requestJson);
            var root = doc.RootElement;
            string op = Str(root, "op");
            return op switch
            {
                "ping" => JsonSerializer.Serialize(new Dictionary<string, object?> { ["ok"] = true, ["serverTs"] = Now(), ["protocol"] = 2, ["deviceId"] = Identity.DeviceId }),
                "pair-v2-hello" => JsonSerializer.Serialize(HandlePairHello(root, remoteHost)),
                "pair-v2-confirm" => JsonSerializer.Serialize(HandlePairConfirm(root)),
                "envelope" => HandleEnvelopeRequest(root),
                _ => JsonSerializer.Serialize(new Dictionary<string, object?> { ["ok"] = false, ["error"] = "unknown_operation" })
            };
        }
        catch (JsonException) { return JsonSerializer.Serialize(new Dictionary<string, object?> { ["ok"] = false, ["error"] = "bad_json" }); }
        catch { return JsonSerializer.Serialize(new Dictionary<string, object?> { ["ok"] = false, ["error"] = "internal_error" }); }
    }

    static long Now() => DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
    static string Str(JsonElement e, string name) => e.ValueKind == JsonValueKind.Object && e.TryGetProperty(name, out var v) && v.ValueKind == JsonValueKind.String ? v.GetString() ?? "" : "";
    static int Int(JsonElement e, string name) => e.ValueKind == JsonValueKind.Object && e.TryGetProperty(name, out var v) && v.TryGetInt32(out int i) ? i : 0;

    Dictionary<string, object?> HandlePairHello(JsonElement root, string remoteHost)
    {
        if (Int(root, "v") != 2) return Error("unsupported_version");
        string code = Str(root, "code"), deviceId = Str(root, "deviceId"), name = Str(root, "deviceName").Trim(), signPub = Str(root, "signPub"), kexPub = Str(root, "kexPub"), nonce = Str(root, "nonce"), sig = Str(root, "sig");
        if (!V2Crypto.IsLowerHex(deviceId, 32) || deviceId == Identity.DeviceId) return Error("bad_device_id");
        if (name.Length is < 1 or > 64 || nonce.Length is < 16 or > 64) return Error("bad_request");
        if (!TryImportPublicKey(signPub, out signPub) || !TryImportPublicKey(kexPub, out kexPub)) return Error("bad_public_key");
        lock (pairLock)
        {
            if (DateTimeOffset.UtcNow.ToUnixTimeMilliseconds() > pairingExpiresAt) { RotatePairingCode(); return Error("code_expired"); }
            if (pairingAttempts >= 5) { RotatePairingCode(); return Error("too_many_attempts"); }
            if (!CryptographicOperations.FixedTimeEquals(Encoding.UTF8.GetBytes(code.PadLeft(6, '0')), Encoding.UTF8.GetBytes(pairingCode)))
            {
                pairingAttempts++;
                return Error("invalid_code");
            }
            if (!V2Crypto.Verify(signPub, V2Crypto.PairHelloCanonical(code, deviceId, signPub, kexPub, nonce), sig)) return Error("bad_signature");
            var existing = lookupTrusted(deviceId);
            if (existing is not null && existing.HasV2Keys && (existing.SignPub != signPub || existing.KexPub != kexPub)) return Error("device_id_conflict");
            string fingerprint = V2Crypto.Fingerprint(deviceId, signPub, kexPub);
            string sas = V2Crypto.ComputeSas(code, (deviceId, signPub, kexPub), (Identity.DeviceId, Identity.SignPublicSpki, Identity.KexPublicSpki));
            int helloLanPort = Int(root, "lanPort");
            if (helloLanPort is < 1 or > 65535) helloLanPort = 47823;
            int helloRemotePort = Int(root, "remotePort");
            if (helloRemotePort is < 1 or > 65535) helloRemotePort = 47824; // legacy initiators (Desktop 8.0/Android 4.5.1) do not send remotePort
            // One active pairing request per remote device: a repeated hello replaces the stale pending request.
            foreach (var oldKey in pending.Where(kv => kv.Value.DeviceId == deviceId).Select(kv => kv.Key).ToList()) pending.Remove(oldKey);
            string pairId = RandomNonce();
            long createdAt = Now();
            var p = new PairingPending
            {
                PairId = pairId, CreatedAt = createdAt, Code = code, DeviceId = deviceId, DeviceName = name, Platform = Str(root, "platform"), AppVersion = Str(root, "appVersion"), SignPub = signPub, KexPub = kexPub,
                Fingerprint = fingerprint, Sas = sas, Host = remoteHost, LanPort = helloLanPort, RemotePort = helloRemotePort, ExpiresAt = createdAt + 5 * 60 * 1000, Confirmed = false
            };
            pending[pairId] = p;
            string ackNonce = RandomNonce();
            string ackSig = Convert.ToBase64String(V2Crypto.Sign(Identity, V2Crypto.PairAckCanonical(code, deviceId, Identity.DeviceId, Identity.SignPublicSpki, Identity.KexPublicSpki, ackNonce)));
            var response = new Dictionary<string, object?>
            {
                ["ok"] = true, ["stage"] = "confirm", ["deviceId"] = Identity.DeviceId, ["deviceName"] = deviceName, ["appVersion"] = appVersion, ["signPub"] = Identity.SignPublicSpki,
                ["kexPub"] = Identity.KexPublicSpki, ["nonce"] = ackNonce, ["sas"] = sas, ["lanPort"] = lanPort, ["remotePort"] = RemoteLanPort, ["pid"] = pairId, ["sig"] = ackSig
            };
            _ = Task.Run(() => { try { PairingRequested?.Invoke(ClonePending(p)); } catch { } });
            return response;
        }
    }

    Dictionary<string, object?> HandlePairConfirm(JsonElement root)
    {
        string code = Str(root, "code"), initiatorId = Str(root, "deviceId"), sas = Str(root, "sas"), nonce = Str(root, "nonce"), sig = Str(root, "sig"), pairId = Str(root, "pid");
        lock (pairLock)
        {
            PrunePending();
            var p = FindPending(pairId, initiatorId);
            if (p is null) return Error("no_pending_request");
            if (p.Code != code || p.Sas != sas) return Error("sas_mismatch");
            string canonical = pairId.Length > 0
                ? V2Crypto.PairConfirmCanonicalV2(code, initiatorId, Identity.DeviceId, sas, pairId, nonce)
                : V2Crypto.PairConfirmCanonical(code, initiatorId, Identity.DeviceId, sas, nonce);
            if (!V2Crypto.Verify(p.SignPub, canonical, sig)) return Error("bad_signature");
            if (!p.Confirmed) return Error("awaiting_local_confirmation");
            var existing = lookupTrusted(initiatorId);
            if (existing is not null && existing.HasV2Keys && (existing.SignPub != p.SignPub || existing.KexPub != p.KexPub)) return Error("device_id_conflict");
            long now = Now();
            var device = new SyncDevice(initiatorId, p.DeviceName, "", p.Host, 0, now, now, false, p.SignPub, p.KexPub, 2, p.Platform, p.AppVersion, p.Fingerprint,
                p.Host, p.LanPort > 0 ? p.LanPort : 47823, [], 0, "", false, p.RemotePort > 0 ? p.RemotePort : 47824);
            trustDevice(device);
            pending.Remove(p.PairId);
            RotatePairingCode();
            Changed?.Invoke();
            return new Dictionary<string, object?> { ["ok"] = true, ["trusted"] = true };
        }
    }

    static Dictionary<string, object?> Error(string code) => new() { ["ok"] = false, ["error"] = code };

    // ---------- pairing initiator ----------
    internal async Task<PairAttempt> BeginPairAsync(string host, int port, string code, string expectedFingerprint, CancellationToken ct)
    {
        if (!System.Text.RegularExpressions.Regex.IsMatch(code, @"\A\d{6}\z")) throw new V2Exception("bad_code");
        string nonce = RandomNonce();
        string sig = Convert.ToBase64String(V2Crypto.Sign(Identity, V2Crypto.PairHelloCanonical(code, Identity.DeviceId, Identity.SignPublicSpki, Identity.KexPublicSpki, nonce)));
        var request = new Dictionary<string, object?>
        {
            ["op"] = "pair-v2-hello", ["v"] = 2, ["deviceId"] = Identity.DeviceId, ["deviceName"] = deviceName, ["platform"] = platform, ["appVersion"] = appVersion,
            ["signPub"] = Identity.SignPublicSpki, ["kexPub"] = Identity.KexPublicSpki, ["code"] = code, ["nonce"] = nonce, ["lanPort"] = lanPort, ["remotePort"] = RemoteLanPort, ["sig"] = sig
        };
        string response = await LanV2.SendAsync(host, port, null, JsonSerializer.Serialize(request), TimeSpan.FromSeconds(10), ct);
        using var doc = JsonDocument.Parse(response);
        var root = doc.RootElement;
        if (!(root.TryGetProperty("ok", out var ok) && ok.ValueKind == JsonValueKind.True))
            throw new V2Exception(Str(root, "error") is { Length: > 0 } err ? err : "pair_failed");
        if (Str(root, "stage") != "confirm") throw new V2Exception("bad_stage");
        string rid = Str(root, "deviceId"), rName = Str(root, "deviceName"), rSign = Str(root, "signPub"), rKex = Str(root, "kexPub"), rNonce = Str(root, "nonce"), rSas = Str(root, "sas"), rSig = Str(root, "sig");
        if (!V2Crypto.IsLowerHex(rid, 32) || rid == Identity.DeviceId || !TryImportPublicKey(rSign, out rSign) || !TryImportPublicKey(rKex, out rKex)) throw new V2Exception("bad_ack");
        if (!V2Crypto.Verify(rSign, V2Crypto.PairAckCanonical(code, Identity.DeviceId, rid, rSign, rKex, rNonce), rSig)) throw new V2Exception("bad_ack_signature");
        string fingerprint = V2Crypto.Fingerprint(rid, rSign, rKex);
        if (!string.IsNullOrWhiteSpace(expectedFingerprint) && !string.Equals(fingerprint, NormalizeFingerprint(expectedFingerprint), StringComparison.Ordinal))
            throw new V2Exception("fingerprint_mismatch");
        string sas = V2Crypto.ComputeSas(code, (Identity.DeviceId, Identity.SignPublicSpki, Identity.KexPublicSpki), (rid, rSign, rKex));
        if (!CryptographicOperations.FixedTimeEquals(Encoding.UTF8.GetBytes(sas), Encoding.UTF8.GetBytes(rSas))) throw new V2Exception("sas_mismatch");
        int respLanPort = Int(root, "lanPort"); if (respLanPort is < 1 or > 65535) respLanPort = port;
        int respRemotePort = Int(root, "remotePort"); if (respRemotePort is < 1 or > 65535) respRemotePort = 47824;
        string respVersion = Str(root, "appVersion");
        return new PairAttempt { Host = host, Port = port, Code = code, ResponderId = rid, ResponderName = rName.Length > 0 ? rName : rid, SignPub = rSign, KexPub = rKex, Fingerprint = fingerprint, Sas = sas, LanPort = respLanPort, RemotePort = respRemotePort, AppVersion = respVersion.Length > 0 ? respVersion : "FluxShell Desktop", PairId = Str(root, "pid") };
    }

    internal static string NormalizeFingerprint(string value)
    {
        var sb = new StringBuilder();
        foreach (char c in value ?? "") if (Uri.IsHexDigit(c)) sb.Append(char.ToLowerInvariant(c));
        return sb.ToString();
    }

    /// <summary>
    /// Sends pair-v2-confirm. While the responder's user has not yet pressed "Approve", the responder answers
    /// "awaiting_local_confirmation"; we keep retrying (fresh nonce/signature) until the user confirms there or the wait expires.
    /// This makes the mutual-confirmation order independent (either side may confirm first).
    /// </summary>
    internal async Task<SyncDevice> FinishPairAsync(PairAttempt attempt, CancellationToken ct, TimeSpan? waitForRemote = null)
    {
        long deadline = Now() + (long)(waitForRemote ?? TimeSpan.FromSeconds(120)).TotalMilliseconds;
        bool hasPid = !string.IsNullOrEmpty(attempt.PairId);
        while (true)
        {
            string nonce = RandomNonce();
            string canonical = hasPid
                ? V2Crypto.PairConfirmCanonicalV2(attempt.Code, Identity.DeviceId, attempt.ResponderId, attempt.Sas, attempt.PairId, nonce)
                : V2Crypto.PairConfirmCanonical(attempt.Code, Identity.DeviceId, attempt.ResponderId, attempt.Sas, nonce);
            string sig = Convert.ToBase64String(V2Crypto.Sign(Identity, canonical));
            var request = new Dictionary<string, object?> { ["op"] = "pair-v2-confirm", ["deviceId"] = Identity.DeviceId, ["code"] = attempt.Code, ["sas"] = attempt.Sas, ["nonce"] = nonce, ["sig"] = sig };
            if (hasPid) request["pid"] = attempt.PairId;
            string response = await LanV2.SendAsync(attempt.Host, attempt.Port, attempt.SignPub, JsonSerializer.Serialize(request), TimeSpan.FromSeconds(10), ct);
            using var doc = JsonDocument.Parse(response);
            var root = doc.RootElement;
            if (root.TryGetProperty("ok", out var ok) && ok.ValueKind == JsonValueKind.True && root.TryGetProperty("trusted", out var trusted) && trusted.ValueKind == JsonValueKind.True)
            {
                long now = Now();
                return new SyncDevice(attempt.ResponderId, attempt.ResponderName, "", attempt.Host, attempt.Port, now, now, false, attempt.SignPub, attempt.KexPub, 2, "", attempt.AppVersion,
                    attempt.Fingerprint, attempt.Host, attempt.LanPort > 0 ? attempt.LanPort : attempt.Port, [], 0, "", false, attempt.RemotePort > 0 ? attempt.RemotePort : 47824);
            }
            string err = Str(root, "error") is { Length: > 0 } e ? e : "pair_confirm_failed";
            if (err == "awaiting_local_confirmation")
            {
                if (Now() >= deadline) throw new V2Exception("remote_confirmation_timeout");
                try { await Task.Delay(600, ct); } catch (OperationCanceledException) { throw new V2Exception("cancelled"); }
                continue;
            }
            throw new V2Exception(err);
        }
    }

    // ---------- sync envelopes ----------
    internal V2Envelope SealFor(SyncDevice device, string purpose, byte[] plaintext)
    {
        if (!device.HasV2Keys) throw new V2Exception("peer_not_v2");
        lock (sequencesLock) return V2Crypto.Seal(Identity, device.Id, device.KexPub, purpose, plaintext, sequences.Next(purpose));
    }

    internal bool VerifyAndRecord(V2Envelope env)
    {
        // Called with an already opened (signature+timestamp verified) envelope.
        return replay.TryAccept(env.From, env.Purpose, env.Seq, env.Id);
    }

    internal string HandleEnvelopeRequest(JsonElement root)
    {
        if (!root.TryGetProperty("envelope", out var envEl) || envEl.ValueKind != JsonValueKind.Object) return JsonSerializer.Serialize(Error("bad_envelope"));
        var result = ProcessEnvelope(envEl.GetRawText(), out string? replyEnvelope);
        if (!result.Ok) return JsonSerializer.Serialize(Error(result.Error));
        return JsonSerializer.Serialize(new Dictionary<string, object?> { ["ok"] = true, ["envelope"] = replyEnvelope is null ? null : JsonSerializer.Deserialize<JsonElement>(replyEnvelope), ["requestId"] = result.RequestId });
    }

    /// <summary>Open, verify, replay-check and process an envelope (LAN request or relay payload). May produce a reply envelope (for sync-offer).</summary>
    internal SyncOperationResult ProcessEnvelope(string envelopeJson, out string? replyEnvelope)
    {
        replyEnvelope = null;
        var parsed = V2Envelope.TryParse(envelopeJson);
        if (parsed is null || parsed.V != 2) return new SyncOperationResult { Ok = false, Error = "bad_envelope" };
        var device = lookupTrusted(parsed.From);
        if (device is null || !device.HasV2Keys) return new SyncOperationResult { Ok = false, Error = "untrusted_device" };
        byte[] plain;
        try { plain = V2Crypto.Open(Identity, parsed, device.SignPub); }
        catch (V2Exception e) { return new SyncOperationResult { Ok = false, Error = e.Code }; }
        if (parsed.Purpose != V2Crypto.PurposeSync) return new SyncOperationResult { Ok = false, Error = "unsupported_purpose" };
        if (!replay.TryAccept(parsed.From, parsed.Purpose, parsed.Seq, parsed.Id)) return new SyncOperationResult { Ok = false, Error = "replayed" };
        Sync2Payload? payload;
        try { payload = JsonSerializer.Deserialize<Sync2Payload>(Encoding.UTF8.GetString(plain), V2Json.Options); }
        catch { return new SyncOperationResult { Ok = false, Error = "bad_payload" }; }
        if (payload is null || payload.Protocol != 2 || payload.Doc is null || payload.Doc.SenderDeviceId != parsed.From || !V2Crypto.IsLowerHex(payload.RequestId, 32))
            return new SyncOperationResult { Ok = false, Error = "bad_payload" };
        if (payload.Kind == "sync-offer")
        {
            MergeFeedback fb;
            try { fb = mergeOffer(device, payload.Doc); } catch { return new SyncOperationResult { Ok = false, Error = "merge_failed" }; }
            if (!fb.Ok || fb.AckDoc is null) return new SyncOperationResult { Ok = false, Error = fb.Error.Length > 0 ? fb.Error : "merge_failed" };
            var ackPayload = new Sync2Payload { Kind = "sync-ack", RequestId = payload.RequestId, Protocol = 2, Doc = fb.AckDoc };
            var ackEnv = SealFor(device, V2Crypto.PurposeSync, Encoding.UTF8.GetBytes(JsonSerializer.Serialize(ackPayload, V2Json.Options)));
            replyEnvelope = ackEnv.ToJson();
            return new SyncOperationResult { Ok = true, RequestId = payload.RequestId, Summary = fb.Summary, Conflicts = fb.Conflicts, NeedsAttention = fb.NeedsAttention };
        }
        if (payload.Kind == "sync-ack")
        {
            MergeFeedback fb;
            try { fb = mergeAck(device, payload.Doc); } catch { return new SyncOperationResult { Ok = false, Error = "merge_failed" }; }
            if (!fb.Ok) return new SyncOperationResult { Ok = false, Error = fb.Error.Length > 0 ? fb.Error : "merge_failed" };
            CompleteAck(payload.RequestId, fb);
            return new SyncOperationResult { Ok = true, RequestId = payload.RequestId, Summary = fb.Summary, Conflicts = fb.Conflicts, NeedsAttention = fb.NeedsAttention };
        }
        return new SyncOperationResult { Ok = false, Error = "bad_kind" };
    }

    internal Task<MergeFeedback> RegisterAckWaiter(string requestId)
    {
        var tcs = new TaskCompletionSource<MergeFeedback>(TaskCreationOptions.RunContinuationsAsynchronously);
        lock (ackLock) { pendingAcks[requestId] = tcs; }
        return tcs.Task;
    }
    internal void CancelAckWaiter(string requestId) { lock (ackLock) pendingAcks.Remove(requestId); }
    void CompleteAck(string requestId, MergeFeedback feedback)
    {
        TaskCompletionSource<MergeFeedback>? tcs;
        lock (ackLock) { pendingAcks.Remove(requestId, out tcs); }
        tcs?.TrySetResult(feedback);
    }
}

internal static class LanV2
{
    // Custom extension carrying the device's v2 signing public key (SPKI, base64 ASCII). Transport key is a persisted RSA TLS key;
    // message authenticity comes from E2EE envelope signatures / pairing signatures, this binding adds pinning for known peers.
    internal const string SignBindingOid = "1.3.6.1.4.1.55555.2.1";

    /// <summary>Loads or creates the persisted TLS certificate for the LAN listener. RSA keys are required by Schannel (ephemeral EC keys are rejected by Windows TLS).</summary>
    internal static X509Certificate2 LoadOrCreateCertificate(V2Identity identity, string stateDirectory)
    {
        string path = Path.Combine(stateDirectory, "sync", "tls-v2.pfx");
        const string pfxPassword = "fluxshell-transport";
        try
        {
            if (File.Exists(path))
            {
                var loaded = X509CertificateLoader.LoadPkcs12(File.ReadAllBytes(path), pfxPassword, X509KeyStorageFlags.Exportable | X509KeyStorageFlags.UserKeySet);
                if (DateTimeOffset.UtcNow < loaded.NotAfter && TryReadSignBinding(loaded) == identity.SignPublicSpki) return loaded;
                loaded.Dispose();
            }
        }
        catch { /* regenerate below */ }
        using var rsa = RSA.Create(2048);
        var req = new CertificateRequest("CN=fluxshell-v2", rsa, HashAlgorithmName.SHA256, RSASignaturePadding.Pkcs1);
        req.CertificateExtensions.Add(new X509BasicConstraintsExtension(false, false, 0, false));
        req.CertificateExtensions.Add(new X509KeyUsageExtension(X509KeyUsageFlags.DigitalSignature | X509KeyUsageFlags.KeyEncipherment, false));
        req.CertificateExtensions.Add(new X509EnhancedKeyUsageExtension(new OidCollection { new Oid("1.3.6.1.5.5.7.3.1") }, false));
        req.CertificateExtensions.Add(new X509Extension(SignBindingOid, Encoding.UTF8.GetBytes(identity.SignPublicSpki), false));
        var now = DateTimeOffset.UtcNow;
        using var created = req.CreateSelfSigned(now.AddDays(-1), now.AddYears(3));
        Directory.CreateDirectory(Path.GetDirectoryName(path)!);
        string temp = path + "." + Guid.NewGuid().ToString("N") + ".tmp";
        File.WriteAllBytes(temp, created.Export(X509ContentType.Pkcs12, pfxPassword));
        File.Move(temp, path, true);
        return X509CertificateLoader.LoadPkcs12(File.ReadAllBytes(path), pfxPassword, X509KeyStorageFlags.Exportable | X509KeyStorageFlags.UserKeySet);
    }

    internal static string? TryReadSignBinding(X509Certificate2 cert)
    {
        foreach (var ext in cert.Extensions)
        {
            if (ext.Oid?.Value != SignBindingOid) continue;
            byte[] raw = ext.RawData;
            try
            {
                // RawData may be the value itself or a DER OCTET STRING wrapping it.
                if (raw.Length >= 2 && raw[0] == 0x04)
                {
                    int len = raw[1], offset = 2;
                    if ((raw[1] & 0x80) != 0)
                    {
                        int count = raw[1] & 0x7f; offset = 2 + count; len = 0;
                        for (int i = 0; i < count && 2 + i < raw.Length; i++) len = (len << 8) | raw[2 + i];
                    }
                    if (offset + len == raw.Length) return Encoding.UTF8.GetString(raw, offset, len);
                }
                return Encoding.UTF8.GetString(raw);
            }
            catch { return null; }
        }
        return null;
    }

    internal static bool CertificateMatches(X509Certificate? cert, string expectedSignPubB64)
    {
        if (cert is null) return false;
        try
        {
            using var cert2 = new X509Certificate2(cert);
            string? bound = TryReadSignBinding(cert2);
            if (bound is not null) return string.Equals(bound, expectedSignPubB64, StringComparison.Ordinal);
            using var ecdsa = cert2.GetECDsaPublicKey();
            if (ecdsa is null) return false;
            string spki = Convert.ToBase64String(ecdsa.ExportSubjectPublicKeyInfo());
            return string.Equals(spki, expectedSignPubB64, StringComparison.Ordinal);
        }
        catch { return false; }
    }

    internal static async Task<string?> ReadLineAsync(Stream stream, int maxBytes, CancellationToken ct)
    {
        var buffer = new byte[4096];
        using var ms = new MemoryStream();
        while (true)
        {
            int n = await stream.ReadAsync(buffer, ct);
            if (n == 0) break;
            for (int i = 0; i < n; i++)
            {
                byte b = buffer[i];
                if (b == (byte)'\n') return Encoding.UTF8.GetString(ms.ToArray()).TrimEnd('\r');
                if (ms.Length >= maxBytes) throw new IOException("line too long");
                ms.WriteByte(b);
            }
        }
        return ms.Length > 0 ? Encoding.UTF8.GetString(ms.ToArray()) : null;
    }

    internal static async Task WriteLineAsync(Stream stream, string line, CancellationToken ct)
    {
        byte[] bytes = Encoding.UTF8.GetBytes(line + "\n");
        await stream.WriteAsync(bytes, ct);
        await stream.FlushAsync(ct);
    }

    /// <summary>Sends one JSON request over pinned TLS to a LAN v2 endpoint. expectedSignPubB64 may be null only for the initial pairing hello (SAS authenticates).</summary>
    internal static async Task<string> SendAsync(string host, int port, string? expectedSignPubB64, string requestJson, TimeSpan timeout, CancellationToken ct)
    {
        using var cts = CancellationTokenSource.CreateLinkedTokenSource(ct); cts.CancelAfter(timeout);
        using var tcp = new TcpClient { NoDelay = true };
        try
        {
            await tcp.ConnectAsync(host, port, cts.Token);
            using var ssl = new SslStream(tcp.GetStream(), false, static (_, _, _, _) => true);
            await ssl.AuthenticateAsClientAsync(new SslClientAuthenticationOptions
            {
                TargetHost = "fluxshell-v2",
                EnabledSslProtocols = SslProtocols.Tls12 | SslProtocols.Tls13,
                CertificateRevocationCheckMode = X509RevocationMode.NoCheck
            }, cts.Token);
            if (expectedSignPubB64 is not null && !CertificateMatches(ssl.RemoteCertificate, expectedSignPubB64)) throw new V2Exception("pin_mismatch");
            await WriteLineAsync(ssl, requestJson, cts.Token);
            return await ReadLineAsync(ssl, 4 * 1024 * 1024, cts.Token) ?? throw new V2Exception("empty_response");
        }
        catch (OperationCanceledException) when (!ct.IsCancellationRequested) { throw new V2Exception("timeout"); }
        catch (SocketException) { throw new V2Exception("lan_unreachable"); }
        catch (AuthenticationException) { throw new V2Exception("tls_failed"); }
        catch (IOException e) when (e.Message == "line too long") { throw new V2Exception("response_too_large"); }
    }
}

/// <summary>TLS 1.2/1.3 listener for v2 LAN requests (sync + pairing).</summary>
internal sealed class LanV2Listener : IDisposable
{
    readonly TcpListener listener;
    readonly CancellationTokenSource lifetime = new();
    readonly X509Certificate2 certificate;
    readonly Func<string, string, string> handler;
    readonly Task loop;
    internal int Port { get; }

    internal LanV2Listener(X509Certificate2 certificate, int port, Func<string, string, string> handler)
    {
        this.handler = handler;
        this.certificate = certificate;
        listener = new TcpListener(IPAddress.Any, port);
        listener.Start();
        Port = ((IPEndPoint)listener.LocalEndpoint).Port;
        loop = Task.Run(AcceptLoopAsync);
    }

    async Task AcceptLoopAsync()
    {
        while (!lifetime.IsCancellationRequested)
        {
            TcpClient client;
            try { client = await listener.AcceptTcpClientAsync(lifetime.Token); }
            catch { break; }
            _ = Task.Run(() => HandleClientAsync(client));
        }
    }

    async Task HandleClientAsync(TcpClient client)
    {
        using (client)
        {
            try
            {
                client.NoDelay = true;
                string remote = (client.Client.RemoteEndPoint as IPEndPoint)?.Address.MapToIPv4().ToString() ?? "";
                using var ssl = new SslStream(client.GetStream(), false);
                using var timeout = CancellationTokenSource.CreateLinkedTokenSource(lifetime.Token); timeout.CancelAfter(TimeSpan.FromSeconds(20));
                await ssl.AuthenticateAsServerAsync(new SslServerAuthenticationOptions
                {
                    ServerCertificate = certificate,
                    ClientCertificateRequired = false,
                    EnabledSslProtocols = SslProtocols.Tls12 | SslProtocols.Tls13,
                    CertificateRevocationCheckMode = X509RevocationMode.NoCheck
                }, timeout.Token);
                string? line = await LanV2.ReadLineAsync(ssl, 4 * 1024 * 1024, timeout.Token);
                if (line is null) return;
                string response = handler(line, remote);
                await LanV2.WriteLineAsync(ssl, response, timeout.Token);
                try { ssl.ShutdownAsync().Wait(500); } catch { }
            }
            catch { /* malformed, unauthorised or disconnected LAN clients are dropped silently */ }
        }
    }

    public void Dispose()
    {
        lifetime.Cancel();
        try { listener.Stop(); } catch { }
        try { loop.Wait(500); } catch { }
        lifetime.Dispose();
    }
}
