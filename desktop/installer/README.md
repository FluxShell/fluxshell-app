# FluxShell Desktop 0.1.0-alpha.7.2 — установщик Windows x64

## Готовый установщик

- Windows-путь: `<local-path>`
- WSL-путь: `desktop//artifacts/0.1.0-alpha.7.2/FluxShell-0.1.0-alpha.7.2-Setup-x64.exe`
- Размер: `47 755 604` байт
- SHA-256: `C566B22B20EF01FDEEE33D52E888D3C21789F4E15C5A4E563382BAD6685F5792`

Установщик собран через Inno Setup 7.1.1 (64-битный PE32+), скомпилирован из `FluxShell.Setup.iss`.
Он устанавливает **автономную** сборку приложения: в `build\payload` публикуется `FluxShell.Desktop` в режиме
`--self-contained true -r win-x64`, вместе с рантаймом .NET 10.0.16 (`Microsoft.NETCore.App` и
`Microsoft.WindowsDesktop.App`). Устанавливать .NET SDK или Runtime на целевую машину не требуется.

Опубликованные `FluxShell.Desktop.dll` и `FluxShell.Desktop.exe` побайтно совпадают с готовой сборкой
`artifacts\0.1.0-alpha.7.2\win-x64` и эталоном `installer\qa\reference-alpha7.1-win-x64.sha256`:
`8d3deb5b…f57be` и `675915d9…bf47a`. Payload содержит 400 файлов (включая PDB); при установке
добавляются `unins000.exe` и `unins000.dat` (402 файла).

## Что нового в 0.1.0-alpha.7.2

Исправлена адаптивность интерфейса без изменения дизайна Graphite Emerald, SSH-авторизации и пользовательских данных:

- SSH-центр: кнопки «Создать ED25519» / «Импортировать» больше не накладываются на описание раздела ключей — на узкой ширине заголовок и действия перестраиваются в две строки, действия переносятся WrapPanel; карточки профилей, ключей и истории получили перенос текста и адаптивные действия.
- Все разделы (Главная, Терминал, SSH-центр, Файлы/SFTP, Мониторинг, Flux AI, Устройства, Настройки, рабочее пространство сервера): адаптивные сетки, WrapPanel, перенос и прокрутка, компактная боковая панель (< 900 DIP), скрытие второстепенных элементов на малой ширине, минимальный размер окна 460×300 DIP.
- Диалоги (профиль SSH, подтверждение, ввод, сообщение, редактор, просмотр текста/изображений): ограничение размером рабочей области, прокрутка содержимого, закреплённые кнопки и поля, адаптивная форма профиля, отсутствие обрезания заголовков и полей.
- Проверено для 1024×768, 1280×720, 1366×768, 1920×1080 и масштабирования Windows 100/125/150/200% на русском и английском языках. Скриншоты и контактные листы: `screenshots\0.1.0-alpha.7.2\`; сводка: `installer\qa\alpha7.2-responsive\SUMMARY.txt`.

## Что делает установщик

| Требование | Реализация |
|---|---|
| Автономность | Внутри установщика 400 файлов self-contained публикации, включая `hostfxr.dll`, `hostpolicy.dll`, `coreclr.dll`, `PresentationFramework.dll`, `wpfgfx_cor3.dll` |
| Каталог установки | По умолчанию `C:\Program Files\FluxShell Desktop` (можно изменить на странице выбора папки) |
| Ярлыки | На рабочем столе пользователя (`FluxShell Desktop.lnk`) и в меню «Пуск» (`…\Start Menu\Programs\FluxShell Desktop\FluxShell Desktop.lnk`); задача «Создать значок на рабочем столе» включена по умолчанию |
| Установленные приложения | Запись в `HKLM\Software\Microsoft\Windows\CurrentVersion\Uninstall\{4A61CAE0-C215-4D59-9DE5-7E9C45437E28}_is1`: `DisplayName=FluxShell Desktop`, `DisplayVersion=0.1.0-alpha.7.2`, `Publisher=FluxShell`, `DisplayIcon`, `UninstallString`, `EstimatedSize` и др. |
| Дополнительная регистрация | `App Paths\FluxShell.Desktop.exe` и ключ `HKLM\Software\FluxShell` (`InstallDir`, `Version`) — удаляются деинсталлятором |
| Версия файлов | `ProductVersion=0.1.0-alpha.7.2`, `FileVersion=0.1.0.72` |
| Фирменная иконка | `fluxshell.ico` встроена в установщик, приложение, ярлыки и `DisplayIcon`; иконка установщика совпадает с иконкой приложения |
| Языки | Английский (`Default.isl`) и русский (`Languages\Russian.isl`); при интерактивном запуске показывается диалог выбора языка, поддерживаются `/LANG=english` и `/LANG=russian`. Переведены интерфейс, описания ярлыков и задача рабочего стола |
| Удаление | Штатный `unins000.exe` удаляет файлы приложения, ярлыки, папку в меню «Пуск» и записи реестра |
| Обновление | Стабильный `AppId` и `UsePreviousAppDir/UsePreviousTasks/UsePreviousLanguage`; новая версия устанавливается поверх той же папки, закрывая запущенное приложение через Restart Manager |
| Сохранение настроек | Каталог настроек приложения не удаляется и не перезаписывается при обновлении/удалении |

### Где хранятся пользовательские настройки

Приложение хранит состояние по пути
`<корень диска установки>:\FluxShell-Desktop\user-data\<SID пользователя>\desktop.json`
(там же `keys\`, `known_hosts`, `sync\identity.dat` и временные `.ssh-config\*.conf` без секретов).

Установщик:

1. Создаёт `<диск установки>:\FluxShell-Desktop\user-data` и при необходимости переносит туда отсутствующие файлы
   из `<диск запуска установщика>:\FluxShell-Desktop\user-data` (например, из `<local-path>`
   предыдущих портативных сборок). Существующие и более новые файлы в целевом каталоге не перезаписываются.
2. Выдаёт встроенной группе «Пользователи» (`S-1-5-32-545`) права изменения на `user-data` рекурсивно, чтобы
   приложение, запущенное без прав администратора из `Program Files`, могло сохранять настройки.
3. Никогда не удаляет `FluxShell-Desktop\user-data` при обновлении или деинсталляции.

## Сборка

Требования к сборочной машине: Windows x64, локальный .NET SDK 10.0.405 в `<local-path>`,
Inno Setup 7.1.1 в `<local-path>`.

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File <local-path>
```

Скрипт:

1. Публикует self-contained payload в `installer\build\payload`.
2. Проверяет, что `FluxShell.Desktop.dll/.exe` побайтно совпадают с готовой сборкой
   `artifacts\0.1.0-alpha.7.2\win-x64`.
3. Сохраняет копию уже существующего установщика той же версии в `installer\backups\before-rebuild-<время>\`.
4. Компилирует `FluxShell.Setup.iss` в `artifacts\0.1.0-alpha.7.2\FluxShell-0.1.0-alpha.7.2-Setup-x64.exe`.

Параметры скрипта: `-InnoSetupDir <путь>`, `-SkipPublish`, `-SkipAppHashCheck`.

## Ручная установка и удаление

```powershell
# Тихая установка (английский интерфейс)
& '<local-path>' `
  /VERYSILENT /SUPPRESSMSGBOXES /NORESTART /LANG=english

# Тихая установка (русский интерфейс)
& '...\FluxShell-0.1.0-alpha.7.2-Setup-x64.exe' /VERYSILENT /SUPPRESSMSGBOXES /NORESTART /LANG=russian

# Удаление
& 'C:\Program Files\FluxShell Desktop\unins000.exe' /VERYSILENT /SUPPRESSMSGBOXES /NORESTART
```

## Проверка

- Регрессия `tests`: **81 проверка пройдена** (включая 2-минутный lifecycle-тест ConPTY, 853 корневых/дочерних процессов), журнал
  `installer\qa\alpha7.2-responsive\build-final.log`.
- Визуальная проверка адаптивности: 32 комбинации (4 разрешения × 4 масштаба × RU/EN), 288 скриншотов экранов,
  20 скриншотов заголовка SSH-ключей и 8 скриншотов диалогов; журнал `installer\qa\alpha7.2-responsive\SUMMARY.txt`.
- Обновление поверх установленной и запущенной `0.1.0-alpha.7.1` (тихая установка, русский язык): код возврата 0,
  файлы приложения совпадают с payload (400/400), версия в файле и реестре `0.1.0-alpha.7.2`, ярлыки и каталог установки
  сохранены, установленное приложение запускается и отвечает. Профили, DPAPI-секреты, настройки (`desktop.json`),
  `known_hosts`, `sync\identity.dat`, данные на D: и `~/.ssh` не изменились побайтно; временные `.ssh-config\*.conf`,
  удалённые старым процессом alpha.7.1 при выходе, восстановлены из резервной копии. Журнал:
  `installer\qa\alpha7.2-responsive\upgrade-from-alpha7.1.log`.
- Установщик `installer\qa\alpha7.2-responsive\setup.sha256`: SHA-256
  `C566B22B20EF01FDEEE33D52E888D3C21789F4E15C5A4E563382BAD6685F5792`, размер `47 755 604` байт.

## Резервные копии и восстановление

- Исходники до изменений: `backups\alpha7.2-before-adaptive-20261219-035904\`.
- Пользовательские данные до обновления: `backups\alpha7.2-before-upgrade-20261219-044706\` (C: и D:, списки SHA-256).
- После проверки восстановлены: разрешение экрана 1920×1080, параметры DPI Windows (96 DPI / 100%), пользовательские данные
  C:/D: побайтно совпадают с резервной копией; Android и другие проекты не затрагивались.

## Сохранение предыдущих сборок

- `artifacts\0.1.0-alpha.2` … `0.1.0-alpha.7` и `alpha3-before-alpha4` не изменялись.
- Готовая сборка `artifacts\0.1.0-alpha.7.1\win-x64` не изменялась (`installer\qa\reference-alpha7.1-win-x64.sha256`).
- Эталон текущей сборки: `installer\qa\reference-alpha7.2-win-x64.sha256`.
