package com.termux.app;
import java.util.*;
public final class FluxTmuxInput {
 static List<String> encode(String pane,byte[] data,int offset,int count){
  if(pane==null||!pane.matches("%[0-9]{1,10}")||data==null||offset<0||count<0||count>65536||offset>data.length-count)throw new IllegalArgumentException();
  List<String> result=new ArrayList<>();String hex="0123456789abcdef";
  for(int i=0;i<count;){StringBuilder s=new StringBuilder("send-keys -H -t ").append(pane);int end=Math.min(i+512,count);for(;i<end;i++){int b=data[offset+i]&255;s.append(" ").append(hex.charAt(b>>>4)).append(hex.charAt(b&15));}result.add(s.toString());}return result;
 }
}
