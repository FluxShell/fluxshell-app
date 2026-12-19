package com.termux.app;

import android.content.*;
import android.os.Build;
import android.widget.*;
import androidx.appcompat.app.AlertDialog;
import java.io.*;
import java.util.*;

final class FluxFiles {
    private final TermuxActivity activity;
    private final File root;
    private File current;
    private static final long COPY_LIMIT=32L*1024*1024;
    FluxFiles(TermuxActivity a){activity=a;File base=a.getFilesDir();try{base=base.getCanonicalFile();}catch(IOException ignored){}root=new File(base,"home");current=root;}
    private void message(String s){Toast.makeText(activity,s,Toast.LENGTH_LONG).show();}
    private boolean safe(File f){try{String path=f.getAbsolutePath();return (path.equals(root.getAbsolutePath())||path.startsWith(root.getAbsolutePath()+File.separator))&&f.getCanonicalFile().equals(f.getAbsoluteFile());}catch(IOException e){return false;}}
    private boolean validName(String n){if(n.isEmpty()||n.length()>128||n.startsWith("."))return false;for(int i=0;i<n.length();i++){char c=n.charAt(i);if(c==47||c==92||Character.isISOControl(c))return false;}return true;}
    private int dp(int n){return Math.round(n*activity.getResources().getDisplayMetrics().density);}
    private android.graphics.drawable.GradientDrawable surface(int color,int radius){android.graphics.drawable.GradientDrawable d=new android.graphics.drawable.GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;}
    private TextView label(String value,int size,int color){TextView v=new TextView(activity);v.setText(value);v.setTextSize(size);v.setTextColor(color);return v;}
    private void clickable(android.view.View v,int color,Runnable action){v.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x2634D399),surface(color,12),surface(0xFFFFFFFF,12)));v.setFocusable(true);v.setClickable(true);v.setOnClickListener(x->action.run());}
    private TextView button(String title,int color,int bg,Runnable action){TextView v=label(title,14,color);v.setGravity(android.view.Gravity.CENTER);v.setMinHeight(dp(48));v.setPadding(dp(10),dp(8),dp(10),dp(8));clickable(v,bg,action);return v;}
    private String sizeText(long bytes){if(bytes<1024)return bytes+" Б";if(bytes<1048576)return String.format(Locale.getDefault(),"%.1f КБ",bytes/1024.0);if(bytes<1073741824)return String.format(Locale.getDefault(),"%.1f МБ",bytes/1048576.0);return String.format(Locale.getDefault(),"%.1f ГБ",bytes/1073741824.0);}
    void show(){
        if(activity.isFinishing()||activity.isDestroyed())return;
        if(!safe(current)||!current.isDirectory()){message("Папка недоступна");return;}
        File[] entries=current.listFiles(f->!f.getName().startsWith(".")&&safe(f)&&(f.isDirectory()||f.isFile()));
        if(entries==null){message("Ошибка чтения папки");return;}
        Arrays.sort(entries,(a,b)->a.isDirectory()!=b.isDirectory()?(a.isDirectory()?-1:1):a.getName().compareToIgnoreCase(b.getName()));
        android.app.Dialog screen=new android.app.Dialog(activity);screen.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        LinearLayout body=new LinearLayout(activity);body.setOrientation(LinearLayout.VERTICAL);body.setPadding(dp(16),dp(12),dp(16),dp(16));body.setBackgroundColor(0xFF0B1018);
        LinearLayout header=new LinearLayout(activity);header.setGravity(android.view.Gravity.CENTER_VERTICAL);
        Runnable back=()->{screen.dismiss();if(current.equals(root)){if(!FluxNavigationStack.hasOpen(activity))new FluxHome(activity).show();}else{current=current.getParentFile();show();}};
        TextView backButton=button("←",0xFFF1F5F9,0xFF141D2A,back);FluxSftpUi.squareIcon(activity,backButton,com.termux.R.drawable.ic_flux_nav_back,0xFFF1F5F9);backButton.setContentDescription("Назад");header.addView(backButton,new LinearLayout.LayoutParams(dp(48),dp(48)));
        TextView title=label("Файлы",24,0xFFF1F5F9);title.setTypeface(null,android.graphics.Typeface.BOLD);title.setPadding(dp(12),0,0,0);header.addView(title,new LinearLayout.LayoutParams(0,-2,1f));
        TextView reload=button("↻",0xFF4ADE80,0xFF141D2A,()->{screen.dismiss();show();});FluxSftpUi.squareIcon(activity,reload,com.termux.R.drawable.ic_flux_nav_refresh,0xFF4ADE80);reload.setContentDescription("Обновить папку");header.addView(reload,new LinearLayout.LayoutParams(dp(48),dp(48)));
        TextView help=button("?",0xFF4ADE80,0xFF141D2A,()->FluxHelp.show(activity,"files"));help.setContentDescription("Как пользоваться");header.addView(help,new LinearLayout.LayoutParams(dp(44),dp(44)));body.addView(header);
        TextView path=button("~"+current.getAbsolutePath().substring(root.getAbsolutePath().length()),0xFF4ADE80,0xFF141D2A,()->{screen.dismiss();current=root;show();});FluxSftpUi.actionIcon(activity,path,com.termux.R.drawable.ic_flux_nav_folder,0xFF4ADE80,false);path.setGravity(android.view.Gravity.CENTER_VERTICAL);path.setContentDescription("Перейти в домашнюю папку");LinearLayout.LayoutParams pathParams=new LinearLayout.LayoutParams(-1,-2);pathParams.topMargin=dp(12);body.addView(path,pathParams);
        EditText search=new EditText(activity);search.setSingleLine(true);search.setHint("Поиск файлов");search.setTextColor(0xFFF1F5F9);search.setHintTextColor(0xFF94A3B8);search.setPadding(dp(14),0,dp(14),0);search.setBackground(surface(0xFF141D2A,12));LinearLayout.LayoutParams sp=new LinearLayout.LayoutParams(-1,dp(48));sp.topMargin=dp(12);sp.bottomMargin=dp(12);body.addView(search,sp);
        TextView counter=label("",12,0xFF94A3B8);body.addView(counter);
        ScrollView scroll=new ScrollView(activity);scroll.setFillViewport(true);LinearLayout list=new LinearLayout(activity);list.setOrientation(LinearLayout.VERTICAL);scroll.addView(list);body.addView(scroll,new LinearLayout.LayoutParams(-1,0,1f));
        Runnable render=()->{
            list.removeAllViews();String query=search.getText().toString().trim().toLowerCase(Locale.ROOT);int count=0;
            for(File f:entries){
                if(!safe(f)||!f.getName().toLowerCase(Locale.ROOT).contains(query))continue;
                boolean folder=f.isDirectory();if(!folder&&!f.isFile())continue;count++;
                LinearLayout row=new LinearLayout(activity);row.setGravity(android.view.Gravity.CENTER_VERTICAL);row.setPadding(dp(14),dp(12),dp(14),dp(12));row.setMinimumHeight(dp(68));
                ImageView icon=new ImageView(activity);icon.setImageResource(folder?com.termux.R.drawable.ic_flux_nav_folder:com.termux.R.drawable.ic_flux_nav_file);icon.setColorFilter(folder?0xFF4ADE80:0xFF94A3B8);icon.setImportantForAccessibility(android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO);row.addView(icon,new LinearLayout.LayoutParams(dp(28),dp(28)));
                LinearLayout info=new LinearLayout(activity);info.setOrientation(LinearLayout.VERTICAL);info.setPadding(dp(12),0,dp(8),0);TextView name=label(f.getName(),16,0xFFF1F5F9);name.setSingleLine(true);name.setEllipsize(android.text.TextUtils.TruncateAt.END);info.addView(name);info.addView(label(folder?"Папка":sizeText(f.length()),12,0xFF94A3B8));row.addView(info,new LinearLayout.LayoutParams(0,-2,1f));
                row.addView(label(folder?"›":"⋮",22,0xFF94A3B8));clickable(row,0xFF141D2A,()->{if(!safe(f)){message("Путь недоступен");return;}screen.dismiss();if(f.isDirectory()){current=f;show();}else if(f.isFile())actions(f);else show();});
                LinearLayout.LayoutParams rp=new LinearLayout.LayoutParams(-1,-2);rp.topMargin=dp(8);list.addView(row,rp);
            }
            counter.setText("ОБЪЕКТЫ · "+count);
            if(count==0){TextView empty=label(query.isEmpty()?"Папка пуста":"Ничего не найдено",16,0xFF94A3B8);empty.setGravity(android.view.Gravity.CENTER);empty.setPadding(0,dp(32),0,dp(32));list.addView(empty);}
        };
        search.addTextChangedListener(new android.text.TextWatcher(){public void beforeTextChanged(CharSequence s,int start,int count,int after){}public void onTextChanged(CharSequence s,int start,int before,int count){render.run();}public void afterTextChanged(android.text.Editable e){}});
        LinearLayout controls=new LinearLayout(activity);controls.setPadding(0,dp(12),0,0);controls.addView(button("+ Папка",0xFF4ADE80,0xFF203B30,()->{screen.dismiss();create(true);}),new LinearLayout.LayoutParams(0,-2,1f));LinearLayout.LayoutParams fp=new LinearLayout.LayoutParams(0,-2,1f);fp.leftMargin=dp(8);controls.addView(button("+ Файл",0xFFF1F5F9,0xFF141D2A,()->{screen.dismiss();create(false);}),fp);body.addView(controls);
        body.setFocusableInTouchMode(true);body.requestFocus();screen.setContentView(body);render.run();screen.setOnCancelListener(d->{if(!current.equals(root)){current=current.getParentFile();new android.os.Handler(android.os.Looper.getMainLooper()).post(()->{if(!activity.isFinishing()&&!activity.isDestroyed())show();});}});screen.show();android.view.Window w=screen.getWindow();if(w!=null){w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0xFF0B1018));w.setLayout(-1,-1);w.setStatusBarColor(0xFF0B1018);w.setNavigationBarColor(0xFF0B1018);w.getDecorView().setSystemUiVisibility(0);w.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN|android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);FluxSftpUi.safeFullscreen(w,body);}
    }
    private interface NameAction{void run(String name)throws Exception;}
    private void ask(String title,String initial,NameAction action){
        FluxUi ui=new FluxUi(activity,true);LinearLayout form=ui.column();form.setPadding(dp(20),dp(12),dp(20),dp(12));EditText input=new androidx.appcompat.widget.AppCompatEditText(activity);input.setSingleLine(true);input.setText(initial);input.setTextColor(ui.p.text);input.setBackground(ui.shape(ui.p.elevated,12));input.setPadding(dp(14),dp(12),dp(14),dp(12));input.setMinimumHeight(dp(48));form.addView(input);
        AlertDialog d=new AlertDialog.Builder(activity, com.termux.R.style.FluxShell_Dialog).setTitle(title).setView(form).setPositiveButton("Сохранить",null).setNegativeButton("Отмена",(x,w)->show()).create();d.show();FluxSftpUi.style(activity,d);d.setOnCancelListener(x->show());d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{String n=input.getText().toString().trim();if(!validName(n)){message("Недопустимое имя");return;}try{action.run(n);d.dismiss();}catch(Exception e){message("Операция не выполнена");}});
    }
    private File target(File dir,String name)throws IOException{File f=new File(dir,name);if(!safe(dir)||!dir.isDirectory()||!safe(f)||f.exists())throw new IOException();return f;}
    private void create(boolean folder){File dir=current;ask(folder?"Новая папка":"Новый файл","",n->{File f=target(dir,n);if(!(folder?f.mkdir():f.createNewFile()))throw new IOException();message("Создано");show();});}
    private void actions(File f){
        new FluxSftpUi.StyledBuilder(activity).setTitle(f.getName()).setItems(new String[]{"Сведения","Копировать файл","Переименовать","Копировать путь"},(d,i)->{
            if(!safe(f)||!f.isFile()){message("Файл недоступен");show();return;}
            if(i==0)new FluxSftpUi.StyledBuilder(activity).setTitle(f.getName()).setMessage("Размер: "+f.length()+" байт").setPositiveButton("OK",(x,w)->show()).show().setOnCancelListener(x->show());
            if(i==1)ask("Имя копии","copy_"+f.getName(),n->copy(f,target(f.getParentFile(),n)));
            if(i==2){if(Build.VERSION.SDK_INT<26){message("Для переименования нужен Android 8 или новее");show();return;}ask("Новое имя",f.getName(),n->{File dest=target(f.getParentFile(),n);java.nio.file.Files.move(f.toPath(),dest.toPath());message("Переименовано");show();});}
            if(i==3){ClipboardManager cb=(ClipboardManager)activity.getSystemService(Context.CLIPBOARD_SERVICE);if(cb!=null)cb.setPrimaryClip(ClipData.newPlainText("File path",f.getAbsolutePath()));message("Путь скопирован");show();}
        }).setNegativeButton("Назад",(d,w)->show()).show().setOnCancelListener(x->show());
    }
    private void copy(File from,File to){
        new Thread(()->{boolean created=false;boolean ok=false;try{if(!safe(from)||!safe(to)||!from.isFile()||from.length()>COPY_LIMIT)throw new IOException();if(!to.createNewFile())throw new IOException();created=true;try(InputStream in=new FileInputStream(from);OutputStream out=new FileOutputStream(to)){byte[] buf=new byte[32768];long total=0;int n;while((n=in.read(buf))!=-1){total+=n;if(total>COPY_LIMIT)throw new IOException();out.write(buf,0,n);}}ok=true;}catch(Exception e){if(created)to.delete();}final boolean result=ok;activity.runOnUiThread(()->{if(!activity.isFinishing()&&!activity.isDestroyed()){message(result?"Файл скопирован":"Ошибка копирования или размер больше 32 МБ");show();}});}).start();
    }
}
