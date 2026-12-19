using FluxShell.Desktop;
using FluxShell.Desktop.Services;
using System.Text.Json;

internal partial class Program
{
    // Cross-platform pairing harness: the C# side runs the real V2Engine/LAN TLS stack; the Java side (JVM harness) runs FluxE2ee/FluxSyncTls the same way Android does.
    static async Task RunPairResponder(string[] args)
    {
        int port = int.Parse(args[1]); int delayMs = args.Length > 2 ? int.Parse(args[2]) : 0;
        string dir = Path.Combine(Path.GetTempPath(), "flux-pair-harness-" + Guid.NewGuid().ToString("N")); Directory.CreateDirectory(dir);
        using var identity = V2Identity.Create(dir, V2Crypto.NewDeviceId());
        var trusted = new List<SyncDevice>(); var paired = new TaskCompletionSource<SyncDevice>(TaskCreationOptions.RunContinuationsAsynchronously);
        V2Engine engine = null!;
        engine = new V2Engine(identity, V2ReplayGuard.Load(dir), V2SequenceStore.Load(dir), "WinHarnessResponder", "windows", "pair-harness", 0,
            id => { lock (trusted) return trusted.FirstOrDefault(d => d.Id == id); },
            d => { lock (trusted) { trusted.RemoveAll(x => x.Id == d.Id); trusted.Add(d); } paired.TrySetResult(d); },
            (d, doc) => new MergeFeedback(), (d, doc) => new MergeFeedback());
        using var listener = new LanV2Listener(LanV2.LoadOrCreateCertificate(identity, dir), port, (json, host) => engine.HandleRequest(json, host));
        engine.UpdateLanPort(listener.Port);
        string code = engine.CurrentPairingCode;
        Console.WriteLine($"READY {listener.Port} {code} {identity.Fingerprint} {identity.DeviceId}"); Console.Out.Flush();
        var approved = new HashSet<string>();
        _ = Task.Run(async () =>
        {
            while (!paired.Task.IsCompleted)
            {
                foreach (var p in engine.PendingPairings().Where(p => !p.Confirmed && approved.Add(p.DeviceId)))
                {
                    if (delayMs > 0) await Task.Delay(delayMs);
                    engine.ApprovePending(p.DeviceId, true);
                }
                await Task.Delay(60);
            }
        });
        if (await Task.WhenAny(paired.Task, Task.Delay(60000)) != paired.Task) throw new TimeoutException("pairing timeout");
        var dev = await paired.Task;
        Console.WriteLine($"PAIRED {dev.Id} {dev.Name}"); Console.Out.Flush();
        await Task.Delay(200);
    }

    static async Task RunPairInitiator(string[] args)
    {
        string host = args[1]; int port = int.Parse(args[2]); string code = args[3]; string fingerprint = args.Length > 4 ? args[4] : "";
        int waitSeconds = args.Length > 5 ? int.Parse(args[5]) : 20;
        string dir = Path.Combine(Path.GetTempPath(), "flux-pair-harness-" + Guid.NewGuid().ToString("N")); Directory.CreateDirectory(dir);
        using var identity = V2Identity.Create(dir, V2Crypto.NewDeviceId());
        var engine = new V2Engine(identity, V2ReplayGuard.Load(dir), V2SequenceStore.Load(dir), "WinHarnessInitiator", "windows", "pair-harness", 0,
            id => null, d => { }, (d, doc) => new MergeFeedback(), (d, doc) => new MergeFeedback());
        var attempt = await engine.BeginPairAsync(host, port, code, fingerprint, CancellationToken.None);
        Console.WriteLine($"SAS {attempt.Sas} {attempt.PairId} {attempt.ResponderId} {attempt.ResponderName}"); Console.Out.Flush();
        var dev = await engine.FinishPairAsync(attempt, CancellationToken.None, TimeSpan.FromSeconds(waitSeconds));
        Console.WriteLine($"PAIRED {dev.Id} {dev.Name}"); Console.Out.Flush();
    }
}
