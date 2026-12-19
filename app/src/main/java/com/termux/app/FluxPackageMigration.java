package com.termux.app;
import com.termux.R;

import androidx.appcompat.app.AlertDialog;
import android.widget.Toast;
import com.termux.terminal.TerminalSession;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

final class FluxPackageMigration {
    private static final File PREFIX=new File("/data/data/com.fluxshell/files/usr");
    private static WeakReference<TerminalSession> migration=new WeakReference<>(null);
    private static WeakReference<AlertDialog> dialog=new WeakReference<>(null);
    private static String tr(String ru,String en){return Locale.getDefault().getLanguage().equals("ru")?ru:en;}
    private static boolean hasRequiredVersion(){
        File database=new File(PREFIX,"var/lib/dpkg/status");
        try(java.io.BufferedReader reader=new java.io.BufferedReader(new java.io.FileReader(database))){
            String name="",status="",version="";
            while(true){
                String line=reader.readLine();
                if(line==null || line.isEmpty()){
                    if(name.equals("termux-tools")){
                        if(!status.equals("install ok installed") && !status.equals("hold ok installed"))return false;
                        String base="1.46.0+really1.45.0-";
                        if(!version.startsWith(base))return false;
                        String revision=version.substring(base.length());
                        return revision.matches("[0-9]+") && new java.math.BigInteger(revision).compareTo(java.math.BigInteger.valueOf(18))>=0;
                    }
                    if(line==null)break;
                    name="";status="";version="";
                }else if(line.startsWith("Package: "))name=line.substring(9).trim();
                else if(line.startsWith("Status: "))status=line.substring(8).trim();
                else if(line.startsWith("Version: "))version=line.substring(9).trim();
            }
        }catch(IOException e){return false;}
        return false;
    }
    private static boolean supportsStatus(){
        if(!hasRequiredVersion())return false;
        File wrapper=new File(PREFIX,"bin/flux-ssh");
        if(!wrapper.canExecute() || wrapper.length()>32768) return false;
        try(FileInputStream in=new FileInputStream(wrapper)){
            byte[] data=new byte[32768]; int used=0,n;
            while(used<data.length && (n=in.read(data,used,data.length-used))>0)used+=n;
            String content=new String(data,0,used,StandardCharsets.UTF_8);
            return content.contains("FLUX_INDEPENDENT_AUTH_V1") && content.contains("FLUX_NATIVE_ASKPASS_V1") && content.contains("--agent) agent=1; shift;;") && content.contains("--jump-identity") && content.contains("--jump") && content.contains("--host-key-alias") && content.contains("--state-id") && content.contains("--session") && content.contains("--retries") && content.contains("--keepalive") && content.contains("--connect-timeout") && content.contains("BatchMode=no -o NumberOfPasswordPrompts=1");
        }catch(IOException e){return false;}
    }
    static void maybeOffer(TermuxActivity activity){
        if(new File(PREFIX,"bin/flux-ssh").isFile() && !supportsStatus())offer(activity);
    }
    static boolean requireStatusSupport(TermuxActivity activity){
        if(supportsStatus())return true;
        offer(activity);return false;
    }
    private static boolean showRunning(TermuxActivity activity){
        TerminalSession session=migration.get();
        if(session==null || !session.isRunning() || activity.getTermuxService()==null || activity.getTermuxTerminalSessionClient()==null || activity.getTermuxService().getTermuxSessionForTerminalSession(session)==null)return false;
        activity.getDrawer().closeDrawers();
        activity.getTermuxTerminalSessionClient().setCurrentSession(session);
        return true;
    }
    private static void offer(TermuxActivity activity){
        if(activity.isFinishing() || activity.isDestroyed() || activity.getTermuxService()==null)return;
        if(showRunning(activity))return;
        AlertDialog current=dialog.get();
        if(current!=null && current.isShowing())return;
        FluxUi ui=new FluxUi(activity);android.widget.ScrollView content=new android.widget.ScrollView(activity);android.widget.LinearLayout body=ui.column();body.setPadding(ui.dp(20),ui.dp(16),ui.dp(20),ui.dp(16));body.setBackgroundColor(ui.p.background);android.widget.LinearLayout card=ui.card(body);android.widget.ImageView icon=new android.widget.ImageView(activity);icon.setImageResource(R.drawable.ic_flux_nav_package);icon.setColorFilter(ui.p.primary);icon.setImportantForAccessibility(android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO);card.addView(icon,new android.widget.LinearLayout.LayoutParams(ui.dp(36),ui.dp(36)));android.widget.TextView heading=ui.text("termux-tools",22,ui.p.text);heading.setPadding(0,ui.dp(12),0,ui.dp(10));card.addView(heading);android.widget.TextView description=ui.text(tr("Для нового механизма SSH необходимо обновить termux-tools. Ключи, профили и пользовательские файлы не удаляются. Интернет не требуется. Перед обновлением завершите другие операции APT и dpkg.","The new SSH engine requires a termux-tools update. Keys, profiles and user files are not removed. No internet is required. Finish other APT and dpkg operations first."),14,ui.p.text);description.setLineSpacing(ui.dp(3),1f);card.addView(description);content.addView(body);
        AlertDialog update=new AlertDialog.Builder(activity,R.style.FluxShell_Dialog)
            .setTitle(tr("Обновление компонентов FluxShell","FluxShell component update"))
            .setView(content)
            .setNegativeButton(tr("Позже","Later"),null)
            .setPositiveButton(tr("Обновить","Update"),(d,w)->start(activity)).create();
        dialog=new WeakReference<>(update);update.show();
    }
    private static void copyAsset(TermuxActivity activity,File directory,String name)throws IOException{
        File tmp=File.createTempFile("migration-",".tmp",directory);
        try{
            try(InputStream in=activity.getAssets().open("flux-migration/"+name);FileOutputStream out=new FileOutputStream(tmp)){
                byte[] buffer=new byte[8192];int n;while((n=in.read(buffer))!=-1)out.write(buffer,0,n);out.getFD().sync();
            }
            if(!tmp.renameTo(new File(directory,name)))throw new IOException("Asset replacement failed");
        }finally{if(tmp.exists())tmp.delete();}
    }
    private static void start(TermuxActivity activity){
        if(activity.getTermuxService()==null || activity.getTermuxTerminalSessionClient()==null || showRunning(activity))return;
        File shell=new File(PREFIX,"bin/sh");
        if(!shell.canExecute() || !new File(PREFIX,"bin/dpkg").canExecute()){
            Toast.makeText(activity,tr("Пакетный менеджер недоступен","Package manager unavailable"),Toast.LENGTH_LONG).show();return;
        }
        File directory=new File(activity.getFilesDir(),"flux-migration");
        try{
            if(!directory.isDirectory() && !directory.mkdirs())throw new IOException("Migration directory unavailable");
            copyAsset(activity,directory,"upgrade.sh");copyAsset(activity,directory,"termux-tools.deb");
        }catch(IOException e){Toast.makeText(activity,tr("Не удалось подготовить обновление","Cannot prepare update"),Toast.LENGTH_LONG).show();return;}
        TerminalSession before=activity.getCurrentSession();int count=activity.getTermuxService().getTermuxSessionsSize();
        activity.getTermuxTerminalSessionClient().addNewCommandSession(shell.getAbsolutePath(),new String[]{new File(directory,"upgrade.sh").getAbsolutePath(),new File(directory,"termux-tools.deb").getAbsolutePath()},false,tr("Обновление FluxShell","FluxShell update"));
        TerminalSession after=activity.getCurrentSession();
        if(after!=null && after!=before && activity.getTermuxService().getTermuxSessionsSize()>count)migration=new WeakReference<>(after);
    }
}
