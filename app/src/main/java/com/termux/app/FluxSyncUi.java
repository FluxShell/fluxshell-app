package com.termux.app;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.widget.SwitchCompat;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** FluxShell Sync UI: QR/code pairing, discovery, trusted devices, history and compatible settings. */
final class FluxSyncUi {
    private final TermuxActivity activity;
    private final FluxUi ui;
    private final FluxUi.Screen screen;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private String hostValue = "";
    private String portValue = "47821";
    private String codeValue = "";
    private String fpValue = "";
    private String uriValue = "";
    private String statusMessage = "";
    private boolean statusError;
    private boolean busy;
    private final List<FluxSyncDiscoveredDevice> discovered = new ArrayList<>();

    private TextView liveCode, liveCountdown, liveUri;
    private ImageView liveQr;
    private String liveShownCode;
    private Runnable ticker;

    private FluxSyncUi(TermuxActivity activity) {
        this.activity = activity;
        this.ui = new FluxUi(activity);
        this.screen = ui.screen(tr("Синхронизация", "Sync"));
    }

    static void show(TermuxActivity activity) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        new FluxSyncUi(activity).open();
    }

    private String tr(String ru, String en) { return FluxSftpUi.tr(ru, en); }
    private int dp(int value) { return ui.dp(value); }

    private void open() {
        render();
        screen.dialog.setOnDismissListener(d -> {
            if (ticker != null) handler.removeCallbacks(ticker);
            ticker = null;
        });
        screen.show();
        if (Build.VERSION.SDK_INT >= 23 && FluxSyncRuntime.server() == null) {
            startServerAsync();
        }
        ticker = new Runnable() {
            @Override public void run() {
                if (!screen.dialog.isShowing()) return;
                updateLivePairing();
                handler.postDelayed(this, 1000);
            }
        };
        handler.postDelayed(ticker, 1000);
    }

    private void render() {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        LinearLayout body = screen.body;
        body.removeAllViews();
        liveCode = null; liveCountdown = null; liveUri = null; liveQr = null; liveShownCode = null;

        // Identity card
        LinearLayout intro = ui.card(body);
        intro.addView(ui.text("FluxShell Sync", 22, ui.p.text));
        TextView introText = ui.text(tr("Безопасная синхронизация SSH-профилей и совместимых настроек с FluxShell Desktop 0.1.0-alpha.7 по локальной сети. Ключи, пароли и парольные фразы не передаются.",
            "Secure SSH profile and compatible settings sync with FluxShell Desktop 0.1.0-alpha.7 over the local network. Keys, passwords and passphrases are never transferred."), 13, ui.p.muted);
        introText.setPadding(0, dp(6), 0, dp(10));
        intro.addView(introText);
        if (Build.VERSION.SDK_INT < 23) {
            intro.addView(ui.text(tr("Для синхронизации требуется Android 6 или новее (хранилище ключей).",
                "Sync requires Android 6 or newer for keystore-backed identity."), 14, ui.p.error));
        } else {
            intro.addView(ui.text(tr("Устройство: ", "Device: ") + FluxSyncStore.deviceName(activity), 15, ui.p.text));
            intro.addView(ui.text("ID: " + FluxSyncStore.deviceId(activity), 12, ui.p.muted));
            try {
                FluxSyncIdentity id = FluxSyncRuntime.identity(activity);
                intro.addView(ui.text(tr("Отпечаток ключа: ", "Key fingerprint: ") + id.shortFingerprint(), 13, ui.p.primary));
            } catch (Exception e) {
                intro.addView(ui.text(tr("Ключ синхронизации недоступен", "Sync identity is unavailable"), 13, ui.p.error));
            }
            intro.addView(ui.button(tr("Изменить имя устройства", "Edit device name"), false, this::editDeviceName), new LinearLayout.LayoutParams(-1, -2));
        }

        if (!statusMessage.isEmpty()) {
            LinearLayout statusCard = ui.card(body);
            TextView status = ui.text(statusMessage, 14, statusError ? ui.p.error : ui.p.primary);
            status.setLineSpacing(dp(2), 1f);
            statusCard.addView(status);
        }

        if (Build.VERSION.SDK_INT >= 23) renderServer(body);
        renderPairing(body);
        if (!discovered.isEmpty()) renderDiscovered(body);
        renderDevices(body);
        renderSettings(body);
        renderHistory(body);
    }

    private void renderServer(LinearLayout body) {
        ui.section(body, tr("ПРИЁМ ПОДКЛЮЧЕНИЯ", "RECEIVE PAIRING"));
        LinearLayout card = ui.card(body);
        FluxSyncServer server = FluxSyncRuntime.server();
        if (server == null) {
            card.addView(ui.text(tr("Сервер синхронизации остановлен", "Sync server is stopped"), 15, ui.p.text));
            card.addView(ui.text(tr("Запустите сервер, чтобы показать QR-код и одноразовый код для привязки компьютера.",
                "Start the server to show a QR code and one-time code for pairing a computer."), 13, ui.p.muted));
            TextView start = ui.button(tr("Запустить сервер", "Start server"), true, this::startServerAsync);
            start.setEnabled(!busy);
            card.addView(start, new LinearLayout.LayoutParams(-1, -2));
            return;
        }
        String host = FluxSyncRuntime.localHostAddress();
        int port = server.port();
        String code = server.pairingCode();
        String uri = server.qrPayload(host);
        card.addView(ui.text(tr("Сервер работает", "Server is running"), 16, ui.p.primary));
        TextView endpoint = ui.text(host + ":" + port + "  ·  TLS 1.2", 13, ui.p.muted);
        endpoint.setPadding(0, dp(4), 0, dp(10));
        card.addView(endpoint);

        liveQr = new ImageView(activity);
        liveQr.setScaleType(ImageView.ScaleType.FIT_CENTER);
        liveQr.setBackground(ui.shape(Color.WHITE, 16));
        liveQr.setPadding(dp(10), dp(10), dp(10), dp(10));
        liveQr.setImageBitmap(renderQr(uri, dp(210)));
        LinearLayout.LayoutParams qrParams = new LinearLayout.LayoutParams(dp(230), dp(230));
        qrParams.gravity = Gravity.CENTER_HORIZONTAL;
        card.addView(liveQr, qrParams);

        liveCode = ui.text(code, 30, ui.p.text);
        liveCode.setTypeface(null, Typeface.BOLD);
        liveCode.setGravity(Gravity.CENTER);
        liveCode.setLetterSpacing(0.18f);
        liveCode.setPadding(0, dp(10), 0, 0);
        card.addView(liveCode, new LinearLayout.LayoutParams(-1, -2));
        liveCountdown = ui.text("", 13, ui.p.muted);
        liveCountdown.setGravity(Gravity.CENTER);
        liveCountdown.setPadding(0, dp(4), 0, dp(6));
        card.addView(liveCountdown);
        liveShownCode = code;
        createLiveUri(card, uri);

        TextView refresh = ui.button(tr("Новый код и QR", "New code and QR"), false, () -> {
            FluxSyncServer current = FluxSyncRuntime.server();
            if (current != null) current.rotatePairingCode();
            updateLivePairing(true);
        });
        card.addView(refresh, new LinearLayout.LayoutParams(-1, -2));
        TextView stop = ui.button(tr("Остановить сервер", "Stop server"), false, () -> {
            FluxSyncRuntime.stopServer();
            statusMessage = tr("Сервер синхронизации остановлен", "Sync server stopped");
            statusError = false;
            render();
        });
        LinearLayout.LayoutParams stopParams = new LinearLayout.LayoutParams(-1, -2);
        stopParams.topMargin = dp(6);
        card.addView(stop, stopParams);
        updateLivePairing();
    }

    private void createLiveUri(LinearLayout card, String uri) {
        liveUri = ui.text(uri, 11, ui.p.muted);
        liveUri.setTextIsSelectable(true);
        liveUri.setPadding(0, dp(6), 0, 0);
        card.addView(liveUri);
    }

    private void updateLivePairing() { updateLivePairing(false); }

    private void updateLivePairing(boolean force) {
        FluxSyncServer server = FluxSyncRuntime.server();
        if (server == null) return;
        String code = server.pairingCode();
        if (liveCode != null && (force || !code.equals(liveShownCode))) {
            String host = FluxSyncRuntime.localHostAddress();
            String uri = server.qrPayload(host);
            liveCode.setText(code);
            if (liveUri != null) liveUri.setText(uri);
            if (liveQr != null) liveQr.setImageBitmap(renderQr(uri, dp(210)));
            liveShownCode = code;
        }
        if (liveCountdown != null) {
            long left = Math.max(0L, (server.pairingExpires() - System.currentTimeMillis() + 999L) / 1000L);
            liveCountdown.setText(tr("Код действует ещё ", "Code valid for ") + String.format(Locale.ROOT, "%d:%02d", left / 60, left % 60));
        }
    }

    private void renderPairing(LinearLayout body) {
        ui.section(body, tr("ПРИВЯЗАТЬ КОМПЬЮТЕР", "PAIR WITH COMPUTER"));
        LinearLayout card = ui.card(body);
        card.addView(ui.text(tr("Отсканируйте QR-код с экрана FluxShell Desktop или введите код вручную.",
            "Scan the QR code shown by FluxShell Desktop or enter the code manually."), 13, ui.p.muted));
        TextView scan = ui.button(tr("Сканировать QR-код", "Scan QR code"), true, () -> FluxSyncScanActivity.launch(activity, new FluxSyncScanActivity.Callback() {
            @Override public void onScanned(String text) {
                FluxSyncCrypto.PairingQr.Parsed parsed = FluxSyncCrypto.PairingQr.parse(text);
                if (parsed == null) {
                    statusError = true;
                    statusMessage = tr("Некорректный QR-код FluxShell", "Invalid FluxShell QR code");
                    render();
                    return;
                }
                hostValue = parsed.host; portValue = String.valueOf(parsed.port);
                codeValue = parsed.code; fpValue = parsed.fingerprint;
                render();
                pairAsync();
            }
            @Override public void onCancelled() {}
        }));
        LinearLayout.LayoutParams scanParams = new LinearLayout.LayoutParams(-1, -2);
        scanParams.topMargin = dp(8);
        card.addView(scan, scanParams);
        TextView find = ui.button(tr("Найти устройства в сети", "Find devices on network"), false, this::discoverAsync);
        LinearLayout.LayoutParams findParams = new LinearLayout.LayoutParams(-1, -2);
        findParams.topMargin = dp(6);
        card.addView(find, findParams);

        LinearLayout.LayoutParams gap = new LinearLayout.LayoutParams(-1, dp(1));
        gap.topMargin = dp(12);
        View divider = new View(activity);
        divider.setBackgroundColor(ui.p.border);
        card.addView(divider, gap);
        card.addView(ui.text(tr("Ссылка из QR-кода", "QR URI"), 12, ui.p.muted));
        EditText uriInput = field(card, "fluxshell://pair?h=…&p=47821&c=…&f=…", uriValue, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, 2048);
        uriInput.addTextChangedListener(new Watcher(() -> uriValue = uriInput.getText().toString()));
        TextView parse = ui.button(tr("Разобрать ссылку", "Use QR URI"), false, () -> {
            FluxSyncCrypto.PairingQr.Parsed parsed = FluxSyncCrypto.PairingQr.parse(uriInput.getText().toString());
            if (parsed == null) {
                statusError = true; statusMessage = tr("Некорректная ссылка fluxshell://pair", "Invalid fluxshell://pair URI"); render(); return;
            }
            hostValue = parsed.host; portValue = String.valueOf(parsed.port);
            codeValue = parsed.code; fpValue = parsed.fingerprint;
            statusError = false; statusMessage = tr("Параметры заполнены. Нажмите «Привязать».", "Parameters filled. Press “Pair”.");
            render();
        });
        card.addView(parse, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout manual = new LinearLayout(activity);
        manual.setOrientation(LinearLayout.VERTICAL);
        manual.setPadding(0, dp(8), 0, 0);
        card.addView(manual);
        EditText host = field(manual, tr("Адрес компьютера", "Computer host"), hostValue, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI, 255);
        host.addTextChangedListener(new Watcher(() -> hostValue = host.getText().toString().trim()));
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        manual.addView(row);
        LinearLayout portCol = new LinearLayout(activity); portCol.setOrientation(LinearLayout.VERTICAL); portCol.setPadding(0, 0, dp(6), 0);
        row.addView(portCol, new LinearLayout.LayoutParams(0, -2, 0.4f));
        EditText port = field(portCol, tr("Порт", "Port"), portValue, InputType.TYPE_CLASS_NUMBER, 5);
        port.addTextChangedListener(new Watcher(() -> portValue = port.getText().toString().trim()));
        LinearLayout codeCol = new LinearLayout(activity); codeCol.setOrientation(LinearLayout.VERTICAL); codeCol.setPadding(dp(6), 0, 0, 0);
        row.addView(codeCol, new LinearLayout.LayoutParams(0, -2, 0.6f));
        EditText code = field(codeCol, tr("Одноразовый код", "One-time code"), codeValue, InputType.TYPE_CLASS_NUMBER, 6);
        code.addTextChangedListener(new Watcher(() -> codeValue = code.getText().toString().trim()));
        EditText fp = field(manual, tr("Отпечаток ключа (необязательно)", "Key fingerprint (optional)"), fpValue, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, 16);
        fp.addTextChangedListener(new Watcher(() -> fpValue = fp.getText().toString().trim().toUpperCase(Locale.ROOT)));
        TextView pairButton = ui.button(busy ? tr("Подождите…", "Please wait…") : tr("Привязать", "Pair"), true, this::pairAsync);
        pairButton.setEnabled(!busy);
        LinearLayout.LayoutParams pairParams = new LinearLayout.LayoutParams(-1, -2);
        pairParams.topMargin = dp(6);
        manual.addView(pairButton, pairParams);
        card.addView(ui.text(tr("Код действует 5 минут. Отпечаток можно не указывать — ключ сервера проверяется по TLS-сертификату и подписи ответа.",
            "The code is valid for 5 minutes. Fingerprint is optional — the server key is verified through its TLS certificate and signed response."), 11, ui.p.muted));
    }

    private void renderDiscovered(LinearLayout body) {
        ui.section(body, tr("НАЙДЕННЫЕ УСТРОЙСТВА", "DISCOVERED DEVICES"));
        for (FluxSyncDiscoveredDevice device : discovered) {
            LinearLayout card = ui.card(body);
            card.addView(ui.text(device.name, 16, ui.p.text));
            card.addView(ui.text(device.host + ":" + device.syncPort + "  ·  ID " + device.deviceId, 12, ui.p.muted));
            TextView use = ui.button(tr("Использовать адрес", "Use address"), false, () -> {
                hostValue = device.host;
                portValue = String.valueOf(device.syncPort);
                statusError = false;
                statusMessage = tr("Адрес выбран. Введите 6-значный код с устройства и нажмите «Привязать».",
                    "Address selected. Enter the 6-digit code from the device and press “Pair”.");
                render();
            });
            LinearLayout.LayoutParams useParams = new LinearLayout.LayoutParams(-1, -2);
            useParams.topMargin = dp(6);
            card.addView(use, useParams);
        }
    }

    private void renderDevices(LinearLayout body) {
        ui.section(body, tr("ДОВЕРЕННЫЕ УСТРОЙСТВА", "TRUSTED DEVICES"));
        List<FluxSyncDevice> devices = FluxSyncStore.loadDevices(activity);
        if (devices.isEmpty()) {
            LinearLayout card = ui.card(body);
            card.addView(ui.text(tr("Доверенных устройств пока нет.", "No trusted devices yet."), 14, ui.p.muted));
        }
        SimpleDateFormat format = new SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault());
        for (FluxSyncDevice device : devices) {
            LinearLayout card = ui.card(body);
            TextView name = ui.text(device.name, 16, ui.p.text);
            name.setTypeface(null, Typeface.BOLD);
            card.addView(name);
            String endpoint = device.port > 0 ? device.host + ":" + device.port
                : (device.host.isEmpty() ? "" : device.host + "  ·  ") + tr("ожидает входящую синхронизацию", "incoming sync only");
            card.addView(ui.text(endpoint, 12, ui.p.muted));
            card.addView(ui.text(tr("Ключ: ", "Key: ") + FluxSyncCrypto.shortFingerprint(device.publicKey), 12, ui.p.muted));
            card.addView(ui.text(tr("Последняя активность: ", "Last seen: ") + (device.lastSeen > 0 ? format.format(new Date(device.lastSeen)) : "—"), 12, ui.p.muted));
            LinearLayout actions = new LinearLayout(activity);
            actions.setOrientation(LinearLayout.HORIZONTAL);
            actions.setPadding(0, dp(8), 0, 0);
            TextView sync = ui.button(tr("Синхронизировать", "Sync now"), true, () -> syncAsync(device));
            sync.setEnabled(!busy);
            actions.addView(sync, new LinearLayout.LayoutParams(0, -2, 1f));
            TextView revoke = ui.button(tr("Отозвать", "Revoke"), false, () -> confirmRevoke(device));
            LinearLayout.LayoutParams revokeParams = new LinearLayout.LayoutParams(0, -2, 0.55f);
            revokeParams.leftMargin = dp(6);
            actions.addView(revoke, revokeParams);
            card.addView(actions);
        }
    }

    private void renderSettings(LinearLayout body) {
        ui.section(body, tr("СОВМЕСТИМЫЕ НАСТРОЙКИ", "COMPATIBLE SETTINGS"));
        LinearLayout card = ui.card(body);
        FluxSyncedSettings settings = FluxSyncStore.settings(activity);
        card.addView(ui.text(tr("Оболочка Desktop: ", "Desktop shell: ") + settings.defaultShell, 13, ui.p.muted));
        card.addView(ui.text(tr("Размер шрифта терминала: ", "Terminal font size: ") + FluxSyncStore.currentFontSize(activity) + " px", 13, ui.p.muted));
        SwitchCompat confirm = new SwitchCompat(activity);
        styleSwitch(confirm);
        confirm.setText(tr("Подтверждать удаление SSH-профилей", "Confirm SSH profile deletion"));
        confirm.setChecked(FluxSyncStore.confirmDelete(activity));
        confirm.setOnCheckedChangeListener((button, checked) -> {
            FluxSyncStore.setConfirmDelete(activity, checked);
            statusError = false;
            statusMessage = tr("Настройка сохранена", "Setting saved");
            render();
        });
        card.addView(confirm, new LinearLayout.LayoutParams(-1, -2));
        SwitchCompat auto = new SwitchCompat(activity);
        styleSwitch(auto);
        auto.setText(tr("Автосинхронизация каждые 5 минут", "Auto sync every 5 minutes"));
        auto.setChecked(FluxSyncStore.autoSync(activity));
        auto.setOnCheckedChangeListener((button, checked) -> FluxSyncRuntime.setAutoSync(activity, checked));
        card.addView(auto, new LinearLayout.LayoutParams(-1, -2));
        card.addView(ui.text(tr("Пароли, приватные ключи и API-ключи никогда не попадают в данные синхронизации.",
            "Passwords, private keys and API keys are never included in sync payloads."), 11, ui.p.muted));
    }

    private void renderHistory(LinearLayout body) {
        ui.section(body, tr("ИСТОРИЯ СИНХРОНИЗАЦИИ", "SYNC HISTORY"));
        List<FluxSyncHistoryEntry> entries = FluxSyncStore.loadHistory(activity);
        if (entries.isEmpty()) {
            LinearLayout card = ui.card(body);
            card.addView(ui.text(tr("Операций синхронизации пока не было.", "No sync operations yet."), 14, ui.p.muted));
            return;
        }
        SimpleDateFormat format = new SimpleDateFormat("dd.MM HH:mm", Locale.getDefault());
        int limit = Math.min(entries.size(), 30);
        for (int i = 0; i < limit; i++) {
            FluxSyncHistoryEntry entry = entries.get(i);
            LinearLayout card = ui.card(body);
            LinearLayout top = new LinearLayout(activity);
            top.setOrientation(LinearLayout.HORIZONTAL);
            top.setGravity(Gravity.CENTER_VERTICAL);
            String arrow = "outgoing".equals(entry.direction) ? "→" : "incoming".equals(entry.direction) ? "←" : "•";
            TextView icon = ui.text(arrow, 16, ui.p.primary);
            icon.setPadding(0, 0, dp(8), 0);
            top.addView(icon);
            TextView name = ui.text(entry.deviceName, 15, ui.p.text);
            name.setTypeface(null, Typeface.BOLD);
            top.addView(name, new LinearLayout.LayoutParams(0, -2, 1f));
            card.addView(top);
            String summary = entry.summary + (entry.conflicts > 0 ? "  ·  " + tr("конфликтов: ", "conflicts: ") + entry.conflicts : "");
            card.addView(ui.text(summary, 13, "error".equals(entry.status) ? ui.p.error : ui.p.muted));
            int statusColor = "ok".equals(entry.status) || "paired".equals(entry.status) ? ui.p.primary : "error".equals(entry.status) ? ui.p.error : ui.p.muted;
            card.addView(ui.text(entry.status + "  ·  " + format.format(new Date(entry.time)), 11, statusColor));
        }
    }

    private void styleSwitch(SwitchCompat toggle) {
        toggle.setTextColor(ui.p.text);
        toggle.setTextSize(15);
        toggle.setMinHeight(dp(52));
        int[][] states = {{android.R.attr.state_checked}, {}};
        toggle.setThumbTintList(new ColorStateList(states, new int[]{ui.p.onPrimary, ui.p.muted}));
        toggle.setTrackTintList(new ColorStateList(states, new int[]{ui.p.primary, ui.p.border}));
    }

    private EditText field(LinearLayout parent, String hint, String value, int inputType, int maxLength) {
        EditText input = new EditText(activity);
        input.setSingleLine(true);
        input.setHint(hint);
        input.setText(value);
        input.setInputType(inputType);
        input.setTextSize(15);
        input.setTextColor(ui.p.text);
        input.setHintTextColor(ui.p.muted);
        input.setBackground(ui.shape(ui.p.elevated, 12));
        input.setPadding(dp(12), 0, dp(12), 0);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(maxLength)});
        FluxSftpUi.styleInput(activity, input);
        parent.addView(FluxSftpUi.fieldLabel(activity, hint));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(48));
        lp.bottomMargin = dp(4);
        parent.addView(input, lp);
        return input;
    }

    private static final class Watcher implements TextWatcher {
        private final Runnable changed;
        Watcher(Runnable changed) { this.changed = changed; }
        @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
        @Override public void onTextChanged(CharSequence s, int start, int before, int count) { changed.run(); }
        @Override public void afterTextChanged(Editable s) {}
    }

    private Bitmap renderQr(String text, int size) {
        try {
            Map<EncodeHintType, Object> hints = new HashMap<>();
            hints.put(EncodeHintType.MARGIN, 1);
            hints.put(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M);
            hints.put(EncodeHintType.CHARACTER_SET, "UTF-8");
            BitMatrix matrix = new QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, hints);
            int width = matrix.getWidth(), height = matrix.getHeight();
            int[] pixels = new int[width * height];
            int dark = 0xFF0A0D0F, light = 0xFFFFFFFF;
            for (int y = 0; y < height; y++) {
                int offset = y * width;
                for (int x = 0; x < width; x++) pixels[offset + x] = matrix.get(x, y) ? dark : light;
            }
            return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888);
        } catch (Exception e) {
            return null;
        }
    }

    private void editDeviceName() {
        EditText input = new EditText(activity);
        input.setSingleLine(true);
        input.setText(FluxSyncStore.deviceName(activity));
        input.setSelection(input.length());
        input.setTextColor(ui.p.text);
        input.setHintTextColor(ui.p.muted);
        input.setBackground(ui.shape(ui.p.elevated, 12));
        input.setPadding(dp(12), dp(8), dp(12), dp(8));
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(64)});
        LinearLayout wrapper = new LinearLayout(activity); FluxSftpUi.form(activity, wrapper);
        wrapper.addView(FluxSftpUi.fieldLabel(activity, tr("Имя устройства", "Device name")));
        FluxSftpUi.styleInput(activity, input);
        wrapper.addView(input, new LinearLayout.LayoutParams(-1, dp(48)));
        AlertDialog dialog = new FluxSftpUi.StyledBuilder(activity)
            .setTitle(tr("Имя устройства", "Device name"))
            .setView(wrapper)
            .setPositiveButton(tr("Сохранить", "Save"), (d, w) -> {
                String name = input.getText().toString().trim();
                if (name.isEmpty()) { Toast.makeText(activity, tr("Введите имя", "Enter a name"), Toast.LENGTH_SHORT).show(); return; }
                FluxSyncStore.setDeviceName(activity, name);
                if (FluxSyncRuntime.server() != null) {
                    FluxSyncRuntime.stopServer();
                    startServerAsync();
                } else render();
            })
            .setNegativeButton(tr("Отмена", "Cancel"), null)
            .create();
        dialog.show();
        FluxSftpUi.style(activity, dialog);
    }

    private void confirmRevoke(FluxSyncDevice device) {
        AlertDialog dialog = new FluxSftpUi.StyledBuilder(activity)
            .setTitle(tr("Отозвать доверие", "Revoke trust"))
            .setMessage(tr("Отозвать доверие к устройству «", "Revoke trust for device \"") + device.name + tr("»? Его запросы синхронизации будут отклоняться.", "\"? Its sync requests will be rejected."))
            .setPositiveButton(tr("Отозвать", "Revoke"), (d, w) -> {
                FluxSyncStore.revokeDevice(activity, device.id, tr("Доверие отозвано", "Trust revoked"));
                statusError = false;
                statusMessage = tr("Доверие отозвано: ", "Trust revoked: ") + device.name;
                render();
            })
            .setNegativeButton(tr("Отмена", "Cancel"), null)
            .create();
        dialog.show();
        FluxSftpUi.style(activity, dialog);
    }

    private void startServerAsync() {
        if (Build.VERSION.SDK_INT < 23) return;
        busy = true;
        statusError = false;
        statusMessage = tr("Запуск сервера синхронизации…", "Starting sync server…");
        render();
        new Thread(() -> {
            String error = null;
            try { FluxSyncRuntime.startServer(activity); }
            catch (Exception e) { error = safe(e); }
            final String failure = error;
            activity.runOnUiThread(() -> {
                busy = false;
                if (failure == null) {
                    statusError = false;
                    statusMessage = tr("Сервер запущен. Покажите QR-код компьютеру.", "Server started. Show the QR code to the computer.");
                } else {
                    statusError = true;
                    statusMessage = tr("Не удалось запустить сервер: ", "Cannot start server: ") + failure;
                }
                render();
            });
        }, "FluxSyncStart").start();
    }

    private void pairAsync() {
        if (busy) return;
        String host = hostValue.trim();
        String code = codeValue.trim();
        String fp = fpValue.trim().toUpperCase(Locale.ROOT);
        int port;
        try { port = Integer.parseInt(portValue.trim()); }
        catch (Exception e) { port = -1; }
        if (host.isEmpty() || port < 1 || port > 65535 || code.isEmpty()) {
            statusError = true;
            statusMessage = tr("Укажите адрес, порт и одноразовый код.", "Enter host, port and one-time code.");
            render();
            return;
        }
        if (!fp.isEmpty() && !fp.matches("[0-9A-F]{16}")) {
            statusError = true;
            statusMessage = tr("Отпечаток должен содержать 16 шестнадцатеричных символов.", "Fingerprint must contain 16 hexadecimal characters.");
            render();
            return;
        }
        final int targetPort = port;
        busy = true;
        statusError = false;
        statusMessage = tr("Защищённое подключение и взаимная проверка ключей…", "Secure connection and mutual key verification…");
        render();
        new Thread(() -> {
            FluxSyncPairResult result = null;
            String error = null;
            try { result = FluxSyncRuntime.pair(activity, host, targetPort, code, fp.isEmpty() ? null : fp); }
            catch (Exception e) { error = safe(e); }
            final FluxSyncPairResult paired = result;
            final String failure = error;
            activity.runOnUiThread(() -> {
                busy = false;
                if (paired != null) {
                    statusError = false;
                    statusMessage = tr("Устройство привязано: ", "Device paired: ") + paired.confirmation;
                    codeValue = ""; fpValue = "";
                    render();
                    syncAsync(paired.device);
                } else {
                    statusError = true;
                    statusMessage = tr("Ошибка привязки: ", "Pairing error: ") + failure;
                    render();
                }
            });
        }, "FluxSyncPair").start();
    }

    private void syncAsync(FluxSyncDevice device) {
        if (busy) return;
        busy = true;
        statusError = false;
        statusMessage = tr("Синхронизация с ", "Syncing with ") + device.name + "…";
        render();
        new Thread(() -> {
            FluxSyncHistoryEntry entry = null;
            String error = null;
            try { entry = FluxSyncRuntime.sync(activity, device); }
            catch (Exception e) { error = safe(e); }
            final FluxSyncHistoryEntry done = entry;
            final String failure = error;
            activity.runOnUiThread(() -> {
                busy = false;
                if (done != null) {
                    statusError = false;
                    statusMessage = tr("Синхронизация завершена: ", "Sync completed: ") + done.summary;
                } else {
                    statusError = true;
                    statusMessage = tr("Ошибка синхронизации: ", "Sync error: ") + failure;
                }
                render();
            });
        }, "FluxSyncRun").start();
    }

    private void discoverAsync() {
        if (busy) return;
        busy = true;
        statusError = false;
        statusMessage = tr("Поиск устройств в локальной сети…", "Searching local network…");
        render();
        new Thread(() -> {
            List<FluxSyncDiscoveredDevice> found = new ArrayList<>();
            String error = null;
            try { found = FluxSyncRuntime.discover(activity); }
            catch (Exception e) { error = safe(e); }
            final List<FluxSyncDiscoveredDevice> result = found;
            final String failure = error;
            activity.runOnUiThread(() -> {
                busy = false;
                discovered.clear();
                discovered.addAll(result);
                statusError = failure != null;
                statusMessage = failure != null ? tr("Ошибка поиска: ", "Discovery error: ") + failure
                    : result.isEmpty() ? tr("Устройства не найдены. Проверьте Wi-Fi и запущенный FluxShell Desktop.",
                        "No devices found. Check Wi-Fi and that FluxShell Desktop is running.")
                    : tr("Найдено устройств: ", "Devices found: ") + result.size();
                render();
            });
        }, "FluxSyncDiscover").start();
    }

    private static String safe(Exception e) {
        String message = e.getMessage();
        return message == null || message.isEmpty() ? e.getClass().getSimpleName() : message;
    }
}
