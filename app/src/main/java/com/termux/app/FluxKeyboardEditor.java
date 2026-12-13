package com.termux.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.widget.*;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import androidx.appcompat.app.AlertDialog;
import org.json.JSONArray;
import java.util.Arrays;
import java.util.Locale;

final class FluxKeyboardEditor {
    private static final String[] STANDARD={"ESC","TAB","CTRL","ALT","HOME","UP","END","/","-","|","~","LEFT","DOWN","RIGHT"};
    private static final String[] SSH={"ESC","TAB","CTRL","ALT","PGUP","UP","PGDN","/","-","|","~","LEFT","DOWN","RIGHT"};
    private static final String[] DEV={"ESC","TAB","CTRL","ALT","{","}","=","/","-","|",";","LEFT","DOWN","RIGHT"};
    private static final String[] OPTIONS={"ESC","TAB","CTRL","ALT","SHIFT","FN","HOME","END","PGUP","PGDN","ENTER","BKSP","UP","DOWN","LEFT","RIGHT","/","-","|","~","_","=",";","*","{","}","[","]","(",")","KEYBOARD","PASTE","SCROLL"};
    private final TermuxActivity activity;
    private final SharedPreferences prefs;
    private final TextView[] buttons=new TextView[14];
    private String[] keys=STANDARD.clone();
    FluxKeyboardEditor(TermuxActivity a){activity=a;prefs=a.getSharedPreferences("flux_keyboard",Context.MODE_PRIVATE);}
    private String tr(String ru,String en){return Locale.getDefault().getLanguage().equals("ru")?ru:en;}
    private int dp(int n){return Math.round(n*activity.getResources().getDisplayMetrics().density);}
    private String display(String k){switch(k){case "UP":return "↑";case "DOWN":return "↓";case "LEFT":return "←";case "RIGHT":return "→";case "KEYBOARD":return "KB";default:return k;}}
    private GradientDrawable shape(int color){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(10));return d;}
    private TextView button(String text,Runnable action){TextView v=new TextView(activity);v.setText(text);v.setTextSize(12);v.setTextColor(0xFFE2E8F0);v.setGravity(android.view.Gravity.CENTER);v.setMinHeight(dp(48));v.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x2634D399),shape(0xFF263241),shape(Color.WHITE)));v.setFocusable(true);v.setOnClickListener(w->action.run());return v;}
    private void refresh(){for(int i=0;i<14;i++){if(buttons[i]!=null){buttons[i].setText(display(keys[i]));buttons[i].setContentDescription(tr("Заменить клавишу ","Replace key ")+keys[i]);}}}
    private void preset(String[] value){keys=value.clone();refresh();}
    private void pick(int index){String[] labels=new String[OPTIONS.length];for(int i=0;i<OPTIONS.length;i++)labels[i]=display(OPTIONS[i]);new AlertDialog.Builder(activity,com.termux.R.style.FluxShell_Dialog).setTitle(tr("Выберите клавишу","Choose key")).setItems(labels,(d,w)->{keys[index]=OPTIONS[w];refresh();}).setNegativeButton(tr("Отмена","Cancel"),null).show();}
    private void load(){String raw=prefs.getString("layout",null);if(raw==null)return;try{JSONArray matrix=new JSONArray(raw);if(matrix.length()!=2)return;String[] candidate=new String[14];for(int row=0;row<2;row++){JSONArray arr=matrix.getJSONArray(row);if(arr.length()!=7)return;for(int col=0;col<7;col++){String key=arr.getString(col);if(!Arrays.asList(OPTIONS).contains(key))return;candidate[row*7+col]=key;}}keys=candidate;}catch(Exception ignored){}}
    private String encode(){JSONArray matrix=new JSONArray();for(int row=0;row<2;row++){JSONArray arr=new JSONArray();for(int col=0;col<7;col++)arr.put(keys[row*7+col]);matrix.put(arr);}return matrix.toString();}
    private void add(LinearLayout row,TextView view){LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,-2,1);lp.setMargins(dp(2),dp(3),dp(2),dp(3));row.addView(view,lp);}
    private void message(String text){Toast.makeText(activity,text,Toast.LENGTH_SHORT).show();}
    void show(){
        if(activity.isFinishing()||activity.isDestroyed())return;load();
        LinearLayout body=new LinearLayout(activity);body.setOrientation(LinearLayout.VERTICAL);body.setPadding(dp(12),dp(12),dp(12),dp(12));body.setBackgroundColor(0xFF090D13);
        TextView hint=new TextView(activity);hint.setText(prefs.contains("layout")?tr("Редактирование сохранённой раскладки","Editing saved layout"):tr("Выберите шаблон или настройте клавиши. Исходная раскладка Termux сохранится.","Choose a preset or edit keys. Your Termux configuration stays unchanged."));hint.setTextColor(0xFF94A3B8);hint.setPadding(0,0,0,dp(12));body.addView(hint);
        LinearLayout presets=new LinearLayout(activity);add(presets,button(tr("Стандарт","Standard"),()->preset(STANDARD)));add(presets,button("SSH",()->preset(SSH)));add(presets,button(tr("Код","Code"),()->preset(DEV)));body.addView(presets);
        for(int row=0;row<2;row++){LinearLayout line=new LinearLayout(activity);for(int col=0;col<7;col++){final int index=row*7+col;buttons[index]=button("",()->pick(index));add(line,buttons[index]);}body.addView(line);}refresh();
        TextView visibility=button("",()->{});Runnable updateVisibility=()->visibility.setText(activity.getPreferences().shouldShowTerminalToolbar()?tr("Скрыть дополнительные клавиши","Hide extra keys"):tr("Показать дополнительные клавиши","Show extra keys"));updateVisibility.run();visibility.setOnClickListener(v->{activity.toggleTerminalToolbar();updateVisibility.run();});LinearLayout.LayoutParams vp=new LinearLayout.LayoutParams(-1,-2);vp.topMargin=dp(12);body.addView(visibility,vp);
        ScrollView scroll=new ScrollView(activity);scroll.addView(body);
        AlertDialog dialog=new AlertDialog.Builder(activity,com.termux.R.style.FluxShell_Dialog).setTitle(tr("Редактор клавиатуры","Keyboard editor")).setView(scroll).setPositiveButton(tr("Сохранить","Save"),null).setNeutralButton(tr("Сброс","Reset"),null).setNegativeButton(tr("Отмена","Cancel"),null).create();dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{if(!prefs.edit().putString("layout",encode()).commit()){message(tr("Ошибка сохранения","Save failed"));return;}activity.fluxReloadKeyboard();if(!activity.getPreferences().shouldShowTerminalToolbar())activity.toggleTerminalToolbar();dialog.dismiss();});
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v->new AlertDialog.Builder(activity,com.termux.R.style.FluxShell_Dialog).setMessage(tr("Вернуть исходную раскладку Termux?","Restore original Termux layout?")).setPositiveButton(tr("Вернуть","Restore"),(d,w)->{if(prefs.edit().remove("layout").commit()){activity.fluxReloadKeyboard();dialog.dismiss();}else message(tr("Ошибка сохранения","Save failed"));}).setNegativeButton(tr("Отмена","Cancel"),null).show());
    }
}
