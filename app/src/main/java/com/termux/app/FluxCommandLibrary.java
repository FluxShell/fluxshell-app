package com.termux.app;

import android.app.Dialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.ClipboardManager;
import android.content.ClipData;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.widget.*;
import androidx.appcompat.app.AlertDialog;
import com.termux.terminal.TerminalSession;
import org.json.*;
import java.util.Locale;

final class FluxCommandLibrary {
    private final TermuxActivity activity;
    private final SharedPreferences prefs;
    private JSONArray items;
    private Dialog screen;
    private LinearLayout list;
    private EditText search;
    private boolean onlyFavorites;
    private final int text=0xFFE2E8F0,muted=0xFF94A3B8,accent=0xFF34D399,bg=0xFF090D13,surface=0xFF19232F;
    FluxCommandLibrary(TermuxActivity a){activity=a;prefs=a.getSharedPreferences("flux_commands",Context.MODE_PRIVATE);}
    private String tr(String ru,String en){return Locale.getDefault().getLanguage().equals("ru")?ru:en;}
    private int dp(int n){return Math.round(n*activity.getResources().getDisplayMetrics().density);}
    private void message(String value){Toast.makeText(activity,value,Toast.LENGTH_SHORT).show();}
    private GradientDrawable shape(int color,int radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;}
    private TextView label(String value,int size,int color){TextView v=new TextView(activity);v.setText(value);v.setTextSize(size);v.setTextColor(color);return v;}
    private TextView button(String value,int color,int background,Runnable action){TextView b=label(value,13,color);b.setGravity(android.view.Gravity.CENTER);b.setMinHeight(dp(48));b.setPadding(dp(6),dp(6),dp(6),dp(6));b.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x2634D399),shape(background,10),shape(Color.WHITE,10)));b.setFocusable(true);b.setOnClickListener(v->action.run());return b;}
    private JSONObject item(String name,String command)throws JSONException{return new JSONObject().put("name",name).put("command",command);}
    private JSONArray load()throws JSONException{String raw=prefs.getString("items",null);if(raw!=null)return new JSONArray(raw);return new JSONArray().put(item(tr("Свободное место","Disk space"),"df -h")).put(item(tr("Контейнеры Docker","Docker containers"),"docker ps")).put(item(tr("Нагрузка сервера","Server load"),"uptime")).put(item(tr("Использование памяти","Memory usage"),"free -h"));}
    private boolean save(JSONArray updated){if(!prefs.edit().putString("items",updated.toString()).commit()){message(tr("Ошибка сохранения","Save failed"));return false;}items=updated;render();return true;}
    private boolean safeLine(String value){if(value.isEmpty()||value.length()>16384)return false;for(int i=0;i<value.length();i++){char c=value.charAt(i);if(Character.isISOControl(c)||c==0x2028||c==0x2029)return false;}return true;}
    private void addAction(LinearLayout row,TextView button){LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,-2,1);lp.setMargins(dp(2),dp(2),dp(2),dp(2));row.addView(button,lp);}
    private void copy(String command){ClipboardManager clipboard=(ClipboardManager)activity.getSystemService(Context.CLIPBOARD_SERVICE);if(clipboard==null)return;clipboard.setPrimaryClip(ClipData.newPlainText("FluxShell command",command));message(tr("Команда скопирована","Command copied"));}
    private void insert(String command){
        if(!safeLine(command)){message(tr("Команда содержит недопустимые символы","Invalid command characters"));return;}
        TerminalSession session=activity.getCurrentSession();
        if(session==null||!session.isRunning()||session.getEmulator()==null){message(tr("Нет активной сессии","No active session"));return;}
        String name=session.mSessionName==null?tr("Терминал","Terminal"):session.mSessionName;
        new AlertDialog.Builder(activity,com.termux.R.style.FluxShell_Dialog).setTitle(tr("Вставить команду?","Insert command?")).setMessage(name+"\n\n"+command+"\n\n"+tr("Убедитесь, что терминал находится в командной строке. Enter автоматически не отправляется.","Ensure the terminal is at a shell prompt. Enter is not sent automatically.")).setPositiveButton(tr("Вставить","Insert"),(d,w)->{if(activity.getCurrentSession()!=session||!session.isRunning()||session.getEmulator()==null){message(tr("Сессия изменилась","Session changed"));return;}screen.dismiss();session.getEmulator().paste(command);}).setNegativeButton(tr("Отмена","Cancel"),null).show();
    }
    private void edit(int index){
        JSONObject current=index<0?null:items.optJSONObject(index);if(index>=0&&current==null)return;
        LinearLayout form=new LinearLayout(activity);form.setOrientation(LinearLayout.VERTICAL);form.setPadding(dp(18),dp(8),dp(18),dp(8));
        EditText name=new EditText(activity);name.setSingleLine(true);name.setHint(tr("Название команды","Command name"));name.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(80)});if(current!=null)name.setText(current.optString("name"));form.addView(name);
        EditText category=new EditText(activity);category.setSingleLine(true);category.setHint(tr("Категория (необязательно)","Category (optional)"));category.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(60)});if(current!=null)category.setText(current.optString("category"));form.addView(category);
        EditText command=new EditText(activity);command.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS|android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);command.setTypeface(android.graphics.Typeface.MONOSPACE);command.setMinLines(3);command.setMaxLines(5);command.setHint(tr("Команда одной строкой","Single-line command"));command.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(16384)});if(current!=null)command.setText(current.optString("command"));form.addView(command);
        TextView warning=label(tr("Не сохраняйте пароли, токены и секретные ключи.","Do not save passwords, tokens or private keys."),12,muted);form.addView(warning);
        ScrollView scroll=new ScrollView(activity);scroll.addView(form);
        AlertDialog dialog=new AlertDialog.Builder(activity,com.termux.R.style.FluxShell_Dialog).setTitle(index<0?tr("Новая команда","New command"):tr("Редактирование","Edit command")).setView(scroll).setPositiveButton(tr("Сохранить","Save"),null).setNegativeButton(tr("Отмена","Cancel"),null).create();dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{String n=name.getText().toString().trim(),c=command.getText().toString();String group=category.getText().toString().trim();if(!safeLine(n)||(!group.isEmpty()&&!safeLine(group))||!safeLine(c)||c.trim().isEmpty()){message(tr("Введите название и команду одной строкой","Enter a name and a single-line command"));return;}try{JSONArray updated=new JSONArray(items.toString());if(index<0){if(updated.length()>=250){message(tr("Лимит: 250 команд","Limit: 250 commands"));return;}updated.put(item(n,c).put("category",group).put("favorite",false));}else updated.put(index,new JSONObject(current.toString()).put("name",n).put("command",c).put("category",group));if(save(updated))dialog.dismiss();}catch(JSONException e){message(tr("Ошибка сохранения","Save failed"));}});
    }
    private void toggleFavorite(int index){try{JSONArray updated=new JSONArray(items.toString());JSONObject selected=updated.getJSONObject(index);selected.put("favorite",!selected.optBoolean("favorite"));save(updated);}catch(JSONException e){message(tr("Ошибка сохранения","Save failed"));}}
    private void remove(int index){new AlertDialog.Builder(activity,com.termux.R.style.FluxShell_Dialog).setMessage(tr("Удалить сохранённую команду?","Delete saved command?")).setPositiveButton(tr("Удалить","Delete"),(d,w)->{try{JSONArray updated=new JSONArray(items.toString());updated.remove(index);save(updated);}catch(JSONException e){message(tr("Ошибка удаления","Delete failed"));}}).setNegativeButton(tr("Отмена","Cancel"),null).show();}
    private void render(){
        list.removeAllViews();String query=search.getText().toString().trim().toLowerCase(Locale.ROOT);int visible=0;
        java.util.ArrayList<Integer> order=new java.util.ArrayList<>();for(int pass=0;pass<2;pass++)for(int j=0;j<items.length();j++){JSONObject entry=items.optJSONObject(j);if(entry!=null&&entry.optBoolean("favorite")== (pass==0))order.add(j);}
        for(int i:order){final int index=i;JSONObject p=items.optJSONObject(i);if(p==null)continue;String name=p.optString("name"),command=p.optString("command"),category=p.optString("category");boolean favorite=p.optBoolean("favorite");if(onlyFavorites&&!favorite)continue;if(!(name+" "+category+" "+command).toLowerCase(Locale.ROOT).contains(query))continue;visible++;
            LinearLayout card=new LinearLayout(activity);card.setOrientation(LinearLayout.VERTICAL);card.setPadding(dp(12),dp(12),dp(12),dp(8));card.setBackground(shape(surface,14));LinearLayout heading=new LinearLayout(activity);heading.setGravity(android.view.Gravity.CENTER_VERTICAL);TextView title=label(name,16,text);title.setTypeface(null,1);heading.addView(title,new LinearLayout.LayoutParams(0,-2,1));TextView star=button(favorite?"★":"☆",favorite?0xFFFBBF24:muted,0xFF263241,()->toggleFavorite(index));star.setContentDescription(favorite?tr("Убрать из избранного","Remove favorite"):tr("В избранное","Add favorite"));star.setTextSize(22);heading.addView(star,new LinearLayout.LayoutParams(dp(48),dp(48)));card.addView(heading);if(!category.isEmpty()){TextView group=label(category,12,accent);card.addView(group);}
            TextView preview=label(command,13,accent);preview.setTypeface(android.graphics.Typeface.MONOSPACE);preview.setMaxLines(4);preview.setEllipsize(android.text.TextUtils.TruncateAt.END);preview.setPadding(dp(10),dp(10),dp(10),dp(10));preview.setBackground(shape(bg,8));LinearLayout.LayoutParams pp=new LinearLayout.LayoutParams(-1,-2);pp.topMargin=dp(10);card.addView(preview,pp);
            LinearLayout controls=new LinearLayout(activity);addAction(controls,button(tr("Вставить","Insert"),accent,0xFF14533E,()->insert(command)));addAction(controls,button(tr("Копия","Copy"),text,0xFF263241,()->copy(command)));addAction(controls,button(tr("Править","Edit"),text,0xFF263241,()->edit(index)));addAction(controls,button("⋮",muted,0xFF263241,()->new AlertDialog.Builder(activity,com.termux.R.style.FluxShell_Dialog).setTitle(name).setItems(new String[]{tr("Удалить","Delete")},(d,w)->remove(index)).show()));card.addView(controls);
            LinearLayout.LayoutParams cp=new LinearLayout.LayoutParams(-1,-2);cp.bottomMargin=dp(12);list.addView(card,cp);
        }
        if(visible==0){TextView empty=label(query.isEmpty()?tr("Добавьте первую команду","Add your first command"):tr("Команды не найдены","No commands found"),15,muted);empty.setGravity(android.view.Gravity.CENTER);empty.setPadding(0,dp(28),0,dp(28));list.addView(empty);}
    }
    void show(){
        if(activity.isFinishing()||activity.isDestroyed())return;try{items=load();}catch(JSONException e){message(tr("Не удалось прочитать библиотеку","Cannot read command library"));return;}
        screen=new Dialog(activity);screen.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);LinearLayout body=new LinearLayout(activity);body.setOrientation(LinearLayout.VERTICAL);body.setPadding(dp(14),dp(12),dp(14),dp(12));body.setBackgroundColor(bg);
        LinearLayout header=new LinearLayout(activity);header.setGravity(android.view.Gravity.CENTER_VERTICAL);header.addView(button("←",text,surface,screen::dismiss),new LinearLayout.LayoutParams(dp(48),dp(48)));TextView title=label(tr("Мои команды","My commands"),22,text);title.setTypeface(null,1);title.setPadding(dp(10),0,0,0);header.addView(title,new LinearLayout.LayoutParams(0,-2,1));TextView create=button("+",accent,0xFF14533E,()->edit(-1));create.setContentDescription(tr("Добавить команду","Add command"));header.addView(create,new LinearLayout.LayoutParams(dp(48),dp(48)));body.addView(header);
        search=new EditText(activity);search.setSingleLine(true);search.setHint(tr("Поиск команд","Search commands"));search.setTextColor(text);search.setHintTextColor(muted);search.setPadding(dp(12),0,dp(12),0);search.setBackground(shape(surface,10));LinearLayout.LayoutParams sp=new LinearLayout.LayoutParams(-1,dp(48));sp.setMargins(0,dp(12),0,dp(12));body.addView(search,sp);
        CheckBox favorites=new CheckBox(activity);favorites.setText(tr("Только избранные","Favorites only"));favorites.setTextColor(text);favorites.setButtonTintList(android.content.res.ColorStateList.valueOf(accent));favorites.setChecked(onlyFavorites);favorites.setMinHeight(dp(48));body.addView(favorites);favorites.setOnCheckedChangeListener((b,checked)->{onlyFavorites=checked;render();});
        ScrollView scroll=new ScrollView(activity);list=new LinearLayout(activity);list.setOrientation(LinearLayout.VERTICAL);scroll.addView(list);body.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));search.addTextChangedListener(new android.text.TextWatcher(){public void beforeTextChanged(CharSequence s,int start,int count,int after){}public void onTextChanged(CharSequence s,int start,int before,int count){render();}public void afterTextChanged(android.text.Editable e){}});
        body.setFocusableInTouchMode(true);body.requestFocus();screen.setContentView(body);render();screen.show();android.view.Window w=screen.getWindow();if(w!=null){w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(bg));w.setLayout(-1,-1);w.setStatusBarColor(bg);w.setNavigationBarColor(bg);w.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN|android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);}
    }
}
