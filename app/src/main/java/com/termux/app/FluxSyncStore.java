package com.termux.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.text.TextUtils;

import com.termux.shared.termux.settings.preferences.TermuxAppSharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

/** Android persistence and local profile/settings adaptation for FluxShell Sync v1. */
final class FluxSyncStore {
    private static final String SYNC_PREFS = "flux_sync_v1";
    private static final String PROFILE_PREFS = "flux_ssh_profiles";
    private FluxSyncStore() {}

    static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(SYNC_PREFS, Context.MODE_PRIVATE);
    }

    private static SharedPreferences profilePrefs(Context context) {
        return context.getSharedPreferences(PROFILE_PREFS, Context.MODE_PRIVATE);
    }

    // ---------- Device identity metadata ----------

    static String deviceId(Context context) {
        SharedPreferences p = prefs(context);
        String id = p.getString("device_id", "");
        if (!FluxSyncValidation.validDeviceId(id)) {
            id = UUID.randomUUID().toString().replace("-", "");
            p.edit().putString("device_id", id).apply();
        }
        return id;
    }

    static String defaultDeviceName(Context context) {
        String name = FluxSyncValidation.cleanName(Build.MODEL == null ? "" : Build.MODEL, 64);
        if (name.isEmpty()) name = "Android";
        if (name.length() < 1) name = "Android";
        return name.length() > 64 ? name.substring(0, 64) : name;
    }

    static String deviceName(Context context) {
        String stored = FluxSyncValidation.cleanName(prefs(context).getString("device_name", ""), 64);
        if (stored.isEmpty()) stored = defaultDeviceName(context);
        return stored.length() > 64 ? stored.substring(0, 64) : stored;
    }

    static void setDeviceName(Context context, String name) {
        String cleaned = FluxSyncValidation.cleanName(name, 64);
        if (cleaned.isEmpty()) throw new IllegalArgumentException("Device name required");
        prefs(context).edit().putString("device_name", cleaned).apply();
    }

    static int storedServerPort(Context context) {
        int port = prefs(context).getInt("server_port", FluxSyncServer.DEFAULT_PORT);
        return port >= 1 && port <= 65535 ? port : FluxSyncServer.DEFAULT_PORT;
    }

    static void setStoredServerPort(Context context, int port) {
        if (port >= 1 && port <= 65535) prefs(context).edit().putInt("server_port", port).apply();
    }

    static boolean autoSync(Context context) {
        return prefs(context).getBoolean("auto_sync", false);
    }

    static void setAutoSync(Context context, boolean enabled) {
        prefs(context).edit().putBoolean("auto_sync", enabled).apply();
    }

    // ---------- Synced settings ----------

    static int currentFontSize(Context context) {
        try {
            TermuxAppSharedPreferences preferences = TermuxAppSharedPreferences.build(context, false);
            if (preferences != null) return preferences.getFontSize();
        } catch (Exception ignored) {}
        return prefs(context).getInt("settings_font_size", 15);
    }

    static void setFontSize(Context context, int size) {
        try {
            TermuxAppSharedPreferences preferences = TermuxAppSharedPreferences.build(context, false);
            if (preferences != null) { preferences.setFontSize(size); return; }
        } catch (Exception ignored) {}
        prefs(context).edit().putInt("settings_font_size", size).apply();
    }

    static FluxSyncedSettings settings(Context context) {
        SharedPreferences sp = prefs(context);
        int currentFont = currentFontSize(context);
        FluxSyncedSettings s = new FluxSyncedSettings();
        String shell = sp.getString("settings_default_shell", "PowerShell");
        s.defaultShell = FluxSyncMerge.containsShell(shell) ? shell : "PowerShell";
        s.confirmDelete = sp.getBoolean("settings_confirm_delete", true);
        s.updatedAt = sp.getLong("settings_updated_at", 0L);
        if (!sp.contains("settings_font_size")) {
            s.fontSize = currentFont;
            sp.edit().putInt("settings_font_size", currentFont).apply();
        } else {
            s.fontSize = sp.getInt("settings_font_size", currentFont);
            if (currentFont != s.fontSize) {
                s.fontSize = currentFont;
                s.updatedAt = System.currentTimeMillis();
                sp.edit().putInt("settings_font_size", currentFont).putLong("settings_updated_at", s.updatedAt).apply();
            }
        }
        return s;
    }

    static void noteLocalFontChanged(Context context) {
        SharedPreferences sp = prefs(context);
        int current = currentFontSize(context);
        int stored = sp.getInt("settings_font_size", current);
        if (current != stored) {
            sp.edit().putInt("settings_font_size", current)
                .putLong("settings_updated_at", System.currentTimeMillis()).apply();
        }
    }

    static void setConfirmDelete(Context context, boolean confirm) {
        prefs(context).edit().putBoolean("settings_confirm_delete", confirm)
            .putLong("settings_updated_at", System.currentTimeMillis()).apply();
    }

    static boolean confirmDelete(Context context) {
        return prefs(context).getBoolean("settings_confirm_delete", true);
    }

    static void applySettings(Context context, FluxSyncedSettings remote) {
        if (remote == null) return;
        int targetFont = Math.max(10, Math.min(32, remote.fontSize));
        int actualFont = targetFont;
        try {
            TermuxAppSharedPreferences preferences = TermuxAppSharedPreferences.build(context, false);
            if (preferences != null) {
                if (preferences.getFontSize() != targetFont) preferences.setFontSize(targetFont);
                actualFont = preferences.getFontSize();
            }
        } catch (Exception ignored) {}
        prefs(context).edit()
            .putString("settings_default_shell", FluxSyncMerge.containsShell(remote.defaultShell) ? remote.defaultShell : "PowerShell")
            .putInt("settings_font_size", actualFont)
            .putBoolean("settings_confirm_delete", remote.confirmDelete)
            .putLong("settings_updated_at", remote.updatedAt)
            .apply();
    }

    // ---------- Profiles and tombstones ----------

    static Map<String, Long> loadTombstones(Context context) {
        Map<String, Long> out = new LinkedHashMap<>();
        String raw = prefs(context).getString("tombstones", "");
        if (raw == null || raw.isEmpty()) return out;
        try {
            Map<String, Object> map = FluxSyncJson.parseObject(raw);
            for (Map.Entry<String, Object> entry : map.entrySet()) out.put(entry.getKey(), FluxSyncJson.longValue(entry.getValue(), 0L));
        } catch (Exception ignored) {}
        return out;
    }

    static void saveTombstones(Context context, Map<String, Long> tombstones) {
        StringBuilder out = new StringBuilder("{");
        boolean first = true;
        if (tombstones != null) {
            for (Map.Entry<String, Long> entry : tombstones.entrySet()) {
                if (!first) out.append(',');
                first = false;
                out.append(FluxSyncJson.quote(entry.getKey())).append(':').append(entry.getValue() == null ? 0L : entry.getValue());
            }
        }
        out.append('}');
        prefs(context).edit().putString("tombstones", out.toString()).apply();
    }

    static JSONArray normalizeLocalProfiles(Context context) {
        SharedPreferences sp = profilePrefs(context);
        JSONArray profiles;
        try { profiles = new JSONArray(sp.getString("profiles", "[]")); }
        catch (Exception e) { profiles = new JSONArray(); }
        boolean changed = false;
        try {
            if (FluxCodexHistoryIdentity.migrate(profiles)) changed = true;
            long now = System.currentTimeMillis();
            for (int i = 0; i < profiles.length(); i++) {
                JSONObject p = profiles.optJSONObject(i);
                if (p == null) continue;
                if (!p.has("updated_at")) {
                    p.put("updated_at", now);
                    changed = true;
                }
                if (p.optBoolean("persistent", false)) {
                    String session = p.optString("tmux_session", "");
                    if (!FluxSyncProfile.SESSION.matcher(session).matches()) {
                        p.put("tmux_session", FluxSyncProfile.defaultTmuxSession(p.optString("name", "")));
                        changed = true;
                    }
                }
            }
        } catch (Exception ignored) {}
        if (changed) sp.edit().putString("profiles", profiles.toString()).apply();
        return profiles;
    }

    private static String metadataSignature(JSONObject p) {
        TreeMap<String, String> values = new TreeMap<>();
        java.util.Iterator<String> keys = p.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            if ("updated_at".equals(key)) continue;
            Object value = p.opt(key);
            values.put(key, value == null || value == JSONObject.NULL ? "null" : String.valueOf(value));
        }
        StringBuilder out = new StringBuilder();
        for (Map.Entry<String, String> entry : values.entrySet()) {
            out.append(entry.getKey()).append('=').append(entry.getValue()).append('\n');
        }
        return out.toString();
    }

    static boolean saveProfiles(Context context, JSONArray updatedProfiles) {
        try {
            JSONArray old = normalizeLocalProfiles(context);
            Map<String, JSONObject> oldById = new HashMap<>();
            for (int i = 0; i < old.length(); i++) {
                JSONObject p = old.optJSONObject(i);
                if (p != null) oldById.put(p.optString("history_id"), p);
            }
            if (FluxCodexHistoryIdentity.migrate(updatedProfiles)) {
                // newly assigned IDs are persisted below
            }
            long now = System.currentTimeMillis();
            Set<String> newIds = new HashSet<>();
            for (int i = 0; i < updatedProfiles.length(); i++) {
                JSONObject p = updatedProfiles.optJSONObject(i);
                if (p == null) continue;
                String id = p.optString("history_id");
                if (!FluxCodexHistoryIdentity.valid(id)) {
                    id = FluxCodexHistoryIdentity.ensure(p);
                }
                newIds.add(id);
                if (p.optBoolean("persistent", false)) {
                    String session = p.optString("tmux_session", "");
                    if (!FluxSyncProfile.SESSION.matcher(session).matches())
                        p.put("tmux_session", FluxSyncProfile.defaultTmuxSession(p.optString("name", "")));
                }
                JSONObject previous = oldById.get(id);
                if (previous == null) {
                    if (p.optLong("updated_at", 0L) <= 0) p.put("updated_at", now);
                } else {
                    if (!metadataSignature(previous).equals(metadataSignature(p))) {
                        p.put("updated_at", now);
                    } else if (!p.has("updated_at")) {
                        p.put("updated_at", previous.optLong("updated_at", now));
                    }
                }
            }
            Map<String, Long> tombstones = loadTombstones(context);
            boolean tombChanged = false;
            for (String oldId : oldById.keySet()) {
                if (!newIds.contains(oldId)) {
                    tombstones.put(oldId, now);
                    tombChanged = true;
                }
            }
            SharedPreferences.Editor editor = profilePrefs(context).edit().putString("profiles", updatedProfiles.toString());
            boolean ok = editor.commit();
            if (!ok) return false;
            if (tombChanged) saveTombstones(context, tombstones);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static int sshOption(JSONObject p, String key, int fallback, int min, int max) {
        int value = p.optInt(key, fallback);
        return value >= min && value <= max ? value : fallback;
    }

    private static String targetAuthMode(JSONObject p) {
        try { return FluxSshAuthMode.forRole(p, "target"); }
        catch (Exception e) { return FluxSshAuthMode.AGENT; }
    }

    static FluxSyncPayload loadLocalPayload(Context context) {
        JSONArray profiles = normalizeLocalProfiles(context);
        Map<String, JSONObject> rawById = new LinkedHashMap<>();
        for (int i = 0; i < profiles.length(); i++) {
            JSONObject p = profiles.optJSONObject(i);
            if (p == null) continue;
            String id = p.optString("history_id", "");
            if (FluxCodexHistoryIdentity.valid(id)) rawById.put(id, p);
        }
        FluxSyncPayload payload = new FluxSyncPayload();
        payload.deviceId = deviceId(context);
        payload.deviceName = deviceName(context);
        payload.timestamp = System.currentTimeMillis();
        for (Map.Entry<String, JSONObject> entry : rawById.entrySet()) {
            JSONObject p = entry.getValue();
            try {
                FluxSyncProfile profile = new FluxSyncProfile();
                profile.id = entry.getKey();
                profile.name = p.optString("name", "");
                profile.host = p.optString("host", "");
                profile.user = p.optString("user", "");
                profile.port = p.optInt("port", 22);
                profile.key = "";
                profile.group = p.optString("group", "");
                profile.authMode = targetAuthMode(p);
                profile.jumpProfileId = null;
                if (p.optBoolean("jump_enabled", false)) {
                    String jid = p.optString("sync_jump_profile_id", "");
                    if (rawById.containsKey(jid) && !jid.equals(profile.id)) profile.jumpProfileId = jid;
                    else {
                        String jh = p.optString("jump_host", ""), ju = p.optString("jump_user", "");
                        int jp = p.optInt("jump_port", 22);
                        for (Map.Entry<String, JSONObject> candidate : rawById.entrySet()) {
                            if (candidate.getKey().equals(profile.id)) continue;
                            JSONObject c = candidate.getValue();
                            if (jh.equals(c.optString("host", "")) && ju.equals(c.optString("user", "")) && jp == c.optInt("port", 22)) {
                                profile.jumpProfileId = candidate.getKey();
                                break;
                            }
                        }
                    }
                }
                profile.keepAlive = sshOption(p, "keepalive", 30, 5, 120);
                profile.connectTimeout = sshOption(p, "connect_timeout", 10, 3, 60);
                profile.reconnectAttempts = sshOption(p, "retries", 5, 0, 10);
                profile.persistentTmux = p.optBoolean("persistent", false);
                profile.tmuxSession = FluxSyncProfile.effectiveTmuxSession(profile.name, profile.persistentTmux, p.optString("tmux_session", ""));
                profile.encryptedPassword = "";
                profile.encryptedPassphrase = "";
                profile.favorite = p.optBoolean("favorite", false);
                profile.updatedAt = Math.max(0L, p.optLong("updated_at", 0L));
                payload.profiles.add(profile.sanitized());
            } catch (Exception ignored) {}
        }
        payload.deletedProfiles.putAll(loadTombstones(context));
        payload.settings = settings(context);
        return payload;
    }

    static FluxSyncMergeOutcome mergeLocal(Context context, FluxSyncPayload remote) {
        FluxSyncPayload local = loadLocalPayload(context);
        FluxSyncMergeResult merge = FluxSyncMerge.merge(local, remote);

        JSONArray oldProfiles = normalizeLocalProfiles(context);
        Map<String, JSONObject> oldById = new HashMap<>();
        for (int i = 0; i < oldProfiles.length(); i++) {
            JSONObject p = oldProfiles.optJSONObject(i);
            if (p != null) oldById.put(p.optString("history_id"), p);
        }
        Map<String, FluxSyncProfile> mergedById = new HashMap<>();
        for (FluxSyncProfile p : merge.profiles) mergedById.put(p.id, p);
        long now = System.currentTimeMillis();
        JSONArray nextProfiles = new JSONArray();
        try {
            for (FluxSyncProfile m : merge.profiles) {
                JSONObject old = oldById.get(m.id);
                JSONObject p;
                if (old != null) p = new JSONObject(old.toString());
                else p = new JSONObject();
                p.put("history_id", m.id);
                p.put("name", m.name);
                p.put("host", m.host);
                p.put("user", m.user);
                p.put("port", m.port);
                p.put("group", m.group == null ? "" : m.group);
                p.put("persistent", m.persistentTmux);
                p.put("native_tmux", m.persistentTmux);
                p.put("retries", Math.max(0, Math.min(10, m.reconnectAttempts)));
                p.put("keepalive", Math.max(5, Math.min(120, m.keepAlive)));
                p.put("connect_timeout", Math.max(3, Math.min(60, m.connectTimeout)));
                p.put("favorite", m.favorite);
                p.put("updated_at", Math.max(0L, m.updatedAt));
                p.put("tmux_session", FluxSyncProfile.effectiveTmuxSession(m.name, m.persistentTmux, m.tmuxSession));
                if (old == null) {
                    if (FluxSshAuthMode.KEY.equals(m.authMode) || FluxSshAuthMode.AGENT.equals(m.authMode)) {
                        p.put("auth_mode", FluxSshAuthMode.AGENT);
                        p.put("use_agent", true);
                    } else if (FluxSshAuthMode.PASSWORD.equals(m.authMode)) {
                        p.put("auth_mode", FluxSshAuthMode.PASSWORD);
                        p.put("use_agent", false);
                    } else {
                        p.put("auth_mode", FluxSshAuthMode.AGENT);
                        p.put("use_agent", true);
                    }
                    p.put("jump_auth_mode", FluxSshAuthMode.AGENT);
                    p.put("jump_enabled", false);
                    p.put("jump_host", "");
                    p.put("jump_user", "");
                    p.put("jump_port", 22);
                    p.put("sync_jump_profile_id", "");
                }
                boolean hasSyncedJump = old != null && !old.optString("sync_jump_profile_id", "").isEmpty();
                if (m.jumpProfileId != null) {
                    FluxSyncProfile target = mergedById.get(m.jumpProfileId);
                    if (target != null && !target.id.equals(m.id)) {
                        p.put("jump_enabled", true);
                        p.put("jump_host", target.host);
                        p.put("jump_user", target.user);
                        p.put("jump_port", target.port);
                        p.put("sync_jump_profile_id", target.id);
                    } else if (old == null || hasSyncedJump) {
                        p.put("jump_enabled", false);
                        p.put("sync_jump_profile_id", "");
                    }
                } else if (old == null) {
                    p.put("sync_jump_profile_id", "");
                } else if (hasSyncedJump) {
                    p.put("jump_enabled", false);
                    p.put("sync_jump_profile_id", "");
                }
                nextProfiles.put(p);
            }
        } catch (Exception e) {
            throw new IllegalStateException("Cannot apply sync profiles", e);
        }
        for (Map.Entry<String, JSONObject> entry : oldById.entrySet()) {
            if (!mergedById.containsKey(entry.getKey())) {
                try { FluxSshProfileCredentials.retire(context, entry.getValue()); } catch (Exception ignored) {}
            }
        }
        profilePrefs(context).edit().putString("profiles", nextProfiles.toString()).commit();
        saveTombstones(context, merge.deletedProfiles);
        applySettings(context, merge.settings);
        FluxSyncPayload responsePayload = FluxSyncMerge.payloadOf(merge, deviceId(context), deviceName(context), System.currentTimeMillis());
        responsePayload.timestamp = now;
        return new FluxSyncMergeOutcome(responsePayload, merge.conflicts, merge.added, merge.updated, merge.removed);
    }

    // ---------- Trusted devices and history ----------

    private static String serializeDevices(List<FluxSyncDevice> devices) {
        StringBuilder out = new StringBuilder("[");
        for (int i = 0; i < devices.size(); i++) {
            if (i > 0) out.append(',');
            FluxSyncDevice d = devices.get(i);
            out.append("{\"Id\":").append(FluxSyncJson.quote(d.id));
            out.append(",\"Name\":").append(FluxSyncJson.quote(d.name));
            out.append(",\"PublicKey\":").append(FluxSyncJson.quote(d.publicKey));
            out.append(",\"Host\":").append(FluxSyncJson.quote(d.host));
            out.append(",\"Port\":").append(d.port);
            out.append(",\"TrustedAt\":").append(d.trustedAt);
            out.append(",\"LastSeen\":").append(d.lastSeen);
            out.append(",\"AutoSync\":").append(d.autoSync).append('}');
        }
        return out.append(']').toString();
    }

    @SuppressWarnings("unchecked")
    static List<FluxSyncDevice> loadDevices(Context context) {
        List<FluxSyncDevice> devices = new ArrayList<>();
        String raw = prefs(context).getString("trusted_devices", "");
        if (raw == null || raw.isEmpty()) return devices;
        try {
            Object parsed = FluxSyncJson.parse(raw);
            if (!(parsed instanceof List)) return devices;
            for (Object item : (List<Object>) parsed) {
                if (!(item instanceof Map)) continue;
                Map<String, Object> m = (Map<String, Object>) item;
                FluxSyncDevice d = new FluxSyncDevice();
                d.id = FluxSyncJson.string(m.get("Id"), "");
                d.name = FluxSyncJson.string(m.get("Name"), "FluxShell device");
                d.publicKey = FluxSyncJson.string(m.get("PublicKey"), "");
                d.host = FluxSyncJson.string(m.get("Host"), "");
                d.port = FluxSyncJson.intValue(m.get("Port"), 0);
                d.trustedAt = FluxSyncJson.longValue(m.get("TrustedAt"), 0L);
                d.lastSeen = FluxSyncJson.longValue(m.get("LastSeen"), 0L);
                d.autoSync = FluxSyncJson.bool(m.get("AutoSync"), false);
                if (!d.id.isEmpty() && !d.publicKey.isEmpty()) devices.add(d);
            }
        } catch (Exception ignored) {}
        return devices;
    }

    static void saveDevices(Context context, List<FluxSyncDevice> devices) {
        prefs(context).edit().putString("trusted_devices", serializeDevices(devices)).apply();
    }

    static void trustDevice(Context context, FluxSyncDevice device) {
        if (device == null || device.id.isEmpty()) return;
        List<FluxSyncDevice> devices = loadDevices(context);
        List<FluxSyncDevice> next = new ArrayList<>();
        next.add(device);
        for (FluxSyncDevice existing : devices) if (!existing.id.equals(device.id)) next.add(existing);
        saveDevices(context, next);
    }

    static FluxSyncDevice lookupTrusted(Context context, String id) {
        if (id == null) return null;
        for (FluxSyncDevice device : loadDevices(context)) if (id.equals(device.id)) return device;
        return null;
    }

    static void updateLastSeen(Context context, String id, long time) {
        List<FluxSyncDevice> devices = loadDevices(context);
        boolean changed = false;
        for (FluxSyncDevice d : devices) {
            if (id.equals(d.id)) { d.lastSeen = time; changed = true; }
        }
        if (changed) saveDevices(context, devices);
    }

    static void revokeDevice(Context context, String id, String summary) {
        List<FluxSyncDevice> devices = loadDevices(context);
        String name = null;
        List<FluxSyncDevice> next = new ArrayList<>();
        for (FluxSyncDevice d : devices) {
            if (id.equals(d.id)) name = d.name; else next.add(d);
        }
        saveDevices(context, next);
        if (name != null) addHistory(context, new FluxSyncHistoryEntry(System.currentTimeMillis(), name, "trust", "revoked",
            summary == null || summary.isEmpty() ? "Trust revoked" : summary, 0));
    }

    static List<FluxSyncHistoryEntry> loadHistory(Context context) {
        List<FluxSyncHistoryEntry> entries = new ArrayList<>();
        String raw = prefs(context).getString("sync_history", "");
        if (raw == null || raw.isEmpty()) return entries;
        try {
            Object parsed = FluxSyncJson.parse(raw);
            if (!(parsed instanceof List)) return entries;
            for (Object item : (List<Object>) parsed) {
                if (!(item instanceof Map)) continue;
                Map<String, Object> m = (Map<String, Object>) item;
                FluxSyncHistoryEntry e = new FluxSyncHistoryEntry();
                e.time = FluxSyncJson.longValue(m.get("Time"), 0L);
                e.deviceName = FluxSyncJson.string(m.get("DeviceName"), "");
                e.direction = FluxSyncJson.string(m.get("Direction"), "");
                e.status = FluxSyncJson.string(m.get("Status"), "");
                e.summary = FluxSyncJson.string(m.get("Summary"), "");
                e.conflicts = FluxSyncJson.intValue(m.get("Conflicts"), 0);
                entries.add(e);
            }
        } catch (Exception ignored) {}
        return entries;
    }

    static void addHistory(Context context, FluxSyncHistoryEntry entry) {
        List<FluxSyncHistoryEntry> entries = loadHistory(context);
        entries.add(0, entry);
        if (entries.size() > 100) entries = new ArrayList<>(entries.subList(0, 100));
        StringBuilder out = new StringBuilder("[");
        for (int i = 0; i < entries.size(); i++) {
            if (i > 0) out.append(',');
            FluxSyncHistoryEntry e = entries.get(i);
            out.append("{\"Time\":").append(e.time);
            out.append(",\"DeviceName\":").append(FluxSyncJson.quote(e.deviceName));
            out.append(",\"Direction\":").append(FluxSyncJson.quote(e.direction));
            out.append(",\"Status\":").append(FluxSyncJson.quote(e.status));
            out.append(",\"Summary\":").append(FluxSyncJson.quote(e.summary));
            out.append(",\"Conflicts\":").append(e.conflicts).append('}');
        }
        out.append(']');
        prefs(context).edit().putString("sync_history", out.toString()).apply();
    }
}
