using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using FluxShell.Desktop.Controls;
using FluxShell.Desktop.Services;

namespace FluxShell.Desktop.Views;

internal static class SyncText
{
    internal static string Error(string code, bool russian)
    {
        string key = code.Split(',')[0].Split(':')[0];
        return key switch
        {
            "invalid_code" => russian ? "Неверный или просроченный код привязки" : "Wrong or expired pairing code",
            "code_expired" => russian ? "Срок действия кода истёк" : "Pairing code expired",
            "too_many_attempts" => russian ? "Слишком много попыток — код заменён" : "Too many attempts — code rotated",
            "fingerprint_mismatch" => russian ? "Отпечаток устройства не совпадает" : "Device fingerprint mismatch",
            "sas_mismatch" => russian ? "Код SAS не совпадает — привязка отклонена" : "SAS mismatch — pairing rejected",
            "awaiting_local_confirmation" => russian ? "На втором устройстве привязка ещё не подтверждена" : "Pairing has not been confirmed on the other device yet",
            "device_id_conflict" => russian ? "Устройство с таким ID уже известно с другими ключами. Сначала удалите его." : "A device with this ID already exists with different keys. Remove it first.",
            "lan_unreachable" => russian ? "Устройство недоступно в локальной сети" : "Device is unreachable on the LAN",
            "timeout" => russian ? "Превышено время ожидания" : "Timed out",
            "pin_mismatch" => russian ? "Ключ TLS-сертификата не совпадает с доверенным ключом устройства" : "TLS certificate binding does not match the trusted device key",
            "tls_failed" => russian ? "Ошибка защищённого соединения TLS" : "TLS handshake failed",
            "replayed" => russian ? "Повторно доставленное сообщение отклонено" : "Replayed message rejected",
            "bad_signature" => russian ? "Подпись сообщения недействительна" : "Message signature is invalid",
            "untrusted_device" => russian ? "Устройство не является доверенным" : "Device is not trusted",
            "cloud_not_configured" => russian ? "Официальный FluxShell Cloud не настроен в этой сборке" : "Official FluxShell Cloud is not configured in this build",
            "cloud_not_allowed_in_auto" => russian ? "Переход на официальный сервер в режиме AUTO запрещён без согласия" : "Switching to official cloud in AUTO requires explicit consent",
            "relay_not_configured" => russian ? "Сервер подключения не настроен" : "Relay server is not configured",
            "relay_offline" => russian ? "Нет соединения с Relay" : "Relay is offline",
            "auth_failed" or "auth_required" => russian ? "Relay отклонил авторизацию устройства — войдите заново" : "Relay rejected device authorization — sign in again",
            "relay_timeout" => russian ? "Relay не ответил вовремя" : "Relay timed out",
            "peer_not_registered_on_relay" => russian ? "Устройство не зарегистрировано на Relay под этой учётной записью" : "Device is not registered on the Relay under this account",
            "relay_not_configured " => russian ? "Relay не настроен" : "Relay not configured",
            "lan_not_configured" => russian ? "Для устройства не указан LAN-адрес" : "No LAN address is known for this device",
            "remote_confirmation_timeout" => russian ? "Второе устройство не подтвердило привязку вовремя. Повторите попытку и нажмите «Подтвердить» на втором устройстве." : "The second device did not confirm pairing in time. Try again and press Approve on the second device.",
            "no_pending_request" => russian ? "Запрос отклонён или устарел на втором устройстве. Создайте новый одноразовый код и повторите." : "The request was rejected or expired on the second device. Create a new one-time code and try again.",
            "pair_mismatch" => russian ? "Идентификатор запроса привязки не совпадает. Создайте новый код и повторите." : "Pairing request id mismatch. Create a new code and try again.",
            "cancelled" => russian ? "Привязка отменена" : "Pairing cancelled",
            "pair_failed" or "pair_confirm_failed" or "bad_stage" or "bad_ack" or "bad_ack_signature" or "bad_request" or "bad_public_key" or "bad_device_id" or "unsupported_version" => russian ? "Второе устройство отклонило запрос привязки (несовместимый или повреждённый ответ)" : "The second device rejected the pairing request (incompatible or malformed response)",
            "bad_code" => russian ? "Одноразовый код должен состоять из 6 цифр" : "The one-time code must contain 6 digits",
            "unknown_operation" => russian ? "Компьютер не принял запрос Remote (несовпадение порта или версии компонентов). Нужен FluxShell Desktop 0.1.0-alpha.8.2+ и порт Remote 47824." : "The computer rejected the Remote request (port or component version mismatch). FluxShell Desktop 0.1.0-alpha.8.2+ and Remote port 47824 are required.",
            "no_categories" => russian ? "Не выбрано ни одной категории синхронизации" : "No sync categories selected",
            "sync_busy" => russian ? "Синхронизация уже выполняется" : "Sync is already running",
            "legacy_v1_requires_repair" => russian ? "Устройство использует устаревший протокол v1 — перепривяжите его" : "Device uses legacy v1 — re-pair it",
            "network_error" => russian ? "Сетевая ошибка" : "Network error",
            "https_required" => russian ? "Требуется HTTPS-адрес" : "HTTPS URL required",
            "bad_url" => russian ? "Некорректный адрес сервера" : "Invalid server URL",
            "invalid_credentials" => russian ? "Неверный логин или пароль" : "Invalid username or password",
            "locked" => russian ? "Слишком много попыток. Повторите позже." : "Too many attempts. Try again later.",
            "invalid_mfa_code" => russian ? "Неверный код MFA" : "Invalid MFA code",
            "mfa_expired" => russian ? "Сессия входа истекла — войдите снова" : "Login session expired — sign in again",
            "registration_closed" => russian ? "Регистрация на сервере закрыта" : "Registration is closed on this server",
            "invite_required" => russian ? "Требуется код приглашения" : "An invite code is required",
            "username_taken" => russian ? "Имя пользователя уже занято" : "Username is already taken",
            "weak_password" => russian ? "Пароль слишком короткий (минимум 8 символов)" : "Password is too short (minimum 8 characters)",
            "bad_username" => russian ? "Недопустимое имя пользователя (3–32: буквы, цифры, _ . -)" : "Invalid username (3–32: letters, digits, _ . -)",
            "device_limit" => russian ? "Достигнут лимит устройств на сервере" : "Device limit reached on the server",
            "unauthorized" or "not_signed_in" => russian ? "Требуется вход в учётную запись Relay" : "Relay account sign-in required",
            "cannot_disable_self" or "forbidden" => russian ? "Операция запрещена" : "Operation is forbidden",
            "too_many_connections" => russian ? "Превышен лимит соединений" : "Connection limit exceeded",
            "quota_exceeded" => russian ? "Исчерпан суточный лимит трафика" : "Daily traffic quota exceeded",
            _ => code
        };
    }
}

internal sealed class DevicesView : UserControl, IDisposable
{
    readonly MainWindow shell;
    readonly bool russian;
    readonly SyncV2Runtime? rt;
    readonly StackPanel pendingPanel = new();
    readonly StackPanel devicesPanel = new();
    readonly StackPanel historyPanel = new();
    readonly Border pendingCard = Ui.Card(null, 16, new Thickness(0, 0, 0, 12));
    readonly Border addDeviceCard = Ui.Card(null, 16, new Thickness(0, 0, 0, 12));
    readonly StackPanel qrMethodPanel = new(), manualMethodPanel = new();
    readonly ComboBox pairMethodCombo = new();
    readonly TextBox qrLinkBox = new();
    bool addPanelOpen;
    readonly TextBlock localInfo = new(), localFingerprint = new(), pairCodeText = new(), pairExpiryText = new(), pairStatus = new(), relayBadge = new();
    readonly Image qrImage = new() { Width = 190, Height = 190, Stretch = Stretch.Uniform };
    readonly TextBox hostBox = new(), portBox = new(), codeBox = new(), fingerprintBox = new();
    bool disposed;
    string? lastQrPayload;

    string T(string ru, string en) => russian ? ru : en;

    public DevicesView(MainWindow shell)
    {
        this.shell = shell; russian = shell.State.Russian; rt = shell.SyncV2;
        Background = Brushes.Transparent;
        Foreground = (Brush)FindResource("Brush.Text");
        FontFamily = new FontFamily("Segoe UI Variable Text, Segoe UI");
        var scroll = new ScrollViewer { VerticalScrollBarVisibility = ScrollBarVisibility.Auto, HorizontalScrollBarVisibility = ScrollBarVisibility.Disabled, Focusable = false };
        var root = new StackPanel { Margin = new Thickness(16, 14, 16, 18) };

        // ---- local device + pairing ----
        var localCard = Ui.Card(null, 16, new Thickness(0, 0, 0, 10));
        var grid = new Grid();
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        var left = new StackPanel { Margin = new Thickness(0, 0, 16, 0) };
        left.Children.Add(Ui.Text(T("Это устройство", "This device"), 13.5, "Brush.Text", FontWeights.SemiBold));
        localInfo.FontSize = 12.5; localInfo.FontWeight = FontWeights.Medium; localInfo.TextWrapping = TextWrapping.Wrap;
        localInfo.Margin = new Thickness(0, 6, 0, 0);
        left.Children.Add(localInfo);
        localFingerprint.FontSize = 10.5; localFingerprint.Foreground = (Brush)FindResource("Brush.TextMuted");
        localFingerprint.FontFamily = new FontFamily("Cascadia Mono, Consolas"); localFingerprint.TextWrapping = TextWrapping.Wrap; localFingerprint.Margin = new Thickness(0, 6, 0, 0);
        left.Children.Add(localFingerprint);
        left.Children.Add(Ui.Text(T("ОДНОРАЗОВЫЙ КОД ПРИВЯЗКИ (действует 5 минут, одноразовый) — сообщите его второму устройству или покажите QR-код", "ONE-TIME PAIRING CODE (valid 5 minutes, single use) — give it to the second device or show the QR code"), 10, "Brush.TextMuted", wrap: true, margin: new Thickness(0, 12, 0, 0)));
        var codeRow = new WrapPanel { Margin = new Thickness(0, 4, 0, 0) };
        pairCodeText.FontSize = 26; pairCodeText.FontWeight = FontWeights.SemiBold; pairCodeText.Foreground = (Brush)FindResource("Brush.Emerald");
        pairCodeText.FontFamily = new FontFamily("Cascadia Mono, Consolas"); pairCodeText.Margin = new Thickness(0, 0, 12, 0);
        AutomationProperties.SetAutomationId(pairCodeText, "SyncPairingCodeText");
        codeRow.Children.Add(pairCodeText);
        pairExpiryText.FontSize = 11; pairExpiryText.Foreground = (Brush)FindResource("Brush.TextMuted"); pairExpiryText.VerticalAlignment = VerticalAlignment.Center;
        codeRow.Children.Add(pairExpiryText);
        left.Children.Add(codeRow);
        var pairButtons = new WrapPanel { Margin = new Thickness(0, 10, 0, 0) };
        pairButtons.Children.Add(Ui.Button(T("Добавить устройство", "Add device"), "Icon.NavPlus", () =>
        {
            addPanelOpen = !addPanelOpen;
            addDeviceCard.Visibility = addPanelOpen ? Visibility.Visible : Visibility.Collapsed;
            if (addPanelOpen) { pairStatus.Text = ""; UpdatePairMethod(); addDeviceCard.BringIntoView(); }
        }, primary: true));
        pairButtons.Children.Add(Ui.Button(T("Новый код", "New code"), "Icon.NavRefresh", () => { rt?.RotatePairingCode(); RefreshAll(); }, small: true));
        pairButtons.Children.Add(Ui.Button(T("Копировать QR-ссылку", "Copy QR link"), "Icon.NavFolder", () =>
        {
            try { if (lastQrPayload is not null) Clipboard.SetText(lastQrPayload); pairStatus.Text = T("QR-ссылка скопирована", "QR link copied"); } catch { }
        }, small: true));
        pairButtons.Children.Add(Ui.Button(T("Копировать отпечаток", "Copy fingerprint"), "Icon.NavKey", () =>
        {
            try { if (rt is not null) { Clipboard.SetText(V2Crypto.DisplayFingerprint(rt.Identity.Fingerprint)); pairStatus.Text = T("Отпечаток скопирован", "Fingerprint copied"); } } catch { }
        }, small: true));
        left.Children.Add(pairButtons);
        grid.Children.Add(left);
        var qrBorder = new Border { Background = Brushes.White, CornerRadius = new CornerRadius(12), Padding = new Thickness(8), VerticalAlignment = VerticalAlignment.Top, HorizontalAlignment = HorizontalAlignment.Right, Child = qrImage };
        Grid.SetColumn(qrBorder, 1);
        grid.Children.Add(qrBorder);
        localCard.Child = grid;
        root.Children.Add(localCard);

        // ---- Add device panel (opened by the «Добавить устройство» button) ----
        var addStack = new StackPanel();
        addStack.Children.Add(Ui.Text(T("Добавить устройство · привязка по локальной сети (E2EE v2)", "Add device · local-network pairing (E2EE v2)"), 13.5, "Brush.Text", FontWeights.SemiBold));
        addStack.Children.Add(Ui.Text(T("Одноразовый код привязки (6 цифр, действует 5 минут) показывает второе устройство. Код проверки SAS (3+3 цифры) появится следующим шагом — это разные коды. Привязка даёт только синхронизацию; удалённое управление выдаётся отдельно в карточке устройства.",
            "The second device shows the one-time pairing code (6 digits, valid 5 minutes). The SAS verification code (3+3 digits) appears on the next step — these are different codes. Pairing grants sync only; remote control is granted separately in the device card."), 11, "Brush.TextMuted", wrap: true, margin: new Thickness(0, 4, 0, 8)));
        var methodRow = new WrapPanel();
        var methodLabel = Ui.Text(T("Способ подключения:", "Connection method:"), 11.5, "Brush.TextSecondary"); methodLabel.Margin = new Thickness(0, 0, 8, 6);
        methodRow.Children.Add(methodLabel);
        pairMethodCombo.ItemsSource = new[] { T("По QR-коду / ссылке с телефона", "Via QR code / link from the phone"), T("Вручную: адрес и одноразовый код", "Manually: address and one-time code") };
        pairMethodCombo.SelectedIndex = 1; pairMethodCombo.Width = 330; pairMethodCombo.Margin = new Thickness(0, 0, 0, 6);
        AutomationProperties.SetAutomationId(pairMethodCombo, "SyncPairMethod");
        pairMethodCombo.SelectionChanged += (_, _) => UpdatePairMethod();
        methodRow.Children.Add(pairMethodCombo);
        addStack.Children.Add(methodRow);

        qrMethodPanel.Children.Add(Ui.Text(T("Вариант А: телефон сканирует QR-код этого компьютера (на телефоне «Добавить устройство» → «Сканировать QR»). Вариант Б: на телефоне нажмите «Показать QR-код» и скопируйте ссылку — вставьте её сюда:",
            "Option A: the phone scans this computer's QR code (phone: \"Add device\" → \"Scan QR\"). Option B: on the phone press \"Show QR code\", copy the link and paste it here:"), 11, "Brush.TextMuted", wrap: true, margin: new Thickness(0, 0, 0, 6)));
        var qrRow = new WrapPanel();
        qrLinkBox.Width = 430; qrLinkBox.Margin = new Thickness(0, 0, 8, 8); qrLinkBox.ToolTip = "fluxshell://pair?v=2&h=…&p=47823&c=123456&f=…"; AutomationProperties.SetAutomationId(qrLinkBox, "SyncQrLink");
        qrRow.Children.Add(qrLinkBox);
        qrRow.Children.Add(Ui.Button(T("Подключиться по QR-ссылке", "Connect via QR link"), "Icon.NavShield", async () => await PairFromQrLinkAsync(), primary: true, small: true));
        qrMethodPanel.Children.Add(qrRow);
        addStack.Children.Add(qrMethodPanel);

        manualMethodPanel.Children.Add(Ui.Text(T("Введите адрес и одноразовый код привязки, показанные на втором устройстве (это не SAS). Отпечаток указывать необязательно.", "Enter the address and the one-time pairing code shown on the second device (this is not the SAS). The fingerprint is optional."), 11, "Brush.TextMuted", wrap: true, margin: new Thickness(0, 0, 0, 6)));
        var manualRow = new WrapPanel { Margin = new Thickness(0, 0, 0, 0) };
        hostBox = Ui.TextBox("", 0); AutomationProperties.SetAutomationId(hostBox, "SyncManualHost");
        portBox = Ui.TextBox("", 0); portBox.Text = "47823"; AutomationProperties.SetAutomationId(portBox, "SyncManualPort");
        codeBox = Ui.TextBox("", 0); AutomationProperties.SetAutomationId(codeBox, "SyncManualCode");
        fingerprintBox = Ui.TextBox("", 0); AutomationProperties.SetAutomationId(fingerprintBox, "SyncManualFingerprint");
        manualRow.Children.Add(Ui.Field(T("Адрес второго устройства", "Second device address"), hostBox, T("Например: 192.168.1.10", "e.g. 192.168.1.10"), 180));
        manualRow.Children.Add(Ui.Field(T("Порт", "Port"), portBox, T("По умолчанию 47823", "Default 47823"), 86));
        manualRow.Children.Add(Ui.Field(T("Одноразовый код привязки", "One-time pairing code"), codeBox, T("6 цифр с экрана второго устройства (не SAS)", "6 digits from the second device (not SAS)"), 190));
        manualRow.Children.Add(Ui.Field(T("Отпечаток второго устройства", "Second device fingerprint"), fingerprintBox, T("Необязательно; можно скопировать с экрана", "Optional; copy from its screen"), 260));
        var connectManual = Ui.Button(T("Подключиться", "Connect"), "Icon.NavShield", async () => await PairManualAsync(), primary: true, small: true);
        connectManual.Margin = new Thickness(0, 20, 0, 8);
        manualRow.Children.Add(connectManual);
        manualMethodPanel.Children.Add(manualRow);
        addStack.Children.Add(manualMethodPanel);
        pairStatus.FontSize = 11.5; pairStatus.Foreground = (Brush)FindResource("Brush.TextMuted"); pairStatus.TextWrapping = TextWrapping.Wrap; pairStatus.Margin = new Thickness(0, 2, 0, 0);
        AutomationProperties.SetAutomationId(pairStatus, "SyncPairStatus");
        addStack.Children.Add(pairStatus);
        var helpRow = new WrapPanel { Margin = new Thickness(0, 6, 0, 0) };
        helpRow.Children.Add(Ui.Button(T("Как пользоваться привязкой", "How to pair devices"), "Icon.NavBook", () => shell.OpenHelp("sync-lan"), small: true));
        addStack.Children.Add(helpRow);
        addDeviceCard.Child = addStack;
        addDeviceCard.Visibility = Visibility.Collapsed;
        root.Children.Add(addDeviceCard);

        // ---- pending requests ----
        pendingCard.Child = pendingPanel;
        pendingCard.Visibility = Visibility.Collapsed;
        root.Children.Add(pendingCard);

        // ---- devices ----
        var devicesCard = Ui.Card(devicesPanel, 16, new Thickness(0, 0, 0, 12));
        root.Children.Add(devicesCard);

        // ---- history ----
        var historyCard = Ui.Card(historyPanel, 16, new Thickness(0, 0, 0, 12));
        root.Children.Add(historyCard);

        scroll.Content = root;
        Content = scroll;
        if (rt is not null) rt.Changed += OnRuntimeChanged;
        RefreshAll();
    }

    void OnRuntimeChanged() { if (disposed) return; _ = Dispatcher.BeginInvoke(new Action(() => { if (!disposed) RefreshAll(); })); }

    void RefreshAll()
    {
        var state = shell.State;
        string name = string.IsNullOrWhiteSpace(state.DeviceName) ? Environment.MachineName : state.DeviceName;
        localInfo.Text = $"{name}  ·  Windows x64  ·  FluxShell {MainWindow.AppVersion}";
        string host = LocalAddress();
        if (rt is not null)
        {
            localFingerprint.Text = T("ID: ", "ID: ") + rt.Identity.DeviceId + "\n" + T("Отпечаток ключей: ", "Key fingerprint: ") + V2Crypto.DisplayFingerprint(rt.Identity.Fingerprint) +
                "\n" + T("LAN-адрес: ", "LAN address: ") + host + ":" + rt.LanPort;
            pairCodeText.Text = rt.PairingCode[..3] + " " + rt.PairingCode[3..];
            long left = Math.Max(0, (rt.PairingExpiresAt - DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()) / 1000);
            pairExpiryText.Text = T($"действует ещё {left / 60}:{left % 60:00} · один раз", $"valid for {left / 60}:{left % 60:00} · single use");
            string payload = rt.QrPayload(host);
            if (payload != lastQrPayload) { lastQrPayload = payload; try { qrImage.Source = RenderQr(payload); } catch { } }
        }
        else
        {
            localInfo.Text = T("Sync 2.0 недоступен: ", "Sync 2.0 unavailable: ") + shell.SyncError;
            localFingerprint.Text = "";
        }
        RenderPending();
        RenderDevices();
        RenderHistory();
    }

    static string LocalAddress()
    {
        try
        {
            foreach (var ni in NetworkInterface.GetAllNetworkInterfaces())
            {
                if (ni.OperationalStatus != OperationalStatus.Up || ni.NetworkInterfaceType == NetworkInterfaceType.Loopback) continue;
                foreach (var ua in ni.GetIPProperties().UnicastAddresses)
                    if (ua.Address.AddressFamily == AddressFamily.InterNetwork && !IPAddress.IsLoopback(ua.Address)) return ua.Address.ToString();
            }
        }
        catch { }
        return "127.0.0.1";
    }

    static ImageSource RenderQr(string payload)
    {
        bool[,] modules = QrCode.Encode(payload);
        int quiet = 4, scale = 4;
        int size = modules.GetLength(0);
        int width = (size + quiet * 2) * scale;
        int[] pixels = new int[width * width];
        for (int y = 0; y < width; y++)
            for (int x = 0; x < width; x++)
            {
                int mx = x / scale - quiet, my = y / scale - quiet;
                bool dark = mx >= 0 && my >= 0 && mx < size && my < size && modules[my, mx];
                pixels[y * width + x] = dark ? unchecked((int)0xFF0A0D0F) : unchecked((int)0xFFFFFFFF);
            }
        var bitmap = BitmapSource.Create(width, width, 96, 96, PixelFormats.Bgra32, null, pixels, width * 4);
        bitmap.Freeze();
        return bitmap;
    }

    void UpdatePairMethod()
    {
        bool manual = pairMethodCombo.SelectedIndex != 0;
        manualMethodPanel.Visibility = manual ? Visibility.Visible : Visibility.Collapsed;
        qrMethodPanel.Visibility = manual ? Visibility.Collapsed : Visibility.Visible;
    }

    void SetPairStatus(string text, bool error)
    {
        pairStatus.Text = text;
        pairStatus.Foreground = (Brush)FindResource(error ? "Brush.Danger" : "Brush.Emerald");
    }

    async Task PairManualAsync() => await StartPairAsync(hostBox.Text.Trim(), int.TryParse(portBox.Text.Trim(), out int p) ? p : 0, codeBox.Text.Trim(), fingerprintBox.Text.Trim());

    async Task PairFromQrLinkAsync()
    {
        if (rt is null) { SetPairStatus(T("Синхронизация недоступна", "Sync is unavailable"), true); return; }
        if (!TryParsePairLink(qrLinkBox.Text.Trim(), out string host, out int port, out string code, out string fp, out string error)) { SetPairStatus(LinkError(error), true); return; }
        hostBox.Text = host; portBox.Text = port.ToString(); codeBox.Text = code; fingerprintBox.Text = fp;
        await StartPairAsync(host, port, code, fp);
    }

    /// <summary>Parses a FluxShell v2 pairing link: fluxshell://pair?v=2&amp;h=&lt;host&gt;&amp;p=&lt;port&gt;&amp;c=&lt;6 digits&gt;&amp;f=&lt;fingerprint&gt;.</summary>
    internal static bool TryParsePairLink(string text, out string host, out int port, out string code, out string fingerprint, out string error)
    {
        host = ""; port = 47823; code = ""; fingerprint = ""; error = "";
        text = (text ?? "").Trim();
        if (!text.StartsWith("fluxshell://pair", StringComparison.OrdinalIgnoreCase)) { error = "bad_link_prefix"; return false; }
        int q = text.IndexOf('?');
        if (q < 0) { error = "bad_link"; return false; }
        foreach (string part in text[(q + 1)..].Split('&', StringSplitOptions.RemoveEmptyEntries))
        {
            int eq = part.IndexOf('=');
            if (eq <= 0) continue;
            string key = Uri.UnescapeDataString(part[..eq]).Trim().ToLowerInvariant();
            string value = Uri.UnescapeDataString(part[(eq + 1)..].Replace("+", " ")).Trim();
            switch (key)
            {
                case "h": host = value; break;
                case "p": int.TryParse(value, out port); break;
                case "c": code = value; break;
                case "f": fingerprint = value; break;
            }
        }
        if (string.IsNullOrWhiteSpace(host) || !System.Text.RegularExpressions.Regex.IsMatch(host, @"\A[a-zA-Z0-9:.\-]+\z") || host.StartsWith('-')) { error = "bad_link_host"; return false; }
        if (port is < 1 or > 65535) { error = "bad_link_port"; return false; }
        if (!System.Text.RegularExpressions.Regex.IsMatch(code, @"\A\d{6}\z")) { error = "bad_link_code"; return false; }
        return true;
    }

    string LinkError(string code) => code switch
    {
        "bad_link_prefix" or "bad_link" => T("Ссылка должна начинаться с fluxshell://pair?… (скопируйте её с телефона)", "The link must start with fluxshell://pair?… (copy it from the phone)"),
        "bad_link_host" => T("В QR-ссылке не указан корректный адрес устройства", "The QR link has no valid device address"),
        "bad_link_port" => T("В QR-ссылке не указан корректный порт", "The QR link has no valid port"),
        "bad_link_code" => T("В QR-ссылке не указан 6-значный одноразовый код", "The QR link has no 6-digit one-time code"),
        _ => T("Некорректная QR-ссылка", "Invalid QR link")
    };

    async Task StartPairAsync(string host, int port, string code, string fingerprint)
    {
        if (rt is null) { SetPairStatus(T("Синхронизация недоступна", "Sync is unavailable"), true); return; }
        if (string.IsNullOrWhiteSpace(host)) { SetPairStatus(T("Укажите адрес второго устройства в локальной сети", "Enter the address of the second device on the LAN"), true); return; }
        if (port is < 1 or > 65535) { SetPairStatus(T("Некорректный порт (по умолчанию 47823)", "Invalid port (default 47823)"), true); return; }
        if (!System.Text.RegularExpressions.Regex.IsMatch(code, @"\A\d{6}\z")) { SetPairStatus(T("Одноразовый код должен состоять из 6 цифр (это не SAS)", "The one-time code must contain 6 digits (this is not the SAS)"), true); return; }
        SetPairStatus(T("Подключение ко второму устройству…", "Connecting to the second device…"), false);
        try
        {
            var attempt = await rt.BeginPairAsync(host, port, code, fingerprint);
            string msg = T($"Устройство: {attempt.ResponderName}\nОтпечаток ключей: {V2Crypto.DisplayFingerprint(attempt.Fingerprint)}\n\nКод проверки SAS: {V2Crypto.FormatSas(attempt.Sas)}\n\nSAS — это код проверки подлинности, а не одноразовый код привязки. Сравните его с SAS на экране второго устройства и нажмите «Коды совпадают», только если все 6 цифр совпадают.",
                $"Device: {attempt.ResponderName}\nKey fingerprint: {V2Crypto.DisplayFingerprint(attempt.Fingerprint)}\n\nSAS verification code: {V2Crypto.FormatSas(attempt.Sas)}\n\nSAS is an authentication check code, not the one-time pairing code. Compare it with the SAS shown on the second device and press \"Codes match\" only if all 6 digits match.");
            if (!shell.Confirm(T("Проверьте код SAS", "Verify the SAS code"), msg, T("Коды совпадают", "Codes match")))
            {
                SetPairStatus(T("Привязка отменена. Запрос на втором устройстве больше не нужен и истечёт автоматически (5 минут).", "Pairing cancelled. The request on the second device is no longer needed and will expire automatically (5 minutes)."), false);
                return;
            }
            SetPairStatus(T("Коды SAS совпали. Ожидание подтверждения на втором устройстве… При необходимости нажмите там «Подтвердить».", "SAS codes match. Waiting for confirmation on the second device… Press Approve there if needed."), false);
            var device = await rt.FinishPairAsync(attempt);
            SetPairStatus(T("Готово: устройство привязано — ", "Done: device paired — ") + device.Name + T(". Синхронизация и (отдельно) удалённое управление включаются в карточке устройства.", ". Sync and (separately) remote control are enabled in the device card."), false);
            codeBox.Text = ""; qrLinkBox.Text = ""; fingerprintBox.Text = "";
            addPanelOpen = false; addDeviceCard.Visibility = Visibility.Collapsed;
        }
        catch (V2Exception e) { SetPairStatus(SyncText.Error(e.Code, russian), true); }
        catch (Exception) { SetPairStatus(T("Не удалось выполнить привязку. Проверьте адрес, порт и доступность устройства в локальной сети.", "Pairing failed. Check the address, port and that the device is reachable on the LAN."), true); }
    }

    void RenderPending()
    {
        pendingPanel.Children.Clear();
        var pending = rt?.PendingPairings ?? [];
        if (pending.Count == 0) { pendingCard.Visibility = Visibility.Collapsed; return; }
        pendingCard.Visibility = Visibility.Visible;
        pendingPanel.Children.Add(Ui.Text(T("Запросы на привязку · подтвердите на этом компьютере", "Pairing requests · confirm on this computer"), 13, "Brush.Warning", FontWeights.SemiBold));
        pendingPanel.Children.Add(Ui.Text(T("SAS — код проверки подлинности (3+3 цифры), а не одноразовый код привязки. Сравните SAS с кодом на экране второго устройства.", "SAS is the authentication verification code (3+3 digits), not the one-time pairing code. Compare it with the SAS shown on the second device."), 11, "Brush.TextMuted", wrap: true, margin: new Thickness(0, 4, 0, 0)));
        foreach (var p in pending)
        {
            var row = new StackPanel { Margin = new Thickness(0, 10, 0, 0) };
            row.Children.Add(Ui.Text($"{p.DeviceName}  ·  {(p.Platform.Length > 0 ? p.Platform : "device")}  ·  {p.AppVersion}", 12, "Brush.Text", wrap: true));
            row.Children.Add(Ui.Text(T("SAS (код проверки): ", "SAS (verification code): ") + V2Crypto.FormatSas(p.Sas), 15, "Brush.Emerald", FontWeights.SemiBold, wrap: true, margin: new Thickness(0, 4, 0, 0)));
            row.Children.Add(Ui.Text(T("Отпечаток ключей: ", "Key fingerprint: ") + V2Crypto.DisplayFingerprint(p.Fingerprint), 10.5, "Brush.TextMuted", wrap: true, margin: new Thickness(0, 2, 0, 0)));
            row.Children.Add(Ui.Text(T("Привязка разрешает только синхронизацию; удалённое управление по-прежнему нужно разрешить отдельно.", "Pairing allows sync only; remote control still has to be allowed separately."), 11, "Brush.TextMuted", wrap: true, margin: new Thickness(0, 2, 0, 0)));
            var buttons = new WrapPanel { Margin = new Thickness(0, 8, 0, 0) };
            string deviceId = p.DeviceId;
            if (p.Confirmed)
                buttons.Children.Add(Ui.Text(T("Подтверждено на этом компьютере · ожидание подтверждения со второго устройства…", "Approved on this computer · waiting for the second device to confirm…"), 11.5, "Brush.Warning", wrap: true));
            else
            {
                buttons.Children.Add(Ui.Button(T("Подтвердить", "Approve"), "Icon.NavCheck", () =>
                {
                    bool ok = rt?.ApprovePending(deviceId, true) == true;
                    SetPairStatus(ok ? T("Запрос подтверждён. Ожидание подтверждения со второго устройства…", "Request approved. Waiting for the second device to confirm…") : T("Запрос уже неактуален (истёк или отменён).", "The request is no longer active (expired or cancelled)."), !ok);
                    RefreshAll();
                }, primary: true, small: true));
                buttons.Children.Add(Ui.Button(T("Отклонить", "Reject"), "Icon.TabClose", () =>
                {
                    rt?.RejectPending(deviceId);
                    SetPairStatus(T("Запрос отклонён. Привязка не выполнена.", "Request rejected. Pairing was not completed."), false);
                    RefreshAll();
                }, small: true));
            }
            row.Children.Add(buttons);
            pendingPanel.Children.Add(row);
        }
    }

    static string PermLabel(string perm, bool ru) => perm switch
    {
        "screen" => ru ? "Просмотр экрана" : "View screen",
        "input" => ru ? "Мышь и клавиатура" : "Mouse & keyboard",
        "terminal" => ru ? "Терминал" : "Terminal",
        "files-read" => ru ? "Чтение файлов" : "Read files",
        "files-write" => ru ? "Запись файлов" : "Write files",
        "clipboard" => ru ? "Буфер обмена" : "Clipboard",
        "programs" => ru ? "Запуск/остановка программ" : "Start/stop programs",
        "power" => ru ? "Питание" : "Power control",
        "monitoring" => ru ? "Мониторинг" : "Monitoring",
        _ => perm
    };

    void RenderDevices()
    {
        devicesPanel.Children.Clear();
        devicesPanel.Children.Add(Ui.Text(T("Доверенные устройства", "Trusted devices"), 13.5, "Brush.Text", FontWeights.SemiBold));
        devicesPanel.Children.Add(Ui.Text(T("Синхронизация доступна каждому доверенному устройству v2. Удалённое управление выключено, пока вы явно не включите его для устройства и не выдадите разрешения.",
            "Sync is available to every trusted v2 device. Remote control stays off until you explicitly enable it for a device and grant permissions."), 11, "Brush.TextMuted", wrap: true, margin: new Thickness(0, 4, 0, 8)));
        var devices = shell.State.SyncDevices.ToList();
        if (devices.Count == 0) { devicesPanel.Children.Add(Ui.Text(T("Пока нет доверенных устройств. Привяжите устройство по QR-коду или вручную.", "No trusted devices yet. Pair a device via QR or manually."), 12, "Brush.TextMuted", wrap: true)); return; }
        foreach (var device in devices)
        {
            var d = device;
            var card = new Border
            {
                Background = (Brush)FindResource("Brush.SurfaceAlt"), BorderBrush = (Brush)FindResource("Brush.Border"), BorderThickness = new Thickness(1),
                CornerRadius = new CornerRadius(12), Padding = new Thickness(14, 12, 14, 12), Margin = new Thickness(0, 0, 0, 10)
            };
            var body = new StackPanel();
            var head = new Grid();
            head.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            head.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            var title = new StackPanel();
            var nameRow = new WrapPanel();
            nameRow.Children.Add(Ui.Text(d.Name, 13.5, "Brush.Text", FontWeights.SemiBold));
            string stateText = "v1"; bool warn = false, ok = false;
            if (d.HasV2Keys)
            {
                var st = rt?.StatsFor(d) ?? new SyncTransportStats();
                stateText = st.State == "connected" ? (st.Transport != "—" ? st.Transport.ToUpperInvariant() + " · " + st.LatencyMs + " ms" : T("готово", "ready")) : st.State == "error" ? T("ошибка", "error") : (rt?.RelayConnected == true ? "E2EE v2" : T("ожидание", "idle"));
                warn = st.State == "error"; ok = st.State == "connected";
            }
            else warn = true;
            var badge = Ui.Badge(stateText, danger: warn, warning: !ok && !warn);
            badge.Margin = new Thickness(8, 0, 0, 0); badge.VerticalAlignment = VerticalAlignment.Center;
            nameRow.Children.Add(badge);
            if (d.RemoteAllowed) { var rb = Ui.Badge(T("Remote разрешён", "Remote allowed"), danger: true); rb.Margin = new Thickness(8, 0, 0, 0); nameRow.Children.Add(rb); }
            title.Children.Add(nameRow);
            string platform = d.Platform.Length > 0 ? d.Platform : (d.HasV2Keys ? "device" : "legacy v1");
            string last = d.LastSeen > 0 ? DateTimeOffset.FromUnixTimeMilliseconds(d.LastSeen).LocalDateTime.ToString("dd.MM.yyyy HH:mm") : "—";
            string hostInfo = !string.IsNullOrWhiteSpace(d.EffectiveLanHost) ? d.EffectiveLanHost + ":" + d.EffectiveLanPort : T("только Relay", "Relay only");
            title.Children.Add(Ui.Text($"{platform}  ·  {hostInfo}  ·  {T("последняя активность", "last seen")}: {last}", 11, "Brush.TextMuted", wrap: true, margin: new Thickness(0, 5, 0, 0)));
            if (d.HasV2Keys) title.Children.Add(Ui.Text(T("Отпечаток: ", "Fingerprint: ") + V2Crypto.DisplayFingerprint(d.Fingerprint), 10.5, "Brush.TextMuted", wrap: true, margin: new Thickness(0, 3, 0, 0)));
            else title.Children.Add(Ui.Text(T("Устаревшая привязка v1 (без E2EE секретов). Удалите устройство и привяжите заново.", "Legacy v1 pairing (no secret E2EE). Remove and re-pair."), 11, "Brush.Warning", wrap: true, margin: new Thickness(0, 3, 0, 0)));
            head.Children.Add(title);
            body.Children.Add(head);

            var actions = new WrapPanel { Margin = new Thickness(0, 10, 0, 0) };
            if (d.HasV2Keys)
            {
                actions.Children.Add(Ui.Button(T("Синхронизировать", "Sync now"), "Icon.NavRefresh", async () =>
                {
                    try { await shell.SyncDeviceAsync(d, true); } catch (Exception e) { shell.Alert(T("Ошибка синхронизации", "Sync error"), SyncText.Error(e.Message, russian)); }
                }, primary: true, small: true));
                actions.Children.Add(Ui.Button(T("FluxShell Remote…", "FluxShell Remote…"), "Icon.NavScreen", () => shell.OpenRemoteDevice(d.Id, null), small: true));
            }
            actions.Children.Add(Ui.Button(T("Переименовать", "Rename"), "Icon.NavCode", () =>
            {
                string? name = shell.Prompt(T("Имя устройства", "Device name"), T("Новое имя", "New name"), d.Name);
                if (string.IsNullOrWhiteSpace(name) || name.Length > 64) return;
                shell.AddTrustedDevice(d with { Name = name.Trim() });
                RefreshAll();
            }, small: true));
            actions.Children.Add(Ui.Button(T("Удалить устройство", "Remove device"), "Icon.TabClose", () =>
            {
                if (!shell.Confirm(T("Удалить устройство", "Remove device"), T($"Отозвать доверие и удалить «{d.Name}»? Активные сеансы будут завершены.", $"Revoke trust and remove \"{d.Name}\"? Active sessions will be terminated."), T("Удалить", "Remove"))) return;
                shell.RemoveTrustedDevice(d.Id);
                if (rt is not null) rt.RecordHistory(d, "revoke", "", "ok", T("Доверие отозвано", "Trust revoked"), 0);
                RefreshAll();
            }, small: true, iconBrushKey: "Brush.Danger"));
            body.Children.Add(actions);

            if (d.HasV2Keys)
            {
                var syncRow = new WrapPanel { Margin = new Thickness(0, 8, 0, 0) };
                var auto = new CheckBox { Content = T("Автосинхронизация", "Auto sync"), IsChecked = d.AutoSync, Foreground = (Brush)FindResource("Brush.Text"), Margin = new Thickness(0, 0, 14, 0), VerticalContentAlignment = VerticalAlignment.Center };
                AutomationProperties.SetAutomationId(auto, "SyncDeviceAuto_" + d.Id);
                auto.Checked += (_, _) => { if (!d.AutoSync) shell.AddTrustedDevice(d with { AutoSync = true }); };
                auto.Unchecked += (_, _) => { if (d.AutoSync) shell.AddTrustedDevice(d with { AutoSync = false }); };
                syncRow.Children.Add(auto);
                body.Children.Add(syncRow);

                var remoteToggle = new CheckBox
                {
                    Content = T("Разрешить удалённое управление этим устройством (отдельно от синхронизации)", "Allow remote control from this device (separate from sync)"),
                    IsChecked = d.RemoteAllowed, Foreground = (Brush)FindResource("Brush.Text"), Margin = new Thickness(0, 10, 0, 0), FontSize = 12
                };
                AutomationProperties.SetAutomationId(remoteToggle, "RemoteAllow_" + d.Id);
                remoteToggle.Checked += (_, _) => { if (!d.RemoteAllowed) shell.AddTrustedDevice(d with { RemoteAllowed = true, PermissionsUpdatedAt = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds() }); };
                remoteToggle.Unchecked += (_, _) => { if (d.RemoteAllowed) shell.AddTrustedDevice(d with { RemoteAllowed = false, Permissions = [], PermissionsUpdatedAt = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds() }); };
                body.Children.Add(remoteToggle);
                if (d.RemoteAllowed)
                {
                    var perms = new WrapPanel { Margin = new Thickness(0, 8, 0, 0) };
                    foreach (string perm in RemotePermissions.All)
                    {
                        string p = perm; bool on = d.HasPermission(p);
                        var cb = new CheckBox { Content = PermLabel(p, russian), IsChecked = on, Foreground = (Brush)FindResource("Brush.TextSecondary"), Margin = new Thickness(0, 0, 12, 6), FontSize = 11.5 };
                        AutomationProperties.SetAutomationId(cb, $"RemotePerm_{p}_{d.Id}");
                        cb.Checked += (_, _) => UpdatePermission(d.Id, p, true);
                        cb.Unchecked += (_, _) => UpdatePermission(d.Id, p, false);
                        perms.Children.Add(cb);
                    }
                    body.Children.Add(perms);
                    body.Children.Add(Ui.Text(T("Каждый новый сеанс всё равно требует подтверждения на этом компьютере. Постоянный (unattended) доступ в этой версии отключён.", "Every new session still requires confirmation on this PC. Unattended access is disabled in this release."), 10.5, "Brush.TextMuted", wrap: true, margin: new Thickness(0, 2, 0, 0)));
                }
            }
            card.Child = body;
            devicesPanel.Children.Add(card);
        }
    }

    void UpdatePermission(string deviceId, string permission, bool granted)
    {
        var d = shell.State.SyncDevices.FirstOrDefault(x => x.Id == deviceId);
        if (d is null) return;
        var list = (d.Permissions ?? []).ToList();
        if (granted) { if (!list.Contains(permission)) list.Add(permission); } else list.Remove(permission);
        shell.AddTrustedDevice(d with { Permissions = list.OrderBy(x => Array.IndexOf(RemotePermissions.All, x)).ToArray(), PermissionsUpdatedAt = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds() });
        shell.SyncV2?.Remote?.PermissionsChanged(deviceId);
        if (shell.SyncV2?.Remote?.IsSessionActive(deviceId) == true && !granted)
            shell.SyncV2.Remote.DisconnectSession(deviceId, "permission_revoked");
    }

    void RenderHistory()
    {
        historyPanel.Children.Clear();
        historyPanel.Children.Add(Ui.Text(T("История соединений", "Connection history"), 13.5, "Brush.Text", FontWeights.SemiBold));
        var sync = shell.State.SyncHistory.Take(20).Select(h => (Time: h.Time, Text: $"[{T("Синхр.", "Sync")}] {h.DeviceName} · {h.Direction} · {h.Status}{(h.Transport.Length > 0 ? " · " + h.Transport.ToUpperInvariant() : "")} · {h.Summary}")).ToList();
        var remote = shell.State.RemoteHistory.Take(20).Select(h => (Time: h.Time, Text: $"[Remote] {h.DeviceName} · {h.Direction} · {h.Result} · {h.Capabilities}{(h.DurationSeconds > 0 ? " · " + h.DurationSeconds + "s" : "")}")).ToList();
        var all = sync.Concat(remote).OrderByDescending(x => x.Time).Take(20).ToList();
        if (all.Count == 0) { historyPanel.Children.Add(Ui.Text(T("История пуста.", "History is empty."), 11.5, "Brush.TextMuted", margin: new Thickness(0, 6, 0, 0))); return; }
        foreach (var h in all)
        {
            var tb = Ui.Text(DateTimeOffset.FromUnixTimeMilliseconds(h.Time).LocalDateTime.ToString("dd.MM HH:mm") + "  ·  " + h.Text, 11, "Brush.TextSecondary", wrap: true, margin: new Thickness(0, 6, 0, 0));
            historyPanel.Children.Add(tb);
        }
    }

    public void Dispose()
    {
        disposed = true;
        if (rt is not null) rt.Changed -= OnRuntimeChanged;
    }
}
