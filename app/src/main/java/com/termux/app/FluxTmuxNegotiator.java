package com.termux.app;
import com.termux.terminal.TerminalTransport;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
public final class FluxTmuxNegotiator implements TerminalTransport {
 private final byte[] begin,end,ack;
 private final byte[] pending=new byte[80];
 private int used,columns=80,rows=24;
 private boolean active,requested,ready;
 private boolean discovering,dirty,awaitingReset,syncMarker;
 private String sessionId,windowId,candidateSession,candidateWindow;
 private int snapshotStage,snapshotCols,snapshotRows,cursorX,cursorY;
 private boolean metaReceived,alternate;
 private int savedX,savedY;
 private final ByteArrayOutputStream savedScreen=new ByteArrayOutputStream();
 private ByteArrayOutputStream visible;
 private final ByteArrayOutputStream snapshot=new ByteArrayOutputStream();
 private String block,candidate,pane;
 private FluxTmuxStream stream;
 private final ByteArrayOutputStream commands=new ByteArrayOutputStream();
 public FluxTmuxNegotiator(String token){
  if(token==null||!token.matches("[0-9a-f]{32}"))throw new IllegalArgumentException("Invalid handshake token");
  begin=ascii("\u001eFLUXTMUX:"+token+":BEGIN\u001f");
  end=ascii("\u001eFLUXTMUX:"+token+":END\u001f");
  ack=ascii("FLUXTMUX:"+token+":ACK\n");
 }
 private static byte[] ascii(String s){return s.getBytes(StandardCharsets.US_ASCII);}
 private void enqueue(byte[] b){if(commands.size()+b.length>65536)throw new IllegalStateException("Control queue overflow");commands.write(b,0,b.length);}
 private boolean prefix(byte[] value){if(used>value.length)return false;for(int i=0;i<used;i++)if(pending[i]!=value[i])return false;return true;}
 private void reset(){active=false;requested=false;ready=false;discovering=false;dirty=false;awaitingReset=false;syncMarker=false;sessionId=null;windowId=null;snapshotStage=0;metaReceived=false;alternate=false;snapshot.reset();savedScreen.reset();pane=null;block=null;candidate=null;stream=null;commands.reset();}
 private void activate(){reset();active=true;stream=new FluxTmuxStream(new FluxTmuxStream.Sink(){public void output(String p,byte[] d){if(ready&&p.equals(pane))visible.write(d,0,d.length);}public void control(String s){onControl(s);}});enqueue(ack);}
 private void dispatch(ByteArrayOutputStream part,ByteArrayOutputStream plain){byte[] data=part.toByteArray();part.reset();if(data.length==0)return;if(active)stream.feed(data);else plain.write(data,0,data.length);}
 public synchronized byte[] receive(byte[] data,int count){
  if(data==null||count<0||count>data.length)throw new IllegalArgumentException();
  ByteArrayOutputStream plain=new ByteArrayOutputStream(),part=new ByteArrayOutputStream();visible=plain;
  for(int i=0;i<count;i++){
   byte c=data[i];if(used==0&&c!=30){part.write(c);continue;}pending[used++]=c;
   while(used>0&&!prefix(begin)&&!prefix(end)){part.write(pending[0]);System.arraycopy(pending,1,pending,0,--used);}
   if(used==begin.length&&prefix(begin)){dispatch(part,plain);used=0;if(active)throw new IllegalStateException("Duplicate BEGIN");activate();}
   else if(used==end.length&&prefix(end)){dispatch(part,plain);used=0;if(!active)throw new IllegalStateException("Unexpected END");reset();}
  }dispatch(part,plain);visible=null;return plain.toByteArray();
 }
 private void requestSnapshot(){
  snapshotStage=1;metaReceived=false;snapshot.reset();savedScreen.reset();
  enqueue(ascii("display-message -p -t "+pane+" \"FLUX_META #{pane_width} #{pane_height} #{cursor_x} #{cursor_y} #{alternate_on} #{alternate_saved_x} #{alternate_saved_y}\" ; capture-pane -a -q -p -e -t "+pane+" ; capture-pane -p -e -S -2000 -t "+pane+"\n"));
 }
 private void appendLine(ByteArrayOutputStream target,String value){byte[] line=value.getBytes(StandardCharsets.ISO_8859_1);if(target.size()+line.length+1>8388608)throw new IllegalStateException("Snapshot too large");target.write(line,0,line.length);target.write(10);}
 private void emit(byte[] value){visible.write(value,0,value.length);}
 private void renderSnapshot(){
  byte[] raw=snapshot.toByteArray();if(raw.length==0)throw new IllegalStateException("Empty snapshot");
  emit(ascii("\033[?1049l\033[?6l\033[r\033[?7h"));
  if(!alternate){emit(FluxTmuxSnapshot.render(raw,snapshotCols,snapshotRows,cursorX,cursorY));return;}
  byte[] saved=savedScreen.toByteArray();if(saved.length==0)throw new IllegalStateException("Missing saved primary screen");
  int split=0,lines=1;for(int i=raw.length-2;i>=0;i--)if(raw[i]==10&&++lines>snapshotRows){split=i+1;break;}
  ByteArrayOutputStream main=new ByteArrayOutputStream();main.write(raw,0,split);byte[] reset=ascii("\033[0m");main.write(reset,0,reset.length);main.write(saved,0,saved.length);
  int savedLines=0;for(byte b:saved)if(b==10)savedLines++;for(int i=savedLines;i<snapshotRows;i++)main.write(10);
  emit(FluxTmuxSnapshot.render(main.toByteArray(),snapshotCols,snapshotRows,savedX,savedY));
  emit(ascii("\033[?1049h"));
  emit(FluxTmuxSnapshot.render(Arrays.copyOfRange(raw,split,raw.length),snapshotCols,snapshotRows,cursorX,cursorY,false));
 }
 private void requestDiscovery(){ready=false;discovering=true;dirty=false;enqueue(ascii("display-message -p \"FLUX_PANE #{pane_id} #{session_id} #{window_id}\"\n"));}
 private void onControl(String s){
  if(block!=null){
   if(s.equals("%error "+block))throw new IllegalStateException("tmux command failed");
   if(s.equals("%end "+block)){
    block=null;
    if(snapshotStage==4){requestSnapshot();}
    else if(snapshotStage==1){if(!metaReceived)throw new IllegalStateException("Missing snapshot metadata");snapshotStage=2;}
    else if(snapshotStage==2){snapshotStage=3;}
    else if(snapshotStage==3){if(dirty){snapshot.reset();savedScreen.reset();snapshotStage=0;requestDiscovery();return;}renderSnapshot();snapshot.reset();savedScreen.reset();snapshotStage=0;ready=true;
     if(columns!=snapshotCols||rows!=snapshotRows)enqueue(ascii("refresh-client -C "+columns+"x"+rows+"\n"));
    }else if(candidate!=null){pane=candidate;candidate=null;sessionId=candidateSession;windowId=candidateWindow;discovering=false;awaitingReset=true;enqueue(ascii("display-message -p FLUX_SYNC_RESET ; copy-mode -q -t "+pane+"\n"));}else if(awaitingReset&&syncMarker){awaitingReset=false;snapshotStage=4;}
    return;
   }
   if(snapshotStage==1){
    if(metaReceived||!s.matches("FLUX_META [0-9]{1,4} [0-9]{1,4} [0-9]{1,4} [0-9]{1,4} [01] [0-9]{1,10} [0-9]{1,10}"))throw new IllegalStateException("Invalid snapshot metadata");
    String[] m=s.split(" ");snapshotCols=Integer.parseInt(m[1]);snapshotRows=Integer.parseInt(m[2]);cursorX=Integer.parseInt(m[3]);cursorY=Integer.parseInt(m[4]);
    alternate=m[5].equals("1");long sx=Long.parseLong(m[6]),sy=Long.parseLong(m[7]);savedX=sx<snapshotCols?(int)sx:0;savedY=sy<snapshotRows?(int)sy:0;
    if(snapshotCols<1||snapshotCols>1000||snapshotRows<1||snapshotRows>1000||cursorX>snapshotCols||cursorY>=snapshotRows)throw new IllegalStateException("Invalid snapshot dimensions");
    cursorX=Math.min(cursorX,snapshotCols-1);metaReceived=true;return;
   }
   if(snapshotStage==2){if(alternate)appendLine(savedScreen,s);return;}
   if(snapshotStage==3){appendLine(snapshot,s);return;}
   if(awaitingReset&&s.equals("FLUX_SYNC_RESET"))syncMarker=true;
   if(discovering&&s.matches("FLUX_PANE %[0-9]{1,10} \\$[0-9]{1,10} @[0-9]{1,10}")){String[] parts=s.split(" ");candidate=parts[1];candidateSession=parts[2];candidateWindow=parts[3];}return;
  }
  if(s.startsWith("%begin ")){block=s.substring(7);candidate=null;syncMarker=false;return;}
  if(!requested&&s.startsWith("%session-changed ")){requested=true;enqueue(ascii("refresh-client -C "+columns+"x"+rows+"\n"));requestDiscovery();return;}
  if(requested&&(s.startsWith("%session-changed ")||(sessionId!=null&&s.startsWith("%session-window-changed "+sessionId+" "))||(windowId!=null&&s.startsWith("%window-pane-changed "+windowId+" ")))){if(discovering||awaitingReset||snapshotStage!=0){dirty=true;}else requestDiscovery();}
 }
 public synchronized byte[] drainControl(){byte[] result=commands.toByteArray();commands.reset();return result;}
 public synchronized byte[] send(byte[] data,int count){if(data==null||count<0||count>data.length)throw new IllegalArgumentException();if(!active)return Arrays.copyOf(data,count);if(!ready)return new byte[0];StringBuilder result=new StringBuilder();for(String command:FluxTmuxInput.encode(pane,data,0,count))result.append(command).append((char)10);return ascii(result.toString());}
 public synchronized byte[] resize(int c,int r){if(c<1||c>1000||r<1||r>1000)throw new IllegalArgumentException();columns=c;rows=r;return ready?ascii("refresh-client -C "+c+"x"+r+"\n"):new byte[0];}
 public synchronized void finish(){if(active)throw new IllegalStateException("Unexpected native channel EOF");reset();used=0;}
 synchronized String paneId(){return pane;}
 synchronized boolean isReady(){return ready;}
}
