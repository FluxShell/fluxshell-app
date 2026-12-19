package com.termux.app;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Deterministic merge matching DesktopState.MergeWith in FluxShell Desktop alpha.7. */
final class FluxSyncMerge {
    private FluxSyncMerge() {}

    static final String[] SHELLS = {"PowerShell", "CMD", "WSL"};

    static FluxSyncMergeResult merge(FluxSyncPayload localPayload, FluxSyncPayload remotePayload) {
        FluxSyncPayload local = localPayload == null ? new FluxSyncPayload() : localPayload;
        FluxSyncPayload remote = remotePayload == null ? new FluxSyncPayload() : remotePayload;
        FluxSyncMergeResult result = new FluxSyncMergeResult();

        Map<String, FluxSyncProfile> localProfiles = new LinkedHashMap<>();
        for (FluxSyncProfile p : local.profiles) {
            if (p == null) continue;
            localProfiles.put(p.id, p.sanitized());
        }
        Map<String, Long> localDeleted = new LinkedHashMap<>(local.deletedProfiles);
        Map<String, Long> deleted = new LinkedHashMap<>();
        for (Map.Entry<String, Long> entry : localDeleted.entrySet()) deleted.put(entry.getKey(), entry.getValue());

        for (Map.Entry<String, Long> entry : remote.deletedProfiles.entrySet()) {
            Long current = deleted.get(entry.getKey());
            long incoming = entry.getValue() == null ? 0L : entry.getValue();
            if (current == null || incoming > current) deleted.put(entry.getKey(), incoming);
        }

        Map<String, FluxSyncProfile> remoteProfiles = new LinkedHashMap<>();
        for (FluxSyncProfile p : remote.profiles) {
            if (p == null) continue;
            if (remoteProfiles.containsKey(p.id)) continue;
            FluxSyncProfile safe = p.sanitized();
            safe.updatedAt = Math.max(0L, safe.updatedAt);
            remoteProfiles.put(safe.id, safe);
        }

        Set<String> ids = new LinkedHashSet<>(localProfiles.keySet());
        ids.addAll(remoteProfiles.keySet());
        Map<String, FluxSyncProfile> merged = new LinkedHashMap<>();

        for (String id : ids) {
            FluxSyncProfile localProfile = localProfiles.get(id);
            FluxSyncProfile remoteProfile = remoteProfiles.get(id);
            long localTomb = local.deletedProfiles.containsKey(id) && local.deletedProfiles.get(id) != null ? local.deletedProfiles.get(id) : 0L;
            long remoteTomb = remote.deletedProfiles.containsKey(id) && remote.deletedProfiles.get(id) != null ? remote.deletedProfiles.get(id) : 0L;
            long tomb = Math.max(localTomb, remoteTomb);
            long localTime = localProfile == null ? 0L : localProfile.updatedAt;
            long remoteTime = remoteProfile == null ? 0L : remoteProfile.updatedAt;

            if (tomb > 0 && tomb >= Math.max(localTime, remoteTime)) {
                if (localProfile != null) result.removed++;
                deleted.put(id, tomb);
                continue;
            }

            if (localProfile == null && remoteProfile == null) continue;
            FluxSyncProfile chosen;
            if (localProfile == null) {
                chosen = remoteProfile;
                result.added++;
            } else if (remoteProfile == null) {
                chosen = localProfile;
            } else {
                if (localTime != remoteTime) {
                    if (localTime > remoteTime) {
                        chosen = localProfile;
                    } else {
                        chosen = remoteProfile;
                        result.updated++;
                    }
                } else {
                    String left = FluxSyncJson.serializeProfile(localProfile.sanitized());
                    String right = FluxSyncJson.serializeProfile(remoteProfile.sanitized());
                    if (left.equals(right)) {
                        chosen = localProfile;
                    } else {
                        result.conflicts++;
                        if (left.compareTo(right) >= 0) {
                            chosen = localProfile;
                        } else {
                            chosen = remoteProfile;
                            result.updated++;
                        }
                    }
                }
            }
            merged.put(id, chosen.sanitized());
        }

        List<FluxSyncProfile> ordered = new ArrayList<>(merged.values());
        Collections.sort(ordered, (a, b) -> {
            int group = String.CASE_INSENSITIVE_ORDER.compare(a.group == null ? "" : a.group, b.group == null ? "" : b.group);
            if (group != 0) return group;
            return String.CASE_INSENSITIVE_ORDER.compare(a.name == null ? "" : a.name, b.name == null ? "" : b.name);
        });
        result.profiles.addAll(ordered);
        result.deletedProfiles.putAll(deleted);

        FluxSyncedSettings localSettings = local.settings == null ? new FluxSyncedSettings() : local.settings;
        FluxSyncedSettings chosenSettings = localSettings.copy();
        FluxSyncedSettings remoteSettings = remote.settings;
        if (remoteSettings != null && remoteSettings.updatedAt > chosenSettings.updatedAt) {
            FluxSyncedSettings next = new FluxSyncedSettings();
            next.defaultShell = containsShell(remoteSettings.defaultShell) ? remoteSettings.defaultShell : chosenSettings.defaultShell;
            next.fontSize = Math.max(10, Math.min(32, remoteSettings.fontSize));
            next.confirmDelete = remoteSettings.confirmDelete;
            next.updatedAt = remoteSettings.updatedAt;
            chosenSettings = next;
        }
        result.settings = chosenSettings;
        return result;
    }

    static boolean containsShell(String value) {
        if (value == null) return false;
        for (String shell : SHELLS) if (shell.equals(value)) return true;
        return false;
    }

    static FluxSyncPayload payloadOf(FluxSyncMergeResult result, String deviceId, String deviceName, long timestamp) {
        FluxSyncPayload payload = new FluxSyncPayload();
        payload.deviceId = deviceId == null ? "" : deviceId;
        payload.deviceName = deviceName == null ? "" : deviceName;
        payload.timestamp = timestamp;
        for (FluxSyncProfile p : result.profiles) payload.profiles.add(p.sanitized());
        payload.deletedProfiles.putAll(result.deletedProfiles);
        payload.settings = result.settings == null ? new FluxSyncedSettings() : result.settings.copy();
        return payload;
    }
}
