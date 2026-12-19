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

internal sealed class DeviceIdentity : IDisposable
{
    internal ECDsa Key { get; }
    internal string PublicKeySpki { get; }
    internal string ShortFingerprint { get; }

    DeviceIdentity(ECDsa key)
    {
        Key = key;
        PublicKeySpki = Convert.ToBase64String(key.ExportSubjectPublicKeyInfo());
        ShortFingerprint = SyncCrypto.ShortFingerprint(PublicKeySpki);
    }

    internal static string IdentityPath(string stateDirectory) => Path.Combine(stateDirectory, "sync", "identity.dat");

    internal static DeviceIdentity LoadOrCreate(string stateDirectory)
    {
        string path = IdentityPath(stateDirectory);
        if (File.Exists(path))
        {
            try
            {
                string data = File.ReadAllText(path).Trim();
                byte[] pkcs8 = SecretProtector.UnprotectBytes(data);
                var key = ECDsa.Create();
                key.ImportPkcs8PrivateKey(pkcs8, out _);
                CryptographicOperations.ZeroMemory(pkcs8);
                return new DeviceIdentity(key);
            }
            catch
            {
                // Corrupt identity is replaced only if the file cannot be decoded; a new identity will need re-pairing.
            }
        }
        var created = ECDsa.Create(ECCurve.NamedCurves.nistP256);
        string protectedKey = SecretProtector.ProtectBytes(created.ExportPkcs8PrivateKey());
        Directory.CreateDirectory(Path.GetDirectoryName(path)!);
        string temp = path + "." + Guid.NewGuid().ToString("N") + ".tmp";
        File.WriteAllText(temp, protectedKey);
        File.Move(temp, path, true);
        return new DeviceIdentity(created);
    }

    public void Dispose() => Key.Dispose();
}

internal static class SyncCrypto
{
    internal static string ShortFingerprint(string publicKeyBase64)
    {
        byte[] spki = Convert.FromBase64String(publicKeyBase64);
        byte[] hash = SHA256.HashData(spki);
        return Convert.ToHexString(hash, 0, 8);
    }

    internal static string Sign(DeviceIdentity identity, string canonical)
    {
        byte[] data = Encoding.UTF8.GetBytes(canonical);
        return Convert.ToBase64String(identity.Key.SignData(data, HashAlgorithmName.SHA256));
    }

    internal static bool Verify(string publicKeyBase64, string canonical, string signatureBase64)
    {
        try
        {
            byte[] spki = Convert.FromBase64String(publicKeyBase64);
            byte[] sig = Convert.FromBase64String(signatureBase64);
            using var key = ECDsa.Create();
            key.ImportSubjectPublicKeyInfo(spki, out _);
            return key.VerifyData(Encoding.UTF8.GetBytes(canonical), sig, HashAlgorithmName.SHA256);
        }
        catch { return false; }
    }

    internal static string PayloadHash(SyncPayload payload)
    {
        string json = JsonSerializer.Serialize(payload);
        return Convert.ToHexString(SHA256.HashData(Encoding.UTF8.GetBytes(json)));
    }

    internal static string PairCanonical(string code, string deviceId, string publicKey, string nonce) =>
        "fluxshell-pair-v1\n" + code + "\n" + deviceId + "\n" + publicKey + "\n" + nonce;

    internal static string PairAckCanonical(string code, string clientDeviceId, string serverDeviceId, string serverPublicKey, string nonce) =>
        "fluxshell-pair-ack-v1\n" + code + "\n" + clientDeviceId + "\n" + serverDeviceId + "\n" + serverPublicKey + "\n" + nonce;

    internal static string SyncCanonical(string deviceId, string nonce, long timestamp, string payloadHash) =>
        "fluxshell-sync-v1\n" + deviceId + "\n" + nonce + "\n" + timestamp + "\n" + payloadHash;

    internal static string SyncResponseCanonical(string serverDeviceId, string clientDeviceId, string nonce, long timestamp, string payloadHash) =>
        "fluxshell-sync-response-v1\n" + serverDeviceId + "\n" + clientDeviceId + "\n" + nonce + "\n" + timestamp + "\n" + payloadHash;

    internal static string RandomNonce() => Convert.ToHexString(RandomNumberGenerator.GetBytes(16));

    internal static string PublicKeyFromCertificate(X509Certificate2 cert)
    {
        byte[] spki = cert.GetECDsaPublicKey()?.ExportSubjectPublicKeyInfo()
            ?? cert.GetRSAPublicKey()?.ExportSubjectPublicKeyInfo()
            ?? throw new CryptographicException("Unsupported certificate key");
        return Convert.ToBase64String(spki);
    }
}

internal static class PairingQr
{
    internal static string Build(string host, int port, string code, string fingerprint) =>
        "fluxshell://pair?h=" + Uri.EscapeDataString(host) + "&p=" + port + "&c=" + Uri.EscapeDataString(code) + "&f=" + Uri.EscapeDataString(fingerprint);

    internal static bool TryParse(string text, out string host, out int port, out string code, out string fingerprint)
    {
        host = ""; port = 0; code = ""; fingerprint = "";
        if (!Uri.TryCreate(text.Trim(), UriKind.Absolute, out var uri) || uri.Scheme != "fluxshell" || uri.Host != "pair") return false;
        var query = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
        foreach (string pair in uri.Query.TrimStart('?').Split('&', StringSplitOptions.RemoveEmptyEntries))
        {
            int eq = pair.IndexOf('=');
            if (eq <= 0) continue;
            query[Uri.UnescapeDataString(pair[..eq])] = Uri.UnescapeDataString(pair[(eq + 1)..]);
        }
        host = query.GetValueOrDefault("h", "");
        code = query.GetValueOrDefault("c", "");
        fingerprint = query.GetValueOrDefault("f", "").ToUpperInvariant();
        return host.Length > 0 && int.TryParse(query.GetValueOrDefault("p", ""), out port) && port is > 0 and <= 65535 && code.Length > 0;
    }
}

internal sealed record DiscoveredDevice(string DeviceId, string Name, string Host, int SyncPort);

internal sealed class SyncServer : IAsyncDisposable
{
    readonly DeviceIdentity identity;
    readonly string deviceId;
    readonly string deviceName;
    readonly int requestedPort;
    readonly Func<SyncPayload, (SyncPayload Payload, int Conflicts, int Added, int Updated, int Removed)> mergeLocal;
    readonly Func<string, SyncDevice?> lookupTrusted;
    readonly Action<SyncDevice> trustDevice;
    readonly object pairLock = new();
    readonly TcpListener listener;
    readonly CancellationTokenSource lifetime = new();
    readonly Task acceptTask;
    readonly List<string> usedNonces = [];
    readonly X509Certificate2 serverCertificate;
    string pairingCode = "";
    long pairingExpires;
    internal int Port { get; private set; }
    internal int DiscoveryPort { get; }
    internal DiscoveryResponder? Discovery { get; private set; }
    internal event Action<SyncDevice>? Paired;
    internal event Action<string>? Error;
    /// <summary>v1 (no secret E2EE) is rejected unless the user explicitly enabled legacy mode after the downgrade warning.</summary>
    internal Func<bool>? LegacyAllowed { get; set; }

    internal SyncServer(DeviceIdentity identity, string deviceId, string deviceName, int port,
        Func<SyncPayload, (SyncPayload Payload, int Conflicts, int Added, int Updated, int Removed)> mergeLocal,
        Func<string, SyncDevice?> lookupTrusted,
        Action<SyncDevice> trustDevice,
        int discoveryPort = SyncDiscovery.DefaultPort)
    {
        this.identity = identity;
        this.deviceId = deviceId;
        this.deviceName = deviceName;
        requestedPort = port;
        this.mergeLocal = mergeLocal;
        this.lookupTrusted = lookupTrusted;
        this.trustDevice = trustDevice;
        DiscoveryPort = discoveryPort;
        serverCertificate = BuildCertificate(identity);
        listener = new TcpListener(IPAddress.Any, port);
        listener.Start();
        Port = ((IPEndPoint)listener.LocalEndpoint).Port;
        acceptTask = Task.Run(AcceptLoopAsync);
        RotatePairingCode();
        try
        {
            Discovery = new DiscoveryResponder(deviceId, deviceName, Port, discoveryPort, lifetime.Token);
        }
        catch { Discovery = null; }
    }

    internal string PairingCode
    {
        get
        {
            lock (pairLock)
            {
                if (pairingCode.Length == 0 || DateTimeOffset.UtcNow.ToUnixTimeMilliseconds() > pairingExpires) RotatePairingCode();
                return pairingCode;
            }
        }
    }

    internal long PairingExpires => pairingExpires;

    internal string RotatePairingCode()
    {
        lock (pairLock)
        {
            pairingCode = RandomNumberGenerator.GetInt32(0, 1_000_000).ToString("D6");
            pairingExpires = DateTimeOffset.UtcNow.AddMinutes(5).ToUnixTimeMilliseconds();
            return pairingCode;
        }
    }

    internal string QrPayload(string host) => PairingQr.Build(host, Port, PairingCode, identity.ShortFingerprint);

    static X509Certificate2 BuildCertificate(DeviceIdentity identity)
    {
        var request = new CertificateRequest("CN=FluxShell Sync", identity.Key, HashAlgorithmName.SHA256);
        request.CertificateExtensions.Add(new X509BasicConstraintsExtension(false, false, 0, false));
        request.CertificateExtensions.Add(new X509KeyUsageExtension(X509KeyUsageFlags.DigitalSignature | X509KeyUsageFlags.KeyEncipherment, false));
        request.CertificateExtensions.Add(new X509EnhancedKeyUsageExtension(new OidCollection { new("1.3.6.1.5.5.7.3.1"), new("1.3.6.1.5.5.7.3.2") }, false));
        using var cert = request.CreateSelfSigned(DateTimeOffset.UtcNow.AddDays(-1), DateTimeOffset.UtcNow.AddYears(2));
        byte[] pfx = cert.Export(X509ContentType.Pfx);
        return X509CertificateLoader.LoadPkcs12(pfx, null, X509KeyStorageFlags.UserKeySet | X509KeyStorageFlags.Exportable);
    }

    async Task AcceptLoopAsync()
    {
        while (!lifetime.IsCancellationRequested)
        {
            TcpClient client;
            try { client = await listener.AcceptTcpClientAsync(lifetime.Token); }
            catch (OperationCanceledException) { break; }
            catch (ObjectDisposedException) { break; }
            catch (Exception e) { Error?.Invoke(e.Message); continue; }
            _ = Task.Run(() => HandleClientAsync(client));
        }
    }

    async Task HandleClientAsync(TcpClient tcp)
    {
        using (tcp)
        {
            try
            {
                tcp.NoDelay = true;
                using var ssl = new SslStream(tcp.GetStream(), false);
                using var timeout = CancellationTokenSource.CreateLinkedTokenSource(lifetime.Token);
                timeout.CancelAfter(TimeSpan.FromSeconds(45));
                await ssl.AuthenticateAsServerAsync(new SslServerAuthenticationOptions
                {
                    ServerCertificate = serverCertificate,
                    ClientCertificateRequired = false,
                    EnabledSslProtocols = SslProtocols.Tls12,
                    CertificateRevocationCheckMode = X509RevocationMode.NoCheck
                }, timeout.Token);
                string? line = await SyncWire.ReadLineAsync(ssl, 4 * 1024 * 1024, timeout.Token);
                if (line is null) return;
                using var doc = JsonDocument.Parse(line);
                var root = doc.RootElement;
                string op = root.GetProperty("op").GetString() ?? "";
                if ((op == "pair" || op == "sync") && LegacyAllowed is not null && !LegacyAllowed())
                {
                    await SyncWire.WriteLineAsync(ssl, JsonSerializer.Serialize(new Dictionary<string, object?> { ["ok"] = false, ["error"] = "legacy_v1_disabled", ["upgrade"] = 2 }), timeout.Token);
                }
                else if (op == "pair")
                {
                    var response = HandlePair(root, tcp.Client.RemoteEndPoint);
                    await SyncWire.WriteLineAsync(ssl, JsonSerializer.Serialize(response), timeout.Token);
                }
                else if (op == "sync")
                {
                    var response = HandleSync(root);
                    await SyncWire.WriteLineAsync(ssl, JsonSerializer.Serialize(response), timeout.Token);
                }
                else
                {
                    await SyncWire.WriteLineAsync(ssl, JsonSerializer.Serialize(new Dictionary<string, object?> { ["ok"] = false, ["error"] = "Unknown operation" }), timeout.Token);
                }
            }
            catch (Exception e)
            {
                Error?.Invoke(e.Message);
            }
        }
    }

    Dictionary<string, object?> HandlePair(JsonElement root, EndPoint? remote)
    {
        string code = root.GetProperty("code").GetString() ?? "";
        string clientId = root.GetProperty("deviceId").GetString() ?? "";
        string clientName = root.GetProperty("deviceName").GetString() ?? "";
        string clientPublicKey = root.GetProperty("publicKey").GetString() ?? "";
        string nonce = root.GetProperty("nonce").GetString() ?? "";
        string signature = root.GetProperty("signature").GetString() ?? "";
        string currentCode;
        lock (pairLock)
        {
            if (DateTimeOffset.UtcNow.ToUnixTimeMilliseconds() > pairingExpires) RotatePairingCode();
            currentCode = pairingCode;
        }
        if (code.Length != 6 || !CryptographicOperations.FixedTimeEquals(Encoding.UTF8.GetBytes(code), Encoding.UTF8.GetBytes(currentCode)))
            return new() { ["ok"] = false, ["error"] = "Invalid or expired pairing code" };
        if (clientId.Length is < 8 or > 64 || clientId.Any(c => !char.IsAsciiLetterOrDigit(c)) || clientName.Length is < 1 or > 64)
            return new() { ["ok"] = false, ["error"] = "Invalid device identity" };
        if (!SyncCrypto.Verify(clientPublicKey, SyncCrypto.PairCanonical(code, clientId, clientPublicKey, nonce), signature))
            return new() { ["ok"] = false, ["error"] = "Invalid device signature" };
        string canonicalAck = SyncCrypto.PairAckCanonical(code, clientId, deviceId, identity.PublicKeySpki, nonce);
        string remoteHost = (remote as IPEndPoint)?.Address.MapToIPv4().ToString() ?? "";
        if (remoteHost == "0.0.0.0" && remote is IPEndPoint ep) remoteHost = ep.Address.ToString();
        string finalHost = remoteHost;
        long now = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        var device = new SyncDevice(clientId, clientName, clientPublicKey, finalHost, 0, now, now);
        trustDevice(device);
        lock (pairLock) pairingCode = "";
        Paired?.Invoke(device);
        return new()
        {
            ["ok"] = true,
            ["serverDeviceId"] = deviceId,
            ["serverDeviceName"] = deviceName,
            ["serverPublicKey"] = identity.PublicKeySpki,
            ["nonce"] = nonce,
            ["serverSignature"] = SyncCrypto.Sign(identity, canonicalAck)
        };
    }

    Dictionary<string, object?> HandleSync(JsonElement root)
    {
        string clientId = root.GetProperty("deviceId").GetString() ?? "";
        string suppliedPublicKey = root.GetProperty("publicKey").GetString() ?? "";
        var trusted = lookupTrusted(clientId);
        if (trusted is null) return new() { ["ok"] = false, ["error"] = "Device is not paired" };
        string clientPublicKey = trusted.PublicKey;
        if (clientPublicKey != suppliedPublicKey) return new() { ["ok"] = false, ["error"] = "Device key mismatch" };
        string nonce = root.GetProperty("nonce").GetString() ?? "";
        long timestamp = root.GetProperty("timestamp").GetInt64();
        string signature = root.GetProperty("signature").GetString() ?? "";
        var payloadElement = root.GetProperty("payload");
        SyncPayload? payload;
        try { payload = payloadElement.Deserialize<SyncPayload>(); } catch { payload = null; }
        if (payload is null) return new() { ["ok"] = false, ["error"] = "Invalid sync payload" };
        long now = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        if (Math.Abs(now - timestamp) > 10 * 60 * 1000) return new() { ["ok"] = false, ["error"] = "Stale sync request" };
        lock (usedNonces)
        {
            if (usedNonces.Contains(nonce)) return new() { ["ok"] = false, ["error"] = "Replayed request" };
            usedNonces.Add(nonce);
            if (usedNonces.Count > 1000) usedNonces.RemoveAt(0);
        }
        string payloadHash = SyncCrypto.PayloadHash(payload);
        if (!SyncCrypto.Verify(clientPublicKey, SyncCrypto.SyncCanonical(clientId, nonce, timestamp, payloadHash), signature))
            return new() { ["ok"] = false, ["error"] = "Authentication failed" };
        var (merged, conflicts, added, updated, removed) = mergeLocal(payload);
        string responseHash = SyncCrypto.PayloadHash(merged);
        string responseNonce = SyncCrypto.RandomNonce();
        long responseTime = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        string canonical = SyncCrypto.SyncResponseCanonical(deviceId, clientId, responseNonce, responseTime, responseHash);
        return new()
        {
            ["ok"] = true,
            ["serverDeviceId"] = deviceId,
            ["nonce"] = responseNonce,
            ["timestamp"] = responseTime,
            ["signature"] = SyncCrypto.Sign(identity, canonical),
            ["conflicts"] = conflicts,
            ["added"] = added,
            ["updated"] = updated,
            ["removed"] = removed,
            ["payload"] = merged
        };
    }

    public async ValueTask DisposeAsync()
    {
        lifetime.Cancel();
        try { listener.Stop(); } catch { }
        try { await acceptTask.WaitAsync(TimeSpan.FromSeconds(2)); } catch { }
        Discovery?.Dispose();
        try { serverCertificate.Dispose(); } catch { }
        lifetime.Dispose();
    }
}

internal static class SyncWire
{
    internal static async Task<string?> ReadLineAsync(Stream stream, int maxBytes, CancellationToken ct)
    {
        using var ms = new MemoryStream();
        byte[] buffer = new byte[4096];
        while (true)
        {
            int n = await stream.ReadAsync(buffer.AsMemory(), ct);
            if (n <= 0) return ms.Length == 0 ? null : Encoding.UTF8.GetString(ms.ToArray());
            int newline = Array.IndexOf(buffer, (byte)'\n', 0, n);
            int take = newline >= 0 ? newline : n;
            if (ms.Length + take > maxBytes) throw new IOException("Sync message exceeds limit");
            ms.Write(buffer, 0, take);
            if (newline >= 0) return Encoding.UTF8.GetString(ms.ToArray());
        }
    }

    internal static async Task WriteLineAsync(Stream stream, string text, CancellationToken ct)
    {
        byte[] bytes = Encoding.UTF8.GetBytes(text + "\n");
        await stream.WriteAsync(bytes, ct);
        await stream.FlushAsync(ct);
    }
}

internal sealed class SyncClient : IAsyncDisposable
{
    readonly TcpClient tcp;
    readonly SslStream ssl;
    readonly string? capturedServerPublicKey;
    internal string? ServerPublicKey => capturedServerPublicKey;

    SyncClient(TcpClient tcp, SslStream ssl, string? captured)
    {
        this.tcp = tcp;
        this.ssl = ssl;
        capturedServerPublicKey = captured;
    }

    internal static async Task<SyncClient> ConnectAsync(string host, int port, string? expectedPublicKey, string? expectedFingerprint, CancellationToken ct)
    {
        string? captured = null;
        var tcp = new TcpClient { NoDelay = true };
        try
        {
            using var timeout = CancellationTokenSource.CreateLinkedTokenSource(ct);
            timeout.CancelAfter(TimeSpan.FromSeconds(10));
            await tcp.ConnectAsync(host, port, timeout.Token);
            var ssl = new SslStream(tcp.GetStream(), false, (_, cert, _, _) =>
            {
                if (cert is not X509Certificate2 x509) return false;
                string spki = SyncCrypto.PublicKeyFromCertificate(x509);
                if (!string.IsNullOrWhiteSpace(expectedPublicKey))
                    return CryptographicOperations.FixedTimeEquals(Encoding.UTF8.GetBytes(spki), Encoding.UTF8.GetBytes(expectedPublicKey));
                if (!string.IsNullOrWhiteSpace(expectedFingerprint))
                {
                    bool match = string.Equals(SyncCrypto.ShortFingerprint(spki), expectedFingerprint.ToUpperInvariant(), StringComparison.Ordinal);
                    if (match) captured = spki;
                    return match;
                }
                captured = spki;
                return true;
            });
            await ssl.AuthenticateAsClientAsync(new SslClientAuthenticationOptions
            {
                TargetHost = host,
                EnabledSslProtocols = SslProtocols.Tls12,
                CertificateRevocationCheckMode = X509RevocationMode.NoCheck
            }, timeout.Token);
            return new SyncClient(tcp, ssl, captured);
        }
        catch
        {
            tcp.Dispose();
            throw;
        }
    }

    internal static async Task<(SyncDevice Device, string Confirmation)> PairAsync(
        string host, int port, string code, string? fingerprint, DeviceIdentity identity, string deviceId, string deviceName, CancellationToken ct)
    {
        await using var client = await ConnectAsync(host, port, null, fingerprint, ct);
        string? certSpki = client.capturedServerPublicKey;
        string nonce = SyncCrypto.RandomNonce();
        string canonical = SyncCrypto.PairCanonical(code, deviceId, identity.PublicKeySpki, nonce);
        var request = new Dictionary<string, object?>
        {
            ["op"] = "pair",
            ["deviceId"] = deviceId,
            ["deviceName"] = deviceName,
            ["publicKey"] = identity.PublicKeySpki,
            ["code"] = code,
            ["nonce"] = nonce,
            ["signature"] = SyncCrypto.Sign(identity, canonical)
        };
        using var timeout = CancellationTokenSource.CreateLinkedTokenSource(ct);
        timeout.CancelAfter(TimeSpan.FromSeconds(15));
        await SyncWire.WriteLineAsync(client.ssl, JsonSerializer.Serialize(request), timeout.Token);
        string? line = await SyncWire.ReadLineAsync(client.ssl, 1024 * 1024, timeout.Token);
        if (line is null) throw new IOException("Pairing connection closed");
        using var doc = JsonDocument.Parse(line);
        var root = doc.RootElement;
        if (!root.TryGetProperty("ok", out var ok) || !ok.GetBoolean())
            throw new IOException(root.TryGetProperty("error", out var e) ? e.GetString() ?? "Pairing failed" : "Pairing failed");
        string serverId = root.GetProperty("serverDeviceId").GetString() ?? "";
        string serverName = root.GetProperty("serverDeviceName").GetString() ?? "FluxShell device";
        string serverPublicKey = root.GetProperty("serverPublicKey").GetString() ?? "";
        string serverSignature = root.GetProperty("serverSignature").GetString() ?? "";
        if (certSpki is not null && !CryptographicOperations.FixedTimeEquals(Encoding.UTF8.GetBytes(certSpki), Encoding.UTF8.GetBytes(serverPublicKey)))
            throw new IOException("Server key does not match TLS certificate");
        if (string.IsNullOrWhiteSpace(certSpki)) throw new IOException("TLS certificate key was not captured");
        string ackCanonical = SyncCrypto.PairAckCanonical(code, deviceId, serverId, serverPublicKey, nonce);
        if (!SyncCrypto.Verify(serverPublicKey, ackCanonical, serverSignature))
            throw new IOException("Server pairing signature is invalid");
        if (serverId.Length is < 8 or > 64) throw new IOException("Invalid server device id");
        long now = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        var device = new SyncDevice(serverId, serverName, serverPublicKey, host, port, now, now);
        return (device, serverId + " · " + SyncCrypto.ShortFingerprint(serverPublicKey));
    }

    internal static async Task<(SyncPayload Payload, int Conflicts, int Added, int Updated, int Removed, long ServerTimestamp)> SyncAsync(
        SyncDevice device, DeviceIdentity identity, string deviceId, SyncPayload local, CancellationToken ct)
    {
        await using var client = await ConnectAsync(device.Host, device.Port, device.PublicKey, null, ct);
        string nonce = SyncCrypto.RandomNonce();
        long timestamp = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        string payloadHash = SyncCrypto.PayloadHash(local);
        var request = new Dictionary<string, object?>
        {
            ["op"] = "sync",
            ["deviceId"] = deviceId,
            ["publicKey"] = identity.PublicKeySpki,
            ["nonce"] = nonce,
            ["timestamp"] = timestamp,
            ["signature"] = SyncCrypto.Sign(identity, SyncCrypto.SyncCanonical(deviceId, nonce, timestamp, payloadHash)),
            ["payload"] = local
        };
        using var timeout = CancellationTokenSource.CreateLinkedTokenSource(ct);
        timeout.CancelAfter(TimeSpan.FromSeconds(60));
        await SyncWire.WriteLineAsync(client.ssl, JsonSerializer.Serialize(request), timeout.Token);
        string? line = await SyncWire.ReadLineAsync(client.ssl, 8 * 1024 * 1024, timeout.Token);
        if (line is null) throw new IOException("Sync connection closed");
        using var doc = JsonDocument.Parse(line);
        var root = doc.RootElement;
        if (!root.TryGetProperty("ok", out var ok) || !ok.GetBoolean())
            throw new IOException(root.TryGetProperty("error", out var e) ? e.GetString() ?? "Sync failed" : "Sync failed");
        string serverId = root.GetProperty("serverDeviceId").GetString() ?? "";
        if (serverId != device.Id) throw new IOException("Unexpected server identity");
        string responseNonce = root.GetProperty("nonce").GetString() ?? "";
        long responseTime = root.GetProperty("timestamp").GetInt64();
        var payload = root.GetProperty("payload").Deserialize<SyncPayload>() ?? throw new IOException("Invalid sync response payload");
        string responseHash = SyncCrypto.PayloadHash(payload);
        string canonical = SyncCrypto.SyncResponseCanonical(serverId, deviceId, responseNonce, responseTime, responseHash);
        if (!SyncCrypto.Verify(device.PublicKey, canonical, root.GetProperty("signature").GetString() ?? ""))
            throw new IOException("Server sync signature is invalid");
        return (payload, root.GetProperty("conflicts").GetInt32(), root.GetProperty("added").GetInt32(),
            root.GetProperty("updated").GetInt32(), root.GetProperty("removed").GetInt32(), responseTime);
    }

    public ValueTask DisposeAsync()
    {
        try { ssl.Dispose(); } catch { }
        try { tcp.Dispose(); } catch { }
        return ValueTask.CompletedTask;
    }
}

internal sealed class DiscoveryResponder : IDisposable
{
    readonly UdpClient client;
    readonly CancellationTokenSource lifetime;
    readonly string deviceId, deviceName;
    readonly int syncPort;

    internal DiscoveryResponder(string deviceId, string deviceName, int syncPort, int discoveryPort, CancellationToken parent)
    {
        this.deviceId = deviceId;
        this.deviceName = deviceName;
        this.syncPort = syncPort;
        lifetime = CancellationTokenSource.CreateLinkedTokenSource(parent);
        client = new UdpClient();
        client.Client.SetSocketOption(SocketOptionLevel.Socket, SocketOptionName.ReuseAddress, true);
        client.Client.Bind(new IPEndPoint(IPAddress.Any, discoveryPort));
        client.EnableBroadcast = true;
        _ = Task.Run(LoopAsync);
    }

    async Task LoopAsync()
    {
        while (!lifetime.IsCancellationRequested)
        {
            try
            {
                var result = await client.ReceiveAsync(lifetime.Token);
                string text = Encoding.UTF8.GetString(result.Buffer);
                using var doc = JsonDocument.Parse(text);
                var root = doc.RootElement;
                if (root.GetProperty("magic").GetString() != SyncDiscovery.Magic) continue;
                if (root.GetProperty("deviceId").GetString() == deviceId) continue;
                if (root.GetProperty("type").GetString() != "discover") continue;
                var response = new Dictionary<string, object?>
                {
                    ["magic"] = SyncDiscovery.Magic,
                    ["type"] = "response",
                    ["deviceId"] = deviceId,
                    ["deviceName"] = deviceName,
                    ["syncPort"] = syncPort
                };
                byte[] bytes = Encoding.UTF8.GetBytes(JsonSerializer.Serialize(response));
                await client.SendAsync(bytes, bytes.Length, result.RemoteEndPoint);
            }
            catch (OperationCanceledException) { break; }
            catch (ObjectDisposedException) { break; }
            catch { }
        }
    }

    public void Dispose()
    {
        lifetime.Cancel();
        try { client.Dispose(); } catch { }
        lifetime.Dispose();
    }
}

internal static class SyncDiscovery
{
    internal const string Magic = "FLUXSHELL_DISCOVER_V1";
    internal const int DefaultPort = 47820;

    internal static async Task<List<DiscoveredDevice>> DiscoverAsync(string ownDeviceId, string ownName, int ownSyncPort,
        int discoveryPort = DefaultPort, int timeoutMs = 2500, CancellationToken ct = default)
    {
        var found = new Dictionary<string, DiscoveredDevice>(StringComparer.Ordinal);
        using var udp = new UdpClient(AddressFamily.InterNetwork);
        udp.EnableBroadcast = true;
        udp.Client.Bind(new IPEndPoint(IPAddress.Any, 0));
        var request = Encoding.UTF8.GetBytes(JsonSerializer.Serialize(new Dictionary<string, object?>
        {
            ["magic"] = Magic,
            ["type"] = "discover",
            ["deviceId"] = ownDeviceId,
            ["deviceName"] = ownName,
            ["syncPort"] = ownSyncPort
        }));
        try { await udp.SendAsync(request, request.Length, new IPEndPoint(IPAddress.Broadcast, discoveryPort)); } catch { }
        try { await udp.SendAsync(request, request.Length, new IPEndPoint(IPAddress.Loopback, discoveryPort)); } catch { }
        using var timeout = CancellationTokenSource.CreateLinkedTokenSource(ct);
        timeout.CancelAfter(timeoutMs);
        while (!timeout.IsCancellationRequested)
        {
            try
            {
                var result = await udp.ReceiveAsync(timeout.Token);
                string text = Encoding.UTF8.GetString(result.Buffer);
                using var doc = JsonDocument.Parse(text);
                var root = doc.RootElement;
                if (root.GetProperty("magic").GetString() != Magic) continue;
                if (root.GetProperty("type").GetString() != "response") continue;
                string id = root.GetProperty("deviceId").GetString() ?? "";
                if (id.Length == 0 || id == ownDeviceId) continue;
                string name = root.GetProperty("deviceName").GetString() ?? "FluxShell device";
                int port = root.GetProperty("syncPort").GetInt32();
                string host = result.RemoteEndPoint.Address.MapToIPv4().ToString();
                found[id] = new DiscoveredDevice(id, name, host, port);
            }
            catch (OperationCanceledException) { break; }
            catch { if (ct.IsCancellationRequested) break; }
        }
        return found.Values.OrderBy(d => d.Name, StringComparer.OrdinalIgnoreCase).ToList();
    }
}
