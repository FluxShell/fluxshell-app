using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using System.Windows.Media;
using FluxShell.Desktop.Controls;
using FluxShell.Desktop.Dialogs;
using FluxShell.Desktop.Services;

namespace FluxShell.Desktop.Views;

internal sealed class MonitoringView : UserControl, IDisposable
{
    readonly MainWindow shell;
    readonly bool russian;
    readonly MonitorSession session = new();
    readonly ComboBox profileCombo = new();
    readonly ComboBox intervalCombo = new();
    readonly Button toggleButton;
    readonly Button refreshButton;
    readonly TextBlock statusText = new();
    readonly ProgressBar busy = new() { IsIndeterminate = true, Height = 3, Visibility = Visibility.Collapsed };
    readonly TabControl tabs = new();
    readonly List<double> cpuHistory = [];
    readonly List<double> ramHistory = [];
    readonly List<double> rxHistory = [];
    readonly List<double> txHistory = [];
    CancellationTokenSource? pollCts;
    Task? pollTask;
    bool active;
    bool disposed;
    MonitorSnapshot? lastSnapshot;
    readonly int[] intervals = [3, 5, 10, 30, 60];

    readonly TextBlock cpuValue = null!, loadValue = null!, ramValue = null!, swapValue = null!, uptimeValue = null!, netValue = null!, tempValue = null!;
    readonly TextBlock cpuDetail = null!, loadDetail = null!, ramDetail = null!, swapDetail = null!, uptimeDetail = null!, netDetail = null!, tempDetail = null!;
    readonly ProgressBar cpuBar = null!, ramBar = null!, swapBar = null!;
    readonly Sparkline cpuChart = null!, ramChart = null!, netChart = null!;
    readonly StackPanel disksPanel = null!, warningsPanel = null!, processesPanel = null!, servicesPanel = null!, dockerPanel = null!, podmanPanel = null!;
    readonly TextBlock servicesCount = null!, dockerCount = null!, podmanCount = null!, processesCount = null!;
    readonly Profile? fixedProfile;

    string T(string ru, string en) => russian ? ru : en;

    public MonitoringView(MainWindow shell, Profile? initialProfile = null)
    {
        this.shell = shell;
        fixedProfile = initialProfile;
        russian = shell.State.Russian;
        Background = Brushes.Transparent;
        Foreground = (Brush)FindResource("Brush.Text");
        FontFamily = new FontFamily("Segoe UI Variable Text, Segoe UI");
        intervalCombo.Style = (Style)FindResource("Input.ComboBox");
        intervalCombo.Items.Add(T("3 сек", "3 sec"));
        intervalCombo.Items.Add(T("5 сек", "5 sec"));
        intervalCombo.Items.Add(T("10 сек", "10 sec"));
        intervalCombo.Items.Add(T("30 сек", "30 sec"));
        intervalCombo.Items.Add(T("60 сек", "60 sec"));
        intervalCombo.SelectedIndex = 1;
        intervalCombo.MinWidth = 105;
        intervalCombo.MinHeight = 36;
        intervalCombo.SelectionChanged += (_, _) => { if (active) RestartPolling(); };
        toggleButton = Ui.Button(T("Пауза", "Pause"), "Icon.ToolsCollapse", TogglePolling, small: true);
        AutomationProperties.SetAutomationId(toggleButton, "MonitorToggleButton");
        refreshButton = Ui.Button(T("Обновить", "Refresh"), "Icon.NavRefresh", () => _ = SampleOnceAsync(true), small: true);
        AutomationProperties.SetAutomationId(refreshButton, "MonitorRefreshButton");
        refreshButton.Margin = new Thickness(6, 0, 0, 0);

        if (shell.State.Profiles.Count == 0)
        {
            Content = BuildNoProfiles();
            return;
        }

        profileCombo.Style = (Style)FindResource("Input.ComboBox");
        foreach (var p in shell.State.Profiles.OrderByDescending(p => p.Favorite).ThenBy(p => p.Group).ThenBy(p => p.Name)) profileCombo.Items.Add(p);
        profileCombo.DisplayMemberPath = "Name";
        AutomationProperties.SetAutomationId(profileCombo, "MonitorProfileCombo");
        AutomationProperties.SetAutomationId(intervalCombo, "MonitorIntervalCombo");
        profileCombo.MinWidth = 190;
        profileCombo.MinHeight = 36;
        int selectedIndex = 0;
        if (fixedProfile is not null)
        {
            for (int i = 0; i < profileCombo.Items.Count; i++)
                if ((profileCombo.Items[i] as Profile)?.Id == fixedProfile.Id) { selectedIndex = i; break; }
        }
        profileCombo.SelectedIndex = selectedIndex;
        if (fixedProfile is not null) profileCombo.IsEnabled = false;
        profileCombo.SelectionChanged += (_, _) => { if (active && IsLoaded) RestartPolling(); };

        var root = new Grid { Margin = new Thickness(16, 14, 16, 18) };
        root.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        root.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        root.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });

        var controls = BuildControls();
        root.Children.Add(controls);
        busy.Margin = new Thickness(0, 8, 0, 4);
        Grid.SetRow(busy, 1);
        root.Children.Add(busy);

        cpuValue = Ui.Text("—", 22, "Brush.Text", FontWeights.SemiBold);
        cpuDetail = Ui.Text(T("Ожидание измерения", "Waiting for sample"), 10.5, "Brush.TextMuted");
        cpuBar = new ProgressBar { Maximum = 100, Height = 5, Margin = new Thickness(0, 6, 0, 4) };
        cpuChart = new Sparkline { Height = 52, Margin = new Thickness(0, 4, 0, 0) };
        loadValue = Ui.Text("—", 22, "Brush.Text", FontWeights.SemiBold);
        loadDetail = Ui.Text("1 / 5 / 15 min", 10.5, "Brush.TextMuted");
        ramValue = Ui.Text("—", 22, "Brush.Text", FontWeights.SemiBold);
        ramDetail = Ui.Text("", 10.5, "Brush.TextMuted");
        ramBar = new ProgressBar { Maximum = 100, Height = 5, Margin = new Thickness(0, 6, 0, 4), Foreground = new SolidColorBrush(Color.FromRgb(0x7D, 0xB3, 0xFF)) };
        ramChart = new Sparkline { Height = 52, Margin = new Thickness(0, 4, 0, 0), LineColor = Color.FromRgb(0x7D, 0xB3, 0xFF) };
        swapValue = Ui.Text("—", 22, "Brush.Text", FontWeights.SemiBold);
        swapDetail = Ui.Text("", 10.5, "Brush.TextMuted");
        swapBar = new ProgressBar { Maximum = 100, Height = 5, Margin = new Thickness(0, 6, 0, 0), Foreground = new SolidColorBrush(Color.FromRgb(0xFB, 0xBF, 0x24)) };
        uptimeValue = Ui.Text("—", 20, "Brush.Text", FontWeights.SemiBold);
        uptimeDetail = Ui.Text("", 10.5, "Brush.TextMuted");
        netValue = Ui.Text("—", 20, "Brush.Text", FontWeights.SemiBold);
        netDetail = Ui.Text("", 10.5, "Brush.TextMuted", wrap: true);
        tempValue = Ui.Text("—", 20, "Brush.Text", FontWeights.SemiBold);
        tempDetail = Ui.Text(T("Датчики не обнаружены", "No sensors reported"), 10.5, "Brush.TextMuted", wrap: true);
        netChart = new Sparkline { Height = 58, Margin = new Thickness(0, 6, 0, 0), LineColor = Color.FromRgb(0x60, 0xA5, 0xFA) };

        disksPanel = new StackPanel();
        warningsPanel = new StackPanel();
        processesPanel = new StackPanel();
        servicesPanel = new StackPanel();
        dockerPanel = new StackPanel();
        podmanPanel = new StackPanel();
        servicesCount = Ui.Text("", 10.5, "Brush.TextMuted");
        dockerCount = Ui.Text("", 10.5, "Brush.TextMuted");
        podmanCount = Ui.Text("", 10.5, "Brush.TextMuted");
        processesCount = Ui.Text("", 10.5, "Brush.TextMuted");

        tabs.Items.Add(new TabItem { Header = T("Обзор", "Overview"), Content = BuildOverview() });
        tabs.Items.Add(new TabItem { Header = T("Процессы", "Processes"), Content = BuildListTab(processesCount, processesPanel) });
        tabs.Items.Add(new TabItem { Header = T("Службы", "Services"), Content = BuildListTab(servicesCount, servicesPanel) });
        tabs.Items.Add(new TabItem { Header = "Docker", Content = BuildListTab(dockerCount, dockerPanel) });
        tabs.Items.Add(new TabItem { Header = "Podman", Content = BuildListTab(podmanCount, podmanPanel) });
        Grid.SetRow(tabs, 2);
        root.Children.Add(tabs);
        Content = root;
        Loaded += async (_, _) =>
        {
            if (disposed) return;
            active = true;
            RestartPolling();
        };
    }

    UIElement BuildNoProfiles()
    {
        var panel = new StackPanel { HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Center, MaxWidth = 430 };
        panel.Children.Add(new Border
        {
            Width = 64, Height = 64, CornerRadius = new CornerRadius(18), HorizontalAlignment = HorizontalAlignment.Center,
            Background = (Brush)FindResource("Brush.EmeraldBg"), BorderBrush = (Brush)FindResource("Brush.EmeraldBorder"), BorderThickness = new Thickness(1),
            Child = new FluxIcon { Data = (Geometry)FindResource("Icon.NavMonitor"), Width = 28, Height = 28, Foreground = (Brush)FindResource("Brush.Emerald") }
        });
        var title = Ui.Text(T("Нет SSH-профилей для мониторинга", "No SSH profiles for monitoring"), 16, "Brush.Text", FontWeights.SemiBold);
        title.HorizontalAlignment = HorizontalAlignment.Center;
        title.Margin = new Thickness(0, 16, 0, 0);
        panel.Children.Add(title);
        var sub = Ui.Text(T("Создайте SSH-профиль с ключом или агентом. Мониторинг получает реальные данные Linux через OpenSSH и не использует демонстрационные значения.",
            "Create an SSH profile with a key or agent. Monitoring reads real Linux metrics over OpenSSH and never uses demo values."), 12, "Brush.TextMuted", wrap: true);
        sub.TextAlignment = TextAlignment.Center;
        sub.Margin = new Thickness(0, 8, 0, 0);
        panel.Children.Add(sub);
        var button = Ui.Button(T("Открыть SSH-центр", "Open SSH center"), "Icon.NavServer", () => shell.ShowPage(2), primary: true);
        button.HorizontalAlignment = HorizontalAlignment.Center;
        button.Margin = new Thickness(0, 18, 0, 0);
        panel.Children.Add(button);
        return new ScrollViewer
        {
            VerticalScrollBarVisibility = ScrollBarVisibility.Auto,
            HorizontalScrollBarVisibility = ScrollBarVisibility.Disabled,
            Focusable = false,
            Content = Ui.Card(panel, 20, new Thickness(16, 12, 16, 12))
        };
    }

    UIElement BuildControls()
    {
        var card = Ui.Card(null, 12);
        var grid = new Grid();
        grid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        grid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

        var serverWrap = new WrapPanel { VerticalAlignment = VerticalAlignment.Center };
        var serverLabel = Ui.Text(T("Сервер", "Server"), 10.5, "Brush.TextMuted");
        serverLabel.Margin = new Thickness(0, 0, 8, 6);
        serverWrap.Children.Add(serverLabel);
        profileCombo.Margin = new Thickness(0, 0, 12, 6);
        profileCombo.MinWidth = 170;
        profileCombo.MaxWidth = 230;
        serverWrap.Children.Add(profileCombo);
        intervalCombo.Margin = new Thickness(0, 0, 8, 6);
        intervalCombo.MinWidth = 100;
        serverWrap.Children.Add(intervalCombo);
        grid.Children.Add(serverWrap);

        var right = new StackPanel { Orientation = Orientation.Horizontal, HorizontalAlignment = HorizontalAlignment.Right, VerticalAlignment = VerticalAlignment.Center, Margin = new Thickness(8, 0, 0, 6) };
        right.Children.Add(toggleButton);
        right.Children.Add(refreshButton);
        Grid.SetColumn(right, 1);
        grid.Children.Add(right);

        void ArrangeControls(double width)
        {
            bool stacked = width > 0 && width < 620;
            if (stacked)
            {
                grid.ColumnDefinitions[1].Width = new GridLength(0);
                Grid.SetRow(right, 1);
                Grid.SetColumn(right, 0);
                Grid.SetColumnSpan(right, 2);
                right.HorizontalAlignment = HorizontalAlignment.Left;
                right.Margin = new Thickness(0, 4, 0, 0);
            }
            else
            {
                grid.ColumnDefinitions[1].Width = GridLength.Auto;
                Grid.SetRow(right, 0);
                Grid.SetColumn(right, 1);
                Grid.SetColumnSpan(right, 1);
                right.HorizontalAlignment = HorizontalAlignment.Right;
                right.Margin = new Thickness(8, 0, 0, 0);
            }
        }
        card.SizeChanged += (_, _) => ArrangeControls(card.ActualWidth);
        card.Child = grid;
        statusText.FontSize = 10.5;
        statusText.Foreground = (Brush)FindResource("Brush.TextMuted");
        statusText.Margin = new Thickness(2, 7, 0, 0);
        statusText.TextWrapping = TextWrapping.Wrap;
        statusText.Text = T("Получение данных…", "Loading data…");
        var stack = new StackPanel();
        stack.Children.Add(card);
        stack.Children.Add(statusText);
        stack.Margin = new Thickness(0, 0, 0, 8);
        return stack;
    }

    UIElement BuildOverview()
    {
        var scroll = new ScrollViewer { VerticalScrollBarVisibility = ScrollBarVisibility.Auto, HorizontalScrollBarVisibility = ScrollBarVisibility.Disabled, Padding = new Thickness(0, 10, 4, 4) };
        var panel = new StackPanel();
        var wrap = new WrapPanel { Margin = new Thickness(0, 0, 0, 8) };
        wrap.Children.Add(MetricCard("CPU", cpuValue, cpuDetail, cpuBar, cpuChart, 250));
        wrap.Children.Add(MetricCard(T("Load Average", "Load Average"), loadValue, loadDetail, null, null, 180));
        wrap.Children.Add(MetricCard("RAM", ramValue, ramDetail, ramBar, ramChart, 250));
        wrap.Children.Add(MetricCard("Swap", swapValue, swapDetail, swapBar, null, 180));
        wrap.Children.Add(MetricCard(T("Время работы", "Uptime"), uptimeValue, uptimeDetail, null, null, 180));
        wrap.Children.Add(MetricCard(T("Температура", "Temperature"), tempValue, tempDetail, null, null, 220));
        panel.Children.Add(wrap);

        var netCard = Ui.Card(null, 16, new Thickness(0, 0, 0, 10));
        var netStack = new StackPanel();
        netStack.Children.Add(Ui.Text(T("Сетевой трафик", "Network traffic"), 12.5, "Brush.Text", FontWeights.SemiBold));
        netStack.Children.Add(netValue);
        netStack.Children.Add(netDetail);
        netStack.Children.Add(netChart);
        netCard.Child = netStack;
        panel.Children.Add(netCard);

        var diskCard = Ui.Card(null, 16, new Thickness(0, 0, 0, 10));
        var diskStack = new StackPanel();
        diskStack.Children.Add(Ui.Text(T("Дисковое пространство", "Disk space"), 12.5, "Brush.Text", FontWeights.SemiBold));
        diskStack.Children.Add(disksPanel);
        diskCard.Child = diskStack;
        panel.Children.Add(diskCard);

        var warnCard = Ui.Card(null, 14, new Thickness(0, 0, 0, 10));
        var warnStack = new StackPanel();
        warnStack.Children.Add(Ui.Text(T("Предупреждения и недоступные показатели", "Warnings and unavailable metrics"), 11.5, "Brush.TextSecondary", FontWeights.Medium));
        warnStack.Children.Add(warningsPanel);
        warnCard.Child = warnStack;
        panel.Children.Add(warnCard);
        scroll.Content = panel;
        return scroll;
    }

    static Border MetricCard(string title, TextBlock value, TextBlock detail, ProgressBar? bar, Sparkline? chart, double width)
    {
        var stack = new StackPanel();
        stack.Children.Add(Ui.Text(title, 10.5, "Brush.TextMuted", FontWeights.Medium));
        stack.Children.Add(value);
        if (bar is not null) stack.Children.Add(bar);
        if (chart is not null) stack.Children.Add(chart);
        stack.Children.Add(detail);
        var card = Ui.Card(stack, 14, new Thickness(0, 0, 8, 8));
        card.Width = width;
        return card;
    }

    UIElement BuildListTab(TextBlock count, StackPanel rows)
    {
        var grid = new Grid { Margin = new Thickness(0, 10, 0, 0) };
        grid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        grid.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });
        count.Margin = new Thickness(2, 0, 0, 6);
        grid.Children.Add(count);
        var scroll = new ScrollViewer { VerticalScrollBarVisibility = ScrollBarVisibility.Auto, HorizontalScrollBarVisibility = ScrollBarVisibility.Disabled, Content = rows };
        Grid.SetRow(scroll, 1);
        grid.Children.Add(scroll);
        return grid;
    }

    Profile? SelectedProfile => profileCombo.SelectedItem as Profile;

    void TogglePolling()
    {
        if (active) StopPolling();
        else { active = true; RestartPolling(); }
    }

    void StopPolling()
    {
        active = false;
        try { pollCts?.Cancel(); } catch { }
        toggleButton.Content = T("Продолжить", "Resume");
        statusText.Text = T("Мониторинг приостановлен", "Monitoring paused");
    }

    void RestartPolling()
    {
        try { pollCts?.Cancel(); } catch { }
        pollCts = new CancellationTokenSource();
        var token = pollCts.Token;
        toggleButton.Content = T("Пауза", "Pause");
        session.Reset();
        cpuHistory.Clear(); ramHistory.Clear(); rxHistory.Clear(); txHistory.Clear();
        lastSnapshot = null;
        pollTask = PollLoopAsync(token);
    }

    async Task PollLoopAsync(CancellationToken ct)
    {
        while (!ct.IsCancellationRequested && !disposed && active)
        {
            await SampleOnceAsync(false, ct);
            if (ct.IsCancellationRequested) break;
            int seconds = intervals[Math.Clamp(intervalCombo.SelectedIndex, 0, intervals.Length - 1)];
            try { await Task.Delay(TimeSpan.FromSeconds(seconds), ct); }
            catch (OperationCanceledException) { break; }
        }
    }

    async Task SampleOnceAsync(bool manual, CancellationToken ct = default)
    {
        var profile = SelectedProfile;
        if (profile is null) return;
        if (busy.Visibility == Visibility.Visible && !manual && pollTask is not null) { }
        busy.Visibility = Visibility.Visible;
        statusText.Foreground = (Brush)FindResource("Brush.TextMuted");
        statusText.Text = T("Обновление данных…", "Refreshing data…");
        try
        {
            var snapshot = await session.SampleAsync(profile, shell.State, shell.KnownHostsPath, ct);
            if (disposed || ct.IsCancellationRequested) return;
            Apply(snapshot);
        }
        catch (OperationCanceledException) { }
        catch (Exception e)
        {
            if (disposed) return;
            statusText.Foreground = (Brush)FindResource("Brush.Danger");
            statusText.Text = T("Ошибка получения данных: ", "Failed to collect data: ") + e.Message;
            if (manual) shell.Alert(T("Ошибка мониторинга", "Monitoring error"), e.Message);
        }
        finally
        {
            if (!disposed) busy.Visibility = Visibility.Collapsed;
        }
    }

    void Apply(MonitorSnapshot s)
    {
        lastSnapshot = s;
        statusText.Foreground = (Brush)FindResource("Brush.Emerald");
        statusText.Text = T("Данные обновлены ", "Data updated ") + s.Timestamp.ToString("HH:mm:ss") + "  ·  " + (SelectedProfile?.Target ?? "");
        var accent = (Brush)FindResource("Brush.Emerald");
        if (s.CpuPercent is double cpu)
        {
            cpuValue.Text = cpu.ToString("0.0") + "%";
            cpuBar.Value = cpu;
            cpuBar.Foreground = cpu >= 90 ? (Brush)FindResource("Brush.Danger") : cpu >= 75 ? (Brush)FindResource("Brush.Warning") : accent;
            cpuDetail.Text = T("Загрузка процессора", "Processor usage");
            cpuHistory.Add(cpu);
            cpuChart.SetValues(cpuHistory);
        }
        else
        {
            cpuValue.Text = "—";
            cpuDetail.Text = T("Ожидание второго измерения", "Waiting for second sample");
        }
        loadValue.Text = $"{s.Load1:0.00}  {s.Load5:0.00}  {s.Load15:0.00}";
        loadDetail.Text = "1 / 5 / 15 min";

        ramValue.Text = s.Memory.RamPercent.ToString("0.0") + "%";
        ramBar.Value = s.Memory.RamPercent;
        ramDetail.Text = $"{FormatKb(s.Memory.TotalKb - s.Memory.AvailableKb)} / {FormatKb(s.Memory.TotalKb)}";
        ramHistory.Add(s.Memory.RamPercent);
        ramChart.SetValues(ramHistory);
        if (s.Memory.SwapTotalKb > 0)
        {
            swapValue.Text = s.Memory.SwapPercent.ToString("0.0") + "%";
            swapBar.Value = s.Memory.SwapPercent;
            swapDetail.Text = $"{FormatKb(s.Memory.SwapTotalKb - s.Memory.SwapFreeKb)} / {FormatKb(s.Memory.SwapTotalKb)}";
        }
        else
        {
            swapValue.Text = "—";
            swapBar.Value = 0;
            swapDetail.Text = T("Swap не настроен", "Swap is not configured");
        }
        var up = TimeSpan.FromSeconds(Math.Max(0, s.UptimeSeconds));
        uptimeValue.Text = $"{(int)up.TotalDays}{T("д", "d")} {up.Hours:00}:{up.Minutes:00}";
        uptimeDetail.Text = SelectedProfile?.Target ?? "";
        tempValue.Text = s.Temperatures.Count > 0 ? s.Temperatures.Max(t => t.Celsius).ToString("0.0") + "°C" : "—";
        tempDetail.Text = s.Temperatures.Count == 0 ? T("Датчики не обнаружены", "No sensors reported") :
            string.Join("  ·  ", s.Temperatures.Take(4).Select(t => t.Source + " " + t.Celsius.ToString("0.0") + "°C"));
        netValue.Text = (s.RxRate is double rx ? FormatRate(rx) : "—") + "  ↓    " + (s.TxRate is double tx ? FormatRate(tx) : "—") + "  ↑";
        netDetail.Text = T("Принято ", "Received ") + FormatBytes(s.RxBytes) + "  ·  " + T("Отправлено ", "Sent ") + FormatBytes(s.TxBytes) +
            (s.Interfaces.Count > 0 ? "  ·  " + string.Join(", ", s.Interfaces.Where(i => i.Name != "lo").Take(3).Select(i => i.Name)) : "");
        if (s.RxRate is double r1) rxHistory.Add(r1);
        if (s.TxRate is double r2) txHistory.Add(r2);
        netChart.SetValues(rxHistory.Concat(txHistory).ToList());

        RenderDisks(s.Disks);
        RenderWarnings(s.Warnings);
        RenderProcesses(s.Processes);
        RenderServices(s);
        RenderContainers(dockerPanel, dockerCount, "docker", s.Docker, s.Warnings);
        RenderContainers(podmanPanel, podmanCount, "podman", s.Podman, s.Warnings);
    }

    void RenderDisks(List<DiskStat> disks)
    {
        disksPanel.Children.Clear();
        if (disks.Count == 0)
        {
            disksPanel.Children.Add(Ui.Text(T("Данные о дисках недоступны", "Disk data unavailable"), 11, "Brush.TextMuted"));
            return;
        }
        foreach (var d in disks)
        {
            var stack = new StackPanel { Margin = new Thickness(0, 8, 0, 2) };
            var row = new Grid();
            row.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            row.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            var mount = Ui.Text(d.Mount + "  ·  " + d.FileSystem, 11, "Brush.Text", FontWeights.Medium, wrap: true);
            mount.Margin = new Thickness(0, 0, 10, 0);
            row.Children.Add(mount);
            var right = Ui.Text($"{d.Percent}%  ·  {FormatKb(d.UsedKb)} / {FormatKb(d.TotalKb)}", 10.5, "Brush.TextSecondary", wrap: true);
            right.HorizontalAlignment = HorizontalAlignment.Right;
            right.TextAlignment = TextAlignment.Right;
            Grid.SetColumn(right, 1);
            row.Children.Add(right);
            stack.Children.Add(row);
            stack.Children.Add(new ProgressBar
            {
                Maximum = 100, Value = d.Percent, Height = 5, Margin = new Thickness(0, 5, 0, 0),
                Foreground = (Brush)FindResource(d.Percent >= 90 ? "Brush.Danger" : d.Percent >= 75 ? "Brush.Warning" : "Brush.Emerald")
            });
            disksPanel.Children.Add(stack);
        }
    }

    void RenderWarnings(List<string> warnings)
    {
        warningsPanel.Children.Clear();
        if (warnings.Count == 0)
        {
            warningsPanel.Children.Add(Ui.Text(T("Все показатели доступны.", "All metrics are available."), 11, "Brush.TextMuted"));
            return;
        }
        foreach (var w in warnings.Distinct().Take(12))
            warningsPanel.Children.Add(Ui.Text("•  " + w, 10.5, "Brush.Warning", wrap: true));
    }

    void RenderProcesses(List<ProcessStat> processes)
    {
        processesPanel.Children.Clear();
        processesCount.Text = T("Процессов в выборке: ", "Processes sampled: ") + processes.Count + "  ·  " + T("сортировка по CPU", "sorted by CPU");
        var header = BuildProcessRow(new ProcessStat(0, T("PID", "PID"), 0, 0, T("ИМЯ / КОМАНДА", "NAME / COMMAND")), true);
        processesPanel.Children.Add(header);
        foreach (var p in processes)
        {
            var row = new Border
            {
                BorderBrush = (Brush)FindResource("Brush.Border"), BorderThickness = new Thickness(0, 1, 0, 0),
                Padding = new Thickness(0, 6, 0, 6), Child = BuildProcessRow(p, false)
            };
            processesPanel.Children.Add(row);
        }
    }

    FrameworkElement BuildProcessRow(ProcessStat p, bool header)
    {
        var grid = new Grid();
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(56) });
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(58) });
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(58) });
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1.5, GridUnitType.Star) });
        string brush = header ? "Brush.TextMuted" : "Brush.Text";
        string secondary = header ? "Brush.TextMuted" : "Brush.TextSecondary";
        var pid = Ui.Text(header ? "PID" : p.Pid.ToString(), 10.5, secondary);
        pid.FontFamily = new FontFamily("Cascadia Mono, Consolas");
        grid.Children.Add(pid);
        var name = Ui.Text(header ? T("ИМЯ", "NAME") : p.Name, 11, brush, header ? FontWeights.SemiBold : FontWeights.Medium, wrap: true);
        name.Margin = new Thickness(0, 0, 8, 0);
        Grid.SetColumn(name, 1); grid.Children.Add(name);
        var cpu = Ui.Text(header ? "CPU %" : p.CpuPercent.ToString("0.0"), 10.5, secondary);
        Grid.SetColumn(cpu, 2); grid.Children.Add(cpu);
        var mem = Ui.Text(header ? "MEM %" : p.MemoryPercent.ToString("0.0"), 10.5, secondary);
        Grid.SetColumn(mem, 3); grid.Children.Add(mem);
        var cmd = Ui.Text(header ? T("КОМАНДА", "COMMAND") : p.Command, 10, "Brush.TextMuted", wrap: true);
        cmd.FontFamily = new FontFamily("Cascadia Mono, Consolas");
        Grid.SetColumn(cmd, 4); grid.Children.Add(cmd);
        return grid;
    }

    void RenderServices(MonitorSnapshot s)
    {
        servicesPanel.Children.Clear();
        servicesCount.Text = T("Служб: ", "Services: ") + s.Services.Count;
        if (s.Services.Count == 0)
        {
            servicesPanel.Children.Add(Ui.Text(T("systemd или список служб недоступен на сервере.", "systemd or service list is unavailable on the server."), 11.5, "Brush.TextMuted"));
            return;
        }
        foreach (var svc in s.Services)
        {
            var grid = new Grid { Margin = new Thickness(0, 0, 0, 5) };
            grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            grid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            var left = new StackPanel { Margin = new Thickness(0, 0, 12, 0) };
            left.Children.Add(Ui.Text(svc.Unit, 11.5, "Brush.Text", FontWeights.Medium, wrap: true));
            left.Children.Add(Ui.Text(svc.Description, 10.5, "Brush.TextMuted", wrap: true));
            grid.Children.Add(left);
            var right = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
            right.Children.Add(Ui.Badge(svc.Active + " / " + svc.Sub, danger: svc.Active == "failed", warning: svc.Active == "activating"));
            var logs = Ui.Button(T("Логи", "Logs"), "Icon.NavBook", () => _ = ShowServiceLogsAsync(svc.Unit), small: true);
            logs.Margin = new Thickness(7, 0, 0, 0);
            right.Children.Add(logs);
            Grid.SetColumn(right, 1);
            grid.Children.Add(right);
            servicesPanel.Children.Add(Ui.Card(grid, 9));
        }
    }

    void RenderContainers(StackPanel panel, TextBlock count, string engine, List<ContainerStat> containers, List<string> warnings)
    {
        panel.Children.Clear();
        string warning = warnings.FirstOrDefault(w => w.StartsWith(engine + ":", StringComparison.OrdinalIgnoreCase)) ?? "";
        count.Text = T("Контейнеров: ", "Containers: ") + containers.Count + (warning.Length > 0 ? "  ·  " + warning : "");
        if (containers.Count == 0)
        {
            panel.Children.Add(Ui.Text(T("Контейнеры не найдены или CLI недоступен.", "No containers found or CLI is unavailable."), 11.5, "Brush.TextMuted"));
            return;
        }
        foreach (var c in containers)
        {
            var stack = new StackPanel();
            var top = new Grid();
            top.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            top.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            var nameImage = Ui.Text(c.Name + "  ·  " + c.Image, 11.5, "Brush.Text", FontWeights.Medium, wrap: true);
            nameImage.Margin = new Thickness(0, 0, 10, 0);
            top.Children.Add(nameImage);
            var state = Ui.Text(c.Status, 10.5, "Brush.TextMuted", wrap: true);
            state.HorizontalAlignment = HorizontalAlignment.Right;
            state.TextAlignment = TextAlignment.Right;
            Grid.SetColumn(state, 1);
            top.Children.Add(state);
            stack.Children.Add(top);
            stack.Children.Add(Ui.Text($"ID {c.Id[..Math.Min(12, c.Id.Length)]}  ·  CPU {c.Cpu}  ·  MEM {c.Memory} ({c.MemoryPercent})", 10.5, "Brush.TextSecondary", wrap: true));
            var buttons = new WrapPanel { Margin = new Thickness(0, 7, 0, 0) };
            buttons.Children.Add(ActionButton(T("Логи", "Logs"), () => _ = ShowContainerLogsAsync(engine, c)));
            if (!c.IsRunning)
            {
                buttons.Children.Add(ActionButton(T("Запустить", "Start"), () => _ = ContainerActionAsync(engine, c, "start", T("Запустить", "Start"))));
                buttons.Children.Add(ActionButton(T("Перезапустить", "Restart"), () => _ = ContainerActionAsync(engine, c, "restart", T("Перезапустить", "Restart"))));
            }
            else
            {
                buttons.Children.Add(ActionButton(T("Остановить", "Stop"), () => _ = ContainerActionAsync(engine, c, "stop", T("Остановить", "Stop")), danger: true));
                buttons.Children.Add(ActionButton(T("Перезапустить", "Restart"), () => _ = ContainerActionAsync(engine, c, "restart", T("Перезапустить", "Restart"))));
            }
            stack.Children.Add(buttons);
            panel.Children.Add(Ui.Card(stack, 11, new Thickness(0, 0, 0, 6)));
        }
    }

    static Button ActionButton(string text, Action click, bool danger = false)
    {
        var b = Ui.Button(text, null, click, small: true, iconBrushKey: danger ? "Brush.Danger" : null);
        b.Margin = new Thickness(0, 0, 6, 5);
        return b;
    }

    async Task ShowServiceLogsAsync(string unit)
    {
        var profile = SelectedProfile;
        if (profile is null) return;
        try
        {
            string logs = await MonitorSession.FetchServiceLogsAsync(profile, shell.State, shell.KnownHostsPath, unit);
            new TextViewerWindow(shell, unit, logs, profile.Target + "  ·  journalctl -n 200") { Owner = Window.GetWindow(this) }.ShowDialog();
        }
        catch (Exception e) { shell.Alert(T("Не удалось получить логи", "Could not fetch logs"), e.Message); }
    }

    async Task ShowContainerLogsAsync(string engine, ContainerStat c)
    {
        var profile = SelectedProfile;
        if (profile is null) return;
        try
        {
            string logs = await MonitorSession.FetchContainerLogsAsync(profile, shell.State, shell.KnownHostsPath, engine, c.Id);
            new TextViewerWindow(shell, c.Name, logs, profile.Target + "  ·  " + engine + " logs --tail 200") { Owner = Window.GetWindow(this) }.ShowDialog();
        }
        catch (Exception e) { shell.Alert(T("Не удалось получить логи", "Could not fetch logs"), e.Message); }
    }

    async Task ContainerActionAsync(string engine, ContainerStat c, string action, string title)
    {
        var profile = SelectedProfile;
        if (profile is null) return;
        if (!shell.Confirm(title, title + " " + engine + " · " + c.Name + "?\n" + T("Операция изменит состояние контейнера.", "This changes the container state."), T("Подтвердить", "Confirm"))) return;
        try
        {
            await MonitorSession.ContainerActionAsync(profile, shell.State, shell.KnownHostsPath, engine, action, c.Id);
            shell.Notify(T("Операция выполнена", "Operation completed"), engine + " · " + c.Name);
            await SampleOnceAsync(true);
        }
        catch (Exception e) { shell.Alert(T("Ошибка контейнера", "Container error"), e.Message); }
    }

    static string FormatKb(long kb)
    {
        double gb = kb / 1048576.0;
        if (gb >= 1) return gb.ToString("0.0") + " GiB";
        double mb = kb / 1024.0;
        return mb >= 1 ? mb.ToString("0.0") + " MiB" : kb + " KiB";
    }

    static string FormatBytes(long bytes)
    {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1048576) return (bytes / 1024.0).ToString("0.0") + " KiB";
        if (bytes < 1073741824L) return (bytes / 1048576.0).ToString("0.0") + " MiB";
        return (bytes / 1073741824.0).ToString("0.00") + " GiB";
    }

    static string FormatRate(double bytesPerSecond) => FormatBytes((long)Math.Max(0, bytesPerSecond)) + "/s";

    public void Dispose()
    {
        if (disposed) return;
        disposed = true;
        active = false;
        try { pollCts?.Cancel(); } catch { }
        try { pollCts?.Dispose(); } catch { }
    }
}
