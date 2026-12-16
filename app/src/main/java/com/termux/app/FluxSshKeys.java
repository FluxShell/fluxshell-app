package com.termux.app;

import android.content.*;
import android.widget.*;
import androidx.appcompat.app.AlertDialog;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

final class FluxSshKeys {
    private final TermuxActivity activity;
    private final File directory;
    FluxSshKeys(TermuxActivity activity) { this.activity=activity; File base=activity.getFilesDir(); try{base=base.getCanonicalFile();}catch(IOException ignored){} directory=new File(base,"home/.ssh"); }
    private void message(String text) { Toast.makeText(activity,text,Toast.LENGTH_LONG).show(); }
    private boolean prepare() {
        try {
            if (!directory.exists() && !directory.mkdir()) return false;
            if (!directory.isDirectory() || !directory.getCanonicalFile().equals(directory.getAbsoluteFile())) return false;
            android.system.Os.chmod(directory.getAbsolutePath(),0700);
            return true;
        } catch(Exception e) { return false; }
    }
    private int dp(int n){return Math.round(n*activity.getResources().getDisplayMetrics().density);}
    private android.graphics.drawable.GradientDrawable surface(int color,int radius){android.graphics.drawable.GradientDrawable d=new android.graphics.drawable.GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;}
    private TextView label(String value,int size,int color){TextView v=new TextView(activity);v.setText(value);v.setTextSize(size);v.setTextColor(color);return v;}
    private TextView button(String title,int color,int bg,Runnable action){TextView v=label(title,14,color);v.setGravity(android.view.Gravity.CENTER);v.setMinHeight(dp(48));v.setPadding(dp(12),dp(10),dp(12),dp(10));v.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x2634D399),surface(bg,12),surface(0xFFFFFFFF,12)));v.setFocusable(true);v.setClickable(true);v.setOnClickListener(x->action.run());return v;}
    private void spaced(LinearLayout parent,android.view.View child){LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.topMargin=dp(12);parent.addView(child,lp);}
    void show() {
        if(activity.isFinishing()||activity.isDestroyed())return;
        if(!prepare()){message("Не удалось открыть хранилище ключей");return;}
        String[] files=directory.list((dir,name)->name.matches("[A-Za-z0-9_][A-Za-z0-9_.-]{0,67}")&&(name.endsWith(".pub")||(!new File(dir,name+".pub").exists()&&FluxSshKeyImport.isOpenSshKey(new File(dir,name)))));
        if(files==null){message("Ошибка чтения ключей");return;}
        Arrays.sort(files,String.CASE_INSENSITIVE_ORDER);
        android.app.Dialog screen=new android.app.Dialog(activity);screen.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        LinearLayout body=new LinearLayout(activity);body.setOrientation(LinearLayout.VERTICAL);body.setPadding(dp(16),dp(12),dp(16),dp(16));body.setBackgroundColor(0xFF101418);
        LinearLayout header=new LinearLayout(activity);header.setGravity(android.view.Gravity.CENTER_VERTICAL);
        TextView back=button("←",0xFFE2E8F0,0xFF20262C,()->{screen.dismiss();new FluxHome(activity).show();});back.setContentDescription("Назад на главный экран");header.addView(back,new LinearLayout.LayoutParams(dp(48),dp(48)));
        TextView title=label("SSH-ключи",24,0xFFE2E8F0);title.setTypeface(null,1);title.setPadding(dp(12),0,0,0);header.addView(title,new LinearLayout.LayoutParams(0,-2,1f));body.addView(header);
        ScrollView scroll=new ScrollView(activity);LinearLayout list=new LinearLayout(activity);list.setOrientation(LinearLayout.VERTICAL);scroll.addView(list);body.addView(scroll,new LinearLayout.LayoutParams(-1,0,1f));
        LinearLayout secure=new LinearLayout(activity);secure.setOrientation(LinearLayout.VERTICAL);secure.setPadding(dp(16),dp(16),dp(16),dp(16));secure.setBackground(surface(0xFF20262C,14));secure.addView(label("Безопасное хранение",17,0xFF34D399));secure.addView(label("Закрытые ключи хранятся в приватном окружении FluxShell.",13,0xFF94A3B8));spaced(list,secure);
        spaced(list,label("SSH-АГЕНТ · 15 МИНУТ",14,0xFF34D399));
spaced(list,button("Запустить агент",0xFFE2E8F0,0xFF20262C,()->{screen.dismiss();FluxSshAgent.run(activity,"start");}));
spaced(list,button("Загруженные ключи",0xFFE2E8F0,0xFF20262C,()->{screen.dismiss();FluxSshAgent.run(activity,"list");}));
spaced(list,button("Заблокировать",0xFFE2E8F0,0xFF20262C,()->{screen.dismiss();FluxSshAgent.run(activity,"lock");}));
spaced(list,button("Разблокировать",0xFFE2E8F0,0xFF20262C,()->{screen.dismiss();FluxSshAgent.run(activity,"unlock");}));
spaced(list,button("Очистить агент",0xFFE2E8F0,0xFF20262C,()->{screen.dismiss();FluxSshAgent.run(activity,"clear");}));
spaced(list,button("Остановить агент",0xFFF87171,0xFF20262C,()->{screen.dismiss();FluxSshAgent.run(activity,"stop");}));
TextView agentStatus=label("Проверка SSH-агента…",14,0xFF94A3B8);spaced(list,agentStatus);
TextView counter=label("МОИ КЛЮЧИ · "+files.length,12,0xFF94A3B8);spaced(list,counter);
        for(String filename:files){
            final boolean pub=filename.endsWith(".pub");
            String name=pub?filename.substring(0,filename.length()-4):filename;
            LinearLayout card=new LinearLayout(activity);card.setOrientation(LinearLayout.VERTICAL);card.setPadding(dp(16),dp(16),dp(16),dp(16));card.setBackground(surface(0xFF20262C,16));
            LinearLayout head=new LinearLayout(activity);head.setGravity(android.view.Gravity.CENTER_VERTICAL);
            ImageView icon=new ImageView(activity);icon.setImageResource(com.termux.R.drawable.ic_flux_ui_key);head.addView(icon,new LinearLayout.LayoutParams(dp(32),dp(32)));
            LinearLayout info=new LinearLayout(activity);info.setOrientation(LinearLayout.VERTICAL);info.setPadding(dp(12),0,0,0);TextView keyName=label(name,19,0xFFE2E8F0);keyName.setTypeface(null,1);info.addView(keyName);info.addView(label(pub?"Публичный ключ доступен":"Импортированный OpenSSH-ключ",13,0xFF94A3B8));head.addView(info,new LinearLayout.LayoutParams(0,-2,1f));card.addView(head);
            spaced(card,button(pub?"Публичный ключ":"Получить публичный ключ",0xFF34D399,0xFF303840,()->{screen.dismiss();viewPublic(filename);}));
            if(FluxSshKeyImport.isOpenSshKey(new File(directory,name))){spaced(card,button("Добавить в агент",0xFF34D399,0xFF303840,()->{screen.dismiss();FluxSshAgent.run(activity,"add",name);}));spaced(card,button("Удалить из агента",0xFF94A3B8,0xFF303840,()->{screen.dismiss();FluxSshAgent.run(activity,"remove",name);}));}
spaced(list,card);
        }
        if(files.length==0){TextView empty=label("Ключей пока нет. Создайте новый или импортируйте существующий.",15,0xFF94A3B8);empty.setGravity(android.view.Gravity.CENTER);empty.setPadding(dp(12),dp(32),dp(12),dp(32));spaced(list,empty);}
        spaced(body,button("+ Создать ED25519",0xFF34D399,0xFF164E3B,()->{screen.dismiss();create();}));
        spaced(body,button("Импортировать ключ",0xFFE2E8F0,0xFF20262C,()->{screen.dismiss();FluxSshKeyImport.pick(activity);}));
        screen.setContentView(body);screen.show();FluxSshAgent.watch(activity,screen,agentStatus);android.view.Window w=screen.getWindow();if(w!=null){w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0xFF101418));w.setLayout(-1,-1);w.setStatusBarColor(0xFF101418);w.setNavigationBarColor(0xFF101418);w.getDecorView().setSystemUiVisibility(0);}
    }
    private void viewPublic(String name) {
        if(!name.endsWith(".pub")){File key=new File(directory,name);File exe=new File(activity.getFilesDir(),"usr/bin/ssh-keygen");if(!FluxSshKeyImport.isOpenSshKey(key)||!exe.canExecute()||activity.getTermuxService()==null||activity.getTermuxTerminalSessionClient()==null){message("Ключ или терминал недоступен");return;}activity.getDrawer().closeDrawers();activity.getTermuxTerminalSessionClient().addNewCommandSession(exe.getAbsolutePath(),new String[]{"-y","-f",key.getAbsolutePath()},false,"SSH public key");return;}
        try {
            File f=new File(directory,name);
            if(!f.isFile() || !f.getCanonicalFile().equals(f.getAbsoluteFile()) || f.length()>16384) throw new IOException();
            ByteArrayOutputStream out=new ByteArrayOutputStream();
            try(InputStream in=new FileInputStream(f)){byte[] buf=new byte[1024];int n;while((n=in.read(buf))!=-1){if(out.size()+n>16384)throw new IOException();out.write(buf,0,n);}}
            String key=new String(out.toByteArray(),StandardCharsets.UTF_8).trim();
            if(!key.matches("(ssh-|ecdsa-|sk-)[A-Za-z0-9@._-]+ [A-Za-z0-9+/=]+( [^\\r\\n]*)?"))throw new IOException();
            new AlertDialog.Builder(activity, com.termux.R.style.FluxShell_Dialog).setTitle(name).setMessage(key).setPositiveButton("Копировать",(d,w)->{ClipboardManager cb=(ClipboardManager)activity.getSystemService(Context.CLIPBOARD_SERVICE);if(cb!=null){cb.setPrimaryClip(ClipData.newPlainText("SSH public key",key));message("Публичный ключ скопирован");}}).setNegativeButton("Назад",(d,w)->show()).show();
        }catch(Exception e){message("Не удалось прочитать публичный ключ");}
    }
    private void create() {
        EditText input=new EditText(activity);input.setSingleLine(true);input.setHint("my_vps");
        AlertDialog dialog=new AlertDialog.Builder(activity, com.termux.R.style.FluxShell_Dialog).setTitle("Создать ключ ED25519").setView(input).setPositiveButton("Создать",null).setNegativeButton("Отмена",null).create();
        dialog.show();dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            String name=input.getText().toString().trim();
            if(!name.matches("[A-Za-z0-9_][A-Za-z0-9_.-]{0,63}")){message("Используйте латинские буквы, цифры и дефис");return;}
            if(!prepare()){message("Хранилище недоступно");return;}
            File key=new File(directory,name);
            if(key.exists() || new File(directory,name+".pub").exists()){message("Такой ключ уже существует");return;}
            File executable=new File("/data/data/com.fluxshell/files/usr/bin/ssh-keygen");
            if(!executable.canExecute()){message("Установите OpenSSH");return;}
            if(activity.getTermuxService()==null || activity.getTermuxTerminalSessionClient()==null){message("Терминал ещё не готов");return;}
            dialog.dismiss();activity.getDrawer().closeDrawers();activity.getTermuxTerminalSessionClient().addNewCommandSession(executable.getAbsolutePath(),new String[]{"-t","ed25519","-f",key.getAbsolutePath(),"-C","FluxShell"},false,"SSH keygen");
        });
    }
}
