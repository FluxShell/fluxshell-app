package com.termux.app;

import org.junit.Test;

import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

public class FluxSyncProtocolTest {
    private static final String PKCS8 = "MIGHAgEAMBMGByqGSM49AgEGCCqGSM49AwEHBG0wawIBAQQg6vxqLZ9gi5ERpQJAWPItEaJqJdmXzYtNH8X5Mgz9U3yhRANCAATFMF6IL6/w07Khvfq+nPtKBRuMS+SHO5KPUco/leHH48Yg2s9z1cqDqO0lB4zm93L/5MNpDommGOhb46hs8DzN";
    private static final String PUB = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAExTBeiC+v8NOyob36vpz7SgUbjEvkhzuSj1HKP5Xhx+PGINrPc9XKg6jtJQeM5vdy/+TDaQ6JphjoW+OobPA8zQ==";
    private static final String SIGNATURE = "YtehdAgv56pCyqDuBjkNIapvBOkq2tLEvWS+41TD70CvCpe4DzkdPpvJhA928od2U/k6rlVl1Fdbuzz8FVUXNg==";

    private static FluxSyncProfile sampleProfile() {
        FluxSyncProfile p = new FluxSyncProfile();
        p.id = "11111111-1111-4111-8111-111111111111";
        p.name = "WSL Lab <&>+'\"";
        p.host = "127.0.0.1";
        p.user = "bars";
        p.port = 22022;
        p.key = "";
        p.group = "Лаборатория";
        p.authMode = "key";
        p.jumpProfileId = "22222222-2222-4222-8222-222222222222";
        p.keepAlive = 15;
        p.connectTimeout = 10;
        p.reconnectAttempts = 3;
        p.persistentTmux = true;
        p.tmuxSession = "flux_lab";
        p.encryptedPassword = "";
        p.encryptedPassphrase = "";
        p.favorite = true;
        p.updatedAt = 123456789L;
        return p;
    }

    private static FluxSyncPayload samplePayload() {
        FluxSyncPayload payload = new FluxSyncPayload();
        payload.deviceId = "abc123";
        payload.deviceName = "Мой ПК";
        payload.timestamp = 1234567890123L;
        payload.profiles.add(sampleProfile());
        payload.deletedProfiles.put("33333333-3333-4333-8333-333333333333", 999L);
        payload.settings.defaultShell = "PowerShell";
        payload.settings.fontSize = 15;
        payload.settings.confirmDelete = true;
        payload.settings.updatedAt = 555L;
        return payload;
    }

    @Test public void dotNetPayloadSerializationAndHashMatchDesktop() {
        String expected = "{\"DeviceId\":\"abc123\",\"DeviceName\":\"\\u041C\\u043E\\u0439 \\u041F\\u041A\",\"Timestamp\":1234567890123,"
            + "\"Profiles\":[{\"Id\":\"11111111-1111-4111-8111-111111111111\",\"Name\":\"WSL Lab \\u003C\\u0026\\u003E\\u002B\\u0027\\u0022\","
            + "\"Host\":\"127.0.0.1\",\"User\":\"bars\",\"Port\":22022,\"Key\":\"\",\"Group\":\"\\u041B\\u0430\\u0431\\u043E\\u0440\\u0430\\u0442\\u043E\\u0440\\u0438\\u044F\","
            + "\"AuthMode\":\"key\",\"JumpProfileId\":\"22222222-2222-4222-8222-222222222222\",\"KeepAlive\":15,\"ConnectTimeout\":10,"
            + "\"ReconnectAttempts\":3,\"PersistentTmux\":true,\"TmuxSession\":\"flux_lab\",\"EncryptedPassword\":\"\",\"EncryptedPassphrase\":\"\","
            + "\"Favorite\":true,\"UpdatedAt\":123456789}],\"DeletedProfiles\":{\"33333333-3333-4333-8333-333333333333\":999},"
            + "\"Settings\":{\"DefaultShell\":\"PowerShell\",\"FontSize\":15,\"ConfirmDelete\":true,\"UpdatedAt\":555}}";
        FluxSyncPayload payload = samplePayload();
        assertEquals(expected, FluxSyncJson.serializePayload(payload));
        assertEquals("C243FE0019870979BE52A2FD10D9B8FBEFA0FDA64AE881F3FAE133993F1E3C88", FluxSyncCrypto.payloadHash(payload));
        @SuppressWarnings("unchecked")
        FluxSyncPayload parsed = FluxSyncJson.payloadFromMap((Map<String, Object>) FluxSyncJson.parse(expected));
        assertEquals(expected, FluxSyncJson.serializePayload(parsed));
        assertEquals("C243FE0019870979BE52A2FD10D9B8FBEFA0FDA64AE881F3FAE133993F1E3C88", FluxSyncCrypto.payloadHash(parsed));
    }

    @Test public void dotNetEscapingRules() {
        String input = "\"\\\b\t\n\f\r&'+<>`\u0001\u007f\u00a0\u041C";
        String escaped = FluxSyncJson.escape(input);
        assertEquals("\\u0022\\\\\\b\\t\\n\\f\\r\\u0026\\u0027\\u002B\\u003C\\u003E\\u0060\\u0001\\u007F\\u00A0\\u041C", escaped);
        assertFalse(FluxSyncJson.escape("<&>").contains("<"));
    }

    @Test public void verifiesDesktopEcdsaSignatureAndCreatesCompatibleSignature() throws Exception {
        String canonical = "fluxshell-pair-v1\n123456\n11111111111111111111111111111111\n" + PUB + "\nabcdef";
        assertTrue(FluxSyncCrypto.verify(PUB, canonical, SIGNATURE));
        assertFalse(FluxSyncCrypto.verify(PUB, canonical + "x", SIGNATURE));
        FluxSyncSoftwareIdentity identity = FluxSyncSoftwareIdentity.fromPrivateAndPublic(PKCS8, PUB);
        assertEquals(PUB, identity.publicKeyBase64());
        assertEquals(16, identity.shortFingerprint().length());
        assertEquals(FluxSyncCrypto.shortFingerprint(PUB), identity.shortFingerprint());
        String signature = FluxSyncCrypto.signBase64(identity, canonical);
        assertEquals(64, FluxSyncCrypto.unbase64(signature).length);
        assertTrue(FluxSyncCrypto.verify(PUB, canonical, signature));
        // DER signatures are accepted internally too.
        String derSignature = FluxSyncCrypto.base64(identity.signDer(canonical.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        assertTrue(FluxSyncCrypto.verify(PUB, canonical, derSignature));
    }

    @Test public void canonicalStringsMatchDesktop() {
        assertEquals("fluxshell-pair-v1\n123456\ndevice\nkey\nnonce",
            FluxSyncCrypto.pairCanonical("123456", "device", "key", "nonce"));
        assertEquals("fluxshell-pair-ack-v1\n123456\nclient\nserver\nkey\nnonce",
            FluxSyncCrypto.pairAckCanonical("123456", "client", "server", "key", "nonce"));
        assertEquals("fluxshell-sync-v1\ndevice\nnonce\n42\nHASH",
            FluxSyncCrypto.syncCanonical("device", "nonce", 42L, "HASH"));
        assertEquals("fluxshell-sync-response-v1\nserver\nclient\nnonce\n43\nHASH",
            FluxSyncCrypto.syncResponseCanonical("server", "client", "nonce", 43L, "HASH"));
    }

    @Test public void pairingQrRoundTrip() {
        String uri = FluxSyncCrypto.PairingQr.build("192.168.1.5", 47821, "012345", "ABCDEF0123456789");
        assertEquals("fluxshell://pair?h=192.168.1.5&p=47821&c=012345&f=ABCDEF0123456789", uri);
        FluxSyncCrypto.PairingQr.Parsed parsed = FluxSyncCrypto.PairingQr.parse(uri);
        assertNotNull(parsed);
        assertEquals("192.168.1.5", parsed.host);
        assertEquals(47821, parsed.port);
        assertEquals("012345", parsed.code);
        assertEquals("ABCDEF0123456789", parsed.fingerprint);
        String ipv6 = FluxSyncCrypto.PairingQr.build("fe80::1", 1, "654321", "abcdef0123456789");
        FluxSyncCrypto.PairingQr.Parsed v6 = FluxSyncCrypto.PairingQr.parse(ipv6);
        assertNotNull(v6);
        assertEquals("fe80::1", v6.host);
        assertEquals("ABCDEF0123456789", v6.fingerprint);
        assertNull(FluxSyncCrypto.PairingQr.parse("https://pair?h=1.2.3.4&p=1&c=1"));
        assertNull(FluxSyncCrypto.PairingQr.parse("fluxshell://pair?h=1.2.3.4&p=0&c=1"));
        assertNull(FluxSyncCrypto.PairingQr.parse("fluxshell://pair?h=1.2.3.4&p=1"));
    }

    @Test public void tmuxSessionNamesMatchDesktop() {
        assertEquals("flux_WSL_Lab", FluxSyncProfile.defaultTmuxSession("WSL Lab"));
        assertEquals("flux_workspace", FluxSyncProfile.defaultTmuxSession("Сервер !!!"));
        assertEquals("flux_lab", FluxSyncProfile.effectiveTmuxSession("x", true, "flux_lab"));
        assertEquals("flux_name", FluxSyncProfile.effectiveTmuxSession("name", true, "bad name"));
        assertEquals("", FluxSyncProfile.effectiveTmuxSession("name", false, "flux_lab"));
        String longName = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
        assertTrue(FluxSyncProfile.defaultTmuxSession(longName).length() <= 48);
    }

    @Test public void mergeResolvesTombstonesTimestampsAndConflicts() {
        FluxSyncPayload local = new FluxSyncPayload();
        FluxSyncProfile a = new FluxSyncProfile();
        a.id = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"; a.name = "A"; a.host = "h"; a.user = "u"; a.port = 22; a.updatedAt = 100;
        FluxSyncProfile b = new FluxSyncProfile();
        b.id = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb"; b.name = "B"; b.host = "h"; b.user = "u"; b.port = 22; b.updatedAt = 500;
        local.profiles.add(a); local.profiles.add(b);
        local.deletedProfiles.put("cccccccc-cccc-4ccc-8ccc-cccccccccccc", 900L);
        local.settings.updatedAt = 10;

        FluxSyncPayload remote = new FluxSyncPayload();
        FluxSyncProfile aNew = a.copy(); aNew.name = "A newer"; aNew.updatedAt = 200; aNew.key = "/secret/key"; aNew.encryptedPassword = "secret";
        remote.profiles.add(aNew);
        FluxSyncProfile tombstoned = new FluxSyncProfile();
        tombstoned.id = "cccccccc-cccc-4ccc-8ccc-cccccccccccc"; tombstoned.name = "C"; tombstoned.updatedAt = 400;
        remote.profiles.add(tombstoned);
        FluxSyncProfile d = new FluxSyncProfile();
        d.id = "dddddddd-dddd-4ddd-8ddd-dddddddddddd"; d.name = "D"; d.host = "h"; d.user = "u"; d.port = 22; d.updatedAt = 50;
        remote.profiles.add(d);
        remote.settings.defaultShell = "WSL"; remote.settings.fontSize = 99; remote.settings.confirmDelete = false; remote.settings.updatedAt = 20;

        FluxSyncMergeResult merged = FluxSyncMerge.merge(local, remote);
        assertEquals(1, merged.added);
        assertEquals(1, merged.updated);
        assertEquals(0, merged.removed);
        assertEquals("A newer", merged.profiles.get(0).name);
        assertEquals("", merged.profiles.get(0).key);
        assertEquals("", merged.profiles.get(0).encryptedPassword);
        assertEquals("B", merged.profiles.get(1).name);
        assertEquals("D", merged.profiles.get(2).name);
        assertEquals(Long.valueOf(900L), merged.deletedProfiles.get("cccccccc-cccc-4ccc-8ccc-cccccccccccc"));
        assertEquals("WSL", merged.settings.defaultShell);
        assertEquals(32, merged.settings.fontSize);
        assertFalse(merged.settings.confirmDelete);
        assertEquals(20, merged.settings.updatedAt);

        // Equal timestamps use lexicographic order and count a conflict.
        FluxSyncPayload l2 = new FluxSyncPayload();
        FluxSyncProfile x = new FluxSyncProfile(); x.id = a.id; x.name = "A"; x.host = "h"; x.user = "u"; x.port = 22; x.updatedAt = 10;
        l2.profiles.add(x);
        FluxSyncPayload r2 = new FluxSyncPayload();
        FluxSyncProfile y = x.copy(); y.name = "B";
        r2.profiles.add(y);
        FluxSyncMergeResult conflict = FluxSyncMerge.merge(l2, r2);
        assertEquals(1, conflict.conflicts);
        assertEquals(1, conflict.updated);
        assertEquals("B", conflict.profiles.get(0).name);
        FluxSyncMergeResult reverse = FluxSyncMerge.merge(r2, l2);
        assertEquals(1, reverse.conflicts);
        assertEquals(0, reverse.updated);
        assertEquals("B", reverse.profiles.get(0).name);

        // Newer tombstone removes a profile.
        FluxSyncPayload l3 = new FluxSyncPayload(); l3.profiles.add(x);
        FluxSyncPayload r3 = new FluxSyncPayload();
        r3.deletedProfiles.put(x.id, 20L);
        FluxSyncMergeResult removed = FluxSyncMerge.merge(l3, r3);
        assertEquals(1, removed.removed);
        assertTrue(removed.profiles.isEmpty());
        assertEquals(Long.valueOf(20L), removed.deletedProfiles.get(x.id));
    }

    @Test public void sanitizedPayloadNeverContainsSecrets() {
        FluxSyncPayload payload = new FluxSyncPayload();
        FluxSyncProfile p = sampleProfile();
        p.key = "/home/user/.ssh/id_ed25519";
        p.encryptedPassword = "cipher-secret";
        p.encryptedPassphrase = "cipher-pass";
        payload.profiles.add(p);
        String json = FluxSyncJson.serializePayload(payload);
        assertFalse(json.contains("id_ed25519"));
        assertFalse(json.contains("cipher-secret"));
        assertFalse(json.contains("cipher-pass"));
        assertTrue(json.contains("\"Key\":\"\""));
        assertTrue(json.contains("\"EncryptedPassword\":\"\""));
        assertTrue(json.contains("\"EncryptedPassphrase\":\"\""));
    }

    @Test public void certificateIsValidSelfSignedP256() throws Exception {
        FluxSyncSoftwareIdentity identity = FluxSyncSoftwareIdentity.generate();
        X509Certificate cert = identity.certificate();
        cert.checkValidity();
        assertEquals("CN=FluxShell Sync", cert.getSubjectX500Principal().getName());
        assertArrayEquals(identity.certificate().getPublicKey().getEncoded(),
            FluxSyncCrypto.unbase64(identity.publicKeyBase64()));
        cert.verify(cert.getPublicKey());
    }

    @Test public void tlsPairSyncRevokeRoundTrip() throws Exception {
        FluxSyncSoftwareIdentity serverIdentity = FluxSyncSoftwareIdentity.generate();
        FluxSyncSoftwareIdentity clientIdentity = FluxSyncSoftwareIdentity.generate();
        final String serverId = "server0123456789";
        final String clientId = "client0123456789";
        final String serverName = "Desktop";
        final String clientName = "Android";
        final Map<String, FluxSyncDevice> trusted = new HashMap<>();
        final FluxSyncPayload[] serverState = {new FluxSyncPayload()};
        serverState[0].deviceId = serverId; serverState[0].deviceName = serverName;
        final FluxSyncProfile serverProfile = new FluxSyncProfile();
        serverProfile.id = "eeeeeeee-eeee-4eee-8eee-eeeeeeeeeeee";
        serverProfile.name = "Server Profile"; serverProfile.host = "example.com"; serverProfile.user = "root"; serverProfile.port = 22; serverProfile.updatedAt = 100;
        serverState[0].profiles.add(serverProfile);

        FluxSyncServer[] holder = new FluxSyncServer[1];
        FluxSyncServer.Listener listener = new FluxSyncServer.Listener() {
            @Override public void onPaired(FluxSyncDevice device) {}
            @Override public void onSync(FluxSyncDevice device, FluxSyncMergeOutcome outcome) {}
            @Override public void onError(String message) { System.out.println("server error: " + message); }
        };
        FluxSyncServer server = new FluxSyncServer(serverIdentity, serverId, serverName, 0,
            incoming -> {
                FluxSyncMergeResult merge = FluxSyncMerge.merge(serverState[0], incoming);
                serverState[0] = FluxSyncMerge.payloadOf(merge, serverId, serverName, System.currentTimeMillis());
                return new FluxSyncMergeOutcome(serverState[0], merge.conflicts, merge.added, merge.updated, merge.removed);
            },
            trusted::get,
            device -> trusted.put(device.id, device),
            listener, 0);
        holder[0] = server;
        try {
            String code = server.pairingCode();
            assertEquals(6, code.length());
            String fingerprint = serverIdentity.shortFingerprint();
            FluxSyncPairResult paired = FluxSyncClient.pair("127.0.0.1", server.port(), code, fingerprint,
                clientIdentity, clientId, clientName);
            assertEquals(serverId, paired.device.id);
            assertEquals(serverIdentity.publicKeyBase64(), paired.device.publicKey);
            assertEquals(clientId, trusted.get(clientId).id);
            assertEquals(clientIdentity.publicKeyBase64(), trusted.get(clientId).publicKey);
            // Pairing rotates the code and old code can no longer be used.
            String nextCode = server.pairingCode();
            if (!nextCode.equals(code)) {
                try {
                    FluxSyncClient.pair("127.0.0.1", server.port(), code, fingerprint, clientIdentity, clientId, clientName);
                    fail("old pairing code accepted");
                } catch (Exception expected) {}
            }
            FluxSyncPayload local = new FluxSyncPayload();
            local.deviceId = clientId; local.deviceName = clientName; local.timestamp = System.currentTimeMillis();
            FluxSyncProfile androidProfile = new FluxSyncProfile();
            androidProfile.id = "ffffffff-ffff-4fff-8fff-ffffffffffff";
            androidProfile.name = "Android Profile"; androidProfile.host = "10.0.0.2"; androidProfile.user = "u"; androidProfile.port = 2222;
            androidProfile.updatedAt = 200; androidProfile.key = "/secret"; androidProfile.encryptedPassword = "secret";
            local.profiles.add(androidProfile);
            FluxSyncSyncResult result = FluxSyncClient.sync(paired.device, clientIdentity, clientId, local);
            assertEquals(1, result.added);
            assertEquals(2, result.payload.profiles.size());
            assertEquals(2, serverState[0].profiles.size());
            boolean hasAndroid = false, hasServer = false;
            for (FluxSyncProfile p : result.payload.profiles) {
                if (p.id.equals(androidProfile.id)) { hasAndroid = true; assertEquals("", p.key); assertEquals("", p.encryptedPassword); }
                if (p.id.equals(serverProfile.id)) hasServer = true;
            }
            assertTrue(hasAndroid && hasServer);
            // Revoked devices are rejected.
            trusted.remove(clientId);
            try {
                FluxSyncClient.sync(paired.device, clientIdentity, clientId, local);
                fail("revoked device synced");
            } catch (Exception expected) {}
            // Wrong fingerprint must fail TLS pinning.
            server.rotatePairingCode();
            try {
                FluxSyncClient.pair("127.0.0.1", server.port(), server.pairingCode(), "0000000000000000",
                    clientIdentity, clientId, clientName);
                fail("wrong fingerprint accepted");
            } catch (Exception expected) {}
        } finally {
            server.close();
        }
    }
}
