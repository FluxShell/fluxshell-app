using System.IO;
using System.Windows;

namespace FluxShell.Desktop;

/// <summary>
/// Interaction logic for App.xaml
/// </summary>
public partial class App : Application
{
    protected override void OnStartup(StartupEventArgs e)
    {
        if (e.Args.Contains("--askpass") ||
            string.Equals(Environment.GetEnvironmentVariable("FLUXSHELL_ASKPASS"), "1", StringComparison.Ordinal))
        {
            int code = Services.SshCredentialResolver.RunAskPass(e.Args);
            Shutdown(code);
            return;
        }
        base.OnStartup(e);
        var window = new MainWindow();
        MainWindow = window;
        window.Show();
    }
}
