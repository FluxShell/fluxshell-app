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
        d.setColor(FluxSftpUi.mapColor(activity,color));d.setCornerRadius(dp(radius));return d;
    }
    private TextView screenText(String value,int size,int color){
        TextView v=new TextView(activity);v.setText(value);v.setTextSize(size);v.setTextColor(FluxSftpUi.mapColor(activity,color));return v;
    }
    private TextView screenButton(String title,int color,int background,Runnable action){
        TextView b=screenText(title,13,color);boolean primary=background==0xFF15271F||background==0xFF203B30||background==0xFF34D9A0;
        boolean danger=color==0xFFF87171||color==0xFFFB7185;
        FluxSftpUi.styleButton(activity,b,danger?FluxSftpUi.BTN_DANGER:primary?FluxSftpUi.BTN_PRIMARY:FluxSftpUi.BTN_SECONDARY,false);
        b.setTextSize(13);if(!primary&&!danger&&color==0xFFFBBF24)b.setTextColor(FluxSftpUi.mapColor(activity,color));b.setOnClickListener(v->action.run());return b;
    }
    void show() {
        if(activity.isFinishing()||activity.isDestroyed())return;
        try{
            JSONArray profiles=loadHistoryProfiles();
            android.app.Dialog screen=new FluxDialog(activity);
            screen.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
            LinearLayout body=new LinearLayout(activity);body.setOrientation(LinearLayout.VERTICAL);body.setPadding(dp(14),dp(10),dp(14),dp(10));body.setBackgroundColor(FluxSftpUi.palette(activity).background);
            LinearLayout header=new LinearLayout(activity);header.setGravity(android.view.Gravity.CENTER_VERTICAL);
            TextView back=FluxSftpUi.iconButton(activity,com.termux.R.drawable.ic_flux_nav_back,tr("Назад","Back"),FluxSftpUi.TEXT,false,screen::dismiss);header.addView(back,new LinearLayout.LayoutParams(dp(48),dp(48)));
            TextView title=screenText(tr("SSH-серверы","SSH servers"),20,0xFFE9F0ED);title.setTypeface(null,android.graphics.Typeface.BOLD);title.setPadding(dp(10),0,0,0);header.addView(title,new LinearLayout.LayoutParams(0,-2,1f));
            TextView create=FluxSftpUi.iconButton(activity,com.termux.R.drawable.ic_flux_nav_plus,tr("Добавить сервер","Add server"),FluxSftpUi.TEXT,true,()->{screen.dismiss();edit(profiles,-1);});header.addView(create,new LinearLayout.LayoutParams(dp(48),dp(48)));
            TextView help=FluxSftpUi.iconButton(activity,com.termux.R.drawable.ic_flux_nav_book,tr("Как пользоваться","How to use"),FluxSftpUi.ACCENT,false,()->FluxHelp.show(activity,"ssh-profiles"));LinearLayout.LayoutParams helpLp=new LinearLayout.LayoutParams(dp(48),dp(48));helpLp.leftMargin=dp(6);header.addView(help,helpLp);
            body.addView(header,new LinearLayout.LayoutParams(-1,-2));
            EditText search=new EditText(activity);search.setSingleLine(true);search.setHint(tr("Название, адрес, пользователь","Name, address, username"));FluxSftpUi.styleInput(activity,search);search.setPadding(dp(14),dp(10),dp(14),dp(10));search.setBackground(surface(0xFF14191C,12));
            LinearLayout.LayoutParams searchParams=new LinearLayout.LayoutParams(-1,dp(48));searchParams.topMargin=dp(16);searchParams.bottomMargin=dp(12);body.addView(search,searchParams);
            final boolean[] favoritesOnly={false};
            final boolean[] sortByName={false};
            final Runnable[] rerender=new Runnable[1];
            final java.util.ArrayList<Runnable> liveUpdates=new java.util.ArrayList<>();
            LinearLayout filters=new LinearLayout(activity);filters.setGravity(android.view.Gravity.CENTER_VERTICAL);
            TextView all=screenButton(tr("Все","All"),0xFF34D9A0,0xFF15271F,()->{favoritesOnly[0]=false;rerender[0].run();});
            TextView favorites=screenButton(tr("Избранное","Favorites"),0xFFE9F0ED,0xFF14191C,()->{favoritesOnly[0]=true;rerender[0].run();});
            TextView sort=screenButton(tr("Недавние","Recent"),0xFF98A6A1,0xFF14191C,()->{sortByName[0]=!sortByName[0];rerender[0].run();});
            for(TextView button:new TextView[]{all,favorites,sort}){button.setTextSize(12);button.setPadding(dp(4),0,dp(4),0);LinearLayout.LayoutParams fp=new LinearLayout.LayoutParams(0,dp(48),1);fp.setMargins(0,0,dp(4),dp(8));filters.addView(button,fp);}
            body.addView(filters);
            TextView counter=screenText("",12,0xFF98A6A1);body.addView(counter);
            ScrollView scroll=new ScrollView(activity);scroll.setFillViewport(true);LinearLayout list=new LinearLayout(activity);list.setOrientation(LinearLayout.VERTICAL);scroll.addView(list);body.addView(scroll,new LinearLayout.LayoutParams(-1,0,1f));
            Runnable render=()->{
                list.removeAllViews();liveUpdates.clear();
                FluxSftpUi.styleButton(activity,all,favoritesOnly[0]?FluxSftpUi.BTN_SECONDARY:FluxSftpUi.BTN_PRIMARY,false);all.setTextSize(12);
                FluxSftpUi.styleButton(activity,favorites,favoritesOnly[0]?FluxSftpUi.BTN_PRIMARY:FluxSftpUi.BTN_SECONDARY,false);favorites.setTextSize(12);
                sort.setTextSize(12);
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
                    LinearLayout card=new LinearLayout(activity);card.setOrientation(LinearLayout.VERTICAL);card.setPadding(dp(12),dp(10),dp(12),dp(10));card.setBackground(FluxSftpUi.shapeStroke(activity,FluxSftpUi.palette(activity).elevated,14,0xFF2A3535));
                    LinearLayout head=new LinearLayout(activity);head.setGravity(android.view.Gravity.CENTER_VERTICAL);
                    ImageView icon=new ImageView(activity);icon.setImageResource(com.termux.R.drawable.ic_flux_nav_server);icon.setColorFilter(0xFF34D9A0);icon.setImportantForAccessibility(android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO);head.addView(icon,new LinearLayout.LayoutParams(dp(26),dp(26)));
                    LinearLayout info=new LinearLayout(activity);info.setOrientation(LinearLayout.VERTICAL);info.setPadding(dp(12),0,0,0);
                    TextView nameView=screenText(name,17,0xFFE9F0ED);nameView.setTypeface(null,android.graphics.Typeface.BOLD);info.addView(nameView);info.addView(screenText(host+":"+port,13,0xFF98A6A1));info.addView(screenText(user,12,0xFF98A6A1));head.addView(info,new LinearLayout.LayoutParams(0,-2,1f));
                    boolean starred=profile.optBoolean("favorite");
                    TextView star=screenButton(starred?"★":"☆",starred?0xFFFBBF24:0xFF98A6A1,0xFF1D2428,()->{boolean before=profile.optBoolean("favorite");try{profile.put("favorite",!before);if(save(profiles))rerender[0].run();else profile.put("favorite",before);}catch(JSONException e){message(tr("Ошибка сохранения","Save failed"));}});
                    star.setTextSize(22);star.setContentDescription(starred?tr("Убрать из избранного","Remove favorite"):tr("Добавить в избранное","Add favorite"));head.addView(star,new LinearLayout.LayoutParams(dp(48),dp(48)));card.addView(head);
                    TextView key=screenText(identity.isEmpty()?tr("Ключ: по умолчанию","Key: default"):tr("Ключ: ","Key: ")+identity,13,0xFF34D9A0);key.setPadding(0,dp(8),0,dp(2));card.addView(key);
                    if(profile.optBoolean("persistent"))card.addView(screenText("tmux: "+FluxSyncProfile.effectiveTmuxSession(name,true,profile.optString("tmux_session",""))+" · "+tr("попыток: ","retries: ")+sshOption(profile,"retries",5,0,10),12,0xFF98A6A1));
                    if(!profile.optString("group","").isEmpty())card.addView(screenText(profile.optString("group",""),12,0xFF98A6A1));
                    card.addView(screenText("KeepAlive: "+sshOption(profile,"keepalive",30,5,120)+"s · Timeout: "+sshOption(profile,"connect_timeout",10,3,60)+"s",12,0xFF98A6A1));
                    TextView state=screenText("",12,0xFF98A6A1);state.setPadding(0,dp(6),0,0);card.addView(state);
                    LinearLayout controls=new LinearLayout(activity);controls.setPadding(0,dp(8),0,0);controls.setGravity(android.view.Gravity.CENTER_VERTICAL);
                    TextView connectButton=screenButton(tr("Подключиться","Connect"),0xFF34D9A0,0xFF15271F,()->{screen.dismiss();connect(profile);});controls.addView(connectButton,new LinearLayout.LayoutParams(0,dp(48),1f));
                    Runnable update=()->{com.termux.terminal.TerminalSession running=profile.optBoolean("persistent")?FluxSshStatus.findRunning(activity.getTermuxService(),user+"@"+host,port,profile):null;int color=running==null?0xFF98A6A1:FluxSshStatus.tabColor(running);String status=running==null?(profile.optBoolean("persistent")?tr("Нет активной вкладки","No active tab"):tr("Обычное SSH","Standard SSH")):color==0xFF34D399?tr("SSH подключено","SSH connected"):color==0xFFFBBF24?tr("Переподключение","Reconnecting"):color==0xFF60A5FA?tr("Подключение","Connecting"):tr("SSH-сессия открыта","SSH session open");if(!android.text.TextUtils.equals(state.getText(),status))state.setText(status);state.setTextColor(FluxSftpUi.mapColor(activity,color));String titleText=running==null?tr("Подключиться","Connect"):tr("Открыть терминал","Open terminal");if(!android.text.TextUtils.equals(connectButton.getText(),titleText))connectButton.setText(titleText);};
                    liveUpdates.add(update);update.run();
                    LinearLayout.LayoutParams secondary=new LinearLayout.LayoutParams(-2,dp(48));secondary.leftMargin=dp(6);
                    TextView sftp=screenButton("SFTP",0xFFE9F0ED,0xFF1D2428,()->{screen.dismiss();connectSftp(profile);});sftp.setPadding(dp(8),0,dp(8),0);controls.addView(sftp,secondary);
                    LinearLayout.LayoutParams manageLp=new LinearLayout.LayoutParams(-2,dp(48));manageLp.leftMargin=dp(6);
                    TextView manage=screenButton(tr("Сервер","Server"),0xFFE9F0ED,0xFF1D2428,()->{screen.dismiss();connectGraphical(profile,0);});manage.setContentDescription(tr("Управление сервером ","Server workspace ")+name);manage.setPadding(dp(8),0,dp(8),0);controls.addView(manage,manageLp);
                    LinearLayout.LayoutParams more=new LinearLayout.LayoutParams(dp(48),dp(48));more.leftMargin=dp(6);
                    TextView menu=screenButton("⋮",0xFFE9F0ED,0xFF1D2428,()->{screen.dismiss();actions(profiles,index);});menu.setTextSize(18);menu.setPadding(0,0,0,0);menu.setContentDescription(tr("Управление сервером ","Manage server ")+name);controls.addView(menu,more);card.addView(controls);
                    LinearLayout.LayoutParams cp=new LinearLayout.LayoutParams(-1,-2);cp.topMargin=dp(8);list.addView(card,cp);
                }
                counter.setText(tr("СЕРВЕРЫ · ","SERVERS · ")+visible+" / "+profiles.length());
                if(visible==0){TextView empty=screenText(favoritesOnly[0]?tr("Нет избранных серверов","No favorite servers"):query.isEmpty()?tr("Добавьте свой первый сервер","Add your first server"):tr("Серверы не найдены","No servers found"),16,0xFF98A6A1);empty.setGravity(android.view.Gravity.CENTER);empty.setPadding(0,dp(40),0,dp(40));list.addView(empty);}
            };
            rerender[0]=render;
            search.addTextChangedListener(new android.text.TextWatcher(){public void beforeTextChanged(CharSequence s,int start,int count,int after){}public void onTextChanged(CharSequence s,int start,int before,int count){render.run();}public void afterTextChanged(android.text.Editable e){}});
            LinearLayout footer=new LinearLayout(activity);footer.setOrientation(LinearLayout.HORIZONTAL);footer.setPadding(0,dp(6),0,0);
            TextView add=screenButton(tr("+ Добавить сервер","+ Add server"),0xFF34D9A0,0xFF15271F,()->{screen.dismiss();edit(profiles,-1);});LinearLayout.LayoutParams addLp=new LinearLayout.LayoutParams(0,dp(48),1.15f);addLp.rightMargin=dp(4);footer.addView(add,addLp);
            TextView keys=screenButton(tr("SSH-ключи","SSH keys"),0xFFE9F0ED,0xFF14191C,()->{screen.dismiss();new FluxSshKeys(activity,this::show).show();});LinearLayout.LayoutParams keyLp=new LinearLayout.LayoutParams(0,dp(48),1f);keyLp.leftMargin=dp(4);footer.addView(keys,keyLp);body.addView(footer);
            body.setFocusableInTouchMode(true);body.requestFocus();screen.setContentView(body);render.run();screen.show();
            android.os.Handler handler=new android.os.Handler(android.os.Looper.getMainLooper());
            Runnable ticker=new Runnable(){public void run(){if(!screen.isShowing())return;for(Runnable update:liveUpdates)update.run();handler.postDelayed(this,1000);}};
            screen.setOnDismissListener(d->handler.removeCallbacks(ticker));handler.post(ticker);
            android.view.Window w=screen.getWindow();int windowBg=FluxSftpUi.palette(activity).background;if(w!=null){w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(windowBg));w.setLayout(-1,-1);w.setStatusBarColor(windowBg);w.setNavigationBarColor(windowBg);w.getDecorView().setSystemUiVisibility(0);w.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN|android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);FluxSftpUi.safeFullscreen(w,body);}
        }catch(Exception e){message(tr("Не удалось открыть список SSH-серверов","Cannot open SSH server list"));}
    }

    private void actions(JSONArray profiles,int i) {
        JSONObject p=profiles.optJSONObject(i);
        if(p==null) return;
        showProfileActions(p,(d,w)->{
            if(w==0) connect(p);
            else if(w==1) edit(profiles,i);
            else if(w==3) connectSftp(p);
            else if(w==4) manageCredentials(profiles,i);
            else if(w==5) connect(p,false);
            else if(w==6) connectGraphical(p,-1,false);
            else if(w==7) connectGraphical(p,0,false);
            else if(w==8) connectSftpConsole(p,false);
            else confirmDeleteProfile(profiles,i,p);
        });
    }
    private void manageCredentials(JSONArray profiles,int index) {
        if(android.os.Build.VERSION.SDK_INT<23){message(tr("Требуется Android 6 или новее","Android 6 or later required"));return;}
        try{
            JSONObject original=profiles.optJSONObject(index);if(original==null)return;
            JSONObject p=new JSONObject(original.toString());
            if(!valid(p.optString("name"),p.optString("host"),p.optString("user"),p.optInt("port",-1))||jumpSpec(p)==null){message(tr("Некорректный профиль SSH","Invalid SSH profile"));return;}
            if(!FluxSshProfileCredentials.validId(FluxSshProfileCredentials.id(p))){p.put("credential_id",FluxSshProfileCredentials.newId());JSONArray updated=new JSONArray(profiles.toString());updated.put(index,p);if(!save(updated))return;}
            java.util.ArrayList<String> labels=new java.util.ArrayList<>();java.util.ArrayList<Runnable> actions=new java.util.ArrayList<>();
            for(String role:new String[]{"target","jump"}){
                boolean jump="jump".equals(role);
                if(FluxSshProfileCredentials.eligible(p,role)){
                    String title=FluxSshProfileCredentials.isKey(p,role)?tr("Сохранить парольную фразу ключа","Save key passphrase"):(jump?tr("Сохранить пароль посредника","Save jump password"):tr("Сохранить пароль сервера","Save server password"));
                    labels.add(title);actions.add(()->FluxSshProfileCredentials.prompt(activity,p,role,title,tr("Пароль SSH","SSH password"),tr("Сохранить","Save"),tr("Отмена","Cancel"),tr("Не удалось сохранить пароль","Could not save password"),tr("Пароль зашифрован и сохранён","Password encrypted and saved"),this::show));
                }
                String remove=FluxSshProfileCredentials.isKey(p,role)?(jump?tr("Удалить парольную фразу посредника","Remove jump passphrase"):tr("Удалить парольную фразу ключа","Remove key passphrase")):(jump?tr("Удалить пароль посредника","Remove jump password"):tr("Удалить пароль сервера","Remove server password"));
                labels.add(remove);actions.add(()->{
                    AlertDialog d=new FluxSftpUi.StyledBuilder(activity).setTitle(remove).setMessage(FluxSshProfileCredentials.endpoint(p,role)).setPositiveButton(tr("Удалить","Remove"),(x,y)->{try{FluxSshCredentialStore.delete(activity,FluxSshProfileCredentials.id(p),role);message(tr("Сохранённый пароль удалён","Saved password removed"));}catch(Exception e){message(tr("Ошибка удаления пароля","Password removal failed"));}}).setNegativeButton(tr("Отмена","Cancel"),null).create();d.setOnDismissListener(x->show());d.show();FluxSftpUi.style(activity,d);
                });
            }
            LinearLayout body=new LinearLayout(activity);FluxSftpUi.form(activity,body);
            TextView subtitle=FluxSftpUi.label(activity,p.optString("name"),15,FluxSftpUi.MUTED);subtitle.setPadding(0,0,0,dp(12));body.addView(subtitle);
            AlertDialog credentials=new FluxSftpUi.StyledBuilder(activity).setTitle(tr("Сохранённые пароли","Saved credentials")).setView(FluxSftpUi.scroll(activity,body)).setNegativeButton(tr("Назад","Back"),(dialog,which)->show()).create();
            for(int j=0;j<labels.size();j++){final int actionIndex=j;String title=labels.get(j);boolean remove=title.startsWith("Удалить")||title.startsWith("Remove");FluxSftpUi.menuAction(activity,body,title,remove?com.termux.R.drawable.ic_flux_sftp_trash:com.termux.R.drawable.ic_flux_ui_key,remove,()->{credentials.dismiss();actions.get(actionIndex).run();});}
            credentials.show();FluxSftpUi.style(activity,credentials);
        }catch(Exception e){message(tr("Защищённое хранилище недоступно","Secure storage unavailable"));}
    }
    private JSONArray loadHistoryProfiles() throws org.json.JSONException {
        return FluxSyncStore.normalizeLocalProfiles(activity);
    }
    private boolean save(JSONArray profiles) {
        boolean ok=FluxSyncStore.saveProfiles(activity,profiles);
        if(!ok) message(tr("Ошибка сохранения профиля","Profile save failed"));
        return ok;
    }
    private void confirmDeleteProfile(JSONArray profiles,int i,JSONObject p){
        Runnable remove=()->{profiles.remove(i);if(save(profiles)){if(!FluxSshProfileCredentials.retire(activity,p))message(tr("Не удалось удалить все зашифрованные записи","Could not remove all encrypted records"));show();}};
        if(!FluxSyncStore.confirmDelete(activity)){remove.run();return;}
        new FluxSftpUi.StyledBuilder(activity).setMessage(tr("Удалить профиль сервера?","Delete server profile?")).setPositiveButton(tr("Удалить","Delete"),(a,b)->remove.run()).setNegativeButton(tr("Отмена","Cancel"),null).show();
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
    private LinearLayout editorRow(LinearLayout parent){LinearLayout row=new LinearLayout(activity);row.setOrientation(LinearLayout.HORIZONTAL);row.setGravity(android.view.Gravity.TOP);parent.addView(row,new LinearLayout.LayoutParams(-1,-2));return row;}
    private LinearLayout editorColumn(LinearLayout row,float weight,int margin){LinearLayout column=new LinearLayout(activity);column.setOrientation(LinearLayout.VERTICAL);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,-2,weight);lp.rightMargin=dp(margin);row.addView(column,lp);return column;}
    private interface ProfileChoice{void select(int index);}
    private void showProfileActions(JSONObject p,android.content.DialogInterface.OnClickListener callback){
        LinearLayout form=new LinearLayout(activity);FluxSftpUi.form(activity,form);
        AlertDialog dialog=new FluxSftpUi.StyledBuilder(activity).setTitle(p.optString("name")).setView(FluxSftpUi.scroll(activity,form)).setNegativeButton(tr("Назад","Back"),(d,w)->show()).create();
        ProfileChoice choose=index->{dialog.dismiss();callback.onClick(dialog,index);};
        LinearLayout summary=FluxSftpUi.card(activity,form);summary.addView(FluxSftpUi.label(activity,p.optString("user")+"@"+p.optString("host")+":"+p.optInt("port",22),14,FluxSftpUi.TEXT));
        summary.addView(FluxSftpUi.label(activity,p.optBoolean("jump_enabled")?"SSH  ·  ProxyJump":"SSH",12,FluxSftpUi.MUTED));
        LinearLayout quick=editorRow(summary);String[] titles={"SSH","SFTP","Workspace"};
        for(int i=0;i<titles.length;i++){final int index=i;TextView button=FluxSftpUi.action(activity,titles[i],()->{if(index==2){dialog.dismiss();connectGraphical(p,0);}else choose.select(index==0?0:3);});button.setTextSize(12);button.setPadding(dp(4),0,dp(4),0);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(48),1);lp.rightMargin=dp(i==2?0:6);lp.topMargin=dp(10);quick.addView(button,lp);}
        LinearLayout settings=FluxSftpUi.card(activity,form);editorHeading(settings,tr("Управление профилем","Profile management"));
        profileMenuRow(settings,tr("Редактировать профиль","Edit profile"),()->choose.select(1),false);
        profileMenuRow(settings,tr("Сохранённые пароли","Saved credentials"),()->choose.select(4),false);
        LinearLayout manual=new LinearLayout(activity);manual.setOrientation(android.widget.LinearLayout.VERTICAL);manual.setVisibility(android.view.View.GONE);
        TextView expand=FluxSftpUi.action(activity,tr("Ручное подключение  +","Manual connection  +"),()->{});settings.addView(expand);settings.addView(manual);expand.setOnClickListener(v->{boolean open=manual.getVisibility()!=android.view.View.VISIBLE;manual.setVisibility(open?android.view.View.VISIBLE:android.view.View.GONE);expand.setText(open?tr("Ручное подключение  −","Manual connection  −"):tr("Ручное подключение  +","Manual connection  +"));});
        profileMenuRow(manual,"SSH",()->choose.select(5),false);profileMenuRow(manual,tr("Файловый менеджер","File manager"),()->choose.select(6),false);profileMenuRow(manual,tr("Консольный SFTP","Console SFTP"),()->choose.select(8),false);profileMenuRow(manual,"Workspace",()->choose.select(7),false);
        profileMenuRow(form,tr("Удалить профиль","Delete profile"),()->choose.select(2),true);dialog.show();FluxSftpUi.style(activity,dialog);
    }
    private void profileMenuRow(LinearLayout parent,String title,Runnable action,boolean danger){
        TextView row=FluxSftpUi.label(activity,title,13,FluxSftpUi.TEXT);FluxSftpUi.styleButton(activity,row,danger?FluxSftpUi.BTN_DANGER:FluxSftpUi.BTN_SECONDARY,false);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);row.setPadding(dp(12),0,dp(12),0);row.setTextSize(13);row.setOnClickListener(v->action.run());
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,dp(48));lp.topMargin=dp(6);parent.addView(row,lp);
    }
    private final class AuthSelector {
        final String[] modes={FluxSshAuthMode.PASSWORD,FluxSshAuthMode.KEY,FluxSshAuthMode.AGENT};
        final TextView[] buttons=new TextView[3];String selected;Runnable changed=()->{};
        AuthSelector(LinearLayout parent,String initial){
            selected=initial;LinearLayout row=editorRow(parent);row.setPadding(0,0,0,dp(8));
            String[] labels={tr("Пароль","Password"),tr("SSH-ключ","SSH key"),tr("Агент","Agent")};
            for(int i=0;i<3;i++){final int index=i;TextView v=FluxSftpUi.action(activity,labels[i],()->{selected=modes[index];render();changed.run();});v.setTextSize(12);v.setPadding(dp(4),0,dp(4),0);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(48),1);lp.rightMargin=dp(i==2?0:4);row.addView(v,lp);buttons[i]=v;}render();
        }
        void render(){for(int i=0;i<3;i++){boolean active=modes[i].equals(selected);buttons[i].setSelected(active);FluxSftpUi.styleButton(activity,buttons[i],active?FluxSftpUi.BTN_PRIMARY:FluxSftpUi.BTN_SECONDARY,false);buttons[i].setTextSize(12);}}
        boolean password(){return FluxSshAuthMode.PASSWORD.equals(selected);}
        boolean agent(){return FluxSshAuthMode.AGENT.equals(selected);}
    }
    private void editorHeading(LinearLayout card,String title){TextView v=FluxSftpUi.label(activity,title,18,FluxSftpUi.ACCENT);v.setTypeface(null,android.graphics.Typeface.BOLD);v.setPadding(0,0,0,dp(8));card.addView(v);}
    private void editorCheck(LinearLayout card,CheckBox box){box.setTextColor(FluxSftpUi.TEXT);box.setButtonTintList(android.content.res.ColorStateList.valueOf(FluxSftpUi.ACCENT));box.setMinHeight(dp(48));card.addView(box);}
    private EditText editorField(LinearLayout card,String title,String value,int type){
        card.addView(FluxSftpUi.fieldLabel(activity,title));
        EditText input=FluxSftpUi.inputInRow(activity,card,title,value,type);input.setContentDescription(title);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,dp(48));lp.bottomMargin=dp(2);card.addView(input,lp);return input;
    }
    private EditText editorNumber(LinearLayout card,String title,int value){EditText input=editorField(card,title,String.valueOf(value),2);input.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(3)});return input;}
    private void edit(JSONArray profiles,int index) {
        JSONObject p=index<0?FluxSshDefaults.newProfile(activity):profiles.optJSONObject(index); if(p==null)return;
        LinearLayout form=new LinearLayout(activity);FluxSftpUi.form(activity,form);
        LinearLayout server=FluxSftpUi.card(activity,form);editorHeading(server,tr("Подключение","Connection"));
        EditText name=editorField(server,tr("Название профиля","Profile name"),p.optString("name"),1);
        EditText host=editorField(server,tr("Адрес сервера","Server address"),p.optString("host"),17);
        LinearLayout endpointRow=editorRow(server);
        EditText user=editorField(editorColumn(endpointRow,2,8),tr("Пользователь","Username"),p.optString("user"),1);
        EditText port=editorField(editorColumn(endpointRow,1,0),tr("Порт","Port"),String.valueOf(p.optInt("port",22)),2);
        EditText group=editorField(server,tr("Группа","Group"),p.optString("group",""),1);group.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(48)});
        LinearLayout authCard=FluxSftpUi.card(activity,form);editorHeading(authCard,tr("Авторизация","Authentication"));
        java.util.ArrayList<String> keys=new java.util.ArrayList<>(); keys.add("");
        File dir=new File(activity.getFilesDir(),"home/.ssh");
        String[] names=dir.list();
        if(names!=null){for(String candidate:names){File f=identityFile(candidate);if(f!=null && FluxSshKeyImport.isOpenSshKey(f) && !keys.contains(candidate))keys.add(candidate);}java.util.Arrays.sort(names);for(String pub:names){if(pub.endsWith(".pub")){String candidate=pub.substring(0,pub.length()-4);if(identityFile(candidate)!=null && !keys.contains(candidate))keys.add(candidate);}}}
        String selected=p.optString("identity","");
        if(!keys.contains(selected))keys.add(selected);
String selectedJump=p.optString("jump_identity");if(!keys.contains(selectedJump))keys.add(selectedJump);
        java.util.ArrayList<String> labels=new java.util.ArrayList<>(keys);labels.set(0,tr("Не выбран / все ключи агента","None / all agent keys"));
        AuthSelector targetAuth=new AuthSelector(authCard,FluxSshAuthMode.forRole(p,"target"));
        TextView keyLabel=FluxSftpUi.fieldLabel(activity,tr("Ключ","Key"));authCard.addView(keyLabel);Spinner identity=new Spinner(activity);ArrayAdapter<String> adapter=FluxSftpUi.adapter(activity,labels);identity.setAdapter(adapter);identity.setSelection(keys.indexOf(selected));FluxSftpUi.spinner(activity,authCard,identity);
        TextView targetAgentHint=FluxSftpUi.label(activity,tr("Используются ключи локального SSH-агента","Uses local SSH agent identities"),12,FluxSftpUi.MUTED);authCard.addView(targetAgentHint);
        FluxSshProfileCredentials.PasswordField targetPassword=new FluxSshProfileCredentials.PasswordField(activity,authCard,p,"target",tr("Пароль сервера","Server password"),tr("Запомнить пароль сервера","Remember server password"),tr("Пароль сохранён — оставьте пустым","Password saved — leave blank"),tr("Введите новый пароль","Enter new password"),tr("Пароль недоступен — замените или удалите","Password unavailable — replace or remove"));
        CheckBox persistent=new CheckBox(activity);persistent.setText(tr("Восстановление соединения и истории","Restore connection and history"));persistent.setChecked(p.optBoolean("persistent",index<0));
        LinearLayout advancedCard=FluxSftpUi.card(activity,form);LinearLayout settings=new LinearLayout(activity);settings.setOrientation(android.widget.LinearLayout.VERTICAL);
        TextView advanced=FluxSftpUi.action(activity,tr("Расширенные настройки  +","Advanced settings  +"),()->{});advancedCard.addView(advanced);advancedCard.addView(settings);settings.setVisibility(android.view.View.GONE);
        advanced.setOnClickListener(v->{boolean open=settings.getVisibility()!=android.view.View.VISIBLE;settings.setVisibility(open?android.view.View.VISIBLE:android.view.View.GONE);advanced.setText(open?tr("Расширенные настройки  −","Advanced settings  −"):tr("Расширенные настройки  +","Advanced settings  +"));});editorCheck(settings,persistent);
        EditText tmuxSession=editorField(settings,tr("Имя tmux-сессии (совместимо с Desktop)","Tmux session name (Desktop compatible)"),p.optString("tmux_session",""),1);
        tmuxSession.setHint(FluxSyncProfile.defaultTmuxSession(p.optString("name","")));tmuxSession.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(48)});
        EditText retries=editorNumber(settings,tr("Попытки переподключения (0–10)","Reconnect attempts (0–10)"),sshOption(p,"retries",5,0,10));
        retries.setEnabled(persistent.isChecked());tmuxSession.setEnabled(persistent.isChecked());persistent.setOnCheckedChangeListener((v,checked)->{retries.setEnabled(checked);tmuxSession.setEnabled(checked);});
        TextView retryHint=new TextView(activity);retryHint.setText(tr("0 — без автоматических повторов. Только для tmux.","0 disables automatic retries. Applies to tmux only."));retryHint.setTextSize(12);retryHint.setTextColor(FluxSftpUi.MUTED);settings.addView(retryHint);
        EditText keepalive=editorNumber(settings,tr("KeepAlive, сек. (5–120)","KeepAlive, sec. (5–120)"),sshOption(p,"keepalive",30,5,120));
        EditText timeout=editorNumber(settings,tr("Тайм-аут подключения, сек. (3–60)","Connect timeout, sec. (3–60)"),sshOption(p,"connect_timeout",10,3,60));
        LinearLayout jumpCard=FluxSftpUi.card(activity,form);editorHeading(jumpCard,"ProxyJump");CheckBox jumpEnabled=new CheckBox(activity);jumpEnabled.setText(tr("Подключение через ProxyJump","Connect via ProxyJump"));jumpEnabled.setChecked(p.optBoolean("jump_enabled"));editorCheck(jumpCard,jumpEnabled);LinearLayout jumpDetails=new LinearLayout(activity);jumpDetails.setOrientation(android.widget.LinearLayout.VERTICAL);jumpCard.addView(jumpDetails);
EditText jumpHost=editorField(jumpDetails,tr("Адрес посредника","Jump host"),p.optString("jump_host"),17);
LinearLayout jumpRow=editorRow(jumpDetails);
EditText jumpUser=editorField(editorColumn(jumpRow,2,8),tr("Пользователь","Username"),p.optString("jump_user"),1);
EditText jumpPort=editorField(editorColumn(jumpRow,1,0),tr("Порт","Port"),String.valueOf(p.optInt("jump_port",22)),2);
AuthSelector jumpAuth=new AuthSelector(jumpDetails,FluxSshAuthMode.forRole(p,"jump"));TextView jl=FluxSftpUi.fieldLabel(activity,tr("Ключ посредника","Jump key"));jumpDetails.addView(jl);Spinner jumpIdentity=new Spinner(activity);jumpIdentity.setAdapter(adapter);jumpIdentity.setSelection(keys.indexOf(selectedJump));FluxSftpUi.spinner(activity,jumpDetails,jumpIdentity);
        FluxSshProfileCredentials.PasswordField jumpPassword=new FluxSshProfileCredentials.PasswordField(activity,jumpDetails,p,"jump",tr("Пароль посредника","Jump password"),tr("Запомнить пароль посредника","Remember jump password"),tr("Пароль сохранён — оставьте пустым","Password saved — leave blank"),tr("Введите пароль посредника","Enter jump password"),tr("Пароль недоступен — замените или удалите","Password unavailable — replace or remove"));
        Runnable refreshPasswords=()->{
            boolean supported=android.os.Build.VERSION.SDK_INT>=23;
            int ti=Math.max(0,identity.getSelectedItemPosition()),ji=Math.max(0,jumpIdentity.getSelectedItemPosition());
            identity.setVisibility(targetAuth.password()?android.view.View.GONE:android.view.View.VISIBLE);keyLabel.setVisibility(targetAuth.password()?android.view.View.GONE:android.view.View.VISIBLE);
            targetAgentHint.setVisibility(targetAuth.agent()?android.view.View.VISIBLE:android.view.View.GONE);
            targetPassword.mode(targetAuth.password()?"":keys.get(ti),supported&&!targetAuth.agent()&&(targetAuth.password()||ti>0));
            jumpIdentity.setVisibility(jumpAuth.password()?android.view.View.GONE:android.view.View.VISIBLE);jl.setVisibility(jumpAuth.password()?android.view.View.GONE:android.view.View.VISIBLE);
            jumpPassword.mode(jumpAuth.password()?"":keys.get(ji),supported&&jumpEnabled.isChecked()&&!jumpAuth.agent()&&(jumpAuth.password()||ji>0));
            jumpDetails.setVisibility(jumpEnabled.isChecked()?android.view.View.VISIBLE:android.view.View.GONE);
        };
        android.widget.AdapterView.OnItemSelectedListener passwordSelection=new android.widget.AdapterView.OnItemSelectedListener(){public void onItemSelected(android.widget.AdapterView<?> parent,android.view.View view,int position,long id){refreshPasswords.run();}public void onNothingSelected(android.widget.AdapterView<?> parent){refreshPasswords.run();}};
        identity.setOnItemSelectedListener(passwordSelection);jumpIdentity.setOnItemSelectedListener(passwordSelection);targetAuth.changed=refreshPasswords;jumpAuth.changed=refreshPasswords;jumpEnabled.setOnCheckedChangeListener((v,c)->refreshPasswords.run());refreshPasswords.run();
form.removeView(advancedCard);form.addView(advancedCard);TextView security=new TextView(activity);security.setText(tr("Пароли хранятся в зашифрованном виде. Проверка ключей обязательна. Сохранённые пароли используются для SSH, SFTP и Workspace.","Passwords are encrypted. Host key verification is mandatory. Saved passwords are used for SSH, SFTP and Workspace."));security.setTextColor(0xFF34D399);security.setTextSize(12);security.setPadding(0,dp(16),0,0);form.addView(security);
        ScrollView scroll=FluxSftpUi.scroll(activity,form);
        FluxUi ui=new FluxUi(activity);FluxUi.Screen editor=ui.screen(index<0?tr("Новый SSH-профиль","New SSH profile"):tr("Редактирование профиля","Edit profile"));android.app.Dialog dialog=editor.dialog;editor.root.removeView(editor.scroll);editor.root.addView(scroll,1,new LinearLayout.LayoutParams(-1,0,1));dialog.setOnDismissListener(v->{targetPassword.clear();jumpPassword.clear();if(!activity.isFinishing()&&!activity.isDestroyed())show();});editor.action(tr("Сохранить профиль","Save profile"),true,()->{
            try {
                String n=name.getText().toString().trim(),h=host.getText().toString().trim(),u=user.getText().toString().trim(); int pr=Integer.parseInt(port.getText().toString().trim());
                if(!valid(n,h,u,pr)){message("Проверьте название, адрес, пользователя и порт");return;}
                String groupName=group.getText().toString().trim();
                if(groupName.length()>48||groupName.matches(".*[\\p{Cntrl}].*")){message(tr("Некорректная группа","Invalid group"));return;}
                String tmuxName=tmuxSession.getText().toString().trim();
                if(persistent.isChecked()){
                    if(tmuxName.isEmpty())tmuxName=FluxSyncProfile.defaultTmuxSession(n);
                    if(!FluxSyncProfile.SESSION.matcher(tmuxName).matches()){message(tr("Некорректное имя tmux-сессии","Invalid tmux session name"));return;}
                }else tmuxName="";
                JSONObject item=new JSONObject(p.toString()).put("name",n).put("host",h).put("user",u).put("port",pr).put("persistent",persistent.isChecked()).put("native_tmux",persistent.isChecked()).put("group",groupName).put("tmux_session",tmuxName);
                String chosen=targetAuth.password()?"":keys.get(Math.max(0,identity.getSelectedItemPosition()));
                if(!FluxSshAuthMode.valid(targetAuth.selected,chosen)){message(tr("Выберите SSH-ключ","Select an SSH key"));return;}
                if(!chosen.isEmpty() && identityFile(chosen)==null){message("Выбранный ключ недоступен");return;}
                int retryCount=Integer.parseInt(retries.getText().toString().trim()),keepaliveSeconds=Integer.parseInt(keepalive.getText().toString().trim()),timeoutSeconds=Integer.parseInt(timeout.getText().toString().trim());
                if(retryCount<0||retryCount>10||keepaliveSeconds<5||keepaliveSeconds>120||timeoutSeconds<3||timeoutSeconds>60){message(tr("Проверьте диапазоны настроек SSH","Check SSH settings ranges"));return;}
                item.put("retries",retryCount).put("keepalive",keepaliveSeconds).put("connect_timeout",timeoutSeconds);
                item.put("identity",chosen).put("auth_mode",targetAuth.selected).put("use_agent",targetAuth.agent());
String jh=jumpHost.getText().toString().trim(),ju=jumpUser.getText().toString().trim();int jp=jumpEnabled.isChecked()?Integer.parseInt(jumpPort.getText().toString().trim()):22;
if(jumpEnabled.isChecked()&&!valid("ProxyJump",jh,ju,jp)){message(tr("Проверьте настройки посредника","Check jump host settings"));return;}
item.put("jump_enabled",jumpEnabled.isChecked()).put("jump_host",jh).put("jump_user",ju).put("jump_port",jp);
                String jk=jumpAuth.password()?"":keys.get(Math.max(0,jumpIdentity.getSelectedItemPosition()));if(jumpEnabled.isChecked()&&!FluxSshAuthMode.valid(jumpAuth.selected,jk)){message(tr("Выберите SSH-ключ посредника","Select a jump key"));return;}if(jumpEnabled.isChecked()&&!jk.isEmpty()&&identityFile(jk)==null){message(tr("Ключ посредника недоступен","Jump key unavailable"));return;}item.put("jump_identity",jk).put("jump_auth_mode",jumpAuth.selected);
JSONArray updated=new JSONArray(profiles.toString());
                if(index<0)item.remove("history_id");FluxCodexHistoryIdentity.ensure(item);
                if(index<0)updated.put(item);else updated.put(index,item);
                boolean sameRoute=FluxSshProfileCredentials.route(p).equals(FluxSshProfileCredentials.route(item));
                String passwordError=tr("Введите новый пароль и включите сохранение либо очистите поле и отключите сохранение","Enter a new password and enable saving, or clear the field and disable saving");
                if(!targetPassword.validate(item,sameRoute,passwordError)||!jumpPassword.validate(item,sameRoute,passwordError))return;
                boolean rotate;
                try{rotate=FluxSshProfileCredentials.stageEditor(activity,p,item,targetPassword,jumpPassword);}catch(Exception e){message(tr("Ошибка защищённого хранилища. Профиль не изменён","Secure storage error. Profile unchanged"));return;}
                if(save(updated)){if(index>=0&&rotate&&!FluxSshProfileCredentials.retire(activity,p))message(tr("Не удалось удалить старые зашифрованные записи","Could not remove old encrypted records"));dialog.dismiss();}
                else if(rotate&&!FluxSshProfileCredentials.retire(activity,item))message(tr("Ошибка удаления временных записей","Temporary credential cleanup failed"));
            }catch(Exception e){message("Некорректные данные профиля");}
        });editor.show();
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
            JSONArray profiles=loadHistoryProfiles();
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
            new FluxSftpUi.StyledBuilder(activity).setTitle("Недавние подключения").setMessage("Здесь появятся последние запущенные SSH-сессии").setPositiveButton("SSH-серверы",(d,w)->show()).setNegativeButton("Закрыть",null).show();
            return;
        }
        int count=Math.min(items.size(),10);
        String[] labels=new String[count];
        java.text.DateFormat format=java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT,java.text.DateFormat.SHORT);
        for(int i=0;i<count;i++){
            JSONObject p=items.get(i);
            labels[i]=p.optString("name")+" — "+p.optString("host")+":"+p.optInt("port")+"\n"+format.format(new java.util.Date(lastOpened(p)));
        }
        new FluxSftpUi.StyledBuilder(activity).setTitle("Недавние подключения").setItems(labels,(d,i)->connect(items.get(i))).setPositiveButton("Все серверы",(d,w)->show()).setNegativeButton("Закрыть",null).show();
    }

    void showSftp() {
        try {
            JSONArray profiles=loadHistoryProfiles();
            if(profiles.length()==0){
                new FluxSftpUi.StyledBuilder(activity).setTitle("SFTP").setMessage("Сначала добавьте SSH-сервер").setPositiveButton("Добавить",(d,w)->edit(profiles,-1)).setNegativeButton("Отмена",null).show();
                return;
            }
            showServerCards(profiles,"SFTP",-2);
        }catch(Exception e){message("Не удалось прочитать профили SSH");}
    }

    void showWorkspace(int tab){
        if(tab< -1||tab>3)throw new IllegalArgumentException("Invalid workspace tab");
        try{JSONArray profiles=loadHistoryProfiles();String title=tab==0?tr("Мониторинг","Monitoring"):tab==1?tr("Контейнеры","Containers"):tab==3?tr("Tmux-сессии","Tmux sessions"):tr("Редактор кода","Code editor");
        if(profiles.length()==0){new FluxSftpUi.StyledBuilder(activity).setTitle(title).setMessage(tr("Сначала добавьте SSH-сервер","Add an SSH server first")).setPositiveButton(tr("Добавить","Add"),(d,i)->edit(profiles,-1)).setNegativeButton(tr("Отмена","Cancel"),null).show();return;}
        showServerCards(profiles,title,tab);
        }catch(Exception e){message(tr("Не удалось прочитать профили SSH","Cannot read SSH profiles"));}
    }
    void showCodex(){
        if(FluxCodexUi.reopen(activity))return;
        try{
            JSONArray profiles=loadHistoryProfiles();
            if(profiles.length()==0){new FluxSftpUi.StyledBuilder(activity).setTitle("Flux AI").setMessage(tr("Сначала добавьте SSH-сервер","Add an SSH server first")).setPositiveButton(tr("Добавить","Add"),(d,i)->edit(profiles,-1)).setNeutralButton(tr("Инструкция","Setup guide"),(d,i)->FluxCodexSetupUi.show(activity)).setNegativeButton(tr("Отмена","Cancel"),null).show();return;}
            showServerCards(profiles,"Flux AI",4);
        }catch(Exception e){message(tr("Не удалось прочитать профили SSH","Cannot read SSH profiles"));}
    }

    private void showServerCards(JSONArray profiles,String title,int tab)throws org.json.JSONException{
        LinearLayout body=new LinearLayout(activity);FluxSftpUi.form(activity,body);
        TextView subtitle=FluxSftpUi.label(activity,tr("Выберите SSH-сервер","Choose SSH server"),14,FluxSftpUi.MUTED);subtitle.setPadding(0,0,0,dp(12));body.addView(subtitle);
        AlertDialog dialog=new FluxSftpUi.StyledBuilder(activity).setTitle(title).setView(FluxSftpUi.scroll(activity,body)).setNegativeButton(tr("Отмена","Cancel"),null).create();
        if(tab==4){FluxUi guideUi=new FluxUi(activity);LinearLayout guide=guideUi.card(body);guide.addView(guideUi.button(tr("Как подключить Codex","How to connect Codex"),false,()->FluxCodexSetupUi.show(activity)));guide.addView(guideUi.text(tr("Установка, авторизация и настройка SSH","Installation, sign-in and SSH setup"),12,guideUi.p.muted));}
        for(int i=0;i<profiles.length();i++){
            JSONObject profile=profiles.getJSONObject(i);LinearLayout tile=FluxSftpUi.card(activity,body);tile.setOrientation(LinearLayout.HORIZONTAL);tile.setGravity(android.view.Gravity.CENTER_VERTICAL);tile.setBackground(FluxSftpUi.ripple(activity,FluxSftpUi.SURFACE));tile.setFocusable(true);
            android.widget.ImageView icon=FluxSftpUi.image(activity,com.termux.R.drawable.ic_flux_ui_server,FluxSftpUi.ACCENT);icon.setBackground(FluxSftpUi.shape(activity,0xFF20352F,12));icon.setPadding(dp(10),dp(10),dp(10),dp(10));tile.addView(icon,new LinearLayout.LayoutParams(dp(44),dp(44)));
            LinearLayout info=new LinearLayout(activity);info.setOrientation(android.widget.LinearLayout.VERTICAL);info.setPadding(dp(12),0,dp(6),0);TextView profileName=FluxSftpUi.label(activity,profile.optString("name"),15,FluxSftpUi.TEXT);profileName.setTypeface(null,android.graphics.Typeface.BOLD);profileName.setMaxLines(2);info.addView(profileName);
            TextView address=FluxSftpUi.label(activity,profile.optString("host")+":"+profile.optInt("port",22),12,FluxSftpUi.MUTED);address.setPadding(0,dp(4),0,0);info.addView(address);
            if(profile.optBoolean("jump_enabled")){TextView route=FluxSftpUi.label(activity,"ProxyJump",11,FluxSftpUi.ACCENT);route.setPadding(0,dp(4),0,0);info.addView(route);}
            tile.addView(info,new LinearLayout.LayoutParams(0,-2,1));tile.addView(FluxSftpUi.label(activity,"›",22,FluxSftpUi.MUTED));tile.setOnClickListener(v->{dialog.dismiss();if(tab==-2)connectSftp(profile);else connectGraphical(profile,tab);});
        }
        dialog.show();FluxSftpUi.style(activity,dialog);
    }

    private void connectSftp(JSONObject p){if(p==null)return;FluxSftpUi.mode(activity,(d,w)->{if(w==1)connectSftpConsole(p);else connectGraphical(p,-1);});}
    private void connectGraphical(JSONObject p,int workspaceTab){connectGraphical(p,workspaceTab,true);}
    private void connectGraphical(JSONObject p,int workspaceTab,boolean allowSaved){if(p==null)return;
String jump=jumpSpec(p);if(jump==null){message(tr("Некорректный посредник","Invalid jump host"));return;}
                String host=p.optString("host"),user=p.optString("user"),name=p.optString("name");
                int port=p.optInt("port",-1);
                if(!valid(name,host,user,port)){message(tr("Некорректный профиль","Invalid profile"));return;}
                File key=null;String identity=p.optString("identity","");
                if(!identity.isEmpty()){key=identityFile(identity);if(key==null){message(tr("SSH-ключ недоступен","SSH key unavailable"));return;}}
                File known=new File(activity.getFilesDir(),"home/.ssh/known_hosts");
                if(!known.isFile()||!known.canRead()){message(tr("Сначала проверьте ключ сервера через обычный SSH","Verify the server host key through standard SSH first"));return;}
                String jk=p.optString("jump_identity");File jumpKey=jump.isEmpty()||jk.isEmpty()?null:identityFile(jk);if(!jump.isEmpty()&&!jk.isEmpty()&&jumpKey==null){message(tr("Ключ посредника недоступен","Jump key unavailable"));return;}
chooseSftpAuthentication(p,name,host,user,port,sshOption(p,"keepalive",30,5,120),sshOption(p,"connect_timeout",10,3,60),known,key,jump.isEmpty()?null:p.optString("jump_host"),p.optString("jump_user"),p.optInt("jump_port",22),jumpKey,jump.isEmpty()?null:jumpAlias(user+"@"+host,port,jump),FluxSshAuthMode.agent(p,"target")?new File(agentSocket()):null,!jump.isEmpty()&&FluxSshAuthMode.agent(p,"jump")?new File(agentSocket()):null,workspaceTab,allowSaved);
    }
    private void connectSftpConsole(JSONObject p){connectSftpConsole(p,true);}
    private void connectSftpConsole(JSONObject p,boolean allowSaved) {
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
        String jump=jumpSpec(p);if(jump==null){message("Invalid ProxyJump");return;}
if(!jump.isEmpty()){String jk=p.optString("jump_identity");File jumpKey=jk.isEmpty()?null:identityFile(jk);if(!jk.isEmpty()&&jumpKey==null){message(tr("Ключ посредника недоступен","Jump key unavailable"));return;}args.set(args.indexOf("StrictHostKeyChecking=ask"),"StrictHostKeyChecking=yes");String proxy="ssh "+(p.optBoolean("use_agent")?"-o IdentityAgent="+agentSocket()+" ":"")+(jumpKey==null?"":"-o IdentitiesOnly=yes -i "+jumpKey.getAbsolutePath()+" ")+"-F /dev/null -a -o ForwardAgent=no -o StrictHostKeyChecking=yes -o PermitLocalCommand=no -o ConnectTimeout=10 -p "+p.optInt("jump_port",22)+" -l "+p.optString("jump_user")+" -W "+host+":"+port+" "+p.optString("jump_host");args.addAll(java.util.Arrays.asList("-F","/dev/null","-o","ForwardAgent=no","-o","HostKeyAlias="+jumpAlias(user+"@"+host,port,jump),"-o","ProxyCommand="+proxy));}
args.addAll(java.util.Arrays.asList("-o","ForwardAgent=no"));if(p.optBoolean("use_agent"))args.addAll(java.util.Arrays.asList("-o","IdentityAgent="+agentSocket()));args.add(user+"@"+host);
        FluxSshAskpassLaunch.Prepared automatic=null;
        if(allowSaved||FluxSshAuthMode.explicit(p)){
            try{
                File key=identity.isEmpty()?null:identityFile(identity);
                File jumpKey=jump.isEmpty()||p.optString("jump_identity").isEmpty()?null:identityFile(p.optString("jump_identity"));
                String alias=jump.isEmpty()?null:jumpAlias(user+"@"+host,port,jump);
                automatic=FluxSshAskpassLaunch.prepareSftp(activity,p,new File(executable.getParentFile(),"ssh"),key,jumpKey,alias,sshOption(p,"keepalive",30,5,120),sshOption(p,"connect_timeout",10,3,60),allowSaved);
            }catch(Exception error){message(tr("Автоавторизация SFTP недоступна. Используйте ручное подключение.","SFTP automatic authentication unavailable. Use manual connection."));return;}
        }
        activity.getDrawer().closeDrawers();
        com.termux.terminal.TerminalSession launched=activity.getTermuxTerminalSessionClient().addNewCommandSession(automatic==null?executable.getAbsolutePath():automatic.executable.getAbsolutePath(),automatic==null?args.toArray(new String[0]):automatic.arguments,false,"SFTP: "+name,null);
        if(automatic!=null)FluxSshAskpassLaunch.bind(launched,automatic);
        if(launched!=null)FluxNavigationStack.exit(activity);
    }

    void reconnectFinished(com.termux.terminal.TerminalSession session){
        if(activity.getCurrentSession()!=session||activity.getTermuxService()==null||activity.getTermuxService().getTermuxSessionForTerminalSession(session)==null)return;
        String snapshot=FluxSshStatus.reconnectProfile(session);
        if(snapshot==null){message(tr("Сессия ещё работает","Session is still running"));return;}
        try{connect(new JSONObject(snapshot));}catch(JSONException e){message(tr("Профиль подключения недоступен","Connection profile unavailable"));}
    }
    private String agentSocket(){return new File(activity.getFilesDir(),"home/.ssh/fluxshell-agent/agent.sock").getAbsolutePath();}
    private boolean agentWrapperReady(File f){try(java.io.BufferedReader r=new java.io.BufferedReader(new java.io.FileReader(f))){String l;while((l=r.readLine())!=null)if(l.contains("--agent) agent=1; shift;;"))return true;}catch(java.io.IOException e){}return false;}
    private String jumpSpec(JSONObject p){if(!p.optBoolean("jump_enabled"))return "";String h=p.optString("jump_host"),u=p.optString("jump_user");int port=p.optInt("jump_port",22);return valid("ProxyJump",h,u,port)?u+"@"+h+":"+port:null;}
private String jumpAlias(String target,int port,String jump){try{return "flux-jump-"+android.util.Base64.encodeToString(java.security.MessageDigest.getInstance("SHA-256").digest((jump+"|"+target+":"+port).getBytes(java.nio.charset.StandardCharsets.UTF_8)),11);}catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}}
private boolean nativeWrapperReady(File f){
        if(!f.canExecute()||f.length()>32768)return false;
        boolean option=false,begin=false,end=false,foreground=false;
        try(java.io.BufferedReader r=new java.io.BufferedReader(new java.io.FileReader(f))){String l;while((l=r.readLine())!=null){option|=l.contains("--native-tmux");begin|=l.contains("native_marker BEGIN");end|=l.contains("native_marker END");foreground|=l.contains("timeout --foreground");}}catch(java.io.IOException e){return false;}
        return option&&begin&&end&&foreground;
    }
private void connect(JSONObject p){connect(p,true);}
private void connect(JSONObject p,boolean allowSavedCredentials) {
        String name=p.optString("name"),host=p.optString("host"),user=p.optString("user"); int port=p.optInt("port",-1);
        if(!valid(name,host,user,port)){message("Некорректный профиль SSH");return;}
        if(activity.getTermuxService()==null || activity.getTermuxTerminalSessionClient()==null){message("Терминал ещё не готов");return;}
        boolean persistent=p.optBoolean("persistent");
        boolean nativeTmux=persistent;
        final String boundProfile;
        try{boundProfile=new JSONObject(p.toString()).put("native_tmux",nativeTmux).toString();}catch(org.json.JSONException e){message(tr("Некорректный профиль SSH","Invalid SSH profile"));return;}
String jump=jumpSpec(p);if(jump==null){message(tr("Некорректный посредник","Invalid jump host"));return;}
        int retryCount=sshOption(p,"retries",5,0,10),keepaliveSeconds=sshOption(p,"keepalive",30,5,120),timeoutSeconds=sshOption(p,"connect_timeout",10,3,60);
        File executable=new File("/data/data/com.fluxshell/files/usr/bin",(persistent||!jump.isEmpty())?"flux-ssh":"ssh");
        if(!executable.canExecute()){message("Необходимо установить OpenSSH и flux-ssh");return;}
        String target=user+"@"+host;
        String tmuxSession=FluxSyncProfile.effectiveTmuxSession(name,persistent,p.optString("tmux_session",""));
        String identity=p.optString("identity","");
        String identityPath=null;
        if(!identity.isEmpty()){
            File key=identityFile(identity);
            if(key==null){message("SSH-ключ недоступен");return;}
            identityPath=key.getAbsolutePath();
        }
        String jumpKeyPath=null;
        if(!jump.isEmpty()){
            String jk=p.optString("jump_identity");
            if(!jk.isEmpty()){
                File jumpKey=identityFile(jk);
                if(jumpKey==null){message(tr("Ключ посредника недоступен","Jump key unavailable"));return;}
                jumpKeyPath=jumpKey.getAbsolutePath();
            }
        }
        boolean explicitAuth=FluxSshAuthMode.explicit(p);
        if(explicitAuth&&(FluxSshAuthMode.agent(p,"target")||(!jump.isEmpty()&&FluxSshAuthMode.agent(p,"jump")))&&!FluxSftpBrowser.agentAvailable(new File(agentSocket()))){message(tr("SSH-агент не запущен. Проверьте способ авторизации.","SSH agent unavailable. Check authentication method."));return;}
        if(persistent){
            com.termux.terminal.TerminalSession existing=FluxSshStatus.findRunning(activity.getTermuxService(),target,port,p);
            if(existing!=null){
                activity.getDrawer().closeDrawers();
                activity.getTermuxTerminalSessionClient().setCurrentSession(existing);
                activity.refreshFluxSshStatus();
                FluxNavigationStack.exit(activity);
                return;
            }
        }
        if((persistent||!jump.isEmpty()) && !FluxPackageMigration.requireStatusSupport(activity)) return;
        if(p.optBoolean("use_agent")&&(persistent||!jump.isEmpty())&&!agentWrapperReady(executable)){message(tr("Требуется обновление flux-ssh","Update flux-ssh first"));return;}
        if(nativeTmux&&!nativeWrapperReady(executable)){message(tr("Для Native tmux требуется обновление flux-ssh","Native tmux requires an updated flux-ssh"));return;}
        String stateId=null;
        String nativeToken=null;
        String[] args;
        if(persistent||!jump.isEmpty()){
            String alias=jump.isEmpty()?null:jumpAlias(target,port,jump);
            if(persistent) stateId=java.util.UUID.randomUUID().toString();
            if(nativeTmux) nativeToken=java.util.UUID.randomUUID().toString().replace("-","");
            args=FluxSshLaunch.build(p,target,port,tmuxSession,jump,identityPath,jumpKeyPath,alias,retryCount,keepaliveSeconds,timeoutSeconds,stateId,nativeToken);
        }else{
            args=new String[]{"-t","-o","StrictHostKeyChecking=ask","-o","ServerAliveInterval="+keepaliveSeconds,"-o","ServerAliveCountMax=3","-o","ConnectTimeout="+timeoutSeconds,"-p",String.valueOf(port),target};
            if(identityPath!=null)args=new String[]{"-t","-o","StrictHostKeyChecking=ask","-o","IdentitiesOnly=yes","-i",identityPath,"-o","ServerAliveInterval="+keepaliveSeconds,"-o","ServerAliveCountMax=3","-o","ConnectTimeout="+timeoutSeconds,"-p",String.valueOf(port),target};
            java.util.ArrayList<String> aa=new java.util.ArrayList<>(java.util.Arrays.asList(args));
            aa.addAll(0,java.util.Arrays.asList("-a","-o","ForwardAgent=no"));
            if(p.optBoolean("use_agent"))aa.addAll(0,java.util.Arrays.asList("-o","IdentityAgent="+agentSocket()));
            args=aa.toArray(new String[0]);
        }
        FluxTmuxNegotiator nativeTransport=null;
        if(nativeTmux){
            if(args.length==0||!args[0].equals("--native-tmux"))throw new IllegalStateException("Invalid native tmux arguments");
            nativeTransport=new FluxTmuxNegotiator(nativeToken);
        }
        FluxSshAskpassLaunch.Prepared automatic=null;
        if(allowSavedCredentials||(!persistent&&explicitAuth)){
            try{File savedKey=identity.isEmpty()?null:identityFile(identity),savedJumpKey=jump.isEmpty()||p.optString("jump_identity").isEmpty()?null:identityFile(p.optString("jump_identity"));String savedAlias=jump.isEmpty()?null:jumpAlias(target,port,jump);automatic=persistent?FluxSshAskpassLaunch.preparePersistent(activity,p,executable,args,savedKey,savedJumpKey,savedAlias):FluxSshAskpassLaunch.prepare(activity,p,new File(executable.getParentFile(),"ssh"),savedKey,savedJumpKey,savedAlias,keepaliveSeconds,timeoutSeconds,allowSavedCredentials);}
            catch(Exception e){message(tr("Автоавторизация недоступна. Выберите подключение вручную","Automatic authentication unavailable. Choose manual connection"));return;}
            if(automatic!=null){executable=automatic.executable;args=automatic.arguments;}
        }
        activity.getDrawer().closeDrawers(); com.termux.terminal.TerminalSession before=activity.getCurrentSession(); int countBefore=activity.getTermuxService().getTermuxSessionsSize(); com.termux.terminal.TerminalSession launched=activity.getTermuxTerminalSessionClient().addNewCommandSession(executable.getAbsolutePath(),args,false,name,nativeTransport);
        if(automatic!=null)FluxSshAskpassLaunch.bind(launched,automatic);
        if(launched!=null)FluxNavigationStack.exit(activity);
        if(activity.getTermuxService()!=null&&activity.getTermuxService().getTermuxSessionsSize()>countBefore&&activity.getCurrentSession()!=null&&activity.getCurrentSession()!=before){prefs.edit().putLong(recentKey(p),System.currentTimeMillis()).apply(); if(stateId!=null){FluxSshStatus.bind(activity.getCurrentSession(),stateId,target,port,boundProfile);activity.refreshFluxSshStatus();}}
    }
 private void chooseSftpAuthentication(JSONObject profile,String name,String host,String user,int port,int keepalive,int timeout,File known,File key,String jumpHost,String jumpUser,int jumpPort,File jumpKey,String alias,File defaultAgent,File defaultJumpAgent,int workspaceTab,boolean allowSaved){
  if((defaultAgent!=null&&!FluxSftpBrowser.agentAvailable(defaultAgent))||(defaultJumpAgent!=null&&!FluxSftpBrowser.agentAvailable(defaultJumpAgent))){
   message(tr("SSH-агент не запущен. Выберите способ авторизации.","SSH agent is not running. Choose authentication method."));
   if(!FluxSftpBrowser.agentAvailable(defaultAgent))defaultAgent=null;if(!FluxSftpBrowser.agentAvailable(defaultJumpAgent))defaultJumpAgent=null;allowSaved=false;
  }
  Runnable manual=()->chooseSftpAuthentication(profile,name,host,user,port,keepalive,timeout,known,key,jumpHost,jumpUser,jumpPort,jumpKey,alias,null,null,workspaceTab,false);
  if(allowSaved){
   FluxSftpBrowser browser=new FluxSftpBrowser(activity,name,host,user,port,keepalive,timeout,known,key,jumpHost,jumpUser,jumpPort,jumpKey,alias,defaultAgent).withJumpAgent(jumpHost==null?null:defaultJumpAgent).withWorkspaceTab(workspaceTab).withCredentialProfile(profile.toString()).withManualAuthentication(manual);
   if(!browser.trySavedAuthentication())browser.authenticate();
   return;
  }
  android.widget.LinearLayout form=new android.widget.LinearLayout(activity);form.setOrientation(android.widget.LinearLayout.VERTICAL);form.setPadding(24,16,24,16);
  android.widget.Spinner[] modes=new android.widget.Spinner[2];android.widget.Spinner[] selectors=new android.widget.Spinner[2];
  java.util.ArrayList<File> files=new java.util.ArrayList<>();files.add(null);
  if(key!=null)files.add(key);if(jumpKey!=null&&!files.contains(jumpKey))files.add(jumpKey);
  File[] candidates=known.getParentFile().listFiles();
  if(candidates!=null)for(File f:candidates){File candidate=identityFile(f.getName());if(candidate==null||!candidate.isFile()||files.contains(candidate))continue;try(java.io.FileInputStream in=new java.io.FileInputStream(candidate)){byte[] buf=new byte[80];int n=in.read(buf);if(n>0){String h=new String(buf,0,n,java.nio.charset.StandardCharsets.US_ASCII);if(h.startsWith("-----BEGIN ")&&h.contains("PRIVATE KEY-----")||h.startsWith("PuTTY-User-Key-File-"))files.add(candidate);}}catch(java.io.IOException ignored){}}
  java.util.ArrayList<String> labels=new java.util.ArrayList<>();labels.add(tr("Не выбран / все ключи агента","None / all agent keys"));for(int i=1;i<files.size();i++)labels.add(files.get(i).getName());
  File[] defaults={key,jumpKey};String[] hosts={user+"@"+host+":"+port,jumpUser+"@"+jumpHost+":"+jumpPort};
  FluxSftpUi.form(activity,form);
  for(int i=0;i<(jumpHost==null?1:2);i++){
   final int index=i;android.widget.LinearLayout card=FluxSftpUi.card(activity,form);android.widget.TextView heading=FluxSftpUi.label(activity,i==0?tr("Конечный сервер","Target server"):tr("Промежуточный сервер","Jump server"),16,FluxSftpUi.ACCENT);heading.setTypeface(null,android.graphics.Typeface.BOLD);card.addView(heading);card.addView(FluxSftpUi.label(activity,hosts[i],13,FluxSftpUi.MUTED));card.addView(FluxSftpUi.label(activity,tr("Способ авторизации","Authentication method"),12,FluxSftpUi.TEXT));
   modes[i]=new android.widget.Spinner(activity);modes[i].setAdapter(FluxSftpUi.adapter(activity,java.util.Arrays.asList(tr("Пароль сервера","Server password"),tr("SSH-ключ","SSH key"),"SSH Agent")));modes[i].setSelection((i==0?defaultAgent:defaultJumpAgent)!=null?2:defaults[i]!=null?1:0);FluxSftpUi.spinner(activity,card,modes[i]);
   selectors[i]=new android.widget.Spinner(activity);selectors[i].setAdapter(FluxSftpUi.adapter(activity,labels));selectors[i].setSelection(Math.max(0,files.indexOf(defaults[i])));FluxSftpUi.spinner(activity,card,selectors[i]);selectors[i].setVisibility(modes[i].getSelectedItemPosition()==0?android.view.View.GONE:android.view.View.VISIBLE);
   modes[i].setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){public void onItemSelected(android.widget.AdapterView<?> parent,android.view.View view,int position,long id){selectors[index].setVisibility(position==0?android.view.View.GONE:android.view.View.VISIBLE);}public void onNothingSelected(android.widget.AdapterView<?> parent){}});
  }
  form.addView(FluxSftpUi.label(activity,tr("Ключи серверов проверяются. Можно использовать сохранённые пароли профиля.","Host keys are verified. Saved profile passwords can be used."),12,FluxSftpUi.MUTED));
  android.widget.ScrollView scroll=new android.widget.ScrollView(activity);scroll.addView(form);
  AlertDialog dialog=new FluxSftpUi.StyledBuilder(activity).setTitle(workspaceTab<0?tr("Авторизация SFTP","SFTP authentication"):tr("Авторизация SSH","SSH authentication")).setView(scroll).setNegativeButton(android.R.string.cancel,null).setPositiveButton(tr("Далее","Continue"),null).create();dialog.show();FluxSftpUi.style(activity,dialog);dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{int a=modes[0].getSelectedItemPosition();int b=jumpHost==null?0:modes[1].getSelectedItemPosition();File k=a==0?null:files.get(selectors[0].getSelectedItemPosition());File j=b==0?null:files.get(selectors[1].getSelectedItemPosition());if((a==1&&k==null)||(b==1&&j==null)){message(tr("Выберите SSH-ключ","Select an SSH key"));return;}File socket=new File(agentSocket());if((a==2||b==2)&&!FluxSftpBrowser.agentAvailable(socket)){message(tr("Сначала запустите SSH-агент или выберите пароль либо ключ","Start SSH agent or choose password or key"));return;}dialog.dismiss();new FluxSftpBrowser(activity,name,host,user,port,keepalive,timeout,known,k,jumpHost,jumpUser,jumpPort,j,alias,a==2?socket:null).withJumpAgent(b==2?socket:null).withWorkspaceTab(workspaceTab).withCredentialProfile(profile.toString()).withManualAuthentication(manual).authenticate();});
 }
}
