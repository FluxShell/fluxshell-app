using System.Diagnostics;
using System.IO;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using FluxShell.Desktop.Controls;

namespace FluxShell.Desktop.Views;

public partial class SettingsView : UserControl
{
    readonly MainWindow shell;
    bool ready;

    public SettingsView(MainWindow shell)
    {
        this.shell = shell;
        InitializeComponent();
        SizeChanged += (_, _) => UpdateResponsiveLayout();
        Loaded += (_, _) => UpdateResponsiveLayout();
        Build();
        BuildHelpCard();
        UpdateResponsiveLayout();
        ready = true;
    }

    void BuildHelpCard()
    {
        var card = new Border { Style = (Style)FindResource("Card"), Margin = new Thickness(0, 14, 0, 0) };
        var stack = new StackPanel();
        stack.Children.Add(new TextBlock { Text = shell.T("Помощь и руководство", "Help and guide"), Style = (Style)FindResource("CardTitle") });
        stack.Children.Add(new TextBlock { Text = shell.T("Пошаговые инструкции по всем разделам, мастера настройки и поиск. Работает без интернета.", "Step-by-step guides for every section, setup wizards and search. Works offline."), Style = (Style)FindResource("CardSubtitle"), TextWrapping = TextWrapping.Wrap, Margin = new Thickness(0, 4, 0, 12) });
        var buttons = new StackPanel { Orientation = Orientation.Horizontal };
        buttons.Children.Add(Ui.Button(shell.T("Открыть руководство", "Open the guide"), "Icon.NavBook", () => shell.ShowPage(10), primary: true, small: true));
        var b2 = Ui.Button(shell.T("Как пользоваться разделом", "How to use this section"), "Icon.NavBook", () => shell.OpenHelp("settings-appearance"), small: true);
        b2.Margin = new Thickness(8, 0, 0, 0);
        buttons.Children.Add(b2);
        stack.Children.Add(buttons);
        card.Child = stack;
        RootPanel.Children.Add(card);
    }

    void UpdateResponsiveLayout()
    {
        double width = ActualWidth;
        if (width <= 0) return;
        int columns = width < 620 ? 1 : 2;
        if (LanguagePanel.Columns != columns)
        {
            LanguagePanel.Columns = columns;
            for (int i = 0; i < LanguagePanel.Children.Count; i++)
            {
                if (LanguagePanel.Children[i] is Button button)
                    button.Margin = columns == 1 ? new Thickness(0, 0, 0, 8) : new Thickness(0, 0, i == 0 ? 8 : 0, 0);
            }
        }
        bool stacked = width < 560;
        RootPanel.Width = Math.Min(980, Math.Max(0, width - 68));
        DefaultsGrid.ColumnDefinitions[1].Width = stacked ? new GridLength(0) : new GridLength(220);
        if (stacked)
        {
            Grid.SetRow(FontField, 1);
            Grid.SetColumn(FontField, 0);
            Grid.SetColumnSpan(FontField, 2);
            FontField.Margin = new Thickness(0, 12, 0, 0);
            ShellField.Margin = new Thickness(0);
        }
        else
        {
            Grid.SetRow(FontField, 0);
            Grid.SetColumn(FontField, 1);
            Grid.SetColumnSpan(FontField, 1);
            FontField.Margin = new Thickness(10, 0, 0, 0);
            ShellField.Margin = new Thickness(0, 0, 10, 0);
        }
    }

    string T(string ru, string en) => shell.T(ru, en);

    static StackPanel IconText(string text, string? iconKey, Brush? iconBrush = null, bool trailing = false)
    {
        var panel = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
        if (iconKey is not null && !trailing)
        {
            panel.Children.Add(new FluxIcon
            {
                Data = (Geometry)Application.Current.FindResource(iconKey),
                Width = 14,
                Height = 14,
                Foreground = iconBrush ?? (Brush)Application.Current.FindResource("Brush.Emerald"),
                Margin = new Thickness(0, 0, 8, 0)
            });
        }
        panel.Children.Add(new TextBlock { Text = text, VerticalAlignment = VerticalAlignment.Center });
        if (iconKey is not null && trailing)
        {
            panel.Children.Add(new FluxIcon
            {
                Data = (Geometry)Application.Current.FindResource(iconKey),
                Width = 14,
                Height = 14,
                Foreground = iconBrush ?? (Brush)Application.Current.FindResource("Brush.Emerald"),
                Margin = new Thickness(8, 0, 0, 0)
            });
        }
        return panel;
    }

    void Build()
    {
        LanguageTitle.Text = T("Язык интерфейса", "Interface language");
        LanguageSubtitle.Text = T("Переключение применяется ко всем экранам и диалогам сразу.", "Switching applies to every screen and dialog immediately.");
        BuildLanguages();

        DefaultsTitle.Text = T("Параметры терминала", "Terminal defaults");
        DefaultsSubtitle.Text = T("Значения, которые используются при открытии новых вкладок.", "Values used when opening new terminal tabs.");
        DefaultShellLabel.Text = T("Оболочка по умолчанию", "Default shell");
        FontSizeLabel.Text = T("Размер шрифта новых сессий", "Font size for new sessions");
        ShellCombo.ItemsSource = DesktopState.Shells;
        ShellCombo.SelectedItem = DesktopState.Shells.Contains(shell.State.DefaultShell) ? shell.State.DefaultShell : "PowerShell";
        var sizes = Enumerable.Range(10, 23).ToList();
        FontCombo.ItemsSource = sizes;
        FontCombo.SelectedItem = sizes.Contains(shell.State.FontSize) ? shell.State.FontSize : 15;
        DefaultsHint.Text = T(
            "Изменения применяются к новым сессиям. Уже открытые вкладки сохраняют текущий размер шрифта.",
            "Changes apply to new sessions. Already open tabs keep their current font size.");
        SaveDefaultsButton.Content = IconText(
            T("Сохранить параметры", "Save preferences"),
            "Icon.NavCheck",
            new SolidColorBrush(Color.FromRgb(6, 19, 13)));

        BehaviorTitle.Text = T("Поведение", "Behavior");
        BehaviorSubtitle.Text = T("Локальные предпочтения файлового менеджера.", "Local file manager preferences.");
        ConfirmDeleteTitle.Text = T("Подтверждать удаление файлов", "Confirm file deletion");
        ConfirmDeleteHint.Text = T(
            "Показывать диалог перед удалением выбранного файла или папки в файловом менеджере.",
            "Show a confirmation dialog before deleting a selected file or folder in Files.");
        ConfirmDeleteSwitch.IsChecked = shell.State.ConfirmDelete;

        AboutTitle.Text = T("О приложении и данных", "About and local data");
        AboutSubtitle.Text = T("FluxShell Desktop использует локальные ресурсы и ConPTY.", "FluxShell Desktop runs on local resources and ConPTY.");
        VersionLabel.Text = T("Версия", "Version");
        VersionValue.Text = MainWindow.AppVersion;
        RuntimeLabel.Text = T("Среда выполнения", "Runtime");
        RuntimeValue.Text = "ConPTY  ·  UTF-8  ·  Windows x64";
        DataLabel.Text = T("Файл настроек", "Settings file");
        DataValue.Text = shell.StatePath;
        CopyDataPathButton.Content = IconText(
            T("Копировать путь", "Copy path"),
            "Icon.SftpCopy",
            (Brush)FindResource("Brush.Emerald"));
        OpenDataFolderButton.Content = IconText(
            T("Открыть папку", "Open folder"),
            "Icon.NavFolder",
            (Brush)FindResource("Brush.Emerald"));
    }

    void BuildLanguages()
    {
        LanguagePanel.Children.Clear();
        LanguagePanel.Children.Add(BuildLanguageCard(true, "Русский", "Русский интерфейс и диалоги"));
        LanguagePanel.Children.Add(BuildLanguageCard(false, "English", "English interface and dialogs"));
    }

    Button BuildLanguageCard(bool russian, string title, string subtitle)
    {
        bool active = shell.State.Russian == russian;
        var grid = new Grid();
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        var texts = new StackPanel { VerticalAlignment = VerticalAlignment.Center };
        texts.Children.Add(new TextBlock
        {
            Text = title,
            FontSize = 13.5,
            FontWeight = FontWeights.SemiBold,
            Foreground = (Brush)FindResource("Brush.Text")
        });
        texts.Children.Add(new TextBlock
        {
            Text = subtitle,
            FontSize = 10.5,
            Foreground = (Brush)FindResource("Brush.TextMuted"),
            TextWrapping = TextWrapping.Wrap,
            Margin = new Thickness(0, 2, 0, 0)
        });
        grid.Children.Add(texts);

        if (active)
        {
            var check = new Border
            {
                Width = 24,
                Height = 24,
                CornerRadius = new CornerRadius(12),
                Background = (Brush)FindResource("Brush.EmeraldBg"),
                BorderBrush = (Brush)FindResource("Brush.EmeraldBorder"),
                BorderThickness = new Thickness(1),
                VerticalAlignment = VerticalAlignment.Center,
                Child = new FluxIcon
                {
                    Data = (Geometry)FindResource("Icon.NavCheck"),
                    Width = 13,
                    Height = 13,
                    Foreground = (Brush)FindResource("Brush.Emerald")
                }
            };
            Grid.SetColumn(check, 1);
            grid.Children.Add(check);
        }

        var button = new Button
        {
            Style = (Style)FindResource("Button.Launch"),
            Content = grid,
            HorizontalContentAlignment = HorizontalAlignment.Stretch,
            Margin = new Thickness(0, 0, russian ? 8 : 0, 0),
            Padding = new Thickness(16, 14, 16, 14),
            Background = active ? (Brush)FindResource("Brush.EmeraldBg") : (Brush)FindResource("Brush.SurfaceAlt"),
            BorderBrush = active ? (Brush)FindResource("Brush.EmeraldBorder") : (Brush)FindResource("Brush.Border")
        };
        button.Click += (_, _) =>
        {
            if (shell.State.Russian != russian)
            {
                shell.SetLanguage(russian);
            }
        };
        return button;
    }

    void SaveDefaults_Click(object sender, RoutedEventArgs e)
    {
        if (ShellCombo.SelectedItem is not string shellName || FontCombo.SelectedItem is not int size)
        {
            return;
        }
        shell.State.DefaultShell = shellName;
        shell.State.FontSize = size;
        shell.State.TouchSettings();
        shell.SaveState();
        shell.Notify(
            T("Параметры сохранены", "Preferences saved"),
            T("Оболочка: ", "Default shell: ") + shellName + "  ·  " + T("шрифт ", "font ") + size + " pt");
    }

    void ConfirmDelete_Click(object sender, RoutedEventArgs e)
    {
        if (!ready)
        {
            return;
        }
        bool enabled = ConfirmDeleteSwitch.IsChecked == true;
        shell.State.ConfirmDelete = enabled;
        shell.State.TouchSettings();
        shell.SaveState();
        shell.Notify(
            T("Настройки обновлены", "Setting updated"),
            enabled
                ? T("Подтверждение удаления файлов включено", "File deletion confirmation enabled")
                : T("Подтверждение удаления файлов отключено", "File deletion confirmation disabled"));
    }

    void CopyDataPath_Click(object sender, RoutedEventArgs e)
    {
        shell.Guard(() =>
        {
            Clipboard.SetText(shell.StatePath);
            shell.Notify(T("Путь скопирован", "Path copied"), shell.StatePath);
        });
    }

    void OpenDataFolder_Click(object sender, RoutedEventArgs e)
    {
        shell.Guard(() =>
        {
            string? dir = Path.GetDirectoryName(shell.StatePath);
            if (dir is null)
            {
                return;
            }
            Directory.CreateDirectory(dir);
            Process.Start(new ProcessStartInfo("explorer.exe", "\"" + dir + "\"") { UseShellExecute = true });
        });
    }
}
