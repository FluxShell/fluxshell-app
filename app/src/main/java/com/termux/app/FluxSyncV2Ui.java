package com.termux.app;

import androidx.appcompat.app.AlertDialog;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.widget.SwitchCompat;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicReference;

/** FluxShell Sync 2.0 UI (E2EE v2): pairing, categories, secrets opt-in, Relay, devices, conflicts and history. */
final class FluxSyncV2Ui {
    private final TermuxActivity activity;
    private final FluxUi ui;
    private final FluxUi.Screen screen;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final LinearLayout body;
    private EditText hostField, portField, codeField, fpField, relayField, userField, passField, inviteField, regUserField, regPassField, relayMfaField;
    private boolean relayRegisterMode, relayPassVisible, relayRegPassVisible;
    private String relayNextUser = "";
    private String status = "";
    private boolean statusError, building;
    private boolean addingDevice;
    private EditText pairHost, pairPort, pairCode, pairFp;
    private String pairState = "";
    private boolean pairStateError;
    private String lastPendingSignature = "";
    private final Runnable pendingPoller = new Runnable() {
        @Override public void run() {
            try {
                if (screen.dialog == null || !screen.dialog.isShowing()) return;
                String sig = FluxSyncV2.pendingPairings(activity).toString();
                if (!sig.equals(lastPendingSignature)) { lastPendingSignature = sig; render(); }
            } catch (Throwable ignored) {}
            handler.postDelayed(this, 1200);
        }
    };

    FluxSyncV2Ui(TermuxActivity activity) {
        this.activity = activity;
        this.ui = new FluxUi(activity);
        this.screen = ui.screen(ui.tr("Синхронизация 2.0 · E2EE", "Sync 2.0 · E2EE"));
        this.body = screen.body;
        int pad = ui.dp(16);
        body.setPadding(pad, pad, pad, ui.dp(32));
    }

    static void show(final TermuxActivity a) {
        final FluxSyncV2Ui[] holder = new FluxSyncV2Ui[1];
        holder[0] = new FluxSyncV2Ui(a);
        holder[0].render();
        holder[0].screen.show();
        try { holder[0].lastPendingSignature = FluxSyncV2.pendingPairings(a).toString(); } catch (Throwable ignored) {}
        holder[0].handler.postDelayed(holder[0].pendingPoller, 1200);
    }

    private String tr(String ru, String en) { return ui.tr(ru, en); }
    private void toast(String text) { Toast.makeText(activity, text, Toast.LENGTH_SHORT).show(); }

    private void background(Runnable work) {
        new Thread(() -> {
            try { work.run(); } catch (Throwable t) { handler.post(() -> { status = errorText(t); statusError = true; render(); }); }
        }, "flux-sync-v2-ui").start();
    }

    private String syncErrorText(String code) {
        if (code == null) return tr("Неизвестная ошибка", "Unknown error");
        String c = code.split(",")[0].trim();
        switch (c) {
            case "relay_offline": return tr("Нет соединения с Relay. Проверьте интернет и повторите попытку.", "Relay is offline. Check the connection and try again.");
            case "too_many_connections": return tr("Слишком много активных подключений к Relay для этой учётной записи. Закройте лишние сеансы и повторите.", "Too many active Relay connections for this account. Close extra sessions and try again.");
            case "auth_failed": case "auth_required": case "not_signed_in": return tr("Relay отклонил авторизацию устройства — войдите в учётную запись заново.", "Relay rejected device authorization — sign in again.");
            case "relay_not_configured": return tr("Relay не настроен: выберите Self-hosted/AUTO и укажите HTTPS-адрес.", "Relay is not configured: select Self-hosted/AUTO and enter the HTTPS URL.");
            case "peer_not_registered_on_relay": return tr("Устройство не зарегистрировано на Relay под этой учётной записью.", "The device is not registered on Relay under this account.");
            case "unauthorized": case "revoked": return tr("Устройство отозвано на Relay — зарегистрируйте его заново.", "The device was revoked on Relay — register it again.");
            default: return code;
        }
    }

    private static String errorText(Throwable t) {
        if (t instanceof FluxE2ee.V2Exception) return ((FluxE2ee.V2Exception) t).code;
        if (t instanceof FluxRelayV2.RelayException) return ((FluxRelayV2.RelayException) t).code;
        return t.getMessage() == null ? "error" : t.getMessage();
    }

    private String relayErrorText(String code) {
        if ("relay_not_configured".equals(code)) return tr("Relay не настроен: выберите режим Self-hosted (или AUTO) и укажите HTTPS-адрес Relay", "Relay is not configured: select Self-hosted (or AUTO) mode and enter the Relay HTTPS URL");
        if ("https_required".equals(code)) return tr("Нужен HTTPS-адрес Relay, например https://relay.example.com:24443", "An HTTPS Relay URL is required, e.g. https://relay.example.com:24443");
        if ("bad_url".equals(code)) return tr("Некорректный адрес Relay", "Invalid Relay URL");
        return code;
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(activity);
        c.setOrientation(LinearLayout.VERTICAL);
        int padX = ui.dp(12), padY = ui.dp(10);
        c.setPadding(padX, padY, padX, padY);
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(ui.p.surface); bg.setCornerRadius(ui.dp(14)); bg.setStroke(ui.dp(1), ui.p.border);
        c.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = ui.dp(8);
        body.addView(c, lp);
        return c;
    }
    private TextView title(LinearLayout parent, String text) {
        TextView v = new TextView(activity); v.setText(text); v.setTextSize(14); v.setTypeface(Typeface.DEFAULT_BOLD); v.setTextColor(ui.p.text);
        parent.addView(v); return v;
    }
    private TextView label(LinearLayout parent, String text, int color, float size) {
        TextView v = new TextView(activity); v.setText(text); v.setTextSize(size); v.setTextColor(color);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT); lp.topMargin = ui.dp(4);
        parent.addView(v, lp); return v;
    }
    private TextView formLabel(LinearLayout parent, String text) {
        TextView v = new TextView(activity); v.setText(text); v.setTextSize(12); v.setTextColor(ui.p.muted); v.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = ui.dp(8); lp.bottomMargin = ui.dp(3); lp.leftMargin = ui.dp(2);
        parent.addView(v, lp); return v;
    }
    private EditText input(LinearLayout parent, String hint, String value, int inputType) {
        EditText e = new EditText(activity); e.setHint(hint); e.setText(value == null ? "" : value); e.setTextSize(14); e.setTextColor(ui.p.text); e.setHintTextColor(ui.p.muted);
        e.setInputType(inputType); e.setSingleLine(true);
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(ui.p.elevated); bg.setCornerRadius(ui.dp(12)); bg.setStroke(ui.dp(1), ui.p.border);
        e.setBackground(bg); e.setPadding(ui.dp(12), 0, ui.dp(12), 0); e.setMinHeight(ui.dp(48)); e.setMinimumHeight(ui.dp(48));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(48));
        parent.addView(e, lp);
        return e;
    }
    private EditText labeledField(LinearLayout parent, String labelText, String hint, String example, String value, int inputType) {
        formLabel(parent, labelText);
        EditText e = input(parent, hint, value, inputType);
        if (example != null && !example.isEmpty()) {
            TextView ex = new TextView(activity); ex.setText(example); ex.setTextSize(11); ex.setTextColor(ui.p.muted);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = ui.dp(3); lp.bottomMargin = ui.dp(2); lp.leftMargin = ui.dp(2);
            parent.addView(ex, lp);
        }
        return e;
    }
    private void applyPasswordMask(EditText field, boolean visible) {
        if (field == null) return;
        int start = field.getSelectionStart(), end = field.getSelectionEnd();
        field.setInputType(InputType.TYPE_CLASS_TEXT | (visible ? InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD : InputType.TYPE_TEXT_VARIATION_PASSWORD));
        field.setSingleLine(true);
        if (start >= 0 && end >= 0) try { field.setSelection(Math.min(start, field.length()), Math.min(end, field.length())); } catch (Exception ignored) {}
    }
    private EditText passwordField(LinearLayout parent, String labelText, String hint, String example, String value, boolean[] visibleState, Runnable onToggle) {
        formLabel(parent, labelText);
        LinearLayout row = new LinearLayout(activity); row.setOrientation(LinearLayout.HORIZONTAL); row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        parent.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        EditText e = new EditText(activity); e.setHint(hint); e.setText(value == null ? "" : value); e.setTextSize(14); e.setTextColor(ui.p.text); e.setHintTextColor(ui.p.muted); e.setSingleLine(true);
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(ui.p.elevated); bg.setCornerRadius(ui.dp(12)); bg.setStroke(ui.dp(1), ui.p.border);
        e.setBackground(bg); e.setPadding(ui.dp(12), 0, ui.dp(12), 0); e.setMinHeight(ui.dp(48)); e.setMinimumHeight(ui.dp(48));
        row.addView(e, new LinearLayout.LayoutParams(0, ui.dp(48), 1f));
        applyPasswordMask(e, visibleState[0]);
        TextView toggle = button(row, visibleState[0] ? tr("Скрыть", "Hide") : tr("Показать", "Show"), false, () -> {
            visibleState[0] = !visibleState[0]; applyPasswordMask(e, visibleState[0]); onToggle.run();
            // The toggle label is refreshed on the next render; mutate directly for instant feedback.
            for (int i = 0; i < ((ViewGroup) e.getParent()).getChildCount(); i++) {
                View child = ((ViewGroup) e.getParent()).getChildAt(i);
                if (child instanceof TextView && child != e) ((TextView) child).setText(visibleState[0] ? tr("Скрыть", "Hide") : tr("Показать", "Show"));
            }
        });
        if (example != null && !example.isEmpty()) {
            TextView ex = new TextView(activity); ex.setText(example); ex.setTextSize(11); ex.setTextColor(ui.p.muted);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = ui.dp(3); lp.bottomMargin = ui.dp(2); lp.leftMargin = ui.dp(2);
            parent.addView(ex, lp);
        }
        return e;
    }
    private EditText field(LinearLayout parent, String hint, String value, int inputType) { return labeledField(parent, hint, hint, "", value, inputType); }
    private LinearLayout row(LinearLayout parent) {
        LinearLayout r = new FluxFlowLayout(activity);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT); lp.topMargin = ui.dp(8);
        parent.addView(r, lp); return r;
    }
    private LinearLayout box(LinearLayout parent) {
        LinearLayout b = new LinearLayout(activity); b.setOrientation(LinearLayout.VERTICAL); b.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10));
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable(); bg.setColor(ui.p.elevated); bg.setCornerRadius(ui.dp(12)); bg.setStroke(ui.dp(1), ui.p.border); b.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT); lp.topMargin = ui.dp(8);
        parent.addView(b, lp); return b;
    }
    private TextView button(LinearLayout parent, String text, boolean primary, Runnable click) {
        TextView b = new TextView(activity); b.setText(text); b.setTextSize(13); b.setTypeface(Typeface.DEFAULT_BOLD); b.setGravity(android.view.Gravity.CENTER);
        b.setTextColor(primary ? ui.p.onPrimary : ui.p.text); b.setPadding(ui.dp(12), ui.dp(8), ui.dp(12), ui.dp(8)); b.setClickable(true); b.setFocusable(true);
        b.setMinHeight(ui.dp(48)); b.setMinimumHeight(ui.dp(48));
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable(); bg.setCornerRadius(ui.dp(10));
        bg.setColor(primary ? ui.p.primary : ui.p.elevated); if (!primary) bg.setStroke(ui.dp(1), ui.p.border);
        b.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(ui.dark ? 0x3334D9A0 : 0x33166A4E), bg, null));
        b.setOnClickListener(v -> click.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT); lp.rightMargin = ui.dp(8); lp.topMargin = ui.dp(4); lp.bottomMargin = ui.dp(2);
        parent.addView(b, lp); return b;
    }
    private SwitchCompat switchRow(LinearLayout parent, String text, boolean checked, java.util.function.Consumer<Boolean> onChange) {
        SwitchCompat sw = new SwitchCompat(activity); sw.setText(text); sw.setTextSize(13); sw.setTextColor(ui.p.text); sw.setChecked(checked);
        sw.setPadding(0, ui.dp(6), 0, ui.dp(6));
        sw.setOnCheckedChangeListener((v, on) -> { if (!building) onChange.accept(on); });
        parent.addView(sw, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return sw;
    }

    void render() {
        if (Looper.myLooper() != Looper.getMainLooper()) { handler.post(this::render); return; }
        building = true;
        body.removeAllViews();
        try { if (addingDevice) renderAddDevice(); else renderMain(); }
        catch (Throwable t) { label(body, "UI: " + t.getClass().getSimpleName(), ui.p.muted, 12); }
        finally { building = false; }
    }

    private void renderMain() {
        FluxE2ee.Identity id = null; int port = 0; String err = null;
        try { id = FluxSyncV2.identity(activity); port = FluxSyncV2.runningPort(); } catch (Throwable t) { err = errorText(t); }
        final JSONObject st = FluxSyncV2.state(activity);

        // ----- local identity & pairing -----
        LinearLayout c = card();
        title(c, tr("Это устройство · E2EE v2", "This device · E2EE v2"));
        final FluxE2ee.Identity fid = id;
        if (fid == null) { label(c, tr("Sync 2.0 недоступен: ", "Sync 2.0 is unavailable: ") + err, ui.p.muted, 13); }
        else {
            label(c, tr("LAN: ", "LAN: ") + FluxSyncRuntime.localHostAddress() + ":" + port + "  ·  " + FluxSyncV2.localDeviceName(activity), ui.p.primary, 13);
            label(c, tr("ID: ", "ID: ") + id.deviceId + "\n" + tr("Отпечаток: ", "Fingerprint: ") + FluxE2ee.displayFingerprint(id.fingerprint), ui.p.muted, 12);
            label(c, tr("Одноразовый код привязки — покажите его или QR-код второму устройству (действует 5 минут, одноразовый). Это не SAS.", "One-time pairing code — show it or the QR code to the second device (valid 5 minutes, single use). This is not the SAS."), ui.p.muted, 11.5f);
            String code = FluxSyncV2.pairingCode(activity);
            TextView codeView = label(c, code.substring(0, 3) + " " + code.substring(3), ui.p.primary, 30);
            codeView.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
            try {
                android.graphics.Bitmap qr = qrBitmap(FluxSyncV2.qrPayload(activity), dpQr(156));
                if (qr != null) {
                    android.widget.ImageView qrView = new android.widget.ImageView(activity);
                    qrView.setImageBitmap(qr); qrView.setAdjustViewBounds(true);
                    LinearLayout.LayoutParams qlp = new LinearLayout.LayoutParams(dpQr(156), dpQr(156)); qlp.topMargin = ui.dp(8); qlp.gravity = android.view.Gravity.CENTER_HORIZONTAL;
                    c.addView(qrView, qlp);
                    label(c, tr("QR-код привязки (fluxshell://pair…): компьютер может вставить эту ссылку, либо отсканируйте QR-код компьютера в разделе «Добавить устройство».", "Pairing QR code (fluxshell://pair…): a computer can paste this link, or scan the computer's QR code in \"Add device\"."), ui.p.muted, 11f);
                }
            } catch (Throwable ignored) {}
            LinearLayout addRow = row(c);
            button(addRow, tr("＋ Добавить устройство", "＋ Add device"), true, () -> { addingDevice = true; pairState = ""; pairStateError = false; status = ""; render(); });
            LinearLayout r = row(c);
            button(r, tr("Новый код", "New code"), false, () -> { FluxSyncV2.rotatePairingCode(activity); render(); });
            button(r, tr("Копировать QR-ссылку", "Copy QR link"), false, () -> {
                try {
                    android.content.ClipboardManager cm = (android.content.ClipboardManager) activity.getSystemService(android.content.Context.CLIPBOARD_SERVICE);
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("FluxShell", FluxSyncV2.qrPayload(activity)));
                    toast(tr("QR-ссылка скопирована", "QR link copied"));
                } catch (Throwable t) { toast(tr("Не удалось скопировать", "Copy failed")); }
            });
            button(r, tr("Копировать ID", "Copy ID"), false, () -> { android.content.ClipboardManager cm = (android.content.ClipboardManager) activity.getSystemService(android.content.Context.CLIPBOARD_SERVICE); cm.setPrimaryClip(android.content.ClipData.newPlainText("FluxShell", fid.deviceId + "\n" + fid.fingerprint)); toast(tr("Скопировано", "Copied")); });
        }
        if (!status.isEmpty()) label(c, status, statusError ? 0xFFF87171 : ui.p.primary, 12.5f);

        // ----- pending pairing requests -----
        addPendingSection(c);
        if (!pairState.isEmpty()) { LinearLayout sc = card(); label(sc, pairState, pairStateError ? 0xFFF87171 : ui.p.primary, 13); }

        // ----- categories -----
        LinearLayout cats = card();
        title(cats, tr("Категории синхронизации", "Sync categories"));
        label(cats, tr("Приватные SSH-ключи и API-ключи AI не передаются никогда. Пароли и парольные фразы — только после отдельного согласия, внутри E2EE-конверта и с повторной защитой Android Keystore.", "Private SSH keys and AI API keys are never transferred. Passwords and passphrases require separate consent, travel only inside E2EE envelopes and are re-protected with Android Keystore."), ui.p.muted, 12);
        JSONArray catsArr = st.optJSONArray("categories"); java.util.List<String> catList = FluxSyncV2.categories(st);
        switchRow(cats, tr("SSH-профили, группы, ProxyJump, tmux, KeepAlive, метаданные ключей", "SSH profiles, groups, ProxyJump, tmux, KeepAlive, key metadata"), catList.contains("profiles"), on -> setCategory("profiles", on));
        switchRow(cats, tr("Настройки терминала и оформления", "Terminal and appearance settings"), catList.contains("settings"), on -> setCategory("settings", on));
        boolean secretsOn = st.optBoolean("secretsOptIn", false);
        switchRow(cats, tr("Пароли SSH (отдельное согласие)", "SSH passwords (separate consent)"), secretsOn, on -> {
            if (on) {
                new FluxDialog.Builder(activity).setTitle(tr("Синхронизация паролей", "Password sync"))
                    .setMessage(tr("Пароли SSH-серверов будут передаваться доверенным устройствам в зашифрованном E2EE виде и заново защищаться Keystore на получателе. Приватные ключи не передаются. Включить?", "SSH server passwords will be sent to trusted devices as E2EE ciphertext and re-protected with Keystore on the recipient. Private keys are not transferred. Enable?"))
                    .setPositiveButton(tr("Согласен", "I agree"), (d, w) -> { JSONObject s = FluxSyncV2.state(activity); try { s.put("secretsOptIn", true).put("categories", new JSONArray().put("profiles").put("settings").put("secrets")); } catch (Exception ignored) {} FluxSyncV2.saveState(activity, s); render(); })
                    .setNegativeButton(tr("Отмена", "Cancel"), (d, w) -> render()).show();
            } else { JSONObject s = FluxSyncV2.state(activity); try { s.put("secretsOptIn", false); JSONArray a = new JSONArray(); for (int i = 0; i < catsArr.length(); i++) if (!"secrets".equals(catsArr.optString(i))) a.put(catsArr.optString(i)); s.put("categories", a); } catch (Exception ignored) {} FluxSyncV2.saveState(activity, s); render(); }
        });
        switchRow(cats, tr("Автоматическая синхронизация", "Automatic sync"), st.optBoolean("autoSync", false), on -> { JSONObject s = FluxSyncV2.state(activity); try { s.put("autoSync", on); } catch (Exception ignored) {} FluxSyncV2.saveState(activity, s); });

        // ----- server connection -----
        LinearLayout srv = card();
        title(srv, tr("Сервер подключения", "Server connection"));
        final String uiMode = FluxSyncV2.remoteMode(activity);
        final String relayUser = st.optString("relayUser", "");
        final boolean relaySignedIn = !relayUser.isEmpty() && FluxSyncV2.relaySignedIn(activity);
        label(srv, tr("Режим: ", "Mode: ") + modeLabel(uiMode) + ("lan".equals(uiMode) ? "" : "  ·  " + (relaySignedIn ? tr("вход: ", "signed in: ") + relayUser : tr("вход на Relay не выполнен", "not signed in to Relay"))), ui.p.muted, 12.5f);
        LinearLayout modes = row(srv);
        for (String[] m : new String[][]{{"lan", "LAN"}, {"cloud", "Cloud"}, {"selfhosted", "Self-hosted"}, {"auto", "AUTO"}}) {
            button(modes, m[1], m[0].equals(uiMode), () -> {
                if ("cloud".equals(m[0]) && FluxSyncV2Config.OFFICIAL_CLOUD_URL.isEmpty()) { toast(tr("Официальный FluxShell Cloud не настроен в этой сборке", "Official FluxShell Cloud is not configured in this build")); return; }
                background(() -> { try { FluxSyncV2.setMode(activity, m[0], relayField == null ? null : relayField.getText().toString()); status = tr("Режим: ", "Mode: ") + m[1]; statusError = false; } catch (Exception e) { status = errorText(e); statusError = true; } render(); });
            });
        }
        LinearLayout relayBox = new LinearLayout(activity); relayBox.setOrientation(LinearLayout.VERTICAL);
        relayField = labeledField(relayBox, tr("HTTPS-адрес сервера", "Server HTTPS URL"), tr("https://relay.example.com:24443", "https://relay.example.com:24443"), tr("Пример: https://relay.example.com:24443", "Example: https://relay.example.com:24443"), relayField == null ? st.optString("relayUrl", "") : relayField.getText().toString(), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        relayField.setOnFocusChangeListener((v, hasFocus) -> { if (!hasFocus) { try { FluxSyncV2.setRelayUrl(activity, relayField.getText().toString()); } catch (Exception ignored) {} } });
        if ("lan".equals(uiMode)) {
            relayBox.setVisibility(View.GONE);
            label(srv, tr("Режим LAN: Relay, регистрация и вход не используются. Прямое подключение по локальной сети.", "LAN mode: Relay, registration and sign-in are not used. Direct local-network connection."), ui.p.muted, 12.5f);
        } else if (relaySignedIn) {
            // Compact account card after sign-in; only device management and sign-out remain.
            LinearLayout acct = box(relayBox);
            TextView who = new TextView(activity); who.setText(tr("Выполнен вход: ", "Signed in: ") + relayUser); who.setTextSize(14); who.setTypeface(Typeface.DEFAULT_BOLD); who.setTextColor(ui.p.text); acct.addView(who);
            String devId = st.optString("relayDeviceId", "");
            String shortId = devId.length() > 8 ? devId.substring(0, 8) + "…" : devId;
            label(acct, tr("Устройство Relay: ", "Relay device: ") + shortId + "  ·  " + (FluxSyncV2.isRelayConnected() ? tr("канал подключён", "channel connected") : tr("канал не подключён", "channel disconnected")), ui.p.muted, 12);
            LinearLayout acctRow = row(acct);
            button(acctRow, tr("Устройства Relay", "Relay devices"), true, () -> background(() -> {
                try {
                    try { FluxSyncV2.setRelayUrl(activity, relayField.getText().toString()); } catch (Exception ignored) {}
                    JSONArray dir = FluxSyncV2.relayDirectory(activity); final JSONArray fdir = dir;
                    handler.post(() -> showDirectory(fdir));
                } catch (Exception e) { status = tr("Ошибка: ", "Error: ") + errorText(e); statusError = true; render(); }
            }));
            button(acctRow, tr("Выйти", "Sign out"), false, () -> {
                try { FluxSyncV2.setRelayUrl(activity, relayField.getText().toString()); } catch (Exception ignored) {}
                FluxSyncV2.relaySignOut(activity);
                passField = null; regUserField = null; regPassField = null; relayNextUser = ""; relayMfaField = null;
                status = tr("Выход выполнен", "Signed out"); statusError = false; render();
            });
        } else if (relayRegisterMode) {
            // Separate registration panel: login, new password, invite code only when registering.
            label(relayBox, tr("Регистрация на Relay", "Relay registration"), ui.p.text, 14);
            regUserField = labeledField(relayBox, tr("Логин", "Username"), tr("3–32 символа: буквы, цифры, _ . -", "3–32 chars: letters, digits, _ . -"), "", regUserField == null ? "" : regUserField.getText().toString().trim(), InputType.TYPE_CLASS_TEXT);
            boolean[] regVis = {relayRegPassVisible};
            regPassField = passwordField(relayBox, tr("Пароль", "Password"), tr("Минимум 8 символов", "At least 8 characters"), tr("Минимум 8 символов", "At least 8 characters"), regPassField == null ? "" : regPassField.getText().toString(), regVis, () -> relayRegPassVisible = regVis[0]);
            inviteField = labeledField(relayBox, tr("Код приглашения", "Invite code"), tr("Нужен только при закрытой регистрации", "Only needed with invite-only servers"), tr("Если сервер выдал код приглашения", "If the server provided an invite code"), inviteField == null ? "" : inviteField.getText().toString().trim(), InputType.TYPE_CLASS_TEXT);
            LinearLayout regRow = row(relayBox);
            button(regRow, tr("Зарегистрироваться", "Create account"), true, () -> {
                String u = regUserField.getText().toString().trim(), p = regPassField.getText().toString(), inv = inviteField.getText().toString().trim();
                if (u.isEmpty()) { status = tr("Введите логин", "Enter a username"); statusError = true; render(); return; }
                if (p.length() < 8) { status = tr("Пароль должен быть не короче 8 символов", "Password must be at least 8 characters"); statusError = true; render(); return; }
                try { FluxSyncV2.setRelayUrl(activity, relayField.getText().toString()); } catch (Exception ignored) {}
                background(() -> {
                    FluxSyncV2.RelayResult r = FluxSyncV2.relayRegister(activity, u, p, inv);
                    if (r.ok) { relayNextUser = u; relayRegisterMode = false; regPassField = null; inviteField = null; status = tr("Аккаунт создан — войдите.", "Account created — sign in."); statusError = false; }
                    else { status = tr("Ошибка: ", "Error: ") + relayErrorText(r.error); statusError = true; }
                    render();
                });
            });
            button(regRow, tr("У меня есть аккаунт", "I already have an account"), false, () -> { relayRegisterMode = false; status = ""; statusError = false; render(); });
        } else {
            // Separate sign-in panel: username, password (masked with show/hide), MFA only when required.
            label(relayBox, tr("Вход в учётную запись Relay", "Relay account sign-in"), ui.p.text, 14);
            String userValue = !relayNextUser.isEmpty() ? relayNextUser : (userField == null ? relayUser : userField.getText().toString().trim());
            userField = labeledField(relayBox, tr("Логин", "Username"), tr("Логин учётной записи Relay", "Relay account username"), tr("Например: user", "e.g. user"), userValue, InputType.TYPE_CLASS_TEXT);
            boolean[] loginVis = {relayPassVisible};
            passField = passwordField(relayBox, tr("Пароль", "Password"), tr("Пароль Relay", "Relay password"), tr("Символы скрыты, нажмите «Показать»", "Hidden, press Show to reveal"), passField == null ? "" : passField.getText().toString(), loginVis, () -> relayPassVisible = loginVis[0]);
            // keep actual password in a plain holder after rebuilding is unnecessary: passField text survives render.
            String mfaTicket = st.optString("mfaTicket", "");
            if (!mfaTicket.isEmpty()) {
                relayMfaField = labeledField(relayBox, tr("Код MFA", "MFA code"), tr("6 цифр из приложения-аутентификатора", "6 digits from your authenticator app"), tr("Введите код и нажмите «Войти» ещё раз", "Enter the code and press Sign in again"), relayMfaField == null ? "" : relayMfaField.getText().toString().trim(), InputType.TYPE_CLASS_NUMBER);
            } else relayMfaField = null;
            LinearLayout authRow = row(relayBox);
            button(authRow, tr("Войти", "Sign in"), true, () -> {
                String u = userField.getText().toString().trim(), p = passField.getText().toString();
                String existingTicket = st.optString("mfaTicket", "");
                try { FluxSyncV2.setRelayUrl(activity, relayField.getText().toString()); } catch (Exception ignored) {}
                final String mfaCode = relayMfaField == null ? "" : relayMfaField.getText().toString().trim();
                if (u.isEmpty()) { status = tr("Введите логин", "Enter a username"); statusError = true; render(); return; }
                if (existingTicket.isEmpty() && p.isEmpty()) { status = tr("Введите пароль", "Enter password"); statusError = true; render(); return; }
                if (!existingTicket.isEmpty() && !mfaCode.matches("\\d{6}")) { status = tr("Введите 6-значный код MFA", "Enter the 6-digit MFA code"); statusError = true; render(); return; }
                background(() -> {
                    FluxSyncV2.RelayResult r = existingTicket.isEmpty() ? FluxSyncV2.relayLogin(activity, u, p, "", "") : FluxSyncV2.relayLogin(activity, u, "", existingTicket, mfaCode);
                    JSONObject s = FluxSyncV2.state(activity);
                    try { if (r.mfaRequired) s.put("mfaTicket", r.ticket); else { s.put("mfaTicket", ""); s.remove("mfaPass"); } } catch (Exception ignored) {}
                    FluxSyncV2.saveState(activity, s);
                    if (r.mfaRequired) { status = tr("Введите 6-значный код MFA и нажмите «Войти».", "Enter the 6-digit MFA code and press Sign in."); statusError = false; }
                    else if (r.ok) { passField = null; relayNextUser = ""; relayMfaField = null; status = tr("Вход выполнен, устройство зарегистрировано на Relay.", "Signed in, device registered on the Relay."); statusError = false; }
                    else { status = tr("Ошибка входа: ", "Sign-in error: ") + relayErrorText(r.error); statusError = true; }
                    render();
                });
            });
            button(authRow, tr("Регистрация", "Register"), false, () -> { relayRegisterMode = true; status = ""; statusError = false; render(); });
        }
        if (!status.isEmpty() && !"lan".equals(uiMode)) label(relayBox, status, statusError ? ui.p.error : ui.p.primary, 12.5f);
        srv.addView(relayBox);

        // ----- devices -----
        LinearLayout devCard = card();
        title(devCard, tr("Доверенные устройства", "Trusted devices"));
        JSONArray devices = FluxSyncV2.devices(activity);
        if (devices.length() == 0) label(devCard, tr("Пока нет устройств. Привяжите Desktop по коду с его экрана (раздел «Устройства»).", "No devices yet. Pair a Desktop using the code shown on its Devices page."), ui.p.muted, 12.5f);
        for (int i = 0; i < devices.length(); i++) {
            final JSONObject d = devices.optJSONObject(i); if (d == null) continue;
            String did = d.optString("id", "");
            FluxSyncV2.TransportStat ts = FluxSyncV2.stat(did);
            label(devCard, d.optString("name", did) + " · " + (d.optString("platform", "").isEmpty() ? "device" : d.optString("platform")) + " · " + d.optString("appVersion", "") + "\n" + (d.optString("lanHost", "").isEmpty() ? tr("через Relay", "via Relay") : d.optString("lanHost") + ":" + d.optInt("lanPort", 47823)) + " · " + ts.transport.toUpperCase(Locale.ROOT) + " · " + ts.state + (ts.latencyMs > 0 ? " · " + ts.latencyMs + " ms" : "") + (ts.summary.isEmpty() ? "" : "\n" + ts.summary), ui.p.text, 12.5f);
            label(devCard, tr("Отпечаток: ", "Fingerprint: ") + FluxE2ee.displayFingerprint(d.optString("fingerprint", "")), ui.p.muted, 11.5f);
            LinearLayout row = row(devCard);
            button(row, tr("Синхронизировать", "Sync now"), true, () -> background(() -> {
                FluxSyncV2.SyncResult res = FluxSyncV2.syncDevice(activity, did, true);
                status = res.ok ? tr("Синхронизировано: ", "Synced: ") + (res.transport.equals("lan") ? "LAN" : "Relay") + " · " + res.summary : tr("Ошибка: ", "Error: ") + syncErrorText(res.error);
                statusError = !res.ok; render();
            }));
            SwitchCompat auto = new SwitchCompat(activity); auto.setText(tr("Авто", "Auto")); auto.setTextColor(ui.p.text); auto.setTextSize(12); auto.setChecked(d.optBoolean("autoSync", false));
            auto.setOnCheckedChangeListener((v, on) -> { if (building) return; background(() -> { try { FluxSyncV2.setDeviceAutoSync(activity, did, on); } catch (Exception ignored) {} }); });
            devCard.addView(auto);
            button(row, tr("Удалить", "Remove"), false, () -> new FluxDialog.Builder(activity).setTitle(tr("Удалить устройство", "Remove device")).setMessage(tr("Отозвать доверие и удалить ", "Revoke trust and remove ") + d.optString("name", did) + "?")
                .setPositiveButton(tr("Удалить", "Remove"), (dlg, w) -> { try { FluxSyncV2.removeDevice(activity, did); } catch (Exception ignored) {} render(); }).setNegativeButton(tr("Отмена", "Cancel"), null).show());
            LinearLayout remoteRow = row(devCard);
            button(remoteRow, tr("Рабочий стол", "Desktop"), false, () -> FluxRemoteUi.openSession(activity, did, "desktop"));
            button(remoteRow, tr("Терминал", "Terminal"), false, () -> FluxRemoteUi.openSession(activity, did, "terminal"));
            button(remoteRow, tr("Файлы", "Files"), false, () -> FluxRemoteUi.openSession(activity, did, "files"));
            button(remoteRow, tr("Мониторинг", "Monitoring"), false, () -> FluxRemoteUi.openSession(activity, did, "monitor"));
            label(devCard, tr("FluxShell Remote: управление этим ПК с телефона (разрешения и подтверждение сеанса выдаются на компьютере).", "FluxShell Remote: control this PC from the phone (permissions and session confirmation are granted on the computer)."), ui.p.muted, 11.5f);
        }

        // ----- conflicts & held deletions -----
        JSONArray pending = st.optJSONArray("pending");
        JSONArray held = st.optJSONArray("heldTombstones");
        if ((pending != null && pending.length() > 0) || (held != null && held.length() > 0)) {
            LinearLayout cc = card(); title(cc, tr("Требует решения", "Needs your decision"));
            if (pending != null) for (int i = 0; i < pending.length(); i++) {
                final JSONObject p = pending.optJSONObject(i); if (p == null) continue;
                label(cc, p.optString("key") + " · " + p.optString("reason") + "\n" + tr("Локально: ", "Local: ") + describe(p.optJSONObject("local")) + "\n" + tr("Удалённо: ", "Remote: ") + describe(p.optJSONObject("remote")), ui.p.text, 12);
                LinearLayout pr = row(cc);
                button(pr, tr("Оставить локальное", "Keep local"), true, () -> background(() -> { FluxSyncV2.resolveConflict(activity, p, false); status = tr("Конфликт разрешён: локальное", "Conflict resolved: local"); statusError = false; render(); }));
                button(pr, tr("Принять удалённое", "Use remote"), false, () -> background(() -> { FluxSyncV2.resolveConflict(activity, p, true); status = tr("Конфликт разрешён: удалённое", "Conflict resolved: remote"); statusError = false; render(); }));
            }
            if (held != null && held.length() > 0) {
                label(cc, tr("Приостановлено массовое удаление: ", "Mass deletion on hold: ") + held.length() + tr(" записей. Ничего не удалено без подтверждения.", " records. Nothing was deleted without confirmation."), 0xFFFBBF24, 12.5f);
                LinearLayout hr = row(cc);
                button(hr, tr("Подтвердить удаление", "Confirm deletion"), false, () -> background(() -> { FluxSyncV2.acceptHeldDeletions(activity); status = tr("Удаление подтверждено", "Deletion confirmed"); statusError = false; render(); }));
                button(hr, tr("Оставить данные", "Keep data"), false, () -> { JSONObject s = FluxSyncV2.state(activity); try { s.put("heldTombstones", new JSONArray()); } catch (Exception ignored) {} FluxSyncV2.saveState(activity, s); render(); });
            }
        }

        // ----- history -----
        LinearLayout hc = card(); title(hc, tr("История операций", "Operation history"));
        JSONArray history = FluxSyncV2.history(activity);
        if (history.length() == 0) label(hc, tr("Операций пока не было.", "No operations yet."), ui.p.muted, 12.5f);
        SimpleDateFormat fmt = new SimpleDateFormat("dd.MM HH:mm", Locale.ROOT);
        for (int i = 0; i < history.length() && i < 20; i++) {
            JSONObject h = history.optJSONObject(i); if (h == null) continue;
            String mark = "error".equals(h.optString("status")) ? "✖" : "attention".equals(h.optString("status")) ? "!" : "✔";
            label(hc, mark + " " + fmt.format(new Date(h.optLong("time"))) + " · " + h.optString("device") + " · " + h.optString("direction") + " · " + h.optString("transport").toUpperCase(Locale.ROOT) + " · " + h.optString("summary"), ui.p.muted, 12);
        }
        label(hc, tr("Алгоритмы: ECDSA P-256, ECDH P-256 + HKDF-SHA256, AES-256-GCM; закрытые ключи обёрнуты ключом Android Keystore.", "Algorithms: ECDSA P-256, ECDH P-256 + HKDF-SHA256, AES-256-GCM; private keys wrapped by an Android Keystore key."), ui.p.muted, 11.5f);
    }

    private String modeLabel(String mode) {
        if ("cloud".equals(mode)) return "FluxShell Cloud" + (FluxSyncV2Config.OFFICIAL_CLOUD_URL.isEmpty() ? tr(" (не настроен)", " (not configured)") : "");
        if ("selfhosted".equals(mode)) return "Self-hosted Relay";
        if ("auto".equals(mode)) return "AUTO (LAN → Relay)";
        return "LAN";
    }

    private String describe(JSONObject item) {
        if (item == null) return "—";
        String who = item.optString("updatedBy", ""); if (who.length() > 6) who = who.substring(0, 6);
        return item.optBoolean("deleted", false) ? tr("удалено", "deleted") + " @" + who : tr("изменено", "changed") + " @" + who + " (" + item.optLong("updatedAt", 0) + ")";
    }

    private void setCategory(String cat, boolean on) {
        JSONObject s = FluxSyncV2.state(activity);
        try {
            JSONArray arr = s.optJSONArray("categories"); java.util.LinkedHashSet<String> set = new java.util.LinkedHashSet<>();
            if (arr != null) for (int i = 0; i < arr.length(); i++) { String c = arr.optString(i); if (!"secrets".equals(c) || s.optBoolean("secretsOptIn", false)) set.add(c); }
            if (on) set.add(cat); else set.remove(cat);
            if (set.isEmpty()) set.add("profiles"); // at least one category stays selected
            s.put("categories", new JSONArray(set));
        } catch (Exception ignored) {}
        FluxSyncV2.saveState(activity, s); render();
    }

    private int dpQr(int value) { return Math.round(value * activity.getResources().getDisplayMetrics().density); }

    private android.graphics.Bitmap qrBitmap(String text, int sizePx) {
        try {
            java.util.Map<com.google.zxing.EncodeHintType, Object> hints = new java.util.EnumMap<>(com.google.zxing.EncodeHintType.class);
            hints.put(com.google.zxing.EncodeHintType.ERROR_CORRECTION, com.google.zxing.qrcode.decoder.ErrorCorrectionLevel.L);
            hints.put(com.google.zxing.EncodeHintType.MARGIN, 1);
            com.google.zxing.common.BitMatrix m = new com.google.zxing.qrcode.QRCodeWriter().encode(text, com.google.zxing.BarcodeFormat.QR_CODE, sizePx, sizePx, hints);
            int[] px = new int[sizePx * sizePx];
            for (int y = 0; y < sizePx; y++) for (int x = 0; x < sizePx; x++) px[y * sizePx + x] = m.get(x, y) ? 0xFF0A0D0F : 0xFFFFFFFF;
            android.graphics.Bitmap b = android.graphics.Bitmap.createBitmap(sizePx, sizePx, android.graphics.Bitmap.Config.ARGB_8888);
            b.setPixels(px, 0, sizePx, 0, 0, sizePx, sizePx);
            return b;
        } catch (Throwable t) { return null; }
    }

    /** Parses fluxshell://pair?v=2&h=&lt;host&gt;&amp;p=&lt;port&gt;&amp;c=&lt;6 digits&gt;&amp;f=&lt;fingerprint&gt;. Returns {host, port, code, fingerprint} or null. */
    static String[] parsePairLink(String text) {
        if (text == null) return null;
        String t = text.trim();
        if (!t.startsWith("fluxshell://pair")) return null;
        int q = t.indexOf('?'); if (q < 0) return null;
        String host = "", code = "", fp = ""; int port = FluxSyncV2.LAN_PORT; int version = 2;
        for (String part : t.substring(q + 1).split("&")) {
            int eq = part.indexOf('='); if (eq <= 0) continue;
            String k = android.net.Uri.decode(part.substring(0, eq)).trim().toLowerCase(Locale.ROOT);
            String v = android.net.Uri.decode(part.substring(eq + 1)).trim();
            switch (k) {
                case "v": try { version = Integer.parseInt(v); } catch (Exception ignored) {} break;
                case "h": host = v; break;
                case "p": try { port = Integer.parseInt(v); } catch (Exception ignored) {} break;
                case "c": code = v; break;
                case "f": fp = v; break;
            }
        }
        if (version != 2) return null;
        if (host.isEmpty() || !host.matches("[A-Za-z0-9:.\\-]+") || host.startsWith("-")) return null;
        if (port < 1 || port > 65535 || !code.matches("\\d{6}")) return null;
        return new String[]{host, String.valueOf(port), code, fp};
    }

    private String pairErrorText(String code) {
        if (code == null) return tr("Неизвестная ошибка", "Unknown error");
        switch (code) {
            case "invalid_code": return tr("Неверный одноразовый код. Проверьте 6 цифр на экране компьютера (код действует 5 минут).", "Wrong one-time code. Check the 6 digits on the computer screen (valid 5 minutes).");
            case "code_expired": return tr("Срок действия одноразового кода истёк. Нажмите «Новый код» на компьютере и повторите.", "The one-time code has expired. Press New code on the computer and try again.");
            case "too_many_attempts": return tr("Слишком много неверных попыток — код на компьютере заменён. Введите новый код.", "Too many wrong attempts — the code on the computer was rotated. Enter the new code.");
            case "fingerprint_mismatch": return tr("Отпечаток ключей компьютера не совпадает с указанным. Проверьте отпечаток на экране компьютера.", "The computer's key fingerprint does not match. Check the fingerprint on the computer screen.");
            case "sas_mismatch": return tr("Код SAS не совпал — привязка отклонена. Возможна подмена устройства в сети.", "SAS mismatch — pairing rejected. A device substitution on the network is possible.");
            case "remote_confirmation_timeout": return tr("Компьютер не подтвердил привязку вовремя. Повторите попытку и нажмите «Подтвердить» на компьютере.", "The computer did not confirm pairing in time. Try again and press Approve on the computer.");
            case "no_pending_request": return tr("Запрос отклонён или устарел на компьютере. Создайте новый код и повторите.", "The request was rejected or expired on the computer. Create a new code and try again.");
            case "pair_mismatch": return tr("Идентификатор запроса привязки не совпадает. Повторите попытку.", "Pairing request id mismatch. Try again.");
            case "cancelled": return tr("Привязка отменена.", "Pairing cancelled.");
            case "device_id_conflict": return tr("Компьютер уже знает устройство с таким ID, но с другими ключами. Удалите старую запись на компьютере и повторите.", "The computer already knows a device with this ID but different keys. Remove the old entry on the computer and try again.");
            case "lan_unreachable": case "timeout": case "network_error": return tr("Компьютер недоступен. Проверьте, что телефон и компьютер в одной сети Wi-Fi и FluxShell Desktop запущен.", "The computer is unreachable. Check that the phone and computer are on the same Wi-Fi and FluxShell Desktop is running.");
            case "tls_failed": return tr("Не удалось установить защищённое соединение TLS с компьютером.", "Could not establish a secure TLS connection to the computer.");
            case "pin_mismatch": return tr("Ключ TLS-сертификата компьютера не совпадает с доверенным ключом устройства.", "The computer's TLS certificate key does not match the trusted device key.");
            case "bad_signature": case "bad_ack": case "bad_ack_signature": case "pair_failed": case "pair_confirm_failed": case "bad_stage": case "bad_request": case "bad_public_key": case "unsupported_version": return tr("Компьютер отклонил запрос привязки (несовместимый или повреждённый ответ).", "The computer rejected the pairing request (incompatible or malformed response).");
            case "bad_code": return tr("Одноразовый код должен состоять из 6 цифр.", "The one-time code must contain 6 digits.");
            default: return code;
        }
    }

    private void addPendingSection(LinearLayout parent) {
        JSONArray pendingPairs = FluxSyncV2.pendingPairings(activity);
        if (pendingPairs.length() == 0) return;
        LinearLayout pc = card();
        title(pc, tr("Запросы на привязку · подтвердите на этом телефоне", "Pairing requests · confirm on this phone"));
        label(pc, tr("SAS — код проверки подлинности (3+3 цифры), а не одноразовый код привязки. Сравните его с SAS на экране второго устройства.", "SAS is the authentication verification code (3+3 digits), not the one-time pairing code. Compare it with the SAS shown on the other device."), ui.p.muted, 12);
        for (int i = 0; i < pendingPairs.length(); i++) {
            JSONObject p = pendingPairs.optJSONObject(i); if (p == null) continue;
            label(pc, p.optString("deviceName") + " · " + (p.optString("platform", "").isEmpty() ? "device" : p.optString("platform")) + " " + p.optString("appVersion", ""), ui.p.text, 13.5f);
            String sas = p.optString("sas", "");
            label(pc, tr("SAS (код проверки): ", "SAS (verification code): ") + (sas.length() == 6 ? sas.substring(0, 3) + " " + sas.substring(3) : sas), ui.p.primary, 20);
            label(pc, tr("Отпечаток ключей: ", "Key fingerprint: ") + FluxE2ee.displayFingerprint(p.optString("fingerprint", "")) + "\n" + tr("Привязка разрешает только синхронизацию; удалённое управление выдаётся отдельно на компьютере.", "Pairing allows sync only; remote control is granted separately on the computer."), ui.p.muted, 11.5f);
            String did = p.optString("deviceId", "");
            if (p.optBoolean("confirmed", false)) {
                label(pc, tr("Подтверждено на этом телефоне · ожидание подтверждения со второго устройства…", "Approved on this phone · waiting for the other device to confirm…"), 0xFFFBBF24, 12.5f);
            } else {
                LinearLayout pr = row(pc);
                button(pr, tr("Подтвердить", "Approve"), true, () -> {
                    boolean ok = FluxSyncV2.approvePending(activity, did, true);
                    pairState = ok ? tr("Запрос подтверждён. Ожидание подтверждения со второго устройства…", "Request approved. Waiting for the other device to confirm…") : tr("Запрос уже неактуален (истёк или отменён).", "The request is no longer active (expired or cancelled).");
                    pairStateError = !ok; render();
                });
                button(pr, tr("Отклонить", "Reject"), false, () -> {
                    FluxSyncV2.approvePending(activity, did, false);
                    pairState = tr("Запрос отклонён. Привязка не выполнена.", "Request rejected. Pairing was not completed."); pairStateError = false; render();
                });
            }
        }
        parent.addView(pc);
    }

    private void renderAddDevice() {
        LinearLayout top = row(body);
        button(top, tr("‹ Назад", "‹ Back"), false, () -> { addingDevice = false; pairState = ""; pairStateError = false; render(); });
        TextView h = label(body, tr("Добавить устройство", "Add device"), ui.p.text, 22); h.setTypeface(Typeface.DEFAULT_BOLD);
        addPendingSection(body);
        LinearLayout sc = card();
        label(sc, pairState.isEmpty() ? tr("Выберите способ подключения: отсканируйте QR-код с экрана компьютера или введите адрес и одноразовый код вручную. Подтверждение потребуется на обоих устройствах.", "Choose a connection method: scan the QR code on the computer screen or enter the address and the one-time code manually. Confirmation is required on both devices.") : pairState,
            pairStateError ? 0xFFF87171 : (pairState.isEmpty() ? ui.p.muted : ui.p.primary), 13);

        LinearLayout qr = card();
        title(qr, tr("Способ 1 · По QR-коду", "Method 1 · Via QR code"));
        label(qr, tr("На компьютере откройте FluxShell Desktop → Устройства → блок «Это устройство» (QR-код и одноразовый код). Нажмите «Сканировать QR-код» и наведите камеру на QR-код компьютера.", "On the computer open FluxShell Desktop → Devices → \"This device\" (QR code and one-time code). Press \"Scan QR code\" and point the camera at the computer's QR code."), ui.p.muted, 12.5f);
        LinearLayout qrRow = row(qr);
        button(qrRow, tr("Сканировать QR-код", "Scan QR code"), true, () -> {
            pairState = ""; pairStateError = false;
            FluxSyncScanActivity.launch(activity, new FluxSyncScanActivity.Callback() {
                @Override public void onScanned(String text) { handler.post(() -> handleQrText(text)); }
                @Override public void onCancelled() { handler.post(() -> { if (pairState.isEmpty()) { pairState = tr("Сканирование отменено", "Scan cancelled"); pairStateError = false; render(); } }); }
            });
        });
        button(qrRow, tr("Вставить ссылку из буфера", "Paste link from clipboard"), false, () -> {
            try {
                android.content.ClipboardManager cm = (android.content.ClipboardManager) activity.getSystemService(android.content.Context.CLIPBOARD_SERVICE);
                CharSequence t = cm == null || cm.getPrimaryClip() == null || cm.getPrimaryClip().getItemCount() == 0 ? null : cm.getPrimaryClip().getItemAt(0).coerceToText(activity);
                if (t == null || t.length() == 0) { pairState = tr("Буфер обмена пуст", "Clipboard is empty"); pairStateError = true; render(); return; }
                handleQrText(t.toString());
            } catch (Throwable t) { pairState = tr("Не удалось прочитать буфер обмена", "Could not read the clipboard"); pairStateError = true; render(); }
        });

        LinearLayout man = card();
        title(man, tr("Способ 2 · Вручную (адрес и одноразовый код)", "Method 2 · Manually (address and one-time code)"));
        label(man, tr("Одноразовый код привязки (6 цифр, действует 5 минут) показан на компьютере в разделе «Устройства». Это не SAS. После подключения появится код проверки SAS — сравните его с кодом на экране компьютера и нажмите «Коды совпадают».", "The one-time pairing code (6 digits, valid 5 minutes) is shown on the computer in Devices. This is not the SAS. After connecting, the SAS verification code appears — compare it with the computer screen and press \"Codes match\"."), ui.p.muted, 12.5f);
        pairHost = labeledField(man, tr("Адрес второго устройства (компьютера)", "Second device address (computer)"), tr("IP-адрес или имя в локальной сети", "LAN IP address or hostname"), tr("Например: 192.168.1.10", "e.g. 192.168.1.10"), pairHost == null ? "" : pairHost.getText().toString(), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        pairPort = labeledField(man, tr("Порт привязки", "Pairing port"), tr("Обычно 47823", "Usually 47823"), tr("По умолчанию: 47823", "Default: 47823"), pairPort == null || pairPort.getText().toString().isEmpty() ? "47823" : pairPort.getText().toString(), InputType.TYPE_CLASS_NUMBER);
        pairCode = labeledField(man, tr("Одноразовый код привязки", "One-time pairing code"), tr("6 цифр с экрана второго устройства", "6 digits from the second device screen"), tr("Это не код SAS и не код приглашения", "This is not the SAS code or an invite code"), pairCode == null ? "" : pairCode.getText().toString(), InputType.TYPE_CLASS_NUMBER);
        pairFp = labeledField(man, tr("Отпечаток ключей второго устройства (необязательно)", "Second device key fingerprint (optional)"), tr("Если известен заранее — повышает защиту от подмены", "If known in advance — protects against substitution"), tr("Можно скопировать с экрана компьютера", "You can copy it from the computer screen"), pairFp == null ? "" : pairFp.getText().toString(), InputType.TYPE_CLASS_TEXT);
        LinearLayout mr = row(man);
        button(mr, tr("Подключиться", "Connect"), true, () -> {
            String host = pairHost.getText().toString().trim(), code = pairCode.getText().toString().trim(), fp = pairFp.getText().toString().trim();
            int port; try { port = Integer.parseInt(pairPort.getText().toString().trim()); } catch (Exception e) { port = 47823; }
            pairConnect(host, port, code, fp);
        });
        button(mr, tr("Отмена", "Cancel"), false, () -> { addingDevice = false; pairState = ""; pairStateError = false; render(); });
    }

    private void handleQrText(String text) {
        String[] parsed = parsePairLink(text);
        if (parsed == null) {
            pairState = tr("Это не ссылка привязки FluxShell (ожидается fluxshell://pair?v=2&h=…&p=…&c=…&f=…).", "This is not a FluxShell pairing link (expected fluxshell://pair?v=2&h=…&p=…&c=…&f=…).");
            pairStateError = true; render(); return;
        }
        if (pairHost != null) pairHost.setText(parsed[0]);
        if (pairPort != null) pairPort.setText(parsed[1]);
        if (pairCode != null) pairCode.setText(parsed[2]);
        if (pairFp != null) pairFp.setText(parsed[3]);
        pairConnect(parsed[0], Integer.parseInt(parsed[1]), parsed[2], parsed[3]);
    }

    private void pairConnect(String host, int port, String code, String fp) {
        if (host.isEmpty()) { pairState = tr("Укажите адрес компьютера в локальной сети", "Enter the computer address on the LAN"); pairStateError = true; render(); return; }
        if (port < 1 || port > 65535) { pairState = tr("Некорректный порт (по умолчанию 47823)", "Invalid port (default 47823)"); pairStateError = true; render(); return; }
        if (code == null || !code.matches("\\d{6}")) { pairState = tr("Одноразовый код должен состоять из 6 цифр (это не SAS)", "The one-time code must contain 6 digits (this is not the SAS)"); pairStateError = true; render(); return; }
        pairState = tr("Подключение к компьютеру…", "Connecting to the computer…"); pairStateError = false; render();
        new Thread(() -> {
            try {
                final JSONObject attempt = FluxSyncV2.beginPair(activity, host, port, code, fp);
                handler.post(() -> showSasDialog(attempt));
            } catch (Throwable t) {
                final String msg = pairErrorText(errorText(t));
                handler.post(() -> { pairState = tr("Ошибка привязки: ", "Pairing error: ") + msg; pairStateError = true; render(); });
            }
        }, "flux-pair-begin").start();
    }

    private void showSasDialog(JSONObject attempt) {
        String sas = attempt.optString("sas", "");
        String formatted = sas.length() == 6 ? sas.substring(0, 3) + " " + sas.substring(3) : sas;
        pairState = tr("Подключение установлено. Сравните код SAS с кодом на экране компьютера.", "Connected. Compare the SAS code with the code on the computer screen."); pairStateError = false; render();
        String msg = tr("Устройство: ", "Device: ") + attempt.optString("responderName", "") + "\n" + tr("Отпечаток ключей: ", "Key fingerprint: ") + FluxE2ee.displayFingerprint(attempt.optString("fingerprint", ""))
            + "\n\n" + tr("Код проверки SAS: ", "SAS verification code: ") + formatted
            + "\n\n" + tr("SAS — это код проверки подлинности, а не одноразовый код привязки. Сравните его с SAS на экране компьютера и нажмите «Коды совпадают», только если все 6 цифр совпадают.", "SAS is an authentication check code, not the one-time pairing code. Compare it with the SAS shown on the computer and press \"Codes match\" only if all 6 digits match.");
        new FluxDialog.Builder(activity).setTitle(tr("Проверьте код SAS", "Verify the SAS code")).setMessage(msg)
            .setPositiveButton(tr("Коды совпадают", "Codes match"), (d, w) -> confirmPair(attempt))
            .setNegativeButton(tr("Отмена", "Cancel"), (d, w) -> { pairState = tr("Привязка отменена. Запрос на компьютере больше не нужен и истечёт автоматически (5 минут).", "Pairing cancelled. The request on the computer is no longer needed and will expire automatically (5 minutes)."); pairStateError = false; render(); })
            .setCancelable(false).show();
    }

    private void confirmPair(final JSONObject attempt) {
        pairState = tr("Коды SAS совпали. Ожидание подтверждения на компьютере… При необходимости нажмите «Подтвердить» в окне FluxShell Desktop.", "SAS codes match. Waiting for confirmation on the computer… Press Approve in FluxShell Desktop if needed."); pairStateError = false; render();
        new Thread(() -> {
            try {
                JSONObject dev = FluxSyncV2.finishPair(activity, attempt);
                final String name = dev.optString("name", attempt.optString("responderName", ""));
                handler.post(() -> { pairState = tr("Готово: устройство привязано — ", "Done: device paired — ") + name + tr(". Синхронизация и (отдельно) удалённое управление доступны в карточке устройства.", ". Sync and (separately) remote control are available in the device card."); pairStateError = false; addingDevice = false; pairHost = null; pairCode = null; pairFp = null; pairPort = null; render(); });
            } catch (Throwable t) {
                final String msg = pairErrorText(errorText(t));
                handler.post(() -> { pairState = tr("Ошибка привязки: ", "Pairing error: ") + msg; pairStateError = true; render(); });
            }
        }, "flux-pair-finish").start();
    }

    private void showDirectory(JSONArray dir) {
        try {
            final java.util.List<JSONObject> others = new java.util.ArrayList<>();
            FluxE2ee.Identity id = FluxSyncV2.identity(activity);
            for (int i = 0; i < dir.length(); i++) { JSONObject d = dir.optJSONObject(i); if (d != null && !id.deviceId.equals(d.optString("deviceKeyId"))) others.add(d); }
            if (others.isEmpty()) { toast(tr("Других устройств на Relay нет", "No other devices on the Relay")); return; }
            String[] labels = new String[others.size()];
            for (int i = 0; i < others.size(); i++) { JSONObject d = others.get(i); labels[i] = d.optString("name") + " · " + d.optString("platform") + "\n" + FluxE2ee.displayFingerprint(FluxE2ee.fingerprint(d.optString("deviceKeyId"), d.optString("signPub"), d.optString("kexPub"))); }
            new FluxDialog.Builder(activity).setTitle(tr("Устройства Relay — выберите для доверия", "Relay devices — choose to trust")).setItems(labels, (d, which) -> {
                final JSONObject entry = others.get(which);
                String fp = FluxE2ee.displayFingerprint(FluxE2ee.fingerprint(entry.optString("deviceKeyId"), entry.optString("signPub"), entry.optString("kexPub")));
                new FluxDialog.Builder(activity).setTitle(tr("Проверка отпечатка", "Fingerprint check")).setMessage(tr("Отпечаток: ", "Fingerprint: ") + fp + "\n\n" + tr("Совпадает ли он с отпечатком на экране устройства (раздел «Устройства»)? Relay не подтверждает подлинность ключей.", "Does it match the fingerprint shown on that device (Devices)? The Relay does not vouch for key authenticity."))
                    .setPositiveButton(tr("Совпадает", "Matches"), (dd, ww) -> background(() -> { try { FluxSyncV2.trustRelayPeer(activity, entry); status = tr("Устройство добавлено", "Device added"); statusError = false; } catch (Throwable t) { status = errorText(t); statusError = true; } render(); }))
                    .setNegativeButton(tr("Отмена", "Cancel"), null).show();
            }).show();
        } catch (Throwable t) { toast(errorText(t)); }
    }
}
