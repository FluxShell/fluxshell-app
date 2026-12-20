package com.termux.app;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.net.Socket;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;

/**
 * FluxShell Sync 2.0 on Android: E2EE items (profiles, settings, opt-in passwords), tombstones, conflicts and
 * mass-deletion guard, LAN (TLS v2 pairing/sync) and Relay transports with AUTO fallback.
 * Wire-compatible with FluxShell Desktop Services/Sync2.cs + V2Engine.cs.
 */
final class FluxSyncV2 {
    private FluxSyncV2() {}

    static final String PREFS = "flux_sync_v2";
    static final int LAN_PORT = 47823;
    static final long CONCURRENT_WINDOW_MS = 10 * 60 * 1000L, TOMBSTONE_RETENTION_MS = 30L * 24 * 3600 * 1000L;
    static final String CAT_PROFILES = "profiles", CAT_SETTINGS = "settings", CAT_SECRETS = "secrets";

    private static volatile int runningPort = 0;
    private static SSLServerSocket serverSocket;
    private static Thread serverThread;
    private static volatile boolean serverRunning = false;
    private static FluxE2ee.Identity cachedIdentity;
    private static FluxRelayV2.Channel channel;
    private static volatile boolean channelStarted = false;
    private static final Map<String, Object[]> pendingAcks = new ConcurrentHashMap<>(); // requestId -> {CountDownLatch, FeedbackHolder}
    private static final Map<String, TransportStat> stats = new ConcurrentHashMap<>();
    private static FluxE2ee.ReplayGuard replay;
    private static FluxE2ee.SequenceStore sequences;

    static final class TransportStat {
        String transport = "—", state = "idle", summary = "";
        int latencyMs = 0; long bytesSent = 0, bytesReceived = 0, lastAt = 0;
    }
    static final class SyncResult {
        boolean ok; String transport = "", summary = "", error = ""; int conflicts = 0; boolean needsAttention = false;
    }
    static final class RelayResult {
        boolean ok, mfaRequired; String ticket = "", error = "";
    }

    // ---------- preferences helpers ----------
    static SharedPreferences prefs(Context c) { return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }
    static JSONObject state(Context c) { try { return new JSONObject(prefs(c).getString("state", "{}")); } catch (Exception e) { return new JSONObject(); } }
    static void saveState(Context c, JSONObject s) { prefs(c).edit().putString("state", s.toString()).apply(); }

    static String localDeviceName(Context c) { return FluxSyncStore.deviceName(c); }
    static String appVersion(Context c) {
        try { return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName; } catch (Exception e) { return "0.1.0-alpha.4.5.0"; }
    }

    static synchronized FluxE2ee.Identity identity(Context c) throws Exception {
        if (cachedIdentity != null) return cachedIdentity;
        cachedIdentity = FluxE2ee.loadOrCreate(c, FluxSyncStore.deviceId(c), localDeviceName(c));
        File dir = new File(c.getFilesDir(), "sync-v2"); dir.mkdirs();
        if (replay == null) replay = new FluxE2ee.ReplayGuard(new File(dir, "replay.txt"));
        if (sequences == null) sequences = new FluxE2ee.SequenceStore(new File(dir, "seq.txt"));
        return cachedIdentity;
    }

    static synchronized void resetForTests() { cachedIdentity = null; replay = null; sequences = null; channel = null; channelStarted = false; pendingAcks.clear(); stats.clear(); }

    // ---------- categories ----------
    static List<String> categories(JSONObject st) {
        List<String> list = new ArrayList<>();
        JSONArray arr = st.optJSONArray("categories");
        boolean secrets = st.optBoolean("secretsOptIn", false);
        if (arr != null) for (int i = 0; i < arr.length(); i++) {
            String c = arr.optString(i, "");
            if (CAT_PROFILES.equals(c) || CAT_SETTINGS.equals(c)) { if (!list.contains(c)) list.add(c); }
            else if (CAT_SECRETS.equals(c) && secrets) { if (!list.contains(c)) list.add(c); }
        }
        if (list.isEmpty()) { list.add(CAT_PROFILES); list.add(CAT_SETTINGS); }
        return list;
    }

    // ---------- pairing ----------
    static synchronized String rotatePairingCode(Context c) {
        JSONObject st = state(c);
        String code = String.format(java.util.Locale.ROOT, "%06d", new SecureRandom().nextInt(1000000));
        try { st.put("pairCode", code).put("pairExpires", System.currentTimeMillis() + 5 * 60 * 1000L).put("pairAttempts", 0); } catch (Exception ignored) {}
        saveState(c, st);
        return code;
    }
    static synchronized String pairingCode(Context c) {
        JSONObject st = state(c);
        if (st.optLong("pairExpires", 0) < System.currentTimeMillis() || st.optString("pairCode", "").length() != 6) return rotatePairingCode(c);
        return st.optString("pairCode", "");
    }
    static long pairingExpires(Context c) { pairingCode(c); return state(c).optLong("pairExpires", 0); }

    static JSONArray pendingPairings(Context c) { return state(c).optJSONArray("pairRequests") == null ? new JSONArray() : state(c).optJSONArray("pairRequests"); }

    static synchronized boolean approvePending(Context c, String deviceId, boolean approve) {
        JSONObject st = state(c);
        JSONArray arr = st.optJSONArray("pairRequests"); if (arr == null) return false;
        try {
            java.util.List<Integer> matches = new java.util.ArrayList<>();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject p = arr.optJSONObject(i);
                if (p != null && deviceId.equals(p.optString("deviceId", ""))) matches.add(i);
            }
            if (matches.isEmpty()) return false;
            // newest request = the one with the greatest createdAt (fallback: expires)
            int best = matches.get(0); long bestTime = -1;
            for (int idx : matches) { JSONObject p = arr.optJSONObject(idx); long t = p.optLong("createdAt", p.optLong("expires", 0)); if (t >= bestTime) { bestTime = t; best = idx; } }
            if (!approve) { for (int i = matches.size() - 1; i >= 0; i--) arr.remove((int) matches.get(i)); saveState(c, st); return true; }
            JSONObject newest = arr.optJSONObject(best);
            for (int i = matches.size() - 1; i >= 0; i--) { int idx = matches.get(i); if (idx != best) arr.remove(idx); }
            if (newest != null) newest.put("confirmed", true);
            saveState(c, st); return true;
        } catch (Exception ignored) {}
        return false;
    }

    static String qrPayload(Context c) throws Exception {
        FluxE2ee.Identity id = identity(c);
        return "fluxshell://pair?v=2&h=" + java.net.URLEncoder.encode(FluxSyncRuntime.localHostAddress(), "UTF-8") + "&p=" + (runningPort > 0 ? runningPort : LAN_PORT)
            + "&c=" + pairingCode(c) + "&f=" + id.fingerprint;
    }

    // ---------- LAN server ----------
    static synchronized int startServer(Context c) throws Exception {
        if (serverRunning) return runningPort;
        FluxE2ee.Identity id = identity(c);
        javax.net.ssl.SSLContext ctx = FluxSyncTls.serverContext(id.tlsIdentity());
        SSLServerSocket ss;
        try { ss = (SSLServerSocket) ctx.getServerSocketFactory().createServerSocket(LAN_PORT); }
        catch (Exception e) { ss = (SSLServerSocket) ctx.getServerSocketFactory().createServerSocket(0); }
        enforceTls(ss);
        final SSLServerSocket server = ss;
        serverSocket = ss; runningPort = ss.getLocalPort(); serverRunning = true;
        final Context app = c.getApplicationContext();
        serverThread = new Thread(() -> {
            while (serverRunning) {
                try {
                    Socket socket = server.accept();
                    Thread worker = new Thread(() -> handleConnection(app, socket), "flux-v2-lan"); worker.setDaemon(true); worker.start();
                } catch (Exception e) { if (!serverRunning) break; }
            }
        }, "flux-v2-accept");
        serverThread.setDaemon(true); serverThread.start();
        return runningPort;
    }
    private static void enforceTls(SSLSocket ssl) {
        List<String> p = new ArrayList<>();
        for (String x : ssl.getSupportedProtocols()) if ("TLSv1.3".equals(x) || "TLSv1.2".equals(x)) p.add(x);
        ssl.setEnabledProtocols(p.toArray(new String[0]));
    }
    private static void enforceTls(SSLServerSocket ssl) {
        List<String> p = new ArrayList<>();
        for (String x : ssl.getSupportedProtocols()) if ("TLSv1.3".equals(x) || "TLSv1.2".equals(x)) p.add(x);
        ssl.setEnabledProtocols(p.toArray(new String[0]));
    }

    static synchronized void stopServer() {
        serverRunning = false;
        try { if (serverSocket != null) serverSocket.close(); } catch (Exception ignored) {}
        serverSocket = null; runningPort = 0;
    }
    static int runningPort() { return runningPort; }

    private static void handleConnection(Context c, Socket socket) {
        try (Socket s = socket) {
            enforceTls((SSLSocket) s);
            ((SSLSocket) s).startHandshake();
            String line = FluxSyncTls.readLine(s.getInputStream(), 4 * 1024 * 1024);
            if (line == null) return;
            String remote = s.getInetAddress() == null ? "" : s.getInetAddress().getHostAddress();
            String response = handleRequest(c, line, remote);
            FluxSyncTls.writeLine(s.getOutputStream(), response);
            try { s.shutdownOutput(); } catch (Exception ignored) {}
        } catch (Exception ignored) {}
    }

    static String handleRequest(Context c, String json, String remoteHost) {
        try {
            JSONObject root = new JSONObject(json);
            String op = root.optString("op", "");
            if ("ping".equals(op)) { JSONObject r = new JSONObject(); r.put("ok", true).put("serverTs", System.currentTimeMillis()).put("protocol", 2); return r.toString(); }
            if ("pair-v2-hello".equals(op)) return handlePairHello(c, root, remoteHost).toString();
            if ("pair-v2-confirm".equals(op)) return handlePairConfirm(c, root).toString();
            if ("envelope".equals(op)) {
                JSONObject env = root.optJSONObject("envelope");
                if (env == null) return error("bad_envelope");
                ProcessResult pr = processEnvelope(c, env, false, null);
                if (!pr.ok) return error(pr.error);
                JSONObject r = new JSONObject(); r.put("ok", true);
                r.put("envelope", pr.replyEnvelope == null ? JSONObject.NULL : new JSONObject(pr.replyEnvelope));
                r.put("requestId", pr.requestId);
                return r.toString();
            }
            return error("unknown_operation");
        } catch (Exception e) { return error("internal_error"); }
    }

    static JSONObject errObj(String code) { JSONObject o = new JSONObject(); try { o.put("ok", false).put("error", code); } catch (Exception ignored) {} return o; }
    static String error(String code) { try { return new JSONObject().put("ok", false).put("error", code).toString(); } catch (Exception e) { return "{\"ok\":false,\"error\":\"internal_error\"}"; } }

    static boolean importablePublicKey(String spki) {
        try { if (spki == null || spki.length() < 80 || spki.length() > 400) return false; byte[] d = FluxE2ee.unb64(spki); if (d.length < 80 || d.length > 200) return false; FluxE2ee.publicFromSpki(spki); return true; }
        catch (Exception e) { return false; }
    }

    static synchronized JSONObject handlePairHello(Context c, JSONObject root, String remoteHost) {
        try {
            if (root.optInt("v", 0) != 2) return new JSONObject().put("ok", false).put("error", "unsupported_version");
            String code = root.optString("code", ""), deviceId = root.optString("deviceId", ""), name = root.optString("deviceName", "").trim();
            String signPub = root.optString("signPub", ""), kexPub = root.optString("kexPub", ""), nonce = root.optString("nonce", ""), sig = root.optString("sig", "");
            FluxE2ee.Identity id = identity(c);
            signPub = FluxE2ee.canonicalSpkiB64(signPub); kexPub = FluxE2ee.canonicalSpkiB64(kexPub);
            if (!FluxE2ee.isLowerHex(deviceId, 32) || deviceId.equals(id.deviceId)) return new JSONObject().put("ok", false).put("error", "bad_device_id");
            if (name.isEmpty() || name.length() > 64 || nonce.length() < 16 || nonce.length() > 64) return new JSONObject().put("ok", false).put("error", "bad_request");
            if (!importablePublicKey(signPub) || !importablePublicKey(kexPub)) return new JSONObject().put("ok", false).put("error", "bad_public_key");
            JSONObject st = state(c);
            long now = System.currentTimeMillis();
            if (st.optLong("pairExpires", 0L) < now) { rotatePairingCode(c); st = state(c); return new JSONObject().put("ok", false).put("error", "code_expired"); }
            int attempts = st.optInt("pairAttempts", 0);
            if (attempts >= 5) { rotatePairingCode(c); return new JSONObject().put("ok", false).put("error", "too_many_attempts"); }
            if (!code.equals(st.optString("pairCode", ""))) { st.put("pairAttempts", attempts + 1); saveState(c, st); return new JSONObject().put("ok", false).put("error", "invalid_code"); }
            if (!FluxE2ee.verify(signPub, FluxE2ee.pairHelloCanonical(code, deviceId, signPub, kexPub, nonce), sig)) return new JSONObject().put("ok", false).put("error", "bad_signature");
            JSONObject existing = findDevice(st, deviceId);
            if (existing != null && (!signPub.equals(existing.optString("signPub", "")) || !kexPub.equals(existing.optString("kexPub", "")))) return new JSONObject().put("ok", false).put("error", "device_id_conflict");
            String fp = FluxE2ee.fingerprint(deviceId, signPub, kexPub);
            String ownSign = FluxE2ee.canonicalSpkiB64(id.signSpkiB64), ownKex = FluxE2ee.canonicalSpkiB64(id.kexSpkiB64);
            String sas = FluxE2ee.computeSas(code, deviceId, signPub, kexPub, id.deviceId, ownSign, ownKex);
            int lanPort = root.optInt("lanPort", LAN_PORT); if (lanPort < 1 || lanPort > 65535) lanPort = LAN_PORT;
            int remotePort = root.optInt("remotePort", 47824); if (remotePort < 1 || remotePort > 65535) remotePort = 47824;
            JSONArray arr = st.optJSONArray("pairRequests"); if (arr == null) arr = new JSONArray();
            JSONArray next = new JSONArray();
            // only one active request per device: a repeated hello replaces the stale request
            for (int i = 0; i < arr.length(); i++) { JSONObject p = arr.optJSONObject(i); if (p != null && !deviceId.equals(p.optString("deviceId", "")) && p.optLong("expires", 0) > now) next.put(p); }
            String pairId = FluxE2ee.newId();
            JSONObject pending = new JSONObject();
            pending.put("pid", pairId).put("createdAt", now).put("code", code).put("deviceId", deviceId).put("deviceName", name).put("platform", root.optString("platform", "")).put("appVersion", root.optString("appVersion", ""))
                .put("signPub", signPub).put("kexPub", kexPub).put("fingerprint", fp).put("sas", sas).put("host", remoteHost).put("lanPort", lanPort).put("remotePort", remotePort).put("expires", now + 5 * 60 * 1000L).put("confirmed", false);
            next.put(pending); st.put("pairRequests", next); saveState(c, st);
            String ackNonce = FluxE2ee.hex(FluxE2ee.randomBytes(16));
            String ackSig = id.sign(FluxE2ee.pairAckCanonical(code, deviceId, id.deviceId, ownSign, ownKex, ackNonce));
            JSONObject ack = new JSONObject();
            ack.put("ok", true).put("stage", "confirm").put("deviceId", id.deviceId).put("deviceName", localDeviceName(c)).put("appVersion", appVersion(c))
                .put("signPub", ownSign).put("kexPub", ownKex).put("nonce", ackNonce).put("sas", sas).put("lanPort", runningPort > 0 ? runningPort : LAN_PORT).put("remotePort", 0).put("pid", pairId).put("sig", ackSig);
            return ack;
        } catch (Exception e) { return new JSONObject(); }
    }

    static synchronized JSONObject handlePairConfirm(Context c, JSONObject root) {
        try {
            String code = root.optString("code", ""), initiatorId = root.optString("deviceId", ""), sas = root.optString("sas", ""), nonce = root.optString("nonce", ""), sig = root.optString("sig", ""), pid = root.optString("pid", "");
            FluxE2ee.Identity id = identity(c);
            JSONObject st = state(c);
            long now = System.currentTimeMillis();
            JSONArray arr = st.optJSONArray("pairRequests"); if (arr == null) return errObj("no_pending_request");
            int index = -1; JSONObject pending = null; long bestTime = -1;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject p = arr.optJSONObject(i); if (p == null) continue;
                if (!pid.isEmpty()) {
                    if (pid.equals(p.optString("pid", ""))) { pending = p; index = i; break; }
                } else if (initiatorId.equals(p.optString("deviceId", ""))) {
                    long t = p.optLong("createdAt", p.optLong("expires", 0));
                    if (t >= bestTime) { bestTime = t; pending = p; index = i; }
                }
            }
            if (pending == null || pending.optLong("expires", 0) < now || !initiatorId.equals(pending.optString("deviceId", ""))) return errObj("no_pending_request");
            String canonical = !pid.isEmpty()
                ? FluxE2ee.pairConfirmCanonicalV2(code, initiatorId, id.deviceId, sas, pid, nonce)
                : FluxE2ee.pairConfirmCanonical(code, initiatorId, id.deviceId, sas, nonce);
            if (!code.equals(pending.optString("code", "")) || !sas.equals(pending.optString("sas", ""))) return errObj("sas_mismatch");
            if (!FluxE2ee.verify(pending.optString("signPub", ""), canonical, sig)) return errObj("bad_signature");
            if (!pending.optBoolean("confirmed", false)) return errObj("awaiting_local_confirmation");
            JSONObject existing = findDevice(st, initiatorId);
            if (existing != null && (!pending.optString("signPub", "").equals(FluxE2ee.canonicalSpkiB64(existing.optString("signPub", ""))) || !pending.optString("kexPub", "").equals(FluxE2ee.canonicalSpkiB64(existing.optString("kexPub", ""))))) return errObj("device_id_conflict");
            JSONObject dev = new JSONObject();
            dev.put("id", initiatorId).put("name", pending.optString("deviceName", initiatorId)).put("signPub", pending.optString("signPub", "")).put("kexPub", pending.optString("kexPub", ""))
                .put("fingerprint", pending.optString("fingerprint", "")).put("platform", pending.optString("platform", "")).put("appVersion", pending.optString("appVersion", ""))
                .put("lanHost", pending.optString("host", "")).put("lanPort", pending.optInt("lanPort", LAN_PORT)).put("remotePort", pending.optInt("remotePort", 47824)).put("relayDeviceId", "").put("autoSync", true).put("trustedAt", now);
            JSONObject prev = findDevice(st, initiatorId);
            if (prev != null && !prev.optString("relayDeviceId", "").isEmpty()) dev.put("relayDeviceId", prev.optString("relayDeviceId", ""));
            upsertDevice(st, dev);
            arr.remove(index); st.put("pairRequests", arr);
            saveState(c, st);
            addHistory(c, dev.optString("name", initiatorId), "pair", "ok", "Привязано (E2EE v2)", "lan", 0);
            rotatePairingCode(c);
            return new JSONObject().put("ok", true).put("trusted", true);
        } catch (Exception e) { return errObj("internal_error"); }
    }

    // ---------- pairing initiator ----------
    static JSONObject beginPair(Context c, String host, int port, String code, String expectedFingerprint) throws Exception {
        if (code == null || !code.matches("\\d{6}")) throw new FluxE2ee.V2Exception("bad_code");
        FluxE2ee.Identity id = identity(c);
        String ownSign = FluxE2ee.canonicalSpkiB64(id.signSpkiB64), ownKex = FluxE2ee.canonicalSpkiB64(id.kexSpkiB64);
        String nonce = FluxE2ee.hex(FluxE2ee.randomBytes(16));
        String sig = id.sign(FluxE2ee.pairHelloCanonical(code, id.deviceId, ownSign, ownKex, nonce));
        JSONObject req = new JSONObject();
        req.put("op", "pair-v2-hello").put("v", 2).put("deviceId", id.deviceId).put("deviceName", localDeviceName(c)).put("platform", "android").put("appVersion", appVersion(c))
            .put("signPub", ownSign).put("kexPub", ownKex).put("code", code).put("nonce", nonce).put("lanPort", runningPort > 0 ? runningPort : LAN_PORT).put("sig", sig);
        String response = FluxE2ee.tlsExchange(host, port, null, req.toString(), 10000);
        JSONObject root = new JSONObject(response);
        if (!root.optBoolean("ok", false)) throw new FluxE2ee.V2Exception(root.optString("error", "pair_failed"));
        if (!"confirm".equals(root.optString("stage", ""))) throw new FluxE2ee.V2Exception("bad_stage");
        String rid = root.optString("deviceId", ""), rSign = FluxE2ee.canonicalSpkiB64(root.optString("signPub", "")), rKex = FluxE2ee.canonicalSpkiB64(root.optString("kexPub", "")), rNonce = root.optString("nonce", ""), rSas = root.optString("sas", ""), rSig = root.optString("sig", "");
        if (!FluxE2ee.isLowerHex(rid, 32) || rid.equals(id.deviceId) || !importablePublicKey(rSign) || !importablePublicKey(rKex)) throw new FluxE2ee.V2Exception("bad_ack");
        if (!FluxE2ee.verify(rSign, FluxE2ee.pairAckCanonical(code, id.deviceId, rid, rSign, rKex, rNonce), rSig)) throw new FluxE2ee.V2Exception("bad_ack_signature");
        String fp = FluxE2ee.fingerprint(rid, rSign, rKex);
        if (expectedFingerprint != null && !expectedFingerprint.trim().isEmpty() && !fp.equals(FluxE2ee.normalizeFingerprint(expectedFingerprint))) throw new FluxE2ee.V2Exception("fingerprint_mismatch");
        String sas = FluxE2ee.computeSas(code, id.deviceId, ownSign, ownKex, rid, rSign, rKex);
        if (!java.security.MessageDigest.isEqual(FluxSyncJson.utf8(sas), FluxSyncJson.utf8(rSas))) throw new FluxE2ee.V2Exception("sas_mismatch");
        JSONObject attempt = new JSONObject();
        attempt.put("host", host).put("port", port).put("code", code).put("responderId", rid).put("responderName", root.optString("deviceName", rid)).put("signPub", rSign).put("kexPub", rKex)
            .put("fingerprint", fp).put("sas", sas).put("lanPort", root.optInt("lanPort", port)).put("remotePort", root.optInt("remotePort", 47824) > 0 ? root.optInt("remotePort", 47824) : 47824).put("appVersion", root.optString("appVersion", "FluxShell Desktop")).put("pid", root.optString("pid", ""));
        return attempt;
    }

    static JSONObject finishPair(Context c, JSONObject attempt) throws Exception { return finishPair(c, attempt, 120000L, 600L); }

    /**
     * Sends pair-v2-confirm and, while the second device's user has not yet confirmed locally, retries (fresh nonce/signature)
     * until the user confirms there or waitMs expires. Makes mutual confirmation order-independent.
     */
    static JSONObject finishPair(Context c, JSONObject attempt, long waitMs, long retryDelayMs) throws Exception {
        FluxE2ee.Identity id = identity(c);
        String code = attempt.getString("code"), rid = attempt.getString("responderId"), sas = attempt.getString("sas"), rSign = attempt.getString("signPub"), rKex = attempt.getString("kexPub"), pid = attempt.optString("pid", "");
        boolean hasPid = !pid.isEmpty();
        long deadline = System.currentTimeMillis() + Math.max(0L, waitMs);
        while (true) {
            String nonce = FluxE2ee.hex(FluxE2ee.randomBytes(16));
            String canonical = hasPid ? FluxE2ee.pairConfirmCanonicalV2(code, id.deviceId, rid, sas, pid, nonce) : FluxE2ee.pairConfirmCanonical(code, id.deviceId, rid, sas, nonce);
            String sig = id.sign(canonical);
            JSONObject req = new JSONObject();
            req.put("op", "pair-v2-confirm").put("deviceId", id.deviceId).put("code", code).put("sas", sas).put("nonce", nonce).put("sig", sig);
            if (hasPid) req.put("pid", pid);
            String response = FluxE2ee.tlsExchange(attempt.getString("host"), attempt.getInt("port"), rSign, req.toString(), 10000);
            JSONObject root = new JSONObject(response);
            if (root.optBoolean("ok", false) && root.optBoolean("trusted", false)) {
                JSONObject st = state(c);
                JSONObject dev = new JSONObject();
                dev.put("id", rid).put("name", attempt.optString("responderName", rid)).put("signPub", rSign).put("kexPub", rKex).put("fingerprint", attempt.optString("fingerprint", ""))
                    .put("platform", "windows").put("appVersion", attempt.optString("appVersion", "")).put("lanHost", attempt.getString("host")).put("lanPort", attempt.optInt("lanPort", attempt.getInt("port")))
                    .put("remotePort", attempt.optInt("remotePort", 47824) > 0 ? attempt.optInt("remotePort", 47824) : 47824)
                    .put("relayDeviceId", "").put("autoSync", true).put("trustedAt", System.currentTimeMillis());
                JSONObject existing = findDevice(st, rid);
                if (existing != null && !existing.optString("relayDeviceId", "").isEmpty()) dev.put("relayDeviceId", existing.optString("relayDeviceId", ""));
                upsertDevice(st, dev);
                addHistory(st, attempt.optString("responderName", rid), "pair", "ok", "Привязано (E2EE v2)", "lan", 0);
                saveState(c, st);
                return dev;
            }
            String err = root.optString("error", "pair_confirm_failed");
            if ("awaiting_local_confirmation".equals(err)) {
                if (System.currentTimeMillis() >= deadline) throw new FluxE2ee.V2Exception("remote_confirmation_timeout");
                try { Thread.sleep(Math.max(50L, retryDelayMs)); } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new FluxE2ee.V2Exception("cancelled"); }
                continue;
            }
            throw new FluxE2ee.V2Exception(err);
        }
    }

    static JSONObject findDevice(JSONObject st, String id) {
        JSONArray devices = st.optJSONArray("devices"); if (devices == null) return null;
        for (int i = 0; i < devices.length(); i++) { JSONObject d = devices.optJSONObject(i); if (d != null && id.equals(d.optString("id", ""))) return d; }
        return null;
    }
    static void upsertDevice(JSONObject st, JSONObject dev) throws Exception {
        JSONArray devices = st.optJSONArray("devices"); if (devices == null) devices = new JSONArray();
        JSONArray next = new JSONArray(); next.put(dev);
        for (int i = 0; i < devices.length(); i++) { JSONObject d = devices.optJSONObject(i); if (d != null && !dev.optString("id", "").equals(d.optString("id", ""))) next.put(d); }
        st.put("devices", next);
    }
    static JSONArray devices(Context c) { JSONArray a = state(c).optJSONArray("devices"); return a == null ? new JSONArray() : a; }
    static void removeDevice(Context c, String id) throws Exception { JSONObject st = state(c); JSONArray devices = st.optJSONArray("devices"); JSONArray next = new JSONArray(); if (devices != null) for (int i = 0; i < devices.length(); i++) { JSONObject d = devices.optJSONObject(i); if (d != null && !id.equals(d.optString("id", ""))) next.put(d); } st.put("devices", next); saveState(c, st); }
    static void setDeviceAutoSync(Context c, String id, boolean auto) throws Exception { JSONObject st = state(c); JSONObject d = findDevice(st, id); if (d != null) { d.put("autoSync", auto); saveState(c, st); } }
    static void addHistory(JSONObject st, String device, String direction, String status, String summary, String transport, int conflicts) {
        try {
            JSONArray h = st.optJSONArray("history"); if (h == null) h = new JSONArray();
            JSONArray next = new JSONArray();
            JSONObject e = new JSONObject(); e.put("time", System.currentTimeMillis()).put("device", device).put("direction", direction).put("status", status).put("summary", summary).put("transport", transport).put("conflicts", conflicts);
            next.put(e); for (int i = 0; i < h.length() && i < 99; i++) next.put(h.get(i));
            st.put("history", next);
        } catch (Exception ignored) {}
    }
    static void addHistory(Context c, String device, String direction, String status, String summary, String transport, int conflicts) { JSONObject st = state(c); addHistory(st, device, direction, status, summary, transport, conflicts); saveState(c, st); }
    static JSONArray history(Context c) { JSONArray h = state(c).optJSONArray("history"); return h == null ? new JSONArray() : h; }

    // ---------- items ----------
    static final class Item {
        String key = "", cat = "", data = "", updatedBy = ""; long updatedAt; boolean deleted;
        Item copy() { Item i = new Item(); i.key = key; i.cat = cat; i.data = data; i.updatedAt = updatedAt; i.updatedBy = updatedBy; i.deleted = deleted; return i; }
        JSONObject toJson() throws Exception { JSONObject o = new JSONObject(); o.put("key", key).put("cat", cat).put("data", deleted ? "" : data).put("updatedAt", updatedAt).put("updatedBy", updatedBy).put("deleted", deleted); return o; }
        static Item fromJson(JSONObject o) { if (o == null) return null; Item i = new Item(); i.key = o.optString("key", ""); i.cat = o.optString("cat", ""); i.data = o.optString("data", ""); i.updatedAt = o.optLong("updatedAt", 0); i.updatedBy = o.optString("updatedBy", ""); i.deleted = o.optBoolean("deleted", false); if (i.deleted) i.data = ""; return i; }
    }

    static boolean validItem(Item i) {
        if (i == null || i.key.length() < 3 || i.key.length() > 160 || i.data.length() > 64 * 1024 || i.updatedBy.length() > 64) return false;
        if (i.deleted && !i.data.isEmpty()) return false;
        if (CAT_PROFILES.equals(i.cat)) return i.key.matches("profile:[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
        if (CAT_SECRETS.equals(i.cat)) return i.key.matches("secret:profile:[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}:(password|passphrase)");
        if (CAT_SETTINGS.equals(i.cat)) return "settings:terminal".equals(i.key);
        return false;
    }

    static String q(String s) { return JSONObject.quote(s == null ? "" : s); }
    static String profileToDesktopJson(FluxSyncProfile p) {
        String jump = p.jumpProfileId == null || p.jumpProfileId.isEmpty() ? "null" : q(p.jumpProfileId);
        return "{\"Id\":" + q(p.id) + ",\"Name\":" + q(p.name) + ",\"Host\":" + q(p.host) + ",\"User\":" + q(p.user) + ",\"Port\":" + p.port + ",\"Key\":" + q(p.key)
            + ",\"Group\":" + q(p.group) + ",\"AuthMode\":" + q(p.authMode) + ",\"JumpProfileId\":" + jump + ",\"KeepAlive\":" + p.keepAlive + ",\"ConnectTimeout\":" + p.connectTimeout
            + ",\"ReconnectAttempts\":" + p.reconnectAttempts + ",\"PersistentTmux\":" + p.persistentTmux + ",\"TmuxSession\":" + q(p.tmuxSession)
            + ",\"EncryptedPassword\":\"\",\"EncryptedPassphrase\":\"\",\"Favorite\":" + p.favorite + ",\"UpdatedAt\":" + p.updatedAt + "}";
    }

    static FluxSyncProfile profileFromDesktopJson(String data) {
        try {
            JSONObject o = new JSONObject(data);
            String id = o.optString("Id", "");
            if (!FluxCodexHistoryIdentity.valid(id)) return null;
            FluxSyncProfile p = new FluxSyncProfile();
            p.id = id; p.name = o.optString("Name", ""); p.host = o.optString("Host", ""); p.user = o.optString("User", ""); p.port = o.optInt("Port", 22);
            p.key = ""; p.group = o.optString("Group", "");
            String auth = o.optString("AuthMode", "agent"); p.authMode = ("key".equals(auth) || "password".equals(auth) || "agent".equals(auth)) ? auth : "agent";
            p.jumpProfileId = o.isNull("JumpProfileId") ? null : o.optString("JumpProfileId", null);
            if (p.jumpProfileId != null && !FluxCodexHistoryIdentity.valid(p.jumpProfileId)) p.jumpProfileId = null;
            p.keepAlive = Math.max(5, Math.min(120, o.optInt("KeepAlive", 30))); p.connectTimeout = Math.max(3, Math.min(60, o.optInt("ConnectTimeout", 10)));
            p.reconnectAttempts = Math.max(0, Math.min(10, o.optInt("ReconnectAttempts", 3)));
            p.persistentTmux = o.optBoolean("PersistentTmux", false); p.tmuxSession = o.optString("TmuxSession", "");
            if (p.persistentTmux && !FluxSyncProfile.SESSION.matcher(p.tmuxSession).matches()) p.tmuxSession = FluxSyncProfile.defaultTmuxSession(p.name);
            p.favorite = o.optBoolean("Favorite", false); p.updatedAt = Math.max(0L, o.optLong("UpdatedAt", 0L));
            if (p.name.isEmpty() || p.host.isEmpty() || p.host.startsWith("-") || p.port < 1 || p.port > 65535) return null;
            return p;
        } catch (Exception e) { return null; }
    }

    /** Desktop SyncedSettings JSON (PascalCase, default System.Text.Json serialization). */
    static String settingsToDesktopJson(FluxSyncedSettings s) {
        return "{\"DefaultShell\":" + q(s.defaultShell) + ",\"FontSize\":" + s.fontSize + ",\"ConfirmDelete\":" + s.confirmDelete + ",\"UpdatedAt\":" + s.updatedAt + "}";
    }

    static Map<String, Item> buildLocalItems(Context c, FluxE2ee.Identity id, List<String> categories) {
        Map<String, Item> items = new LinkedHashMap<>();
        JSONObject st = state(c);
        long now = System.currentTimeMillis();
        if (categories.contains(CAT_PROFILES)) {
            FluxSyncPayload local = FluxSyncStore.loadLocalPayload(c);
            for (FluxSyncProfile p : local.profiles) {
                Item i = new Item(); i.key = "profile:" + p.id; i.cat = CAT_PROFILES; i.data = profileToDesktopJson(p); i.updatedAt = Math.max(1L, p.updatedAt); i.updatedBy = id.deviceId;
                items.put(i.key, i);
            }
            for (Map.Entry<String, Long> e : local.deletedProfiles.entrySet()) {
                if (!FluxCodexHistoryIdentity.valid(e.getKey())) continue;
                String key = "profile:" + e.getKey().toLowerCase(java.util.Locale.ROOT);
                if (items.containsKey(key)) continue;
                Item i = new Item(); i.key = key; i.cat = CAT_PROFILES; i.updatedAt = Math.max(1L, e.getValue()); i.updatedBy = id.deviceId; i.deleted = true; items.put(key, i);
            }
        }
        if (categories.contains(CAT_SETTINGS)) {
            Item i = new Item(); i.key = "settings:terminal"; i.cat = CAT_SETTINGS; i.data = settingsToDesktopJson(localSettings(c)); i.updatedAt = Math.max(1L, FluxSyncStore.settings(c).updatedAt); i.updatedBy = id.deviceId;
            items.put(i.key, i);
        }
        JSONObject tombstones = st.optJSONObject("tombstones");
        if (categories.contains(CAT_SECRETS)) {
            try {
                JSONArray raw = new JSONArray(c.getSharedPreferences("flux_ssh_profiles", Context.MODE_PRIVATE).getString("profiles", "[]"));
                for (int i = 0; i < raw.length(); i++) {
                    JSONObject p = raw.optJSONObject(i); if (p == null) continue;
                    String pid = p.optString("history_id", "");
                    if (!FluxCodexHistoryIdentity.valid(pid) || !FluxSshProfileCredentials.validId(FluxSshProfileCredentials.id(p)) || !FluxSshProfileCredentials.eligible(p, "target")) continue;
                    try {
                        byte[] secret = FluxSshCredentialStore.load(c, FluxSshProfileCredentials.id(p), "target", FluxSshProfileCredentials.route(p));
                        if (secret == null || secret.length == 0) continue;
                        Item it = new Item(); it.key = "secret:profile:" + pid + ":password"; it.cat = CAT_SECRETS; it.data = "{\"value\":" + q(new String(secret, java.nio.charset.StandardCharsets.UTF_8)) + "}";
                        it.updatedAt = Math.max(1L, p.optLong("updated_at", 1L)); it.updatedBy = id.deviceId; items.put(it.key, it);
                    } catch (Exception ignored) {}
                }
            } catch (Exception ignored) {}
            if (tombstones != null) {
                Iterator<String> keys = tombstones.keys();
                while (keys.hasNext()) {
                    String key = keys.next(); if (!key.startsWith("secret:profile:") || items.containsKey(key)) continue;
                    Item it = new Item(); it.key = key; it.cat = CAT_SECRETS; it.updatedAt = Math.max(1L, tombstones.optLong(key, 1L)); it.updatedBy = id.deviceId; it.deleted = true; items.put(key, it);
                }
            }
        }
        return items;
    }

    static FluxSyncedSettings localSettings(Context c) {
        try {
            JSONObject s = state(c).optJSONObject("settings");
            FluxSyncedSettings out = new FluxSyncedSettings();
            out.defaultShell = s == null ? "PowerShell" : s.optString("defaultShell", "PowerShell");
            out.fontSize = s == null ? 15 : s.optInt("fontSize", 15);
            out.confirmDelete = s == null || s.optBoolean("confirmDelete", true);
            out.updatedAt = s == null ? 0 : s.optLong("updatedAt", 0);
            return out;
        } catch (Exception e) { return new FluxSyncedSettings(); }
    }

    // ---------- merge (port of Services/Sync2.cs Sync2Merge) ----------
    static final class Plan {
        List<Item> items = new ArrayList<>(); List<JSONObject> pending = new ArrayList<>(); List<Item> heldTombstones = new ArrayList<>();
        Set<String> massDeletionHeld = new HashSet<>(); int resolved, added, updated, removed, heldDeletions;
    }

    static String hashOf(Item i) { return FluxSyncCrypto.hex(FluxSyncCrypto.sha256(FluxSyncJson.utf8(i.updatedBy + "\n" + i.data + "\n" + (i.deleted ? "1" : "0")))); }
    static boolean concurrent(Item a, Item b) { return Math.abs(a.updatedAt - b.updatedAt) <= CONCURRENT_WINDOW_MS; }

    static Plan merge(Map<String, Item> local, List<Item> remoteItems, long nowMs, Set<String> allowed) {
        Plan plan = new Plan();
        Map<String, Item> result = new LinkedHashMap<>();
        for (Map.Entry<String, Item> e : local.entrySet()) result.put(e.getKey(), e.getValue().copy());
        Map<String, Item> remote = new LinkedHashMap<>();
        for (Item raw : remoteItems) {
            if (!validItem(raw) || !allowed.contains(raw.cat)) continue;
            Item item = raw.copy(); if (item.deleted) item.data = "";
            Item ex = remote.get(item.key);
            if (ex == null || item.updatedAt > ex.updatedAt) remote.put(item.key, item);
        }
        // pass 1: mass-deletion guard
        Map<String, List<Item>> deletionCandidates = new HashMap<>();
        for (Item r : remote.values()) {
            if (!r.deleted) continue;
            Item l = result.get(r.key);
            if (l != null && !l.deleted && r.updatedAt >= l.updatedAt) deletionCandidates.computeIfAbsent(r.cat, k -> new ArrayList<>()).add(r);
        }
        Set<String> heldCategories = new HashSet<>();
        for (Map.Entry<String, List<Item>> e : deletionCandidates.entrySet()) {
            int liveLocal = 0; for (Item i : result.values()) if (e.getKey().equals(i.cat) && !i.deleted) liveLocal++;
            if (e.getValue().size() > 3 && e.getValue().size() * 2 > liveLocal) heldCategories.add(e.getKey());
        }
        List<String> keys = new ArrayList<>(remote.keySet()); Collections.sort(keys);
        for (String key : keys) {
            Item r = remote.get(key); Item l = result.get(key);
            if (r.deleted && heldCategories.contains(r.cat)) {
                if (l != null && !l.deleted && r.updatedAt >= l.updatedAt) { plan.heldTombstones.add(r.copy()); plan.heldDeletions++; }
                continue;
            }
            if (l == null) { result.put(key, r.copy()); if (!r.deleted) plan.added++; continue; }
            if (r.deleted && l.deleted) { if (r.updatedAt > l.updatedAt) result.put(key, r.copy()); continue; }
            if (r.deleted != l.deleted) {
                Item live = r.deleted ? l : r, tomb = r.deleted ? r : l;
                boolean liveNewer = live.updatedAt > tomb.updatedAt;
                if (liveNewer && live.updatedAt - tomb.updatedAt <= CONCURRENT_WINDOW_MS) { plan.pending.add(conflict(key, r.cat, l, r, "delete-vs-modify")); continue; }
                if (r.deleted) { if (!liveNewer) { result.put(key, r.copy()); plan.removed++; } }
                else if (liveNewer) { result.put(key, r.copy()); plan.updated++; }
                continue;
            }
            if (l.data.equals(r.data)) { if (r.updatedAt > l.updatedAt) result.put(key, r.copy()); continue; }
            if (CAT_SECRETS.equals(r.cat) && concurrent(l, r)) { plan.pending.add(conflict(key, r.cat, l, r, "secret-concurrent")); continue; }
            if (r.updatedAt > l.updatedAt) { result.put(key, r.copy()); plan.updated++; }
            else if (r.updatedAt == l.updatedAt) {
                plan.resolved++;
                if (hashOf(r).compareTo(hashOf(l)) > 0) { result.put(key, r.copy()); plan.updated++; }
            }
        }
        Iterator<Map.Entry<String, Item>> it = result.entrySet().iterator();
        while (it.hasNext()) { Item i = it.next().getValue(); if (i.deleted && nowMs - i.updatedAt > TOMBSTONE_RETENTION_MS) it.remove(); }
        List<String> sorted = new ArrayList<>(result.keySet()); Collections.sort(sorted);
        for (String k : sorted) plan.items.add(result.get(k));
        plan.massDeletionHeld = heldCategories;
        return plan;
    }

    static JSONObject conflict(String key, String cat, Item local, Item remote, String reason) {
        try { return new JSONObject().put("key", key).put("cat", cat).put("local", local.toJson()).put("remote", remote.toJson()).put("reason", reason); } catch (Exception e) { return new JSONObject(); }
    }

    static final class Feedback { boolean ok = true; String error = "", summary = ""; int conflicts; boolean attention; JSONObject ackDoc; }

    static Feedback mergeDocument(Context c, FluxE2ee.Identity id, JSONObject device, JSONObject doc, String transport, boolean record) {
        Feedback fb = new Feedback();
        try {
            JSONObject st = state(c);
            List<String> cats = categories(st);
            Map<String, Item> local = buildLocalItems(c, id, cats);
            List<Item> remoteItems = new ArrayList<>();
            JSONArray arr = doc.optJSONArray("items"); if (arr != null) for (int i = 0; i < arr.length(); i++) { Item it = Item.fromJson(arr.optJSONObject(i)); if (it != null) remoteItems.add(it); }
            long now = System.currentTimeMillis();
            Plan plan = merge(local, remoteItems, now, new HashSet<>(cats));

            // pending conflicts: keep old entries for keys not in this doc, replace for keys present
            Set<String> remoteKeys = new HashSet<>(); for (Item it : remoteItems) if (validItem(it)) remoteKeys.add(it.key);
            JSONArray oldPending = st.optJSONArray("pending"); JSONArray pending = new JSONArray();
            if (oldPending != null) for (int i = 0; i < oldPending.length(); i++) { JSONObject p = oldPending.optJSONObject(i); if (p != null && !remoteKeys.contains(p.optString("key", ""))) pending.put(p); }
            for (JSONObject p : plan.pending) pending.put(p);
            st.put("pending", pending);
            // held mass-deletions
            JSONArray held = st.optJSONArray("heldTombstones"); Map<String, JSONObject> heldByKey = new LinkedHashMap<>();
            if (held != null) for (int i = 0; i < held.length(); i++) { JSONObject t = held.optJSONObject(i); if (t != null && t.optBoolean("deleted", false)) heldByKey.put(t.optString("key", ""), t); }
            for (Item t : plan.heldTombstones) heldByKey.put(t.key, t.toJson());
            JSONArray nextHeld = new JSONArray(); for (JSONObject t : heldByKey.values()) nextHeld.put(t);
            st.put("heldTombstones", nextHeld);
            saveState(c, st);

            applyItems(c, id, st, plan, cats);

            device.put("lastSeen", now);
            fb.summary = String.format(java.util.Locale.ROOT, "Добавлено %d, изменено %d, удалено %d, конфликтов %d", plan.added, plan.updated, plan.removed, plan.pending.size() + plan.resolved);
            if (!plan.pending.isEmpty()) fb.summary += ", ожидают решения " + plan.pending.size();
            if (!plan.massDeletionHeld.isEmpty()) fb.summary += ", массовое удаление приостановлено (" + plan.heldDeletions + ")";
            fb.conflicts = plan.pending.size() + plan.resolved;
            fb.attention = !plan.pending.isEmpty() || !plan.massDeletionHeld.isEmpty();
            // Ack doc
            JSONObject ack = new JSONObject();
            ack.put("senderDeviceId", id.deviceId).put("senderName", localDeviceName(c)).put("platform", "android").put("appVersion", appVersion(c)).put("generatedAt", now);
            ack.put("categories", new JSONArray(cats));
            JSONArray outItems = new JSONArray(); for (Item it : plan.items) outItems.put(it.toJson());
            ack.put("items", outItems);
            fb.ackDoc = ack;
            if (record) {
                JSONObject st2 = state(c); addHistory(st2, device.optString("name", "device"), "incoming", "ok", fb.summary, transport, fb.conflicts); saveState(c, st2);
            }
            return fb;
        } catch (Exception e) { fb.ok = false; fb.error = "merge_failed"; return fb; }
    }

    static void applyItems(Context c, FluxE2ee.Identity id, JSONObject st, Plan plan, List<String> cats) throws Exception {
        FluxSyncPayload payload = new FluxSyncPayload();
        payload.deviceId = id.deviceId; payload.deviceName = localDeviceName(c); payload.timestamp = System.currentTimeMillis();
        FluxSyncedSettings settings = localSettings(c);
        boolean haveSettings = false;
        JSONObject oldTomb = st.optJSONObject("tombstones"); Map<String, Long> secretTomb = new LinkedHashMap<>();
        if (oldTomb != null) { Iterator<String> k = oldTomb.keys(); while (k.hasNext()) { String key = k.next(); secretTomb.put(key, oldTomb.optLong(key, 0L)); } }
        if (cats.contains(CAT_PROFILES)) {
            for (Item it : plan.items) {
                if (!CAT_PROFILES.equals(it.cat) || !it.key.startsWith("profile:")) continue;
                String pid = it.key.substring("profile:".length());
                if (it.deleted) { payload.deletedProfiles.put(pid, it.updatedAt); continue; }
                FluxSyncProfile p = profileFromDesktopJson(it.data);
                if (p != null && p.id.equals(pid)) payload.profiles.add(p);
            }
        }
        if (cats.contains(CAT_SETTINGS)) {
            for (Item it : plan.items) {
                if (!CAT_SETTINGS.equals(it.cat) || it.deleted) continue;
                try {
                    JSONObject s = new JSONObject(it.data);
                    String shell = s.optString("DefaultShell", "PowerShell"); if (!"PowerShell".equals(shell) && !"CMD".equals(shell) && !"WSL".equals(shell)) shell = "PowerShell";
                    settings.defaultShell = shell; settings.fontSize = Math.max(10, Math.min(32, s.optInt("FontSize", 15))); settings.confirmDelete = s.optBoolean("ConfirmDelete", true);
                    settings.updatedAt = Math.max(settings.updatedAt, Math.max(s.optLong("UpdatedAt", 0L), it.updatedAt)); haveSettings = true;
                } catch (Exception ignored) {}
            }
        }
        payload.settings = settings;
        // Apply profiles + settings via the existing local storage path.
        if (cats.contains(CAT_PROFILES) || haveSettings) FluxSyncStore.mergeLocal(c, payload);

        // Apply secrets (opt-in): passwords are re-encrypted by FluxSshCredentialStore using the local Keystore key.
        if (cats.contains(CAT_SECRETS) && st.optBoolean("secretsOptIn", false)) {
            JSONArray raw = new JSONArray(c.getSharedPreferences("flux_ssh_profiles", Context.MODE_PRIVATE).getString("profiles", "[]"));
            for (Item it : plan.items) {
                if (!CAT_SECRETS.equals(it.cat) || !it.key.startsWith("secret:profile:")) continue;
                String rest = it.key.substring("secret:profile:".length());
                int sep = rest.lastIndexOf(':');
                if (sep <= 0) continue;
                String pid = rest.substring(0, sep), kind = rest.substring(sep + 1);
                if (!"password".equals(kind)) continue; // Android stores target login passwords; Desktop passphrases stay on Desktop
                JSONObject rawProfile = null; int rawIndex = -1;
                for (int i = 0; i < raw.length(); i++) { JSONObject p = raw.optJSONObject(i); if (p != null && pid.equals(p.optString("history_id", ""))) { rawProfile = p; rawIndex = i; break; } }
                if (it.deleted) {
                    secretTomb.put(it.key, Math.max(1L, it.updatedAt));
                    if (rawProfile != null && FluxSshProfileCredentials.validId(FluxSshProfileCredentials.id(rawProfile))) { try { FluxSshCredentialStore.delete(c, FluxSshProfileCredentials.id(rawProfile), "target"); } catch (Exception ignored) {} }
                    continue;
                }
                if (rawProfile == null) continue;
                String value; try { value = new JSONObject(it.data).optString("value", ""); } catch (Exception e) { continue; }
                if (value.isEmpty() || value.length() > 4096) continue;
                if (!FluxSshProfileCredentials.eligible(rawProfile, "target")) continue;
                String credId = FluxSshProfileCredentials.id(rawProfile);
                if (!FluxSshProfileCredentials.validId(credId)) {
                    credId = FluxSshProfileCredentials.newId(); rawProfile.put("credential_id", credId);
                    JSONArray copy = new JSONArray(); for (int i = 0; i < raw.length(); i++) copy.put(i == rawIndex ? rawProfile : raw.opt(i));
                    if (!FluxSyncStore.saveProfiles(c, copy)) continue;
                }
                try {
                    FluxSshCredentialStore.save(c, credId, "target", FluxSshProfileCredentials.route(rawProfile), value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    secretTomb.remove(it.key);
                } catch (Exception ignored) {}
            }
        }
        JSONObject tomb = new JSONObject(); for (Map.Entry<String, Long> e : secretTomb.entrySet()) tomb.put(e.getKey(), e.getValue());
        JSONObject st2 = state(c); st2.put("tombstones", tomb); saveState(c, st2);
    }

    // ---------- envelope processing ----------
    static final class ProcessResult { boolean ok; String error = "", requestId = "", summary = ""; String replyEnvelope; }

    static ProcessResult processEnvelope(Context c, JSONObject envObj, boolean viaRelay, String fromRelayId) {
        ProcessResult pr = new ProcessResult();
        try {
            FluxE2ee.Identity id = identity(c);
            FluxE2ee.Envelope env = FluxE2ee.Envelope.fromMap(FluxSyncJson.parseObject(envObj.toString()));
            if (env == null || env.v != 2) { pr.error = "bad_envelope"; return pr; }
            JSONObject st = state(c);
            JSONObject device = findDevice(st, env.from);
            if (device == null) { pr.error = "untrusted_device"; return pr; }
            if (env.purpose == null || !FluxE2ee.SYNC.equals(env.purpose)) { pr.error = "unsupported_purpose"; return pr; }
            byte[] plain;
            try { plain = FluxE2ee.openRaw(id.kexPrivate, id.deviceId, env, device.optString("signPub", ""), FluxE2ee.SYNC, System.currentTimeMillis(), FluxE2ee.SYNC_MAX_AGE_MS); }
            catch (FluxE2ee.V2Exception e) { pr.error = e.code; return pr; }
            if (!replay.accept(env.from, env.purpose, env.seq, env.id)) { pr.error = "replayed"; return pr; }
            JSONObject payload = new JSONObject(FluxSyncJson.fromUtf8(plain));
            JSONObject doc = payload.optJSONObject("doc");
            String kind = payload.optString("kind", ""), requestId = payload.optString("requestId", "");
            if (payload.optInt("protocol", 0) != 2 || doc == null || !env.from.equals(doc.optString("senderDeviceId", "")) || !FluxE2ee.isLowerHex(requestId, 32)) { pr.error = "bad_payload"; return pr; }
            if ("sync-offer".equals(kind)) {
                Feedback fb = mergeDocument(c, id, device, doc, viaRelay ? "relay" : "lan", true);
                if (!fb.ok) { pr.error = fb.error; return pr; }
                JSONObject ack = new JSONObject(); ack.put("kind", "sync-ack").put("requestId", requestId).put("protocol", 2).put("doc", fb.ackDoc);
                FluxE2ee.Envelope reply = id.seal(env.from, device.optString("kexPub", ""), FluxE2ee.SYNC, FluxSyncJson.utf8(ack.toString()), sequences.next(FluxE2ee.SYNC));
                pr.ok = true; pr.requestId = requestId; pr.summary = fb.summary; pr.replyEnvelope = reply.toJson();
                return pr;
            }
            if ("sync-ack".equals(kind)) {
                Feedback fb = mergeDocument(c, id, device, doc, viaRelay ? "relay" : "lan", false);
                if (!fb.ok) { pr.error = fb.error; return pr; }
                pr.ok = true; pr.requestId = requestId; pr.summary = fb.summary;
                Object[] waiter = pendingAcks.remove(requestId);
                if (waiter != null) {
                    @SuppressWarnings("unchecked") java.util.concurrent.atomic.AtomicReference<Feedback> ref = (java.util.concurrent.atomic.AtomicReference<Feedback>) waiter[1];
                    ref.set(fb); ((CountDownLatch) waiter[0]).countDown();
                }
                return pr;
            }
            pr.error = "bad_kind"; return pr;
        } catch (Exception e) { pr.error = "internal_error"; return pr; }
    }

    // ---------- sync over LAN / Relay ----------
    static SyncResult syncDevice(Context c, String deviceId, boolean manual) {
        SyncResult res = new SyncResult();
        TransportStat stat = stats.computeIfAbsent(deviceId, k -> new TransportStat());
        try {
            FluxE2ee.Identity id = identity(c);
            JSONObject st = state(c);
            JSONObject device = findDevice(st, deviceId);
            if (device == null) { res.error = "unknown_device"; return res; }
            List<String> cats = categories(st);
            Map<String, Item> local = buildLocalItems(c, id, cats);
            long now = System.currentTimeMillis();
            String requestId = FluxE2ee.newId();
            JSONObject doc = new JSONObject();
            doc.put("senderDeviceId", id.deviceId).put("senderName", localDeviceName(c)).put("platform", "android").put("appVersion", appVersion(c)).put("generatedAt", now);
            doc.put("categories", new JSONArray(cats));
            JSONArray itemsArr = new JSONArray(); for (Item it : local.values()) itemsArr.put(it.toJson()); doc.put("items", itemsArr);
            JSONObject payload = new JSONObject(); payload.put("kind", "sync-offer").put("requestId", requestId).put("protocol", 2).put("doc", doc);
            FluxE2ee.Envelope env = id.seal(deviceId, device.optString("kexPub", ""), FluxE2ee.SYNC, FluxSyncJson.utf8(payload.toString()), sequences.next(FluxE2ee.SYNC));
            String envJson = env.toJson();
            String mode = st.optString("mode", "auto");
            boolean tryLan = ("lan".equals(mode) || "auto".equals(mode)) && !device.optString("lanHost", "").isEmpty();
            String errors = "";
            long start = System.currentTimeMillis();
            if (tryLan) {
                try {
                    JSONObject req = new JSONObject(); req.put("op", "envelope").put("envelope", new JSONObject(envJson));
                    String response = FluxE2ee.tlsExchange(device.optString("lanHost", ""), device.optInt("lanPort", LAN_PORT), device.optString("signPub", ""), req.toString(), ("lan".equals(mode) ? 15000 : 5000));
                    JSONObject root = new JSONObject(response);
                    if (root.optBoolean("ok", false) && root.optJSONObject("envelope") != null) {
                        int latency = (int) Math.min(Integer.MAX_VALUE, System.currentTimeMillis() - start);
                        ProcessResult pr = processEnvelope(c, root.getJSONObject("envelope"), false, null);
                        if (!pr.ok) { res.error = pr.error; recordError(c, device, "lan", pr.error); return res; }
                        stat.transport = "lan"; stat.state = "connected"; stat.latencyMs = latency; stat.bytesSent += envJson.length(); stat.bytesReceived += response.length(); stat.summary = pr.summary; stat.lastAt = System.currentTimeMillis();
                        addHistory(c, device.optString("name", deviceId), "outgoing", "ok", pr.summary, "lan", 0);
                        res.ok = true; res.transport = "lan"; res.summary = pr.summary; return res;
                    }
                    errors = root.optString("error", "lan_error");
                } catch (Exception e) { errors = e instanceof FluxE2ee.V2Exception ? ((FluxE2ee.V2Exception) e).code : "lan_unreachable"; }
                if ("lan".equals(mode)) { res.error = errors; recordError(c, device, "lan", errors); return res; }
            }
            // Relay
            String relayUrl = effectiveRelayUrl(st);
            if (relayUrl.isEmpty()) { res.error = errors.isEmpty() ? "relay_not_configured" : errors + ",relay_not_configured"; recordError(c, device, "", res.error); return res; }
            ensureChannel(c);
            FluxRelayV2.Channel ch = channel;
            if (ch == null) { res.error = (errors.isEmpty() ? "" : errors + ",") + "not_signed_in"; recordError(c, device, "relay", res.error); return res; }
            if (!ch.waitConnected(12000)) {
                String le = ch.lastError();
                String reason = ch.isRevoked() || "unauthorized".equals(le) || "revoked".equals(le) ? ("unauthorized".equals(le) ? "unauthorized" : "revoked")
                    : ("too_many_connections".equals(le) || "auth_failed".equals(le) || "auth_required".equals(le)) ? le : "relay_offline";
                res.error = (errors.isEmpty() ? "" : errors + ",") + reason; recordError(c, device, "relay", res.error); return res;
            }
            String target = resolveRelayTarget(c, device);
            if (target.isEmpty()) { res.error = "peer_not_registered_on_relay"; recordError(c, device, "relay", res.error); return res; }
            CountDownLatch latch = new CountDownLatch(1); java.util.concurrent.atomic.AtomicReference<Feedback> ref = new java.util.concurrent.atomic.AtomicReference<>();
            pendingAcks.put(requestId, new Object[]{latch, ref});
            try {
                if (!ch.send(target, FluxSyncCrypto.base64(FluxSyncJson.utf8(envJson)), true)) throw new FluxRelayV2.RelayException("relay_error");
                boolean got = latch.await(20, TimeUnit.SECONDS);
                if (!got) {
                    pendingAcks.remove(requestId);
                    res.ok = true; res.transport = "relay"; res.summary = "Доставлено на Relay, ответ ожидается";
                    stat.transport = "relay"; stat.state = "delivered"; stat.summary = res.summary; stat.lastAt = System.currentTimeMillis();
                    addHistory(c, device.optString("name", deviceId), "outgoing", "sent", res.summary, "relay", 0);
                    return res;
                }
                Feedback fb = ref.get();
                if (fb == null || !fb.ok) { res.error = fb == null ? "ack_failed" : fb.error; recordError(c, device, "relay", res.error); return res; }
                res.ok = true; res.transport = "relay"; res.summary = fb.summary; res.conflicts = fb.conflicts; res.needsAttention = fb.attention;
                stat.transport = "relay"; stat.state = "connected"; stat.summary = fb.summary; stat.lastAt = System.currentTimeMillis(); stat.bytesSent += envJson.length();
                addHistory(c, device.optString("name", deviceId), "outgoing", fb.attention ? "attention" : "ok", fb.summary, "relay", fb.conflicts);
                return res;
            } catch (Exception e) {
                pendingAcks.remove(requestId);
                res.error = e instanceof FluxRelayV2.RelayException ? ((FluxRelayV2.RelayException) e).code : "relay_error";
                recordError(c, device, "relay", res.error); return res;
            }
        } catch (Exception e) {
            res.error = e instanceof FluxE2ee.V2Exception ? ((FluxE2ee.V2Exception) e).code : "sync_failed";
            recordError(c, deviceId, "", res.error);
            return res;
        }
    }

    static void recordError(Context c, JSONObject device, String transport, String error) {
        TransportStat stat = stats.computeIfAbsent(device.optString("id", "?"), k -> new TransportStat());
        stat.state = "error"; stat.summary = error; stat.lastAt = System.currentTimeMillis(); if (!transport.isEmpty()) stat.transport = transport;
        addHistory(c, device.optString("name", "device"), "outgoing", "error", error, transport, 0);
    }
    static void recordError(Context c, String deviceId, String transport, String error) {
        JSONObject d = findDevice(state(c), deviceId);
        if (d == null) { d = new JSONObject(); try { d.put("id", deviceId).put("name", deviceId); } catch (Exception ignored) {} }
        recordError(c, d, transport, error);
    }

    static TransportStat stat(String deviceId) { return stats.getOrDefault(deviceId, new TransportStat()); }

    // ---------- Relay account / channel ----------
    static String effectiveRelayUrl(JSONObject st) {
        String mode = st.optString("mode", "lan");
        if ("cloud".equals(mode)) return FluxSyncV2Config.OFFICIAL_CLOUD_URL;
        if ("selfhosted".equals(mode)) return st.optString("relayUrl", "").trim();
        if ("auto".equals(mode)) return st.optString("relayUrl", "").trim();
        return "";
    }

    /** Clears credentials that belong to the previous Relay server/URL. */
    static void clearRelayCredentials(JSONObject st) throws Exception {
        st.put("relaySession", "").put("relayDeviceToken", "").put("relayDeviceId", "").put("relayUser", "");
        st.put("mfaTicket", ""); st.remove("mfaPass");
    }

    /** Persists the Relay URL edited in the UI; changing the server invalidates old Relay credentials. */
    static void setRelayUrl(Context c, String relayUrl) throws Exception {
        String url = relayUrl == null ? "" : relayUrl.trim();
        JSONObject st = state(c);
        String old = st.optString("relayUrl", "").trim();
        if (url.equals(old)) return;
        st.put("relayUrl", url);
        clearRelayCredentials(st);
        saveState(c, st);
        stopChannel();
    }

    static void setMode(Context c, String mode, String relayUrl) throws Exception {
        JSONObject st = state(c);
        String url = relayUrl == null ? st.optString("relayUrl", "").trim() : relayUrl.trim();
        String old = st.optString("relayUrl", "").trim();
        st.put("mode", mode).put("relayUrl", url);
        if (!old.equals(url)) clearRelayCredentials(st);
        saveState(c, st);
        stopChannel();
        ensureChannel(c);
    }

    static RelayResult relayRegister(Context c, String username, String password, String invite) {
        RelayResult r = new RelayResult();
        String url = effectiveRelayUrl(state(c));
        if (url.isEmpty()) { r.error = "relay_not_configured"; return r; }
        try { FluxRelayV2.register(url, username.trim(), password, invite); r.ok = true; }
        catch (Exception e) { r.error = e instanceof FluxRelayV2.RelayException ? ((FluxRelayV2.RelayException) e).code : "network_error"; }
        return r;
    }

    static RelayResult relayLogin(Context c, String username, String password, String mfaTicket, String mfaCode) {
        RelayResult r = new RelayResult();
        String url = effectiveRelayUrl(state(c));
        if (url.isEmpty()) { r.error = "relay_not_configured"; return r; }
        try {
            JSONObject root;
            if (mfaTicket != null && !mfaTicket.isEmpty()) root = FluxRelayV2.loginMfa(url, mfaTicket, mfaCode == null ? "" : mfaCode);
            else {
                root = FluxRelayV2.login(url, username.trim(), password);
                if (root.optBoolean("mfaRequired", false)) { r.mfaRequired = true; r.ticket = root.optString("ticket", ""); return r; }
            }
            String session = root.optString("token", "");
            if (session.isEmpty()) { r.error = "invalid_response"; return r; }
            JSONObject st = state(c);
            st.put("relayUser", username.trim()).put("relaySession", FluxE2ee.vaultSeal(c, session));
            saveState(c, st);
            return ensureRelayDevice(c);
        } catch (Exception e) { r.error = e instanceof FluxRelayV2.RelayException ? ((FluxRelayV2.RelayException) e).code : "network_error"; return r; }
    }

    static RelayResult ensureRelayDevice(Context c) {
        RelayResult r = new RelayResult();
        try {
            JSONObject st = state(c);
            String url = effectiveRelayUrl(st);
            String session = FluxE2ee.vaultOpen(c, st.optString("relaySession", ""));
            if (url.isEmpty() || session.isEmpty()) { r.error = "not_signed_in"; return r; }
            if (!st.optString("relayDeviceId", "").isEmpty() && !FluxE2ee.vaultOpen(c, st.optString("relayDeviceToken", "")).isEmpty()) {
                ensureChannel(c); r.ok = true; return r;
            }
            FluxE2ee.Identity id = identity(c);
            JSONObject dev = FluxRelayV2.registerDevice(url, session, localDeviceName(c), appVersion(c), id.deviceId, id.signSpkiB64, id.kexSpkiB64);
            st.put("relayDeviceId", dev.optString("deviceId", "")).put("relayDeviceToken", FluxE2ee.vaultSeal(c, dev.optString("deviceToken", "")));
            saveState(c, st);
            ensureChannel(c);
            r.ok = true; return r;
        } catch (Exception e) { r.error = e instanceof FluxRelayV2.RelayException ? ((FluxRelayV2.RelayException) e).code : "network_error"; return r; }
    }

    static void relaySignOut(Context c) {
        try {
            JSONObject st = state(c); String session = FluxE2ee.vaultOpen(c, st.optString("relaySession", ""));
            if (!session.isEmpty()) new Thread(() -> { try { FluxRelayV2.logout(effectiveRelayUrl(state(c)), session); } catch (Exception ignored) {} }).start();
            st.put("relaySession", "").put("relayDeviceToken", "").put("relayDeviceId", "").put("relayUser", "");
            saveState(c, st);
        } catch (Exception ignored) {}
        stopChannel();
    }

    static JSONArray relayDirectory(Context c) throws Exception {
        JSONObject st = state(c); String session = FluxE2ee.vaultOpen(c, st.optString("relaySession", ""));
        return FluxRelayV2.directory(effectiveRelayUrl(st), session);
    }

    static synchronized JSONObject trustRelayPeer(Context c, JSONObject entry) throws Exception {
        FluxE2ee.Identity id = identity(c);
        String appId = entry.optString("deviceKeyId", ""), signPub = entry.optString("signPub", ""), kexPub = entry.optString("kexPub", "");
        if (!FluxE2ee.isLowerHex(appId, 32) || appId.equals(id.deviceId)) throw new FluxE2ee.V2Exception("bad_device_id");
        if (!importablePublicKey(signPub) || !importablePublicKey(kexPub)) throw new FluxE2ee.V2Exception("bad_public_key");
        JSONObject st = state(c);
        JSONObject existing = findDevice(st, appId);
        if (existing != null && (!signPub.equals(existing.optString("signPub", "")) || !kexPub.equals(existing.optString("kexPub", "")))) throw new FluxE2ee.V2Exception("device_id_conflict");
        JSONObject dev = new JSONObject();
        dev.put("id", appId).put("name", entry.optString("name", appId)).put("signPub", signPub).put("kexPub", kexPub).put("fingerprint", FluxE2ee.fingerprint(appId, signPub, kexPub))
            .put("platform", entry.optString("platform", "")).put("appVersion", entry.optString("appVersion", "")).put("lanHost", "").put("lanPort", 0)
            .put("relayDeviceId", entry.optString("id", "")).put("autoSync", true).put("trustedAt", System.currentTimeMillis());
        upsertDevice(st, dev);
        addHistory(st, dev.optString("name", appId), "pair", "ok", "Доверенное устройство добавлено через Relay (проверен отпечаток)", "relay", 0);
        saveState(c, st);
        return dev;
    }

    static String resolveRelayTarget(Context c, JSONObject device) {
        String existing = device.optString("relayDeviceId", "");
        if (!existing.isEmpty()) return existing;
        try {
            JSONArray dir = relayDirectory(c);
            for (int i = 0; i < dir.length(); i++) {
                JSONObject d = dir.optJSONObject(i); if (d == null) continue;
                if (device.optString("signPub", "").equals(d.optString("signPub", "")) && device.optString("kexPub", "").equals(d.optString("kexPub", ""))) {
                    String rid = d.optString("id", "");
                    JSONObject st = state(c); JSONObject dev = findDevice(st, device.optString("id", "")); if (dev != null) { dev.put("relayDeviceId", rid); saveState(c, st); }
                    return rid;
                }
            }
        } catch (Exception ignored) {}
        return "";
    }

    // ---------- FluxShell Remote (Android viewer) accessors ----------
    interface RemoteSink { void onRemoteEnvelope(String fromRelayId, String envJson, String messageId); }
    private static volatile RemoteSink remoteSink;
    static void setRemoteSink(RemoteSink sink) { remoteSink = sink; }
    static void clearRemoteSink(RemoteSink sink) { if (remoteSink == sink) remoteSink = null; }

    /** Returns a defensive copy of a trusted device record, or null. */
    static JSONObject getDevice(Context c, String id) {
        JSONObject d = findDevice(state(c), id);
        if (d == null) return null;
        try { return new JSONObject(d.toString()); } catch (Exception e) { return null; }
    }
    static synchronized long nextRemoteSeq(Context c) throws Exception { identity(c); return sequences.next(FluxE2ee.REMOTE); }
    static boolean acceptRemoteReplay(Context c, String from, long seq, String id) throws Exception { identity(c); return replay.accept(from, FluxE2ee.REMOTE, seq, id); }
    static boolean isRelayConnected() { FluxRelayV2.Channel ch = channel; return ch != null && ch.isConnected(); }
    static FluxRelayV2.Channel relayChannel() { return channel; }
    static boolean relaySignedIn(Context c) {
        JSONObject st = state(c);
        return !effectiveRelayUrl(st).isEmpty() && !st.optString("relayDeviceId", "").isEmpty() && !FluxE2ee.vaultOpen(c, st.optString("relayDeviceToken", "")).isEmpty();
    }
    static String effectiveRelayUrlCtx(Context c) { return effectiveRelayUrl(state(c)); }
    static String remoteMode(Context c) { return state(c).optString("mode", "lan"); }

    static synchronized void ensureChannel(Context c) {
        try {
            JSONObject st = state(c);
            String url = effectiveRelayUrl(st), token = FluxE2ee.vaultOpen(c, st.optString("relayDeviceToken", "")), relayId = st.optString("relayDeviceId", "");
            if (url.isEmpty() || token.isEmpty() || relayId.isEmpty()) return;
            if (channel != null && channelStarted && !channel.isRevoked()) return;
            stopChannel();
            final Context app = c.getApplicationContext();
            FluxRelayV2.Channel ch = new FluxRelayV2.Channel(url, token, relayId, new FluxRelayV2.Listener() {
                @Override public void onState(boolean connected, boolean revoked, String error) { }
                @Override public void onDeliver(String from, String payloadBase64, String messageId) {
                    new Thread(() -> {
                        try {
                            byte[] bytes = FluxSyncCrypto.unbase64(payloadBase64);
                            String envJson = FluxSyncJson.fromUtf8(bytes);
                            FluxE2ee.Envelope env = FluxE2ee.Envelope.fromJson(envJson);
                            if (env == null || env.v != 2) return;
                            JSONObject dev = findDevice(state(app), env.from);
                            if (dev == null) return;
                            if (FluxE2ee.SYNC.equals(env.purpose)) {
                                ProcessResult pr = processEnvelope(app, new JSONObject(envJson), true, from);
                                if (pr.ok && pr.replyEnvelope != null && channel != null) channel.send(from, FluxSyncCrypto.base64(FluxSyncJson.utf8(pr.replyEnvelope)), true);
                                if (channel != null) channel.recv(messageId);
                            } else if (FluxE2ee.REMOTE.equals(env.purpose)) {
                                // Remote-control envelopes are consumed by the active Android viewer session (FluxRemoteClient).
                                RemoteSink sink = remoteSink;
                                if (sink != null) { try { sink.onRemoteEnvelope(from, envJson, messageId); } catch (Throwable ignored) {} }
                                if (channel != null) channel.recv(messageId);
                            } else {
                                if (channel != null) channel.recv(messageId);
                            }
                        } catch (Exception ignored) { if (channel != null) channel.recv(messageId); }
                    }, "flux-v2-relay-in").start();
                }
            });
            channel = ch; channelStarted = true; ch.start();
        } catch (Exception ignored) {}
    }

    /** Resolves a pending significant conflict (keep local or accept remote) and applies the result locally. */
    static synchronized boolean resolveConflict(Context c, JSONObject conflict, boolean chooseRemote) {
        try {
            FluxE2ee.Identity id = identity(c);
            JSONObject st = state(c);
            String key = conflict.optString("key", "");
            List<String> cats = categories(st);
            Map<String, Item> local = buildLocalItems(c, id, cats);
            Item remote = Item.fromJson(conflict.optJSONObject("remote"));
            Item localItem = local.get(key);
            if (chooseRemote && validItem(remote) && localItem != null) {
                Item chosen = remote.copy();
                if (chosen.updatedAt <= localItem.updatedAt) { chosen.updatedAt = Math.max(localItem.updatedAt, System.currentTimeMillis()) + 1; chosen.updatedBy = id.deviceId; }
                local.put(key, chosen);
            }
            Plan plan = new Plan();
            List<String> sorted = new ArrayList<>(local.keySet()); Collections.sort(sorted);
            for (String k : sorted) plan.items.add(local.get(k));
            JSONArray old = st.optJSONArray("pending"); JSONArray next = new JSONArray();
            if (old != null) for (int i = 0; i < old.length(); i++) { JSONObject p = old.optJSONObject(i); if (p != null && !key.equals(p.optString("key", ""))) next.put(p); }
            st.put("pending", next); saveState(c, st);
            applyItems(c, id, st, plan, cats);
            return true;
        } catch (Exception e) { return false; }
    }

    /** Applies mass-deletions that were held by the guard after explicit user confirmation. */
    static synchronized boolean acceptHeldDeletions(Context c) {
        try {
            FluxE2ee.Identity id = identity(c);
            JSONObject st = state(c);
            JSONArray held = st.optJSONArray("heldTombstones"); if (held == null || held.length() == 0) return true;
            List<String> cats = categories(st);
            List<Item> tombstones = new ArrayList<>();
            for (int i = 0; i < held.length(); i++) { Item it = Item.fromJson(held.optJSONObject(i)); if (it != null) { it.data = ""; it.deleted = true; tombstones.add(it); } }
            // Apply stated tombstones directly without re-triggering the guard.
            Map<String, Item> local = buildLocalItems(c, id, cats);
            for (Item t : tombstones) if (allowedCategory(cats, t.cat)) local.put(t.key, t);
            Plan plan = new Plan();
            List<String> sorted = new ArrayList<>(local.keySet()); Collections.sort(sorted);
            for (String k : sorted) plan.items.add(local.get(k));
            st.put("heldTombstones", new JSONArray()); saveState(c, st);
            applyItems(c, id, st, plan, cats);
            return true;
        } catch (Exception e) { return false; }
    }

    static boolean allowedCategory(List<String> cats, String cat) { return cats.contains(cat); }

    static synchronized void stopChannel() {
        channelStarted = false;
        if (channel != null) { try { channel.shutdown(); } catch (Exception ignored) {} }
        channel = null;
    }
}
