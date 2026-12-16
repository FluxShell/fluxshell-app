package com.termux.shared.data;
import java.util.Arrays;
import java.util.Objects;
public final class FluxCompat {
 private FluxCompat(){}
 public static String join(String separator,Object[] items){return join(separator,Arrays.asList(items));}
 public static String join(String separator,Iterable<?> items){return joinInternal(separator,items,false);}
 public static String joinSkippingNulls(String separator,Object[] items){return joinInternal(separator,Arrays.asList(items),true);}
 private static String joinInternal(String separator,Iterable<?> items,boolean skip){Objects.requireNonNull(separator);StringBuilder out=new StringBuilder();boolean first=true;for(Object item:items){if(item==null&&skip)continue;Objects.requireNonNull(item);if(!first)out.append(separator);out.append(item);first=false;}return out.toString();}
 public static String repeat(String value,int count){Objects.requireNonNull(value);if(count<0)throw new IllegalArgumentException();if(count==0||value.isEmpty())return "";long size=(long)value.length()*count;if(size>Integer.MAX_VALUE)throw new ArrayIndexOutOfBoundsException();StringBuilder out=new StringBuilder((int)size);for(int i=0;i<count;i++)out.append(value);return out.toString();}
 public static boolean isWrapperType(Class<?> c){Objects.requireNonNull(c);return c==Boolean.class||c==Byte.class||c==Short.class||c==Integer.class||c==Long.class||c==Float.class||c==Double.class||c==Character.class||c==Void.class;}
 public static String readString(java.io.InputStream input,java.nio.charset.Charset charset)throws java.io.IOException{
  java.io.InputStreamReader reader=new java.io.InputStreamReader(input,charset);
  StringBuilder out=new StringBuilder();char[] buffer=new char[4096];int n;
  while((n=reader.read(buffer))!=-1)out.append(buffer,0,n);
  return out.toString();
 }
}
