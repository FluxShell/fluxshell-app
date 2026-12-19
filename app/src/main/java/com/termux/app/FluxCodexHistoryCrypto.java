package com.termux.app;
import java.security.*;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;
final class FluxCodexHistoryCrypto {
 private static final byte VERSION=1;
 private static final int NONCE_SIZE=12,TAG_SIZE=128,MAX_BYTES=1048576;
 private static byte[] aad(String id){return ("flux-ai-history:v1:"+java.util.UUID.fromString(id).toString()).getBytes(StandardCharsets.UTF_8);}
 static byte[] encrypt(SecretKey key,String id,byte[] plain)throws GeneralSecurityException{
  if(plain==null||plain.length>MAX_BYTES)throw new GeneralSecurityException("Invalid history size");
  Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,key);cipher.updateAAD(aad(id));
  byte[] nonce=cipher.getIV();if(nonce.length!=NONCE_SIZE)throw new GeneralSecurityException("Invalid nonce");
  byte[] encrypted=cipher.doFinal(plain);byte[] result=new byte[1+NONCE_SIZE+encrypted.length];result[0]=VERSION;
  System.arraycopy(nonce,0,result,1,NONCE_SIZE);System.arraycopy(encrypted,0,result,1+NONCE_SIZE,encrypted.length);return result;
 }
 static byte[] decrypt(SecretKey key,String id,byte[] data)throws GeneralSecurityException{
  if(data==null||data.length<29||data.length>MAX_BYTES+29||data[0]!=VERSION)throw new GeneralSecurityException("Invalid encrypted history");
  Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.DECRYPT_MODE,key,new GCMParameterSpec(TAG_SIZE,Arrays.copyOfRange(data,1,13)));cipher.updateAAD(aad(id));return cipher.doFinal(data,13,data.length-13);
 }
}
