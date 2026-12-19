package com.termux.app;
import com.termux.R;
import android.app.Activity;
import androidx.appcompat.app.AlertDialog;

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
    private AlertDialog progress;
    private static final long DAY = 86400000L;
    public FluxUpdateUi(Activity activity) {
        this.activity = activity;
        prefs = activity.getSharedPreferences("flux_updater", Context.MODE_PRIVATE);
    }
    public boolean isAutoEnabled() { return prefs.getBoolean("auto_check", true); }
    public void setAutoEnabled(boolean value) { prefs.edit().putBoolean("auto_check", value).apply(); }
    public void showSettings(){if(activity.isFinishing()||activity.isDestroyed())return;FluxUi ui=new FluxUi(activity);FluxUi.Screen screen=ui.screen(ui.tr("Обновления","Updates"));android.widget.LinearLayout hero=ui.card(screen.body);android.widget.ImageView icon=new android.widget.ImageView(activity);icon.setImageResource(R.drawable.ic_flux_nav_refresh);icon.setColorFilter(ui.p.primary);icon.setImportantForAccessibility(android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO);hero.addView(icon,new android.widget.LinearLayout.LayoutParams(ui.dp(36),ui.dp(36)));hero.addView(ui.text("FluxShell",24,ui.p.text));String version="—";try{version=activity.getPackageManager().getPackageInfo(activity.getPackageName(),0).versionName;}catch(Exception ignored){}hero.addView(ui.text(ui.tr("Установленная версия: ","Installed version: ")+version,14,ui.p.muted));ui.section(screen.body,ui.tr("НАСТРОЙКИ","SETTINGS"));android.widget.LinearLayout card=ui.card(screen.body);androidx.appcompat.widget.SwitchCompat auto=new androidx.appcompat.widget.SwitchCompat(activity);auto.setText(activity.getString(R.string.flux_update_auto));auto.setTextColor(ui.p.text);auto.setMinHeight(ui.dp(56));auto.setChecked(isAutoEnabled());int[][] states={new int[]{android.R.attr.state_checked},new int[]{}};auto.setThumbTintList(new android.content.res.ColorStateList(states,new int[]{ui.p.primary,ui.p.muted}));auto.setTrackTintList(new android.content.res.ColorStateList(states,new int[]{ui.p.primary,ui.p.border}));auto.setOnCheckedChangeListener((v,checked)->setAutoEnabled(checked));card.addView(auto);card.addView(ui.text(ui.tr("Автоматическая проверка выполняется не чаще одного раза в сутки.","Automatic checks run no more than once a day."),13,ui.p.muted));screen.action(activity.getString(R.string.flux_update_check),true,()->check(true));screen.show();}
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
        if (visible()) new FluxSftpUi.StyledBuilder(activity).setTitle(title).setMessage(text).setPositiveButton("OK", null).show();
    }
    private void closeProgress() { if (progress != null) { progress.dismiss(); progress = null; } }
    public void check(boolean manual) {
        if (!visible() || busy) return;
        busy = true;
        prefs.edit().putLong("last_check", System.currentTimeMillis()).apply();
        if (manual) {
            FluxUi ui=new FluxUi(activity,true);android.widget.LinearLayout row=new android.widget.LinearLayout(activity);row.setGravity(android.view.Gravity.CENTER_VERTICAL);row.setPadding(ui.dp(24),ui.dp(20),ui.dp(24),ui.dp(20));row.setBackgroundColor(ui.p.surface);android.widget.ProgressBar spinner=new android.widget.ProgressBar(activity);spinner.setIndeterminate(true);spinner.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(ui.p.primary));row.addView(spinner,new android.widget.LinearLayout.LayoutParams(ui.dp(36),ui.dp(36)));android.widget.TextView label=ui.text(activity.getString(R.string.flux_update_checking),15,ui.p.text);label.setPadding(ui.dp(16),0,0,0);row.addView(label,new android.widget.LinearLayout.LayoutParams(0,-2,1));progress=new FluxSftpUi.StyledBuilder(activity).setTitle("FluxShell").setView(row).setCancelable(false).create();progress.show();FluxSftpUi.style(activity,progress);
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
        new FluxSftpUi.StyledBuilder(activity)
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
