using System.IO;
using System.Text;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Documents;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Threading;
using FluxShell.Desktop.Controls;

namespace FluxShell.Desktop.Views;

/// <summary>Code editor with line numbers, syntax highlighting, search and async save handler.</summary>
internal sealed class CodeEditorControl : UserControl
{
    public const int MaxEditBytes = 8 * 1024 * 1024;
    readonly bool russian;
    readonly RichTextBox editor = new();
    readonly TextBlock gutter = new();
    readonly Canvas gutterCanvas = new();
    readonly TranslateTransform gutterShift = new();
    readonly TextBox searchBox;
    readonly TextBlock searchCount;
    readonly TextBlock pathText;
    readonly TextBlock statusText;
    readonly Button saveButton;
    readonly TextBlock languageText;
    readonly DispatcherTimer highlightTimer = new() { Interval = TimeSpan.FromMilliseconds(140) };
    string plainText = "";
    string baseline = "";
    string language = "text";
    bool suppress;
    int currentMatch = -1;
    int caretRestore = -1;

    public string CurrentPath { get; private set; } = "";
    public bool IsDirty => plainText != baseline;
    public bool IsEditable { get; private set; } = true;
    public Func<string, string, Task>? SaveRequested { get; set; }
    public Action<string, string>? SaveFailed { get; set; }
    public Action<string>? SaveSucceeded { get; set; }

    string T(string ru, string en) => russian ? ru : en;

    public CodeEditorControl(bool russian, string? path = null)
    {
        this.russian = russian;
        Background = (Brush)Application.Current.FindResource("Brush.Surface");
        BorderBrush = (Brush)Application.Current.FindResource("Brush.Border");
        BorderThickness = new Thickness(0);
        var root = new Grid();
        root.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        root.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });
        root.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });

        var toolbar = new Border
        {
            Background = (Brush)Application.Current.FindResource("Brush.SurfaceAlt"),
            BorderBrush = (Brush)Application.Current.FindResource("Brush.Border"),
            BorderThickness = new Thickness(0, 0, 0, 1),
            Padding = new Thickness(12, 8, 12, 8)
        };
        var bar = new Grid();
        bar.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        bar.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        bar.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        bar.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        bar.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        var searchPanel = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
        searchPanel.Children.Add(new FluxIcon
        {
            Data = (FluxIconGeometry("Icon.ToolsSearch")), Width = 14, Height = 14,
            Foreground = (Brush)Application.Current.FindResource("Brush.Emerald"), Margin = new Thickness(0, 0, 7, 0)
        });
        searchBox = new TextBox
        {
            Style = (Style)Application.Current.FindResource("Input.Text"),
            Width = 190, MinHeight = 32, Padding = new Thickness(10, 5, 10, 5), FontSize = 11.5,
            Tag = T("Поиск в файле", "Find in file")
        };
        searchBox.TextChanged += (_, _) => { currentMatch = -1; UpdateSearchCount(); };
        searchBox.KeyDown += (_, e) => { if (e.Key == Key.Enter) { FindNext(e.KeyboardDevice.Modifiers.HasFlag(ModifierKeys.Shift) ? -1 : 1); e.Handled = true; } };
        searchPanel.Children.Add(searchBox);
        searchCount = Ui.Text("0 / 0", 10.5, "Brush.TextMuted");
        searchCount.Margin = new Thickness(8, 0, 6, 0);
        searchPanel.Children.Add(searchCount);
        searchPanel.Children.Add(Ui.IconButton("Icon.SftpUp", T("Предыдущее", "Previous"), () => FindNext(-1)));
        var next = Ui.IconButton("Icon.NavChevron", T("Следующее", "Next"), () => FindNext(1));
        next.Margin = new Thickness(4, 0, 0, 0);
        searchPanel.Children.Add(next);
        bar.Children.Add(searchPanel);

        var right = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
        pathText = Ui.Text(path ?? T("Файл не открыт", "No file open"), 11, "Brush.TextSecondary");
        pathText.FontFamily = new FontFamily("Cascadia Mono, Consolas");
        pathText.MaxWidth = 300;
        pathText.TextTrimming = TextTrimming.CharacterEllipsis;
        pathText.VerticalAlignment = VerticalAlignment.Center;
        pathText.Margin = new Thickness(12, 0, 10, 0);
        Grid.SetColumn(pathText, 1);
        bar.Children.Add(pathText);
        saveButton = Ui.Button(T("Сохранить", "Save"), "Icon.NavCheck", () => _ = SaveAsync(), primary: true, small: false);
        saveButton.IsEnabled = false;
        right.Children.Add(saveButton);
        Grid.SetColumn(right, 2);
        bar.Children.Add(right);

        void ArrangeToolbar(double width)
        {
            double inner = Math.Max(0, width - 24);
            bool compact = inner > 0 && inner < 620;
            if (compact)
            {
                bar.ColumnDefinitions[0].Width = new GridLength(1, GridUnitType.Star);
                bar.ColumnDefinitions[1].Width = new GridLength(0);
                bar.ColumnDefinitions[2].Width = GridLength.Auto;
                Grid.SetRow(searchPanel, 0); Grid.SetColumn(searchPanel, 0); Grid.SetColumnSpan(searchPanel, 3);
                searchPanel.HorizontalAlignment = HorizontalAlignment.Left;
                searchBox.Width = inner < 420 ? 125 : 160;
                Grid.SetRow(pathText, 1); Grid.SetColumn(pathText, 0); Grid.SetColumnSpan(pathText, 1);
                pathText.MaxWidth = double.PositiveInfinity;
                pathText.Margin = new Thickness(0, 8, 8, 0);
                Grid.SetRow(right, 1); Grid.SetColumn(right, 2); Grid.SetColumnSpan(right, 1);
                right.Margin = new Thickness(0, 8, 0, 0);
            }
            else
            {
                bar.ColumnDefinitions[0].Width = GridLength.Auto;
                bar.ColumnDefinitions[1].Width = new GridLength(1, GridUnitType.Star);
                bar.ColumnDefinitions[2].Width = GridLength.Auto;
                Grid.SetRow(searchPanel, 0); Grid.SetColumn(searchPanel, 0); Grid.SetColumnSpan(searchPanel, 1);
                searchPanel.HorizontalAlignment = HorizontalAlignment.Stretch;
                searchBox.Width = 190;
                Grid.SetRow(pathText, 0); Grid.SetColumn(pathText, 1); Grid.SetColumnSpan(pathText, 1);
                pathText.MaxWidth = 300;
                pathText.Margin = new Thickness(12, 0, 10, 0);
                Grid.SetRow(right, 0); Grid.SetColumn(right, 2); Grid.SetColumnSpan(right, 1);
                right.Margin = new Thickness(0);
            }
        }
        SizeChanged += (_, _) => ArrangeToolbar(ActualWidth);
        toolbar.Child = bar;
        root.Children.Add(toolbar);

        var editorHost = new Grid { Background = new SolidColorBrush(Color.FromRgb(12, 16, 18)), ClipToBounds = true };
        editorHost.Children.Add(new Border { Background = new SolidColorBrush(Color.FromRgb(12, 16, 18)) });
        editor.Background = Brushes.Transparent;
        editor.Foreground = (Brush)Application.Current.FindResource("Brush.Text");
        editor.BorderThickness = new Thickness(0);
        editor.FontFamily = new FontFamily("Cascadia Mono, Consolas, Courier New");
        editor.FontSize = 12.5;
        editor.Padding = new Thickness(54, 10, 16, 10);
        editor.AcceptsTab = true;
        editor.HorizontalScrollBarVisibility = ScrollBarVisibility.Auto;
        editor.VerticalScrollBarVisibility = ScrollBarVisibility.Auto;
        editor.Document.PagePadding = new Thickness(0);
        editor.Document.LineHeight = 18;
        editor.Document.FontFamily = editor.FontFamily;
        editor.Document.FontSize = editor.FontSize;
        editor.Document.Foreground = editor.Foreground;
        editor.IsDocumentEnabled = true;
        editor.TextChanged += Editor_TextChanged;
        editor.PreviewKeyDown += (_, e) =>
        {
            if (e.Key == Key.S && Keyboard.Modifiers.HasFlag(ModifierKeys.Control)) { _ = SaveAsync(); e.Handled = true; }
        };
        editorHost.Children.Add(editor);
        gutter.Background = new SolidColorBrush(Color.FromRgb(14, 19, 21));
        gutter.Foreground = new SolidColorBrush(Color.FromRgb(77, 92, 88));
        gutter.FontFamily = new FontFamily("Cascadia Mono, Consolas, Courier New");
        gutter.FontSize = 11.5;
        gutter.TextAlignment = TextAlignment.Right;
        gutter.Padding = new Thickness(0, 10, 10, 10);
        gutter.LineHeight = 18;
        gutter.LineStackingStrategy = LineStackingStrategy.BlockLineHeight;
        gutter.RenderTransform = gutterShift;
        gutter.Width = 44;
        var gutterClip = new Canvas { Width = 46, HorizontalAlignment = HorizontalAlignment.Left, ClipToBounds = true, Background = Brushes.Transparent, IsHitTestVisible = false };
        gutterClip.Children.Add(gutter);
        editorHost.Children.Add(new Border
        {
            Width = 46, HorizontalAlignment = HorizontalAlignment.Left,
            Background = new SolidColorBrush(Color.FromRgb(14, 19, 21)),
            BorderBrush = (Brush)Application.Current.FindResource("Brush.Border"), BorderThickness = new Thickness(0, 0, 1, 0),
            IsHitTestVisible = false
        });
        editorHost.Children.Add(gutterClip);
        editorHost.Loaded += (_, _) => HookScroll();
        Grid.SetRow(editorHost, 1);
        root.Children.Add(editorHost);

        var footer = new Border
        {
            Background = (Brush)Application.Current.FindResource("Brush.SurfaceAlt"),
            BorderBrush = (Brush)Application.Current.FindResource("Brush.Border"),
            BorderThickness = new Thickness(0, 1, 0, 0),
            Padding = new Thickness(12, 6, 12, 6)
        };
        var footGrid = new Grid();
        footGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        footGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        statusText = Ui.Text(T("Готово", "Ready"), 10.5, "Brush.TextMuted");
        statusText.TextTrimming = TextTrimming.CharacterEllipsis;
        statusText.VerticalAlignment = VerticalAlignment.Center;
        statusText.Margin = new Thickness(0, 0, 10, 0);
        footGrid.Children.Add(statusText);
        languageText = Ui.Text("", 10.5, "Brush.TextMuted");
        languageText.HorizontalAlignment = HorizontalAlignment.Right;
        languageText.VerticalAlignment = VerticalAlignment.Center;
        Grid.SetColumn(languageText, 1);
        footGrid.Children.Add(languageText);
        footer.Child = footGrid;
        Grid.SetRow(footer, 2);
        root.Children.Add(footer);
        Content = root;
        highlightTimer.Tick += (_, _) =>
        {
            highlightTimer.Stop();
            RebuildDocument();
        };
        SetDocument("", path ?? "", true);
    }

    static Geometry FluxIconGeometry(string key) => (Geometry)Application.Current.FindResource(key);

    void HookScroll()
    {
        var scroll = FindChild<ScrollViewer>(editor);
        if (scroll is null) return;
        scroll.ScrollChanged += (_, e) =>
        {
            gutterShift.Y = -e.VerticalOffset;
            gutterShift.X = 0;
        };
    }

    static T? FindChild<T>(DependencyObject parent) where T : DependencyObject
    {
        int count = VisualTreeHelper.GetChildrenCount(parent);
        for (int i = 0; i < count; i++)
        {
            var child = VisualTreeHelper.GetChild(parent, i);
            if (child is T typed) return typed;
            var found = FindChild<T>(child);
            if (found is not null) return found;
        }
        return null;
    }

    public void SetDocument(string text, string path, bool editable = true)
    {
        suppress = true;
        try
        {
            plainText = (text ?? "").Replace("\r\n", "\n").Replace('\r', '\n');
            baseline = plainText;
            CurrentPath = path;
            pathText.Text = string.IsNullOrWhiteSpace(path) ? T("Файл не открыт", "No file open") : path;
            pathText.ToolTip = pathText.Text;
            IsEditable = editable;
            editor.IsReadOnly = !editable;
            language = DetectLanguage(path);
            caretRestore = 0;
            RebuildDocument(0);
            UpdateStatus();
        }
        finally { suppress = false; }
    }

    public string Text
    {
        get => plainText;
        set
        {
            if (plainText == value) return;
            plainText = (value ?? "").Replace("\r\n", "\n");
            RebuildDocument();
            UpdateStatus();
        }
    }

    public void AppendText(string text)
    {
        if (!string.IsNullOrEmpty(text)) Text = plainText + text;
    }

    public void MarkSaved(string? newPath = null)
    {
        if (!string.IsNullOrWhiteSpace(newPath))
        {
            CurrentPath = newPath;
            pathText.Text = newPath;
            language = DetectLanguage(newPath);
        }
        baseline = plainText;
        UpdateStatus();
        RebuildDocument();
    }

    public void SetReadOnly(bool readOnly)
    {
        IsEditable = !readOnly;
        editor.IsReadOnly = readOnly;
        UpdateStatus();
    }

    static string DetectLanguage(string path)
    {
        string ext = Path.GetExtension(path).ToLowerInvariant();
        return ext switch
        {
            ".cs" => "cs", ".js" or ".mjs" or ".cjs" => "js", ".ts" or ".tsx" => "ts", ".jsx" => "jsx",
            ".py" => "py", ".sh" or ".bash" or ".zsh" => "sh", ".ps1" or ".psm1" => "ps",
            ".json" => "json", ".xml" or ".xaml" => "xml", ".html" or ".htm" => "html", ".css" => "css",
            ".java" or ".kt" => "java", ".c" or ".h" or ".cpp" or ".hpp" or ".cc" => "cpp", ".go" => "go",
            ".rs" => "rs", ".sql" => "sql", ".yml" or ".yaml" => "yaml", ".toml" or ".ini" or ".cfg" => "ini",
            ".md" or ".markdown" => "md", ".dockerfile" => "sh", _ => Path.GetFileName(path).Equals("Dockerfile", StringComparison.OrdinalIgnoreCase) ? "sh" : "text"
        };
    }

    static readonly Dictionary<string, HashSet<string>> Keywords = new()
    {
        ["cs"] = new(["using", "namespace", "class", "struct", "record", "interface", "enum", "public", "private", "protected", "internal", "static", "readonly", "const", "void", "int", "long", "string", "bool", "double", "float", "var", "new", "return", "if", "else", "for", "foreach", "while", "switch", "case", "break", "continue", "try", "catch", "finally", "throw", "async", "await", "true", "false", "null", "this", "base", "override", "virtual", "sealed", "partial", "in", "is", "as", "out", "ref", "get", "set", "init", "event", "delegate", "Task", "List"]),
        ["js"] = new(["const", "let", "var", "function", "return", "if", "else", "for", "while", "class", "new", "import", "export", "from", "async", "await", "try", "catch", "finally", "throw", "true", "false", "null", "undefined", "this", "typeof", "instanceof", "in", "of", "switch", "case", "break", "continue", "default", "extends", "static", "get", "set"]),
        ["ts"] = new(["const", "let", "var", "function", "return", "if", "else", "for", "while", "class", "new", "import", "export", "from", "async", "await", "try", "catch", "finally", "throw", "true", "false", "null", "undefined", "this", "typeof", "interface", "type", "enum", "implements", "extends", "public", "private", "protected", "readonly", "as", "switch", "case", "break", "default"]),
        ["py"] = new(["def", "class", "return", "if", "elif", "else", "for", "while", "import", "from", "as", "try", "except", "finally", "raise", "with", "lambda", "True", "False", "None", "and", "or", "not", "in", "is", "pass", "break", "continue", "async", "await", "yield", "global", "nonlocal"]),
        ["sh"] = new(["if", "then", "else", "elif", "fi", "for", "in", "do", "done", "while", "case", "esac", "function", "return", "exit", "export", "local", "readonly", "set", "unset", "source", "echo", "cd", "printf"]),
        ["ps"] = new(["if", "else", "elseif", "foreach", "for", "while", "do", "until", "switch", "function", "param", "return", "try", "catch", "finally", "throw", "break", "continue", "begin", "process", "end", "true", "false", "null", "$true", "$false", "Set-Item", "Get-Item", "Write-Output"]),
        ["java"] = new(["public", "private", "protected", "class", "interface", "enum", "extends", "implements", "static", "final", "void", "int", "long", "double", "boolean", "String", "new", "return", "if", "else", "for", "while", "switch", "case", "break", "try", "catch", "finally", "throw", "this", "super", "import", "package", "true", "false", "null"]),
        ["cpp"] = new(["#include", "#define", "int", "long", "double", "float", "char", "void", "bool", "struct", "class", "public", "private", "protected", "static", "const", "return", "if", "else", "for", "while", "switch", "case", "break", "continue", "new", "delete", "true", "false", "nullptr", "namespace", "using", "template", "typename", "auto"]),
        ["go"] = new(["package", "import", "func", "var", "const", "type", "struct", "interface", "map", "chan", "go", "defer", "return", "if", "else", "for", "range", "switch", "case", "default", "break", "continue", "true", "false", "nil", "string", "int", "error"]),
        ["rs"] = new(["fn", "let", "mut", "const", "static", "struct", "enum", "impl", "trait", "pub", "use", "mod", "crate", "self", "Self", "return", "if", "else", "match", "for", "while", "loop", "break", "continue", "true", "false", "None", "Some", "Ok", "Err", "async", "await", "move", "ref", "type", "where"]),
        ["sql"] = new(["SELECT", "FROM", "WHERE", "INSERT", "INTO", "VALUES", "UPDATE", "SET", "DELETE", "CREATE", "TABLE", "ALTER", "DROP", "JOIN", "LEFT", "RIGHT", "INNER", "OUTER", "ON", "GROUP", "BY", "ORDER", "LIMIT", "AND", "OR", "NOT", "NULL", "AS", "DISTINCT", "HAVING", "UNION"]),
        ["json"] = new(["true", "false", "null"]),
        ["yaml"] = new(["true", "false", "null", "yes", "no", "on", "off"]),
        ["ini"] = new(["true", "false", "yes", "no", "on", "off"]),
        ["xml"] = new(["true", "false", "null"]), ["html"] = new(["true", "false", "null"]), ["css"] = new(["true", "false"]),
        ["md"] = new(["true", "false"]), ["text"] = new(["true", "false", "null"])
    };

    void RebuildDocument(int? preferredCaret = null)
    {
        int caretIndex = caretRestore >= 0 ? caretRestore : Math.Clamp(preferredCaret ?? 0, 0, plainText.Length);
        try
        {
            var startText = new TextRange(editor.Document.ContentStart, editor.CaretPosition).Text.Replace("\r\n", "\n");
            if (preferredCaret is null && !suppress) caretIndex = Math.Clamp(startText.Length, 0, plainText.Length);
        }
        catch { }
        bool previousSuppress = suppress;
        suppress = true;
        try
        {
            editor.Document.Blocks.Clear();
            var para = new Paragraph { Margin = new Thickness(0), LineHeight = 18 };
            var keywords = Keywords.GetValueOrDefault(language) ?? Keywords["text"];
            string[] lines = plainText.Split('\n');
            for (int lineIndex = 0; lineIndex < lines.Length; lineIndex++)
            {
                TokenizeLine(para, lines[lineIndex], language, keywords);
                if (lineIndex < lines.Length - 1) para.Inlines.Add(new LineBreak());
            }
            if (para.Inlines.Count == 0) para.Inlines.Add(new Run(""));
            editor.Document.Blocks.Add(para);
            gutter.Text = string.Join("\n", Enumerable.Range(1, Math.Max(1, lines.Length)));
            gutterShift.Y = -(FindChild<ScrollViewer>(editor)?.VerticalOffset ?? 0);
            if (IsLoaded)
            {
                editor.CaretPosition = DocumentPosition(caretIndex);
            }
            languageText.Text = language == "text" ? "TEXT" : language.ToUpperInvariant();
        }
        finally { suppress = previousSuppress; }
    }

    TextPointer DocumentPosition(int charIndex)
    {
        if (charIndex <= 0) return editor.Document.ContentStart;
        try
        {
            var pointer = editor.Document.ContentStart;
            int remaining = charIndex;
            while (remaining > 0 && pointer is not null)
            {
                if (pointer.GetPointerContext(LogicalDirection.Forward) == TextPointerContext.Text)
                {
                    int run = pointer.GetTextRunLength(LogicalDirection.Forward);
                    if (remaining <= run) return pointer.GetPositionAtOffset(remaining, LogicalDirection.Forward) ?? pointer;
                    remaining -= run;
                    pointer = pointer.GetPositionAtOffset(run, LogicalDirection.Forward);
                }
                else
                {
                    var next = pointer.GetNextContextPosition(LogicalDirection.Forward);
                    if (next is null) break;
                    if (pointer.GetPointerContext(LogicalDirection.Forward) == TextPointerContext.ElementEnd) remaining = Math.Max(0, remaining - 1);
                    pointer = next;
                }
            }
            return pointer ?? editor.Document.ContentEnd;
        }
        catch { return editor.Document.ContentEnd; }
    }

    void TokenizeLine(Paragraph paragraph, string line, string lang, HashSet<string> keywords)
    {
        var normal = (Brush)Application.Current.FindResource("Brush.Text");
        var commentBrush = new SolidColorBrush(Color.FromRgb(104, 132, 122));
        var stringBrush = new SolidColorBrush(Color.FromRgb(246, 190, 120));
        var keywordBrush = new SolidColorBrush(Color.FromRgb(76, 226, 173));
        var numberBrush = new SolidColorBrush(Color.FromRgb(125, 179, 255));
        var typeBrush = new SolidColorBrush(Color.FromRgb(160, 200, 255));
        var punctuation = new SolidColorBrush(Color.FromRgb(143, 160, 154));
        int i = 0;
        while (i < line.Length)
        {
            char c = line[i];
            string trimmed = line[i..];
            if (lang is not ("json" or "text") && (
                trimmed.StartsWith("//") || (c == '#' && lang is "py" or "sh" or "ps" or "yaml" or "ini") || (c == '#' && lang == "cpp" && line[..i].Trim().Length == 0) ||
                (c == '-' && trimmed.StartsWith("--") && lang == "sql")))
            {
                paragraph.Inlines.Add(new Run(trimmed) { Foreground = commentBrush });
                break;
            }
            if (c == '"' || c == '\'' || (c == '`' && lang is "js" or "ts" or "go"))
            {
                char quote = c;
                int j = i + 1;
                while (j < line.Length && line[j] != quote)
                {
                    if (line[j] == '\\') j++;
                    j++;
                }
                if (j < line.Length) j++;
                paragraph.Inlines.Add(new Run(line[i..Math.Min(j, line.Length)]) { Foreground = stringBrush });
                i = j;
                continue;
            }
            if (char.IsDigit(c))
            {
                int j = i + 1;
                while (j < line.Length && (char.IsLetterOrDigit(line[j]) || line[j] == '.' || line[j] == '_')) j++;
                paragraph.Inlines.Add(new Run(line[i..j]) { Foreground = numberBrush });
                i = j;
                continue;
            }
            if (char.IsLetter(c) || c == '_' || c == '$' || c == '#')
            {
                int j = i + 1;
                while (j < line.Length && (char.IsLetterOrDigit(line[j]) || line[j] == '_' || line[j] == '-' || line[j] == '$')) j++;
                string word = line[i..j];
                bool followedByParen = j < line.Length && line[j] == '(';
                Brush brush = keywords.Contains(word)
                    ? keywordBrush
                    : (char.IsUpper(word[0]) && word.Length > 1) || followedByParen ? typeBrush : normal;
                paragraph.Inlines.Add(new Run(word) { Foreground = brush });
                i = j;
                continue;
            }
            if (char.IsWhiteSpace(c))
            {
                int j = i + 1;
                while (j < line.Length && char.IsWhiteSpace(line[j])) j++;
                paragraph.Inlines.Add(new Run(line[i..j]) { Foreground = normal });
                i = j;
                continue;
            }
            paragraph.Inlines.Add(new Run(c.ToString()) { Foreground = punctuation });
            i++;
        }
    }

    void Editor_TextChanged(object sender, TextChangedEventArgs e)
    {
        if (suppress) return;
        plainText = new TextRange(editor.Document.ContentStart, editor.Document.ContentEnd).Text.Replace("\r\n", "\n");
        // Rebuild only the gutter/status while typing; rebuilding the FlowDocument in-place would move the caret.
        gutter.Text = string.Join("\n", Enumerable.Range(1, Math.Max(1, plainText.Count(c => c == '\n') + 1)));
        try
        {
            var prefix = new TextRange(editor.Document.ContentStart, editor.CaretPosition).Text.Replace("\r\n", "\n");
            caretRestore = prefix.Length;
        }
        catch { caretRestore = -1; }
        UpdateStatus();
    }

    void UpdateStatus()
    {
        int lines = plainText.Count(c => c == '\n') + 1;
        statusText.Text = (IsEditable ? T("Редактирование", "Editing") : T("Только чтение", "Read-only")) +
            "  ·  " + lines + T(" строк", " lines") + "  ·  " + Encoding.UTF8.GetByteCount(plainText) + T(" байт", " bytes") +
            (IsDirty ? "  ·  " + T("не сохранено", "unsaved") : "  ·  " + T("сохранено", "saved"));
        statusText.ToolTip = statusText.Text;
        saveButton.IsEnabled = IsEditable && IsDirty && SaveRequested is not null;
    }

    void UpdateSearchCount()
    {
        string query = searchBox.Text;
        if (string.IsNullOrEmpty(query)) { searchCount.Text = "0 / 0"; return; }
        int count = 0, pos = 0;
        while ((pos = plainText.IndexOf(query, pos, StringComparison.OrdinalIgnoreCase)) >= 0) { count++; pos += Math.Max(1, query.Length); }
        searchCount.Text = (currentMatch >= 0 ? currentMatch + 1 : 0) + " / " + count;
    }

    void FindNext(int direction)
    {
        string query = searchBox.Text;
        if (string.IsNullOrEmpty(query)) return;
        int start = direction > 0 ? plainText.IndexOf(query, Math.Min(plainText.Length, Math.Max(0, caretRestore)), StringComparison.OrdinalIgnoreCase)
            : plainText.LastIndexOf(query, Math.Min(plainText.Length - 1, Math.Max(0, caretRestore - 1)), StringComparison.OrdinalIgnoreCase);
        if (start < 0 && direction > 0) start = plainText.IndexOf(query, StringComparison.OrdinalIgnoreCase);
        if (start < 0 && direction < 0) start = plainText.LastIndexOf(query, StringComparison.OrdinalIgnoreCase);
        if (start < 0) { searchCount.Text = T("Нет совпадений", "No matches"); return; }
        caretRestore = start + query.Length;
        var from = DocumentPosition(start);
        var to = DocumentPosition(start + query.Length);
        editor.Selection.Select(from, to);
        editor.Focus();
        currentMatch = Math.Max(0, currentMatch);
        UpdateSearchCount();
    }

    async Task SaveAsync()
    {
        if (!IsEditable || SaveRequested is null) return;
        try
        {
            string text = plainText;
            await SaveRequested(CurrentPath, text);
            baseline = plainText;
            UpdateStatus();
            SaveSucceeded?.Invoke(CurrentPath);
        }
        catch (Exception e) { SaveFailed?.Invoke(T("Ошибка сохранения", "Save failed"), e.Message); }
    }
}
