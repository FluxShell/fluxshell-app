namespace FluxShell.Desktop.Services;

/// <summary>In-memory ring buffer of FluxShell Remote diagnostic events. Never stores payloads, keys, clipboard or file contents.</summary>
internal static class RemoteDiagnostics
{
    static readonly object Gate = new();
    static readonly LinkedList<string> Lines = new();
    const int MaxLines = 120;

    internal static void Add(string message)
    {
        try
        {
            string clean = new string((message ?? "").Where(c => !char.IsControl(c)).ToArray());
            if (clean.Length > 240) clean = clean[..240];
            lock (Gate)
            {
                Lines.AddFirst($"{DateTime.Now:HH:mm:ss} · {clean}");
                while (Lines.Count > MaxLines) Lines.RemoveLast();
            }
        }
        catch { /* diagnostics must never break a session */ }
    }

    internal static List<string> Recent(int count)
    {
        lock (Gate) return Lines.Take(Math.Max(0, count)).ToList();
    }
}
