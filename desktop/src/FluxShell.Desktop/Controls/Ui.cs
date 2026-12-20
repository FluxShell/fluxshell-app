using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using System.Windows.Controls.Primitives;
using System.Windows.Media;

namespace FluxShell.Desktop.Controls;

internal static class Ui
{
    internal static Brush Brush(string key) => (Brush)Application.Current.FindResource(key);
    internal static Geometry Geometry(string key) => (Geometry)Application.Current.FindResource(key);

    internal static FluxIcon Icon(string key, double size = 18) => new()
    {
        Data = Geometry(key),
        Width = size,
        Height = size
    };

    internal static ContextMenu Menu()
    {
        var menu = new ContextMenu();
        if (Application.Current.TryFindResource(typeof(ContextMenu)) is Style style)
        {
            menu.Style = style;
        }
        return menu;
    }

    internal static MenuItem Item(string header, Action click, bool enabled = true)
    {
        var item = new MenuItem { Header = header, IsEnabled = enabled };
        if (Application.Current.TryFindResource(typeof(MenuItem)) is Style style)
        {
            item.Style = style;
        }
        item.Click += (_, _) => click();
        return item;
    }

    internal static Separator Separator()
    {
        var separator = new Separator();
        if (Application.Current.TryFindResource(typeof(Separator)) is Style style)
        {
            separator.Style = style;
        }
        return separator;
    }

    internal static Border Card(UIElement? child = null, double padding = 16, Thickness? margin = null) => new()
    {
        Style = (Style)Application.Current.FindResource("Card"),
        Padding = new Thickness(padding),
        Margin = margin ?? new Thickness(0),
        Child = child
    };

    internal static TextBlock Text(string text, double size = 12.5, string brushKey = "Brush.Text", FontWeight? weight = null, bool wrap = false, Thickness? margin = null) => new()
    {
        Text = text,
        FontSize = size,
        Foreground = Brush(brushKey),
        FontWeight = weight ?? FontWeights.Normal,
        TextWrapping = wrap ? TextWrapping.Wrap : TextWrapping.NoWrap,
        TextTrimming = wrap ? TextTrimming.None : TextTrimming.CharacterEllipsis,
        VerticalAlignment = VerticalAlignment.Center,
        Margin = margin ?? new Thickness(0)
    };

    internal static StackPanel Stack(params UIElement[] children)
    {
        var panel = new StackPanel();
        foreach (var child in children) panel.Children.Add(child);
        return panel;
    }

    internal static StackPanel Row(params UIElement[] children)
    {
        var panel = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
        foreach (var child in children) panel.Children.Add(child);
        return panel;
    }

    internal static Button Button(string text, string? iconKey, Action click, bool primary = false, bool small = false, string? iconBrushKey = null)
    {
        var panel = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
        var primaryInk = new SolidColorBrush(Color.FromRgb(6, 19, 13));
        if (iconKey is not null)
        {
            panel.Children.Add(new FluxIcon
            {
                Data = Geometry(iconKey),
                Width = small ? 13 : 15,
                Height = small ? 13 : 15,
                Foreground = primary ? primaryInk : Brush(iconBrushKey ?? "Brush.Emerald"),
                Margin = new Thickness(0, 0, 7, 0)
            });
        }
        panel.Children.Add(new TextBlock { Text = text, VerticalAlignment = VerticalAlignment.Center, Foreground = primary ? primaryInk : Brush("Brush.Text") });
        var button = new Button
        {
            Content = panel,
            Style = (Style)Application.Current.FindResource(primary ? "Button.Primary" : small ? "Button.Small" : "Button.Secondary"),
            HorizontalAlignment = HorizontalAlignment.Left
        };
        button.Click += (_, _) => click();
        return button;
    }

    internal static Button IconButton(string iconKey, string tooltip, Action click, bool danger = false, bool small = true)
    {
        var button = new Button
        {
            Style = (Style)Application.Current.FindResource(danger ? "Button.IconDanger" : small ? "Button.IconSmall" : "Button.Icon"),
            ToolTip = tooltip,
            HorizontalAlignment = HorizontalAlignment.Left,
            Content = new FluxIcon
            {
                Data = Geometry(iconKey),
                Width = small ? 14 : 17,
                Height = small ? 14 : 17,
                Foreground = Brush(danger ? "Brush.Danger" : "Brush.TextSecondary")
            }
        };
        AutomationProperties.SetName(button, tooltip);
        button.Click += (_, _) => click();
        return button;
    }

    internal static Border Badge(string text, bool danger = false, bool warning = false)
    {
        var border = new Border
        {
            CornerRadius = new CornerRadius(8),
            Padding = new Thickness(8, 3, 8, 3),
            Background = danger ? Brush("Brush.DangerSoft") : warning ? new SolidColorBrush(Color.FromRgb(0x2B, 0x24, 0x13)) : Brush("Brush.EmeraldBg"),
            BorderBrush = danger ? Brush("Brush.DangerBorder") : warning ? new SolidColorBrush(Color.FromRgb(0x5A, 0x47, 0x20)) : Brush("Brush.EmeraldBorder"),
            BorderThickness = new Thickness(1),
            VerticalAlignment = VerticalAlignment.Center,
            Child = new TextBlock
            {
                Text = text,
                FontSize = 10.5,
                FontWeight = FontWeights.SemiBold,
                Foreground = Brush(danger ? "Brush.Danger" : warning ? "Brush.Warning" : "Brush.Emerald")
            }
        };
        return border;
    }

    internal static TextBox TextBox(string placeholder = "", double minWidth = 0)
    {
        var box = new TextBox { Style = (Style)Application.Current.FindResource("Input.Text"), Tag = placeholder };
        if (minWidth > 0) box.MinWidth = minWidth;
        return box;
    }

    internal static StackPanel Field(string label, FrameworkElement input, string? hint = null, double width = 0)
    {
        var panel = new StackPanel { Margin = new Thickness(0, 0, 10, 8) };
        panel.Children.Add(Text(label, 11, "Brush.TextSecondary", FontWeights.SemiBold, margin: new Thickness(0, 0, 0, 4)));
        if (width > 0) input.Width = width;
        panel.Children.Add(input);
        if (!string.IsNullOrWhiteSpace(hint)) panel.Children.Add(Text(hint, 10.5, "Brush.TextMuted", wrap: true, margin: new Thickness(0, 3, 0, 0)));
        return panel;
    }

    internal static StackPanel SectionHeader(string title, string subtitle, Thickness? margin = null)
    {
        var panel = new StackPanel { Margin = margin ?? new Thickness(2, 0, 2, 8) };
        panel.Children.Add(Text(title, 14, "Brush.Text", FontWeights.SemiBold, wrap: true));
        if (!string.IsNullOrWhiteSpace(subtitle)) panel.Children.Add(Text(subtitle, 11, "Brush.TextMuted", wrap: true, margin: new Thickness(0, 2, 0, 0)));
        return panel;
    }

    internal static StackPanel ToggleRow(string title, string subtitle, CheckBox toggle)
    {
        var panel = new StackPanel();
        panel.Children.Add(Text(title, 12.5, "Brush.Text", FontWeights.SemiBold, wrap: true));
        if (!string.IsNullOrWhiteSpace(subtitle)) panel.Children.Add(Text(subtitle, 10.5, "Brush.TextMuted", wrap: true, margin: new Thickness(0, 2, 0, 0)));
        return panel;
    }

    internal static ComboBox Combo(IEnumerable<string> items, int selected = 0, double minWidth = 0)
    {
        var combo = new ComboBox { Style = (Style)Application.Current.FindResource("Input.ComboBox") };
        foreach (var item in items) combo.Items.Add(item);
        if (combo.Items.Count > 0) combo.SelectedIndex = Math.Clamp(selected, 0, combo.Items.Count - 1);
        if (minWidth > 0) combo.MinWidth = minWidth;
        return combo;
    }

    internal static void FitWindow(Window window, double designWidth, double? designHeight = null, double margin = 24)
    {
        void Apply()
        {
            var area = SystemParameters.WorkArea;
            double maxW = Math.Max(260, area.Width - margin * 2);
            double maxH = Math.Max(200, area.Height - margin * 2);
            window.MaxWidth = maxW;
            window.MaxHeight = maxH;
            if (window.MinWidth > maxW) window.MinWidth = maxW;
            if (window.MinHeight > maxH) window.MinHeight = maxH;
            window.Width = Math.Min(designWidth, maxW);
            if (designHeight is double h) window.Height = Math.Min(h, maxH);
        }
        void Clamp()
        {
            var area = SystemParameters.WorkArea;
            double w = window.ActualWidth > 0 ? window.ActualWidth : window.Width;
            double h = window.ActualHeight > 0 ? window.ActualHeight : window.Height;
            if (double.IsNaN(w) || double.IsNaN(h) || w <= 0 || h <= 0) return;
            double left = window.Left;
            double top = window.Top;
            if (double.IsNaN(left) || double.IsNaN(top)) return;
            left = Math.Max(area.Left, Math.Min(left, area.Right - w));
            top = Math.Max(area.Top, Math.Min(top, area.Bottom - h));
            window.Left = left;
            window.Top = top;
        }
        window.SourceInitialized += (_, _) => Apply();
        window.Loaded += (_, _) =>
        {
            Apply();
            window.Dispatcher.BeginInvoke(new Action(Clamp), System.Windows.Threading.DispatcherPriority.Loaded);
        };
    }
}
