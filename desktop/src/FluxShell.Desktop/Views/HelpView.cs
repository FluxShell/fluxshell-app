using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using System.Windows.Media;
using FluxShell.Desktop.Controls;
using FluxShell.Desktop.Services;

namespace FluxShell.Desktop.Views;

/// <summary>Offline help: guide page (categories, search, wizards) and contextual article view (also used inside HelpWindow).</summary>
internal sealed class HelpView : UserControl
{
    readonly MainWindow shell;
    readonly bool russian;
    readonly Action? openGuide;
    readonly Action<string>? openHelp;
    readonly StackPanel listPanel = new(), wizardListPanel = new(), contentPanel = new();
    readonly TextBox searchBox = new();
    readonly ComboBox categoryCombo = new();
    readonly TextBlock listEmpty = new();
    readonly ScrollViewer contentScroll = new() { VerticalScrollBarVisibility = ScrollBarVisibility.Auto, HorizontalScrollBarVisibility = ScrollBarVisibility.Disabled };
    readonly List<HelpArticle> all;
    string? categoryId = "";
    HelpWizard? activeWizard;
    int wizardStep;
    string currentArticleId = "quickstart";

    string T(string ru, string en) => russian ? ru : en;

    public HelpView(MainWindow shell, string? initialArticleId = null, Action? openGuide = null, Action<string>? openHelp = null, bool compact = false)
    {
        this.shell = shell; russian = shell.State.Russian; this.openGuide = openGuide; this.openHelp = openHelp; all = HelpCatalog.Articles.ToList();
        Background = Brushes.Transparent; Foreground = (Brush)FindResource("Brush.Text"); FontFamily = new FontFamily("Segoe UI Variable Text, Segoe UI");
        var grid = new Grid();
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(compact ? 250 : 300) });
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });

        // ---------- sidebar ----------
        var side = new StackPanel { Margin = new Thickness(18, 16, 10, 16) };
        side.Children.Add(Ui.Text(T("Помощь и руководство", "Help and guide"), 17, "Brush.Text", FontWeights.SemiBold));
        side.Children.Add(Ui.Text(T("Инструкции работают без интернета и открываются на выбранном языке.", "Guides work offline and open in the selected language."), 10.5, "Brush.TextMuted", wrap: true, margin: new Thickness(0, 3, 0, 10)));
        searchBox.Style = (Style)FindResource("Input.Text"); searchBox.Tag = T("Поиск по справке…", "Search help…");
        searchBox.Height = 34; searchBox.Margin = new Thickness(0, 0, 0, 8);
        searchBox.ToolTip = T("Поиск по заголовкам и содержимому справки", "Search help titles and content");
        AutomationProperties.SetAutomationId(searchBox, "HelpSearch");
        AutomationProperties.SetName(searchBox, T("Поиск по справке", "Search help"));
        searchBox.TextChanged += (_, _) => RefreshList();
        side.Children.Add(searchBox);
        categoryCombo.Style = (Style)FindResource("Input.ComboBox"); categoryCombo.Height = 34; categoryCombo.Margin = new Thickness(0, 0, 0, 8);
        categoryCombo.Items.Add(T("Все разделы", "All topics"));
        foreach (var c in HelpCatalog.Categories) categoryCombo.Items.Add(c.Title.For(russian));
        categoryCombo.SelectedIndex = 0;
        AutomationProperties.SetAutomationId(categoryCombo, "HelpCategory");
        categoryCombo.SelectionChanged += (_, _) => { categoryId = categoryCombo.SelectedIndex <= 0 ? "" : HelpCatalog.Categories[categoryCombo.SelectedIndex - 1].Id; RefreshList(); };
        side.Children.Add(categoryCombo);
        var listScroll = new ScrollViewer { VerticalScrollBarVisibility = ScrollBarVisibility.Auto, HorizontalScrollBarVisibility = ScrollBarVisibility.Disabled, Focusable = false };
        var listStack = new StackPanel();
        listStack.Children.Add(listPanel);
        listEmpty.FontSize = 11.5; listEmpty.Foreground = (Brush)FindResource("Brush.TextMuted"); listEmpty.TextWrapping = TextWrapping.Wrap; listEmpty.Margin = new Thickness(0, 6, 0, 6);
        listEmpty.Text = T("Ничего не найдено. Измените запрос или выберите «Все разделы».", "Nothing found. Change the query or select \"All topics\".");
        listStack.Children.Add(listEmpty);
        listStack.Children.Add(Ui.Text(T("МАСТЕРА НАСТРОЙКИ", "SETUP WIZARDS"), 9.5, "Brush.TextMuted", FontWeights.SemiBold, margin: new Thickness(2, 14, 0, 6)));
        listStack.Children.Add(wizardListPanel);
        listScroll.Content = listStack;
        side.Children.Add(listScroll);
        Grid.SetColumn(side, 0);
        grid.Children.Add(side);

        // ---------- content ----------
        var contentBorder = new Border { Background = (Brush)FindResource("Brush.Surface"), BorderBrush = (Brush)FindResource("Brush.Border"), BorderThickness = new Thickness(1), CornerRadius = new CornerRadius(14), Margin = new Thickness(6, 16, 18, 16) };
        contentPanel.Margin = new Thickness(16, 14, 16, 18);
        contentScroll.Content = contentPanel;
        contentBorder.Child = contentScroll;
        Grid.SetColumn(contentBorder, 1);
        grid.Children.Add(contentBorder);
        Content = grid;
        BuildWizardList();
        RefreshList();
        if (!string.IsNullOrEmpty(initialArticleId)) ShowArticle(initialArticleId); else ShowArticle("quickstart");
    }

    void BuildWizardList()
    {
        wizardListPanel.Children.Clear();
        foreach (var w in HelpCatalog.Wizards)
        {
            var b = Ui.Button(w.Title.For(russian), "Icon.NavBook", () => { activeWizard = w; wizardStep = 0; RenderWizard(); }, small: true);
            b.HorizontalAlignment = HorizontalAlignment.Stretch; b.HorizontalContentAlignment = HorizontalAlignment.Left; b.Margin = new Thickness(0, 0, 0, 5);
            AutomationProperties.SetAutomationId(b, "HelpWizard_" + w.Id);
            wizardListPanel.Children.Add(b);
        }
    }

    void RefreshList()
    {
        string query = searchBox.Text ?? "";
        listPanel.Children.Clear();
        int count = 0;
        foreach (var a in all)
        {
            if (!string.IsNullOrEmpty(categoryId) && a.Category != categoryId) continue;
            if (!HelpCatalog.Matches(a, query, russian)) continue;
            var article = a;
            var item = new Button
            {
                Style = (Style)FindResource("Button.Link"), HorizontalAlignment = HorizontalAlignment.Stretch, HorizontalContentAlignment = HorizontalAlignment.Left,
                Padding = new Thickness(8, 6, 8, 6), Margin = new Thickness(0, 0, 0, 2), ToolTip = a.Summary.For(russian),
                Content = new TextBlock { Text = a.Title.For(russian), TextWrapping = TextWrapping.Wrap, Foreground = (Brush)FindResource(a.Id == currentArticleId && activeWizard is null ? "Brush.Emerald" : "Brush.Text"), FontSize = 12 }
            };
            item.Click += (_, _) => ShowArticle(article.Id);
            AutomationProperties.SetAutomationId(item, "HelpArticle_" + a.Id);
            listPanel.Children.Add(item);
            count++;
        }
        listEmpty.Visibility = count == 0 ? Visibility.Visible : Visibility.Collapsed;
    }

    internal void ShowArticle(string id)
    {
        var article = HelpCatalog.Find(id) ?? HelpCatalog.Find("quickstart");
        if (article is null) return;
        activeWizard = null; currentArticleId = article.Id;
        RefreshList();
        contentPanel.Children.Clear();
        contentPanel.Children.Add(Ui.Text(HelpCatalog.CategoryTitle(article.Category, russian).ToUpperInvariant(), 10, "Brush.Emerald", FontWeights.SemiBold));
        contentPanel.Children.Add(Ui.Text(article.Title.For(russian), 21, "Brush.Text", FontWeights.SemiBold, wrap: true, margin: new Thickness(0, 6, 0, 0)));
        contentPanel.Children.Add(Ui.Text(article.Summary.For(russian), 12.5, "Brush.TextMuted", wrap: true, margin: new Thickness(0, 6, 0, 10)));
        var body = new TextBlock { Text = article.Body.For(russian), TextWrapping = TextWrapping.Wrap, FontSize = 12.5, LineHeight = 19, Foreground = (Brush)FindResource("Brush.TextSecondary") };
        body.Margin = new Thickness(0, 0, 0, 12);
        AutomationProperties.SetAutomationId(body, "HelpArticleBody");
        contentPanel.Children.Add(body);
        var related = article.Related.Select(HelpCatalog.Find).Where(a => a is not null).Select(a => a!).ToList();
        if (related.Count > 0)
        {
            contentPanel.Children.Add(Ui.Text(T("Связанные статьи", "Related articles"), 12, "Brush.Text", FontWeights.SemiBold, margin: new Thickness(0, 6, 0, 4)));
            var wrap = new WrapPanel();
            foreach (var r in related)
            {
                var rel = r;
                wrap.Children.Add(Ui.Button(rel.Title.For(russian), "Icon.NavBook", () => ShowArticle(rel.Id), small: true));
            }
            contentPanel.Children.Add(wrap);
        }
        if (openGuide is not null)
        {
            contentPanel.Children.Add(Ui.Button(T("Открыть общее руководство", "Open the full guide"), "Icon.NavBook", () => openGuide(), small: true));
        }
        contentScroll.ScrollToTop();
    }

    void RenderWizard()
    {
        var w = activeWizard; if (w is null) return;
        if (wizardStep < 0) wizardStep = 0;
        if (wizardStep >= w.Steps.Count) wizardStep = w.Steps.Count - 1;
        var step = w.Steps[wizardStep];
        contentPanel.Children.Clear();
        contentPanel.Children.Add(Ui.Text(T("МАСТЕР НАСТРОЙКИ", "SETUP WIZARD"), 10, "Brush.Emerald", FontWeights.SemiBold));
        contentPanel.Children.Add(Ui.Text(w.Title.For(russian), 21, "Brush.Text", FontWeights.SemiBold, wrap: true, margin: new Thickness(0, 6, 0, 0)));
        contentPanel.Children.Add(Ui.Text(T($"Шаг {wizardStep + 1} из {w.Steps.Count}", $"Step {wizardStep + 1} of {w.Steps.Count}"), 11.5, "Brush.TextMuted", margin: new Thickness(0, 4, 0, 12)));
        var stepsRow = new WrapPanel { Margin = new Thickness(0, 0, 0, 12) };
        for (int i = 0; i < w.Steps.Count; i++)
        {
            var badge = new Border
            {
                Background = (Brush)FindResource(i == wizardStep ? "Brush.Emerald" : "Brush.SurfaceAlt"), CornerRadius = new CornerRadius(12), Padding = new Thickness(9, 3, 9, 3), Margin = new Thickness(0, 0, 6, 6),
                Child = new TextBlock { Text = (i + 1).ToString(), FontSize = 11, FontWeight = FontWeights.SemiBold, Foreground = (Brush)FindResource(i == wizardStep ? "Brush.Bg" : "Brush.TextSecondary") }
            };
            stepsRow.Children.Add(badge);
        }
        contentPanel.Children.Add(stepsRow);
        contentPanel.Children.Add(Ui.Text(step.Title.For(russian), 15, "Brush.Text", FontWeights.SemiBold, wrap: true, margin: new Thickness(0, 0, 0, 6)));
        var text = new TextBlock { Text = step.Text.For(russian), TextWrapping = TextWrapping.Wrap, FontSize = 13, LineHeight = 20, Foreground = (Brush)FindResource("Brush.TextSecondary") };
        text.Margin = new Thickness(0, 0, 0, 16);
        contentPanel.Children.Add(text);
        var buttons = new WrapPanel();
        var back = Ui.Button(T("‹ Назад", "‹ Back"), null, () => { wizardStep--; RenderWizard(); }, small: true);
        back.IsEnabled = wizardStep > 0; buttons.Children.Add(back);
        bool last = wizardStep == w.Steps.Count - 1;
        buttons.Children.Add(Ui.Button(last ? T("Готово", "Finish") : T("Далее ›", "Next ›"), null, () => { if (last) ShowArticle(w.HelpId); else { wizardStep++; RenderWizard(); } }, primary: true, small: true));
        buttons.Children.Add(Ui.Button(T("Открыть статью", "Open article"), "Icon.NavBook", () => ShowArticle(w.HelpId), small: true));
        string helpId = string.IsNullOrEmpty(step.HelpId) ? w.HelpId : step.HelpId!;
        buttons.Children.Add(Ui.Button(T("Справка по шагу", "Step help"), "Icon.NavBook", () => { if (openHelp is not null) openHelp(helpId); else shell.OpenHelp(helpId); }, small: true));
        buttons.Children.Add(Ui.Button(T("Отмена", "Cancel"), "Icon.TabClose", () => ShowArticle(w.HelpId), small: true));
        contentPanel.Children.Add(buttons);
        contentScroll.ScrollToTop();
    }
}
