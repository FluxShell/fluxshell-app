using System.Windows.Threading;

namespace FluxShell.Desktop.Services;

/// <summary>UI contract required by RemoteHostService; implemented by MainWindow and by the isolated test harness (tests/RemoteHostChecks).</summary>
internal interface IRemoteHostShell
{
    DesktopState State { get; }
    Dispatcher Dispatcher { get; }
    string AppVersion { get; }
    void SaveState();
    string T(string ru, string en);
    void Notify(string title, string message);
    bool Confirm(string title, string message, string confirmLabel);
}
