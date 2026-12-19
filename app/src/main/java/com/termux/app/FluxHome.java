package com.termux.app;

import android.app.Dialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.view.Window;
import android.view.ViewGroup;
import android.widget.*;
import java.util.Locale;
import com.termux.app.activities.SettingsActivity;

final class FluxHome {
    private final TermuxActivity activity;
    private Dialog dialog;
    private final FluxDesignTokens.Palette palette;
    private final boolean dark;
    private final int background,surface,accent,text,muted,ripple;
    FluxHome(TermuxActivity a){activity=a;dark=(a.getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)!=android.content.res.Configuration.UI_MODE_NIGHT_NO;palette=FluxDesignTokens.palette(dark);background=palette.background;surface=palette.surface;accent=palette.primary;text=palette.text;muted=palette.muted;ripple=(accent & 0x00FFFFFF)|0x26000000;}
    private int dp(int n){return Math.round(n*activity.getResources().getDisplayMetrics().density);}
    private String tr(String ru,String en){return Locale.getDefault().getLanguage().equals("ru")?ru:en;}
    private TextView label(String value,int size,int color){TextView v=new TextView(activity);v.setText(value);v.setTextSize(size);v.setTextColor(color);return v;}
    private GradientDrawable shape(int color,int radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;}
    private LinearLayout pair(LinearLayout parent){if(activity.getResources().getConfiguration().screenWidthDp<360)return parent;LinearLayout row=new LinearLayout(activity);row.setOrientation(LinearLayout.HORIZONTAL);parent.addView(row,new LinearLayout.LayoutParams(-1,-2));return row;}
    private void card(LinearLayout parent,int icon,String title,String subtitle,Runnable action){
        boolean tile=parent.getOrientation()==LinearLayout.HORIZONTAL;
        LinearLayout c=new LinearLayout(activity);c.setOrientation(LinearLayout.VERTICAL);c.setPadding(dp(FluxDesignTokens.SPACE_LG),dp(FluxDesignTokens.SPACE_LG),dp(FluxDesignTokens.SPACE_LG),dp(FluxDesignTokens.SPACE_LG));c.setMinimumHeight(dp(tile?108:84));
        c.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(ripple),shape(surface,FluxDesignTokens.RADIUS_LG),shape(Color.WHITE,FluxDesignTokens.RADIUS_LG)));
        ImageView image=new ImageView(activity);image.setImageResource(icon);image.setColorFilter(accent);image.setImportantForAccessibility(android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO);c.addView(image,new LinearLayout.LayoutParams(dp(26),dp(26)));
        TextView heading=label(title,16,text);heading.setTypeface(null,android.graphics.Typeface.BOLD);heading.setPadding(0,dp(9),0,0);c.addView(heading);TextView desc=label(subtitle,12,muted);desc.setPadding(0,dp(4),0,0);c.addView(desc);
        LinearLayout.LayoutParams lp=tile?new LinearLayout.LayoutParams(0,-2,1):new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(12);if(tile){lp.leftMargin=dp(parent.getChildCount()==0?0:5);lp.rightMargin=dp(parent.getChildCount()==0?5:0);}parent.addView(c,lp);c.setFocusable(true);c.setClickable(true);c.setOnClickListener(v->{action.run();});
    }
    private TextView section(LinearLayout parent,String title){
        TextView heading=label(title,FluxDesignTokens.TYPE_LABEL,text);heading.setTypeface(null,android.graphics.Typeface.BOLD);heading.setPadding(0,dp(FluxDesignTokens.SPACE_MD),0,dp(FluxDesignTokens.SPACE_MD));parent.addView(heading);return heading;
    }
    private void nav(LinearLayout bar,int icon,String title,boolean selected,Runnable action){
        LinearLayout item=new LinearLayout(activity);item.setOrientation(LinearLayout.VERTICAL);item.setGravity(android.view.Gravity.CENTER);item.setPadding(dp(2),dp(8),dp(2),dp(8));item.setMinimumHeight(dp(56));item.setFocusable(true);item.setClickable(true);item.setContentDescription(title);item.setSelected(selected);
        int tint=selected?accent:muted;item.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(ripple),shape(selected?palette.elevated:surface,FluxDesignTokens.RADIUS_MD),shape(Color.WHITE,FluxDesignTokens.RADIUS_MD)));
        ImageView image=new ImageView(activity);image.setImageResource(icon);image.setColorFilter(tint);image.setImportantForAccessibility(android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO);item.addView(image,new LinearLayout.LayoutParams(dp(FluxDesignTokens.ICON_MD),dp(FluxDesignTokens.ICON_MD)));
        TextView caption=label(title,11,tint);caption.setGravity(android.view.Gravity.CENTER);caption.setPadding(0,dp(4),0,0);caption.setImportantForAccessibility(android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO);item.addView(caption,new LinearLayout.LayoutParams(-1,-2));
        bar.addView(item,new LinearLayout.LayoutParams(0,-1,1));item.setOnClickListener(v->action.run());
    }
    private String workspaceActionTitle(FluxWorkspacePresets.Action action){
        switch(action){
            case NEW_TERMINAL:return tr("Новая сессия","New session");
            case PACKAGES:return tr("Менеджер пакетов","Package manager");
            case FILES:return tr("Локальные файлы","Local files");
            case SSH:return tr("SSH-серверы","SSH servers");
            case MONITOR:return tr("Мониторинг","Monitoring");
            case CONTAINERS:return tr("Контейнеры","Containers");
            case EDITOR:return tr("Редактор кода","Code editor");
            case SFTP:return "SFTP";
            case COMMANDS:return tr("Мои команды","My commands");
            case TMUX:return tr("Tmux-сессии","Tmux sessions");
            case SPLIT:return tr("Два терминала","Split screen");
            case KEYS:return tr("SSH-ключи","SSH keys");
            default:throw new IllegalArgumentException();
        }
    }
    private void launchWorkspaceAction(FluxWorkspacePresets.Action action){
        switch(action){
            case NEW_TERMINAL:if(activity.getTermuxService()!=null&&activity.getTermuxTerminalSessionClient()!=null){FluxNavigationStack.exit(activity);activity.getTermuxTerminalSessionClient().addNewSession(false,null);}else Toast.makeText(activity,tr("Терминал ещё не готов","Terminal is not ready"),Toast.LENGTH_SHORT).show();break;
            case PACKAGES:new FluxPackageManager(activity).show();break;
            case FILES:new FluxFiles(activity).show();break;
            case SSH:new FluxSshProfiles(activity).show();break;
            case MONITOR:new FluxSshProfiles(activity).showWorkspace(0);break;
            case CONTAINERS:new FluxSshProfiles(activity).showWorkspace(1);break;
            case EDITOR:new FluxSshProfiles(activity).showWorkspace(-1);break;
            case SFTP:new FluxSshProfiles(activity).showSftp();break;
            case COMMANDS:new FluxCommandLibrary(activity).show();break;
            case TMUX:new FluxSshProfiles(activity).showWorkspace(3);break;
            case SPLIT:FluxNavigationStack.exit(activity);activity.fluxShowSplitWorkspace();break;
            case KEYS:new FluxSshKeys(activity).show();break;
            default:throw new IllegalArgumentException();
        }
    }
    private TextView workspaceButton(String title,int color){
        TextView v=label(title,14,color);v.setGravity(android.view.Gravity.CENTER_VERTICAL);v.setPadding(dp(12),dp(10),dp(12),dp(10));v.setMinimumHeight(dp(FluxDesignTokens.TOUCH_MIN));v.setFocusable(true);v.setClickable(true);v.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(ripple),shape(palette.elevated,12),shape(Color.WHITE,12)));return v;
    }
    private void renderWorkspace(LinearLayout panel,android.content.SharedPreferences prefs){
        panel.removeAllViews();FluxWorkspacePresets.Preset current=FluxWorkspacePresets.restore(prefs.getString("selected","LOCAL"));
        TextView selector=workspaceButton(current.title+"  ▾",accent);panel.addView(selector,new LinearLayout.LayoutParams(-1,-2));
        selector.setOnClickListener(v->{FluxWorkspacePresets.Preset[] values=FluxWorkspacePresets.Preset.values();String[] titles=new String[values.length];for(int i=0;i<values.length;i++)titles[i]=values[i].title;new androidx.appcompat.app.AlertDialog.Builder(activity).setTitle(tr("Рабочее пространство","Workspace")).setSingleChoiceItems(titles,current.ordinal(),(d,index)->{prefs.edit().putString("selected",values[index].name()).apply();d.dismiss();renderWorkspace(panel,prefs);}).setNegativeButton(android.R.string.cancel,null).show();});
        for(FluxWorkspacePresets.Action action:current.actions()){TextView button=workspaceButton(workspaceActionTitle(action),text);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.topMargin=dp(8);panel.addView(button,lp);button.setOnClickListener(v->launchWorkspaceAction(action));}
    }
    private void addWorkspace(LinearLayout body){
        section(body,tr("Рабочие пространства","Workspaces"));LinearLayout panel=new LinearLayout(activity);panel.setOrientation(LinearLayout.VERTICAL);panel.setPadding(dp(12),dp(12),dp(12),dp(12));panel.setBackground(shape(surface,FluxDesignTokens.RADIUS_LG));LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(16);body.addView(panel,lp);renderWorkspace(panel,activity.getSharedPreferences("fluxshell_workspace_v1",android.content.Context.MODE_PRIVATE));
    }
    void show(){
        if(activity.isFinishing()||activity.isDestroyed())return;
        dialog=new Dialog(activity);dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        ScrollView scroll=new ScrollView(activity);scroll.setFillViewport(true);scroll.setBackgroundColor(background);
        LinearLayout body=new LinearLayout(activity);body.setOrientation(LinearLayout.VERTICAL);body.setPadding(dp(20),dp(24),dp(20),dp(24));scroll.addView(body);
        LinearLayout header=new LinearLayout(activity);header.setGravity(android.view.Gravity.CENTER_VERTICAL);header.setOrientation(LinearLayout.HORIZONTAL);
        TextView brand=label("FluxShell",30,text);brand.setTypeface(null,android.graphics.Typeface.BOLD);android.text.SpannableString logo=new android.text.SpannableString("FluxShell");logo.setSpan(new android.text.style.ForegroundColorSpan(accent),4,9,0);brand.setText(logo);header.addView(brand,new LinearLayout.LayoutParams(0,-2,1));
        ImageButton settings=new ImageButton(activity);settings.setImageResource(com.termux.R.drawable.ic_flux_ui_settings);settings.setColorFilter(muted);settings.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(ripple),null,shape(Color.WHITE,12)));settings.setContentDescription(tr("Настройки","Settings"));header.addView(settings,new LinearLayout.LayoutParams(dp(48),dp(48)));settings.setOnClickListener(v->{FluxSettingsCenter.show(activity);});body.addView(header);
        TextView subtitle=label(tr("Рабочее пространство","Workspace"),14,muted);subtitle.setPadding(0,0,0,dp(22));body.addView(subtitle);
        TermuxService service=activity.getTermuxService();boolean guard=service!=null&&service.isConnectionGuardEnabled();
        LinearLayout hero=new LinearLayout(activity);hero.setOrientation(LinearLayout.VERTICAL);hero.setPadding(dp(16),dp(20),dp(16),dp(20));hero.setBackground(shape(surface,FluxDesignTokens.RADIUS_XL));
        hero.addView(label("Developer Workspace",12,accent));TextView heroTitle=label(tr("Центр разработки","Developer hub"),24,text);heroTitle.setTypeface(null,android.graphics.Typeface.BOLD);heroTitle.setPadding(0,dp(8),0,dp(8));hero.addView(heroTitle);
        hero.addView(label(service!=null?tr("Терминальный сервис доступен","Terminal service available"):tr("Терминальный сервис недоступен","Terminal service unavailable"),14,muted));
        LinearLayout.LayoutParams heroParams=new LinearLayout.LayoutParams(-1,-2);heroParams.bottomMargin=dp(16);body.addView(hero,heroParams);
        addWorkspace(body);
        LinearLayout shield=new LinearLayout(activity);shield.setOrientation(LinearLayout.HORIZONTAL);shield.setGravity(android.view.Gravity.CENTER_VERTICAL);shield.setPadding(dp(16),dp(14),dp(16),dp(14));shield.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(ripple),shape(guard?palette.elevated:surface,16),shape(Color.WHITE,16)));
        ImageView guardIcon=new ImageView(activity);guardIcon.setImageResource(com.termux.R.drawable.ic_flux_guard);guardIcon.setColorFilter(guard?accent:muted);shield.addView(guardIcon,new LinearLayout.LayoutParams(dp(32),dp(32)));
        LinearLayout info=new LinearLayout(activity);info.setOrientation(LinearLayout.VERTICAL);info.setPadding(dp(14),0,dp(8),0);TextView guardTitle=label("Connection Guard",16,text);guardTitle.setTypeface(null,android.graphics.Typeface.BOLD);info.addView(guardTitle);info.addView(label(service==null?tr("Недоступно","Unavailable"):guard?tr("Защита включена","Protection enabled"):tr("Защита выключена","Protection disabled"),12,guard?accent:muted));shield.addView(info,new LinearLayout.LayoutParams(0,-2,1));
        TextView toggle=label(guard?"ON":"OFF",13,guard?accent:muted);toggle.setTypeface(null,android.graphics.Typeface.BOLD);shield.addView(toggle);shield.setFocusable(service!=null);shield.setContentDescription(tr("Переключить Connection Guard","Toggle Connection Guard"));shield.setEnabled(service!=null);shield.setOnClickListener(v->{android.view.View button=activity.findViewById(com.termux.R.id.flux_guard);if(button!=null&&button.isEnabled()){FluxNavigationStack.exit(activity);button.performClick();}});
        LinearLayout.LayoutParams shieldParams=new LinearLayout.LayoutParams(-1,-2);shieldParams.bottomMargin=dp(18);body.addView(shield,shieldParams);
        section(body,tr("Быстрые действия","Quick actions"));
        TextView terminalCenter=workspaceButton(tr("Управление сессиями","Terminal center"),accent);LinearLayout.LayoutParams centerParams=new LinearLayout.LayoutParams(-1,-2);centerParams.bottomMargin=dp(12);body.addView(terminalCenter,centerParams);terminalCenter.setOnClickListener(v->{FluxTerminalHub.show(activity);});
        LinearLayout row0=pair(body);
        card(row0,com.termux.R.drawable.ic_flux_nav_terminal,tr("Терминал","Terminal"),tr("Текущая сессия","Current session"),()->FluxNavigationStack.exit(activity));
        card(row0,com.termux.R.drawable.ic_flux_nav_plus,tr("Новая сессия","New session"),tr("Локальный терминал","Local terminal"),()->{if(activity.getTermuxService()!=null&&activity.getTermuxTerminalSessionClient()!=null){FluxNavigationStack.exit(activity);activity.getTermuxTerminalSessionClient().addNewSession(false,null);}else Toast.makeText(activity,tr("Терминал ещё не готов","Terminal is not ready"),Toast.LENGTH_SHORT).show();});
        section(body,tr("Подключения и файлы","Connections and files"));
        LinearLayout row1=pair(body);
        card(row1,com.termux.R.drawable.ic_flux_nav_server,tr("SSH-серверы","SSH servers"),tr("Подключения","Connections"),()->new FluxSshProfiles(activity).show());
        card(row1,com.termux.R.drawable.ic_flux_nav_key,tr("SSH-ключи","SSH keys"),tr("Управление ключами","Manage keys"),()->new FluxSshKeys(activity).show());
        LinearLayout row2=pair(body);
        card(row2,com.termux.R.drawable.ic_flux_nav_folder,tr("Файлы","Files"),tr("Файловый менеджер","File manager"),()->new FluxFiles(activity).show());
        card(row2,com.termux.R.drawable.ic_flux_nav_transfer,"SFTP",tr("Передача файлов","File transfer"),()->new FluxSshProfiles(activity).showSftp());
        card(body,com.termux.R.drawable.ic_flux_nav_refresh,tr("Синхронизация 2.0 · E2EE","Sync 2.0 · E2EE"),tr("FluxShell Desktop · LAN и Relay","FluxShell Desktop · LAN and Relay"),()->FluxSyncV2Ui.show(activity));
        card(body,com.termux.R.drawable.ic_flux_nav_screen,"FluxShell Remote",tr("Управление компьютером с телефона · E2EE","Control your computer from the phone · E2EE"),()->FluxRemoteUi.show(activity));
        card(body,com.termux.R.drawable.ic_flux_nav_book,tr("Помощь и руководство","Help and guide"),tr("Инструкции, мастера и поиск без интернета","Offline guides, wizards and search"),()->FluxHelp.openGuide(activity));
        TextView workspaceTitle=label(tr("Управление инфраструктурой","Infrastructure management"),17,text);workspaceTitle.setTypeface(null,android.graphics.Typeface.BOLD);workspaceTitle.setPadding(0,dp(8),0,dp(12));body.addView(workspaceTitle);
        LinearLayout row3=pair(body);
        card(row3,com.termux.R.drawable.ic_flux_nav_monitor,tr("Мониторинг","Monitoring"),tr("CPU, RAM и диск","CPU, RAM and disk"),()->new FluxSshProfiles(activity).showWorkspace(0));
        card(row3,com.termux.R.drawable.ic_flux_nav_boxes,tr("Контейнеры","Containers"),"Docker / Podman",()->new FluxSshProfiles(activity).showWorkspace(1));
        LinearLayout row4=pair(body);
        card(row4,com.termux.R.drawable.ic_flux_nav_tmux,tr("Tmux-сессии","Tmux sessions"),tr("Сессии, окна и панели","Sessions, windows and panes"),()->new FluxSshProfiles(activity).showWorkspace(3));
        card(row4,com.termux.R.drawable.ic_flux_nav_code,tr("Редактор кода","Code editor"),tr("Удалённые файлы","Remote files"),()->new FluxSshProfiles(activity).showWorkspace(-1));
        TextView toolsAnchor=section(body,tr("Инструменты разработчика","Developer tools"));
        TextView packageCenter=workspaceButton(tr("Центр пакетов","Package center"),accent);LinearLayout.LayoutParams packageParams=new LinearLayout.LayoutParams(-1,-2);packageParams.bottomMargin=dp(12);body.addView(packageCenter,packageParams);packageCenter.setOnClickListener(v->{FluxPackageHub.show(activity);});
        card(body,com.termux.R.drawable.ic_flux_nav_package,tr("Менеджер пакетов","Package manager"),tr("Программы и установленные пакеты","Programs and installed packages"),()->new FluxPackageManager(activity).show());
        card(body,com.termux.R.drawable.ic_flux_nav_commands,tr("Мои команды","My commands"),tr("Библиотека сохранённых команд","Saved command library"),()->new FluxCommandLibrary(activity).show());
        card(body,com.termux.R.drawable.ic_flux_nav_bell,tr("Уведомления","Notifications"),tr("Фоновые задачи, SSH и история","Background tasks, SSH and history"),()->FluxNotificationSettings.show(activity));
        card(body,com.termux.R.drawable.ic_flux_nav_palette,tr("Темы терминала","Terminal themes"),tr("Цветовые схемы и оформление","Color schemes and appearance"),()->new FluxThemeStudio(activity).show());
        card(body,com.termux.R.drawable.ic_flux_nav_keyboard,tr("Редактор клавиатуры","Keyboard editor"),tr("Настройка дополнительных клавиш","Customize extra keys"),()->new FluxKeyboardEditor(activity).show());
        card(body,com.termux.R.drawable.ic_flux_nav_split,tr("Два терминала","Split screen"),tr("Разделённое рабочее пространство","Dual terminal workspace"),()->{FluxNavigationStack.exit(activity);activity.fluxShowSplitWorkspace();});
        TextView recentTitle=label(tr("Недавние подключения","Recent connections"),17,text);recentTitle.setTypeface(null,android.graphics.Typeface.BOLD);recentTitle.setPadding(0,dp(8),0,dp(12));body.addView(recentTitle);
        FluxSshProfiles recent=new FluxSshProfiles(activity);
        card(body,com.termux.R.drawable.ic_flux_nav_history,tr("История подключений","Connection history"),recent.recentSummary(),()->recent.showRecent());
        card(body,com.termux.R.drawable.ic_flux_nav_globe,tr("Официальный сайт","Official website"),"fluxshell.github.io",()->FluxWebsite.open(activity,FluxWebsite.Page.HOME));
        TextView footer=label(tr("FluxShell · На основе Termux","FluxShell · Based on Termux"),12,muted);footer.setPadding(0,dp(16),0,0);body.addView(footer);
        LinearLayout root=new LinearLayout(activity);root.setOrientation(LinearLayout.VERTICAL);root.setBackgroundColor(background);root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        android.view.View separator=new android.view.View(activity);separator.setBackgroundColor(palette.border);root.addView(separator,new LinearLayout.LayoutParams(-1,dp(1)));
        scroll.setTag("flux-home-scroll");toolsAnchor.setTag("flux-home-tools");root.addView(FluxNavigationBar.create(activity,palette,FluxNavigationStack.Page.HOME),new LinearLayout.LayoutParams(-1,-2));dialog.setContentView(root);if(!FluxNavigationStack.show(activity,dialog,FluxNavigationStack.Page.HOME))return;Window w=dialog.getWindow();if(w!=null){w.setBackgroundDrawable(new ColorDrawable(background));w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.MATCH_PARENT);w.setStatusBarColor(!dark&&android.os.Build.VERSION.SDK_INT<23?FluxDesignTokens.DARK.background:background);w.setNavigationBarColor(!dark&&android.os.Build.VERSION.SDK_INT<26?FluxDesignTokens.DARK.background:background);int flags=0;if(!dark&&android.os.Build.VERSION.SDK_INT>=23)flags|=android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;if(!dark&&android.os.Build.VERSION.SDK_INT>=26)flags|=android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;w.getDecorView().setSystemUiVisibility(flags);FluxSftpUi.safeFullscreen(w,root);}
    }
}
