using System.Globalization;
using System.IO;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using FluxShell.Desktop.Controls;
using FluxShell.Desktop.Services;
using Microsoft.Win32;

namespace FluxShell.Desktop.Dialogs;

public partial class ProfileDialog : Window
{
    readonly bool russian;
    readonly Profile? existing;
    readonly DesktopState state;
    readonly string? stateDirectory;
    bool populatingKeys;
    internal Profile? Result { get; private set; }

    sealed record JumpChoice(string Label, Guid? Id)
    {
        public override string ToString() => Label;
    }

    sealed record KeyChoice(string Label, string? Path)
    {
        public override string ToString() => Label;
    }

    string T(string ru, string en) => russian ? ru : en;

    internal ProfileDialog(Profile? profile, DesktopState state, string? stateDirectory = null, string? initialKey = null)
    {
        InitializeComponent();
        Ui.FitWindow(this, 660);
        FormScroll.SizeChanged += (_, _) => ArrangeForm();
        Loaded += (_, _) => ArrangeForm();
        existing = profile;
        this.state = state;
        this.stateDirectory = stateDirectory;
        russian = state.Russian;

        Title = T("Профиль SSH", "SSH profile");
        TitleText.Text = profile is null ? T("Новый SSH-профиль", "New SSH profile") : T("Изменить SSH-профиль", "Edit SSH profile");
        NameLabel.Text = T("Название", "Name");
        HostLabel.Text = T("Сервер", "Host");
        GroupLabel.Text = T("Группа", "Group");
        UserLabel.Text = T("Пользователь", "User");
        PortLabel.Text = T("Порт", "Port");
        AuthLabel.Text = T("Авторизация", "Authentication");
        JumpLabel.Text = "ProxyJump";
        KeyLabel.Text = T("Файл ключа", "Identity file");
        BrowseButton.Content = T("Обзор…", "Browse…");
        PasswordLabel.Text = T("Пароль SSH-сервера", "SSH server password");
        PassphraseLabel.Text = T("Парольная фраза ключа", "Key passphrase");
        PasswordRememberCheck.Content = T("Запомнить пароль", "Remember password");
        PassphraseRememberCheck.Content = T("Запомнить парольную фразу", "Remember passphrase");
        PasswordShowButton.Content = T("Показать", "Show");
        PassphraseShowButton.Content = T("Показать", "Show");
        PasswordShowButton.ToolTip = T("Показать или скрыть пароль SSH-сервера", "Show or hide the SSH server password");
        PassphraseShowButton.ToolTip = T("Показать или скрыть парольную фразу ключа", "Show or hide the key passphrase");
        SavedKeyHint.Text = T(
            "Можно выбрать ключ из центра SSH или указать внешний файл. Поддерживаются защищённые и незащищённые ключи OpenSSH.",
            "Choose a key from the SSH center or an external file. Protected and unprotected OpenSSH keys are supported.");
        AdvancedTitle.Text = T("Подключение и восстановление", "Connection and recovery");
        KeepAliveLabel.Text = T("KeepAlive, сек", "KeepAlive, sec");
        TimeoutLabel.Text = T("Тайм-аут, сек", "Timeout, sec");
        ReconnectLabel.Text = T("Повторов", "Retries");
        TmuxCheck.Content = T("Постоянная tmux-сессия", "Persistent tmux session");
        TmuxBox.Tag = T("Имя сессии (например, flux_work)", "Session name (e.g. flux_work)");
        FavoriteCheck.Content = T("В избранном", "Favorite");
        TmuxHint.Text = T(
            "При обрыве соединения вкладка автоматически переподключится и продолжит ту же tmux-сессию. Имя сессии можно использовать на Android и Windows.",
            "If the connection drops, the tab reconnects automatically and resumes the same tmux session. The session name can be shared between Android and Windows.");
        CancelButton.Content = T("Отмена", "Cancel");
        SaveButton.Content = T("Сохранить", "Save");
        HintText.Text = T(
            "OpenSSH проверяет ключи серверов через отдельный known_hosts. Пароль SSH-сервера и парольная фраза приватного ключа хранятся раздельно и шифруются Windows DPAPI (CurrentUser), только если включено сохранение.",
            "OpenSSH verifies host keys using a dedicated known_hosts file. The SSH server password and private-key passphrase are stored separately and encrypted with Windows DPAPI (CurrentUser) only when remembering is enabled.");

        NameBox.Tag = T("Например, Production", "e.g. Production");
        HostBox.Tag = "example.com";
        GroupBox.Tag = T("Например, Servers", "e.g. Servers");
        UserBox.Tag = "alice";
        KeyBox.Tag = T("Необязательно: C:\\Users\\…\\.ssh\\id_ed25519", "Optional: C:\\Users\\…\\.ssh\\id_ed25519");
        NameBox.Text = profile?.Name ?? "";
        HostBox.Text = profile?.Host ?? "";
        GroupBox.Text = profile?.Group ?? "";
        UserBox.Text = profile?.User ?? "";
        PortBox.Text = (profile?.Port ?? 22).ToString(CultureInfo.InvariantCulture);
        KeyBox.Text = !string.IsNullOrWhiteSpace(profile?.Key) ? profile!.Key : (initialKey ?? "");
        KeepAliveBox.Text = (profile?.KeepAlive ?? 30).ToString(CultureInfo.InvariantCulture);
        TimeoutBox.Text = (profile?.ConnectTimeout ?? 10).ToString(CultureInfo.InvariantCulture);
        ReconnectBox.Text = (profile?.ReconnectAttempts ?? 3).ToString(CultureInfo.InvariantCulture);
        TmuxCheck.IsChecked = profile?.PersistentTmux ?? false;
        TmuxBox.Text = profile?.TmuxSession ?? "";
        TmuxBox.IsEnabled = TmuxCheck.IsChecked == true;
        FavoriteCheck.IsChecked = profile?.Favorite ?? false;
        // Remembering is on by default to match the previous always-DPAPI behaviour;
        // the user can opt out per secret with the visible toggles.
        PasswordRememberCheck.IsChecked = true;
        PassphraseRememberCheck.IsChecked = true;

        AuthCombo.Items.Add(T("SSH Agent / ключи по умолчанию", "SSH Agent / default keys"));
        AuthCombo.Items.Add(T("Ключ из файла", "Identity file"));
        AuthCombo.Items.Add(T("Пароль (DPAPI)", "Password (DPAPI)"));
        string mode = profile is not null
            ? SshAuthMode.Effective(profile)
            : (!string.IsNullOrWhiteSpace(initialKey) ? "key" : "agent");
        AuthCombo.SelectedIndex = mode == "password" ? 2 : mode == "key" ? 1 : 0;

        var jumpChoices = new List<JumpChoice> { new(T("Без ProxyJump", "No ProxyJump"), null) };
        foreach (var p in state.Profiles.Where(p => p.Id != profile?.Id).OrderBy(p => p.Group).ThenBy(p => p.Name))
            jumpChoices.Add(new JumpChoice((string.IsNullOrWhiteSpace(p.Group) ? "" : "[" + p.Group + "] ") + p.Name + " · " + p.Target, p.Id));
        JumpCombo.ItemsSource = jumpChoices;
        JumpCombo.DisplayMemberPath = "Label";
        JumpCombo.SelectedItem = jumpChoices.FirstOrDefault(c => c.Id == profile?.JumpProfileId) ?? jumpChoices[0];

        populatingKeys = true;
        var keyChoices = new List<KeyChoice>
        {
            new(T("Выбрать сохранённый ключ FluxShell…", "Choose a saved FluxShell key…"), null)
        };
        if (!string.IsNullOrEmpty(stateDirectory))
        {
            foreach (var key in SshKeyService.List(SshKeyService.KeysDirectory(stateDirectory)))
            {
                string stateLabel = key.Encrypted ? T("защищённый", "protected") : T("без парольной фразы", "no passphrase");
                keyChoices.Add(new KeyChoice(key.Name + " · " + stateLabel + " · " + key.Algorithm, key.Path));
            }
        }
        SavedKeyCombo.ItemsSource = keyChoices;
        SavedKeyCombo.DisplayMemberPath = "Label";
        string currentKey = KeyBox.Text.Trim();
        var selectedKey = keyChoices.FirstOrDefault(c => c.Path is not null && string.Equals(c.Path, currentKey, StringComparison.OrdinalIgnoreCase));
        SavedKeyCombo.SelectedItem = selectedKey ?? keyChoices[0];
        populatingKeys = false;

        PasswordHint.Text = !string.IsNullOrEmpty(profile?.EncryptedPassword)
            ? T("Пароль сохранён в DPAPI (CurrentUser). Оставьте поле пустым, чтобы сохранить его, или введите новый.",
                "A password is stored with DPAPI (CurrentUser). Leave blank to keep it or enter a new one.")
            : T("Пароль SSH-сервера шифруется Windows DPAPI (CurrentUser) при включённом «Запомнить пароль». Без сохранения он действует до перезапуска приложения или вводится в терминале.",
                "The SSH server password is encrypted with Windows DPAPI (CurrentUser) when \"Remember password\" is enabled. Otherwise it lasts until restart or is typed in the terminal.");
        PassphraseHint.Text = !string.IsNullOrEmpty(profile?.EncryptedPassphrase)
            ? T("Парольная фраза сохранена в DPAPI (CurrentUser) отдельно от пароля сервера. Оставьте поле пустым, чтобы сохранить её, или введите новую.",
                "The passphrase is stored with DPAPI (CurrentUser), separate from the server password. Leave blank to keep it or enter a new one.")
            : T("Парольная фраза приватного ключа хранится отдельно от пароля SSH-сервера и шифруется Windows DPAPI (CurrentUser) при включённом сохранении.",
                "The private-key passphrase is stored separately from the SSH server password and encrypted with Windows DPAPI (CurrentUser) when remembering is enabled.");
        UpdateAuthVisibility();
        Loaded += (_, _) => { ArrangeForm(); NameBox.Focus(); NameBox.SelectAll(); };
    }

    void ArrangeForm()
    {
        double width = FormScroll.ActualWidth;
        if (width <= 0) width = Math.Max(0, Width - 44);
        if (width <= 0) return;
        bool narrow = width < 560;
        if (narrow)
        {
            BasicGrid.ColumnDefinitions[0].Width = new GridLength(1, GridUnitType.Star);
            BasicGrid.ColumnDefinitions[1].Width = new GridLength(1, GridUnitType.Star);
            BasicGrid.ColumnDefinitions[2].Width = new GridLength(0);
            Grid.SetRow(NameField, 0); Grid.SetColumn(NameField, 0); Grid.SetColumnSpan(NameField, 1); NameField.Margin = new Thickness(0, 0, 8, 0);
            Grid.SetRow(HostField, 0); Grid.SetColumn(HostField, 1); Grid.SetColumnSpan(HostField, 1); HostField.Margin = new Thickness(0);
            Grid.SetRow(GroupField, 1); Grid.SetColumn(GroupField, 0); Grid.SetColumnSpan(GroupField, 2); GroupField.Margin = new Thickness(0, 12, 0, 0);

            AuthGrid.ColumnDefinitions[0].Width = new GridLength(1, GridUnitType.Star);
            AuthGrid.ColumnDefinitions[1].Width = new GridLength(0);
            Grid.SetRow(AuthField, 0); Grid.SetColumn(AuthField, 0); Grid.SetColumnSpan(AuthField, 2); AuthField.Margin = new Thickness(0);
            Grid.SetRow(JumpField, 1); Grid.SetColumn(JumpField, 0); Grid.SetColumnSpan(JumpField, 2); JumpField.Margin = new Thickness(0, 12, 0, 0);
        }
        else
        {
            BasicGrid.ColumnDefinitions[0].Width = new GridLength(1, GridUnitType.Star);
            BasicGrid.ColumnDefinitions[1].Width = new GridLength(1, GridUnitType.Star);
            BasicGrid.ColumnDefinitions[2].Width = new GridLength(150);
            Grid.SetRow(NameField, 0); Grid.SetColumn(NameField, 0); Grid.SetColumnSpan(NameField, 1); NameField.Margin = new Thickness(0, 0, 6, 0);
            Grid.SetRow(HostField, 0); Grid.SetColumn(HostField, 1); Grid.SetColumnSpan(HostField, 1); HostField.Margin = new Thickness(6, 0, 6, 0);
            Grid.SetRow(GroupField, 0); Grid.SetColumn(GroupField, 2); Grid.SetColumnSpan(GroupField, 1); GroupField.Margin = new Thickness(6, 0, 0, 0);

            AuthGrid.ColumnDefinitions[0].Width = new GridLength(1, GridUnitType.Star);
            AuthGrid.ColumnDefinitions[1].Width = new GridLength(1, GridUnitType.Star);
            Grid.SetRow(AuthField, 0); Grid.SetColumn(AuthField, 0); Grid.SetColumnSpan(AuthField, 1); AuthField.Margin = new Thickness(0, 0, 6, 0);
            Grid.SetRow(JumpField, 0); Grid.SetColumn(JumpField, 1); Grid.SetColumnSpan(JumpField, 1); JumpField.Margin = new Thickness(6, 0, 0, 0);
        }
    }

    void UpdateAuthVisibility()
    {
        int index = AuthCombo.SelectedIndex;
        bool password = index == 2;
        bool key = index == 1;
        KeyPanel.Visibility = key ? Visibility.Visible : Visibility.Collapsed;
        PassphrasePanel.Visibility = key ? Visibility.Visible : Visibility.Collapsed;
        PasswordPanel.Visibility = password ? Visibility.Visible : Visibility.Collapsed;
    }

    void AuthCombo_SelectionChanged(object sender, SelectionChangedEventArgs e)
    {
        if (IsInitialized) UpdateAuthVisibility();
    }

    void SavedKeyCombo_SelectionChanged(object sender, SelectionChangedEventArgs e)
    {
        if (populatingKeys) return;
        if (SavedKeyCombo.SelectedItem is KeyChoice { Path: not null } choice)
            KeyBox.Text = choice.Path;
    }

    void TmuxCheck_Click(object sender, RoutedEventArgs e)
    {
        TmuxBox.IsEnabled = TmuxCheck.IsChecked == true;
        if (TmuxBox.IsEnabled && string.IsNullOrWhiteSpace(TmuxBox.Text) && !string.IsNullOrWhiteSpace(NameBox.Text))
            TmuxBox.Text = Profile.DefaultTmuxSession(NameBox.Text.Trim());
    }

    static string SecretValue(PasswordBox secret, TextBox plain) => secret.Visibility == Visibility.Visible ? secret.Password : plain.Text;

    void ToggleSecret(PasswordBox secret, TextBox plain, Button toggle)
    {
        if (secret.Visibility == Visibility.Visible)
        {
            plain.Text = secret.Password;
            secret.Visibility = Visibility.Collapsed;
            plain.Visibility = Visibility.Visible;
            toggle.Content = T("Скрыть", "Hide");
            plain.Focus();
            plain.CaretIndex = plain.Text.Length;
        }
        else
        {
            secret.Password = plain.Text;
            plain.Visibility = Visibility.Collapsed;
            secret.Visibility = Visibility.Visible;
            toggle.Content = T("Показать", "Show");
            secret.Focus();
        }
    }

    void PasswordShow_Click(object sender, RoutedEventArgs e) => ToggleSecret(PasswordBox, PasswordPlainBox, PasswordShowButton);

    void PassphraseShow_Click(object sender, RoutedEventArgs e) => ToggleSecret(PassphraseBox, PassphrasePlainBox, PassphraseShowButton);

    void ShowError(string message)
    {
        ErrorText.Text = message;
        ErrorBox.Visibility = Visibility.Visible;
    }

    void Header_MouseLeftButtonDown(object sender, MouseButtonEventArgs e)
    {
        if (e.ButtonState == MouseButtonState.Pressed) DragMove();
    }

    void Browse_Click(object sender, RoutedEventArgs e)
    {
        var dialog = new OpenFileDialog
        {
            Title = T("Выберите файл ключа", "Select identity file"),
            CheckFileExists = true,
            Filter = T("Все файлы|*.*", "All files|*.*")
        };
        if (dialog.ShowDialog(this) == true)
        {
            KeyBox.Text = dialog.FileName;
            if (SavedKeyCombo.ItemsSource is IEnumerable<KeyChoice> choices)
            {
                populatingKeys = true;
                SavedKeyCombo.SelectedItem = choices.FirstOrDefault(c => c.Path is not null && string.Equals(c.Path, dialog.FileName, StringComparison.OrdinalIgnoreCase))
                    ?? SavedKeyCombo.Items[0];
                populatingKeys = false;
            }
        }
    }

    void Save_Click(object sender, RoutedEventArgs e)
    {
        ErrorBox.Visibility = Visibility.Collapsed;
        string name = NameBox.Text.Trim();
        string host = HostBox.Text.Trim();
        string group = GroupBox.Text.Trim();
        string user = UserBox.Text.Trim();
        if (name.Length == 0 || host.Length == 0)
        {
            ShowError(T("Укажите название профиля и адрес сервера.", "Enter a profile name and host."));
            return;
        }
        if (!int.TryParse(PortBox.Text.Trim(), NumberStyles.None, CultureInfo.InvariantCulture, out int port) || port is < 1 or > 65535)
        {
            ShowError(T("Порт должен быть числом от 1 до 65535.", "Port must be a number between 1 and 65535."));
            return;
        }
        if (!int.TryParse(KeepAliveBox.Text.Trim(), NumberStyles.None, CultureInfo.InvariantCulture, out int keepAlive) || keepAlive is < 5 or > 120 ||
            !int.TryParse(TimeoutBox.Text.Trim(), NumberStyles.None, CultureInfo.InvariantCulture, out int timeout) || timeout is < 3 or > 60 ||
            !int.TryParse(ReconnectBox.Text.Trim(), NumberStyles.None, CultureInfo.InvariantCulture, out int retries) || retries is < 0 or > 10)
        {
            ShowError(T("KeepAlive: 5–120, тайм-аут: 3–60, повторов: 0–10.", "KeepAlive: 5–120, timeout: 3–60, retries: 0–10."));
            return;
        }
        int authIndex = AuthCombo.SelectedIndex;
        string authMode = authIndex == 2 ? "password" : authIndex == 1 ? "key" : "agent";
        string key = authMode == "key" ? KeyBox.Text.Trim() : "";
        if (authMode == "key" && key.Length == 0)
        {
            ShowError(T("Выберите файл ключа или переключитесь на SSH Agent.", "Select an identity file or switch to SSH Agent."));
            return;
        }
        if (authMode == "key" && !File.Exists(key))
        {
            ShowError(T("Файл ключа не найден: ", "Identity file not found: ") + key);
            return;
        }
        Guid? jumpId = (JumpCombo.SelectedItem as JumpChoice)?.Id;
        if (existing is not null && jumpId == existing.Id)
        {
            ShowError(T("Профиль не может быть ProxyJump для самого себя.", "A profile cannot be its own ProxyJump."));
            return;
        }
        try
        {
            string encryptedPassword = "";
            string? transientPassword = null;
            if (authMode == "password")
            {
                string entered = SecretValue(PasswordBox, PasswordPlainBox);
                bool remember = PasswordRememberCheck.IsChecked == true;
                if (entered.Length > 0)
                {
                    if (remember) encryptedPassword = SecretProtector.Protect(entered);
                    else transientPassword = entered;
                }
                else if (remember && existing is not null && !string.IsNullOrEmpty(existing.EncryptedPassword))
                {
                    encryptedPassword = existing.EncryptedPassword;
                }
            }
            string encryptedPassphrase = "";
            string? transientPassphrase = null;
            if (authMode == "key")
            {
                string entered = SecretValue(PassphraseBox, PassphrasePlainBox);
                bool remember = PassphraseRememberCheck.IsChecked == true;
                if (entered.Length > 0)
                {
                    if (remember) encryptedPassphrase = SecretProtector.Protect(entered);
                    else transientPassphrase = entered;
                }
                else if (remember && existing is not null && !string.IsNullOrEmpty(existing.EncryptedPassphrase))
                {
                    encryptedPassphrase = existing.EncryptedPassphrase;
                }
            }
            string tmuxSession = TmuxCheck.IsChecked == true ? TmuxBox.Text.Trim() : "";
            if (TmuxCheck.IsChecked == true && tmuxSession.Length == 0) tmuxSession = Profile.DefaultTmuxSession(name);
            var profile = new Profile(existing?.Id ?? Guid.NewGuid(), name, host, user, port, key)
            {
                Group = group,
                AuthMode = authMode,
                JumpProfileId = jumpId,
                KeepAlive = keepAlive,
                ConnectTimeout = timeout,
                ReconnectAttempts = retries,
                PersistentTmux = TmuxCheck.IsChecked == true,
                TmuxSession = tmuxSession,
                EncryptedPassword = encryptedPassword,
                EncryptedPassphrase = encryptedPassphrase,
                Favorite = FavoriteCheck.IsChecked == true,
                UpdatedAt = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()
            };
            profile.Validate();
            SessionSecretStore.Set(profile.Id, transientPassword, transientPassphrase);
            Result = profile;
            DialogResult = true;
        }
        catch (Exception ex) when (ex is FormatException or OverflowException or ArgumentException or IOException or InvalidOperationException)
        {
            ShowError(T("Проверьте параметры профиля. ", "Check the profile settings. ") + ex.Message);
        }
    }

    void Cancel_Click(object sender, RoutedEventArgs e) => DialogResult = false;
}
