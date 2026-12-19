package com.termux.app;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.SocketException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;

/** TLS 1.2 pairing/sync server matching FluxShell Desktop SyncService. */
final class FluxSyncServer implements AutoCloseable {
    interface MergeHandler { FluxSyncMergeOutcome merge(FluxSyncPayload incoming) throws Exception; }
    interface DeviceLookup { FluxSyncDevice lookupTrusted(String id); }
    interface DeviceTrust { void trust(FluxSyncDevice device); }
    interface Listener {
        void onPaired(FluxSyncDevice device);
        void onSync(FluxSyncDevice device, FluxSyncMergeOutcome outcome);
        void onError(String message);
    }

    static final int DEFAULT_PORT = 47821;
    private final FluxSyncIdentity identity;
    private final String deviceId, deviceName;
    private final MergeHandler mergeHandler;
    private final DeviceLookup deviceLookup;
    private final DeviceTrust deviceTrust;
    private final Listener listener;
    private final SSLServerSocket serverSocket;
    private final Thread acceptThread;
    private final Object pairLock = new Object();
    private final LinkedHashSet<String> usedNonces = new LinkedHashSet<>();
    private final SecureRandom random = new SecureRandom();
    private final FluxSyncDiscovery.Responder discovery;
    private volatile boolean running = true;
    private String pairingCode = "";
    private long pairingExpires;
    private final int port;

    FluxSyncServer(FluxSyncIdentity identity, String deviceId, String deviceName, int port,
                   MergeHandler mergeHandler, DeviceLookup deviceLookup, DeviceTrust deviceTrust,
                   Listener listener, int discoveryPort) throws Exception {
        this.identity = identity;
        this.deviceId = deviceId;
        this.deviceName = deviceName;
        this.mergeHandler = mergeHandler;
        this.deviceLookup = deviceLookup;
        this.deviceTrust = deviceTrust;
        this.listener = listener;
        SSLContext context = FluxSyncTls.serverContext(identity);
        SSLServerSocket socket = (SSLServerSocket) context.getServerSocketFactory().createServerSocket();
        try {
            socket.setReuseAddress(true);
            socket.bind(new InetSocketAddress(port));
            socket.setEnabledProtocols(new String[]{"TLSv1.2"});
            socket.setNeedClientAuth(false);
        } catch (Exception e) {
            try { socket.close(); } catch (Exception ignored) {}
            throw e;
        }
        serverSocket = socket;
        this.port = socket.getLocalPort();
        rotatePairingCode();
        FluxSyncDiscovery.Responder responder = null;
        try {
            if (discoveryPort > 0) responder = new FluxSyncDiscovery.Responder(deviceId, deviceName, this.port, discoveryPort);
        } catch (Exception ignored) {}
        discovery = responder;
        acceptThread = new Thread(this::acceptLoop, "FluxSyncServer");
        acceptThread.setDaemon(true);
        acceptThread.start();
    }

    int port() { return port; }

    String pairingCode() {
        synchronized (pairLock) {
            if (pairingCode.isEmpty() || System.currentTimeMillis() > pairingExpires) rotatePairingCodeLocked();
            return pairingCode;
        }
    }

    long pairingExpires() {
        synchronized (pairLock) {
            if (pairingCode.isEmpty() || System.currentTimeMillis() > pairingExpires) rotatePairingCodeLocked();
            return pairingExpires;
        }
    }

    String rotatePairingCode() {
        synchronized (pairLock) { return rotatePairingCodeLocked(); }
    }

    private String rotatePairingCodeLocked() {
        pairingCode = String.format(Locale.ROOT, "%06d", random.nextInt(1000000));
        pairingExpires = System.currentTimeMillis() + 5L * 60L * 1000L;
        return pairingCode;
    }

    String qrPayload(String host) {
        return FluxSyncCrypto.PairingQr.build(host, port, pairingCode(), identity.shortFingerprint());
    }

    private void acceptLoop() {
        while (running) {
            SSLSocket socket;
            try {
                socket = (SSLSocket) serverSocket.accept();
            } catch (SocketException closed) {
                break;
            } catch (Exception e) {
                if (running && listener != null) listener.onError(safeMessage(e));
                continue;
            }
            Thread worker = new Thread(() -> handleClient(socket), "FluxSyncClientHandler");
            worker.setDaemon(true);
            worker.start();
        }
    }

    private void handleClient(SSLSocket socket) {
        try (SSLSocket client = socket) {
            client.setTcpNoDelay(true);
            client.setSoTimeout(45000);
            FluxSyncTls.enforceTls12(client);
            client.startHandshake();
            InputStream input = client.getInputStream();
            OutputStream output = client.getOutputStream();
            String line = FluxSyncTls.readLine(input, 4 * 1024 * 1024);
            if (line == null) return;
            String response;
            try {
                Map<String, Object> request = FluxSyncJson.parseObject(line);
                String op = FluxSyncJson.string(request.get("op"), "");
                if ("pair".equals(op)) response = handlePair(request, client.getInetAddress());
                else if ("sync".equals(op)) response = handleSync(request);
                else response = FluxSyncJson.envelopeError("Unknown operation");
            } catch (Exception e) {
                response = FluxSyncJson.envelopeError(safeMessage(e));
            }
            FluxSyncTls.writeLine(output, response);
        } catch (Exception e) {
            if (listener != null && running) listener.onError(safeMessage(e));
        }
    }

    private String handlePair(Map<String, Object> request, InetAddress remote) throws Exception {
        String code = FluxSyncJson.string(request.get("code"), "");
        String clientId = FluxSyncJson.string(request.get("deviceId"), "");
        String clientName = FluxSyncJson.string(request.get("deviceName"), "");
        String clientPublicKey = FluxSyncJson.string(request.get("publicKey"), "");
        String nonce = FluxSyncJson.string(request.get("nonce"), "");
        String signature = FluxSyncJson.string(request.get("signature"), "");
        String currentCode;
        synchronized (pairLock) {
            if (pairingCode.isEmpty() || System.currentTimeMillis() > pairingExpires) rotatePairingCodeLocked();
            currentCode = pairingCode;
        }
        if (code.length() != 6 || !MessageDigest.isEqual(FluxSyncJson.utf8(code), FluxSyncJson.utf8(currentCode)))
            return FluxSyncJson.envelopeError("Invalid or expired pairing code");
        if (!FluxSyncValidation.validDeviceId(clientId) || clientName.isEmpty() || clientName.length() > 64)
            return FluxSyncJson.envelopeError("Invalid device identity");
        if (!FluxSyncCrypto.verify(clientPublicKey, FluxSyncCrypto.pairCanonical(code, clientId, clientPublicKey, nonce), signature))
            return FluxSyncJson.envelopeError("Invalid device signature");
        String canonicalAck = FluxSyncCrypto.pairAckCanonical(code, clientId, deviceId, identity.publicKeyBase64(), nonce);
        String host = normalizeHost(remote);
        long now = System.currentTimeMillis();
        FluxSyncDevice device = new FluxSyncDevice(clientId, clientName, clientPublicKey, host, 0, now, now, false);
        if (deviceTrust != null) deviceTrust.trust(device);
        synchronized (pairLock) { pairingCode = ""; }
        if (listener != null) listener.onPaired(device);
        String serverSignature = FluxSyncCrypto.signBase64(identity, canonicalAck);
        StringBuilder out = new StringBuilder(512);
        out.append("{\"ok\":true,\"serverDeviceId\":").append(FluxSyncJson.quote(deviceId));
        out.append(",\"serverDeviceName\":").append(FluxSyncJson.quote(deviceName));
        out.append(",\"serverPublicKey\":").append(FluxSyncJson.quote(identity.publicKeyBase64()));
        out.append(",\"nonce\":").append(FluxSyncJson.quote(nonce));
        out.append(",\"serverSignature\":").append(FluxSyncJson.quote(serverSignature)).append('}');
        return out.toString();
    }

    private static String normalizeHost(InetAddress address) {
        if (address == null) return "";
        String host = address.getHostAddress();
        if (host == null) return "";
        if (host.startsWith("::ffff:")) return host.substring(7);
        int zone = host.indexOf('%');
        if (zone > 0) host = host.substring(0, zone);
        return host;
    }

    @SuppressWarnings("unchecked")
    private String handleSync(Map<String, Object> request) throws Exception {
        String clientId = FluxSyncJson.string(request.get("deviceId"), "");
        String suppliedPublicKey = FluxSyncJson.string(request.get("publicKey"), "");
        FluxSyncDevice trusted = deviceLookup == null ? null : deviceLookup.lookupTrusted(clientId);
        if (trusted == null) return FluxSyncJson.envelopeError("Device is not paired");
        if (!trusted.publicKey.equals(suppliedPublicKey)) return FluxSyncJson.envelopeError("Device key mismatch");
        String nonce = FluxSyncJson.string(request.get("nonce"), "");
        long timestamp = FluxSyncJson.longValue(request.get("timestamp"), 0L);
        String signature = FluxSyncJson.string(request.get("signature"), "");
        Object payloadValue = request.get("payload");
        if (!(payloadValue instanceof Map)) return FluxSyncJson.envelopeError("Invalid sync payload");
        FluxSyncPayload payload;
        try { payload = FluxSyncJson.payloadFromMap((Map<String, Object>) payloadValue); }
        catch (Exception e) { return FluxSyncJson.envelopeError("Invalid sync payload"); }
        long now = System.currentTimeMillis();
        if (timestamp < now - 10L * 60L * 1000L || timestamp > now + 10L * 60L * 1000L)
            return FluxSyncJson.envelopeError("Stale sync request");
        synchronized (usedNonces) {
            if (usedNonces.contains(nonce)) return FluxSyncJson.envelopeError("Replayed request");
            usedNonces.add(nonce);
            while (usedNonces.size() > 1000) {
                Iterator<String> iterator = usedNonces.iterator();
                if (iterator.hasNext()) { iterator.next(); iterator.remove(); }
                else break;
            }
        }
        String payloadHash = FluxSyncCrypto.payloadHash(payload);
        if (!FluxSyncCrypto.verify(trusted.publicKey, FluxSyncCrypto.syncCanonical(clientId, nonce, timestamp, payloadHash), signature))
            return FluxSyncJson.envelopeError("Authentication failed");
        FluxSyncMergeOutcome outcome = mergeHandler.merge(payload);
        if (outcome == null || outcome.payload == null) return FluxSyncJson.envelopeError("Invalid sync result");
        String responseHash = FluxSyncCrypto.payloadHash(outcome.payload);
        String responseNonce = FluxSyncCrypto.randomNonce();
        long responseTime = System.currentTimeMillis();
        String canonical = FluxSyncCrypto.syncResponseCanonical(deviceId, clientId, responseNonce, responseTime, responseHash);
        String responseSignature = FluxSyncCrypto.signBase64(identity, canonical);
        if (listener != null) listener.onSync(trusted, outcome);
        StringBuilder out = new StringBuilder(1024);
        out.append("{\"ok\":true,\"serverDeviceId\":").append(FluxSyncJson.quote(deviceId));
        out.append(",\"nonce\":").append(FluxSyncJson.quote(responseNonce));
        out.append(",\"timestamp\":").append(responseTime);
        out.append(",\"signature\":").append(FluxSyncJson.quote(responseSignature));
        out.append(",\"conflicts\":").append(outcome.conflicts);
        out.append(",\"added\":").append(outcome.added);
        out.append(",\"updated\":").append(outcome.updated);
        out.append(",\"removed\":").append(outcome.removed);
        out.append(",\"payload\":").append(FluxSyncJson.serializePayload(outcome.payload)).append('}');
        return out.toString();
    }

    private static String safeMessage(Exception e) {
        String message = e.getMessage();
        return message == null || message.isEmpty() ? e.getClass().getSimpleName() : message;
    }

    @Override public void close() {
        running = false;
        try { serverSocket.close(); } catch (Exception ignored) {}
        if (discovery != null) discovery.close();
        try { acceptThread.join(1500); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
    }
}
