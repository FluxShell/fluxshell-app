package com.termux.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.widget.*;
import androidx.appcompat.app.AlertDialog;
import org.json.*;
import java.io.File;

final class FluxSshProfiles {
    private final TermuxActivity activity;
    private final SharedPreferences prefs;
    FluxSshProfiles(TermuxActivity activity) {
        this.activity = activity;
        prefs = activity.getSharedPreferences("flux_ssh_profiles", Context.MODE_PRIVATE);
    }
    private void message(String text) { Toast.makeText(activity, text, Toast.LENGTH_LONG).show(); }
    private String tr(String ru,String en){return java.util.Locale.getDefault().getLanguage().equals("ru")?ru:en;}
    private int dp(int value){return Math.round(value*activity.getResources().getDisplayMetrics().density);}
    private android.graphics.drawable.GradientDrawable surface(int color,int radius){
        android.graphics.drawable.GradientDrawable d=new android.graphics.drawable.GradientDrawable();
        d.setColor(color);d.setCornerRadius(dp(radius));return d;
    }
    private TextView screenText(String value,int size,int color){
        TextView v=new TextView(activity);v.setText(value);v.setTextSize(size);v.setTextColor(color);return v;
    }
    private TextView screenButton(String title,int color,int background,Runnable action){
        TextView b=screenText(title,14,color);b.setGravity(android.view.Gravity.CENTER);b.setMinHeight(dp(48));b.setPadding(dp(10),dp(8),dp(10),dp(8));b.setFocusable(true);b.setClickable(true);
        b.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x2634D399),surface(background,10),surface(0xFFFFFFFF,10)));
        b.setOnClickListener(v->action.run());return b;
    }
    void show() {
        if(activity.isFinishing()||activity.isDestroyed())return;
        try{
            JSONArray profiles=new JSONArray(prefs.getString("profiles","[]"));
            android.app.Dialog screen=new android.app.Dialog(activity);
            screen.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
            LinearLayout body=new LinearLayout(activity);body.setOrientation(LinearLayout.VERTICAL);body.setPadding(dp(16),dp(12),dp(16),dp(12));body.setBackgroundColor(0xFF090D13);
            LinearLayout header=new LinearLayout(activity);header.setGravity(android.view.Gravity.CENTER_VERTICAL);
            header.addView(screenButton("←",0xFFE2E8F0,0xFF19232F,screen::dismiss),new LinearLayout.LayoutParams(dp(48),dp(48)));
            TextView title=screenText(tr("SSH-серверы","SSH servers"),23,0xFFE2E8F0);title.setTypeface(null,1);title.setPadding(dp(12),0,0,0);header.addView(title,new LinearLayout.LayoutParams(0,-2,1f));
            header.addView(screenButton("+",0xFF34D399,0xFF14533E,()->{screen.dismiss();edit(profiles,-1);}),new LinearLayout.LayoutParams(dp(48),dp(48)));
            body.addView(header,new LinearLayout.LayoutParams(-1,-2));
            EditText search=new EditText(activity);search.setSingleLine(true);search.setHint(tr("Название, адрес, пользователь","Name, address, username"));search.setTextColor(0xFFE2E8F0);search.setHintTextColor(0xFF94A3B8);search.setPadding(dp(14),dp(10),dp(14),dp(10));search.setBackground(surface(0xFF19232F,12));
            LinearLayout.LayoutParams searchParams=new LinearLayout.LayoutParams(-1,dp(48));searchParams.topMargin=dp(16);searchParams.bottomMargin=dp(12);body.addView(search,searchParams);
            final boolean[] favoritesOnly={false};
            final boolean[] sortByName={false};
            final Runnable[] rerender=new Runnable[1];
            final java.util.ArrayList<Runnable> liveUpdates=new java.util.ArrayList<>();
            LinearLayout filters=new LinearLayout(activity);filters.setGravity(android.view.Gravity.CENTER_VERTICAL);
            TextView all=screenButton(tr("Все","All"),0xFF34D399,0xFF14533E,()->{favoritesOnly[0]=false;rerender[0].run();});
            TextView favorites=screenButton(tr("Избранное","Favorites"),0xFFE2E8F0,0xFF19232F,()->{favoritesOnly[0]=true;rerender[0].run();});
            TextView sort=screenButton(tr("Недавние","Recent"),0xFF94A3B8,0xFF19232F,()->{sortByName[0]=!sortByName[0];rerender[0].run();});
            for(TextView button:new TextView[]{all,favorites,sort}){LinearLayout.LayoutParams fp=new LinearLayout.LayoutParams(0,-2,1);fp.setMargins(0,0,dp(4),dp(10));filters.addView(button,fp);}
            body.addView(filters);
            TextView counter=screenText("",12,0xFF94A3B8);body.addView(counter);
            ScrollView scroll=new ScrollView(activity);LinearLayout list=new LinearLayout(activity);list.setOrientation(LinearLayout.VERTICAL);scroll.addView(list);body.addView(scroll,new LinearLayout.LayoutParams(-1,0,1f));
            Runnable render=()->{
                list.removeAllViews();liveUpdates.clear();
                all.setBackground(surface(favoritesOnly[0]?0xFF19232F:0xFF14533E,10));all.setTextColor(favoritesOnly[0]?0xFFE2E8F0:0xFF34D399);all.setSelected(!favoritesOnly[0]);
                favorites.setBackground(surface(favoritesOnly[0]?0xFF14533E:0xFF19232F,10));favorites.setTextColor(favoritesOnly[0]?0xFF34D399:0xFFE2E8F0);favorites.setSelected(favoritesOnly[0]);
                sort.setText(sortByName[0]?tr("По имени","Name"):tr("Недавние","Recent"));
                String query=search.getText().toString().trim().toLowerCase(java.util.Locale.ROOT);int visible=0;
                java.util.ArrayList<Integer> order=new java.util.ArrayList<>();
                for(int i=0;i<profiles.length();i++)if(profiles.optJSONObject(i)!=null)order.add(i);
                order.sort((a,b)->{JSONObject x=profiles.optJSONObject(a),y=profiles.optJSONObject(b);int favorite=Boolean.compare(y.optBoolean("favorite"),x.optBoolean("favorite"));if(favorite!=0)return favorite;if(!sortByName[0]){int recent=Long.compare(lastOpened(y),lastOpened(x));if(recent!=0)return recent;}return x.optString("name").compareToIgnoreCase(y.optString("name"));});
                for(int i:order){
                    final int index=i;JSONObject profile=profiles.optJSONObject(i);if(profile==null)continue;
                    if(favoritesOnly[0]&&!profile.optBoolean("favorite"))continue;
                    String name=profile.optString("name"),host=profile.optString("host"),user=profile.optString("user"),identity=profile.optString("identity");int port=profile.optInt("port");
                    if(!(name+" "+host+" "+user+" "+port).toLowerCase(java.util.Locale.ROOT).contains(query))continue;
                    visible++;
                    LinearLayout card=new LinearLayout(activity);card.setOrientation(LinearLayout.VERTICAL);card.setPadding(dp(16),dp(14),dp(16),dp(14));card.setBackground(surface(0xFF19232F,16));
                    LinearLayout head=new LinearLayout(activity);head.setGravity(android.view.Gravity.CENTER_VERTICAL);
                    ImageView icon=new ImageView(activity);icon.setImageResource(com.termux.R.drawable.ic_flux_ui_server);head.addView(icon,new LinearLayout.LayoutParams(dp(32),dp(32)));
                    LinearLayout info=new LinearLayout(activity);info.setOrientation(LinearLayout.VERTICAL);info.setPadding(dp(12),0,0,0);
                    TextView nameView=screenText(name,19,0xFFE2E8F0);nameView.setTypeface(null,1);info.addView(nameView);info.addView(screenText(host+":"+port,14,0xFF94A3B8));info.addView(screenText(user,13,0xFF94A3B8));head.addView(info,new LinearLayout.LayoutParams(0,-2,1f));
                    boolean starred=profile.optBoolean("favorite");
                    TextView star=screenButton(starred?"★":"☆",starred?0xFFFBBF24:0xFF94A3B8,0xFF263241,()->{boolean before=profile.optBoolean("favorite");try{profile.put("favorite",!before);if(save(profiles))rerender[0].run();else profile.put("favorite",before);}catch(JSONException e){message(tr("Ошибка сохранения","Save failed"));}});
                    star.setTextSize(24);star.setContentDescription(starred?tr("Убрать из избранного","Remove favorite"):tr("Добавить в избранное","Add favorite"));head.addView(star,new LinearLayout.LayoutParams(dp(48),dp(48)));card.addView(head);
                    TextView key=screenText(identity.isEmpty()?"Ключ: по умолчанию":"Ключ: "+identity,13,0xFF34D399);key.setPadding(0,dp(12),0,dp(4));card.addView(key);
                    if(profile.optBoolean("persistent"))card.addView(screenText(tr("tmux · попыток: ","tmux · retries: ")+sshOption(profile,"retries",5,0,10),12,0xFF94A3B8));
                    card.addView(screenText("KeepAlive: "+sshOption(profile,"keepalive",30,5,120)+"s · Timeout: "+sshOption(profile,"connect_timeout",10,3,60)+"s",12,0xFF94A3B8));
                    TextView state=screenText("",13,0xFF94A3B8);state.setPadding(0,dp(8),0,0);card.addView(state);
                    LinearLayout controls=new LinearLayout(activity);controls.setPadding(0,dp(12),0,0);controls.setGravity(android.view.Gravity.CENTER_VERTICAL);
                    TextView connectButton=screenButton(tr("Подключиться","Connect"),0xFF34D399,0xFF14533E,()->{screen.dismiss();connect(profile);});controls.addView(connectButton,new LinearLayout.LayoutParams(0,-2,1f));
                    Runnable update=()->{com.termux.terminal.TerminalSession running=profile.optBoolean("persistent")?FluxSshStatus.findRunning(activity.getTermuxService(),user+"@"+host,port):null;int color=running==null?0xFF94A3B8:FluxSshStatus.tabColor(running);String status=running==null?(profile.optBoolean("persistent")?tr("Нет активной вкладки","No active tab"):tr("Обычное SSH","Standard SSH")):color==0xFF34D399?tr("SSH подключено","SSH connected"):color==0xFFFBBF24?tr("Переподключение","Reconnecting"):color==0xFF60A5FA?tr("Подключение","Connecting"):tr("SSH-сессия открыта","SSH session open");if(!android.text.TextUtils.equals(state.getText(),status))state.setText(status);state.setTextColor(color);String titleText=running==null?tr("Подключиться","Connect"):tr("Открыть терминал","Open terminal");if(!android.text.TextUtils.equals(connectButton.getText(),titleText))connectButton.setText(titleText);};
                    liveUpdates.add(update);update.run();
                    LinearLayout.LayoutParams secondary=new LinearLayout.LayoutParams(-2,-2);secondary.leftMargin=dp(8);
                    controls.addView(screenButton("SFTP",0xFFE2E8F0,0xFF263241,()->{screen.dismiss();connectSftp(profile);}),secondary);
                    LinearLayout.LayoutParams more=new LinearLayout.LayoutParams(dp(48),-2);more.leftMargin=dp(8);
                    TextView menu=screenButton("⋮",0xFFE2E8F0,0xFF263241,()->{screen.dismiss();actions(profiles,index);});menu.setContentDescription("Управление сервером "+name);controls.addView(menu,more);card.addView(controls);
                    LinearLayout.LayoutParams cp=new LinearLayout.LayoutParams(-1,-2);cp.topMargin=dp(12);list.addView(card,cp);
                }
                counter.setText(tr("СЕРВЕРЫ · ","SERVERS · ")+visible+" / "+profiles.length());
                if(visible==0){TextView empty=screenText(favoritesOnly[0]?tr("Нет избранных серверов","No favorite servers"):query.isEmpty()?tr("Добавьте свой первый сервер","Add your first server"):tr("Серверы не найдены","No servers found"),16,0xFF94A3B8);empty.setGravity(android.view.Gravity.CENTER);empty.setPadding(0,dp(40),0,dp(40));list.addView(empty);}
            };
            rerender[0]=render;
            search.addTextChangedListener(new android.text.TextWatcher(){public void beforeTextChanged(CharSequence s,int start,int count,int after){}public void onTextChanged(CharSequence s,int start,int before,int count){render.run();}public void afterTextChanged(android.text.Editable e){}});
            body.addView(screenButton("+ Добавить сервер",0xFF34D399,0xFF14533E,()->{screen.dismiss();edit(profiles,-1);}),new LinearLayout.LayoutParams(-1,-2));
            body.addView(screenButton("SSH-ключи",0xFFE2E8F0,0xFF19232F,()->{screen.dismiss();new FluxSshKeys(activity).show();}),new LinearLayout.LayoutParams(-1,-2));
            body.setFocusableInTouchMode(true);body.requestFocus();screen.setContentView(body);render.run();screen.show();
            android.os.Handler handler=new android.os.Handler(android.os.Looper.getMainLooper());
            Runnable ticker=new Runnable(){public void run(){if(!screen.isShowing())return;for(Runnable update:liveUpdates)update.run();handler.postDelayed(this,1000);}};
            screen.setOnDismissListener(d->handler.removeCallbacks(ticker));handler.post(ticker);
            android.view.Window w=screen.getWindow();if(w!=null){w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0xFF090D13));w.setLayout(-1,-1);w.setStatusBarColor(0xFF090D13);w.setNavigationBarColor(0xFF090D13);w.getDecorView().setSystemUiVisibility(0);w.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN|android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);}
        }catch(Exception e){message("Не удалось открыть список SSH-серверов");}
    }

    private void actions(JSONArray profiles,int i) {
        JSONObject p=profiles.optJSONObject(i);
        if(p==null) return;
        new AlertDialog.Builder(activity, com.termux.R.style.FluxShell_Dialog).setTitle(p.optString("name")).setItems(new String[]{"Подключиться","Редактировать","Удалить","Открыть SFTP"},(d,w)->{
            if(w==0) connect(p);
            else if(w==1) edit(profiles,i);
            else if(w==3) connectSftp(p);
            else new AlertDialog.Builder(activity, com.termux.R.style.FluxShell_Dialog).setMessage("Удалить профиль сервера?").setPositiveButton("Удалить",(a,b)->{profiles.remove(i); save(profiles); show();}).setNegativeButton("Отмена",null).show();
        }).setNegativeButton("Назад",(d,w)->show()).show();
    }
    private boolean save(JSONArray profiles) {
        boolean ok=prefs.edit().putString("profiles",profiles.toString()).commit();
        if(!ok) message("Ошибка сохранения профиля");
        return ok;
    }
    private EditText field(LinearLayout layout,String hint,String value,int type) {
        EditText e=new EditText(activity); e.setHint(hint); e.setSingleLine(true); e.setInputType(type); e.setText(value); layout.addView(e); return e;
    }
    private int sshOption(JSONObject profile,String key,int fallback,int min,int max){
        int value=profile.optInt(key,fallback);return value>=min&&value<=max?value:fallback;
    }
    private EditText numberOption(LinearLayout form,String title,int value){
        TextView heading=new TextView(activity);heading.setText(title);heading.setPadding(0,dp(12),0,0);form.addView(heading);
        EditText input=field(form,title,String.valueOf(value),android.text.InputType.TYPE_CLASS_NUMBER);input.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(3)});return input;
    }
    private boolean valid(String name,String host,String user,int port) {
        return !name.isEmpty() && name.length()<=64 && host.matches("[A-Za-z0-9][A-Za-z0-9.-]{0,252}") && user.matches("[A-Za-z0-9_][A-Za-z0-9_.-]{0,63}") && port>=1 && port<=65535;
    }
    private void edit(JSONArray profiles,int index) {
        JSONObject p=index<0?new JSONObject():profiles.optJSONObject(index); if(p==null)return;
        LinearLayout form=new LinearLayout(activity); form.setOrientation(LinearLayout.VERTICAL); int pad=Math.round(20*activity.getResources().getDisplayMetrics().density); form.setPadding(pad,pad,pad,pad);
        EditText name=field(form,"Название",p.optString("name"),1);
        EditText host=field(form,"Адрес сервера",p.optString("host"),17);
        EditText port=field(form,"Порт",String.valueOf(p.optInt("port",22)),2);
        EditText user=field(form,"Пользователь",p.optString("user"),1);
        java.util.ArrayList<String> keys=new java.util.ArrayList<>(); keys.add("");
        File dir=new File(activity.getFilesDir(),"home/.ssh");
        String[] names=dir.list();
        if(names!=null){for(String candidate:names){File f=identityFile(candidate);if(f!=null && FluxSshKeyImport.isOpenSshKey(f) && !keys.contains(candidate))keys.add(candidate);}java.util.Arrays.sort(names);for(String pub:names){if(pub.endsWith(".pub")){String candidate=pub.substring(0,pub.length()-4);if(identityFile(candidate)!=null && !keys.contains(candidate))keys.add(candidate);}}}
        String selected=p.optString("identity","");
        if(!keys.contains(selected))keys.add(selected);
        java.util.ArrayList<String> labels=new java.util.ArrayList<>(keys);labels.set(0,"По умолчанию");
        TextView keyLabel=new TextView(activity);keyLabel.setText("SSH-ключ");form.addView(keyLabel);
        Spinner identity=new Spinner(activity);ArrayAdapter<String> adapter=new ArrayAdapter<>(activity,android.R.layout.simple_spinner_item,labels);adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);identity.setAdapter(adapter);identity.setSelection(keys.indexOf(selected));form.addView(identity);
        CheckBox persistent=new CheckBox(activity);persistent.setText(tr("Восстановление через tmux","Restore via tmux"));persistent.setChecked(p.optBoolean("persistent"));form.addView(persistent);
        TextView advanced=new TextView(activity);advanced.setText(tr("Расширенные настройки SSH","Advanced SSH settings"));advanced.setTypeface(null,1);advanced.setTextSize(17);advanced.setPadding(0,dp(20),0,dp(4));form.addView(advanced);
        EditText retries=numberOption(form,tr("Попытки переподключения (0–10)","Reconnect attempts (0–10)"),sshOption(p,"retries",5,0,10));
        retries.setEnabled(persistent.isChecked());persistent.setOnCheckedChangeListener((v,checked)->retries.setEnabled(checked));
        TextView retryHint=new TextView(activity);retryHint.setText(tr("0 — без автоматических повторов. Только для tmux.","0 disables automatic retries. Applies to tmux only."));retryHint.setTextSize(12);form.addView(retryHint);
        EditText keepalive=numberOption(form,tr("KeepAlive, сек. (5–120)","KeepAlive, sec. (5–120)"),sshOption(p,"keepalive",30,5,120));
        EditText timeout=numberOption(form,tr("Тайм-аут подключения, сек. (3–60)","Connect timeout, sec. (3–60)"),sshOption(p,"connect_timeout",10,3,60));
        TextView security=new TextView(activity);security.setText(tr("Проверка ключа сервера обязательна. Пароли не сохраняются.","Host key verification is mandatory. Passwords are not stored."));security.setTextColor(0xFF34D399);security.setTextSize(12);security.setPadding(0,dp(16),0,0);form.addView(security);
        ScrollView scroll=new ScrollView(activity); scroll.addView(form);
        AlertDialog dialog=new AlertDialog.Builder(activity, com.termux.R.style.FluxShell_Dialog).setTitle("Профиль SSH").setView(scroll).setPositiveButton("Сохранить",null).setNegativeButton("Отмена",null).create();
        dialog.show(); dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            try {
                String n=name.getText().toString().trim(),h=host.getText().toString().trim(),u=user.getText().toString().trim(); int pr=Integer.parseInt(port.getText().toString().trim());
                if(!valid(n,h,u,pr)){message("Проверьте название, адрес, пользователя и порт");return;}
                JSONObject item=new JSONObject(p.toString()).put("name",n).put("host",h).put("user",u).put("port",pr).put("persistent",persistent.isChecked());
                String chosen=keys.get(identity.getSelectedItemPosition());
                if(!chosen.isEmpty() && identityFile(chosen)==null){message("Выбранный ключ недоступен");return;}
                int retryCount=Integer.parseInt(retries.getText().toString().trim()),keepaliveSeconds=Integer.parseInt(keepalive.getText().toString().trim()),timeoutSeconds=Integer.parseInt(timeout.getText().toString().trim());
                if(retryCount<0||retryCount>10||keepaliveSeconds<5||keepaliveSeconds>120||timeoutSeconds<3||timeoutSeconds>60){message(tr("Проверьте диапазоны настроек SSH","Check SSH settings ranges"));return;}
                item.put("retries",retryCount).put("keepalive",keepaliveSeconds).put("connect_timeout",timeoutSeconds);
                item.put("identity",chosen);
                JSONArray updated=new JSONArray(profiles.toString());
                if(index<0)updated.put(item);else updated.put(index,item);
                if(save(updated)){dialog.dismiss();show();}
            }catch(Exception e){message("Некорректные данные профиля");}
        });
    }
    private File identityFile(String name) {
        if(!name.matches("[A-Za-z0-9_][A-Za-z0-9_.-]{0,63}") || name.endsWith(".pub")) return null;
        try {
            File dir=new File(activity.getFilesDir().getCanonicalFile(),"home/.ssh");
            File key=new File(dir,name);
            if(!dir.getCanonicalFile().equals(dir) || !key.getCanonicalFile().equals(key) || !key.isFile() || !key.canRead()) return null;
            return key;
        } catch(java.io.IOException e){return null;}
    }

    private String recentKey(JSONObject p){return "last_opened:"+p.optString("user")+"@"+p.optString("host")+":"+p.optInt("port");}
    private long lastOpened(JSONObject p){return prefs.getLong(recentKey(p),0);}
    private java.util.ArrayList<JSONObject> recentProfiles(){
        java.util.ArrayList<JSONObject> items=new java.util.ArrayList<>();
        try{
            JSONArray profiles=new JSONArray(prefs.getString("profiles","[]"));
            for(int i=0;i<profiles.length();i++){
                JSONObject p=profiles.optJSONObject(i);
                if(p!=null&&valid(p.optString("name"),p.optString("host"),p.optString("user"),p.optInt("port"))&&lastOpened(p)>0)items.add(p);
            }
            items.sort((a,b)->Long.compare(lastOpened(b),lastOpened(a)));
        }catch(Exception ignored){}
        return items;
    }
    String recentSummary(){
        java.util.ArrayList<JSONObject> items=recentProfiles();
        return items.isEmpty()?"Пока нет подключений":items.get(0).optString("name")+" · "+items.get(0).optString("host");
    }
    void showRecent(){
        java.util.ArrayList<JSONObject> items=recentProfiles();
        if(items.isEmpty()){
            new AlertDialog.Builder(activity,com.termux.R.style.FluxShell_Dialog).setTitle("Недавние подключения").setMessage("Здесь появятся последние запущенные SSH-сессии").setPositiveButton("SSH-серверы",(d,w)->show()).setNegativeButton("Закрыть",null).show();
            return;
        }
        int count=Math.min(items.size(),10);
        String[] labels=new String[count];
        java.text.DateFormat format=java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT,java.text.DateFormat.SHORT);
        for(int i=0;i<count;i++){
            JSONObject p=items.get(i);
            labels[i]=p.optString("name")+" — "+p.optString("host")+":"+p.optInt("port")+"\n"+format.format(new java.util.Date(lastOpened(p)));
        }
        new AlertDialog.Builder(activity,com.termux.R.style.FluxShell_Dialog).setTitle("Недавние подключения").setItems(labels,(d,i)->connect(items.get(i))).setPositiveButton("Все серверы",(d,w)->show()).setNegativeButton("Закрыть",null).show();
    }

    void showSftp() {
        try {
            JSONArray profiles=new JSONArray(prefs.getString("profiles","[]"));
            if(profiles.length()==0){
                new AlertDialog.Builder(activity, com.termux.R.style.FluxShell_Dialog).setTitle("SFTP").setMessage("Сначала добавьте SSH-сервер").setPositiveButton("Добавить",(d,w)->edit(profiles,-1)).setNegativeButton("Отмена",null).show();
                return;
            }
            String[] labels=new String[profiles.length()];
            for(int i=0;i<labels.length;i++){
                JSONObject p=profiles.getJSONObject(i);
                labels[i]=p.getString("name")+" — "+p.getString("host")+":"+p.getInt("port");
            }
            new AlertDialog.Builder(activity, com.termux.R.style.FluxShell_Dialog).setTitle("SFTP — выберите сервер").setItems(labels,(d,i)->connectSftp(profiles.optJSONObject(i))).setNegativeButton("Закрыть",null).show();
        }catch(Exception e){message("Не удалось прочитать профили SSH");}
    }

    private void connectSftp(JSONObject p){
        if(p==null)return;
        new AlertDialog.Builder(activity,com.termux.R.style.FluxShell_Dialog)
            .setTitle("SFTP")
            .setItems(new String[]{tr("Графический менеджер","Graphical manager"),tr("Консольный режим","Terminal mode")},(d,w)->{
                if(w==1){connectSftpConsole(p);return;}
                String host=p.optString("host"),user=p.optString("user"),name=p.optString("name");
                int port=p.optInt("port",-1);
                if(!valid(name,host,user,port)){message(tr("Некорректный профиль","Invalid profile"));return;}
                File key=null;String identity=p.optString("identity","");
                if(!identity.isEmpty()){key=identityFile(identity);if(key==null){message(tr("SSH-ключ недоступен","SSH key unavailable"));return;}}
                File known=new File(activity.getFilesDir(),"home/.ssh/known_hosts");
                if(!known.isFile()||!known.canRead()){message(tr("Сначала проверьте ключ сервера через обычный SSH","Verify the server host key through standard SSH first"));return;}
                new FluxSftpBrowser(activity,name,host,user,port,sshOption(p,"keepalive",30,5,120),sshOption(p,"connect_timeout",10,3,60),known,key).authenticate();
            }).setNegativeButton(tr("Отмена","Cancel"),null).show();
    }
    private void connectSftpConsole(JSONObject p) {
        if(p==null)return;
        String name=p.optString("name"),host=p.optString("host"),user=p.optString("user");
        int port=p.optInt("port",-1);
        if(!valid(name,host,user,port)){message("Некорректный профиль SSH");return;}
        if(activity.getTermuxService()==null||activity.getTermuxTerminalSessionClient()==null){message("Терминал ещё не готов");return;}
        File executable=new File(activity.getFilesDir(),"usr/bin/sftp");
        if(!executable.canExecute()){message("Установите OpenSSH");return;}
        java.util.ArrayList<String> args=new java.util.ArrayList<>(java.util.Arrays.asList("-P",String.valueOf(port),"-o","StrictHostKeyChecking=ask","-o","ServerAliveInterval=30","-o","ServerAliveCountMax=3","-o","ConnectTimeout=10"));
        String identity=p.optString("identity","");
        if(!identity.isEmpty()){
            File key=identityFile(identity);
            if(key==null){message("SSH-ключ недоступен");return;}
            args.add("-o");args.add("IdentitiesOnly=yes");args.add("-i");args.add(key.getAbsolutePath());
        }
        args.add(user+"@"+host);
        activity.getDrawer().closeDrawers();
        activity.getTermuxTerminalSessionClient().addNewCommandSession(executable.getAbsolutePath(),args.toArray(new String[0]),false,"SFTP: "+name);
    }

    void reconnectFinished(com.termux.terminal.TerminalSession session){
        if(activity.getCurrentSession()!=session||activity.getTermuxService()==null||activity.getTermuxService().getTermuxSessionForTerminalSession(session)==null)return;
        String snapshot=FluxSshStatus.reconnectProfile(session);
        if(snapshot==null){message(tr("Сессия ещё работает","Session is still running"));return;}
        try{connect(new JSONObject(snapshot));}catch(JSONException e){message(tr("Профиль подключения недоступен","Connection profile unavailable"));}
    }
    private void connect(JSONObject p) {
        String name=p.optString("name"),host=p.optString("host"),user=p.optString("user"); int port=p.optInt("port",-1);
        if(!valid(name,host,user,port)){message("Некорректный профиль SSH");return;}
        if(activity.getTermuxService()==null || activity.getTermuxTerminalSessionClient()==null){message("Терминал ещё не готов");return;}
        boolean persistent=p.optBoolean("persistent");
        int retryCount=sshOption(p,"retries",5,0,10),keepaliveSeconds=sshOption(p,"keepalive",30,5,120),timeoutSeconds=sshOption(p,"connect_timeout",10,3,60);
        File executable=new File("/data/data/com.fluxshell/files/usr/bin",persistent?"flux-ssh":"ssh");
        if(!executable.canExecute()){message("Необходимо установить OpenSSH и flux-ssh");return;}
        String target=user+"@"+host;
        String[] args=persistent?new String[]{"--tmux",target,String.valueOf(port)}:new String[]{"-t","-o","StrictHostKeyChecking=ask","-o","ServerAliveInterval="+keepaliveSeconds,"-o","ServerAliveCountMax=3","-o","ConnectTimeout="+timeoutSeconds,"-p",String.valueOf(port),target};
        String identity=p.optString("identity","");
        if(!identity.isEmpty()){
            File key=identityFile(identity);
            if(key==null){message("SSH-ключ недоступен");return;}
            if(persistent){args=new String[]{"--tmux","--identity",key.getAbsolutePath(),target,String.valueOf(port)};}
            else args=new String[]{"-t","-o","StrictHostKeyChecking=ask","-o","IdentitiesOnly=yes","-i",key.getAbsolutePath(),"-o","ServerAliveInterval="+keepaliveSeconds,"-o","ServerAliveCountMax=3","-o","ConnectTimeout="+timeoutSeconds,"-p",String.valueOf(port),target};
        }
        if(persistent){
            com.termux.terminal.TerminalSession existing=FluxSshStatus.findRunning(activity.getTermuxService(),target,port);
            if(existing!=null){
                activity.getDrawer().closeDrawers();
                activity.getTermuxTerminalSessionClient().setCurrentSession(existing);
                activity.refreshFluxSshStatus();
                return;
            }
        }
        if(persistent && !FluxPackageMigration.requireStatusSupport(activity)) return;
        String stateId=null;
        if(persistent){
            java.util.ArrayList<String> configured=new java.util.ArrayList<>(java.util.Arrays.asList(args));
            configured.addAll(configured.size()-2,java.util.Arrays.asList("--retries",String.valueOf(retryCount),"--keepalive",String.valueOf(keepaliveSeconds),"--connect-timeout",String.valueOf(timeoutSeconds)));
            args=configured.toArray(new String[0]);
            stateId=java.util.UUID.randomUUID().toString();
            String[] managed=new String[args.length+2];
            managed[0]=args[0]; managed[1]="--state-id"; managed[2]=stateId;
            System.arraycopy(args,1,managed,3,args.length-1);
            args=managed;
        }
        activity.getDrawer().closeDrawers(); com.termux.terminal.TerminalSession before=activity.getCurrentSession(); int countBefore=activity.getTermuxService().getTermuxSessionsSize(); activity.getTermuxTerminalSessionClient().addNewCommandSession(executable.getAbsolutePath(),args,false,name);
        if(activity.getTermuxService()!=null&&activity.getTermuxService().getTermuxSessionsSize()>countBefore&&activity.getCurrentSession()!=null&&activity.getCurrentSession()!=before){prefs.edit().putLong(recentKey(p),System.currentTimeMillis()).apply(); if(stateId!=null){FluxSshStatus.bind(activity.getCurrentSession(),stateId,target,port,p.toString());activity.refreshFluxSshStatus();}}
    }
}
