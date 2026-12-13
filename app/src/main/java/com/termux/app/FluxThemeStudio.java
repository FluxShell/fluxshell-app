package com.termux.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.widget.*;
import androidx.appcompat.app.AlertDialog;
import java.util.Locale;
import java.util.Properties;

public final class FluxThemeStudio {
    private static final String[] IDS={"midnight","amoled","dracula","nord"};
    private static final String[] NAMES={"Flux Midnight","AMOLED Black","Dracula","Nord"};
    private static final String[][] COLORS={
        {"090D13","F87171","34D399","FBBF24","60A5FA","C084FC","22D3EE","CBD5E1","64748B","FCA5A5","6EE7B7","FDE68A","93C5FD","D8B4FE","67E8F9","F1F5F9","E2E8F0","090D13","34D399"},
        {"000000","EF4444","4ADE80","EAB308","38BDF8","A78BFA","2DD4BF","D4D4D4","737373","F87171","86EFAC","FDE047","7DD3FC","C4B5FD","5EEAD4","FFFFFF","E5E5E5","000000","FFFFFF"},
        {"21222C","FF5555","50FA7B","F1FA8C","BD93F9","FF79C6","8BE9FD","F8F8F2","6272A4","FF6E6E","69FF94","FFFFA5","D6ACFF","FF92DF","A4FFFF","FFFFFF","F8F8F2","282A36","F8F8F2"},
        {"3B4252","BF616A","A3BE8C","EBCB8B","81A1C1","B48EAD","88C0D0","E5E9F0","4C566A","BF616A","A3BE8C","EBCB8B","81A1C1","B48EAD","8FBCBB","ECEFF4","ECEFF4","2E3440","D8DEE9"}
    };
    private final TermuxActivity activity;
    private final SharedPreferences prefs;
    FluxThemeStudio(TermuxActivity a){activity=a;prefs=preferences(a);}
    private static SharedPreferences preferences(Context c){return c.getSharedPreferences("flux_terminal_theme",Context.MODE_PRIVATE);}
    private static int index(String id){for(int i=0;i<IDS.length;i++)if(IDS[i].equals(id))return i;return -1;}
    public static Properties resolve(Context context,Properties original){
        int selected=index(preferences(context).getString("theme",""));
        if(selected<0)return original;
        Properties result=new Properties();
        for(int i=0;i<16;i++)result.setProperty("color"+i,"#"+COLORS[selected][i]);
        result.setProperty("foreground","#"+COLORS[selected][16]);
        result.setProperty("background","#"+COLORS[selected][17]);
        result.setProperty("cursor","#"+COLORS[selected][18]);
        return result;
    }
    private String tr(String ru,String en){return Locale.getDefault().getLanguage().equals("ru")?ru:en;}
    private int dp(int n){return Math.round(n*activity.getResources().getDisplayMetrics().density);}
    private int color(int theme,int slot){return Color.parseColor("#"+COLORS[theme][slot]);}
    private GradientDrawable shape(int color,int radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;}
    private TextView label(String value,int size,int color){TextView v=new TextView(activity);v.setText(value);v.setTextSize(size);v.setTextColor(color);return v;}
    private TextView sample(String value,int color){TextView v=label(value,13,color);v.setTypeface(Typeface.MONOSPACE);return v;}
    void show(){
        if(activity.isFinishing()||activity.isDestroyed())return;
        final int[] selected={index(prefs.getString("theme",""))};
        LinearLayout body=new LinearLayout(activity);body.setOrientation(LinearLayout.VERTICAL);body.setPadding(dp(16),dp(12),dp(16),dp(12));body.setBackgroundColor(0xFF090D13);
        TextView hint=label(tr("Выберите цветовую схему терминала","Choose a terminal color scheme"),14,0xFF94A3B8);hint.setPadding(0,0,0,dp(12));body.addView(hint);
        RadioButton[] choices=new RadioButton[NAMES.length+1];
        Runnable refresh=()->{for(int i=0;i<choices.length;i++)if(choices[i]!=null)choices[i].setChecked(selected[0]==i-1);};
        RadioButton original=new RadioButton(activity);original.setText(tr("Оформление Termux","Termux appearance"));original.setTextColor(0xFFE2E8F0);original.setMinHeight(dp(48));original.setButtonTintList(android.content.res.ColorStateList.valueOf(0xFF34D399));choices[0]=original;body.addView(original);
        original.setOnClickListener(v->{selected[0]=-1;refresh.run();});
        for(int i=0;i<NAMES.length;i++){
            final int theme=i;
            LinearLayout card=new LinearLayout(activity);card.setOrientation(LinearLayout.VERTICAL);card.setPadding(dp(12),dp(6),dp(12),dp(12));card.setBackground(shape(0xFF19232F,14));
            RadioButton radio=new RadioButton(activity);radio.setText(NAMES[i]);radio.setTextColor(0xFFE2E8F0);radio.setTextSize(16);radio.setMinHeight(dp(48));radio.setButtonTintList(android.content.res.ColorStateList.valueOf(0xFF34D399));choices[i+1]=radio;card.addView(radio);
            radio.setOnClickListener(v->{selected[0]=theme;refresh.run();});
            LinearLayout preview=new LinearLayout(activity);preview.setOrientation(LinearLayout.VERTICAL);preview.setPadding(dp(12),dp(12),dp(12),dp(12));preview.setBackground(shape(color(i,17),10));
            preview.addView(sample("user@server:~$ ls",color(i,2)));preview.addView(sample("projects/  backups/",color(i,4)));preview.addView(sample("deploy.sh",color(i,3)));preview.addView(sample("user@server:~$ ▋",color(i,16)));
            for(int row=0;row<2;row++){LinearLayout palette=new LinearLayout(activity);palette.setPadding(0,dp(6),0,0);for(int col=0;col<8;col++){android.view.View swatch=new android.view.View(activity);swatch.setBackground(shape(color(i,row*8+col),4));LinearLayout.LayoutParams sp=new LinearLayout.LayoutParams(0,dp(13),1);sp.setMargins(dp(2),0,dp(2),0);palette.addView(swatch,sp);}preview.addView(palette);}
            preview.setOnClickListener(v->{selected[0]=theme;refresh.run();});card.addView(preview);
            LinearLayout.LayoutParams cp=new LinearLayout.LayoutParams(-1,-2);cp.bottomMargin=dp(12);body.addView(card,cp);
        }
        refresh.run();ScrollView scroll=new ScrollView(activity);scroll.addView(body);
        AlertDialog dialog=new AlertDialog.Builder(activity,com.termux.R.style.FluxShell_Dialog).setTitle("Theme Studio").setView(scroll).setPositiveButton(tr("Применить","Apply"),null).setNegativeButton(tr("Отмена","Cancel"),null).create();dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            SharedPreferences.Editor edit=prefs.edit();if(selected[0]<0)edit.remove("theme");else edit.putString("theme",IDS[selected[0]]);
            if(!edit.commit()){Toast.makeText(activity,tr("Ошибка сохранения","Save failed"),Toast.LENGTH_SHORT).show();return;}
            dialog.dismiss();TermuxActivity.updateTermuxActivityStyling(activity,false);
        });
    }
}
