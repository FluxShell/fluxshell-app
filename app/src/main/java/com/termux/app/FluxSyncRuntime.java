package com.termux.app;

import android.content.Context;
import android.util.Log;

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** Runtime coordination for Android sync identity, server lifetime, pairing and sync operations. */
final class FluxSyncRuntime {
    private static final String TAG = "FluxShellSync";
    private static FluxSyncServer server;
    private static FluxSyncIdentity identity;
    private static Context appContext;
    private static volatile WeakReference<TermuxActivity> activity;
    private static Thread autoThread;
    private static volatile boolean autoRunning;

    private FluxSyncRuntime() {}

    static void attach(TermuxActivity a) {
        activity = a == null ? null : new WeakReference<>(a);
        if (a != null) {
            appContext = a.getApplicationContext();
            final Context app = appContext;
            new Thread(() -> {
                try { FluxSyncV2.identity(app); FluxSyncV2.startServer(app); FluxSyncV2.ensureChannel(app); }
                catch (Throwable ignored) { /* Sync 2.0 requires Android Keystore (API 23+); legacy v1 remains available */ }
            }, "flux-v2-init").start();
        }
    }

    static void detach(TermuxActivity a) {
        WeakReference<TermuxActivity> ref = activity;
        if (ref != null && ref.get() == a) activity = null;
    }

    private static Context context(Context c) {
        Context app = c.getApplicationContext();
        if (app != null) appContext = app;
        return app == null ? c : app;
    }

    private static String tr(Context c, String ru, String en) {
        String lang = c.getResources().getConfiguration().locale.getLanguage();
        if (lang == null) lang = Locale.getDefault().getLanguage();
        return "ru".equals(lang) ? ru : en;
    }

    static synchronized FluxSyncIdentity identity(Context context) throws Exception {
        if (identity == null) identity = FluxSyncAndroidIdentity.load(context(context));
        return identity;
    }

    static synchronized FluxSyncServer server() {
        return server;
    }

    static synchronized int runningPort() {
        return server == null ? 0 : server.port();
    }

    static String localHostAddress() {
        String fallback = null;
        try {
            List<NetworkInterface> interfaces = Collections.list(NetworkInterface.getNetworkInterfaces());
            for (NetworkInterface iface : interfaces) {
                if (iface.isLoopback() || !iface.isUp()) continue;
                String name = iface.getName() == null ? "" : iface.getName().toLowerCase(Locale.ROOT);
                for (InetAddress address : Collections.list(iface.getInetAddresses())) {
                    if (!(address instanceof Inet4Address) || address.isLoopbackAddress()) continue;
                    if (address.isSiteLocalAddress()) {
                        if (name.startsWith("wlan") || name.startsWith("wifi") || name.startsWith("eth") || name.startsWith("ap") || name.startsWith("swlan")) {
                            return address.getHostAddress();
                        }
                        if (fallback == null) fallback = address.getHostAddress();
                    } else if (fallback == null) {
                        fallback = address.getHostAddress();
                    }
                }
            }
        } catch (Exception ignored) {}
        return fallback == null ? "127.0.0.1" : fallback;
    }

    static synchronized FluxSyncServer startServer(Context context) throws Exception {
        Context app = context(context);
        if (server != null) return server;
        FluxSyncIdentity id = identity(app);
        String deviceId = FluxSyncStore.deviceId(app);
        String deviceName = FluxSyncStore.deviceName(app);
        FluxSyncServer.MergeHandler mergeHandler = incoming -> FluxSyncStore.mergeLocal(app, incoming);
        FluxSyncServer.DeviceLookup lookup = deviceIdValue -> FluxSyncStore.lookupTrusted(app, deviceIdValue);
        FluxSyncServer.DeviceTrust trust = device -> {
            FluxSyncStore.trustDevice(app, device);
            FluxSyncStore.addHistory(app, new FluxSyncHistoryEntry(System.currentTimeMillis(), device.name,
                "incoming", "paired", tr(app, "Устройство привязано", "Device paired"), 0));
        };
        FluxSyncServer.Listener listener = new FluxSyncServer.Listener() {
            @Override public void onPaired(FluxSyncDevice device) {}
            @Override public void onSync(FluxSyncDevice device, FluxSyncMergeOutcome outcome) {
                long now = System.currentTimeMillis();
                FluxSyncStore.updateLastSeen(app, device.id, now);
                String summary = tr(app, "Получено: +", "Received: +") + outcome.added + " ~" + outcome.updated + " −" + outcome.removed;
                FluxSyncStore.addHistory(app, new FluxSyncHistoryEntry(now, device.name, "incoming", "ok", summary, outcome.conflicts));
                refreshActivity();
            }
            @Override public void onError(String message) {
                Log.w(TAG, "Sync server: " + message);
            }
        };
        FluxSyncServer created;
        int port = FluxSyncStore.storedServerPort(app);
        try {
            created = new FluxSyncServer(id, deviceId, deviceName, port, mergeHandler, lookup, trust, listener, FluxSyncDiscovery.DEFAULT_PORT);
        } catch (Exception bindError) {
            created = new FluxSyncServer(id, deviceId, deviceName, 0, mergeHandler, lookup, trust, listener, FluxSyncDiscovery.DEFAULT_PORT);
        }
        server = created;
        return created;
    }

    static synchronized void stopServer() {
        if (server != null) {
            try { server.close(); } catch (Exception ignored) {}
            server = null;
        }
    }

    static void refreshActivity() {
        WeakReference<TermuxActivity> ref = activity;
        final TermuxActivity a = ref == null ? null : ref.get();
        if (a != null && !a.isFinishing() && !a.isDestroyed()) {
            a.runOnUiThread(a::fluxSyncRefreshFont);
        }
    }

    static FluxSyncPairResult pair(Context context, String host, int port, String code, String fingerprint) throws Exception {
        Context app = context(context);
        String deviceId = FluxSyncStore.deviceId(app);
        String deviceName = FluxSyncStore.deviceName(app);
        FluxSyncPairResult result = FluxSyncClient.pair(host, port, code, fingerprint == null ? null : fingerprint.toUpperCase(Locale.ROOT),
            identity(app), deviceId, deviceName);
        FluxSyncStore.trustDevice(app, result.device);
        FluxSyncStore.addHistory(app, new FluxSyncHistoryEntry(System.currentTimeMillis(), result.device.name,
            "outgoing", "paired", tr(app, "Устройство привязано", "Device paired"), 0));
        return result;
    }

    static FluxSyncHistoryEntry sync(Context context, FluxSyncDevice device) throws Exception {
        Context app = context(context);
        try {
            FluxSyncDevice target = device;
            if (target.port <= 0 || target.host == null || target.host.isEmpty()) {
                List<FluxSyncDiscoveredDevice> found = FluxSyncDiscovery.discover(FluxSyncStore.deviceId(app), FluxSyncStore.deviceName(app), runningPort(), 3000);
                for (FluxSyncDiscoveredDevice candidate : found) {
                    if (target.id.equals(candidate.deviceId)) {
                        target.host = candidate.host;
                        target.port = candidate.syncPort;
                        FluxSyncStore.trustDevice(app, target);
                        break;
                    }
                }
            }
            if (target.port <= 0) throw new IOException(tr(app, "Порт синхронизации устройства неизвестен", "Device sync port is unknown"));
            FluxSyncPayload local = FluxSyncStore.loadLocalPayload(app);
            FluxSyncSyncResult result = FluxSyncClient.sync(target, identity(app), FluxSyncStore.deviceId(app), local);
            FluxSyncMergeOutcome merge = FluxSyncStore.mergeLocal(app, result.payload);
            long now = System.currentTimeMillis();
            FluxSyncStore.updateLastSeen(app, target.id, now);
            int added = result.added + merge.added;
            int updated = result.updated + merge.updated;
            int removed = result.removed + merge.removed;
            int conflicts = result.conflicts + merge.conflicts;
            String summary = tr(app, "Отправлено и получено: +", "Sent and received: +") + added + " ~" + updated + " −" + removed;
            FluxSyncHistoryEntry entry = new FluxSyncHistoryEntry(now, target.name, "outgoing", "ok", summary, conflicts);
            FluxSyncStore.addHistory(app, entry);
            refreshActivity();
            return entry;
        } catch (Exception e) {
            String message = e.getMessage();
            if (message == null || message.isEmpty()) message = e.getClass().getSimpleName();
            FluxSyncStore.addHistory(app, new FluxSyncHistoryEntry(System.currentTimeMillis(), device.name, "outgoing", "error", message, 0));
            throw e;
        }
    }

    static List<FluxSyncDiscoveredDevice> discover(Context context) {
        Context app = context(context);
        return FluxSyncDiscovery.discover(FluxSyncStore.deviceId(app), FluxSyncStore.deviceName(app), runningPort(), 2500);
    }

    static void setAutoSync(Context context, boolean enabled) {
        Context app = context(context);
        FluxSyncStore.setAutoSync(app, enabled);
        if (enabled) startAutoThread(app); else stopAutoThread();
    }

    private static synchronized void startAutoThread(Context app) {
        if (autoThread != null && autoThread.isAlive()) return;
        autoRunning = true;
        autoThread = new Thread(() -> {
            while (autoRunning) {
                try { Thread.sleep(5L * 60L * 1000L); } catch (InterruptedException e) { break; }
                if (!autoRunning || !FluxSyncStore.autoSync(app)) break;
                for (FluxSyncDevice device : FluxSyncStore.loadDevices(app)) {
                    try { sync(app, device); } catch (Exception ignored) {}
                }
            }
        }, "FluxSyncAuto");
        autoThread.setDaemon(true);
        autoThread.start();
    }

    private static synchronized void stopAutoThread() {
        autoRunning = false;
        if (autoThread != null) autoThread.interrupt();
        autoThread = null;
    }
}
