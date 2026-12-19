using System.Reflection;
using System.Text.Json;
using System.Text.Json.Serialization;

namespace FluxShell.Desktop.Services;

internal sealed class LocalizedText
{
    public string Ru { get; set; } = "";
    public string En { get; set; } = "";
    internal string For(bool russian) => russian ? Ru : En;
}

internal sealed class HelpArticle
{
    public string Id { get; set; } = "";
    public string Category { get; set; } = "";
    public List<string> Keys { get; set; } = [];
    public LocalizedText Title { get; set; } = new();
    public LocalizedText Summary { get; set; } = new();
    public LocalizedText Body { get; set; } = new();
    public List<string> Related { get; set; } = [];
}

internal sealed class HelpCategory
{
    public string Id { get; set; } = "";
    public LocalizedText Title { get; set; } = new();
}

internal sealed class HelpWizardStep
{
    public LocalizedText Title { get; set; } = new();
    public LocalizedText Text { get; set; } = new();
    public string? HelpId { get; set; }
}

internal sealed class HelpWizard
{
    public string Id { get; set; } = "";
    public LocalizedText Title { get; set; } = new();
    public string HelpId { get; set; } = "";
    public List<HelpWizardStep> Steps { get; set; } = [];
}

/// <summary>Single local help source shared with Android (docs/help/help.json -> embedded resource Assets/help/help.json). Works offline.</summary>
internal static class HelpCatalog
{
    sealed class HelpData
    {
        public int Version { get; set; } = 1;
        public List<HelpCategory> Categories { get; set; } = [];
        public List<HelpArticle> Articles { get; set; } = [];
        public List<HelpWizard> Wizards { get; set; } = [];
    }

    static readonly Lazy<HelpData> Data = new(Load);
    static readonly JsonSerializerOptions Json = new() { PropertyNameCaseInsensitive = true, ReadCommentHandling = JsonCommentHandling.Skip, AllowTrailingCommas = true };

    static HelpData Load()
    {
        try
        {
            var asm = typeof(HelpCatalog).Assembly;
            string? name = asm.GetManifestResourceNames().FirstOrDefault(n => n.EndsWith("help.json", StringComparison.OrdinalIgnoreCase));
            if (name is null) return new HelpData();
            using var stream = asm.GetManifestResourceStream(name)!;
            return JsonSerializer.Deserialize<HelpData>(stream, Json) ?? new HelpData();
        }
        catch { return new HelpData(); }
    }

    internal static IReadOnlyList<HelpCategory> Categories => Data.Value.Categories;
    internal static IReadOnlyList<HelpArticle> Articles => Data.Value.Articles;
    internal static IReadOnlyList<HelpWizard> Wizards => Data.Value.Wizards;

    internal static HelpArticle? Find(string? id) => string.IsNullOrEmpty(id) ? null : Data.Value.Articles.FirstOrDefault(a => string.Equals(a.Id, id, StringComparison.OrdinalIgnoreCase));

    internal static string ArticleIdForPage(int page) => page switch
    {
        1 => "terminal", 2 => "ssh-profiles", 3 => "files", 4 => "monitoring", 5 => "ai-common", 6 => "sync-lan", 7 => "sync-manage", 8 => "remote-windows", 9 => "settings-appearance", 100 => "ssh-profiles", _ => "quickstart"
    };

    internal static HelpArticle? ForPage(int page) => Find(ArticleIdForPage(page)) ?? Find("quickstart");

    internal static bool Matches(HelpArticle a, string query, bool russian)
    {
        string q = query.Trim();
        if (q.Length == 0) return true;
        return a.Title.For(russian).Contains(q, StringComparison.OrdinalIgnoreCase) || a.Summary.For(russian).Contains(q, StringComparison.OrdinalIgnoreCase)
            || a.Body.For(russian).Contains(q, StringComparison.OrdinalIgnoreCase) || a.Id.Contains(q, StringComparison.OrdinalIgnoreCase)
            || a.Keys.Any(k => k.Contains(q, StringComparison.OrdinalIgnoreCase));
    }

    internal static List<HelpArticle> Search(string query, bool russian) => Data.Value.Articles.Where(a => Matches(a, query, russian)).ToList();

    internal static string CategoryTitle(string id, bool russian) => Data.Value.Categories.FirstOrDefault(c => c.Id == id)?.Title.For(russian) ?? id;

    /// <summary>Resolves an article for a free-form screen title or key (used by Android-style automatic help buttons).</summary>
    internal static HelpArticle? ForTitle(string? title)
    {
        if (string.IsNullOrWhiteSpace(title)) return Find("quickstart");
        string t = title.Trim();
        return Data.Value.Articles.FirstOrDefault(a => string.Equals(a.Title.Ru, t, StringComparison.OrdinalIgnoreCase) || string.Equals(a.Title.En, t, StringComparison.OrdinalIgnoreCase))
            ?? Data.Value.Articles.FirstOrDefault(a => a.Keys.Any(k => t.Contains(k, StringComparison.OrdinalIgnoreCase) || k.Contains(t, StringComparison.OrdinalIgnoreCase)))
            ?? Find("quickstart");
    }
}
