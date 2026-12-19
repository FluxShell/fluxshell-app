using System.IO;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using FluxShell.Desktop.Controls;
using FluxShell.Desktop.Views;

namespace FluxShell.Desktop.Dialogs;

internal sealed class EditorWindow : Window
{
    readonly CodeEditorControl editor;
    readonly MainWindow shell;
    readonly bool russian;
    readonly Func<string, Task> save;
    string displayTitle;

    string T(string ru, string en) => russian ? ru : en;

    public EditorWindow(MainWindow shell, string title, string path, string text, bool editable, Func<string, Task> save)
    {
        this.shell = shell;
        russian = shell.State.Russian;
        this.save = save;
        displayTitle = title;
        Title = title;
        Width = 1060;
        Height = 730;
        MinWidth = 420;
        MinHeight = 320;
        WindowStyle = WindowStyle.None;
        AllowsTransparency = true;
        Background = Brushes.Transparent;
        ResizeMode = ResizeMode.NoResize;
        ShowInTaskbar = false;
        WindowStartupLocation = WindowStartupLocation.CenterOwner;
        Owner = shell;
        UseLayoutRounding = true;
        SnapsToDevicePixels = true;
        FontFamily = new FontFamily("Segoe UI Variable Text, Segoe UI");
        Foreground = (Brush)FindResource("Brush.Text");
        Ui.FitWindow(this, 1060, 730);

        var border = new Border
        {
            Background = (Brush)FindResource("Brush.Surface"),
            BorderBrush = (Brush)FindResource("Brush.BorderStrong"),
            BorderThickness = new Thickness(1),
            CornerRadius = new CornerRadius(16)
        };
        var grid = new Grid();
        grid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        grid.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });
        var header = new Border { Padding = new Thickness(18, 12, 12, 12), Background = Brushes.Transparent };
        header.MouseLeftButtonDown += (_, e) => { if (e.LeftButton == MouseButtonState.Pressed) DragMove(); };
        var headerGrid = new Grid();
        headerGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        headerGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        headerGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        var iconBadge = new Border
        {
            Width = 30, Height = 30, CornerRadius = new CornerRadius(8),
            Background = (Brush)FindResource("Brush.EmeraldBg"),
            BorderBrush = (Brush)FindResource("Brush.EmeraldBorder"), BorderThickness = new Thickness(1),
            Child = new FluxIcon { Data = Ui.Geometry("Icon.NavCode"), Width = 15, Height = 15, Foreground = (Brush)FindResource("Brush.Emerald") }
        };
        headerGrid.Children.Add(iconBadge);
        var titleText = Ui.Text(title, 14, "Brush.Text", FontWeights.SemiBold);
        titleText.Margin = new Thickness(10, 0, 10, 0);
        titleText.TextTrimming = TextTrimming.CharacterEllipsis;
        titleText.ToolTip = title;
        Grid.SetColumn(titleText, 1);
        headerGrid.Children.Add(titleText);
        var close = new Button
        {
            Style = (Style)FindResource("Button.TabClose"),
            Content = new FluxIcon { Data = Ui.Geometry("Icon.TabClose"), Width = 12, Height = 12, Foreground = (Brush)FindResource("Brush.TextSecondary") }
        };
        close.Click += (_, _) => Close();
        Grid.SetColumn(close, 2);
        headerGrid.Children.Add(close);
        header.Child = headerGrid;
        grid.Children.Add(header);

        editor = new CodeEditorControl(russian, path);
        editor.SetDocument(text, path, editable);
        editor.SaveRequested = async (_, content) =>
        {
            await this.save(content);
            editor.MarkSaved();
            shell.Notify(T("Файл сохранён", "File saved"), title);
        };
        editor.SaveFailed = (t, msg) => shell.Alert(t, msg);
        var editorBorder = new Border
        {
            Margin = new Thickness(14, 0, 14, 14),
            BorderBrush = (Brush)FindResource("Brush.Border"),
            BorderThickness = new Thickness(1),
            CornerRadius = new CornerRadius(11),
            ClipToBounds = true,
            Child = editor
        };
        Grid.SetRow(editorBorder, 1);
        grid.Children.Add(editorBorder);
        border.Child = grid;
        Content = border;

        Closing += (_, e) =>
        {
            if (editor.IsDirty && !shell.Confirm(T("Закрыть без сохранения?", "Close without saving?"),
                    T("В файле есть несохранённые изменения. Закрыть редактор и потерять их?", "The file has unsaved changes. Close the editor and discard them?"),
                    T("Закрыть", "Close")))
                e.Cancel = true;
        };
    }
}

internal sealed class ImagePreviewWindow : Window
{
    public ImagePreviewWindow(MainWindow shell, string title, byte[] bytes, string details)
    {
        Title = title;
        Width = 960;
        Height = 720;
        MinWidth = 360;
        MinHeight = 260;
        WindowStyle = WindowStyle.None;
        AllowsTransparency = true;
        Background = Brushes.Transparent;
        ResizeMode = ResizeMode.NoResize;
        ShowInTaskbar = false;
        WindowStartupLocation = WindowStartupLocation.CenterOwner;
        Owner = shell;
        UseLayoutRounding = true;
        FontFamily = new FontFamily("Segoe UI Variable Text, Segoe UI");
        Foreground = (Brush)FindResource("Brush.Text");
        Ui.FitWindow(this, 960, 720);

        var bitmap = new BitmapImage();
        using (var ms = new MemoryStream(bytes))
        {
            bitmap.BeginInit();
            bitmap.CacheOption = BitmapCacheOption.OnLoad;
            bitmap.StreamSource = ms;
            bitmap.EndInit();
        }
        bitmap.Freeze();

        var border = new Border
        {
            Background = (Brush)FindResource("Brush.Surface"),
            BorderBrush = (Brush)FindResource("Brush.BorderStrong"),
            BorderThickness = new Thickness(1),
            CornerRadius = new CornerRadius(16)
        };
        var grid = new Grid();
        grid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        grid.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });
        grid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        var header = new Border { Padding = new Thickness(18, 12, 12, 12) };
        header.MouseLeftButtonDown += (_, e) => { if (e.LeftButton == MouseButtonState.Pressed) DragMove(); };
        var hg = new Grid();
        hg.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        hg.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        hg.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        hg.Children.Add(new Border
        {
            Width = 30, Height = 30, CornerRadius = new CornerRadius(8),
            Background = (Brush)FindResource("Brush.EmeraldBg"), BorderBrush = (Brush)FindResource("Brush.EmeraldBorder"),
            BorderThickness = new Thickness(1),
            Child = new FluxIcon { Data = (Geometry)FindResource("Icon.SftpImage"), Width = 15, Height = 15, Foreground = (Brush)FindResource("Brush.Emerald") }
        });
        var titleText = Ui.Text(title, 14, "Brush.Text", FontWeights.SemiBold);
        titleText.Margin = new Thickness(10, 0, 10, 0);
        titleText.TextTrimming = TextTrimming.CharacterEllipsis;
        titleText.ToolTip = title;
        Grid.SetColumn(titleText, 1);
        hg.Children.Add(titleText);
        var close = new Button
        {
            Style = (Style)FindResource("Button.TabClose"),
            Content = new FluxIcon { Data = (Geometry)FindResource("Icon.TabClose"), Width = 12, Height = 12, Foreground = (Brush)FindResource("Brush.TextSecondary") }
        };
        close.Click += (_, _) => Close();
        Grid.SetColumn(close, 2);
        hg.Children.Add(close);
        header.Child = hg;
        grid.Children.Add(header);

        var imageBorder = new Border
        {
            Margin = new Thickness(14, 0, 14, 0),
            Background = new SolidColorBrush(Color.FromRgb(10, 13, 15)),
            BorderBrush = (Brush)FindResource("Brush.Border"), BorderThickness = new Thickness(1),
            CornerRadius = new CornerRadius(11), ClipToBounds = true
        };
        imageBorder.Child = new Image { Source = bitmap, Stretch = Stretch.Uniform, Margin = new Thickness(8) };
        Grid.SetRow(imageBorder, 1);
        grid.Children.Add(imageBorder);

        var footer = new Border { Padding = new Thickness(18, 9, 18, 12) };
        footer.Child = Ui.Text(details + "  ·  " + bitmap.PixelWidth + "×" + bitmap.PixelHeight, 11, "Brush.TextMuted", wrap: true);
        Grid.SetRow(footer, 2);
        grid.Children.Add(footer);
        border.Child = grid;
        Content = border;
    }
}
