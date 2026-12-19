package com.termux.app;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

final class FluxSyncProfile {
    String id = "";
    String name = "";
    String host = "";
    String user = "";
    int port = 22;
    String key = "";
    String group = "";
    String authMode = "agent";
    String jumpProfileId;
    int keepAlive = 30;
    int connectTimeout = 10;
    int reconnectAttempts = 3;
    boolean persistentTmux;
    String tmuxSession = "";
    String encryptedPassword = "";
    String encryptedPassphrase = "";
    boolean favorite;
    long updatedAt;

    FluxSyncProfile copy() {
        FluxSyncProfile p = new FluxSyncProfile();
        p.id = id; p.name = name; p.host = host; p.user = user; p.port = port; p.key = key;
        p.group = group; p.authMode = authMode; p.jumpProfileId = jumpProfileId;
        p.keepAlive = keepAlive; p.connectTimeout = connectTimeout;
        p.reconnectAttempts = reconnectAttempts; p.persistentTmux = persistentTmux;
        p.tmuxSession = tmuxSession; p.encryptedPassword = encryptedPassword;
        p.encryptedPassphrase = encryptedPassphrase; p.favorite = favorite; p.updatedAt = updatedAt;
        return p;
    }

    FluxSyncProfile sanitized() {
        FluxSyncProfile p = copy();
        p.key = "";
        p.encryptedPassword = "";
        p.encryptedPassphrase = "";
        return p;
    }

    static final Pattern SESSION = Pattern.compile("[A-Za-z0-9_-]{1,48}");

    static String defaultTmuxSession(String name) {
        String cleaned = name == null ? "" : name.replaceAll("[^A-Za-z0-9_-]+", "_");
        int start = 0, end = cleaned.length();
        while (start < end && cleaned.charAt(start) == '_') start++;
        while (end > start && cleaned.charAt(end - 1) == '_') end--;
        cleaned = cleaned.substring(start, end);
        if (cleaned.isEmpty()) cleaned = "workspace";
        String result = "flux_" + cleaned;
        return result.length() > 48 ? result.substring(0, 48) : result;
    }

    static String effectiveTmuxSession(String name, boolean persistent, String configured) {
        if (!persistent) return "";
        if (configured != null && SESSION.matcher(configured).matches()) return configured;
        return defaultTmuxSession(name);
    }
}

final class FluxSyncedSettings {
    String defaultShell = "PowerShell";
    int fontSize = 15;
    boolean confirmDelete = true;
    long updatedAt;

    FluxSyncedSettings copy() {
        FluxSyncedSettings s = new FluxSyncedSettings();
        s.defaultShell = defaultShell; s.fontSize = fontSize;
        s.confirmDelete = confirmDelete; s.updatedAt = updatedAt;
        return s;
    }
}

final class FluxSyncPayload {
    String deviceId = "";
    String deviceName = "";
    long timestamp;
    final List<FluxSyncProfile> profiles = new ArrayList<>();
    final Map<String, Long> deletedProfiles = new LinkedHashMap<>();
    FluxSyncedSettings settings = new FluxSyncedSettings();

    FluxSyncPayload copy() {
        FluxSyncPayload p = new FluxSyncPayload();
        p.deviceId = deviceId; p.deviceName = deviceName; p.timestamp = timestamp;
        for (FluxSyncProfile profile : profiles) if (profile != null) p.profiles.add(profile.copy());
        p.deletedProfiles.putAll(deletedProfiles);
        p.settings = settings == null ? new FluxSyncedSettings() : settings.copy();
        return p;
    }
}

final class FluxSyncDevice {
    String id = "";
    String name = "";
    String publicKey = "";
    String host = "";
    int port;
    long trustedAt;
    long lastSeen;
    boolean autoSync;

    FluxSyncDevice() {}

    FluxSyncDevice(String id, String name, String publicKey, String host, int port, long trustedAt, long lastSeen, boolean autoSync) {
        this.id = id; this.name = name; this.publicKey = publicKey; this.host = host; this.port = port;
        this.trustedAt = trustedAt; this.lastSeen = lastSeen; this.autoSync = autoSync;
    }
}

final class FluxSyncHistoryEntry {
    long time;
    String deviceName = "";
    String direction = "";
    String status = "";
    String summary = "";
    int conflicts;

    FluxSyncHistoryEntry() {}

    FluxSyncHistoryEntry(long time, String deviceName, String direction, String status, String summary, int conflicts) {
        this.time = time; this.deviceName = deviceName; this.direction = direction;
        this.status = status; this.summary = summary; this.conflicts = conflicts;
    }
}

final class FluxSyncDiscoveredDevice {
    final String deviceId, name, host;
    final int syncPort;
    FluxSyncDiscoveredDevice(String deviceId, String name, String host, int syncPort) {
        this.deviceId = deviceId; this.name = name; this.host = host; this.syncPort = syncPort;
    }
}

final class FluxSyncMergeResult {
    final List<FluxSyncProfile> profiles = new ArrayList<>();
    final Map<String, Long> deletedProfiles = new LinkedHashMap<>();
    FluxSyncedSettings settings = new FluxSyncedSettings();
    int conflicts, added, updated, removed;
}

final class FluxSyncPairResult {
    final FluxSyncDevice device;
    final String confirmation;
    FluxSyncPairResult(FluxSyncDevice device, String confirmation) {
        this.device = device; this.confirmation = confirmation;
    }
}

final class FluxSyncSyncResult {
    final FluxSyncPayload payload;
    final int conflicts, added, updated, removed;
    final long serverTimestamp;
    FluxSyncSyncResult(FluxSyncPayload payload, int conflicts, int added, int updated, int removed, long serverTimestamp) {
        this.payload = payload; this.conflicts = conflicts; this.added = added;
        this.updated = updated; this.removed = removed; this.serverTimestamp = serverTimestamp;
    }
}

final class FluxSyncMergeOutcome {
    final FluxSyncPayload payload;
    final int conflicts, added, updated, removed;
    FluxSyncMergeOutcome(FluxSyncPayload payload, int conflicts, int added, int updated, int removed) {
        this.payload = payload; this.conflicts = conflicts; this.added = added;
        this.updated = updated; this.removed = removed;
    }
}

final class FluxSyncValidation {
    private FluxSyncValidation() {}
    static String cleanName(String value, int max) {
        if (value == null) return "";
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < value.length() && out.length() < max; i++) {
            char c = value.charAt(i);
            if (c == '\n' || c == '\t' || (!Character.isISOControl(c) && Character.getType(c) != Character.FORMAT)) out.append(c);
        }
        return out.toString().trim();
    }
    static boolean validDeviceId(String id) {
        if (id == null) return false;
        int n = id.length();
        if (n < 8 || n > 64) return false;
        for (int i = 0; i < n; i++) {
            char c = id.charAt(i);
            boolean ascii = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9');
            if (!ascii) return false;
        }
        return true;
    }
    static String upper(String value) { return value == null ? "" : value.toUpperCase(Locale.ROOT); }
}
