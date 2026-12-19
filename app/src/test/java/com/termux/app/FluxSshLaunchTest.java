package com.termux.app;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 28, application = android.app.Application.class)
public class FluxSshLaunchTest {
    private static final String TOKEN = "0123456789abcdef0123456789abcdef";
    private static final String STATE = "12345678-1234-4234-8234-123456789abc";
    private static final String ALIAS = "flux-jump-AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA";
    private static final String TARGET_KEY = "/data/data/com.fluxshell/files/home/.ssh/id_ed25519";
    private static final String JUMP_KEY = "/data/data/com.fluxshell/files/home/.ssh/id_jump";

    private JSONObject persistent(boolean value) throws Exception {
        JSONObject p = new JSONObject();
        p.put("name", "Lab server").put("host", "127.0.0.1").put("user", "bars").put("port", 2222)
            .put("persistent", value).put("native_tmux", value).put("use_agent", false)
            .put("retries", 5).put("keepalive", 30).put("connect_timeout", 10);
        return p;
    }

    private void withJump(JSONObject p, String jumpKey) throws Exception {
        p.put("jump_enabled", true).put("jump_host", "127.0.0.1").put("jump_user", "bars").put("jump_port", 2223);
        if (jumpKey != null) p.put("jump_identity", jumpKey);
        else p.put("jump_identity", "");
    }

    private static int index(String[] args, String value) {
        for (int i = 0; i < args.length; i++) if (value.equals(args[i])) return i;
        return -1;
    }

    private static List<String> after(String[] args, String option) {
        int i = index(args, option);
        assertTrue("Missing option " + option + " in " + Arrays.toString(args), i >= 0 && i + 1 < args.length);
        return Arrays.asList(args[i + 1]);
    }

    /** Mirrors the argument parser of flux-ssh from termux-tools revision 18. */
    private static void assertRev18ParserAccepts(String[] a) {
        int i = 0;
        boolean tmux = false;
        if (i < a.length && "--tmux".equals(a[i])) { tmux = true; i++; }
        if (i < a.length && "--native-tmux".equals(a[i])) {
            assertFalse("rev18 rejects --tmux before --native-tmux", tmux);
            assertTrue("rev18 requires --native-tmux TOKEN plus arguments", a.length - i >= 3);
            i += 2;
        }
        if (i < a.length && "--state-id".equals(a[i])) {
            assertTrue("rev18 requires --state-id VALUE plus arguments", a.length - i >= 3);
            i += 2;
        }
        if (i < a.length && "--identity".equals(a[i])) {
            assertTrue("rev18 requires --identity FILE plus arguments", a.length - i >= 3);
            i += 2;
        }
        while (i < a.length) {
            String s = a[i];
            if ("--agent".equals(s) || "--strict-host-key".equals(s)) { i++; continue; }
            if ("--session".equals(s) || "--target-auth".equals(s) || "--jump-auth".equals(s) || "--retries".equals(s)
                || "--keepalive".equals(s) || "--connect-timeout".equals(s) || "--jump-identity".equals(s)
                || "--jump".equals(s) || "--host-key-alias".equals(s)) {
                assertTrue("Missing value for " + s, i + 1 < a.length);
                i += 2;
                continue;
            }
            break;
        }
        int remaining = a.length - i;
        assertTrue("flux-ssh revision 18 would print Usage (remaining=" + remaining + "): " + Arrays.toString(a), remaining >= 1 && remaining <= 2);
    }

    @Test public void persistentIdentityUsesRev18CompatibleOrder() throws Exception {
        JSONObject p = persistent(true);
        p.put("identity", "id_ed25519");
        String[] tmux = FluxSshLaunch.build(p, "bars@127.0.0.1", 2222, "flux_Lab_server", "", TARGET_KEY, null, null, 5, 30, 10, null, null);
        assertEquals("--tmux", tmux[0]);
        assertTrue(index(tmux, "--identity") < index(tmux, "--session"));
        assertRev18ParserAccepts(tmux);

        String[] managed = FluxSshLaunch.build(p, "bars@127.0.0.1", 2222, "flux_Lab_server", "", TARGET_KEY, null, null, 5, 30, 10, STATE, null);
        assertEquals("--tmux", managed[0]);
        assertEquals("--state-id", managed[1]);
        assertEquals(STATE, managed[2]);
        assertEquals("--identity", managed[3]);
        assertEquals(TARGET_KEY, managed[4]);
        assertEquals("--session", managed[5]);
        assertEquals("flux_Lab_server", managed[6]);
        assertEquals("bars@127.0.0.1", managed[managed.length - 2]);
        assertEquals("2222", managed[managed.length - 1]);
        assertTrue(index(managed, "--identity") < index(managed, "--session"));
        assertRev18ParserAccepts(managed);

        String[] nativeArgs = FluxSshLaunch.build(p, "bars@127.0.0.1", 2222, "flux_Lab_server", "", TARGET_KEY, null, null, 5, 30, 10, STATE, TOKEN);
        assertEquals("--native-tmux", nativeArgs[0]);
        assertEquals(TOKEN, nativeArgs[1]);
        assertEquals("--state-id", nativeArgs[2]);
        assertEquals(STATE, nativeArgs[3]);
        assertEquals("--identity", nativeArgs[4]);
        assertEquals(TARGET_KEY, nativeArgs[5]);
        assertEquals("--session", nativeArgs[6]);
        assertEquals("flux_Lab_server", nativeArgs[7]);
        assertTrue(index(nativeArgs, "--identity") < index(nativeArgs, "--session"));
        assertRev18ParserAccepts(nativeArgs);
    }

    @Test public void persistentProxyJumpKeepsIdentityBeforeSession() throws Exception {
        JSONObject p = persistent(true);
        p.put("identity", "id_ed25519");
        withJump(p, "id_jump");
        p.put("auth_mode", "key").put("jump_auth_mode", "key");
        String[] args = FluxSshLaunch.build(p, "bars@127.0.0.1", 2222, "flux_jump", "bars@127.0.0.1:2223",
            TARGET_KEY, JUMP_KEY, ALIAS, 7, 45, 15, STATE, TOKEN);
        assertEquals("--native-tmux", args[0]);
        assertEquals(TOKEN, args[1]);
        assertEquals("--state-id", args[2]);
        assertEquals("--identity", args[4]);
        assertEquals(TARGET_KEY, args[5]);
        assertEquals("--session", args[6]);
        assertEquals("flux_jump", args[7]);
        assertTrue(index(args, "--identity") < index(args, "--session"));
        assertEquals(Arrays.asList("key"), after(args, "--target-auth"));
        assertEquals(Arrays.asList("key"), after(args, "--jump-auth"));
        assertEquals(Arrays.asList(JUMP_KEY), after(args, "--jump-identity"));
        assertEquals(Arrays.asList("bars@127.0.0.1:2223"), after(args, "--jump"));
        assertEquals(Arrays.asList(ALIAS), after(args, "--host-key-alias"));
        assertEquals(Arrays.asList("7"), after(args, "--retries"));
        assertEquals(Arrays.asList("45"), after(args, "--keepalive"));
        assertEquals(Arrays.asList("15"), after(args, "--connect-timeout"));
        assertTrue(index(args, "--jump-identity") > index(args, "--session"));
        assertEquals("bars@127.0.0.1", args[args.length - 2]);
        assertEquals("2222", args[args.length - 1]);
        assertRev18ParserAccepts(args);

        String[] tmux = FluxSshLaunch.build(p, "bars@127.0.0.1", 2222, "flux_jump", "bars@127.0.0.1:2223",
            TARGET_KEY, JUMP_KEY, ALIAS, 5, 30, 10, STATE, null);
        assertEquals("--tmux", tmux[0]);
        assertEquals("--state-id", tmux[1]);
        assertEquals("--identity", tmux[3]);
        assertEquals("--session", tmux[5]);
        assertRev18ParserAccepts(tmux);
    }

    @Test public void persistentProxyJumpWithoutTargetIdentityStaysCompatible() throws Exception {
        JSONObject p = persistent(true);
        withJump(p, null);
        String[] args = FluxSshLaunch.build(p, "bars@127.0.0.1", 2222, "flux_jump", "bars@127.0.0.1:2223",
            null, null, ALIAS, 5, 30, 10, STATE, TOKEN);
        assertEquals(-1, index(args, "--identity"));
        assertEquals(-1, index(args, "--jump-identity"));
        assertTrue(index(args, "--state-id") < index(args, "--session"));
        assertEquals(Arrays.asList("bars@127.0.0.1:2223"), after(args, "--jump"));
        assertEquals(Arrays.asList(ALIAS), after(args, "--host-key-alias"));
        assertRev18ParserAccepts(args);
    }

    @Test public void nonPersistentProxyJumpKeepsAllParameters() throws Exception {
        JSONObject p = persistent(false);
        p.put("identity", "id_ed25519");
        withJump(p, "id_jump");
        String[] args = FluxSshLaunch.build(p, "bars@127.0.0.1", 2222, "", "bars@127.0.0.1:2223",
            TARGET_KEY, JUMP_KEY, ALIAS, 5, 45, 15, null, null);
        assertEquals("--identity", args[0]);
        assertEquals(TARGET_KEY, args[1]);
        assertEquals(-1, index(args, "--tmux"));
        assertEquals(-1, index(args, "--session"));
        assertEquals(-1, index(args, "--state-id"));
        assertEquals(Arrays.asList("0"), after(args, "--retries"));
        assertEquals(Arrays.asList("45"), after(args, "--keepalive"));
        assertEquals(Arrays.asList("15"), after(args, "--connect-timeout"));
        assertEquals(Arrays.asList(JUMP_KEY), after(args, "--jump-identity"));
        assertEquals(Arrays.asList("bars@127.0.0.1:2223"), after(args, "--jump"));
        assertEquals(Arrays.asList(ALIAS), after(args, "--host-key-alias"));
        assertRev18ParserAccepts(args);

        JSONObject noIdentity = persistent(false);
        noIdentity.put("use_agent", true);
        withJump(noIdentity, null);
        String[] legacy = FluxSshLaunch.build(noIdentity, "bars@127.0.0.1", 2222, "", "bars@127.0.0.1:2223",
            null, null, ALIAS, 5, 30, 10, null, null);
        assertEquals("--retries", legacy[0]);
        assertTrue(index(legacy, "--agent") > 0);
        assertEquals(-1, index(legacy, "--identity"));
        assertRev18ParserAccepts(legacy);
    }

    @Test public void explicitAuthAndLegacyAgentOptionsPreserved() throws Exception {
        JSONObject explicit = persistent(true);
        explicit.put("use_agent", true).put("auth_mode", "password");
        withJump(explicit, null);
        explicit.put("jump_auth_mode", "agent");
        String[] args = FluxSshLaunch.build(explicit, "bars@127.0.0.1", 2222, "flux_explicit", "bars@127.0.0.1:2223",
            null, null, ALIAS, 5, 30, 10, STATE, TOKEN);
        assertEquals(Arrays.asList("password"), after(args, "--target-auth"));
        assertEquals(Arrays.asList("agent"), after(args, "--jump-auth"));
        assertEquals(-1, index(args, "--agent"));
        assertRev18ParserAccepts(args);

        JSONObject legacy = persistent(true);
        legacy.put("use_agent", true);
        String[] legacyArgs = FluxSshLaunch.build(legacy, "bars@127.0.0.1", 2222, "flux_agent", "",
            TARGET_KEY, null, null, 3, 20, 8, STATE, TOKEN);
        assertTrue(index(legacyArgs, "--agent") > index(legacyArgs, "--session"));
        assertEquals(-1, index(legacyArgs, "--target-auth"));
        assertEquals(Arrays.asList("3"), after(legacyArgs, "--retries"));
        assertEquals(Arrays.asList("20"), after(legacyArgs, "--keepalive"));
        assertEquals(Arrays.asList("8"), after(legacyArgs, "--connect-timeout"));
        assertRev18ParserAccepts(legacyArgs);
    }

    @Test public void sessionNameDefaultsAndConfiguredValuesAreRev18Safe() throws Exception {
        assertEquals("flux_workspace", FluxSyncProfile.defaultTmuxSession("Мой сервер"));
        assertEquals("flux_Lab_server", FluxSyncProfile.defaultTmuxSession("Lab <server>"));
        assertEquals(48, FluxSyncProfile.defaultTmuxSession("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa").length());
        assertEquals("custom_1", FluxSyncProfile.effectiveTmuxSession("ignored", true, "custom_1"));
        assertEquals("flux_Lab", FluxSyncProfile.effectiveTmuxSession("Lab", true, "bad name!"));
        assertEquals("", FluxSyncProfile.effectiveTmuxSession("Lab", false, "custom_1"));
        JSONObject p = persistent(true);
        p.put("identity", "id_ed25519");
        String session = FluxSyncProfile.effectiveTmuxSession("Мой сервер", true, p.optString("tmux_session", ""));
        String[] defaults = FluxSshLaunch.build(p, "bars@127.0.0.1", 2222, session, "", TARGET_KEY, null, null, 5, 30, 10, STATE, TOKEN);
        assertEquals(Arrays.asList("flux_workspace"), after(defaults, "--session"));
        assertRev18ParserAccepts(defaults);
        String[] configured = FluxSshLaunch.build(p, "bars@127.0.0.1", 2222, "work_1-long", "", TARGET_KEY, null, null, 5, 30, 10, STATE, TOKEN);
        assertEquals(Arrays.asList("work_1-long"), after(configured, "--session"));
        assertRev18ParserAccepts(configured);
    }

    @Test public void allSupportedParameterCombinationsParseWithRev18() throws Exception {
        for (boolean persistent : new boolean[]{true, false}) {
            for (boolean withIdentity : new boolean[]{true, false}) {
                for (boolean withJump : new boolean[]{true, false}) {
                    if (!persistent && !withJump) continue;
                    for (boolean useAgent : new boolean[]{true, false}) {
                        for (String targetMode : new String[]{"", "password", "key", "agent"}) {
                            JSONObject p = persistent(persistent);
                            p.put("identity", withIdentity ? "id_ed25519" : "").put("use_agent", useAgent);
                            if (!targetMode.isEmpty()) p.put("auth_mode", targetMode);
                            if (withJump) {
                                withJump(p, "id_jump");
                                p.put("jump_auth_mode", "agent");
                            }
                            String session = persistent ? "flux_combined" : "";
                            String jump = withJump ? "bars@127.0.0.1:2223" : "";
                            String alias = withJump ? ALIAS : null;
                            for (int variant = 0; variant < 3; variant++) {
                                if (!persistent && variant > 0) continue;
                                String state = persistent ? STATE : null;
                                String token = variant == 2 ? TOKEN : null;
                                String[] args = FluxSshLaunch.build(p, "bars@127.0.0.1", 2222, session, jump,
                                    withIdentity ? TARGET_KEY : null, withJump ? JUMP_KEY : null, alias, 4, 25, 12, state, token);
                                assertRev18ParserAccepts(args);
                                if (withIdentity && persistent) assertTrue("identity must precede session", index(args, "--identity") < index(args, "--session"));
                            }
                        }
                    }
                }
            }
        }
    }

    @Test public void incompleteRoutesAreRejected() throws Exception {
        JSONObject p = persistent(false);
        try {
            FluxSshLaunch.build(p, "bars@127.0.0.1", 2222, "", "", "/tmp/key", null, null, 5, 30, 10, null, null);
            fail("flux-ssh without tmux or jump must be rejected");
        } catch (IllegalArgumentException expected) { }
        JSONObject jump = persistent(true);
        withJump(jump, null);
        try {
            FluxSshLaunch.build(jump, "bars@127.0.0.1", 2222, "flux_x", "bars@127.0.0.1:2223", null, null, null, 5, 30, 10, STATE, null);
            fail("ProxyJump without host key alias must be rejected");
        } catch (IllegalArgumentException expected) { }
        try {
            FluxSshLaunch.build(persistent(true), "bars@127.0.0.1", 2222, "", "", null, null, null, 5, 30, 10, STATE, null);
            fail("Persistent tmux without session name must be rejected");
        } catch (IllegalArgumentException expected) { }
    }
}
