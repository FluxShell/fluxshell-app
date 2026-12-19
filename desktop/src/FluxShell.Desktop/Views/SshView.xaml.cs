using System.IO;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using FluxShell.Desktop.Controls;
using FluxShell.Desktop.Dialogs;
using FluxShell.Desktop.Services;
using Microsoft.Win32;

namespace FluxShell.Desktop.Views;

public partial class SshView : UserControl
{
    readonly MainWindow shell;

    public SshView(MainWindow shell)
    {
        this.shell = shell;
        InitializeComponent();
        SizeChanged += (_, _) => ArrangeLayout();
        Loaded += (_, _) => ArrangeLayout();
        Build();
    }

    void ArrangeLayout()
    {
        double width = ActualWidth;
        if (width <= 0) return;
        bool narrow = width < 640;
        if (narrow)
        {
            HeroGrid.ColumnDefinitions[1].Width = new GridLength(0);
            Grid.SetRow(HeroActionPanel, 1);
            Grid.SetColumn(HeroActionPanel, 0);
            Grid.SetColumnSpan(HeroActionPanel, 2);
            HeroActionPanel.HorizontalAlignment = HorizontalAlignment.Left;
            HeroActionPanel.Margin = new Thickness(0, 16, 0, 0);
            KeysHeaderGrid.ColumnDefinitions[1].Width = new GridLength(0);
            Grid.SetRow(KeyActions, 1);
            Grid.SetColumn(KeyActions, 0);
            Grid.SetColumnSpan(KeyActions, 2);
            KeyActions.HorizontalAlignment = HorizontalAlignment.Left;
            KeyActions.Margin = new Thickness(0, 10, 0, 0);
            KeysTitlePanel.Margin = new Thickness(0);
        }
        else
        {
            HeroGrid.ColumnDefinitions[1].Width = GridLength.Auto;
            Grid.SetRow(HeroActionPanel, 0);
            Grid.SetColumn(HeroActionPanel, 1);
            Grid.SetColumnSpan(HeroActionPanel, 1);
            HeroActionPanel.HorizontalAlignment = HorizontalAlignment.Stretch;
            HeroActionPanel.Margin = new Thickness(20, 0, 0, 0);
            KeysHeaderGrid.ColumnDefinitions[1].Width = GridLength.Auto;
            Grid.SetRow(KeyActions, 0);
            Grid.SetColumn(KeyActions, 1);
            Grid.SetColumnSpan(KeyActions, 1);
            KeyActions.HorizontalAlignment = HorizontalAlignment.Right;
            KeyActions.Margin = new Thickness(0);
            KeysTitlePanel.Margin = new Thickness(0, 0, 16, 0);
        }
    }

    string T(string ru, string en) => shell.T(ru, en);

    static StackPanel ButtonContent(string text, string? iconKey, Brush? iconBrush = null)
    {
        var panel = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
        if (iconKey is not null)
        {
            panel.Children.Add(new FluxIcon
            {
                Data = (Geometry)Application.Current.FindResource(iconKey),
                Width = 15, Height = 15,
                Foreground = iconBrush ?? (Brush)Application.Current.FindResource("Brush.Emerald"),
                Margin = new Thickness(0, 0, 8, 0)
            });
        }
        panel.Children.Add(new TextBlock { Text = text, VerticalAlignment = VerticalAlignment.Center });
        return panel;
    }

    void Build()
    {
        EyebrowText.Text = "OPENSSH · PROXYJUMP · TMUX";
        IntroTitle.Text = T("SSH-центр", "SSH center");
        IntroSubtitle.Text = T(
            "Профили OpenSSH с ProxyJump, ключами, SSH Agent, паролями и парольными фразами в DPAPI, tmux и проверкой ключей серверов. Подключение открывает терминал или единое рабочее пространство сервера.",
            "OpenSSH profiles with ProxyJump, keys, SSH Agent, DPAPI passwords and key passphrases, tmux and host-key verification. Connect in a terminal or open the unified server workspace.");
        NewProfileButton.Content = ButtonContent(T("Новый профиль", "New profile"), "Icon.NavPlus", new SolidColorBrush(Color.FromRgb(6, 19, 13)));
        int count = shell.State.Profiles.Count;
        CountText.Text = T($"Профилей: {count}", $"Profiles: {count}");

        ListTitle.Text = T("Сохранённые профили", "Saved profiles");
        ListSubtitle.Text = T(
            "Группы, ProxyJump и параметры восстановления применяются при каждом подключении. Пароль SSH-сервера и парольная фраза ключа передаются OpenSSH через защищённый askpass и хранятся в DPAPI раздельно.",
            "Groups, ProxyJump and recovery settings apply to every connection. The SSH server password and key passphrase are supplied to OpenSSH through protected askpass and stored separately with DPAPI.");

        KeysTitle.Text = T("SSH-ключи", "SSH keys");
        KeysSubtitle.Text = T(
            "Генерация ED25519 и импорт защищённых или незащищённых ключей OpenSSH. Сохранённые ключи можно выбрать в профиле. Закрытые ключи не отображаются и не синхронизируются.",
            "Generate ED25519 or import protected or unprotected OpenSSH keys. Saved keys can be chosen in a profile. Private keys are never displayed or synchronized.");
        KeyActions.Children.Clear();
        var generate = Ui.Button(T("Создать ED25519", "Create ED25519"), "Icon.NavPlus", () => _ = GenerateKeyAsync(), small: true);
        generate.Margin = new Thickness(0, 0, 8, 6);
        KeyActions.Children.Add(generate);
        var import = Ui.Button(T("Импортировать", "Import"), "Icon.SftpUpload", () => _ = ImportKeyAsync(), small: true);
        import.Margin = new Thickness(0, 0, 8, 6);
        KeyActions.Children.Add(import);

        HistoryTitle.Text = T("История подключений", "Connection history");
        HistorySubtitle.Text = T("Локальный журнал открытых SSH-сессий без паролей и секретов.", "Local log of opened SSH sessions without passwords or secrets.");

        BuildProfiles();
        BuildKeys();
        BuildHistory();
    }

    void BuildProfiles()
    {
        ProfileList.Children.Clear();
        if (shell.State.Profiles.Count == 0)
        {
            var empty = new StackPanel { HorizontalAlignment = HorizontalAlignment.Center, MaxWidth = 460, Margin = new Thickness(24) };
            empty.Children.Add(new Border
            {
                Width = 58, Height = 58, CornerRadius = new CornerRadius(16), HorizontalAlignment = HorizontalAlignment.Center,
                Background = (Brush)FindResource("Brush.SurfaceAlt"), BorderBrush = (Brush)FindResource("Brush.Border"), BorderThickness = new Thickness(1),
                Child = new FluxIcon { Data = (Geometry)FindResource("Icon.NavShield"), Width = 26, Height = 26, Foreground = (Brush)FindResource("Brush.TextMuted") }
            });
            empty.Children.Add(new TextBlock
            {
                Text = T("Профилей пока нет", "No profiles yet"), FontSize = 15, FontWeight = FontWeights.SemiBold,
                Foreground = (Brush)FindResource("Brush.Text"), HorizontalAlignment = HorizontalAlignment.Center, Margin = new Thickness(0, 14, 0, 0)
            });
            empty.Children.Add(new TextBlock
            {
                Text = T("Создайте профиль с сервером, группой, ProxyJump и способом авторизации.",
                    "Create a profile with a host, group, ProxyJump and authentication mode."),
                FontSize = 12, Foreground = (Brush)FindResource("Brush.TextMuted"), TextAlignment = TextAlignment.Center,
                TextWrapping = TextWrapping.Wrap, LineHeight = 18, Margin = new Thickness(0, 6, 0, 0)
            });
            var add = new Button
            {
                Style = (Style)FindResource("Button.Secondary"), HorizontalAlignment = HorizontalAlignment.Center,
                Margin = new Thickness(0, 16, 0, 0), Content = ButtonContent(T("Создать профиль", "Create profile"), "Icon.NavPlus")
            };
            add.Click += (_, _) => EditProfile(null);
            empty.Children.Add(add);
            ProfileList.Children.Add(Ui.Card(empty, 28));
            return;
        }

        foreach (var group in shell.State.Profiles
                     .GroupBy(p => string.IsNullOrWhiteSpace(p.Group) ? T("Без группы", "Ungrouped") : p.Group)
                     .OrderBy(g => g.Key == T("Без группы", "Ungrouped") ? 1 : 0).ThenBy(g => g.Key, StringComparer.OrdinalIgnoreCase))
        {
            var groupHeader = new Grid { Margin = new Thickness(2, 6, 0, 8) };
            groupHeader.Children.Add(new TextBlock
            {
                Text = group.Key.ToUpperInvariant() + "  ·  " + group.Count(),
                FontSize = 10.5, FontWeight = FontWeights.SemiBold, Foreground = (Brush)FindResource("Brush.TextMuted"),
                TextWrapping = TextWrapping.Wrap
            });
            ProfileList.Children.Add(groupHeader);
            foreach (var profile in group.OrderByDescending(p => p.Favorite).ThenBy(p => p.Name, StringComparer.OrdinalIgnoreCase))
                ProfileList.Children.Add(BuildProfileCard(profile));
        }
    }

    Border BuildProfileCard(Profile profile)
    {
        var grid = new Grid();
        grid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        grid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

        var badge = new Border
        {
            Width = 42, Height = 42, CornerRadius = new CornerRadius(11),
            Background = (Brush)FindResource(profile.Favorite ? "Brush.EmeraldSoft" : "Brush.SurfaceAlt"),
            BorderBrush = (Brush)FindResource(profile.Favorite ? "Brush.EmeraldBorder" : "Brush.Border"),
            BorderThickness = new Thickness(1), VerticalAlignment = VerticalAlignment.Center,
            Child = new FluxIcon
            {
                Data = (Geometry)FindResource(profile.Favorite ? "Icon.UiHeart" : "Icon.NavServer"),
                Width = 18, Height = 18, Foreground = (Brush)FindResource("Brush.Emerald")
            }
        };
        grid.Children.Add(badge);

        var details = new StackPanel { Margin = new Thickness(13, 0, 12, 0), VerticalAlignment = VerticalAlignment.Center };
        details.Children.Add(new TextBlock
        {
            Text = profile.Name, FontSize = 13.5, FontWeight = FontWeights.SemiBold,
            Foreground = (Brush)FindResource("Brush.Text"), TextWrapping = TextWrapping.Wrap
        });
        details.Children.Add(new TextBlock
        {
            Text = profile.Target, FontFamily = new FontFamily("Cascadia Mono, Consolas"), FontSize = 11,
            Foreground = (Brush)FindResource("Brush.TextSecondary"), Margin = new Thickness(0, 2, 0, 0), TextWrapping = TextWrapping.Wrap
        });
        string effectiveMode = SshAuthMode.Effective(profile);
        string auth = effectiveMode switch
        {
            "password" => T("Пароль SSH · DPAPI", "SSH password · DPAPI"),
            "key" => T("Ключ: ", "Key: ") + Path.GetFileName(profile.Key) +
                     (!string.IsNullOrEmpty(profile.EncryptedPassphrase) ? T(" · парольная фраза DPAPI", " · passphrase DPAPI") : ""),
            _ => "SSH Agent"
        };
        var jump = profile.JumpProfileId is Guid jid ? shell.State.Profiles.FirstOrDefault(p => p.Id == jid) : null;
        string extras = auth + "  ·  KeepAlive " + profile.KeepAlive + "s  ·  " + T("тайм-аут ", "timeout ") + profile.ConnectTimeout + "s";
        if (jump is not null) extras += "  ·  ProxyJump " + jump.Name;
        if (profile.PersistentTmux) extras += "  ·  tmux " + (string.IsNullOrWhiteSpace(profile.TmuxSession) ? Profile.DefaultTmuxSession(profile.Name) : profile.TmuxSession);
        details.Children.Add(new TextBlock
        {
            Text = extras, FontSize = 10.5, Foreground = (Brush)FindResource("Brush.TextMuted"),
            Margin = new Thickness(0, 2, 0, 0), TextWrapping = TextWrapping.Wrap
        });
        Grid.SetColumn(details, 1);
        grid.Children.Add(details);

        var actions = new WrapPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
        var connect = Ui.Button(T("Подключиться", "Connect"), "Icon.NavTerminal", () => shell.OpenSession(profile.Id.ToString()), small: true);
        connect.Margin = new Thickness(0, 0, 8, 6);
        actions.Children.Add(connect);
        var workspace = Ui.Button(T("Workspace", "Workspace"), "Icon.DrawerWorkspace", () => shell.OpenServerWorkspace(profile), small: true);
        workspace.Margin = new Thickness(0, 0, 8, 6);
        actions.Children.Add(workspace);
        var verify = Ui.IconButton("Icon.NavShield", T("Проверить ключ сервера", "Verify host key"), () => _ = VerifyHostAsync(profile));
        verify.Margin = new Thickness(0, 0, 8, 6);
        actions.Children.Add(verify);
        var edit = Ui.IconButton("Icon.SftpRename", T("Изменить профиль", "Edit profile"), () => EditProfile(profile));
        edit.Margin = new Thickness(0, 0, 6, 6);
        actions.Children.Add(edit);
        var delete = Ui.IconButton("Icon.SftpTrash", T("Удалить профиль", "Delete profile"), () => DeleteProfile(profile), danger: true);
        delete.Margin = new Thickness(0, 0, 0, 6);
        actions.Children.Add(delete);
        Grid.SetColumn(actions, 2);
        grid.Children.Add(actions);

        void Arrange(double width)
        {
            bool narrow = width > 0 && width < 620;
            if (narrow)
            {
                Grid.SetRow(actions, 1);
                Grid.SetColumn(actions, 0);
                Grid.SetColumnSpan(actions, 3);
                actions.HorizontalAlignment = HorizontalAlignment.Stretch;
                actions.Margin = new Thickness(0, 10, 0, 0);
                Grid.SetColumnSpan(details, 2);
                details.Margin = new Thickness(13, 0, 0, 0);
            }
            else
            {
                Grid.SetRow(actions, 0);
                Grid.SetColumn(actions, 2);
                Grid.SetColumnSpan(actions, 1);
                actions.HorizontalAlignment = HorizontalAlignment.Right;
                actions.Margin = new Thickness(0);
                Grid.SetColumnSpan(details, 1);
                details.Margin = new Thickness(13, 0, 12, 0);
            }
        }

        var card = Ui.Card(grid, 14, new Thickness(0, 0, 0, 8));
        card.SizeChanged += (_, _) => Arrange(card.ActualWidth);
        return card;
    }

    void BuildKeys()
    {
        KeyList.Children.Clear();
        string dir = SshKeyService.KeysDirectory(shell.StateDirectory);
        var keys = SshKeyService.List(dir);
        if (keys.Count == 0)
        {
            KeyList.Children.Add(Ui.Card(Ui.Text(T("Ключей пока нет. Создайте ED25519 или импортируйте существующий OpenSSH-ключ.",
                "No keys yet. Create an ED25519 key or import an existing OpenSSH key."), 12, "Brush.TextMuted", wrap: true), 16));
            return;
        }
        foreach (var key in keys)
        {
            var grid = new Grid();
            grid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
            grid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
            grid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            grid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            var icon = new Border
            {
                Width = 36, Height = 36, CornerRadius = new CornerRadius(9), Background = (Brush)FindResource("Brush.SurfaceAlt"),
                BorderBrush = (Brush)FindResource("Brush.Border"), BorderThickness = new Thickness(1),
                Child = new FluxIcon { Data = (Geometry)FindResource("Icon.NavKey"), Width = 16, Height = 16, Foreground = (Brush)FindResource("Brush.Emerald") }
            };
            grid.Children.Add(icon);
            var text = new StackPanel { Margin = new Thickness(12, 0, 10, 0), VerticalAlignment = VerticalAlignment.Center };
            text.Children.Add(Ui.Text(key.Name, 12.5, "Brush.Text", FontWeights.Medium, wrap: true));
            text.Children.Add(Ui.Text(key.Encrypted ? T("Зашифрованный ключ", "Encrypted key") : T("Открытый ключ доступен для копирования", "Public key available to copy"), 10.5, "Brush.TextMuted", wrap: true));
            if (!string.IsNullOrWhiteSpace(key.PublicKey))
            {
                var publicKey = Ui.Text(key.PublicKey, 9.5, "Brush.TextSecondary", wrap: true);
                publicKey.FontFamily = new FontFamily("Cascadia Mono, Consolas");
                publicKey.ToolTip = key.PublicKey;
                publicKey.Margin = new Thickness(0, 2, 0, 0);
                text.Children.Add(publicKey);
            }
            Grid.SetColumn(text, 1);
            grid.Children.Add(text);
            var actions = new WrapPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
            var use = Ui.Button(T("В профиль", "Use in profile"), "Icon.NavPlus", () => EditProfile(null, key.Path), small: true);
            use.Margin = new Thickness(0, 0, 8, 6);
            actions.Children.Add(use);
            var copyPub = Ui.Button(T("Публичный ключ", "Public key"), "Icon.SftpCopy", () => _ = CopyPublicKeyAsync(key), small: true);
            copyPub.Margin = new Thickness(0, 0, 8, 6);
            actions.Children.Add(copyPub);
            var del = Ui.IconButton("Icon.SftpTrash", T("Удалить ключ", "Delete key"), () => DeleteKey(key), danger: true);
            del.Margin = new Thickness(0, 0, 0, 6);
            actions.Children.Add(del);
            Grid.SetColumn(actions, 2);
            grid.Children.Add(actions);

            void Arrange(double width)
            {
                bool narrow = width > 0 && width < 640;
                if (narrow)
                {
                    Grid.SetRow(actions, 1);
                    Grid.SetColumn(actions, 0);
                    Grid.SetColumnSpan(actions, 3);
                    actions.HorizontalAlignment = HorizontalAlignment.Stretch;
                    actions.Margin = new Thickness(0, 10, 0, 0);
                    Grid.SetColumnSpan(text, 2);
                    text.Margin = new Thickness(12, 0, 0, 0);
                }
                else
                {
                    Grid.SetRow(actions, 0);
                    Grid.SetColumn(actions, 2);
                    Grid.SetColumnSpan(actions, 1);
                    actions.HorizontalAlignment = HorizontalAlignment.Right;
                    actions.Margin = new Thickness(0);
                    Grid.SetColumnSpan(text, 1);
                    text.Margin = new Thickness(12, 0, 10, 0);
                }
            }

            var card = Ui.Card(grid, 13, new Thickness(0, 0, 0, 8));
            card.SizeChanged += (_, _) => Arrange(card.ActualWidth);
            KeyList.Children.Add(card);
        }
    }

    void BuildHistory()
    {
        HistoryList.Children.Clear();
        var history = shell.State.ConnectionHistory.Take(12).ToList();
        if (history.Count == 0)
        {
            HistoryList.Children.Add(Ui.Card(Ui.Text(T("Подключений пока не было.", "No connections yet."), 12, "Brush.TextMuted"), 15));
            return;
        }
        foreach (var entry in history)
        {
            var grid = new Grid();
            grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            grid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            var left = new StackPanel { Margin = new Thickness(0, 0, 10, 0) };
            left.Children.Add(Ui.Text(entry.ProfileName, 12, "Brush.Text", FontWeights.Medium, wrap: true));
            left.Children.Add(Ui.Text(entry.Target + (string.IsNullOrWhiteSpace(entry.Detail) ? "" : "  ·  " + entry.Detail), 10.5, "Brush.TextMuted", wrap: true));
            grid.Children.Add(left);
            var right = new StackPanel { HorizontalAlignment = HorizontalAlignment.Right, VerticalAlignment = VerticalAlignment.Center };
            right.Children.Add(Ui.Text(DateTimeOffset.FromUnixTimeMilliseconds(entry.StartedAt).LocalDateTime.ToString("dd.MM.yyyy HH:mm"), 10.5, "Brush.TextSecondary"));
            right.Children.Add(Ui.Badge(T("Открыто", "Opened")));
            Grid.SetColumn(right, 1);
            grid.Children.Add(right);
            HistoryList.Children.Add(Ui.Card(grid, 11, new Thickness(0, 0, 0, 6)));
        }
    }

    void NewProfile_Click(object sender, RoutedEventArgs e) => EditProfile(null);

    void EditProfile(Profile? profile, string? initialKey = null)
    {
        var dialog = new ProfileDialog(profile, shell.State, shell.StateDirectory, initialKey) { Owner = Window.GetWindow(this) };
        if (dialog.ShowDialog() != true || dialog.Result is null) return;
        if (profile is null) shell.State.Profiles.Add(dialog.Result);
        else
        {
            int index = shell.State.Profiles.IndexOf(profile);
            if (index >= 0) shell.State.Profiles[index] = dialog.Result;
        }
        shell.SaveState();
        shell.RefreshCurrentPage();
        shell.Notify(T("Профиль сохранён", "Profile saved"), dialog.Result.Name + " · " + dialog.Result.Host + ":" + dialog.Result.Port);
    }

    void DeleteProfile(Profile profile)
    {
        if (!shell.Confirm(T("Удалить профиль SSH", "Delete SSH profile"),
                T("Удалить профиль «", "Delete profile \"") + profile.Name + T("»? Ссылки в недавних сессиях и рабочих пространствах также будут удалены.",
                    "\"? References in recent sessions and workspaces will also be removed."),
                T("Удалить", "Delete"))) return;
        shell.State.Forget(profile.Id);
        SessionSecretStore.Remove(profile.Id);
        shell.SaveState();
        shell.RefreshCurrentPage();
        shell.Notify(T("Профиль удалён", "Profile deleted"), profile.Name);
    }

    async Task GenerateKeyAsync()
    {
        string? name = shell.Prompt(T("Новый SSH-ключ", "New SSH key"),
            T("Введите имя ключа (латинские буквы, цифры, дефис).", "Enter a key name (letters, digits, hyphen)."), "");
        if (string.IsNullOrWhiteSpace(name)) return;
        try
        {
            var key = await SshKeyService.GenerateAsync(SshKeyService.KeysDirectory(shell.StateDirectory), name, "FluxShell");
            shell.Notify(T("Ключ создан", "Key created"), key.Name + " · ED25519");
        }
        catch (Exception e) { shell.Alert(T("Не удалось создать ключ", "Could not create key"), e.Message); }
        BuildKeys();
    }

    async Task ImportKeyAsync()
    {
        var dialog = new OpenFileDialog
        {
            Title = T("Выберите закрытый SSH-ключ", "Select private SSH key"),
            CheckFileExists = true,
            Filter = T("Все файлы|*.*", "All files|*.*")
        };
        if (dialog.ShowDialog(Window.GetWindow(this)) != true) return;
        string suggested = Path.GetFileNameWithoutExtension(dialog.FileName);
        string? name = shell.Prompt(T("Импорт SSH-ключа", "Import SSH key"),
            T("Введите имя для импортируемого ключа.", "Enter a name for the imported key."), suggested);
        if (string.IsNullOrWhiteSpace(name)) return;
        try
        {
            var key = await SshKeyService.ImportAsync(SshKeyService.KeysDirectory(shell.StateDirectory), dialog.FileName, name);
            shell.Notify(T("Ключ импортирован", "Key imported"), key.Name + (key.Encrypted ? T(" · требуется парольная фраза", " · passphrase required") : ""));
        }
        catch (Exception e) { shell.Alert(T("Не удалось импортировать ключ", "Could not import key"), e.Message); }
        BuildKeys();
    }

    async Task CopyPublicKeyAsync(SshKeyInfo key)
    {
        try
        {
            string pub = await SshKeyService.ReadPublicKeyAsync(key);
            Clipboard.SetText(pub);
            shell.Notify(T("Публичный ключ скопирован", "Public key copied"), key.Name);
        }
        catch (Exception e) { shell.Alert(T("Публичный ключ недоступен", "Public key unavailable"), e.Message); }
    }

    void DeleteKey(SshKeyInfo key)
    {
        if (!shell.Confirm(T("Удалить SSH-ключ", "Delete SSH key"),
                T("Удалить ключ «", "Delete key \"") + key.Name + T("»? Профили, использующие его, перестанут подключаться.",
                    "\"? Profiles using it will no longer connect."),
                T("Удалить", "Delete"))) return;
        try
        {
            File.Delete(key.Path);
            if (File.Exists(key.Path + ".pub")) File.Delete(key.Path + ".pub");
            shell.Notify(T("Ключ удалён", "Key deleted"), key.Name);
        }
        catch (Exception e) { shell.Alert(T("Не удалось удалить ключ", "Could not delete key"), e.Message); }
        BuildKeys();
    }

    async Task VerifyHostAsync(Profile profile)
    {
        try
        {
            var keys = await SshKeyService.ScanHostAsync(profile.Host, profile.Port);
            if (keys.Count == 0)
            {
                shell.Alert(T("Ключ сервера не получен", "Host key not received"),
                    T("Сервер не ответил или OpenSSH ssh-keyscan недоступен.", "The server did not respond or OpenSSH ssh-keyscan is unavailable."));
                return;
            }
            string text = string.Join("\n", keys.Select(k => k.KeyType + "  " + k.Fingerprint));
            bool trusted = SshKeyService.IsHostTrusted(shell.StateDirectory, profile.Host, profile.Port);
            string message = T("Отпечатки ключей ", "Host key fingerprints for ") + profile.Target + ":\n\n" + text +
                "\n\n" + (trusted ? T("Ключ уже есть в known_hosts. Добавить повторно безопасно.", "The host is already in known_hosts. Re-adding is safe.") :
                T("Сравните отпечатки с доверенным источником и подтвердите добавление в known_hosts.",
                  "Compare the fingerprints with a trusted source and confirm adding them to known_hosts."));
            if (!shell.Confirm(T("Проверка ключа сервера", "Host key verification"), message, T("Доверять", "Trust"))) return;
            SshKeyService.TrustHostKeys(shell.StateDirectory, keys);
            shell.Notify(T("Ключ сервера сохранён", "Host key saved"), profile.Host + ":" + profile.Port);
        }
        catch (Exception e) { shell.Alert(T("Ошибка проверки ключа", "Host key check failed"), e.Message); }
    }
}
