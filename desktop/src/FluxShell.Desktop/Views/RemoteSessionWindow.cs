using System.IO;
using System.Text;
using System.Text.Json.Nodes;
using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using FluxShell.Desktop.Controls;
using FluxShell.Desktop.Services;
using Microsoft.Win32;

namespace FluxShell.Desktop.Views;

/// <summary>Viewer window for FluxShell Remote (Desktop → Desktop). Uses E2EE remote envelopes; input requires the host's 'input' permission and confirmation.</summary>
internal sealed class RemoteSessionWindow : Window
{
    readonly MainWindow shell;
    readonly SyncDevice device;
    readonly RemoteClientService client;
    readonly bool russian;
    readonly string mode;
    readonly Image screen = new() { Stretch = Stretch.Uniform, Source = null };
    readonly TextBlock statusText = new(), placeholder = new(), monitorText = new(), statsText = new(), fileStatus = new(), procText = new();
    readonly ComboBox monitorCombo = new(), fpsCombo = new(), qualityCombo = new(), shellCombo = new();
    readonly CheckBox viewOnlyCheck = new();
    readonly TextBox termOutput = new(), termInput = new(), filePathBox = new(), sendTextBox = new();
    TextBox procPathBox = new();
    readonly ListBox fileList = new();
    string[] granted = [];
    string? terminalId;
    bool dragging;
    bool renderPending;
    long framesShown, lastFpsAt = Environment.TickCount64;
    int lastFps;
    FileStream? downloadStream;
    string downloadPath = "";
    long downloadSize;
    string uploadPath = "";
    bool closingByUser;

    string T(string ru, string en) => russian ? ru : en;

    RemoteSessionWindow(MainWindow shell, SyncDevice device, string mode)
    {
        this.shell = shell; this.device = device; this.mode = mode; russian = shell.State.Russian;
        Title = "FluxShell Remote · " + device.Name;
        Width = 1280; Height = 800; MinWidth = 760; MinHeight = 520;
        Background = new SolidColorBrush(Color.FromRgb(11, 16, 20)); Foreground = (Brush)Application.Current.FindResource("Brush.Text");
        FontFamily = new FontFamily("Segoe UI Variable Text, Segoe UI");
        var runtime = shell.SyncV2 ?? throw new InvalidOperationException("Sync 2.0 is unavailable");
        string[] caps = mode switch
        {
            "terminal" => ["terminal", "monitoring", "clipboard"],
            "files" => ["files-read", "files-write", "monitoring"],
            "monitor" => ["monitoring"],
            _ => ["screen", "input", "clipboard", "monitoring", "terminal", "files-read", "files-write", "programs", "power"]
        };
        client = new RemoteClientService(shell, runtime, device, caps, viewOnly: false);
        BuildUi();
        client.OnTransport += tr => Dispatcher.BeginInvoke(new Action(() => { statusText.Text = T("Транспорт: ", "Transport: ") + tr.ToUpperInvariant() + " · E2EE"; }));
        client.OnClosed += reason => Dispatcher.BeginInvoke(new Action(() => OnClosedFromClient(reason)));
        client.OnMessage += OnClientMessage;
        Loaded += (_, _) => { viewOnlyCheck.IsChecked = mode == "desktop"; client.Start(); statusText.Text = T("Ожидание подтверждения на устройстве…", "Waiting for confirmation on the remote device…"); };
        Closing += (_, _) => { if (!closingByUser) { try { client.Send(new JsonObject { ["t"] = "disconnect" }); } catch { } } client.Dispose(); try { downloadStream?.Dispose(); } catch { } };
        PreviewKeyDown += OnPreviewKeyDown;
        PreviewKeyUp += OnPreviewKeyUp;
    }

    internal static Task<RemoteSessionWindow> Open(MainWindow shell, SyncDevice device, string mode)
    {
        var window = new RemoteSessionWindow(shell, device, mode) { Owner = shell };
        window.Show();
        return Task.FromResult(window);
    }

    // ---------- UI ----------
    void BuildUi()
    {
        var root = new DockPanel();
        var toolbar = new Border { Background = new SolidColorBrush(Color.FromRgb(18, 26, 32)), BorderBrush = (Brush)Application.Current.FindResource("Brush.Border"), BorderThickness = new Thickness(0, 0, 0, 1), Padding = new Thickness(10, 8, 10, 8) };
        var bar = new WrapPanel();
        statusText.Text = T("Подключение…", "Connecting…"); statusText.FontSize = 11.5; statusText.Foreground = (Brush)Application.Current.FindResource("Brush.Emerald"); statusText.Margin = new Thickness(0, 0, 12, 4); statusText.VerticalAlignment = VerticalAlignment.Center;
        AutomationProperties.SetAutomationId(statusText, "RemoteStatusText");
        bar.Children.Add(statusText);
        monitorCombo.Width = 130; monitorCombo.Margin = new Thickness(0, 0, 6, 4); monitorCombo.SelectionChanged += (_, _) => { if (monitorCombo.SelectedIndex >= 0) SendConfig(); };
        bar.Children.Add(monitorCombo);
        fpsCombo.ItemsSource = new[] { "5", "8", "10", "15", "20", "25", "30" }; fpsCombo.SelectedItem = "10"; fpsCombo.Width = 64; fpsCombo.Margin = new Thickness(0, 0, 6, 4); fpsCombo.SelectionChanged += (_, _) => SendConfig();
        bar.Children.Add(Labeled(T("FPS", "FPS"), fpsCombo));
        qualityCombo.ItemsSource = new[] { "35", "50", "65", "75", "85" }; qualityCombo.SelectedItem = "65"; qualityCombo.Width = 64; qualityCombo.Margin = new Thickness(0, 0, 6, 4); qualityCombo.SelectionChanged += (_, _) => SendConfig();
        bar.Children.Add(Labeled(T("Качество", "Quality"), qualityCombo));
        viewOnlyCheck.Content = T("Только просмотр", "View only"); viewOnlyCheck.Foreground = Brushes.White; viewOnlyCheck.Margin = new Thickness(0, 0, 10, 4); viewOnlyCheck.Checked += (_, _) => SendConfig(); viewOnlyCheck.Unchecked += (_, _) => SendConfig();
        bar.Children.Add(viewOnlyCheck);
        sendTextBox.Width = 150; sendTextBox.Margin = new Thickness(0, 0, 4, 4); sendTextBox.ToolTip = T("Текст на удалённый ПК", "Text to remote PC"); AutomationProperties.SetAutomationId(sendTextBox, "RemoteSendText");
        bar.Children.Add(sendTextBox);
        bar.Children.Add(Small(T("Отправить текст", "Send text"), () => { string text = sendTextBox.Text; if (text.Length > 0) { client.Send(new JsonObject { ["t"] = "input", ["k"] = "text", ["text"] = text }); sendTextBox.Text = ""; } }));
        bar.Children.Add(Small(T("Буфер → ПК", "Clipboard → PC"), () => { try { client.Send(new JsonObject { ["t"] = "clipboard-set", ["text"] = Clipboard.GetText() }); } catch { } }));
        bar.Children.Add(Small(T("Буфер ← ПК", "Clipboard ← PC"), () => client.Send(new JsonObject { ["t"] = "clipboard-get" })));
        bar.Children.Add(Small(T("Во весь экран", "Fullscreen"), ToggleFullscreen));
        var disc = new Button { Content = T("Отключиться", "Disconnect"), Margin = new Thickness(0, 0, 0, 4), Padding = new Thickness(10, 3, 10, 3), Background = new SolidColorBrush(Color.FromRgb(70, 26, 26)), Foreground = Brushes.White, BorderBrush = new SolidColorBrush(Color.FromRgb(140, 50, 50)) };
        disc.Click += (_, _) => { closingByUser = true; try { client.Send(new JsonObject { ["t"] = "disconnect" }); } catch { } Close(); };
        bar.Children.Add(disc);
        statsText.Margin = new Thickness(10, 0, 0, 4); statsText.FontSize = 10.5; statsText.Foreground = new SolidColorBrush(Color.FromRgb(150, 170, 165)); statsText.VerticalAlignment = VerticalAlignment.Center;
        bar.Children.Add(statsText);
        toolbar.Child = bar;
        DockPanel.SetDock(toolbar, Dock.Top);
        root.Children.Add(toolbar);

        // right panel
        var side = new Border { Width = 330, Background = new SolidColorBrush(Color.FromRgb(15, 22, 27)), BorderBrush = (Brush)Application.Current.FindResource("Brush.Border"), BorderThickness = new Thickness(1, 0, 0, 0) };
        var sideScroll = new ScrollViewer { VerticalScrollBarVisibility = ScrollBarVisibility.Auto, HorizontalScrollBarVisibility = ScrollBarVisibility.Disabled };
        var panel = new StackPanel { Margin = new Thickness(12) };
        if (mode is "desktop" or "terminal")
        {
            panel.Children.Add(Head(T("Терминал (PowerShell / CMD / WSL)", "Terminal (PowerShell / CMD / WSL)")));
            var row = new WrapPanel();
            shellCombo.ItemsSource = new[] { "powershell", "cmd", "wsl" }; shellCombo.SelectedIndex = 0; shellCombo.Width = 130; shellCombo.Margin = new Thickness(0, 0, 6, 4);
            row.Children.Add(shellCombo);
            row.Children.Add(Small(T("Открыть", "Open"), OpenTerminal));
            row.Children.Add(Small(T("Закрыть", "Close"), () => { if (terminalId is not null) { client.Send(new JsonObject { ["t"] = "term-close", ["id"] = terminalId }); terminalId = null; } }));
            panel.Children.Add(row);
            termOutput.IsReadOnly = true; termOutput.AcceptsReturn = true; termOutput.Height = 170; termOutput.TextWrapping = TextWrapping.Wrap; termOutput.FontFamily = new FontFamily("Cascadia Mono, Consolas"); termOutput.FontSize = 11;
            termOutput.Background = new SolidColorBrush(Color.FromRgb(8, 12, 14)); termOutput.Foreground = new SolidColorBrush(Color.FromRgb(200, 235, 220)); termOutput.Margin = new Thickness(0, 6, 0, 6);
            termOutput.VerticalScrollBarVisibility = ScrollBarVisibility.Auto;
            AutomationProperties.SetAutomationId(termOutput, "RemoteTerminalOutput");
            panel.Children.Add(termOutput);
            termInput.FontFamily = new FontFamily("Cascadia Mono, Consolas"); termInput.Margin = new Thickness(0, 0, 0, 4);
            termInput.KeyDown += async (_, e) => { if (e.Key == Key.Enter) { e.Handled = true; await SendTerminalLineAsync(termInput.Text); termInput.Text = ""; } };
            AutomationProperties.SetAutomationId(termInput, "RemoteTerminalInput");
            panel.Children.Add(termInput);
            panel.Children.Add(Small(T("Отправить команду", "Send command"), async () => { await SendTerminalLineAsync(termInput.Text); termInput.Text = ""; }));
        }
        if (mode is "desktop" or "files" or "monitor")
        {
            panel.Children.Add(Head(T("Мониторинг и процессы", "Monitoring and processes")));
            monitorText.FontSize = 11; monitorText.TextWrapping = TextWrapping.Wrap; monitorText.Foreground = new SolidColorBrush(Color.FromRgb(190, 210, 204));
            monitorText.Margin = new Thickness(0, 4, 0, 4);
            AutomationProperties.SetAutomationId(monitorText, "RemoteMonitorText");
            panel.Children.Add(monitorText);
            procText.FontSize = 10.5; procText.TextWrapping = TextWrapping.Wrap; procText.Foreground = new SolidColorBrush(Color.FromRgb(140, 165, 158)); procText.Margin = new Thickness(0, 0, 0, 4);
            panel.Children.Add(procText);
            var pRow = new WrapPanel();
            pRow.Children.Add(Small(T("Обновить", "Refresh"), () => { client.Send(new JsonObject { ["t"] = "sysinfo" }); client.Send(new JsonObject { ["t"] = "proc-list" }); }));
            pRow.Children.Add(Small(T("Список процессов", "Process list"), () => client.Send(new JsonObject { ["t"] = "proc-list" })));
            panel.Children.Add(pRow);
            if (mode == "desktop")
            {
                procPathBox = new TextBox { Margin = new Thickness(0, 6, 0, 4), ToolTip = T("Полный путь к .exe (в пределах прав пользователя)", "Full path to .exe (within user rights)") };
                panel.Children.Add(procPathBox);
                panel.Children.Add(Small(T("Запустить программу", "Start program"), () => client.Send(new JsonObject { ["t"] = "proc-start", ["path"] = procPathBox.Text.Trim() })));
                panel.Children.Add(Head(T("Питание (отдельное подтверждение на ПК)", "Power (separate confirmation on the PC)")));
                var pwr = new WrapPanel();
                pwr.Children.Add(Small(T("Выключить", "Shutdown"), () => ConfirmPower("shutdown")));
                pwr.Children.Add(Small(T("Перезагрузка", "Reboot"), () => ConfirmPower("reboot")));
                pwr.Children.Add(Small(T("Сон", "Sleep"), () => ConfirmPower("sleep")));
                panel.Children.Add(pwr);
            }
        }
        if (mode is "desktop" or "files")
        {
            panel.Children.Add(Head(T("Файлы", "Files")));
            filePathBox.Text = Environment.GetFolderPath(Environment.SpecialFolder.UserProfile); filePathBox.Margin = new Thickness(0, 4, 0, 4);
            AutomationProperties.SetAutomationId(filePathBox, "RemoteFilePath");
            panel.Children.Add(filePathBox);
            var frow = new WrapPanel();
            frow.Children.Add(Small(T("Открыть папку", "List folder"), () => client.Send(new JsonObject { ["t"] = "file-list", ["path"] = filePathBox.Text.Trim() })));
            frow.Children.Add(Small(T("Скачать", "Download"), DownloadSelected));
            frow.Children.Add(Small(T("Загрузить…", "Upload…"), UploadFile));
            panel.Children.Add(frow);
            fileList.Height = 160; fileList.Margin = new Thickness(0, 6, 0, 4); fileList.Background = new SolidColorBrush(Color.FromRgb(8, 12, 14)); fileList.Foreground = new SolidColorBrush(Color.FromRgb(210, 230, 224));
            fileList.MouseDoubleClick += (_, _) => OpenSelectedFileEntry();
            AutomationProperties.SetAutomationId(fileList, "RemoteFileList");
            panel.Children.Add(fileList);
            fileStatus.FontSize = 10.5; fileStatus.TextWrapping = TextWrapping.Wrap; fileStatus.Foreground = new SolidColorBrush(Color.FromRgb(160, 185, 178)); fileStatus.Margin = new Thickness(0, 2, 0, 4);
            panel.Children.Add(fileStatus);
        }
        sideScroll.Content = panel;
        side.Child = sideScroll;
        DockPanel.SetDock(side, Dock.Right);
        root.Children.Add(side);

        // screen area
        var screenHost = new Grid { Background = new SolidColorBrush(Color.FromRgb(4, 6, 8)), ClipToBounds = true };
        screenHost.Children.Add(screen);
        placeholder.Text = T("Ожидание изображения…\nСеанс начнётся после подтверждения на удалённом устройстве.", "Waiting for video…\nThe session starts after confirmation on the remote device.");
        placeholder.Foreground = new SolidColorBrush(Color.FromRgb(130, 150, 145)); placeholder.FontSize = 14; placeholder.TextAlignment = TextAlignment.Center; placeholder.HorizontalAlignment = HorizontalAlignment.Center; placeholder.VerticalAlignment = VerticalAlignment.Center;
        AutomationProperties.SetAutomationId(placeholder, "RemotePlaceholder");
        screenHost.Children.Add(placeholder);
        screen.AllowDrop = false; screen.Focusable = true;
        screen.MouseMove += OnScreenMouseMove;
        screen.MouseLeftButtonDown += (_, e) => { dragging = true; screen.CaptureMouse(); SendMouseButton("l", true); SendMouseMove(e); };
        screen.MouseLeftButtonUp += (_, e) => { dragging = false; screen.ReleaseMouseCapture(); SendMouseButton("l", false); };
        screen.MouseRightButtonDown += (_, e) => SendMouseButton("r", true);
        screen.MouseRightButtonUp += (_, e) => SendMouseButton("r", false);
        screen.MouseWheel += (_, e) => client.Send(new JsonObject { ["t"] = "input", ["k"] = "wheel", ["delta"] = e.Delta });
        root.Children.Add(screenHost);
        Content = root;
    }

    static TextBlock Head(string text) => new() { Text = text, FontWeight = FontWeights.SemiBold, FontSize = 12, Foreground = new SolidColorBrush(Color.FromRgb(167, 243, 208)), Margin = new Thickness(0, 8, 0, 4) };
    static StackPanel Labeled(string label, FrameworkElement control)
    {
        var sp = new StackPanel { Orientation = Orientation.Horizontal, Margin = new Thickness(0, 0, 4, 4), VerticalAlignment = VerticalAlignment.Center };
        var tb = new TextBlock { Text = label, Foreground = new SolidColorBrush(Color.FromRgb(160, 180, 174)), FontSize = 11, VerticalAlignment = VerticalAlignment.Center, Margin = new Thickness(0, 0, 4, 0) };
        sp.Children.Add(tb); sp.Children.Add(control); return sp;
    }
    static Button Small(string text, Action click)
    {
        var b = new Button { Content = text, Margin = new Thickness(0, 0, 6, 4), Padding = new Thickness(9, 3, 9, 3), Background = new SolidColorBrush(Color.FromRgb(24, 38, 46)), Foreground = Brushes.White, BorderBrush = new SolidColorBrush(Color.FromRgb(45, 70, 80)), FontSize = 11.5 };
        b.Click += (_, _) => click(); return b;
    }

    void ToggleFullscreen()
    {
        if (WindowStyle == WindowStyle.None) { WindowStyle = WindowStyle.SingleBorderWindow; WindowState = WindowState.Normal; ResizeMode = ResizeMode.CanResize; }
        else { WindowStyle = WindowStyle.None; ResizeMode = ResizeMode.NoResize; WindowState = WindowState.Maximized; }
    }

    // ---------- sending ----------
    void SendConfig()
    {
        if (!IsLoaded) return;
        int monitor = Math.Max(0, monitorCombo.SelectedIndex);
        int fps = int.TryParse(fpsCombo.SelectedItem as string, out int f) ? f : 10;
        int quality = int.TryParse(qualityCombo.SelectedItem as string, out int q) ? q : 65;
        client.Send(new JsonObject { ["t"] = "config", ["monitor"] = monitor, ["fps"] = fps, ["quality"] = quality, ["viewOnly"] = viewOnlyCheck.IsChecked == true, ["scale"] = 0.75 });
    }

    void SendMouseMove(MouseEventArgs e)
    {
        if (screen.ActualWidth <= 0 || screen.ActualHeight <= 0) return;
        var p = e.GetPosition(screen);
        int nx = (int)Math.Clamp(p.X / screen.ActualWidth * 65535.0, 0, 65535), ny = (int)Math.Clamp(p.Y / screen.ActualHeight * 65535.0, 0, 65535);
        client.Send(new JsonObject { ["t"] = "input", ["k"] = "mm", ["x"] = nx, ["y"] = ny });
    }
    void OnScreenMouseMove(object sender, MouseEventArgs e) { if (screen.Source is not null) SendMouseMove(e); }
    void SendMouseButton(string b, bool down) { if (screen.Source is not null) client.Send(new JsonObject { ["t"] = "input", ["k"] = "mb", ["b"] = b, ["down"] = down }); }

    void OnPreviewKeyDown(object sender, KeyEventArgs e)
    {
        if (Keyboard.FocusedElement is TextBox) return;
        int vk = KeyInterop.VirtualKeyFromKey(e.Key == Key.System ? e.SystemKey : e.Key);
        if (vk == 0) return;
        client.Send(new JsonObject { ["t"] = "input", ["k"] = "key", ["vk"] = vk, ["down"] = true });
        e.Handled = true;
    }
    void OnPreviewKeyUp(object sender, KeyEventArgs e)
    {
        if (Keyboard.FocusedElement is TextBox) return;
        int vk = KeyInterop.VirtualKeyFromKey(e.Key == Key.System ? e.SystemKey : e.Key);
        if (vk == 0) return;
        client.Send(new JsonObject { ["t"] = "input", ["k"] = "key", ["vk"] = vk, ["down"] = false });
        e.Handled = true;
    }

    void OpenTerminal()
    {
        string id = "term" + Guid.NewGuid().ToString("N")[..6];
        client.Send(new JsonObject { ["t"] = "term-open", ["id"] = id, ["shell"] = shellCombo.SelectedItem as string ?? "powershell", ["cols"] = 120, ["rows"] = 36 });
    }
    async Task SendTerminalLineAsync(string line)
    {
        if (terminalId is null)
        {
            OpenTerminal();
            for (int i = 0; i < 30 && terminalId is null; i++) await Task.Delay(100);
        }
        if (terminalId is null) { fileStatus.Text = T("Терминал не открыт (нет разрешения или подтверждения)", "Terminal not opened (no permission or confirmation)"); return; }
        string data = Convert.ToBase64String(Encoding.UTF8.GetBytes(line + "\r"));
        client.Send(new JsonObject { ["t"] = "term-input", ["id"] = terminalId, ["data"] = data });
    }

    void ConfirmPower(string action)
    {
        string label = action switch { "shutdown" => T("выключить", "shut down"), "reboot" => T("перезагрузить", "reboot"), _ => T("перевести в сон", "sleep") };
        if (!shell.Confirm(T("Управление питанием", "Power control"), T($"Отправить запрос «{label}» на {device.Name}? Удалённое устройство дополнительно запросит подтверждение на своём экране.", $"Send \"{action}\" to {device.Name}? The remote device will additionally ask for confirmation on its screen."), T("Отправить", "Send"))) return;
        client.Send(new JsonObject { ["t"] = "power", ["action"] = action });
    }

    // ---------- files ----------
    void OpenSelectedFileEntry()
    {
        if (fileList.SelectedItem is null) return;
        string item = fileList.SelectedItem.ToString() ?? "";
        if (!item.StartsWith("[DIR] ")) return;
        string name = item[6..];
        string current = filePathBox.Text.Trim();
        filePathBox.Text = Path.Combine(current, name);
        client.Send(new JsonObject { ["t"] = "file-list", ["path"] = filePathBox.Text.Trim() });
    }

    async void DownloadSelected()
    {
        if (fileList.SelectedItem is null) return;
        string item = fileList.SelectedItem.ToString() ?? "";
        if (item.StartsWith("[DIR] ")) return;
        string name = item[(item.IndexOf("] ", 5) + 2)..];
        string remote = Path.Combine(filePathBox.Text.Trim(), name);
        var dlg = new SaveFileDialog { FileName = name };
        if (dlg.ShowDialog(this) != true) return;
        downloadPath = dlg.FileName; downloadSize = 0;
        try { downloadStream?.Dispose(); downloadStream = new FileStream(downloadPath, FileMode.Create, FileAccess.Write, FileShare.None); }
        catch { fileStatus.Text = T("Не удалось открыть локальный файл", "Cannot open local file"); return; }
        fileStatus.Text = T("Скачивание: ", "Downloading: ") + name;
        client.Send(new JsonObject { ["t"] = "file-get", ["path"] = remote, ["offset"] = 0 });
        await Task.CompletedTask;
    }

    async void UploadFile()
    {
        var dlg = new OpenFileDialog();
        if (dlg.ShowDialog(this) != true) return;
        string local = dlg.FileName, name = Path.GetFileName(local), remote = Path.Combine(filePathBox.Text.Trim(), name);
        try
        {
            using var fs = new FileStream(local, FileMode.Open, FileAccess.Read, FileShare.ReadWrite);
            uploadPath = remote;
            client.Send(new JsonObject { ["t"] = "file-put-start", ["path"] = remote });
            fileStatus.Text = T("Загрузка: ", "Uploading: ") + name;
            byte[] buffer = new byte[32 * 1024];
            long total = 0; int read;
            while ((read = await fs.ReadAsync(buffer, 0, buffer.Length)) > 0)
            {
                total += read;
                bool last = fs.Position >= fs.Length;
                client.Send(new JsonObject { ["t"] = "file-put-chunk", ["path"] = remote, ["data"] = Convert.ToBase64String(buffer, 0, read), ["last"] = last });
                while (client.PendingCount > 12) await Task.Delay(40);
                fileStatus.Text = $"{T("Загрузка", "Uploading")}: {name} · {total / 1024} KB";
            }
        }
        catch { fileStatus.Text = T("Ошибка загрузки", "Upload failed"); }
    }

    // ---------- incoming ----------
    void OnClientMessage(JsonObject payload)
    {
        string t = payload["t"]?.GetValue<string>() ?? "";
        if (t == "frame") { RenderFrame(payload); return; }
        Dispatcher.BeginInvoke(new Action(() => HandleUiMessage(t, payload)));
    }

    void RenderFrame(JsonObject payload)
    {
        if (renderPending) return;
        renderPending = true;
        string? data = payload["data"]?.GetValue<string>();
        Dispatcher.BeginInvoke(new Action(() =>
        {
            try
            {
                if (data is not null)
                {
                    byte[] bytes = Convert.FromBase64String(data);
                    var bmp = new BitmapImage();
                    using (var ms = new MemoryStream(bytes)) { bmp.BeginInit(); bmp.CacheOption = BitmapCacheOption.OnLoad; bmp.StreamSource = ms; bmp.EndInit(); }
                    bmp.Freeze();
                    screen.Source = bmp; placeholder.Visibility = Visibility.Collapsed; framesShown++;
                    long now = Environment.TickCount64;
                    if (now - lastFpsAt >= 1000) { lastFps = (int)((framesShown - lastFpsCount) * 1000 / (now - lastFpsAt)); lastFpsCount = framesShown; lastFpsAt = now; }
                    statsText.Text = $"{T("кадров/с", "fps")}: {lastFps} · {T("кадр", "frame")} {payload["w"]}×{payload["h"]} · {T("отправлено", "sent")} {client.BytesSent / 1024} KB · {T("получено", "recv")} {client.BytesReceived / 1024} KB";
                }
            }
            catch { /* ignore broken frame */ }
            finally { renderPending = false; }
        }), System.Windows.Threading.DispatcherPriority.Render);
    }
    long lastFpsCount;

    void HandleUiMessage(string t, JsonObject payload)
    {
        switch (t)
        {
            case "auth-result":
                granted = (payload["granted"] as JsonArray)?.Select(x => x?.GetValue<string>() ?? "").ToArray() ?? [];
                monitorCombo.Items.Clear();
                if (payload["monitors"] is JsonArray monitors)
                {
                    int i = 0;
                    foreach (var m in monitors.OfType<JsonObject>())
                    {
                        string label = $"{(m["primary"]?.GetValue<bool>() == true ? "★ " : "")}{m["w"]}×{m["h"]} @{m["x"]},{m["y"]}";
                        monitorCombo.Items.Add(label); i++;
                    }
                }
                if (monitorCombo.Items.Count > 0) monitorCombo.SelectedIndex = 0;
                var host = payload["host"] as JsonObject;
                statusText.Text = T("Сеанс активен: ", "Session active: ") + (host?["name"]?.GetValue<string>() ?? device.Name) + " · " + string.Join(", ", granted);
                if (payload["viewOnly"]?.GetValue<bool>() == true && !viewOnlyCheck.IsChecked!.Value) viewOnlyCheck.IsChecked = true;
                placeholder.Text = T("Ожидание изображения…", "Waiting for video…");
                SendConfig();
                client.Send(new JsonObject { ["t"] = "sysinfo" });
                break;
            case "term-opened":
                if (payload["ok"]?.GetValue<bool>() == true) { terminalId = payload["id"]?.GetValue<string>(); fileStatus.Text = T("Терминал открыт", "Terminal opened"); }
                else monitorText.Text = T("Терминал: отказ — ", "Terminal denied: ") + (payload["error"]?.GetValue<string>() ?? "");
                break;
            case "term-data":
                if (payload["id"]?.GetValue<string>() == terminalId)
                {
                    try { termOutput.AppendText(Encoding.UTF8.GetString(Convert.FromBase64String(payload["data"]?.GetValue<string>() ?? ""))); termOutput.ScrollToEnd(); } catch { }
                }
                break;
            case "term-exit":
                if (payload["id"]?.GetValue<string>() == terminalId) { termOutput.AppendText("\n[process exited]\n"); terminalId = null; }
                break;
            case "sysinfo-result":
                {
                    var disks = payload["disks"] as JsonArray;
                    string diskText = disks is null ? "" : string.Join(" | ", disks.OfType<JsonObject>().Select(d => $"{d["name"]} {d["freeGb"]}/{d["totalGb"]} GB"));
                    long up = payload["uptimeSec"]?.GetValue<long>() ?? 0;
                    monitorText.Text = $"{T("ПК", "PC")}: {payload["host"]} · {payload["os"]}\nCPU: {payload["cpu"]}% · RAM: {payload["ramUsedMb"]}/{payload["ramTotalMb"]} MB\n{diskText}\nTray: ↓{(payload["netRx"]?.GetValue<long>() ?? 0) / 1048576} MB ↑{(payload["netTx"]?.GetValue<long>() ?? 0) / 1048576} MB · Uptime: {up / 3600}:{up % 3600 / 60:00} · {T("процессов", "processes")}: {payload["processes"]}";
                }
                break;
            case "proc-result":
                if (payload["ok"]?.GetValue<bool>() == true && payload["procs"] is JsonArray procs)
                    procText.Text = string.Join(" · ", procs.OfType<JsonObject>().Select(p => $"{p["name"]} ({p["memMb"]} MB)"));
                else procText.Text = T("Нет разрешения или списка процессов", "No permission or process list");
                break;
            case "proc-start-result":
                monitorText.Text = payload["ok"]?.GetValue<bool>() == true ? T("Программа запущена", "Program started") : T("Не удалось запустить: ", "Failed to start: ") + (payload["error"]?.GetValue<string>() ?? "");
                break;
            case "power-result":
                monitorText.Text = payload["ok"]?.GetValue<bool>() == true ? T("Команда питания подтверждена на удалённом ПК", "Power command confirmed on the remote PC") : T("Команда питания отклонена", "Power command denied");
                break;
            case "clip":
                try { Clipboard.SetText(payload["text"]?.GetValue<string>() ?? ""); } catch { }
                statusText.Text = T("Буфер обмена получен", "Clipboard received");
                break;
            case "file-list-result":
                fileList.Items.Clear();
                if (payload["ok"]?.GetValue<bool>() == true)
                {
                    foreach (var e in (payload["entries"] as JsonArray ?? []).OfType<JsonObject>())
                    {
                        string name = e["name"]?.GetValue<string>() ?? "";
                        bool dir = e["dir"]?.GetValue<bool>() == true;
                        fileList.Items.Add(dir ? "[DIR] " + name : $"[{((e["size"]?.GetValue<long>() ?? 0) / 1024)} KB] {name}");
                    }
                    fileStatus.Text = $"{fileList.Items.Count} {T("элементов", "items")}";
                }
                else fileStatus.Text = T("Нет доступа: ", "Access error: ") + (payload["error"]?.GetValue<string>() ?? "");
                break;
            case "file-chunk":
                if (downloadStream is null) break;
                if (payload["ok"]?.GetValue<bool>() != true) { fileStatus.Text = T("Ошибка чтения файла: ", "Read error: ") + (payload["error"]?.GetValue<string>() ?? ""); downloadStream.Dispose(); downloadStream = null; break; }
                {
                    byte[] data = Convert.FromBase64String(payload["data"]?.GetValue<string>() ?? "");
                    downloadStream.Write(data, 0, data.Length); downloadSize += data.Length;
                    long offset = payload["offset"]?.GetValue<long>() ?? 0;
                    long size = payload["size"]?.GetValue<long>() ?? 0;
                    fileStatus.Text = $"{T("Скачано", "Downloaded")}: {downloadSize / 1024}/{size / 1024} KB";
                    if (payload["eof"]?.GetValue<bool>() == true) { downloadStream.Dispose(); downloadStream = null; fileStatus.Text = T("Файл сохранён: ", "Saved: ") + downloadPath; }
                    else client.Send(new JsonObject { ["t"] = "file-get", ["path"] = payload["path"]?.GetValue<string>() ?? "", ["offset"] = offset + data.Length });
                }
                break;
            case "file-put-ready":
                if (payload["ok"]?.GetValue<bool>() != true) fileStatus.Text = T("Загрузка отклонена: ", "Upload rejected: ") + (payload["error"]?.GetValue<string>() ?? "");
                break;
            case "file-put-done":
                fileStatus.Text = payload["ok"]?.GetValue<bool>() == true ? T("Файл загружен: ", "Uploaded: ") + (payload["path"]?.GetValue<string>() ?? "") : T("Ошибка загрузки: ", "Upload error: ") + (payload["error"]?.GetValue<string>() ?? "");
                break;
        }
    }

    void OnClosedFromClient(string reason)
    {
        statusText.Text = T("Сеанс завершён: ", "Session ended: ") + SyncText.Error(reason, russian);
        placeholder.Visibility = Visibility.Visible;
        if (reason is "denied_by_user" or "no_permission" or "remote_not_allowed" or "untrusted_device" or "peer_not_registered_on_relay" or "relay_offline")
            screen.Source = null;
    }
}
