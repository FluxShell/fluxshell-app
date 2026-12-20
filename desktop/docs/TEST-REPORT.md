# FluxShell Remote & Sync 2.0 — Test report (2026-12-19)

Environment: WSL2 Ubuntu 24.04 on a Windows host; .NET SDK 10.0.405 (Windows interop); Node.js 26.15.0; JDK 17; Android SDK platforms 36 / build-tools 36.0.0; **no Docker daemon, no physical/emulated Android device, no second physical PC, no official cloud relay**. All tests used isolated temporary directories, throw-away accounts and synthetic profiles/passwords.

## 1. Automated results

| # | Suite | Result | Notes |
|---|---|---|---|
| 1 | FluxShell Relay `node --test tests/` (`relay/`) | **14 / 14 PASS** | health/meta, admin UI CSP/no inline script, registration validation, user admin, brute-force lockout + recovery, unknown-user timing path, TOTP MFA enroll/login/replay rejection/disable, device limits + live opaque routing + cross-account isolation + revoke + oversized reject, offline mailbox + quota + recv ack + daily traffic quota + revoke, WS auth failures/malformed frames, message rate limiting, invite/closed modes, admin API authorization, backup snapshot + no secrets in audit/DB, health-check fails closed when DB unavailable |
| 2 | Desktop checks full run (`tests/bin/Release/net10.0/Checks.dll`, `FLUX_TEST_RELAY_URL=http://127.0.0.1:18080`) | **161 PASS / 0 FAIL, exit 0** (includes 2-minute lifecycle stress: 778 roots+descendants) | Existing regression checks (VT parser, ConPTY, OpenSSH argument/config generation, ProxyJump + per-hop config, tmux, monitoring parsers, AI API mock/stream/cost, state round-trip, v1 sync pairing/merge/discovery/revoke) still pass. New: v2 protocol vectors C#↔Node (ciphertext byte-identical, SAS, fingerprints), merge engine (newest-wins, tombstones, delete-vs-modify hold, deterministic tie-break, secret concurrency hold, mass-deletion guard 4/6 hold + confirm + partial merge, small deletion, 30-day tombstone expiry, category filter), items (opt-in secrets, DPAPI re-protection, AI keys/private keys never exported, key metadata), LAN v2 over TLS (pin mismatch, wrong code, SAS mismatch, local confirm required, mutual pairing with no remote permissions, E2EE sync with profile+password, settings, replay, tamper, untrusted device), Relay integration against a real Relay process (register/login, device registration, directory, WS auth, offline store-and-forward, E2EE offer/ack, re-protected password, replay rejection, revoke → channel rejected, other device stays connected) |
| 3 | Android E2EE v2 vector test (plain JVM, `FluxE2ee.java` + existing `FluxSyncCrypto/Json`) | **8 PASS** | Node vectors decrypted (sync + remote envelopes), ECDH+HKDF+AES-GCM ciphertext matches Node byte-for-byte, Java P1363 signature verifies, SAS matches, C#/Node-compatible fingerprints; Java-sealed envelope `A→B` was then verified and decrypted by Node (`sig=true`, plaintext match) |
| 4 | Android build | **BUILD SUCCESSFUL** | `:app:compileReleaseJavaWithJavac`, `:app:assembleRelease --offline`; versionCode 25, versionName 0.1.0-alpha.4.5.0, applicationId `com.fluxshell`; `zipalign -c 4` OK; unsigned (`apksigner`: no signature, as intended — no signing password was requested or used) |
| 5 | Desktop publish + installer | **BUILD SUCCESSFUL** | Self-contained win-x64 publish + Inno Setup 7.1.1; `FluxShell-0.1.0-alpha.8.0-Setup-x64.exe` (SHA-256 below) |
| 6 | Desktop GUI smoke/visual check (isolated state, UI Automation) | **PASS (limited)** | App launched, navigated to Devices / Sync / FluxShell Remote; screenshots at 1320×820 (RU) and Devices at 1024×768 (RU); QR v2 renders, version 0.1.0-alpha.8.0 shown, no crash, no overlapping/clipped controls on the captured pages. A blank QR and an empty pending-request card found during the first pass were fixed and re-verified. |

### Artifact hashes (SHA-256)
See `artifacts/0.1.0-alpha.8.0/SHA256SUMS.txt` (generated after the final build). Source backups:
- Desktop `backups/pre-sync2-remote-20261219-045441/desktop-src.tar.gz` (sha256 file alongside)
- Android `backups//android-alpha4.4.9-before-sync2-20261219-045441.tar.gz` (+ `.sha256`)

## 2. Checks NOT executed (honest limitations)

The following items from the task's test plan could **not** be executed in this environment and are **not claimed as passed**:

1. **Real Android ↔ Windows sync / Relay** on a physical or emulated Android device (no device/emulator attached). Android code compiles and its crypto core passes JVM vectors; UI, Keystore wrapping, TLS LAN server/client, Relay WebSocket client and local profile/credential integration were not exercised on Android runtime.
2. **Real Windows ↔ Windows and Android ↔ Windows FluxShell Remote sessions** (screen capture/input/terminal/files/clipboard/monitoring/power). Remote host/viewer compile and the protocol is implemented, but no live remote session was run end-to-end (including the Android viewer, which is not implemented in this iteration).
3. **Docker / Docker Compose / Caddy automatic HTTPS / container limits / non-root runtime** — no Docker daemon. Relay was tested directly with Node over loopback HTTP; built-in Node TLS mode was not exercised.
4. **Network handover tests** (Wi-Fi ↔ Ethernet ↔ 4G/5G), real connection drop/recovery, long-running stability/load/memory/CPU/traffic measurements on real links. AUTO LAN→Relay fallback is covered by logic and unit/integration paths only partly.
5. **3+ device sync convergence**, secret sync on three devices, simultaneous conflict scenarios across >2 devices.
6. **Upgrade over installed versions without data loss** for Desktop installer and Android APK (no installed test environment / device). Code keeps state schema additive and v2 data in separate files; not verified on a real installation.
7. **DPI 125% / 150% / 200%, 1280×720, 1366×768, 1920×1080 and English locale** visual matrix for the new pages; portrait/landscape Android layouts were not visually checked.
8. **Online dependency / CVE scan** (no network access to advisory databases): Relay has zero npm dependencies; Desktop adds no NuGet packages; Android adds no Gradle dependencies; existing Android dependencies were not re-audited.
9. **Independent penetration test / full Relay compromise drill on real infrastructure.** Automated simulation covers: Relay DB/WAL/audit/admin responses contain no plaintext marker; E2EE replay/forgery/unknown-device envelopes are rejected; Relay admin tokens cannot authenticate as devices. Not a substitute for an external audit.
10. **Android-as-host remote control** (MediaProjection/Accessibility) and **Android remote viewer UI** — deliberately not enabled/implemented in this release; Windows→Android control was out of scope for the first version and requires separate review.

## 3. Commands used (reproducible)

```bash
# Relay unit/integration tests
cd relay/ && node --test tests/
node scripts/gen-vectors.mjs testdata/v2-vectors.json

# Start a test relay (loopback only, temporary data dir)
HOST=127.0.0.1 PORT=18080 DATA_DIR=tmp/relay-it REGISTRATION_MODE=open ADMIN_USERNAME=admin ADMIN_INITIAL_PASSWORD=<test-only> node src/server.mjs &

# Desktop full checks (WSLENV passes the env var to the Windows process)
cd desktop/
WSLENV=FLUX_TEST_RELAY_URL FLUX_TEST_RELAY_URL=http://127.0.0.1:18080 \
  desktop-workspace/.dotnet/dotnet.exe tests/bin/Release/net10.0/Checks.dll '<local-path>'

# Desktop installer (self-contained payload + Inno Setup)
powershell.exe -NoProfile -ExecutionPolicy Bypass -File '<local-path>'

# Android release (unsigned) + zipalign
cd android/
./gradlew :app:assembleRelease --offline
$ANDROID_HOME/build-tools/36.0.0/zipalign -f -p 4 app/build/outputs/apk/release/fluxshell-app_apt-android-7-release_universal.apk \
  artifacts/FluxShell-0.1.0-alpha.4.5.0-arm64-unsigned-zipaligned.apk
```

## 4. Rollback

- **Desktop**: close FluxShell, run the previous installer `artifacts/0.1.0-alpha.7.2/FluxShell-0.1.0-alpha.7.2-Setup-x64.exe`. User data in `%ProgramData%\FluxShell-Desktop\user-data\<SID>\desktop.json` is untouched; new files in `...\sync\identity-v2.dat`, `tls-v2.pfx`, `v2-*.json` are ignored by alpha 7.2. If a restore of the pre-upgrade state is needed, copy `desktop.json` from `backups/alpha7.2-before-upgrade-20261219-044706/D-user-data` (existing backup) or the source tarball created in this session. Caveat: alpha 7.2 has no Sync 2.0/Remote sections; v2 devices paired after upgrade must be paired again after returning to a v2 build.
- **Android**: install the previous APK signed with the same key keeping data: `adb install -r -d <local-path>`. v2 data lives in separate SharedPreferences/files and is ignored by alpha 4.4.9. If downgrade is rejected by the device, uninstalling will remove app data — export/backup first.
- **Relay**: `git checkout <previous>` or restore source backup, `docker compose up -d --build`; restore `relay.db` from the latest `VACUUM INTO` snapshot (see `relay//README.md`, section 4) if needed.


## 5. Addendum — Android Alpha 4.5.1 (FluxShell Remote Android client)

Implemented in Android `0.1.0-alpha.4.5.1` (versionCode 26): `FluxRemoteClient.java` (E2EE remote envelopes over pinned LAN TLS batched polling and Relay channel, AUTO LAN→Relay fallback, long-wait poll while the PC confirmation dialog is open), `FluxRemoteCanvas.java` (touchpad cursor, taps, long-press right click, two-finger scroll/pan, pinch zoom, right click), `FluxRemoteUi.java` (FluxShell Remote main screen + full-screen session UI: desktop, monitor/quality/FPS/view-only/fullscreen controls, clipboard, terminal PowerShell/CMD/WSL, monitoring, process list/start/stop, power, file listing/download/upload via SAF), entries on the Android home screen (`FluxHome.java`) and in the trusted-device center (`FluxSyncV2Ui.java` devices), `TermuxActivity.onActivityResult` upload hook, `FluxSyncV2` remote sink routing on the shared Relay channel, `FluxE2ee.tlsExchange` overload with separate connect/read timeouts. Backups before changes: `backups//android-alpha4.5.0-before-remote-client-20261219-141025.tar.gz` (see directory for exact timestamped name).

Verified in this session:
- Android `:app:compileReleaseJavaWithJavac` and `:app:assembleRelease --offline`: **BUILD SUCCESSFUL**; APK versionCode 26 / versionName `0.1.0-alpha.4.5.1`; `zipalign -c 4` OK; unsigned (no signing password requested/used).
- JVM E2EE vector test re-run: **8 PASS** (Node vectors decrypted incl. `remote`-purpose envelope, AEAD ciphertext byte-identical, SAS/signature) and Node verified/decrypted the Java-sealed envelope.
- Static wire-conformance check between Android client payload types and Desktop `RemoteHost.cs` handlers (all `t` values and JSON field names match the existing protocol; Android always includes at least one envelope per LAN poll because the host identifies the peer from the first envelope).
- No secrets/keystore files added; no new Gradle/npm dependencies; other projects untouched; Desktop/Relay sources unchanged in this addendum.

NOT executed (honest limitations):
- **No physical Android device or emulator is attached** (`adb devices` empty): the Android Remote UI, touch gestures, TLS pinning against the Desktop RSA/binding-extension certificate, Relay sink routing, SAF upload, Keystore-backed sealing and real Android↔Windows sessions were **not run on a device**. No live Remote session was executed in this addendum.
- Visual checks of the Android screens/layouts in portrait/landscape and on different densities were not performed.
- The earlier Desktop↔Windows remote live test remains unexecuted as well; Android-as-host remains out of scope.

## 6. Addendum — pairing fix, setup wizard, built-in help (Desktop 0.1.0-alpha.8.1 / Android 0.1.0-alpha.4.5.2, versionCode 27)

Root cause of the reported pairing failures: the SAS formula itself was identical across Java, C# and Node (re-verified with vectors and with a cross-platform handshake); the failures came from the pairing flow: the initiator sent `pair-v2-confirm` once and gave up with `awaiting_local_confirmation` if the second user had not pressed Approve yet; pending requests were keyed only by deviceId with no request correlation (a repeated hello/stale notification could show the SAS of a different attempt); the Android pairing screen did not refresh pending requests automatically; SPKI base64 strings were not canonicalized on Android before SAS/fingerprint computation. Fix: responder-generated `pid` stored with the pending request and bound into the `pair-v2-confirm` signature (v2.1 canonical; legacy canonical accepted only when `pid` is absent), one active request per device, initiator retries confirm every 600 ms up to 120 s until the second side approves, newest-request selection on Approve, 1.2 s pending auto-refresh in Android UI, uniform `XXX XXX` SAS formatting, canonical SPKI base64 on both sides. SAS mismatch still rejects pairing; signature/key/fingerprint/permission checks were not weakened.

Executed in this addendum:
- Cross-platform pairing harness over real TLS (Java harness uses the actual Android `FluxE2ee`/`FluxSyncTls` classes; C# uses the actual `V2Engine`/`LanV2` classes):
  - Java responder (WSL, approval delayed 1.5 s) ← C# initiator (Windows): SAS `490020` identical on both sides, `pid` identical, pairing completed after retry.
  - C# responder (Windows, approval delayed 1.2 s) ← Java initiator (WSL): SAS `116189`, `pid` identical, pairing completed after retry.
- Desktop `Checks.dll --fast`: **163 PASS / 0 FAIL** (new: waiting + `remote_confirmation_timeout`, foreign `pid` rejected, stale pending replaced, delayed-approval order independence, trust stored with zero remote permissions; sync of profile + SSH password + settings; 9 help-catalog checks: 28 articles RU/EN, all required topics, related links, RU/EN search, 6 wizards, page mapping, no stray characters). Lifecycle stress was not re-run (ConPTY untouched; earlier 258? — earlier run: 778 roots/descendants, PASS).
- Desktop installer 0.1.0-alpha.8.1 built; Android `:app:assembleRelease --offline` BUILD SUCCESSFUL, APK `com.fluxshell` versionCode 27, versionName 0.1.0-alpha.4.5.2, zipalign OK, unsigned, contains `assets/flux-help/help.json` (identical to docs/help/help.json and Desktop embedded copy).
- GUI smoke 0.1.0-alpha.8.1 (RU, 1320×820): Help guide page and Devices page with "Добавить устройство", QR, one-time-code label, header "Как пользоваться" button — screenshots `screenshots/0.1.0-alpha.8.1/ru-{help-guide,devices}-1320x820.png`.

Not executed: physical Android device tests (UI pairing, QR scanning via `FluxSyncScanActivity`, Keystore, help screens on device — `adb devices` empty); Windows installer upgrade-over-install; EN-locale and DPI/small-window visual matrix for new pages; live Android↔Windows pairing on hardware (protocol-level harness used instead); Remote live tests (unchanged, still not run).

## 7. Addendum — исправление «unknown_operation» в FluxShell Remote (Desktop 0.1.0-alpha.8.2 / Android 0.1.0-alpha.4.5.3, versionCode 28)

**Первопричина.** При привязке в записи устройства сохранялся один LAN-порт `lanPort` = порт sync/pairing-листенера (47823). Android-клиент `FluxRemoteClient` отправлял запросы `{"op":"remote","envelopes":[…]}` на `lanPort` (47823), где их обрабатывал sync-листенер (`V2Engine.HandleRequest`) и отвечал `{"ok":false,"error":"unknown_operation"}` → клиент показывал «Сеанс завершён: unknown_operation». Та же ошибка была и в Desktop-клиенте (`RemoteClientService` использовал `EffectiveLanPort`). Remote-хост на Windows слушает отдельный порт 47824 (`RemoteHostService.DefaultPort`), но он не сообщался партнёру при привязке.

**Исправление.** Введён отдельный `remotePort` (по умолчанию 47824): Desktop `V2Engine` сообщает `RemoteLanPort` в `pair-v2-hello`/ack, сохраняет в pending/`SyncDevice.RemotePort`; Android сохраняет `remotePort` в pending и записи устройства; `FluxRemoteClient` и Desktop `RemoteClientService` используют `remotePort` (fallback 47824 для уже привязанных устройств) и никогда не используют sync-порт 47823. `SyncV2Runtime` создаёт Remote-хост до sync-листенера и передаёт фактический порт в движок. Sync-порт и протокол привязки для синхронизации не изменены.

**Воспроизведение и интеграционный тест.**
- Воспроизведение: запрос `{"op":"remote","envelopes":[]}` на порт 47823 реального приложения 8.1/8.2 → `{"ok":false,"error":"unknown_operation"}`; на порт 47824 → обработчик Remote (`untrusted_device` для пустого запроса).
- Изолированный интеграционный хост `tests/RemoteHostChecks` (реальный `RemoteHostService` + `V2Engine` + `LanV2Listener` + `ConPty` + GDI-захват + файлы/буфер/мониторинг; тестовая оболочка `FakeShell`, первый запрос сеанса отклоняется, второй разрешается — проверяется обязательное подтверждение) ↔ Java-харнес `RemoteHarness` (реальные `FluxE2ee`/`FluxSyncTls`, протокол Android-клиента) по TLS через локальную сеть WSL↔Windows. Результат: **PASS** обеих сторон:
  - `auth-result denied_by_user` при первом запросе (подтверждение обязательно), затем `auth-result granted=[screen, input, clipboard, monitoring, terminal, files-read, files-write, programs, power]`;
  - экран: JPEG-кадр 1280×720 (≈100 КБ); мониторы: 1; sysinfo: RAM 15647 МБ, CPU 27.4 %, процессов 80; proc-list: 80 процессов; буфер обмена: `harness-clip-ok`;
  - терминал PowerShell (ConPTY): `term-opened`, вывод содержит `FLUX_REMOTE_OK`; файлы: `file-list`, загрузка `hello.txt` (`file-put-done`), скачивание с совпадением содержимого и `eof=true`, повторный список содержит `hello.txt`; `disconnect` → `peer_disconnect`;
  - хост: `HOST_RESULT PASS confirmCalls=2 history=3 diag=5`, файл `hello.txt` создан на диске; журнал диагностики содержит запрос, отказ, разрешение и завершение сеанса (без секретов).
- Desktop `Checks.dll --fast`: **164 PASS / 0 FAIL** (добавлена проверка «Remote port 47824 advertised separately from sync port»; привязка, синхронизация профиля+пароля+настроек, help-каталог — без регрессий). Lifecycle/ConPTY-стресс не перезапускался (код ConPTY не менялся).
- Реальное приложение 8.2 с изолированным состоянием: запрос Remote доходит до окна подтверждения «Запрос удалённого управления» (проверено скриншотом); дальнейший flow проверен изолированным хостом (UIA-автоматизация модального окна в этой среде недоступна).
- Android: `:app:compileReleaseJavaWithJavac` OK, `:app:assembleRelease --offline` — BUILD SUCCESSFUL, APK `com.fluxshell` versionCode 28, 0.1.0-alpha.4.5.3, zipalign OK, unsigned.

**Не выполнено:** проверка на физическом Android-устройстве (UI/жесты/клиент целиком — `adb devices` пуст); живой сеанс Android↔Windows с ручным нажатием кнопки в модальном окне; EN-локаль/DPI новых надписей; Relay-путь Remote не перепроверялся (код Relay не менялся; изменения транспорта Relay отсутствуют).

## 8. Addendum — исправление `https_required` в Android Relay (Android 0.1.0-alpha.4.5.4, versionCode 29 / Desktop 0.1.0-alpha.8.3)

**Первопричина.** В Android 4.5.3 поле «HTTPS-адрес Relay» сохранялось в состояние только при нажатии кнопки режима или потере фокуса, а кнопки «Войти», «Регистрация» и «Устройства Relay» читали сохранённый `relayUrl`. Если адрес вводили после выбора Self-hosted, вход выполнялся с пустым URL и `FluxRelayV2.normalizeBase("")` возвращал `https_required`. Воспроизведено Robolectric-тестом на реальном коде до исправления (ожидалось `relay_not_configured`, получено `https_required`). Корректный URL с портом `:24443` нормализатор принимал и до исправления.

**Исправление.** Android: `FluxSyncV2.setRelayUrl` (trim, сброс старых Relay-сессии/токена устройства при смене URL), сохранение поля перед входом/регистрацией/списком устройств и при потере фокуса, guard пустого URL → `relay_not_configured`, `normalizeBase("")` → `relay_not_configured`, понятные тексты ошибок. Desktop: `SyncView.CommitRelayUrl()` перед входом/регистрацией/списком устройств/проверкой/сменой режима (аналогичная ошибка `https_required` на Windows не возникала — возвращался `relay_not_configured`). Reverse proxy: `X-Forwarded-For` перезаписывается `$remote_addr`.

**Проверки.**
- Android unit `FluxRelayUrlTest`: 4/4 PASS (порт 24443, пустой URL, сохранение URL, сброс старых credentials).
- Desktop `Checks.dll --fast`: 164 PASS / 0 FAIL.
- Публичный HTTPS/WSS (self-hosted Relay за Nginx, нестандартный порт): `/healthz` 200, HSTS/nosniff/referrer, вход пользователя 200, регистрация устройства 201, WSS upgrade 101 + auth → `hello`; временный пользователь удалён; закрытая регистрация 403 `registration_closed`.
- Реальный ввод в UI на физическом Android-устройстве и живой сеанс Android через Relay **не проверялись** (устройства в среде нет).

## 9. Addendum — автообновления и каналы (Android 0.1.0-alpha.4.5.4 / Windows 0.1.0-alpha.8.4)

- **Android:** механизм `FluxUpdater` (HTTPS-манифест `app-update.json`, проверка размера, SHA-256, packageName, versionCode/versionName и сертификата подписи APK, установка только после подтверждения пользователя) сохранён без изменений и обратной совместимости. Манифест обновлён на `0.1.0-alpha.4.5.4` (versionCode 29); добавлены явные каналы `app-update-alpha.json` и `app-update-stable.json` (stable пока `available:false`), индекс `update-channels.json`. F-Droid-сборка (`-PfluxshellFdroid=true`) отключает self-update.
- **Windows:** механизм отсутствовал. Добавлен `Services/UpdateService.cs`: HTTPS-манифест только с официального префикса без редиректов, строгая проверка schema/product/channel/version/URL/размера/SHA-256, сравнение версий (stable > prerelease), выбор канала Alpha/Stable в «Настройках → Обновления», тихая проверка при запуске с уведомлением. Установщик скачивается только по нажатию, сохраняется в `%LOCALAPPDATA%\FluxShell\updates`, проверяется по SHA-256 (и определяется наличие Authenticode), запуск — только отдельной кнопкой; автоустановка отсутствует.
- **Проверки:** Desktop `Checks.dll --fast` — **178 PASS / 0 FAIL** (164 прежних + 14 проверок UpdateService: порядок версий, alpha/stable, отклонение неофициальных URL/имени файла/канала/SHA-256/размера). Манифесты опубликованы в `fluxshell-repository`; манифест Android проверен на соответствие парсеру `FluxUpdater` (schema 1, versionName regex, versionCode 29 > 28, size/sha256 фактического APK). Android-код не менялся, повторные Android-тесты не требовались.
- **Ограничение:** реальная сетевая загрузка обновления в Windows UI и установка поверх предыдущей версии не проверялись в интерактивном сеансе; проверены разбор манифеста, сравнение версий, правила безопасности и сборка установщика. Канал stable пуст (стабильных релизов ещё нет).


## 10. Addendum — реальные испытания Android 4.5.5 / Windows 8.7 / Relay 1.0.1 (2026-12-20)

- **Первопричина `relay_offline`:** сервер `ws.mjs` не эмитил `close` при `closed=true`, закрытые WSS-соединения навсегда оставались в `hub.online` (у пользователя накопилось 8/8 → `too_many_connections`). Исправлено в Relay 1.0.1 (флаг `finished`, вызов `#finish` из `close()` и close-кадра), развёрнуто на VPS; `node --test tests/` 14/14; graceful-close освобождает соединение.
- **Клиенты:** Android 4.5.5 и Desktop 8.7 обрабатывают `too_many_connections`/`auth_failed`, переподключаются после `admin_disconnect`, ждут WSS `hello` до 12 с перед Relay-синхронизацией. Desktop 8.7 также исправляет создание нового SSH-профиля (ошибка проверки ProxyJump при `existing == null`).
- **Реальное устройство iQOO I2405 (Android 15):** QA-сборка 4.5.5 (`com.fluxshell.qa`, тестовый ключ) — Sync 2.0 Android↔Windows через Relay: доверие по отпечатку, Android→Windows профиль применён на Windows, Windows→Android профиль `QA-Win-Profile` применён на Android (поля host/user проверены в UI); Remote Android→Windows через Relay: подтверждение сеанса на ПК, видеокадр, панель терминала/мониторинга, отключение — PASS. Desktop Checks --fast 178/178 PASS. F-Droid-совместимая структура сохранена.
- **Не проверено:** Windows→Windows Remote, live MFA/инвайты/квоты, восстановление бэкапа Relay на копии, полный прогон всех разделов Android UI, установка 8.7 поверх 8.6 с проверкой данных (установщик собран; QA-профиль 8.7 запущен отдельно).
