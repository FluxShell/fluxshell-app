using System.Windows;
using FluxShell.Desktop.Controls;
using System.Windows.Input;

namespace FluxShell.Desktop.Dialogs;

public partial class PromptDialog : Window
{
    public string Value => ValueBox.Text;

    public PromptDialog(string title, string message, string initialValue, string confirmLabel, string cancelLabel, bool russian)
    {
        InitializeComponent();
        Ui.FitWindow(this, 470);
        Title = title;
        TitleText.Text = title;
        MessageText.Text = message;
        ValueBox.Text = initialValue;
        ConfirmButton.Content = confirmLabel;
        CancelButton.Content = cancelLabel;
        Loaded += (_, _) =>
        {
            ValueBox.Focus();
            ValueBox.SelectAll();
        };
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
