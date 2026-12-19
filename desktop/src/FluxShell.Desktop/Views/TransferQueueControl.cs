using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using FluxShell.Desktop.Controls;
using FluxShell.Desktop.Services;

namespace FluxShell.Desktop.Views;

internal sealed class TransferQueueControl : UserControl, IDisposable
{
    readonly MainWindow shell;
    readonly bool russian;
    readonly StackPanel itemsPanel = new();
    readonly TextBlock titleText = new();
    readonly Border rootBorder = new();
    readonly TransferManager manager;
    bool refreshPending;
    bool disposed;
    string T(string ru, string en) => russian ? ru : en;

    public TransferQueueControl(MainWindow shell)
    {
        this.shell = shell;
        russian = shell.State.Russian;
        manager = shell.Transfers;
        rootBorder.Background = (Brush)FindResource("Brush.Surface");
        rootBorder.BorderBrush = (Brush)FindResource("Brush.Border");
        rootBorder.BorderThickness = new Thickness(1);
        rootBorder.CornerRadius = new CornerRadius(12);
        rootBorder.Padding = new Thickness(12, 9, 12, 8);
        var grid = new Grid();
        grid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        grid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        titleText.FontSize = 11.5;
        titleText.FontWeight = FontWeights.SemiBold;
        titleText.Foreground = (Brush)FindResource("Brush.Text");
        titleText.TextWrapping = TextWrapping.Wrap;
        titleText.Margin = new Thickness(0, 0, 0, 4);
        grid.Children.Add(titleText);
        var scroll = new ScrollViewer
        {
            MaxHeight = 132,
            VerticalScrollBarVisibility = ScrollBarVisibility.Auto,
            HorizontalScrollBarVisibility = ScrollBarVisibility.Disabled,
            Focusable = false,
            Content = itemsPanel
        };
        Grid.SetRow(scroll, 1);
        grid.Children.Add(scroll);
        rootBorder.Child = grid;
        Content = rootBorder;
        manager.Changed += OnChanged;
        Loaded += (_, _) => Refresh();
        Unloaded += (_, _) => { };
        Refresh();
    }

    void OnChanged()
    {
        if (disposed) return;
        if (RefreshPending()) return;
    }

    bool RefreshPending()
    {
        if (refreshPending) return true;
        refreshPending = true;
        Dispatcher.BeginInvoke(() =>
        {
            refreshPending = false;
            if (!disposed) Refresh();
        });
        return true;
    }

    void Refresh()
    {
        var items = manager.Items.ToList();
        int active = items.Count(i => i.State is TransferState.Running or TransferState.Queued);
        titleText.Text = T("Очередь передач", "Transfer queue") + "  ·  " + items.Count + (active > 0 ? "  ·  " + T("активных: ", "active: ") + active : "");
        itemsPanel.Children.Clear();
        if (items.Count == 0)
        {
            itemsPanel.Children.Add(Ui.Text(T("Передачи не запускались. Загрузите или скачайте файл в SFTP-панели.", "No transfers yet. Upload or download a file in the SFTP pane."), 10.5, "Brush.TextMuted"));
            return;
        }
        foreach (var item in items.Take(20))
        {
            var row = new Grid { Margin = new Thickness(0, 4, 0, 4) };
            row.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            row.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            var info = new StackPanel { Margin = new Thickness(0, 0, 10, 0) };
            string direction = item.Direction == "upload" ? "↑" : "↓";
            string status = item.State switch
            {
                TransferState.Queued => T("в очереди", "queued"),
                TransferState.Running => T("выполняется", "running"),
                TransferState.Completed => T("завершено", "completed"),
                TransferState.Cancelled => T("отменено", "cancelled"),
                _ => T("ошибка", "error")
            };
            var header = new Grid();
            header.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            header.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            var left = Ui.Text(direction + "  " + item.DisplayName, 11, "Brush.Text", FontWeights.Medium, wrap: true);
            left.Margin = new Thickness(0, 0, 10, 0);
            header.Children.Add(left);
            string meta = FormatSize(item.Bytes) + " / " + FormatSize(item.Total);
            if (item.State == TransferState.Running && item.Speed > 0) meta += "  ·  " + FormatSize((long)item.Speed) + "/s";
            meta += "  ·  " + status + (item.ProfileName.Length > 0 ? "  ·  " + item.ProfileName : "");
            var right = Ui.Text(meta, 10, item.State == TransferState.Failed ? "Brush.Danger" : "Brush.TextMuted", wrap: true);
            right.HorizontalAlignment = HorizontalAlignment.Right;
            right.TextAlignment = TextAlignment.Right;
            Grid.SetColumn(right, 1);
            header.Children.Add(right);
            info.Children.Add(header);
            if (!string.IsNullOrWhiteSpace(item.Error)) info.Children.Add(Ui.Text(item.Error, 10, "Brush.Danger", wrap: true));
            var bar = new ProgressBar
            {
                Maximum = 1000,
                Value = Math.Round(item.Fraction * 1000),
                Height = 4,
                Margin = new Thickness(0, 4, 0, 0),
                Foreground = (Brush)FindResource(item.State == TransferState.Failed ? "Brush.Danger" : item.State == TransferState.Completed ? "Brush.Emerald" : "Brush.Emerald")
            };
            info.Children.Add(bar);
            row.Children.Add(info);
            var buttons = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
            if (item.State == TransferState.Running)
                buttons.Children.Add(Ui.IconButton("Icon.TabClose", T("Отменить", "Cancel"), () => manager.Cancel(item.Id), danger: true));
            else if (item.State is TransferState.Failed or TransferState.Cancelled)
            {
                buttons.Children.Add(Ui.IconButton("Icon.NavRefresh", T("Повторить", "Retry"), () => manager.Retry(item.Id)));
                buttons.Children.Add(Ui.IconButton("Icon.TabClose", T("Убрать", "Remove"), () => manager.Remove(item.Id)));
            }
            else if (item.State == TransferState.Completed)
                buttons.Children.Add(Ui.IconButton("Icon.TabClose", T("Убрать", "Remove"), () => manager.Remove(item.Id)));
            Grid.SetColumn(buttons, 1);
            row.Children.Add(buttons);
            itemsPanel.Children.Add(row);
        }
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
        manager.Changed -= OnChanged;
    }
}
