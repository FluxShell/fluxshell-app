# FluxShell

**RU** | [English](#english)

FluxShell — бесплатный терминал, SSH/SFTP-клиент, рабочее пространство разработчика и средство удалённого управления для Android и Windows. Без рекламы, обязательной регистрации и платных подписок. Проект основан на Termux (GPL-3.0-only, см. `LICENSE.md`).

- **Android:** `0.1.0-alpha.4.5.5` (versionCode 30), applicationId `com.fluxshell`, ARM64.
- **Windows:** FluxShell Desktop `0.1.0-alpha.8.7` (WPF, .NET 10, x64, self-contained установщик; безопасная проверка обновлений).
- **Relay:** FluxShell Relay `1.0.1` (Node.js, Docker Compose + Caddy, собственный сервер для Sync 2.0 и Remote).
- Все текущие сборки — **предварительные Alpha-релизы**.

> Официальный сайт: https://fluxshell.github.io/ · Релизы и артефакты: https://github.com/FluxShell/fluxshell-releases/releases · Issues: https://github.com/FluxShell/fluxshell-app/issues. Релизы и артефакты публикуются только в GitHub Releases; в репозитории хранятся исходники. Приватные ключи, пароли, API-ключи, keystore и файлы `.env` в репозиторий не добавляются.

## Содержание
- [Возможности](#возможности)
- [Режимы подключения: LAN, Cloud, Self-hosted, AUTO](#режимы-подключения)
- [Синхронизация 2.0 и E2EE](#синхронизация-20-и-e2ee)
- [FluxShell Remote](#fluxshell-remote)
- [Flux AI](#flux-ai)
- [Встроенное руководство](#встроенное-руководство)
- [Безопасность](#безопасность)
- [Установка](#установка)
- [Сборка из исходников](#сборка-из-исходников)
- [Самостоятельный Relay](#самостоятельный-relay)
- [Структура репозитория](#структура-репозитория)
- [Известные ограничения](#известные-ограничения)
- [Лицензии](#лицензии)

## Возможности
- **Терминал:** локальный терминал (Termux-оболочка на Android; ConPTY на Windows), вкладки, поиск, настройка шрифта.
- **SSH:** профили, авторизация по ключу, паролю и через SSH Agent, ProxyJump, проверка ключа сервера, постоянные tmux-сессии (`tmux new-session -A`), автоматическое переподключение и продолжение работы после обрыва.
- **SFTP и файлы:** двухпанельный файловый менеджер, загрузка/скачивание с прогрессом, отмена и повтор; редактор файлов с поиском/заменой и историей.
- **Мониторинг серверов:** CPU, RAM, диски, сеть, uptime, процессы, системные службы, Docker/Podman — через SSH.
- **Flux AI:** Codex (Windows: локально или по SSH; Android: в рабочем пространстве SSH-сервера), OpenCode (Windows, ACP), OpenAI-совместимый API (Windows). Пользователь подключает собственную учётную запись или API-ключ; FluxShell не содержит ключей разработчика и не оплачивает модели.
- **Sync 2.0 (E2EE):** двусторонняя синхронизация профилей, групп, избранного, ProxyJump, KeepAlive/переподключения, tmux-имён, совместимых настроек терминала/оформления и — только после отдельного согласия — паролей SSH и парольных фраз. Приватные SSH-ключи и API-ключи AI не синхронизируются.
- **FluxShell Remote:** управление компьютером Windows с телефона Android или другого компьютера Windows: рабочий стол, мышь/клавиатура, сенсорные жесты, мониторы, качество/FPS, только просмотр, буфер обмена, терминал PowerShell/CMD/WSL, файлы, мониторинг, процессы, питание.
- **Встроенное руководство:** 28 статей на русском и английском, поиск, категории, связанные статьи, 6 пошаговых мастеров настройки; контекстная кнопка «Как пользоваться» в каждом разделе. Работает без интернета.

## Обновления
- **Android:** встроенный `FluxUpdater` читает HTTPS-манифест `https://fluxshell.github.io/fluxshell-repository/app-update.json` (schema 1, совместимость с прежними манифестами), проверяет размер, SHA-256, `versionCode`/`versionName`, имя пакета и сертификат подписи APK; установка — только после подтверждения пользователя. Каналы `alpha` (предварительный) и `stable` (стабильный, пока без релизов) разделены: `app-update-alpha.json`, `app-update-stable.json`, индекс `update-channels.json`. В F-Droid-сборке (`-PfluxshellFdroid=true`) self-update отключён.
- **Windows (0.1.0-alpha.8.7+):** «Настройки → Обновления»: выбор канала Alpha/Stable, проверка по HTTPS с официального адреса без редиректов, строгая проверка манифеста и SHA-256 загружаемого установщика; уведомление при запуске, скачивание и запуск установщика — только по действию пользователя, без автоматической установки.
- Манифесты и правила: [`docs/UPDATE-MANIFESTS.md`](docs/UPDATE-MANIFESTS.md).

## Режимы подключения
| Режим | Что это |
|---|---|
| **LAN** | Прямое подключение в локальной сети. Не требует интернета, регистрации и Relay. Синхронизация/привязка — TLS-порт `47823`, Remote — TLS-порт `47824`. |
| **FluxShell Cloud** | Официальный Relay проекта (если владелец развернул и указал публичный HTTPS-адрес при сборке). Нужны учётная запись и интернет. |
| **Self-hosted** | Собственный Relay на вашем VPS: произвольный HTTPS-адрес совместимого сервера, включая нестандартный порт (например, `https://relay.example.com:24443`), собственные пользователи и лимиты. |
| **AUTO** | Сначала LAN; при недоступности — выбранный пользователем резервный Relay. Переход на официальный Cloud в AUTO выполняется только после явного согласия. |

Регистрация не требуется для локальной синхронизации и локального удалённого управления. Аккаунт Relay нужен только для интернет-режимов.

## Синхронизация 2.0 и E2EE
- Протокол v2: **ECDSA P-256** (подписи), **ECDH P-256 + HKDF-SHA256** (ключи), **AES-256-GCM** (шифрование), TLS 1.2/1.3 с проверкой сертификатов.
- Ключи устройства: Windows — **DPAPI (CurrentUser)**, Android — ключ **Android Keystore** (AES-256-GCM) обёртывает ключи устройства.
- Вход на Self-hosted Relay: адрес сохраняется перед входом/регистрацией (Android 4.5.4 и Desktop 8.3); при смене адреса старые Relay-сессия и токен устройства сбрасываются. Ошибка `relay_not_configured` означает, что не выбран режим Self-hosted/AUTO или не указан HTTPS-адрес.
- Привязка: QR-код или ручной ввод адреса и одноразового кода (6 цифр, 5 минут, один раз), взаимное подтверждение по **SAS** (3+3 цифры) на обоих устройствах. Несовпадение SAS отклоняет привязку. Каждый запрос привязки имеет идентификатор `pid`, подтверждение подписывается; инициатор ждёт подтверждения второй стороны до 2 минут.
- Категории: профили и метаданные ключей, настройки терминала/оформления, пароли/парольные фразы (отдельное согласие). Приватные ключи и AI-ключи не передаются.
- Конфликты: существенные (удаление против изменения, одновременное изменение секретов) ждут решения пользователя; массовое удаление (>50% и >3 записей категории) приостанавливается. Tombstones хранятся 30 дней. Есть история операций и защита от повторов.
- Подробно: [`docs/SYNC-PROTOCOL-V2.md`](docs/SYNC-PROTOCOL-V2.md), [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md), [`docs/THREAT-MODEL.md`](docs/THREAT-MODEL.md).

## FluxShell Remote
- **Выключен по умолчанию.** На Windows включите «Разрешить удалённое управление этим компьютером» в разделе FluxShell Remote; в «Устройствах» выдайте конкретному доверенному устройству нужные разрешения: просмотр экрана, мышь и клавиатура, терминал, чтение/запись файлов, буфер обмена, программы, питание, мониторинг.
- **Каждый новый сеанс требует подтверждения на управляемом компьютере** (окно с устройством, отпечатком и списком разрешений). Во время сеанса на экране виден индикатор с кнопкой отключения; отзыв разрешений немедленно завершает сеанс.
- Транспорт: LAN (порт `47824`, закреплённый TLS + E2EE) или Relay (E2EE поверх WebSocket); режим AUTO переключается на Relay при недоступности LAN.
- Android-клиент: просмотр рабочего стола, тачпад-жесты (курсор, левый/правый клик, колесо, масштаб 1–4×, панорамирование), переключение мониторов, качество 35–85, FPS 5–30, «Только просмотр», полноэкранный режим, буфер обмена, терминал PowerShell/CMD/WSL, мониторинг, процессы (стоп/запуск), питание с подтверждением, файлы (скачивание/загрузка).
- Windows-клиент: окно сеанса с мышью/клавиатурой, терминалом, файлами, мониторингом, буфером обмена, питанием.
- Предварительно разрешённое (unattended) подключение в этой версии **недоступно**. Управление Android с Windows (Android как хост) не реализовано. FluxShell не обходит UAC и не использует скрытый доступ.

## Flux AI
- **Codex:** официальный CLI OpenAI, устанавливается и авторизуется пользователем по документации OpenAI; FluxShell запускает его локально или по SSH (Windows) и в рабочем пространстве SSH-сервера (Android).
- **OpenCode:** панель ACP в Flux AI на Windows; на Android отдельной панели нет — CLI можно запускать в терминале/tmux.
- **OpenAI-совместимый API (Windows):** пользователь указывает собственный Base URL, API-ключ и модель, проверяет соединение; ключ хранится в DPAPI и не синхронизируется. Android-панели совместимого API нет.
- Пользователь самостоятельно оплачивает использование платных моделей. API-ключ разработчика FluxShell не используется и не существует.

## Встроенное руководство
- Windows: раздел **«Помощь»** в боковой панели, кнопка **«Как пользоваться»** в заголовке каждого раздела (открывает контекстную статью в отдельном окне, не сбрасывая введённые данные), карточка в «Настройках».
- Android: **«Помощь и руководство»** на главном экране и в «Настройках», кнопка-справка в заголовке экранов, кнопки «?» в ключевых разделах.
- Единый источник: [`docs/help/help.json`](docs/help/help.json) (идентичен `desktop/src/FluxShell.Desktop/Assets/help/help.json` и `app/src/main/assets/flux-help/help.json`). Справка открывается на русском или английском без интернета.

## Безопасность
- Секреты не хранятся в исходниках и не коммитятся; конфигурация Relay генерируется при развёртывании (`.env`, права 600) и не входит в репозиторий.
- Relay хранит и пересылает только непрозрачные зашифрованные конверты; администратор Relay не может расшифровать пользовательские данные или управлять устройствами.
- Пароли Relay: scrypt; MFA: TOTP; защита от перебора; лимиты трафика/устройств/соединений; журналы без секретов.
- Диагностика Remote содержит только порты, операции, решения и коды ошибок — без паролей, ключей, содержимого экрана, файлов и буфера обмена.
- Модель угроз и отчёт: [`docs/THREAT-MODEL.md`](docs/THREAT-MODEL.md), [`docs/SECURITY-REPORT.md`](docs/SECURITY-REPORT.md). Сообщения об уязвимостях — см. [`SECURITY.md`](SECURITY.md).

## Установка
- **Android:** скачайте подписанный ARM64 APK из GitHub Releases (`FluxShell-0.1.0-alpha.4.5.5-arm64.apk`, SHA-256 `dbd6a09181a045471ec60a335b54773d7ad498e8bad8e78d14a2c44dc2bf4665`, подписан существующим сертификатом FluxShell, SHA-256 сертификата `ac3a688b867bce138ab9c43140e28a850919b8d44eca7bf1106920581e8b555f`). Устанавливается поверх предыдущих версий с тем же сертификатом (versionCode 30 > предыдущих) с сохранением данных.
- **Windows:** скачайте `FluxShell-0.1.0-alpha.8.7-Setup-x64.exe` из [GitHub Releases](https://github.com/FluxShell/fluxshell-releases/releases) (self-contained, .NET 10 не требуется отдельно). Устанавливается поверх предыдущих версий; пользовательские данные сохраняются. Предыдущая версия 8.3 также доступна в релизах.
- **Relay:** см. [`relay/README.md`](relay/README.md) и раздел ниже.
- Все сборки помечены как предварительные **Alpha**; перед использованием на важных данных сделайте резервные копии.

## Сборка из исходников
Полные инструкции: [`docs/BUILDING.md`](docs/BUILDING.md). Кратко:
```bash
# Android (ARM64, unsigned release; F-Droid variant: add -PfluxshellFdroid=true)
bash scripts/fetch-flux-bootstrap.sh
bash scripts/build-flux-askpass.sh
./gradlew :app:assembleRelease            # или :app:assembleRelease -PfluxshellFdroid=true

# Windows Desktop (.NET 10 SDK, Windows)
dotnet build desktop/src/FluxShell.Desktop/FluxShell.Desktop.csproj -c Release -r win-x64 --self-contained true
dotnet build desktop/tests/RemoteHostChecks/RemoteHostChecks.csproj -c Release
powershell -ExecutionPolicy Bypass -File desktop/installer/build-installer.ps1

# Relay (Node.js 22.5+ / Docker)
cd relay && node --test tests/ && docker compose up -d --build
```
F-Droid: [`docs/fdroid/README.md`](docs/fdroid/README.md). Подпись релизного APK выполняется только существующим ключом FluxShell; пароль не хранится в репозитории.

## Самостоятельный Relay
FluxShell Relay (`relay/`) — самостоятельный сервер (Node.js 24, SQLite, без npm-зависимостей): аккаунты, TOTP MFA, приглашения, лимиты, непрозрачная очередь сообщений, админ-панель `/admin/`, health-check `/healthz`, резервное копирование. Развёртывание на Ubuntu 24.04: `node scripts/gen-secrets.mjs relay.example.com`, затем `docker compose up -d --build` (Caddy автоматически получает HTTPS). Пользовательские SSH/RDP-порты пробрасывать не нужно. Пошагово — [`relay/README.md`](relay/README.md).

## Структура репозитория
```
/                 Android-проект (F-Droid-совместимая структура Termux/FluxShell)
app/              Android-приложение (Java), assets/flux-help, тесты
fastlane/         Метаданные и изображения F-Droid
docs/             Документация: протоколы, архитектура, угрозы, отчёты, сборка, F-Droid, справка
desktop/          FluxShell Desktop (C#/WPF .NET 10): src, tests, installer, docs
relay/            FluxShell Relay (Node.js): src, public, scripts, tests, Docker
screenshots/      Актуальные скриншоты интерфейса (без персональных данных)
CHANGELOG.md      История изменений
```
Артефакты (APK, Setup.exe, архивы Relay, SHA256SUMS) находятся только в GitHub Releases и не хранятся в git.

## Известные ограничения
- Это **alpha**-сборки; возможны ошибки и несовместимости.
- Android-клиент Remote и межплатформенное взаимодействие проверены автономными JVM/интеграционными тестами и сборкой, но **не проверялись на физическом Android-устройстве** в текущем окружении.
- **Живой сеанс Android через Relay не подтверждён** (нет физического Android-устройства): проверены unit-тесты Android, публичный HTTPS/WSS на уровне протокола (вход, регистрация устройства, WSS auth → hello) и LAN-интеграция (реальный TLS/E2EE хост ↔ Java-харнес протокола Android).
- Docker Compose/Caddy/HTTPS в среде разработки не запускались (нет Docker); проверен прямой запуск Relay через Node. Для reverse proxy: `TRUST_PROXY=1` допустим только за доверенным прокси, который перезаписывает `X-Forwarded-For`.
- Android как управляемый хост Remote и предварительно разрешённый (unattended) доступ отсутствуют.
- На Android нет встроенной панели OpenCode и OpenAI-совместимого API (доступны в Windows; CLI можно запускать в терминале).
- Ключи устройства: ротация требует перепривязки; Android синхронизирует пароли входа, парольные фразы ключей материализуются только на Windows.
- Независимый аудит безопасности и проверка воспроизводимости APK не проводились. Живая загрузка обновления в Windows UI не проверялась в интерактивном сеансе (разбор манифеста, версии, правила SHA-256/URL и сборка проверены тестами); канал stable пока пуст.

## Лицензии
FluxShell Android основан на Termux и распространяется под **GPL-3.0-only** с исключениями, перечисленными в [`LICENSE.md`](LICENSE.md) и [`termux-shared/LICENSE.md`](termux-shared/LICENSE.md). FluxShell Desktop и FluxShell Relay — **GPL-3.0-only** ([`desktop/LICENSE.md`](desktop/LICENSE.md), [`relay/LICENSE.md`](relay/LICENSE.md)). Сводка компонентов и зависимостей: [`docs/LICENSES.md`](docs/LICENSES.md).

---

## English
FluxShell is a free terminal, SSH/SFTP client, developer workspace and remote-control tool for Android and Windows, with no ads, mandatory registration or paid subscriptions. It is based on Termux (GPL-3.0-only, see `LICENSE.md`).

**Current preview versions:** Android `0.1.0-alpha.4.5.5` (versionCode 30, `com.fluxshell`, ARM64), Windows Desktop `0.1.0-alpha.8.7` (WPF/.NET 10, x64 self-contained), Relay `1.0.1` (Node.js, Docker Compose + Caddy). All builds are **pre-release Alpha** versions. Release artifacts are published **only in GitHub Releases**, never committed to git.

### Features
- **Terminal:** local shell (Termux shell on Android, ConPTY on Windows), tabs, search, font settings.
- **SSH:** profiles, key/password/SSH Agent auth, ProxyJump, host-key verification, persistent tmux sessions, automatic reconnect and resuming work after drops.
- **SFTP & files:** dual-pane file manager, upload/download with progress, cancel and retry; editor with search/replace and edit history.
- **Server monitoring:** CPU, RAM, disks, network, uptime, processes, services, Docker/Podman over SSH.
- **Flux AI:** Codex (Windows local/SSH; Android inside the SSH workspace), OpenCode (Windows ACP), OpenAI-compatible API (Windows). You connect your own account/API key; FluxShell ships no developer keys and does not pay for models.
- **Relay sign-in:** the Relay URL is saved before sign-in/registration (Android 4.5.4, Desktop 8.3); changing the URL resets the previous Relay session and device token. `relay_not_configured` means Self-hosted/AUTO mode or the HTTPS URL is missing.
- **Sync 2.0 (E2EE):** two-way sync of profiles, groups, favorites, ProxyJump, KeepAlive/reconnect, tmux names, compatible terminal/appearance settings and — only with separate consent — SSH passwords and key passphrases. Private SSH keys and AI API keys are never synced.
- **FluxShell Remote:** control a Windows PC from an Android phone or another Windows PC: desktop view, mouse/keyboard, touch gestures, monitors, quality/FPS, view-only, clipboard, PowerShell/CMD/WSL terminal, files, monitoring, processes, power. Remote is **off by default**, permissions are per trusted device, and **every session requires confirmation on the managed PC**; a visible indicator and instant disconnect are always present. Unattended access is not available in this release; Android-as-host is not implemented.
- **Built-in guide:** 28 offline articles in Russian and English, search, categories, related articles and 6 setup wizards; contextual "How to use" help in every section. Offline only.

### Updates
- **Android:** built-in `FluxUpdater` reads the HTTPS manifest `https://fluxshell.github.io/fluxshell-repository/app-update.json` (schema 1, backward compatible), verifies size, SHA-256, versionCode/versionName, package name and APK signing certificate; installation requires user confirmation. `alpha` (prerelease) and `stable` channels are separated (`app-update-alpha.json`, `app-update-stable.json`, `update-channels.json`); the stable channel has no release yet. F-Droid builds (`-PfluxshellFdroid=true`) disable self-update.
- **Windows (0.1.0-alpha.8.7+):** Settings → Updates: Alpha/Stable channel selection, HTTPS-only manifest check from the official origin without redirects, strict manifest and SHA-256 verification of the downloaded installer; startup notification, download and installer launch happen only by user action, never automatically.
- Manifests and rules: [`docs/UPDATE-MANIFESTS.md`](docs/UPDATE-MANIFESTS.md).

### Connection modes
- **LAN:** direct local-network connection, no internet/account/Relay. Sync/pairing TLS port `47823`, Remote TLS port `47824`.
- **FluxShell Cloud:** official project Relay (when deployed by the owner and its public HTTPS URL is configured at build time).
- **Self-hosted:** your own Relay on your VPS with any compatible HTTPS URL, including a non-standard HTTPS port (e.g. `https://relay.example.com:24443`).
- **AUTO:** LAN first, then the user-configured fallback Relay; switching to the official Cloud in AUTO requires explicit consent. No registration is needed for local sync or local remote control.

### Security summary
- Protocol v2: ECDSA P-256 signatures, ECDH P-256 + HKDF-SHA256 key agreement, AES-256-GCM, TLS 1.2/1.3 with certificate validation; per-device identities protected by Windows DPAPI (CurrentUser) and Android Keystore; purpose-separated keys for sync/remote/control/pairing; replay protection.
- Pairing uses a one-time 6-digit code (5 min, single use) and mutual SAS comparison (3+3 digits); SAS mismatch rejects pairing; requests are correlated by a signed `pid`; the initiator waits up to 2 minutes for the other side's confirmation.
- Relay stores/forwards only opaque encrypted envelopes; it cannot decrypt content or control devices. Relay passwords use scrypt, MFA uses TOTP, with brute-force lockout and per-user limits. Behind a reverse proxy set `TRUST_PROXY=1` only if the proxy overwrites `X-Forwarded-For`.
- Diagnostics contain no passwords, keys, screen/file/clipboard content. See [`docs/SECURITY-REPORT.md`](docs/SECURITY-REPORT.md), [`docs/THREAT-MODEL.md`](docs/THREAT-MODEL.md), [`SECURITY.md`](SECURITY.md).

### Install / build
- **Android:** signed ARM64 APK from GitHub Releases (`FluxShell-0.1.0-alpha.4.5.5-arm64.apk`, SHA-256 `dbd6a09181a045471ec60a335b54773d7ad498e8bad8e78d14a2c44dc2bf4665`, signed with the existing FluxShell certificate SHA-256 `ac3a688b867bce138ab9c43140e28a850919b8d44eca7bf1106920581e8b555f`, versionCode 30, installs over previous versions keeping data).
- **Windows:** `FluxShell-0.1.0-alpha.8.7-Setup-x64.exe` from [GitHub Releases](https://github.com/FluxShell/fluxshell-releases/releases) (self-contained).
- **Build:** see [`docs/BUILDING.md`](docs/BUILDING.md); F-Droid notes in [`docs/fdroid/README.md`](docs/fdroid/README.md). Release signing uses only the existing FluxShell key; its password is never stored in the repository.
- **Relay:** see [`relay/README.md`](relay/README.md) (`node scripts/gen-secrets.mjs <domain>` then `docker compose up -d --build` on Ubuntu 24.04).

### Known limitations
- Alpha quality; features may change.
- The Android Remote client and cross-platform pairing/sync logic were verified by JVM vector tests, a real TLS/E2EE integration host and compilation; they were **not run on a physical Android device** in the current environment.
- **Real physical-device checks (iQOO I2405, Android 15, QA build 4.5.5):** Sync 2.0 Android↔Windows via public Relay (fingerprint trust, bidirectional profile apply) and FluxShell Remote Android→Windows via Relay (session confirmation, screen, terminal, monitoring, disconnect) — PASS. Not tested on device: Windows→Windows Remote, live MFA/invites/quota limits, Relay backup restore, parts of Android UI.
- Docker Compose/Caddy/HTTPS were not run in the development environment; Relay was tested directly with Node on loopback. With a reverse proxy, use `TRUST_PROXY=1` only behind a trusted proxy that overwrites `X-Forwarded-For`.
- No unattended access and no Android-as-host remote control.
- No built-in OpenCode or OpenAI-compatible API panels on Android (CLI tools can be run in the terminal).
- No independent security audit or reproducible-build verification yet.
- The live Windows update download/install flow in the UI was not exercised in an interactive session (manifest parsing, version ordering, SHA-256/URL rules and build are test-covered); the stable channel has no release yet.

### Licences
Android is based on Termux under GPL-3.0-only with exceptions in `LICENSE.md` / `termux-shared/LICENSE.md`; Desktop and Relay are GPL-3.0-only (`desktop/LICENSE.md`, `relay/LICENSE.md`). Component and dependency summary: [`docs/LICENSES.md`](docs/LICENSES.md).
