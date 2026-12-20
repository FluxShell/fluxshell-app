package com.termux.app;
import android.app.Activity;
import android.app.Dialog;
import android.content.res.Configuration;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.*;
import android.view.*;
import android.widget.*;
import androidx.appcompat.widget.AppCompatButton;
import androidx.appcompat.widget.AppCompatImageButton;
import com.termux.R;
final class FluxUi {
 final Activity a;final boolean dark;final FluxDesignTokens.Palette p;
 FluxUi(Activity a){this(a,(a.getResources().getConfiguration().uiMode&Configuration.UI_MODE_NIGHT_MASK)!=Configuration.UI_MODE_NIGHT_NO);} 
 FluxUi(Activity a,boolean dark){this.a=a;this.dark=dark;p=FluxDesignTokens.palette(dark);}
 int dp(int value){return Math.round(value*a.getResources().getDisplayMetrics().density);}
 String tr(String ru,String en){return java.util.Locale.getDefault().getLanguage().equals("ru")?ru:en;}
 GradientDrawable shape(int color,int radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;}
 RippleDrawable ripple(int color){return new RippleDrawable(ColorStateList.valueOf(0x3334D9A0),shape(color,12),shape(Color.WHITE,12));}
 LinearLayout column(){LinearLayout v=new LinearLayout(a);v.setOrientation(LinearLayout.VERTICAL);return v;}
 TextView text(String value,int size,int color){TextView v=new TextView(a);v.setText(value);v.setTextSize(size);v.setTextColor(color);return v;}
 LinearLayout card(LinearLayout parent){LinearLayout c=column();c.setPadding(dp(12),dp(10),dp(12),dp(10));c.setBackground(shape(p.surface,14));LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(8);parent.addView(c,lp);return c;}
 void section(LinearLayout parent,String title){TextView v=text(title,12,p.primary);v.setTypeface(null,Typeface.BOLD);v.setPadding(0,dp(12),0,dp(6));parent.addView(v);}
 void divider(LinearLayout parent){View line=new View(a);line.setBackgroundColor(p.border);parent.addView(line,new LinearLayout.LayoutParams(-1,dp(1)));}
 AppCompatButton button(String title,boolean primary,Runnable action){AppCompatButton b=new AppCompatButton(a);b.setAllCaps(false);b.setText(title);b.setTextSize(13);b.setTextColor(primary?p.onPrimary:p.text);b.setMinHeight(dp(48));b.setMinimumHeight(dp(48));b.setBackgroundTintList(null);b.setBackground(ripple(primary?p.primary:p.elevated));b.setPadding(dp(10),dp(4),dp(10),dp(4));b.setOnClickListener(v->action.run());return b;}
 LinearLayout header(String title,Runnable back){LinearLayout row=new LinearLayout(a);row.setGravity(Gravity.CENTER_VERTICAL);row.setPadding(dp(8),dp(6),dp(12),dp(6));AppCompatImageButton arrow=new AppCompatImageButton(a);arrow.setImageResource(R.drawable.ic_flux_nav_back);arrow.setColorFilter(p.text);arrow.setBackground(ripple(p.background));arrow.setContentDescription(tr("Назад","Back"));arrow.setOnClickListener(v->back.run());row.addView(arrow,new LinearLayout.LayoutParams(dp(48),dp(48)));TextView label=text(title,20,p.text);label.setTypeface(null,Typeface.BOLD);row.addView(label,new LinearLayout.LayoutParams(0,-2,1));String helpId=FluxHelp.contextArticleId(a,title);if(helpId!=null){AppCompatImageButton help=new AppCompatImageButton(a);help.setImageResource(R.drawable.ic_flux_nav_book);help.setColorFilter(p.primary);help.setBackground(ripple(p.background));help.setContentDescription(tr("Как пользоваться","How to use"));help.setOnClickListener(v->FluxHelp.show(a,helpId));row.addView(help,new LinearLayout.LayoutParams(dp(44),dp(44)));}return row;}
 final class Screen {
 final Dialog dialog;final LinearLayout root,body,footer;final ScrollView scroll;
 Screen(String title){dialog=new FluxDialog(a);dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);root=column();root.setBackgroundColor(p.background);root.setFocusableInTouchMode(true);root.addView(header(title,dialog::dismiss));scroll=new ScrollView(a);scroll.setFillViewport(true);body=column();body.setPadding(dp(14),dp(6),dp(14),dp(16));scroll.addView(body);root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));footer=column();footer.setPadding(dp(16),dp(8),dp(16),dp(8));footer.setBackgroundColor(p.surface);footer.setVisibility(View.GONE);root.addView(footer);dialog.setContentView(root);}
 void action(String title,boolean primary,Runnable run){footer.setVisibility(View.VISIBLE);footer.setGravity(Gravity.END);footer.setPadding(dp(14),dp(6),dp(14),dp(8));footer.addView(button(title,primary,run),new LinearLayout.LayoutParams(-2,-2));}
 void show(){if(a.isFinishing()||a.isDestroyed())return;root.requestFocus();dialog.show();Window w=dialog.getWindow();if(w==null)return;w.setBackgroundDrawable(new ColorDrawable(p.background));w.setLayout(-1,-1);w.setStatusBarColor(!dark&&android.os.Build.VERSION.SDK_INT<23?FluxDesignTokens.DARK.background:p.background);w.setNavigationBarColor(!dark&&android.os.Build.VERSION.SDK_INT<26?FluxDesignTokens.DARK.background:p.background);w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE|WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);int flags=0;if(!dark&&android.os.Build.VERSION.SDK_INT>=23)flags|=View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;if(!dark&&android.os.Build.VERSION.SDK_INT>=26)flags|=View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;w.getDecorView().setSystemUiVisibility(flags);FluxSftpUi.safeFullscreen(w,root);}
 }
 Screen screen(String title){return new Screen(title);}
}
