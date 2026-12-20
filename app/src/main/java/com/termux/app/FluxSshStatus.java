package com.termux.app;

import android.view.View;
import android.widget.TextView;
import com.termux.terminal.TerminalSession;
import java.io.File;
import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Iterator;
import java.util.Locale;

public final class FluxSshStatus {
    private static final class Binding {
        final String id,target,profile;
        final int port;
        Binding(String id,String target,int port,String profile){this.id=id;this.target=target;this.port=port;this.profile=profile;}
    }
    private static final Map<TerminalSession,Binding> IDS=new IdentityHashMap<>();
    static void bind(TerminalSession session,String id,String target,int port,String profile){
        if(session!=null && id.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")) IDS.put(session,new Binding(id,target,port,profile));
    }
    static String reconnectProfile(TerminalSession session){
        if(session==null||session.isRunning())return null;
        Binding binding=IDS.get(session);return binding==null?null:binding.profile;
    }
    private static boolean sameRoute(String stored,org.json.JSONObject p){try{org.json.JSONObject q=new org.json.JSONObject(stored);return p.optBoolean("persistent")==q.optBoolean("native_tmux")&&FluxSshProfileCredentials.route(p).equals(FluxSshProfileCredentials.route(q));}catch(Exception e){return false;}}
    static TerminalSession findRunning(TermuxService service,String target,int port,org.json.JSONObject profile){
        if(service==null)return null;
        for(Map.Entry<TerminalSession,Binding> entry:IDS.entrySet()){
            TerminalSession session=entry.getKey(); Binding b=entry.getValue();
            if(b.port==port && target.equals(b.target) && sameRoute(b.profile,profile) && session.isRunning() && service.getTermuxSessionForTerminalSession(session)!=null)return session;
        }
        return null;
    }
    static void prune(TermuxService service){
        if(service==null)return;
        Iterator<Map.Entry<TerminalSession,Binding>> it=IDS.entrySet().iterator();
        while(it.hasNext()){
            Map.Entry<TerminalSession,Binding> entry=it.next();
            TerminalSession session=entry.getKey();
            if(session.isRunning() || service.getTermuxSessionForTerminalSession(session)!=null)continue;
            File file=fileFor(entry.getValue().id);
            if(!file.exists() || file.delete())it.remove();
        }
    }
    private static File fileFor(String id){return new File("/data/data/com.fluxshell/files/usr/tmp","flux-ssh-status-"+id);}
    private static String tr(String ru,String en){return Locale.getDefault().getLanguage().equals("ru")?ru:en;}
    private static String read(String id){
        File file=fileFor(id);
        if(!file.isFile() || file.length()>96) return "";
        try(FileInputStream in=new FileInputStream(file)){
            byte[] data=new byte[97]; int n=in.read(data);
            return n>0 && n<=96?new String(data,0,n,StandardCharsets.US_ASCII).trim():"";
        }catch(Exception e){return "";}
    }
    public static int tabColor(TerminalSession session){
        if(session==null)return 0xFF98A6A1;
        Binding binding=IDS.get(session);
        if(binding==null)return 0xFF98A6A1;
        String status=read(binding.id);
        if(status.equals("exhausted")||status.startsWith("failed "))return 0xFFF87171;
        if(!session.isRunning())return 0xFF64748B;
        if(status.equals("connected"))return 0xFF34D399;
        if(status.startsWith("retry_wait ")||status.startsWith("retry_connect "))return 0xFFFBBF24;
        if(status.equals("connecting"))return 0xFF60A5FA;
        return 0xFF98A6A1;
    }
    public static void render(TextView view,TerminalSession session){
        Binding binding=session==null?null:IDS.get(session);
        String id=binding==null?null:binding.id;
        if(id==null){view.setVisibility(View.GONE);return;}
        String status=read(id), label=tr("Ожидание статуса SSH","Waiting for SSH status"); int color=0xFF98A6A1;
        if(status.equals("exhausted")){label=tr("Попытки переподключения исчерпаны","Reconnect limit reached");color=0xFFF87171;}
        else if(status.matches("failed [0-9]{1,3}")){label=tr("Ошибка SSH","SSH error");color=0xFFF87171;}
        else if(status.equals("interrupted")){label=tr("Подключение прервано","Connection interrupted");}
        else if(status.equals("closed") || !session.isRunning()){label=tr("Отключено","Disconnected");}
        else if(status.equals("connected")){label=tr("SSH подключено","SSH connected");color=0xFF34D399;}
        else if(status.equals("connecting")){label=tr("Подключение SSH…","Connecting SSH…");color=0xFF60A5FA;}
        else if(status.matches("retry_wait ([1-9]|10) (2|4|8|16|32)( ([1-9]|10))?")){String[] parts=status.split(" ");String limit=parts.length==4?parts[3]:"5";label=tr("Переподключение","Reconnect")+" · "+parts[1]+"/"+limit+" · "+tr("пауза ","delay ")+parts[2]+tr(" с","s");color=0xFFFBBF24;}
        else if(status.matches("retry_connect ([1-9]|10)( ([1-9]|10))?")){String[] parts=status.split(" ");String limit=parts.length==3?parts[2]:"5";label=tr("Переподключение","Reconnect")+" · "+parts[1]+"/"+limit;color=0xFFFBBF24;}
        if(!android.text.TextUtils.equals(view.getText(),label))view.setText(label);
        view.setTextColor(color);view.setVisibility(View.VISIBLE);
    }
 private static final java.util.Map<String,Integer> NOTICE_STATES=new java.util.HashMap<>();
 static void pollNotifications(TermuxService service){
  java.util.Set<String> live=new java.util.HashSet<>();
  for(Map.Entry<TerminalSession,Binding> entry:IDS.entrySet()){
   TerminalSession session=entry.getKey();Binding b=entry.getValue();
   if(!session.isRunning()||service.getTermuxSessionForTerminalSession(session)==null)continue;
   live.add(b.id);String state=read(b.id);int previous=NOTICE_STATES.containsKey(b.id)?NOTICE_STATES.get(b.id):0;
   int next=FluxNotificationPolicy.nextSshState(previous,state);
   if(next!=previous){NOTICE_STATES.put(b.id,next);if(previous==1&&next==2)service.notifyFluxSsh(session,false);else if(previous==2&&next==1)service.notifyFluxSsh(session,true);}
  }
  NOTICE_STATES.keySet().retainAll(live);
 }
 static void clearNotificationStates(){NOTICE_STATES.clear();}
}
