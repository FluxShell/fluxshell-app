package com.termux.app;

import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.widget.*;
import androidx.appcompat.app.AlertDialog;
import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;

final class FluxSftpBrowser {
    static final int REQUEST_IMPORT=0x4654,REQUEST_EXPORT=0x4655;
    private int documentRequest=0;
    private File pendingExport;
    private TextView exportButton,mkdirButton;
    private final TermuxActivity activity;
    private final String name,host,user;
    private final int port,keepalive,timeout;
    private final File knownHosts,identity;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private FluxSftpClient client;
    private Dialog screen;
    private TextView status,path,up,refresh,counter;
    private ProgressBar progress;
    private TextView cancelTransfer,uploadButton;
    private java.util.concurrent.atomic.AtomicBoolean transferCancel;
    private EditText search;
    private ListView list;
    private BaseAdapter adapter;
    private final ArrayList<FluxSftpClient.Entry> entries=new ArrayList<>(),filtered=new ArrayList<>();
    private boolean closed=false,busy=false,ready=false;
    private final int bg=0xFF090D13,surface=0xFF19232F,text=0xFFE2E8F0,muted=0xFF94A3B8,accent=0xFF34D399;

    FluxSftpBrowser(TermuxActivity a,String name,String host,String user,int port,int keepalive,int timeout,File known,File identity){
        activity=a;this.name=name;this.host=host;this.user=user;this.port=port;this.keepalive=keepalive;this.timeout=timeout;knownHosts=known;this.identity=identity;
    }

    private String tr(String ru,String en){return Locale.getDefault().getLanguage().equals("ru")?ru:en;}
    private int dp(int value){return Math.round(value*activity.getResources().getDisplayMetrics().density);}
    private GradientDrawable shape(int color){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(12));return d;}
    private TextView label(String value,int size,int color){TextView v=new TextView(activity);v.setText(value);v.setTextSize(size);v.setTextColor(color);return v;}
    private TextView button(String title,Runnable action){
        TextView v=label(title,14,accent);v.setGravity(android.view.Gravity.CENTER);v.setMinHeight(dp(48));v.setPadding(dp(8),0,dp(8),0);
        v.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x2634D399),shape(surface),shape(Color.WHITE)));
        v.setFocusable(true);v.setOnClickListener(w->action.run());return v;
    }
    private boolean available(){return !activity.isFinishing()&&!activity.isDestroyed();}
    private String size(long bytes){
        if(bytes<1024)return bytes+" B";
        if(bytes<1048576)return String.format(Locale.getDefault(),"%.1f KB",bytes/1024.0);
        if(bytes<1073741824)return String.format(Locale.getDefault(),"%.1f MB",bytes/1048576.0);
        return String.format(Locale.getDefault(),"%.1f GB",bytes/1073741824.0);
    }

    void authenticate(){
        if(!available()){close();return;}
        LinearLayout form=new LinearLayout(activity);form.setOrientation(LinearLayout.VERTICAL);form.setPadding(dp(20),dp(10),dp(20),dp(10));
        form.addView(label(name+"\n"+user+"@"+host+":"+port,15,text));
        EditText password=new EditText(activity);password.setSingleLine(true);password.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        password.setHint(identity==null?tr("Пароль SSH","SSH password"):tr("Пароль ключа (если нужен)","Key passphrase (if needed)"));
        password.setSaveEnabled(false);if(android.os.Build.VERSION.SDK_INT>=26)password.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        form.addView(password);form.addView(label(tr("Пароль не сохраняется. Ключ сервера проверяется по known_hosts.","Password is not saved. Host key is verified using known_hosts."),12,muted));
        AlertDialog auth=new AlertDialog.Builder(activity,com.termux.R.style.FluxShell_Dialog).setTitle(tr("Авторизация SFTP","SFTP authentication")).setView(form).setPositiveButton(tr("Подключиться","Connect"),null).setNegativeButton(tr("Отмена","Cancel"),null).create();
        final boolean[] submitted={false};
        auth.setOnDismissListener(d->{password.getText().clear();if(!submitted[0])close();});
        auth.show();if(auth.getWindow()!=null)auth.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        auth.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            if(identity==null&&password.length()==0){password.setError(tr("Введите пароль","Enter password"));return;}
            ByteBuffer encoded=StandardCharsets.UTF_8.encode(CharBuffer.wrap(password.getText()));
            byte[] secret=new byte[encoded.remaining()];encoded.get(secret);
            if(encoded.hasArray())Arrays.fill(encoded.array(),(byte)0);
            password.getText().clear();submitted[0]=true;auth.dismiss();
            if(!available()){Arrays.fill(secret,(byte)0);close();return;}
            show(secret);
        });
    }

    private boolean knownDirectory(){return ready&&path!=null&&path.getText().toString().startsWith("/");}

    private void setBusy(boolean value){
        busy=value;progress.setVisibility(value?View.VISIBLE:View.GONE);
        up.setEnabled(knownDirectory()&&!busy);refresh.setEnabled(ready&&!busy);list.setEnabled(ready&&!busy);uploadButton.setEnabled(knownDirectory()&&!busy);uploadButton.setAlpha(uploadButton.isEnabled()?1f:0.4f);exportButton.setEnabled(!busy);exportButton.setAlpha(exportButton.isEnabled()?1f:0.4f);mkdirButton.setEnabled(knownDirectory()&&!busy);mkdirButton.setAlpha(mkdirButton.isEnabled()?1f:0.4f);
        up.setAlpha(up.isEnabled()?1f:0.4f);refresh.setAlpha(refresh.isEnabled()?1f:0.4f);
    }

    private interface Operation{void run()throws Exception;}
    private void load(Operation operation){
        if(closed||busy)return;
        setBusy(true);status.setText(tr("Загрузка каталога…","Loading directory…"));status.setTextColor(muted);
        worker.execute(()->{
            try{
                operation.run();
                String directory=client.currentDirectory();List<FluxSftpClient.Entry> result=client.list();
                activity.runOnUiThread(()->{
                    if(closed)return;if(!available()){close();return;}
                    entries.clear();entries.addAll(result);ready=true;path.setText(directory);
                    status.setText(tr("SFTP подключено","SFTP connected"));status.setTextColor(accent);filter();setBusy(false);
                });
            }catch(Exception e){
                boolean hasClient=client!=null;
                activity.runOnUiThread(()->{
                    if(closed)return;if(!available()){close();return;}
                    ready=hasClient;entries.clear();filter();path.setText("—");
                    status.setText(hasClient?tr("Ошибка чтения каталога. Попробуйте обновить.","Cannot read directory. Try refreshing."):tr("Не удалось подключиться. Проверьте пароль, ключ сервера и сеть.","Connection failed. Check password, host key and network."));
                    status.setTextColor(0xFFF87171);setBusy(false);
                });
            }
        });
    }

    private void filter(){
        String q=search.getText().toString().trim().toLowerCase(Locale.ROOT);
        filtered.clear();for(FluxSftpClient.Entry e:entries)if(e.name.toLowerCase(Locale.ROOT).contains(q))filtered.add(e);
        counter.setText(tr("Объекты: ","Entries: ")+filtered.size()+" / "+entries.size());adapter.notifyDataSetChanged();
    }

    private File uploadDirectory()throws java.io.IOException{
        File home=new File(activity.getFilesDir().getCanonicalFile(),"home");
        if(!home.isDirectory()||!home.equals(home.getCanonicalFile()))throw new java.io.IOException("Unsafe home");
        File directory=new File(home,"FluxShell-Uploads");
        if(!directory.isDirectory()&&!directory.mkdir())throw new java.io.IOException("Cannot create upload directory");
        if(!directory.equals(directory.getCanonicalFile()))throw new java.io.IOException("Unsafe upload directory");
        return directory;
    }

    private boolean safeUploadFile(File file,File directory)throws java.io.IOException{
        return directory.equals(file.getParentFile())&&file.equals(file.getCanonicalFile())&&file.isFile()&&file.canRead()&&!file.getName().startsWith(".")&&FluxSftpClient.validComponent(file.getName())&&file.length()<=FluxSftpClient.MAX_UPLOAD_BYTES;
    }

    private void chooseUpload(){
        if(closed||busy||!knownDirectory())return;
        new AlertDialog.Builder(activity,com.termux.R.style.FluxShell_Dialog)
            .setTitle(tr("Источник файла","File source"))
            .setItems(new String[]{tr("Память телефона","Phone storage"),tr("Файлы FluxShell","FluxShell files")},(d,w)->{
                if(w==0)pickDocument(REQUEST_IMPORT,null);else chooseLocalUpload();
            }).setNegativeButton(tr("Отмена","Cancel"),null).show();
    }

    private File downloadDirectory()throws java.io.IOException{
        File home=new File(activity.getFilesDir().getCanonicalFile(),"home");
        File directory=new File(home,"FluxShell-Downloads");
        if(!home.equals(home.getCanonicalFile())||!directory.isDirectory()||!directory.equals(directory.getCanonicalFile()))throw new java.io.IOException("Downloads unavailable");
        return directory;
    }

    private boolean safeExport(File file,File directory)throws java.io.IOException{
        return file!=null&&directory.equals(file.getParentFile())&&file.equals(file.getCanonicalFile())&&file.isFile()&&!file.getName().startsWith(".")&&file.length()<=FluxSftpClient.MAX_DOWNLOAD_BYTES;
    }

    private void chooseExport(){
        if(closed||busy)return;
        try{
            File directory=downloadDirectory();File[] files=directory.listFiles();
            if(files==null)throw new java.io.IOException();
            ArrayList<File> choices=new ArrayList<>();
            for(File f:files)if(safeExport(f,directory))choices.add(f);
            choices.sort((a,b)->a.getName().compareToIgnoreCase(b.getName()));
            if(choices.isEmpty())throw new java.io.IOException();
            if(choices.size()>500)choices.subList(500,choices.size()).clear();
            String[] labels=new String[choices.size()];
            for(int i=0;i<choices.size();i++)labels[i]=choices.get(i).getName()+" · "+size(choices.get(i).length());
            new AlertDialog.Builder(activity,com.termux.R.style.FluxShell_Dialog)
                .setTitle(tr("Экспорт скачанного файла","Export downloaded file"))
                .setItems(labels,(d,w)->pickDocument(REQUEST_EXPORT,choices.get(w)))
                .setNegativeButton(tr("Отмена","Cancel"),null).show();
        }catch(Exception e){Toast.makeText(activity,tr("Нет доступных скачанных файлов","No downloaded files available"),Toast.LENGTH_SHORT).show();}
    }

    private void pickDocument(int request,File file){
        if(closed||busy||documentRequest!=0||!available()||activity.fluxSftpBrowser!=this)return;
        android.content.Intent intent=new android.content.Intent(request==REQUEST_IMPORT?android.content.Intent.ACTION_OPEN_DOCUMENT:android.content.Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(android.content.Intent.CATEGORY_OPENABLE);
        intent.setType(request==REQUEST_IMPORT?"*/*":"application/octet-stream");
        if(request==REQUEST_IMPORT)intent.addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
        else{intent.addFlags(android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION);intent.putExtra(android.content.Intent.EXTRA_TITLE,file.getName());}
        documentRequest=request;pendingExport=file;setBusy(true);screen.setCancelable(false);
        try{activity.startActivityForResult(intent,request);}
        catch(Exception e){
            documentRequest=0;pendingExport=null;screen.setCancelable(true);setBusy(false);
            Toast.makeText(activity,tr("Системный выбор файлов недоступен","System file picker unavailable"),Toast.LENGTH_SHORT).show();
        }
    }

    void documentResult(int request,int result,android.content.Intent data){
        if(closed||request!=documentRequest)return;
        File export=pendingExport;documentRequest=0;pendingExport=null;
        if(!available()){close();return;}
        if(result!=android.app.Activity.RESULT_OK||data==null||data.getData()==null||!"content".equals(data.getData().getScheme())){
            screen.setCancelable(true);setBusy(false);return;
        }
        android.net.Uri uri=data.getData();
        copyDocument(request,uri,export);
    }

    private String documentName(android.net.Uri uri)throws java.io.IOException{
        try(android.database.Cursor cursor=activity.getContentResolver().query(uri,new String[]{android.provider.OpenableColumns.DISPLAY_NAME},null,null,null)){
            if(cursor==null||!cursor.moveToFirst())throw new java.io.IOException("File name unavailable");
            String name=cursor.getString(0);
            if(!FluxSftpClient.validComponent(name)||name.startsWith("."))throw new java.io.IOException("Unsupported file name");
            return name;
        }
    }

    private long copyBounded(java.io.InputStream input,java.io.OutputStream output,java.util.concurrent.atomic.AtomicBoolean cancelled)throws java.io.IOException{
        if(input==null||output==null)throw new java.io.IOException("Stream unavailable");
        byte[] buffer=new byte[65536];long total=0,last=0;
        try{
            while(true){
                if(cancelled.get())throw new java.io.IOException("Cancelled");
                int n=input.read(buffer);if(n<0)break;if(n==0)continue;
                if(total+n>FluxSftpClient.MAX_UPLOAD_BYTES)throw new java.io.IOException("Size limit exceeded");
                if(cancelled.get())throw new java.io.IOException("Cancelled");
                output.write(buffer,0,n);total+=n;
                long now=android.os.SystemClock.elapsedRealtime();
                if(now-last>=150){
                    last=now;final long copied=total;
                    activity.runOnUiThread(()->{if(!closed&&transferCancel==cancelled&&!cancelled.get())status.setText(tr("Копирование: ","Copying: ")+size(copied));});
                }
            }
            if(cancelled.get())throw new java.io.IOException("Cancelled");
            output.flush();return total;
        }finally{Arrays.fill(buffer,(byte)0);}
    }

    private File importDocument(android.net.Uri uri,java.util.concurrent.atomic.AtomicBoolean cancelled)throws Exception{
        String name=documentName(uri);
        File directory=uploadDirectory(),target=new File(directory,name);
        if(!target.equals(target.getCanonicalFile())||target.exists())throw new java.io.IOException("Destination exists");
        File staging=File.createTempFile(".flux-import-",".part",directory);
        try{
            try(java.io.InputStream input=activity.getContentResolver().openInputStream(uri);java.io.FileOutputStream output=new java.io.FileOutputStream(staging)){
                copyBounded(input,output,cancelled);output.getFD().sync();
            }
            if(cancelled.get())throw new java.io.IOException("Cancelled");
            android.system.Os.link(staging.getAbsolutePath(),target.getAbsolutePath());
            return target;
        }finally{staging.delete();}
    }

    private void exportDocument(android.net.Uri uri,File file,java.util.concurrent.atomic.AtomicBoolean cancelled)throws Exception{
        if(!safeExport(file,downloadDirectory())||cancelled.get())throw new java.io.IOException("Invalid source");
        java.io.FileDescriptor fd=android.system.Os.open(file.getAbsolutePath(),android.system.OsConstants.O_RDONLY|android.system.OsConstants.O_NOFOLLOW|android.system.OsConstants.O_NONBLOCK,0);
        try(java.io.FileInputStream input=new java.io.FileInputStream(fd)){
            android.system.StructStat stat=android.system.Os.fstat(fd);
            if(!android.system.OsConstants.S_ISREG(stat.st_mode)||stat.st_size<0||stat.st_size>FluxSftpClient.MAX_DOWNLOAD_BYTES||cancelled.get())throw new java.io.IOException("Invalid source");
            try(java.io.OutputStream output=activity.getContentResolver().openOutputStream(uri,"wt")){
                long copied=copyBounded(input,output,cancelled);
                if(copied!=stat.st_size)throw new java.io.IOException("Source size changed");
            }
        }finally{try{android.system.Os.close(fd);}catch(Exception ignored){}}
    }

    private void copyDocument(int request,android.net.Uri uri,File export){
        final boolean importing=request==REQUEST_IMPORT;
        final java.util.concurrent.atomic.AtomicBoolean cancelled=new java.util.concurrent.atomic.AtomicBoolean(false);
        transferCancel=cancelled;setBusy(true);progress.setIndeterminate(true);
        cancelTransfer.setText(tr("Отменить копирование","Cancel copy"));cancelTransfer.setEnabled(true);cancelTransfer.setVisibility(View.VISIBLE);
        status.setText(tr("Копирование файла…","Copying file…"));status.setTextColor(accent);
        worker.execute(()->{
            File imported=null;boolean success=false;String reason="";
            try{
                if(importing)imported=importDocument(uri,cancelled);else exportDocument(uri,export,cancelled);
                success=true;
            }catch(Exception e){reason=e.getMessage()==null?"":e.getMessage();}
            final File file=imported;final boolean ok=success;final String error=reason;
            activity.runOnUiThread(()->{
                if(closed)return;if(!available()){close();return;}
                transferCancel=null;cancelTransfer.setVisibility(View.GONE);screen.setCancelable(true);progress.setIndeterminate(true);setBusy(false);
                status.setText(ok?tr("Копирование завершено","Copy complete"):cancelled.get()?tr("Копирование отменено","Copy cancelled"):"Destination exists".equals(error)?tr("Файл уже существует в FluxShell","File already exists in FluxShell"):tr("Ошибка копирования","Copy failed"));
                status.setTextColor(ok?accent:0xFFF87171);
                if(ok&&importing&&file!=null){
                    new AlertDialog.Builder(activity,com.termux.R.style.FluxShell_Dialog)
                        .setTitle(tr("Файл импортирован","File imported"))
                        .setMessage(file.getName()+"\n"+size(file.length())+"\n\n"+tr("Загрузить в текущий каталог сервера?","Upload to current server directory?")+"\n"+path.getText())
                        .setPositiveButton(tr("Загрузить","Upload"),(d,w)->startUpload(file))
                        .setNegativeButton(tr("Позже","Later"),null).show();
                }else if(!ok&&!importing){
                    new AlertDialog.Builder(activity,com.termux.R.style.FluxShell_Dialog)
                        .setTitle(tr("Экспорт не завершён","Export incomplete"))
                        .setMessage(tr("В выбранном хранилище мог остаться неполный файл. Проверьте его через файловый менеджер. Оригинал в FluxShell сохранён.","The selected storage may contain an incomplete file. Check it in the file manager. The original in FluxShell is preserved."))
                        .setPositiveButton("OK",null).show();
                }
            });
        });
    }

    private void chooseLocalUpload(){
        if(closed||busy||!ready)return;
        try{
            File directory=uploadDirectory();
            File[] files=directory.listFiles();
            if(files==null)throw new java.io.IOException();
            ArrayList<File> choices=new ArrayList<>();
            for(File f:files)if(safeUploadFile(f,directory))choices.add(f);
            choices.sort((a,b)->a.getName().compareToIgnoreCase(b.getName()));
            if(choices.isEmpty()){
                new AlertDialog.Builder(activity,com.termux.R.style.FluxShell_Dialog).setTitle(tr("Загрузка на сервер","Upload to server"))
                    .setMessage(tr("Поместите нужные файлы в ~/FluxShell-Uploads через терминал. Максимальный размер: 512 МиБ.","Place files in ~/FluxShell-Uploads using the terminal. Maximum size: 512 MiB.")).setPositiveButton("OK",null).show();return;
            }
            if(choices.size()>500)choices.subList(500,choices.size()).clear();
            String[] labels=new String[choices.size()];
            for(int i=0;i<choices.size();i++)labels[i]=choices.get(i).getName()+" · "+size(choices.get(i).length());
            new AlertDialog.Builder(activity,com.termux.R.style.FluxShell_Dialog).setTitle(tr("Выберите файл · до 500 объектов","Choose file · up to 500 entries")).setItems(labels,(d,w)->{
                File file=choices.get(w);
                new AlertDialog.Builder(activity,com.termux.R.style.FluxShell_Dialog).setTitle(tr("Загрузить на сервер?","Upload to server?"))
                    .setMessage(file.getName()+"\n"+size(file.length())+"\n\n"+path.getText()+"\n"+tr("Перезапись запрещена. Права нового файла: 600.","Overwrite prohibited. New file permissions: 600."))
                    .setPositiveButton(tr("Загрузить","Upload"),(dialog,which)->startUpload(file)).setNegativeButton(tr("Отмена","Cancel"),null).show();
            }).setNegativeButton(tr("Отмена","Cancel"),null).show();
        }catch(Exception e){new AlertDialog.Builder(activity,com.termux.R.style.FluxShell_Dialog).setMessage(tr("Папка загрузок недоступна","Upload directory unavailable")).setPositiveButton("OK",null).show();}
    }

    private void startUpload(File file){
        if(closed||busy||!knownDirectory())return;
        final java.util.concurrent.atomic.AtomicBoolean cancelled=new java.util.concurrent.atomic.AtomicBoolean(false);
        transferCancel=cancelled;setBusy(true);screen.setCancelable(false);
        progress.setIndeterminate(false);progress.setMax(100);progress.setProgress(0);
        cancelTransfer.setEnabled(true);cancelTransfer.setText(tr("Отменить загрузку","Cancel upload"));cancelTransfer.setVisibility(View.VISIBLE);
        status.setText(tr("Подготовка загрузки…","Preparing upload…"));status.setTextColor(accent);
        worker.execute(()->{
            boolean complete=false,uncertain=false;
            String residue=null,error="";
            List<FluxSftpClient.Entry> refreshed=null;
            try{
                if(!safeUploadFile(file,uploadDirectory()))throw new java.io.IOException("Invalid source");
                java.io.FileDescriptor fd=android.system.Os.open(file.getAbsolutePath(),android.system.OsConstants.O_RDONLY|android.system.OsConstants.O_NOFOLLOW|android.system.OsConstants.O_NONBLOCK,0);
                try(java.io.FileInputStream input=new java.io.FileInputStream(fd)){
                    android.system.StructStat stat=android.system.Os.fstat(fd);
                    if(!android.system.OsConstants.S_ISREG(stat.st_mode))throw new java.io.IOException("Invalid source");
                    final long[] lastUpdate={0};
                    residue=client.upload(file.getName(),input,stat.st_size,cancelled,(bytes,total)->{
                        long now=android.os.SystemClock.elapsedRealtime();
                        if(bytes!=total&&now-lastUpdate[0]<150)return;lastUpdate[0]=now;
                        int percent=total==0?100:(int)Math.min(100,bytes*100/total);
                        activity.runOnUiThread(()->{
                            if(closed||transferCancel!=cancelled||cancelled.get())return;
                            progress.setProgress(percent);status.setText(tr("Загрузка: ","Uploading: ")+percent+"% · "+size(bytes)+" / "+size(total));
                        });
                    });
                    complete=true;
                }finally{try{android.system.Os.close(fd);}catch(Exception ignored){}}
                try{refreshed=client.list();}catch(Exception ignored){}
            }catch(FluxSftpClient.UploadFailure e){residue=e.residue;uncertain=e.publicationUncertain;}
            catch(Exception e){error=e.getMessage()==null?"":e.getMessage();}
            final boolean ok=complete,verify=uncertain;
            final String remaining=residue,reason=error;
            final List<FluxSftpClient.Entry> updated=refreshed;
            activity.runOnUiThread(()->{
                if(closed)return;if(!available()){close();return;}
                transferCancel=null;cancelTransfer.setVisibility(View.GONE);screen.setCancelable(true);progress.setIndeterminate(true);setBusy(false);
                if(updated!=null){entries.clear();entries.addAll(updated);filter();}
                String result=ok?tr("Файл загружен","Upload complete"):verify?tr("Проверьте наличие файла на сервере","Verify destination on server"):cancelled.get()?tr("Загрузка отменена","Upload cancelled"):"Destination exists".equals(reason)?tr("Файл уже существует","File already exists"):"Safe upload unsupported".equals(reason)?tr("Сервер не поддерживает безопасную загрузку","Server does not support safe uploads"):tr("Ошибка загрузки","Upload failed");
                status.setText(result);status.setTextColor(ok?accent:0xFFF87171);
                if(remaining!=null||verify)new AlertDialog.Builder(activity,com.termux.R.style.FluxShell_Dialog).setTitle(result).setMessage((verify?tr("Результат публикации не подтверждён. Обновите каталог.\n","Publication unconfirmed. Refresh the directory.\n"):"")+(remaining!=null?tr("Возможно, остался временный каталог:\n","Temporary directory may remain:\n")+remaining:"")).setPositiveButton("OK",null).show();
            });
        });
    }

    private void download(FluxSftpClient.Entry entry){
        if(closed||busy||!ready||!FluxSftpClient.validComponent(entry.name)||entry.symlink||entry.directory)return;
        if(entry.size<0||entry.size>FluxSftpClient.MAX_DOWNLOAD_BYTES){new AlertDialog.Builder(activity,com.termux.R.style.FluxShell_Dialog).setMessage(tr("Максимальный размер файла: 512 МБ","Maximum file size: 512 MB")).setPositiveButton("OK",null).show();return;}
        new AlertDialog.Builder(activity,com.termux.R.style.FluxShell_Dialog).setTitle(tr("Скачать файл?","Download file?"))
            .setMessage(entry.name+"\n"+size(entry.size)+"\n\n~/FluxShell-Downloads\n"+tr("Существующие файлы не перезаписываются.","Existing files will not be overwritten."))
            .setNegativeButton(tr("Отмена","Cancel"),null).setPositiveButton(tr("Скачать","Download"),(d,w)->startDownload(entry.name)).show();
    }

    private void startDownload(String filename){
        if(closed||busy||!ready)return;
        final java.util.concurrent.atomic.AtomicBoolean cancelled=new java.util.concurrent.atomic.AtomicBoolean(false);
        transferCancel=cancelled;setBusy(true);
        progress.setIndeterminate(false);progress.setMax(100);progress.setProgress(0);
        cancelTransfer.setEnabled(true);cancelTransfer.setText(tr("Отменить скачивание","Cancel download"));cancelTransfer.setVisibility(View.VISIBLE);
        status.setText(tr("Подготовка скачивания…","Preparing download…"));status.setTextColor(accent);
        worker.execute(()->{
            File temporary=null;boolean success=false;boolean exists=false;
            try{
                File base=activity.getFilesDir().getCanonicalFile();
                File home=new File(base,"home");
                if(!home.isDirectory()||!home.equals(home.getCanonicalFile()))throw new java.io.IOException("Invalid home directory");
                File directory=new File(home,"FluxShell-Downloads");
                if(!directory.isDirectory()&&!directory.mkdir())throw new java.io.IOException("Cannot create download directory");
                if(!directory.equals(directory.getCanonicalFile()))throw new java.io.IOException("Unsafe download directory");
                File target=new File(directory,filename);
                if(!target.equals(target.getCanonicalFile())||target.exists()){exists=true;throw new java.io.IOException("Destination exists");}
                temporary=File.createTempFile(".flux-download-",".part",directory);
                final long[] lastUpdate={0};
                try(java.io.FileOutputStream output=new java.io.FileOutputStream(temporary)){
                    client.download(filename,output,cancelled,(bytes,total)->{
                        long now=android.os.SystemClock.elapsedRealtime();
                        if(bytes!=total&&now-lastUpdate[0]<150)return;
                        lastUpdate[0]=now;
                        int percent=total==0?100:(int)Math.min(100,bytes*100/total);
                        activity.runOnUiThread(()->{
                            if(closed||transferCancel!=cancelled||cancelled.get())return;
                            progress.setProgress(percent);
                            status.setText(tr("Скачивание: ","Downloading: ")+percent+"% · "+size(bytes)+" / "+size(total));
                        });
                    });
                    output.getFD().sync();
                }
                if(cancelled.get())throw new java.io.IOException("Cancelled");
                android.system.Os.link(temporary.getAbsolutePath(),target.getAbsolutePath());
                success=true;
            }catch(android.system.ErrnoException e){
                exists=e.errno==android.system.OsConstants.EEXIST;
            }catch(Exception ignored){}
            finally{if(temporary!=null)temporary.delete();}
            final boolean complete=success,collision=exists;
            activity.runOnUiThread(()->{
                if(closed)return;if(!available()){close();return;}
                transferCancel=null;cancelTransfer.setVisibility(View.GONE);
                progress.setIndeterminate(true);setBusy(false);
                status.setText(complete?tr("Файл скачан","Download complete"):collision?tr("Файл уже существует","File already exists"):cancelled.get()?tr("Скачивание отменено","Download cancelled"):tr("Ошибка скачивания","Download failed"));
                status.setTextColor(complete?accent:cancelled.get()?muted:0xFFF87171);
                if(complete)new AlertDialog.Builder(activity,com.termux.R.style.FluxShell_Dialog).setTitle(tr("Файл скачан","Download complete")).setMessage("~/FluxShell-Downloads/"+filename).setPositiveButton("OK",null).setNeutralButton(tr("Экспорт","Export"),(d,w)->{try{File f=new File(downloadDirectory(),filename);if(safeExport(f,downloadDirectory()))pickDocument(REQUEST_EXPORT,f);}catch(Exception ignored){Toast.makeText(activity,tr("Файл недоступен","File unavailable"),Toast.LENGTH_SHORT).show();}}).show();
            });
        });
    }

    private interface NameAction{void run(String value);}

    private void askName(String title,String initial,NameAction action){
        if(closed||busy||!ready)return;
        EditText input=new EditText(activity);input.setSingleLine(true);input.setText(initial);input.setSelectAllOnFocus(true);
        input.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(255)});
        AlertDialog dialog=new AlertDialog.Builder(activity,com.termux.R.style.FluxShell_Dialog)
            .setTitle(title).setView(input).setPositiveButton(tr("Сохранить","Save"),null)
            .setNegativeButton(tr("Отмена","Cancel"),null).create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            String name=input.getText().toString();
            if(!FluxSftpClient.validMutationName(name)||name.equals(initial)||name.trim().isEmpty()){input.setError(tr("Недопустимое или прежнее имя","Invalid or unchanged name"));return;}
            dialog.dismiss();action.run(name);
        });
    }

    private void mutate(Operation operation){
        if(closed||busy||!ready)return;
        setBusy(true);status.setText(tr("Выполнение операции…","Working…"));status.setTextColor(muted);
        worker.execute(()->{
            boolean completed=false;String error="";List<FluxSftpClient.Entry> refreshed=null;
            try{operation.run();completed=true;}catch(Exception e){error=e.getMessage()==null?"":e.getMessage();}
            try{refreshed=client.list();}catch(Exception ignored){}
            final boolean ok=completed;final String reason=error;final List<FluxSftpClient.Entry> result=refreshed;
            activity.runOnUiThread(()->{
                if(closed)return;if(!available()){close();return;}
                entries.clear();if(result!=null)entries.addAll(result);filter();setBusy(false);
                String message;
                if(ok)message=result!=null?tr("Операция выполнена","Operation completed"):tr("Операция выполнена. Обновите каталог.","Operation completed. Refresh directory.");
                else if("Destination exists".equals(reason))message=tr("Объект с таким именем уже существует","Destination already exists");
                else if("Safe rename unsupported".equals(reason))message=tr("Безопасное переименование на этом сервере пока недоступно","Safe rename is not yet available on this server");
                else if("Object changed; refresh directory".equals(reason))message=tr("Объект изменился. Повторите выбор.","Object changed. Select it again.");
                else message=tr("Операция не подтверждена. Проверьте каталог и права доступа.","Operation unconfirmed. Check directory and permissions.");
                status.setText(message);status.setTextColor(ok?accent:0xFFF87171);
                if(!ok||result==null)new AlertDialog.Builder(activity,com.termux.R.style.FluxShell_Dialog).setMessage(message).setPositiveButton("OK",null).show();
            });
        });
    }

    private void createFolder(){
        if(closed||busy||!knownDirectory())return;
        final String directory=path.getText().toString();
        askName(tr("Новый каталог","New directory"),"",name->mutate(()->client.createDirectory(directory,name)));
    }

    private void previewFile(FluxSftpClient.Entry entry){
        if(closed||busy||!ready||entry.directory||entry.symlink)return;
        final String directory=path.getText().toString();
        setBusy(true);status.setText(tr("Чтение файла…","Reading file…"));status.setTextColor(muted);
        worker.execute(()->{
            String value=null,error="";
            try{value=client.previewText(directory,entry);}catch(Exception e){error=e.getMessage()==null?"":e.getMessage();}
            final String content=value,reason=error;
            activity.runOnUiThread(()->{
                if(closed)return;if(!available()){close();return;}
                setBusy(false);
                if(content==null){
                    String message="Preview size limit exceeded".equals(reason)?tr("Файл больше 256 КиБ","File exceeds 256 KiB"):tr("Не удалось открыть текстовый файл UTF-8","Cannot open UTF-8 text file");
                    status.setText(message);status.setTextColor(0xFFF87171);
                    new AlertDialog.Builder(activity,com.termux.R.style.FluxShell_Dialog).setMessage(message).setPositiveButton("OK",null).show();return;
                }
                status.setText(tr("Файл прочитан","File opened"));status.setTextColor(accent);
                TextView textView=label(content.isEmpty()?tr("Пустой файл","Empty file"):content,13,text);
                textView.setTypeface(android.graphics.Typeface.MONOSPACE);textView.setTextIsSelectable(true);
                textView.setPadding(dp(14),dp(12),dp(14),dp(12));
                textView.setBackgroundColor(bg);
                ScrollView scroll=new ScrollView(activity);scroll.addView(textView);
                LinearLayout container=new LinearLayout(activity);container.setOrientation(LinearLayout.VERTICAL);
                container.addView(label(tr("Только чтение · UTF-8","Read-only · UTF-8"),12,muted));
                container.addView(scroll,new LinearLayout.LayoutParams(-1,dp(360)));
                AlertDialog dialog=new AlertDialog.Builder(activity,com.termux.R.style.FluxShell_Dialog)
                    .setTitle(entry.name).setView(container).setPositiveButton(tr("Закрыть","Close"),null).create();
                dialog.show();
                if(dialog.getWindow()!=null)dialog.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
            });
        });
    }

    private void editPermissions(FluxSftpClient.Entry entry){
        if(closed||busy||!ready||entry.symlink)return;
        if((entry.permissions&07000)!=0){
            new AlertDialog.Builder(activity,com.termux.R.style.FluxShell_Dialog)
                .setMessage(tr("Изменение объектов со специальными битами доступа пока недоступно.","Objects with special permission bits cannot be modified yet.")).setPositiveButton("OK",null).show();return;
        }
        final String directory=path.getText().toString();
        final int originalMode=entry.permissions&0777;
        final int[] mode={originalMode};
        LinearLayout form=new LinearLayout(activity);form.setOrientation(LinearLayout.VERTICAL);form.setPadding(dp(12),dp(8),dp(12),dp(8));
        form.addView(label(entry.name,16,text));
        TextView summary=label(String.format(Locale.ROOT,"%03o",mode[0]),28,accent);summary.setGravity(android.view.Gravity.CENTER);form.addView(summary);
        CheckBox[] boxes=new CheckBox[9];
        String[] groups={tr("Владелец","Owner"),tr("Группа","Group"),tr("Остальные","Others")};
        String[] names={tr("Чтение","Read"),tr("Запись","Write"),tr("Запуск","Execute")};
        for(int row=0;row<3;row++){
            form.addView(label(groups[row],14,text));
            LinearLayout options=new LinearLayout(activity);
            for(int col=0;col<3;col++){
                int index=row*3+col,bit=1<<(8-index);
                CheckBox box=new CheckBox(activity);boxes[index]=box;
                box.setText(names[col]);box.setTextSize(12);box.setChecked((mode[0]&bit)!=0);
                box.setOnCheckedChangeListener((v,checked)->{
                    if(checked)mode[0]|=bit;else mode[0]&=~bit;
                    summary.setText(String.format(Locale.ROOT,"%03o",mode[0]));
                });
                options.addView(box,new LinearLayout.LayoutParams(0,-2,1));
            }
            form.addView(options);
        }
        LinearLayout presets=new LinearLayout(activity);
        for(int preset:new int[]{0600,0644,0700,0755}){
            TextView quick=button(String.format(Locale.ROOT,"%03o",preset),()->{
                for(int i=0;i<boxes.length;i++)boxes[i].setChecked((preset&(1<<(8-i)))!=0);
            });
            presets.addView(quick,new LinearLayout.LayoutParams(0,dp(48),1));
        }
        form.addView(presets);
        form.addView(label(tr("Права изменяются только для выбранного объекта. Для каталогов запуск разрешает вход внутрь.","Only the selected object is modified. Execute permission allows directory traversal."),12,muted));
        ScrollView scroll=new ScrollView(activity);scroll.addView(form);
        new AlertDialog.Builder(activity,com.termux.R.style.FluxShell_Dialog)
            .setTitle(tr("Права доступа","Permissions")).setView(scroll).setNegativeButton(tr("Отмена","Cancel"),null)
            .setPositiveButton(tr("Применить","Apply"),(d,w)->{
                final int selected=mode[0];
                if(selected==originalMode)return;
                new AlertDialog.Builder(activity,com.termux.R.style.FluxShell_Dialog)
                    .setTitle(tr("Изменить права?","Change permissions?"))
                    .setMessage(directory+"\n"+entry.name+"\n\n"+String.format(Locale.ROOT,"%03o → %03o",originalMode,selected))
                    .setNegativeButton(tr("Отмена","Cancel"),null)
                    .setPositiveButton(tr("Подтвердить","Confirm"),(dialog,which)->mutate(()->client.changePermissions(directory,entry,selected))).show();
            }).show();
    }

    private void entryActions(FluxSftpClient.Entry entry){
        if(closed||busy||!ready)return;
        if(entry.symlink||!FluxSftpClient.validMutationName(entry.name)||((entry.permissions&0170000)!=0100000&&(entry.permissions&0170000)!=0040000)){
            Toast.makeText(activity,tr("Изменение этого объекта недоступно","This object cannot be modified"),Toast.LENGTH_SHORT).show();return;
        }
        final String directory=path.getText().toString();
        new AlertDialog.Builder(activity,com.termux.R.style.FluxShell_Dialog).setTitle(entry.name)
            .setItems(entry.directory?new String[]{tr("Переименовать","Rename"),tr("Удалить","Delete"),tr("Права доступа","Permissions")}:new String[]{tr("Переименовать","Rename"),tr("Удалить","Delete"),tr("Права доступа","Permissions"),tr("Просмотр текста","View text")},(d,w)->{
                if(w==2){editPermissions(entry);return;}
                if(w==3){previewFile(entry);return;}
                if(w==0){
                    askName(tr("Новое имя","New name"),entry.name,name->mutate(()->client.renameEntry(directory,entry,name)));
                }else{
                    new AlertDialog.Builder(activity,com.termux.R.style.FluxShell_Dialog)
                        .setTitle(tr("Удалить объект?","Delete object?"))
                        .setMessage(directory+"\n"+entry.name+"\n\n"+tr("Удаление необратимо. Каталог можно удалить только если он пуст.","Deletion is permanent. Only empty directories can be removed."))
                        .setNegativeButton(tr("Отмена","Cancel"),null)
                        .setPositiveButton(tr("Удалить","Delete"),(dialog,which)->mutate(()->client.deleteEntry(directory,entry))).show();
                }
            }).setNegativeButton(tr("Отмена","Cancel"),null).show();
    }

    private void select(FluxSftpClient.Entry e){
        if(busy||!ready||closed)return;
        if(e.directory&&!e.symlink&&FluxSftpClient.validComponent(e.name)){load(()->client.enter(e.name));return;}
        String kind=e.symlink?tr("Символическая ссылка","Symbolic link"):e.directory?tr("Каталог","Directory"):tr("Файл","File");
        AlertDialog.Builder details=new AlertDialog.Builder(activity,com.termux.R.style.FluxShell_Dialog).setTitle(e.name)
            .setMessage(kind+"\n"+tr("Размер: ","Size: ")+size(e.size)+"\n"+tr("Права: ","Permissions: ")+Integer.toOctalString(e.permissions&0777)+"\n"+tr("Изменён: ","Modified: ")+java.text.DateFormat.getDateTimeInstance().format(new java.util.Date(Integer.toUnsignedLong(e.modified)*1000L)))
            .setPositiveButton("OK",null);
        if(!e.directory&&!e.symlink&&(e.permissions&0170000)==0100000&&FluxSftpClient.validComponent(e.name))details.setNeutralButton(tr("Скачать","Download"),(d,w)->download(e));
        details.setNegativeButton(tr("Действия","Actions"),(d,w)->entryActions(e));
        details.show();
    }

    private void show(byte[] secret){
        if(activity.fluxSftpBrowser!=null&&activity.fluxSftpBrowser!=this)activity.fluxSftpBrowser.destroyBrowser();
        activity.fluxSftpBrowser=this;
        screen=new Dialog(activity);screen.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        LinearLayout body=new LinearLayout(activity);body.setOrientation(LinearLayout.VERTICAL);body.setPadding(dp(14),dp(12),dp(14),dp(12));body.setBackgroundColor(bg);
        LinearLayout header=new LinearLayout(activity);header.setGravity(android.view.Gravity.CENTER_VERTICAL);
        TextView back=button("←",()->{if(transferCancel==null&&documentRequest==0)screen.dismiss();else Toast.makeText(activity,tr("Сначала завершите или отмените передачу","Finish or cancel the transfer first"),Toast.LENGTH_SHORT).show();});back.setContentDescription(tr("Закрыть SFTP","Close SFTP"));header.addView(back,new LinearLayout.LayoutParams(dp(48),dp(48)));
        TextView title=label(name,22,text);title.setTypeface(null,1);title.setPadding(dp(12),0,dp(6),0);header.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        refresh=button("↻",()->load(()->{}));refresh.setContentDescription(tr("Обновить","Refresh"));header.addView(refresh,new LinearLayout.LayoutParams(dp(48),dp(48)));body.addView(header);
        status=label("",13,muted);status.setPadding(0,dp(10),0,dp(10));status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);body.addView(status);
        progress=new ProgressBar(activity,null,android.R.attr.progressBarStyleHorizontal);progress.setIndeterminate(true);body.addView(progress,new LinearLayout.LayoutParams(-1,dp(4)));
        cancelTransfer=button(tr("Отменить скачивание","Cancel download"),()->{
            if(transferCancel!=null){
                transferCancel.set(true);cancelTransfer.setEnabled(false);
                cancelTransfer.setText(tr("Отмена…","Cancelling…"));
                status.setText(tr("Отмена передачи…","Cancelling transfer…"));
            }
        });
        cancelTransfer.setTextColor(0xFFF87171);cancelTransfer.setVisibility(View.GONE);body.addView(cancelTransfer);
        LinearLayout location=new LinearLayout(activity);location.setGravity(android.view.Gravity.CENTER_VERTICAL);
        up=button("↑",()->load(()->client.parent()));up.setContentDescription(tr("На уровень выше","Parent directory"));location.addView(up,new LinearLayout.LayoutParams(dp(48),dp(48)));
        path=label("—",13,accent);path.setPadding(dp(12),dp(8),dp(6),dp(8));path.setTextIsSelectable(true);location.addView(path,new LinearLayout.LayoutParams(0,-2,1));body.addView(location);
        search=new EditText(activity);search.setSingleLine(true);search.setHint(tr("Поиск файлов","Search files"));search.setTextColor(text);search.setHintTextColor(muted);search.setPadding(dp(12),0,dp(12),0);search.setBackground(shape(surface));body.addView(search,new LinearLayout.LayoutParams(-1,dp(48)));
        counter=label("",12,muted);counter.setPadding(0,dp(10),0,dp(8));body.addView(counter);
        list=new ListView(activity);list.setDividerHeight(dp(1));
        adapter=new BaseAdapter(){
            public int getCount(){return filtered.size();}
            public Object getItem(int position){return filtered.get(position);}
            public long getItemId(int position){return position;}
            public View getView(int position,View convert,android.view.ViewGroup parent){
                FluxSftpClient.Entry e=filtered.get(position);
                LinearLayout row=new LinearLayout(activity);row.setGravity(android.view.Gravity.CENTER_VERTICAL);row.setPadding(dp(12),dp(10),dp(12),dp(10));row.setMinimumHeight(dp(64));row.setBackgroundColor(surface);
                ImageView icon=new ImageView(activity);icon.setImageResource(e.directory?com.termux.R.drawable.ic_flux_ui_folder:android.R.drawable.ic_menu_save);icon.setColorFilter(e.directory?0xFFFBBF24:muted);row.addView(icon,new LinearLayout.LayoutParams(dp(28),dp(28)));
                LinearLayout info=new LinearLayout(activity);info.setOrientation(LinearLayout.VERTICAL);info.setPadding(dp(12),0,dp(8),0);
                TextView filename=label(e.name,16,text);filename.setMaxLines(2);filename.setEllipsize(android.text.TextUtils.TruncateAt.END);info.addView(filename);
                info.addView(label(e.symlink?tr("Ссылка","Link"):e.directory?tr("Каталог","Directory"):size(e.size),12,muted));row.addView(info,new LinearLayout.LayoutParams(0,-2,1));row.addView(label("›",22,muted));return row;
            }
        };
        list.setAdapter(adapter);list.setOnItemClickListener((parent,view,position,id)->{if(position>=0&&position<filtered.size())select(filtered.get(position));});list.setOnItemLongClickListener((parent,view,position,id)->{if(position>=0&&position<filtered.size())entryActions(filtered.get(position));return true;});body.addView(list,new LinearLayout.LayoutParams(-1,0,1));
        search.addTextChangedListener(new android.text.TextWatcher(){public void beforeTextChanged(CharSequence s,int start,int count,int after){}public void onTextChanged(CharSequence s,int start,int before,int count){filter();}public void afterTextChanged(android.text.Editable e){}});
        LinearLayout fileActions=new LinearLayout(activity);fileActions.setGravity(android.view.Gravity.CENTER_VERTICAL);fileActions.setPadding(0,dp(6),0,0);
        uploadButton=button(tr("↑ На сервер","↑ Upload"),this::chooseUpload);uploadButton.setContentDescription(tr("Загрузить файл на сервер","Upload file to server"));uploadButton.setTextSize(12);
        fileActions.addView(uploadButton,new LinearLayout.LayoutParams(0,dp(48),1));
        exportButton=button(tr("↓ На телефон","↓ Export"),this::chooseExport);exportButton.setContentDescription(tr("Экспорт в память телефона","Export to phone storage"));exportButton.setTextSize(12);
        LinearLayout.LayoutParams exportParams=new LinearLayout.LayoutParams(0,dp(48),1);exportParams.leftMargin=dp(4);fileActions.addView(exportButton,exportParams);
        mkdirButton=button(tr("+ Папка","+ Folder"),this::createFolder);mkdirButton.setContentDescription(tr("Создать удалённый каталог","Create remote directory"));mkdirButton.setTextSize(12);
        LinearLayout.LayoutParams mkdirParams=new LinearLayout.LayoutParams(0,dp(48),1);mkdirParams.leftMargin=dp(4);fileActions.addView(mkdirButton,mkdirParams);body.addView(fileActions);
        TextView footer=label(tr("Защищённое SFTP · передача файлов","Secure SFTP · file transfers"),12,muted);footer.setPadding(0,dp(10),0,0);body.addView(footer);
        body.setFocusableInTouchMode(true);body.requestFocus();screen.setContentView(body);screen.setOnDismissListener(d->close());screen.show();FluxUiMotion.enter(header);FluxUiMotion.enter(fileActions);
        android.view.Window w=screen.getWindow();if(w!=null){w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(bg));w.setLayout(-1,-1);w.setStatusBarColor(bg);w.setNavigationBarColor(bg);w.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN|android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);}
        filter();load(()->{try{client=FluxSftpClient.open(knownHosts,host,user,port,keepalive,timeout,identity,secret);}finally{Arrays.fill(secret,(byte)0);}});
    }

    void destroyBrowser(){
        close();
        if(screen!=null&&screen.isShowing())screen.dismiss();
    }

    private void close(){
        if(closed)return;closed=true;
        documentRequest=0;pendingExport=null;
        if(activity.fluxSftpBrowser==this)activity.fluxSftpBrowser=null;
        if(transferCancel!=null)transferCancel.set(true);
        worker.execute(()->{if(client!=null){client.close();client=null;}});worker.shutdown();
    }
}
