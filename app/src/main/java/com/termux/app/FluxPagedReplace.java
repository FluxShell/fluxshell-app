package com.termux.app;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;
final class FluxPagedReplace {
 static final int MAX_QUERY=512,MAX_REPLACEMENT=4096;
 static final class Result {final File file;final long matches;Result(File file,long matches){this.file=file;this.matches=matches;}}
 private FluxPagedReplace(){}
 private static void cancel(AtomicBoolean token)throws IOException{if(token.get())throw new IOException("Replacement cancelled");}
 private static final class Counter extends OutputStream {
  long size;
  private void add(int n)throws IOException{if(n<0||n>FluxPagedText.MAX_BYTES-size)throw new IOException("Replacement size limit");size+=n;}
  @Override public void write(int b)throws IOException{add(1);}
  @Override public void write(byte[] b,int offset,int count)throws IOException{add(count);}
 }
 private static long process(FluxPagedDraft draft,String query,String replacement,OutputStream output,AtomicBoolean token)throws IOException{
  int n=query.length();int[] prefix=new int[n];
  for(int i=1,j=0;i<n;i++){while(j>0&&query.charAt(i)!=query.charAt(j))j=prefix[j-1];if(query.charAt(i)==query.charAt(j))j++;prefix[i]=j;}
  int matched=0;long matches=0;
  OutputStream sink=new FilterOutputStream(output){@Override public void write(byte[] b,int off,int len)throws IOException{out.write(b,off,len);}@Override public void close()throws IOException{flush();}};
  try(Writer writer=new BufferedWriter(new OutputStreamWriter(sink,StandardCharsets.UTF_8.newEncoder()),65536)){
   for(int page=0;page<draft.pageCount();page++){
    cancel(token);String text=draft.read(page);
    for(int i=0;i<text.length();i++){
     if((i&4095)==0)cancel(token);char ch=text.charAt(i);
     while(matched>0&&query.charAt(matched)!=ch){int fallback=prefix[matched-1];writer.write(query,0,matched-fallback);matched=fallback;}
     if(query.charAt(matched)==ch){matched++;if(matched==n){writer.write(replacement);matches++;matched=0;}}
     else writer.write(ch);
    }
   }
   if(matched>0)writer.write(query,0,matched);cancel(token);
  }
  cancel(token);return matches;
 }
 static Result replace(FluxPagedDraft draft,String query,String replacement,File directory,AtomicBoolean token)throws Exception{
  if(query==null||query.isEmpty()||query.length()>MAX_QUERY||replacement==null||replacement.length()>MAX_REPLACEMENT)throw new IOException("Invalid replacement");
  java.util.Arrays.fill(FluxPagedText.encode(query),(byte)0);java.util.Arrays.fill(FluxPagedText.encode(replacement),(byte)0);
  Counter counter=new Counter();long matches=process(draft,query,replacement,counter,token);if(matches==0)return new Result(null,0);
  File result=FluxFileSnapshot.capture(directory,counter.size,FluxPagedText.MAX_BYTES,token,output->{long repeated=process(draft,query,replacement,output,token);if(repeated!=matches)throw new IOException("Draft changed during replacement");});
  return new Result(result,matches);
 }
}
