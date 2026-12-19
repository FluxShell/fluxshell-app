using System.Diagnostics;
using System.IO;
using System.Net.Http;
using System.Net.Http.Headers;
using System.Text;
using System.Text.Json;
using System.Text.Json.Nodes;

namespace FluxShell.Desktop.Services;

internal enum AiEventKind { TextDelta, Activity, FileChange, Usage, Status }

internal sealed record AiEvent(AiEventKind Kind, string Text, string? Detail = null, string? Path = null,
    long InputTokens = 0, long OutputTokens = 0, double? CostUsd = null);

internal sealed record AiApprovalRequest(string Method, string Title, string Summary, string? Raw = null);

internal sealed record AiTurnResult(string Outcome, long InputTokens, long OutputTokens, double? CostUsd = null);

internal abstract class AiClient : IAsyncDisposable
{
    public abstract string Provider { get; }
    public virtual string SessionId { get; protected set; } = "";
    public event Action<AiEvent>? EventReceived;
    public Func<AiApprovalRequest, Task<bool>>? ApprovalHandler { get; set; }
    protected void Emit(AiEvent ev) => EventReceived?.Invoke(ev);
    public abstract Task ConnectAsync(string project, bool writeMode, string? resumeSessionId, CancellationToken ct);
    public abstract Task<AiTurnResult> RunTurnAsync(string prompt, CancellationToken ct);
    public abstract Task InterruptAsync(CancellationToken ct);
    public abstract ValueTask DisposeAsync();
}

internal static class AiProcess
{
    static readonly Dictionary<string, string?> WslCache = new(StringComparer.OrdinalIgnoreCase);

    static string? FindOnWindowsPath(string name)
    {
        string path = Environment.GetEnvironmentVariable("PATH") ?? "";
        string[] exts = OperatingSystem.IsWindows() ? ["", ".exe", ".cmd", ".bat"] : [""];
        foreach (string dir in path.Split(Path.PathSeparator, StringSplitOptions.RemoveEmptyEntries))
        {
            foreach (string ext in exts)
            {
                string candidate = Path.Combine(dir, name + ext);
                if (File.Exists(candidate)) return candidate;
            }
        }
        return null;
    }

    static async Task<string?> ProbeWslAsync(string name, CancellationToken ct)
    {
        if (WslCache.TryGetValue(name, out var cached)) return cached;
        string? result = null;
        try
        {
            string wsl = Path.Combine(Environment.SystemDirectory, "wsl.exe");
            if (File.Exists(wsl))
            {
                using var proc = Process.Start(new ProcessStartInfo(wsl)
                {
                    UseShellExecute = false,
                    RedirectStandardOutput = true,
                    RedirectStandardError = true,
                    CreateNoWindow = true,
                    ArgumentList = { "-e", "bash", "-lc", "p=$(command -v " + name + " 2>/dev/null); [ -n \"$p\" ] && [ -x \"$p\" ] && { printf %s \"$p\"; exit 0; }; for c in \"$HOME/.opencode/bin/" + name + "\" \"$HOME/.local/bin/" + name + "\"; do [ -x \"$c\" ] && { printf %s \"$c\"; exit 0; }; done; exit 1" }
                });
                if (proc is not null)
                {
                    using var timeout = CancellationTokenSource.CreateLinkedTokenSource(ct);
                    timeout.CancelAfter(3000);
                    try
                    {
                        string output = (await proc.StandardOutput.ReadToEndAsync(timeout.Token)).Trim();
                        await proc.WaitForExitAsync(timeout.Token);
                        if (proc.ExitCode == 0 && output.StartsWith('/')) result = output;
                    }
                    catch { try { if (!proc.HasExited) proc.Kill(true); } catch { } }
                }
            }
        }
        catch { }
        WslCache[name] = result;
        return result;
    }

    internal static async Task<ProcessStartInfo> BuildLocalAsync(string name, string arguments, CancellationToken ct)
    {
        string? exe = FindOnWindowsPath(name);
        if (exe is not null)
        {
            var psi = new ProcessStartInfo
            {
                UseShellExecute = false,
                RedirectStandardInput = true,
                RedirectStandardOutput = true,
                RedirectStandardError = true,
                CreateNoWindow = true
            };
            if (OperatingSystem.IsWindows() && (exe.EndsWith(".cmd", StringComparison.OrdinalIgnoreCase) || exe.EndsWith(".bat", StringComparison.OrdinalIgnoreCase)))
            {
                psi.FileName = Environment.GetEnvironmentVariable("ComSpec") ?? "cmd.exe";
                psi.ArgumentList.Add("/d");
                psi.ArgumentList.Add("/s");
                psi.ArgumentList.Add("/c");
                psi.ArgumentList.Add("\"" + exe + "\" " + arguments);
            }
            else
            {
                psi.FileName = exe;
                foreach (var arg in SplitArguments(arguments)) psi.ArgumentList.Add(arg);
            }
            return psi;
        }
        string? wslPath = await ProbeWslAsync(name, ct);
        if (wslPath is not null)
        {
            string wsl = Path.Combine(Environment.SystemDirectory, "wsl.exe");
            var psi = new ProcessStartInfo
            {
                FileName = wsl,
                UseShellExecute = false,
                RedirectStandardInput = true,
                RedirectStandardOutput = true,
                RedirectStandardError = true,
                CreateNoWindow = true
            };
            psi.ArgumentList.Add("-e");
            psi.ArgumentList.Add("bash");
            psi.ArgumentList.Add("-lc");
            psi.ArgumentList.Add("exec " + wslPath + " " + arguments);
            return psi;
        }
        throw new FileNotFoundException(name + " CLI was not found on this machine / CLI " + name + " не найден");
    }

    internal static ProcessStartInfo RemoteSshStartInfo(Profile profile, DesktopState state, string knownHostsPath, string remoteCommand)
    {
        var launch = SshCommand.BuildLaunch(profile, state, interactive: false, remoteCommand: remoteCommand, knownHostsPath: knownHostsPath);
        var psi = new ProcessStartInfo(SshCommand.SshExe)
        {
            UseShellExecute = false,
            RedirectStandardInput = true,
            RedirectStandardOutput = true,
            RedirectStandardError = true,
            CreateNoWindow = true
        };
        launch.Apply(psi);
        return psi;
    }

    static IEnumerable<string> SplitArguments(string arguments)
    {
        var current = new StringBuilder();
        bool quoted = false;
        foreach (char c in arguments)
        {
            if (c == '"') { quoted = !quoted; continue; }
            if (char.IsWhiteSpace(c) && !quoted) { if (current.Length > 0) { yield return current.ToString(); current.Clear(); } }
            else current.Append(c);
        }
        if (current.Length > 0) yield return current.ToString();
    }
}

/// <summary>Line-delimited JSON-RPC transport over a child process stdin/stdout.</summary>
internal sealed class LineRpcTransport : IAsyncDisposable
{
    readonly Process process;
    readonly StreamWriter writer;
    readonly Func<JsonObject, Task<JsonObject?>> handler;
    readonly CancellationTokenSource lifetime = new();
    readonly Task reader;
    readonly StringBuilder errorLog = new();
    readonly string? cleanupConfigPath;
    int disposed;

    internal event Action<string>? Closed;

    LineRpcTransport(Process process, Func<JsonObject, Task<JsonObject?>> handler, string? cleanupConfigPath = null)
    {
        this.process = process;
        this.handler = handler;
        this.cleanupConfigPath = cleanupConfigPath;
        writer = new StreamWriter(process.StandardInput.BaseStream, new UTF8Encoding(false)) { AutoFlush = true, NewLine = "\n" };
        _ = Task.Run(PumpErrorAsync);
        reader = Task.Run(ReadLoopAsync);
    }

    internal static LineRpcTransport Start(ProcessStartInfo psi, Func<JsonObject, Task<JsonObject?>> handler)
    {
        string? configPath = SshCommand.ConfigPathFromEnvironment(psi.Environment);
        var proc = Process.Start(psi) ?? throw new IOException("Cannot start AI process");
        return new LineRpcTransport(proc, handler, configPath);
    }

    async Task PumpErrorAsync()
    {
        try
        {
            char[] buf = new char[512];
            int n;
            while ((n = await process.StandardError.ReadAsync(buf, lifetime.Token)) > 0)
            {
                lock (errorLog)
                {
                    errorLog.Append(buf, 0, n);
                    if (errorLog.Length > 8192) errorLog.Remove(0, errorLog.Length - 8192);
                }
            }
        }
        catch { }
    }

    string ErrorTail()
    {
        lock (errorLog) return errorLog.ToString().Trim();
    }

    async Task ReadLoopAsync()
    {
        try
        {
            while (!lifetime.IsCancellationRequested)
            {
                string? line = await process.StandardOutput.ReadLineAsync(lifetime.Token);
                if (line is null) break;
                if (line.Length == 0) continue;
                if (line.Length > 16 * 1024 * 1024) continue;
                JsonObject? obj;
                try { obj = JsonNode.Parse(line) as JsonObject; } catch { continue; }
                if (obj is null) continue;
                if (obj.ContainsKey("method") && obj.ContainsKey("id"))
                {
                    _ = Task.Run(async () =>
                    {
                        JsonObject? response = null;
                        try { response = await handler(obj); }
                        catch { }
                        if (response is not null) { try { await SendAsync(response); } catch { } }
                    });
                }
                else
                {
                    await handler(obj);
                }
            }
        }
        catch (OperationCanceledException) { }
        catch (Exception e) { Closed?.Invoke(e.Message); }
        SshCommand.CleanupConfig(cleanupConfigPath);
        if (!lifetime.IsCancellationRequested)
        {
            string tail = ErrorTail();
            string message = tail.Length > 0 ? tail.Split('\n').Last(l => l.Trim().Length > 0).Trim() : "process exited";
            Closed?.Invoke(message);
        }
    }

    internal async Task SendAsync(JsonObject message, CancellationToken ct = default)
    {
        string json = message.ToJsonString(new JsonSerializerOptions { Encoder = System.Text.Encodings.Web.JavaScriptEncoder.UnsafeRelaxedJsonEscaping });
        await writer.WriteLineAsync(json.AsMemory(), ct);
        await writer.FlushAsync(ct);
    }

    public async ValueTask DisposeAsync()
    {
        if (Interlocked.Exchange(ref disposed, 1) != 0) return;
        lifetime.Cancel();
        try { writer.Close(); } catch { }
        try { if (!process.HasExited) process.Kill(true); } catch { }
        try { await process.WaitForExitAsync().WaitAsync(TimeSpan.FromSeconds(2)); } catch { }
        try { await reader.WaitAsync(TimeSpan.FromSeconds(1)); } catch { }
        process.Dispose();
        lifetime.Dispose();
        SshCommand.CleanupConfig(cleanupConfigPath);
    }
}

/// <summary>JSON-RPC client used by both Codex app-server and OpenCode ACP.</summary>
internal sealed class JsonRpcConnection : IAsyncDisposable
{
    readonly LineRpcTransport transport;
    readonly SemaphoreSlim sendLock = new(1, 1);
    readonly Dictionary<long, TaskCompletionSource<JsonObject>> pending = new();
    readonly Dictionary<string, Func<JsonObject, Task>> notificationHandlers = new();
    readonly Func<JsonObject, Task<JsonObject?>> serverRequestHandler;
    long id;
    bool closed;
    internal event Action<string>? Closed;

    internal JsonRpcConnection(LineRpcTransport transport, Func<JsonObject, Task<JsonObject?>> serverRequestHandler)
    {
        this.transport = transport;
        this.serverRequestHandler = serverRequestHandler;
        transport.Closed += msg => CloseAll(msg);
    }

    void CloseAll(string message)
    {
        if (closed) return;
        closed = true;
        lock (pending)
        {
            foreach (var tcs in pending.Values) tcs.TrySetException(new IOException("AI process closed: " + message));
            pending.Clear();
        }
        Closed?.Invoke(message);
    }

    internal void OnNotification(string method, Func<JsonObject, Task> handler) => notificationHandlers[method] = handler;

    // LineRpcTransport dispatches messages through this callback; wires are connected in CreateTransport below.
    async Task<JsonObject?> HandleMessage(JsonObject obj)
    {
        if (obj.TryGetPropertyValue("method", out var methodNode) && methodNode is JsonValue mv && mv.TryGetValue<string>(out string? method))
        {
            if (obj.TryGetPropertyValue("id", out _))
            {
                return await serverRequestHandler(obj);
            }
            if (notificationHandlers.TryGetValue(method, out var handler))
            {
                try { await handler(obj); } catch { }
            }
            return null;
        }
        if (obj.TryGetPropertyValue("id", out var idNode) && idNode is JsonValue iv)
        {
            long rid = 0;
            bool haveId = iv.TryGetValue<long>(out rid) || iv.TryGetValue<int>(out int ri) && (rid = ri) == ri || iv.TryGetValue<double>(out double rd) && (rid = (long)rd) == rd;
            if (!haveId && iv.TryGetValue<System.Text.Json.JsonElement>(out var elem) && elem.ValueKind == System.Text.Json.JsonValueKind.Number) haveId = elem.TryGetInt64(out rid);
            if (haveId)
            {
                TaskCompletionSource<JsonObject>? tcs;
                lock (pending) { pending.Remove(rid, out tcs); }
                tcs?.TrySetResult(obj);
            }
        }
        return null;
    }

    internal static JsonRpcConnection Start(ProcessStartInfo psi, Func<JsonObject, Task<JsonObject?>> serverRequestHandler)
    {
        JsonRpcConnection? conn = null;
        var transport = LineRpcTransport.Start(psi, async obj =>
        {
            if (conn is null) return null;
            return await conn.HandleMessage(obj);
        });
        conn = new JsonRpcConnection(transport, serverRequestHandler);
        return conn;
    }

    internal async Task<JsonObject> RequestAsync(string method, JsonObject? parameters, CancellationToken ct, int timeoutMs = 60000)
    {
        if (closed) throw new IOException("AI connection is closed");
        long rid = Interlocked.Increment(ref id);
        var tcs = new TaskCompletionSource<JsonObject>(TaskCreationOptions.RunContinuationsAsynchronously);
        lock (pending) pending[rid] = tcs;
        var request = new JsonObject { ["jsonrpc"] = "2.0", ["id"] = rid, ["method"] = method };
        if (parameters is not null) request["params"] = parameters;
        using var timeout = CancellationTokenSource.CreateLinkedTokenSource(ct);
        timeout.CancelAfter(timeoutMs);
        using var reg = timeout.Token.Register(() =>
        {
            lock (pending) pending.Remove(rid);
            tcs.TrySetCanceled(timeout.Token);
        });
        await sendLock.WaitAsync(timeout.Token);
        try { await transport.SendAsync(request, timeout.Token); }
        finally { sendLock.Release(); }
        var response = await tcs.Task;
        if (response.TryGetPropertyValue("error", out var err) && err is not null)
            throw new IOException(method + ": " + (err["message"]?.GetValue<string>() ?? err.ToJsonString()));
        return response["result"] as JsonObject ?? new JsonObject();
    }

    internal async Task NotifyAsync(string method, JsonObject? parameters, CancellationToken ct = default)
    {
        if (closed) throw new IOException("AI connection is closed");
        var notification = new JsonObject { ["jsonrpc"] = "2.0", ["method"] = method };
        if (parameters is not null) notification["params"] = parameters;
        await sendLock.WaitAsync(ct);
        try { await transport.SendAsync(notification, ct); }
        finally { sendLock.Release(); }
    }

    internal async Task RespondAsync(JsonNode? id, JsonObject result, CancellationToken ct = default)
    {
        var obj = new JsonObject { ["jsonrpc"] = "2.0", ["id"] = id?.DeepClone(), ["result"] = result };
        await sendLock.WaitAsync(ct);
        try { await transport.SendAsync(obj, ct); }
        finally { sendLock.Release(); }
    }

    public async ValueTask DisposeAsync()
    {
        await transport.DisposeAsync();
        CloseAll("disposed");
        sendLock.Dispose();
    }
}

internal static class AiPolicy
{
    internal static bool ValidRemoteWorkspace(string path) =>
        !string.IsNullOrWhiteSpace(path) && path.StartsWith('/') && path.Length <= 4096 && !path.EndsWith('/') &&
        !path.Contains("//") && !path.Any(c => char.IsControl(c) || char.GetUnicodeCategory(c) == System.Globalization.UnicodeCategory.Format) &&
        path.Split('/', StringSplitOptions.RemoveEmptyEntries).Length >= 2 &&
        !path.Split('/').Any(p => p is "." or "..") &&
        path.Split('/', StringSplitOptions.RemoveEmptyEntries).All(p => p.Length > 0);

    internal static bool ValidLocalWorkspace(string path)
    {
        if (string.IsNullOrWhiteSpace(path) || path.Length > 4096 || path.Any(c => char.IsControl(c))) return false;
        if (OperatingSystem.IsWindows() && Path.IsPathFullyQualified(path) && path.Length >= 4) return true;
        return ValidRemoteWorkspace(path);
    }

    internal static bool ValidWorkspace(string path, bool remote) => remote ? ValidRemoteWorkspace(path) : ValidLocalWorkspace(path);
}

internal sealed class CodexClient : AiClient
{
    readonly bool remote;
    readonly Profile? profile;
    readonly DesktopState state;
    readonly string knownHostsPath;
    readonly string model;
    JsonRpcConnection? rpc;
    string threadId = "";
    string activeTurn = "";
    string workspace = "";
    bool writeMode;
    readonly TaskCompletionSource<(string Status, long Input, long Output)> turnDone = new(TaskCreationOptions.RunContinuationsAsynchronously);
    long lastInput, lastOutput;
    bool connected;

    internal CodexClient(bool remote, Profile? profile, DesktopState state, string knownHostsPath, string model = "")
    {
        this.remote = remote;
        this.profile = profile;
        this.state = state;
        this.knownHostsPath = knownHostsPath;
        this.model = model;
    }

    public override string Provider => "codex";
    public override string SessionId { get => threadId; protected set => threadId = value; }

    public override async Task ConnectAsync(string project, bool write, string? resumeSessionId, CancellationToken ct)
    {
        if (!AiPolicy.ValidWorkspace(project, remote))
            throw new FormatException(remote ? "Enter a POSIX project path / Укажите POSIX-путь проекта" : "Enter an absolute project path / Укажите абсолютный путь проекта");
        workspace = project;
        writeMode = write;
        ProcessStartInfo psi;
        if (remote)
        {
            if (profile is null) throw new InvalidOperationException("SSH profile required");
            psi = AiProcess.RemoteSshStartInfo(profile, state, knownHostsPath, "exec /bin/bash -lc 'exec codex app-server --listen stdio://'");
        }
        else
        {
            psi = await AiProcess.BuildLocalAsync("codex", "app-server --listen stdio://", ct);
        }
        rpc = JsonRpcConnection.Start(psi, HandleServerRequest);
        rpc.OnNotification("item/agentMessage/delta", async obj =>
        {
            var p = obj["params"] as JsonObject;
            if (p is null || !MatchesThread(p)) return;
            string delta = p["delta"]?.GetValue<string>() ?? "";
            if (delta.Length > 0) await Task.Run(() => Emit(new AiEvent(AiEventKind.TextDelta, delta)));
        });
        rpc.OnNotification("item/commandExecution/outputDelta", async obj =>
        {
            var p = obj["params"] as JsonObject;
            if (p is null || !MatchesThread(p)) return;
            string delta = Clean(p["delta"]?.GetValue<string>() ?? "", 8192);
            if (delta.Length > 0) await Task.Run(() => Emit(new AiEvent(AiEventKind.Activity, delta)));
        });
        rpc.OnNotification("item/started", async obj => { await HandleItem(obj, false); });
        rpc.OnNotification("item/completed", async obj => { await HandleItem(obj, true); });
        rpc.OnNotification("item/fileChange/patchUpdated", async obj =>
        {
            var p = obj["params"] as JsonObject;
            if (p is null || !MatchesThread(p)) return;
            if (p["changes"] is JsonArray changes)
            {
                foreach (var change in changes.OfType<JsonObject>().Take(100))
                {
                    string path = Clean(change["path"]?.GetValue<string>() ?? "", 512);
                    string diff = Clean(change["diff"]?.GetValue<string>() ?? "", 65536);
                    if (path.Length > 0) await Task.Run(() => Emit(new AiEvent(AiEventKind.FileChange, diff, path, path)));
                }
            }
        });
        rpc.OnNotification("thread/tokenUsage/updated", async obj =>
        {
            var p = obj["params"] as JsonObject;
            if (p is null || !MatchesThread(p)) return;
            var usage = p["tokenUsage"]?["last"] as JsonObject ?? p["tokenUsage"] as JsonObject;
            if (usage is null) return;
            lastInput = LongValue(usage["inputTokens"]);
            lastOutput = LongValue(usage["outputTokens"]);
            await Task.Run(() => Emit(new AiEvent(AiEventKind.Usage, "", null, null, lastInput, lastOutput)));
        });
        rpc.OnNotification("turn/completed", async obj =>
        {
            var p = obj["params"] as JsonObject;
            if (p is null || !MatchesThread(p)) return;
            var turn = p["turn"] as JsonObject;
            string tid = turn?["id"]?.GetValue<string>() ?? activeTurn;
            if (tid != activeTurn && activeTurn.Length > 0) return;
            string status = turn?["status"]?.GetValue<string>() ?? "completed";
            await Task.Run(() => Emit(new AiEvent(AiEventKind.Status, status)));
            turnDone.TrySetResult((status, lastInput, lastOutput));
        });
        rpc.Closed += msg => turnDone.TrySetException(new IOException("Codex closed: " + msg));

        await rpc.RequestAsync("initialize", new JsonObject
        {
            ["clientInfo"] = new JsonObject { ["name"] = "fluxshell", ["title"] = "FluxShell", ["version"] = "0.1.0-alpha.7.2" }
        }, ct);
        await rpc.NotifyAsync("initialized", null, ct);

        JsonObject result;
        if (!string.IsNullOrWhiteSpace(resumeSessionId))
        {
            try
            {
                result = await rpc.RequestAsync("thread/resume", BuildThreadParams(resumeSessionId.Trim()), ct);
            }
            catch (IOException) when (resumeSessionId != "")
            {
                throw new IOException("Cannot resume Codex session / Не удалось продолжить сессию Codex");
            }
        }
        else
        {
            result = await rpc.RequestAsync("thread/start", BuildThreadParams(null), ct);
        }
        threadId = result["thread"]?["id"]?.GetValue<string>() ?? "";
        if (threadId.Length == 0 || threadId.Length > 1024) throw new IOException("Invalid Codex thread id");
        // Verify returned sandbox policy did not silently widen privileges.
        if (result["sandbox"] is JsonObject sandbox)
        {
            bool returnedWrite = sandbox["type"]?.GetValue<string>() == "workspaceWrite";
            if (returnedWrite != writeMode) throw new IOException("Unsafe server sandbox policy / Небезопасная политика песочницы");
        }
        connected = true;
    }

    JsonObject BuildThreadParams(string? resumeId)
    {
        var p = new JsonObject
        {
            ["cwd"] = workspace,
            ["sandbox"] = writeMode ? "workspace-write" : "read-only",
            ["approvalPolicy"] = "on-request",
            ["approvalsReviewer"] = "user",
            ["ephemeral"] = false
        };
        if (!string.IsNullOrWhiteSpace(model)) p["model"] = model;
        if (resumeId is not null) p["threadId"] = resumeId;
        if (writeMode)
        {
            p["config"] = new JsonObject
            {
                ["sandbox_workspace_write.writable_roots"] = new JsonArray(workspace),
                ["sandbox_workspace_write.network_access"] = false,
                ["sandbox_workspace_write.exclude_slash_tmp"] = true,
                ["sandbox_workspace_write.exclude_tmpdir_env_var"] = true
            };
        }
        return p;
    }

    bool MatchesThread(JsonObject p) => threadId.Length == 0 || p["threadId"]?.GetValue<string>() == threadId;

    async Task HandleItem(JsonObject obj, bool done)
    {
        var p = obj["params"] as JsonObject;
        if (p is null || !MatchesThread(p)) return;
        var item = p["item"] as JsonObject;
        if (item is null) return;
        string type = item["type"]?.GetValue<string>() ?? "";
        string label = type switch
        {
            "commandExecution" => "Command / Команда",
            "reasoning" => "Analysis / Анализ",
            "plan" => "Plan / План",
            "fileChange" => "File operation / Операция с файлами",
            "mcpToolCall" or "dynamicToolCall" => "Tool / Инструмент",
            "collabAgentToolCall" or "subAgentActivity" => "Sub-agent / Дополнительный агент",
            "webSearch" => "Web search / Веб-поиск",
            "imageView" => "Image / Изображение",
            _ => ""
        };
        if (label.Length == 0) return;
        string detail = "";
        if (type == "commandExecution")
        {
            detail = Clean(item["command"]?.GetValue<string>() ?? "", 2048);
            if (done)
            {
                if (item["exitCode"] is not null) detail += " | exit " + LongValue(item["exitCode"]);
                string output = Clean(item["aggregatedOutput"]?.GetValue<string>() ?? "", 4096);
                if (output.Length > 0) detail += "\n" + output;
            }
        }
        else if (type == "plan" && done) detail = Clean(item["text"]?.GetValue<string>() ?? "", 4096);
        else if (type is "mcpToolCall" or "dynamicToolCall") detail = Clean(item["tool"]?.GetValue<string>() ?? "", 256);
        string status = item["status"]?.GetValue<string>() ?? "";
        string marker = done ? "✓" : "▶";
        string text = marker + " " + label + (status.Length > 0 ? " [" + status + "]" : "") + (detail.Length > 0 ? ": " + detail : "");
        if (type == "fileChange" && item["changes"] is JsonArray changes)
        {
            foreach (var c in changes.OfType<JsonObject>().Take(100))
            {
                string path = Clean(c["path"]?.GetValue<string>() ?? "", 512);
                string diff = Clean(c["diff"]?.GetValue<string>() ?? "", 65536);
                if (path.Length > 0) Emit(new AiEvent(AiEventKind.FileChange, diff, path, path));
            }
        }
        Emit(new AiEvent(AiEventKind.Activity, text));
    }

    async Task<JsonObject?> HandleServerRequest(JsonObject request)
    {
        string method = request["method"]?.GetValue<string>() ?? "";
        JsonNode? id = request["id"];
        if (method is "item/commandExecution/requestApproval" or "item/fileChange/requestApproval")
        {
            var p = request["params"] as JsonObject;
            bool valid = p is not null && (threadId.Length == 0 || p["threadId"]?.GetValue<string>() == threadId) &&
                (activeTurn.Length == 0 || p["turnId"]?.GetValue<string>() == activeTurn);
            string decision = "decline";
            if (valid && ApprovalHandler is not null)
            {
                string summary = method.Contains("command") ? "Command execution / Выполнение команды" : "File modification / Изменение файлов";
                string detail = method.Contains("command")
                    ? Clean(p?["command"]?.GetValue<string>() ?? p?["reason"]?.GetValue<string>() ?? "", 4096)
                    : Clean(p?["reason"]?.GetValue<string>() ?? itemPathHint(p) ?? "", 2048);
                string title = method.Contains("command") ? "Command execution / Выполнение команды" : "File modification / Изменение файлов";
                try { decision = await ApprovalHandler(new AiApprovalRequest(method, title, summary + (detail.Length > 0 ? "\n\n" + detail : ""), p?.ToJsonString() ?? "")) ? "accept" : "decline"; }
                catch { decision = "decline"; }
            }
            return new JsonObject { ["id"] = id?.DeepClone(), ["result"] = new JsonObject { ["decision"] = decision } };
        }
        return new JsonObject { ["id"] = id?.DeepClone(), ["error"] = new JsonObject { ["code"] = -32601, ["message"] = "Request not supported" } };
    }

    static string? itemPathHint(JsonObject? p)
    {
        string? id = p?["itemId"]?.GetValue<string>();
        return id is null ? null : "item " + id;
    }

    public override async Task<AiTurnResult> RunTurnAsync(string prompt, CancellationToken ct)
    {
        if (!connected || rpc is null) throw new InvalidOperationException("Codex is not connected");
        if (string.IsNullOrWhiteSpace(prompt) || prompt.Length > 65536) throw new ArgumentException("Invalid prompt length");
        activeTurn = "";
        var startParams = new JsonObject
        {
            ["threadId"] = threadId,
            ["input"] = new JsonArray(new JsonObject { ["type"] = "text", ["text"] = prompt }),
            ["approvalPolicy"] = "on-request",
            ["approvalsReviewer"] = "user",
            ["sandboxPolicy"] = writeMode
                ? new JsonObject { ["type"] = "workspaceWrite", ["networkAccess"] = false, ["writableRoots"] = new JsonArray(workspace), ["excludeSlashTmp"] = true, ["excludeTmpdirEnvVar"] = true }
                : new JsonObject { ["type"] = "readOnly", ["networkAccess"] = false }
        };
        if (!string.IsNullOrWhiteSpace(model)) startParams["model"] = model;
        var turn = await rpc.RequestAsync("turn/start", startParams, ct);
        activeTurn = turn["turn"]?["id"]?.GetValue<string>() ?? "";
        if (activeTurn.Length == 0) throw new IOException("Invalid turn id");
        using var reg = ct.Register(() => { _ = InterruptAsync(CancellationToken.None); });
        try
        {
            var (status, input, output) = await turnDone.Task.WaitAsync(ct.IsCancellationRequested ? CancellationToken.None : ct);
            return new AiTurnResult(status, input, output);
        }
        catch (OperationCanceledException)
        {
            await InterruptAsync(CancellationToken.None);
            return new AiTurnResult("interrupted", lastInput, lastOutput);
        }
    }

    public override async Task InterruptAsync(CancellationToken ct)
    {
        if (rpc is null || activeTurn.Length == 0) return;
        try
        {
            await rpc.RequestAsync("turn/interrupt", new JsonObject { ["threadId"] = threadId, ["turnId"] = activeTurn }, ct, timeoutMs: 10000);
        }
        catch { }
        await Task.Delay(200, ct);
        turnDone.TrySetResult(("interrupted", lastInput, lastOutput));
    }

    static string Clean(string value, int limit)
    {
        var sb = new StringBuilder(Math.Min(value.Length, limit));
        foreach (char c in value.Take(limit))
            if (c == '\n' || c == '\t' || (!char.IsControl(c) && char.GetUnicodeCategory(c) != System.Globalization.UnicodeCategory.Format)) sb.Append(c);
        if (value.Length > limit) sb.Append('…');
        return sb.ToString();
    }

    static long LongValue(JsonNode? node)
    {
        if (node is JsonValue v)
        {
            if (v.TryGetValue<long>(out long l)) return l;
            if (v.TryGetValue<int>(out int i)) return i;
            if (v.TryGetValue<double>(out double d)) return (long)d;
        }
        return 0;
    }

    public override async ValueTask DisposeAsync()
    {
        connected = false;
        if (rpc is not null) await rpc.DisposeAsync();
        turnDone.TrySetResult(("closed", lastInput, lastOutput));
    }
}

internal sealed class OpenCodeClient : AiClient
{
    readonly bool remote;
    readonly Profile? profile;
    readonly DesktopState state;
    readonly string knownHostsPath;
    readonly string model;
    JsonRpcConnection? rpc;
    string sessionId = "";
    readonly TaskCompletionSource<JsonObject> promptDone = new(TaskCreationOptions.RunContinuationsAsynchronously);
    long lastInput, lastOutput;
    bool connected;
    bool writeMode;

    internal OpenCodeClient(bool remote, Profile? profile, DesktopState state, string knownHostsPath, string model = "")
    {
        this.remote = remote;
        this.profile = profile;
        this.state = state;
        this.knownHostsPath = knownHostsPath;
        this.model = model;
    }

    public override string Provider => "opencode";
    public override string SessionId { get => sessionId; protected set => sessionId = value; }

    public override async Task ConnectAsync(string project, bool write, string? resumeSessionId, CancellationToken ct)
    {
        if (!AiPolicy.ValidWorkspace(project, remote))
            throw new FormatException(remote ? "Enter a POSIX project path / Укажите POSIX-путь проекта" : "Enter an absolute project path / Укажите абсолютный путь проекта");
        writeMode = write;
        ProcessStartInfo psi;
        if (remote)
        {
            if (profile is null) throw new InvalidOperationException("SSH profile required");
            psi = AiProcess.RemoteSshStartInfo(profile, state, knownHostsPath, "exec /bin/bash -lc 'exec opencode acp'");
        }
        else
        {
            psi = await AiProcess.BuildLocalAsync("opencode", "acp", ct);
        }
        rpc = JsonRpcConnection.Start(psi, HandleServerRequest);
        rpc.OnNotification("session/update", async obj =>
        {
            var p = obj["params"] as JsonObject;
            if (p is null) return;
            string sid = p["sessionId"]?.GetValue<string>() ?? "";
            if (sessionId.Length > 0 && sid != sessionId) return;
            if (p["update"] is not JsonObject update) return;
            string kind = update["sessionUpdate"]?.GetValue<string>() ?? "";
            if (kind == "agent_message_chunk")
            {
                string text = update["content"]?["text"]?.GetValue<string>() ?? "";
                if (text.Length > 0) await Task.Run(() => Emit(new AiEvent(AiEventKind.TextDelta, text)));
            }
            else if (kind == "agent_thought_chunk")
            {
                string text = update["content"]?["text"]?.GetValue<string>() ?? "";
                if (text.Length > 0) await Task.Run(() => Emit(new AiEvent(AiEventKind.Activity, Clean("… " + text, 2048))));
            }
            else if (kind is "tool_call" or "tool_call_update")
            {
                string title = Clean(update["title"]?.GetValue<string>() ?? update["toolCallId"]?.GetValue<string>() ?? "Tool", 512);
                string status = update["status"]?.GetValue<string>() ?? "";
                string toolKind = update["kind"]?.GetValue<string>() ?? "";
                string detail = Clean(update["rawInput"]?.ToJsonString() ?? "", 2048);
                string text = (status == "completed" ? "✓ " : status == "failed" ? "✗ " : "▶ ") + title + (status.Length > 0 ? " [" + status + "]" : "") + (detail.Length > 0 && detail != "{}" ? "\n" + detail : "");
                await Task.Run(() => Emit(new AiEvent(AiEventKind.Activity, text)));
                if (toolKind is "edit" or "delete" or "write" || title.Contains("edit", StringComparison.OrdinalIgnoreCase) || title.Contains("write", StringComparison.OrdinalIgnoreCase))
                {
                    string path = "";
                    if (update["locations"] is JsonArray locs && locs.OfType<JsonObject>().FirstOrDefault() is { } loc)
                        path = loc["path"]?.GetValue<string>() ?? "";
                    string diff = update["content"] is JsonArray content
                        ? string.Join("\n", content.OfType<JsonObject>().Select(c => c["content"]?["text"]?.GetValue<string>() ?? c["text"]?.GetValue<string>() ?? ""))
                        : "";
                    await Task.Run(() => Emit(new AiEvent(AiEventKind.FileChange, Clean(diff, 65536), path, path)));
                }
            }
            else if (kind == "plan" && update["entries"] is JsonArray plan)
            {
                foreach (var entry in plan.OfType<JsonObject>().Take(30))
                    await Task.Run(() => Emit(new AiEvent(AiEventKind.Activity, "• " + Clean(entry["content"]?.GetValue<string>() ?? "", 1024))));
            }
        });
        rpc.Closed += msg => promptDone.TrySetException(new IOException("OpenCode closed: " + msg));

        await rpc.RequestAsync("initialize", new JsonObject
        {
            ["protocolVersion"] = 1,
            ["clientCapabilities"] = new JsonObject
            {
                ["fs"] = new JsonObject { ["readTextFile"] = false, ["writeTextFile"] = false },
                ["terminal"] = false
            },
            ["clientInfo"] = new JsonObject { ["name"] = "FluxShell", ["version"] = "0.1.0-alpha.7.2" }
        }, ct, 30000);
        if (!string.IsNullOrWhiteSpace(resumeSessionId))
        {
            sessionId = resumeSessionId.Trim();
            try
            {
                await rpc.RequestAsync("session/load", new JsonObject { ["sessionId"] = sessionId, ["cwd"] = project, ["mcpServers"] = new JsonArray() }, ct, 30000);
            }
            catch (IOException)
            {
                throw new IOException("Cannot resume OpenCode session / Не удалось продолжить сессию OpenCode");
            }
        }
        else
        {
            var result = await rpc.RequestAsync("session/new", new JsonObject { ["cwd"] = project, ["mcpServers"] = new JsonArray() }, ct, 30000);
            sessionId = result["sessionId"]?.GetValue<string>() ?? "";
            if (sessionId.Length == 0) throw new IOException("OpenCode did not return a session id");
        }
        if (!string.IsNullOrWhiteSpace(model))
        {
            try { await rpc.RequestAsync("session/set_config_option", new JsonObject { ["sessionId"] = sessionId, ["configId"] = "model", ["value"] = model }, ct, 10000); }
            catch { }
        }
        if (!writeMode)
        {
            try { await rpc.RequestAsync("session/set_config_option", new JsonObject { ["sessionId"] = sessionId, ["configId"] = "mode", ["value"] = "plan" }, ct, 10000); }
            catch { }
        }
        connected = true;
    }

    async Task<JsonObject?> HandleServerRequest(JsonObject request)
    {
        string method = request["method"]?.GetValue<string>() ?? "";
        JsonNode? id = request["id"];
        if (method == "session/request_permission")
        {
            var p = request["params"] as JsonObject;
            string title = Clean(p?["toolCall"]?["title"]?.GetValue<string>() ?? "Tool permission", 512);
            string kind = p?["toolCall"]?["kind"]?.GetValue<string>() ?? "";
            string summary = Clean(p?["toolCall"]?["rawInput"]?.ToJsonString() ?? "", 4096);
            bool allow = false;
            bool writeTool = kind is "edit" or "delete" or "write" || title.Contains("edit", StringComparison.OrdinalIgnoreCase) || title.Contains("write", StringComparison.OrdinalIgnoreCase) || title.Contains("delete", StringComparison.OrdinalIgnoreCase);
            if (writeTool && !writeMode) allow = false;
            else if (ApprovalHandler is not null)
            {
                try
                {
                    allow = await ApprovalHandler(new AiApprovalRequest(method, "Permission request / Запрос разрешения",
                        title + (kind.Length > 0 ? "\n" + kind : "") + (summary.Length > 2 ? "\n\n" + summary : ""), p?.ToJsonString() ?? ""));
                }
                catch { allow = false; }
            }
            string? optionId = null;
            if (p?["options"] is JsonArray options)
            {
                string wantedKind = allow ? "allow_once" : "reject_once";
                optionId = options.OfType<JsonObject>().FirstOrDefault(o => o["kind"]?.GetValue<string>() == wantedKind)?["optionId"]?.GetValue<string>();
                if (optionId is null && !allow)
                    optionId = options.OfType<JsonObject>().FirstOrDefault(o => (o["kind"]?.GetValue<string>() ?? "").StartsWith("reject"))?["optionId"]?.GetValue<string>();
                if (optionId is null && allow)
                    optionId = options.OfType<JsonObject>().FirstOrDefault(o => (o["kind"]?.GetValue<string>() ?? "").StartsWith("allow"))?["optionId"]?.GetValue<string>();
            }
            if (optionId is null)
                return new JsonObject { ["id"] = id?.DeepClone(), ["result"] = new JsonObject { ["outcome"] = new JsonObject { ["outcome"] = "cancelled" } } };
            return new JsonObject
            {
                ["id"] = id?.DeepClone(),
                ["result"] = new JsonObject
                {
                    ["outcome"] = new JsonObject { ["outcome"] = "selected", ["optionId"] = optionId }
                }
            };
        }
        return new JsonObject { ["id"] = id?.DeepClone(), ["error"] = new JsonObject { ["code"] = -32601, ["message"] = "Not supported" } };
    }

    public override async Task<AiTurnResult> RunTurnAsync(string prompt, CancellationToken ct)
    {
        if (!connected || rpc is null) throw new InvalidOperationException("OpenCode is not connected");
        if (string.IsNullOrWhiteSpace(prompt) || prompt.Length > 65536) throw new ArgumentException("Invalid prompt length");
        var promptParams = new JsonObject
        {
            ["sessionId"] = sessionId,
            ["prompt"] = new JsonArray(new JsonObject { ["type"] = "text", ["text"] = prompt })
        };
        using var reg = ct.Register(() => { _ = InterruptAsync(CancellationToken.None); });
        var task = rpc.RequestAsync("session/prompt", promptParams, ct, timeoutMs: 600000);
        try
        {
            var result = await task;
            string reason = result["stopReason"]?.GetValue<string>() ?? "end_turn";
            ParseUsage(result);
            string outcome = reason is "cancelled" ? "interrupted" : "completed";
            return new AiTurnResult(outcome, lastInput, lastOutput);
        }
        catch (OperationCanceledException)
        {
            await InterruptAsync(CancellationToken.None);
            return new AiTurnResult("interrupted", lastInput, lastOutput);
        }
    }

    void ParseUsage(JsonObject result)
    {
        var usage = result["usage"] as JsonObject ?? result["tokenUsage"] as JsonObject;
        if (usage is null) return;
        foreach (var kv in usage)
        {
            if (kv.Value is not JsonValue v) continue;
            long n = 0;
            if (v.TryGetValue<long>(out long l)) n = l; else if (v.TryGetValue<int>(out int i)) n = i;
            string key = kv.Key.ToLowerInvariant();
            if (key.Contains("input") || key.Contains("prompt")) lastInput += n;
            else if (key.Contains("output") || key.Contains("completion")) lastOutput += n;
        }
        if (lastInput > 0 || lastOutput > 0) Emit(new AiEvent(AiEventKind.Usage, "", null, null, lastInput, lastOutput));
    }

    public override async Task InterruptAsync(CancellationToken ct)
    {
        if (rpc is null || sessionId.Length == 0) return;
        try { await rpc.NotifyAsync("session/cancel", new JsonObject { ["sessionId"] = sessionId }, ct); } catch { }
        await Task.Delay(150, ct);
    }

    static string Clean(string value, int limit)
    {
        var sb = new StringBuilder(Math.Min(value.Length, limit));
        foreach (char c in value.Take(limit))
            if (c == '\n' || c == '\t' || (!char.IsControl(c) && char.GetUnicodeCategory(c) != System.Globalization.UnicodeCategory.Format)) sb.Append(c);
        if (value.Length > limit) sb.Append('…');
        return sb.ToString();
    }

    public override async ValueTask DisposeAsync()
    {
        connected = false;
        if (rpc is not null) await rpc.DisposeAsync();
        promptDone.TrySetCanceled();
    }
}

internal sealed class CompatibleApiClient : AiClient
{
    readonly string baseUrl;
    readonly string apiKey;
    readonly string model;
    readonly string systemPrompt;
    readonly double inputPrice;
    readonly double outputPrice;
    readonly HttpClient http;
    readonly List<(string Role, string Content)> messages = [];
    CancellationTokenSource? current;
    long lastInput, lastOutput;
    double? lastCost;
    readonly List<string> transcriptForResume = [];

    internal CompatibleApiClient(string baseUrl, string apiKey, string model, string systemPrompt, double inputPricePerMillion, double outputPricePerMillion)
    {
        if (!Uri.TryCreate(baseUrl, UriKind.Absolute, out var uri) || (uri.Scheme != "http" && uri.Scheme != "https"))
            throw new FormatException("Invalid API base URL / Некорректный URL API");
        this.baseUrl = baseUrl.TrimEnd('/');
        this.apiKey = apiKey;
        this.model = model;
        this.systemPrompt = systemPrompt;
        this.inputPrice = inputPricePerMillion;
        this.outputPrice = outputPricePerMillion;
        http = new HttpClient { Timeout = TimeSpan.FromMinutes(10) };
    }

    public override string Provider => "api";
    public override string SessionId { get => ""; protected set { } }

    public override Task ConnectAsync(string project, bool writeMode, string? resumeSessionId, CancellationToken ct)
    {
        if (string.IsNullOrWhiteSpace(model)) throw new FormatException("Specify model name / Укажите имя модели");
        if (string.IsNullOrEmpty(apiKey)) throw new FormatException("API key is required / Требуется API-ключ");
        messages.Clear();
        if (!string.IsNullOrWhiteSpace(systemPrompt)) messages.Add(("system", systemPrompt));
        return Task.CompletedTask;
    }

    public override async Task<AiTurnResult> RunTurnAsync(string prompt, CancellationToken ct)
    {
        if (string.IsNullOrWhiteSpace(prompt)) throw new ArgumentException("Empty prompt");
        messages.Add(("user", prompt));
        current = CancellationTokenSource.CreateLinkedTokenSource(ct);
        var body = new JsonObject
        {
            ["model"] = model,
            ["stream"] = true,
            ["messages"] = new JsonArray(messages.Select(m => new JsonObject { ["role"] = m.Role, ["content"] = m.Content }).ToArray())
        };
        using var request = new HttpRequestMessage(HttpMethod.Post, baseUrl + "/chat/completions");
        request.Headers.Authorization = new AuthenticationHeaderValue("Bearer", apiKey);
        request.Headers.Accept.ParseAdd("text/event-stream");
        request.Content = new StringContent(body.ToJsonString(), Encoding.UTF8, "application/json");
        var sb = new StringBuilder();
        long inTok = 0, outTok = 0;
        double? cost = null;
        try
        {
            using var response = await http.SendAsync(request, HttpCompletionOption.ResponseHeadersRead, current.Token);
            if (!response.IsSuccessStatusCode)
            {
                string err = await response.Content.ReadAsStringAsync(current.Token);
                if (err.Length > 2048) err = err[..2048];
                string msg = "";
                try { msg = JsonNode.Parse(err)?["error"]?["message"]?.GetValue<string>() ?? err; } catch { msg = err; }
                throw new IOException("API " + (int)response.StatusCode + ": " + msg);
            }
            string mediaType = response.Content.Headers.ContentType?.MediaType ?? "";
            await using var stream = await response.Content.ReadAsStreamAsync(current.Token);
            if (mediaType.Contains("event-stream", StringComparison.OrdinalIgnoreCase))
            {
                using var reader = new StreamReader(stream, Encoding.UTF8);
                while (true)
                {
                    string? line = await reader.ReadLineAsync(current.Token);
                    if (line is null) break;
                    if (!line.StartsWith("data:", StringComparison.Ordinal)) continue;
                    string data = line[5..].Trim();
                    if (data == "[DONE]") break;
                    if (data.Length == 0) continue;
                    JsonNode? node;
                    try { node = JsonNode.Parse(data); } catch { continue; }
                    if (node is not JsonObject obj) continue;
                    string? error = obj["error"]?["message"]?.GetValue<string>();
                    if (error is not null) throw new IOException("API error: " + error);
                    if (obj["choices"] is JsonArray choices && choices.Count > 0)
                    {
                        var delta = choices[0]?["delta"]?["content"]?.GetValue<string>();
                        if (!string.IsNullOrEmpty(delta))
                        {
                            sb.Append(delta);
                            Emit(new AiEvent(AiEventKind.TextDelta, delta));
                        }
                    }
                    ParseUsage(obj, ref inTok, ref outTok, ref cost);
                }
            }
            else
            {
                string text = await new StreamReader(stream, Encoding.UTF8).ReadToEndAsync(current.Token);
                var obj = JsonNode.Parse(text) as JsonObject ?? throw new IOException("Invalid API response");
                string? error = obj["error"]?["message"]?.GetValue<string>();
                if (error is not null) throw new IOException("API error: " + error);
                string content = obj["choices"]?[0]?["message"]?["content"]?.GetValue<string>() ?? "";
                sb.Append(content);
                if (content.Length > 0) Emit(new AiEvent(AiEventKind.TextDelta, content));
                ParseUsage(obj, ref inTok, ref outTok, ref cost);
            }
        }
        catch (OperationCanceledException) when (!ct.IsCancellationRequested)
        {
            return new AiTurnResult("interrupted", inTok, outTok, cost);
        }
        catch (OperationCanceledException) when (ct.IsCancellationRequested)
        {
            return new AiTurnResult("interrupted", inTok, outTok, cost);
        }
        finally
        {
            current.Dispose();
            current = null;
        }
        string answer = sb.ToString();
        if (answer.Length > 0) messages.Add(("assistant", answer));
        if (messages.Count > 80) messages.RemoveRange(1, messages.Count - 80);
        lastInput = inTok;
        lastOutput = outTok;
        lastCost = cost ?? EstimateCost(inTok, outTok);
        if (inTok > 0 || outTok > 0)
            Emit(new AiEvent(AiEventKind.Usage, "", null, null, inTok, outTok, lastCost));
        return new AiTurnResult("completed", inTok, outTok, lastCost);
    }

    double? EstimateCost(long input, long output)
    {
        if (inputPrice <= 0 && outputPrice <= 0) return null;
        return input / 1_000_000.0 * inputPrice + output / 1_000_000.0 * outputPrice;
    }

    static void ParseUsage(JsonObject obj, ref long input, ref long output, ref double? cost)
    {
        var usage = obj["usage"] as JsonObject;
        if (usage is null) return;
        input = Long(usage["prompt_tokens"]) > 0 ? Long(usage["prompt_tokens"]) : Long(usage["input_tokens"]);
        output = Long(usage["completion_tokens"]) > 0 ? Long(usage["completion_tokens"]) : Long(usage["output_tokens"]);
        if (usage["cost"] is JsonValue cv && cv.TryGetValue<double>(out double c)) cost = c;
        else if (usage["total_cost"] is JsonValue tv && tv.TryGetValue<double>(out double tc)) cost = tc;
    }

    static long Long(JsonNode? node)
    {
        if (node is JsonValue v)
        {
            if (v.TryGetValue<long>(out long l)) return l;
            if (v.TryGetValue<int>(out int i)) return i;
            if (v.TryGetValue<double>(out double d)) return (long)d;
        }
        return 0;
    }

    public override Task InterruptAsync(CancellationToken ct)
    {
        try { current?.Cancel(); } catch { }
        return Task.CompletedTask;
    }

    public override ValueTask DisposeAsync()
    {
        try { current?.Cancel(); } catch { }
        http.Dispose();
        return ValueTask.CompletedTask;
    }
}

internal static class AiHistoryStore
{
    internal static string Save(DesktopState state, string? existingId, string title, string provider, string target,
        string project, string sessionId, string transcript, long inputTokens, long outputTokens, double? costUsd)
    {
        string id = string.IsNullOrWhiteSpace(existingId) ? Guid.NewGuid().ToString("N") : existingId;
        string encrypted = SecretProtector.Protect(transcript);
        var entry = new AiConversation(id, title.Length > 120 ? title[..120] : title, provider, target, project, sessionId,
            DateTimeOffset.UtcNow.ToUnixTimeMilliseconds(), encrypted);
        int index = state.AiHistory.FindIndex(c => c.Id == id);
        if (index >= 0) state.AiHistory[index] = entry; else state.AiHistory.Insert(0, entry);
        if (state.AiHistory.Count > 100) state.AiHistory.RemoveRange(100, state.AiHistory.Count - 100);
        state.AiTotalInputTokens += Math.Max(0, inputTokens);
        state.AiTotalOutputTokens += Math.Max(0, outputTokens);
        state.AiTotalCostUsd += Math.Max(0, costUsd ?? 0);
        return id;
    }

    internal static string LoadTranscript(AiConversation conversation) => SecretProtector.Unprotect(conversation.EncryptedTranscript);
}
