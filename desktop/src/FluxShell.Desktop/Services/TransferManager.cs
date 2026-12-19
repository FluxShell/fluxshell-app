using System.Collections.ObjectModel;
using System.IO;

namespace FluxShell.Desktop.Services;

internal enum TransferState { Queued, Running, Completed, Failed, Cancelled }

internal sealed class TransferItem
{
    public Guid Id { get; } = Guid.NewGuid();
    public Guid ProfileId { get; init; }
    public string ProfileName { get; init; } = "";
    public string Direction { get; init; } = "upload"; // upload / download
    public string LocalPath { get; init; } = "";
    public string RemotePath { get; init; } = "";
    public long Total { get; set; }
    public long Bytes { get; set; }
    public double Speed { get; set; }
    public TransferState State { get; set; } = TransferState.Queued;
    public string Error { get; set; } = "";
    public int Attempts { get; set; }
    internal CancellationTokenSource? Cancellation { get; set; }
    internal long SpeedMarkTime;
    internal long SpeedMarkBytes;
    public string DisplayName => Direction == "upload" ? Path.GetFileName(LocalPath) : RemotePath.TrimEnd('/').Split('/').Last();
    public double Fraction => Total > 0 ? Math.Clamp((double)Bytes / Total, 0, 1) : 0;
}

internal sealed class TransferManager : IDisposable
{
    readonly DesktopState state;
    readonly string knownHostsPath;
    readonly ObservableCollection<TransferItem> items = [];
    readonly object sync = new();
    readonly SemaphoreSlim signal = new(0);
    readonly CancellationTokenSource lifetime = new();
    readonly Task worker;
    TransferItem? current;

    internal event Action? Changed;
    internal IReadOnlyList<TransferItem> Items => items;

    internal TransferManager(DesktopState state, string knownHostsPath)
    {
        this.state = state;
        this.knownHostsPath = knownHostsPath;
        worker = Task.Run(WorkLoopAsync);
    }

    internal TransferItem EnqueueUpload(Guid profileId, string localPath, string remotePath)
    {
        var item = new TransferItem
        {
            ProfileId = profileId,
            ProfileName = state.Profiles.FirstOrDefault(p => p.Id == profileId)?.Name ?? "",
            Direction = "upload",
            LocalPath = localPath,
            RemotePath = remotePath,
            Total = File.Exists(localPath) ? new FileInfo(localPath).Length : 0
        };
        Add(item);
        return item;
    }

    internal TransferItem EnqueueDownload(Guid profileId, string remotePath, string localPath)
    {
        var item = new TransferItem
        {
            ProfileId = profileId,
            ProfileName = state.Profiles.FirstOrDefault(p => p.Id == profileId)?.Name ?? "",
            Direction = "download",
            LocalPath = localPath,
            RemotePath = remotePath
        };
        Add(item);
        return item;
    }

    void Add(TransferItem item)
    {
        lock (sync) items.Insert(0, item);
        signal.Release();
        Changed?.Invoke();
    }

    void Notify() => Changed?.Invoke();

    internal void Cancel(Guid id)
    {
        TransferItem? item;
        lock (sync) item = items.FirstOrDefault(i => i.Id == id);
        if (item is null) return;
        if (item.State == TransferState.Queued)
        {
            item.State = TransferState.Cancelled;
            Notify();
            return;
        }
        if (item.State == TransferState.Running)
        {
            try { item.Cancellation?.Cancel(); } catch { }
        }
    }

    internal void Retry(Guid id)
    {
        lock (sync)
        {
            var item = items.FirstOrDefault(i => i.Id == id);
            if (item is null || item.State is TransferState.Running or TransferState.Queued) return;
            item.State = TransferState.Queued;
            item.Error = "";
            item.Bytes = 0;
            item.Speed = 0;
            item.Attempts = 0;
        }
        signal.Release();
        Notify();
    }

    internal void Remove(Guid id)
    {
        lock (sync)
        {
            var item = items.FirstOrDefault(i => i.Id == id);
            if (item is null || item.State == TransferState.Running) return;
            items.Remove(item);
        }
        Notify();
    }

    async Task WorkLoopAsync()
    {
        while (!lifetime.IsCancellationRequested)
        {
            try { await signal.WaitAsync(lifetime.Token); }
            catch (OperationCanceledException) { break; }
            while (true)
            {
                TransferItem? next;
                lock (sync) next = items.LastOrDefault(i => i.State == TransferState.Queued);
                if (next is null) break;
                await RunAsync(next);
            }
        }
    }

    async Task RunAsync(TransferItem item)
    {
        var profile = state.Profiles.FirstOrDefault(p => p.Id == item.ProfileId);
        item.State = TransferState.Running;
        item.Attempts++;
        item.Bytes = 0;
        item.Speed = 0;
        item.Error = "";
        item.Cancellation = CancellationTokenSource.CreateLinkedTokenSource(lifetime.Token);
        current = item;
        item.SpeedMarkTime = Environment.TickCount64;
        item.SpeedMarkBytes = 0;
        long lastNotify = 0;
        var progress = new Progress<(long Bytes, long Total)>(p =>
        {
            item.Bytes = p.Bytes;
            if (p.Total > 0) item.Total = p.Total;
            long now = Environment.TickCount64;
            long dt = now - item.SpeedMarkTime;
            if (dt >= 500)
            {
                item.Speed = (item.Bytes - item.SpeedMarkBytes) * 1000.0 / dt;
                item.SpeedMarkTime = now;
                item.SpeedMarkBytes = item.Bytes;
            }
            if (now - lastNotify >= 90)
            {
                lastNotify = now;
                Notify();
            }
        });
        try
        {
            if (profile is null) throw new IOException("SSH profile was deleted / Профиль SSH удалён");
            await using var client = await SftpClient.ConnectAsync(profile, state, knownHostsPath, item.Cancellation.Token);
            if (item.Direction == "upload") await client.UploadAsync(item.LocalPath, item.RemotePath, progress, item.Cancellation.Token);
            else await client.DownloadAsync(item.RemotePath, item.LocalPath, progress, item.Cancellation.Token);
            item.State = TransferState.Completed;
            item.Bytes = item.Total;
            item.Speed = 0;
            item.Error = "";
        }
        catch (OperationCanceledException)
        {
            item.State = TransferState.Cancelled;
            item.Speed = 0;
            item.Error = "";
        }
        catch (Exception e)
        {
            item.State = TransferState.Failed;
            item.Speed = 0;
            item.Error = e.Message;
        }
        finally
        {
            item.Cancellation?.Dispose();
            item.Cancellation = null;
            current = null;
            Notify();
        }
    }

    public void Dispose()
    {
        lifetime.Cancel();
        try { current?.Cancellation?.Cancel(); } catch { }
        try { worker.Wait(TimeSpan.FromSeconds(1)); } catch { }
        lifetime.Dispose();
        signal.Dispose();
    }
}
