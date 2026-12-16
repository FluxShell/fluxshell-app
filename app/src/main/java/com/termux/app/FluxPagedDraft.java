package com.termux.app;

import java.io.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

final class FluxPagedDraft implements Closeable {
 private static final class Patch {
  final File file;final int length;final long lineDelta;
  Patch(File file,int length,long lineDelta){this.file=file;this.length=length;this.lineDelta=lineDelta;}
 }
 private final FluxPagedText.Index index;
 private final File directory;
 private final TreeMap<Integer,Patch> patches=new TreeMap<>();
 private long size;private boolean closed;
 FluxPagedDraft(FluxPagedText.Index index)throws IOException{FluxPagedText.verify(index);this.index=index;directory=index.file.getParentFile();size=index.size;}
 private void ensure()throws IOException{if(closed)throw new IOException("Draft closed");FluxPagedText.verify(index);}
 private FluxPagedText.Page page(int number)throws IOException{if(number<0||number>=index.pages.size())throw new IOException("Invalid page");return index.pages.get(number);}
 private static void cancel(AtomicBoolean cancelled)throws IOException{if(cancelled.get())throw new IOException("Operation cancelled");}
 private static long breaks(String text){long n=0;for(int i=0;i<text.length();i++)if(text.charAt(i)==10)n++;return n;}
 File cacheDirectory(){return directory;}
 int pageCount(){return index.pages.size();}
 long size(){return size;}
 boolean modified(){return !patches.isEmpty();}
 int changedPages(){return patches.size();}
 long firstLine(int number)throws IOException{ensure();long line=page(number).firstLine;for(Patch p:patches.headMap(number,false).values())line+=p.lineDelta;return line;}
 long lineCount(){long lines=index.lineCount;for(Patch p:patches.values())lines+=p.lineDelta;return lines;}
 static final class LinePosition {final int page,offset;LinePosition(int page,int offset){this.page=page;this.offset=offset;}}
 LinePosition locate(long target)throws IOException{
  ensure();if(target<1||target>lineCount())throw new IOException("Invalid line number");long first=1;
  for(int n=0;n<pageCount();n++){FluxPagedText.Page p=page(n);Patch patch=patches.get(n);long count=p.lineBreaks+(patch==null?0:patch.lineDelta);if(target<=first+count){String value=read(n);long current=first;int offset=0;while(current<target&&offset<value.length()){if(value.charAt(offset++)==10)current++;}if(offset==value.length()&&offset>0&&n+1<pageCount())return new LinePosition(n+1,0);return new LinePosition(n,offset);}first+=count;}
  throw new IOException("Line not found");
 }
 String read(int number)throws IOException{
  ensure();page(number);Patch patch=patches.get(number);if(patch==null)return FluxPagedText.readPage(index,number);
  if(!patch.file.isFile()||!patch.file.equals(patch.file.getCanonicalFile())||patch.file.length()!=patch.length)throw new IOException("Draft patch changed");
  byte[] bytes=new byte[patch.length];try(RandomAccessFile r=new RandomAccessFile(patch.file,"r")){r.readFully(bytes);if(r.length()!=patch.length)throw new IOException("Draft patch changed");}try{return FluxPagedText.decode(bytes,bytes.length);}finally{Arrays.fill(bytes,(byte)0);}
 }
 void update(int number,String value,AtomicBoolean cancelled)throws Exception{
  ensure();cancel(cancelled);FluxPagedText.Page page=page(number);byte[] encoded=FluxPagedText.encode(value);
  try{
   Patch old=patches.get(number);String original=FluxPagedText.readPage(index,number);if(old!=null&&value.equals(read(number)))return;if(old==null&&value.equals(original))return;
   long oldLength=old==null?page.end-page.start:old.length;long next=size-oldLength+encoded.length;if(next>FluxPagedText.MAX_BYTES)throw new IOException("Editor size limit exceeded");
   File replacement=null;boolean accepted=false;
   try{
    if(!value.equals(original))replacement=FluxFileSnapshot.capture(directory,encoded.length,FluxPagedText.MAX_EDIT_BYTES,cancelled,out->out.write(encoded));
    cancel(cancelled);ensure();if(old!=null&&!old.file.delete())throw new IOException("Cannot remove previous patch");
    if(replacement==null)patches.remove(number);else patches.put(number,new Patch(replacement,encoded.length,breaks(value)-page.lineBreaks));size=next;accepted=true;
   }finally{if(!accepted&&replacement!=null&&!replacement.delete())throw new IOException("Patch cleanup failed");}
  }finally{Arrays.fill(encoded,(byte)0);}
 }
 private static void copy(RandomAccessFile input,OutputStream output,long count,byte[] buffer,AtomicBoolean cancelled)throws IOException{while(count>0){cancel(cancelled);int n=(int)Math.min(buffer.length,count);input.readFully(buffer,0,n);output.write(buffer,0,n);count-=n;}}
 File materialize(AtomicBoolean cancelled)throws Exception{
  ensure();cancel(cancelled);return FluxFileSnapshot.capture(directory,size,FluxPagedText.MAX_BYTES,cancelled,output->{
   ensure();byte[] buffer=new byte[FluxPagedText.PAGE_BYTES];
   try(RandomAccessFile input=new RandomAccessFile(index.file,"r")){
    for(int number=0;number<index.pages.size();number++){
     cancel(cancelled);FluxPagedText.Page page=index.pages.get(number);Patch patch=patches.get(number);
     if(patch==null){input.seek(page.start);copy(input,output,page.end-page.start,buffer,cancelled);}
     else{if(!patch.file.isFile()||!patch.file.equals(patch.file.getCanonicalFile())||patch.file.length()!=patch.length)throw new IOException("Draft patch changed");try(RandomAccessFile r=new RandomAccessFile(patch.file,"r")){copy(r,output,patch.length,buffer,cancelled);if(r.length()!=patch.length)throw new IOException("Draft patch changed");}}
    }
   }finally{Arrays.fill(buffer,(byte)0);}ensure();
  });
 }
 @Override public void close()throws IOException{if(closed)return;closed=true;boolean ok=true;for(Patch patch:patches.values())if(patch.file.exists()&&!patch.file.delete())ok=false;patches.clear();if(index.file.exists()&&!index.file.delete())ok=false;if(!ok)throw new IOException("Draft cleanup failed");}
}
