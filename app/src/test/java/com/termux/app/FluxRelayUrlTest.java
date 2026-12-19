package com.termux.app;

import android.content.Context;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.net.URI;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 28, application = android.app.Application.class)
public class FluxRelayUrlTest {
    private Context context;

    @Before public void setUp() {
        context = RuntimeEnvironment.getApplication();
        FluxSyncV2.prefs(context).edit().clear().commit();
    }

    @Test public void nonStandardHttpsPortIsAcceptedByNormalizer() throws Exception {
        URI u = FluxRelayV2.normalizeBase("https://relay.example.com:24443/");
        assertEquals("https", u.getScheme());
        assertEquals("relay.example.com", u.getHost());
        assertEquals(24443, u.getPort());
    }

    @Test public void emptySavedRelayUrlReportsNotConfiguredInsteadOfHttpsRequired() throws Exception {
        FluxSyncV2.setMode(context, "selfhosted", "");
        FluxSyncV2.RelayResult r = FluxSyncV2.relayLogin(context, "user", "password", "", "");
        assertEquals("relay_not_configured", r.error);
    }

    @Test public void relayUrlWithPortIsStoredTrimmedAndKept() throws Exception {
        FluxSyncV2.setMode(context, "selfhosted", "");
        FluxSyncV2.setRelayUrl(context, "  https://relay.example.com:24443/  ");
        assertEquals("https://relay.example.com:24443/", FluxSyncV2.effectiveRelayUrlCtx(context));
        assertEquals("selfhosted", FluxSyncV2.remoteMode(context));
    }

    @Test public void changingRelayUrlClearsOldServerCredentials() throws Exception {
        FluxSyncV2.setMode(context, "selfhosted", "https://old.example.invalid");
        org.json.JSONObject st = FluxSyncV2.state(context);
        st.put("relaySession", "old-session").put("relayDeviceId", "old-device").put("relayDeviceToken", "old-token").put("relayUser", "old-user");
        FluxSyncV2.saveState(context, st);
        FluxSyncV2.setRelayUrl(context, "https://relay.example.com:24443");
        org.json.JSONObject after = FluxSyncV2.state(context);
        assertEquals("https://relay.example.com:24443", after.optString("relayUrl"));
        assertEquals("", after.optString("relaySession"));
        assertEquals("", after.optString("relayDeviceId"));
        assertEquals("", after.optString("relayDeviceToken"));
        assertEquals("", after.optString("relayUser"));
    }
}
