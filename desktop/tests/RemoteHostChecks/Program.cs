using System.IO;
using System.Windows.Threading;
using FluxShell.Desktop;
using FluxShell.Desktop.Services;

namespace FluxShell.RemoteChecks;

/// <summary>
/// Isolated integration host for FluxShell Remote (no MainWindow, no UI automation): runs the REAL RemoteHostService
/// (LAN TLS listener on an ephemeral port, E2EE envelopes, confirmation logic, GDI capture, ConPTY terminal, files,
/// clipboard, monitoring) behind a test shell. The peer is the Java harness that speaks the Android client protocol.
/// FakeShell.Confirm denies the first request and allows the second, proving that confirmation is always required.
/// </summary>
internal sealed class FakeShell : IRemoteHostShell
{
    public DesktopState State { get; } = new() { DeviceName = "RemoteHostQA", RemoteEnabled = true, Russian = true };
    public Dispatcher Dispatcher { get; }
    public string AppVersion => "0.1.0-alpha.8.2-test";
    public int ConfirmCalls;
    public int SaveCalls;
    public readonly List<string> Notices = [];
    public FakeShell(Dispatcher dispatcher) { Dispatcher = dispatcher; }
    public void SaveState() => Interlocked.Increment(ref SaveCalls);
    public string T(string ru, string en) => ru;
    public void Notify(string title, string message) { lock (Notices) Notices.Add(title + ": " + message); }
    public bool Confirm(string title, string message, string confirmLabel) => Interlocked.Increment(ref ConfirmCalls) > 1;
}

internal static class Program
{
    [STAThread]
    static int Main(string[] args)
    {
        string workDir = args.Length > 0 ? args[0] : Path.Combine(Path.GetTempPath(), "flux-remote-it");
        string androidInfo = args.Length > 1 ? args[1] : "";
        string desktopInfo = args.Length > 2 ? args[2] : "";
        var info = new Dictionary<string, string>();
        foreach (var line in File.ReadAllLines(androidInfo)) { int sp = line.IndexOf(' '); if (sp > 0) info[line[..sp]] = line[(sp + 1)..].Trim(); }
        string stateDir = Path.Combine(Path.GetTempPath(), "flux-remote-host-" + Guid.NewGuid().ToString("N"));
        Directory.CreateDirectory(stateDir);
        var dispatcher = Dispatcher.CurrentDispatcher;
        var shell = new FakeShell(dispatcher);
        string javaDeviceId = info["DEVICE"];
        long now = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        shell.State.SyncDevices.Add(new SyncDevice(javaDeviceId, "AndroidRemoteHarness", "", "127.0.0.1", 0, now, now, false, info["SIGN"], info["KEX"], 2, "android", "harness", info["FP"],
            "127.0.0.1", 47823, ["screen", "input", "terminal", "files-read", "files-write", "clipboard", "programs", "power", "monitoring"], now, "", true, 47824));
        // The 3rd argument is the Desktop test identity pipe file: deviceId|signPkcs8|signSpki|kexPkcs8|kexSpki (test-only keys).
        string[] dp = File.ReadAllText(desktopInfo).Trim().Split('|');
        using var identity = V2Identity.FromPrivateKeys(dp[0], Convert.FromBase64String(dp[1]), Convert.FromBase64String(dp[3]));
        var replay = V2ReplayGuard.Load(stateDir);
        var sequences = V2SequenceStore.Load(stateDir);
        V2Engine engine = null!;
        engine = new V2Engine(identity, replay, sequences, "RemoteHostQA", "windows", "test", 0,
            id => shell.State.SyncDevices.FirstOrDefault(d => d.Id == id), d => { }, (d, doc) => new MergeFeedback(), (d, doc) => new MergeFeedback());
        var cert = LanV2.LoadOrCreateCertificate(identity, stateDir);
        var host = new RemoteHostService(shell, identity, replay, engine, cert, id => shell.State.SyncDevices.FirstOrDefault(d => d.Id == id), 0);
        engine.RemoteLanPort = host.Port;
        Console.WriteLine($"HOST_READY {host.Port}");
        Console.Out.Flush();
        // completion watcher: session must be denied once and then completed/ended through the harness disconnect
        string lastDiag = "";
        var watcher = new System.Threading.Timer(_ =>
        {
            var top = RemoteDiagnostics.Recent(1).FirstOrDefault() ?? "";
            if (top.Length > 0 && top != lastDiag) { lastDiag = top; Console.WriteLine("HOST_LOG " + top); Console.Out.Flush(); }
            bool ended;
            lock (shell.State.RemoteHistory) ended = shell.State.RemoteHistory.Any(h => h.Direction == "incoming" && h.Result.StartsWith("ended"));
            if (ended) dispatcher.BeginInvokeShutdown(DispatcherPriority.Background);
        }, null, 1000, 250);
        var timeout = new System.Threading.Timer(_ => dispatcher.BeginInvokeShutdown(DispatcherPriority.Background), null, 70000, Timeout.Infinite);
        Dispatcher.Run();
        watcher.Dispose(); timeout.Dispose();
        var failures = new List<string>();
        if (shell.ConfirmCalls != 2) failures.Add("confirm_calls=" + shell.ConfirmCalls + " (expected 2: one denied, one allowed)");
        lock (shell.State.RemoteHistory)
        {
            if (!shell.State.RemoteHistory.Any(h => h.Direction == "incoming" && h.Result == "denied" && h.DeviceName == "AndroidRemoteHarness")) failures.Add("missing denied history entry");
            var ended = shell.State.RemoteHistory.FirstOrDefault(h => h.Direction == "incoming" && h.Result.StartsWith("ended"));
            if (ended is null) failures.Add("session did not end (history=" + string.Join("|", shell.State.RemoteHistory.Select(h => h.Result)) + ")");
            else if (ended.Capabilities.Length == 0) failures.Add("session ended without granted capabilities");
        }
        string file = Path.Combine(workDir, "hello.txt");
        if (!File.Exists(file) || File.ReadAllText(file) != "hello-from-android-harness") failures.Add("uploaded file missing or wrong content");
        var diag = RemoteDiagnostics.Recent(30);
        if (!diag.Any(d => d.Contains("Запрос сеанса Remote")) || !diag.Any(d => d.Contains("отклонён пользователем")) || !diag.Any(d => d.Contains("Сеанс с «AndroidRemoteHarness» завершён"))) failures.Add("diagnostics missing expected events (" + diag.Count + " lines)");
        if (!diag.Any(d => d.Contains("разрешён"))) failures.Add("diagnostics missing allow event");
        Console.WriteLine("HOST_DIAG " + string.Join(" || ", diag.Take(8)));
        if (failures.Count == 0) { Console.WriteLine($"HOST_RESULT PASS confirmCalls={shell.ConfirmCalls} history={shell.State.RemoteHistory.Count} diag={diag.Count}"); return 0; }
        Console.WriteLine("HOST_RESULT FAIL " + string.Join("; ", failures)); return 1;
    }
}
