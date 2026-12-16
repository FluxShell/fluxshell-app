package com.termux.app;
import com.termux.terminal.TerminalTransport;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
public final class FluxTmuxTransport implements TerminalTransport {
 private final String pane;
 private final ByteArrayOutputStream output=new ByteArrayOutputStream();
 private final FluxTmuxStream stream;
 public FluxTmuxTransport(String pane){
  if(pane==null||!pane.matches("%[0-9]{1,10}"))throw new IllegalArgumentException();this.pane=pane;
  stream=new FluxTmuxStream(new FluxTmuxStream.Sink(){public void output(String p,byte[] d){if(pane.equals(p))output.write(d,0,d.length);}public void control(String s){}});
 }
 public byte[] receive(byte[] data,int count){output.reset();stream.feed(java.util.Arrays.copyOf(data,count));return output.toByteArray();}
 public byte[] send(byte[] data,int count){StringBuilder s=new StringBuilder();for(String c:FluxTmuxInput.encode(pane,data,0,count))s.append(c).append((char)10);return s.toString().getBytes(StandardCharsets.US_ASCII);}
 public byte[] resize(int columns,int rows){if(columns<1||rows<1||columns>1000||rows>1000)throw new IllegalArgumentException();return ("refresh-client -C "+columns+"x"+rows+"\n").getBytes(StandardCharsets.US_ASCII);}
 public void finish(){stream.finish();}
}
