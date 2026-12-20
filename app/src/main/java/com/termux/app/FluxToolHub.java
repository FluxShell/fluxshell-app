package com.termux.app;
import android.app.Dialog;
import android.content.res.Configuration;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.*;
import android.view.Gravity;
import android.view.Window;
import android.widget.*;
import java.util.Locale;
final class FluxToolHub {
    private final TermuxActivity activity;private final Dialog dialog;private final FluxDesignTokens.Palette p;private final boolean dark;private final LinearLayout body;private final ScrollView scroll;private final String title;private final FluxNavigationStack.Page page;
    FluxToolHub(TermuxActivity a,FluxNavigationStack.Page page,String title,String subtitle){activity=a;this.page=page;this.title=title;dark=(a.getResources().getConfiguration().uiMode&Configuration.UI_MODE_NIGHT_MASK)!=Configuration.UI_MODE_NIGHT_NO;p=FluxDesignTokens.palette(dark);dialog=new FluxDialog(a);dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);scroll=new ScrollView(a);scroll.setFillViewport(true);scroll.setBackgroundColor(p.background);body=new LinearLayout(a);body.setOrientation(LinearLayout.VERTICAL);body.setPadding(dp(16),dp(20),dp(16),dp(20));scroll.addView(body);TextView desc=label(subtitle,14,p.muted);desc.setPadding(0,dp(8),0,dp(20));body.addView(desc);}
    static String tr(String ru,String en){return Locale.getDefault().getLanguage().equals("ru")?ru:en;}
    private int dp(int n){return Math.round(n*activity.getResources().getDisplayMetrics().density);}
    private TextView label(String value,int size,int color){TextView v=new TextView(activity);v.setText(value);v.setTextSize(size);v.setTextColor(color);return v;}
    private GradientDrawable shape(int color){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(FluxDesignTokens.RADIUS_MD));return d;}
    void section(String title){TextView v=label(title,16,p.text);v.setTypeface(null,android.graphics.Typeface.BOLD);v.setPadding(0,dp(12),0,dp(10));body.addView(v);}
    void action(int icon,String title,String subtitle,boolean primary,Runnable route){action(icon,title,subtitle,primary,false,route);} void link(int icon,String title,String subtitle,boolean primary,Runnable route){action(icon,title,subtitle,primary,true,route);} private void action(int icon,String title,String subtitle,boolean primary,boolean nested,Runnable route){LinearLayout v=FluxCenterRow.create(activity,p,icon,title,subtitle,primary,()->{if(!activity.isFinishing()&&!activity.isDestroyed())route.run();});LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(8);body.addView(v,lp);}
    void open(){if(activity.isFinishing()||activity.isDestroyed())return;LinearLayout root=new LinearLayout(activity);root.setOrientation(LinearLayout.VERTICAL);root.setBackgroundColor(p.background);root.addView(FluxNavigationBar.header(activity,dialog,p,title));root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));root.addView(FluxNavigationBar.create(activity,p,page),new LinearLayout.LayoutParams(-1,-2));dialog.setContentView(root);if(!FluxNavigationStack.show(activity,dialog,page))return;Window w=dialog.getWindow();if(w!=null){w.setBackgroundDrawable(new ColorDrawable(p.background));w.setLayout(-1,-1);w.setStatusBarColor(!dark&&android.os.Build.VERSION.SDK_INT<23?FluxDesignTokens.DARK.background:p.background);w.setNavigationBarColor(!dark&&android.os.Build.VERSION.SDK_INT<26?FluxDesignTokens.DARK.background:p.background);int flags=0;if(!dark&&android.os.Build.VERSION.SDK_INT>=23)flags|=android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;if(!dark&&android.os.Build.VERSION.SDK_INT>=26)flags|=android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;w.getDecorView().setSystemUiVisibility(flags);FluxSftpUi.safeFullscreen(w,root);}}
}
