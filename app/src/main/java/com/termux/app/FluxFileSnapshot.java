package com.termux.app;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicBoolean;

final class FluxFileSnapshot {
    static final long MAX_BYTES=100L*1024*1024;
    static final long RESERVE_BYTES=32L*1024*1024;
    interface Transfer {void copy(OutputStream output)throws Exception;}
    private FluxFileSnapshot(){}
    static File capture(File directory,long expected,long limit,AtomicBoolean cancelled,Transfer transfer)throws Exception{
        if(limit<=0||limit>MAX_BYTES||expected<0||expected>limit)throw new IOException("Snapshot size limit exceeded");
        if(cancelled.get())throw new IOException("Transfer cancelled");
        if(!directory.isDirectory()||!directory.getAbsoluteFile().equals(directory.getCanonicalFile()))throw new IOException("Unsafe cache directory");
        if(directory.getUsableSpace()<expected+RESERVE_BYTES)throw new IOException("Insufficient cache space");
        File temporary=File.createTempFile("flux-preview-",".part",directory);boolean complete=false;
        try{
            try(FileOutputStream stream=new FileOutputStream(temporary)){
                class Bounded extends OutputStream {
                    long written;
                    void check(int count)throws IOException{if(cancelled.get())throw new IOException("Transfer cancelled");if(count<0||count>expected-written)throw new IOException("Unexpected snapshot size");}
                    @Override public void write(int value)throws IOException{check(1);stream.write(value);written++;}
                    @Override public void write(byte[] buffer,int offset,int length)throws IOException{if(offset<0||length<0||offset>buffer.length-length)throw new IndexOutOfBoundsException();check(length);stream.write(buffer,offset,length);written+=length;}
                    @Override public void flush()throws IOException{stream.flush();}
                }
                Bounded output=new Bounded();transfer.copy(output);
                if(cancelled.get())throw new IOException("Transfer cancelled");
                if(output.written!=expected)throw new IOException("Incomplete snapshot");
                stream.flush();stream.getFD().sync();
            }
            if(cancelled.get())throw new IOException("Transfer cancelled");
            complete=true;return temporary;
        }finally{if(!complete&&temporary.exists()&&!temporary.delete())throw new IOException("Snapshot cleanup failed");}
    }
}
