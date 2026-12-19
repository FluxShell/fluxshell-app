using System.Diagnostics;
using System.IO;
using System.Text;

namespace FluxShell.Desktop.Services;

internal sealed record SshResult(int ExitCode, string Output, string Error, TimeSpan Duration);

internal static class SshRunner
{
    internal static async Task<SshResult> RunAsync(
        Profile profile,
        DesktopState state,
        string remoteCommand,
        string? knownHostsPath = null,
        int timeoutMs = 15000,
        int maxOutputBytes = 1_500_000,
        string? stdin = null,
        CancellationToken ct = default)
    {
        if (timeoutMs is < 500 or > 120000) throw new ArgumentOutOfRangeException(nameof(timeoutMs));
        string knownHosts = knownHostsPath ?? "";
        var launch = SshCommand.BuildLaunch(profile, state, interactive: false, remoteCommand: remoteCommand,
            knownHostsPath: string.IsNullOrEmpty(knownHosts) ? null : knownHosts);
        try
        {
            var psi = new ProcessStartInfo(SshCommand.SshExe)
            {
                UseShellExecute = false,
                RedirectStandardInput = true,
                RedirectStandardOutput = true,
                RedirectStandardError = true,
                CreateNoWindow = true
            };
            launch.Apply(psi);
            var sw = Stopwatch.StartNew();
            using var proc = Process.Start(psi) ?? throw new IOException("Cannot start OpenSSH client");
            using var timeout = CancellationTokenSource.CreateLinkedTokenSource(ct);
            timeout.CancelAfter(timeoutMs);
            var stdout = new MemoryStream();
            var stderr = new MemoryStream();
            bool tooLarge = false;
            async Task Pump(Stream source, MemoryStream target, int limit, bool trackError)
            {
                byte[] buffer = new byte[8192];
                try
                {
                    while (true)
                    {
                        int n = await source.ReadAsync(buffer.AsMemory(), timeout.Token);
                        if (n <= 0) break;
                        if (target.Length + n <= limit) target.Write(buffer, 0, n);
                        else if (!trackError) { tooLarge = true; timeout.Cancel(); break; }
                        else
                        {
                            // Keep only the tail of stderr for diagnostics.
                            target.Write(buffer, 0, n);
                            if (target.Length > 8192)
                            {
                                byte[] keep = target.ToArray()[^8192..];
                                target.SetLength(0);
                                target.Write(keep);
                            }
                        }
                    }
                }
                catch (OperationCanceledException) { }
            }
            var outTask = Pump(proc.StandardOutput.BaseStream, stdout, maxOutputBytes, false);
            var errTask = Pump(proc.StandardError.BaseStream, stderr, 8192, true);
            if (stdin is not null)
            {
                try { await proc.StandardInput.WriteAsync(stdin); proc.StandardInput.Close(); } catch { }
            }
            else { try { proc.StandardInput.Close(); } catch { } }
            try
            {
                await proc.WaitForExitAsync(timeout.Token);
            }
            catch (OperationCanceledException)
            {
                try { if (!proc.HasExited) proc.Kill(true); } catch { }
                await Task.WhenAll(outTask.ContinueWith(_ => { }), errTask.ContinueWith(_ => { }));
                if (ct.IsCancellationRequested) throw new OperationCanceledException("SSH request cancelled", ct);
                if (tooLarge) throw new IOException("Remote output limit exceeded / Превышен лимит вывода");
                throw new TimeoutException("SSH request timed out / Превышено время ожидания SSH");
            }
            await Task.WhenAll(outTask, errTask);
            string output = Encoding.UTF8.GetString(stdout.ToArray());
            string error = Encoding.UTF8.GetString(stderr.ToArray()).Trim();
            if (tooLarge) throw new IOException("Remote output limit exceeded / Превышен лимит вывода");
            return new SshResult(proc.ExitCode, output, error, sw.Elapsed);
        }
        finally { launch.Cleanup(); }
    }
}
