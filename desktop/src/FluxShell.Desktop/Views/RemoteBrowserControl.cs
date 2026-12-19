using System.Collections.Generic;
using System.IO;
using System.Text;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;
using FluxShell.Desktop.Controls;
using FluxShell.Desktop.Dialogs;
using FluxShell.Desktop.Services;
using Microsoft.Win32;

namespace FluxShell.Desktop.Views;

internal sealed class RemoteBrowserControl : UserControl, IDisposable
{
    const long MaxPreviewImage = 16 * 1024 * 1024;
    const long MaxEditorBytes = CodeEditorControl.MaxEditBytes;
    readonly MainWindow shell;
    readonly bool russian;
    readonly Profile? fixedProfile;
    readonly ComboBox profileCombo = new();
    readonly TextBox pathBox = new();
    readonly TextBox searchBox = new();
    readonly ListBox list = new();
    readonly TextBlock statusText = new();
    readonly TextBlock emptyText = new();
    readonly ProgressBar busy = new() { IsIndeterminate = true, Height = 3, Visibility = Visibility.Collapsed, Margin = new Thickness(0, 0, 0, 6) };
    readonly Button upButton;
    readonly Button goButton;
    readonly Button refreshButton;
    readonly Button uploadButton;
    readonly Button newFolderButton;
    readonly Button newFileButton;
    readonly Button previewButton;
    readonly Button renameButton;
    readonly Button copyButton;
    readonly Button moveButton;
    readonly Button downloadButton;
    readonly Button deleteButton;
    readonly SemaphoreSlim opGate = new(1, 1);
    SftpClient? client;
    Guid? connectedProfile;
    CancellationTokenSource? activeOperation;
    List<SftpEntry> shownEntries = [];
    string currentPath = "/";
    bool searchView;
    bool disposed;
    bool switching;
    double permColumnWidth = 92, sizeColumnWidth = 76, modifiedColumnWidth = 112;
    readonly Grid headerGrid = new();
    string T(string ru, string en) => russian ? ru : en;

    internal Profile? ActiveProfile => fixedProfile ?? profileCombo.SelectedItem as Profile;
    internal event Action<string>? ExternalEditorRequested;
    internal string CurrentPath => currentPath;

    public RemoteBrowserControl(MainWindow shell, Profile? fixedProfile = null)
    {
        this.shell = shell;
        this.fixedProfile = fixedProfile;
        russian = shell.State.Russian;
        Background = Brushes.Transparent;
        Foreground = (Brush)FindResource("Brush.Text");
        FontFamily = new FontFamily("Segoe UI Variable Text, Segoe UI");

        var root = new Grid { Margin = fixedProfile is null ? new Thickness(0) : new Thickness(0) };
        root.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        root.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        root.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        root.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });
        root.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        root.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });

        // Toolbar: profile + path navigation
        var nav = new StackPanel();
        var navRow = new Grid { Margin = new Thickness(0, 0, 0, 8) };
        navRow.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        navRow.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        navRow.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        if (fixedProfile is null)
        {
            profileCombo.Style = (Style)FindResource("Input.ComboBox");
            profileCombo.MinWidth = 155;
            profileCombo.MaxWidth = 220;
            profileCombo.MinHeight = 36;
            profileCombo.FontSize = 11.5;
            foreach (var p in shell.State.Profiles.OrderByDescending(p => p.Favorite).ThenBy(p => p.Group).ThenBy(p => p.Name)) profileCombo.Items.Add(p);
            profileCombo.DisplayMemberPath = "Name";
            profileCombo.SelectionChanged += async (_, _) => { if (!switching) await SwitchProfileAsync(profileCombo.SelectedItem as Profile); };
            navRow.Children.Add(profileCombo);
        }
        else
        {
            var badge = Ui.Badge(fixedProfile.Name);
            badge.Margin = new Thickness(0, 0, 8, 0);
            badge.MaxWidth = 220;
            badge.ClipToBounds = true;
            if (badge.Child is TextBlock badgeText)
            {
                badgeText.TextTrimming = TextTrimming.CharacterEllipsis;
                badgeText.ToolTip = fixedProfile.Name;
            }
            navRow.Children.Add(badge);
        }
        upButton = Ui.IconButton("Icon.SftpUp", T("Наверх", "Up"), () => _ = GoUpAsync());
        Grid.SetColumn(upButton, 2);
        navRow.Children.Add(upButton);
        nav.Children.Add(navRow);

        var pathRow = new Grid();
        pathRow.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        pathRow.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        pathRow.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        pathBox.Style = (Style)FindResource("Input.Text");
        pathBox.MinHeight = 36;
        pathBox.Padding = new Thickness(10, 6, 10, 6);
        pathBox.FontFamily = new FontFamily("Cascadia Mono, Consolas");
        pathBox.FontSize = 11;
        pathBox.KeyDown += async (_, e) => { if (e.Key == Key.Enter) { await NavigateAsync(pathBox.Text); e.Handled = true; } };
        pathRow.Children.Add(pathBox);
        goButton = Ui.IconButton("Icon.NavChevron", T("Перейти", "Go"), () => _ = NavigateAsync(pathBox.Text));
        goButton.Margin = new Thickness(5, 0, 0, 0);
        Grid.SetColumn(goButton, 1);
        pathRow.Children.Add(goButton);
        refreshButton = Ui.IconButton("Icon.NavRefresh", T("Обновить", "Refresh"), () => _ = RefreshAsync());
        refreshButton.Margin = new Thickness(4, 0, 0, 0);
        Grid.SetColumn(refreshButton, 2);
        pathRow.Children.Add(refreshButton);
        nav.Children.Add(pathRow);
        Grid.SetRow(nav, 0);
        root.Children.Add(nav);

        // Search row
        var searchRow = new Grid { Margin = new Thickness(0, 8, 0, 8) };
        searchRow.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        searchRow.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        searchRow.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        searchBox.Style = (Style)FindResource("Input.Text");
        searchBox.MinHeight = 34;
        searchBox.Padding = new Thickness(10, 5, 10, 5);
        searchBox.FontSize = 11.5;
        searchBox.Tag = T("Поиск файлов на сервере", "Search remote files");
        searchBox.KeyDown += async (_, e) => { if (e.Key == Key.Enter) { await SearchAsync(); e.Handled = true; } };
        searchRow.Children.Add(searchBox);
        var searchButton = Ui.Button(T("Найти", "Search"), "Icon.ToolsSearch", () => _ = SearchAsync(), small: true);
        searchButton.Margin = new Thickness(6, 0, 0, 0);
        Grid.SetColumn(searchButton, 1);
        searchRow.Children.Add(searchButton);
        var clearButton = Ui.IconButton("Icon.TabClose", T("Сбросить поиск", "Clear search"), () => _ = NavigateAsync(currentPath));
        clearButton.Margin = new Thickness(4, 0, 0, 0);
        Grid.SetColumn(clearButton, 2);
        searchRow.Children.Add(clearButton);
        Grid.SetRow(searchRow, 1);
        root.Children.Add(searchRow);

        busy.SetValue(Grid.RowProperty, 2);
        root.Children.Add(busy);

        // File list
        var listBorder = new Border
        {
            Background = (Brush)FindResource("Brush.Surface"),
            BorderBrush = (Brush)FindResource("Brush.Border"),
            BorderThickness = new Thickness(1),
            CornerRadius = new CornerRadius(12),
            ClipToBounds = true
        };
        var listGrid = new Grid();
        listGrid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        listGrid.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });
        var header = new Border
        {
            Background = (Brush)FindResource("Brush.SurfaceAlt"),
            BorderBrush = (Brush)FindResource("Brush.Border"),
            BorderThickness = new Thickness(0, 0, 0, 1),
            Padding = new Thickness(12, 7, 12, 7)
        };
        headerGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        headerGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(permColumnWidth) });
        headerGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(sizeColumnWidth) });
        headerGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(modifiedColumnWidth) });
        AddHeaderCell(headerGrid, T("ИМЯ", "NAME"), 0);
        AddHeaderCell(headerGrid, T("ПРАВА", "PERMS"), 1);
        AddHeaderCell(headerGrid, T("РАЗМЕР", "SIZE"), 2);
        AddHeaderCell(headerGrid, T("ИЗМЕНЁН", "MODIFIED"), 3);
        header.Child = headerGrid;
        listGrid.Children.Add(header);

        var listHost = new Grid();
        list.Padding = new Thickness(0);
        list.BorderThickness = new Thickness(0);
        list.Background = Brushes.Transparent;
        list.SelectionMode = SelectionMode.Extended;
        list.SelectionChanged += (_, _) => UpdateSelection();
        list.MouseDoubleClick += (_, _) => OpenSelected();
        list.PreviewMouseRightButtonDown += (_, e) =>
        {
            if (e.OriginalSource is DependencyObject source && ItemsControl.ContainerFromElement(list, source) is ListBoxItem item)
            {
                if (!item.IsSelected) { list.SelectedItems.Clear(); item.IsSelected = true; }
                item.Focus();
            }
        };
        list.ContextMenu = BuildContextMenu();
        listHost.Children.Add(list);
        emptyText.Foreground = (Brush)FindResource("Brush.TextMuted");
        emptyText.FontSize = 12;
        emptyText.TextWrapping = TextWrapping.Wrap;
        emptyText.TextAlignment = TextAlignment.Center;
        emptyText.HorizontalAlignment = HorizontalAlignment.Center;
        emptyText.VerticalAlignment = VerticalAlignment.Center;
        emptyText.Margin = new Thickness(24);
        emptyText.Visibility = Visibility.Collapsed;
        listHost.Children.Add(emptyText);
        Grid.SetRow(listHost, 1);
        listGrid.Children.Add(listHost);
        listBorder.Child = listGrid;
        Grid.SetRow(listBorder, 3);
        root.Children.Add(listBorder);

        // Actions
        var actions = new WrapPanel { Margin = new Thickness(0, 8, 0, 0) };
        uploadButton = Ui.Button(T("Загрузить", "Upload"), "Icon.SftpUpload", UploadFiles, small: true);
        newFolderButton = Ui.Button(T("Папка", "Folder"), "Icon.SftpFolderAdd", () => _ = CreateEntryAsync(true), small: true);
        newFileButton = Ui.Button(T("Файл", "File"), "Icon.Add", () => _ = CreateEntryAsync(false), small: true);
        previewButton = Ui.Button(T("Открыть", "Open"), "Icon.NavCode", () => _ = PreviewSelectedAsync(), small: true);
        downloadButton = Ui.Button(T("Скачать", "Download"), "Icon.SftpDownload", DownloadSelected, small: true);
        renameButton = Ui.Button(T("Имя", "Rename"), "Icon.SftpRename", () => _ = RenameSelectedAsync(), small: true);
        copyButton = Ui.Button(T("Копировать", "Copy"), "Icon.SftpCopy", () => _ = CopyOrMoveAsync(false), small: true);
        moveButton = Ui.Button(T("Переместить", "Move"), "Icon.NavTransfer", () => _ = CopyOrMoveAsync(true), small: true);
        deleteButton = Ui.Button(T("Удалить", "Delete"), "Icon.SftpTrash", () => _ = DeleteSelectedAsync(), small: true, iconBrushKey: "Brush.Danger");
        foreach (var b in new[] { uploadButton, newFolderButton, newFileButton, previewButton, downloadButton, renameButton, copyButton, moveButton, deleteButton })
        {
            b.Margin = new Thickness(0, 0, 6, 6);
            actions.Children.Add(b);
        }
        Grid.SetRow(actions, 4);
        root.Children.Add(actions);

        statusText.FontSize = 10.5;
        statusText.Foreground = (Brush)FindResource("Brush.TextMuted");
        statusText.Margin = new Thickness(2, 0, 0, 2);
        statusText.TextWrapping = TextWrapping.Wrap;
        Grid.SetRow(statusText, 5);
        root.Children.Add(statusText);
        Content = root;
        SizeChanged += (_, _) => UpdateColumnWidths();

        Loaded += async (_, _) =>
        {
            if (disposed) return;
            if (fixedProfile is not null)
            {
                await SwitchProfileAsync(fixedProfile);
            }
            else if (shell.State.Profiles.Count > 0)
            {
                switching = true;
                profileCombo.SelectedIndex = 0;
                switching = false;
                await SwitchProfileAsync(profileCombo.SelectedItem as Profile);
            }
            else
            {
                ShowEmpty(T("SSH-профили не настроены. Создайте профиль в SSH-центре, чтобы работать с SFTP.",
                    "No SSH profiles configured. Create one in SSH center to use SFTP."));
            }
        };
    }

    static void AddHeaderCell(Grid grid, string text, int column)
    {
        var tb = Ui.Text(text, 9.5, "Brush.TextMuted", FontWeights.SemiBold);
        Grid.SetColumn(tb, column);
        grid.Children.Add(tb);
    }

    void UpdateColumnWidths()
    {
        double width = ActualWidth;
        if (width <= 0) return;
        double perm = width < 560 ? 68 : 92;
        double size = width < 560 ? 58 : 76;
        double modified = width < 560 ? 98 : 112;
        if (Math.Abs(perm - permColumnWidth) < 0.5 && Math.Abs(size - sizeColumnWidth) < 0.5 && Math.Abs(modified - modifiedColumnWidth) < 0.5) return;
        permColumnWidth = perm;
        sizeColumnWidth = size;
        modifiedColumnWidth = modified;
        ApplyRowWidths(headerGrid);
        foreach (var item in list.Items)
            if (item is ListBoxItem row && row.Content is Grid g) ApplyRowWidths(g);
    }

    void ApplyRowWidths(Grid grid)
    {
        if (grid.ColumnDefinitions.Count != 4) return;
        grid.ColumnDefinitions[1].Width = new GridLength(permColumnWidth);
        grid.ColumnDefinitions[2].Width = new GridLength(sizeColumnWidth);
        grid.ColumnDefinitions[3].Width = new GridLength(modifiedColumnWidth);
    }

    FrameworkElement BuildRowElement(SftpEntry e)
    {
        var grid = new Grid { MinHeight = 28 };
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(permColumnWidth) });
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(sizeColumnWidth) });
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(modifiedColumnWidth) });
        var namePanel = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
        namePanel.Children.Add(new FluxIcon
        {
            Data = (Geometry)FindResource(e.IsDirectory ? (e.IsSymlink ? "Icon.SftpLink" : "Icon.NavFolder") : IsImage(e.Name) ? "Icon.SftpImage" : "Icon.NavFile"),
            Foreground = (Brush)FindResource(e.IsDirectory ? "Brush.Emerald" : e.IsSymlink ? "Brush.Warning" : "Brush.TextSecondary"),
            Width = 14, Height = 14, Margin = new Thickness(0, 0, 8, 0), VerticalAlignment = VerticalAlignment.Center
        });
        namePanel.Children.Add(new TextBlock
        {
            Text = e.Name, FontSize = 12, Foreground = (Brush)FindResource("Brush.Text"),
            VerticalAlignment = VerticalAlignment.Center, TextTrimming = TextTrimming.CharacterEllipsis
        });
        grid.Children.Add(namePanel);
        var perm = Ui.Text(e.PermissionsText, 10, "Brush.TextSecondary"); perm.FontFamily = new FontFamily("Cascadia Mono, Consolas"); Grid.SetColumn(perm, 1); grid.Children.Add(perm);
        var size = Ui.Text(e.IsDirectory ? "—" : FormatSize(e.Size), 10, "Brush.TextSecondary"); size.FontFamily = new FontFamily("Cascadia Mono, Consolas"); Grid.SetColumn(size, 2); grid.Children.Add(size);
        var modified = Ui.Text(e.Modified > 0 ? DateTimeOffset.FromUnixTimeSeconds(e.Modified).LocalDateTime.ToString("yyyy-MM-dd HH:mm") : "—", 10, "Brush.TextMuted"); modified.FontFamily = new FontFamily("Cascadia Mono, Consolas"); Grid.SetColumn(modified, 3); grid.Children.Add(modified);
        return grid;
    }

    ContextMenu BuildContextMenu()
    {
        var open = Ui.Item(T("Открыть / изменить", "Open / edit"), () => _ = PreviewSelectedAsync());
        var download = Ui.Item(T("Скачать", "Download"), DownloadSelected);
        var rename = Ui.Item(T("Переименовать", "Rename"), () => _ = RenameSelectedAsync());
        var copy = Ui.Item(T("Копировать в…", "Copy to…"), () => _ = CopyOrMoveAsync(false));
        var move = Ui.Item(T("Переместить в…", "Move to…"), () => _ = CopyOrMoveAsync(true));
        var permissions = Ui.Item(T("Права доступа…", "Permissions…"), () => _ = ChangePermissionsAsync());
        var delete = Ui.Item(T("Удалить", "Delete"), () => _ = DeleteSelectedAsync());
        var menu = Ui.Menu();
        menu.Items.Add(open);
        menu.Items.Add(download);
        menu.Items.Add(rename);
        menu.Items.Add(copy);
        menu.Items.Add(move);
        menu.Items.Add(permissions);
        menu.Items.Add(Ui.Separator());
        menu.Items.Add(delete);
        return menu;
    }

    void ShowEmpty(string message)
    {
        shownEntries = [];
        list.ItemsSource = null;
        emptyText.Text = message;
        emptyText.Visibility = Visibility.Visible;
        statusText.Text = "";
        UpdateSelection();
    }

    void ShowRows(IEnumerable<SftpEntry> entries, bool search)
    {
        shownEntries = entries.ToList();
        searchView = search;
        list.Items.Clear();
        foreach (var e in shownEntries)
        {
            var item = new ListBoxItem
            {
                Content = BuildRowElement(e),
                Tag = e,
                ToolTip = e.FullPath,
                HorizontalContentAlignment = HorizontalAlignment.Stretch
            };
            System.Windows.Automation.AutomationProperties.SetName(item, e.Name);
            list.Items.Add(item);
        }
        if (shownEntries.Count == 0)
        {
            emptyText.Text = search ? T("Ничего не найдено", "Nothing found") : T("Папка пуста", "Folder is empty");
            emptyText.Visibility = Visibility.Visible;
        }
        else emptyText.Visibility = Visibility.Collapsed;
        statusText.Text = T("Объектов: ", "Items: ") + shownEntries.Count + (search ? "  ·  " + T("результаты поиска", "search results") : "");
        UpdateSelection();
    }

    static bool IsImage(string name) => Path.GetExtension(name).ToLowerInvariant() is ".png" or ".jpg" or ".jpeg" or ".gif" or ".bmp" or ".ico";
    static bool IsTextExtension(string name) => Path.GetExtension(name).ToLowerInvariant() is ".txt" or ".md" or ".json" or ".xml" or ".yaml" or ".yml" or ".toml" or ".ini" or ".cfg" or ".conf" or ".cs" or ".js" or ".ts" or ".tsx" or ".jsx" or ".py" or ".sh" or ".bash" or ".ps1" or ".java" or ".kt" or ".c" or ".h" or ".cpp" or ".hpp" or ".go" or ".rs" or ".sql" or ".html" or ".css" or ".env" or ".log" or ".service" or ".dockerfile" or ".php" or ".rb" or ".lua";
    static string FormatSize(long bytes)
    {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return (bytes / 1024.0).ToString("0.0") + " KB";
        if (bytes < 1024L * 1024 * 1024) return (bytes / 1048576.0).ToString("0.0") + " MB";
        return (bytes / 1073741824.0).ToString("0.00") + " GB";
    }

    async Task SwitchProfileAsync(Profile? profile)
    {
        if (disposed) return;
        CancelOperation();
        await DisposeClientAsync();
        if (profile is null)
        {
            ShowEmpty(T("Выберите SSH-профиль", "Select an SSH profile"));
            return;
        }
        ShowEmpty(T("Подключение к SFTP…", "Connecting to SFTP…"));
        await RunOperationAsync(T("Не удалось подключиться к SFTP", "Could not connect to SFTP"), async (c, ct) =>
        {
            client = c;
            connectedProfile = profile.Id;
            currentPath = string.IsNullOrWhiteSpace(c.Home) ? "/" : c.Home;
            var entries = await c.ListAsync(currentPath, ct);
            pathBox.Text = currentPath;
            ShowRows(entries, false);
        }, connectProfile: profile, alertOnError: false);
    }

    async Task DisposeClientAsync()
    {
        var old = client;
        client = null;
        connectedProfile = null;
        if (old is not null) { try { await old.DisposeAsync(); } catch { } }
    }

    async Task<SftpClient> EnsureClientAsync(Profile profile, CancellationToken ct)
    {
        if (client is not null && connectedProfile == profile.Id) return client;
        await DisposeClientAsync();
        client = await SftpClient.ConnectAsync(profile, shell.State, shell.KnownHostsPath, ct);
        connectedProfile = profile.Id;
        return client;
    }

    void CancelOperation()
    {
        try { activeOperation?.Cancel(); } catch { }
    }

    async Task RunOperationAsync(string failureTitle, Func<SftpClient, CancellationToken, Task> operation, Profile? connectProfile = null, bool alertOnError = true)
    {
        if (disposed) return;
        var profile = connectProfile ?? ActiveProfile;
        if (profile is null) { ShowEmpty(T("Выберите SSH-профиль", "Select an SSH profile")); return; }
        try { await opGate.WaitAsync(); }
        catch (ObjectDisposedException) { return; }
        if (disposed) { try { opGate.Release(); } catch (ObjectDisposedException) { } return; }
        var cts = new CancellationTokenSource();
        activeOperation = cts;
        busy.Visibility = Visibility.Visible;
        try
        {
            var c = await EnsureClientAsync(profile, cts.Token);
            await operation(c, cts.Token);
        }
        catch (OperationCanceledException) { statusText.Text = T("Операция отменена", "Operation cancelled"); }
        catch (Exception e)
        {
            statusText.Text = failureTitle + ": " + e.Message;
            if (shownEntries.Count == 0)
            {
                emptyText.Text = failureTitle + "\n" + e.Message;
                emptyText.Visibility = Visibility.Visible;
            }
            if (alertOnError) shell.Alert(failureTitle, e.Message);
            if (e.Message.Contains("closed", StringComparison.OrdinalIgnoreCase) || e.Message.Contains("disconnected", StringComparison.OrdinalIgnoreCase))
            {
                await DisposeClientAsync();
            }
        }
        finally
        {
            busy.Visibility = Visibility.Collapsed;
            if (ReferenceEquals(activeOperation, cts)) activeOperation = null;
            cts.Dispose();
            try { opGate.Release(); } catch (ObjectDisposedException) { }
        }
    }

    internal async Task NavigateAsync(string path)
    {
        if (ActiveProfile is null) return;
        await RunOperationAsync(T("Не удалось открыть папку", "Could not open folder"), async (c, ct) =>
        {
            string normalized = SftpClient.NormalizeRemotePath(path.Trim());
            var entries = await c.ListAsync(normalized, ct);
            currentPath = normalized;
            pathBox.Text = normalized;
            searchView = false;
            searchBox.Text = "";
            ShowRows(entries, false);
        }, alertOnError: true);
    }

    internal async Task RefreshAsync()
    {
        if (ActiveProfile is null) return;
        if (searchView) await SearchAsync();
        else await NavigateAsync(currentPath);
    }

    async Task GoUpAsync()
    {
        if (ActiveProfile is null) return;
        if (searchView) { await NavigateAsync(currentPath); return; }
        string normalized = SftpClient.NormalizeRemotePath(currentPath);
        if (normalized == "/") return;
        int idx = normalized.LastIndexOf('/');
        string parent = idx <= 0 ? "/" : normalized[..idx];
        await NavigateAsync(parent);
    }

    async Task SearchAsync()
    {
        string query = searchBox.Text.Trim();
        if (query.Length == 0) { await NavigateAsync(currentPath); return; }
        if (ActiveProfile is null) return;
        string root = SftpClient.NormalizeRemotePath(currentPath);
        await RunOperationAsync(T("Ошибка поиска", "Search failed"), async (c, ct) =>
        {
            var results = await c.SearchAsync(root, query, maxDepth: 6, maxEntries: 2500, ct);
            ShowRows(results, true);
        });
    }

    void OpenSelected()
    {
        if (list.SelectedItem is not ListBoxItem item || item.Tag is not SftpEntry entry) return;
        if (entry.IsDirectory && !entry.IsSymlink)
        {
            _ = NavigateAsync(entry.FullPath);
            return;
        }
        _ = PreviewSelectedAsync();
    }

    List<SftpEntry> SelectedEntries => list.SelectedItems.OfType<ListBoxItem>().Select(r => r.Tag).OfType<SftpEntry>().ToList();

    void UpdateSelection()
    {
        var selected = SelectedEntries;
        bool any = selected.Count > 0;
        if (previewButton is null) return;
        previewButton.IsEnabled = selected.Count == 1 && !selected[0].IsDirectory;
        downloadButton.IsEnabled = selected.Any(e => e.IsRegularFile && !e.IsSymlink);
        renameButton.IsEnabled = selected.Count == 1;
        copyButton.IsEnabled = any;
        moveButton.IsEnabled = any;
        deleteButton.IsEnabled = any;
        uploadButton.IsEnabled = ActiveProfile is not null;
        newFolderButton.IsEnabled = ActiveProfile is not null;
        newFileButton.IsEnabled = ActiveProfile is not null;
        if (selected.Count == 0) statusText.Text = searchView ? "" : (ActiveProfile is null ? "" : T("Ничего не выбрано", "Nothing selected"));
        else
        {
            var first = selected[0];
            statusText.Text = T("Выбрано: ", "Selected: ") + selected.Count + "  ·  " + first.Name + "  ·  " + first.PermissionsText + "  ·  " + first.FullPath;
        }
    }

    async Task CreateEntryAsync(bool folder)
    {
        if (ActiveProfile is null) return;
        string title = folder ? T("Новая папка", "New folder") : T("Новый файл", "New file");
        string? name = shell.Prompt(title, T("Введите имя в текущей папке.", "Enter a name in the current folder."), "", T("Создать", "Create"));
        if (string.IsNullOrWhiteSpace(name)) return;
        if (!ValidName(name)) { shell.Alert(title, T("Недопустимое имя.", "Invalid name.")); return; }
        string target = currentPath == "/" ? "/" + name : currentPath.TrimEnd('/') + "/" + name;
        await RunOperationAsync(T("Не удалось создать объект", "Could not create item"), async (c, ct) =>
        {
            if (folder) await c.MakeDirectoryAsync(target, ct);
            else await c.WriteAllBytesAsync(target, [], overwrite: false, ct);
            shell.Notify(folder ? T("Папка создана", "Folder created") : T("Файл создан", "File created"), name);
            await RefreshCoreAsync(c, ct);
        });
    }

    static bool ValidName(string name) => !string.IsNullOrWhiteSpace(name) && name is not "." and not ".." && name.Length <= 255 && !name.Any(c => char.IsControl(c) || c is '/' or '\\' or '*' or '?');

    async Task RefreshCoreAsync(SftpClient c, CancellationToken ct)
    {
        if (searchView && searchBox.Text.Trim().Length > 0)
        {
            var results = await c.SearchAsync(currentPath, searchBox.Text.Trim(), 6, 2500, ct);
            ShowRows(results, true);
        }
        else
        {
            var entries = await c.ListAsync(currentPath, ct);
            ShowRows(entries, false);
        }
    }

    async Task RenameSelectedAsync()
    {
        var selected = SelectedEntries;
        if (selected.Count != 1) return;
        var entry = selected[0];
        string? name = shell.Prompt(T("Переименовать", "Rename"), T("Введите новое имя для «", "Enter a new name for \"") + entry.Name + "».", entry.Name);
        if (string.IsNullOrWhiteSpace(name) || name == entry.Name) return;
        if (!ValidName(name)) { shell.Alert(T("Переименовать", "Rename"), T("Недопустимое имя.", "Invalid name.")); return; }
        string dir = currentPath;
        string target = dir == "/" ? "/" + name : dir.TrimEnd('/') + "/" + name;
        await RunOperationAsync(T("Не удалось переименовать", "Could not rename"), async (c, ct) =>
        {
            await c.RenameAsync(entry.FullPath, target, overwrite: false, ct);
            shell.Notify(T("Переименовано", "Renamed"), entry.Name + " → " + name);
            await RefreshCoreAsync(c, ct);
        });
    }

    async Task DeleteSelectedAsync()
    {
        var selected = SelectedEntries;
        if (selected.Count == 0) return;
        string names = string.Join(", ", selected.Take(3).Select(e => e.Name)) + (selected.Count > 3 ? "…" : "");
        if (!shell.Confirm(T("Удалить элементы", "Delete items"),
                T("Удалить безвозвратно: ", "Delete permanently: ") + names + "?", T("Удалить", "Delete"))) return;
        await RunOperationAsync(T("Не удалось удалить", "Could not delete"), async (c, ct) =>
        {
            foreach (var entry in selected) await DeleteRecursiveAsync(c, entry, ct);
            shell.Notify(T("Удалено", "Deleted"), selected.Count + T(" объект(ов)", " item(s)"));
            list.SelectedItems.Clear();
            await RefreshCoreAsync(c, ct);
        });
    }

    async Task DeleteRecursiveAsync(SftpClient c, SftpEntry entry, CancellationToken ct)
    {
        if (entry.IsDirectory && !entry.IsSymlink)
        {
            var children = await c.ListAsync(entry.FullPath, ct);
            foreach (var child in children) await DeleteRecursiveAsync(c, child, ct);
            await c.RemoveDirectoryAsync(entry.FullPath, ct);
        }
        else await c.RemoveAsync(entry.FullPath, ct);
    }

    async Task CopyOrMoveAsync(bool move)
    {
        var selected = SelectedEntries;
        if (selected.Count == 0) return;
        string title = move ? T("Переместить", "Move") : T("Копировать", "Copy");
        string? destDir = shell.Prompt(title, T("Укажите удалённую папку назначения.", "Enter the remote destination folder."), currentPath);
        if (string.IsNullOrWhiteSpace(destDir)) return;
        string destNormalized;
        try { destNormalized = SftpClient.NormalizeRemotePath(destDir.Trim()); }
        catch (Exception e) { shell.Alert(title, e.Message); return; }
        await RunOperationAsync(T("Не удалось выполнить операцию", "Operation failed"), async (c, ct) =>
        {
            var destInfo = await c.LStatAsync(destNormalized, ct);
            if (destInfo is null || !destInfo.IsDirectory) throw new IOException(T("Папка назначения не существует", "Destination folder does not exist"));
            foreach (var entry in selected)
            {
                string target = destNormalized == "/" ? "/" + entry.Name : destNormalized.TrimEnd('/') + "/" + entry.Name;
                if (target == entry.FullPath) continue;
                var existing = await c.LStatAsync(target, ct);
                if (existing is not null) throw new IOException(T("Назначение уже существует: ", "Destination already exists: ") + target);
                await CopyRecursiveAsync(c, entry, target, move, ct);
            }
            shell.Notify(move ? T("Перемещено", "Moved") : T("Скопировано", "Copied"), selected.Count + T(" объект(ов)", " item(s)"));
            await RefreshCoreAsync(c, ct);
        });
    }

    async Task CopyRecursiveAsync(SftpClient c, SftpEntry source, string dest, bool move, CancellationToken ct)
    {
        if (source.IsSymlink) throw new IOException(T("Символические ссылки не поддерживаются", "Symbolic links are not supported"));
        if (source.IsDirectory)
        {
            await c.MakeDirectoryAsync(dest, ct);
            var children = await c.ListAsync(source.FullPath, ct);
            foreach (var child in children)
            {
                string childDest = dest == "/" ? "/" + child.Name : dest.TrimEnd('/') + "/" + child.Name;
                await CopyRecursiveAsync(c, child, childDest, move, ct);
            }
            if (move) await c.RemoveDirectoryAsync(source.FullPath, ct);
        }
        else
        {
            await c.CopyFileAsync(source.FullPath, dest, move, null, ct);
        }
    }

    async Task ChangePermissionsAsync()
    {
        var selected = SelectedEntries;
        if (selected.Count != 1) return;
        var entry = selected[0];
        int current = (int)(entry.Permissions & 0x1FF);
        string? value = shell.Prompt(T("Права доступа", "Permissions"),
            T("Введите восьмеричный режим (например, 644 или 755).", "Enter octal mode (for example 644 or 755)."),
            Convert.ToString(current, 8));
        if (string.IsNullOrWhiteSpace(value)) return;
        try
        {
            int mode = Convert.ToInt32(value.Trim(), 8);
            if (mode is < 0 or > 0777) throw new FormatException("Mode out of range");
            await RunOperationAsync(T("Не удалось изменить права", "Could not change permissions"), async (c, ct) =>
            {
                await c.ChmodAsync(entry.FullPath, (uint)mode, ct);
                shell.Notify(T("Права изменены", "Permissions changed"), entry.Name + " → " + Convert.ToString(mode, 8));
                await RefreshCoreAsync(c, ct);
            });
        }
        catch (FormatException) { shell.Alert(T("Права доступа", "Permissions"), T("Некорректный восьмеричный режим.", "Invalid octal mode.")); }
    }

    void UploadFiles()
    {
        var profile = ActiveProfile;
        if (profile is null) return;
        var dialog = new OpenFileDialog
        {
            Title = T("Выберите файлы для загрузки", "Select files to upload"),
            Multiselect = true,
            CheckFileExists = true
        };
        if (dialog.ShowDialog(Window.GetWindow(this)) != true) return;
        string dir = currentPath;
        foreach (string file in dialog.FileNames)
        {
            string name = Path.GetFileName(file);
            if (!ValidName(name)) continue;
            string remote = dir == "/" ? "/" + name : dir.TrimEnd('/') + "/" + name;
            shell.Transfers.EnqueueUpload(profile.Id, file, remote);
        }
        shell.Notify(T("Загрузка в очереди", "Upload queued"), dialog.FileNames.Length + T(" файл(ов)", " file(s)"));
    }

    void DownloadSelected()
    {
        var profile = ActiveProfile;
        if (profile is null) return;
        var files = SelectedEntries.Where(e => e.IsRegularFile && !e.IsSymlink).ToList();
        if (files.Count == 0)
        {
            shell.Alert(T("Скачивание", "Download"), T("Выберите обычные файлы (папки и ссылки не скачиваются одним действием).", "Select regular files (folders and links are not downloaded in one action)."));
            return;
        }
        var dialog = new OpenFolderDialog { Title = T("Выберите локальную папку", "Select local folder"), Multiselect = false };
        if (dialog.ShowDialog(Window.GetWindow(this)) != true) return;
        foreach (var entry in files)
            shell.Transfers.EnqueueDownload(profile.Id, entry.FullPath, Path.Combine(dialog.FolderName, entry.Name));
        shell.Notify(T("Скачивание в очереди", "Download queued"), files.Count + T(" файл(ов)", " file(s)"));
    }

    async Task PreviewSelectedAsync()
    {
        var profile = ActiveProfile;
        var selected = SelectedEntries;
        if (profile is null || selected.Count != 1) return;
        var entry = selected[0];
        if (entry.IsDirectory) { await NavigateAsync(entry.FullPath); return; }
        if (entry.IsSymlink || !entry.IsRegularFile) { shell.Alert(T("Предпросмотр", "Preview"), T("Поддерживаются только обычные файлы.", "Only regular files are supported.")); return; }
        bool image = IsImage(entry.Name);
        long limit = image ? MaxPreviewImage : MaxEditorBytes;
        if (entry.Size > limit)
        {
            shell.Alert(T("Файл слишком большой", "File is too large"),
                T("Предпросмотр и редактор поддерживают файлы до ", "Preview and editor support files up to ") + FormatSize(limit) + T(". Используйте скачивание.", ". Use Download instead."));
            return;
        }
        byte[]? bytes = null;
        await RunOperationAsync(T("Не удалось прочитать файл", "Could not read file"), async (c, ct) =>
        {
            bytes = await c.ReadAllBytesAsync(entry.FullPath, limit, null, ct);
        });
        if (bytes is null) return;
        if (image)
        {
            try
            {
                var window = new ImagePreviewWindow(shell, entry.Name, bytes, entry.PermissionsText + "  ·  " + FormatSize(entry.Size)) { Owner = Window.GetWindow(this) };
                window.ShowDialog();
            }
            catch (Exception e) { shell.Alert(T("Не удалось открыть изображение", "Could not open image"), e.Message); }
            return;
        }
        string text;
        try
        {
            text = new UTF8Encoding(false, true).GetString(bytes);
            if (text.Any(c => char.IsControl(c) && c is not '\n' and not '\r' and not '\t')) throw new DecoderFallbackException("Binary data");
        }
        catch (Exception)
        {
            shell.Alert(T("Двоичный файл", "Binary file"), T("Файл не является текстом UTF-8. Скачайте его для просмотра в подходящем приложении.", "The file is not UTF-8 text. Download it to open in a suitable application."));
            return;
        }
        if (ExternalEditorRequested is not null)
        {
            ExternalEditorRequested(entry.FullPath);
            return;
        }
        Func<string, Task> save = async content =>
        {
            Exception? failure = null;
            await RunOperationAsync(T("Не удалось сохранить файл", "Could not save file"), async (c, ct) =>
            {
                try { await c.WriteAllBytesAsync(entry.FullPath, Encoding.UTF8.GetBytes(content), overwrite: true, ct); }
                catch (Exception e) { failure = e; throw; }
            });
            if (failure is not null) throw failure;
            _ = RefreshAsync();
        };
        var editor = new EditorWindow(shell, entry.Name, entry.FullPath, text, true, save) { Owner = Window.GetWindow(this) };
        editor.ShowDialog();
    }

    public void Dispose()
    {
        if (disposed) return;
        disposed = true;
        CancelOperation();
        try { client?.DisposeAsync().AsTask().Wait(500); } catch { }
        opGate.Dispose();
    }
}
