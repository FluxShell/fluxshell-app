using System.Windows;
using FluxShell.Desktop.Controls;
using System.Windows.Input;
using System.Windows.Media;

namespace FluxShell.Desktop.Dialogs;

public partial class MessageDialog : Window
{
    public string Result { get; private set; } = "";

    public MessageDialog(string title, string message, string okLabel, bool error = true)
    {
        InitializeComponent();
        Ui.FitWindow(this, 470);
        Title = title;
        TitleText.Text = title;
        MessageText.Text = message;
        OkButton.Content = okLabel;
        if (!error)
        {
            IconBadge.Background = (Brush)FindResource("Brush.EmeraldBg");
            IconBadge.BorderBrush = (Brush)FindResource("Brush.EmeraldBorder");
            DialogIcon.Foreground = (Brush)FindResource("Brush.Emerald");
        }
    }

    public static void Show(Window? owner, string title, string message, string okLabel, bool error = true)
    {
        var dialog = new MessageDialog(title, message, okLabel, error);
        if (owner is not null && owner.IsVisible)
        {
            dialog.Owner = owner;
            dialog.WindowStartupLocation = WindowStartupLocation.CenterOwner;
        }
        else
        {
            dialog.WindowStartupLocation = WindowStartupLocation.CenterScreen;
        }
        dialog.ShowDialog();
    }

    void Header_MouseLeftButtonDown(object sender, MouseButtonEventArgs e)
    {
        if (e.ButtonState == MouseButtonState.Pressed)
        {
            DragMove();
        }
    }

    void Close_Click(object sender, RoutedEventArgs e)
    {
        DialogResult = true;
    }
}
