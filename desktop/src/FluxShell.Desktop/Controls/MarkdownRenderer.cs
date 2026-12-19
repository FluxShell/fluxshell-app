using System.Text;
using System.Text.RegularExpressions;
using System.Windows;
using System.Windows.Documents;
using System.Windows.Media;

namespace FluxShell.Desktop.Controls;

internal static class MarkdownRenderer
{
    static readonly Brush Text = new SolidColorBrush(Color.FromRgb(0xE9, 0xF0, 0xED));
    static readonly Brush Muted = new SolidColorBrush(Color.FromRgb(0x98, 0xA6, 0xA1));
    static readonly Brush Emerald = new SolidColorBrush(Color.FromRgb(0x34, 0xD9, 0xA0));
    static readonly Brush CodeBg = new SolidColorBrush(Color.FromRgb(0x0C, 0x10, 0x12));
    static readonly Brush CodeBorder = new SolidColorBrush(Color.FromRgb(0x23, 0x2B, 0x2F));
    static readonly Brush StringBrush = new SolidColorBrush(Color.FromRgb(0xF6, 0xBE, 0x78));
    static readonly Brush CommentBrush = new SolidColorBrush(Color.FromRgb(0x68, 0x84, 0x7A));
    static readonly Brush KeywordBrush = new SolidColorBrush(Color.FromRgb(0x4C, 0xE2, 0xAD));
    static readonly Brush NumberBrush = new SolidColorBrush(Color.FromRgb(0x7D, 0xB3, 0xFF));
    static readonly FontFamily Mono = new("Cascadia Mono, Consolas, Courier New");
    static readonly HashSet<string> Keywords = new(StringComparer.Ordinal)
    {
        "using","namespace","class","struct","record","public","private","protected","static","void","int","long","string","bool","double","var","new","return","if","else","for","foreach","while","switch","case","break","try","catch","finally","throw","async","await","true","false","null","const","let","function","import","export","from","def","elif","func","package","fn","let","mut","impl","pub","SELECT","FROM","WHERE","INSERT","UPDATE","DELETE","CREATE","TABLE","echo","printf","sudo","cd","ls","cat"
    };

    internal static FlowDocument Render(string markdown)
    {
        var doc = new FlowDocument
        {
            PagePadding = new Thickness(0),
            FontFamily = new FontFamily("Segoe UI Variable Text, Segoe UI"),
            FontSize = 12.5,
            Foreground = Text,
            LineHeight = 19,
            Background = Brushes.Transparent
        };
        string[] lines = (markdown ?? "").Replace("\r\n", "\n").Replace('\r', '\n').Split('\n');
        var paragraphBuffer = new List<string>();
        void FlushParagraph()
        {
            if (paragraphBuffer.Count == 0) return;
            var p = new Paragraph { Margin = new Thickness(0, 2, 0, 7), LineHeight = 19 };
            for (int i = 0; i < paragraphBuffer.Count; i++)
            {
                if (i > 0) p.Inlines.Add(new LineBreak());
                AddInline(p, paragraphBuffer[i]);
            }
            doc.Blocks.Add(p);
            paragraphBuffer.Clear();
        }
        int index = 0;
        while (index < lines.Length)
        {
            string line = lines[index];
            string trimmed = line.TrimStart();
            if (trimmed.StartsWith("```"))
            {
                FlushParagraph();
                string lang = trimmed[3..].Trim();
                var codeLines = new List<string>();
                index++;
                while (index < lines.Length && !lines[index].TrimStart().StartsWith("```"))
                {
                    codeLines.Add(lines[index]);
                    index++;
                }
                doc.Blocks.Add(RenderCodeBlock(lang, codeLines));
                index++;
                continue;
            }
            if (trimmed.StartsWith("#"))
            {
                FlushParagraph();
                int level = 0;
                while (level < trimmed.Length && trimmed[level] == '#') level++;
                string heading = trimmed[level..].Trim();
                var p = new Paragraph
                {
                    Margin = new Thickness(0, level <= 2 ? 10 : 6, 0, 5),
                    FontSize = level == 1 ? 17 : level == 2 ? 15 : 13.5,
                    FontWeight = FontWeights.SemiBold,
                    Foreground = level <= 2 ? Emerald : Text
                };
                AddInline(p, heading);
                doc.Blocks.Add(p);
                index++;
                continue;
            }
            if (trimmed.StartsWith("- ") || trimmed.StartsWith("* ") || Regex.IsMatch(trimmed, @"^\d+\.\s"))
            {
                FlushParagraph();
                string prefix = trimmed.StartsWith("- ") || trimmed.StartsWith("* ") ? "•  " : Regex.Match(trimmed, @"^\d+\.").Value + "  ";
                string content = trimmed.StartsWith("- ") || trimmed.StartsWith("* ") ? trimmed[2..] : trimmed[(prefix.Length - 2)..].TrimStart();
                var p = new Paragraph { Margin = new Thickness(14, 1, 0, 3), LineHeight = 19 };
                p.Inlines.Add(new Run(prefix) { Foreground = Emerald });
                AddInline(p, content);
                doc.Blocks.Add(p);
                index++;
                continue;
            }
            if (trimmed.Length == 0)
            {
                FlushParagraph();
                index++;
                continue;
            }
            paragraphBuffer.Add(line);
            index++;
        }
        FlushParagraph();
        if (doc.Blocks.Count == 0) doc.Blocks.Add(new Paragraph(new Run("")));
        return doc;
    }

    static Paragraph RenderCodeBlock(string lang, List<string> lines)
    {
        var p = new Paragraph
        {
            Margin = new Thickness(0, 3, 0, 8),
            Padding = new Thickness(10, 8, 10, 8),
            Background = CodeBg,
            BorderBrush = CodeBorder,
            BorderThickness = new Thickness(1),
            FontFamily = Mono,
            FontSize = 11.5,
            LineHeight = 17,
            Foreground = Text
        };
        if (!string.IsNullOrWhiteSpace(lang))
        {
            p.Inlines.Add(new Run(" " + lang.ToUpperInvariant() + " ") { Foreground = Muted, FontSize = 9, FontFamily = new FontFamily("Segoe UI") });
            p.Inlines.Add(new LineBreak());
        }
        string code = string.Join("\n", lines);
        if (code.Length > 20000) code = code[..20000] + "\n…";
        string[] codeLines = code.Split('\n');
        for (int i = 0; i < codeLines.Length; i++)
        {
            HighlightCodeLine(p, codeLines[i]);
            if (i < codeLines.Length - 1) p.Inlines.Add(new LineBreak());
        }
        return p;
    }

    static void HighlightCodeLine(Paragraph p, string line)
    {
        int i = 0;
        while (i < line.Length)
        {
            string rest = line[i..];
            if (rest.StartsWith("//") || rest.StartsWith("#") || rest.StartsWith("--"))
            {
                p.Inlines.Add(new Run(rest) { Foreground = CommentBrush });
                return;
            }
            char c = line[i];
            if (c == '"' || c == '\'')
            {
                int j = i + 1;
                while (j < line.Length && line[j] != c) { if (line[j] == '\\') j++; j++; }
                if (j < line.Length) j++;
                p.Inlines.Add(new Run(line[i..Math.Min(j, line.Length)]) { Foreground = StringBrush });
                i = j;
                continue;
            }
            if (char.IsDigit(c))
            {
                int j = i + 1;
                while (j < line.Length && (char.IsLetterOrDigit(line[j]) || line[j] == '.')) j++;
                p.Inlines.Add(new Run(line[i..j]) { Foreground = NumberBrush });
                i = j;
                continue;
            }
            if (char.IsLetter(c) || c == '_' || c == '$')
            {
                int j = i + 1;
                while (j < line.Length && (char.IsLetterOrDigit(line[j]) || line[j] == '_' || line[j] == '-')) j++;
                string word = line[i..j];
                p.Inlines.Add(new Run(word) { Foreground = Keywords.Contains(word) ? KeywordBrush : Text });
                i = j;
                continue;
            }
            int k = i + 1;
            while (k < line.Length && !char.IsLetterOrDigit(line[k]) && line[k] != '"' && line[k] != '\'' && line[k] != '#' && line[k] != '/') k++;
            p.Inlines.Add(new Run(line[i..k]) { Foreground = Text });
            i = k;
        }
    }

    static void AddInline(Paragraph p, string text)
    {
        int i = 0;
        while (i < text.Length)
        {
            if (text[i] == '`')
            {
                int end = text.IndexOf('`', i + 1);
                if (end > i)
                {
                    var run = new Run(" " + text[(i + 1)..end] + " ")
                    {
                        FontFamily = Mono, FontSize = 11.5, Background = CodeBg, Foreground = StringBrush
                    };
                    p.Inlines.Add(run);
                    i = end + 1;
                    continue;
                }
            }
            if (i + 1 < text.Length && text[i] == '*' && text[i + 1] == '*')
            {
                int end = text.IndexOf("**", i + 2, StringComparison.Ordinal);
                if (end > i)
                {
                    p.Inlines.Add(new Run(text[(i + 2)..end]) { FontWeight = FontWeights.SemiBold, Foreground = Text });
                    i = end + 2;
                    continue;
                }
            }
            if (text[i] == '[')
            {
                int close = text.IndexOf(']', i + 1);
                if (close > i && close + 1 < text.Length && text[close + 1] == '(')
                {
                    int endParen = text.IndexOf(')', close + 2);
                    if (endParen > close)
                    {
                        p.Inlines.Add(new Run(text[(i + 1)..close]) { Foreground = Emerald });
                        i = endParen + 1;
                        continue;
                    }
                }
            }
            int next = i + 1;
            while (next < text.Length && text[next] != '`' && !(text[next] == '*' && next + 1 < text.Length && text[next + 1] == '*') && text[next] != '[') next++;
            p.Inlines.Add(new Run(text[i..next]) { Foreground = Text });
            i = next;
        }
    }
}
