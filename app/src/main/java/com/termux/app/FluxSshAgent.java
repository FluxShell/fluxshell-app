package com.termux.app;
import java.io.*;
import android.widget.Toast;
final class FluxSshAgent {
 private static java.lang.ref.WeakReference<com.termux.terminal.TerminalSession> agent=new java.lang.ref.WeakReference<>(null);
 static void run(TermuxActivity a,String action){run(a,action,null);}
 static void run(TermuxActivity a,String action,String key){
  if(!action.matches("start|status|list|clear|lock|unlock|add|remove|stop"))return;
  if(a.getTermuxService()==null||a.getTermuxTerminalSessionClient()==null)return;
  com.termux.terminal.TerminalSession running=agent.get();
  if(action.equals("stop")){stop(a,running);return;}
  if(action.equals("start")&&running!=null&&running.isRunning())return;
  try{
   File dir=new File(a.getFilesDir(),"flux-agent");
   if(!dir.isDirectory()&&!dir.mkdirs())throw new IOException();
   File script=new File(dir,"agent.sh"),tmp=File.createTempFile("agent-",".tmp",dir);
   try{
    try(InputStream in=a.getAssets().open("flux-agent/agent.sh");FileOutputStream out=new FileOutputStream(tmp)){byte[] b=new byte[4096];int n;while((n=in.read(b))!=-1)out.write(b,0,n);out.getFD().sync();}
    if(!tmp.renameTo(script))throw new IOException();
   }finally{tmp.delete();}
   File shell=new File(a.getFilesDir(),"usr/bin/sh");
   if(!shell.canExecute())throw new IOException();
   a.getDrawer().closeDrawers();
   com.termux.terminal.TerminalSession created=a.getTermuxTerminalSessionClient().addNewCommandSession(shell.getAbsolutePath(),key==null?new String[]{script.getAbsolutePath(),action}:new String[]{script.getAbsolutePath(),action,key},false,"SSH Agent: "+action);
   if(created!=null)FluxNavigationStack.exit(a);if(action.equals("start")&&created!=null)agent=new java.lang.ref.WeakReference<>(created);
  }catch(IOException e){Toast.makeText(a,"SSH Agent unavailable",Toast.LENGTH_LONG).show();}
 }
 private static void stop(TermuxActivity a,com.termux.terminal.TerminalSession running){
  if(running==null||!running.isRunning()||a.getTermuxService().getTermuxSessionForTerminalSession(running)==null){Toast.makeText(a,"Нет управляемой сессии агента",Toast.LENGTH_LONG).show();return;}
  int pid=running.getPid();
  try{if(pid<=1)throw new IOException();android.system.StructStat expected=android.system.Os.stat(new File(a.getFilesDir(),"usr/bin/ssh-agent").getAbsolutePath());android.system.StructStat actual=android.system.Os.stat("/proc/"+pid+"/exe");if(expected.st_ino!=actual.st_ino||expected.st_dev!=actual.st_dev||running.getPid()!=pid||!running.isRunning())throw new IOException();android.system.Os.kill(pid,android.system.OsConstants.SIGTERM);
   new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(()->{if(a.isDestroyed())return;boolean stopped=!running.isRunning();Toast.makeText(a,stopped?"SSH Agent остановлен":"Остановка агента не подтверждена",Toast.LENGTH_LONG).show();},2000);
  }catch(Exception e){Toast.makeText(a,"Не удалось безопасно остановить SSH Agent",Toast.LENGTH_LONG).show();}
 }
 static int status(TermuxActivity a){
  try{
   ProcessBuilder p=new ProcessBuilder(new File(a.getFilesDir(),"usr/bin/sh").getAbsolutePath(),"-c","exec timeout -k 1 3 ssh-add -l >/dev/null 2>&1");
   java.util.Map<String,String> e=p.environment();e.clear();e.putAll(new com.termux.shared.termux.shell.command.environment.TermuxShellEnvironment().getEnvironment(a,false));
   e.put("SSH_AUTH_SOCK",e.get("HOME")+"/.ssh/fluxshell-agent/agent.sock");
   return p.start().waitFor();
  }catch(InterruptedException ex){Thread.currentThread().interrupt();return -1;}catch(IOException|RuntimeException ex){return -1;}
 }
 static void watch(TermuxActivity a,android.app.Dialog dialog,android.widget.TextView label){
  if(!dialog.isShowing()||a.isFinishing()||a.isDestroyed())return;
  new Thread(()->{int r=status(a);a.runOnUiThread(()->{
   if(!dialog.isShowing()||a.isFinishing()||a.isDestroyed())return;
   label.setText(r==0?"Агент активен · ключи загружены":r==1?"Нет доступных ключей или агент заблокирован":r==2?"Агент недоступен":"Статус неизвестен");
   FluxDesignTokens.Palette palette=FluxSftpUi.palette(a);label.setTextColor(r==0?palette.primary:r==1?palette.warning:r==2?palette.error:palette.muted);
   label.postDelayed(()->watch(a,dialog,label),3000);
  });},"FluxAgentStatus").start();
 }
}
