package com.termux.app;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.system.Os;
import android.system.OsConstants;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;
import androidx.appcompat.app.AlertDialog;
import java.io.*;
import java.nio.charset.StandardCharsets;

final class FluxSshKeyImport {
    static final int REQUEST=0x4653;
    private static final int LIMIT=65536;
    private static final String HEAD="-----BEGIN OPENSSH PRIVATE KEY-----";
    private static final String TAIL="-----END OPENSSH PRIVATE KEY-----";

    static void pick(TermuxActivity a){
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try{a.startActivityForResult(i,REQUEST);}catch(Exception e){toast(a,"Выбор файлов недоступен");}
    }

    static void result(TermuxActivity a,int code,Intent data){
        if(code!=Activity.RESULT_OK || data==null || data.getData()==null)return;
        Uri uri=data.getData();
        if(!"content".equals(uri.getScheme())){toast(a,"Недопустимый источник файла");return;}
        LinearLayout form=new LinearLayout(a);FluxSftpUi.form(a,form);
        EditText name=FluxSftpUi.input(a,form,"Название ключа","imported_key","",android.text.InputType.TYPE_CLASS_TEXT);
        name.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(64)});
        AlertDialog d=new FluxDialog.Builder(a).setTitle("Название импортируемого ключа").setView(form).setPositiveButton("Импортировать",null).setNegativeButton("Отмена",null).create();
        d.show();FluxSftpUi.style(a,d);
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            String n=name.getText().toString().trim();
            if(!n.matches("[A-Za-z0-9_][A-Za-z0-9_.-]{0,63}") || n.endsWith(".pub")){toast(a,"Недопустимое название ключа");return;}
            d.dismiss();
            new Thread(()->copy(a,uri,n)).start();
        });
    }

    static boolean isOpenSshKey(File f){
        try{
            if(!f.isFile() || !f.getCanonicalFile().equals(f.getAbsoluteFile()) || f.length()>LIMIT)return false;
            byte[] header=HEAD.getBytes(StandardCharsets.US_ASCII);
            try(InputStream in=new FileInputStream(f)){
                for(byte b:header)if(in.read()!=(b&255))return false;
                return true;
            }
        }catch(Exception e){return false;}
    }

    private static void copy(TermuxActivity a,Uri uri,String name){
        File destination=null;
        boolean created=false;
        try{
            File dir=new File(a.getFilesDir().getCanonicalFile(),"home/.ssh");
            if(!dir.exists() && !dir.mkdir())throw new IOException();
            if(!dir.isDirectory() || !dir.getCanonicalFile().equals(dir))throw new IOException();
            Os.chmod(dir.getAbsolutePath(),0700);
            destination=new File(dir,name);
            if(destination.exists() || new File(dir,name+".pub").exists())throw new IOException();
            ByteArrayOutputStream out=new ByteArrayOutputStream();
            try(InputStream in=a.getContentResolver().openInputStream(uri)){
                if(in==null)throw new IOException();
                byte[] buf=new byte[4096];int n;
                while((n=in.read(buf))!=-1){if(out.size()+n>LIMIT)throw new IOException();out.write(buf,0,n);}
            }
            String text=new String(out.toByteArray(),StandardCharsets.US_ASCII).replace("\r\n","\n").trim();
            if(!text.startsWith(HEAD+"\n") || !text.endsWith("\n"+TAIL))throw new IOException();
            String body=text.substring(HEAD.length()+1,text.length()-TAIL.length()).replace("\n","").trim();
            if(!body.matches("[A-Za-z0-9+/=]+"))throw new IOException();
            byte[] decoded=android.util.Base64.decode(body,android.util.Base64.DEFAULT);
            byte[] magic="openssh-key-v1".getBytes(StandardCharsets.US_ASCII);
            if(decoded.length<=magic.length || decoded[magic.length]!=0)throw new IOException();
            for(int i=0;i<magic.length;i++)if(decoded[i]!=magic[i])throw new IOException();
            FileDescriptor fd=Os.open(destination.getAbsolutePath(),OsConstants.O_WRONLY|OsConstants.O_CREAT|OsConstants.O_EXCL|OsConstants.O_NOFOLLOW,0600);
            created=true;
            try(FileOutputStream file=new FileOutputStream(fd)){file.write((text+"\n").getBytes(StandardCharsets.US_ASCII));file.getFD().sync();}
            java.util.Arrays.fill(decoded,(byte)0);
            a.runOnUiThread(()->{if(!a.isFinishing()&&!a.isDestroyed()){toast(a,"SSH-ключ импортирован");new FluxSshKeys(a).show();}});
        }catch(Exception e){
            if(created && destination!=null)destination.delete();
            a.runOnUiThread(()->{if(!a.isFinishing()&&!a.isDestroyed())toast(a,"Импорт не выполнен: проверьте формат, размер и название ключа");});
        }
    }

    private static void toast(TermuxActivity a,String text){Toast.makeText(a,text,Toast.LENGTH_LONG).show();}
}
