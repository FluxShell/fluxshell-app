package com.termux.app;
import com.termux.R;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.Intent;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
public final class FluxUpdateUi {
    private final Activity activity;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final SharedPreferences prefs;
    private boolean busy, destroyed, resumed;
    private ProgressDialog progress;
    private static final long DAY = 86400000L;
    public FluxUpdateUi(Activity activity) {
        this.activity = activity;
        prefs = activity.getSharedPreferences("flux_updater", Context.MODE_PRIVATE);
    }
    public boolean isAutoEnabled() { return prefs.getBoolean("auto_check", true); }
    public void setAutoEnabled(boolean value) { prefs.edit().putBoolean("auto_check", value).apply(); }
    private boolean visible() { return resumed && !destroyed && !activity.isFinishing() && !activity.isDestroyed(); }
    public void onResume() {
        resumed = true;
        long now = System.currentTimeMillis(), last = prefs.getLong("last_check", 0);
        if (isAutoEnabled() && (now < last || now - last >= DAY)) check(false);
    }
    public void onPause() { resumed = false; }
    public void destroy() {
        destroyed = true; resumed = false;
        closeProgress(); worker.shutdownNow();
    }
    private void message(String title, String text) {
        if (visible()) new AlertDialog.Builder(activity).setTitle(title).setMessage(text).setPositiveButton("OK", null).show();
    }
    private void closeProgress() { if (progress != null) { progress.dismiss(); progress = null; } }
    public void check(boolean manual) {
        if (!visible() || busy) return;
        busy = true;
        prefs.edit().putLong("last_check", System.currentTimeMillis()).apply();
        if (manual) {
            progress = new ProgressDialog(activity); progress.setMessage(activity.getString(R.string.flux_update_checking)); progress.setCancelable(false); progress.show();
        }
        worker.execute(() -> {
            FluxUpdater.Update result = null; boolean failed = false;
            try { result = FluxUpdater.check(activity); } catch (Exception e) { failed = true; }
            final FluxUpdater.Update update = result; final boolean error = failed;
            activity.runOnUiThread(() -> {
                busy = false; closeProgress(); if (!visible()) return;
                if (error) { if (manual) message(activity.getString(R.string.flux_update_check_title), activity.getString(R.string.flux_update_check_error)); }
                else if (update != null) confirm(update);
                else if (manual) message("FluxShell", activity.getString(R.string.flux_update_latest));
            });
        });
    }
    private void confirm(FluxUpdater.Update update) {
        if (!visible()) return;
        boolean ru = java.util.Locale.getDefault().getLanguage().equals("ru");
        new AlertDialog.Builder(activity)
            .setTitle("FluxShell")
            .setMessage(ru ? "Доступна новая версия FluxShell." : "A new version of FluxShell is available.")
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(ru ? "Открыть сайт" : "Open website", (d,w) -> {
                try {
                    activity.startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://fluxshell.github.io/")));
                } catch (Exception e) {
                    message("FluxShell", "https://fluxshell.github.io/");
                }
            }).show();
    }
}
