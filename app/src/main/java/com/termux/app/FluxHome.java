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
    private final int background=Color.rgb(9,13,19), surface=Color.rgb(25,35,47), accent=Color.rgb(52,211,153), text=Color.rgb(226,232,240), muted=Color.rgb(148,163,184);
    FluxHome(TermuxActivity a){activity=a;}
    private int dp(int n){return Math.round(n*activity.getResources().getDisplayMetrics().density);}
    private String tr(String ru,String en){return Locale.getDefault().getLanguage().equals("ru")?ru:en;}
    private TextView label(String value,int size,int color){TextView v=new TextView(activity);v.setText(value);v.setTextSize(size);v.setTextColor(color);return v;}
    private GradientDrawable shape(int color,int radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;}
    private LinearLayout pair(LinearLayout parent){if(activity.getResources().getConfiguration().screenWidthDp<360)return parent;LinearLayout row=new LinearLayout(activity);row.setOrientation(LinearLayout.HORIZONTAL);parent.addView(row,new LinearLayout.LayoutParams(-1,-2));return row;}
    private void card(LinearLayout parent,int icon,String title,String subtitle,Runnable action){
        boolean tile=parent.getOrientation()==LinearLayout.HORIZONTAL;
        LinearLayout c=new LinearLayout(activity);c.setOrientation(LinearLayout.VERTICAL);c.setPadding(dp(16),dp(15),dp(16),dp(15));c.setMinimumHeight(dp(tile?108:84));
        c.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x2634D399),shape(surface,16),shape(Color.WHITE,16)));
        ImageView image=new ImageView(activity);image.setImageResource(icon);image.setColorFilter(accent);image.setImportantForAccessibility(android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO);c.addView(image,new LinearLayout.LayoutParams(dp(26),dp(26)));
        TextView heading=label(title,16,text);heading.setTypeface(null,1);heading.setPadding(0,dp(9),0,0);c.addView(heading);TextView desc=label(subtitle,12,muted);desc.setPadding(0,dp(4),0,0);c.addView(desc);
        LinearLayout.LayoutParams lp=tile?new LinearLayout.LayoutParams(0,-2,1):new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(12);if(tile){lp.leftMargin=dp(parent.getChildCount()==0?0:5);lp.rightMargin=dp(parent.getChildCount()==0?5:0);}parent.addView(c,lp);c.setFocusable(true);c.setClickable(true);c.setOnClickListener(v->{dialog.dismiss();action.run();});
    }
    void show(){
        dialog=new Dialog(activity);dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        ScrollView scroll=new ScrollView(activity);scroll.setFillViewport(true);scroll.setBackgroundColor(background);
        LinearLayout body=new LinearLayout(activity);body.setOrientation(LinearLayout.VERTICAL);body.setPadding(dp(20),dp(24),dp(20),dp(24));scroll.addView(body);
        LinearLayout header=new LinearLayout(activity);header.setGravity(android.view.Gravity.CENTER_VERTICAL);header.setOrientation(LinearLayout.HORIZONTAL);
        TextView brand=label("FluxShell",30,text);brand.setTypeface(null,1);android.text.SpannableString logo=new android.text.SpannableString("FluxShell");logo.setSpan(new android.text.style.ForegroundColorSpan(accent),4,9,0);brand.setText(logo);header.addView(brand,new LinearLayout.LayoutParams(0,-2,1));
        ImageButton settings=new ImageButton(activity);settings.setImageResource(com.termux.R.drawable.ic_flux_ui_settings);settings.setColorFilter(muted);settings.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x2634D399),null,shape(Color.WHITE,12)));settings.setContentDescription(tr("Настройки","Settings"));header.addView(settings,new LinearLayout.LayoutParams(dp(48),dp(48)));settings.setOnClickListener(v->{dialog.dismiss();FluxSettingsCenter.show(activity);});body.addView(header);
        TextView subtitle=label(tr("Рабочее пространство","Workspace"),14,muted);subtitle.setPadding(0,0,0,dp(22));body.addView(subtitle);
        TermuxService service=activity.getTermuxService();boolean guard=service!=null&&service.isConnectionGuardEnabled();
        LinearLayout shield=new LinearLayout(activity);shield.setOrientation(LinearLayout.HORIZONTAL);shield.setGravity(android.view.Gravity.CENTER_VERTICAL);shield.setPadding(dp(16),dp(14),dp(16),dp(14));shield.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x2634D399),shape(guard?0xFF142B24:surface,16),shape(Color.WHITE,16)));
        ImageView guardIcon=new ImageView(activity);guardIcon.setImageResource(com.termux.R.drawable.ic_flux_guard);guardIcon.setColorFilter(guard?accent:muted);shield.addView(guardIcon,new LinearLayout.LayoutParams(dp(32),dp(32)));
        LinearLayout info=new LinearLayout(activity);info.setOrientation(LinearLayout.VERTICAL);info.setPadding(dp(14),0,dp(8),0);TextView guardTitle=label("Connection Guard",16,text);guardTitle.setTypeface(null,1);info.addView(guardTitle);info.addView(label(service==null?tr("Недоступно","Unavailable"):guard?tr("Защита включена","Protection enabled"):tr("Защита выключена","Protection disabled"),12,guard?accent:muted));shield.addView(info,new LinearLayout.LayoutParams(0,-2,1));
        TextView toggle=label(guard?"ON":"OFF",13,guard?accent:muted);toggle.setTypeface(null,1);shield.addView(toggle);shield.setFocusable(service!=null);shield.setContentDescription(tr("Переключить Connection Guard","Toggle Connection Guard"));shield.setEnabled(service!=null);shield.setOnClickListener(v->{android.view.View button=activity.findViewById(com.termux.R.id.flux_guard);if(button!=null&&button.isEnabled()){dialog.dismiss();button.performClick();}});
        LinearLayout.LayoutParams shieldParams=new LinearLayout.LayoutParams(-1,-2);shieldParams.bottomMargin=dp(18);body.addView(shield,shieldParams);
        LinearLayout row0=pair(body);
        card(row0,com.termux.R.drawable.ic_flux_ui_terminal,tr("Терминал","Terminal"),tr("Текущая сессия","Current session"),()->{});
        card(row0,com.termux.R.drawable.ic_flux_ui_plus,tr("Новая сессия","New session"),tr("Локальный терминал","Local terminal"),()->{if(activity.getTermuxService()!=null&&activity.getTermuxTerminalSessionClient()!=null)activity.getTermuxTerminalSessionClient().addNewSession(false,null);else Toast.makeText(activity,tr("Терминал ещё не готов","Terminal is not ready"),Toast.LENGTH_SHORT).show();});
        LinearLayout row1=pair(body);
        card(row1,com.termux.R.drawable.ic_flux_ui_server,tr("SSH-серверы","SSH servers"),tr("Подключения","Connections"),()->new FluxSshProfiles(activity).show());
        card(row1,com.termux.R.drawable.ic_flux_ui_key,tr("SSH-ключи","SSH keys"),tr("Управление ключами","Manage keys"),()->new FluxSshKeys(activity).show());
        LinearLayout row2=pair(body);
        card(row2,com.termux.R.drawable.ic_flux_ui_folder,tr("Файлы","Files"),tr("Файловый менеджер","File manager"),()->new FluxFiles(activity).show());
        card(row2,com.termux.R.drawable.ic_flux_ui_transfer,"SFTP",tr("Передача файлов","File transfer"),()->new FluxSshProfiles(activity).showSftp());
        TextView workspaceTitle=label(tr("Управление инфраструктурой","Infrastructure management"),17,text);workspaceTitle.setTypeface(null,1);workspaceTitle.setPadding(0,dp(8),0,dp(12));body.addView(workspaceTitle);
        LinearLayout row3=pair(body);
        card(row3,com.termux.R.drawable.ic_flux_ui_server,tr("Мониторинг","Monitoring"),tr("CPU, RAM и диск","CPU, RAM and disk"),()->new FluxSshProfiles(activity).showWorkspace(0));
        card(row3,com.termux.R.drawable.ic_flux_ui_server,tr("Контейнеры","Containers"),"Docker / Podman",()->new FluxSshProfiles(activity).showWorkspace(1));
        LinearLayout row4=pair(body);
        card(row4,com.termux.R.drawable.ic_flux_ui_terminal,tr("Tmux-сессии","Tmux sessions"),tr("Сессии, окна и панели","Sessions, windows and panes"),()->new FluxSshProfiles(activity).showWorkspace(3));
        card(row4,com.termux.R.drawable.ic_flux_ui_folder,tr("Редактор кода","Code editor"),tr("Удалённые файлы","Remote files"),()->new FluxSshProfiles(activity).showWorkspace(-1));
        card(body,com.termux.R.drawable.ic_flux_ui_folder,tr("Менеджер пакетов","Package manager"),tr("Программы и установленные пакеты","Programs and installed packages"),()->new FluxPackageManager(activity).show());
        card(body,com.termux.R.drawable.ic_flux_ui_terminal,tr("Мои команды","My commands"),tr("Библиотека сохранённых команд","Saved command library"),()->new FluxCommandLibrary(activity).show());
        card(body,com.termux.R.drawable.ic_flux_ui_settings,tr("Уведомления","Notifications"),tr("Фоновые задачи, SSH и история","Background tasks, SSH and history"),()->FluxNotificationSettings.show(activity));
        card(body,com.termux.R.drawable.ic_flux_ui_settings,tr("Темы терминала","Terminal themes"),tr("Цветовые схемы и оформление","Color schemes and appearance"),()->new FluxThemeStudio(activity).show());
        card(body,com.termux.R.drawable.ic_flux_ui_keyboard,tr("Редактор клавиатуры","Keyboard editor"),tr("Настройка дополнительных клавиш","Customize extra keys"),()->new FluxKeyboardEditor(activity).show());
        card(body,com.termux.R.drawable.ic_flux_ui_keyboard,tr("Два терминала","Split screen"),tr("Разделённое рабочее пространство","Dual terminal workspace"),activity::fluxShowSplitWorkspace);
        TextView recentTitle=label(tr("Недавние подключения","Recent connections"),17,text);recentTitle.setTypeface(null,1);recentTitle.setPadding(0,dp(8),0,dp(12));body.addView(recentTitle);
        FluxSshProfiles recent=new FluxSshProfiles(activity);
        card(body,com.termux.R.drawable.ic_flux_ui_server,tr("История подключений","Connection history"),recent.recentSummary(),()->recent.showRecent());
        card(body,android.R.drawable.ic_menu_info_details,tr("Официальный сайт","Official website"),"fluxshell.github.io",()->FluxWebsite.open(activity,FluxWebsite.Page.HOME));
        TextView footer=label(tr("FluxShell · На основе Termux","FluxShell · Based on Termux"),12,muted);footer.setPadding(0,dp(16),0,0);body.addView(footer);
        dialog.setContentView(scroll);dialog.show();Window w=dialog.getWindow();if(w!=null){w.setBackgroundDrawable(new ColorDrawable(background));w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.MATCH_PARENT);w.setStatusBarColor(background);w.setNavigationBarColor(background);w.getDecorView().setSystemUiVisibility(0);}
    }
}
