using System.Text.Json;
using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using System.Windows.Media;
using FluxShell.Desktop.Controls;
using FluxShell.Desktop.Services;

namespace FluxShell.Desktop.Views;

/// <summary>Sync 2.0 + Relay server connection + security controls.</summary>
internal sealed class SyncView : UserControl, IDisposable
{
    readonly MainWindow shell;
    readonly bool russian;
    readonly SyncV2Runtime? rt;
    readonly StackPanel root = new();
    readonly ScrollViewer scroll = new() { VerticalScrollBarVisibility = ScrollBarVisibility.Auto, HorizontalScrollBarVisibility = ScrollBarVisibility.Disabled, Focusable = false };
    readonly TextBox relayUrlBox = new(), userBox = new(), inviteBox = new(), mfaBox = new();
    readonly PasswordBox passBox = new();
    readonly TextBlock serverStatus = new(), authStatus = new(), pairStatus = new(), conflictInfo = new(), securityInfo = new(), statsInfo = new();
    readonly StackPanel directoryPanel = new(), conflictsPanel = new(), heldPanel = new(), historyPanel = new();
    readonly StackPanel relayPanel = new();
    readonly ComboBox modeCombo = new(), intervalCombo = new();
    readonly string[] modeValues = ["lan", "cloud", "selfhosted", "auto"];
    readonly int[] intervals = [1, 5, 10, 15, 30, 60];
    string mfaTicket = "";
    bool disposed, building;

    string T(string ru, string en) => russian ? ru : en;

    public SyncView(MainWindow shell)
    {
        this.shell = shell; russian = shell.State.Russian; rt = shell.SyncV2;
        Background = Brushes.Transparent; Foreground = (Brush)FindResource("Brush.Text"); FontFamily = new FontFamily("Segoe UI Variable Text, Segoe UI");
        root.Margin = new Thickness(22, 16, 24, 24);
        scroll.Content = root; Content = scroll;
        Build();
        if (rt is not null) { rt.Changed += OnChanged; rt.RelayStateChanged += OnChanged; }
        Refresh();
    }

    void OnChanged() { if (disposed) return; _ = Dispatcher.BeginInvoke(new Action(() => { if (!disposed) Refresh(); })); }

    void Build()
    {
        root.Children.Clear();
        var state = shell.State;

        // ================= Server connection =================
        var server = new StackPanel();
        server.Children.Add(Ui.Text(T("Сервер подключения", "Server connection"), 13.5, "Brush.Text", FontWeights.SemiBold));
        server.Children.Add(Ui.Text(T("LAN — прямое подключение без интернета и регистрации. FluxShell Cloud — официальный Relay (если развёрнут владельцем проекта). Собственный Relay — ваш HTTPS-адрес. AUTO — сначала LAN, при недоступности выбранный Relay; переход на официальный сервер в AUTO требует отдельного согласия.",
            "LAN — direct connection without internet or accounts. FluxShell Cloud — the official Relay (if deployed by the project owner). Self-hosted — your own HTTPS address. AUTO — LAN first, then the chosen Relay; switching to official cloud in AUTO requires explicit consent."),
            11, "Brush.TextMuted", wrap: true, margin: new Thickness(0, 4, 0, 8)));
        var row1 = new WrapPanel();
        modeCombo.ItemsSource = new[] { "LAN", "FluxShell Cloud", "Self-hosted Relay", "AUTO" };
        modeCombo.SelectedIndex = Math.Max(0, Array.IndexOf(modeValues, string.IsNullOrEmpty(state.SyncTransportMode) ? "auto" : state.SyncTransportMode));
        modeCombo.Width = 190; modeCombo.Margin = new Thickness(0, 0, 8, 6);
        AutomationProperties.SetAutomationId(modeCombo, "SyncModeCombo");
        modeCombo.SelectionChanged += (_, _) =>
        {
            if (building || modeCombo.SelectedIndex < 0) return;
            string mode = modeValues[modeCombo.SelectedIndex];
            if (mode == "cloud" && string.IsNullOrEmpty(RelayApi.OfficialCloudUrl))
            {
                shell.Alert(T("FluxShell Cloud", "FluxShell Cloud"), T("Официальный сервер FluxShell Cloud не настроен в этой сборке. Владелец проекта может развернуть Relay и указать публичный HTTPS-адрес при сборке (FLUXSHELL_CLOUD_URL) либо использовать режим «Собственный Relay».",
                    "The official FluxShell Cloud server is not configured in this build. The project owner can deploy the Relay and set its public HTTPS URL at build time (FLUXSHELL_CLOUD_URL), or use Self-hosted Relay."));
            }
            CommitRelayUrl();
            state.SyncTransportMode = mode; shell.SaveState(); rt?.ReloadRelaySettings(); Refresh();
        };
        row1.Children.Add(modeCombo);
        server.Children.Add(row1);
        var relayUrlRow = new WrapPanel();
        relayUrlBox.Width = 300; relayUrlBox.Margin = new Thickness(0, 0, 8, 6); relayUrlBox.Text = state.RelayUrl ?? "";
        relayUrlBox.ToolTip = T("HTTPS-адрес совместимого Relay, например https://relay.example.com", "HTTPS address of a compatible Relay, e.g. https://relay.example.com");
        AutomationProperties.SetAutomationId(relayUrlBox, "SyncRelayUrl");
        relayUrlBox.LostFocus += (_, _) => { CommitRelayUrl(); Refresh(); };
        relayUrlRow.Children.Add(relayUrlBox);
        relayUrlRow.Children.Add(Ui.Button(T("Проверить доступность", "Check availability"), "Icon.NavGlobe", async () => await CheckServerAsync(), small: true));
        var openRelay = Ui.Button(T("Открыть админ-панель Relay", "Open Relay admin"), "Icon.NavServer", () =>
        {
            CommitRelayUrl();
            string url = rt?.ConfiguredRelayUrlEffective(out _) ?? "";
            if (url.Length == 0) { serverStatus.Text = T("Адрес Relay не настроен", "Relay URL is not configured"); return; }
            try { System.Diagnostics.Process.Start(new System.Diagnostics.ProcessStartInfo(url.TrimEnd('/') + "/admin/") { UseShellExecute = true }); } catch { }
        }, small: true);
        relayUrlRow.Children.Add(openRelay);
        relayPanel.Children.Add(relayUrlRow);
        var autoRow = new WrapPanel();
        if (state.SyncTransportMode == "auto")
        {
            var allowCloud = new CheckBox { Content = T("Разрешить в AUTO переход на официальный FluxShell Cloud при недоступности LAN", "Allow AUTO to fall back to official FluxShell Cloud when LAN is unavailable"), IsChecked = state.AllowCloudInAuto, Foreground = (Brush)FindResource("Brush.TextSecondary"), FontSize = 11.5, Margin = new Thickness(0, 0, 0, 6) };
            AutomationProperties.SetAutomationId(allowCloud, "SyncAllowCloudInAuto");
            allowCloud.Checked += (_, _) => { if (!state.AllowCloudInAuto) { state.AllowCloudInAuto = true; shell.SaveState(); } };
            allowCloud.Unchecked += (_, _) => { if (state.AllowCloudInAuto) { state.AllowCloudInAuto = false; shell.SaveState(); } };
            autoRow.Children.Add(allowCloud);
            relayPanel.Children.Add(autoRow);
        }
        serverStatus.FontSize = 11.5; serverStatus.Foreground = (Brush)FindResource("Brush.Emerald"); serverStatus.TextWrapping = TextWrapping.Wrap; serverStatus.Margin = new Thickness(0, 0, 0, 6);
        server.Children.Add(serverStatus);
        server.Children.Add(Ui.Button(T("Как пользоваться синхронизацией", "How to use sync"), "Icon.NavBook", () => shell.OpenHelp("sync-manage"), small: true));

        relayPanel.Children.Add(Ui.Text(T("Учётная запись Relay: логин · пароль или код MFA · код приглашения · код MFA (если включён)", "Relay account: username · password or MFA code · invite code · MFA code (if enabled)"), 10.5, "Brush.TextMuted", wrap: true, margin: new Thickness(0, 0, 0, 4)));
        var authRow = new WrapPanel();
        userBox.Width = 150; userBox.Margin = new Thickness(0, 0, 6, 6); userBox.ToolTip = T("Логин учётной записи Relay", "Relay account username"); AutomationProperties.SetAutomationId(userBox, "RelayUser");
        if (string.IsNullOrEmpty(userBox.Text)) userBox.Text = state.RelayUsername ?? "";
        passBox.Width = 150; passBox.Margin = new Thickness(0, 0, 6, 6); AutomationProperties.SetAutomationId(passBox, "RelayPassword");
        inviteBox.Width = 130; inviteBox.Margin = new Thickness(0, 0, 6, 6); inviteBox.ToolTip = T("Код приглашения (если регистрация по приглашениям)", "Invite code (if registration is invite-only)"); AutomationProperties.SetAutomationId(inviteBox, "RelayInvite");
        mfaBox.Width = 96; mfaBox.Margin = new Thickness(0, 0, 6, 6); mfaBox.ToolTip = T("Код MFA (6 цифр), если включён", "MFA code (6 digits) if enabled"); AutomationProperties.SetAutomationId(mfaBox, "RelayMfa");
        authRow.Children.Add(userBox); authRow.Children.Add(passBox); authRow.Children.Add(inviteBox); authRow.Children.Add(mfaBox);
        authRow.Children.Add(Ui.Button(T("Войти", "Sign in"), "Icon.NavShield", async () => await RelayLoginAsync(), primary: true, small: true));
        authRow.Children.Add(Ui.Button(T("Регистрация", "Register"), "Icon.NavPlus", async () => await RelayRegisterAsync(), small: true));
        authRow.Children.Add(Ui.Button(T("Выйти", "Sign out"), "Icon.TabClose", async () => { await (rt?.RelaySignOutAsync() ?? Task.CompletedTask); passBox.Password = ""; mfaTicket = ""; directoryPanel.Children.Clear(); Refresh(); }, small: true));
        authRow.Children.Add(Ui.Button(T("Устройства Relay", "Relay devices"), "Icon.NavGlobe", async () => await LoadDirectoryAsync(), small: true));
        relayPanel.Children.Add(authRow);
        authStatus.FontSize = 11.5; authStatus.Foreground = (Brush)FindResource("Brush.TextMuted"); authStatus.TextWrapping = TextWrapping.Wrap; authStatus.Margin = new Thickness(0, 0, 0, 4);
        relayPanel.Children.Add(authStatus);
        directoryPanel.Margin = new Thickness(0, 4, 0, 0);
        relayPanel.Children.Add(directoryPanel);
        server.Children.Add(relayPanel);
        statsInfo.FontSize = 11; statsInfo.Foreground = (Brush)FindResource("Brush.TextSecondary"); statsInfo.TextWrapping = TextWrapping.Wrap; statsInfo.Margin = new Thickness(0, 6, 0, 0);
        server.Children.Add(statsInfo);
        root.Children.Add(Ui.Card(server, 16, new Thickness(0, 0, 0, 12)));

        // ================= Categories =================
        var cats = new StackPanel();
        cats.Children.Add(Ui.Text(T("Синхронизация 2.0 · E2EE", "Sync 2.0 · E2EE"), 13.5, "Brush.Text", FontWeights.SemiBold));
        cats.Children.Add(Ui.Text(T("Двусторонняя синхронизация с шифрованием на устройствах (E2EE): Relay и сеть видят только шифротекст. Приватные SSH-ключи и API-ключи AI-провайдеров не передаются никогда.",
            "Two-way sync encrypted on devices (E2EE): the Relay and network see ciphertext only. Private SSH keys and AI provider API keys are never transferred."), 11, "Brush.TextMuted", wrap: true, margin: new Thickness(0, 4, 0, 8)));
        AddCategory(cats, "profiles", T("SSH-профили, группы, избранное, ProxyJump, KeepAlive/переподключение, tmux-сессии, параметры подключения, метаданные ключей", "SSH profiles, groups, favorites, ProxyJump, KeepAlive/reconnect, tmux sessions, connection settings, key metadata"), true);
        AddCategory(cats, "settings", T("Совместимые настройки терминала и оформления (оболочка по умолчанию, размер шрифта, подтверждение удаления)", "Compatible terminal/appearance settings (default shell, font size, delete confirmation)"), true);
        AddCategory(cats, "secrets", T("Пароли SSH-серверов и парольные фразы SSH-ключей (передаются только внутри E2EE-конверта и заново защищаются DPAPI на получателе)", "SSH server passwords and key passphrases (transferred only inside E2EE envelopes and re-protected with DPAPI on the recipient)"), false);
        var optRow = new WrapPanel { Margin = new Thickness(0, 4, 0, 0) };
        var autoCheck = new CheckBox { Content = T("Автоматическая синхронизация", "Automatic sync"), IsChecked = state.SyncAuto, Foreground = (Brush)FindResource("Brush.Text"), Margin = new Thickness(0, 0, 14, 6) };
        AutomationProperties.SetAutomationId(autoCheck, "SyncAutoCheck");
        autoCheck.Checked += (_, _) => { if (!state.SyncAuto) { state.SyncAuto = true; shell.SaveState(); } };
        autoCheck.Unchecked += (_, _) => { if (state.SyncAuto) { state.SyncAuto = false; shell.SaveState(); } };
        optRow.Children.Add(autoCheck);
        var onChange = new CheckBox { Content = T("Синхронизировать при изменениях", "Sync on changes"), IsChecked = state.SyncOnChange, Foreground = (Brush)FindResource("Brush.Text"), Margin = new Thickness(0, 0, 14, 6) };
        AutomationProperties.SetAutomationId(onChange, "SyncOnChangeCheck");
        onChange.Checked += (_, _) => { if (!state.SyncOnChange) { state.SyncOnChange = true; shell.SaveState(); } };
        onChange.Unchecked += (_, _) => { if (state.SyncOnChange) { state.SyncOnChange = false; shell.SaveState(); } };
        optRow.Children.Add(onChange);
        intervalCombo.ItemsSource = intervals.Select(i => $"{i} {T("мин", "min")}").ToArray();
        intervalCombo.SelectedIndex = Math.Max(0, Array.IndexOf(intervals, state.SyncIntervalMinutes));
        intervalCombo.Width = 96; intervalCombo.Margin = new Thickness(0, 0, 8, 6);
        AutomationProperties.SetAutomationId(intervalCombo, "SyncIntervalCombo");
        intervalCombo.SelectionChanged += (_, _) => { if (building || intervalCombo.SelectedIndex < 0) return; state.SyncIntervalMinutes = intervals[intervalCombo.SelectedIndex]; shell.SaveState(); shell.RestartSyncTimer(); };
        optRow.Children.Add(intervalCombo);
        optRow.Children.Add(Ui.Button(T("Синхронизировать все", "Sync all now"), "Icon.NavRefresh", async () => await SyncAllAsync(), primary: true, small: true));
        cats.Children.Add(optRow);
        root.Children.Add(Ui.Card(cats, 16, new Thickness(0, 0, 0, 12)));

        // ================= Conflicts =================
        var conflicts = new StackPanel();
        conflicts.Children.Add(Ui.Text(T("Конфликты и защита данных", "Conflicts and data protection"), 13.5, "Brush.Text", FontWeights.SemiBold));
        conflictInfo.FontSize = 11.5; conflictInfo.Foreground = (Brush)FindResource("Brush.TextSecondary"); conflictInfo.TextWrapping = TextWrapping.Wrap; conflictInfo.Margin = new Thickness(0, 4, 0, 6);
        conflicts.Children.Add(conflictInfo);
        conflicts.Children.Add(conflictsPanel);
        conflicts.Children.Add(heldPanel);
        var logTitle = Ui.Text(T("Разрешённые автоматически конфликты", "Automatically resolved conflicts"), 11.5, "Brush.TextMuted", margin: new Thickness(0, 6, 0, 0));
        conflictsPanel.Children.Add(logTitle);
        root.Children.Add(Ui.Card(conflicts, 16, new Thickness(0, 0, 0, 12)));

        // ================= History =================
        root.Children.Add(Ui.Card(historyPanel, 16, new Thickness(0, 0, 0, 12)));

        // ================= Security =================
        var sec = new StackPanel();
        sec.Children.Add(Ui.Text(T("Безопасность", "Security"), 13.5, "Brush.Text", FontWeights.SemiBold));
        securityInfo.FontSize = 11.5; securityInfo.Foreground = (Brush)FindResource("Brush.TextSecondary"); securityInfo.TextWrapping = TextWrapping.Wrap; securityInfo.Margin = new Thickness(0, 4, 0, 8);
        sec.Children.Add(securityInfo);
        var secRow = new WrapPanel();
        secRow.Children.Add(Ui.Button(T("Сменить ключи устройства…", "Rotate device keys…"), "Icon.NavShield", () =>
        {
            if (!shell.Confirm(T("Смена ключей устройства", "Rotate device keys"),
                T("Будут созданы новые ключи подписи и согласования ключей. Все доверенные устройства и регистрация на Relay будут удалены — их нужно привязать заново. Профили, пароли и настройки сохранятся. Продолжить?",
                  "New signing and key-agreement keys will be generated. All trusted devices and the Relay registration will be removed — they must be paired again. Profiles, passwords and settings are kept. Continue?"),
                T("Сменить ключи", "Rotate keys")))
                return;
            rt?.PrepareKeyRotation();
            shell.Alert(T("Ключи изменены", "Keys rotated"), T("Приложение нужно перезапустить, чтобы использовать новый идентификатор. Затем привяжите устройства заново.", "Restart the app to use the new identity, then pair devices again."));
            Refresh();
        }, small: true));
        var legacy = new CheckBox { Content = T("Режим совместимости с устаревшим протоколом v1 (небезопасно)", "Legacy v1 protocol compatibility mode (insecure)"), IsChecked = state.LegacyV1Enabled, Foreground = (Brush)FindResource("Brush.Warning"), FontSize = 11.5, Margin = new Thickness(8, 4, 0, 6), VerticalAlignment = VerticalAlignment.Center };
        AutomationProperties.SetAutomationId(legacy, "SyncLegacyV1");
        legacy.Checked += (_, _) =>
        {
            if (state.LegacyV1Enabled) return;
            if (!shell.Confirm(T("Предупреждение о снижении безопасности", "Security downgrade warning"),
                T("Протокол v1 не поддерживает E2EE для секретов и новых категорий. Включайте его только для совместимости со старым устройством и только с явного согласия. Продолжить?",
                  "Protocol v1 does not support E2EE for secrets or new categories. Enable it only for compatibility with a legacy device and only with explicit consent. Continue?"), T("Включить v1", "Enable v1")))
            { building = true; legacy.IsChecked = false; building = false; return; }
            state.LegacyV1Enabled = true; shell.SaveState();
        };
        legacy.Unchecked += (_, _) => { if (state.LegacyV1Enabled) { state.LegacyV1Enabled = false; shell.SaveState(); } };
        secRow.Children.Add(legacy);
        sec.Children.Add(secRow);
        root.Children.Add(Ui.Card(sec, 16, new Thickness(0, 0, 0, 12)));
    }

    void AddCategory(StackPanel parent, string cat, string label, bool defaultOn)
    {
        var state = shell.State;
        state.SyncCategories ??= ["profiles", "settings"];
        bool on = state.SyncCategories.Contains(cat);
        var cb = new CheckBox { Content = new TextBlock { Text = label, TextWrapping = TextWrapping.Wrap }, IsChecked = on, Foreground = (Brush)FindResource("Brush.TextSecondary"), FontSize = 12, Margin = new Thickness(0, 0, 0, 6) };
        AutomationProperties.SetAutomationId(cb, "SyncCat_" + cat);
        cb.Checked += (_, _) =>
        {
            if (building) return;
            if (cat == "secrets" && !state.SyncSecretsEnabled)
            {
                if (!shell.Confirm(T("Синхронизация паролей и парольных фраз", "Password and passphrase sync"),
                    T("Пароли SSH-серверов и парольные фразы SSH-ключей будут передаваться между доверенными устройствами. Они шифруются на устройстве-отправителе (E2EE, отдельные ключи от удалённого управления) и заново защищаются Windows DPAPI на получателе. Сам приватный ключ никогда не передаётся. Включить синхронизацию секретов?",
                      "SSH server passwords and SSH key passphrases will be transferred between trusted devices. They are encrypted on the sender (E2EE, keys separate from remote control) and re-protected with Windows DPAPI on the recipient. Private key files are never transferred. Enable secret sync?"),
                    T("Согласен, включить", "I agree, enable")))
                { building = true; cb.IsChecked = false; building = false; return; }
                state.SyncSecretsEnabled = true;
            }
            if (!state.SyncCategories.Contains(cat)) { state.SyncCategories.Add(cat); shell.SaveState(); }
            if (cat == "secrets") Refresh();
        };
        cb.Unchecked += (_, _) =>
        {
            if (building) return;
            state.SyncCategories.Remove(cat);
            if (cat == "secrets") state.SyncSecretsEnabled = false;
            shell.SaveState();
            if (cat == "secrets") Refresh();
        };
        parent.Children.Add(cb);
    }

    void Refresh()
    {
        var state = shell.State;
        building = true;
        try
        {
            int modeIndex = Array.IndexOf(modeValues, string.IsNullOrEmpty(state.SyncTransportMode) ? "auto" : state.SyncTransportMode);
            if (modeCombo.SelectedIndex != modeIndex && modeIndex >= 0) modeCombo.SelectedIndex = modeIndex;
            if (!modeCombo.IsKeyboardFocusWithin) { relayUrlBox.Text = state.RelayUrl ?? ""; }
            intervalCombo.SelectedIndex = Math.Max(0, Array.IndexOf(intervals, state.SyncIntervalMinutes));
            userBox.Text = state.RelayUsername ?? "";
        }
        finally { building = false; }

        string uiMode = string.IsNullOrEmpty(state.SyncTransportMode) ? "auto" : state.SyncTransportMode;
        relayPanel.Visibility = uiMode == "lan" ? Visibility.Collapsed : Visibility.Visible;
        bool official = false; string url = rt is null ? "" : rt.ConfiguredRelayUrlEffective(out official);
        _ = url;
        bool signedIn = !string.IsNullOrEmpty(state.EncryptedRelaySessionToken) && !string.IsNullOrEmpty(state.EncryptedRelayDeviceToken);
        string relayState = rt is null ? "n/a" : rt.RelayStatus;
        string officialText = string.IsNullOrEmpty(RelayApi.OfficialCloudUrl) ? T("не настроен в этой сборке", "not configured in this build") : RelayApi.OfficialCloudUrl;
        if (uiMode == "lan")
        {
            serverStatus.Text = T("Режим LAN: прямое подключение по локальной сети. Relay, регистрация и вход не используются.", "LAN mode: direct local-network connection. Relay, registration and sign-in are not used.");
            authStatus.Text = "";
        }
        else
        {
            serverStatus.Text = string.IsNullOrEmpty(url) ? T("Relay не настроен для выбранного режима", "Relay is not configured for the selected mode") : T("Relay: ", "Relay: ") + url;
            authStatus.Text = (signedIn ? T($"Выполнен вход: {state.RelayUsername} · устройство Relay: {state.RelayDeviceId[..Math.Min(8, state.RelayDeviceId.Length)]}… · канал: {relayState}", $"Signed in: {state.RelayUsername} · Relay device: {state.RelayDeviceId[..Math.Min(8, state.RelayDeviceId.Length)]}… · channel: {relayState}")
                    : T("Вход в учётную запись Relay не выполнен.", "Not signed in to a Relay account."))
                + (official ? T("  ·  официальный FluxShell Cloud", "  ·  official FluxShell Cloud") : "") + T("  ·  Official cloud: ", "  ·  Official cloud: ") + officialText;
        }
        if (mfaTicket.Length > 0) authStatus.Text = T("Введите 6-значный код MFA в поле и нажмите «Войти» ещё раз.", "Enter the 6-digit MFA code in the field and press Sign in again.");

        var statsLines = new List<string> { T("Транспорт и статистика", "Transport and statistics") };
        foreach (var d in state.SyncDevices.Where(d => d.HasV2Keys))
        {
            var st = rt?.StatsFor(d) ?? new SyncTransportStats();
            statsLines.Add($"{d.Name}: {st.Transport.ToUpperInvariant()} · {st.State} · {st.LatencyMs} ms · ↑{st.BytesSent / 1024} KB ↓{st.BytesReceived / 1024} KB · {T("последняя операция", "last op")}: {(st.LastSyncAt > 0 ? DateTimeOffset.FromUnixTimeMilliseconds(st.LastSyncAt).LocalDateTime.ToString("HH:mm:ss") : "—")}{(st.LastSummary.Length > 0 ? " · " + st.LastSummary : "")}");
        }
        if (statsLines.Count == 1) statsLines.Add(T("Нет доверенных устройств v2.", "No trusted v2 devices."));
        statsInfo.Text = string.Join("\n", statsLines);

        // conflicts
        conflictInfo.Text = T("Существенные конфликты (удаление против изменения, одновременное изменение секретов) не применяются автоматически и ждут вашего решения. Массовое удаление (>50% и >3 записей категории) приостанавливается до подтверждения. Удалённые записи сохраняются как tombstones 30 дней.",
            "Significant conflicts (delete vs modify, concurrent secret edits) are not applied automatically and wait for your decision. Mass deletion (>50% and >3 records of a category) is held until confirmed. Deleted records are kept as tombstones for 30 days.");
        conflictsPanel.Children.Clear();
        var pending = state.SyncPendingConflicts.ToList();
        if (pending.Count == 0) conflictsPanel.Children.Add(Ui.Text(T("Ожидающих конфликтов нет.", "No pending conflicts."), 11.5, "Brush.TextMuted"));
        foreach (var c in pending)
        {
            var conf = c;
            var row = new Border { Background = (Brush)FindResource("Brush.SurfaceAlt"), BorderBrush = (Brush)FindResource("Brush.Warning"), BorderThickness = new Thickness(1), CornerRadius = new CornerRadius(10), Padding = new Thickness(10, 8, 10, 8), Margin = new Thickness(0, 0, 0, 8) };
            var sp = new StackPanel();
            sp.Children.Add(Ui.Text($"{conf.Key} · {conf.Reason}", 12, "Brush.Warning", FontWeights.SemiBold, wrap: true));
            sp.Children.Add(Ui.Text(Preview(conf.Local, T), 11, "Brush.TextSecondary", wrap: true));
            sp.Children.Add(Ui.Text(Preview(conf.Remote, T), 11, "Brush.TextSecondary", wrap: true));
            var btns = new WrapPanel { Margin = new Thickness(0, 6, 0, 0) };
            btns.Children.Add(Ui.Button(T("Оставить локальное", "Keep local"), "Icon.NavCheck", () => { rt?.ResolveConflict(conf, false); Refresh(); }, primary: true, small: true));
            btns.Children.Add(Ui.Button(T("Принять удалённое", "Use remote"), "Icon.NavDownload", () => { rt?.ResolveConflict(conf, true); Refresh(); }, small: true));
            sp.Children.Add(btns);
            row.Child = sp; conflictsPanel.Children.Add(row);
        }
        if (state.SyncResolvedConflictsLog.Count > 0)
            conflictsPanel.Children.Add(Ui.Text(string.Join("\n", state.SyncResolvedConflictsLog.Take(5)), 10.5, "Brush.TextMuted", wrap: true, margin: new Thickness(0, 4, 0, 0)));

        heldPanel.Children.Clear();
        if (state.SyncHeldTombstones.Count > 0)
        {
            heldPanel.Children.Add(Ui.Text(T($"Приостановлено массовое удаление: {state.SyncHeldTombstones.Count} записей ({string.Join(", ", state.SyncHeldTombstones.Select(t => t.Cat).Distinct())}). Ничего не удалено без вашего подтверждения.",
                $"Mass deletion is on hold: {state.SyncHeldTombstones.Count} records ({string.Join(", ", state.SyncHeldTombstones.Select(t => t.Cat).Distinct())}). Nothing was deleted without your confirmation."), 11.5, "Brush.Warning", wrap: true));
            var hb = new WrapPanel { Margin = new Thickness(0, 6, 0, 0) };
            hb.Children.Add(Ui.Button(T("Подтвердить удаление", "Confirm deletion"), "Icon.NavCheck", () => { rt?.AcceptHeldDeletions(); Refresh(); }, small: true));
            hb.Children.Add(Ui.Button(T("Отклонить (оставить локальные данные)", "Reject (keep local data)"), "Icon.TabClose", () => { shell.State.SyncHeldTombstones.Clear(); shell.SaveState(); Refresh(); }, small: true));
            heldPanel.Children.Add(hb);
        }

        // history
        historyPanel.Children.Clear();
        historyPanel.Children.Add(Ui.Text(T("История операций синхронизации", "Sync operation history"), 13.5, "Brush.Text", FontWeights.SemiBold));
        var hist = state.SyncHistory.Take(30).ToList();
        if (hist.Count == 0) historyPanel.Children.Add(Ui.Text(T("Операций пока не было.", "No operations yet."), 11.5, "Brush.TextMuted", margin: new Thickness(0, 6, 0, 0)));
        foreach (var h in hist)
        {
            string status = h.Status == "error" ? "✖" : h.Status == "attention" ? "!" : "✔";
            historyPanel.Children.Add(Ui.Text($"{status} {DateTimeOffset.FromUnixTimeMilliseconds(h.Time).LocalDateTime:dd.MM HH:mm} · {h.DeviceName} · {h.Direction}{(h.Transport.Length > 0 ? " · " + h.Transport.ToUpperInvariant() : "")} · {h.Summary}", 11, "Brush.TextSecondary", wrap: true, margin: new Thickness(0, 5, 0, 0)));
        }

        // security
        string idText = rt is null ? T("недоступно", "unavailable") : $"{rt.Identity.DeviceId} · {V2Crypto.DisplayFingerprint(rt.Identity.Fingerprint)}";
        securityInfo.Text = T("Идентификатор устройства (E2EE v2): ", "Device identity (E2EE v2): ") + idText + "\n" +
            T("Алгоритмы: ECDSA P-256 (подпись), ECDH P-256 + HKDF-SHA256 (ключи), AES-256-GCM (шифрование), TLS 1.2/1.3 с проверкой сертификатов и привязкой ключа устройства для LAN. Закрытые ключи защищены Windows DPAPI (CurrentUser). Ключи синхронизации и удалённого управления разделены. Протокол v1 по умолчанию отклоняется.",
              "Algorithms: ECDSA P-256 (signatures), ECDH P-256 + HKDF-SHA256 (keys), AES-256-GCM (encryption), TLS 1.2/1.3 with certificate validation and device-key pinning for LAN. Private keys are protected by Windows DPAPI (CurrentUser). Sync and remote-control keys are separated. Protocol v1 is rejected by default.");
    }

    static string Preview(Sync2Item? item, Func<string, string, string> t)
    {
        if (item is null) return "";
        string who = item.Deleted ? t("удалено", "deleted") : item.Cat == "secrets" ? t("изменённый секрет", "changed secret") : item.Data.Length > 120 ? item.Data[..120] + "…" : item.Data;
        return $"  {(item.UpdatedBy.Length >= 6 ? item.UpdatedBy[..6] : item.UpdatedBy)} @ {DateTimeOffset.FromUnixTimeMilliseconds(item.UpdatedAt).LocalDateTime:dd.MM HH:mm:ss}: {who}";
    }

    // ---------- server actions ----------
    void CommitRelayUrl()
    {
        string url = relayUrlBox.Text.Trim();
        if (url == (shell.State.RelayUrl ?? "")) return;
        shell.State.RelayUrl = url;
        shell.SaveState();
        rt?.ReloadRelaySettings();
    }

    async Task CheckServerAsync()
    {
        if (rt is null) return;
        CommitRelayUrl();
        string url = modeCombo.SelectedIndex switch { 1 => RelayApi.OfficialCloudUrl, _ => relayUrlBox.Text.Trim() };
        if (modeCombo.SelectedIndex == 3) url = !string.IsNullOrWhiteSpace(relayUrlBox.Text) ? relayUrlBox.Text.Trim() : (shell.State.AllowCloudInAuto ? RelayApi.OfficialCloudUrl : "");
        if (string.IsNullOrEmpty(url)) { serverStatus.Text = T("Укажите HTTPS-адрес Relay", "Enter the Relay HTTPS URL"); return; }
        serverStatus.Text = T("Проверка…", "Checking…");
        var (ok, message) = await rt.CheckServerAsync(url);
        serverStatus.Text = ok ? T("Сервер доступен · версия ", "Server is reachable · version ") + message + " · " + url : T("Сервер недоступен: ", "Server is unreachable: ") + SyncText.Error(message, russian);
    }

    async Task RelayLoginAsync()
    {
        if (rt is null) return;
        CommitRelayUrl();
        authStatus.Text = T("Вход…", "Signing in…");
        RelayLoginResult result;
        if (mfaTicket.Length > 0) { result = await rt.RelayLoginAsync(userBox.Text, "", mfaTicket, mfaBox.Text.Trim()); }
        else { result = await rt.RelayLoginAsync(userBox.Text, passBox.Password); if (!result.MfaRequired) passBox.Password = ""; }
        if (result.MfaRequired) { mfaTicket = result.Ticket; Refresh(); return; }
        mfaTicket = ""; mfaBox.Text = "";
        if (result.Ok) { authStatus.Text = T("Вход выполнен, устройство зарегистрировано на Relay.", "Signed in, device registered on the Relay."); Refresh(); }
        else { authStatus.Text = T("Ошибка входа: ", "Sign-in error: ") + SyncText.Error(result.Error, russian); }
    }

    async Task RelayRegisterAsync()
    {
        if (rt is null) return;
        CommitRelayUrl();
        if (passBox.Password.Length < 8) { authStatus.Text = T("Пароль должен быть не короче 8 символов", "Password must be at least 8 characters"); return; }
        authStatus.Text = T("Регистрация…", "Registering…");
        var reg = await rt.RelayRegisterAsync(userBox.Text, passBox.Password, inviteBox.Text.Trim());
        if (!reg.Ok) { authStatus.Text = T("Ошибка регистрации: ", "Registration error: ") + SyncText.Error(reg.Error, russian); return; }
        await RelayLoginAsync();
    }

    async Task LoadDirectoryAsync()
    {
        if (rt is null) return;
        CommitRelayUrl();
        directoryPanel.Children.Clear();
        var (ok, error, devices) = await rt.RelayDirectoryAsync();
        if (!ok) { directoryPanel.Children.Add(Ui.Text(T("Не удалось получить список: ", "Cannot load directory: ") + SyncText.Error(error, russian), 11.5, "Brush.Danger", wrap: true)); return; }
        var others = devices.Where(d => d.DeviceKeyId != rt.Identity.DeviceId).ToList();
        directoryPanel.Children.Add(Ui.Text(T("Устройства вашей учётной записи на Relay. «Доверять» добавляет устройство для синхронизации через Relay после проверки отпечатка; удалённое управление по-прежнему нужно разрешить отдельно на управляемом устройстве.",
            "Devices of your Relay account. \"Trust\" adds a sync peer via Relay after fingerprint verification; remote control still has to be allowed separately on the managed device."), 11, "Brush.TextMuted", wrap: true, margin: new Thickness(0, 0, 0, 6)));
        if (others.Count == 0) directoryPanel.Children.Add(Ui.Text(T("Других устройств на Relay нет. Войдите в ту же учётную запись на втором устройстве.", "No other devices on the Relay. Sign in to the same account on the second device."), 11.5, "Brush.TextMuted", wrap: true));
        foreach (var d in others)
        {
            var entry = d;
            string fp = V2Crypto.Fingerprint(entry.DeviceKeyId, entry.SignPub, entry.KexPub);
            var row = new WrapPanel { Margin = new Thickness(0, 0, 0, 6) };
            row.Children.Add(Ui.Text($"{entry.Name} · {entry.Platform} · {entry.AppVersion} · {V2Crypto.DisplayFingerprint(fp)}", 11.5, "Brush.TextSecondary", wrap: true));
            bool already = shell.State.SyncDevices.Any(x => x.Id == entry.DeviceKeyId && x.SignPub == entry.SignPub && x.KexPub == entry.KexPub);
            if (already) row.Children.Add(Ui.Badge(T("уже доверенное", "trusted")));
            else row.Children.Add(Ui.Button(T("Доверять…", "Trust…"), "Icon.NavShield", () =>
            {
                if (!shell.Confirm(T("Подтверждение отпечатка", "Fingerprint confirmation"),
                    T($"Добавить устройство «{entry.Name}» ({entry.Platform})?\n\nОтпечаток ключей: {V2Crypto.DisplayFingerprint(fp)}\n\nУбедитесь, что отпечаток совпадает с отпечатком на экране устройства (раздел «Устройства»). Подключение к Relay не гарантирует подлинность ключей — только сверка отпечатка.",
                      $"Add device \"{entry.Name}\" ({entry.Platform})?\n\nKey fingerprint: {V2Crypto.DisplayFingerprint(fp)}\n\nMake sure it matches the fingerprint shown on that device (Devices section). The Relay does not vouch for key authenticity — only the fingerprint comparison does."),
                    T("Отпечаток совпадает", "Fingerprint matches")))
                    return;
                try { rt.AddRelayPeer(entry); Refresh(); }
                catch (V2Exception e) { shell.Alert(T("Ошибка", "Error"), SyncText.Error(e.Code, russian)); }
            }, small: true));
            directoryPanel.Children.Add(row);
        }
    }

    async Task SyncAllAsync()
    {
        var devices = shell.State.SyncDevices.Where(d => d.HasV2Keys).ToList();
        if (devices.Count == 0) { shell.Notify(T("Синхронизация", "Sync"), T("Нет доверенных устройств v2", "No trusted v2 devices")); return; }
        int ok = 0, fail = 0; string lastError = "";
        foreach (var d in devices)
        {
            try { var entry = await shell.SyncDeviceAsync(d, false); if (entry.Status == "error") { fail++; lastError = entry.Summary; } else ok++; }
            catch (Exception e) { fail++; lastError = e.Message; }
        }
        shell.Notify(T("Синхронизация завершена", "Sync finished"), T($"Успешно: {ok}, ошибок: {fail}", $"Succeeded: {ok}, failed: {fail}") + (lastError.Length > 0 ? " · " + SyncText.Error(lastError, russian) : ""));
    }

    public void Dispose()
    {
        disposed = true;
        if (rt is not null) { rt.Changed -= OnChanged; rt.RelayStateChanged -= OnChanged; }
    }
}
