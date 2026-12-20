using System.IO;
using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;
using FluxShell.Desktop.Controls;
using Microsoft.Win32;

namespace FluxShell.Desktop.Views;

internal sealed class FilesView : UserControl, IDisposable
{
    readonly MainWindow shell;
    readonly bool russian;
    readonly Grid mainGrid = new();
    readonly StackPanel localPane = new();
    readonly Border localCard = new();
    readonly Border localListBorder = new();
    readonly StackPanel localPanel = new();
    readonly RemoteBrowserControl remoteBrowser;
    readonly TransferQueueControl transferQueue;
    readonly ListBox localList = new();
    readonly TextBox localSearch = new();
    readonly TextBlock localPathText = new();
    readonly TextBlock localStatusText = new();
    readonly TextBlock localCountText = new();
    readonly WrapPanel drivePanel = new();
    Button localUpButton = null!;
    Button localOpenButton = null!;
    Button localDownloadButton = null!;
    Button localRenameButton = null!;
    Button localCopyButton = null!;
    Button localMoveButton = null!;
    Button localDeleteButton = null!;
    Button localNewFolderButton = null!;
    Button localNewFileButton = null!;
    readonly WrapPanel switchBar = new();
    readonly Button narrowLocalButton;
    readonly Button narrowRemoteButton;
    bool narrowMode;
    bool narrowShowRemote;
    string folder = "";
    bool searchMode;
    string localQuery = "";
    bool disposed;
    string T(string ru, string en) => russian ? ru : en;

    sealed record LocalEntry(string Name, string FullPath, bool IsDirectory, long Size, DateTime Modified, bool IsLink = false);

    public FilesView(MainWindow shell)
    {
        this.shell = shell;
        russian = shell.State.Russian;
        Background = Brushes.Transparent;
        Foreground = (Brush)FindResource("Brush.Text");
        FontFamily = new FontFamily("Segoe UI Variable Text, Segoe UI");
        folder = Directory.Exists(shell.CurrentFolder) ? shell.CurrentFolder : Environment.GetFolderPath(Environment.SpecialFolder.UserProfile);
        remoteBrowser = new RemoteBrowserControl(shell);
        transferQueue = new TransferQueueControl(shell);

        var root = new Grid { Margin = new Thickness(16, 10, 16, 14) };
        root.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        root.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });
        root.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        switchBar.Visibility = Visibility.Collapsed;
        switchBar.Orientation = Orientation.Horizontal;
        switchBar.Margin = new Thickness(0, 0, 0, 8);
        narrowLocalButton = Ui.Button("", "Icon.NavFolder", () => { narrowShowRemote = false; ArrangePanes(); }, small: true);
        narrowRemoteButton = Ui.Button("", "Icon.NavServer", () => { narrowShowRemote = true; ArrangePanes(); }, small: true);
        narrowLocalButton.Margin = new Thickness(0, 0, 6, 0);
        switchBar.Children.Add(narrowLocalButton);
        switchBar.Children.Add(narrowRemoteButton);
        Grid.SetRow(switchBar, 0);
        root.Children.Add(switchBar);
        Grid.SetRow(mainGrid, 1);
        root.Children.Add(mainGrid);

        mainGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        mainGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        mainGrid.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });
        mainGrid.RowDefinitions.Add(new RowDefinition { Height = new GridLength(0) });
        BuildLocalPane();
        mainGrid.Children.Add(localCard);
        var remoteCard = BuildRemoteCard();
        mainGrid.Children.Add(remoteCard);
        remoteCard.Tag = "remote";
        localCard.Tag = "local";
        SizeChanged += (_, _) => ArrangePanes();

        transferQueue.Margin = new Thickness(0, 10, 0, 0);
        Grid.SetRow(transferQueue, 2);
        root.Children.Add(transferQueue);
        Content = root;
        localCard.SizeChanged += (_, _) => UpdateLocalListHeight();
        Loaded += (_, _) =>
        {
            ArrangePanes();
            UpdateLocalListHeight();
            LoadLocal(folder, false);
        };
    }

    Border BuildRemoteCard()
    {
        var grid = new Grid();
        grid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        grid.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });
        var header = new Grid { Margin = new Thickness(2, 0, 0, 8) };
        header.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        header.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        header.Children.Add(new TextBlock { Text = T("Удалённый SFTP", "Remote SFTP"), FontSize = 13.5, FontWeight = FontWeights.SemiBold, Foreground = (Brush)FindResource("Brush.Text"), TextWrapping = TextWrapping.Wrap, Margin = new Thickness(0, 0, 8, 0) });
        var badge = Ui.Badge("SFTP · ProxyJump");
        badge.HorizontalAlignment = HorizontalAlignment.Right;
        Grid.SetColumn(badge, 1);
        header.Children.Add(badge);
        grid.Children.Add(header);
        Grid.SetRow(remoteBrowser, 1);
        grid.Children.Add(remoteBrowser);
        return Ui.Card(grid, 14);
    }

    void UpdateLocalListHeight()
    {
        double available = localCard.ActualHeight - 30;
        if (available <= 0) return;
        double others = 0;
        foreach (var child in localPanel.Children)
        {
            if (ReferenceEquals(child, localListBorder)) continue;
            if (child is FrameworkElement fe)
                others += fe.ActualHeight + fe.Margin.Top + fe.Margin.Bottom;
        }
        double height = Math.Clamp(available - others - 4, 90, 520);
        if (Math.Abs(localListBorder.Height - height) > 1) localListBorder.Height = height;
    }

    void BuildLocalPane()
    {
        var panel = localPanel;
        var header = new Grid { Margin = new Thickness(0, 0, 0, 8) };
        header.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        header.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        var titleStack = new StackPanel { Margin = new Thickness(0, 0, 10, 0) };
        titleStack.Children.Add(new TextBlock { Text = T("Локальные файлы", "Local files"), FontSize = 13.5, FontWeight = FontWeights.SemiBold, Foreground = (Brush)FindResource("Brush.Text"), TextWrapping = TextWrapping.Wrap });
        titleStack.Children.Add(Ui.Text(T("Локальный диск и загрузки", "Local disk and downloads"), 10.5, "Brush.TextMuted", wrap: true));
        header.Children.Add(titleStack);
        localCountText.HorizontalAlignment = HorizontalAlignment.Right;
        localCountText.VerticalAlignment = VerticalAlignment.Center;
        localCountText.FontSize = 10.5;
        localCountText.Foreground = (Brush)FindResource("Brush.TextMuted");
        localCountText.TextWrapping = TextWrapping.Wrap;
        localCountText.TextAlignment = TextAlignment.Right;
        Grid.SetColumn(localCountText, 1);
        header.Children.Add(localCountText);
        panel.Children.Add(header);

        var pathGrid = new Grid { Margin = new Thickness(0, 0, 0, 7) };
        pathGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        pathGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        pathGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        pathGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        localUpButton = Ui.IconButton("Icon.SftpUp", T("Наверх", "Up"), GoUpLocal);
        pathGrid.Children.Add(localUpButton);
        var pathBorder = new Border
        {
            Background = (Brush)FindResource("Brush.SurfaceAlt"),
            BorderBrush = (Brush)FindResource("Brush.Border"),
            BorderThickness = new Thickness(1),
            CornerRadius = new CornerRadius(9),
            Padding = new Thickness(9, 7, 9, 7),
            Margin = new Thickness(5, 0, 5, 0),
            Child = localPathText
        };
        localPathText.FontFamily = new FontFamily("Cascadia Mono, Consolas");
        localPathText.FontSize = 10.5;
        localPathText.Foreground = (Brush)FindResource("Brush.Text");
        localPathText.TextTrimming = TextTrimming.CharacterEllipsis;
        Grid.SetColumn(pathBorder, 1);
        pathGrid.Children.Add(pathBorder);
        var refresh = Ui.IconButton("Icon.NavRefresh", T("Обновить", "Refresh"), () => LoadLocal(folder, false));
        Grid.SetColumn(refresh, 2);
        pathGrid.Children.Add(refresh);
        panel.Children.Add(pathGrid);

        drivePanel.Margin = new Thickness(0, 0, 0, 6);
        drivePanel.Orientation = Orientation.Horizontal;
        panel.Children.Add(drivePanel);
        foreach (var drive in DriveInfo.GetDrives())
        {
            try
            {
                if (!drive.IsReady) continue;
                string rootPath = drive.RootDirectory.FullName;
                var btn = Ui.Button(drive.Name.TrimEnd('\\'), "Icon.NavFolder", () => LoadLocal(rootPath, false), small: true);
                btn.Margin = new Thickness(0, 0, 5, 5);
                btn.FontSize = 10.5;
                drivePanel.Children.Add(btn);
            }
            catch { }
        }

        var searchGrid = new Grid { Margin = new Thickness(0, 0, 0, 7) };
        searchGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        searchGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        searchGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        localSearch.Style = (Style)FindResource("Input.Text");
        localSearch.MinHeight = 32;
        localSearch.Padding = new Thickness(9, 5, 9, 5);
        localSearch.FontSize = 11;
        localSearch.Tag = T("Фильтр или Enter — рекурсивный поиск", "Filter or Enter for recursive search");
        localSearch.TextChanged += (_, _) => { if (!searchMode) RenderLocal(); };
        localSearch.KeyDown += (_, e) => { if (e.Key == Key.Enter) { _ = SearchLocalAsync(); e.Handled = true; } };
        searchGrid.Children.Add(localSearch);
        var searchButton = Ui.IconButton("Icon.ToolsSearch", T("Рекурсивный поиск", "Recursive search"), () => _ = SearchLocalAsync());
        searchButton.Margin = new Thickness(4, 0, 0, 0);
        Grid.SetColumn(searchButton, 1);
        searchGrid.Children.Add(searchButton);
        var clear = Ui.IconButton("Icon.TabClose", T("Сбросить поиск", "Clear search"), () => { localSearch.Text = ""; LoadLocal(folder, false); });
        clear.Margin = new Thickness(4, 0, 0, 0);
        Grid.SetColumn(clear, 2);
        searchGrid.Children.Add(clear);
        panel.Children.Add(searchGrid);

        var listBorder = localListBorder;
        listBorder.Background = (Brush)FindResource("Brush.SurfaceAlt");
        listBorder.BorderBrush = (Brush)FindResource("Brush.Border");
        listBorder.BorderThickness = new Thickness(1);
        listBorder.CornerRadius = new CornerRadius(10);
        listBorder.Height = 275;
        listBorder.ClipToBounds = true;
        var listGrid = new Grid();
        listGrid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        listGrid.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });
        var listHeader = new Border
        {
            Background = (Brush)FindResource("Brush.Surface"),
            BorderBrush = (Brush)FindResource("Brush.Border"),
            BorderThickness = new Thickness(0, 0, 0, 1),
            Padding = new Thickness(9, 6, 9, 6),
            Child = BuildLocalHeader()
        };
        listGrid.Children.Add(listHeader);
        localList.Padding = new Thickness(0);
        localList.BorderThickness = new Thickness(0);
        localList.Background = Brushes.Transparent;
        localList.SelectionMode = SelectionMode.Extended;
        localList.SelectionChanged += (_, _) => UpdateLocalSelection();
        localList.MouseDoubleClick += (_, _) => OpenLocalSelected();
        localList.PreviewMouseRightButtonDown += (_, e) =>
        {
            if (e.OriginalSource is DependencyObject source && ItemsControl.ContainerFromElement(localList, source) is ListBoxItem item)
            {
                if (!item.IsSelected) { localList.SelectedItems.Clear(); item.IsSelected = true; }
                item.Focus();
            }
        };
        localList.ContextMenu = BuildLocalMenu();
        Grid.SetRow(localList, 1);
        listGrid.Children.Add(localList);
        listBorder.Child = listGrid;
        panel.Children.Add(listBorder);

        var actions = new WrapPanel { Margin = new Thickness(0, 7, 0, 0) };
        localNewFolderButton = Ui.Button(T("Папка", "Folder"), "Icon.SftpFolderAdd", () => CreateLocal(true), small: true);
        localNewFileButton = Ui.Button(T("Файл", "File"), "Icon.Add", () => CreateLocal(false), small: true);
        localOpenButton = Ui.Button(T("Открыть", "Open"), "Icon.NavFile", OpenLocalSelected, small: true);
        localRenameButton = Ui.Button(T("Имя", "Rename"), "Icon.SftpRename", RenameLocal, small: true);
        localDownloadButton = Ui.Button(T("На сервер", "To remote"), "Icon.SftpUpload", UploadLocalSelected, small: true);
        localCopyButton = Ui.Button(T("Копировать", "Copy"), "Icon.SftpCopy", () => CopyMoveLocal(false), small: true);
        localMoveButton = Ui.Button(T("Переместить", "Move"), "Icon.NavTransfer", () => CopyMoveLocal(true), small: true);
        localDeleteButton = Ui.Button(T("Удалить", "Delete"), "Icon.SftpTrash", DeleteLocalSelected, small: true, iconBrushKey: "Brush.Danger");
        foreach (var b in new[] { localNewFolderButton, localNewFileButton, localOpenButton, localRenameButton, localDownloadButton, localCopyButton, localMoveButton, localDeleteButton })
        {
            b.Margin = new Thickness(0, 0, 5, 5);
            actions.Children.Add(b);
        }
        panel.Children.Add(actions);
        localStatusText.FontSize = 10.5;
        localStatusText.Foreground = (Brush)FindResource("Brush.TextMuted");
        localStatusText.TextWrapping = TextWrapping.Wrap;
        panel.Children.Add(localStatusText);
        localCard.Child = new ScrollViewer
        {
            Content = panel,
            VerticalScrollBarVisibility = ScrollBarVisibility.Auto,
            HorizontalScrollBarVisibility = ScrollBarVisibility.Disabled,
            Focusable = false
        };
        localCard.Style = (Style)FindResource("Card");
        localCard.Padding = new Thickness(14);
    }

    Grid BuildLocalHeader()
    {
        var grid = new Grid();
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(78) });
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(68) });
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(100) });
        AddCell(grid, T("ИМЯ", "NAME"), 0, 9.5);
        AddCell(grid, T("ТИП", "TYPE"), 1, 9.5);
        AddCell(grid, T("РАЗМЕР", "SIZE"), 2, 9.5);
        AddCell(grid, T("ИЗМЕНЁН", "MODIFIED"), 3, 9.5);
        return grid;
    }

    static void AddCell(Grid grid, string text, int col, double size)
    {
        var tb = Ui.Text(text, size, "Brush.TextMuted", FontWeights.SemiBold);
        Grid.SetColumn(tb, col);
        grid.Children.Add(tb);
    }

    FrameworkElement BuildLocalRow(LocalEntry e)
    {
        var grid = new Grid { MinHeight = 27 };
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(78) });
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(68) });
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(100) });
        var namePanel = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
        namePanel.Children.Add(new FluxIcon
        {
            Data = (Geometry)FindResource(e.IsDirectory ? "Icon.NavFolder" : "Icon.NavFile"),
            Foreground = (Brush)FindResource(e.IsDirectory ? "Brush.Emerald" : "Brush.TextSecondary"),
            Width = 14, Height = 14, Margin = new Thickness(0, 0, 7, 0), VerticalAlignment = VerticalAlignment.Center
        });
        namePanel.Children.Add(new TextBlock { Text = e.Name, FontSize = 11.5, Foreground = (Brush)FindResource("Brush.Text"), TextTrimming = TextTrimming.CharacterEllipsis, VerticalAlignment = VerticalAlignment.Center });
        grid.Children.Add(namePanel);
        var kind = Ui.Text(e.IsDirectory ? T("Папка", "Folder") : T("Файл", "File"), 10, "Brush.TextSecondary");
        Grid.SetColumn(kind, 1); grid.Children.Add(kind);
        var size = Ui.Text(e.IsDirectory ? "—" : FormatSize(e.Size), 10, "Brush.TextSecondary");
        size.FontFamily = new FontFamily("Cascadia Mono, Consolas");
        Grid.SetColumn(size, 2); grid.Children.Add(size);
        var date = Ui.Text(e.Modified == default ? "—" : e.Modified.ToString("yyyy-MM-dd HH:mm"), 10, "Brush.TextMuted");
        date.FontFamily = new FontFamily("Cascadia Mono, Consolas");
        Grid.SetColumn(date, 3); grid.Children.Add(date);
        return grid;
    }

    ContextMenu BuildLocalMenu()
    {
        var open = Ui.Item(T("Открыть", "Open"), OpenLocalSelected);
        var upload = Ui.Item(T("Загрузить на сервер", "Upload to server"), UploadLocalSelected);
        var rename = Ui.Item(T("Переименовать", "Rename"), RenameLocal);
        var copy = Ui.Item(T("Копировать в…", "Copy to…"), () => CopyMoveLocal(false));
        var move = Ui.Item(T("Переместить в…", "Move to…"), () => CopyMoveLocal(true));
        var delete = Ui.Item(T("Удалить", "Delete"), DeleteLocalSelected);
        var copyPath = Ui.Item(T("Копировать путь", "Copy path"), () =>
        {
            var selected = SelectedLocal();
            if (selected.Count > 0) { Clipboard.SetText(selected[0].FullPath); shell.Notify(T("Путь скопирован", "Path copied"), selected[0].Name); }
        });
        var menu = Ui.Menu();
        foreach (var item in new[] { open, upload, rename, copy, move, copyPath }) menu.Items.Add(item);
        menu.Items.Add(Ui.Separator());
        menu.Items.Add(delete);
        return menu;
    }

    void ArrangePanes()
    {
        if (mainGrid.Children.Count < 2) return;
        narrowMode = ActualWidth > 0 && ActualWidth < 990;
        narrowLocalButton.Content = T("Локальные файлы", "Local files");
        narrowRemoteButton.Content = T("Удалённый SFTP", "Remote SFTP");
        narrowLocalButton.Style = (Style)FindResource(narrowMode && !narrowShowRemote ? "Button.ChipActive" : "Button.Chip");
        narrowRemoteButton.Style = (Style)FindResource(narrowMode && narrowShowRemote ? "Button.ChipActive" : "Button.Chip");
        switchBar.Visibility = narrowMode ? Visibility.Visible : Visibility.Collapsed;
        if (mainGrid.Children[1] is not FrameworkElement remote) return;
        if (narrowMode)
        {
            mainGrid.ColumnDefinitions[0].Width = new GridLength(1, GridUnitType.Star);
            mainGrid.ColumnDefinitions[1].Width = new GridLength(0);
            mainGrid.RowDefinitions[0].Height = new GridLength(1, GridUnitType.Star);
            mainGrid.RowDefinitions[1].Height = new GridLength(0);
            Grid.SetColumn(localCard, 0); Grid.SetRow(localCard, 0);
            Grid.SetColumn(remote, 0); Grid.SetRow(remote, 0);
            localCard.Margin = new Thickness(0);
            remote.Margin = new Thickness(0);
            localCard.Visibility = narrowShowRemote ? Visibility.Collapsed : Visibility.Visible;
            remote.Visibility = narrowShowRemote ? Visibility.Visible : Visibility.Collapsed;
        }
        else
        {
            mainGrid.ColumnDefinitions[0].Width = new GridLength(1, GridUnitType.Star);
            mainGrid.ColumnDefinitions[1].Width = new GridLength(1, GridUnitType.Star);
            mainGrid.RowDefinitions[0].Height = new GridLength(1, GridUnitType.Star);
            mainGrid.RowDefinitions[1].Height = new GridLength(0);
            Grid.SetColumn(localCard, 0); Grid.SetRow(localCard, 0);
            localCard.Margin = new Thickness(0, 0, 5, 0);
            Grid.SetColumn(remote, 1); Grid.SetRow(remote, 0);
            remote.Margin = new Thickness(5, 0, 0, 0);
            localCard.Visibility = Visibility.Visible;
            remote.Visibility = Visibility.Visible;
        }
    }

    void LoadLocal(string path, bool recursiveResults)
    {
        try
        {
            if (!Directory.Exists(path)) path = Environment.GetFolderPath(Environment.SpecialFolder.UserProfile);
            if (!recursiveResults) { folder = Path.GetFullPath(path); shell.CurrentFolder = folder; searchMode = false; }
            localPathText.Text = folder;
            localPathText.ToolTip = folder;
            RenderLocal();
        }
        catch (Exception e) { shell.Alert(T("Не удалось открыть папку", "Could not open folder"), e.Message); }
    }

    void RenderLocal()
    {
        List<LocalEntry> entries = [];
        try
        {
            localQuery = localSearch.Text.Trim();
            if (!string.IsNullOrEmpty(localQuery))
            {
                entries = Directory.EnumerateFileSystemEntries(folder)
                    .Select(CreateLocalEntry)
                    .Where(e => e is not null && e.Name.Contains(localQuery, StringComparison.OrdinalIgnoreCase))
                    .Select(e => e!).OrderBy(e => e.IsDirectory ? 0 : 1).ThenBy(e => e.Name, StringComparer.OrdinalIgnoreCase).ToList();
            }
            else
            {
                entries = Directory.EnumerateFileSystemEntries(folder)
                    .Select(CreateLocalEntry).Where(e => e is not null).Select(e => e!)
                    .OrderBy(e => e.IsDirectory ? 0 : 1).ThenBy(e => e.Name, StringComparer.OrdinalIgnoreCase).ToList();
            }
        }
        catch (Exception e)
        {
            localStatusText.Text = e.Message;
        }
        localList.Items.Clear();
        foreach (var entry in entries.Take(5000))
        {
            var item = new ListBoxItem
            {
                Content = BuildLocalRow(entry),
                Tag = entry,
                ToolTip = entry.FullPath,
                HorizontalContentAlignment = HorizontalAlignment.Stretch
            };
            AutomationProperties.SetName(item, entry.Name);
            localList.Items.Add(item);
        }
        localCountText.Text = T("Объектов: ", "Items: ") + entries.Count;
        if (entries.Count == 0) localStatusText.Text = string.IsNullOrEmpty(localQuery) ? T("Папка пуста", "Folder is empty") : T("Ничего не найдено", "Nothing found");
        else localStatusText.Text = T("Ничего не выбрано", "Nothing selected");
        UpdateLocalSelection();
    }

    LocalEntry? CreateLocalEntry(string path)
    {
        try
        {
            var info = new FileInfo(path);
            if (info.Exists)
                return new LocalEntry(info.Name, info.FullName, false, info.Length, info.LastWriteTime, info.LinkTarget is not null);
            var dir = new DirectoryInfo(path);
            if (dir.Exists)
                return new LocalEntry(dir.Name, dir.FullName, true, 0, dir.LastWriteTime, dir.LinkTarget is not null);
        }
        catch { }
        return null;
    }

    async Task SearchLocalAsync()
    {
        string query = localSearch.Text.Trim();
        if (query.Length == 0) { LoadLocal(folder, false); return; }
        string root = folder;
        localStatusText.Text = T("Поиск…", "Searching…");
        List<LocalEntry> results = [];
        try
        {
            await Task.Run(() =>
            {
                var queue = new Queue<(string Path, int Depth)>();
                queue.Enqueue((root, 0));
                int scanned = 0;
                while (queue.Count > 0 && results.Count < 250 && scanned < 4000)
                {
                    var (dir, depth) = queue.Dequeue();
                    try
                    {
                        foreach (string entry in Directory.EnumerateFileSystemEntries(dir))
                        {
                            scanned++;
                            bool isDir = Directory.Exists(entry);
                            if (Path.GetFileName(entry).Contains(query, StringComparison.OrdinalIgnoreCase))
                            {
                                var item = CreateLocalEntry(entry);
                                if (item is not null) results.Add(item);
                            }
                            if (isDir && depth < 4 && new DirectoryInfo(entry).LinkTarget is null) queue.Enqueue((entry, depth + 1));
                            if (results.Count >= 250 || scanned >= 4000) break;
                        }
                    }
                    catch { }
                }
            });
        }
        catch (Exception e) { shell.Alert(T("Ошибка поиска", "Search failed"), e.Message); return; }
        searchMode = true;
        localList.Items.Clear();
        foreach (var entry in results)
        {
            var item = new ListBoxItem
            {
                Content = BuildLocalRow(entry), Tag = entry, ToolTip = entry.FullPath,
                HorizontalContentAlignment = HorizontalAlignment.Stretch
            };
            AutomationProperties.SetName(item, entry.Name);
            localList.Items.Add(item);
        }
        localCountText.Text = T("Найдено: ", "Found: ") + results.Count;
        localStatusText.Text = T("Результаты поиска в ", "Search results in ") + root;
        UpdateLocalSelection();
    }

    List<LocalEntry> SelectedLocal() => localList.SelectedItems.OfType<ListBoxItem>().Select(i => i.Tag).OfType<LocalEntry>().ToList();

    void UpdateLocalSelection()
    {
        var selected = SelectedLocal();
        bool any = selected.Count > 0;
        if (localOpenButton is null) return;
        localOpenButton.IsEnabled = selected.Count == 1;
        localRenameButton.IsEnabled = selected.Count == 1;
        localDownloadButton.IsEnabled = selected.Any(e => !e.IsDirectory);
        localCopyButton.IsEnabled = any;
        localMoveButton.IsEnabled = any;
        localDeleteButton.IsEnabled = any;
        if (!any) { if (localList.Items.Count > 0) localStatusText.Text = T("Ничего не выбрано", "Nothing selected"); }
        else localStatusText.Text = T("Выбрано: ", "Selected: ") + selected.Count + "  ·  " + selected[0].Name + "  ·  " + selected[0].FullPath;
    }

    void GoUpLocal()
    {
        if (searchMode) { LoadLocal(folder, false); return; }
        var parent = Directory.GetParent(folder);
        if (parent is not null) LoadLocal(parent.FullName, false);
    }

    void OpenLocalSelected()
    {
        var selected = SelectedLocal();
        if (selected.Count != 1) return;
        var entry = selected[0];
        if (entry.IsDirectory)
        {
            if (searchMode) { localSearch.Text = ""; }
            LoadLocal(entry.FullPath, false);
            return;
        }
        try { System.Diagnostics.Process.Start(new System.Diagnostics.ProcessStartInfo(entry.FullPath) { UseShellExecute = true }); }
        catch (Exception e) { shell.Alert(T("Не удалось открыть файл", "Could not open file"), e.Message); }
    }

    void CreateLocal(bool directory)
    {
        string title = directory ? T("Новая папка", "New folder") : T("Новый файл", "New file");
        string? name = shell.Prompt(title, T("Введите имя в текущей папке.", "Enter a name in the current folder."), "", T("Создать", "Create"));
        if (string.IsNullOrWhiteSpace(name)) return;
        try
        {
            if (directory) LocalFiles.Create(folder, name);
            else LocalFiles.CreateFile(folder, name);
            shell.Notify(directory ? T("Папка создана", "Folder created") : T("Файл создан", "File created"), name);
            LoadLocal(folder, false);
        }
        catch (Exception e) { shell.Alert(T("Не удалось создать", "Could not create"), e.Message); }
    }

    void RenameLocal()
    {
        var selected = SelectedLocal();
        if (selected.Count != 1) return;
        var entry = selected[0];
        string? name = shell.Prompt(T("Переименовать", "Rename"), T("Введите новое имя для «", "Enter a new name for \"") + entry.Name + "».", entry.Name);
        if (string.IsNullOrWhiteSpace(name) || name == entry.Name) return;
        try
        {
            LocalFiles.Rename(entry.FullPath, name);
            shell.Notify(T("Переименовано", "Renamed"), entry.Name + " → " + name);
            LoadLocal(folder, false);
        }
        catch (Exception e) { shell.Alert(T("Не удалось переименовать", "Could not rename"), e.Message); }
    }

    void DeleteLocalSelected()
    {
        var selected = SelectedLocal();
        if (selected.Count == 0) return;
        if (shell.State.ConfirmDelete)
        {
            string names = string.Join(", ", selected.Take(3).Select(e => e.Name)) + (selected.Count > 3 ? "…" : "");
            if (!shell.Confirm(T("Удалить элементы", "Delete items"), T("Удалить безвозвратно: ", "Delete permanently: ") + names + "?", T("Удалить", "Delete"))) return;
        }
        try
        {
            foreach (var entry in selected) LocalFiles.Delete(entry.FullPath);
            shell.Notify(T("Удалено", "Deleted"), selected.Count + T(" объект(ов)", " item(s)"));
            LoadLocal(folder, false);
        }
        catch (Exception e) { shell.Alert(T("Не удалось удалить", "Could not delete"), e.Message); }
    }

    void CopyMoveLocal(bool move)
    {
        var selected = SelectedLocal();
        if (selected.Count == 0) return;
        string title = move ? T("Переместить", "Move") : T("Копировать", "Copy");
        string? dest = shell.Prompt(title, T("Укажите локальную папку назначения.", "Enter the local destination folder."), folder);
        if (string.IsNullOrWhiteSpace(dest)) return;
        try
        {
            string destRoot = Path.GetFullPath(dest.Trim());
            if (!Directory.Exists(destRoot)) throw new IOException(T("Папка назначения не существует.", "Destination folder does not exist."));
            foreach (var entry in selected)
            {
                string target = Path.Combine(destRoot, entry.Name);
                if (string.Equals(Path.GetFullPath(target), entry.FullPath, StringComparison.OrdinalIgnoreCase)) continue;
                if (File.Exists(target) || Directory.Exists(target)) throw new IOException(T("Назначение уже существует: ", "Destination already exists: ") + target);
                string srcFull = Path.GetFullPath(entry.FullPath).TrimEnd(Path.DirectorySeparatorChar);
                if (entry.IsDirectory && destRoot.StartsWith(srcFull + Path.DirectorySeparatorChar, StringComparison.OrdinalIgnoreCase))
                    throw new IOException(T("Нельзя копировать папку внутрь себя.", "Cannot copy a folder into itself."));
                if (entry.IsDirectory)
                {
                    CopyDirectory(entry.FullPath, target);
                    if (move) Directory.Delete(entry.FullPath, true);
                }
                else
                {
                    File.Copy(entry.FullPath, target);
                    if (move) File.Delete(entry.FullPath);
                }
            }
            shell.Notify(move ? T("Перемещено", "Moved") : T("Скопировано", "Copied"), selected.Count + T(" объект(ов)", " item(s)"));
            LoadLocal(folder, false);
        }
        catch (Exception e) { shell.Alert(title, e.Message); }
    }

    static void CopyDirectory(string source, string dest)
    {
        Directory.CreateDirectory(dest);
        foreach (string file in Directory.GetFiles(source)) File.Copy(file, Path.Combine(dest, Path.GetFileName(file)));
        foreach (string dir in Directory.GetDirectories(source)) CopyDirectory(dir, Path.Combine(dest, Path.GetFileName(dir)));
    }

    void UploadLocalSelected()
    {
        var selected = SelectedLocal().Where(e => !e.IsDirectory).ToList();
        if (selected.Count == 0) return;
        var profile = remoteBrowser.ActiveProfile;
        if (profile is null) { shell.Alert(T("Нет SSH-профиля", "No SSH profile"), T("Создайте SSH-профиль и выберите его в SFTP-панели.", "Create an SSH profile and select it in the SFTP pane.")); return; }
        var browserPath = remoteBrowser.CurrentPath;
        foreach (var file in selected)
        {
            string remote = browserPath == "/" ? "/" + file.Name : browserPath.TrimEnd('/') + "/" + file.Name;
            shell.Transfers.EnqueueUpload(profile.Id, file.FullPath, remote);
        }
        shell.Notify(T("Загрузка в очереди", "Upload queued"), selected.Count + T(" файл(ов)", " file(s)"));
    }

    static string FormatSize(long bytes)
    {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return (bytes / 1024.0).ToString("0.0") + " KB";
        if (bytes < 1024L * 1024 * 1024) return (bytes / 1048576.0).ToString("0.0") + " MB";
        return (bytes / 1073741824.0).ToString("0.00") + " GB";
    }

    public void Dispose()
    {
        if (disposed) return;
        disposed = true;
        transferQueue.Dispose();
        remoteBrowser.Dispose();
    }
}
