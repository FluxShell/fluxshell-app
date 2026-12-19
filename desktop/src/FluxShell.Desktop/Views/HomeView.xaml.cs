using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using FluxShell.Desktop.Controls;

namespace FluxShell.Desktop.Views;

public partial class HomeView : UserControl
{
    readonly MainWindow shell;

    public HomeView(MainWindow shell)
    {
        this.shell = shell;
        InitializeComponent();
        SizeChanged += (_, _) => UpdateResponsiveLayout();
        Loaded += (_, _) => UpdateResponsiveLayout();
        Build();
    }

    void UpdateResponsiveLayout()
    {
        double width = ActualWidth;
        if (width <= 0) return;
        bool hideArt = width < 760;
        HeroArt.Visibility = hideArt ? Visibility.Collapsed : Visibility.Visible;
        HeroGrid.ColumnDefinitions[1].Width = hideArt ? new GridLength(0) : GridLength.Auto;

        int columns = width >= 900 ? 3 : width >= 600 ? 2 : 1;
        if (ShellGrid.Columns != columns)
        {
            ShellGrid.Columns = columns;
            int count = ShellGrid.Children.Count;
            for (int i = 0; i < count; i++)
            {
                if (ShellGrid.Children[i] is FrameworkElement child)
                {
                    bool lastInRow = (i % columns == columns - 1) || i == count - 1;
                    child.Margin = new Thickness(0, 0, lastInRow ? 0 : 10, 10);
                }
            }
        }
        else
        {
            int count = ShellGrid.Children.Count;
            for (int i = 0; i < count; i++)
            {
                if (ShellGrid.Children[i] is FrameworkElement child)
                    child.Margin = new Thickness(0, 0, (i % columns == columns - 1) || i == count - 1 ? 0 : 10, 10);
            }
        }

        bool stackHeaders = width < 560;
        ArrangeHeader(SshHeaderGrid, SshTitlePanel, SshManageLink, stackHeaders);
        ArrangeHeader(WorkspaceHeaderGrid, WorkspaceTitlePanel, SaveWorkspaceButton, stackHeaders);
    }

    static void ArrangeHeader(Grid grid, FrameworkElement titlePanel, FrameworkElement button, bool stacked)
    {
        grid.ColumnDefinitions[1].Width = stacked ? new GridLength(0) : GridLength.Auto;
        if (stacked)
        {
            Grid.SetRow(button, 1);
            Grid.SetColumn(button, 0);
            Grid.SetColumnSpan(button, 2);
            button.HorizontalAlignment = HorizontalAlignment.Left;
            button.Margin = new Thickness(0, 8, 0, 0);
            titlePanel.Margin = new Thickness(0);
        }
        else
        {
            Grid.SetRow(button, 0);
            Grid.SetColumn(button, 1);
            Grid.SetColumnSpan(button, 1);
            button.HorizontalAlignment = HorizontalAlignment.Right;
            button.Margin = new Thickness(0);
            titlePanel.Margin = new Thickness(0, 0, 12, 0);
        }
    }

    string T(string ru, string en) => shell.T(ru, en);

    static StackPanel ButtonContent(string text, string? iconKey, Brush? iconBrush = null, double iconSize = 15)
    {
        var panel = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
        if (iconKey is not null)
        {
            panel.Children.Add(new FluxIcon
            {
                Data = (Geometry)Application.Current.FindResource(iconKey),
                Width = iconSize,
                Height = iconSize,
                Foreground = iconBrush ?? (Brush)Application.Current.FindResource("Brush.Emerald"),
                Margin = new Thickness(0, 0, 8, 0),
                VerticalAlignment = VerticalAlignment.Center
            });
        }
        panel.Children.Add(new TextBlock { Text = text, VerticalAlignment = VerticalAlignment.Center });
        return panel;
    }

    Button SecondaryButton(string text, string iconKey, Action click, Brush? iconBrush = null)
    {
        var button = new Button
        {
            Style = (Style)FindResource("Button.Small"),
            Content = ButtonContent(text, iconKey, iconBrush)
        };
        button.Click += (_, _) => click();
        return button;
    }

    void Build()
    {
        HeroEyebrow.Text = T("ЛОКАЛЬНОЕ РАБОЧЕЕ ПРОСТРАНСТВО", "LOCAL WORKSPACE");
        HeroTitle.Text = T("Терминалы, SSH, SFTP, мониторинг и Flux AI в одном месте.", "Terminals, SSH, SFTP, monitoring and Flux AI in one place.");
        HeroSubtitle.Text = T(
            "Запускайте ConPTY-оболочки, работайте с SFTP, следите за серверами и синхронизируйте профили между устройствами. Данные и секреты остаются на этом компьютере.",
            "Launch ConPTY shells, work with SFTP, monitor servers and sync profiles between devices. Data and secrets stay on this device.");
        DefaultLaunchButton.Content = ButtonContent(
            T("Новая сессия", "New session") + " · " + shell.State.DefaultShell,
            "Icon.UiTerminal",
            new SolidColorBrush(Color.FromRgb(6, 19, 13)));
        ManageSshButton.Content = ButtonContent(T("SSH-центр", "SSH center"), "Icon.UiServer");

        QuickTitle.Text = T("Быстрый запуск", "Quick launch");
        QuickSubtitle.Text = T("Откройте локальную оболочку в новой вкладке терминала.", "Start a local shell in a new terminal tab.");
        BuildShells();

        SshTitle.Text = T("SSH-профили", "SSH profiles");
        SshSubtitle.Text = T("Сохранённые подключения OpenSSH.", "Saved OpenSSH connections.");
        SshManageLink.Style = (Style)FindResource("Button.Link");
        SshManageLink.Content = T("Управление", "Manage");
        BuildSsh();

        RecentSection.Visibility = shell.State.Recent.Count > 0 ? Visibility.Visible : Visibility.Collapsed;
        RecentTitle.Text = T("Недавние сессии", "Recent sessions");
        RecentSubtitle.Text = T("Последние открытые оболочки и подключения.", "Recently opened shells and connections.");
        BuildRecent();

        WorkspaceTitle.Text = T("Рабочие пространства", "Workspaces");
        WorkspaceSubtitle.Text = T("Сохраняйте наборы открытых вкладок и открывайте их одним действием.", "Save sets of open tabs and reopen them together.");
        SaveWorkspaceButton.Style = (Style)FindResource("Button.Small");
        SaveWorkspaceButton.Content = ButtonContent(T("Сохранить открытые вкладки", "Save open tabs"), "Icon.NavPlus");
        SaveWorkspaceButton.Visibility = shell.HasOpenSessions ? Visibility.Visible : Visibility.Collapsed;
        BuildWorkspaces();
    }

    void BuildShells()
    {
        ShellGrid.Children.Clear();
        int index = 0;
        foreach (string name in DesktopState.Shells)
        {
            string iconKey = name switch
            {
                "CMD" => "Icon.NavCommands",
                "WSL" => "Icon.NavGlobe",
                _ => "Icon.NavTerminal"
            };
            var grid = new Grid();
            grid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            grid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

            var badge = new Border
            {
                Width = 42,
                Height = 42,
                CornerRadius = new CornerRadius(11),
                Background = (Brush)FindResource("Brush.EmeraldBg"),
                BorderBrush = (Brush)FindResource("Brush.EmeraldBorder"),
                BorderThickness = new Thickness(1),
                Child = new FluxIcon
                {
                    Data = (Geometry)FindResource(iconKey),
                    Width = 19,
                    Height = 19,
                    Foreground = (Brush)FindResource("Brush.Emerald")
                }
            };
            grid.Children.Add(badge);

            var info = new StackPanel { Margin = new Thickness(12, 0, 8, 0), VerticalAlignment = VerticalAlignment.Center };
            info.Children.Add(new TextBlock { Text = name, FontSize = 13.5, FontWeight = FontWeights.SemiBold, Foreground = (Brush)FindResource("Brush.Text") });
            info.Children.Add(new TextBlock
            {
                Text = T("Локальная сессия ConPTY", "Local ConPTY session"),
                FontSize = 10.5,
                Foreground = (Brush)FindResource("Brush.TextMuted"),
                TextWrapping = TextWrapping.Wrap,
                Margin = new Thickness(0, 2, 0, 0)
            });
            Grid.SetColumn(info, 1);
            grid.Children.Add(info);

            var trailing = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
            if (shell.State.DefaultShell == name)
            {
                trailing.Children.Add(new Border
                {
                    Background = (Brush)FindResource("Brush.EmeraldBg"),
                    BorderBrush = (Brush)FindResource("Brush.EmeraldBorder"),
                    BorderThickness = new Thickness(1),
                    CornerRadius = new CornerRadius(6),
                    Padding = new Thickness(7, 3, 7, 3),
                    Child = new TextBlock
                    {
                        Text = T("ПО УМОЛЧАНИЮ", "DEFAULT"),
                        FontSize = 8.5,
                        FontWeight = FontWeights.SemiBold,
                        Foreground = (Brush)FindResource("Brush.EmeraldLight")
                    }
                });
            }
            else
            {
                trailing.Children.Add(new FluxIcon
                {
                    Data = (Geometry)FindResource("Icon.NavChevron"),
                    Width = 15,
                    Height = 15,
                    Foreground = (Brush)FindResource("Brush.TextMuted")
                });
            }
            Grid.SetColumn(trailing, 2);
            grid.Children.Add(trailing);

            var button = new Button
            {
                Style = (Style)FindResource("Button.Launch"),
                Content = grid,
                Height = 86,
                Margin = new Thickness(0, 0, 10, 10),
                HorizontalContentAlignment = HorizontalAlignment.Stretch
            };
            string key = name;
            button.Click += (_, _) => shell.OpenSession(key);
            ShellGrid.Children.Add(button);
            index++;
        }
    }

    void BuildSsh()
    {
        SshCards.Children.Clear();
        if (shell.State.Profiles.Count == 0)
        {
            var empty = new Grid();
            empty.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            empty.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            empty.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            empty.Children.Add(new Border
            {
                Width = 40,
                Height = 40,
                CornerRadius = new CornerRadius(10),
                Background = (Brush)FindResource("Brush.SurfaceAlt"),
                BorderBrush = (Brush)FindResource("Brush.Border"),
                BorderThickness = new Thickness(1),
                Child = new FluxIcon
                {
                    Data = (Geometry)FindResource("Icon.NavShield"),
                    Width = 18,
                    Height = 18,
                    Foreground = (Brush)FindResource("Brush.TextMuted")
                }
            });
            var text = new StackPanel { Margin = new Thickness(12, 0, 10, 0), VerticalAlignment = VerticalAlignment.Center };
            text.Children.Add(new TextBlock
            {
                Text = T("Профили SSH ещё не созданы", "No SSH profiles yet"),
                FontSize = 12.5,
                FontWeight = FontWeights.Medium,
                Foreground = (Brush)FindResource("Brush.Text"),
                TextWrapping = TextWrapping.Wrap
            });
            text.Children.Add(new TextBlock
            {
                Text = T("Добавьте сервер в SSH-центре, чтобы подключаться в один клик.", "Add a server in the SSH center to connect in one click."),
                FontSize = 11,
                Foreground = (Brush)FindResource("Brush.TextMuted"),
                Margin = new Thickness(0, 2, 0, 0),
                TextWrapping = TextWrapping.Wrap
            });
            Grid.SetColumn(text, 1);
            empty.Children.Add(text);
            var open = SecondaryButton(T("Открыть SSH-центр", "Open SSH center"), "Icon.UiServer", () => shell.ShowPage(2));
            open.VerticalAlignment = VerticalAlignment.Center;
            Grid.SetColumn(open, 2);
            empty.Children.Add(open);
            SshCards.Children.Add(empty);
            return;
        }

        bool first = true;
        foreach (var profile in shell.State.Profiles)
        {
            var row = new Grid { Margin = new Thickness(0, 0, 0, first ? 0 : 6) };
            row.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            row.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            row.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            row.Children.Add(new Border
            {
                Width = 36,
                Height = 36,
                CornerRadius = new CornerRadius(9),
                Background = (Brush)FindResource("Brush.EmeraldBg"),
                BorderBrush = (Brush)FindResource("Brush.EmeraldBorder"),
                BorderThickness = new Thickness(1),
                VerticalAlignment = VerticalAlignment.Center,
                Child = new FluxIcon
                {
                    Data = (Geometry)FindResource("Icon.NavServer"),
                    Width = 16,
                    Height = 16,
                    Foreground = (Brush)FindResource("Brush.Emerald")
                }
            });
            var text = new StackPanel { Margin = new Thickness(12, 0, 10, 0), VerticalAlignment = VerticalAlignment.Center };
            text.Children.Add(new TextBlock
            {
                Text = profile.Name,
                FontSize = 12.5,
                FontWeight = FontWeights.Medium,
                Foreground = (Brush)FindResource("Brush.Text"),
                TextWrapping = TextWrapping.Wrap
            });
            string target = (string.IsNullOrWhiteSpace(profile.User) ? "" : profile.User + "@") + profile.Host + ":" + profile.Port;
            text.Children.Add(new TextBlock
            {
                Text = target,
                FontFamily = new FontFamily("Cascadia Mono, Consolas"),
                FontSize = 10.5,
                Foreground = (Brush)FindResource("Brush.TextMuted"),
                Margin = new Thickness(0, 2, 0, 0),
                TextWrapping = TextWrapping.Wrap
            });
            Grid.SetColumn(text, 1);
            row.Children.Add(text);
            var connect = SecondaryButton(T("Подключиться", "Connect"), "Icon.NavTerminal", () => shell.OpenSession(profile.Id.ToString()));
            connect.VerticalAlignment = VerticalAlignment.Center;
            Grid.SetColumn(connect, 2);
            row.Children.Add(connect);
            SshCards.Children.Add(row);
            first = false;
        }
    }

    void BuildRecent()
    {
        RecentCards.Children.Clear();
        bool first = true;
        foreach (string key in shell.State.Recent)
        {
            var row = new Grid { Margin = new Thickness(0, 0, 0, first ? 0 : 4) };
            row.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            row.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            row.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            row.Children.Add(new FluxIcon
            {
                Data = (Geometry)FindResource("Icon.NavHistory"),
                Width = 17,
                Height = 17,
                Foreground = (Brush)FindResource("Brush.TextSecondary"),
                VerticalAlignment = VerticalAlignment.Center,
                Margin = new Thickness(6, 0, 0, 0)
            });
            var text = new StackPanel { Margin = new Thickness(13, 0, 10, 0), VerticalAlignment = VerticalAlignment.Center };
            text.Children.Add(new TextBlock
            {
                Text = shell.SessionLabel(key),
                FontSize = 12.5,
                FontWeight = FontWeights.Medium,
                Foreground = (Brush)FindResource("Brush.Text"),
                TextWrapping = TextWrapping.Wrap
            });
            text.Children.Add(new TextBlock
            {
                Text = shell.SessionDescription(key),
                FontSize = 10.5,
                Foreground = (Brush)FindResource("Brush.TextMuted"),
                Margin = new Thickness(0, 1, 0, 0),
                TextWrapping = TextWrapping.Wrap
            });
            Grid.SetColumn(text, 1);
            row.Children.Add(text);
            var open = SecondaryButton(T("Открыть", "Open"), "Icon.NavChevron", () => shell.OpenSession(key));
            open.VerticalAlignment = VerticalAlignment.Center;
            Grid.SetColumn(open, 2);
            row.Children.Add(open);
            RecentCards.Children.Add(row);
            first = false;
        }
    }

    void BuildWorkspaces()
    {
        WorkspaceCards.Children.Clear();
        if (shell.State.Workspaces.Count == 0)
        {
            var panel = new StackPanel();
            panel.Children.Add(new TextBlock
            {
                Text = shell.HasOpenSessions
                    ? T("Сохраните открытые вкладки как рабочее пространство.", "Save the open tabs as a workspace.")
                    : T("Откройте сессию, чтобы сохранить набор вкладок.", "Open a session to save a set of tabs."),
                FontSize = 12,
                Foreground = (Brush)FindResource("Brush.TextMuted"),
                TextWrapping = TextWrapping.Wrap
            });
            WorkspaceCards.Children.Add(panel);
            return;
        }

        bool first = true;
        foreach (var workspace in shell.State.Workspaces.ToList())
        {
            var row = new Grid { Margin = new Thickness(0, 0, 0, first ? 0 : 6) };
            row.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            row.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            row.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            row.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            row.Children.Add(new Border
            {
                Width = 36,
                Height = 36,
                CornerRadius = new CornerRadius(9),
                Background = (Brush)FindResource("Brush.SurfaceAlt"),
                BorderBrush = (Brush)FindResource("Brush.Border"),
                BorderThickness = new Thickness(1),
                VerticalAlignment = VerticalAlignment.Center,
                Child = new FluxIcon
                {
                    Data = (Geometry)FindResource("Icon.DrawerWorkspace"),
                    Width = 16,
                    Height = 16,
                    Foreground = (Brush)FindResource("Brush.Emerald")
                }
            });
            var text = new StackPanel { Margin = new Thickness(12, 0, 10, 0), VerticalAlignment = VerticalAlignment.Center };
            text.Children.Add(new TextBlock
            {
                Text = workspace.Name,
                FontSize = 12.5,
                FontWeight = FontWeights.Medium,
                Foreground = (Brush)FindResource("Brush.Text"),
                TextWrapping = TextWrapping.Wrap
            });
            string sessionText = string.Join("  ·  ", workspace.Sessions.Select(shell.SessionLabel));
            text.Children.Add(new TextBlock
            {
                Text = sessionText,
                FontSize = 10.5,
                Foreground = (Brush)FindResource("Brush.TextMuted"),
                Margin = new Thickness(0, 2, 0, 0),
                TextWrapping = TextWrapping.Wrap
            });
            Grid.SetColumn(text, 1);
            row.Children.Add(text);

            var open = SecondaryButton(T("Открыть все", "Open all"), "Icon.NavTerminal", () =>
            {
                foreach (string key in workspace.Sessions)
                {
                    shell.OpenSession(key);
                }
            });
            open.VerticalAlignment = VerticalAlignment.Center;
            Grid.SetColumn(open, 2);
            row.Children.Add(open);

            var delete = new Button
            {
                Style = (Style)FindResource("Button.IconDanger"),
                Margin = new Thickness(8, 0, 0, 0),
                VerticalAlignment = VerticalAlignment.Center,
                ToolTip = T("Удалить рабочее пространство", "Delete workspace"),
                Content = new FluxIcon
                {
                    Data = (Geometry)FindResource("Icon.SftpTrash"),
                    Width = 14,
                    Height = 14,
                    Foreground = (Brush)FindResource("Brush.Danger")
                }
            };
            delete.Click += (_, _) =>
            {
                if (!shell.Confirm(
                        T("Удалить рабочее пространство", "Delete workspace"),
                        T("Удалить «", "Delete \"") + workspace.Name + T("»? Открытые вкладки останутся.", "\"? Open tabs will stay open."),
                        T("Удалить", "Delete")))
                {
                    return;
                }
                shell.State.Workspaces.Remove(workspace);
                shell.SaveState();
                shell.RefreshCurrentPage();
                shell.Notify(
                    T("Рабочее пространство удалено", "Workspace deleted"),
                    workspace.Name);
            };
            Grid.SetColumn(delete, 3);
            row.Children.Add(delete);

            WorkspaceCards.Children.Add(row);
            first = false;
        }
    }

    void DefaultLaunch_Click(object sender, RoutedEventArgs e) => shell.OpenSession(shell.State.DefaultShell);

    void ManageSsh_Click(object sender, RoutedEventArgs e) => shell.ShowPage(2);

    void SaveWorkspace_Click(object sender, RoutedEventArgs e)
    {
        if (!shell.HasOpenSessions)
        {
            return;
        }
        string? name = shell.Prompt(
            T("Сохранить рабочее пространство", "Save workspace"),
            T("Введите название набора вкладок.", "Enter a name for this set of tabs."),
            "");
        if (string.IsNullOrWhiteSpace(name))
        {
            return;
        }
        var keys = shell.OpenSessionKeys
            .Where(k => DesktopState.Shells.Contains(k) || shell.State.Profiles.Any(p => p.Id.ToString() == k))
            .ToArray();
        if (keys.Length == 0)
        {
            return;
        }
        shell.State.Workspaces.Add(new Workspace(name.Trim(), keys));
        shell.SaveState();
        shell.RefreshCurrentPage();
        shell.Notify(T("Рабочее пространство сохранено", "Workspace saved"), name.Trim());
    }
}
