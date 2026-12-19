using System.Buffers.Binary;
using System.Diagnostics;
using System.IO;
using System.Text;

namespace FluxShell.Desktop.Services;

internal sealed record SftpEntry(
    string Name,
    string FullPath,
    bool IsDirectory,
    bool IsSymlink,
    bool IsRegularFile,
    long Size,
    long Modified,
    uint Permissions)
{
    internal string Kind => IsDirectory ? "dir" : IsSymlink ? "link" : IsRegularFile ? "file" : "other";
    internal string PermissionsText
    {
        get
        {
            var chars = new char[10];
            chars[0] = IsDirectory ? 'd' : IsSymlink ? 'l' : IsRegularFile ? '-' : '?';
            chars[1] = (Permissions & 0x100) != 0 ? 'r' : '-';
            chars[2] = (Permissions & 0x80) != 0 ? 'w' : '-';
            chars[3] = (Permissions & 0x40) != 0 ? 'x' : '-';
            chars[4] = (Permissions & 0x20) != 0 ? 'r' : '-';
            chars[5] = (Permissions & 0x10) != 0 ? 'w' : '-';
            chars[6] = (Permissions & 0x8) != 0 ? 'x' : '-';
            chars[7] = (Permissions & 0x4) != 0 ? 'r' : '-';
            chars[8] = (Permissions & 0x2) != 0 ? 'w' : '-';
            chars[9] = (Permissions & 0x1) != 0 ? 'x' : '-';
            return new string(chars);
        }
    }
}

internal sealed class SftpException : IOException
{
    internal uint Code { get; }
    internal SftpException(uint code, string message) : base(message) { Code = code; }
}

internal sealed class SftpClient : IAsyncDisposable
{
    const int MaxPacket = 1024 * 1024;
    const byte FxpInit = 1, FxpVersion = 2, FxpOpen = 3, FxpClose = 4, FxpRead = 5, FxpWrite = 6,
        FxpLstat = 7, FxpSetstat = 9, FxpOpendir = 11, FxpReaddir = 12, FxpRemove = 13, FxpMkdir = 14,
        FxpRmdir = 15, FxpRealpath = 16, FxpStat = 17, FxpRename = 18, FxpStatus = 101, FxHandle = 102,
        FxpData = 103, FxpName = 104, FxpAttrs = 105, FxpExtended = 200;
    const uint FxOk = 0, FxEof = 1, FxNoSuchFile = 2, FxPermissionDenied = 3;
    const uint AttrSize = 1, AttrUidGid = 2, AttrPermissions = 4, AttrAcmodtime = 8, AttrExtended = 0x80000000;
    const uint OpenRead = 1, OpenWrite = 2, OpenCreate = 8, OpenTrunc = 16, OpenExcl = 32;

    readonly Process process;
    readonly Stream input;
    readonly Stream output;
    readonly SemaphoreSlim gate = new(1, 1);
    readonly StringBuilder errorLog = new();
    readonly CancellationTokenSource lifetime = new();
    readonly Task stderrPump;
    readonly string? cleanupConfigPath;
    uint nextId;
    bool disposed;
    internal string Home { get; private set; } = "/";
    internal string? PosixRenameExtension { get; private set; }

    SftpClient(Process process, string home, string? cleanupConfigPath = null)
    {
        this.process = process;
        this.cleanupConfigPath = cleanupConfigPath;
        input = process.StandardInput.BaseStream;
        output = process.StandardOutput.BaseStream;
        stderrPump = Task.Run(PumpStderrAsync);
        Home = home;
    }

    async Task PumpStderrAsync()
    {
        try
        {
            var buffer = new char[1024];
            int n;
            while ((n = await process.StandardError.ReadAsync(buffer.AsMemory(), lifetime.Token)) > 0)
            {
                lock (errorLog)
                {
                    errorLog.Append(buffer, 0, n);
                    if (errorLog.Length > 4096) errorLog.Remove(0, errorLog.Length - 4096);
                }
            }
        }
        catch { }
    }

    string LastError()
    {
        lock (errorLog) return errorLog.ToString().Trim();
    }

    internal static ProcessStartInfo BuildStartInfo(Profile profile, DesktopState state, string? knownHostsPath, CancellationToken ct)
    {
        string knownHosts = knownHostsPath ?? "";
        var launch = SshCommand.BuildLaunch(profile, state, interactive: false, sftpSubsystem: true,
            knownHostsPath: string.IsNullOrEmpty(knownHosts) ? null : knownHosts);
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

    internal static async Task<SftpClient> ConnectAsync(Profile profile, DesktopState state, string? knownHostsPath = null, CancellationToken ct = default)
    {
        var psi = BuildStartInfo(profile, state, knownHostsPath, ct);
        string? configPath = SshCommand.ConfigPathFromEnvironment(psi.Environment);
        Process? proc = null;
        try
        {
            proc = Process.Start(psi) ?? throw new IOException("Cannot start OpenSSH client");
            var client = new SftpClient(proc, "/", configPath);
            await client.InitializeAsync(ct);
            return client;
        }
        catch
        {
            if (proc is not null)
            {
                try { proc.Kill(true); } catch { }
                proc.Dispose();
            }
            SshCommand.CleanupConfig(configPath);
            throw;
        }
    }

    async Task InitializeAsync(CancellationToken ct)
    {
        await gate.WaitAsync(ct);
        try
        {
            await WritePacketAsync(FxpInit, w => w.WriteUInt32(3), ct);
            var packet = await ReadPacketAsync(ct);
            if (packet.Type != FxpVersion) throw new SftpException(4, "Invalid SFTP handshake");
            var r = new PacketReader(packet.Payload);
            r.ReadUInt32();
            while (r.Remaining > 0)
            {
                string name = r.ReadString();
                string data = r.ReadString();
                if (name == "posix-rename@openssh.com" && data == "1") PosixRenameExtension = name;
            }
        }
        finally { gate.Release(); }
        Home = await RealPathAsync(".", ct);
        if (!Home.StartsWith('/')) Home = "/";
    }

    async Task WritePacketAsync(byte type, Action<PacketWriter>? body, CancellationToken ct)
    {
        using var ms = new MemoryStream();
        var w = new PacketWriter(ms);
        w.WriteByte(type);
        body?.Invoke(w);
        byte[] payload = ms.ToArray();
        byte[] frame = new byte[4 + payload.Length];
        BinaryPrimitives.WriteUInt32BigEndian(frame.AsSpan(0, 4), (uint)payload.Length);
        payload.CopyTo(frame, 4);
        await input.WriteAsync(frame, ct);
        await input.FlushAsync(ct);
    }

    async Task<(byte Type, byte[] Payload)> ReadPacketAsync(CancellationToken ct)
    {
        byte[] lengthBytes = new byte[4];
        await ReadExactAsync(lengthBytes, ct);
        uint length = BinaryPrimitives.ReadUInt32BigEndian(lengthBytes);
        if (length == 0 || length > MaxPacket) throw new IOException("Invalid SFTP packet length");
        byte[] payload = new byte[length];
        await ReadExactAsync(payload, ct);
        return (payload[0], payload.AsSpan(1).ToArray());
    }

    async Task ReadExactAsync(byte[] buffer, CancellationToken ct)
    {
        int read = 0;
        while (read < buffer.Length)
        {
            int n;
            try { n = await output.ReadAsync(buffer.AsMemory(read, buffer.Length - read), ct); }
            catch (IOException) { throw new IOException("SFTP connection closed" + FormatStderr()); }
            if (n == 0)
            {
                try { await process.WaitForExitAsync(CancellationToken.None).WaitAsync(TimeSpan.FromSeconds(2)); } catch { }
                throw new IOException("SFTP connection closed" + FormatStderr());
            }
            read += n;
        }
    }

    string FormatStderr()
    {
        string err = LastError();
        return string.IsNullOrWhiteSpace(err) ? "" : ": " + err.Split('\n').LastOrDefault(l => l.Trim().Length > 0)?.Trim();
    }

    async Task<(byte Type, byte[] Payload)> RequestAsync(byte type, uint id, Action<PacketWriter> body, CancellationToken ct)
    {
        await gate.WaitAsync(ct);
        try
        {
            await WritePacketAsync(type, w => { w.WriteUInt32(id); body(w); }, ct);
            var response = await ReadPacketAsync(ct);
            var reader = new PacketReader(response.Payload);
            if (reader.ReadUInt32() != id) throw new IOException("Unexpected SFTP response id");
            return (response.Type, response.Payload.Skip(4).ToArray());
        }
        finally { gate.Release(); }
    }

    static SftpException StatusError(uint code, string message, string? language = null)
    {
        string text = code switch
        {
            2 => "No such file / Файл не найден",
            3 => "Permission denied / Доступ запрещён",
            4 => "SFTP operation failed / Ошибка SFTP",
            8 => "Operation unsupported / Операция не поддерживается",
            _ => "SFTP status " + code
        };
        if (!string.IsNullOrWhiteSpace(message)) text += ": " + message;
        return new SftpException(code, text);
    }

    async Task<uint> RequestStatusAsync(byte type, Action<PacketWriter> body, CancellationToken ct)
    {
        uint id = ++nextId;
        var (respType, payload) = await RequestAsync(type, id, body, ct);
        if (respType == FxpStatus)
        {
            var r = new PacketReader(payload);
            return r.ReadUInt32();
        }
        throw new IOException("Unexpected SFTP response");
    }

    static SftpEntry ParseNameEntry(PacketReader r, string directory)
    {
        string name = r.ReadString();
        string _long = r.ReadString();
        var attrs = ReadAttrs(r);
        return MakeEntry(directory, name, attrs);
    }

    static SftpEntry MakeEntry(string directory, string name, SftpAttrs attrs)
    {
        uint type = attrs.Permissions & 0xF000;
        bool dir = type == 0x4000;
        bool link = type == 0xA000;
        bool regular = type == 0x8000;
        string path = directory == "/" ? "/" + name : directory.TrimEnd('/') + "/" + name;
        return new SftpEntry(name, path, dir, link, regular, attrs.Size, attrs.MTime, attrs.Permissions);
    }

    sealed class SftpAttrs
    {
        public long Size;
        public uint Permissions;
        public long MTime;
    }

    static SftpAttrs ReadAttrs(PacketReader r)
    {
        uint flags = r.ReadUInt32();
        var a = new SftpAttrs();
        if ((flags & AttrSize) != 0) a.Size = (long)r.ReadUInt64();
        if ((flags & AttrUidGid) != 0) { r.ReadUInt32(); r.ReadUInt32(); }
        if ((flags & AttrPermissions) != 0) a.Permissions = r.ReadUInt32();
        if ((flags & AttrAcmodtime) != 0) { a.MTime = r.ReadUInt32(); r.ReadUInt32(); }
        if ((flags & AttrExtended) != 0)
        {
            uint count = r.ReadUInt32();
            for (uint i = 0; i < count; i++) { r.ReadString(); r.ReadString(); }
        }
        return a;
    }

    static string CheckComponent(string name)
    {
        if (string.IsNullOrWhiteSpace(name) || name is "." or ".." || name.Length > 255 ||
            name.IndexOfAny(['/', '\\', '\0', '*', '?']) >= 0 || name.Any(char.IsControl))
            throw new IOException("Unsupported remote name / Недопустимое удалённое имя");
        return name;
    }

    static string JoinPath(string dir, string name) => dir == "/" ? "/" + name : dir.TrimEnd('/') + "/" + name;

    internal static string NormalizeRemotePath(string path)
    {
        if (string.IsNullOrWhiteSpace(path) || path.Any(char.IsControl) || path.Contains('\\'))
            throw new IOException("Unsupported remote path / Недопустимый удалённый путь");
        var parts = new List<string>();
        bool absolute = path.StartsWith('/');
        foreach (string part in path.Split('/', StringSplitOptions.RemoveEmptyEntries))
        {
            if (part == ".") continue;
            if (part == "..") { if (parts.Count > 0) parts.RemoveAt(parts.Count - 1); continue; }
            parts.Add(part);
        }
        string result = (absolute ? "/" : "") + string.Join('/', parts);
        return result.Length == 0 ? (absolute ? "/" : ".") : result;
    }

    internal async Task<string> RealPathAsync(string path, CancellationToken ct = default)
    {
        uint id = ++nextId;
        var (respType, payload) = await RequestAsync(FxpRealpath, id, w => w.WriteString(path), ct);
        if (respType == FxpName)
        {
            var r = new PacketReader(payload);
            uint count = r.ReadUInt32();
            if (count == 0) throw new IOException("Empty SFTP realpath response");
            string name = r.ReadString();
            r.ReadString();
            ReadAttrs(r);
            return name;
        }
        var sr = new PacketReader(payload);
        throw StatusError(sr.ReadUInt32(), sr.ReadString());
    }

    private async Task<SftpAttrs?> StatRawAsync(string path, bool follow, CancellationToken ct = default)
    {
        uint id = ++nextId;
        var (respType, payload) = await RequestAsync(follow ? FxpStat : FxpLstat, id, w => w.WriteString(path), ct);
        if (respType == FxpAttrs) return ReadAttrs(new PacketReader(payload));
        var r = new PacketReader(payload);
        uint code = r.ReadUInt32();
        if (code == FxNoSuchFile) return null;
        throw StatusError(code, r.ReadString());
    }

    internal async Task<SftpEntry?> LStatAsync(string path, CancellationToken ct = default)
    {
        string normalized = NormalizeRemotePath(path);
        var attrs = await StatRawAsync(normalized, false, ct);
        if (attrs is null) return null;
        string name = normalized == "/" ? "/" : normalized.Split('/').Last();
        string dir = normalized == "/" ? "/" : normalized[..Math.Max(1, normalized.LastIndexOf('/'))];
        if (string.IsNullOrEmpty(dir)) dir = "/";
        return MakeEntry(dir, name, attrs);
    }

    internal async Task<List<SftpEntry>> ListAsync(string directory, CancellationToken ct = default)
    {
        directory = NormalizeRemotePath(directory);
        uint id = ++nextId;
        var (respType, handlePayload) = await RequestAsync(FxpOpendir, id, w => w.WriteString(directory), ct);
        if (respType != FxHandle)
        {
            var r = new PacketReader(handlePayload);
            throw StatusError(r.ReadUInt32(), r.ReadString());
        }
        var hr = new PacketReader(handlePayload);
        byte[] handle = hr.ReadBytes();
        var entries = new List<SftpEntry>();
        try
        {
            while (true)
            {
                uint rid = ++nextId;
                var (t, payload) = await RequestAsync(FxpReaddir, rid, w => w.WriteBytes(handle), ct);
                if (t == FxpStatus)
                {
                    var sr = new PacketReader(payload);
                    uint code = sr.ReadUInt32();
                    if (code == FxEof) break;
                    throw StatusError(code, sr.ReadString());
                }
                if (t != FxpName) throw new IOException("Unexpected SFTP READDIR response");
                var r = new PacketReader(payload);
                uint count = r.ReadUInt32();
                for (uint i = 0; i < count; i++)
                {
                    string name = r.ReadString();
                    string _long = r.ReadString();
                    var attrs = ReadAttrs(r);
                    if (name is "." or "..") continue;
                    entries.Add(MakeEntry(directory, name, attrs));
                    if (entries.Count > 20000) throw new IOException("Directory entry limit exceeded");
                }
            }
        }
        finally
        {
            try { await RequestStatusAsync(FxpClose, w => w.WriteBytes(handle), CancellationToken.None); } catch { }
        }
        return entries.OrderBy(e => e.IsDirectory ? 0 : 1).ThenBy(e => e.Name, StringComparer.OrdinalIgnoreCase).ToList();
    }

    async Task<byte[]> OpenAsync(string path, uint flags, uint mode, CancellationToken ct)
    {
        uint id = ++nextId;
        var (respType, payload) = await RequestAsync(FxpOpen, id, w => { w.WriteString(path); w.WriteUInt32(flags); w.WriteAttrs(mode); }, ct);
        var r = new PacketReader(payload);
        if (respType == FxHandle) return r.ReadBytes();
        throw StatusError(r.ReadUInt32(), r.ReadString());
    }

    async Task CloseHandleAsync(byte[] handle)
    {
        try { await RequestStatusAsync(FxpClose, w => w.WriteBytes(handle), CancellationToken.None); } catch { }
    }

    internal async Task<byte[]> ReadAllBytesAsync(string path, long maxBytes, IProgress<long>? progress = null, CancellationToken ct = default)
    {
        path = NormalizeRemotePath(path);
        var info = await LStatAsync(path, ct) ?? throw new SftpException(FxNoSuchFile, "No such file / Файл не найден");
        if (!info.IsRegularFile || info.IsSymlink) throw new IOException("Regular files only / Только обычные файлы");
        if (info.Size < 0 || info.Size > maxBytes) throw new IOException("File exceeds size limit / Файл превышает допустимый размер");
        using var ms = new MemoryStream((int)Math.Min(info.Size, int.MaxValue));
        await ReadStreamAsync(path, async (chunk, _) => { ms.Write(chunk.Span); progress?.Report(ms.Length); }, info.Size, ct);
        return ms.ToArray();
    }

    internal async Task DownloadAsync(string remotePath, string localPath, IProgress<(long Bytes, long Total)>? progress = null, CancellationToken ct = default)
    {
        remotePath = NormalizeRemotePath(remotePath);
        var info = await LStatAsync(remotePath, ct) ?? throw new SftpException(FxNoSuchFile, "No such file / Файл не найден");
        if (!info.IsRegularFile || info.IsSymlink) throw new IOException("Regular files only / Только обычные файлы");
        string? dir = Path.GetDirectoryName(localPath);
        if (!string.IsNullOrEmpty(dir)) Directory.CreateDirectory(dir);
        string temp = localPath + ".fluxpart-" + Guid.NewGuid().ToString("N");
        try
        {
            using (var file = new FileStream(temp, FileMode.CreateNew, FileAccess.Write, FileShare.None, 65536, true))
            {
                await ReadStreamAsync(remotePath, async (chunk, _) => { await file.WriteAsync(chunk, ct); progress?.Report((file.Position, info.Size)); }, info.Size, ct);
                await file.FlushAsync(ct);
            }
            if (new FileInfo(temp).Length != info.Size) throw new IOException("Incomplete transfer / Передача не завершена");
            File.Move(temp, localPath, true);
            progress?.Report((info.Size, info.Size));
        }
        catch
        {
            try { File.Delete(temp); } catch { }
            throw;
        }
    }

    async Task ReadStreamAsync(string remotePath, Func<ReadOnlyMemory<byte>, long, ValueTask> sink, long expectedSize, CancellationToken ct)
    {
        byte[] handle = await OpenAsync(remotePath, OpenRead, 0, ct);
        long offset = 0;
        try
        {
            while (offset < expectedSize)
            {
                ct.ThrowIfCancellationRequested();
                int want = (int)Math.Min(32768, expectedSize - offset);
                uint id = ++nextId;
                int request = want;
                var (t, payload) = await RequestAsync(FxpRead, id, w => { w.WriteBytes(handle); w.WriteUInt64((ulong)offset); w.WriteUInt32((uint)request); }, ct);
                if (t == FxpStatus)
                {
                    var r = new PacketReader(payload);
                    uint code = r.ReadUInt32();
                    if (code == FxEof) break;
                    throw StatusError(code, r.ReadString());
                }
                if (t != FxpData) throw new IOException("Unexpected SFTP READ response");
                var dr = new PacketReader(payload);
                byte[] data = dr.ReadBytes();
                if (data.Length == 0) break;
                await sink(data, offset);
                offset += data.Length;
                if (data.Length > want) throw new IOException("SFTP server returned oversized chunk");
            }
            if (offset != expectedSize) throw new IOException("Transfer size changed / Размер файла изменился");
        }
        finally { await CloseHandleAsync(handle); }
    }

    async Task WriteChunkAsync(byte[] handle, long offset, ReadOnlyMemory<byte> chunk, CancellationToken ct)
    {
        uint id = ++nextId;
        var (t, payload) = await RequestAsync(FxpWrite, id, w =>
        {
            w.WriteBytes(handle);
            w.WriteUInt64((ulong)offset);
            w.WriteUInt32((uint)chunk.Length);
            w.WriteRaw(chunk.Span);
        }, ct);
        if (t != FxpStatus) throw new IOException("Unexpected SFTP WRITE response");
        var r = new PacketReader(payload);
        uint code = r.ReadUInt32();
        if (code != FxOk) throw StatusError(code, r.ReadString());
    }

    internal async Task UploadAsync(string localPath, string remotePath, IProgress<(long Bytes, long Total)>? progress = null, CancellationToken ct = default)
    {
        remotePath = NormalizeRemotePath(remotePath);
        if (!File.Exists(localPath)) throw new FileNotFoundException("Local file not found", localPath);
        long total = new FileInfo(localPath).Length;
        string dir = remotePath[..Math.Max(1, remotePath.LastIndexOf('/'))];
        if (string.IsNullOrEmpty(dir)) dir = "/";
        string temp = JoinPath(dir, ".fluxshell-upload-" + Guid.NewGuid().ToString("N"));
        using var file = new FileStream(localPath, FileMode.Open, FileAccess.Read, FileShare.Read, 32768, true);
        byte[] handle = await OpenAsync(temp, OpenWrite | OpenCreate | OpenExcl, 0x180, ct);
        long offset = 0;
        bool success = false;
        try
        {
            byte[] chunk = new byte[32768];
            while (true)
            {
                ct.ThrowIfCancellationRequested();
                int n = await file.ReadAsync(chunk.AsMemory(), ct);
                if (n <= 0) break;
                await WriteChunkAsync(handle, offset, chunk.AsMemory(0, n), ct);
                offset += n;
                progress?.Report((offset, total));
            }
            await CloseHandleAsync(handle);
            handle = null!;
            if (offset != total) throw new IOException("Local file changed / Локальный файл изменился");
            await RenameAsync(temp, remotePath, true, ct);
            success = true;
            progress?.Report((total, total));
        }
        finally
        {
            if (handle is not null) await CloseHandleAsync(handle);
            if (!success) { try { await RemoveAsync(temp, ct); } catch { } }
        }
    }

    internal async Task WriteAllBytesAsync(string remotePath, byte[] data, bool overwrite = true, CancellationToken ct = default)
    {
        remotePath = NormalizeRemotePath(remotePath);
        if (!overwrite)
        {
            var existing = await LStatAsync(remotePath, ct);
            if (existing is not null) throw new IOException("Destination exists / Назначение уже существует");
        }
        string dir = remotePath[..Math.Max(1, remotePath.LastIndexOf('/'))];
        if (string.IsNullOrEmpty(dir)) dir = "/";
        string temp = JoinPath(dir, ".fluxshell-upload-" + Guid.NewGuid().ToString("N"));
        byte[] handle = await OpenAsync(temp, OpenWrite | OpenCreate | OpenExcl, 0x180, ct);
        bool success = false;
        try
        {
            long offset = 0;
            while (offset < data.Length)
            {
                int n = (int)Math.Min(32768, data.Length - offset);
                await WriteChunkAsync(handle, offset, data.AsMemory((int)offset, n), ct);
                offset += n;
            }
            await CloseHandleAsync(handle);
            handle = null!;
            await RenameAsync(temp, remotePath, true, ct);
            success = true;
        }
        finally
        {
            if (handle is not null) await CloseHandleAsync(handle);
            if (!success) { try { await RemoveAsync(temp, ct); } catch { } }
        }
    }

    internal async Task RenameAsync(string oldPath, string newPath, bool overwrite, CancellationToken ct = default)
    {
        oldPath = NormalizeRemotePath(oldPath);
        newPath = NormalizeRemotePath(newPath);
        if (!overwrite)
        {
            var existing = await LStatAsync(newPath, ct);
            if (existing is not null) throw new IOException("Destination exists / Назначение уже существует");
        }
        if (PosixRenameExtension is not null)
        {
            uint id = ++nextId;
            var (t, payload) = await RequestAsync(FxpExtended, id, w =>
            {
                w.WriteString("posix-rename@openssh.com");
                w.WriteString(oldPath);
                w.WriteString(newPath);
            }, ct);
            if (t == FxpStatus)
            {
                var r = new PacketReader(payload);
                uint code = r.ReadUInt32();
                if (code == FxOk) return;
                throw StatusError(code, r.ReadString());
            }
            throw new IOException("Unexpected posix-rename response");
        }
        if (overwrite) { try { await RemoveAsync(newPath, ct); } catch { } }
        uint rid = ++nextId;
        var (rt, rp) = await RequestAsync(FxpRename, rid, w => { w.WriteString(oldPath); w.WriteString(newPath); }, ct);
        if (rt != FxpStatus) throw new IOException("Unexpected SFTP RENAME response");
        var rr = new PacketReader(rp);
        uint rc = rr.ReadUInt32();
        if (rc != FxOk) throw StatusError(rc, rr.ReadString());
    }

    internal Task CreateDirectoryAsync(string path, CancellationToken ct = default) => MakeDirectoryAsync(path, ct);

    internal async Task MakeDirectoryAsync(string path, CancellationToken ct = default)
    {
        path = NormalizeRemotePath(path);
        uint id = ++nextId;
        var (t, payload) = await RequestAsync(FxpMkdir, id, w => { w.WriteString(path); w.WriteAttrs(0x1ED); }, ct);
        if (t != FxpStatus) throw new IOException("Unexpected SFTP MKDIR response");
        var r = new PacketReader(payload);
        uint code = r.ReadUInt32();
        if (code != FxOk) throw StatusError(code, r.ReadString());
    }

    internal async Task RemoveDirectoryAsync(string path, CancellationToken ct = default)
    {
        path = NormalizeRemotePath(path);
        uint id = ++nextId;
        var (t, payload) = await RequestAsync(FxpRmdir, id, w => w.WriteString(path), ct);
        if (t != FxpStatus) throw new IOException("Unexpected SFTP RMDIR response");
        var r = new PacketReader(payload);
        uint code = r.ReadUInt32();
        if (code != FxOk) throw StatusError(code, r.ReadString());
    }

    internal async Task RemoveAsync(string path, CancellationToken ct = default)
    {
        path = NormalizeRemotePath(path);
        uint id = ++nextId;
        var (t, payload) = await RequestAsync(FxpRemove, id, w => w.WriteString(path), ct);
        if (t != FxpStatus) throw new IOException("Unexpected SFTP REMOVE response");
        var r = new PacketReader(payload);
        uint code = r.ReadUInt32();
        if (code != FxOk) throw StatusError(code, r.ReadString());
    }

    internal async Task ChmodAsync(string path, uint mode, CancellationToken ct = default)
    {
        path = NormalizeRemotePath(path);
        if (mode > 0x1FF) throw new IOException("Invalid permissions / Недопустимые права");
        uint id = ++nextId;
        var (t, payload) = await RequestAsync(FxpSetstat, id, w => { w.WriteString(path); w.WriteAttrs(mode); }, ct);
        if (t != FxpStatus) throw new IOException("Unexpected SFTP SETSTAT response");
        var r = new PacketReader(payload);
        uint code = r.ReadUInt32();
        if (code != FxOk) throw StatusError(code, r.ReadString());
    }

    internal async Task CopyFileAsync(string sourcePath, string destinationPath, bool move, IProgress<(long Bytes, long Total)>? progress = null, CancellationToken ct = default)
    {
        sourcePath = NormalizeRemotePath(sourcePath);
        destinationPath = NormalizeRemotePath(destinationPath);
        var info = await LStatAsync(sourcePath, ct) ?? throw new SftpException(FxNoSuchFile, "No such file / Файл не найден");
        if (!info.IsRegularFile || info.IsSymlink) throw new IOException("Regular files only / Только обычные файлы");
        string dir = destinationPath[..Math.Max(1, destinationPath.LastIndexOf('/'))];
        if (string.IsNullOrEmpty(dir)) dir = "/";
        string temp = JoinPath(dir, ".fluxshell-copy-" + Guid.NewGuid().ToString("N"));
        byte[] src = await OpenAsync(sourcePath, OpenRead, 0, ct);
        byte[]? dst = null;
        long offset = 0;
        bool success = false;
        try
        {
            dst = await OpenAsync(temp, OpenWrite | OpenCreate | OpenExcl, 0x180, ct);
            while (offset < info.Size)
            {
                ct.ThrowIfCancellationRequested();
                int want = (int)Math.Min(32768, info.Size - offset);
                uint rid = ++nextId;
                var (t, payload) = await RequestAsync(FxpRead, rid, w => { w.WriteBytes(src); w.WriteUInt64((ulong)offset); w.WriteUInt32((uint)want); }, ct);
                if (t == FxpStatus)
                {
                    var sr = new PacketReader(payload);
                    uint code = sr.ReadUInt32();
                    if (code == FxEof) break;
                    throw StatusError(code, sr.ReadString());
                }
                if (t != FxpData) throw new IOException("Unexpected SFTP READ response");
                var data = new PacketReader(payload).ReadBytes();
                if (data.Length == 0) break;
                await WriteChunkAsync(dst, offset, data, ct);
                offset += data.Length;
                progress?.Report((offset, info.Size));
            }
            await CloseHandleAsync(src);
            src = null!;
            await CloseHandleAsync(dst);
            dst = null;
            if (offset != info.Size) throw new IOException("Transfer size changed");
            await RenameAsync(temp, destinationPath, true, ct);
            success = true;
            if (move) await RemoveAsync(sourcePath, ct);
        }
        finally
        {
            if (src is not null) await CloseHandleAsync(src);
            if (dst is not null) await CloseHandleAsync(dst);
            if (!success) { try { await RemoveAsync(temp, ct); } catch { } }
        }
    }

    internal async Task<List<SftpEntry>> SearchAsync(string root, string query, int maxDepth = 5, int maxEntries = 2000, CancellationToken ct = default)
    {
        query = (query ?? "").Trim();
        if (query.Length == 0) return [];
        var results = new List<SftpEntry>();
        var queue = new Queue<(string Path, int Depth)>();
        queue.Enqueue((NormalizeRemotePath(root), 0));
        int scanned = 0;
        while (queue.Count > 0 && results.Count < 200 && scanned < maxEntries)
        {
            ct.ThrowIfCancellationRequested();
            var (dir, depth) = queue.Dequeue();
            List<SftpEntry> entries;
            try { entries = await ListAsync(dir, ct); }
            catch { continue; }
            foreach (var entry in entries)
            {
                scanned++;
                if (entry.Name.Contains(query, StringComparison.OrdinalIgnoreCase)) results.Add(entry);
                if (entry.IsDirectory && !entry.IsSymlink && depth < maxDepth) queue.Enqueue((entry.FullPath, depth + 1));
                if (results.Count >= 200 || scanned >= maxEntries) break;
            }
        }
        return results;
    }

    public async ValueTask DisposeAsync()
    {
        if (disposed) return;
        disposed = true;
        lifetime.Cancel();
        try { input.Close(); } catch { }
        try { if (!process.HasExited) process.Kill(true); } catch { }
        try { await process.WaitForExitAsync().WaitAsync(TimeSpan.FromSeconds(2)); } catch { }
        process.Dispose();
        gate.Dispose();
        lifetime.Dispose();
        SshCommand.CleanupConfig(cleanupConfigPath);
    }

    sealed class PacketReader
    {
        readonly byte[] data;
        int pos;
        public PacketReader(byte[] data) { this.data = data; }
        public int Remaining => data.Length - pos;
        public byte ReadByte() { if (pos >= data.Length) throw new IOException("Truncated SFTP packet"); return data[pos++]; }
        public uint ReadUInt32()
        {
            if (pos + 4 > data.Length) throw new IOException("Truncated SFTP packet");
            uint v = BinaryPrimitives.ReadUInt32BigEndian(data.AsSpan(pos, 4));
            pos += 4;
            return v;
        }
        public ulong ReadUInt64()
        {
            if (pos + 8 > data.Length) throw new IOException("Truncated SFTP packet");
            ulong v = BinaryPrimitives.ReadUInt64BigEndian(data.AsSpan(pos, 8));
            pos += 8;
            return v;
        }
        public byte[] ReadBytes()
        {
            uint len = ReadUInt32();
            if (len > MaxPacket || pos + len > data.Length) throw new IOException("Invalid SFTP string length");
            byte[] result = data.AsSpan(pos, (int)len).ToArray();
            pos += (int)len;
            return result;
        }
        public string ReadString() => Encoding.UTF8.GetString(ReadBytes());
    }

    sealed class PacketWriter
    {
        readonly Stream stream;
        public PacketWriter(Stream stream) { this.stream = stream; }
        public void WriteByte(byte value) => stream.WriteByte(value);
        public void WriteRaw(ReadOnlySpan<byte> value) => stream.Write(value);
        public void WriteUInt32(uint value) { Span<byte> b = stackalloc byte[4]; BinaryPrimitives.WriteUInt32BigEndian(b, value); stream.Write(b); }
        public void WriteUInt64(ulong value) { Span<byte> b = stackalloc byte[8]; BinaryPrimitives.WriteUInt64BigEndian(b, value); stream.Write(b); }
        public void WriteBytes(byte[] value) { WriteUInt32((uint)value.Length); stream.Write(value); }
        public void WriteBytes(ReadOnlySpan<byte> value) { WriteUInt32((uint)value.Length); stream.Write(value); }
        public void WriteString(string value) => WriteBytes(Encoding.UTF8.GetBytes(value));
        public void WriteAttrs(uint mode)
        {
            if (mode == 0) { WriteUInt32(0); return; }
            WriteUInt32(AttrPermissions);
            WriteUInt32(mode);
        }
    }
}
