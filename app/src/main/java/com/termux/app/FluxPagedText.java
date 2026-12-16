package com.termux.app;

import java.io.*;
import java.nio.*;
import java.nio.charset.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

final class FluxPagedText {
    static final int PAGE_BYTES=64*1024,MAX_EDIT_BYTES=256*1024;
    static final long MAX_BYTES=FluxFileSnapshot.MAX_BYTES;
    private FluxPagedText(){}
    static final class Page {
        final long start,end,firstLine,lineBreaks;
        private Page(long start,long end,long firstLine,long lineBreaks){this.start=start;this.end=end;this.firstLine=firstLine;this.lineBreaks=lineBreaks;}
    }
    static final class Index {
        final File file;final long size,modified,lineCount;final List<Page> pages;
        private Index(File file,long size,long modified,long lineCount,List<Page> pages){this.file=file;this.size=size;this.modified=modified;this.lineCount=lineCount;this.pages=Collections.unmodifiableList(pages);}
    }
    private static void checkText(String text)throws IOException{for(int i=0;i<text.length();i++){char ch=text.charAt(i);if(Character.isISOControl(ch)&&ch!=9&&ch!=10&&ch!=13)throw new IOException("Binary file");}}
    static String decode(byte[] bytes,int count)throws IOException{String text=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes,0,count)).toString();checkText(text);return text;}
    private static boolean continuation(int value){return value>=0&&(value&192)==128;}
    private static void checkCancelled(AtomicBoolean cancelled)throws IOException{if(cancelled.get())throw new IOException("Operation cancelled");}
    static void verify(Index index)throws IOException{if(!index.file.isFile()||!index.file.equals(index.file.getCanonicalFile())||index.file.length()!=index.size||index.file.lastModified()!=index.modified)throw new IOException("Snapshot changed");}
    static Index scan(File input,AtomicBoolean cancelled)throws IOException{
        File file=input.getAbsoluteFile();if(!file.isFile()||!file.equals(file.getCanonicalFile()))throw new IOException("Unsafe snapshot");long length=file.length(),modified=file.lastModified();if(length<0||length>MAX_BYTES)throw new IOException("Editor size limit exceeded");
        List<Page> pages=new ArrayList<>();byte[] buffer=new byte[PAGE_BYTES];long offset=0,line=1;
        try(RandomAccessFile stream=new RandomAccessFile(file,"r")){
            while(offset<length){checkCancelled(cancelled);stream.seek(offset);int count=(int)Math.min(PAGE_BYTES,length-offset);stream.readFully(buffer,0,count);
                if(offset+count<length){int next=stream.read();while(continuation(next)){if(--count<=0)throw new IOException("Invalid UTF-8 boundary");next=buffer[count]&255;}if(next==10&&count>0&&buffer[count-1]==13)count--;}
                if(count<=0)throw new IOException("Invalid page boundary");String text=decode(buffer,count);long breaks=0;for(int i=0;i<text.length();i++)if(text.charAt(i)==10)breaks++;pages.add(new Page(offset,offset+count,line,breaks));line+=breaks;offset+=count;
            }
        }
        if(pages.isEmpty())pages.add(new Page(0,0,1,0));checkCancelled(cancelled);Index result=new Index(file,length,modified,line,pages);verify(result);return result;
    }
    private static Page page(Index index,int number)throws IOException{if(number<0||number>=index.pages.size())throw new IOException("Invalid page");return index.pages.get(number);}
    static String readPage(Index index,int number)throws IOException{verify(index);Page p=page(index,number);byte[] bytes=new byte[(int)(p.end-p.start)];try(RandomAccessFile stream=new RandomAccessFile(index.file,"r")){stream.seek(p.start);stream.readFully(bytes);}verify(index);return decode(bytes,bytes.length);}
    static byte[] encode(String text)throws IOException{if(text==null||text.length()>MAX_EDIT_BYTES)throw new IOException("Page edit limit exceeded");checkText(text);ByteBuffer encoded=StandardCharsets.UTF_8.newEncoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).encode(CharBuffer.wrap(text));if(encoded.remaining()>MAX_EDIT_BYTES)throw new IOException("Page edit limit exceeded");byte[] result=new byte[encoded.remaining()];encoded.get(result);return result;}
    private static void copy(RandomAccessFile input,OutputStream output,long count,AtomicBoolean cancelled)throws IOException{byte[] buffer=new byte[PAGE_BYTES];while(count>0){checkCancelled(cancelled);int n=(int)Math.min(buffer.length,count);input.readFully(buffer,0,n);output.write(buffer,0,n);count-=n;}}
    static File replacePage(Index index,int number,String replacement,File directory,AtomicBoolean cancelled)throws Exception{
        verify(index);Page p=page(index,number);byte[] bytes=encode(replacement);long expected=index.size-(p.end-p.start)+bytes.length;if(expected>MAX_BYTES)throw new IOException("Editor size limit exceeded");
        try{return FluxFileSnapshot.capture(directory,expected,MAX_BYTES,cancelled,output->{verify(index);try(RandomAccessFile input=new RandomAccessFile(index.file,"r")){copy(input,output,p.start,cancelled);output.write(bytes);input.seek(p.end);copy(input,output,index.size-p.end,cancelled);}verify(index);});}finally{Arrays.fill(bytes,(byte)0);}
    }
}
