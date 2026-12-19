using System.IO;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.Json.Serialization;

namespace FluxShell.Desktop.Services;

/// <summary>Protocol v2 error with a non-secret machine-readable code.</summary>
internal sealed class V2Exception : Exception
{
    internal string Code { get; }
    internal V2Exception(string code) : base(code) => Code = code;
}

internal static class V2Json
{
    internal static readonly JsonSerializerOptions Options = new()
    {
        PropertyNamingPolicy = JsonNamingPolicy.CamelCase,
        PropertyNameCaseInsensitive = true,
        DefaultIgnoreCondition = JsonIgnoreCondition.WhenWritingNull
    };
}

/// <summary>E2EE envelope v2. Field names are part of the wire protocol (docs/SYNC-PROTOCOL-V2.md).</summary>
internal sealed class V2Envelope
{
    [JsonPropertyName("v")] public int V { get; set; } = 2;
    [JsonPropertyName("purpose")] public string Purpose { get; set; } = "";
    [JsonPropertyName("id")] public string Id { get; set; } = "";
    [JsonPropertyName("from")] public string From { get; set; } = "";
    [JsonPropertyName("to")] public string To { get; set; } = "";
    [JsonPropertyName("ts")] public long Ts { get; set; }
    [JsonPropertyName("seq")] public ulong Seq { get; set; }
    [JsonPropertyName("eph")] public string Eph { get; set; } = "";
    [JsonPropertyName("n")] public string N { get; set; } = "";
    [JsonPropertyName("ct")] public string Ct { get; set; } = "";
    [JsonPropertyName("sig")] public string Sig { get; set; } = "";

    internal string ToJson() => JsonSerializer.Serialize(this, V2Json.Options);
    internal byte[] ToJsonBytes() => Encoding.UTF8.GetBytes(ToJson());
    internal static V2Envelope? TryParse(string json)
    {
        try { return JsonSerializer.Deserialize<V2Envelope>(json, V2Json.Options); }
        catch { return null; }
    }
}

/// <summary>
/// Per-installation v2 identity: ECDSA P-256 signing key + ECDH P-256 key-agreement key.
/// Private keys are protected with Windows DPAPI (CurrentUser) and never leave this machine.
/// </summary>
internal sealed class V2Identity : IDisposable
{
    internal string DeviceId { get; }
    internal ECDsa SignKey { get; }
    internal ECDiffieHellman KexKey { get; }
    internal string SignPublicSpki { get; }
    internal string KexPublicSpki { get; }
    internal string Fingerprint { get; }
    internal long CreatedAt { get; private set; }

    sealed class Stored
    {
        public string DeviceId { get; set; } = "";
        public string SignProtected { get; set; } = "";
        public string KexProtected { get; set; } = "";
        public long CreatedAt { get; set; }
    }

    V2Identity(string deviceId, ECDsa sign, ECDiffieHellman kex, long createdAt)
    {
        DeviceId = deviceId; SignKey = sign; KexKey = kex; CreatedAt = createdAt;
        SignPublicSpki = Convert.ToBase64String(sign.ExportSubjectPublicKeyInfo());
        KexPublicSpki = Convert.ToBase64String(kex.PublicKey.ExportSubjectPublicKeyInfo());
        Fingerprint = V2Crypto.Fingerprint(deviceId, SignPublicSpki, KexPublicSpki);
    }

    internal static string IdentityPath(string stateDirectory) => Path.Combine(stateDirectory, "sync", "identity-v2.dat");

    /// <summary>Creates an in-memory identity from PKCS#8 keys (used by isolated integration tests; never persisted here).</summary>
    internal static V2Identity FromPrivateKeys(string deviceId, byte[] signPkcs8, byte[] kexPkcs8)
    {
        var sign = ECDsa.Create(); sign.ImportPkcs8PrivateKey(signPkcs8, out _);
        var kex = ECDiffieHellman.Create(); kex.ImportPkcs8PrivateKey(kexPkcs8, out _);
        return new V2Identity(deviceId, sign, kex, DateTimeOffset.UtcNow.ToUnixTimeMilliseconds());
    }

    internal static V2Identity LoadOrCreate(string stateDirectory, string deviceId)
    {
        string path = IdentityPath(stateDirectory);
        if (File.Exists(path))
        {
            try
            {
                var stored = JsonSerializer.Deserialize<Stored>(File.ReadAllText(path), V2Json.Options) ?? throw new InvalidDataException();
                if (!string.Equals(stored.DeviceId, deviceId, StringComparison.Ordinal)) throw new InvalidDataException();
                byte[] signPkcs8 = SecretProtector.UnprotectBytes(stored.SignProtected);
                byte[] kexPkcs8 = SecretProtector.UnprotectBytes(stored.KexProtected);
                var sign = ECDsa.Create(); sign.ImportPkcs8PrivateKey(signPkcs8, out _);
                var kex = ECDiffieHellman.Create(); kex.ImportPkcs8PrivateKey(kexPkcs8, out _);
                CryptographicOperations.ZeroMemory(signPkcs8); CryptographicOperations.ZeroMemory(kexPkcs8);
                return new V2Identity(deviceId, sign, kex, stored.CreatedAt);
            }
            catch
            {
                // Unreadable or corrupt identity must not be silently replaced without keeping a backup.
                try { File.Copy(path, path + ".corrupt-" + DateTimeOffset.UtcNow.ToUnixTimeSeconds(), true); } catch { }
            }
        }
        return Create(stateDirectory, deviceId);
    }

    internal static V2Identity Create(string stateDirectory, string deviceId)
    {
        var sign = ECDsa.Create(ECCurve.NamedCurves.nistP256);
        var kex = ECDiffieHellman.Create(ECCurve.NamedCurves.nistP256);
        long now = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        Save(stateDirectory, new Stored
        {
            DeviceId = deviceId,
            SignProtected = SecretProtector.ProtectBytes(sign.ExportPkcs8PrivateKey()),
            KexProtected = SecretProtector.ProtectBytes(kex.ExportPkcs8PrivateKey()),
            CreatedAt = now
        });
        return new V2Identity(deviceId, sign, kex, now);
    }

    /// <summary>Key rotation: archive old identity and generate new keys. Trusted peers must re-confirm (fingerprint changes).</summary>
    internal static V2Identity Rotate(string stateDirectory, string deviceId)
    {
        string path = IdentityPath(stateDirectory);
        if (File.Exists(path)) File.Copy(path, path + ".rotated-" + DateTimeOffset.UtcNow.ToUnixTimeSeconds() + ".bak", true);
        return Create(stateDirectory, deviceId);
    }

    static void Save(string stateDirectory, Stored stored)
    {
        string path = IdentityPath(stateDirectory);
        Directory.CreateDirectory(Path.GetDirectoryName(path)!);
        string temp = path + "." + Guid.NewGuid().ToString("N") + ".tmp";
        File.WriteAllText(temp, JsonSerializer.Serialize(stored, V2Json.Options));
        File.Move(temp, path, true);
    }

    public void Dispose() { SignKey.Dispose(); KexKey.Dispose(); }
}

internal static class V2Crypto
{
    internal const int Version = 2;
    internal const string PurposeSync = "sync";
    internal const string PurposeRemote = "remote";
    internal const string PurposeControl = "control";
    internal const string PurposePair = "pair";
    internal static readonly TimeSpan SyncMaxAge = TimeSpan.FromDays(7);
    internal static readonly TimeSpan InteractiveMaxAge = TimeSpan.FromMinutes(5);
    internal static readonly TimeSpan FutureSkew = TimeSpan.FromMinutes(5);
    internal const int ReplayWindow = 128;

    internal static string Fingerprint(string deviceId, string signPubB64, string kexPubB64)
    {
        byte[] digest = SHA256.HashData(Encoding.UTF8.GetBytes($"fluxshell-device-v2\n{deviceId}\n{signPubB64}\n{kexPubB64}"));
        return Convert.ToHexString(digest, 0, 16).ToLowerInvariant();
    }

    internal static string DisplayFingerprint(string fingerprint)
    {
        var sb = new StringBuilder(fingerprint.Length + fingerprint.Length / 4);
        for (int i = 0; i < fingerprint.Length; i++)
        {
            if (i > 0 && i % 4 == 0) sb.Append(' ');
            sb.Append(fingerprint[i]);
        }
        return sb.ToString().ToUpperInvariant();
    }

    internal static string NewId() => Convert.ToHexString(RandomNumberGenerator.GetBytes(16)).ToLowerInvariant();
    internal static string NewDeviceId() => Convert.ToHexString(RandomNumberGenerator.GetBytes(16)).ToLowerInvariant();

    internal static byte[] Sign(V2Identity identity, string canonical) =>
        identity.SignKey.SignData(Encoding.UTF8.GetBytes(canonical), HashAlgorithmName.SHA256, DSASignatureFormat.IeeeP1363FixedFieldConcatenation);

    internal static bool Verify(string publicKeySpkiB64, string canonical, string signatureB64)
    {
        try
        {
            byte[] spki = Convert.FromBase64String(publicKeySpkiB64);
            byte[] sig = Convert.FromBase64String(signatureB64);
            if (sig.Length != 64) return false;
            using var key = ECDsa.Create();
            key.ImportSubjectPublicKeyInfo(spki, out _);
            return key.VerifyData(Encoding.UTF8.GetBytes(canonical), sig, HashAlgorithmName.SHA256, DSASignatureFormat.IeeeP1363FixedFieldConcatenation);
        }
        catch { return false; }
    }

    internal static string EnvelopeSignInput(string purpose, string id, string from, string to, long ts, ulong seq, string eph, string n, string ct) =>
        $"fluxshell-envelope-v2\n{purpose}\n{id}\n{from}\n{to}\n{ts}\n{seq}\n{eph}\n{n}\n{ct}";

    internal static string EnvelopeAad(string purpose, string id, string from, string to, long ts, ulong seq, string eph) =>
        $"fluxshell-envelope-v2|{purpose}|{id}|{from}|{to}|{ts}|{seq}|{eph}";

    internal static byte[] DeriveKey(byte[] shared, string from, string to, string ephB64, string purpose)
    {
        byte[] salt = SHA256.HashData(Encoding.UTF8.GetBytes($"{from}|{to}|{ephB64}"));
        byte[] info = Encoding.UTF8.GetBytes($"fluxshell/v2/{purpose}/aes-256-gcm");
        return HKDF.DeriveKey(HashAlgorithmName.SHA256, shared, 32, salt, info);
    }

    static byte[] DeriveRawShared(ECDiffieHellman own, ECDiffieHellmanPublicKey peer)
    {
        try { return own.DeriveRawSecretAgreement(peer); }
        catch (PlatformNotSupportedException) { return own.DeriveKeyMaterial(peer); }
    }

    /// <summary>Seal plaintext into an envelope for a trusted recipient. Uses a fresh ephemeral ECDH key unless supplied for test vectors.</summary>
    internal static V2Envelope SealRaw(ECDsa signKey, string from, string to, string recipientKexPubSpkiB64, string purpose, byte[] plaintext,
        ulong seq, long ts, byte[]? nonceOverride = null, ECDiffieHellman? ephemeralOverride = null, string? idOverride = null)
    {
        if (purpose is not (PurposeSync or PurposeRemote or PurposeControl or PurposePair)) throw new V2Exception("bad_purpose");
        using var ephemeral = ephemeralOverride ?? ECDiffieHellman.Create(ECCurve.NamedCurves.nistP256);
        byte[] recipientSpki = Convert.FromBase64String(recipientKexPubSpkiB64);
        using var recipientPublic = ECDiffieHellman.Create();
        recipientPublic.ImportSubjectPublicKeyInfo(recipientSpki, out _);
        string ephB64 = Convert.ToBase64String(ephemeral.PublicKey.ExportSubjectPublicKeyInfo());
        string id = idOverride ?? NewId();
        byte[] nonce = nonceOverride ?? RandomNumberGenerator.GetBytes(12);
        if (nonce.Length != 12) throw new V2Exception("bad_nonce");
        byte[] shared = DeriveRawShared(ephemeral, recipientPublic.PublicKey);
        byte[] key = DeriveKey(shared, from, to, ephB64, purpose);
        string nB64 = Convert.ToBase64String(nonce);
        byte[] aad = Encoding.UTF8.GetBytes(EnvelopeAad(purpose, id, from, to, ts, seq, ephB64));
        byte[] ciphertext = new byte[plaintext.Length];
        byte[] tag = new byte[16];
        using (var aes = new AesGcm(key, 16)) aes.Encrypt(nonce, plaintext, ciphertext, tag, aad);
        byte[] ct = new byte[ciphertext.Length + tag.Length];
        Buffer.BlockCopy(ciphertext, 0, ct, 0, ciphertext.Length);
        Buffer.BlockCopy(tag, 0, ct, ciphertext.Length, tag.Length);
        string ctB64 = Convert.ToBase64String(ct);
        byte[] signature = signKey.SignData(Encoding.UTF8.GetBytes(EnvelopeSignInput(purpose, id, from, to, ts, seq, ephB64, nB64, ctB64)),
            HashAlgorithmName.SHA256, DSASignatureFormat.IeeeP1363FixedFieldConcatenation);
        CryptographicOperations.ZeroMemory(shared); CryptographicOperations.ZeroMemory(key);
        return new V2Envelope { V = 2, Purpose = purpose, Id = id, From = from, To = to, Ts = ts, Seq = seq, Eph = ephB64, N = nB64, Ct = ctB64, Sig = Convert.ToBase64String(signature) };
    }

    internal static V2Envelope Seal(V2Identity sender, string toDeviceId, string recipientKexPubSpkiB64, string purpose, byte[] plaintext, ulong seq) =>
        SealRaw(sender.SignKey, sender.DeviceId, toDeviceId, recipientKexPubSpkiB64, purpose, plaintext, seq,
            DateTimeOffset.UtcNow.ToUnixTimeMilliseconds());

    /// <summary>Verify and open an envelope. Throws V2Exception(code) on any failure; never returns partial plaintext.</summary>
    internal static byte[] OpenRaw(ECDiffieHellman ownKex, string ownDeviceId, V2Envelope env, string senderSignPubB64, string? senderKexPubB64,
        string expectedPurpose, long nowMs, TimeSpan maxAge)
    {
        _ = senderKexPubB64; // sender is authenticated by the pinned signing key; ECDH uses the ephemeral key in the envelope
        if (env.V != 2) throw new V2Exception("bad_version");
        if (!string.Equals(env.Purpose, expectedPurpose, StringComparison.Ordinal)) throw new V2Exception("bad_purpose");
        if (!string.Equals(env.To, ownDeviceId, StringComparison.Ordinal)) throw new V2Exception("wrong_recipient");
        if (!IsLowerHex(env.Id, 32) || !string.Equals(env.From, env.From.ToLowerInvariant(), StringComparison.Ordinal) || env.From.Length != 32 || !IsLowerHex(env.From, 32))
            throw new V2Exception("bad_ids");
        long future = nowMs + (long)FutureSkew.TotalMilliseconds;
        if (env.Ts > future) throw new V2Exception("stale_timestamp");
        if (maxAge > TimeSpan.Zero && env.Ts < nowMs - (long)maxAge.TotalMilliseconds) throw new V2Exception("stale_timestamp");
        string canonical = EnvelopeSignInput(env.Purpose, env.Id, env.From, env.To, env.Ts, env.Seq, env.Eph, env.N, env.Ct);
        if (!Verify(senderSignPubB64, canonical, env.Sig)) throw new V2Exception("bad_signature");
        byte[] ephSpki, nonce, ct;
        try { ephSpki = Convert.FromBase64String(env.Eph); nonce = Convert.FromBase64String(env.N); ct = Convert.FromBase64String(env.Ct); }
        catch { throw new V2Exception("bad_encoding"); }
        if (nonce.Length != 12 || ct.Length < 17 || ct.Length > 1_500_000 || ephSpki.Length is < 80 or > 200) throw new V2Exception("bad_encoding");
        using var eph = ECDiffieHellman.Create();
        try { eph.ImportSubjectPublicKeyInfo(ephSpki, out _); } catch { throw new V2Exception("bad_ephemeral_key"); }
        byte[] shared = DeriveRawShared(ownKex, eph.PublicKey);
        byte[] key = DeriveKey(shared, env.From, env.To, env.Eph, env.Purpose);
        byte[] aad = Encoding.UTF8.GetBytes(EnvelopeAad(env.Purpose, env.Id, env.From, env.To, env.Ts, env.Seq, env.Eph));
        byte[] plaintext = new byte[ct.Length - 16];
        try
        {
            using var aes = new AesGcm(key, 16);
            aes.Decrypt(nonce, ct.AsSpan(0, ct.Length - 16), ct.AsSpan(ct.Length - 16, 16), plaintext, aad);
        }
        catch (CryptographicException) { throw new V2Exception("decrypt_failed"); }
        finally { CryptographicOperations.ZeroMemory(shared); CryptographicOperations.ZeroMemory(key); }
        return plaintext;
    }

    internal static byte[] Open(V2Identity recipient, V2Envelope env, string senderSignPubB64, string? senderKexPubB64 = null, long? nowMs = null)
    {
        TimeSpan maxAge = env.Purpose == PurposeSync ? SyncMaxAge : InteractiveMaxAge;
        return OpenRaw(recipient.KexKey, recipient.DeviceId, env, senderSignPubB64, senderKexPubB64, env.Purpose, nowMs ?? DateTimeOffset.UtcNow.ToUnixTimeMilliseconds(), maxAge);
    }

    internal static bool IsLowerHex(string value, int length)
    {
        if (value.Length != length) return false;
        foreach (char c in value) if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f'))) return false;
        return true;
    }

    // ----- Pairing v2 signatures & SAS -----
    internal static string PairHelloCanonical(string code, string deviceId, string signPub, string kexPub, string nonce) =>
        $"fluxshell-pair-v2-hello\n{code}\n{deviceId}\n{signPub}\n{kexPub}\n{nonce}";
    internal static string PairAckCanonical(string code, string initiatorId, string responderId, string responderSignPub, string responderKexPub, string nonce) =>
        $"fluxshell-pair-v2-ack\n{code}\n{initiatorId}\n{responderId}\n{responderSignPub}\n{responderKexPub}\n{nonce}";
    internal static string PairConfirmCanonical(string code, string initiatorId, string responderId, string sas, string nonce) =>
        $"fluxshell-pair-v2-confirm\n{code}\n{initiatorId}\n{responderId}\n{sas}\n{nonce}";
    /// <summary>v2.1 confirm canonical: additionally binds the pairing request id (pid) generated by the responder in pair-v2-ack.</summary>
    internal static string PairConfirmCanonicalV2(string code, string initiatorId, string responderId, string sas, string pairId, string nonce) =>
        $"fluxshell-pair-v2-confirm\n{code}\n{initiatorId}\n{responderId}\n{sas}\n{pairId}\n{nonce}";
    internal static string CanonicalSpkiB64(string spkiB64) => Convert.ToBase64String(Convert.FromBase64String(spkiB64));

    internal static string ComputeSas(string code, params (string DeviceId, string SignPub, string KexPub)[] devices)
    {
        var bundles = devices.Select(d => $"{d.DeviceId}|{d.SignPub}|{d.KexPub}").OrderBy(s => s, StringComparer.Ordinal).ToArray();
        byte[] digest = SHA256.HashData(Encoding.UTF8.GetBytes($"fluxshell-sas-v2\n{code}\n{string.Join("\n", bundles)}"));
        uint value = ((uint)digest[0] << 24) | ((uint)digest[1] << 16) | ((uint)digest[2] << 8) | digest[3];
        return (value % 1_000_000).ToString("D6");
    }

    internal static string FormatSas(string sas) => sas.Length == 6 ? sas[..3] + " " + sas[3..] : sas;
}

/// <summary>Persistent replay protection: per (sender, purpose) highest sequence + 128-wide sliding window + seen ids.</summary>
internal sealed class V2ReplayGuard
{
    sealed class Entry { public ulong High { get; set; } public List<ulong> Seen { get; set; } = []; public List<string> Ids { get; set; } = []; }
    readonly string path;
    readonly object gate = new();
    Dictionary<string, Entry> entries;
    long lastSave;
    bool dirty;

    V2ReplayGuard(string path, Dictionary<string, Entry> entries) { this.path = path; this.entries = entries; }

    internal static V2ReplayGuard Load(string stateDirectory)
    {
        string file = Path.Combine(stateDirectory, "sync", "v2-replay.json");
        try
        {
            var data = File.Exists(file) ? JsonSerializer.Deserialize<Dictionary<string, Entry>>(File.ReadAllText(file), V2Json.Options) : null;
            return new V2ReplayGuard(file, data ?? new Dictionary<string, Entry>(StringComparer.Ordinal));
        }
        catch { return new V2ReplayGuard(file, new Dictionary<string, Entry>(StringComparer.Ordinal)); }
    }

    /// <summary>Returns true and records the envelope when it is fresh; false for duplicates or too-old sequence numbers.</summary>
    internal bool TryAccept(string from, string purpose, ulong seq, string id)
    {
        if (seq == 0) return false;
        lock (gate)
        {
            string key = from + "|" + purpose;
            if (!entries.TryGetValue(key, out var e)) { e = new Entry(); entries[key] = e; }
            if (e.Ids.Contains(id)) return false;
            if (seq <= e.High && (e.High - seq >= V2Crypto.ReplayWindow || e.Seen.Contains(seq))) return false;
            e.Seen.Add(seq);
            if (seq > e.High) e.High = seq;
            e.Seen.RemoveAll(s => s + V2Crypto.ReplayWindow <= e.High);
            e.Ids.Add(id);
            if (e.Ids.Count > 512) e.Ids.RemoveRange(0, e.Ids.Count - 512);
            dirty = true;
            long now = Environment.TickCount64;
            // Real-time remote streaming produces many envelopes per second: persist the replay window at most once per second.
            if (purpose != V2Crypto.PurposeRemote || now - lastSave >= 1000) { lastSave = now; Save(); }
            return true;
        }
    }

    internal void Flush() { lock (gate) { if (dirty) Save(); } }

    void Save()
    {
        dirty = false;
        try
        {
            Directory.CreateDirectory(Path.GetDirectoryName(path)!);
            string temp = path + "." + Guid.NewGuid().ToString("N") + ".tmp";
            File.WriteAllText(temp, JsonSerializer.Serialize(entries, V2Json.Options));
            File.Move(temp, path, true);
        }
        catch { /* replay cache persistence failure must not crash the app; in-memory guard still protects this session */ }
    }
}

/// <summary>Local monotonic sequence counter per purpose for outgoing envelopes, persisted in state directory.</summary>
internal sealed class V2SequenceStore
{
    readonly string path;
    readonly object gate = new();
    Dictionary<string, ulong> values;

    V2SequenceStore(string path, Dictionary<string, ulong> values) { this.path = path; this.values = values; }

    internal static V2SequenceStore Load(string stateDirectory)
    {
        string file = Path.Combine(stateDirectory, "sync", "v2-seq.json");
        try
        {
            var data = File.Exists(file) ? JsonSerializer.Deserialize<Dictionary<string, ulong>>(File.ReadAllText(file)) : null;
            return new V2SequenceStore(file, data ?? new Dictionary<string, ulong>(StringComparer.Ordinal));
        }
        catch { return new V2SequenceStore(file, new Dictionary<string, ulong>(StringComparer.Ordinal)); }
    }

    internal ulong Next(string purpose)
    {
        lock (gate)
        {
            ulong next = values.TryGetValue(purpose, out ulong current) ? current + 1 : 1;
            values[purpose] = next;
            try
            {
                Directory.CreateDirectory(Path.GetDirectoryName(path)!);
                string temp = path + "." + Guid.NewGuid().ToString("N") + ".tmp";
                File.WriteAllText(temp, JsonSerializer.Serialize(values));
                File.Move(temp, path, true);
            }
            catch { /* best effort */ }
            return next;
        }
    }

    internal ulong Peek(string purpose) { lock (gate) return values.TryGetValue(purpose, out ulong current) ? current : 0; }
}
