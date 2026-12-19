using System.Globalization;
using System.IO;
using System.Text.RegularExpressions;

namespace FluxShell.Desktop.Services;

internal sealed record CpuStats(long[] Ticks)
{
    internal static CpuStats Parse(string line)
    {
        var parts = line.Trim().Split(' ', StringSplitOptions.RemoveEmptyEntries);
        if (parts.Length < 5 || parts[0] != "cpu") throw new FormatException("Invalid CPU sample");
        var ticks = new long[Math.Max(8, parts.Length - 1)];
        for (int i = 1; i < parts.Length; i++) ticks[i - 1] = long.Parse(parts[i], CultureInfo.InvariantCulture);
        return new CpuStats(ticks);
    }
    internal static double? Usage(CpuStats? previous, CpuStats current)
    {
        if (previous is null) return null;
        int n = Math.Min(previous.Ticks.Length, current.Ticks.Length);
        long total = 0, idle = 0;
        for (int i = 0; i < n; i++)
        {
            long delta = current.Ticks[i] - previous.Ticks[i];
            if (delta < 0) return null;
            total += delta;
            if (i == 3 || i == 4) idle += delta;
        }
        if (total <= 0) return null;
        return Math.Clamp((total - idle) * 100.0 / total, 0, 100);
    }
}

internal sealed record MemoryStats(long TotalKb, long AvailableKb, long SwapTotalKb, long SwapFreeKb)
{
    internal double RamPercent => TotalKb > 0 ? Math.Clamp((TotalKb - AvailableKb) * 100.0 / TotalKb, 0, 100) : 0;
    internal double SwapPercent => SwapTotalKb > 0 ? Math.Clamp((SwapTotalKb - SwapFreeKb) * 100.0 / SwapTotalKb, 0, 100) : 0;
}

internal sealed record DiskStat(string FileSystem, long TotalKb, long UsedKb, long AvailableKb, int Percent, string Mount);
internal sealed record NetInterfaceStat(string Name, long RxBytes, long TxBytes);
internal sealed record TemperatureStat(string Source, double Celsius);
internal sealed record ProcessStat(int Pid, string Name, double CpuPercent, double MemoryPercent, string Command);
internal sealed record ServiceStat(string Unit, string Load, string Active, string Sub, string Description);
internal sealed record ContainerStat(string Engine, string Id, string Name, string Image, string Status, string Cpu, string Memory, string MemoryPercent)
{
    internal bool IsRunning => Status.StartsWith("Up", StringComparison.OrdinalIgnoreCase) || Status.Contains("running", StringComparison.OrdinalIgnoreCase);
}

internal sealed class MonitorSnapshot
{
    public DateTimeOffset Timestamp { get; init; } = DateTimeOffset.Now;
    public double? CpuPercent { get; init; }
    public double Load1 { get; init; }
    public double Load5 { get; init; }
    public double Load15 { get; init; }
    public MemoryStats Memory { get; init; } = new(0, 0, 0, 0);
    public List<DiskStat> Disks { get; init; } = [];
    public List<NetInterfaceStat> Interfaces { get; init; } = [];
    public long RxBytes { get; init; }
    public long TxBytes { get; init; }
    public double? RxRate { get; init; }
    public double? TxRate { get; init; }
    public double UptimeSeconds { get; init; }
    public List<TemperatureStat> Temperatures { get; init; } = [];
    public List<ProcessStat> Processes { get; init; } = [];
    public List<ServiceStat> Services { get; init; } = [];
    public List<ContainerStat> Docker { get; init; } = [];
    public List<ContainerStat> Podman { get; init; } = [];
    public List<string> Warnings { get; init; } = [];
}

internal sealed class MonitorSession
{
    const string Script = """
LC_ALL=C sh -c '
echo "#CPU"; head -n 1 /proc/stat 2>/dev/null || true
echo "#MEM"; cat /proc/meminfo 2>/dev/null || true
echo "#DISK"; df -Pk 2>/dev/null || true
echo "#NET"; cat /proc/net/dev 2>/dev/null || true
echo "#UPTIME"; cat /proc/uptime 2>/dev/null || true
echo "#LOAD"; cat /proc/loadavg 2>/dev/null || true
echo "#TEMP"; for z in /sys/class/thermal/thermal_zone*/temp /sys/class/hwmon/hwmon*/temp*_input; do [ -r "$z" ] || continue; v=$(cat "$z" 2>/dev/null) || continue; [ -n "$v" ] && echo "$z|$v"; done 2>/dev/null || true
echo "#PROCS"; ps -eo pid=,comm=,%cpu=,%mem=,args= --sort=-%cpu 2>/dev/null | head -n 25 || true
echo "#SERVICES"; (systemctl list-units --type=service --all --no-pager --no-legend 2>/dev/null || true) | head -n 100
echo "#DOCKER"; (docker ps -a --no-trunc --format "{{.ID}}|{{.Names}}|{{.Image}}|{{.Status}}" 2>&1 || true) | head -n 100
echo "#DOCKERSTATS"; (docker stats --no-stream --no-trunc --format "{{.ID}}|{{.CPUPerc}}|{{.MemUsage}}|{{.MemPerc}}" 2>&1 || true) | head -n 100
echo "#PODMAN"; (podman ps -a --no-trunc --format "{{.ID}}|{{.Names}}|{{.Image}}|{{.Status}}" 2>&1 || true) | head -n 100
echo "#PODMANSTATS"; (podman stats --no-stream --no-trunc --format "{{.ID}}|{{.CPUPerc}}|{{.MemUsage}}|{{.MemPerc}}" 2>&1 || true) | head -n 100
'
""";

    CpuStats? previousCpu;
    long previousRx;
    long previousTx;
    long previousNetTime;

    public void Reset() { previousCpu = null; previousRx = 0; previousTx = 0; previousNetTime = 0; }

    internal async Task<MonitorSnapshot> SampleAsync(Profile profile, DesktopState state, string knownHostsPath, CancellationToken ct = default)
    {
        var result = await SshRunner.RunAsync(profile, state, Script, knownHostsPath, timeoutMs: 20000, maxOutputBytes: 1_500_000, ct: ct);
        if (result.ExitCode != 0 && string.IsNullOrWhiteSpace(result.Output))
            throw new IOException(string.IsNullOrWhiteSpace(result.Error) ? "SSH error " + result.ExitCode : result.Error);
        return Parse(result.Output, DateTimeOffset.UtcNow);
    }

    internal MonitorSnapshot Parse(string output, DateTimeOffset now)
    {
        var sections = SplitSections(output);
        var warnings = new List<string>();
        CpuStats? cpu = null;
        double? cpuUsage = null;
        if (sections.TryGetValue("CPU", out var cpuText) && !string.IsNullOrWhiteSpace(cpuText))
        {
            try { cpu = CpuStats.Parse(cpuText.Split('\n')[0]); cpuUsage = CpuStats.Usage(previousCpu, cpu); previousCpu = cpu; }
            catch (Exception e) { warnings.Add("CPU: " + e.Message); }
        }
        else warnings.Add("CPU: /proc/stat unavailable");

        var memory = new MemoryStats(0, 0, 0, 0);
        if (sections.TryGetValue("MEM", out var memText))
        {
            try { memory = ParseMemory(memText); }
            catch (Exception e) { warnings.Add("Memory: " + e.Message); }
        }
        else warnings.Add("Memory: /proc/meminfo unavailable");

        var disks = new List<DiskStat>();
        if (sections.TryGetValue("DISK", out var diskText))
        {
            try { disks = ParseDisks(diskText); }
            catch (Exception e) { warnings.Add("Disk: " + e.Message); }
        }
        else warnings.Add("Disk: df unavailable");

        var interfaces = new List<NetInterfaceStat>();
        long rxTotal = 0, txTotal = 0;
        if (sections.TryGetValue("NET", out var netText))
        {
            try
            {
                foreach (var line in netText.Split('\n'))
                {
                    int colon = line.IndexOf(':');
                    if (colon <= 0) continue;
                    string name = line[..colon].Trim();
                    var p = line[(colon + 1)..].Split(' ', StringSplitOptions.RemoveEmptyEntries);
                    if (p.Length < 16) continue;
                    long rx = long.Parse(p[0], CultureInfo.InvariantCulture);
                    long tx = long.Parse(p[8], CultureInfo.InvariantCulture);
                    interfaces.Add(new NetInterfaceStat(name, rx, tx));
                    if (name != "lo") { rxTotal += rx; txTotal += tx; }
                }
            }
            catch (Exception e) { warnings.Add("Network: " + e.Message); }
        }
        double? rxRate = null, txRate = null;
        if (previousNetTime > 0)
        {
            double seconds = (now.ToUnixTimeMilliseconds() - previousNetTime) / 1000.0;
            if (seconds > 0.2)
            {
                rxRate = Math.Max(0, (rxTotal - previousRx) / seconds);
                txRate = Math.Max(0, (txTotal - previousTx) / seconds);
            }
        }
        previousRx = rxTotal; previousTx = txTotal; previousNetTime = now.ToUnixTimeMilliseconds();

        double uptime = 0;
        if (sections.TryGetValue("UPTIME", out var uptimeText))
            double.TryParse(uptimeText.Trim().Split(' ', StringSplitOptions.RemoveEmptyEntries).FirstOrDefault(), NumberStyles.Float, CultureInfo.InvariantCulture, out uptime);

        double load1 = 0, load5 = 0, load15 = 0;
        if (sections.TryGetValue("LOAD", out var loadText))
        {
            var p = loadText.Trim().Split(' ', StringSplitOptions.RemoveEmptyEntries);
            if (p.Length >= 3)
            {
                double.TryParse(p[0], NumberStyles.Float, CultureInfo.InvariantCulture, out load1);
                double.TryParse(p[1], NumberStyles.Float, CultureInfo.InvariantCulture, out load5);
                double.TryParse(p[2], NumberStyles.Float, CultureInfo.InvariantCulture, out load15);
            }
        }

        var temps = new List<TemperatureStat>();
        if (sections.TryGetValue("TEMP", out var tempText))
        {
            foreach (var line in tempText.Split('\n', StringSplitOptions.RemoveEmptyEntries))
            {
                var p = line.Split('|', 2);
                if (p.Length != 2 || !double.TryParse(p[1], NumberStyles.Float, CultureInfo.InvariantCulture, out double raw)) continue;
                double celsius = raw > 200 ? raw / 1000.0 : raw;
                if (celsius is > -40 and < 150)
                {
                    string source = p[0];
                    var m = Regex.Match(source, @"(thermal_zone\d+|hwmon\d+[^/]*)");
                    string name = source.Split('/').LastOrDefault() ?? "sensor";
                    if (name.Contains("thermal_zone")) name = name.Replace("thermal_zone", "zone ");
                    temps.Add(new TemperatureStat(name, Math.Round(celsius, 1)));
                }
                if (temps.Count >= 12) break;
            }
        }

        List<ProcessStat> processes = [];
        if (sections.TryGetValue("PROCS", out var procText)) processes = ParseProcesses(procText);
        List<ServiceStat> services = [];
        if (sections.TryGetValue("SERVICES", out var svcText)) services = ParseServices(svcText);
        var docker = ParseContainers("docker", sections.GetValueOrDefault("DOCKER", ""), sections.GetValueOrDefault("DOCKERSTATS", ""), warnings);
        var podman = ParseContainers("podman", sections.GetValueOrDefault("PODMAN", ""), sections.GetValueOrDefault("PODMANSTATS", ""), warnings);

        return new MonitorSnapshot
        {
            Timestamp = now,
            CpuPercent = cpuUsage,
            Load1 = load1, Load5 = load5, Load15 = load15,
            Memory = memory,
            Disks = disks,
            Interfaces = interfaces,
            RxBytes = rxTotal, TxBytes = txTotal,
            RxRate = rxRate, TxRate = txRate,
            UptimeSeconds = uptime,
            Temperatures = temps,
            Processes = processes,
            Services = services,
            Docker = docker,
            Podman = podman,
            Warnings = warnings
        };
    }

    static Dictionary<string, string> SplitSections(string output)
    {
        var result = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
        string? current = null;
        var sb = new System.Text.StringBuilder();
        foreach (string raw in output.Replace("\r\n", "\n").Split('\n'))
        {
            if (raw.StartsWith('#'))
            {
                if (current is not null) result[current] = sb.ToString().Trim('\n');
                current = raw[1..].Trim();
                sb.Clear();
            }
            else if (current is not null) sb.Append(raw).Append('\n');
        }
        if (current is not null) result[current] = sb.ToString().Trim('\n');
        return result;
    }

    static MemoryStats ParseMemory(string source)
    {
        var map = new Dictionary<string, long>();
        foreach (string line in source.Split('\n'))
        {
            var p = line.Split(' ', StringSplitOptions.RemoveEmptyEntries);
            if (p.Length >= 2 && p[0].EndsWith(':') &&
                long.TryParse(p[1], NumberStyles.Integer, CultureInfo.InvariantCulture, out long parsed))
                map[p[0]] = parsed;
        }
        long Get(string key) => map.TryGetValue(key, out long v) ? v : 0;
        long total = Get("MemTotal:");
        if (total <= 0) throw new FormatException("MemTotal missing");
        return new MemoryStats(total, Get("MemAvailable:"), Get("SwapTotal:"), Get("SwapFree:"));
    }

    static List<DiskStat> ParseDisks(string source)
    {
        var list = new List<DiskStat>();
        foreach (string line in source.Split('\n').Skip(1))
        {
            if (string.IsNullOrWhiteSpace(line)) continue;
            var p = line.Split(' ', StringSplitOptions.RemoveEmptyEntries);
            if (p.Length < 6) continue;
            if (!long.TryParse(p[1], out long total) || !long.TryParse(p[2], out long used) || !long.TryParse(p[3], out long avail)) continue;
            if (total <= 0) continue;
            string fs = p[0];
            if (fs is "none" or "tmpfs" or "devtmpfs" or "udev" or "drivers" or "overlay") continue;
            string mount = string.Join(' ', p.Skip(5));
            if (mount.StartsWith("/proc") || mount.StartsWith("/sys") || mount.StartsWith("/dev") || mount.StartsWith("/run") ||
                mount.StartsWith("/usr/") || mount.StartsWith("/mnt/wsl")) continue;
            string percentText = p[4].TrimEnd('%');
            int.TryParse(percentText, out int percent);
            list.Add(new DiskStat(p[0], total, used, avail, percent, mount));
            if (list.Count >= 30) break;
        }
        return list.OrderBy(d => d.Mount == "/" ? 0 : 1).ToList();
    }

    static List<ProcessStat> ParseProcesses(string source)
    {
        var list = new List<ProcessStat>();
        var regex = new Regex(@"^\s*(\d+)\s+(\S+)\s+([\d.,]+)\s+([\d.,]+)\s*(.*)$", RegexOptions.Compiled);
        foreach (string line in source.Split('\n'))
        {
            var m = regex.Match(line);
            if (!m.Success) continue;
            double cpu = ParseLocaleDouble(m.Groups[3].Value);
            double mem = ParseLocaleDouble(m.Groups[4].Value);
            list.Add(new ProcessStat(int.Parse(m.Groups[1].Value), m.Groups[2].Value, cpu, mem, m.Groups[5].Value.Trim()));
            if (list.Count >= 25) break;
        }
        return list;
    }

    static double ParseLocaleDouble(string s) =>
        double.TryParse(s.Replace(',', '.'), NumberStyles.Float, CultureInfo.InvariantCulture, out double v) ? v : 0;

    static List<ServiceStat> ParseServices(string source)
    {
        var list = new List<ServiceStat>();
        foreach (string raw in source.Split('\n'))
        {
            string line = raw.Trim().TrimStart('●', '○', '×', '*', ' ').Trim();
            var p = line.Split(' ', StringSplitOptions.RemoveEmptyEntries);
            if (p.Length < 4) continue;
            if (!p[0].Contains(".service")) continue;
            string desc = p.Length > 4 ? string.Join(' ', p.Skip(4)) : "";
            list.Add(new ServiceStat(p[0], p[1], p[2], p[3], desc));
            if (list.Count >= 80) break;
        }
        return list;
    }

    static List<ContainerStat> ParseContainers(string engine, string psText, string statsText, List<string> warnings)
    {
        var stats = new Dictionary<string, (string Cpu, string Mem, string MemPct)>(StringComparer.Ordinal);
        foreach (string line in statsText.Split('\n'))
        {
            var p = line.Trim().Split('|');
            if (p.Length != 4) continue;
            string id = p[0];
            if (!Regex.IsMatch(id, @"\A[0-9a-fA-F]{12,64}\z")) continue;
            stats[id] = (p[1].Trim(), p[2].Trim(), p[3].Trim());
        }
        var list = new List<ContainerStat>();
        bool toolMissing = false;
        foreach (string line in psText.Split('\n'))
        {
            string trimmed = line.Trim();
            if (trimmed.Length == 0) continue;
            var p = trimmed.Split('|', 4);
            if (p.Length != 4 || !Regex.IsMatch(p[0], @"\A[0-9a-fA-F]{12,64}\z"))
            {
                string lower = trimmed.ToLowerInvariant();
                if (lower.Contains("command not found") || lower.Contains("not recognized") || lower.Contains("executable file not found")) toolMissing = true;
                else if (lower.Contains("cannot connect") || lower.Contains("daemon") || lower.Contains("permission denied")) warnings.Add(engine + ": " + trimmed);
                continue;
            }
            var st = stats.TryGetValue(p[0], out var s) ? s : (Cpu: "—", Mem: "—", MemPct: "—");
            list.Add(new ContainerStat(engine, p[0], p[1], p[2], p[3], st.Cpu, st.Mem, st.MemPct));
            if (list.Count >= 100) break;
        }
        if (toolMissing) warnings.Add(engine + ": CLI not installed / CLI не установлен");
        return list;
    }

    internal static async Task<string> FetchServiceLogsAsync(Profile profile, DesktopState state, string knownHostsPath, string unit, CancellationToken ct = default)
    {
        if (!Regex.IsMatch(unit, @"\A[A-Za-z0-9@_.-]{1,128}\z")) throw new FormatException("Invalid service name");
        string cmd = "LC_ALL=C journalctl -u " + SshCommand.ShellSingleQuote(unit) + " -n 200 --no-pager 2>&1";
        var result = await SshRunner.RunAsync(profile, state, cmd, knownHostsPath, timeoutMs: 15000, maxOutputBytes: 512 * 1024, ct: ct);
        string text = (result.Output + (result.Error.Length > 0 ? "\n" + result.Error : "")).Trim();
        if (text.Length > 65536) text = text[^65536..];
        return text.Length == 0 ? "Log is empty / Журнал пуст" : text;
    }

    internal static async Task<string> FetchContainerLogsAsync(Profile profile, DesktopState state, string knownHostsPath, string engine, string id, CancellationToken ct = default)
    {
        if (engine is not ("docker" or "podman")) throw new FormatException("Invalid container engine");
        if (!Regex.IsMatch(id, @"\A[0-9a-fA-F]{12,64}\z")) throw new FormatException("Invalid container id");
        string cmd = "LC_ALL=C " + engine + " logs --tail 200 " + id + " 2>&1";
        var result = await SshRunner.RunAsync(profile, state, cmd, knownHostsPath, timeoutMs: 20000, maxOutputBytes: 512 * 1024, ct: ct);
        string text = (result.Output + (result.Error.Length > 0 ? "\n" + result.Error : "")).Trim();
        if (text.Length > 65536) text = text[^65536..];
        return text.Length == 0 ? "Log is empty / Журнал пуст" : text;
    }

    internal static async Task<string> ContainerActionAsync(Profile profile, DesktopState state, string knownHostsPath, string engine, string action, string id, CancellationToken ct = default)
    {
        if (engine is not ("docker" or "podman")) throw new FormatException("Invalid container engine");
        if (action is not ("start" or "stop" or "restart")) throw new FormatException("Invalid container action");
        if (!Regex.IsMatch(id, @"\A[0-9a-fA-F]{12,64}\z")) throw new FormatException("Invalid container id");
        string cmd = "LC_ALL=C " + engine + " " + action + " " + id;
        var result = await SshRunner.RunAsync(profile, state, cmd, knownHostsPath, timeoutMs: 30000, maxOutputBytes: 65536, ct: ct);
        if (result.ExitCode != 0) throw new IOException(string.IsNullOrWhiteSpace(result.Error) ? "Container operation failed" : result.Error);
        return result.Output.Trim();
    }
}
