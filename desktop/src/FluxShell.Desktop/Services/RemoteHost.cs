using System.Collections.Concurrent;
using System.Diagnostics;
using System.IO;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Runtime.InteropServices;
using System.Security.Cryptography.X509Certificates;
using System.Text;
using System.Text.Json;
using System.Text.Json.Nodes;
using System.Windows;
using System.Windows.Media;
using System.Windows.Media.Imaging;

namespace FluxShell.Desktop.Services;

internal sealed class RemoteMonitorInfo
{
    public int Id { get; set; }
    public int X { get; set; }
    public int Y { get; set; }
    public int W { get; set; }
    public int H { get; set; }
    public bool Primary { get; set; }
}

/// <summary>GDI screen capture + JPEG encoding + SendInput keyboard/mouse injection for FluxShell Remote host (Windows only, current user session).</summary>
internal static class RemoteNative
{
    [StructLayout(LayoutKind.Sequential)] struct BITMAPINFOHEADER
    {
        public uint biSize; public int biWidth, biHeight; public ushort biPlanes, biBitCount; public uint biCompression, biSizeImage;
        public int biXPelsPerMeter, biYPelsPerMeter; public uint biClrUsed, biClrImportant;
    }
    [StructLayout(LayoutKind.Sequential)] struct RECT { public int Left, Top, Right, Bottom; }
    [StructLayout(LayoutKind.Sequential)] struct MONITORINFO { public int cbSize; public RECT rcMonitor; public RECT rcWork; public uint dwFlags; }
    delegate bool MonitorEnumProc(IntPtr hMonitor, IntPtr hdc, ref RECT rect, IntPtr data);

    [DllImport("user32.dll")] static extern IntPtr GetDC(IntPtr hWnd);
    [DllImport("user32.dll")] static extern int ReleaseDC(IntPtr hWnd, IntPtr hDC);
    [DllImport("user32.dll")] static extern bool EnumDisplayMonitors(IntPtr hdc, IntPtr clip, MonitorEnumProc proc, IntPtr data);
    [DllImport("user32.dll")] static extern bool GetMonitorInfo(IntPtr hMonitor, ref MONITORINFO info);
    [DllImport("user32.dll")] static extern bool SetCursorPos(int x, int y);
    [DllImport("user32.dll", SetLastError = true)] static extern uint SendInput(uint count, INPUT[] inputs, int size);
    [DllImport("user32.dll")] static extern uint MapVirtualKey(uint code, uint mapType);
    [DllImport("gdi32.dll")] static extern IntPtr CreateCompatibleDC(IntPtr hdc);
    [DllImport("gdi32.dll")] static extern IntPtr CreateCompatibleBitmap(IntPtr hdc, int w, int h);
    [DllImport("gdi32.dll")] static extern IntPtr SelectObject(IntPtr hdc, IntPtr obj);
    [DllImport("gdi32.dll")] static extern bool BitBlt(IntPtr dst, int x, int y, int w, int h, IntPtr src, int sx, int sy, uint rop);
    [DllImport("gdi32.dll")] static extern bool DeleteObject(IntPtr obj);
    [DllImport("gdi32.dll")] static extern bool DeleteDC(IntPtr hdc);
    [DllImport("gdi32.dll")] static extern int GetDIBits(IntPtr hdc, IntPtr hbm, uint start, uint lines, [Out] byte[] bits, ref BITMAPINFOHEADER bmi, uint usage);
    [DllImport("kernel32.dll")] static extern ulong GetTickCount64();
    [DllImport("kernel32.dll")] static extern bool GetSystemTimes(out long idle, out long kernel, out long user);

    [StructLayout(LayoutKind.Sequential)] struct MOUSEINPUT { public int dx, dy; public uint mouseData, dwFlags, time; public IntPtr dwExtraInfo; }
    [StructLayout(LayoutKind.Sequential)] struct KEYBDINPUT { public ushort wVk, wScan; public uint dwFlags, time; public IntPtr dwExtraInfo; }
    [StructLayout(LayoutKind.Explicit)] struct INPUTUNION { [FieldOffset(0)] public MOUSEINPUT mi; [FieldOffset(0)] public KEYBDINPUT ki; }
    [StructLayout(LayoutKind.Sequential)] struct INPUT { public uint type; public INPUTUNION u; }

    const uint INPUT_MOUSE = 0, INPUT_KEYBOARD = 1;
    const uint MOUSEEVENTF_LEFTDOWN = 0x0002, MOUSEEVENTF_LEFTUP = 0x0004, MOUSEEVENTF_RIGHTDOWN = 0x0008, MOUSEEVENTF_RIGHTUP = 0x0010;
    const uint MOUSEEVENTF_MIDDLEDOWN = 0x0020, MOUSEEVENTF_MIDDLEUP = 0x0040, MOUSEEVENTF_WHEEL = 0x0800;
    const uint KEYEVENTF_KEYUP = 0x0002, KEYEVENTF_UNICODE = 0x0004;

    internal static List<RemoteMonitorInfo> Monitors()
    {
        var list = new List<RemoteMonitorInfo>();
        try
        {
            EnumDisplayMonitors(IntPtr.Zero, IntPtr.Zero, (IntPtr h, IntPtr hdc, ref RECT r, IntPtr d) =>
            {
                var info = new MONITORINFO { cbSize = Marshal.SizeOf<MONITORINFO>() };
                if (GetMonitorInfo(h, ref info))
                {
                    var m = new RemoteMonitorInfo { Id = list.Count, X = info.rcMonitor.Left, Y = info.rcMonitor.Top, W = info.rcMonitor.Right - info.rcMonitor.Left, H = info.rcMonitor.Bottom - info.rcMonitor.Top, Primary = (info.dwFlags & 1) != 0 };
                    list.Add(m);
                }
                return true;
            }, IntPtr.Zero);
        }
        catch { /* ignore */ }
        if (list.Count == 0) list.Add(new RemoteMonitorInfo { Id = 0, X = 0, Y = 0, W = 1920, H = 1080, Primary = true });
        return list;
    }

    /// <summary>Captures a monitor region (optionally downscaled) and returns JPEG bytes. Returns null when the capture failed.</summary>
    internal static (byte[] Jpeg, int W, int H)? CaptureJpeg(RemoteMonitorInfo mon, int maxWidth, int quality)
    {
        int w = Math.Max(1, mon.W), h = Math.Max(1, mon.H);
        IntPtr screenDc = IntPtr.Zero, memDc = IntPtr.Zero, bmp = IntPtr.Zero, old = IntPtr.Zero;
        try
        {
            screenDc = GetDC(IntPtr.Zero);
            memDc = CreateCompatibleDC(screenDc);
            bmp = CreateCompatibleBitmap(screenDc, w, h);
            old = SelectObject(memDc, bmp);
            if (!BitBlt(memDc, 0, 0, w, h, screenDc, mon.X, mon.Y, 0x00CC0020)) return null;
            var bmi = new BITMAPINFOHEADER { biSize = (uint)Marshal.SizeOf<BITMAPINFOHEADER>(), biWidth = w, biHeight = -h, biPlanes = 1, biBitCount = 32, biCompression = 0 };
            byte[] pixels = new byte[w * h * 4];
            if (GetDIBits(memDc, bmp, 0, (uint)h, pixels, ref bmi, 0) == 0) return null;
            var source = BitmapSource.Create(w, h, 96, 96, PixelFormats.Bgra32, null, pixels, w * 4);
            BitmapSource output = source;
            int outW = w, outH = h;
            if (maxWidth > 0 && maxWidth < w)
            {
                double scale = (double)maxWidth / w;
                outW = maxWidth; outH = Math.Max(1, (int)Math.Round(h * scale));
                var scaled = new TransformedBitmap(source, new ScaleTransform(scale, scale));
                scaled.Freeze();
                output = scaled;
            }
            var encoder = new JpegBitmapEncoder { QualityLevel = Math.Clamp(quality, 10, 95) };
            encoder.Frames.Add(BitmapFrame.Create(output));
            using var ms = new MemoryStream();
            encoder.Save(ms);
            return (ms.ToArray(), outW, outH);
        }
        catch { return null; }
        finally
        {
            try { if (old != IntPtr.Zero) SelectObject(memDc, old); } catch { }
            try { if (bmp != IntPtr.Zero) DeleteObject(bmp); } catch { }
            try { if (memDc != IntPtr.Zero) DeleteDC(memDc); } catch { }
            try { if (screenDc != IntPtr.Zero) ReleaseDC(IntPtr.Zero, screenDc); } catch { }
        }
    }

    internal static void MouseMove(RemoteMonitorInfo mon, int nx, int ny)
    {
        int x = mon.X + (int)Math.Round(Math.Clamp(nx, 0, 65535) / 65535.0 * (mon.W - 1));
        int y = mon.Y + (int)Math.Round(Math.Clamp(ny, 0, 65535) / 65535.0 * (mon.H - 1));
        SetCursorPos(x, y);
    }

    internal static void MouseButton(string button, bool down)
    {
        uint flag = button switch
        {
            "r" => down ? MOUSEEVENTF_RIGHTDOWN : MOUSEEVENTF_RIGHTUP,
            "m" => down ? MOUSEEVENTF_MIDDLEDOWN : MOUSEEVENTF_MIDDLEUP,
            _ => down ? MOUSEEVENTF_LEFTDOWN : MOUSEEVENTF_LEFTUP
        };
        Send(new[] { new INPUT { type = INPUT_MOUSE, u = new INPUTUNION { mi = new MOUSEINPUT { dwFlags = flag } } } });
    }

    internal static void MouseWheel(int delta)
    {
        Send(new[] { new INPUT { type = INPUT_MOUSE, u = new INPUTUNION { mi = new MOUSEINPUT { dwFlags = MOUSEEVENTF_WHEEL, mouseData = unchecked((uint)delta) } } } });
    }

    internal static void Key(int vk, bool down)
    {
        if (vk is <= 0 or > 255) return;
        ushort scan = (ushort)MapVirtualKey((uint)vk, 0);
        uint flags = down ? 0u : KEYEVENTF_KEYUP;
        if (vk is 0x21 or 0x22 or 0x23 or 0x24 or 0x25 or 0x26 or 0x27 or 0x28 or 0x2D or 0x2E) flags |= 0x0001; // extended keys
        Send(new[] { new INPUT { type = INPUT_KEYBOARD, u = new INPUTUNION { ki = new KEYBDINPUT { wVk = (ushort)vk, wScan = scan, dwFlags = flags } } } });
    }

    internal static void Text(string text)
    {
        if (string.IsNullOrEmpty(text) || text.Length > 2000) return;
        var inputs = new List<INPUT>(text.Length * 2);
        foreach (char c in text)
        {
            inputs.Add(new INPUT { type = INPUT_KEYBOARD, u = new INPUTUNION { ki = new KEYBDINPUT { wScan = c, dwFlags = KEYEVENTF_UNICODE } } });
            inputs.Add(new INPUT { type = INPUT_KEYBOARD, u = new INPUTUNION { ki = new KEYBDINPUT { wScan = c, dwFlags = KEYEVENTF_UNICODE | KEYEVENTF_KEYUP } } });
        }
        Send(inputs.ToArray());
    }

    static void Send(INPUT[] inputs) { try { SendInput((uint)inputs.Length, inputs, Marshal.SizeOf<INPUT>()); } catch { } }

    // ---- host stats ----
    static long lastIdle, lastKernel, lastUser; static readonly object cpuGate = new();
    internal static double CpuPercent()
    {
        lock (cpuGate)
        {
            if (!GetSystemTimes(out long idle, out long kernel, out long user)) return 0;
            long dIdle = idle - lastIdle, dKernel = kernel - lastKernel, dUser = user - lastUser;
            lastIdle = idle; lastKernel = kernel; lastUser = user;
            long total = dKernel + dUser;
            if (total <= 0) return 0;
            return Math.Round(Math.Clamp(1.0 - (double)dIdle / total, 0, 1) * 100, 1);
        }
    }

    [StructLayout(LayoutKind.Sequential)] class MEMORYSTATUSEX { public uint dwLength = (uint)Marshal.SizeOf(typeof(MEMORYSTATUSEX)); public uint dwMemoryLoad; public ulong ullTotalPhys, ullAvailPhys, ullTotalPageFile, ullAvailPageFile, ullTotalVirtual, ullAvailVirtual, ullAvailExtendedVirtual; }
    [DllImport("kernel32.dll", SetLastError = true)] static extern bool GlobalMemoryStatusEx([In, Out] MEMORYSTATUSEX lpBuffer);
    internal static (ulong totalMb, ulong usedMb) Memory()
    {
        try { var m = new MEMORYSTATUSEX(); if (GlobalMemoryStatusEx(m)) return (m.ullTotalPhys / 1048576, (m.ullTotalPhys - m.ullAvailPhys) / 1048576); } catch { }
        return (0, 0);
    }
    internal static long UptimeSeconds() => (long)(GetTickCount64() / 1000);
}

internal sealed class RemoteSessionRequest
{
    internal string DeviceId { get; init; } = "";
    internal string DeviceName { get; init; } = "";
    internal string SessionId { get; init; } = "";
    internal string[] Requested { get; init; } = [];
    internal string[] Available { get; init; } = [];
    internal int TimeoutMs { get; init; } = 60000;
}

internal sealed class HostRemoteSession
{
    internal string SessionId { get; init; } = "";
    internal string DeviceId { get; init; } = "";
    internal string DeviceName { get; init; } = "";
    internal HashSet<string> Granted { get; } = new(StringComparer.Ordinal);
    internal bool ViaRelay { get; set; }
    internal long StartedAt { get; set; }
    internal long BytesSent;
    internal int Monitor { get; set; }
    internal int Fps { get; set; } = 10;
    internal int Quality { get; set; } = 60;
    internal int MaxWidth { get; set; } = 1280;
    internal bool ViewOnly { get; set; }
    internal bool ViewOnlyRequested { get; set; }
    internal long LastSeen { get; set; }
    internal long Seq { get; set; }
    internal long LastSentFrame { get; set; }
    internal CancellationTokenSource Cts { get; } = new();
    internal bool Ended;
    internal readonly Dictionary<string, ConPty> Terminals = new(StringComparer.Ordinal);
    internal readonly Dictionary<string, FileStream> Uploads = new(StringComparer.Ordinal);
    internal Window? Indicator;
}

/// <summary>FluxShell Remote host: disabled by default; per-device permissions + on-device confirmation; E2EE envelopes only.</summary>
internal sealed class RemoteHostService : IDisposable
{
    internal const int DefaultPort = 47824;
    readonly IRemoteHostShell shell;
    readonly V2Identity identity;
    readonly V2ReplayGuard replay;
    readonly V2Engine engine;
    readonly Func<string, SyncDevice?> lookupTrusted;
    readonly LanV2Listener? listener;
    readonly object gate = new();
    readonly Dictionary<string, HostRemoteSession> sessions = new(StringComparer.Ordinal);
    readonly Dictionary<string, List<string>> lanOutbox = new(StringComparer.Ordinal);
    readonly List<Timer> timers = [];
    bool disposed;

    internal int Port { get; }
    internal Func<SyncDevice, string, Task>? RelaySender { get; set; }
    internal IReadOnlyList<HostRemoteSession> ActiveSessions { get { lock (gate) return sessions.Values.ToList(); } }
    internal event Action? SessionsChanged;

    internal RemoteHostService(IRemoteHostShell shell, V2Identity identity, V2ReplayGuard replay, V2Engine engine, X509Certificate2 tlsCertificate, Func<string, SyncDevice?> lookupTrusted, int port = DefaultPort)
    {
        this.shell = shell; this.identity = identity; this.replay = replay; this.engine = engine; this.lookupTrusted = lookupTrusted;
        try { listener = new LanV2Listener(tlsCertificate, port, OnLanRequest); }
        catch (SocketException) { listener = new LanV2Listener(tlsCertificate, 0, OnLanRequest); }
        Port = listener.Port;
    }

    void RunOnUi(Action action) { if (shell.Dispatcher.CheckAccess()) action(); else shell.Dispatcher.Invoke(action); }
    T RunOnUi<T>(Func<T> func) => shell.Dispatcher.CheckAccess() ? func() : shell.Dispatcher.Invoke(func);

    string OnLanRequest(string json, string remoteHost)
    {
        try
        {
            using var doc = JsonDocument.Parse(json);
            var root = doc.RootElement;
            if (!root.TryGetProperty("op", out var op) || op.GetString() != "remote")
            {
                string badOp = root.TryGetProperty("op", out var opEl) && opEl.ValueKind == JsonValueKind.String ? (opEl.GetString() ?? "") : "(none)";
                RemoteDiagnostics.Add($"LAN :{Port}: неизвестная операция '{badOp}' — это порт Remote; синхронизация и привязка работают на порту 47823");
                return "{\"ok\":false,\"error\":\"unknown_operation\"}";
            }
            if (!root.TryGetProperty("envelopes", out var arr) || arr.ValueKind != JsonValueKind.Array)
            {
                RemoteDiagnostics.Add($"LAN :{Port}: некорректный запрос Remote (нет массива envelopes)");
                return "{\"ok\":false,\"error\":\"bad_request\"}";
            }
            string? peerId = null;
            lock (gate)
            {
                string lastOpenError = "";
                foreach (var envEl in arr.EnumerateArray())
                {
                    var opened = OpenIncoming(envEl.GetRawText(), out string openError);
                    if (opened is null) { lastOpenError = openError; continue; }
                    peerId = opened.Value.Device.Id;
                    ProcessPayload(opened.Value.Device, opened.Value.SessionId, opened.Value.Payload, viaRelay: false);
                }
                if (peerId is null)
                {
                    RemoteDiagnostics.Add($"LAN :{Port}: запрос Remote отклонён ({lastOpenError})");
                    return "{\"ok\":false,\"error\":\"untrusted_device\"}";
                }
                var outbound = DrainOutbox(peerId);
                var response = new JsonObject { ["ok"] = true, ["envelopes"] = new JsonArray(outbound.Select(o => (JsonNode)JsonNode.Parse(o)!).ToArray()) };
                return response.ToJsonString();
            }
        }
        catch { return "{\"ok\":false,\"error\":\"internal_error\"}"; }
    }

    (SyncDevice Device, string SessionId, JsonObject Payload)? OpenIncoming(string envJson, out string error)
    {
        error = "";
        var env = V2Envelope.TryParse(envJson);
        if (env is null || env.V != 2) { error = "bad_envelope"; return null; }
        if (env.Purpose != V2Crypto.PurposeRemote) { error = "bad_purpose"; return null; }
        var device = lookupTrusted(env.From);
        if (device is null) { error = "untrusted_device"; return null; }
        if (!device.HasV2Keys) { error = "peer_not_v2"; return null; }
        byte[] plain;
        try { plain = V2Crypto.Open(identity, env, device.SignPub); }
        catch (V2Exception e) { error = e.Code; return null; }
        if (!replay.TryAccept(env.From, V2Crypto.PurposeRemote, env.Seq, env.Id)) { error = "replayed"; return null; }
        try
        {
            var payload = JsonNode.Parse(Encoding.UTF8.GetString(plain)) as JsonObject;
            if (payload is null) { error = "bad_payload"; return null; }
            return (device, payload["sessionId"]?.GetValue<string>() ?? "", payload);
        }
        catch { error = "bad_payload"; return null; }
    }

    /// <summary>Entry point for remote envelopes arriving from the Relay channel.</summary>
    internal void HandleRelayEnvelope(string envJson)
    {
        var opened = OpenIncoming(envJson, out string relayOpenError);
        if (opened is null)
        {
            if (relayOpenError is not ("untrusted_device" or "replayed")) RemoteDiagnostics.Add($"Relay: конверт Remote отклонён ({relayOpenError})");
            return;
        }
        lock (gate)
        {
            var active = sessions.Values.FirstOrDefault(s => s.DeviceId == opened.Value.Device.Id && !s.Ended);
            if (active is not null) active.ViaRelay = true;
            ProcessPayload(opened.Value.Device, opened.Value.SessionId, opened.Value.Payload, viaRelay: true);
        }
    }

    internal void PermissionsChanged(string deviceId)
    {
        lock (gate)
        {
            foreach (var s in sessions.Values.Where(s => s.DeviceId == deviceId && !s.Ended).ToList())
            {
                var device = lookupTrusted(deviceId);
                if (device is null || !device.RemoteAllowed) { DisconnectSession(deviceId, "permissions_revoked"); continue; }
                s.Granted.RemoveWhere(g => !device.HasPermission(g));
                if (s.Granted.Count == 0) DisconnectSession(deviceId, "permissions_revoked");
                else Push(device, s, new JsonObject { ["t"] = "auth-result", ["ok"] = true, ["sessionId"] = s.SessionId, ["granted"] = new JsonArray(s.Granted.Select(g => (JsonNode)JsonValue.Create(g)!).ToArray()), ["monitors"] = MonitorsJson(), ["host"] = HostInfoJson() });
            }
        }
    }

    internal bool IsSessionActive(string deviceId) { lock (gate) return sessions.Values.Any(s => s.DeviceId == deviceId && !s.Ended); }
    internal void DisconnectAllSessions(string reason) { foreach (var s in ActiveSessions) EndSession(s, reason, notifyPeer: true); }

    internal void DisconnectSession(string deviceId, string reason = "local_disconnect")
    {
        HostRemoteSession? s;
        lock (gate) s = sessions.Values.FirstOrDefault(x => x.DeviceId == deviceId && !x.Ended);
        if (s is null) return;
        EndSession(s, reason, notifyPeer: true);
    }

    void ProcessPayload(SyncDevice device, string sessionId, JsonObject payload, bool viaRelay)
    {
        string t = payload["t"]?.GetValue<string>() ?? "";
        HostRemoteSession? session = null;
        lock (gate)
        {
            if (t == "hello")
            {
                session = StartSession(device, sessionId, payload, viaRelay);
                return;
            }
            session = sessions.Values.FirstOrDefault(s => s.DeviceId == device.Id && !s.Ended);
            if (session is null) return;
            session.LastSeen = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
            if (session.SessionId != sessionId && sessionId.Length > 0) return;
            if (session.ViaRelay != viaRelay) session.ViaRelay = viaRelay;
        }
        try
        {
            switch (t)
            {
                case "ping": Push(device, session, new JsonObject { ["t"] = "pong", ["ts"] = payload["ts"]?.DeepClone(), ["sessionId"] = session.SessionId }); break;
                case "config": ApplyConfig(device, session, payload); break;
                case "input": ApplyInput(device, session, payload); break;
                case "monitors": Push(device, session, new JsonObject { ["t"] = "monitors", ["sessionId"] = session.SessionId, ["monitors"] = MonitorsJson() }); break;
                case "clipboard-get": HandleClipboardGet(device, session); break;
                case "clipboard-set": HandleClipboardSet(device, session, payload); break;
                case "sysinfo": Push(device, session, BuildSysInfo(session)); break;
                case "proc-list": Push(device, session, BuildProcessList(session)); break;
                case "proc-start": HandleProcessStart(device, session, payload); break;
                case "proc-stop": HandleProcessStop(device, session, payload); break;
                case "power": HandlePower(device, session, payload); break;
                case "file-list": HandleFileList(device, session, payload); break;
                case "file-get": HandleFileGet(device, session, payload); break;
                case "file-put-start": HandleFilePutStart(device, session, payload); break;
                case "file-put-chunk": HandleFilePutChunk(device, session, payload); break;
                case "term-open": HandleTermOpen(device, session, payload); break;
                case "term-input": HandleTermInput(session, payload); break;
                case "term-resize": HandleTermResize(session, payload); break;
                case "term-close": HandleTermClose(session, payload); break;
                case "disconnect": EndSession(session, "peer_disconnect", notifyPeer: false); break;
            }
        }
        catch { /* malformed payloads never crash the host */ }
    }

    HostRemoteSession? StartSession(SyncDevice device, string sessionId, JsonObject payload, bool viaRelay)
    {
        RemoteDiagnostics.Add($"Запрос сеанса Remote от «{device.Name}» ({(viaRelay ? "relay" : "lan")}), запрошено: {string.Join(", ", payload["caps"] as JsonArray is { } ca ? ca.Select(c => c?.GetValue<string>() ?? "") : [])}");
        if (!shell.State.RemoteEnabled) { RemoteDiagnostics.Add("Отказ: удалённое управление выключено на этом компьютере"); return null; }
        if (!device.RemoteAllowed) { RemoteDiagnostics.Add("Отказ: устройству не разрешено удалённое управление"); RejectHello(device, sessionId, "remote_not_allowed", viaRelay); return null; }
        if (sessionId.Length is < 8 or > 64) return null;
        var requested = (payload["caps"] as JsonArray)?.Select(c => c?.GetValue<string>() ?? "").Where(RemotePermissions.IsKnown).Distinct().ToArray() ?? [];
        var allowed = RemotePermissions.All.Where(p => device.HasPermission(p)).ToArray();
        var granted = requested.Where(p => allowed.Contains(p)).ToArray();
        if (granted.Length == 0) { RemoteDiagnostics.Add("Отказ: на компьютере не выдано ни одного из запрошенных разрешений"); RejectHello(device, sessionId, "no_permission", viaRelay); return null; }
        if (granted.Contains("input") && !granted.Contains("screen") && requested.Contains("screen")) { /* input-only is allowed for terminal-less control */ }
        string list = string.Join(", ", granted.Select(p => DevicesLabel(p)));
        bool accepted = RunOnUi(() => shell.Confirm(shell.T("Запрос удалённого управления", "Remote control request"),
            shell.T($"Устройство «{device.Name}» запрашивает удалённое управление.\n\nРазрешения: {list}\nОтпечаток: {V2Crypto.DisplayFingerprint(device.Fingerprint)}\n\nПодтвердить сеанс? Отключить можно в любой момент в разделе FluxShell Remote и в индикаторе сеанса.",
                $"Device \"{device.Name}\" requests remote control.\n\nPermissions: {list}\nFingerprint: {V2Crypto.DisplayFingerprint(device.Fingerprint)}\n\nApprove this session? You can disconnect at any time in FluxShell Remote or the session indicator."),
            shell.T("Разрешить сеанс", "Allow session")));
        if (!accepted)
        {
            RemoteDiagnostics.Add($"Сеанс с «{device.Name}» отклонён пользователем на компьютере");
            RejectHello(device, sessionId, "denied_by_user", viaRelay);
            lock (gate)
            {
                long now = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
                shell.State.RemoteHistory.Insert(0, new RemoteHistoryEntry(now, device.Name, "incoming", "denied", list, 0, 0, viaRelay ? "relay" : "lan"));
                TrimHistory(); RunOnUi(() => shell.SaveState()); SessionsChanged?.Invoke();
            }
            return null;
        }
        // Re-check permissions after the user confirmation (they may have been revoked while the dialog was open).
        var current = lookupTrusted(device.Id);
        if (current is null || !current.RemoteAllowed) { RejectHello(device, sessionId, "remote_not_allowed", viaRelay); return null; }
        granted = granted.Where(current.HasPermission).ToArray();
        if (granted.Length == 0) { RejectHello(device, sessionId, "no_permission", viaRelay); return null; }
        var s = new HostRemoteSession
        {
            SessionId = sessionId, DeviceId = current.Id, DeviceName = current.Name, ViaRelay = viaRelay, StartedAt = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds(),
            LastSeen = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds(), ViewOnly = !granted.Contains("input") || payload["viewOnly"]?.GetValue<bool>() == true, Fps = 8, Quality = 55
        };
        foreach (var g in granted) s.Granted.Add(g);
        sessions[current.Id] = s;
        if (s.Granted.Contains("screen"))
        {
            var timer = new Timer(_ => CaptureFrame(current, s), null, 100, 60);
            timers.Add(timer);
            CaptureLoopAsync(current, s);
        }
        ShowIndicator(current, s);
        RemoteDiagnostics.Add($"Сеанс с «{current.Name}» разрешён ({(viaRelay ? "relay" : "lan")}), выдано: {string.Join(", ", granted)}");
        RunOnUi(() => shell.Notify(shell.T("Удалённый сеанс начат", "Remote session started"), $"{current.Name} · {list}"));
        lock (gate)
        {
            shell.State.RemoteHistory.Insert(0, new RemoteHistoryEntry(s.StartedAt, current.Name, "incoming", "active", list, 0, 0, viaRelay ? "relay" : "lan"));
            TrimHistory(); RunOnUi(() => shell.SaveState());
        }
        SessionsChanged?.Invoke();
        var result = new JsonObject
        {
            ["t"] = "auth-result", ["ok"] = true, ["sessionId"] = s.SessionId, ["granted"] = new JsonArray(granted.Select(g => (JsonNode)JsonValue.Create(g)!).ToArray()),
            ["monitors"] = MonitorsJson(), ["host"] = HostInfoJson(), ["viewOnly"] = s.ViewOnly
        };
        Push(current, s, result);
        return s;
    }

    void RejectHello(SyncDevice device, string sessionId, string error, bool viaRelay)
    {
        var payload = new JsonObject { ["t"] = "auth-result", ["ok"] = false, ["sessionId"] = sessionId, ["error"] = error };
        var env = engine.SealFor(device, V2Crypto.PurposeRemote, Encoding.UTF8.GetBytes(payload.ToJsonString()));
        string envJson = env.ToJson();
        if (viaRelay) { var sender = RelaySender; if (sender is not null) _ = Task.Run(async () => { try { await sender(device, envJson); } catch { } }); }
        else lock (gate) { if (!lanOutbox.TryGetValue(device.Id, out var list)) lanOutbox[device.Id] = list = []; if (list.Count < 8) list.Add(envJson); }
    }

    static string DevicesLabel(string p) => p switch
    {
        "screen" => "экран/screen", "input" => "ввод/input", "terminal" => "терминал/terminal", "files-read" => "чтение файлов/files-read", "files-write" => "запись файлов/files-write",
        "clipboard" => "буфер/clipboard", "programs" => "программы/programs", "power" => "питание/power", "monitoring" => "мониторинг/monitoring", _ => p
    };

    void ApplyConfig(SyncDevice device, HostRemoteSession s, JsonObject payload)
    {
        if (payload["monitor"] is JsonValue mv && mv.TryGetValue<int>(out int mon)) s.Monitor = Math.Max(0, mon);
        if (payload["fps"] is JsonValue fv && fv.TryGetValue<int>(out int fps)) s.Fps = Math.Clamp(fps, 1, 30);
        if (payload["quality"] is JsonValue qv && qv.TryGetValue<int>(out int q)) s.Quality = Math.Clamp(q, 20, 90);
        if (payload["scale"] is JsonValue sv && sv.TryGetValue<double>(out double sc)) s.MaxWidth = (int)Math.Clamp(1920 * sc, 480, 1920);
        if (payload["viewOnly"] is JsonValue vv && vv.TryGetValue<bool>(out bool vo)) s.ViewOnly = vo || !s.Granted.Contains("input");
        var monitors = RemoteNative.Monitors();
        if (s.Monitor >= monitors.Count) s.Monitor = 0;
    }

    void ApplyInput(SyncDevice device, HostRemoteSession s, JsonObject payload)
    {
        if (!s.Granted.Contains("input") || s.ViewOnly) return;
        string k = payload["k"]?.GetValue<string>() ?? "";
        var monitors = RemoteNative.Monitors();
        int mi = Math.Clamp(s.Monitor, 0, monitors.Count - 1);
        switch (k)
        {
            case "mm":
                RemoteNative.MouseMove(monitors[mi], payload["x"]?.GetValue<int>() ?? 0, payload["y"]?.GetValue<int>() ?? 0); break;
            case "mb":
                RemoteNative.MouseButton(payload["b"]?.GetValue<string>() ?? "l", payload["down"]?.GetValue<bool>() == true); break;
            case "wheel":
                RemoteNative.MouseWheel(payload["delta"]?.GetValue<int>() ?? 0); break;
            case "key":
                RemoteNative.Key(payload["vk"]?.GetValue<int>() ?? 0, payload["down"]?.GetValue<bool>() == true); break;
            case "text":
                RemoteNative.Text(payload["text"]?.GetValue<string>() ?? ""); break;
        }
    }

    static JsonArray MonitorsJson()
    {
        var arr = new JsonArray();
        foreach (var m in RemoteNative.Monitors()) arr.Add(new JsonObject { ["id"] = m.Id, ["x"] = m.X, ["y"] = m.Y, ["w"] = m.W, ["h"] = m.H, ["primary"] = m.Primary });
        return arr;
    }
    JsonObject HostInfoJson() => new()
    {
        ["name"] = shell.State.DeviceName, ["os"] = "Windows", ["app"] = "FluxShell " + shell.AppVersion, ["user"] = Environment.UserName,
        ["port"] = Port, ["deviceId"] = identity.DeviceId, ["fingerprint"] = identity.Fingerprint, ["remote"] = true
    };

    void Push(SyncDevice device, HostRemoteSession s, JsonObject payload)
    {
        payload["sessionId"] = s.SessionId;
        V2Envelope env;
        try { env = engine.SealFor(device, V2Crypto.PurposeRemote, Encoding.UTF8.GetBytes(payload.ToJsonString())); }
        catch { return; }
        string json = env.ToJson();
        Interlocked.Add(ref s.BytesSent, json.Length);
        if (s.ViaRelay)
        {
            var sender = RelaySender;
            if (sender is null) return;
            _ = Task.Run(async () => { try { await sender(device, json); } catch { } });
            return;
        }
        lock (gate)
        {
            if (!lanOutbox.TryGetValue(device.Id, out var list)) lanOutbox[device.Id] = list = [];
            bool isFrame = payload["t"]?.GetValue<string>() == "frame";
            if (isFrame)
            {
                // keep the LAN queue fresh: drop the oldest queued frames if the viewer is slow
                int frames = list.Count(x => x.Contains("\"t\":\"frame\""));
                if (frames >= 3) { int idx = list.FindIndex(x => x.Contains("\"t\":\"frame\"")); if (idx >= 0) list.RemoveAt(idx); }
                if (list.Count > 24) list.RemoveRange(0, list.Count - 16);
            }
            list.Add(json);
        }
    }

    List<string> DrainOutbox(string deviceId)
    {
        if (!lanOutbox.TryGetValue(deviceId, out var list)) return [];
        var copy = list.Take(32).ToList();
        list.RemoveRange(0, copy.Count);
        return copy;
    }

    void CaptureLoopAsync(SyncDevice device, HostRemoteSession s)
    {
        var ct = s.Cts.Token;
        _ = Task.Run(async () =>
        {
            while (!ct.IsCancellationRequested && !s.Ended)
            {
                try { await Task.Delay(Math.Clamp(1000 / Math.Max(1, s.Fps), 30, 1000), ct); } catch { break; }
            }
        });
    }

    // One shared capture pump: called by a periodic timer per session (frame pacing via fps field).
    void CaptureFrame(SyncDevice device, HostRemoteSession s)
    {
        if (s.Ended || !s.Granted.Contains("screen")) return;
        long now = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        int interval = Math.Clamp(1000 / Math.Max(1, s.Fps), 33, 1000);
        if (now - s.LastSentFrame < interval - 5) return;
        s.LastSentFrame = now;
        var monitors = RemoteNative.Monitors();
        int mi = Math.Clamp(s.Monitor, 0, monitors.Count - 1);
        var sw = Stopwatch.StartNew();
        var cap = RemoteNative.CaptureJpeg(monitors[mi], s.MaxWidth, s.Quality);
        if (cap is null) return;
        var payload = new JsonObject { ["t"] = "frame", ["monitor"] = mi, ["w"] = cap.Value.W, ["h"] = cap.Value.H, ["seq"] = ++s.Seq, ["fmt"] = "jpeg", ["data"] = Convert.ToBase64String(cap.Value.Jpeg) };
        Push(device, s, payload);
        sw.Stop();
        // adaptive quality: if encoding+capture takes longer than the frame budget, reduce quality; recover slowly.
        if (sw.ElapsedMilliseconds > interval) s.Quality = Math.Max(30, s.Quality - 5);
        else if (sw.ElapsedMilliseconds < interval / 3) s.Quality = Math.Min(75, s.Quality + 1);
    }

    void HandleClipboardGet(SyncDevice device, HostRemoteSession s)
    {
        if (!s.Granted.Contains("clipboard")) return;
        string text = RunOnUi(() => { try { return Clipboard.ContainsText() ? Clipboard.GetText() : ""; } catch { return ""; } });
        Push(device, s, new JsonObject { ["t"] = "clip", ["text"] = text.Length > 100000 ? text[..100000] : text });
    }
    void HandleClipboardSet(SyncDevice device, HostRemoteSession s, JsonObject payload)
    {
        if (!s.Granted.Contains("clipboard")) return;
        string text = payload["text"]?.GetValue<string>() ?? "";
        if (text.Length > 100000) return;
        RunOnUi(() => { try { Clipboard.SetText(text); } catch { } });
    }

    JsonObject BuildSysInfo(HostRemoteSession s)
    {
        var (totalMb, usedMb) = RemoteNative.Memory();
        var disks = new JsonArray();
        try
        {
            foreach (var d in DriveInfo.GetDrives().Where(d => d.IsReady && d.DriveType == DriveType.Fixed))
                disks.Add(new JsonObject { ["name"] = d.Name, ["totalGb"] = Math.Round(d.TotalSize / 1073741824.0, 1), ["freeGb"] = Math.Round(d.AvailableFreeSpace / 1073741824.0, 1) });
        }
        catch { }
        long rx = 0, tx = 0;
        try { foreach (var ni in NetworkInterface.GetAllNetworkInterfaces()) { var st = ni.GetIPv4Statistics(); rx += st.BytesReceived; tx += st.BytesSent; } } catch { }
        int procs = 0; try { procs = Process.GetProcesses().Length; } catch { }
        return new JsonObject
        {
            ["t"] = "sysinfo-result", ["cpu"] = RemoteNative.CpuPercent(), ["ramUsedMb"] = usedMb, ["ramTotalMb"] = totalMb, ["disks"] = disks,
            ["netRx"] = rx, ["netTx"] = tx, ["uptimeSec"] = RemoteNative.UptimeSeconds(), ["host"] = shell.State.DeviceName, ["os"] = Environment.OSVersion.VersionString,
            ["user"] = Environment.UserName, ["processes"] = procs
        };
    }

    JsonObject BuildProcessList(HostRemoteSession s)
    {
        if (!s.Granted.Contains("monitoring") && !s.Granted.Contains("programs")) return new JsonObject { ["t"] = "proc-result", ["ok"] = false, ["error"] = "no_permission", ["procs"] = new JsonArray() };
        var arr = new JsonArray();
        try
        {
            foreach (var p in Process.GetProcesses().OrderByDescending(p => { try { return p.WorkingSet64; } catch { return 0; } }).Take(80))
            {
                try { arr.Add(new JsonObject { ["id"] = p.Id, ["name"] = p.ProcessName, ["memMb"] = Math.Round(p.WorkingSet64 / 1048576.0, 1) }); } catch { }
            }
        }
        catch { }
        return new JsonObject { ["t"] = "proc-result", ["ok"] = true, ["procs"] = arr };
    }

    void HandleProcessStart(SyncDevice device, HostRemoteSession s, JsonObject payload)
    {
        if (!s.Granted.Contains("programs")) { Push(device, s, new JsonObject { ["t"] = "proc-start-result", ["ok"] = false, ["error"] = "no_permission" }); return; }
        string path = (payload["path"]?.GetValue<string>() ?? "").Trim();
        bool ok = false; string error = "";
        if (path.Length is < 2 or > 512 || path.Contains('\0') || !Path.IsPathFullyQualified(path) || !File.Exists(path)) error = "not_found";
        else
        {
            try { Process.Start(new ProcessStartInfo(path) { UseShellExecute = true }); ok = true; }
            catch (Exception) { error = "launch_failed"; }
        }
        Push(device, s, new JsonObject { ["t"] = "proc-start-result", ["ok"] = ok, ["error"] = error });
    }

    void HandleProcessStop(SyncDevice device, HostRemoteSession s, JsonObject payload)
    {
        if (!s.Granted.Contains("programs")) { Push(device, s, new JsonObject { ["t"] = "proc-stop-result", ["ok"] = false, ["error"] = "no_permission" }); return; }
        int pid = payload["id"]?.GetValue<int>() ?? 0;
        bool ok = false;
        if (pid > 4 && pid != Environment.ProcessId)
        {
            try { using var p = Process.GetProcessById(pid); p.Kill(); ok = true; } catch { }
        }
        Push(device, s, new JsonObject { ["t"] = "proc-stop-result", ["ok"] = ok });
    }

    void HandlePower(SyncDevice device, HostRemoteSession s, JsonObject payload)
    {
        string action = payload["action"]?.GetValue<string>() ?? "";
        if (!s.Granted.Contains("power") || action is not ("shutdown" or "reboot" or "sleep"))
        {
            Push(device, s, new JsonObject { ["t"] = "power-result", ["ok"] = false, ["error"] = "no_permission" });
            return;
        }
        string label = action switch { "shutdown" => "выключить компьютер", "reboot" => "перезагрузить компьютер", _ => "перевести компьютер в сон" };
        bool ok = RunOnUi(() => shell.Confirm(shell.T("Подтверждение управления питанием", "Power control confirmation"),
            shell.T($"Устройство «{device.Name}» запросило {label}. Подтвердить выполнение на этом компьютере?", $"Device \"{device.Name}\" requested to {action} this computer. Confirm execution on this PC?"),
            shell.T("Подтвердить", "Confirm")));
        if (ok)
        {
            try
            {
                if (action == "shutdown") Process.Start(new ProcessStartInfo("shutdown.exe", "/s /t 0") { UseShellExecute = false, CreateNoWindow = true });
                else if (action == "reboot") Process.Start(new ProcessStartInfo("shutdown.exe", "/r /t 0") { UseShellExecute = false, CreateNoWindow = true });
                else Process.Start(new ProcessStartInfo("rundll32.exe", "powrprof.dll,SetSuspendState 0,1,0") { UseShellExecute = false, CreateNoWindow = true });
            }
            catch { ok = false; }
        }
        Push(device, s, new JsonObject { ["t"] = "power-result", ["ok"] = ok, ["error"] = ok ? "" : "denied_or_failed" });
    }

    static string SafePath(string path)
    {
        if (string.IsNullOrWhiteSpace(path) || path.Any(char.IsControl) || path.IndexOf('\0') >= 0) return "";
        try { return Path.GetFullPath(path); } catch { return ""; }
    }

    void HandleFileList(SyncDevice device, HostRemoteSession s, JsonObject payload)
    {
        if (!s.Granted.Contains("files-read")) { Push(device, s, new JsonObject { ["t"] = "file-list-result", ["ok"] = false, ["error"] = "no_permission" }); return; }
        string path = SafePath(payload["path"]?.GetValue<string>() ?? "");
        if (path.Length == 0 || !Directory.Exists(path)) { Push(device, s, new JsonObject { ["t"] = "file-list-result", ["ok"] = false, ["error"] = "not_found" }); return; }
        var arr = new JsonArray();
        try
        {
            foreach (var d in Directory.GetDirectories(path).Take(200))
            {
                var di = new DirectoryInfo(d);
                arr.Add(new JsonObject { ["name"] = di.Name, ["dir"] = true, ["size"] = 0, ["modified"] = new DateTimeOffset(di.LastWriteTimeUtc).ToUnixTimeMilliseconds() });
            }
            foreach (var f in Directory.GetFiles(path).Take(400))
            {
                var fi = new FileInfo(f);
                arr.Add(new JsonObject { ["name"] = fi.Name, ["dir"] = false, ["size"] = fi.Length, ["modified"] = new DateTimeOffset(fi.LastWriteTimeUtc).ToUnixTimeMilliseconds() });
            }
        }
        catch { }
        Push(device, s, new JsonObject { ["t"] = "file-list-result", ["ok"] = true, ["path"] = path, ["entries"] = arr });
    }

    void HandleFileGet(SyncDevice device, HostRemoteSession s, JsonObject payload)
    {
        if (!s.Granted.Contains("files-read")) { Push(device, s, new JsonObject { ["t"] = "file-chunk", ["ok"] = false, ["error"] = "no_permission" }); return; }
        string path = SafePath(payload["path"]?.GetValue<string>() ?? "");
        long offset = payload["offset"]?.GetValue<long>() ?? 0;
        if (path.Length == 0 || !File.Exists(path) || offset < 0) { Push(device, s, new JsonObject { ["t"] = "file-chunk", ["ok"] = false, ["error"] = "not_found" }); return; }
        try
        {
            using var fs = new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.ReadWrite);
            if (offset > fs.Length) offset = fs.Length;
            fs.Seek(offset, SeekOrigin.Begin);
            byte[] buffer = new byte[48 * 1024];
            int read = fs.Read(buffer, 0, buffer.Length);
            bool eof = offset + read >= fs.Length;
            Push(device, s, new JsonObject { ["t"] = "file-chunk", ["ok"] = true, ["path"] = path, ["offset"] = offset, ["data"] = Convert.ToBase64String(buffer, 0, read), ["eof"] = eof, ["size"] = fs.Length });
        }
        catch { Push(device, s, new JsonObject { ["t"] = "file-chunk", ["ok"] = false, ["error"] = "read_failed" }); }
    }

    void HandleFilePutStart(SyncDevice device, HostRemoteSession s, JsonObject payload)
    {
        if (!s.Granted.Contains("files-write")) { Push(device, s, new JsonObject { ["t"] = "file-put-ready", ["ok"] = false, ["error"] = "no_permission" }); return; }
        string path = SafePath(payload["path"]?.GetValue<string>() ?? "");
        try
        {
            if (path.Length == 0) throw new IOException();
            Directory.CreateDirectory(Path.GetDirectoryName(path)!);
            if (s.Uploads.TryGetValue(path, out var old)) { old.Dispose(); s.Uploads.Remove(path); }
            s.Uploads[path] = new FileStream(path, FileMode.Create, FileAccess.Write, FileShare.None);
            Push(device, s, new JsonObject { ["t"] = "file-put-ready", ["ok"] = true, ["path"] = path });
        }
        catch { Push(device, s, new JsonObject { ["t"] = "file-put-ready", ["ok"] = false, ["error"] = "open_failed" }); }
    }

    void HandleFilePutChunk(SyncDevice device, HostRemoteSession s, JsonObject payload)
    {
        if (!s.Granted.Contains("files-write")) return;
        string path = SafePath(payload["path"]?.GetValue<string>() ?? "");
        bool last = payload["last"]?.GetValue<bool>() == true;
        if (path.Length == 0 || !s.Uploads.TryGetValue(path, out var fs)) { Push(device, s, new JsonObject { ["t"] = "file-put-done", ["ok"] = false, ["path"] = path, ["error"] = "no_upload" }); return; }
        try
        {
            byte[] data = Convert.FromBase64String(payload["data"]?.GetValue<string>() ?? "");
            if (data.Length > 256 * 1024) throw new IOException();
            fs.Write(data, 0, data.Length);
            fs.Flush();
            if (last) { fs.Dispose(); s.Uploads.Remove(path); Push(device, s, new JsonObject { ["t"] = "file-put-done", ["ok"] = true, ["path"] = path }); }
        }
        catch { try { fs.Dispose(); } catch { } s.Uploads.Remove(path); Push(device, s, new JsonObject { ["t"] = "file-put-done", ["ok"] = false, ["path"] = path, ["error"] = "write_failed" }); }
    }

    void HandleTermOpen(SyncDevice device, HostRemoteSession s, JsonObject payload)
    {
        if (!s.Granted.Contains("terminal")) { Push(device, s, new JsonObject { ["t"] = "term-opened", ["ok"] = false, ["error"] = "no_permission", ["id"] = payload["id"]?.DeepClone() }); return; }
        string id = payload["id"]?.GetValue<string>() ?? "";
        string shellName = (payload["shell"]?.GetValue<string>() ?? "powershell").ToLowerInvariant();
        int cols = Math.Clamp(payload["cols"]?.GetValue<int>() ?? 100, 20, 300), rows = Math.Clamp(payload["rows"]?.GetValue<int>() ?? 30, 5, 120);
        if (id.Length is < 4 or > 40 || s.Terminals.ContainsKey(id)) { Push(device, s, new JsonObject { ["t"] = "term-opened", ["ok"] = false, ["error"] = "bad_terminal", ["id"] = id }); return; }
        string sys = Environment.SystemDirectory;
        (string app, string args) = shellName switch
        {
            "cmd" => (Path.Combine(sys, "cmd.exe"), "/d /q"),
            "wsl" => (Path.Combine(sys, "wsl.exe"), "--exec /bin/bash -l"),
            _ => (Path.Combine(sys, @"WindowsPowerShell\v1.0\powershell.exe"), "-NoLogo -NoProfile")
        };
        try
        {
            var pty = new ConPty(app, args, cols, rows);
            s.Terminals[id] = pty;
            pty.Run(text =>
            {
                if (s.Ended) return;
                Push(device, s, new JsonObject { ["t"] = "term-data", ["id"] = id, ["data"] = Convert.ToBase64String(Encoding.UTF8.GetBytes(text)) });
            }, () =>
            {
                if (s.Terminals.Remove(id)) { try { pty.Dispose(); } catch { } }
                if (!s.Ended) Push(device, s, new JsonObject { ["t"] = "term-exit", ["id"] = id });
            });
            Push(device, s, new JsonObject { ["t"] = "term-opened", ["ok"] = true, ["id"] = id, ["shell"] = shellName });
        }
        catch { Push(device, s, new JsonObject { ["t"] = "term-opened", ["ok"] = false, ["error"] = "spawn_failed", ["id"] = id }); }
    }

    void HandleTermInput(HostRemoteSession s, JsonObject payload)
    {
        if (!s.Granted.Contains("terminal")) return;
        string id = payload["id"]?.GetValue<string>() ?? "";
        if (s.Terminals.TryGetValue(id, out var pty)) { try { pty.Send(Encoding.UTF8.GetString(Convert.FromBase64String(payload["data"]?.GetValue<string>() ?? ""))); } catch { } }
    }
    void HandleTermResize(HostRemoteSession s, JsonObject payload)
    {
        string id = payload["id"]?.GetValue<string>() ?? "";
        if (s.Terminals.TryGetValue(id, out var pty)) { try { pty.Resize(Math.Clamp(payload["cols"]?.GetValue<int>() ?? 100, 20, 300), Math.Clamp(payload["rows"]?.GetValue<int>() ?? 30, 5, 120)); } catch { } }
    }
    void HandleTermClose(HostRemoteSession s, JsonObject payload)
    {
        string id = payload["id"]?.GetValue<string>() ?? "";
        if (s.Terminals.Remove(id, out var pty)) { try { pty.Dispose(); } catch { } }
    }

    void ShowIndicator(SyncDevice device, HostRemoteSession s)
    {
        RunOnUi(() =>
        {
            try
            {
                var win = new Window
                {
                    Title = "FluxShell Remote", Width = 430, Height = 132, WindowStyle = WindowStyle.ToolWindow, ResizeMode = ResizeMode.NoResize, Topmost = true,
                    ShowInTaskbar = true, WindowStartupLocation = WindowStartupLocation.Manual, Left = SystemParameters.WorkArea.Right - 450, Top = SystemParameters.WorkArea.Top + 16,
                    Background = new SolidColorBrush(Color.FromRgb(18, 26, 30)), Foreground = Brushes.White, Content = null
                };
                var panel = new System.Windows.Controls.StackPanel { Margin = new Thickness(14, 10, 14, 10) };
                panel.Children.Add(new System.Windows.Controls.TextBlock { Text = shell.T("● Активен удалённый сеанс", "● Remote session active"), Foreground = new SolidColorBrush(Color.FromRgb(52, 211, 153)), FontWeight = FontWeights.SemiBold, FontSize = 13.5 });
                panel.Children.Add(new System.Windows.Controls.TextBlock { Text = $"{device.Name}  ·  {string.Join(", ", s.Granted)}", Foreground = new SolidColorBrush(Color.FromRgb(200, 214, 208)), Margin = new Thickness(0, 4, 0, 8), TextWrapping = TextWrapping.Wrap, FontSize = 11.5 });
                var btn = new System.Windows.Controls.Button { Content = shell.T("Отключить сеанс", "Disconnect session"), Padding = new Thickness(10, 4, 10, 4), HorizontalAlignment = HorizontalAlignment.Left };
                btn.Click += (_, _) => DisconnectSession(device.Id, "local_disconnect");
                panel.Children.Add(btn);
                win.Content = panel;
                win.Closed += (_, _) => { if (!s.Ended) DisconnectSession(device.Id, "indicator_closed"); };
                s.Indicator = win;
                win.Show();
            }
            catch { /* indicator is best-effort UI */ }
        });
    }

    void EndSession(HostRemoteSession s, string reason, bool notifyPeer)
    {
        if (s.Ended) return;
        s.Ended = true;
        RemoteDiagnostics.Add($"Сеанс с «{s.DeviceName}» завершён: {reason}");
        SyncDevice? device;
        lock (gate) { if (sessions.TryGetValue(s.DeviceId, out var cur) && ReferenceEquals(cur, s)) sessions.Remove(s.DeviceId); }
        device = lookupTrusted(s.DeviceId);
        try { s.Cts.Cancel(); } catch { }
        if (notifyPeer && device is not null)
        {
            try
            {
                var payload = new JsonObject { ["t"] = "end", ["sessionId"] = s.SessionId, ["reason"] = reason };
                var env = engine.SealFor(device, V2Crypto.PurposeRemote, Encoding.UTF8.GetBytes(payload.ToJsonString()));
                string json = env.ToJson();
                if (s.ViaRelay) { var sender = RelaySender; if (sender is not null) _ = Task.Run(async () => { try { await sender(device, json); } catch { } }); }
                else lock (gate) { if (!lanOutbox.TryGetValue(device.Id, out var list)) lanOutbox[device.Id] = list = []; if (list.Count < 16) list.Add(json); }
            }
            catch { }
        }
        foreach (var id in s.Terminals.Keys.ToList()) { if (s.Terminals.Remove(id, out var pty)) { try { pty.Dispose(); } catch { } } }
        foreach (var fs in s.Uploads.Values) { try { fs.Dispose(); } catch { } }
        s.Uploads.Clear();
        RunOnUi(() =>
        {
            try { if (s.Indicator is not null) { var w = s.Indicator; s.Indicator = null; w.Close(); } } catch { }
            long duration = Math.Max(0, (DateTimeOffset.UtcNow.ToUnixTimeMilliseconds() - s.StartedAt) / 1000);
            shell.State.RemoteHistory.Insert(0, new RemoteHistoryEntry(DateTimeOffset.UtcNow.ToUnixTimeMilliseconds(), s.DeviceName, "incoming", "ended:" + reason, string.Join(",", s.Granted), duration, s.BytesSent, s.ViaRelay ? "relay" : "lan"));
            TrimHistory(); shell.SaveState();
            shell.Notify(shell.T("Удалённый сеанс завершён", "Remote session ended"), $"{s.DeviceName} · {reason}");
        });
        SessionsChanged?.Invoke();
    }

    void TrimHistory() { if (shell.State.RemoteHistory.Count > 100) shell.State.RemoteHistory.RemoveRange(100, shell.State.RemoteHistory.Count - 100); }

    public void Dispose()
    {
        if (disposed) return;
        disposed = true;
        foreach (var s in sessions.Values.ToList()) EndSession(s, "host_shutdown", notifyPeer: true);
        foreach (var t in timers) { try { t.Dispose(); } catch { } }
        timers.Clear();
        try { listener?.Dispose(); } catch { }
    }
}
