using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using System.Windows.Media;
using FluxShell.Desktop.Controls;
using FluxShell.Desktop.Services;

namespace FluxShell.Desktop.Views;

internal sealed class RemoteView : UserControl, IDisposable
{
    readonly MainWindow shell;
    readonly bool russian;
    readonly SyncV2Runtime? rt;
    readonly StackPanel hostPanel = new(), devicesPanel = new(), historyPanel = new(), diagPanel = new();
    bool disposed;

    string T(string ru, string en) => russian ? ru : en;

    public RemoteView(MainWindow shell)
    {
        this.shell = shell; russian = shell.State.Russian; rt = shell.SyncV2;
        Background = Brushes.Transparent;
        Foreground = (Brush)FindResource("Brush.Text");
        FontFamily = new FontFamily("Segoe UI Variable Text, Segoe UI");
        var scroll = new ScrollViewer { VerticalScrollBarVisibility = ScrollBarVisibility.Auto, HorizontalScrollBarVisibility = ScrollBarVisibility.Disabled, Focusable = false };
        var root = new StackPanel { Margin = new Thickness(16, 14, 16, 18) };
        root.Children.Add(Ui.Card(hostPanel, 16, new Thickness(0, 0, 0, 12)));
        root.Children.Add(Ui.Card(devicesPanel, 16, new Thickness(0, 0, 0, 12)));
        root.Children.Add(Ui.Card(historyPanel, 16, new Thickness(0, 0, 0, 12)));
        root.Children.Add(Ui.Card(diagPanel, 16, new Thickness(0, 0, 0, 12)));
        scroll.Content = root;
        Content = scroll;
        if (rt is not null) { rt.Changed += OnRuntimeChanged; if (rt.Remote is not null) rt.Remote.SessionsChanged += OnRuntimeChanged; }
        RefreshAll();
    }

    void OnRuntimeChanged() { if (disposed) return; _ = Dispatcher.BeginInvoke(new Action(() => { if (!disposed) RefreshAll(); })); }

    void RefreshAll()
    {
        var state = shell.State;
        hostPanel.Children.Clear();
        hostPanel.Children.Add(Ui.Text(T("Этот компьютер как управляемый хост", "This computer as a managed host"), 13.5, "Brush.Text", FontWeights.SemiBold));
        var toggle = new CheckBox
        {
            Content = T("Разрешить удалённое управление этим компьютером", "Allow remote control of this computer"),
            IsChecked = state.RemoteEnabled, Foreground = (Brush)FindResource("Brush.Text"), FontWeight = FontWeights.SemiBold, Margin = new Thickness(0, 10, 0, 0)
        };
        AutomationProperties.SetAutomationId(toggle, "RemoteHostEnabled");
        toggle.Checked += (_, _) =>
        {
            if (state.RemoteEnabled) return;
            if (!shell.Confirm(T("Включить удалённое управление?", "Enable remote control?"),
                T("Удалённое управление выключено по умолчанию. После включения доверенные устройства смогут подключаться только с разрешениями, которые вы выдадите в разделе «Устройства», и каждый новый сеанс будет требовать вашего подтверждения. Постоянный (unattended) доступ в этой версии отключён. Индикатор активного сеанса появится на экране, отключить сеанс можно в любой момент.",
                  "Remote control is off by default. Once enabled, trusted devices can connect only with permissions you grant in Devices, and every new session requires your confirmation. Unattended access is disabled in this release. An active-session indicator appears on screen and you can disconnect at any time."),
                T("Включить", "Enable")))
            { state.RemoteEnabled = false; RefreshAll(); return; }
            state.RemoteEnabled = true; shell.SaveState(); RefreshAll();
        };
        toggle.Unchecked += (_, _) => { if (state.RemoteEnabled) { state.RemoteEnabled = false; shell.SaveState(); rt?.Remote?.DisconnectAllSessions("remote_disabled"); RefreshAll(); } };
        hostPanel.Children.Add(toggle);
        string hostInfo = rt is null ? T("Sync 2.0 недоступен", "Sync 2.0 unavailable")
            : T($"Порт LAN: {rt.Remote?.Port}  ·  Отпечаток: {V2Crypto.DisplayFingerprint(rt.Identity.Fingerprint)}  ·  Relay: {(rt.RelayConnected ? "подключён" : "не подключён")}",
                $"LAN port: {rt.Remote?.Port}  ·  Fingerprint: {V2Crypto.DisplayFingerprint(rt.Identity.Fingerprint)}  ·  Relay: {(rt.RelayConnected ? "connected" : "not connected")}");
        hostPanel.Children.Add(Ui.Text(hostInfo, 11, "Brush.TextMuted", wrap: true, margin: new Thickness(0, 8, 0, 0)));
        hostPanel.Children.Add(Ui.Text(T("Список разрешений выдаётся каждому устройству отдельно: экран, ввод, терминал, файлы, буфер обмена, программы, питание и мониторинг. Привязка для синхронизации сама по себе не даёт доступа к управлению. Все каналы защищены E2EE (отдельные ключи от синхронизации).",
            "Permissions are granted per device: screen, input, terminal, files, clipboard, programs, power and monitoring. Sync pairing alone does not grant remote control. All channels are E2EE protected (keys separated from sync)."),
            11, "Brush.TextMuted", wrap: true, margin: new Thickness(0, 6, 0, 0)));

        hostPanel.Children.Add(Ui.Button(T("Как пользоваться FluxShell Remote", "How to use FluxShell Remote"), "Icon.NavBook", () => shell.OpenHelp("remote-windows"), small: true));
        var active = rt?.Remote?.ActiveSessions ?? [];
        if (active.Count > 0)
        {
            hostPanel.Children.Add(Ui.Text(T("Активные сеансы", "Active sessions"), 12.5, "Brush.Emerald", FontWeights.SemiBold, margin: new Thickness(0, 12, 0, 0)));
            foreach (var s in active)
            {
                var row = new WrapPanel { Margin = new Thickness(0, 6, 0, 0) };
                var label = Ui.Text($"● {s.DeviceName}  ·  {string.Join(", ", s.Granted)}  ·  {(s.ViaRelay ? "relay" : "lan")}", 11.5, "Brush.Emerald", wrap: true);
                label.Margin = new Thickness(0, 0, 10, 0);
                row.Children.Add(label);
                string devId = s.DeviceId;
                row.Children.Add(Ui.Button(T("Отключить", "Disconnect"), "Icon.TabClose", () => rt?.Remote?.DisconnectSession(devId, "local_disconnect"), small: true, iconBrushKey: "Brush.Danger"));
                hostPanel.Children.Add(row);
            }
        }
        // ---- devices to control ----
        devicesPanel.Children.Clear();
        devicesPanel.Children.Add(Ui.Text(T("Удалённое управление доверенными устройствами", "Remote control of trusted devices"), 13.5, "Brush.Text", FontWeights.SemiBold));
        devicesPanel.Children.Add(Ui.Text(T("Выберите действие. Удалённое устройство должно разрешить его в своих «Устройствах» и подтвердить сеанс. При недоступности LAN в режиме AUTO соединение идёт через Relay (E2EE).",
            "Choose an action. The remote device must allow it in its Devices section and confirm the session. If LAN is unavailable, AUTO falls back to Relay (E2EE)."), 11, "Brush.TextMuted", wrap: true, margin: new Thickness(0, 4, 0, 8)));
        var candidates = state.SyncDevices.Where(d => d.HasV2Keys).ToList();
        if (candidates.Count == 0) devicesPanel.Children.Add(Ui.Text(T("Нет доверенных устройств v2. Привяжите устройство в разделе «Устройства».", "No trusted v2 devices. Pair a device in Devices."), 11.5, "Brush.TextMuted", wrap: true));
        foreach (var d in candidates)
        {
            var device = d;
            var card = new Border { Background = (Brush)FindResource("Brush.SurfaceAlt"), BorderBrush = (Brush)FindResource("Brush.Border"), BorderThickness = new Thickness(1), CornerRadius = new CornerRadius(12), Padding = new Thickness(14, 10, 14, 10), Margin = new Thickness(0, 0, 0, 8) };
            var stack = new StackPanel();
            var head = new WrapPanel();
            head.Children.Add(Ui.Text(device.Name, 12.5, "Brush.Text", FontWeights.SemiBold));
            var badge = Ui.Badge(device.Platform.Length > 0 ? device.Platform : "device"); badge.Margin = new Thickness(8, 0, 8, 0); head.Children.Add(badge);
            head.Children.Add(Ui.Text((string.IsNullOrWhiteSpace(device.EffectiveLanHost) ? T("через Relay", "via Relay") : device.EffectiveLanHost + ":" + device.EffectiveLanPort) + " · " + V2Crypto.DisplayFingerprint(device.Fingerprint), 10.5, "Brush.TextMuted"));
            stack.Children.Add(head);
            var row = new WrapPanel { Margin = new Thickness(0, 8, 0, 0) };
            row.Children.Add(Ui.Button(T("Рабочий стол", "Desktop"), "Icon.NavScreen", () => Open(device, "desktop"), primary: true, small: true));
            row.Children.Add(Ui.Button(T("Терминал", "Terminal"), "Icon.NavTerminal", () => Open(device, "terminal"), small: true));
            row.Children.Add(Ui.Button(T("Файлы", "Files"), "Icon.NavFolder", () => Open(device, "files"), small: true));
            row.Children.Add(Ui.Button(T("Мониторинг", "Monitoring"), "Icon.NavMonitor", () => Open(device, "monitor"), small: true));
            stack.Children.Add(row);
            card.Child = stack;
            devicesPanel.Children.Add(card);
        }
        devicesPanel.Children.Add(Ui.Text(T("Управление Android с Windows в этой версии не включено: для захвата экрана Android требуется отдельное согласие пользователя и официальные API (MediaProjection/Accessibility), которые не входят в первую версию.",
            "Controlling Android from Windows is not enabled in this release: Android screen capture requires explicit user consent and official APIs (MediaProjection/Accessibility) outside this first version."), 10.5, "Brush.TextMuted", wrap: true, margin: new Thickness(0, 8, 0, 0)));

        // ---- history ----
        historyPanel.Children.Clear();
        historyPanel.Children.Add(Ui.Text(T("Журнал удалённых сеансов", "Remote session log"), 13.5, "Brush.Text", FontWeights.SemiBold));
        historyPanel.Children.Add(Ui.Text(T("Журнал не содержит содержимого экрана, файлов, буфера обмена и секретов.", "The log contains no screen, file, clipboard or secret content."), 10.5, "Brush.TextMuted", wrap: true, margin: new Thickness(0, 4, 0, 4)));
        var history = state.RemoteHistory.Take(25).ToList();
        if (history.Count == 0) historyPanel.Children.Add(Ui.Text(T("Сеансов пока не было.", "No sessions yet."), 11.5, "Brush.TextMuted", margin: new Thickness(0, 4, 0, 0)));
        foreach (var h in history)
        {
            string dur = h.DurationSeconds > 0 ? $" · {h.DurationSeconds / 60}:{h.DurationSeconds % 60:00}" : "";
            string bytes = h.Bytes > 0 ? $" · {h.Bytes / 1024} KB" : "";
            historyPanel.Children.Add(Ui.Text($"{DateTimeOffset.FromUnixTimeMilliseconds(h.Time).LocalDateTime:dd.MM HH:mm} · {h.DeviceName} · {h.Direction} · {h.Result}{dur}{bytes} · {h.Capabilities} · {h.Transport}", 11, "Brush.TextSecondary", wrap: true, margin: new Thickness(0, 5, 0, 0)));
        }

        // ---- diagnostics (no secrets: only ports, operations, decisions and error codes) ----
        diagPanel.Children.Clear();
        diagPanel.Children.Add(Ui.Text(T("Диагностика Remote (без секретов)", "Remote diagnostics (no secrets)"), 13.5, "Brush.Text", FontWeights.SemiBold));
        diagPanel.Children.Add(Ui.Text(T($"Порты: синхронизация/привязка — {rt?.LanPort ?? 47823} (LAN), Remote — {rt?.Remote?.Port ?? 47824} (LAN). Журнал содержит только порты, операции, решения и коды ошибок — без паролей, ключей, содержимого экрана, файлов и буфера обмена.",
            $"Ports: sync/pairing — {rt?.LanPort ?? 47823} (LAN), Remote — {rt?.Remote?.Port ?? 47824} (LAN). The log contains only ports, operations, decisions and error codes — no passwords, keys, screen, file or clipboard content."), 10.5, "Brush.TextMuted", wrap: true, margin: new Thickness(0, 4, 0, 4)));
        var diagLines = Services.RemoteDiagnostics.Recent(8);
        if (diagLines.Count == 0) diagPanel.Children.Add(Ui.Text(T("Событий Remote пока не было.", "No Remote events yet."), 11, "Brush.TextMuted", margin: new Thickness(0, 4, 0, 0)));
        foreach (var line in diagLines)
        {
            var tb = Ui.Text(line, 10.5, "Brush.TextSecondary", wrap: true, margin: new Thickness(0, 3, 0, 0));
            tb.FontFamily = new FontFamily("Cascadia Mono, Consolas");
            diagPanel.Children.Add(tb);
        }
    }

    void Open(SyncDevice device, string mode)
    {
        if (rt is null) { shell.Alert(T("FluxShell Remote", "FluxShell Remote"), T("Sync 2.0 недоступен", "Sync 2.0 is unavailable")); return; }
        if (rt.Remote is not null && !string.IsNullOrWhiteSpace(device.EffectiveLanHost))
        {
            try { _ = RemoteSessionWindow.Open(shell, device, mode); }
            catch (Exception e) { shell.Alert(T("FluxShell Remote", "FluxShell Remote"), e.Message); }
        }
        else { try { _ = RemoteSessionWindow.Open(shell, device, mode); } catch (Exception e) { shell.Alert(T("FluxShell Remote", "FluxShell Remote"), e.Message); } }
    }

    internal void FocusDevice(string deviceId, string? mode)
    {
        var device = shell.State.SyncDevices.FirstOrDefault(d => d.Id == deviceId);
        if (device is not null) Open(device, mode ?? "desktop");
    }

    public void Dispose()
    {
        disposed = true;
        if (rt is not null) { rt.Changed -= OnRuntimeChanged; if (rt.Remote is not null) rt.Remote.SessionsChanged -= OnRuntimeChanged; }
    }
}
