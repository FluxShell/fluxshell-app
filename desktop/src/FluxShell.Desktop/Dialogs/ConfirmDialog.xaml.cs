using System.Windows;
using FluxShell.Desktop.Controls;
using System.Windows.Input;

namespace FluxShell.Desktop.Dialogs;

public partial class ConfirmDialog : Window
{
    public ConfirmDialog(string title, string message, string confirmLabel, string cancelLabel, bool danger = true)
    {
        InitializeComponent();
        Ui.FitWindow(this, 470);
        Title = title;
        TitleText.Text = title;
        MessageText.Text = message;
        ConfirmButton.Content = confirmLabel;
        CancelButton.Content = cancelLabel;
        if (!danger)
        {
            ConfirmButton.Style = (Style)FindResource("Button.Primary");
            IconBadge.Background = (System.Windows.Media.Brush)FindResource("Brush.EmeraldBg");
            IconBadge.BorderBrush = (System.Windows.Media.Brush)FindResource("Brush.EmeraldBorder");
            DialogIcon.Foreground = (System.Windows.Media.Brush)FindResource("Brush.Emerald");
            DialogIcon.Data = (System.Windows.Media.Geometry)FindResource("Icon.UiInfo");
        }
    }

    void Header_MouseLeftButtonDown(object sender, MouseButtonEventArgs e)
    {
        if (e.ButtonState == MouseButtonState.Pressed)
        {
            DragMove();
        }
    }

    void Confirm_Click(object sender, RoutedEventArgs e)
    {
        DialogResult = true;
    }

    void Cancel_Click(object sender, RoutedEventArgs e)
    {
        DialogResult = false;
    }
}
