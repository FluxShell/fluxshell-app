package com.termux.app;
import android.content.Context;
import android.system.*;
import java.io.*;
import java.util.concurrent.ConcurrentHashMap;
import com.termux.terminal.TerminalSession;
final class FluxCommandNotifications {
 private static final ConcurrentHashMap<TerminalSession,File> queues=new ConcurrentHashMap<>();
 private static File directory(File parent,String name)throws Exception{File f=new File(parent,name);if(!f.getCanonicalFile().equals(new File(parent.getCanonicalFile(),name)))throw new IOException();if(!f.isDirectory()&&!f.mkdir())throw new IOException();Os.chmod(f.getAbsolutePath(),0700);return f;}
 static void prepare(Context c,TerminalSession s){File queue=null;try{File base=directory(c.getFilesDir(),"flux-notify"),bin=directory(base,"bin"),events=directory(base,"events");File tmp=File.createTempFile("notify-",".tmp",bin);try{try(InputStream in=c.getAssets().open("flux-notify/flux-notify");FileOutputStream out=new FileOutputStream(tmp)){byte[] b=new byte[4096];int r;while((r=in.read(b))!=-1)out.write(b,0,r);}if(!tmp.setExecutable(true,true)||!tmp.renameTo(new File(bin,"flux-notify")))throw new IOException();}finally{tmp.delete();}queue=new File(events,s.mHandle);if(!queue.mkdir())return;Os.chmod(queue.getAbsolutePath(),0700);if(s.configureFluxNotify(queue.getAbsolutePath(),bin.getAbsolutePath()))queues.put(s,queue);else queue.delete();}catch(Exception e){if(queue!=null)queue.delete();}}
 private static int read(File f){FileDescriptor fd=null;try{fd=Os.open(f.getAbsolutePath(),OsConstants.O_RDONLY|OsConstants.O_NOFOLLOW|OsConstants.O_NONBLOCK,0);StructStat st=Os.fstat(fd);if(!OsConstants.S_ISREG(st.st_mode)||st.st_size<2||st.st_size>4)return -1;byte[] b=new byte[8];int used=0,r;while(used<b.length&&(r=Os.read(fd,b,used,b.length-used))>0)used+=r;String v=new String(b,0,used,java.nio.charset.StandardCharsets.US_ASCII);return FluxNotificationPolicy.parseExitCode(v);}catch(Exception e){return -1;}finally{if(fd!=null)try{Os.close(fd);}catch(Exception ignored){}}}
 private static void drain(TermuxService service,TerminalSession s,File dir){File[] files=dir.listFiles((parent,name)->name.matches("done\\.[A-Za-z0-9]{8}"));if(files==null)return;for(int i=0;i<Math.min(32,files.length);i++){File f=files[i];int code=read(f);if(code<0)android.util.Log.w("FluxNotifications","Invalid command event");if(f.delete()&&code>=0)service.notifyFluxCommand(s,code);}}
 static void poll(TermuxService service){for(java.util.Map.Entry<TerminalSession,File> e:queues.entrySet())drain(service,e.getKey(),e.getValue());}
 private static boolean safeDirectory(File dir){try{return dir.isDirectory()&&dir.getCanonicalFile().equals(new File(dir.getParentFile().getCanonicalFile(),dir.getName()));}catch(IOException e){return false;}}
 private static void clean(File dir){if(!safeDirectory(dir))return;new File(dir,".queue.lock").delete();File[] files=dir.listFiles((p,n)->n.matches("(done|pending)\\.[A-Za-z0-9]{8}"));if(files!=null)for(File f:files)f.delete();dir.delete();}
 static void finish(TermuxService service,TerminalSession s){File f=queues.remove(s);if(f!=null){try{drain(service,s,f);}finally{clean(f);}}}
 static void reap(Context c){try{File base=directory(c.getFilesDir(),"flux-notify"),events=directory(base,"events");File[] dirs=events.listFiles();if(dirs==null)return;for(File f:dirs)if(f.getName().matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")&&!queues.containsValue(f))clean(f);}catch(Exception ignored){}}
 static void clear(){for(File f:queues.values())clean(f);queues.clear();}
}
