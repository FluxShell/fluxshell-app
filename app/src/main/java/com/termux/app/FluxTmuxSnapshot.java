package com.termux.app;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
public final class FluxTmuxSnapshot {
 static byte[] render(byte[] raw,int cols,int rows,int x,int y){
  return render(raw,cols,rows,x,y,true);
 }
 static byte[] render(byte[] raw,int cols,int rows,int x,int y,boolean clearHistory){
  if(raw==null||raw.length==0||raw.length>8388608||cols<1||rows<1||cols>1000||rows>1000||x<0||x>=cols||y<0||y>=rows||raw[raw.length-1]!=10)throw new IllegalArgumentException();
  ByteArrayOutputStream out=new ByteArrayOutputStream();
  put(out,"\033[0m\033[H\033[2J");if(clearHistory)put(out,"\033[3J");
  for(int i=0;i<raw.length-1;i++){if(raw[i]==10)out.write(13);out.write(raw[i]);}
  put(out,"\033[0m\033["+(y+1)+";"+(x+1)+"H");return out.toByteArray();
 }
 private static void put(ByteArrayOutputStream o,String s){byte[] b=s.getBytes(StandardCharsets.US_ASCII);o.write(b,0,b.length);}
}
