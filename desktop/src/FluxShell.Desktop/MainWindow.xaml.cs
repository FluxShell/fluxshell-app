using System.Diagnostics;
using System.IO;
using System.Net;
using System.Net.Sockets;
using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using System.Windows.Controls.Primitives;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Media.Animation;
using System.Windows.Threading;
using FluxShell.Desktop.Controls;
using FluxShell.Desktop.Dialogs;
using FluxShell.Desktop.Services;
using FluxShell.Desktop.Views;

namespace FluxShell.Desktop;

public partial class MainWindow : Window, IRemoteHostShell
{
    DesktopState IRemoteHostShell.State => state;
    Dispatcher IRemoteHostShell.Dispatcher => Dispatcher;
    string IRemoteHostShell.AppVersion => AppVersion;
    void IRemoteHostShell.SaveState() => SaveState();
    string IRemoteHostShell.T(string ru, string en) => T(ru, en);
    void IRemoteHostShell.Notify(string title, string message) => Notify(title, message);
    bool IRemoteHostShell.Confirm(string title, string message, string confirmLabel) => Confirm(title, message, confirmLabel);

    internal const string AppVersion = "0.1.0-alpha.8.8";

    readonly string statePath = ResolveStatePath();

    static string ResolveStatePath()
    {
        string? overridePath = Environment.GetEnvironmentVariable("FLUXSHELL_STATE_PATH");
        if (!string.IsNullOrWhiteSpace(overridePath) && Path.IsPathFullyQualified(overridePath)) return overridePath;
        return Path.Combine(
            Path.GetPathRoot(AppContext.BaseDirectory)!,
            "FluxShell-Desktop",
            "user-data",
            System.Security.Principal.WindowsIdentity.GetCurrent().User!.Value,
            "desktop.json");
    }

    readonly string stateDirectory;
    readonly string knownHostsPath;
    readonly object stateLock = new();
    DesktopState state;
    readonly TerminalWorkspaceView terminalView;
    readonly TransferManager transferManager;
    readonly DispatcherTimer toastTimer = new() { Interval = TimeSpan.FromSeconds(3.5) };
    readonly DispatcherTimer syncTimer = new();
    HelpWindow? helpWindow;
    readonly List<NoticeRecord> notices = [];
    DeviceIdentity? syncIdentity;
    SyncServer? syncServer;
    SyncV2Runtime? syncV2;
    bool autoSyncRunning;
    int page;
    int toastSerial;
    bool initializing = true;
    bool updatingNav;

    sealed record NoticeRecord(string Title, string Message, string Time);

    internal TabControl Tabs => terminalView.Tabs;
    internal DesktopState State => state;
    internal string StatePath => statePath;
    internal string StateDirectory => stateDirectory;
    internal string KnownHostsPath => knownHostsPath;
    internal string CurrentFolder { get; set; } = Environment.GetFolderPath(Environment.SpecialFolder.UserProfile);
    internal bool HasOpenSessions => terminalView.HasSessions;
    internal IReadOnlyList<string> OpenSessionKeys => terminalView.OpenKeys;
    internal TransferManager Transfers => transferManager;
    internal DeviceIdentity? SyncIdentity => syncIdentity;
    internal SyncServer? SyncServer => syncServer;
    internal SyncV2Runtime? SyncV2 => syncV2;
    internal string SyncError { get; private set; } = "";

    public MainWindow()
    {
        InitializeComponent();
        stateDirectory = Path.GetDirectoryName(statePath)!;
        knownHostsPath = SshKeyService.KnownHosts(stateDirectory);
        try
        {
            state = DesktopState.Load(statePath);
            if (string.IsNullOrWhiteSpace(state.DeviceId)) state.DeviceId = Guid.NewGuid().ToString("N");
            if (string.IsNullOrWhiteSpace(state.DeviceName)) state.DeviceName = Environment.MachineName;
        }
        catch (Exception e)
        {
            bool ru = System.Globalization.CultureInfo.CurrentUICulture.TwoLetterISOLanguageName == "ru";
            MessageDialog.Show(null, "FluxShell", e.Message, ru ? "ОК" : "OK", true);
            throw;
        }

        terminalView = new TerminalWorkspaceView(this);
        transferManager = new TransferManager(state, knownHostsPath);
        toastTimer.Tick += (_, _) =>
        {
            toastTimer.Stop();
            HideToast();
        };
        syncTimer.Tick += async (_, _) => await AutoSyncAsync();
        Closed += (_, _) =>
        {
            toastTimer.Stop();
            syncTimer.Stop();
            transferManager.Dispose();
            terminalView.CloseAll();
            try { helpWindow?.Close(); } catch { }
            try { syncV2?.DisposeAsync().AsTask().Wait(1000); } catch { }
            try { syncServer?.DisposeAsync().AsTask().Wait(1000); } catch { }
            try { syncIdentity?.Dispose(); } catch { }
        };
        StateChanged += (_, _) => UpdateMaximizeGlyph();
        SizeChanged += (_, _) => UpdateResponsiveLayout();
        Loaded += (_, _) => UpdateResponsiveLayout();
        Loaded += async (_, _) => await CheckUpdatesOnStartupAsync();
        UpdateMaximizeGlyph();
        ApplyChromeText();
        UpdateNotices();
        initializing = false;
        ShowPage(0);
        try { syncV2 = new SyncV2Runtime(this); }
        catch (Exception e) { SyncError = e.Message; }
        InitializeSync();
    }

    async Task CheckUpdatesOnStartupAsync()
    {
        try
        {
            string channel = Services.UpdateService.NormalizeChannel(state.UpdateChannel);
            var update = await Services.UpdateService.CheckAsync(channel, AppVersion);
            if (update is not null) Notify(T("Доступно обновление", "Update available"), $"{update.Version} · {T("Настройки → Обновления", "Settings → Updates")}");
        }
        catch { /* offline or manifest unavailable: stay silent on startup */ }
    }

    void InitializeSync()
    {
        try
        {
            syncIdentity = DeviceIdentity.LoadOrCreate(stateDirectory);
            int port = 47821;
            try { StartSyncServer(port); }
            catch
            {
                StartSyncServer(0);
            }
            UpdateSyncTimer();
            syncTimer.Start();
        }
        catch (Exception e)
        {
            SyncError = e.Message;
        }
    }

    void StartSyncServer(int port)
    {
        syncServer = new SyncServer(syncIdentity!, state.DeviceId, state.DeviceName, port,
            MergeIncomingSync, LookupTrustedDevice, TrustIncomingDevice);
        syncServer.LegacyAllowed = () => state.LegacyV1Enabled;
        syncServer.Paired += device =>
        {
            Dispatcher.BeginInvoke(() =>
            {
                AddSyncHistory(new SyncHistoryEntry(DateTimeOffset.UtcNow.ToUnixTimeMilliseconds(), device.Name, "incoming", "paired",
                    T("Устройство привязано", "Device paired")));
                Notify(T("Устройство привязано", "Device paired"), device.Name);
                if (page == 6) ShowPage(6);
            });
        };
        syncServer.Error += message =>
        {
            // Network errors from individual clients are logged in history only when they affect sync; never surface secrets.
            Debug.WriteLine("Sync server: " + message);
        };
    }

    void UpdateSyncTimer()
    {
        syncTimer.Interval = TimeSpan.FromMinutes(Math.Clamp(state.SyncIntervalMinutes, 1, 60));
    }

    internal void RestartSyncTimer() => UpdateSyncTimer();

    (SyncPayload Payload, int Conflicts, int Added, int Updated, int Removed) MergeIncomingSync(SyncPayload payload)
    {
        return Dispatcher.Invoke(() =>
        {
            lock (stateLock)
            {
                long now = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
                var merge = state.MergeWith(payload, now);
                state.ApplyMerge(merge);
                state.SyncHistory.Insert(0, new SyncHistoryEntry(now, payload.DeviceName, "incoming", "ok",
                    T($"Получено: +{merge.Added} ~{merge.Updated} −{merge.Removed}", $"Received: +{merge.Added} ~{merge.Updated} −{merge.Removed}"),
                    merge.Conflicts));
                if (state.SyncHistory.Count > 100) state.SyncHistory.RemoveRange(100, state.SyncHistory.Count - 100);
                SaveState();
                RefreshAfterSync();
                return (state.ToSyncPayload(), merge.Conflicts, merge.Added, merge.Updated, merge.Removed);
            }
        });
    }

    SyncDevice? LookupTrustedDevice(string id)
    {
        if (!Dispatcher.CheckAccess()) return Dispatcher.Invoke(() => LookupTrustedDevice(id));
        lock (stateLock) return state.SyncDevices.FirstOrDefault(d => d.Id == id);
    }

    void TrustIncomingDevice(SyncDevice device)
    {
        if (!Dispatcher.CheckAccess()) { Dispatcher.Invoke(() => TrustIncomingDevice(device)); return; }
        lock (stateLock)
        {
            state.SyncDevices.RemoveAll(d => d.Id == device.Id);
            state.SyncDevices.Insert(0, device);
            SaveState();
        }
    }

    internal void AddTrustedDevice(SyncDevice device)
    {
        lock (stateLock)
        {
            state.SyncDevices.RemoveAll(d => d.Id == device.Id);
            state.SyncDevices.Insert(0, device);
            SaveState();
        }
    }

    internal void RemoveTrustedDevice(string id)
    {
        lock (stateLock)
        {
            state.SyncDevices.RemoveAll(d => d.Id == id);
            SaveState();
        }
    }

    internal void AddSyncHistory(SyncHistoryEntry entry)
    {
        lock (stateLock)
        {
            state.SyncHistory.Insert(0, entry);
            if (state.SyncHistory.Count > 100) state.SyncHistory.RemoveRange(100, state.SyncHistory.Count - 100);
            SaveState();
        }
    }

    void RefreshAfterSync()
    {
        if (page is 0 or 2 or 3 or 6 or 7 or 8 or 9) ShowPage(page);
    }

    internal async Task<SyncHistoryEntry> SyncDeviceAsync(SyncDevice device, bool manual)
    {
        if (device.HasV2Keys && syncV2 is not null)
        {
            var outcome = await syncV2.SyncDeviceAsync(device, manual);
            if (!outcome.Ok) throw new InvalidOperationException(outcome.Error);
            if (manual) Notify(T("Синхронизация завершена", "Sync completed"), device.Name + "  ·  " + outcome.Summary);
            if (page is 0 or 2 or 6) ShowPage(page);
            return new SyncHistoryEntry(DateTimeOffset.UtcNow.ToUnixTimeMilliseconds(), device.Name, "outgoing", outcome.NeedsAttention ? "attention" : "ok", outcome.Summary, outcome.Conflicts, outcome.Transport);
        }
        if (!state.LegacyV1Enabled)
            throw new InvalidOperationException(T("Устройство использует устаревший протокол v1 без E2EE секретов. Перепривяжите его по QR-коду (v2) или включите режим совместимости в разделе «Синхронизация». ",
                "This device uses legacy v1 without secret E2EE. Re-pair it with the QR code (v2) or enable compatibility mode in the Sync section."));
        if (syncIdentity is null) throw new InvalidOperationException(T("Синхронизация недоступна", "Sync is unavailable"));
        SyncPayload snapshot;
        string deviceId;
        lock (stateLock)
        {
            snapshot = state.ToSyncPayload();
            deviceId = state.DeviceId;
        }
        var (payload, conflicts, added, updated, removed, _) = await Task.Run(() =>
            SyncClient.SyncAsync(device, syncIdentity, deviceId, snapshot, CancellationToken.None));
        return Dispatcher.Invoke(() =>
        {
            SyncHistoryEntry entry;
            lock (stateLock)
            {
                long now = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
                var merge = state.MergeWith(payload, now);
                state.ApplyMerge(merge);
                int allConflicts = conflicts + merge.Conflicts;
                entry = new SyncHistoryEntry(now, device.Name, "outgoing", "ok",
                    T($"Отправлено и получено: +{added + merge.Added} ~{updated + merge.Updated} −{removed + merge.Removed}",
                      $"Sent and received: +{added + merge.Added} ~{updated + merge.Updated} −{removed + merge.Removed}"),
                    allConflicts);
                state.SyncHistory.Insert(0, entry);
                if (state.SyncHistory.Count > 100) state.SyncHistory.RemoveRange(100, state.SyncHistory.Count - 100);
                int index = state.SyncDevices.FindIndex(d => d.Id == device.Id);
                if (index >= 0) state.SyncDevices[index] = state.SyncDevices[index] with { LastSeen = now };
                SaveState();
            }
            if (manual) Notify(T("Синхронизация завершена", "Sync completed"), device.Name + "  ·  " + entry.Summary);
            if (page is 0 or 2 or 6) ShowPage(page);
            return entry;
        });
    }

    async Task AutoSyncAsync()
    {
        if (autoSyncRunning || !state.SyncAuto) return;
        autoSyncRunning = true;
        try
        {
            if (syncV2 is not null) await syncV2.AutoSyncAsync();
            if (!state.LegacyV1Enabled || syncIdentity is null) return;
            foreach (var device in state.SyncDevices.Where(d => !d.HasV2Keys).ToList())
            {
                try { await SyncDeviceAsync(device, false); }
                catch (Exception e)
                {
                    AddSyncHistory(new SyncHistoryEntry(DateTimeOffset.UtcNow.ToUnixTimeMilliseconds(), device.Name, "outgoing", "error", e.Message));
                }
            }
        }
        finally { autoSyncRunning = false; }
    }

    internal string T(string ru, string en) => state.Russian ? ru : en;

    // A future App Server adapter supplies its own view and owns its connection lifetime.
    internal void SetExtensionPanel(FrameworkElement? view)
    {
        ExtensionPanel.Content = view;
        ExtensionPanel.Visibility = view == null ? Visibility.Collapsed : Visibility.Visible;
    }

    internal void SaveState()
    {
        state.Save(statePath);
        syncV2?.NotifyLocalChanged();
    }

    internal void Guard(Action action)
    {
        try { action(); }
        catch (Exception e) { Alert(T("Ошибка", "Error"), e.Message); }
    }

    internal void Alert(string title, string message)
    {
        MessageDialog.Show(this, title, message, T("Понятно", "OK"), true);
    }

    internal string? Prompt(string title, string message, string initial = "", string? confirmLabel = null)
    {
        var dialog = new PromptDialog(title, message, initial, confirmLabel ?? T("Сохранить", "Save"), T("Отмена", "Cancel"), state.Russian)
        {
            Owner = this
        };
        return dialog.ShowDialog() == true ? dialog.Value : null;
    }

    internal bool Confirm(string title, string message, string confirmLabel)
    {
        var dialog = new ConfirmDialog(title, message, confirmLabel, T("Отмена", "Cancel"), true)
        {
            Owner = this
        };
        return dialog.ShowDialog() == true;
    }

    internal string SessionLabel(string key) =>
        state.Profiles.FirstOrDefault(p => p.Id.ToString() == key)?.Name ?? key;

    internal string SessionDescription(string key)
    {
        var profile = state.Profiles.FirstOrDefault(p => p.Id.ToString() == key);
        if (profile is not null)
            return "OPENSSH  ·  " + (string.IsNullOrWhiteSpace(profile.User) ? "" : profile.User + "@") + profile.Host + ":" + profile.Port +
                (profile.PersistentTmux ? "  ·  tmux " + (string.IsNullOrWhiteSpace(profile.TmuxSession) ? Profile.DefaultTmuxSession(profile.Name) : profile.TmuxSession) : "");
        return key switch
        {
            "PowerShell" => T("Локальная оболочка  ·  Windows PowerShell", "Local shell  ·  Windows PowerShell"),
            "CMD" => T("Локальная оболочка  ·  cmd.exe", "Local shell  ·  cmd.exe"),
            "WSL" => T("Локальная оболочка  ·  WSL", "Local shell  ·  WSL"),
            _ => key
        };
    }

    void TitleBar_MouseLeftButtonDown(object sender, MouseButtonEventArgs e)
    {
        if (e.ClickCount == 2) { ToggleMaximize(); return; }
        if (e.LeftButton == MouseButtonState.Pressed) DragMove();
    }

    void Minimize_Click(object sender, RoutedEventArgs e) => WindowState = WindowState.Minimized;
    void Maximize_Click(object sender, RoutedEventArgs e) => ToggleMaximize();
    void ToggleMaximize() => WindowState = WindowState == WindowState.Maximized ? WindowState.Normal : WindowState.Maximized;
    void Close_Click(object sender, RoutedEventArgs e) => Close();

    void UpdateMaximizeGlyph()
    {
        if (MaxGlyph is null) return;
        MaxGlyph.Data = (Geometry)FindResource(WindowState == WindowState.Maximized ? "Icon.WindowRestore" : "Icon.WindowMaximize");
        if (MaxButton is not null)
        {
            string maximizeLabel = WindowState == WindowState.Maximized ? T("Восстановить", "Restore") : T("Развернуть", "Maximize");
            MaxButton.ToolTip = maximizeLabel;
            AutomationProperties.SetName(MaxButton, maximizeLabel);
        }
    }

    IEnumerable<(RadioButton Button, string Ru, string En)> NavigationItems()
    {
        yield return (NavHome, "Главная", "Home");
        yield return (NavTerminal, "Терминал", "Terminal");
        yield return (NavSsh, "SSH-центр", "SSH center");
        yield return (NavFiles, "Файлы", "Files");
        yield return (NavMonitor, "Мониторинг", "Monitoring");
        yield return (NavAi, "Flux AI", "Flux AI");
        yield return (NavDevices, "Устройства", "Devices");
        yield return (NavSync, "Синхронизация", "Sync");
        yield return (NavRemote, "FluxShell Remote", "FluxShell Remote");
        yield return (NavSettings, "Настройки", "Settings");
        yield return (NavHelp, "Помощь", "Help");
    }

    void UpdateResponsiveLayout()
    {
        double width = ActualWidth;
        if (width <= 0) return;
        bool compact = width < 900;
        double sidebarWidth = compact ? 68 : 248;
        if (Math.Abs(SidebarColumn.Width.Value - sidebarWidth) > 0.5)
            SidebarColumn.Width = new GridLength(sidebarWidth);
        var navStyle = (Style)FindResource(compact ? "NavItem.Compact" : "NavItem");
        foreach (var item in NavigationItems())
        {
            string label = T(item.Ru, item.En);
            item.Button.Style = navStyle;
            item.Button.Content = compact ? null : label;
            item.Button.ToolTip = compact ? label : null;
            AutomationProperties.SetName(item.Button, label);
        }
        NavHeading.Visibility = compact ? Visibility.Collapsed : Visibility.Visible;
        LocalCard.Visibility = compact ? Visibility.Collapsed : Visibility.Visible;
        VersionCard.Visibility = compact ? Visibility.Collapsed : Visibility.Visible;
        SidebarNavPanel.Margin = compact ? new Thickness(8, 8, 8, 8) : new Thickness(12, 14, 12, 0);

        double mainWidth = Math.Max(0, width - sidebarWidth);
        StatusChip.Visibility = mainWidth < 560 ? Visibility.Collapsed : Visibility.Visible;
        if (HelpButtonText is not null) HelpButtonText.Visibility = mainWidth < 820 ? Visibility.Collapsed : Visibility.Visible;
        double popupWidth = Math.Min(330, Math.Max(220, width - 40));
        if (NotificationCard is not null) NotificationCard.Width = popupWidth;
        if (Toast is not null)
        {
            Toast.MinWidth = Math.Min(290, Math.Max(200, width - 56));
            Toast.MaxWidth = Math.Max(220, width - 56);
        }
        if (ExtensionPanel is not null && ExtensionPanel.Visibility == Visibility.Visible)
            ExtensionPanel.Width = Math.Min(360, Math.Max(180, mainWidth * 0.36));
    }

    void ApplyChromeText()
    {
        NavHeading.Text = T("РАБОЧЕЕ ПРОСТРАНСТВО", "WORKSPACE");
        UpdateResponsiveLayout();

        LocalCardTitle.Text = T("ЛОКАЛЬНОЕ РАБОЧЕЕ ПРОСТРАНСТВО", "LOCAL WORKSPACE");
        LocalCardText.Text = T(
            "Профили, настройки и ключи остаются на этом компьютере. Секреты защищены Windows DPAPI.",
            "Profiles, preferences and keys stay on this device. Secrets are protected with Windows DPAPI.");
        LocalCardStatus.Text = "ConPTY  ·  SFTP  ·  Windows x64";
        SidebarVersionLabel.Text = "FLUXSHELL DESKTOP";
        SidebarVersionValue.Text = AppVersion;

        StatusText.Text = T("Локальная среда", "Local runtime");
        FooterLeft.Text = "●  " + T("Локальная среда", "Local runtime");
        FooterRight.Text = "ConPTY  ·  UTF-8  ·  Windows x64";

        MinButton.ToolTip = T("Свернуть", "Minimize");
        AutomationProperties.SetName(MinButton, T("Свернуть", "Minimize"));
        UpdateMaximizeGlyph();
        CloseButton.ToolTip = T("Закрыть", "Close");
        AutomationProperties.SetName(CloseButton, T("Закрыть", "Close"));
        string helpLabel = T("Как пользоваться", "How to use");
        HelpButton.ToolTip = helpLabel;
        AutomationProperties.SetName(HelpButton, helpLabel);
        HelpButtonText.Text = helpLabel;
        NotifyButton.ToolTip = T("Уведомления", "Notifications");
        AutomationProperties.SetName(NotifyButton, T("Уведомления", "Notifications"));
        NoticeTitle.Text = T("Уведомления", "Notifications");
        ClearNoticesButton.Content = T("Очистить", "Clear");
        NoticeEmpty.Text = T("Пока нет уведомлений", "No notifications yet");
    }

    internal void SetLanguage(bool russian)
    {
        state.Russian = russian;
        state.TouchSettings();
        SaveState();
        ApplyChromeText();
        terminalView.ApplyLanguage();
        ShowPage(9);
        Notify(T("Язык изменён", "Language changed"), russian ? "Русский" : "English");
    }

    void Nav_Checked(object sender, RoutedEventArgs e)
    {
        if (initializing || updatingNav) return;
        if (ReferenceEquals(sender, NavHome)) ShowPage(0);
        else if (ReferenceEquals(sender, NavTerminal)) ShowPage(1);
        else if (ReferenceEquals(sender, NavSsh)) ShowPage(2);
        else if (ReferenceEquals(sender, NavFiles)) ShowPage(3);
        else if (ReferenceEquals(sender, NavMonitor)) ShowPage(4);
        else if (ReferenceEquals(sender, NavAi)) ShowPage(5);
        else if (ReferenceEquals(sender, NavDevices)) ShowPage(6);
        else if (ReferenceEquals(sender, NavSync)) ShowPage(7);
        else if (ReferenceEquals(sender, NavRemote)) ShowPage(8);
        else if (ReferenceEquals(sender, NavSettings)) ShowPage(9);
        else if (ReferenceEquals(sender, NavHelp)) ShowPage(10);
    }

    void SyncNav(int index)
    {
        updatingNav = true;
        NavHome.IsChecked = index == 0;
        NavTerminal.IsChecked = index == 1;
        NavSsh.IsChecked = index == 2;
        NavFiles.IsChecked = index == 3;
        NavMonitor.IsChecked = index == 4;
        NavAi.IsChecked = index == 5;
        NavDevices.IsChecked = index == 6;
        NavSync.IsChecked = index == 7;
        NavRemote.IsChecked = index == 8;
        NavSettings.IsChecked = index == 9;
        NavHelp.IsChecked = index == 10;
        updatingNav = false;
    }

    void DisposeCurrentPage()
    {
        if (PageHost.Content is IDisposable disposable && !ReferenceEquals(disposable, terminalView))
        {
            try { disposable.Dispose(); } catch { }
        }
        PageHost.Content = null;
    }

    internal void ShowPage(int index)
    {
        if (index is < 0 or > 10) return;
        page = index;
        SyncNav(index);
        (string title, string subtitle) = index switch
        {
            0 => (T("Главная", "Home"), T("Обзор рабочего пространства", "Workspace overview")),
            1 => (T("Терминал", "Terminal"), T("Локальные оболочки ConPTY и SSH-подключения", "ConPTY local shells and SSH connections")),
            2 => (T("SSH-центр", "SSH center"), T("Профили OpenSSH, ProxyJump, ключи и tmux", "OpenSSH profiles, ProxyJump, keys and tmux")),
            3 => (T("Файлы", "Files"), T("Двухпанельный локальный и SFTP-менеджер", "Dual-pane local and SFTP manager")),
            4 => (T("Мониторинг", "Monitoring"), T("Показатели серверов в реальном времени через SSH", "Real-time server metrics over SSH")),
            5 => ("Flux AI", T("Codex CLI, OpenCode и совместимые API", "Codex CLI, OpenCode and compatible APIs")),
            6 => (T("Устройства", "Devices"), T("Центр доверенных устройств: QR-привязка, разрешения и история", "Trusted device center: QR pairing, permissions and history")),
            7 => (T("Синхронизация", "Sync"), T("Sync 2.0 · E2EE, категории, конфликты и история операций", "Sync 2.0 · E2EE, categories, conflicts and operation history")),
            8 => ("FluxShell Remote", T("Удалённое управление доверенными устройствами (E2EE)", "Remote control of trusted devices (E2EE)")),
            9 => (T("Настройки", "Settings"), T("Язык, терминал, AI и локальные данные", "Language, terminal, AI and local data")),
            _ => (T("Помощь и руководство", "Help and guide"), T("Инструкции по всем разделам, мастера настройки и поиск — работает без интернета", "Guides for every section, setup wizards and search — works offline"))
        };
        TitleText.Text = title;
        SubtitleText.Text = subtitle;
        if (index == 1)
        {
            if (!ReferenceEquals(PageHost.Content, terminalView))
            {
                DisposeCurrentPage();
                PageHost.Content = terminalView;
            }
            terminalView.FocusSelected();
            return;
        }
        DisposeCurrentPage();
        PageHost.Content = index switch
        {
            0 => new HomeView(this),
            2 => new SshView(this),
            3 => new FilesView(this),
            4 => new MonitoringView(this),
            5 => new AiView(this),
            6 => new DevicesView(this),
            7 => new SyncView(this),
            8 => new RemoteView(this),
            9 => new SettingsView(this),
            10 => new HelpView(this),
            _ => null
        };
    }

    internal void OpenServerWorkspace(Profile profile)
    {
        page = 100;
        SyncNav(2);
        TitleText.Text = T("Рабочее пространство · ", "Server workspace · ") + profile.Name;
        SubtitleText.Text = (string.IsNullOrWhiteSpace(profile.User) ? "" : profile.User + "@") + profile.Host + ":" + profile.Port;
        DisposeCurrentPage();
        PageHost.Content = new ServerWorkspaceView(this, profile);
    }

    internal void RefreshCurrentPage()
    {
        if (page == 100) return;
        ShowPage(page);
    }

    internal void OpenHelp(string? articleId = null)
    {
        try
        {
            string id = string.IsNullOrEmpty(articleId) ? HelpCatalog.ArticleIdForPage(page) : articleId!;
            helpWindow?.Close();
            helpWindow = new HelpWindow(this, id) { Owner = this };
            helpWindow.Closed += (_, _) => helpWindow = null;
            helpWindow.Show();
        }
        catch (Exception e) { Alert(T("Справка", "Help"), e.Message); }
    }

    void Help_Click(object sender, RoutedEventArgs e) => OpenHelp();

    internal void OpenRemoteDevice(string deviceId, string? mode)
    {
        if (syncV2?.Remote is null && !state.RemoteEnabled && mode is null) { /* opening the Remote page is always allowed */ }
        ShowPage(8);
        if (PageHost.Content is RemoteView view) view.FocusDevice(deviceId, mode);
    }

    internal void OpenSession(string key)
    {
        Guard(() =>
        {
            var profile = state.Profiles.FirstOrDefault(p => p.Id.ToString() == key);
            if (profile is not null)
            {
                state.ConnectionHistory.Insert(0, new ConnectionHistoryEntry(profile.Id.ToString(), profile.Name, profile.Target,
                    DateTimeOffset.UtcNow.ToUnixTimeMilliseconds(), "opened", profile.PersistentTmux ? "tmux" : "ssh"));
                if (state.ConnectionHistory.Count > 100) state.ConnectionHistory.RemoveRange(100, state.ConnectionHistory.Count - 100);
            }
            terminalView.Open(key);
            state.Recent.Remove(key);
            state.Recent.Insert(0, key);
            state.Recent = state.Recent.Take(8).ToList();
            ShowPage(1);
            SaveState();
        });
    }

    internal void Notify(string title, string message)
    {
        notices.Insert(0, new NoticeRecord(title, message, DateTime.Now.ToString("HH:mm:ss")));
        if (notices.Count > 30) notices.RemoveAt(notices.Count - 1);
        UpdateNotices();
        ToastTitle.Text = title;
        ToastMessage.Text = message;
        if (!IsVisible) return;
        int serial = ++toastSerial;
        Toast.Visibility = Visibility.Visible;
        Toast.BeginAnimation(OpacityProperty, new DoubleAnimation(0, 1, TimeSpan.FromMilliseconds(140)));
        toastTimer.Stop();
        toastTimer.Start();
    }

    void HideToast()
    {
        int serial = toastSerial;
        var fade = new DoubleAnimation(0, TimeSpan.FromMilliseconds(170));
        fade.Completed += (_, _) =>
        {
            if (serial == toastSerial)
            {
                Toast.Visibility = Visibility.Collapsed;
                Toast.BeginAnimation(OpacityProperty, null);
                Toast.Opacity = 0;
            }
        };
        Toast.BeginAnimation(OpacityProperty, fade);
    }

    void ToastClose_Click(object sender, RoutedEventArgs e)
    {
        toastTimer.Stop();
        HideToast();
    }

    void UpdateNotices()
    {
        if (NotifyBadge is null) return;
        NotifyBadge.Visibility = notices.Count > 0 ? Visibility.Visible : Visibility.Collapsed;
        NotifyBadgeText.Text = notices.Count > 9 ? "9+" : notices.Count.ToString();
        NoticeList.Children.Clear();
        foreach (var notice in notices)
        {
            var panel = new StackPanel();
            panel.Children.Add(new TextBlock
            {
                Text = notice.Title, FontSize = 11.5, FontWeight = FontWeights.SemiBold,
                Foreground = (Brush)FindResource("Brush.Text"), TextWrapping = TextWrapping.Wrap
            });
            panel.Children.Add(new TextBlock
            {
                Text = notice.Message, FontSize = 11, Foreground = (Brush)FindResource("Brush.TextSecondary"),
                TextWrapping = TextWrapping.Wrap, Margin = new Thickness(0, 2, 0, 0)
            });
            panel.Children.Add(new TextBlock
            {
                Text = notice.Time, FontSize = 9.5, Foreground = (Brush)FindResource("Brush.TextMuted"),
                Margin = new Thickness(0, 4, 0, 0)
            });
            NoticeList.Children.Add(new Border
            {
                Background = (Brush)FindResource("Brush.SurfaceAlt"),
                BorderBrush = (Brush)FindResource("Brush.Border"),
                BorderThickness = new Thickness(1),
                CornerRadius = new CornerRadius(9),
                Padding = new Thickness(10, 8, 10, 8),
                Margin = new Thickness(0, 0, 0, 6),
                Child = panel
            });
        }
        NoticeEmpty.Visibility = notices.Count == 0 ? Visibility.Visible : Visibility.Collapsed;
        NoticeList.Visibility = notices.Count == 0 ? Visibility.Collapsed : Visibility.Visible;
        ClearNoticesButton.IsEnabled = notices.Count > 0;
    }

    void Notify_Click(object sender, RoutedEventArgs e)
    {
        UpdateNotices();
        NotificationPopup.IsOpen = true;
    }

    void ClearNotices_Click(object sender, RoutedEventArgs e)
    {
        notices.Clear();
        UpdateNotices();
    }

    internal static string LocalLanAddress()
    {
        try
        {
            foreach (var address in Dns.GetHostAddresses(Dns.GetHostName()))
                if (address.AddressFamily == AddressFamily.InterNetwork && !IPAddress.IsLoopback(address)) return address.ToString();
            foreach (var ni in System.Net.NetworkInformation.NetworkInterface.GetAllNetworkInterfaces())
            {
                if (ni.OperationalStatus != System.Net.NetworkInformation.OperationalStatus.Up) continue;
                foreach (var ua in ni.GetIPProperties().UnicastAddresses)
                    if (ua.Address.AddressFamily == AddressFamily.InterNetwork && !IPAddress.IsLoopback(ua.Address))
                        return ua.Address.ToString();
            }
        }
        catch { }
        return "127.0.0.1";
    }
}
