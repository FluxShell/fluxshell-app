package com.termux.app;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Typeface;
import android.widget.*;
import java.util.Locale;
final class FluxCodexSetupUi {
    private final TermuxActivity a;
    private final FluxUi ui;
    private FluxCodexSetupUi(TermuxActivity a){this.a=a;this.ui=new FluxUi(a);}
    static void show(TermuxActivity a){if(!a.isFinishing()&&!a.isDestroyed())new FluxCodexSetupUi(a).open();}
    private String tr(String ru,String en){return "ru".equals(Locale.getDefault().getLanguage())?ru:en;}
    private void paragraph(LinearLayout parent,String value){TextView t=ui.text(value,14,ui.p.text);t.setLineSpacing(ui.dp(4),1f);t.setPadding(0,0,0,ui.dp(10));t.setTextIsSelectable(true);parent.addView(t);}
    private LinearLayout step(LinearLayout parent,String title,String description){ui.section(parent,title);LinearLayout card=ui.card(parent);paragraph(card,description);return card;}
    private void command(LinearLayout parent,String value){
        TextView code=ui.text(value,13,ui.p.text);code.setTypeface(Typeface.MONOSPACE);code.setTextIsSelectable(true);code.setPadding(ui.dp(12),ui.dp(12),ui.dp(12),ui.dp(12));code.setBackground(ui.shape(ui.p.elevated,10));parent.addView(code);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.topMargin=ui.dp(6);lp.bottomMargin=ui.dp(12);
        parent.addView(ui.button(tr("Копировать команду","Copy command"),false,()->{ClipboardManager cb=(ClipboardManager)a.getSystemService(Context.CLIPBOARD_SERVICE);if(cb!=null){cb.setPrimaryClip(ClipData.newPlainText("Flux AI setup",value));Toast.makeText(a,tr("Команда скопирована","Command copied"),Toast.LENGTH_SHORT).show();}}),lp);
    }
    private void open(){
        FluxUi.Screen screen=ui.screen(tr("Подключение Codex","Connect Codex"));LinearLayout root=screen.body;root.setPadding(ui.dp(16),ui.dp(8),ui.dp(16),ui.dp(16));
        LinearLayout intro=ui.card(root);TextView title=ui.text("Flux AI",24,ui.p.primary);title.setTypeface(null,Typeface.BOLD);intro.addView(title);
        paragraph(intro,tr("Подключите своего AI-помощника к проектам на компьютере или сервере. FluxShell работает с Codex через защищённое SSH-соединение.","Connect your AI assistant to projects on your computer or server. FluxShell communicates with Codex over SSH."));
        LinearLayout one=step(root,tr("01. Подготовьте сервер","01. Prepare your server"),tr("Используйте Linux-компьютер, VPS или WSL Ubuntu с настроенным SSH. Все следующие команды выполняются на этом компьютере или сервере, а не в локальном терминале телефона.","Use a Linux computer, VPS or WSL Ubuntu with SSH configured. Run the following commands on that computer or server, not in the local phone terminal."));
        command(one,"uname -a");
        LinearLayout two=step(root,tr("02. Проверьте Node.js","02. Check Node.js"),tr("Для установки через npm необходимы Node.js и npm. Если их нет, установите поддерживаемую LTS-версию Node.js по официальной инструкции для вашей системы.","Installation via npm requires Node.js and npm. If missing, install a supported Node.js LTS version using the official instructions for your system."));
        command(two,"node --version && npm --version");paragraph(two,"https://nodejs.org/");
        LinearLayout three=step(root,tr("03. Установите Codex CLI","03. Install Codex CLI"),tr("Установите официальный пакет OpenAI под тем же пользователем Linux, которого будете использовать для SSH. Не запускайте установку от root без необходимости.","Install the official OpenAI package as the same Linux user you will use for SSH. Avoid running the installation as root unnecessarily."));
        command(three,"npm install -g @openai/codex@latest");command(three,"codex --version");
        LinearLayout four=step(root,tr("04. Войдите в аккаунт","04. Sign in"),tr("Авторизуйтесь в Codex через свой аккаунт ChatGPT. Для сервера без браузера используйте вход по коду устройства, если он разрешён в настройках аккаунта. Следуйте указаниям Codex. Никому не передавайте код входа, токены или пароль.","Sign in to Codex with your ChatGPT account. For a headless server, use device authentication if enabled in your account settings. Follow the Codex prompts. Never share login codes, tokens or passwords."));
        command(four,"codex login --device-auth");paragraph(four,tr("Альтернативный вход через браузер:","Alternative browser sign-in:"));command(four,"codex login");command(four,"codex login status");
        LinearLayout five=step(root,tr("05. Настройте SSH-профиль","05. Configure SSH profile"),tr("Откройте SSH-профили FluxShell и добавьте адрес сервера, порт, имя пользователя и способ авторизации. Сначала подключитесь через обычный SSH и проверьте подлинность ключа сервера. Не отключайте проверку ключей.","Open FluxShell SSH profiles and add the server address, port, username and authentication method. First connect through standard SSH and verify the server host key. Do not disable host key verification."));
        LinearLayout six=step(root,tr("06. Проверьте окружение","06. Verify environment"),tr("Codex должен быть доступен в login-shell того же SSH-пользователя. Если используется NVM, убедитесь, что его окружение загружается при запуске login-shell.","Codex must be available in the login shell of the same SSH user. If using NVM, ensure its environment is loaded by the login shell."));
        command(six,"/bin/bash -lc "+(char)39+"command -v codex && codex --version && codex login status"+(char)39);
        LinearLayout seven=step(root,tr("07. Запустите Flux AI","07. Open Flux AI"),tr("Откройте Flux AI, выберите SSH-профиль, папку проекта, модель и уровень рассуждений. Дождитесь загрузки лимитов. Для проверки отправьте короткий запрос. Тестовый запрос может расходовать лимит аккаунта.","Open Flux AI, select your SSH profile, project directory, model and reasoning level. Wait for usage limits to load. Send a short test prompt. A test request may consume account usage."));
        paragraph(seven,tr("Пример: Напиши только привет.","Example: Reply with hello only."));
        LinearLayout errors=step(root,tr("Решение проблем","Troubleshooting"),tr("Codex не найден: проверьте установку и PATH.\n\nНет авторизации: выполните codex login status и при необходимости войдите снова.\n\nОшибка SSH: проверьте адрес, порт, ключ сервера и данные входа.\n\nЛимит исчерпан: дождитесь восстановления.\n\nОшибка протокола: проверьте версию Codex CLI и совместимость с FluxShell.\n\nОшибка песочницы: проверьте поддержку изоляции на сервере. Не отключайте защиту ради подключения.","Codex not found: check installation and PATH.\n\nNot authenticated: run codex login status and sign in again if needed.\n\nSSH error: check address, port, host key and credentials.\n\nUsage limit reached: wait for reset.\n\nProtocol error: check Codex CLI version and FluxShell compatibility.\n\nSandbox error: verify isolation support on the server. Do not disable protection to connect."));
        LinearLayout privacy=step(root,tr("Безопасность и конфиденциальность","Security and privacy"),tr("FluxShell не запрашивает пароль ChatGPT. Авторизация Codex выполняется на сервере. Данные проекта могут передаваться OpenAI. Текущая интеграция использует режим только чтения. Доступность моделей и лимиты определяются аккаунтом и сервисом Codex.","FluxShell does not request your ChatGPT password. Codex authentication takes place on the server. Project data may be sent to OpenAI. The current integration uses read-only mode. Model availability and usage limits depend on your account and the Codex service."));
        paragraph(privacy,"https://developers.openai.com/codex/");
        screen.action(tr("Закрыть инструкцию","Close guide"),true,()->screen.dialog.dismiss());screen.show();
    }
}
