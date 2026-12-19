package com.termux.app;

import android.content.Context;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * FluxShell Remote client (Android viewer → Desktop host): E2EE "remote" envelopes over pinned-TLS LAN
 * (batched long-poll, same wire format as the Desktop viewer) or via the Relay device channel, with AUTO fallback.
 */
final class FluxRemoteClient {
    interface Listener {
        void onState(String state, String transport, String message); // connecting | waiting | active | switched
        void onMessage(JSONObject payload);
        void onClosed(String reason);
    }

    static final int LAN_PORT = 47824;
    private static final AtomicInteger SESSIONS = new AtomicInteger();

    private final Context app;
    private final JSONObject device;
    private final String deviceId;
    private final String sessionId = FluxE2ee.newId();
    private final String[] caps;
    private final boolean wantViewOnly;
    private final ConcurrentLinkedQueue<JSONObject> outbox = new ConcurrentLinkedQueue<>();
    private final int instance = SESSIONS.incrementAndGet();
    private FluxSyncV2.RemoteSink sink;
    private Listener listener;
    private Thread thread;
    private volatile boolean closed;
    private volatile boolean connected;
    private volatile String transport = "";
    private volatile String state = "connecting";
    private volatile String lastError = "";
    private volatile long bytesSent, bytesReceived, frames, latencyMs, lastFrameAt;
    private volatile JSONObject cachedTarget;

    FluxRemoteClient(Context context, JSONObject device, String[] caps, boolean viewOnly) {
        this.app = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        JSONObject copy;
        try { copy = new JSONObject(device.toString()); } catch (Exception e) { copy = device; }
        this.device = copy;
        this.deviceId = this.device.optString("id", "");
        this.caps = caps;
        this.wantViewOnly = viewOnly;
    }

    String sessionId() { return sessionId; }
    String transport() { return transport; }
    String state() { return state; }
    String lastError() { return lastError; }
    long bytesSent() { return bytesSent; }
    long bytesReceived() { return bytesReceived; }
    long frames() { return frames; }
    long latencyMs() { return latencyMs; }
    int pendingCount() { return outbox.size(); }
    boolean isActive() { return connected && !closed; }

    private JSONObject buildHello() {
        JSONObject hello = new JSONObject();
        try {
            hello.put("t", "hello").put("sessionId", sessionId).put("deviceName", FluxSyncV2.localDeviceName(app)).put("appVersion", FluxSyncV2.appVersion(app))
                .put("caps", new JSONArray(java.util.Arrays.asList(caps))).put("viewOnly", wantViewOnly);
        } catch (Exception ignored) {}
        return hello;
    }

    void start(Listener l) {
        this.listener = l;
        outbox.add(buildHello());
        String mode = FluxSyncV2.remoteMode(app);
        boolean lanAvailable = !device.optString("lanHost", "").isEmpty();
        boolean relayAvailable = FluxSyncV2.relaySignedIn(app);
        if ("lan".equals(mode) || ("auto".equals(mode) && (lanAvailable || !relayAvailable)) || (!lanAvailable && !relayAvailable)) transport = "lan";
        else transport = "relay";
        FluxRemoteUi.diag(app, "start mode=" + mode + " transport=" + transport + ("lan".equals(transport) ? " target=" + device.optString("lanHost", "") + ":" + remotePort(device) : ""));
        sink = new FluxSyncV2.RemoteSink() {
            @Override public void onRemoteEnvelope(String fromRelayId, String envJson, String messageId) { handleIncoming(envJson); }
        };
        FluxSyncV2.setRemoteSink(sink);
        thread = new Thread(this::run, "flux-remote-" + instance);
        thread.setDaemon(true);
        thread.start();
    }

    void send(JSONObject payload) {
        if (closed) return;
        try { if (!payload.has("sessionId")) payload.put("sessionId", sessionId); } catch (Exception ignored) {}
        if (outbox.size() < 300) outbox.add(payload);
        if ("relay".equals(transport)) { try { FluxRelayV2.Channel ch = FluxSyncV2.relayChannel(); if (ch != null && ch.isConnected()) ch.ping(); } catch (Exception ignored) {} }
    }

    private boolean relayAvailable() {
        if (!FluxSyncV2.relaySignedIn(app)) return false;
        String mode = FluxSyncV2.remoteMode(app);
        if ("lan".equals(mode)) return false;
        if ("auto".equals(mode)) return true; // AUTO falls back to the user-configured Relay only (official cloud requires an explicitly chosen mode)
        return true;
    }

    private void run() {
        int relayWait = 0;
        while (!closed) {
            try {
                if ("lan".equals(transport)) {
                    if (!lanPoll()) {
                        if (closed) break;
                        lanFailures++;
                        boolean switched = false;
                        if (lanFailures >= 2 && relayAvailable()) {
                            transport = "relay"; relayWait = 0;
                            if (!connected) outbox.add(buildHello()); // the LAN hello may have been consumed by a failed poll
                            lastError = "";
                            emitState("switched", "relay", "LAN недоступен — переключение на Relay");
                            FluxSyncV2.ensureChannel(app);
                            switched = true;
                        }
                        if (!switched) {
                            if (lanFailures >= 8 || "untrusted_device".equals(lastError) || "pin_mismatch".equals(lastError)) {
                                closeInternal(lastError.isEmpty() ? "lan_unreachable" : lastError);
                                break;
                            }
                            sleep(220);
                        }
                    } else lanFailures = 0;
                } else if ("relay".equals(transport)) {
                    if (!relayPump()) {
                        relayWait++;
                        if (relayWait >= 80) { closeInternal(lastError.isEmpty() ? "relay_offline" : lastError); break; }
                        sleep(100);
                    } else relayWait = 0;
                } else { closeInternal("no_transport"); break; }
            } catch (InterruptedException e) { break; }
            catch (Throwable t) { lastError = "internal_error"; lanFailures++; if (lanFailures > 12) { closeInternal("internal_error"); break; } try { sleep(150); } catch (InterruptedException e) { break; } }
        }
    }

    private int lanFailures = 0;
    private void sleep(long ms) throws InterruptedException { Thread.sleep(ms); }

    /** FluxShell Remote LAN port of the peer: advertised as remotePort at pairing; 47824 for devices paired with older builds. Never the sync port 47823. */
    static int remotePort(JSONObject device) {
        int p = device.optInt("remotePort", LAN_PORT);
        return p > 0 && p <= 65535 ? p : LAN_PORT;
    }

    private void emitState(String newState, String tr, String message) {
        state = newState; transport = tr;
        Listener l = listener; if (l != null) { try { l.onState(newState, tr, message == null ? "" : message); } catch (Throwable ignored) {} }
    }

    private List<JSONObject> drainSealed() throws Exception {
        List<JSONObject> envs = new ArrayList<>();
        JSONObject p;
        while ((p = outbox.poll()) != null) {
            FlowSeal:
            try {
                p.put("sessionId", sessionId);
                FluxE2ee.Envelope env = FluxSyncV2.identity(app).seal(deviceId, device.optString("kexPub", ""), FluxE2ee.REMOTE, FluxSyncJson.utf8(p.toString()), FluxSyncV2.nextRemoteSeq(app));
                String json = env.toJson();
                bytesSent += json.length();
                envs.add(new JSONObject(json));
            } catch (Exception ignored) {}
        }
        return envs;
    }

    private boolean lanPoll() {
        String host = device.optString("lanHost", "");
        if (host.isEmpty()) { lastError = "lan_not_configured"; return false; }
        try {
            List<JSONObject> envs = drainSealed();
            if (envs.isEmpty()) {
                // The Desktop host identifies the peer from at least one envelope per poll: send a lightweight ping.
                JSONObject ping = new JSONObject();
                ping.put("t", "ping").put("ts", System.currentTimeMillis()).put("sessionId", sessionId);
                FluxE2ee.Envelope env = FluxSyncV2.identity(app).seal(deviceId, device.optString("kexPub", ""), FluxE2ee.REMOTE, FluxSyncJson.utf8(ping.toString()), FluxSyncV2.nextRemoteSeq(app));
                bytesSent += env.toJson().length();
                envs.add(new JSONObject(env.toJson()));
            }
            JSONObject req = new JSONObject();
            req.put("op", "remote").put("envelopes", new JSONArray(envs));
            long start = SystemClock.elapsedRealtime();
            String response = FluxE2ee.tlsExchange(host, remotePort(device), device.optString("signPub", ""), req.toString(), connected ? 8000 : 180000, 5000);
            latencyMs = SystemClock.elapsedRealtime() - start;
            JSONObject root = new JSONObject(response);
            if (!root.optBoolean("ok", false)) {
                lastError = root.optString("error", "lan_error");
                FluxRemoteUi.diag(app, "LAN :" + remotePort(device) + " error=" + lastError);
                if ("untrusted_device".equals(lastError)) { emitState("error", "lan", lastError); return false; }
                return false;
            }
            JSONArray replies = root.optJSONArray("envelopes");
            if (replies != null) for (int i = 0; i < replies.length(); i++) {
                JSONObject envObj = replies.optJSONObject(i);
                if (envObj != null) handleIncoming(envObj.toString());
            }
            sleep(45);
            return true;
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); return false; }
        catch (FluxE2ee.V2Exception e) { lastError = e.code; FluxRemoteUi.diag(app, "LAN :" + remotePort(device) + " " + e.code); return false; }
        catch (Exception e) { if (lastError.isEmpty()) lastError = "lan_unreachable"; FluxRemoteUi.diag(app, "LAN :" + remotePort(device) + " " + lastError); return false; }
    }

    private boolean relayPump() {
        FluxRelayV2.Channel ch = FluxSyncV2.relayChannel();
        if (ch == null || !ch.isConnected()) { if (lastError.isEmpty()) lastError = "relay_offline"; return false; }
        String target = cachedTarget == null ? "" : cachedTarget.optString("relayDeviceId", "");
        if (target.isEmpty()) {
            try {
                JSONObject dev = FluxSyncV2.getDevice(app, deviceId);
                if (dev != null) { cachedTarget = dev; target = FluxSyncV2.resolveRelayTarget(app, dev); }
            } catch (Exception ignored) {}
        }
        if (target.isEmpty()) { lastError = "peer_not_registered_on_relay"; return false; }
        lastError = "";
        try {
            JSONObject p;
            boolean any = false;
            while ((p = outbox.poll()) != null) {
                any = true;
                p.put("sessionId", sessionId);
                FluxE2ee.Envelope env = FluxSyncV2.identity(app).seal(deviceId, device.optString("kexPub", ""), FluxE2ee.REMOTE, FluxSyncJson.utf8(p.toString()), FluxSyncV2.nextRemoteSeq(app));
                String envJson = env.toJson();
                try {
                    if (!ch.send(target, FluxSyncCrypto.base64(FluxSyncJson.utf8(envJson)), false)) break;
                    bytesSent += envJson.length();
                } catch (FluxRelayV2.RelayException e) { lastError = e.code; if (!connected) outbox.add(p); return false; }
            }
            sleep(30);
            return true;
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); return false; }
        catch (Exception e) { lastError = "relay_error"; return false; }
    }

    private void handleIncoming(String envJson) {
        if (closed) return;
        try {
            FluxE2ee.Envelope env = FluxE2ee.Envelope.fromJson(envJson);
            if (env == null || env.v != 2 || !FluxE2ee.REMOTE.equals(env.purpose) || !env.to.equals(FluxSyncV2.identity(app).deviceId) || !env.from.equals(deviceId)) return;
            byte[] plain;
            try { plain = FluxE2ee.openRaw(FluxSyncV2.identity(app).kexPrivate, FluxSyncV2.identity(app).deviceId, env, device.optString("signPub", ""), FluxE2ee.REMOTE, System.currentTimeMillis(), FluxE2ee.INTERACTIVE_MAX_AGE_MS); }
            catch (FluxE2ee.V2Exception e) { return; }
            if (!FluxSyncV2.acceptRemoteReplay(app, env.from, env.seq, env.id)) return;
            bytesReceived += envJson.length();
            JSONObject payload = new JSONObject(FluxSyncJson.fromUtf8(plain));
            String sid = payload.optString("sessionId", sessionId);
            String t = payload.optString("t", "");
            if (!sid.equals(sessionId) && !"end".equals(t) && !"auth-result".equals(t)) return;
            if ("auth-result".equals(t)) {
                if (!payload.optBoolean("ok", false)) {
                    String err = payload.optString("error", "denied");
                    lastError = err; FluxRemoteUi.diag(app, "auth-result error=" + err + " (" + transport + ")"); emitState("error", transport, err);
                    Listener l = listener; if (l != null) l.onMessage(payload);
                    closeInternal(err);
                    return;
                }
                connected = true; state = "active";
                FluxRemoteUi.diag(app, "auth-result ok (" + transport + ", granted=" + payload.optJSONArray("granted") + ")");
                emitState("active", transport, "");
            } else if ("frame".equals(t)) {
                frames++;
                lastFrameAt = SystemClock.elapsedRealtime();
            }
            Listener l = listener;
            if (l != null) { try { l.onMessage(payload); } catch (Throwable ignored) {} }
            if ("end".equals(t)) closeInternal(payload.optString("reason", "ended"));
        } catch (Exception ignored) { /* malformed envelopes never crash the viewer */ }
    }

    /** Best-effort disconnect notification + stop. Non-blocking: safe to call from the UI thread. */
    void disconnect() {
        if (closed) return;
        closed = true; connected = false; state = "closed";
        FluxRemoteUi.diag(app, "closed_by_user (" + transport + ")");
        FluxSyncV2.RemoteSink s = sink; if (s != null) { FluxSyncV2.clearRemoteSink(s); sink = null; }
        final String byeTransport = transport;
        final JSONObject bye = new JSONObject();
        try { bye.put("t", "disconnect").put("sessionId", sessionId); } catch (Exception ignored) {}
        Thread t = new Thread(() -> {
            try {
                FluxE2ee.Envelope env = FluxSyncV2.identity(app).seal(deviceId, device.optString("kexPub", ""), FluxE2ee.REMOTE, FluxSyncJson.utf8(bye.toString()), FluxSyncV2.nextRemoteSeq(app));
                if ("lan".equals(byeTransport) && !device.optString("lanHost", "").isEmpty()) {
                    JSONObject req = new JSONObject();
                    req.put("op", "remote").put("envelopes", new JSONArray().put(new JSONObject(env.toJson())));
                    FluxE2ee.tlsExchange(device.optString("lanHost", ""), remotePort(device), device.optString("signPub", ""), req.toString(), 1500);
                } else if ("relay".equals(byeTransport)) {
                    FluxRelayV2.Channel ch = FluxSyncV2.relayChannel();
                    JSONObject dev = FluxSyncV2.getDevice(app, deviceId);
                    if (ch != null && ch.isConnected() && dev != null) {
                        String target = FluxSyncV2.resolveRelayTarget(app, dev);
                        if (!target.isEmpty()) ch.send(target, FluxSyncCrypto.base64(FluxSyncJson.utf8(env.toJson())), false);
                    }
                }
            } catch (Throwable ignored) {}
        }, "flux-remote-bye");
        t.setDaemon(true); t.start();
        Listener l = listener;
        if (l != null) { try { l.onClosed("closed_by_user"); } catch (Throwable ignored) {} }
    }

    private void closeInternal(String reason) {
        if (closed) { return; }
        closed = true; connected = false; state = "closed";
        if (!"closed_by_user".equals(reason)) FluxRemoteUi.diag(app, "closed: " + reason + " (" + transport + ")");
        FluxSyncV2.RemoteSink s = sink; if (s != null) { FluxSyncV2.clearRemoteSink(s); sink = null; }
        Listener l = listener;
        if (l != null) { try { l.onClosed(reason); } catch (Throwable ignored) {} }
    }
}
