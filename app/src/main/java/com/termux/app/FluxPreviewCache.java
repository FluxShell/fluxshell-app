package com.termux.app;
import java.io.*;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.util.UUID;
final class FluxPreviewCache {
 static final long MAX_AGE=24L*60*60*1000;
 private static final String PREFIX="session-",LOCK=".lock";
 private static Lease processLease;
 private FluxPreviewCache(){}
 static final class Lease implements Closeable {
  final File directory;private final RandomAccessFile handle;private final FileLock lock;
  Lease(File directory,RandomAccessFile handle,FileLock lock){this.directory=directory;this.handle=handle;this.lock=lock;}
  @Override public void close()throws IOException{try{lock.release();}finally{handle.close();}}
 }
 private static boolean canonical(File file)throws IOException{return file.getAbsoluteFile().equals(file.getCanonicalFile());}
 private static boolean sessionName(String name){return name.matches("session-[0-9a-f]{32}");}
 static synchronized File directory(File cacheRoot)throws IOException{
  File root=new File(cacheRoot.getCanonicalFile(),"flux-sftp-preview");
  if(!root.isDirectory()&&!root.mkdir())throw new IOException("Cannot create preview root");
  if(!canonical(root))throw new IOException("Unsafe preview root");
  if(processLease==null)processLease=open(root);
  if(!root.equals(processLease.directory.getParentFile())||!processLease.directory.isDirectory()||!canonical(processLease.directory))throw new IOException("Preview directory unavailable");
  return processLease.directory;
 }
 static Lease open(File root)throws IOException{
  root=root.getAbsoluteFile();if(!root.isDirectory()||!canonical(root))throw new IOException("Unsafe cache root");
  sweep(root,System.currentTimeMillis());
  File directory=new File(root,PREFIX+UUID.randomUUID().toString().replace("-",""));
  if(!directory.mkdir()||!canonical(directory))throw new IOException("Cannot create cache session");
  File marker=new File(directory,LOCK);RandomAccessFile handle=null;boolean success=false;
  try{
   if(!marker.createNewFile()||!canonical(marker))throw new IOException("Cannot create session lock");
   handle=new RandomAccessFile(marker,"rw");FileLock lock=handle.getChannel().tryLock();if(lock==null)throw new IOException("Cannot acquire cache lock");
   Lease lease=new Lease(directory,handle,lock);success=true;return lease;
  }finally{if(!success){if(handle!=null)handle.close();marker.delete();directory.delete();}}
 }
 static int sweep(File root,long now)throws IOException{
  if(!root.isDirectory()||!canonical(root))throw new IOException("Unsafe cache root");
  File[] children=root.listFiles();if(children==null)return 0;int removed=0;
  for(File session:children){
   if(!sessionName(session.getName())||!session.isDirectory()||!canonical(session))continue;
   long modified=session.lastModified();if(modified<=0||modified>now||now-modified<MAX_AGE)continue;
   try{if(clean(session))removed++;}catch(IOException|OverlappingFileLockException|SecurityException ignored){}
  }
  return removed;
 }
 private static boolean clean(File session)throws IOException{
  File marker=new File(session,LOCK);if(!marker.isFile()||!canonical(marker))return false;
  boolean emptied=false;
  try(RandomAccessFile handle=new RandomAccessFile(marker,"rw");FileLock lock=handle.getChannel().tryLock()){
   if(lock==null)return false;
   File[] files=session.listFiles();if(files==null)return false;
   for(File file:files){
    if(file.equals(marker))continue;
    String name=file.getName();
    if(!name.startsWith("flux-preview-")||!name.endsWith(".part")||!file.isFile()||!canonical(file))return false;
   }
   for(File file:files)if(!file.equals(marker)&&!file.delete())return false;
   emptied=true;
  }
  return emptied&&marker.delete()&&session.delete();
 }
}
