using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;
using FluxShell.Desktop.Controls;

namespace FluxShell.Desktop.Dialogs;

internal sealed class TextViewerWindow : Window
{
    public TextViewerWindow(MainWindow shell, string title, string text, string? subtitle = null)
    {
        bool russian = shell.State.Russian;
        string T(string ru, string en) => russian ? ru : en;
        Title = title;
        Width = 940;
        Height = 660;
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
        Ui.FitWindow(this, 940, 660);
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
            Child = new FluxIcon { Data = Ui.Geometry("Icon.NavBook"), Width = 15, Height = 15, Foreground = (Brush)FindResource("Brush.Emerald") }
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
            Content = new FluxIcon { Data = Ui.Geometry("Icon.TabClose"), Width = 12, Height = 12, Foreground = (Brush)FindResource("Brush.TextSecondary") }
        };
        close.Click += (_, _) => Close();
        Grid.SetColumn(close, 2);
        hg.Children.Add(close);
        header.Child = hg;
        grid.Children.Add(header);

        var viewer = new TextBox
        {
            Text = text,
            IsReadOnly = true,
            AcceptsReturn = true,
            TextWrapping = TextWrapping.NoWrap,
            FontFamily = new FontFamily("Cascadia Mono, Consolas, Courier New"),
            FontSize = 11.5,
            Foreground = (Brush)FindResource("Brush.Text"),
            Background = new SolidColorBrush(Color.FromRgb(12, 16, 18)),
            BorderThickness = new Thickness(0),
            Padding = new Thickness(14),
            VerticalScrollBarVisibility = ScrollBarVisibility.Auto,
            HorizontalScrollBarVisibility = ScrollBarVisibility.Auto
        };
        var viewerBorder = new Border
        {
            Margin = new Thickness(14, 0, 14, 0),
            BorderBrush = (Brush)FindResource("Brush.Border"),
            BorderThickness = new Thickness(1),
            CornerRadius = new CornerRadius(11),
            ClipToBounds = true,
            Child = viewer
        };
        Grid.SetRow(viewerBorder, 1);
        grid.Children.Add(viewerBorder);

        var footer = new Grid { Margin = new Thickness(18, 10, 14, 12) };
        footer.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        footer.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        var info = Ui.Text(subtitle ?? T("Локальный снимок журнала", "Log snapshot"), 10.5, "Brush.TextMuted", wrap: true);
        info.Margin = new Thickness(0, 0, 10, 0);
        info.VerticalAlignment = VerticalAlignment.Center;
        footer.Children.Add(info);
        var copy = Ui.Button(T("Копировать", "Copy"), "Icon.SftpCopy", () =>
        {
            try { Clipboard.SetText(text); shell.Notify(T("Скопировано", "Copied"), title); }
            catch (Exception e) { shell.Alert(T("Ошибка", "Error"), e.Message); }
        }, small: true);
        copy.HorizontalAlignment = HorizontalAlignment.Right;
        copy.VerticalAlignment = VerticalAlignment.Center;
        Grid.SetColumn(copy, 1);
        footer.Children.Add(copy);
        Grid.SetRow(footer, 2);
        grid.Children.Add(footer);
        border.Child = grid;
        Content = border;
    }
}
