package com.termux.app;

import androidx.appcompat.app.AlertDialog;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.widget.AppCompatButton;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * FluxShell Remote (Android viewer): main screen with trusted devices and history, plus the full-screen
 * session UI (remote desktop, touchpad gestures, terminal, files, monitoring, processes, power, clipboard).
 */
final class FluxRemoteUi {
    static final int REQUEST_UPLOAD = 0x4656;
    static final String PREFS = "flux_remote_v2";
    static volatile RemoteSessionUi activeSession;

    private final TermuxActivity activity;
    private final FluxUi ui;

    private FluxRemoteUi(TermuxActivity activity) { this.activity = activity; this.ui = new FluxUi(activity); }

    static void show(TermuxActivity a) { new FluxRemoteUi(a).render(); }

    static void openSession(TermuxActivity a, String deviceId, String mode) {
        JSONObject d = FluxSyncV2.getDevice(a, deviceId);
        if (d == null) { Toast.makeText(a, "Устройство не найдено", Toast.LENGTH_SHORT).show(); return; }
        try { new RemoteSessionUi(a, d, mode).show(); }
        catch (Throwable t) { Toast.makeText(a, "Не удалось открыть сеанс: " + t.getClass().getSimpleName(), Toast.LENGTH_LONG).show(); }
    }

    static void onUploadResult(TermuxActivity a, int resultCode, Intent data) {
        RemoteSessionUi s = activeSession;
        if (s != null) s.onUploadResult(resultCode, data);
    }

    static JSONArray history(Context c) {
        try { return new JSONArray(c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("history", "[]")); }
        catch (Exception e) { return new JSONArray(); }
    }

    /** Diagnostics ring (no secrets: only transport, host:port, operation/error codes and decisions). Stored locally in SharedPreferences. */
    static synchronized void diag(Context c, String event) {
        try {
            if (c == null || event == null) return;
            String clean = event.replaceAll("[\\p{Cntrl}]", " ");
            if (clean.length() > 200) clean = clean.substring(0, 200);
            android.content.SharedPreferences sp = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            JSONArray old = new JSONArray(sp.getString("diag", "[]"));
            if (old.length() > 0 && clean.equals(old.optString(0))) { if (old.optString(0).endsWith(clean)) return; }
            JSONArray next = new JSONArray();
            next.put(new SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(new Date()) + " · " + clean);
            for (int i = 0; i < old.length() && i < 59; i++) next.put(old.opt(i));
            sp.edit().putString("diag", next.toString()).apply();
        } catch (Throwable ignored) {}
    }

    static JSONArray diagnostics(Context c) {
        try { return new JSONArray(c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("diag", "[]")); }
        catch (Exception e) { return new JSONArray(); }
    }

    static void addHistory(Context c, JSONObject entry) {
        try {
            JSONArray old = history(c), next = new JSONArray();
            next.put(entry);
            for (int i = 0; i < old.length() && i < 49; i++) next.put(old.opt(i));
            c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("history", next.toString()).apply();
        } catch (Exception ignored) {}
    }

    private String tr(String ru, String en) { return ui.tr(ru, en); }
    private TextView uiText(String text, float size, int color) { return ui.text(text, Math.round(size), color); }

    private void render() {
        final FluxUi.Screen screen = ui.screen(tr("FluxShell Remote", "FluxShell Remote"));
        LinearLayout body = screen.body;
        LinearLayout info = ui.card(body);
        info.addView(uiText(tr("FluxShell Remote (E2EE)", "FluxShell Remote (E2EE)"), 16, ui.p.text));
        TextView note = uiText(tr("Управление компьютером Windows с телефона через LAN или Relay. Каждый сеанс требует подтверждения на компьютере и выданных там разрешений (экран, ввод, терминал, файлы, буфер обмена, программы, питание, мониторинг). Включите «Разрешить удалённое управление» и выдайте разрешения в FluxShell Desktop → Устройства. Управление этим Android-устройством с ПК в данной версии не поддерживается.",
            "Control a Windows computer from the phone via LAN or Relay. Every session requires confirmation on the PC and permissions granted there (screen, input, terminal, files, clipboard, programs, power, monitoring). Enable \"Allow remote control\" and grant permissions in FluxShell Desktop → Devices. Controlling this Android device from a PC is not supported in this release."), 12.5f, ui.p.muted);
        note.setPadding(0, ui.dp(6), 0, 0);
        info.addView(note);

        ui.section(body, tr("ДОВЕРЕННЫЕ УСТРОЙСТВА", "TRUSTED DEVICES"));
        JSONArray devices = FluxSyncV2.devices(activity);
        if (devices.length() == 0) {
            LinearLayout c = ui.card(body);
            c.addView(uiText(tr("Нет доверенных устройств. Привяжите компьютер в разделе «Синхронизация 2.0 · E2EE» по коду с экрана Desktop (Устройства) или добавьте его через Relay с проверкой отпечатка.", "No trusted devices. Pair a computer in \"Sync 2.0 · E2EE\" using the code from Desktop (Devices) or add it via Relay after fingerprint verification."), 13, ui.p.muted));
        }
        for (int i = 0; i < devices.length(); i++) {
            final JSONObject d = devices.optJSONObject(i);
            if (d == null) continue;
            final String did = d.optString("id", "");
            LinearLayout card = ui.card(body);
            card.addView(uiText(d.optString("name", did) + "  ·  " + (d.optString("platform", "").isEmpty() ? "device" : d.optString("platform")) + " " + d.optString("appVersion", ""), 15, ui.p.text));
            String where = d.optString("lanHost", "").isEmpty() ? tr("LAN-адрес неизвестен (только Relay)", "No LAN address (Relay only)") : "LAN " + d.optString("lanHost") + ":" + d.optInt("lanPort", 47823) + " · " + tr("Remote-порт: ", "Remote port: ") + FluxRemoteClient.remotePort(d) + "  ·  " + tr("Relay: ", "Relay: ") + (d.optString("relayDeviceId", "").isEmpty() ? tr("не привязан (поиск по отпечатку)", "not linked (resolved by fingerprint)") : tr("привязан", "linked"));
            TextView w = uiText(where, 12, ui.p.muted); w.setPadding(0, ui.dp(4), 0, ui.dp(2)); card.addView(w);
            TextView fp = uiText(tr("Отпечаток: ", "Fingerprint: ") + FluxE2ee.displayFingerprint(d.optString("fingerprint", "")), 11.5f, ui.p.muted);
            fp.setTypeface(Typeface.MONOSPACE); fp.setPadding(0, 0, 0, ui.dp(8)); card.addView(fp);
            LinearLayout row = ui.column(); row.setOrientation(LinearLayout.HORIZONTAL);
            AppCompatButton desk = ui.button(tr("Рабочий стол", "Desktop"), true, () -> openSession(activity, did, "desktop"));
            row.addView(desk, weight());
            AppCompatButton term = ui.button(tr("Терминал", "Terminal"), false, () -> openSession(activity, did, "terminal"));
            LinearLayout.LayoutParams p2 = weight(); p2.leftMargin = ui.dp(6); row.addView(term, p2);
            card.addView(row);
            LinearLayout row2 = ui.column(); row2.setOrientation(LinearLayout.HORIZONTAL); row2.setPadding(0, ui.dp(6), 0, 0);
            AppCompatButton files = ui.button(tr("Файлы", "Files"), false, () -> openSession(activity, did, "files"));
            row2.addView(files, weight());
            AppCompatButton mon = ui.button(tr("Мониторинг", "Monitoring"), false, () -> openSession(activity, did, "monitor"));
            LinearLayout.LayoutParams p3 = weight(); p3.leftMargin = ui.dp(6); row2.addView(mon, p3);
            card.addView(row2);
        }

        ui.section(body, tr("ИСТОРИЯ СЕАНСОВ", "SESSION HISTORY"));
        LinearLayout hc = ui.card(body);
        JSONArray history = history(activity);
        if (history.length() == 0) hc.addView(uiText(tr("Сеансов пока не было. Журнал не содержит содержимого экрана, файлов, буфера обмена и секретов.", "No sessions yet. The log contains no screen, file, clipboard or secret content."), 13, ui.p.muted));
        SimpleDateFormat fmt = new SimpleDateFormat("dd.MM HH:mm", Locale.ROOT);
        for (int i = 0; i < history.length() && i < 15; i++) {
            JSONObject h = history.optJSONObject(i); if (h == null) continue;
            String dur = h.optLong("durationSec", 0) > 0 ? " · " + h.optLong("durationSec") + "s" : "";
            String bytes = h.optLong("bytes", 0) > 0 ? " · " + (h.optLong("bytes") / 1024) + " KB" : "";
            TextView line = uiText(fmt.format(new Date(h.optLong("time"))) + " · " + h.optString("deviceName") + " · " + h.optString("mode") + " · " + h.optString("result") + " · " + h.optString("transport").toUpperCase(Locale.ROOT) + dur + bytes, 12, ui.p.muted);
            line.setPadding(0, ui.dp(4), 0, 0);
            hc.addView(line);
        }
        ui.section(body, tr("ДИАГНОСТИКА REMOTE (БЕЗ СЕКРЕТОВ)", "REMOTE DIAGNOSTICS (NO SECRETS)"));
        LinearLayout dc = ui.card(body);
        dc.addView(ui.text(tr("Порты: синхронизация/привязка — 47823 (LAN), Remote — 47824 (LAN, если не указан другой при привязке). Журнал хранит только транспорт, адрес:порт, операции, решения и коды ошибок — без паролей, ключей, содержимого экрана, файлов и буфера обмена. Старые записи вытесняются автоматически.",
            "Ports: sync/pairing — 47823 (LAN), Remote — 47824 (LAN unless another remotePort was advertised at pairing). The log keeps only transport, host:port, operations, decisions and error codes — no passwords, keys, screen, file or clipboard content. Old entries are rotated automatically."), 12, ui.p.muted));
        JSONArray diag = diagnostics(activity);
        if (diag.length() == 0) dc.addView(ui.text(tr("Событий Remote пока не было.", "No Remote events yet."), 12, ui.p.muted));
        for (int i = 0; i < diag.length() && i < 8; i++) {
            TextView line = ui.text(diag.optString(i, ""), 11, ui.p.text);
            line.setTypeface(Typeface.MONOSPACE); line.setPadding(0, ui.dp(3), 0, 0);
            dc.addView(line);
        }
        screen.show();
    }

    private LinearLayout.LayoutParams weight() { LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f); return lp; }

    private static String errorText(String code) {
        if (code == null) return "";
        switch (code) {
            case "denied_by_user": return "Отклонено пользователем на компьютере";
            case "no_permission": return "На компьютере не выданы разрешения для этого действия";
            case "remote_not_allowed": return "Удалённое управление этим устройством не разрешено на компьютере";
            case "remote_disabled": return "Удалённое управление выключено на компьютере";
            case "untrusted_device": return "Компьютер не считает это устройство доверенным — привяжите заново";
            case "pin_mismatch": return "Ключ TLS-сертификата компьютера не совпадает с доверенным ключом";
            case "lan_unreachable": return "Компьютер недоступен в локальной сети";
            case "lan_not_configured": return "LAN-адрес компьютера неизвестен";
            case "relay_offline": return "Нет соединения с Relay";
            case "peer_not_registered_on_relay": return "Компьютер не найден на Relay под вашей учётной записью";
            case "relay_not_configured": return "Relay не настроен";
            case "permissions_revoked": return "Разрешения отозваны";
            case "timeout": return "Превышено время ожидания";
            case "closed_by_user": return "Сеанс завершён пользователем";
            case "no_transport": return "Нет доступного транспорта";
            case "unknown_operation": return "Компьютер не принял запрос Remote (несовпадение порта или версии компонентов). Нужен FluxShell Desktop 0.1.0-alpha.8.2+ и порт Remote 47824 (порт синхронизации 47823 для Remote не используется).";
            case "bad_request": return "Компьютер отклонил запрос Remote как некорректный. Обновите FluxShell на обоих устройствах.";
            case "cloud_not_allowed_in_auto": return "Переключение на официальный Relay в режиме AUTO запрещено без согласия. Выберите LAN или разрешите Cloud в настройках синхронизации.";
            default: return code;
        }
    }

    // =====================================================================================
    static final class RemoteSessionUi {
        private final TermuxActivity activity;
        private final FluxUi ui;
        private final Handler main = new Handler(Looper.getMainLooper());
        private final JSONObject device;
        private final String deviceId, deviceName, mode;
        private final long startedAt = System.currentTimeMillis();
        private Dialog dialog;
        private FluxRemoteCanvas canvas;
        private TextView statusView, topTitle, topInfo, panelHint;
        private ScrollView sideScroll;
        private LinearLayout sideContent, filesList, procContainer, bottomRow;
        private final Set<String> granted = new HashSet<>();
        private final String[] caps;
        private String transport = "";
        private String state = "connecting";
        private FluxRemoteClient client;
        private boolean closed, cleaned, historyWritten, panelBuilt, viewOnly, immersive;
        private JSONArray monitors;
        private int monitorIndex = 0, fps = 10, quality = 65;
        private float scale = 0.75f;
        private TextView btnPanel, btnMonitor, btnQuality, btnFps, btnViewOnly, btnImmersive;
        // terminal
        private TextView termOutput, termStatus;
        private EditText termInput;
        private final StringBuilder termBuffer = new StringBuilder();
        private String terminalId, termShell = "powershell";
        private AppCompatButton termPowerShell, termCmd, termWsl;
        // monitoring / processes / power
        private TextView monitorText, procText;
        private EditText procPathBox;
        // files
        private EditText filePathBox;
        private TextView fileStatus;
        private String currentPath = "C:\\Users";
        private JSONArray currentEntries = new JSONArray();
        private FileOutputStream downloadStream;
        private String downloadRemote = "", downloadLocal = "";
        private long downloadDone, downloadTotal;
        private boolean downloading, uploading;
        // frames
        private final ExecutorService decodeExec = Executors.newSingleThreadExecutor();
        private final AtomicBoolean decodeBusy = new AtomicBoolean(false);
        private volatile JSONObject pendingFrame;
        private int shownFrames, currentFps;
        private long fpsWindowStart = android.os.SystemClock.elapsedRealtime();

        RemoteSessionUi(TermuxActivity activity, JSONObject device, String mode) {
            this.activity = activity; this.ui = new FluxUi(activity); this.device = device;
            this.deviceId = device.optString("id", ""); this.deviceName = device.optString("name", deviceId);
            this.mode = mode == null ? "desktop" : mode;
            this.caps = capsForMode(this.mode);
            // adaptive source width hint: roughly match the phone's screen width (host clamps 480..1920 px and caps the frame width at 1920*scale)
            this.scale = Math.max(0.35f, Math.min(0.75f, activity.getResources().getDisplayMetrics().widthPixels / 1920f));
        }

        private static String[] capsForMode(String mode) {
            switch (mode) {
                case "terminal": return new String[]{"terminal", "monitoring", "clipboard"};
                case "files": return new String[]{"files-read", "files-write", "monitoring"};
                case "monitor": return new String[]{"monitoring"};
                default: return new String[]{"screen", "input", "clipboard", "monitoring", "terminal", "files-read", "files-write", "programs", "power"};
            }
        }

        private boolean isDesktop() { return "desktop".equals(mode); }
        private String tr(String ru, String en) { return ui.tr(ru, en); }
        private TextView uiText(String text, float size, int color) { return ui.text(text, Math.round(size), color); }
        private boolean has(String cap) { return granted.contains(cap); }
        private boolean canInput() { return !viewOnly && has("input") && client != null && client.isActive(); }
        private int dp(int v) { return ui.dp(v); }

        void show() {
            FrameLayout root = new FrameLayout(activity);
            root.setBackgroundColor(0xFF04070A);
            canvas = new FluxRemoteCanvas(activity);
            canvas.setInput(new FluxRemoteCanvas.Input() {
                @Override public void mouseMove(int nx, int ny) { if (canInput()) sendInput("mm", "x", nx, "y", ny); }
                @Override public void mouseButton(String button, boolean down) { if (canInput()) { JSONObject p = new JSONObject(); try { p.put("t", "input").put("k", "mb").put("b", button).put("down", down); } catch (Exception ignored) {} client.send(p); } }
                @Override public void wheel(int delta) { if (canInput()) sendInput("wheel", "delta", delta); }
            });
            canvas.setInputEnabled(false);
            root.addView(canvas, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            // top bar
            LinearLayout top = new LinearLayout(activity); top.setOrientation(LinearLayout.HORIZONTAL); top.setGravity(Gravity.CENTER_VERTICAL);
            top.setBackgroundColor(0xCC0B1116); top.setPadding(dp(4), dp(4), dp(8), dp(4));
            TextView back = barButton("✕", true, () -> close("closed_by_user")); top.addView(back);
            topTitle = uiText(deviceName + " · " + modeLabel(mode), 14, ui.p.text); topTitle.setTypeface(Typeface.DEFAULT_BOLD); topTitle.setSingleLine(true); topTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f); tp.leftMargin = dp(4); top.addView(topTitle, tp);
            topInfo = uiText("", 11, ui.p.primary); topInfo.setSingleLine(true); top.addView(topInfo);
            FrameLayout.LayoutParams topLp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP); root.addView(top, topLp);

            // status strip under top bar (click-through except text)
            statusView = uiText(tr("Подключение…", "Connecting…"), 12, 0xFFA7F3D0);
            statusView.setBackgroundColor(0x990B1116); statusView.setPadding(dp(10), dp(4), dp(10), dp(4));
            FrameLayout.LayoutParams stLp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP); stLp.topMargin = dp(44); root.addView(statusView, stLp);

            // side panel
            sideScroll = new ScrollView(activity);
            sideScroll.setBackgroundColor(0xEE0F161B);
            sideContent = new LinearLayout(activity); sideContent.setOrientation(LinearLayout.VERTICAL); sideContent.setPadding(dp(10), dp(10), dp(10), dp(16));
            sideScroll.addView(sideContent, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            panelHint = uiText(tr("Ожидание подтверждения на компьютере…\nРазрешите сеанс в FluxShell Desktop (всплывающее окно или индикатор сеанса).", "Waiting for confirmation on the computer…\nApprove the session in FluxShell Desktop (dialog or session indicator)."), 13, ui.p.muted);
            sideContent.addView(panelHint);
            FrameLayout.LayoutParams spLp = new FrameLayout.LayoutParams(isDesktop() ? Math.min(dp(320), (int) (activity.getResources().getDisplayMetrics().widthPixels * 0.78f)) : ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END);
            spLp.topMargin = dp(70); spLp.bottomMargin = dp(50);
            root.addView(sideScroll, spLp);
            sideScroll.setVisibility(isDesktop() ? View.GONE : View.VISIBLE);
            if (!isDesktop()) { canvas.setVisibility(View.GONE); statusView.setVisibility(View.GONE); }

            // bottom bar
            HorizontalScrollView bottomScroll = new HorizontalScrollView(activity);
            bottomScroll.setHorizontalScrollBarEnabled(false); bottomScroll.setBackgroundColor(0xCC0B1116);
            bottomRow = new LinearLayout(activity); bottomRow.setOrientation(LinearLayout.HORIZONTAL); bottomRow.setPadding(dp(4), dp(3), dp(4), dp(3));
            bottomScroll.addView(bottomRow);
            btnPanel = barButton(tr("☰ Панель", "☰ Panel"), false, this::togglePanel);
            bottomRow.addView(btnPanel);
            if (isDesktop()) {
                btnMonitor = barButton("Монитор 1", false, this::cycleMonitor); bottomRow.addView(btnMonitor);
                btnQuality = barButton("Качество " + quality, false, this::cycleQuality); bottomRow.addView(btnQuality);
                btnFps = barButton("FPS " + fps, false, this::cycleFps); bottomRow.addView(btnFps);
                btnViewOnly = barButton(tr("Просмотр", "View only"), false, this::toggleViewOnly); bottomRow.addView(btnViewOnly);
                btnImmersive = barButton(tr("⛶ Экран", "⛶ Fullscreen"), false, this::toggleImmersive); bottomRow.addView(btnImmersive);
                btnMonitor.setEnabled(false); btnQuality.setEnabled(false); btnFps.setEnabled(false); btnViewOnly.setEnabled(false);
            }
            TextView disconnect = barButton(tr("Отключиться", "Disconnect"), true, () -> close("closed_by_user")); bottomRow.addView(disconnect);
            FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM); root.addView(bottomScroll, bp);

            dialog = new FluxDialog(activity, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
            dialog.setContentView(root);
            dialog.setCanceledOnTouchOutside(false);
            dialog.setOnCancelListener(d -> close("closed_by_user"));
            dialog.setOnDismissListener(d -> cleanup());
            activeSession = this;
            dialog.show();
            Window window = dialog.getWindow();
            if (window != null) {
                window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
                window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE | WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN);
                FluxSftpUi.safeFullscreen(window, root);
            }

            client = new FluxRemoteClient(activity, device, caps, false);
            client.start(new FluxRemoteClient.Listener() {
                @Override public void onState(String st, String tr, String message) { main.post(() -> handleState(st, tr, message)); }
                @Override public void onMessage(JSONObject payload) { main.post(() -> handleMessage(payload)); }
                @Override public void onClosed(String reason) { main.post(() -> handleClosed(reason)); }
            });
            updateStatus();
        }

        private String modeLabel(String m) {
            switch (m) { case "terminal": return tr("Терминал", "Terminal"); case "files": return tr("Файлы", "Files"); case "monitor": return tr("Мониторинг", "Monitoring"); default: return tr("Рабочий стол", "Desktop"); }
        }

        private TextView barButton(String text, boolean danger, Runnable action) {
            TextView b = new TextView(activity);
            b.setText(text); b.setTextSize(12.5f); b.setTextColor(danger ? 0xFFFECACA : ui.p.text); b.setGravity(Gravity.CENTER);
            b.setPadding(dp(11), dp(8), dp(11), dp(8)); b.setSingleLine(true);
            GradientDrawable bg = new GradientDrawable(); bg.setCornerRadius(dp(9)); bg.setColor(danger ? 0xFF4A1D1D : 0xFF17242C); bg.setStroke(dp(1), danger ? 0xFF7F2D2D : 0xFF2A3C46);
            b.setBackground(bg); b.setClickable(true); b.setFocusable(true);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT); lp.rightMargin = dp(5); b.setLayoutParams(lp);
            b.setOnClickListener(v -> { if (!b.isEnabled()) return; action.run(); });
            b.setAlpha(1f);
            return b;
        }

        private AppCompatButton panelButton(String text, boolean primary, Runnable action) {
            AppCompatButton b = ui.button(text, primary, action);
            b.setTextSize(13); b.setMinHeight(dp(42)); b.setMinimumHeight(dp(42)); b.setPadding(dp(10), dp(6), dp(10), dp(6));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT); lp.rightMargin = dp(6); lp.topMargin = dp(4); b.setLayoutParams(lp);
            return b;
        }

        private LinearLayout panelRow() { LinearLayout r = new LinearLayout(activity); r.setOrientation(LinearLayout.HORIZONTAL); r.setPadding(0, dp(4), 0, 0); return r; }
        private void panelTitle(String text) { TextView v = uiText(text, 13.5f, ui.p.primary); v.setTypeface(Typeface.DEFAULT_BOLD); v.setPadding(0, dp(12), 0, dp(4)); sideContent.addView(v); }
        private TextView panelText(String text, float size, int color) { TextView v = uiText(text, size, color); v.setPadding(0, dp(3), 0, dp(3)); sideContent.addView(v); return v; }
        private EditText panelEdit(String hint, String value, int inputType) {
            EditText e = new EditText(activity); e.setHint(hint); e.setText(value == null ? "" : value); e.setTextSize(13); e.setTextColor(ui.p.text); e.setHintTextColor(ui.p.muted);
            e.setInputType(inputType); e.setSingleLine(true); e.setPadding(dp(8), dp(6), dp(8), dp(6));
            GradientDrawable bg = new GradientDrawable(); bg.setCornerRadius(dp(8)); bg.setColor(0xFF0B1217); bg.setStroke(dp(1), 0xFF2A3C46); e.setBackground(bg);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT); lp.topMargin = dp(4); lp.bottomMargin = dp(2); sideContent.addView(e, lp);
            return e;
        }

        private void setStatus(String text, boolean error) {
            if (statusView == null) return;
            statusView.setText(text); statusView.setTextColor(error ? 0xFFFCA5A5 : 0xFFA7F3D0);
        }

        private void toast(String text) { Toast.makeText(activity, text, Toast.LENGTH_SHORT).show(); }

        private void updateStatus() {
            if (client == null) return;
            String trn = transport.isEmpty() ? client.transport() : transport;
            long since = System.currentTimeMillis() - startedAt;
            String info = (trn.isEmpty() ? "" : trn.toUpperCase(Locale.ROOT)) + (client.latencyMs() > 0 ? " · " + client.latencyMs() + " ms" : "") + (currentFps > 0 ? " · " + currentFps + " fps" : "");
            if (topInfo != null) topInfo.setText(info);
            if (statusView != null && "active".equals(state) && !isDesktop()) setStatus(tr("Сеанс активен · ", "Session active · ") + info + " · " + (since / 60000) + ":" + String.format(Locale.ROOT, "%02d", (since / 1000) % 60), false);
            main.removeCallbacks(statusTick);
            if (!closed && !cleaned) main.postDelayed(statusTick, 1000);
        }
        private final Runnable statusTick = new Runnable() { @Override public void run() { if (!closed && !cleaned) { updateStatus(); if (client != null && "active".equals(state) && isDesktop() && statusView.getVisibility() != View.VISIBLE) statusView.setVisibility(View.VISIBLE); } } };

        // ---------- state / lifecycle ----------
        private void handleState(String st, String trn, String message) {
            if (closed) return;
            state = st; transport = trn;
            if ("switched".equals(st)) { toast(tr("LAN недоступен — переключение на Relay", "LAN unavailable — switching to Relay")); }
            if ("waiting".equals(st)) setStatus(tr("Ожидание подтверждения на компьютере…", "Waiting for confirmation on the computer…"), false);
            if ("error".equals(st)) setStatus(tr("Ошибка: ", "Error: ") + errorText(message), true);
            updateStatus();
        }

        private void handleClosed(String reason) {
            if (cleaned) return;
            if (closed && "closed_by_user".equals(reason)) return;
            if (!closed) {
                closed = true;
                String text = errorText(reason);
                if (statusView != null) { statusView.setVisibility(View.VISIBLE); setStatus(tr("Сеанс завершён: ", "Session ended: ") + text, true); }
                toast(tr("Сеанс завершён: ", "Session ended: ") + text);
                if (dialog != null && dialog.isShowing()) dialog.dismiss();
                else cleanup();
            }
        }

        private void close(String reason) {
            if (closed) { if (dialog != null && dialog.isShowing()) dialog.dismiss(); return; }
            closed = true; state = "closed";
            if (client != null) { try { client.disconnect(); } catch (Throwable ignored) {} }
            if (dialog != null && dialog.isShowing()) dialog.dismiss(); else cleanup();
            if (!"closed_by_user".equals(reason)) toast(errorText(reason));
        }

        private void cleanup() {
            if (cleaned) return;
            cleaned = true; closed = true;
            if (activeSession == this) activeSession = null;
            main.removeCallbacks(statusTick);
            try { if (client != null) client.disconnect(); } catch (Throwable ignored) {}
            try { decodeExec.shutdownNow(); } catch (Throwable ignored) {}
            try { if (downloadStream != null) downloadStream.close(); } catch (Throwable ignored) {}
            hideKeyboard();
            writeHistory();
        }

        private void writeHistory() {
            if (historyWritten) return;
            historyWritten = true;
            try {
                JSONObject h = new JSONObject();
                String result = "active".equals(state) || client == null ? (client != null && client.lastError().isEmpty() ? "completed" : client.lastError()) : client.lastError().isEmpty() ? "closed" : client.lastError();
                if ("connecting".equals(state)) result = "closed";
                h.put("time", System.currentTimeMillis()).put("deviceId", deviceId).put("deviceName", deviceName).put("mode", mode).put("result", result)
                    .put("transport", client == null ? "" : client.transport()).put("durationSec", Math.max(0, (System.currentTimeMillis() - startedAt) / 1000))
                    .put("bytes", client == null ? 0 : client.bytesSent() + client.bytesReceived());
                FluxRemoteUi.addHistory(activity, h);
            } catch (Exception ignored) {}
        }

        private void hideKeyboard() {
            try {
                android.view.inputmethod.InputMethodManager imm = (android.view.inputmethod.InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
                View focus = activity.getCurrentFocus();
                if (imm != null && focus != null) imm.hideSoftInputFromWindow(focus.getWindowToken(), 0);
            } catch (Exception ignored) {}
        }

        // ---------- frame decoding ----------
        private void queueFrame(JSONObject payload) {
            pendingFrame = payload;
            if (decodeBusy.compareAndSet(false, true)) decodeExec.execute(() -> {
                try {
                    JSONObject f;
                    while ((f = pendingFrame) != null) {
                        pendingFrame = null;
                        final String data = f.optString("data", "");
                        if (data.isEmpty()) continue;
                        final Bitmap bmp;
                        try { byte[] bytes = FluxSyncCrypto.unbase64(data); bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, new BitmapFactory.Options()); }
                        catch (Throwable t) { continue; }
                        if (bmp == null || cleaned) continue;
                        final long seq = f.optLong("seq", 0);
                        main.post(() -> {
                            if (cleaned || closed) { bmp.recycle(); return; }
                            if (seq < lastShownSeq) { bmp.recycle(); return; }
                            lastShownSeq = seq; canvas.setBitmap(bmp); shownFrames++;
                            long now = android.os.SystemClock.elapsedRealtime();
                            if (now - fpsWindowStart >= 1000) { currentFps = (int) (shownFrames * 1000 / Math.max(1, now - fpsWindowStart)); shownFrames = 0; fpsWindowStart = now; }
                        });
                    }
                } catch (Throwable ignored) {}
                finally { decodeBusy.set(false); if (pendingFrame != null && !cleaned) queueFrame(pendingFrame); }
            });
        }
        private long lastShownSeq = -1;

        // ---------- protocol messages ----------
        private void handleMessage(JSONObject p) {
            if (cleaned) return;
            String t = p.optString("t", "");
            try {
                switch (t) {
                    case "auth-result": onAuthResult(p); break;
                    case "frame": queueFrame(p); break;
                    case "clip": onClipReceived(p); break;
                    case "term-opened": onTermOpened(p); break;
                    case "term-data": onTermData(p); break;
                    case "term-exit": onTermExit(p); break;
                    case "sysinfo-result": onSysInfo(p); break;
                    case "proc-result": onProcList(p); break;
                    case "proc-start-result": toast(p.optBoolean("ok", false) ? tr("Программа запущена", "Program started") : tr("Не удалось запустить: ", "Start failed: ") + p.optString("error", "")); break;
                    case "proc-stop-result": toast(p.optBoolean("ok", false) ? tr("Процесс остановлен", "Process stopped") : tr("Не удалось остановить процесс", "Could not stop process")); break;
                    case "power-result": toast(p.optBoolean("ok", false) ? tr("Команда питания подтверждена на ПК", "Power command confirmed on the PC") : tr("Команда питания отклонена", "Power command denied")); break;
                    case "file-list-result": onFileList(p); break;
                    case "file-chunk": onFileChunk(p); break;
                    case "file-put-ready": if (!p.optBoolean("ok", false)) { uploading = false; setFileStatus(tr("Загрузка отклонена: ", "Upload rejected: ") + p.optString("error", "")); } break;
                    case "file-put-done": uploading = false; setFileStatus(p.optBoolean("ok", false) ? tr("Файл загружен: ", "Uploaded: ") + p.optString("path", "") : tr("Ошибка загрузки: ", "Upload error: ") + p.optString("error", "")); break;
                    case "monitors": monitors = p.optJSONArray("monitors"); break;
                }
            } catch (Throwable ignored) {}
        }

        private void onAuthResult(JSONObject p) {
            if (!p.optBoolean("ok", false)) return;
            granted.clear();
            JSONArray g = p.optJSONArray("granted");
            if (g != null) for (int i = 0; i < g.length(); i++) granted.add(g.optString(i));
            monitors = p.optJSONArray("monitors");
            monitorIndex = 0;
            if (monitors != null) for (int i = 0; i < monitors.length(); i++) { JSONObject m = monitors.optJSONObject(i); if (m != null && m.optBoolean("primary", false)) { monitorIndex = i; break; } }
            if (p.optBoolean("viewOnly", false) && !viewOnly) toggleViewOnlyInternal(true);
            state = "active";
            if (btnMonitor != null) btnMonitor.setEnabled(true);
            if (btnQuality != null) btnQuality.setEnabled(true);
            if (btnFps != null) btnFps.setEnabled(true);
            if (btnViewOnly != null) btnViewOnly.setEnabled(true);
            canvas.setInputEnabled(!viewOnly && has("input"));
            boolean firstBuild = !panelBuilt;
            buildPanel();
            updateMonitorLabel(); updateBottomLabels();
            sendConfig();
            if (has("monitoring")) { sendSimple("sysinfo"); sendSimple("proc-list"); }
            if (has("terminal") && ("terminal".equals(mode) || isDesktop())) openTerminal();
            if (has("files-read") && ("files".equals(mode) || isDesktop())) requestFileList(currentPath);
            if (!isDesktop()) { sideScroll.setVisibility(View.VISIBLE); setStatus(tr("Сеанс активен", "Session active"), false); sideScroll.post(() -> sideScroll.fullScroll(View.FOCUS_UP)); }
            else if (firstBuild) { canvas.requestFocus(); }
            updateStatus();
            toast(tr("Сеанс активен · разрешено: ", "Session active · granted: ") + String.join(", ", granted));
        }

        private void sendSimple(String t) { if (client == null) return; JSONObject p = new JSONObject(); try { p.put("t", t); } catch (Exception ignored) {} client.send(p); }

        private void sendInput(String kind, Object... kv) {
            if (client == null) return;
            JSONObject p = new JSONObject();
            try { p.put("t", "input").put("k", kind); for (int i = 0; i + 1 < kv.length; i += 2) p.put(String.valueOf(kv[i]), kv[i + 1]); } catch (Exception ignored) {}
            client.send(p);
        }

        private void sendConfig() {
            if (client == null) return;
            JSONObject p = new JSONObject();
            try { p.put("t", "config").put("monitor", monitorIndex).put("fps", fps).put("quality", quality).put("viewOnly", viewOnly).put("scale", scale); } catch (Exception ignored) {}
            client.send(p);
            updateBottomLabels();
        }

        // ---------- bottom bar actions ----------
        private void togglePanel() {
            if (!panelBuilt) { toast(tr("Ожидание подтверждения сеанса…", "Waiting for session confirmation…")); return; }
            boolean show = sideScroll.getVisibility() != View.VISIBLE;
            sideScroll.setVisibility(show ? View.VISIBLE : View.GONE);
            if (show) sideScroll.post(() -> sideScroll.fullScroll(View.FOCUS_UP));
            updateBottomLabels();
        }

        private void cycleMonitor() {
            if (monitors == null || monitors.length() == 0) return;
            monitorIndex = (monitorIndex + 1) % monitors.length();
            updateMonitorLabel(); sendConfig();
            toast(tr("Монитор ", "Monitor ") + (monitorIndex + 1) + " из " + monitors.length());
        }
        private void updateMonitorLabel() { if (btnMonitor != null) btnMonitor.setText("Монитор " + (monitorIndex + 1) + (monitors != null ? "/" + monitors.length() : "")); }

        private static final int[] QUALITIES = {35, 50, 65, 75, 85};
        private void cycleQuality() {
            int idx = 0; for (int i = 0; i < QUALITIES.length; i++) if (QUALITIES[i] == quality) idx = i;
            quality = QUALITIES[(idx + 1) % QUALITIES.length]; sendConfig();
        }
        private static final int[] FPSS = {5, 8, 10, 15, 20, 25, 30};
        private void cycleFps() {
            int idx = 0; for (int i = 0; i < FPSS.length; i++) if (FPSS[i] == fps) idx = i;
            fps = FPSS[(idx + 1) % FPSS.length]; sendConfig();
        }

        private void toggleViewOnly() { toggleViewOnlyInternal(!viewOnly); sendConfig(); }
        private void toggleViewOnlyInternal(boolean on) {
            viewOnly = on;
            canvas.setInputEnabled(!viewOnly && has("input"));
            updateBottomLabels();
        }

        private void toggleImmersive() {
            immersive = !immersive;
            Window w = dialog == null ? null : dialog.getWindow();
            if (w == null) return;
            View decor = w.getDecorView();
            if (immersive) {
                decor.setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
                if (sideScroll.getVisibility() == View.VISIBLE && isDesktop()) sideScroll.setVisibility(View.GONE);
            } else {
                decor.setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE);
            }
            updateBottomLabels();
        }

        private void updateBottomLabels() {
            if (btnPanel != null) btnPanel.setText(sideScroll.getVisibility() == View.VISIBLE ? tr("☰ Скрыть", "☰ Hide") : tr("☰ Панель", "☰ Panel"));
            if (btnQuality != null) btnQuality.setText(tr("Качество ", "Quality ") + quality);
            if (btnFps != null) btnFps.setText("FPS " + fps);
            if (btnViewOnly != null) btnViewOnly.setText(tr("Просмотр: ", "View only: ") + (viewOnly ? tr("вкл", "on") : tr("выкл", "off")));
            if (btnImmersive != null) btnImmersive.setText(immersive ? tr("⛶ Обычный", "⛶ Windowed") : tr("⛶ Экран", "⛶ Fullscreen"));
        }

        // ---------- side panel ----------
        private void buildPanel() {
            panelBuilt = true;
            sideContent.removeAllViews();
            panelHint = null;
            boolean any = false;
            if (has("clipboard")) { any = true; buildClipboard(); }
            if (has("terminal") && ("terminal".equals(mode) || isDesktop())) { any = true; buildTerminal(); }
            if (has("monitoring") || has("programs")) { any = true; buildMonitoring(); }
            if (has("power") && isDesktop()) { any = true; buildPower(); }
            if ((has("files-read") || has("files-write")) && ("files".equals(mode) || isDesktop())) { any = true; buildFiles(); }
            if (!any) panelText(tr("На компьютере не выдано дополнительных разрешений для панели. Доступно только управление в пределах выданных прав.", "No additional panel permissions were granted on the computer."), 13, ui.p.muted);
            updateBottomLabels();
        }

        private void buildClipboard() {
            panelTitle(tr("Буфер обмена", "Clipboard"));
            LinearLayout r = panelRow();
            r.addView(panelButton(tr("Получить с ПК", "Get from PC"), false, () -> { sendSimple("clipboard-get"); toast(tr("Запрос буфера отправлен", "Clipboard request sent")); }));
            r.addView(panelButton(tr("Отправить на ПК", "Send to PC"), false, this::sendClipboard));
            sideContent.addView(r);
        }

        private void sendClipboard() {
            try {
                ClipboardManager cm = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
                CharSequence text = cm == null ? null : cm.getPrimaryClip() == null ? null : (cm.getPrimaryClip().getItemCount() > 0 ? cm.getPrimaryClip().getItemAt(0).coerceToText(activity) : null);
                if (text == null || text.length() == 0) { toast(tr("Буфер обмена Android пуст", "Android clipboard is empty")); return; }
                String value = text.toString(); if (value.length() > 100000) value = value.substring(0, 100000);
                JSONObject p = new JSONObject(); p.put("t", "clipboard-set").put("text", value); client.send(p);
                toast(tr("Буфер отправлен на ПК", "Clipboard sent to PC"));
            } catch (Exception e) { toast(tr("Не удалось прочитать буфер", "Cannot read clipboard")); }
        }

        private void onClipReceived(JSONObject p) {
            String text = p.optString("text", "");
            try {
                ClipboardManager cm = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("FluxShell Remote", text));
                toast(tr("Буфер обмена получен с ПК", "Clipboard received from PC"));
            } catch (Exception e) { toast(tr("Не удалось записать буфер", "Cannot set clipboard")); }
        }

        // ----- terminal -----
        private void buildTerminal() {
            panelTitle(tr("Терминал на ПК (PowerShell / CMD / WSL)", "Terminal on the PC (PowerShell / CMD / WSL)"));
            LinearLayout shells = panelRow();
            termPowerShell = panelButton("PowerShell", false, () -> selectShell("powershell")); shells.addView(termPowerShell);
            termCmd = panelButton("CMD", false, () -> selectShell("cmd")); shells.addView(termCmd);
            termWsl = panelButton("WSL", false, () -> selectShell("wsl")); shells.addView(termWsl);
            shells.addView(panelButton(tr("Открыть заново", "Reopen"), false, this::openTerminal));
            sideContent.addView(shells);
            termStatus = uiText("", 11.5f, ui.p.muted); termStatus.setPadding(0, dp(2), 0, dp(2)); sideContent.addView(termStatus);
            ScrollView outScroll = new ScrollView(activity);
            GradientDrawable bg = new GradientDrawable(); bg.setCornerRadius(dp(10)); bg.setColor(0xFF070B0D); bg.setStroke(dp(1), 0xFF22313A);
            outScroll.setBackground(bg);
            termOutput = new TextView(activity); termOutput.setTextSize(10.5f); termOutput.setTextColor(0xFFC8EBE0); termOutput.setTypeface(Typeface.MONOSPACE);
            termOutput.setPadding(dp(8), dp(8), dp(8), dp(8)); termOutput.setTextIsSelectable(true);
            outScroll.addView(termOutput, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(isDesktop() ? 190 : 260)); olp.topMargin = dp(4);
            sideContent.addView(outScroll, olp);
            termInput = panelEdit(tr("Команда… (Enter — отправить)", "Command… (Enter to send)"), "", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            termInput.setImeOptions(EditorInfo.IME_ACTION_SEND);
            termInput.setEnabled(false);
            termInput.setOnEditorActionListener((v, actionId, event) -> { sendTerminalLine(); return true; });
            LinearLayout r = panelRow();
            r.addView(panelButton(tr("Отправить", "Send"), true, this::sendTerminalLine));
            r.addView(panelButton(tr("Ctrl+C", "Ctrl+C"), false, () -> { if (terminalId != null) sendTerminalData("\u0003".getBytes(java.nio.charset.StandardCharsets.UTF_8)); }));
            r.addView(panelButton(tr("Очистить", "Clear"), false, () -> { termBuffer.setLength(0); if (termOutput != null) termOutput.setText(""); }));
            sideContent.addView(r);
            updateShellButtons();
        }

        private void updateShellButtons() {
            if (termPowerShell == null) return;
            termPowerShell.setAlpha("powershell".equals(termShell) ? 1f : 0.6f);
            termCmd.setAlpha("cmd".equals(termShell) ? 1f : 0.6f);
            termWsl.setAlpha("wsl".equals(termShell) ? 1f : 0.6f);
        }

        private void selectShell(String shell) {
            termShell = shell; updateShellButtons();
            if (terminalId != null || "terminal".equals(mode)) openTerminal();
        }

        private void openTerminal() {
            if (client == null || !has("terminal")) return;
            JSONObject p = new JSONObject();
            try { p.put("t", "term-open").put("id", "term1").put("shell", termShell).put("cols", 120).put("rows", 36); } catch (Exception ignored) {}
            client.send(p);
            if (termStatus != null) termStatus.setText(tr("Открытие терминала…", "Opening terminal…"));
        }

        private void sendTerminalLine() {
            if (termInput == null || terminalId == null) { toast(tr("Терминал ещё не открыт", "Terminal is not open yet")); return; }
            String line = termInput.getText().toString();
            termInput.setText("");
            sendTerminalData((line + "\r").getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }

        private void sendTerminalData(byte[] data) {
            if (terminalId == null || client == null) return;
            JSONObject p = new JSONObject();
            try { p.put("t", "term-input").put("id", terminalId).put("data", FluxSyncCrypto.base64(data)); } catch (Exception ignored) {}
            client.send(p);
        }

        private void onTermOpened(JSONObject p) {
            if (p.optBoolean("ok", false)) {
                terminalId = p.optString("id", "term1");
                if (p.has("shell")) { termShell = p.optString("shell", termShell); updateShellButtons(); }
                if (termStatus != null) termStatus.setText(tr("Терминал открыт: ", "Terminal opened: ") + terminalId);
                if (termInput != null) termInput.setEnabled(true);
            } else {
                terminalId = null;
                if (termStatus != null) termStatus.setText(tr("Отказ: ", "Denied: ") + errorText(p.optString("error", "")));
                if (termInput != null) termInput.setEnabled(false);
            }
        }

        private void onTermData(JSONObject p) {
            if (terminalId == null || !terminalId.equals(p.optString("id", ""))) return;
            try {
                String text = new String(FluxSyncCrypto.unbase64(p.optString("data", "")), java.nio.charset.StandardCharsets.UTF_8);
                termBuffer.append(text);
                if (termBuffer.length() > 80000) termBuffer.delete(0, termBuffer.length() - 60000);
                if (termOutput != null) termOutput.setText(termBuffer.toString());
            } catch (Exception ignored) {}
        }

        private void onTermExit(JSONObject p) {
            if (terminalId == null || !terminalId.equals(p.optString("id", ""))) return;
            terminalId = null;
            termBuffer.append("\n[процесс завершён]\n");
            if (termOutput != null) termOutput.setText(termBuffer.toString());
            if (termStatus != null) termStatus.setText(tr("Терминал закрыт", "Terminal closed"));
            if (termInput != null) termInput.setEnabled(false);
        }

        // ----- monitoring / processes / power -----
        private void buildMonitoring() {
            panelTitle(tr("Мониторинг компьютера", "PC monitoring"));
            monitorText = panelText(tr("Нажмите «Обновить».", "Press Refresh."), 12, ui.p.text);
            LinearLayout r = panelRow();
            r.addView(panelButton(tr("Обновить", "Refresh"), false, () -> { if (has("monitoring")) { sendSimple("sysinfo"); sendSimple("proc-list"); } }));
            if (has("programs")) r.addView(panelButton(tr("Список процессов", "Process list"), false, () -> sendSimple("proc-list")));
            sideContent.addView(r);
            panelTitle(tr("Процессы", "Processes"));
            procText = panelText("", 11, ui.p.muted);
            procContainer = new LinearLayout(activity); procContainer.setOrientation(LinearLayout.VERTICAL); sideContent.addView(procContainer);
            if (has("programs")) {
                procPathBox = panelEdit(tr("Полный путь к .exe на ПК (например C:\\Windows\\notepad.exe)", "Full path to .exe on the PC (e.g. C:\\Windows\\notepad.exe)"), "", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
                sideContent.addView(panelButton(tr("Запустить программу", "Start program"), false, () -> {
                    String path = procPathBox.getText().toString().trim();
                    if (path.isEmpty()) { toast(tr("Укажите путь к .exe", "Enter .exe path")); return; }
                    JSONObject p = new JSONObject(); try { p.put("t", "proc-start").put("path", path); } catch (Exception ignored) {} client.send(p);
                }));
            }
        }

        private void onSysInfo(JSONObject p) {
            if (monitorText == null) return;
            StringBuilder sb = new StringBuilder();
            sb.append(p.optString("host", "")).append(" · ").append(p.optString("os", "")).append('\n');
            sb.append("CPU: ").append(p.optDouble("cpu", 0)).append("% · RAM: ").append(p.optLong("ramUsedMb", 0)).append("/").append(p.optLong("ramTotalMb", 0)).append(" MB\n");
            JSONArray disks = p.optJSONArray("disks");
            if (disks != null) for (int i = 0; i < disks.length(); i++) {
                JSONObject d = disks.optJSONObject(i); if (d == null) continue;
                sb.append(d.optString("name", "")).append(" ").append(d.optDouble("freeGb", 0)).append("/").append(d.optDouble("totalGb", 0)).append(" GB  ");
            }
            long up = p.optLong("uptimeSec", 0);
            sb.append("\nСеть: ↓").append(p.optLong("netRx", 0) / 1048576).append(" MB ↑").append(p.optLong("netTx", 0) / 1048576).append(" MB · Uptime: ").append(up / 3600).append(":").append(String.format(Locale.ROOT, "%02d", (up % 3600) / 60)).append(" · процессов: ").append(p.optInt("processes", 0));
            monitorText.setText(sb.toString());
        }

        private void onProcList(JSONObject p) {
            if (procContainer == null) return;
            procContainer.removeAllViews();
            JSONArray procs = p.optJSONArray("procs");
            if (!p.optBoolean("ok", false) || procs == null) { if (procText != null) procText.setText(tr("Нет разрешения или списка процессов", "No permission or process list")); return; }
            if (procText != null) procText.setText(tr("Нажмите на процесс, чтобы остановить его (нужно разрешение «программы»).", "Tap a process to stop it (requires the programs permission)."));
            for (int i = 0; i < procs.length(); i++) {
                JSONObject pr = procs.optJSONObject(i); if (pr == null) continue;
                final int pid = pr.optInt("id", 0); final String name = pr.optString("name", "");
                TextView row = uiText("• " + name + "  ·  PID " + pid + "  ·  " + pr.optDouble("memMb", 0) + " MB", 11.5f, ui.p.text);
                row.setTypeface(Typeface.MONOSPACE); row.setPadding(dp(4), dp(6), dp(4), dp(6));
                if (has("programs")) row.setOnClickListener(v -> new FluxDialog.Builder(activity).setTitle(tr("Остановить процесс", "Stop process")).setMessage(name + " (PID " + pid + ")?")
                    .setPositiveButton(tr("Остановить", "Stop"), (d, w) -> { JSONObject q = new JSONObject(); try { q.put("t", "proc-stop").put("id", pid); } catch (Exception ignored) {} client.send(q); })
                    .setNegativeButton(tr("Отмена", "Cancel"), null).show());
                procContainer.addView(row);
                if (i >= 39) break;
            }
        }

        private void buildPower() {
            panelTitle(tr("Питание компьютера (отдельное подтверждение на ПК)", "PC power (separate confirmation on the PC)"));
            LinearLayout r = panelRow();
            r.addView(panelButton(tr("Выключить", "Shutdown"), false, () -> confirmPower("shutdown")));
            r.addView(panelButton(tr("Перезагрузка", "Reboot"), false, () -> confirmPower("reboot")));
            r.addView(panelButton(tr("Сон", "Sleep"), false, () -> confirmPower("sleep")));
            sideContent.addView(r);
        }

        private void confirmPower(String action) {
            String label = "shutdown".equals(action) ? tr("выключить", "shut down") : "reboot".equals(action) ? tr("перезагрузить", "reboot") : tr("перевести в сон", "sleep");
            new FluxDialog.Builder(activity).setTitle(tr("Управление питанием", "Power control"))
                .setMessage(tr("Отправить на компьютер «" + deviceName + "» команду «" + label + "»? Компьютер дополнительно запросит подтверждение на своём экране.", "Send \"" + label + "\" to \"" + deviceName + "\"? The computer will additionally ask for confirmation on its screen."))
                .setPositiveButton(tr("Отправить", "Send"), (d, w) -> { JSONObject p = new JSONObject(); try { p.put("t", "power").put("action", action); } catch (Exception ignored) {} client.send(p); })
                .setNegativeButton(tr("Отмена", "Cancel"), null).show();
        }

        // ----- files -----
        private void buildFiles() {
            panelTitle(tr("Файлы компьютера", "PC files"));
            filePathBox = panelEdit(tr("Папка на ПК (например C:\\Users)", "Folder on the PC (e.g. C:\\Users)"), currentPath, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            LinearLayout r = panelRow();
            if (has("files-read")) r.addView(panelButton(tr("Список", "List"), true, () -> requestFileList(filePathBox.getText().toString().trim())));
            r.addView(panelButton(tr("Вверх", "Up"), false, () -> requestFileList(parentPath(filePathBox.getText().toString().trim()))));
            if (has("files-write")) r.addView(panelButton(tr("Загрузить…", "Upload…"), false, this::pickUpload));
            sideContent.addView(r);
            fileStatus = panelText(tr("Скачивание сохраняется в папку приложения Downloads.", "Downloads are saved to the app's Downloads folder."), 11.5f, ui.p.muted);
            ScrollView fs = new ScrollView(activity);
            GradientDrawable bg = new GradientDrawable(); bg.setCornerRadius(dp(10)); bg.setColor(0xFF0B1217); bg.setStroke(dp(1), 0xFF22313A);
            fs.setBackground(bg);
            filesList = new LinearLayout(activity); filesList.setOrientation(LinearLayout.VERTICAL); filesList.setPadding(dp(6), dp(6), dp(6), dp(6));
            fs.addView(filesList, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(isDesktop() ? 190 : 280)); lp.topMargin = dp(4);
            sideContent.addView(fs, lp);
        }

        private void setFileStatus(String text) { if (fileStatus != null) { fileStatus.setText(text); final String t = text; fileStatus.post(() -> { if (fileStatus != null) fileStatus.setText(t); }); } }

        private void requestFileList(String path) {
            if (!has("files-read") || client == null) return;
            JSONObject p = new JSONObject(); try { p.put("t", "file-list").put("path", path); } catch (Exception ignored) {} client.send(p);
            setFileStatus(tr("Чтение папки: ", "Listing: ") + path);
        }

        private void onFileList(JSONObject p) {
            if (filesList == null) return;
            filesList.removeAllViews();
            if (!p.optBoolean("ok", false)) { setFileStatus(tr("Нет доступа: ", "Access error: ") + p.optString("error", "")); return; }
            currentPath = p.optString("path", currentPath);
            if (filePathBox != null) filePathBox.setText(currentPath);
            currentEntries = p.optJSONArray("entries"); if (currentEntries == null) currentEntries = new JSONArray();
            setFileStatus(currentPath + " · " + currentEntries.length() + tr(" элем.", " items"));
            // directories first
            for (int pass = 0; pass < 2; pass++) for (int i = 0; i < currentEntries.length(); i++) {
                JSONObject e = currentEntries.optJSONObject(i); if (e == null) continue;
                boolean dir = e.optBoolean("dir", false);
                if ((pass == 0) != dir) continue;
                final String name = e.optString("name", "");
                final boolean isDir = dir;
                String label = dir ? "📁 " + name : "📄 " + name + "  ·  " + (e.optLong("size", 0) / 1024) + " KB";
                TextView row = uiText(label, 12.5f, dir ? ui.p.primary : ui.p.text);
                row.setPadding(dp(6), dp(9), dp(6), dp(9)); row.setSingleLine(true); row.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
                row.setBackground(ui.ripple(0xFF101A20));
                row.setOnClickListener(v -> {
                    if (isDir) { requestFileList(joinWindows(currentPath, name)); }
                    else if (has("files-read") && !downloading) startDownload(joinWindows(currentPath, name), name);
                });
                filesList.addView(row);
            }
        }

        private static String joinWindows(String dir, String name) {
            if (dir == null || dir.isEmpty()) return name;
            if (dir.endsWith("\\") || dir.endsWith("/")) return dir + name;
            return dir + "\\" + name;
        }

        private static String parentPath(String path) {
            if (path == null) return "";
            String p = path.replace('/', '\\');
            while (p.length() > 3 && p.endsWith("\\")) p = p.substring(0, p.length() - 1);
            int idx = p.lastIndexOf('\\');
            if (idx < 0) return p;
            if (idx == 2 && p.length() >= 3 && p.charAt(1) == ':') return p.substring(0, 3);
            return idx == 0 ? "\\" : p.substring(0, idx);
        }

        private void startDownload(String remotePath, String name) {
            if (client == null) return;
            try {
                File dir = activity.getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS);
                if (dir == null) dir = new File(activity.getFilesDir(), "downloads");
                if (!dir.exists()) dir.mkdirs();
                String safeName = name.replaceAll("[\\\\/:*?\"<>|]", "_");
                File out = new File(dir, safeName);
                int n = 1;
                while (out.exists()) out = new File(dir, (n++) + "_" + safeName);
                downloadStream = new FileOutputStream(out);
                downloadLocal = out.getAbsolutePath(); downloadRemote = remotePath; downloadDone = 0; downloadTotal = -1; downloading = true;
                setFileStatus(tr("Скачивание: ", "Downloading: ") + safeName);
                JSONObject p = new JSONObject(); p.put("t", "file-get").put("path", remotePath).put("offset", 0); client.send(p);
            } catch (Exception e) { downloading = false; setFileStatus(tr("Не удалось открыть локальный файл", "Cannot open local file")); }
        }

        private void onFileChunk(JSONObject p) {
            if (!downloading || downloadStream == null) return;
            if (!p.optBoolean("ok", false)) {
                try { downloadStream.close(); } catch (Exception ignored) {}
                downloadStream = null; downloading = false;
                setFileStatus(tr("Ошибка чтения файла на ПК: ", "Read error on the PC: ") + p.optString("error", ""));
                return;
            }
            try {
                byte[] data = FluxSyncCrypto.unbase64(p.optString("data", ""));
                downloadStream.write(data); downloadDone += data.length;
                downloadTotal = p.optLong("size", downloadTotal);
                long offset = p.optLong("offset", 0);
                setFileStatus(tr("Скачано: ", "Downloaded: ") + (downloadDone / 1024) + "/" + (downloadTotal / 1024) + " KB");
                if (p.optBoolean("eof", false)) {
                    downloadStream.close(); downloadStream = null; downloading = false;
                    setFileStatus(tr("Сохранено: ", "Saved: ") + downloadLocal);
                    toast(tr("Файл сохранён: ", "File saved: ") + downloadLocal);
                } else {
                    JSONObject q = new JSONObject(); q.put("t", "file-get").put("path", p.optString("path", downloadRemote)).put("offset", offset + data.length); client.send(q);
                }
            } catch (Exception e) {
                try { if (downloadStream != null) downloadStream.close(); } catch (Exception ignored) {}
                downloadStream = null; downloading = false; setFileStatus(tr("Ошибка записи файла", "File write error"));
            }
        }

        private void pickUpload() {
            if (client == null) return;
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            try { activity.startActivityForResult(intent, REQUEST_UPLOAD); }
            catch (Exception e) { toast(tr("Системный выбор файлов недоступен", "System file picker is unavailable")); }
        }

        void onUploadResult(int resultCode, Intent data) {
            main.post(() -> {
                if (cleaned || closed || !has("files-write") || client == null) return;
                if (resultCode != android.app.Activity.RESULT_OK || data == null || data.getData() == null) { setFileStatus(tr("Загрузка отменена", "Upload cancelled")); return; }
                if (uploading) { toast(tr("Дождитесь завершения текущей загрузки", "Wait for the current upload to finish")); return; }
                final Uri uri = data.getData();
                String name = "upload.bin";
                long size = -1;
                try (android.database.Cursor cur = activity.getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE}, null, null, null)) {
                    if (cur != null && cur.moveToFirst()) {
                        int ni = cur.getColumnIndex(OpenableColumns.DISPLAY_NAME); if (ni >= 0 && !cur.isNull(ni)) name = cur.getString(ni);
                        int si = cur.getColumnIndex(OpenableColumns.SIZE); if (si >= 0 && !cur.isNull(si)) size = cur.getLong(si);
                    }
                } catch (Exception ignored) {}
                final String uploadName = name;
                final String remotePath = joinWindows(currentPath, uploadName.replaceAll("[\\\\/:*?\"<>|]", "_"));
                final long totalSize = size;
                uploading = true;
                setFileStatus(tr("Загрузка: ", "Uploading: ") + uploadName);
                new Thread(() -> {
                    try (InputStream in = activity.getContentResolver().openInputStream(uri)) {
                        if (in == null) throw new java.io.IOException("stream");
                        JSONObject start = new JSONObject(); start.put("t", "file-put-start").put("path", remotePath); client.send(start);
                        byte[] cur = new byte[24 * 1024]; int n = in.read(cur); long total = 0; int lastPercent = -1;
                        if (n < 0) { JSONObject empty = new JSONObject(); empty.put("t", "file-put-chunk").put("path", remotePath).put("data", "").put("last", true); client.send(empty); }
                        while (n > 0) {
                            byte[] next = new byte[24 * 1024]; int nn = in.read(next);
                            boolean last = nn <= 0;
                            JSONObject chunk = new JSONObject(); chunk.put("t", "file-put-chunk").put("path", remotePath).put("data", FluxSyncCrypto.base64(java.util.Arrays.copyOf(cur, n))).put("last", last);
                            client.send(chunk); total += n;
                            int percent = totalSize > 0 ? (int) (total * 100 / totalSize) : -1;
                            if (percent != lastPercent) { lastPercent = percent; final long tot = total; final int pct = percent; main.post(() -> { if (!cleaned && !closed) setFileStatus(tr("Загрузка: ", "Uploading: ") + uploadName + " · " + (tot / 1024) + " KB" + (pct >= 0 ? " · " + pct + "%" : "")); }); }
                            long waitStart = System.currentTimeMillis();
                            while (client.pendingCount() > 12 && !closed && !cleaned && System.currentTimeMillis() - waitStart < 15000) Thread.sleep(35);
                            if (closed || cleaned) break;
                            cur = next; n = nn;
                        }
                    } catch (Throwable t) {
                        main.post(() -> { uploading = false; if (!cleaned && !closed) setFileStatus(tr("Ошибка загрузки: ", "Upload failed: ") + t.getClass().getSimpleName()); });
                    }
                }, "flux-remote-upload").start();
            });
        }
    }
}
