package com.termux.app;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
public final class FluxTmuxStream {
 interface Sink {void output(String pane,byte[] data);void control(String line);}
 private final Sink sink;
 private final ByteArrayOutputStream pending=new ByteArrayOutputStream();
 private String block;
 FluxTmuxStream(Sink sink){this.sink=sink;}
 void feed(byte[] data){for(byte b:data){if(b==10){parse(new String(pending.toByteArray(),StandardCharsets.ISO_8859_1));pending.reset();}else{if(pending.size()>=1048576)throw new IllegalArgumentException("Frame too large");pending.write(b);}}}
 void parse(String s){
  if(block!=null){if(s.equals("%end "+block)||s.equals("%error "+block))block=null;sink.control(s);return;}
  if(s.startsWith("%begin ")){block=s.substring(7);sink.control(s);return;}
  if(s.startsWith("%extended-output "))throw new IllegalArgumentException("Unsupported extended output");
  if(s.startsWith("%output ")){int i=s.indexOf(32,8);if(i<9)throw new IllegalArgumentException("Missing pane");String p=s.substring(8,i);if(!p.matches("%[0-9]+"))throw new IllegalArgumentException("Invalid pane");sink.output(p,FluxTmuxProtocol.decode(s.substring(i+1)));return;}
  sink.control(s);
 }
 void finish(){if(pending.size()!=0||block!=null)throw new IllegalStateException("Incomplete stream");}
}
