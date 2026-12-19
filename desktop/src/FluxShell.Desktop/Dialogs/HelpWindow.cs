using System.Windows;
using System.Windows.Media;
using FluxShell.Desktop.Views;

namespace FluxShell.Desktop.Dialogs;

/// <summary>Non-modal contextual help window: main window state (inputs, selections) stays intact while it is open.</summary>
internal sealed class HelpWindow : Window
{
    HelpView? view;

    public HelpWindow(MainWindow shell, string articleId)
    {
        bool ru = shell.State.Russian;
        Title = (ru ? "Как пользоваться · " : "How to use · ") + "FluxShell";
        Width = 900; Height = 720; MinWidth = 560; MinHeight = 420;
        WindowStartupLocation = WindowStartupLocation.CenterOwner; ShowInTaskbar = false;
        Background = (Brush)Application.Current.FindResource("Brush.Bg"); Foreground = (Brush)Application.Current.FindResource("Brush.Text");
        var host = new System.Windows.Controls.ContentControl();
        var local = new HelpView(shell, articleId, openGuide: () => { shell.ShowPage(10); Close(); }, openHelp: id => view?.ShowArticle(id), compact: true);
        view = local;
        host.Content = local;
        Content = host;
    }
}
