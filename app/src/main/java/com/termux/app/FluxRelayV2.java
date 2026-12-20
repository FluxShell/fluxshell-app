package com.termux.app;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/** Relay v1 HTTP API + WebSocket device channel (Android). HTTPS with system trust store and hostname verification; opaque E2EE payloads only. */
final class FluxRelayV2 {
    private FluxRelayV2() {}

    static final class RelayException extends Exception {
        final String code;
        RelayException(String code) { super(code); this.code = code; }
    }

    static URI normalizeBase(String url) throws RelayException {
        try {
            String v = url == null ? "" : url.trim();
            while (v.endsWith("/")) v = v.substring(0, v.length() - 1);
            if (v.isEmpty()) throw new RelayException("relay_not_configured");
            URI u = new URI(v);
            String scheme = u.getScheme() == null ? "" : u.getScheme().toLowerCase(java.util.Locale.ROOT);
            String host = u.getHost() == null ? "" : u.getHost();
            boolean loopback = "127.0.0.1".equals(host) || "localhost".equals(host) || "::1".equals(host);
            if ("https".equals(scheme) || ("http".equals(scheme) && loopback)) return u;
            throw new RelayException("https_required");
        } catch (RelayException e) { throw e; }
        catch (Exception e) { throw new RelayException("bad_url"); }
    }

    static JSONObject request(String method, String baseUrl, String path, JSONObject body, String bearer) throws RelayException {
        try {
            URI base = normalizeBase(baseUrl);
            URL url = new URL(base.getScheme() + "://" + base.getAuthority() + path);
            java.net.HttpURLConnection conn = (java.net.HttpURLConnection) url.openConnection();
            if (conn instanceof HttpsURLConnection) {
                HttpsURLConnection https = (HttpsURLConnection) conn;
                https.setSSLSocketFactory((javax.net.ssl.SSLSocketFactory) javax.net.ssl.SSLSocketFactory.getDefault());
                https.setHostnameVerifier(javax.net.ssl.HttpsURLConnection.getDefaultHostnameVerifier());
            }
            conn.setConnectTimeout(12000);
            conn.setReadTimeout(20000);
            conn.setRequestMethod(method);
            conn.setRequestProperty("Accept", "application/json");
            if (bearer != null && !bearer.isEmpty()) conn.setRequestProperty("Authorization", "Bearer " + bearer);
            if (body != null && !"GET".equals(method)) {
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                try (OutputStream out = conn.getOutputStream()) { out.write(body.toString().getBytes(StandardCharsets.UTF_8)); }
            }
            int status = conn.getResponseCode();
            InputStream stream = status >= 400 ? conn.getErrorStream() : conn.getInputStream();
            String text = "";
            if (stream != null) {
                ByteArrayOutputStream buf = new ByteArrayOutputStream();
                byte[] chunk = new byte[8192]; int n;
                while ((n = stream.read(chunk)) > 0) buf.write(chunk, 0, n);
                stream.close();
                text = new String(buf.toByteArray(), StandardCharsets.UTF_8);
            }
            conn.disconnect();
            JSONObject json = text.isEmpty() ? new JSONObject() : new JSONObject(text);
            if (status >= 400 || (json.has("ok") && !json.optBoolean("ok", true))) {
                throw new RelayException(json.optString("error", "relay_error"));
            }
            return json;
        } catch (RelayException e) { throw e; }
        catch (org.json.JSONException e) { throw new RelayException("invalid_response"); }
        catch (IOException e) { throw new RelayException("network_error"); }
        catch (Exception e) { throw new RelayException("network_error"); }
    }

    static JSONObject meta(String baseUrl) throws RelayException { return request("GET", baseUrl, "/api/v1/meta", null, null); }
    static JSONObject register(String baseUrl, String username, String password, String invite) throws RelayException {
        JSONObject b = new JSONObject();
        try { b.put("username", username).put("password", password).put("invite", invite == null ? "" : invite); } catch (Exception ignored) {}
        return request("POST", baseUrl, "/api/v1/auth/register", b, null);
    }
    static JSONObject login(String baseUrl, String username, String password) throws RelayException {
        JSONObject b = new JSONObject();
        try { b.put("username", username).put("password", password); } catch (Exception ignored) {}
        return request("POST", baseUrl, "/api/v1/auth/login", b, null);
    }
    static JSONObject loginMfa(String baseUrl, String ticket, String code) throws RelayException {
        JSONObject b = new JSONObject();
        try { b.put("ticket", ticket).put("code", code); } catch (Exception ignored) {}
        return request("POST", baseUrl, "/api/v1/auth/login/mfa", b, null);
    }
    static void logout(String baseUrl, String session) throws RelayException { request("POST", baseUrl, "/api/v1/auth/logout", new JSONObject(), session); }

    static JSONObject registerDevice(String baseUrl, String session, String name, String appVersion, String deviceKeyId, String signPub, String kexPub) throws RelayException {
        JSONObject b = new JSONObject();
        try {
            b.put("name", name).put("platform", "android").put("appVersion", appVersion).put("deviceKeyId", deviceKeyId).put("signPub", signPub).put("kexPub", kexPub);
        } catch (Exception ignored) {}
        return request("POST", baseUrl, "/api/v1/devices", b, session);
    }
    static JSONArray directory(String baseUrl, String session) throws RelayException {
        JSONObject r = request("GET", baseUrl, "/api/v1/directory", null, session);
        return r.optJSONArray("devices") == null ? new JSONArray() : r.optJSONArray("devices");
    }
    static void revokeDevice(String baseUrl, String session, String relayDeviceId) throws RelayException {
        request("DELETE", baseUrl, "/api/v1/devices/" + relayDeviceId, null, session);
    }

    interface Listener {
        void onState(boolean connected, boolean revoked, String error);
        void onDeliver(String from, String payloadBase64, String messageId);
    }

    /** Minimal RFC 6455 client over TLS. Sends masked text frames; handles ping/close/ack/error frames. */
    static final class Channel {
        private final String baseUrl, token, deviceId;
        private final Listener listener;
        private final Object sendLock = new Object();
        private final SecureRandom random = new SecureRandom();
        private final Map<String, CountDownLatch> acks = new ConcurrentHashMap<>();
        private final Map<String, String> ackErrors = new ConcurrentHashMap<>();
        private final Map<String, Boolean> ackDelivered = new ConcurrentHashMap<>();
        private final Map<String, Boolean> ackStored = new ConcurrentHashMap<>();
        private volatile Socket socket;
        private volatile InputStream input;
        private volatile OutputStream output;
        private volatile boolean connected, closed, revoked, running;
        private volatile String lastError = "";
        private final Object wakeLock = new Object();
        private boolean wakeFlag;
        private Thread thread;

        Channel(String baseUrl, String token, String deviceId, Listener listener) { this.baseUrl = baseUrl; this.token = token; this.deviceId = deviceId; this.listener = listener; }
        boolean isConnected() { return connected; }
        boolean isRevoked() { return revoked; }
        String lastError() { return lastError; }

        synchronized void start() {
            if (running) return;
            running = true; closed = false;
            thread = new Thread(this::run, "flux-relay-ws"); thread.setDaemon(true); thread.start();
        }

        void wake() {
            synchronized (wakeLock) { wakeFlag = true; wakeLock.notifyAll(); }
        }

        /** Waits until the channel has received the server "hello" (authenticated) or timeout expires. */
        boolean waitConnected(long timeoutMs) {
            if (connected) return true;
            wake();
            long deadline = System.currentTimeMillis() + Math.max(0, timeoutMs);
            long lastWake = System.currentTimeMillis();
            while (!connected && !revoked && !closed && System.currentTimeMillis() < deadline) {
                try { Thread.sleep(100); } catch (InterruptedException e) { Thread.currentThread().interrupt(); break; }
                if (System.currentTimeMillis() - lastWake >= 1000) { lastWake = System.currentTimeMillis(); wake(); }
            }
            return connected;
        }

        synchronized void shutdown() {
            closed = true;
            try { if (socket != null) socket.close(); } catch (Exception ignored) {}
        }

        private void run() {
            int delay = 1000;
            while (!closed) {
                try {
                    open();
                    delay = 1000;
                    readLoop();
                } catch (Exception e) {
                    lastError = e instanceof RelayException ? ((RelayException) e).code : "relay_unreachable";
                }
                connected = false;
                listener.onState(false, revoked, lastError);
                closeSocket();
                if (closed || revoked) break;
                synchronized (wakeLock) {
                    if (!wakeFlag) { try { wakeLock.wait(delay); } catch (InterruptedException e) { Thread.currentThread().interrupt(); break; } }
                    wakeFlag = false;
                }
                delay = Math.min(delay * 2, 30000);
            }
            running = false;
        }

        private void open() throws Exception {
            URI base = normalizeBase(baseUrl);
            boolean tls = "https".equalsIgnoreCase(base.getScheme());
            String host = base.getHost();
            int port = base.getPort() > 0 ? base.getPort() : (tls ? 443 : 80);
            Socket raw = tls ? ((SSLSocketFactory) SSLSocketFactory.getDefault()).createSocket() : new Socket();
            raw.connect(new InetSocketAddress(host, port), 12000);
            raw.setSoTimeout(0);
            if (raw instanceof SSLSocket) {
                SSLSocket ssl = (SSLSocket) raw;
                SSLParameters params = ssl.getSSLParameters();
                params.setEndpointIdentificationAlgorithm("HTTPS");
                ssl.setSSLParameters(params);
                List<String> protocols = new ArrayList<>();
                for (String p : ssl.getSupportedProtocols()) if ("TLSv1.3".equals(p) || "TLSv1.2".equals(p)) protocols.add(p);
                ssl.setEnabledProtocols(protocols.toArray(new String[0]));
                ssl.startHandshake();
            }
            socket = raw;
            input = new BufferedInputStream(raw.getInputStream());
            output = raw.getOutputStream();
            byte[] keyBytes = new byte[16]; random.nextBytes(keyBytes);
            String key = FluxSyncCrypto.base64(keyBytes);
            String hostHeader = host + ((tls && port == 443) || (!tls && port == 80) ? "" : ":" + port);
            String request = "GET /ws/device HTTP/1.1\r\nHost: " + hostHeader + "\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Key: " + key
                + "\r\nSec-WebSocket-Version: 13\r\n\r\n";
            output.write(request.getBytes(StandardCharsets.US_ASCII)); output.flush();
            String statusLine = FluxE2ee.readLineLimited(input, 4096);
            if (statusLine == null || !statusLine.contains(" 101 ")) throw new RelayException("ws_upgrade_failed");
            String line;
            while ((line = FluxE2ee.readLineLimited(input, 8192)) != null && !line.isEmpty()) { /* headers */ }
            sendFrame(1, ("{\"type\":\"auth\",\"token\":" + JSONObject.quote(token) + "}").getBytes(StandardCharsets.UTF_8));
        }

        private void closeSocket() {
            try { if (socket != null) socket.close(); } catch (Exception ignored) {}
            socket = null;
            for (CountDownLatch l : acks.values()) l.countDown();
            acks.clear();
        }

        private void readLoop() throws Exception {
            while (!closed && socket != null) {
                int b0 = input.read(); if (b0 < 0) break;
                int b1 = input.read(); if (b1 < 0) break;
                int opcode = b0 & 0x0F;
                long len = b1 & 0x7F;
                if (len == 126) { len = ((long) readByte() << 8) | readByte(); }
                else if (len == 127) { len = 0; for (int i = 0; i < 8; i++) len = (len << 8) | readByte(); }
                if (len > 2 * 1024 * 1024) throw new IOException("frame too large");
                byte[] payload = new byte[(int) len];
                int read = 0; while (read < payload.length) { int n = input.read(payload, read, payload.length - read); if (n < 0) throw new IOException("eof"); read += n; }
                if (opcode == 0x8) break;
                if (opcode == 0x9) { sendFrame(0xA, payload); continue; }
                if (opcode == 0xA || opcode == 0x0) continue;
                if (opcode != 0x1) continue;
                handleMessage(new String(payload, StandardCharsets.UTF_8));
            }
        }
        private int readByte() throws IOException { int b = input.read(); if (b < 0) throw new IOException("eof"); return b; }

        private void handleMessage(String text) {
            try {
                JSONObject m = new JSONObject(text);
                String type = m.optString("type", "");
                if ("hello".equals(type)) {
                    connected = true; lastError = "";
                    synchronized (wakeLock) { wakeFlag = false; }
                    listener.onState(true, revoked, "");
                } else if ("deliver".equals(type)) {
                    listener.onDeliver(m.optString("from", ""), m.optString("payload", ""), m.optString("id", ""));
                } else if ("ack".equals(type)) {
                    String id = m.optString("id", "");
                    ackDelivered.put(id, m.optBoolean("delivered", false)); ackStored.put(id, m.optBoolean("stored", false));
                    CountDownLatch l = acks.remove(id); if (l != null) l.countDown();
                } else if ("error".equals(type)) {
                    String id = m.optString("id", "");
                    String err = m.optString("error", "error");
                    if (!id.isEmpty()) { ackErrors.put(id, err); CountDownLatch l = acks.remove(id); if (l != null) l.countDown(); }
                    else if ("unauthorized".equals(err) || "revoked".equals(err)) { revoked = true; lastError = err; listener.onState(false, revoked, lastError); try { if (socket != null) socket.close(); } catch (Exception ignored) {} }
                    else if (!err.isEmpty()) { lastError = err; listener.onState(false, revoked, lastError); }
                } else if ("event".equals(type) && "force-disconnect".equals(m.optString("event", ""))) {
                    String reason = m.optString("reason", "");
                    boolean terminal = "revoked".equals(reason) || "keys_rotated".equals(reason) || "account_deleted".equals(reason) || "unauthorized".equals(reason);
                    if (terminal) { revoked = true; lastError = "unauthorized".equals(reason) ? "unauthorized" : "revoked"; listener.onState(false, revoked, lastError); }
                    else { lastError = ""; listener.onState(false, revoked, ""); }
                    try { if (socket != null) socket.close(); } catch (Exception ignored) {}
                }
            } catch (Exception ignored) {}
        }

        private void sendFrame(int opcode, byte[] payload) throws IOException {
            synchronized (sendLock) {
                OutputStream out = output;
                if (out == null) throw new IOException("offline");
                ByteArrayOutputStream frame = new ByteArrayOutputStream(payload.length + 14);
                frame.write(0x80 | opcode);
                int len = payload.length;
                if (len < 126) frame.write(0x80 | len);
                else if (len < 65536) { frame.write(0x80 | 126); frame.write((len >>> 8) & 0xFF); frame.write(len & 0xFF); }
                else { frame.write(0x80 | 127); for (int i = 7; i >= 0; i--) frame.write((int) ((((long) len) >>> (8 * i)) & 0xFF)); }
                byte[] mask = new byte[4]; random.nextBytes(mask); frame.write(mask, 0, 4);
                byte[] masked = new byte[len];
                for (int i = 0; i < len; i++) masked[i] = (byte) (payload[i] ^ mask[i & 3]);
                frame.write(masked, 0, masked.length);
                out.write(frame.toByteArray()); out.flush();
            }
        }

        /** Sends an opaque payload; returns true when stored or delivered. Throws RelayException when offline/rejected. */
        boolean send(String to, String payloadBase64, boolean store) throws RelayException {
            if (!connected) throw new RelayException("relay_offline");
            String id = FluxE2ee.newId();
            CountDownLatch latch = new CountDownLatch(1); acks.put(id, latch);
            try {
                JSONObject frame = new JSONObject();
                frame.put("type", "send").put("id", id).put("to", to).put("payload", payloadBase64).put("store", store);
                sendFrame(1, frame.toString().getBytes(StandardCharsets.UTF_8));
                if (!latch.await(10, TimeUnit.SECONDS)) { acks.remove(id); throw new RelayException("relay_timeout"); }
                String err = ackErrors.remove(id); ackDelivered.remove(id); ackStored.remove(id);
                if (err != null) throw new RelayException(err);
                return true;
            } catch (RelayException e) { throw e; }
            catch (Exception e) { acks.remove(id); throw new RelayException("relay_offline"); }
        }

        void recv(String messageId) { try { JSONObject f = new JSONObject(); f.put("type", "recv").put("id", messageId); sendFrame(1, f.toString().getBytes(StandardCharsets.UTF_8)); } catch (Exception ignored) {} }
        void ping() { try { JSONObject f = new JSONObject(); f.put("type", "ping").put("ts", System.currentTimeMillis()); sendFrame(1, f.toString().getBytes(StandardCharsets.UTF_8)); } catch (Exception ignored) {} }
    }
}
