package com.termux.shared.file;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
final class FluxNativeDelete {
 private static native int removeNative(byte[] path,boolean keep);
 static void run(File file,boolean keep)throws IOException{
  try{System.loadLibrary("local-socket");int error=removeNative(file.getAbsolutePath().getBytes(StandardCharsets.UTF_8),keep);if(error!=0)throw new IOException("Native directory deletion failed: errno="+error);}catch(LinkageError e){throw new IOException("Native deletion unavailable",e);}
 }
}
