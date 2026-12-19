package com.termux.app;

import java.io.IOException;
import java.io.OutputStream;
import java.util.List;
import java.util.Map;

final class FluxSyncClient {
    private FluxSyncClient() {}

    static FluxSyncPairResult pair(String host, int port, String code, String fingerprint,
                                   FluxSyncIdentity identity, String deviceId, String deviceName) throws Exception {
        try (FluxSyncTls.Connection connection = FluxSyncTls.connect(host, port, null, fingerprint, 10000, 15000)) {
            String certSpki = connection.capturedSpki;
            String nonce = FluxSyncCrypto.randomNonce();
            String publicKey = identity.publicKeyBase64();
            String canonical = FluxSyncCrypto.pairCanonical(code, deviceId, publicKey, nonce);
            String signature = FluxSyncCrypto.signBase64(identity, canonical);
            StringBuilder request = new StringBuilder(512);
            request.append("{\"op\":\"pair\",\"deviceId\":").append(FluxSyncJson.quote(deviceId));
            request.append(",\"deviceName\":").append(FluxSyncJson.quote(deviceName));
            request.append(",\"publicKey\":").append(FluxSyncJson.quote(publicKey));
            request.append(",\"code\":").append(FluxSyncJson.quote(code));
            request.append(",\"nonce\":").append(FluxSyncJson.quote(nonce));
            request.append(",\"signature\":").append(FluxSyncJson.quote(signature)).append('}');
            FluxSyncTls.writeLine(connection.output, request.toString());
            String line = FluxSyncTls.readLine(connection.input, 1024 * 1024);
            if (line == null) throw new IOException("Pairing connection closed");
            Map<String, Object> response = FluxSyncJson.parseObject(line);
            if (!FluxSyncJson.bool(response.get("ok"), false)) {
                throw new IOException(FluxSyncJson.string(response.get("error"), "Pairing failed"));
            }
            String serverId = FluxSyncJson.string(response.get("serverDeviceId"), "");
            String serverName = FluxSyncJson.string(response.get("serverDeviceName"), "FluxShell device");
            String serverPublicKey = FluxSyncJson.string(response.get("serverPublicKey"), "");
            String serverSignature = FluxSyncJson.string(response.get("serverSignature"), "");
            if (certSpki == null || !certSpki.equals(serverPublicKey))
                throw new IOException("Server key does not match TLS certificate");
            String ackCanonical = FluxSyncCrypto.pairAckCanonical(code, deviceId, serverId, serverPublicKey, nonce);
            if (!FluxSyncCrypto.verify(serverPublicKey, ackCanonical, serverSignature))
                throw new IOException("Server pairing signature is invalid");
            if (serverId.length() < 8 || serverId.length() > 64) throw new IOException("Invalid server device id");
            long now = System.currentTimeMillis();
            FluxSyncDevice device = new FluxSyncDevice(serverId, serverName, serverPublicKey, host, port, now, now, false);
            return new FluxSyncPairResult(device, serverId + " · " + FluxSyncCrypto.shortFingerprint(serverPublicKey));
        }
    }

    @SuppressWarnings("unchecked")
    static FluxSyncSyncResult sync(FluxSyncDevice device, FluxSyncIdentity identity, String deviceId, FluxSyncPayload local) throws Exception {
        String payloadJson = FluxSyncJson.serializePayload(local);
        String payloadHash = FluxSyncCrypto.payloadHashFromJson(payloadJson);
        String nonce = FluxSyncCrypto.randomNonce();
        long timestamp = System.currentTimeMillis();
        String signature = FluxSyncCrypto.signBase64(identity, FluxSyncCrypto.syncCanonical(deviceId, nonce, timestamp, payloadHash));
        try (FluxSyncTls.Connection connection = FluxSyncTls.connect(device.host, device.port, device.publicKey, null, 10000, 60000)) {
            StringBuilder request = new StringBuilder(payloadJson.length() + 512);
            request.append("{\"op\":\"sync\",\"deviceId\":").append(FluxSyncJson.quote(deviceId));
            request.append(",\"publicKey\":").append(FluxSyncJson.quote(identity.publicKeyBase64()));
            request.append(",\"nonce\":").append(FluxSyncJson.quote(nonce));
            request.append(",\"timestamp\":").append(timestamp);
            request.append(",\"signature\":").append(FluxSyncJson.quote(signature));
            request.append(",\"payload\":").append(payloadJson).append('}');
            OutputStream output = connection.output;
            FluxSyncTls.writeLine(output, request.toString());
            String line = FluxSyncTls.readLine(connection.input, 8 * 1024 * 1024);
            if (line == null) throw new IOException("Sync connection closed");
            Map<String, Object> response = FluxSyncJson.parseObject(line);
            if (!FluxSyncJson.bool(response.get("ok"), false)) {
                throw new IOException(FluxSyncJson.string(response.get("error"), "Sync failed"));
            }
            String serverId = FluxSyncJson.string(response.get("serverDeviceId"), "");
            if (!serverId.equals(device.id)) throw new IOException("Unexpected server identity");
            String responseNonce = FluxSyncJson.string(response.get("nonce"), "");
            long responseTime = FluxSyncJson.longValue(response.get("timestamp"), 0L);
            Object payloadValue = response.get("payload");
            if (!(payloadValue instanceof Map)) throw new IOException("Invalid sync response payload");
            FluxSyncPayload payload;
            try { payload = FluxSyncJson.payloadFromMap((Map<String, Object>) payloadValue); }
            catch (Exception e) { throw new IOException("Invalid sync response payload"); }
            String responseHash = FluxSyncCrypto.payloadHash(payload);
            String canonical = FluxSyncCrypto.syncResponseCanonical(serverId, deviceId, responseNonce, responseTime, responseHash);
            String responseSignature = FluxSyncJson.string(response.get("signature"), "");
            if (!FluxSyncCrypto.verify(device.publicKey, canonical, responseSignature))
                throw new IOException("Server sync signature is invalid");
            return new FluxSyncSyncResult(payload,
                FluxSyncJson.intValue(response.get("conflicts"), 0),
                FluxSyncJson.intValue(response.get("added"), 0),
                FluxSyncJson.intValue(response.get("updated"), 0),
                FluxSyncJson.intValue(response.get("removed"), 0),
                responseTime);
        }
    }

    static List<FluxSyncDiscoveredDevice> discover(String ownDeviceId, String ownName, int ownSyncPort, int timeoutMs) {
        return FluxSyncDiscovery.discover(ownDeviceId, ownName, ownSyncPort, timeoutMs);
    }
}
