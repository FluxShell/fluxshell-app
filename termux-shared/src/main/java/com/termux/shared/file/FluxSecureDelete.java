package com.termux.shared.file;
import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.*;
final class FluxSecureDelete {
 private FluxSecureDelete(){}
 static void run(Path input,boolean contentsOnly)throws IOException{
  Path p=input.toAbsolutePath();Path parent=p.getParent();Path name=p.getFileName();
  if(parent==null||name==null||name.toString().equals(".")||name.toString().equals(".."))throw new IOException("Invalid deletion path");
  try(DirectoryStream<Path> stream=Files.newDirectoryStream(parent)){
   if(!(stream instanceof SecureDirectoryStream))throw new IOException("Secure deletion unavailable");
   SecureDirectoryStream<Path> dir=(SecureDirectoryStream<Path>)stream;
   if(contentsOnly){try(SecureDirectoryStream<Path> child=dir.newDirectoryStream(name,LinkOption.NOFOLLOW_LINKS)){clear(child);}}
   else remove(dir,name);
  }
 }
 private static void clear(SecureDirectoryStream<Path> dir)throws IOException{for(Path entry:dir)remove(dir,entry.getFileName());}
 private static void remove(SecureDirectoryStream<Path> dir,Path name)throws IOException{
  BasicFileAttributeView view=dir.getFileAttributeView(name,BasicFileAttributeView.class,LinkOption.NOFOLLOW_LINKS);
  if(view==null)throw new IOException("File attributes unavailable");
  if(view.readAttributes().isDirectory()){
   try(SecureDirectoryStream<Path> child=dir.newDirectoryStream(name,LinkOption.NOFOLLOW_LINKS)){clear(child);}
   dir.deleteDirectory(name);
  }else dir.deleteFile(name);
 }
}
