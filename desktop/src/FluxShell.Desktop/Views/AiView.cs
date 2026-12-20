using System.IO;
using System.Text;
using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using System.Windows.Documents;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Threading;
using FluxShell.Desktop.Controls;
using FluxShell.Desktop.Dialogs;
using FluxShell.Desktop.Services;

namespace FluxShell.Desktop.Views;

internal sealed class AiView : UserControl, IDisposable
{
    sealed record TargetChoice(string Label, Profile? Profile)
    {
        public override string ToString() => Label;
    }
    readonly MainWindow shell;
    readonly bool russian;
    readonly ComboBox providerCombo = new();
    readonly ComboBox targetCombo = new();
    readonly TextBox projectBox = new();
    readonly TextBox modelBox = new();
    readonly CheckBox writeCheck = new();
    readonly StackPanel apiPanel = new();
    TextBox baseUrlBox = new();
    readonly PasswordBox apiKeyBox = new();
    readonly TextBlock keyStatus = new();
    TextBox inputPriceBox = new();
    TextBox outputPriceBox = new();
    readonly RichTextBox transcriptBox = new();
    readonly TextBox promptBox = new();
    readonly TextBlock statusText = new();
    readonly TextBlock tokenText = new();
    readonly TextBox activityText = new();
    readonly StackPanel changesPanel = new();
    readonly StackPanel historyPanel = new();
    Button sendButton = null!;
    Button stopButton = null!;
    readonly DispatcherTimer renderTimer = new() { Interval = TimeSpan.FromMilliseconds(90) };
    readonly Dictionary<string, string> changes = new(StringComparer.Ordinal);
    AiClient? client;
    string clientSignature = "";
    CancellationTokenSource? turnCts;
    string transcript = "";
    string activity = "";
    string? conversationId;
    string? resumeSessionId;
    string activeTitle = "";
    bool isRunning;
    bool disposed;
    bool writeApproved;
    long turnInput, turnOutput;
    double turnCost;
    bool hasTurnCost;
    Action? refreshConfigLayout;

    string T(string ru, string en) => russian ? ru : en;

    public AiView(MainWindow shell, Profile? initialProfile = null)
    {
        this.shell = shell;
        russian = shell.State.Russian;
        Background = Brushes.Transparent;
        Foreground = (Brush)FindResource("Brush.Text");
        FontFamily = new FontFamily("Segoe UI Variable Text, Segoe UI");

        providerCombo.Style = (Style)FindResource("Input.ComboBox");
        providerCombo.Items.Add("Codex CLI");
        providerCombo.Items.Add("OpenCode");
        providerCombo.Items.Add(T("Совместимый API", "Compatible API"));
        providerCombo.SelectedIndex = shell.State.AiProvider switch { "opencode" => 1, "api" => 2, _ => 0 };
        providerCombo.SelectionChanged += (_, _) => UpdateProviderUi();
        AutomationProperties.SetAutomationId(providerCombo, "AiProviderCombo");
        targetCombo.Style = (Style)FindResource("Input.ComboBox");
        targetCombo.Items.Add(new TargetChoice(T("Локальный компьютер", "Local computer"), null));
        foreach (var p in shell.State.Profiles.OrderBy(p => p.Group).ThenBy(p => p.Name))
            targetCombo.Items.Add(new TargetChoice(p.Name + " · " + p.Target, p));
        targetCombo.DisplayMemberPath = "Label";
        AutomationProperties.SetAutomationId(targetCombo, "AiTargetCombo");
        int targetIndex = 0;
        if (Guid.TryParse(shell.State.AiTarget, out var targetId))
        {
            for (int i = 1; i < targetCombo.Items.Count; i++)
                if ((targetCombo.Items[i] as TargetChoice)?.Profile?.Id == targetId) { targetIndex = i; break; }
        }
        if (initialProfile is not null)
        {
            for (int i = 1; i < targetCombo.Items.Count; i++)
                if ((targetCombo.Items[i] as TargetChoice)?.Profile?.Id == initialProfile.Id) { targetIndex = i; break; }
        }
        targetCombo.SelectedIndex = targetIndex;
        projectBox = Ui.TextBox(T("Абсолютный путь проекта, например /home/user/app", "Absolute project path, e.g. /home/user/app"));
        projectBox.Text = shell.State.AiProject;
        AutomationProperties.SetAutomationId(projectBox, "AiProjectBox");
        modelBox = Ui.TextBox(T("Модель (необяз.)", "Model (optional)"));
        modelBox.Text = shell.State.AiModel;
        AutomationProperties.SetAutomationId(modelBox, "AiModelBox");
        AutomationProperties.SetAutomationId(apiKeyBox, "AiApiKeyBox");
        AutomationProperties.SetAutomationId(apiPanel, "AiApiPanel");
        writeCheck.Content = new TextBlock
        {
            Text = T("Разрешить изменение файлов и команды (с подтверждением)", "Allow file changes and commands (with approval)"),
            TextWrapping = TextWrapping.Wrap,
            Foreground = (Brush)FindResource("Brush.TextSecondary"),
            VerticalAlignment = VerticalAlignment.Center
        };
        writeCheck.Foreground = (Brush)FindResource("Brush.TextSecondary");
        AutomationProperties.SetAutomationId(writeCheck, "AiWriteCheck");
        writeCheck.Margin = new Thickness(2, 4, 12, 4);
        writeCheck.VerticalAlignment = VerticalAlignment.Center;

        BuildApiPanel();

        var outerScroll = new ScrollViewer
        {
            VerticalScrollBarVisibility = ScrollBarVisibility.Auto,
            HorizontalScrollBarVisibility = ScrollBarVisibility.Disabled,
            Focusable = false
        };
        var root = new Grid { Margin = new Thickness(16, 12, 16, 14) };
        root.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        root.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });
        root.Children.Add(BuildConfigCard());

        var body = new Grid { Margin = new Thickness(0, 10, 0, 0) };
        body.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });
        body.RowDefinitions.Add(new RowDefinition { Height = new GridLength(0) });
        body.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        body.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(322) });
        var chat = BuildChatCard();
        chat.MinHeight = 360;
        body.Children.Add(chat);
        var side = BuildSidePanel();
        Grid.SetColumn(side, 1);
        side.Margin = new Thickness(10, 0, 0, 0);
        body.Children.Add(side);
        Grid.SetRow(body, 1);
        root.Children.Add(body);

        void ArrangeBody(double width)
        {
            double contentWidth = width - 44;
            bool stacked = contentWidth > 0 && contentWidth < 700;
            if (stacked)
            {
                body.ColumnDefinitions[1].Width = new GridLength(0);
                body.RowDefinitions[0].Height = GridLength.Auto;
                body.RowDefinitions[1].Height = GridLength.Auto;
                Grid.SetRow(chat, 0); Grid.SetColumn(chat, 0); Grid.SetColumnSpan(chat, 2);
                chat.MinHeight = 380;
                Grid.SetRow(side, 1); Grid.SetColumn(side, 0); Grid.SetColumnSpan(side, 2);
                side.Margin = new Thickness(0, 10, 0, 0);
            }
            else
            {
                body.ColumnDefinitions[1].Width = new GridLength(322);
                body.RowDefinitions[0].Height = new GridLength(1, GridUnitType.Star);
                body.RowDefinitions[1].Height = new GridLength(0);
                Grid.SetRow(chat, 0); Grid.SetColumn(chat, 0); Grid.SetColumnSpan(chat, 1);
                chat.MinHeight = 360;
                Grid.SetRow(side, 0); Grid.SetColumn(side, 1); Grid.SetColumnSpan(side, 1);
                side.Margin = new Thickness(10, 0, 0, 0);
            }
        }
        SizeChanged += (_, _) => ArrangeBody(ActualWidth);
        Loaded += (_, _) => ArrangeBody(ActualWidth);
        ArrangeBody(0);

        outerScroll.Content = root;
        outerScroll.SizeChanged += (_, _) =>
        {
            double available = outerScroll.ActualHeight - 30;
            root.MinHeight = Math.Max(360, available);
        };
        Content = outerScroll;

        renderTimer.Tick += (_, _) => { renderTimer.Stop(); RenderTranscript(); };
        UpdateProviderUi();
        UpdateKeyStatus();
        RenderAll();
        RenderHistory();
        UpdateTokens();

        var initial = shell.State.AiHistory;
        if (initial.Count > 0 && string.IsNullOrEmpty(projectBox.Text))
        {
            projectBox.Text = initial[0].Project;
        }
    }

    static StackPanel Labeled(string label, FrameworkElement control)
    {
        var stack = new StackPanel { Margin = new Thickness(0, 0, 8, 6) };
        stack.Children.Add(Ui.Text(label, 10.5, "Brush.TextMuted", FontWeights.Medium));
        stack.Children.Add(control);
        return stack;
    }

    UIElement BuildConfigCard()
    {
        var stack = new StackPanel();
        var row1 = new Grid();
        row1.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        row1.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        row1.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        row1.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        row1.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(170) });
        row1.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(190) });
        row1.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        row1.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(170) });
        providerCombo.MinHeight = 36;
        targetCombo.MinHeight = 36;
        projectBox.MinHeight = 36;
        modelBox.MinHeight = 36;
        var p1 = Labeled(T("Провайдер", "Provider"), providerCombo);
        var p2 = Labeled(T("Расположение", "Location"), targetCombo);
        var p3 = Labeled(T("Папка проекта", "Project folder"), projectBox);
        var p4 = Labeled(T("Модель", "Model"), modelBox);
        row1.Children.Add(p1);
        row1.Children.Add(p2);
        row1.Children.Add(p3);
        row1.Children.Add(p4);
        stack.Children.Add(row1);

        var row2 = new Grid();
        row2.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        row2.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        row2.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        row2.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        row2.Children.Add(writeCheck);
        row2.Children.Add(apiPanel);
        stack.Children.Add(row2);

        var row3 = new Grid { Margin = new Thickness(0, 2, 0, 0) };
        row3.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        row3.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        row3.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        row3.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        var newButton = Ui.Button(T("Новый диалог", "New chat"), "Icon.Add", NewConversation, small: true);
        row3.Children.Add(newButton);
        statusText.FontSize = 10.5;
        statusText.Foreground = (Brush)FindResource("Brush.TextMuted");
        statusText.HorizontalAlignment = HorizontalAlignment.Right;
        statusText.VerticalAlignment = VerticalAlignment.Center;
        statusText.TextWrapping = TextWrapping.Wrap;
        statusText.TextAlignment = TextAlignment.Right;
        statusText.Margin = new Thickness(12, 0, 0, 0);
        row3.Children.Add(statusText);
        Grid.SetColumn(statusText, 1);
        stack.Children.Add(row3);

        void ArrangeRow1(double width)
        {
            bool one = width > 0 && width < 480;
            bool two = width >= 480 && width < 920;
            Grid.SetColumnSpan(p1, 1); Grid.SetColumnSpan(p2, 1); Grid.SetColumnSpan(p3, 1); Grid.SetColumnSpan(p4, 1);
            if (one)
            {
                row1.ColumnDefinitions[0].Width = new GridLength(1, GridUnitType.Star);
                row1.ColumnDefinitions[1].Width = new GridLength(0);
                row1.ColumnDefinitions[2].Width = new GridLength(0);
                row1.ColumnDefinitions[3].Width = new GridLength(0);
                Grid.SetRow(p1, 0); Grid.SetColumn(p1, 0);
                Grid.SetRow(p2, 1); Grid.SetColumn(p2, 0);
                Grid.SetRow(p3, 2); Grid.SetColumn(p3, 0);
                Grid.SetRow(p4, 3); Grid.SetColumn(p4, 0);
                p1.Margin = new Thickness(0, 0, 0, 8);
                p2.Margin = new Thickness(0, 0, 0, 8);
                p3.Margin = new Thickness(0, 0, 0, 8);
                p4.Margin = new Thickness(0, 0, 0, 2);
            }
            else if (two)
            {
                row1.ColumnDefinitions[0].Width = new GridLength(1, GridUnitType.Star);
                row1.ColumnDefinitions[1].Width = new GridLength(1, GridUnitType.Star);
                row1.ColumnDefinitions[2].Width = new GridLength(0);
                row1.ColumnDefinitions[3].Width = new GridLength(0);
                Grid.SetRow(p1, 0); Grid.SetColumn(p1, 0);
                Grid.SetRow(p2, 0); Grid.SetColumn(p2, 1);
                Grid.SetRow(p3, 1); Grid.SetColumn(p3, 0);
                Grid.SetRow(p4, 1); Grid.SetColumn(p4, 1);
                p1.Margin = new Thickness(0, 0, 8, 8);
                p2.Margin = new Thickness(0, 0, 0, 8);
                p3.Margin = new Thickness(0, 0, 8, 2);
                p4.Margin = new Thickness(0, 0, 0, 2);
            }
            else
            {
                row1.ColumnDefinitions[0].Width = new GridLength(170);
                row1.ColumnDefinitions[1].Width = new GridLength(190);
                row1.ColumnDefinitions[2].Width = new GridLength(1, GridUnitType.Star);
                row1.ColumnDefinitions[3].Width = new GridLength(170);
                Grid.SetRow(p1, 0); Grid.SetColumn(p1, 0);
                Grid.SetRow(p2, 0); Grid.SetColumn(p2, 1);
                Grid.SetRow(p3, 0); Grid.SetColumn(p3, 2);
                Grid.SetRow(p4, 0); Grid.SetColumn(p4, 3);
                p1.Margin = new Thickness(0, 0, 8, 6);
                p2.Margin = new Thickness(0, 0, 8, 6);
                p3.Margin = new Thickness(0, 0, 8, 6);
                p4.Margin = new Thickness(0, 0, 0, 6);
            }
        }

        void ArrangeRow2(double width)
        {
            bool stacked = width > 0 && width < 900;
            bool api = apiPanel.Visibility == Visibility.Visible;
            if (stacked)
            {
                row2.ColumnDefinitions[0].Width = new GridLength(1, GridUnitType.Star);
                row2.ColumnDefinitions[1].Width = new GridLength(0);
                Grid.SetRow(writeCheck, 0); Grid.SetColumn(writeCheck, 0); Grid.SetColumnSpan(writeCheck, 2);
                writeCheck.Margin = new Thickness(2, 4, 0, 4);
                Grid.SetRow(apiPanel, 1); Grid.SetColumn(apiPanel, 0); Grid.SetColumnSpan(apiPanel, 2);
                apiPanel.Margin = new Thickness(0, 6, 0, 0);
            }
            else
            {
                if (api)
                {
                    row2.ColumnDefinitions[0].Width = GridLength.Auto;
                    row2.ColumnDefinitions[1].Width = new GridLength(1, GridUnitType.Star);
                    Grid.SetRow(writeCheck, 0); Grid.SetColumn(writeCheck, 0); Grid.SetColumnSpan(writeCheck, 1);
                    writeCheck.Margin = new Thickness(2, 4, 12, 4);
                    Grid.SetRow(apiPanel, 0); Grid.SetColumn(apiPanel, 1); Grid.SetColumnSpan(apiPanel, 1);
                    apiPanel.Margin = new Thickness(0);
                }
                else
                {
                    row2.ColumnDefinitions[0].Width = new GridLength(1, GridUnitType.Star);
                    row2.ColumnDefinitions[1].Width = new GridLength(0);
                    Grid.SetRow(writeCheck, 0); Grid.SetColumn(writeCheck, 0); Grid.SetColumnSpan(writeCheck, 2);
                    writeCheck.Margin = new Thickness(2, 4, 0, 4);
                    Grid.SetRow(apiPanel, 0); Grid.SetColumn(apiPanel, 1); Grid.SetColumnSpan(apiPanel, 1);
                }
            }
        }

        void ArrangeRow3(double width)
        {
            bool stacked = width > 0 && width < 520;
            if (stacked)
            {
                Grid.SetRow(statusText, 1);
                Grid.SetColumn(statusText, 0);
                Grid.SetColumnSpan(statusText, 2);
                statusText.HorizontalAlignment = HorizontalAlignment.Left;
                statusText.TextAlignment = TextAlignment.Left;
                statusText.Margin = new Thickness(0, 6, 0, 0);
            }
            else
            {
                Grid.SetRow(statusText, 0);
                Grid.SetColumn(statusText, 1);
                Grid.SetColumnSpan(statusText, 1);
                statusText.HorizontalAlignment = HorizontalAlignment.Right;
                statusText.TextAlignment = TextAlignment.Right;
                statusText.Margin = new Thickness(12, 0, 0, 0);
            }
        }

        var card = Ui.Card(stack, 12);
        card.Margin = new Thickness(0, 0, 0, 0);
        void ArrangeAll()
        {
            double inner = Math.Max(0, card.ActualWidth - 24);
            ArrangeRow1(inner);
            ArrangeRow2(inner);
            ArrangeRow3(inner);
        }
        card.SizeChanged += (_, _) => ArrangeAll();
        refreshConfigLayout = ArrangeAll;
        ArrangeAll();
        return card;
    }

    void BuildApiPanel()
    {
        apiPanel.Visibility = Visibility.Collapsed;
        var wrap = new WrapPanel();
        baseUrlBox = Ui.TextBox("https://api.openai.com/v1");
        baseUrlBox.Text = shell.State.AiBaseUrl;
        baseUrlBox.MinWidth = 210;
        baseUrlBox.MinHeight = 34;
        baseUrlBox.FontSize = 11;
        wrap.Children.Add(Labeled("Base URL", baseUrlBox));
        apiKeyBox.MinHeight = 34;
        apiKeyBox.MinWidth = 170;
        apiKeyBox.Padding = new Thickness(10, 5, 10, 5);
        apiKeyBox.FontSize = 11.5;
        wrap.Children.Add(Labeled("API Key", apiKeyBox));
        var keyButtons = new StackPanel { Orientation = Orientation.Horizontal, Margin = new Thickness(0, 16, 8, 6) };
        keyButtons.Children.Add(Ui.Button(T("Сохранить ключ", "Save key"), "Icon.NavKey", SaveApiKey, small: true));
        var clear = Ui.IconButton("Icon.SftpTrash", T("Удалить сохранённый ключ", "Remove stored key"), ClearApiKey, danger: true);
        clear.Margin = new Thickness(5, 0, 0, 0);
        keyButtons.Children.Add(clear);
        wrap.Children.Add(keyButtons);
        keyStatus.FontSize = 9.5;
        keyStatus.Foreground = (Brush)FindResource("Brush.TextMuted");
        keyStatus.MaxWidth = 180;
        keyStatus.TextWrapping = TextWrapping.Wrap;
        keyStatus.VerticalAlignment = VerticalAlignment.Center;
        keyStatus.Margin = new Thickness(0, 12, 10, 0);
        wrap.Children.Add(keyStatus);
        inputPriceBox = Ui.TextBox("0");
        inputPriceBox.Width = 58;
        inputPriceBox.MinHeight = 32;
        inputPriceBox.Padding = new Thickness(7, 4, 7, 4);
        inputPriceBox.FontSize = 11;
        inputPriceBox.Text = shell.State.AiInputPricePerMillion.ToString("0.####", System.Globalization.CultureInfo.InvariantCulture);
        wrap.Children.Add(Labeled(T("$ / 1M вход", "$ / 1M input"), inputPriceBox));
        outputPriceBox = Ui.TextBox("0");
        outputPriceBox.Width = 58;
        outputPriceBox.MinHeight = 32;
        outputPriceBox.Padding = new Thickness(7, 4, 7, 4);
        outputPriceBox.FontSize = 11;
        outputPriceBox.Text = shell.State.AiOutputPricePerMillion.ToString("0.####", System.Globalization.CultureInfo.InvariantCulture);
        wrap.Children.Add(Labeled(T("$ / 1M выход", "$ / 1M output"), outputPriceBox));
        apiPanel.Children.Add(wrap);
    }

    FrameworkElement BuildChatCard()
    {
        var card = Ui.Card(null, 0);
        var grid = new Grid();
        grid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        grid.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });
        grid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        grid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        var header = new Border
        {
            BorderBrush = (Brush)FindResource("Brush.Border"), BorderThickness = new Thickness(0, 0, 0, 1),
            Padding = new Thickness(14, 9, 14, 9)
        };
        var headerGrid = new Grid();
        headerGrid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        headerGrid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        headerGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        headerGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        var chatTitle = Ui.Text(T("Диалог Flux AI", "Flux AI conversation"), 12.5, "Brush.Text", FontWeights.SemiBold, wrap: true);
        chatTitle.Margin = new Thickness(0, 0, 8, 0);
        headerGrid.Children.Add(chatTitle);
        tokenText.HorizontalAlignment = HorizontalAlignment.Right;
        tokenText.FontSize = 10;
        tokenText.Foreground = (Brush)FindResource("Brush.TextMuted");
        tokenText.TextWrapping = TextWrapping.Wrap;
        tokenText.TextAlignment = TextAlignment.Right;
        Grid.SetColumn(tokenText, 1);
        headerGrid.Children.Add(tokenText);
        void ArrangeHeader(double width)
        {
            bool stacked = width > 0 && width < 460;
            if (stacked)
            {
                Grid.SetRow(tokenText, 1); Grid.SetColumn(tokenText, 0); Grid.SetColumnSpan(tokenText, 2);
                tokenText.HorizontalAlignment = HorizontalAlignment.Left;
                tokenText.TextAlignment = TextAlignment.Left;
                tokenText.Margin = new Thickness(0, 3, 0, 0);
            }
            else
            {
                Grid.SetRow(tokenText, 0); Grid.SetColumn(tokenText, 1); Grid.SetColumnSpan(tokenText, 1);
                tokenText.HorizontalAlignment = HorizontalAlignment.Right;
                tokenText.TextAlignment = TextAlignment.Right;
                tokenText.Margin = new Thickness(0);
            }
        }
        headerGrid.SizeChanged += (_, _) => ArrangeHeader(headerGrid.ActualWidth);
        header.Child = headerGrid;
        grid.Children.Add(header);

        transcriptBox.IsReadOnly = true;
        transcriptBox.BorderThickness = new Thickness(0);
        transcriptBox.Background = Brushes.Transparent;
        transcriptBox.Foreground = (Brush)FindResource("Brush.Text");
        transcriptBox.Padding = new Thickness(14, 10, 10, 10);
        transcriptBox.VerticalScrollBarVisibility = ScrollBarVisibility.Auto;
        transcriptBox.HorizontalScrollBarVisibility = ScrollBarVisibility.Disabled;
        transcriptBox.Document.PagePadding = new Thickness(0);
        transcriptBox.IsDocumentEnabled = false;
        System.Windows.Automation.AutomationProperties.SetName(transcriptBox, T("Транскрипт диалога", "Conversation transcript"));
        Grid.SetRow(transcriptBox, 1);
        grid.Children.Add(transcriptBox);

        var inputBorder = new Border
        {
            BorderBrush = (Brush)FindResource("Brush.Border"), BorderThickness = new Thickness(0, 1, 0, 1),
            Padding = new Thickness(12, 8, 12, 8)
        };
        promptBox.Style = (Style)FindResource("Input.Text");
        promptBox.AcceptsReturn = true;
        promptBox.TextWrapping = TextWrapping.Wrap;
        promptBox.MinHeight = 54;
        promptBox.MaxHeight = 120;
        promptBox.VerticalScrollBarVisibility = ScrollBarVisibility.Auto;
        promptBox.Padding = new Thickness(10, 7, 10, 7);
        promptBox.FontSize = 12;
        promptBox.Tag = T("Опишите задачу… Ctrl+Enter — отправить", "Describe a task… Ctrl+Enter to send");
        AutomationProperties.SetAutomationId(promptBox, "AiPromptBox");
        promptBox.PreviewKeyDown += (_, e) =>
        {
            if (e.Key == Key.Enter && Keyboard.Modifiers.HasFlag(ModifierKeys.Control)) { _ = SendAsync(); e.Handled = true; }
        };
        inputBorder.Child = promptBox;
        Grid.SetRow(inputBorder, 2);
        grid.Children.Add(inputBorder);

        var footer = new Border { Padding = new Thickness(12, 8, 12, 10) };
        var footerGrid = new Grid();
        footerGrid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        footerGrid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        footerGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        footerGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        var footerNote = Ui.Text(T("Реальные интеграции Codex app-server / OpenCode ACP / OpenAI-compatible API. Секреты хранятся в DPAPI.",
            "Real Codex app-server / OpenCode ACP / OpenAI-compatible API integrations. Secrets are DPAPI-protected."), 9.5, "Brush.TextMuted", wrap: true);
        footerNote.Margin = new Thickness(0, 0, 10, 0);
        footerNote.VerticalAlignment = VerticalAlignment.Center;
        footerGrid.Children.Add(footerNote);
        var buttons = new StackPanel { Orientation = Orientation.Horizontal };
        sendButton = Ui.Button(T("Отправить", "Send"), "Icon.NavChevron", () => _ = SendAsync(), primary: true, small: false);
        AutomationProperties.SetAutomationId(sendButton, "AiSendButton");
        sendButton.Margin = new Thickness(8, 0, 0, 0);
        buttons.Children.Add(sendButton);
        stopButton = Ui.Button(T("Остановить", "Stop"), "Icon.ToolsMinus", () => _ = StopAsync(), small: true, iconBrushKey: "Brush.Danger");
        AutomationProperties.SetAutomationId(stopButton, "AiStopButton");
        stopButton.Margin = new Thickness(6, 0, 0, 0);
        stopButton.IsEnabled = false;
        buttons.Children.Add(stopButton);
        Grid.SetColumn(buttons, 1);
        footerGrid.Children.Add(buttons);
        void ArrangeFooter(double width)
        {
            bool stacked = width > 0 && width < 420;
            if (stacked)
            {
                Grid.SetRow(buttons, 1); Grid.SetColumn(buttons, 0); Grid.SetColumnSpan(buttons, 2);
                buttons.HorizontalAlignment = HorizontalAlignment.Right;
                buttons.Margin = new Thickness(0, 8, 0, 0);
                footerNote.Margin = new Thickness(0);
            }
            else
            {
                Grid.SetRow(buttons, 0); Grid.SetColumn(buttons, 1); Grid.SetColumnSpan(buttons, 1);
                buttons.HorizontalAlignment = HorizontalAlignment.Right;
                buttons.Margin = new Thickness(0);
                footerNote.Margin = new Thickness(0, 0, 10, 0);
            }
        }
        footerGrid.SizeChanged += (_, _) => ArrangeFooter(footerGrid.ActualWidth);
        footer.Child = footerGrid;
        Grid.SetRow(footer, 3);
        grid.Children.Add(footer);
        card.Child = grid;
        return card;
    }

    Grid BuildSidePanel()
    {
        activityText.IsReadOnly = true;
        activityText.AcceptsReturn = true;
        activityText.TextWrapping = TextWrapping.Wrap;
        activityText.BorderThickness = new Thickness(0);
        activityText.Background = Brushes.Transparent;
        activityText.Foreground = (Brush)FindResource("Brush.TextSecondary");
        activityText.FontFamily = new FontFamily("Cascadia Mono, Consolas");
        activityText.FontSize = 10.5;
        activityText.VerticalScrollBarVisibility = ScrollBarVisibility.Auto;
        activityText.Padding = new Thickness(2);
        var activityScroll = new ScrollViewer { VerticalScrollBarVisibility = ScrollBarVisibility.Auto, MaxHeight = 210, Content = activityText };
        var actStack = new StackPanel();
        actStack.Children.Add(Ui.Text(T("Действия агента", "Agent activity"), 12, "Brush.Text", FontWeights.SemiBold, wrap: true));
        actStack.Children.Add(activityScroll);
        var actCard = Ui.Card(actStack, 12, new Thickness(0, 0, 0, 8));

        var changeStack = new StackPanel();
        changeStack.Children.Add(Ui.Text(T("Изменения файлов", "File changes"), 12, "Brush.Text", FontWeights.SemiBold, wrap: true));
        var changeScroll = new ScrollViewer { MaxHeight = 128, VerticalScrollBarVisibility = ScrollBarVisibility.Auto, Content = changesPanel };
        changeStack.Children.Add(changeScroll);
        var changeCard = Ui.Card(changeStack, 12, new Thickness(0, 0, 0, 8));

        var historyStack = new StackPanel();
        historyStack.Children.Add(Ui.Text(T("История диалогов", "Conversation history"), 12, "Brush.Text", FontWeights.SemiBold, wrap: true));
        var historyScroll = new ScrollViewer { VerticalScrollBarVisibility = ScrollBarVisibility.Auto, MaxHeight = 230, Content = historyPanel };
        historyStack.Children.Add(historyScroll);
        var historyCard = Ui.Card(historyStack, 12);

        // Put stacked cards inside one scroll-safe container; cards keep flexible heights.
        var right = new Grid();
        right.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        right.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        right.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });
        right.Children.Add(actCard);
        Grid.SetRow(changeCard, 1);
        right.Children.Add(changeCard);
        Grid.SetRow(historyCard, 2);
        historyCard.MinHeight = 90;
        right.Children.Add(historyCard);
        return right;
    }

    void UpdateProviderUi()
    {
        bool api = providerCombo.SelectedIndex == 2;
        apiPanel.Visibility = api ? Visibility.Visible : Visibility.Collapsed;
        targetCombo.IsEnabled = !api;
        if (!api) modelBox.Tag = T("Модель (необязательно для CLI)", "Model (optional for CLI)");
        else modelBox.Tag = T("Модель, например gpt-4o-mini", "Model, e.g. gpt-4o-mini");
        refreshConfigLayout?.Invoke();
    }

    void UpdateKeyStatus()
    {
        keyStatus.Text = string.IsNullOrEmpty(shell.State.EncryptedAiKey)
            ? T("Ключ не сохранён", "No key stored")
            : T("Ключ сохранён в DPAPI", "Key stored with DPAPI");
    }

    void SaveApiKey()
    {
        if (string.IsNullOrEmpty(apiKeyBox.Password)) { shell.Alert(T("API-ключ", "API key"), T("Введите ключ в поле API Key.", "Enter a key in the API Key field.")); return; }
        try
        {
            shell.State.EncryptedAiKey = SecretProtector.Protect(apiKeyBox.Password);
            apiKeyBox.Clear();
            shell.SaveState();
            UpdateKeyStatus();
            shell.Notify(T("Ключ сохранён", "Key saved"), T("Зашифрован Windows DPAPI", "Protected with Windows DPAPI"));
        }
        catch (Exception e) { shell.Alert(T("Ошибка сохранения ключа", "Could not save key"), e.Message); }
    }

    void ClearApiKey()
    {
        if (string.IsNullOrEmpty(shell.State.EncryptedAiKey)) return;
        if (!shell.Confirm(T("Удалить API-ключ", "Delete API key"), T("Удалить сохранённый API-ключ из защищённого хранилища?", "Remove the stored API key from protected storage?"), T("Удалить", "Delete"))) return;
        shell.State.EncryptedAiKey = "";
        shell.SaveState();
        UpdateKeyStatus();
        shell.Notify(T("Ключ удалён", "Key removed"), "");
    }

    bool PersistSettingsFromUi(out string? error)
    {
        error = null;
        string provider = providerCombo.SelectedIndex switch { 1 => "opencode", 2 => "api", _ => "codex" };
        shell.State.AiProvider = provider;
        shell.State.AiTarget = (targetCombo.SelectedItem as TargetChoice)?.Profile?.Id.ToString() ?? "local";
        shell.State.AiProject = projectBox.Text.Trim();
        shell.State.AiModel = modelBox.Text.Trim();
        shell.State.AiBaseUrl = baseUrlBox.Text.Trim();
        if (!string.IsNullOrEmpty(apiKeyBox.Password))
        {
            try { shell.State.EncryptedAiKey = SecretProtector.Protect(apiKeyBox.Password); apiKeyBox.Clear(); UpdateKeyStatus(); }
            catch (Exception e) { error = e.Message; return false; }
        }
        if (!double.TryParse(inputPriceBox.Text.Replace(',', '.'), System.Globalization.NumberStyles.Float, System.Globalization.CultureInfo.InvariantCulture, out double inPrice) || inPrice < 0 ||
            !double.TryParse(outputPriceBox.Text.Replace(',', '.'), System.Globalization.NumberStyles.Float, System.Globalization.CultureInfo.InvariantCulture, out double outPrice) || outPrice < 0)
        {
            error = T("Цены должны быть неотрицательными числами.", "Prices must be non-negative numbers.");
            return false;
        }
        shell.State.AiInputPricePerMillion = inPrice;
        shell.State.AiOutputPricePerMillion = outPrice;
        shell.SaveState();
        return true;
    }

    async Task SendAsync()
    {
        if (isRunning) return;
        string prompt = promptBox.Text.Trim();
        if (prompt.Length == 0) { shell.Alert("Flux AI", T("Введите запрос.", "Enter a prompt.")); return; }
        if (prompt.Length > 65536) { shell.Alert("Flux AI", T("Слишком длинный запрос.", "Prompt is too long.")); return; }
        if (!PersistSettingsFromUi(out string? settingsError)) { shell.Alert(T("Настройки AI", "AI settings"), settingsError ?? "Error"); return; }
        bool api = providerCombo.SelectedIndex == 2;
        var target = (targetCombo.SelectedItem as TargetChoice)?.Profile;
        string project = projectBox.Text.Trim();
        if (!api)
        {
            if (target is null && targetCombo.SelectedIndex > 0 && targetCombo.SelectedItem is TargetChoice choice) target = choice.Profile;
            if (!AiPolicy.ValidWorkspace(project, target is not null))
            {
                shell.Alert(T("Папка проекта", "Project folder"), T("Укажите абсолютный путь к папке проекта.", "Enter an absolute project folder path."));
                return;
            }
        }
        else
        {
            if (string.IsNullOrWhiteSpace(modelBox.Text)) { shell.Alert("Flux AI", T("Укажите модель для совместимого API.", "Specify a model for the compatible API.")); return; }
            if (string.IsNullOrEmpty(shell.State.EncryptedAiKey)) { shell.Alert("Flux AI", T("Сохранённый API-ключ отсутствует. Введите и сохраните ключ.", "No stored API key. Enter and save a key.")); return; }
        }
        bool write = !api && writeCheck.IsChecked == true;
        if (write && !writeApproved)
        {
            if (!shell.Confirm(T("Разрешить операции агента?", "Allow agent operations?"),
                    T("Codex/OpenCode сможет выполнять команды и изменять файлы в папке проекта. Каждая опасная операция запросит подтверждение.",
                      "Codex/OpenCode will be able to run commands and modify files in the project folder. Each sensitive operation will ask for confirmation."),
                    T("Разрешить", "Allow"))) return;
            writeApproved = true;
        }
        string signature = providerCombo.SelectedIndex + "|" + (target?.Id.ToString() ?? "local") + "|" + project + "|" + modelBox.Text.Trim() + "|" + write + "|" +
            (api ? baseUrlBox.Text.Trim() + "|" + shell.State.EncryptedAiKey.GetHashCode() : "");
        try
        {
            if (client is null || clientSignature != signature)
            {
                await DisposeClientAsync();
                AiClient created;
                if (providerCombo.SelectedIndex == 0) created = new CodexClient(target is not null, target, shell.State, shell.KnownHostsPath, modelBox.Text.Trim());
                else if (providerCombo.SelectedIndex == 1) created = new OpenCodeClient(target is not null, target, shell.State, shell.KnownHostsPath, modelBox.Text.Trim());
                else
                {
                    string key = SecretProtector.Unprotect(shell.State.EncryptedAiKey);
                    if (key.Length == 0) throw new InvalidOperationException(T("Не удалось расшифровать API-ключ. Введите его заново.", "Could not decrypt the API key. Enter it again."));
                    created = new CompatibleApiClient(baseUrlBox.Text.Trim(), key, modelBox.Text.Trim(),
                        T("Ты — помощник системного администратора и разработчика в FluxShell Desktop. Отвечай кратко и по делу. Не раскрывай секреты.",
                          "You are a sysadmin and developer assistant in FluxShell Desktop. Be concise. Never reveal secrets."),
                        shell.State.AiInputPricePerMillion, shell.State.AiOutputPricePerMillion);
                }
                created.EventReceived += OnAiEvent;
                created.ApprovalHandler = OnApprovalAsync;
                if (!string.IsNullOrEmpty(resumeSessionId)) statusText.Text = T("Продолжение сессии…", "Resuming session…");
                else statusText.Text = T("Подключение…", "Connecting…");
                await created.ConnectAsync(project, write, resumeSessionId, CancellationToken.None);
                client = created;
                clientSignature = signature;
            }
        }
        catch (Exception e)
        {
            await DisposeClientAsync();
            statusText.Foreground = (Brush)FindResource("Brush.Danger");
            statusText.Text = T("Ошибка подключения AI: ", "AI connection error: ") + e.Message;
            AppendTranscript($"\n\n> **{T("Ошибка подключения", "Connection error")}:** {e.Message}\n");
            return;
        }

        promptBox.Text = "";
        if (transcript.Length > 0) transcript += "\n\n";
        transcript += "**" + T("Вы", "You") + ":** " + prompt + "\n\n**" + T("Ассистент", "Assistant") + ":**\n";
        if (activeTitle.Length == 0) activeTitle = prompt.Length > 70 ? prompt[..70] : prompt;
        ScheduleRender();
        activity += (activity.Length > 0 ? "\n" : "") + "▶ " + T("Запрос отправлен", "Request sent") + ": " + providerCombo.Text + "\n";
        UpdateActivity();
        isRunning = true;
        turnInput = 0; turnOutput = 0; turnCost = 0; hasTurnCost = false;
        UpdateRunningUi();
        statusText.Foreground = (Brush)FindResource("Brush.TextMuted");
        statusText.Text = T("Генерация…", "Generating…");
        turnCts = new CancellationTokenSource();
        try
        {
            var result = await client!.RunTurnAsync(prompt, turnCts.Token);
            turnInput = result.InputTokens; turnOutput = result.OutputTokens;
            if (result.CostUsd is double c) { turnCost = c; hasTurnCost = true; }
            resumeSessionId = string.IsNullOrWhiteSpace(client.SessionId) ? null : client.SessionId;
            bool stopped = result.Outcome is "interrupted" or "cancelled";
            statusText.Foreground = (Brush)FindResource(stopped ? "Brush.Warning" : "Brush.Emerald");
            statusText.Text = stopped ? T("Генерация остановлена", "Generation stopped") : T("Готово", "Done");
            activity += "✓ " + T("Ход завершён: ", "Turn finished: ") + result.Outcome + "\n";
            UpdateActivity();
            if (!stopped && string.IsNullOrEmpty(transcript.Trim())) AppendTranscript("\n" + T("(пустой ответ)", "(empty response)"));
            SaveConversation();
        }
        catch (OperationCanceledException)
        {
            statusText.Foreground = (Brush)FindResource("Brush.Warning");
            statusText.Text = T("Генерация остановлена", "Generation stopped");
            SaveConversation();
        }
        catch (Exception e)
        {
            statusText.Foreground = (Brush)FindResource("Brush.Danger");
            statusText.Text = T("Ошибка AI: ", "AI error: ") + e.Message;
            AppendTranscript($"\n\n> **{T("Ошибка", "Error")}:** {e.Message}\n");
            activity += "✗ " + e.Message + "\n";
            UpdateActivity();
            SaveConversation();
            await DisposeClientAsync();
        }
        finally
        {
            isRunning = false;
            turnCts?.Dispose();
            turnCts = null;
            UpdateRunningUi();
            ScheduleRender();
            UpdateTokens();
        }
    }

    async Task StopAsync()
    {
        if (!isRunning || client is null) return;
        statusText.Text = T("Остановка…", "Stopping…");
        try
        {
            turnCts?.Cancel();
            await client.InterruptAsync(CancellationToken.None);
        }
        catch { }
    }

    Task<bool> OnApprovalAsync(AiApprovalRequest request)
    {
        return Dispatcher.InvokeAsync(() =>
        {
            AppendActivity(T("\n[Запрос разрешения] ", "\n[Approval request] ") + request.Title + "\n" + request.Summary + "\n");
            bool allow = shell.Confirm(request.Title, request.Summary, T("Разрешить", "Allow"));
            AppendActivity((allow ? T("[Разрешено] ", "[Allowed] ") : T("[Отклонено] ", "[Denied] ")) + request.Title + "\n");
            return allow;
        }).Task;
    }

    void OnAiEvent(AiEvent ev)
    {
        if (disposed) return;
        Dispatcher.BeginInvoke(() =>
        {
            if (disposed) return;
            switch (ev.Kind)
            {
                case AiEventKind.TextDelta:
                    transcript += ev.Text;
                    ScheduleRender();
                    break;
                case AiEventKind.Activity:
                    AppendActivity(ev.Text.EndsWith('\n') ? ev.Text : ev.Text + "\n");
                    break;
                case AiEventKind.FileChange:
                    changes[ev.Path ?? "file"] = ev.Text;
                    RenderChanges();
                    break;
                case AiEventKind.Usage:
                    if (ev.InputTokens > 0) turnInput = Math.Max(turnInput, ev.InputTokens);
                    if (ev.OutputTokens > 0) turnOutput = Math.Max(turnOutput, ev.OutputTokens);
                    if (ev.CostUsd is double cost) { turnCost = cost; hasTurnCost = true; }
                    UpdateTokens();
                    break;
                case AiEventKind.Status:
                    AppendActivity(T("Статус: ", "Status: ") + ev.Text + "\n");
                    break;
            }
        });
    }

    void AppendTranscript(string text)
    {
        transcript += text;
        ScheduleRender();
    }

    void AppendActivity(string text)
    {
        activity += text;
        if (activity.Length > 60000) activity = activity[^60000..];
        UpdateActivity();
    }

    void UpdateActivity()
    {
        activityText.Text = activity;
        activityText.ScrollToEnd();
    }

    void ScheduleRender()
    {
        if (!renderTimer.IsEnabled) renderTimer.Start();
    }

    void RenderTranscript()
    {
        transcriptBox.Document = MarkdownRenderer.Render(string.IsNullOrEmpty(transcript)
            ? T("# Flux AI\nВыберите провайдера и папку проекта, затем опишите задачу.\n\n- **Codex CLI** — реальный JSON-RPC через `codex app-server`, подтверждение опасных операций и песочница.\n- **OpenCode** — Agent Client Protocol через `opencode acp`.\n- **Совместимый API** — потоковый `chat/completions` с ключом в Windows DPAPI.\n\nИстория диалогов хранится локально в зашифрованном виде.",
                "# Flux AI\nChoose a provider and project folder, then describe a task.\n\n- **Codex CLI** — real JSON-RPC via `codex app-server`, approvals and sandboxing.\n- **OpenCode** — Agent Client Protocol via `opencode acp`.\n- **Compatible API** — streaming `chat/completions` with the key protected by Windows DPAPI.\n\nConversation history is stored locally and encrypted.")
            : transcript);
        transcriptBox.ScrollToEnd();
    }

    void RenderChanges()
    {
        changesPanel.Children.Clear();
        if (changes.Count == 0)
        {
            changesPanel.Children.Add(Ui.Text(T("Изменений пока нет", "No changes yet"), 10.5, "Brush.TextMuted"));
            return;
        }
        foreach (var kv in changes.Take(20))
        {
            int added = 0, removed = 0;
            foreach (string line in kv.Value.Split('\n'))
            {
                if (line.StartsWith('+') && !line.StartsWith("+++")) added++;
                else if (line.StartsWith('-') && !line.StartsWith("---")) removed++;
            }
            var row = new Grid { Margin = new Thickness(0, 3, 0, 3) };
            row.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            row.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            var left = new StackPanel { Margin = new Thickness(0, 0, 8, 0) };
            left.Children.Add(Ui.Text(System.IO.Path.GetFileName(kv.Key), 11, "Brush.Text", FontWeights.Medium, wrap: true));
            left.Children.Add(Ui.Text(kv.Key, 9.5, "Brush.TextMuted", wrap: true));
            row.Children.Add(left);
            string path = kv.Key, diff = kv.Value;
            var view = Ui.Button($"+{added} −{removed}", null, () =>
            {
                new TextViewerWindow(shell, path, string.IsNullOrWhiteSpace(diff) ? T("Diff не передан провайдером.", "No diff was provided.") : diff, T("Изменения файла", "File changes")) { Owner = Window.GetWindow(this) }.ShowDialog();
            }, small: true);
            Grid.SetColumn(view, 1);
            row.Children.Add(view);
            changesPanel.Children.Add(row);
        }
    }

    void RenderHistory()
    {
        historyPanel.Children.Clear();
        var items = shell.State.AiHistory.OrderByDescending(c => c.UpdatedAt).Take(40).ToList();
        if (items.Count == 0)
        {
            historyPanel.Children.Add(Ui.Text(T("История пуста. Диалоги сохраняются после первого ответа и шифруются DPAPI.", "History is empty. Conversations are saved after the first response and encrypted with DPAPI."), 10.5, "Brush.TextMuted", wrap: true));
            return;
        }
        foreach (var item in items)
        {
            var stack = new StackPanel();
            var top = new Grid();
            top.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            top.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            var itemTitle = Ui.Text(item.Title.Length > 0 ? item.Title : T("Без названия", "Untitled"), 11, "Brush.Text", FontWeights.Medium, wrap: true);
            itemTitle.Margin = new Thickness(0, 0, 8, 0);
            top.Children.Add(itemTitle);
            var date = Ui.Text(DateTimeOffset.FromUnixTimeMilliseconds(item.UpdatedAt).LocalDateTime.ToString("dd.MM HH:mm"), 9.5, "Brush.TextMuted");
            Grid.SetColumn(date, 1);
            top.Children.Add(date);
            stack.Children.Add(top);
            stack.Children.Add(Ui.Text(item.Provider + "  ·  " + item.Target + (string.IsNullOrEmpty(item.SessionId) ? "" : "  ·  session") , 9.5, "Brush.TextMuted", wrap: true));
            var buttons = new StackPanel { Orientation = Orientation.Horizontal, Margin = new Thickness(0, 5, 0, 0) };
            buttons.Children.Add(Ui.Button(T("Открыть", "Open"), null, () => OpenConversation(item), small: true));
            var del = Ui.IconButton("Icon.SftpTrash", T("Удалить", "Delete"), () => DeleteConversation(item), danger: true);
            del.Margin = new Thickness(5, 0, 0, 0);
            buttons.Children.Add(del);
            stack.Children.Add(buttons);
            var card = new Border
            {
                Background = item.Id == conversationId ? (Brush)FindResource("Brush.EmeraldBg") : (Brush)FindResource("Brush.SurfaceAlt"),
                BorderBrush = (Brush)FindResource(item.Id == conversationId ? "Brush.EmeraldBorder" : "Brush.Border"),
                BorderThickness = new Thickness(1), CornerRadius = new CornerRadius(8), Padding = new Thickness(8, 6, 8, 6),
                Margin = new Thickness(0, 0, 0, 5), Child = stack
            };
            historyPanel.Children.Add(card);
        }
    }

    async void OpenConversation(AiConversation item)
    {
        if (isRunning) { shell.Alert("Flux AI", T("Дождитесь завершения или остановите генерацию.", "Wait for completion or stop generation first.")); return; }
        try
        {
            string loaded = AiHistoryStore.LoadTranscript(item);
            await DisposeClientAsync();
            conversationId = item.Id;
            resumeSessionId = string.IsNullOrWhiteSpace(item.SessionId) ? null : item.SessionId;
            transcript = loaded;
            activeTitle = item.Title;
            activity = T("Диалог загружен. Следующий запрос продолжит сессию провайдера, если она сохранена.", "Conversation loaded. The next prompt will resume the provider session when available.") + "\n";
            changes.Clear();
            if (item.Provider == "api") providerCombo.SelectedIndex = 2;
            else if (item.Provider == "opencode") providerCombo.SelectedIndex = 1;
            else providerCombo.SelectedIndex = 0;
            if (!string.IsNullOrWhiteSpace(item.Project)) projectBox.Text = item.Project;
            turnInput = 0; turnOutput = 0; turnCost = 0; hasTurnCost = false;
            statusText.Foreground = (Brush)FindResource("Brush.TextMuted");
            statusText.Text = T("Сессия загружена", "Session loaded");
            RenderTranscript();
            UpdateActivity();
            RenderChanges();
            RenderHistory();
            UpdateTokens();
        }
        catch (Exception e) { shell.Alert(T("Не удалось открыть диалог", "Could not open conversation"), e.Message); }
    }

    async void DeleteConversation(AiConversation item)
    {
        if (!shell.Confirm(T("Удалить диалог", "Delete conversation"), T("Удалить «", "Delete \"") + item.Title + T("» из истории?", "\" from history?"), T("Удалить", "Delete"))) return;
        shell.State.AiHistory.RemoveAll(c => c.Id == item.Id);
        shell.SaveState();
        if (conversationId == item.Id)
        {
            await DisposeClientAsync();
            conversationId = null;
            resumeSessionId = null;
            transcript = "";
            activeTitle = "";
            RenderTranscript();
        }
        RenderHistory();
    }

    void NewConversation()
    {
        if (isRunning) { shell.Alert("Flux AI", T("Сначала остановите генерацию.", "Stop generation first.")); return; }
        _ = ResetConversationAsync();
    }

    async Task ResetConversationAsync()
    {
        await DisposeClientAsync();
        conversationId = null;
        resumeSessionId = null;
        transcript = "";
        activity = "";
        activeTitle = "";
        changes.Clear();
        writeApproved = false;
        turnInput = 0; turnOutput = 0; turnCost = 0; hasTurnCost = false;
        statusText.Foreground = (Brush)FindResource("Brush.TextMuted");
        statusText.Text = T("Новый диалог", "New conversation");
        RenderAll();
        UpdateActivity();
        RenderChanges();
        RenderHistory();
        UpdateTokens();
    }

    void SaveConversation()
    {
        if (string.IsNullOrWhiteSpace(transcript) || transcript.Trim().Length < 10) return;
        string provider = providerCombo.SelectedIndex switch { 1 => "opencode", 2 => "api", _ => "codex" };
        string target = providerCombo.SelectedIndex == 2 ? "api" : (targetCombo.SelectedItem as TargetChoice)?.Profile?.Name ?? "local";
        try
        {
            conversationId = AiHistoryStore.Save(shell.State, conversationId, activeTitle, provider, target, projectBox.Text.Trim(),
                client?.SessionId ?? "", transcript, turnInput, turnOutput, hasTurnCost ? turnCost : null);
            shell.SaveState();
            RenderHistory();
        }
        catch (Exception e)
        {
            activity += "✗ " + T("Не удалось сохранить историю: ", "Could not save history: ") + e.Message + "\n";
            UpdateActivity();
        }
    }

    void RenderAll()
    {
        RenderTranscript();
        RenderChanges();
    }

    void UpdateTokens()
    {
        string turn = turnInput > 0 || turnOutput > 0 ? T("  ·  ход: ", "  ·  turn: ") + turnInput + " / " + turnOutput : "";
        string cost = hasTurnCost ? "  ·  $" + turnCost.ToString("0.######", System.Globalization.CultureInfo.InvariantCulture) :
            (turnInput > 0 && (shell.State.AiInputPricePerMillion > 0 || shell.State.AiOutputPricePerMillion > 0)
                ? "  ·  ~$" + ((turnInput / 1_000_000.0 * shell.State.AiInputPricePerMillion) + (turnOutput / 1_000_000.0 * shell.State.AiOutputPricePerMillion)).ToString("0.######", System.Globalization.CultureInfo.InvariantCulture)
                : "");
        tokenText.Text = T("Всего токенов: ", "Total tokens: ") + shell.State.AiTotalInputTokens + " / " + shell.State.AiTotalOutputTokens +
            (shell.State.AiTotalCostUsd > 0 ? "  ·  $" + shell.State.AiTotalCostUsd.ToString("0.####", System.Globalization.CultureInfo.InvariantCulture) : "") + turn + cost;
    }

    void UpdateRunningUi()
    {
        sendButton.IsEnabled = !isRunning;
        stopButton.IsEnabled = isRunning;
        promptBox.IsEnabled = !isRunning;
        providerCombo.IsEnabled = !isRunning;
        targetCombo.IsEnabled = !isRunning && providerCombo.SelectedIndex != 2;
        writeCheck.IsEnabled = !isRunning;
    }

    async Task DisposeClientAsync()
    {
        var c = client;
        client = null;
        clientSignature = "";
        if (c is not null) { try { await c.DisposeAsync(); } catch { } }
    }

    public void Dispose()
    {
        if (disposed) return;
        disposed = true;
        try { turnCts?.Cancel(); } catch { }
        try { client?.DisposeAsync().AsTask().Wait(1000); } catch { }
    }
}
