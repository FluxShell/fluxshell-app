package com.termux.app;
import android.app.Dialog;
import android.content.res.Configuration;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.Window;
import android.widget.*;
import com.termux.terminal.TerminalSession;
import java.util.Locale;
final class FluxTerminalHub {
    private final TermuxActivity activity;private final FluxDesignTokens.Palette palette;private final Dialog dialog;private final boolean dark;private LinearLayout body;
    private FluxTerminalHub(TermuxActivity a){activity=a;dark=(a.getResources().getConfiguration().uiMode&Configuration.UI_MODE_NIGHT_MASK)!=Configuration.UI_MODE_NIGHT_NO;palette=FluxDesignTokens.palette(dark);dialog=new FluxDialog(a);}
    static void show(TermuxActivity a){if(!a.isFinishing()&&!a.isDestroyed())new FluxTerminalHub(a).open();}
    private int dp(int n){return Math.round(n*activity.getResources().getDisplayMetrics().density);}
    private String tr(String ru,String en){return Locale.getDefault().getLanguage().equals("ru")?ru:en;}
    private GradientDrawable shape(int color){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(12));return d;}
    private TextView label(String value,int size,int color){TextView v=new TextView(activity);v.setText(value);v.setTextSize(size);v.setTextColor(color);return v;}
    private int count(TermuxService service){return service==null?0:service.getTermuxSessionsSize();}
    private void button(int icon,String value,boolean primary,Runnable action){LinearLayout v=FluxCenterRow.create(activity,palette,icon,value,"",primary,action);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(8);body.addView(v,lp);}
    private void unavailable(){Toast.makeText(activity,tr("Сессия недоступна","Session unavailable"),Toast.LENGTH_SHORT).show();}
    private boolean select(TerminalSession target){TermuxService service=activity.getTermuxService();if(service==null||activity.getTermuxTerminalSessionClient()==null)return false;for(int i=0;i<count(service);i++){com.termux.shared.termux.shell.command.runner.terminal.TermuxSession entry=service.getTermuxSession(i);if(entry!=null&&entry.getTerminalSession()==target){activity.getTermuxTerminalSessionClient().setCurrentSession(target);FluxNavigationStack.exit(activity);return true;}}return false;}
    private void render(){body.removeAllViews();TermuxService service=activity.getTermuxService();int total=count(service);TextView summary=label(tr("Открытые сессии: ","Open sessions: ")+total,14,palette.muted);summary.setPadding(0,dp(8),0,dp(16));body.addView(summary);button(com.termux.R.drawable.ic_flux_nav_refresh,tr("Обновить список","Refresh sessions"),false,this::render);
        for(int i=0;i<total;i++){com.termux.shared.termux.shell.command.runner.terminal.TermuxSession entry=service.getTermuxSession(i);if(entry==null)continue;final TerminalSession session=entry.getTerminalSession();if(session==null)continue;boolean active=session==activity.getCurrentSession();String name=session.mSessionName;if(name==null||name.trim().isEmpty())name=tr("Сессия ","Session ")+(i+1);button(com.termux.R.drawable.ic_flux_nav_terminal,(active?"● ":"○ ")+name+(active?tr(" · Активная"," · Active"):""),false,()->{if(!select(session)){unavailable();render();}});}
        button(com.termux.R.drawable.ic_flux_nav_plus,tr("+ Новая сессия","+ New session"),true,()->{if(activity.getTermuxService()==null||activity.getTermuxTerminalSessionClient()==null){unavailable();return;}FluxNavigationStack.exit(activity);activity.getTermuxTerminalSessionClient().addNewSession(false,null);});
        button(com.termux.R.drawable.ic_flux_nav_split,tr("Два терминала","Split terminal"),false,()->{FluxNavigationStack.exit(activity);activity.fluxShowSplitWorkspace();});
        button(com.termux.R.drawable.ic_flux_nav_search,tr("Поиск по терминалу","Terminal search"),false,()->{if(activity.getCurrentSession()==null){unavailable();return;}FluxNavigationStack.exit(activity);FluxTerminalSearchPanel.show(activity,activity.mTerminalView);});
        button(com.termux.R.drawable.ic_flux_nav_back,tr("Вернуться в терминал","Return to terminal"),false,()->FluxNavigationStack.exit(activity));
    }
    private void open(){dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);ScrollView scroll=new ScrollView(activity);scroll.setFillViewport(true);scroll.setBackgroundColor(palette.background);body=new LinearLayout(activity);body.setOrientation(LinearLayout.VERTICAL);body.setPadding(dp(16),dp(20),dp(16),dp(20));scroll.addView(body);render();LinearLayout root=new LinearLayout(activity);root.setOrientation(LinearLayout.VERTICAL);root.setBackgroundColor(palette.background);root.addView(FluxNavigationBar.header(activity,dialog,palette,tr("Терминалы","Terminal Center")));root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));root.addView(FluxNavigationBar.create(activity,palette,FluxNavigationStack.Page.TERMINALS),new LinearLayout.LayoutParams(-1,-2));dialog.setContentView(root);if(!FluxNavigationStack.show(activity,dialog,FluxNavigationStack.Page.TERMINALS))return;Window w=dialog.getWindow();if(w!=null){w.setBackgroundDrawable(new ColorDrawable(palette.background));w.setLayout(-1,-1);w.setStatusBarColor(!dark&&android.os.Build.VERSION.SDK_INT<23?FluxDesignTokens.DARK.background:palette.background);w.setNavigationBarColor(!dark&&android.os.Build.VERSION.SDK_INT<26?FluxDesignTokens.DARK.background:palette.background);int flags=0;if(!dark&&android.os.Build.VERSION.SDK_INT>=23)flags|=android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;if(!dark&&android.os.Build.VERSION.SDK_INT>=26)flags|=android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;w.getDecorView().setSystemUiVisibility(flags);FluxSftpUi.safeFullscreen(w,root);}}
}
