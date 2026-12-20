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
    readonly TextBox relayUrlBox = new(), userBox = new(), regUserBox = new(), inviteBox = new(), mfaBox = new(), passPlainBox = new(), regPassPlainBox = new();
    readonly PasswordBox passBox = new(), regPassBox = new();
    readonly StackPanel loginPanel = new(), registerPanel = new(), accountPanel = new(), authHost = new(), mfaField = new();
    readonly Border accountCard = new();
    readonly TextBlock accountTitle = new(), accountMeta = new();
    string authPanel = "login";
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
        root.Margin = new Thickness(16, 14, 16, 18);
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
        var relayUrlField = new StackPanel { Margin = new Thickness(0, 0, 10, 8), HorizontalAlignment = HorizontalAlignment.Left };
        relayUrlField.Children.Add(Ui.Text(T("HTTPS-адрес сервера", "Server HTTPS URL"), 11, "Brush.TextSecondary", FontWeights.SemiBold, margin: new Thickness(0, 0, 0, 4)));
        relayUrlBox.Width = 320; relayUrlBox.HorizontalAlignment = HorizontalAlignment.Left; relayUrlBox.ToolTip = T("Полный HTTPS-адрес Relay, например https://relay.example.com:24443", "Full Relay HTTPS URL, e.g. https://relay.example.com:24443");
        relayUrlBox.Tag = "https://relay.example.com:24443";
        relayUrlBox.Text = state.RelayUrl ?? "";
        AutomationProperties.SetAutomationId(relayUrlBox, "SyncRelayUrl");
        relayUrlBox.LostFocus += (_, _) => { CommitRelayUrl(); Refresh(); };
        relayUrlField.Children.Add(relayUrlBox);
        relayUrlField.Children.Add(Ui.Text(T("Пример: https://relay.example.com:24443", "Example: https://relay.example.com:24443"), 10.5, "Brush.TextMuted", margin: new Thickness(0, 3, 0, 0)));
        relayPanel.Children.Add(relayUrlField);
        var relayUrlRow = new WrapPanel();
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
            var allowCloud = new CheckBox { Content = T("Разрешить в AUTO переход на официальный FluxShell Cloud при недоступности LAN", "Allow AUTO to fall back to official FluxShell Cloud when LAN is unavailable"), IsChecked = state.AllowCloudInAuto, Foreground = (Brush)FindResource("Brush.TextSecondary"), FontSize = 11.5, Margin = new Thickness(0, 4, 0, 6) };
            AutomationProperties.SetAutomationId(allowCloud, "SyncAllowCloudInAuto");
            allowCloud.Checked += (_, _) => { if (!state.AllowCloudInAuto) { state.AllowCloudInAuto = true; shell.SaveState(); } };
            allowCloud.Unchecked += (_, _) => { if (state.AllowCloudInAuto) { state.AllowCloudInAuto = false; shell.SaveState(); } };
            autoRow.Children.Add(allowCloud);
            relayPanel.Children.Add(autoRow);
        }

        // ----- Relay account: separate login / registration / compact account card -----
        authHost.Margin = new Thickness(0, 8, 0, 0);
        // Login panel
        loginPanel.Children.Add(Ui.Text(T("Вход в учётную запись Relay", "Relay account sign-in"), 12, "Brush.Text", FontWeights.SemiBold, margin: new Thickness(0, 0, 0, 6)));
        var loginRow = new WrapPanel();
        userBox.Width = 170; userBox.ToolTip = T("Логин учётной записи Relay", "Relay account username"); AutomationProperties.SetAutomationId(userBox, "RelayUser");
        if (string.IsNullOrEmpty(userBox.Text)) userBox.Text = state.RelayUsername ?? "";
        loginRow.Children.Add(LabeledField(T("Логин", "Username"), userBox, T("Например: user", "e.g. user")));
        loginRow.Children.Add(LabeledField(T("Пароль", "Password"), PasswordInput(passBox, passPlainBox), T("Символы скрыты, нажмите «Показать»", "Hidden, press Show to reveal")));
        loginPanel.Children.Add(loginRow);
        mfaBox.Width = 110; mfaBox.ToolTip = T("Код MFA (6 цифр)", "MFA code (6 digits)"); AutomationProperties.SetAutomationId(mfaBox, "RelayMfa");
        mfaField.Children.Add(LabeledField(T("Код MFA", "MFA code"), mfaBox, T("6 цифр из приложения-аутентификатора", "6 digits from your authenticator app")));
        mfaField.Visibility = Visibility.Collapsed;
        loginPanel.Children.Add(mfaField);
        var loginActions = new WrapPanel { Margin = new Thickness(0, 2, 0, 0) };
        loginActions.Children.Add(Ui.Button(T("Войти", "Sign in"), "Icon.NavShield", async () => await RelayLoginAsync(), primary: true, small: true));
        var switchToRegister = Ui.Button(T("Регистрация", "Register"), "Icon.NavPlus", () => { authPanel = "register"; authStatus.Text = ""; Refresh(); }, small: true);
        switchToRegister.Margin = new Thickness(8, 0, 0, 0); loginActions.Children.Add(switchToRegister);
        loginPanel.Children.Add(loginActions);
        // Registration panel
        registerPanel.Children.Add(Ui.Text(T("Регистрация на Relay", "Relay registration"), 12, "Brush.Text", FontWeights.SemiBold, margin: new Thickness(0, 0, 0, 6)));
        var regRow = new WrapPanel();
        regUserBox.Width = 170; regUserBox.ToolTip = T("Логин для новой учётной записи", "Username for the new account"); AutomationProperties.SetAutomationId(regUserBox, "RelayRegUser");
        regRow.Children.Add(LabeledField(T("Логин", "Username"), regUserBox, T("3–32 символа: буквы, цифры, _ . -", "3–32 chars: letters, digits, _ . -")));
        regPassBox.Width = 160; regPassBox.ToolTip = T("Пароль (минимум 8 символов)", "Password (min 8 characters)"); AutomationProperties.SetAutomationId(regPassBox, "RelayRegPassword");
        regRow.Children.Add(LabeledField(T("Пароль", "Password"), PasswordInput(regPassBox, regPassPlainBox), T("Минимум 8 символов", "At least 8 characters")));
        inviteBox.Width = 160; inviteBox.ToolTip = T("Код приглашения (если регистрация по приглашениям)", "Invite code (if registration is invite-only)"); AutomationProperties.SetAutomationId(inviteBox, "RelayInvite");
        regRow.Children.Add(LabeledField(T("Код приглашения", "Invite code"), inviteBox, T("Нужен только при закрытой регистрации", "Only needed with invite-only servers")));
        registerPanel.Children.Add(regRow);
        var regActions = new WrapPanel { Margin = new Thickness(0, 2, 0, 0) };
        regActions.Children.Add(Ui.Button(T("Зарегистрироваться", "Create account"), "Icon.NavPlus", async () => await RelayRegisterAsync(), primary: true, small: true));
        var switchToLogin = Ui.Button(T("У меня есть аккаунт", "I already have an account"), "Icon.NavShield", () => { authPanel = "login"; authStatus.Text = ""; Refresh(); }, small: true);
        switchToLogin.Margin = new Thickness(8, 0, 0, 0); regActions.Children.Add(switchToLogin);
        registerPanel.Children.Add(regActions);
        // Compact account card after sign-in
        accountTitle.FontSize = 12.5; accountTitle.FontWeight = FontWeights.SemiBold; accountTitle.Foreground = (Brush)FindResource("Brush.Text");
        accountMeta.FontSize = 11.5; accountMeta.Foreground = (Brush)FindResource("Brush.TextSecondary"); accountMeta.TextWrapping = TextWrapping.Wrap; accountMeta.Margin = new Thickness(0, 3, 0, 8);
        var accountActions = new WrapPanel();
        accountActions.Children.Add(Ui.Button(T("Устройства Relay", "Relay devices"), "Icon.NavGlobe", async () => await LoadDirectoryAsync(), small: true));
        var signOutButton = Ui.Button(T("Выйти", "Sign out"), "Icon.TabClose", async () => { await (rt?.RelaySignOutAsync() ?? Task.CompletedTask); passBox.Password = ""; passPlainBox.Text = ""; regPassBox.Password = ""; regPassPlainBox.Text = ""; mfaTicket = ""; directoryPanel.Children.Clear(); authPanel = "login"; Refresh(); }, small: true);
        signOutButton.Margin = new Thickness(8, 0, 0, 0); accountActions.Children.Add(signOutButton);
        accountPanel.Children.Add(accountTitle); accountPanel.Children.Add(accountMeta); accountPanel.Children.Add(accountActions);
        accountCard.Background = (Brush)FindResource("Brush.SurfaceAlt"); accountCard.BorderBrush = (Brush)FindResource("Brush.Border"); accountCard.BorderThickness = new Thickness(1); accountCard.CornerRadius = new CornerRadius(10); accountCard.Padding = new Thickness(12, 10, 12, 10); accountCard.Child = accountPanel; accountCard.Margin = new Thickness(0, 0, 0, 6);
        authHost.Children.Add(loginPanel); authHost.Children.Add(registerPanel); authHost.Children.Add(accountCard);
        relayPanel.Children.Add(authHost);
        authStatus.FontSize = 11.5; authStatus.Foreground = (Brush)FindResource("Brush.TextMuted"); authStatus.TextWrapping = TextWrapping.Wrap; authStatus.Margin = new Thickness(0, 0, 0, 4);
        relayPanel.Children.Add(authStatus);
        directoryPanel.Margin = new Thickness(0, 4, 0, 0);
        relayPanel.Children.Add(directoryPanel);
        server.Children.Add(relayPanel);
        serverStatus.FontSize = 11.5; serverStatus.Foreground = (Brush)FindResource("Brush.Emerald"); serverStatus.TextWrapping = TextWrapping.Wrap; serverStatus.Margin = new Thickness(0, 8, 0, 6);
        server.Children.Add(serverStatus);
        server.Children.Add(Ui.Button(T("Как пользоваться синхронизацией", "How to use sync"), "Icon.NavBook", () => shell.OpenHelp("sync-manage"), small: true));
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

    StackPanel LabeledField(string label, FrameworkElement input, string hint = "")
    {
        var panel = new StackPanel { Margin = new Thickness(0, 0, 12, 8), HorizontalAlignment = HorizontalAlignment.Left };
        panel.Children.Add(Ui.Text(label, 11, "Brush.TextSecondary", FontWeights.SemiBold, margin: new Thickness(0, 0, 0, 4)));
        panel.Children.Add(input);
        if (!string.IsNullOrEmpty(hint)) panel.Children.Add(Ui.Text(hint, 10.5, "Brush.TextMuted", wrap: true, margin: new Thickness(0, 3, 0, 0)));
        return panel;
    }

    FrameworkElement PasswordInput(PasswordBox secret, TextBox plain)
    {
        plain.Visibility = Visibility.Collapsed;
        var grid = new Grid { Width = 170 };
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        secret.Margin = new Thickness(0); plain.Margin = new Thickness(0);
        grid.Children.Add(secret); grid.Children.Add(plain);
        var toggle = new Button { Content = T("Показать", "Show"), Style = (Style)FindResource("Button.Small"), Margin = new Thickness(6, 0, 0, 0), Padding = new Thickness(8, 3, 8, 3), MinWidth = 0, VerticalAlignment = VerticalAlignment.Center };
        Grid.SetColumn(toggle, 1);
        toggle.Click += (_, _) =>
        {
            if (secret.Visibility == Visibility.Visible)
            {
                plain.Text = secret.Password; secret.Visibility = Visibility.Collapsed; plain.Visibility = Visibility.Visible;
                toggle.Content = T("Скрыть", "Hide"); plain.Focus(); plain.CaretIndex = plain.Text.Length;
            }
            else
            {
                secret.Password = plain.Text; plain.Visibility = Visibility.Collapsed; secret.Visibility = Visibility.Visible;
                toggle.Content = T("Показать", "Show"); secret.Focus();
            }
        };
        grid.Children.Add(toggle);
        return grid;
    }

    static string PasswordValue(PasswordBox secret, TextBox plain) => secret.Visibility == Visibility.Visible ? secret.Password : plain.Text;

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
            if (!userBox.IsKeyboardFocusWithin && string.IsNullOrEmpty(userBox.Text)) userBox.Text = state.RelayUsername ?? "";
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
            serverStatus.Text = T("Режим LAN: прямое подключение без Relay и регистрации.", "LAN mode: direct connection without Relay or accounts.");
            authStatus.Text = ""; loginPanel.Visibility = Visibility.Collapsed; registerPanel.Visibility = Visibility.Collapsed; accountPanel.Visibility = Visibility.Collapsed;
        }
        else
        {
            serverStatus.Text = string.IsNullOrEmpty(url) ? T("Укажите HTTPS-адрес сервера", "Enter the server HTTPS URL") : T("Сервер: ", "Server: ") + url;
            bool showAccount = signedIn;
            loginPanel.Visibility = !showAccount && authPanel == "login" ? Visibility.Visible : Visibility.Collapsed;
            registerPanel.Visibility = !showAccount && authPanel == "register" ? Visibility.Visible : Visibility.Collapsed;
            accountCard.Visibility = showAccount ? Visibility.Visible : Visibility.Collapsed;
            accountPanel.Visibility = Visibility.Visible;
            if (showAccount)
            {
                accountTitle.Text = T("Выполнен вход: ", "Signed in: ") + state.RelayUsername;
                accountMeta.Text = T($"Устройство Relay: {state.RelayDeviceId[..Math.Min(8, state.RelayDeviceId.Length)]}…  ·  канал: {relayState}", $"Relay device: {state.RelayDeviceId[..Math.Min(8, state.RelayDeviceId.Length)]}…  ·  channel: {relayState}")
                    + (official ? T("  ·  официальный FluxShell Cloud", "  ·  official FluxShell Cloud") : "") + T("  ·  Official cloud: ", "  ·  Official cloud: ") + officialText;
            }
            authStatus.Text = mfaTicket.Length > 0 ? T("Введите 6-значный код MFA и нажмите «Войти».", "Enter the 6-digit MFA code and press Sign in.") : authStatus.Text;
            if (mfaTicket.Length == 0 && !string.IsNullOrEmpty(authStatus.Text) && authStatus.Text.StartsWith("Введите 6-значный")) authStatus.Text = "";
        }
        mfaField.Visibility = mfaTicket.Length > 0 ? Visibility.Visible : Visibility.Collapsed;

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
        else { result = await rt.RelayLoginAsync(userBox.Text, PasswordValue(passBox, passPlainBox)); if (!result.MfaRequired) { passBox.Password = ""; passPlainBox.Text = ""; } }
        if (result.MfaRequired) { mfaTicket = result.Ticket; authStatus.Text = T("Введите 6-значный код MFA и нажмите «Войти».", "Enter the 6-digit MFA code and press Sign in."); Refresh(); return; }
        mfaTicket = ""; mfaBox.Text = "";
        if (result.Ok) { authStatus.Text = T("Вход выполнен, устройство зарегистрировано на Relay.", "Signed in, device registered on the Relay."); authPanel = "login"; Refresh(); }
        else { authStatus.Text = T("Ошибка входа: ", "Sign-in error: ") + SyncText.Error(result.Error, russian); }
    }

    async Task RelayRegisterAsync()
    {
        if (rt is null) return;
        CommitRelayUrl();
        string regPass = PasswordValue(regPassBox, regPassPlainBox);
        if (regPass.Length < 8) { authStatus.Text = T("Пароль должен быть не короче 8 символов", "Password must be at least 8 characters"); return; }
        authStatus.Text = T("Регистрация…", "Registering…");
        var reg = await rt.RelayRegisterAsync(regUserBox.Text.Trim(), regPass, inviteBox.Text.Trim());
        if (!reg.Ok) { authStatus.Text = T("Ошибка регистрации: ", "Registration error: ") + SyncText.Error(reg.Error, russian); return; }
        userBox.Text = regUserBox.Text.Trim(); passBox.Password = regPass; if (passPlainBox.Visibility == Visibility.Visible) passPlainBox.Text = regPass; regPassBox.Password = ""; regPassPlainBox.Text = "";
        authPanel = "login"; authStatus.Text = T("Аккаунт создан — войдите.", "Account created — sign in.");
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
