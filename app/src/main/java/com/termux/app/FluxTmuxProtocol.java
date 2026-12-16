package com.termux.app;
import java.io.*;
import java.nio.charset.StandardCharsets;
public final class FluxTmuxProtocol {
 static byte[] decode(String s) {
  ByteArrayOutputStream out=new ByteArrayOutputStream();
  for(int i=0;i<s.length();i++) {
   int c=s.charAt(i);
   if(c==92) {
    if(i+3>=s.length()) throw new IllegalArgumentException("Incomplete escape");
    c=0;
    for(int j=0;j<3;j++){int d=s.charAt(++i)-48;if(d<0||d>7)throw new IllegalArgumentException("Invalid escape");c=c*8+d;}
   }
   if(c>255)throw new IllegalArgumentException("Invalid byte");
   out.write(c);
  } return out.toByteArray();
 }
}
