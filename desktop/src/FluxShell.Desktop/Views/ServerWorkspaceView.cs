using System.IO;
using System.Text;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using FluxShell.Desktop.Controls;
using FluxShell.Desktop.Services;

namespace FluxShell.Desktop.Views;

internal sealed class ServerWorkspaceView : UserControl, IDisposable
{
    readonly MainWindow shell;
    readonly Profile profile;
    readonly bool russian;
    readonly TabControl tabs = new();
    readonly Grid terminalHost = new();
    readonly RemoteBrowserControl remoteBrowser;
    readonly TransferQueueControl transferQueue;
    readonly MonitoringView monitoring;
    readonly AiView ai;
    readonly CodeEditorControl editor;
    readonly TextBox editorPathBox = new();
    readonly TextBlock terminalStatus = new();
    TerminalView? terminal;
    bool disposed;
    string T(string ru, string en) => russian ? ru : en;

    public ServerWorkspaceView(MainWindow shell, Profile profile)
    {
        this.shell = shell;
        this.profile = profile;
        russian = shell.State.Russian;
        Background = Brushes.Transparent;
        Foreground = (Brush)FindResource("Brush.Text");
        FontFamily = new FontFamily("Segoe UI Variable Text, Segoe UI");

        var scroll = new ScrollViewer
        {
            VerticalScrollBarVisibility = ScrollBarVisibility.Auto,
            HorizontalScrollBarVisibility = ScrollBarVisibility.Disabled,
            Focusable = false
        };
        var root = new Grid { Margin = new Thickness(20, 12, 24, 16) };
        root.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        root.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });
        tabs.MinHeight = 320;

        // Header
        var headerCard = Ui.Card(null, 12, new Thickness(0, 0, 0, 10));
        var header = new Grid();
        header.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        header.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        header.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        header.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        header.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        var back = Ui.Button(T("Назад в SSH-центр", "Back to SSH center"), "Icon.NavBack", () => shell.ShowPage(2), small: true);
        header.Children.Add(back);
        var info = new StackPanel { Margin = new Thickness(14, 0, 10, 0), VerticalAlignment = VerticalAlignment.Center };
        info.Children.Add(Ui.Text(profile.Name, 13.5, "Brush.Text", FontWeights.SemiBold, wrap: true));
        string jump = profile.JumpProfileId is Guid jid ? shell.State.Profiles.FirstOrDefault(p => p.Id == jid)?.Name ?? "" : "";
        string details = profile.Target + "  ·  " + (SshAuthMode.Effective(profile) switch
        {
            "password" => T("пароль SSH (DPAPI)", "SSH password (DPAPI)"),
            "key" => T("ключ ", "key ") + Path.GetFileName(profile.Key) +
                     (!string.IsNullOrEmpty(profile.EncryptedPassphrase) ? T(" · парольная фраза DPAPI", " · passphrase DPAPI") : ""),
            _ => "SSH Agent"
        });
        if (jump.Length > 0) details += "  ·  ProxyJump " + jump;
        if (profile.PersistentTmux) details += "  ·  tmux " + (string.IsNullOrWhiteSpace(profile.TmuxSession) ? Profile.DefaultTmuxSession(profile.Name) : profile.TmuxSession);
        info.Children.Add(Ui.Text(details, 10.5, "Brush.TextMuted", wrap: true));
        Grid.SetColumn(info, 1);
        header.Children.Add(info);
        var badges = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
        badges.Children.Add(Ui.Badge(T("Единое рабочее пространство", "Unified workspace")));
        Grid.SetColumn(badges, 2);
        header.Children.Add(badges);
        void ArrangeHeader(double width)
        {
            bool stacked = width > 0 && width < 680;
            if (stacked)
            {
                Grid.SetRow(info, 1); Grid.SetColumn(info, 0); Grid.SetColumnSpan(info, 3);
                info.Margin = new Thickness(0, 10, 0, 0);
                badges.HorizontalAlignment = HorizontalAlignment.Right;
            }
            else
            {
                Grid.SetRow(info, 0); Grid.SetColumn(info, 1); Grid.SetColumnSpan(info, 1);
                info.Margin = new Thickness(14, 0, 10, 0);
                badges.HorizontalAlignment = HorizontalAlignment.Stretch;
            }
        }
        header.SizeChanged += (_, _) => ArrangeHeader(header.ActualWidth);
        headerCard.Child = header;
        root.Children.Add(headerCard);

        remoteBrowser = new RemoteBrowserControl(shell, profile);
        transferQueue = new TransferQueueControl(shell);
        monitoring = new MonitoringView(shell, profile);
        ai = new AiView(shell, profile);
        editor = new CodeEditorControl(russian, "");
        remoteBrowser.ExternalEditorRequested += path => _ = OpenEditorAsync(path);

        tabs.Items.Add(new TabItem { Header = T("Терминал", "Terminal"), Content = BuildTerminalTab() });
        tabs.Items.Add(new TabItem { Header = "SFTP", Content = BuildSftpTab() });
        tabs.Items.Add(new TabItem { Header = T("Редактор", "Editor"), Content = BuildEditorTab() });
        tabs.Items.Add(new TabItem { Header = T("Мониторинг", "Monitoring"), Content = monitoring });
        tabs.Items.Add(new TabItem { Header = "Flux AI", Content = ai });
        tabs.SelectionChanged += (_, _) =>
        {
            if (tabs.SelectedIndex == 0) terminal?.Focus();
        };
        Grid.SetRow(tabs, 1);
        root.Children.Add(tabs);
        scroll.Content = root;
        scroll.SizeChanged += (_, _) => root.MinHeight = Math.Max(0, scroll.ActualHeight - 28);
        Content = scroll;

        AttachTerminal();
    }

    UIElement BuildTerminalTab()
    {
        var grid = new Grid();
        grid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        grid.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });
        var bar = new Border
        {
            Background = (Brush)FindResource("Brush.Surface"),
            BorderBrush = (Brush)FindResource("Brush.Border"),
            BorderThickness = new Thickness(0, 0, 0, 1),
            Padding = new Thickness(12, 7, 12, 7)
        };
        var barGrid = new Grid();
        barGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        barGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        terminalStatus.FontSize = 11;
        terminalStatus.Foreground = (Brush)FindResource("Brush.TextSecondary");
        terminalStatus.TextWrapping = TextWrapping.Wrap;
        terminalStatus.Margin = new Thickness(0, 0, 10, 0);
        terminalStatus.VerticalAlignment = VerticalAlignment.Center;
        terminalStatus.Text = profile.PersistentTmux
            ? T("Постоянная tmux-сессия · вкладка остаётся активной при переключении разделов", "Persistent tmux session · stays active while switching sections")
            : T("SSH-сессия ConPTY · остаётся активной при переключении разделов", "ConPTY SSH session · stays active while switching sections");
        barGrid.Children.Add(terminalStatus);
        var reconnect = Ui.Button(T("Переподключить", "Reconnect"), "Icon.NavRefresh", () => { DisposeTerminal(); AttachTerminal(); }, small: true);
        Grid.SetColumn(reconnect, 1);
        barGrid.Children.Add(reconnect);
        bar.Child = barGrid;
        grid.Children.Add(bar);
        terminalHost.Background = new SolidColorBrush(Color.FromRgb(12, 12, 12));
        Grid.SetRow(terminalHost, 1);
        grid.Children.Add(terminalHost);
        return grid;
    }

    void AttachTerminal()
    {
        if (disposed) return;
        try
        {
            string? remote = profile.PersistentTmux ? SshCommand.InteractiveTmuxCommand(profile) : null;
            var launch = SshCommand.BuildLaunch(profile, shell.State, interactive: true, remoteCommand: remote, knownHostsPath: shell.KnownHostsPath);
            var view = new TerminalView(SshCommand.SshExe, WindowsArguments.Encode(launch.Arguments), shell.State.FontSize, launch.Environment, launch.ConfigPath);
            terminal = view;
            terminalHost.Children.Clear();
            terminalHost.Children.Add(view);
            view.Loaded += (_, _) => view.Focus();
        }
        catch (Exception e)
        {
            terminalStatus.Foreground = (Brush)FindResource("Brush.Danger");
            terminalStatus.Text = T("Не удалось запустить терминал: ", "Could not start terminal: ") + e.Message;
        }
    }

    void DisposeTerminal()
    {
        var old = terminal;
        terminal = null;
        if (old is not null) { try { old.Dispose(); } catch { } }
        terminalHost.Children.Clear();
    }

    UIElement BuildSftpTab()
    {
        var grid = new Grid();
        grid.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });
        grid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        remoteBrowser.Margin = new Thickness(10);
        grid.Children.Add(remoteBrowser);
        transferQueue.Margin = new Thickness(10, 0, 10, 10);
        Grid.SetRow(transferQueue, 1);
        grid.Children.Add(transferQueue);
        return grid;
    }

    UIElement BuildEditorTab()
    {
        var grid = new Grid();
        grid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        grid.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });
        var bar = new Border { Padding = new Thickness(10, 8, 10, 8) };
        var barGrid = new Grid();
        barGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        barGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        editorPathBox.Style = (Style)FindResource("Input.Text");
        editorPathBox.MinHeight = 36;
        editorPathBox.Padding = new Thickness(10, 6, 10, 6);
        editorPathBox.FontFamily = new FontFamily("Cascadia Mono, Consolas");
        editorPathBox.FontSize = 11;
        editorPathBox.Tag = T("Удалённый путь к файлу, например /etc/hosts", "Remote file path, e.g. /etc/hosts");
        editorPathBox.Text = string.IsNullOrWhiteSpace(remoteBrowser.CurrentPath) ? "/" : remoteBrowser.CurrentPath.TrimEnd('/') + "/";
        editorPathBox.KeyDown += (_, e) => { if (e.Key == System.Windows.Input.Key.Enter) { _ = OpenEditorAsync(editorPathBox.Text); e.Handled = true; } };
        barGrid.Children.Add(editorPathBox);
        var open = Ui.Button(T("Открыть", "Open"), "Icon.NavFile", () => _ = OpenEditorAsync(editorPathBox.Text), small: true);
        open.Margin = new Thickness(6, 0, 0, 0);
        Grid.SetColumn(open, 1);
        barGrid.Children.Add(open);
        bar.Child = barGrid;
        grid.Children.Add(bar);
        editor.SaveRequested = async (path, content) =>
        {
            string target = string.IsNullOrWhiteSpace(path) ? editorPathBox.Text.Trim() : path;
            if (!target.StartsWith('/')) throw new IOException(T("Укажите абсолютный удалённый путь.", "Enter an absolute remote path."));
            byte[] bytes = Encoding.UTF8.GetBytes(content);
            await using var client = await SftpClient.ConnectAsync(profile, shell.State, shell.KnownHostsPath);
            await client.WriteAllBytesAsync(target, bytes, overwrite: true);
        };
        editor.SaveFailed = (title, message) => shell.Alert(title, message);
        editor.SaveSucceeded = path => shell.Notify(T("Файл сохранён", "File saved"), path);
        var border = new Border
        {
            Margin = new Thickness(10, 0, 10, 10),
            BorderBrush = (Brush)FindResource("Brush.Border"), BorderThickness = new Thickness(1),
            CornerRadius = new CornerRadius(11), ClipToBounds = true, Child = editor
        };
        Grid.SetRow(border, 1);
        grid.Children.Add(border);
        return grid;
    }

    async Task OpenEditorAsync(string path)
    {
        path = (path ?? "").Trim();
        if (!path.StartsWith('/'))
        {
            shell.Alert(T("Редактор", "Editor"), T("Укажите абсолютный удалённый путь к файлу.", "Enter an absolute remote file path."));
            return;
        }
        try
        {
            byte[] bytes;
            await using (var client = await SftpClient.ConnectAsync(profile, shell.State, shell.KnownHostsPath))
            {
                var info = await client.LStatAsync(path);
                if (info is null) throw new IOException(T("Файл не найден.", "File not found."));
                if (info.IsDirectory) throw new IOException(T("Это папка, а не файл.", "This is a folder, not a file."));
                if (info.Size > CodeEditorControl.MaxEditBytes)
                    throw new IOException(T("Файл больше ", "File exceeds ") + (CodeEditorControl.MaxEditBytes / 1048576) + T(" МБ; используйте SFTP-передачу.", " MB; use SFTP transfer instead."));
                bytes = await client.ReadAllBytesAsync(path, CodeEditorControl.MaxEditBytes);
            }
            string text = new UTF8Encoding(false, true).GetString(bytes);
            if (text.Any(c => char.IsControl(c) && c is not '\n' and not '\r' and not '\t')) throw new DecoderFallbackException();
            editorPathBox.Text = path;
            editor.SetDocument(text, path, true);
            tabs.SelectedIndex = 2;
        }
        catch (Exception e)
        {
            shell.Alert(T("Не удалось открыть файл", "Could not open file"), e.Message);
        }
    }

    public void Dispose()
    {
        if (disposed) return;
        disposed = true;
        DisposeTerminal();
        remoteBrowser.Dispose();
        transferQueue.Dispose();
        monitoring.Dispose();
        ai.Dispose();
    }
}
