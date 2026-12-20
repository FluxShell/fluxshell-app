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
    private Runnable onBack=()->{};
    FluxSshKeys(TermuxActivity activity) { this.activity=activity; File base=activity.getFilesDir(); try{base=base.getCanonicalFile();}catch(IOException ignored){} directory=new File(base,"home/.ssh"); }
    FluxSshKeys(TermuxActivity a,Runnable onBack){this(a);this.onBack=onBack;}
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
    private TextView button(String title,int color,int bg,Runnable action){TextView v=label(title,14,color);v.setGravity(android.view.Gravity.CENTER);v.setMinHeight(dp(48));v.setPadding(dp(12),dp(10),dp(12),dp(10));v.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x3334D9A0),surface(bg,12),surface(0xFFFFFFFF,12)));v.setFocusable(true);v.setClickable(true);v.setOnClickListener(x->action.run());return v;}
    private void spaced(LinearLayout parent,android.view.View child){LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.topMargin=dp(12);parent.addView(child,lp);}
    void show() {
        if(activity.isFinishing()||activity.isDestroyed())return;
        if(!prepare()){message("Не удалось открыть хранилище ключей");return;}
        String[] files=directory.list((dir,name)->name.matches("[A-Za-z0-9_][A-Za-z0-9_.-]{0,67}")&&(name.endsWith(".pub")||(!new File(dir,name+".pub").exists()&&FluxSshKeyImport.isOpenSshKey(new File(dir,name)))));
        if(files==null){message("Ошибка чтения ключей");return;}
        Arrays.sort(files,String.CASE_INSENSITIVE_ORDER);
        FluxDesignTokens.Palette p=FluxSftpUi.palette(activity);
        android.app.Dialog screen=new FluxDialog(activity);screen.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        LinearLayout body=new LinearLayout(activity);body.setOrientation(LinearLayout.VERTICAL);body.setPadding(dp(14),dp(10),dp(14),dp(12));body.setBackgroundColor(p.background);
        LinearLayout header=new LinearLayout(activity);header.setGravity(android.view.Gravity.CENTER_VERTICAL);
        TextView back=FluxSftpUi.iconButton(activity,com.termux.R.drawable.ic_flux_nav_back,"Назад",FluxSftpUi.TEXT,false,()->{screen.dismiss();onBack.run();});header.addView(back,new LinearLayout.LayoutParams(dp(48),dp(48)));
        TextView title=label("SSH-ключи",20,p.text);title.setTypeface(null,android.graphics.Typeface.BOLD);title.setPadding(dp(10),0,dp(6),0);header.addView(title,new LinearLayout.LayoutParams(0,-2,1f));
        TextView help=FluxSftpUi.iconButton(activity,com.termux.R.drawable.ic_flux_nav_book,"Как пользоваться",FluxSftpUi.ACCENT,false,()->FluxHelp.show(activity,"ssh-keys"));header.addView(help,new LinearLayout.LayoutParams(dp(48),dp(48)));
        LinearLayout.LayoutParams headerLp=new LinearLayout.LayoutParams(-1,-2);headerLp.bottomMargin=dp(8);body.addView(header,headerLp);
        ScrollView scroll=new ScrollView(activity);scroll.setFillViewport(true);LinearLayout list=new LinearLayout(activity);list.setOrientation(LinearLayout.VERTICAL);list.setPadding(0,dp(2),0,dp(8));scroll.addView(list);body.addView(scroll,new LinearLayout.LayoutParams(-1,0,1f));
        LinearLayout secure=FluxSftpUi.card(activity,list);secure.addView(label("Безопасное хранение",15,p.primary));secure.addView(label("Закрытые ключи хранятся в приватном окружении FluxShell.",12,p.muted));
        spaced(list,label("SSH-АГЕНТ · 15 МИНУТ",12,p.primary));
        String[][] agentRows={{"Запустить агент","Загруженные ключи"},{"Заблокировать","Разблокировать"},{"Очистить агент","Остановить агент"}};
        for(int r=0;r<agentRows.length;r++){
            LinearLayout row=new LinearLayout(activity);row.setOrientation(LinearLayout.HORIZONTAL);
            for(int c=0;c<2;c++){
                final int index=r*2+c;final String label=agentRows[r][c];
                Runnable callback=()->{screen.dismiss();FluxSshAgent.run(activity,new String[]{"start","list","lock","unlock","clear","stop"}[index]);};
                TextView b=index==5?FluxSftpUi.dangerAction(activity,label,callback):index==0?FluxSftpUi.primaryAction(activity,label,callback):FluxSftpUi.action(activity,label,callback);
                b.setTextSize(12);b.setPadding(dp(4),0,dp(4),0);
                LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(48),1);lp.setMargins(c==0?0:dp(3),dp(4),c==0?dp(3):0,0);row.addView(b,lp);
            }
            list.addView(row);
        }
        TextView agentStatus=label("Проверка SSH-агента…",13,p.muted);agentStatus.setPadding(0,dp(8),0,dp(2));list.addView(agentStatus);
        TextView counter=label("МОИ КЛЮЧИ · "+files.length,12,p.muted);counter.setPadding(0,dp(10),0,dp(4));list.addView(counter);
        for(String filename:files){
            final boolean pub=filename.endsWith(".pub");
            String name=pub?filename.substring(0,filename.length()-4):filename;
            LinearLayout card=FluxSftpUi.card(activity,list);
            LinearLayout head=new LinearLayout(activity);head.setGravity(android.view.Gravity.CENTER_VERTICAL);
            ImageView icon=new ImageView(activity);icon.setImageResource(com.termux.R.drawable.ic_flux_nav_key);icon.setColorFilter(p.primary);head.addView(icon,new LinearLayout.LayoutParams(dp(26),dp(26)));
            LinearLayout info=new LinearLayout(activity);info.setOrientation(LinearLayout.VERTICAL);info.setPadding(dp(10),0,0,0);TextView keyName=label(name,16,p.text);keyName.setTypeface(null,android.graphics.Typeface.BOLD);info.addView(keyName);info.addView(label(pub?"Публичный ключ доступен":"Импортированный OpenSSH-ключ",12,p.muted));head.addView(info,new LinearLayout.LayoutParams(0,-2,1f));card.addView(head);
            LinearLayout actions=new LinearLayout(activity);actions.setOrientation(LinearLayout.HORIZONTAL);
            TextView pubButton=FluxSftpUi.primaryAction(activity,pub?"Публичный ключ":"Показать ключ",()->{screen.dismiss();viewPublic(filename);});pubButton.setTextSize(12);pubButton.setPadding(dp(4),0,dp(4),0);
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(48),1);lp.topMargin=dp(8);lp.rightMargin=dp(4);actions.addView(pubButton,lp);
            if(FluxSshKeyImport.isOpenSshKey(new File(directory,name))){
                TextView add=FluxSftpUi.action(activity,"В агент",()->{screen.dismiss();FluxSshAgent.run(activity,"add",name);});add.setContentDescription("Добавить в агент");add.setTextSize(12);add.setPadding(dp(4),0,dp(4),0);
                LinearLayout.LayoutParams ap=new LinearLayout.LayoutParams(0,dp(48),1);ap.topMargin=dp(8);ap.rightMargin=dp(4);actions.addView(add,ap);
                TextView rem=FluxSftpUi.action(activity,"Из агента",()->{screen.dismiss();FluxSshAgent.run(activity,"remove",name);});rem.setContentDescription("Удалить из агента");rem.setTextSize(12);rem.setPadding(dp(4),0,dp(4),0);
                LinearLayout.LayoutParams rp=new LinearLayout.LayoutParams(0,dp(48),1);rp.topMargin=dp(8);actions.addView(rem,rp);
            }
            card.addView(actions);
        }
        if(files.length==0){TextView empty=label("Ключей пока нет. Создайте новый или импортируйте существующий.",14,p.muted);empty.setGravity(android.view.Gravity.CENTER);empty.setPadding(dp(12),dp(24),dp(12),dp(24));spaced(list,empty);}
        LinearLayout footer=new LinearLayout(activity);footer.setOrientation(LinearLayout.HORIZONTAL);footer.setPadding(0,dp(8),0,0);
        TextView create=FluxSftpUi.primaryAction(activity,"+ Создать ED25519",()->{screen.dismiss();create();});create.setTextSize(12);create.setPadding(dp(4),0,dp(4),0);
        LinearLayout.LayoutParams clp=new LinearLayout.LayoutParams(0,dp(48),1);clp.rightMargin=dp(4);footer.addView(create,clp);
        TextView imp=FluxSftpUi.action(activity,"Импортировать ключ",()->{screen.dismiss();FluxSshKeyImport.pick(activity);});imp.setTextSize(12);imp.setPadding(dp(4),0,dp(4),0);
        footer.addView(imp,new LinearLayout.LayoutParams(0,dp(48),1));body.addView(footer);
        screen.setContentView(body);screen.setOnCancelListener(d->onBack.run());screen.show();FluxSshAgent.watch(activity,screen,agentStatus);
        android.view.Window w=screen.getWindow();if(w!=null){w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(p.background));w.setLayout(-1,-1);w.setStatusBarColor(p.background);w.setNavigationBarColor(p.background);FluxSftpUi.safeFullscreen(w,body);}
    }
    private void viewPublic(String name) {
        if(!name.endsWith(".pub")){File key=new File(directory,name);File exe=new File(activity.getFilesDir(),"usr/bin/ssh-keygen");if(!FluxSshKeyImport.isOpenSshKey(key)||!exe.canExecute()||activity.getTermuxService()==null||activity.getTermuxTerminalSessionClient()==null){message("Ключ или терминал недоступен");return;}activity.getDrawer().closeDrawers();if(activity.getTermuxTerminalSessionClient().addNewCommandSession(exe.getAbsolutePath(),new String[]{"-y","-f",key.getAbsolutePath()},false,"SSH public key")!=null)FluxNavigationStack.exit(activity);return;}
        try {
            File f=new File(directory,name);
            if(!f.isFile() || !f.getCanonicalFile().equals(f.getAbsoluteFile()) || f.length()>16384) throw new IOException();
            ByteArrayOutputStream out=new ByteArrayOutputStream();
            try(InputStream in=new FileInputStream(f)){byte[] buf=new byte[1024];int n;while((n=in.read(buf))!=-1){if(out.size()+n>16384)throw new IOException();out.write(buf,0,n);}}
            String key=new String(out.toByteArray(),StandardCharsets.UTF_8).trim();
            if(!key.matches("(ssh-|ecdsa-|sk-)[A-Za-z0-9@._-]+ [A-Za-z0-9+/=]+( [^\\r\\n]*)?"))throw new IOException();
            new FluxDialog.Builder(activity, com.termux.R.style.FluxShell_Dialog).setTitle(name).setMessage(key).setPositiveButton("Копировать",(d,w)->{ClipboardManager cb=(ClipboardManager)activity.getSystemService(Context.CLIPBOARD_SERVICE);if(cb!=null){cb.setPrimaryClip(ClipData.newPlainText("SSH public key",key));message("Публичный ключ скопирован");}}).setNegativeButton("Назад",(d,w)->show()).show();
        }catch(Exception e){message("Не удалось прочитать публичный ключ");}
    }
    private void create() {
        LinearLayout form=new LinearLayout(activity);FluxSftpUi.form(activity,form);
        EditText input=FluxSftpUi.input(activity,form,"Название ключа","my_vps","",android.text.InputType.TYPE_CLASS_TEXT);
        input.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(64)});
        TextView hint=FluxSftpUi.label(activity,"Латинские буквы, цифры, дефис и подчёркивание. Ключ создаётся локально через ssh-keygen.",12,FluxSftpUi.MUTED);
        hint.setPadding(0,dp(6),0,0);form.addView(hint);
        AlertDialog dialog=new FluxDialog.Builder(activity).setTitle("Создать ключ ED25519").setView(form)
            .setPositiveButton("Создать",null).setNegativeButton("Отмена",null).create();
        dialog.show();FluxSftpUi.style(activity,dialog);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            String name=input.getText().toString().trim();
            if(!name.matches("[A-Za-z0-9_][A-Za-z0-9_.-]{0,63}")){input.setError("Используйте латинские буквы, цифры и дефис");message("Используйте латинские буквы, цифры и дефис");return;}
            if(!prepare()){message("Хранилище недоступно");return;}
            File key=new File(directory,name);
            if(key.exists() || new File(directory,name+".pub").exists()){input.setError("Такой ключ уже существует");message("Такой ключ уже существует");return;}
            File executable=new File(activity.getFilesDir(),"usr/bin/ssh-keygen");
            if(!executable.canExecute()){message("OpenSSH не установлен в окружении FluxShell");return;}
            if(activity.getTermuxService()==null || activity.getTermuxTerminalSessionClient()==null){message("Терминал ещё не готов");return;}
            dialog.dismiss();activity.getDrawer().closeDrawers();if(activity.getTermuxTerminalSessionClient().addNewCommandSession(executable.getAbsolutePath(),new String[]{"-t","ed25519","-f",key.getAbsolutePath(),"-C","FluxShell"},false,"SSH keygen")!=null)FluxNavigationStack.exit(activity);
        });
    }

}
