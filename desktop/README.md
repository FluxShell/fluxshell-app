# FluxShell Desktop `0.1.0-alpha.8.3`

Windows-клиент FluxShell (WPF, .NET 10, x64): терминал ConPTY (PowerShell/CMD/WSL), SSH/SFTP/ProxyJump/tmux, мониторинг, Flux AI (Codex, OpenCode, совместимый API), Sync 2.0 (E2EE), FluxShell Remote (хост и клиент), центр доверенных устройств, встроенная справка «Помощь».

- Исходники: `src/FluxShell.Desktop/` (`Services/` — E2EE, Sync 2.0, Relay-клиент, Remote-хост/клиент, справка; `Views/` — разделы интерфейса).
- Тесты: `tests/Checks.csproj` (протокол v2, слияние, привязка, справка, регрессии) и `tests/RemoteHostChecks/` (изолированный интеграционный хост Remote, не входит в поставку).
- Установщик: `installer/build-installer.ps1`, `installer/FluxShell.Setup.iss` (Inno Setup 7).
- Документация: `docs/` (копия общей документации в `../docs/`).
- Сборка: см. `../docs/BUILDING.md`.

Данные пользователя хранятся в `%ProgramData%\FluxShell-Desktop\user-data\<SID>\` (`desktop.json`, `sync/identity-v2.dat` в DPAPI, `tls-v2.pfx`, `v2-*.json`, `known_hosts`). Секреты защищены Windows DPAPI (CurrentUser). Лицензия: GPL-3.0-only (`LICENSE.md`).
