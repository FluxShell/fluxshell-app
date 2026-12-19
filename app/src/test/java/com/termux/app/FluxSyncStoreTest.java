package com.termux.app;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.List;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 28, application = android.app.Application.class)
public class FluxSyncStoreTest {
    private Context context;

    @Before public void setUp() {
        context = RuntimeEnvironment.getApplication();
        FluxSyncStore.prefs(context).edit().clear().commit();
        context.getSharedPreferences("flux_ssh_profiles", Context.MODE_PRIVATE).edit().clear().commit();
    }

    private JSONObject profile(String name, String host) throws Exception {
        JSONObject p = new JSONObject();
        p.put("name", name).put("host", host).put("user", "root").put("port", 22)
            .put("identity", "local_key").put("auth_mode", "key").put("use_agent", false)
            .put("credential_id", FluxSshProfileCredentials.newId()).put("credential_owner", "local")
            .put("persistent", true).put("favorite", false).put("retries", 4)
            .put("keepalive", 20).put("connect_timeout", 12);
        return p;
    }

    @Test public void newChangedDeletedProfilesCreateMetadataAndTombstones() throws Exception {
        JSONArray profiles = new JSONArray();
        JSONObject p = profile("Lab <server>", "10.0.0.1");
        profiles.put(p);
        assertTrue(FluxSyncStore.saveProfiles(context, profiles));
        JSONArray saved = FluxSyncStore.normalizeLocalProfiles(context);
        JSONObject first = saved.getJSONObject(0);
        String id = first.getString("history_id");
        assertTrue(FluxCodexHistoryIdentity.valid(id));
        assertTrue(first.getLong("updated_at") > 0);
        assertEquals("flux_Lab_server", first.getString("tmux_session"));

        FluxSyncPayload payload = FluxSyncStore.loadLocalPayload(context);
        assertEquals(1, payload.profiles.size());
        FluxSyncProfile synced = payload.profiles.get(0);
        assertEquals(id, synced.id);
        assertEquals("key", synced.authMode);
        assertEquals("flux_Lab_server", synced.tmuxSession);
        assertEquals("", synced.key);
        String json = FluxSyncJson.serializePayload(payload);
        assertFalse(json.contains("local_key"));
        assertFalse(json.contains("credential_id"));

        // Change metadata: timestamp must advance.
        first.put("updated_at", 1000L);
        context.getSharedPreferences("flux_ssh_profiles", Context.MODE_PRIVATE).edit().putString("profiles", saved.toString()).commit();
        JSONArray changed = new JSONArray(saved.toString());
        changed.getJSONObject(0).put("name", "Lab renamed");
        assertTrue(FluxSyncStore.saveProfiles(context, changed));
        JSONObject after = FluxSyncStore.normalizeLocalProfiles(context).getJSONObject(0);
        assertTrue(after.getLong("updated_at") > 1000L);
        assertEquals("Lab renamed", after.getString("name"));

        // Delete: tombstone is stored and propagates in payload.
        assertTrue(FluxSyncStore.saveProfiles(context, new JSONArray()));
        assertEquals(1, FluxSyncStore.loadTombstones(context).size());
        assertTrue(FluxSyncStore.loadTombstones(context).containsKey(id));
        assertTrue(FluxSyncStore.loadLocalPayload(context).deletedProfiles.containsKey(id));
    }

    @Test public void mergeAppliesRemoteProfilesSanitizesAndPreservesLocalSecrets() throws Exception {
        JSONArray profiles = new JSONArray();
        JSONObject local = profile("Existing", "10.0.0.5");
        profiles.put(local);
        assertTrue(FluxSyncStore.saveProfiles(context, profiles));
        String existingId = FluxSyncStore.normalizeLocalProfiles(context).getJSONObject(0).getString("history_id");

        long now = System.currentTimeMillis() + 5000;
        FluxSyncPayload remote = new FluxSyncPayload();
        remote.deviceId = "desktop0001"; remote.deviceName = "PC"; remote.timestamp = now;
        FluxSyncProfile remoteExisting = new FluxSyncProfile();
        remoteExisting.id = existingId; remoteExisting.name = "From Desktop"; remoteExisting.host = "10.0.0.5";
        remoteExisting.user = "root"; remoteExisting.port = 22; remoteExisting.updatedAt = now;
        remoteExisting.key = "/remote/private/key"; remoteExisting.encryptedPassword = "secret";
        remoteExisting.authMode = "key"; remoteExisting.persistentTmux = true; remoteExisting.tmuxSession = "flux_shared";
        remoteExisting.group = "Work"; remoteExisting.keepAlive = 45; remoteExisting.connectTimeout = 15; remoteExisting.reconnectAttempts = 7;
        remote.profiles.add(remoteExisting);
        FluxSyncProfile newRemote = new FluxSyncProfile();
        newRemote.id = "99999999-9999-4999-8999-999999999999"; newRemote.name = "New"; newRemote.host = "10.0.0.9";
        newRemote.user = "admin"; newRemote.port = 2200; newRemote.updatedAt = now; newRemote.persistentTmux = true;
        newRemote.tmuxSession = "flux_new"; newRemote.authMode = "password"; newRemote.key = "/secret";
        remote.profiles.add(newRemote);
        remote.settings.defaultShell = "WSL"; remote.settings.fontSize = 20;
        remote.settings.confirmDelete = false; remote.settings.updatedAt = now;

        FluxSyncMergeOutcome outcome = FluxSyncStore.mergeLocal(context, remote);
        assertEquals(1, outcome.added);
        assertEquals(1, outcome.updated);
        assertEquals(2, outcome.payload.profiles.size());

        JSONArray stored = FluxSyncStore.normalizeLocalProfiles(context);
        assertEquals(2, stored.length());
        JSONObject updatedExisting = null, added = null;
        for (int i = 0; i < stored.length(); i++) {
            JSONObject p = stored.getJSONObject(i);
            if (existingId.equals(p.getString("history_id"))) updatedExisting = p;
            else added = p;
        }
        assertNotNull(updatedExisting);
        assertEquals("From Desktop", updatedExisting.getString("name"));
        assertEquals("local_key", updatedExisting.getString("identity"));
        assertEquals("local", updatedExisting.getString("credential_owner"));
        assertEquals("Work", updatedExisting.getString("group"));
        assertEquals("flux_shared", updatedExisting.getString("tmux_session"));
        assertNotNull(added);
        assertEquals("New", added.getString("name"));
        assertEquals("password", added.getString("auth_mode"));
        assertFalse(added.has("identity"));
        String all = stored.toString();
        assertFalse(all.contains("/remote/private/key"));
        assertFalse(all.contains("secret"));

        FluxSyncedSettings settings = FluxSyncStore.settings(context);
        assertEquals("WSL", settings.defaultShell);
        assertEquals(20, FluxSyncStore.currentFontSize(context));
        assertFalse(settings.confirmDelete);
        assertFalse(FluxSyncStore.confirmDelete(context));

        // A newer tombstone removes a profile and survives the rewrite.
        FluxSyncPayload delete = new FluxSyncPayload();
        delete.timestamp = now + 10000;
        delete.deletedProfiles.put("99999999-9999-4999-8999-999999999999", now + 10000);
        FluxSyncMergeOutcome removed = FluxSyncStore.mergeLocal(context, delete);
        assertEquals(1, removed.removed);
        assertEquals(1, FluxSyncStore.normalizeLocalProfiles(context).length());
        assertTrue(FluxSyncStore.loadTombstones(context).containsKey("99999999-9999-4999-8999-999999999999"));
    }

    @Test public void trustedDevicesHistoryAndRevocation() {
        FluxSyncDevice device = new FluxSyncDevice("1122334455667788", "Desktop", FluxSyncCrypto.base64(new byte[]{1,2,3}),
            "192.168.1.10", 47821, 100L, 100L, false);
        FluxSyncStore.trustDevice(context, device);
        assertEquals(1, FluxSyncStore.loadDevices(context).size());
        assertNotNull(FluxSyncStore.lookupTrusted(context, device.id));
        FluxSyncStore.updateLastSeen(context, device.id, 200L);
        assertEquals(200L, FluxSyncStore.lookupTrusted(context, device.id).lastSeen);
        FluxSyncStore.revokeDevice(context, device.id, "Trust revoked");
        assertNull(FluxSyncStore.lookupTrusted(context, device.id));
        List<FluxSyncHistoryEntry> history = FluxSyncStore.loadHistory(context);
        assertFalse(history.isEmpty());
        assertEquals("revoked", history.get(0).status);
        assertEquals("trust", history.get(0).direction);
        FluxSyncStore.addHistory(context, new FluxSyncHistoryEntry(1L, "D", "outgoing", "ok", "summary", 1));
        assertEquals(2, FluxSyncStore.loadHistory(context).size());
    }

    @Test public void deviceIdentityAndNamePersist() {
        String id = FluxSyncStore.deviceId(context);
        assertTrue(FluxSyncValidation.validDeviceId(id));
        assertEquals(id, FluxSyncStore.deviceId(context));
        FluxSyncStore.setDeviceName(context, "Pixel <sync>");
        assertEquals("Pixel <sync>", FluxSyncStore.deviceName(context));
    }

    private static int indexOf(String[] args, String value) {
        for (int i = 0; i < args.length; i++) if (value.equals(args[i])) return i;
        return -1;
    }

    @Test public void alpha448ProfilesSurviveUpgradeAndBuildRev18CompatibleArguments() throws Exception {
        // Installed alpha.4.4.7/alpha.4.4.8 profile payload: legacy profiles have no sync metadata yet.
        JSONArray legacy = new JSONArray();
        JSONObject old = new JSONObject();
        old.put("name", "Production <EU>").put("host", "10.0.0.7").put("user", "deploy").put("port", 2222)
           .put("identity", "id_ed25519").put("persistent", true).put("native_tmux", true).put("use_agent", false)
           .put("retries", 6).put("keepalive", 25).put("connect_timeout", 9).put("favorite", true)
           .put("credential_id", "cred-1").put("credential_owner", "local").put("history_id", "11111111-1111-4111-8111-111111111111");
        legacy.put(old);
        JSONObject oldJump = new JSONObject();
        oldJump.put("name", "Jump server").put("host", "10.0.0.2").put("user", "ops").put("port", 22)
           .put("identity", "").put("persistent", true).put("use_agent", true).put("retries", 5).put("keepalive", 30).put("connect_timeout", 10)
           .put("jump_enabled", true).put("jump_host", "10.0.0.3").put("jump_user", "edge").put("jump_port", 2200)
           .put("jump_identity", "id_jump");
        legacy.put(oldJump);
        // Profile already normalised by alpha.4.4.8 after its sync update: metadata must stay untouched.
        JSONObject synced = new JSONObject(old.toString());
        synced.put("name", "Synced desktop").put("history_id", "22222222-2222-4222-8222-222222222222")
              .put("group", "Work").put("tmux_session", "flux_shared").put("updated_at", 1700000000123L)
              .put("auth_mode", "key");
        legacy.put(synced);
        context.getSharedPreferences("flux_ssh_profiles", Context.MODE_PRIVATE).edit().putString("profiles", legacy.toString()).commit();

        JSONArray upgraded = FluxSyncStore.normalizeLocalProfiles(context);
        assertEquals(3, upgraded.length());
        JSONObject first = upgraded.getJSONObject(0);
        assertEquals("Production <EU>", first.getString("name"));
        assertEquals("10.0.0.7", first.getString("host"));
        assertEquals("deploy", first.getString("user"));
        assertEquals(2222, first.getInt("port"));
        assertEquals("id_ed25519", first.getString("identity"));
        assertEquals("cred-1", first.getString("credential_id"));
        assertEquals("local", first.getString("credential_owner"));
        assertEquals("11111111-1111-4111-8111-111111111111", first.getString("history_id"));
        assertTrue(first.getBoolean("favorite"));
        assertTrue(first.getBoolean("persistent"));
        assertEquals(6, first.getInt("retries"));
        assertEquals(25, first.getInt("keepalive"));
        assertEquals(9, first.getInt("connect_timeout"));
        assertTrue(first.getLong("updated_at") > 0);
        assertEquals("flux_Production_EU", first.getString("tmux_session"));

        JSONObject second = upgraded.getJSONObject(1);
        assertTrue(second.getBoolean("jump_enabled"));
        assertEquals("edge", second.getString("jump_user"));
        assertEquals("10.0.0.3", second.getString("jump_host"));
        assertEquals(2200, second.getInt("jump_port"));
        assertEquals("id_jump", second.getString("jump_identity"));
        assertTrue(second.getBoolean("use_agent"));
        assertTrue(FluxCodexHistoryIdentity.valid(second.getString("history_id")));
        assertEquals("flux_Jump_server", second.getString("tmux_session"));

        JSONObject third = upgraded.getJSONObject(2);
        assertEquals("Work", third.getString("group"));
        assertEquals("flux_shared", third.getString("tmux_session"));
        assertEquals(1700000000123L, third.getLong("updated_at"));
        assertEquals("Sync desktop profile must keep synced session name", "flux_shared", third.getString("tmux_session"));

        // Launch arguments produced for the upgraded legacy key profile must be accepted by flux-ssh r18.
        String[] args = FluxSshLaunch.build(first, "deploy@10.0.0.7", 2222, first.getString("tmux_session"), "",
            "/data/data/com.fluxshell/files/home/.ssh/id_ed25519", null, null, first.getInt("retries"), first.getInt("keepalive"), first.getInt("connect_timeout"),
            "12345678-1234-4234-8234-123456789abc", "0123456789abcdef0123456789abcdef");
        assertTrue("identity must precede session", indexOf(args, "--identity") < indexOf(args, "--session"));
        assertEquals("flux_Production_EU", args[indexOf(args, "--session") + 1]);
        assertEquals("--native-tmux", args[0]);
        assertEquals("--identity", args[4]);
        assertEquals("--session", args[6]);

        // Saving through the new sync store preserves legacy secrets, identifiers and new sync metadata.
        first.put("name", "Production EU renamed");
        assertTrue(FluxSyncStore.saveProfiles(context, upgraded));
        JSONArray savedProfiles = FluxSyncStore.normalizeLocalProfiles(context);
        JSONObject saved = savedProfiles.getJSONObject(0);
        assertEquals("Production EU renamed", saved.getString("name"));
        assertEquals("id_ed25519", saved.getString("identity"));
        assertEquals("cred-1", saved.getString("credential_id"));
        assertEquals("local", saved.getString("credential_owner"));
        assertEquals(2222, saved.getInt("port"));
        assertEquals("Work", savedProfiles.getJSONObject(2).getString("group"));
        assertEquals("flux_shared", savedProfiles.getJSONObject(2).getString("tmux_session"));
        assertEquals(1700000000123L, savedProfiles.getJSONObject(2).getLong("updated_at"));
        FluxSyncPayload payload = FluxSyncStore.loadLocalPayload(context);
        assertEquals(3, payload.profiles.size());
        String serialized = FluxSyncJson.serializePayload(payload);
        assertFalse(serialized.contains("cred-1"));
        assertFalse(serialized.contains("id_ed25519"));
        assertEquals("flux_shared", payload.profiles.get(2).tmuxSession);
    }
}
