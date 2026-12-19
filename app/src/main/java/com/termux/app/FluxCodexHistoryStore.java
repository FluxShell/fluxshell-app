package com.termux.app;
import java.io.*;
import java.util.*;
import org.json.*;
final class FluxCodexHistoryStore {
 static final int MAX_ENTRIES=100,MAX_BYTES=1048576;
 private static final Object LOCK=new Object();
 private final File directory;
 private final javax.crypto.SecretKey encryptionKey;
 FluxCodexHistoryStore(File directory,javax.crypto.SecretKey encryptionKey)throws IOException{
  if(encryptionKey==null)throw new IOException("History encryption required");this.encryptionKey=encryptionKey;
  this.directory=directory.getCanonicalFile();
  if(!this.directory.isDirectory()&&!this.directory.mkdirs())throw new IOException("Cannot create history directory");
 }
 private File file(String id){return new File(directory,UUID.fromString(id).toString()+".enc");}
 private FluxCodexHistoryEntry read(File f)throws Exception{
  if(!f.isFile()||f.length()>MAX_BYTES+29)throw new IOException("Invalid history file");
  ByteArrayOutputStream data=new ByteArrayOutputStream();
  try(InputStream in=new FileInputStream(f)){
   byte[] buffer=new byte[4096];int n;
   while((n=in.read(buffer))!=-1){if(data.size()+n>MAX_BYTES+29)throw new IOException("History limit exceeded");data.write(buffer,0,n);}
  }
  String id=f.getName().substring(0,f.getName().length()-4);
  byte[] plain=FluxCodexHistoryCrypto.decrypt(encryptionKey,id,data.toByteArray());
  FluxCodexHistoryEntry entry;
  try{entry=FluxCodexHistoryEntry.fromJson(new JSONObject(new String(plain,"UTF-8")));}finally{Arrays.fill(plain,(byte)0);}
  if(!file(entry.id).equals(f))throw new IOException("History identity mismatch");
  return entry;
 }
 private List<FluxCodexHistoryEntry> all()throws IOException{
  ArrayList<FluxCodexHistoryEntry> result=new ArrayList<>();
  File[] files=directory.listFiles((d,n)->n.endsWith(".enc"));
  if(files==null)throw new IOException("Cannot list history");
  for(File f:files){try{result.add(read(f));}catch(Exception ignored){}}
  result.sort((a,b)->Long.compare(b.updatedAt,a.updatedAt));return result;
 }
 boolean updateExisting(FluxCodexHistoryEntry entry)throws Exception{
  synchronized(LOCK){
   File target=file(entry.id);if(!target.isFile())return false;
   FluxCodexHistoryEntry current=read(target);
   if(!current.profile.equals(entry.profile)||!current.project.equals(entry.project)||current.createdAt!=entry.createdAt)return false;
   save(entry);return true;
  }
 }
 void save(FluxCodexHistoryEntry entry)throws Exception{
  synchronized(LOCK){
   byte[] data=entry.toJson().toString().getBytes("UTF-8");
   if(data.length>MAX_BYTES)throw new IOException("History limit exceeded");
   byte[] encrypted;try{encrypted=FluxCodexHistoryCrypto.encrypt(encryptionKey,entry.id,data);}finally{Arrays.fill(data,(byte)0);}
   File target=file(entry.id),tmp=File.createTempFile("history-",".tmp",directory);
   try{
    try(FileOutputStream out=new FileOutputStream(tmp)){out.write(encrypted);out.getFD().sync();}
    if(!tmp.renameTo(target))throw new IOException("Cannot commit history");
   }finally{if(tmp.exists())tmp.delete();}
   List<FluxCodexHistoryEntry> entries=all();
   for(int i=MAX_ENTRIES;i<entries.size();i++)if(!file(entries.get(i).id).delete())throw new IOException("Cannot prune history");
  }
 }
 List<FluxCodexHistoryEntry> list(String profile)throws IOException{
  synchronized(LOCK){List<FluxCodexHistoryEntry> result=new ArrayList<>();for(FluxCodexHistoryEntry e:all())if(e.profile.equals(profile))result.add(e);return result;}
 }
 boolean delete(String profile,String id)throws Exception{
  synchronized(LOCK){File f=file(id);if(!f.exists())return false;FluxCodexHistoryEntry e=read(f);return e.profile.equals(profile)&&f.delete();}
 }
 int clear(String profile)throws IOException{
  synchronized(LOCK){int count=0;for(FluxCodexHistoryEntry e:all())if(e.profile.equals(profile)&&file(e.id).delete())count++;return count;}
 }
}
