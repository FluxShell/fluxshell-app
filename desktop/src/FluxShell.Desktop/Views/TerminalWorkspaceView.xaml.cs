using System.IO;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Threading;
using FluxShell.Desktop.Controls;
using FluxShell.Desktop.Services;

namespace FluxShell.Desktop.Views;

public partial class TerminalWorkspaceView : UserControl
{
    readonly MainWindow shell;
    readonly Dictionary<TabItem, string> sessions = new();
    int number;

    internal bool HasSessions => Tabs.Items.Count > 0;
    internal IReadOnlyList<string> OpenKeys => sessions.Values.ToList();

    internal TerminalWorkspaceView(MainWindow shell)
    {
        this.shell = shell;
        InitializeComponent();
        Tabs.SelectionChanged += (_, _) => Dispatcher.BeginInvoke(() => ActiveTerminal()?.Focus());
        SizeChanged += (_, _) => UpdateEmptyLayout();
        Loaded += (_, _) => UpdateEmptyLayout();
        ApplyLanguage();
        UpdateEmpty();
    }

    void UpdateEmptyLayout()
    {
        if (EmptyStack is null) return;
        bool tight = ActualHeight > 0 && ActualHeight < 420;
        EmptyStack.Margin = tight ? new Thickness(18, 10, 18, 10) : new Thickness(32);
        EmptyIconBadge.Width = EmptyIconBadge.Height = tight ? 56 : 78;
        EmptyIconGlyph.Width = EmptyIconGlyph.Height = tight ? 26 : 34;
        EmptyTitle.Margin = tight ? new Thickness(0, 10, 0, 0) : new Thickness(0, 18, 0, 0);
        EmptyTitle.FontSize = tight ? 17 : 20;
        EmptySubtitle.Margin = tight ? new Thickness(0, 6, 0, 0) : new Thickness(0, 8, 0, 0);
        EmptyLaunchButton.Margin = tight ? new Thickness(0, 12, 0, 0) : new Thickness(0, 20, 0, 0);
        EmptyFooter.Margin = tight ? new Thickness(0, 8, 0, 0) : new Thickness(0, 16, 0, 0);
    }

    string T(string ru, string en) => shell.T(ru, en);

    internal void ApplyLanguage()
    {
        ToolbarHint.Text = T("Новая вкладка:", "New tab:");
        SetButton(NewPsButton, "PowerShell", "Icon.NavTerminal");
        SetButton(NewCmdButton, "CMD", "Icon.NavCommands");
        SetButton(NewWslButton, "WSL", "Icon.NavGlobe");
        CopyButton.Content = new FluxIcon
        {
            Data = (Geometry)FindResource("Icon.SftpCopy"),
            Width = 15,
            Height = 15,
            Foreground = (Brush)FindResource("Brush.TextSecondary")
        };
        PasteButton.Content = new FluxIcon
        {
            Data = (Geometry)FindResource("Icon.ToolsPaste"),
            Width = 15,
            Height = 15,
            Foreground = (Brush)FindResource("Brush.TextSecondary")
        };
        CopyButton.ToolTip = T("Копировать выделение (Ctrl+Shift+C)", "Copy selection (Ctrl+Shift+C)");
        PasteButton.ToolTip = T("Вставить (Ctrl+Shift+V)", "Paste (Ctrl+Shift+V)");
        EmptyTitle.Text = T("Нет активных терминальных сессий", "No active terminal sessions");
        EmptySubtitle.Text = T(
            "Откройте новую вкладку PowerShell, CMD, WSL или подключитесь к SSH-профилю. Сессии работают в изолированных псевдоконсолях ConPTY.",
            "Open a new PowerShell, CMD, WSL tab or connect to an SSH profile. Sessions run in isolated ConPTY pseudoconoles.");
        EmptyLaunchButton.Content = PrimaryContent(T("Новая сессия", "New session") + " · " + shell.State.DefaultShell, "Icon.UiTerminal");
        EmptyFooter.Text = "ConPTY  ·  UTF-8  ·  Windows x64";
    }

    static StackPanel IconText(string text, string iconKey, Brush iconBrush)
    {
        var panel = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
        panel.Children.Add(new FluxIcon
        {
            Data = (Geometry)Application.Current.FindResource(iconKey),
            Width = 14,
            Height = 14,
            Foreground = iconBrush,
            Margin = new Thickness(0, 0, 6, 0)
        });
        panel.Children.Add(new TextBlock { Text = text, FontSize = 11.5, VerticalAlignment = VerticalAlignment.Center });
        return panel;
    }

    static StackPanel PrimaryContent(string text, string iconKey) =>
        IconText(text, iconKey, new SolidColorBrush(Color.FromRgb(6, 19, 13)));

    void SetButton(Button button, string text, string iconKey)
    {
        button.Content = IconText(text, iconKey, (Brush)FindResource("Brush.Emerald"));
    }

    internal void Open(string key)
    {
        string label = shell.SessionLabel(key) + " " + ++number;
        var tab = new TabItem();
        var header = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
        var dot = new Border
        {
            Width = 7,
            Height = 7,
            CornerRadius = new CornerRadius(3.5),
            Background = (Brush)FindResource("Brush.Emerald"),
            VerticalAlignment = VerticalAlignment.Center,
            Margin = new Thickness(0, 0, 7, 0)
        };
        var title = new TextBlock
        {
            Text = label,
            VerticalAlignment = VerticalAlignment.Center,
            MaxWidth = 170,
            TextTrimming = TextTrimming.CharacterEllipsis
        };
        var close = new Button
        {
            Style = (Style)FindResource("Button.TabClose"),
            Margin = new Thickness(7, 0, 0, 0),
            ToolTip = T("Закрыть вкладку", "Close tab"),
            Content = new FluxIcon
            {
                Data = (Geometry)FindResource("Icon.TabClose"),
                Width = 11,
                Height = 11,
                Foreground = (Brush)FindResource("Brush.TextMuted")
            }
        };
        close.Click += (_, _) => shell.Guard(() => CloseTab(tab));
        header.Children.Add(dot);
        header.Children.Add(title);
        header.Children.Add(close);
        tab.Header = header;
        sessions.Add(tab, key);
        Tabs.Items.Add(tab);
        AttachTerminal(tab, key, dot, title, 0);
        Tabs.SelectedItem = tab;
        UpdateEmpty();
    }

    (string Exe, string Args, IReadOnlyDictionary<string, string>? Env, string? ConfigPath) BuildProcess(string key)
    {
        var profile = shell.State.Profiles.FirstOrDefault(s => s.Id.ToString() == key);
        if (profile is not null)
        {
            string? remote = profile.PersistentTmux ? SshCommand.InteractiveTmuxCommand(profile) : null;
            var launch = SshCommand.BuildLaunch(profile, shell.State, interactive: true, remoteCommand: remote, knownHostsPath: shell.KnownHostsPath);
            return (SshCommand.SshExe, WindowsArguments.Encode(launch.Arguments), launch.Environment, launch.ConfigPath);
        }
        string exe = Path.Combine(Environment.SystemDirectory, key switch
        {
            "PowerShell" => @"WindowsPowerShell\v1.0\powershell.exe",
            "CMD" => "cmd.exe",
            "WSL" => "wsl.exe",
            _ => throw new InvalidDataException(key)
        });
        string shellArgs = key == "PowerShell" ? "-NoLogo" : "";
        return (exe, shellArgs, null, null);
    }

    void AttachTerminal(TabItem tab, string key, Border dot, TextBlock title, int attempt)
    {
        if (!sessions.ContainsKey(tab)) return;
        var profile = shell.State.Profiles.FirstOrDefault(s => s.Id.ToString() == key);
        TerminalView view;
        try
        {
            var (exe, args, env, configPath) = BuildProcess(key);
            view = new TerminalView(exe, args, shell.State.FontSize, env, configPath);
        }
        catch (Exception e)
        {
            dot.Background = (Brush)FindResource("Brush.Danger");
            title.Opacity = 0.7;
            tab.ToolTip = T("Не удалось запустить сессию: ", "Could not start session: ") + e.Message;
            UpdateToolButtons();
            return;
        }
        dot.Background = (Brush)FindResource("Brush.Emerald");
        title.Opacity = 1;
        tab.ToolTip = shell.SessionDescription(key);
        view.Ended += () => Dispatcher.BeginInvoke(() =>
        {
            if (!sessions.ContainsKey(tab)) return;
            int allowed = profile?.PersistentTmux == true ? Math.Max(0, profile.ReconnectAttempts) : 0;
            if (attempt < allowed)
            {
                dot.Background = new SolidColorBrush(Color.FromRgb(0xFB, 0xBF, 0x24));
                title.Opacity = 0.85;
                tab.ToolTip = T($"Переподключение tmux ({attempt + 1}/{allowed})…", $"Reconnecting tmux ({attempt + 1}/{allowed})…");
                var timer = new DispatcherTimer { Interval = TimeSpan.FromSeconds(2) };
                timer.Tick += (_, _) =>
                {
                    timer.Stop();
                    if (!sessions.ContainsKey(tab)) return;
                    if (tab.Content is TerminalView old) old.Dispose();
                    AttachTerminal(tab, key, dot, title, attempt + 1);
                };
                timer.Start();
            }
            else
            {
                dot.Background = (Brush)FindResource("Brush.TextMuted");
                title.Opacity = 0.6;
                tab.ToolTip = T("Сессия завершена", "Session ended");
                UpdateToolButtons();
            }
        });
        tab.Content = view;
        if (Tabs.SelectedItem == tab) view.Focus();
    }

    TerminalView? ActiveTerminal() => (Tabs.SelectedItem as TabItem)?.Content as TerminalView;

    void CloseTab(TabItem tab)
    {
        if (!sessions.Remove(tab, out _))
        {
            return;
        }
        Tabs.Items.Remove(tab);
        if (tab.Content is TerminalView terminal)
        {
            terminal.Dispose();
        }
        UpdateEmpty();
        if (Tabs.Items.Count == 0)
        {
            shell.ShowPage(0);
        }
    }

    internal void CloseAll()
    {
        foreach (var tab in sessions.Keys.ToList())
        {
            if (tab.Content is TerminalView terminal)
            {
                terminal.Dispose();
            }
        }
        sessions.Clear();
        Tabs.Items.Clear();
    }

    internal void FocusSelected()
    {
        Dispatcher.BeginInvoke(DispatcherPriority.Input, new Action(() => ActiveTerminal()?.Focus()));
    }

    void UpdateEmpty()
    {
        bool has = HasSessions;
        Tabs.Visibility = has ? Visibility.Visible : Visibility.Collapsed;
        EmptyPanel.Visibility = has ? Visibility.Collapsed : Visibility.Visible;
        UpdateToolButtons();
    }

    void UpdateToolButtons()
    {
        CopyButton.IsEnabled = HasSessions;
        PasteButton.IsEnabled = HasSessions;
    }

    void NewPs_Click(object sender, RoutedEventArgs e) => shell.OpenSession("PowerShell");

    void NewCmd_Click(object sender, RoutedEventArgs e) => shell.OpenSession("CMD");

    void NewWsl_Click(object sender, RoutedEventArgs e) => shell.OpenSession("WSL");

    void EmptyLaunch_Click(object sender, RoutedEventArgs e) => shell.OpenSession(shell.State.DefaultShell);

    void Copy_Click(object sender, RoutedEventArgs e) => shell.Guard(() => ActiveTerminal()?.Copy());

    void Paste_Click(object sender, RoutedEventArgs e) => shell.Guard(() => ActiveTerminal()?.Paste());
}
