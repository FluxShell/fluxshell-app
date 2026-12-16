package com.termux.app;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.Test;
import org.junit.Rule;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;
public class FluxPagedTextTest {
    @Rule public TemporaryFolder folder=new TemporaryFolder();
    interface Attempt{void run()throws Exception;}
    private void rejected(Attempt attempt)throws Exception{try{attempt.run();fail("Expected IOException");}catch(IOException expected){}}
    private File file(byte[] bytes)throws Exception{File f=folder.newFile();Files.write(f.toPath(),bytes);return f;}
    private FluxPagedText.Index scan(File f)throws Exception{return FluxPagedText.scan(f,new AtomicBoolean());}
    private File boundary(String tail)throws Exception{ByteArrayOutputStream out=new ByteArrayOutputStream();byte[] prefix=new byte[FluxPagedText.PAGE_BYTES-1];Arrays.fill(prefix,(byte)97);out.write(prefix);out.write(tail.getBytes(StandardCharsets.UTF_8));return file(out.toByteArray());}
    @Test public void emptyFile()throws Exception{FluxPagedText.Index i=scan(file(new byte[0]));assertEquals(1,i.pages.size());assertEquals(1,i.lineCount);assertEquals("",FluxPagedText.readPage(i,0));}
    @Test public void unicodeBoundary()throws Exception{FluxPagedText.Index i=scan(boundary("€я😀\n"));assertEquals(2,i.pages.size());assertEquals(FluxPagedText.PAGE_BYTES-1,i.pages.get(0).end);assertEquals("€я😀\n",FluxPagedText.readPage(i,1));assertEquals(2,i.lineCount);}
    @Test public void crlfBoundary()throws Exception{FluxPagedText.Index i=scan(boundary("\r\nnext"));assertEquals("\r\nnext",FluxPagedText.readPage(i,1));assertEquals(2,i.lineCount);}
    @Test public void malformedUtf8()throws Exception{rejected(()->scan(file(new byte[]{(byte)195,40})));}
    @Test public void binaryRejected()throws Exception{rejected(()->scan(file(new byte[]{97,0,98})));}
    @Test public void oversizedRejected()throws Exception{File f=folder.newFile();try(RandomAccessFile r=new RandomAccessFile(f,"rw")){r.setLength(FluxPagedText.MAX_BYTES+1);}rejected(()->scan(f));}
    @Test public void replacementPreservesOriginal()throws Exception{File original=boundary("€\nend");byte[] before=Files.readAllBytes(original.toPath());File changed=FluxPagedText.replacePage(scan(original),0,"Привет\n",folder.newFolder(),new AtomicBoolean());assertArrayEquals(before,Files.readAllBytes(original.toPath()));assertEquals("Привет\n€\nend",new String(Files.readAllBytes(changed.toPath()),StandardCharsets.UTF_8));assertEquals(3,scan(changed).lineCount);}
    @Test public void cancelledReplacement()throws Exception{FluxPagedText.Index i=scan(file(new byte[]{97}));File dir=folder.newFolder();rejected(()->FluxPagedText.replacePage(i,0,"new",dir,new AtomicBoolean(true)));assertEquals(0,dir.list().length);}
    @Test public void changedSnapshotRejected()throws Exception{File f=file(new byte[]{97});FluxPagedText.Index i=scan(f);try(FileOutputStream out=new FileOutputStream(f,true)){out.write(98);}rejected(()->FluxPagedText.readPage(i,0));}
    @Test public void full100MiBFile()throws Exception{File f=folder.newFile();byte[] block=new byte[FluxPagedText.PAGE_BYTES];Arrays.fill(block,(byte)97);block[block.length-1]=10;try(FileOutputStream out=new FileOutputStream(f)){for(int n=0;n<1600;n++)out.write(block);}FluxPagedText.Index i=scan(f);assertEquals(104857600L,i.size);assertEquals(1600,i.pages.size());assertEquals(1601,i.lineCount);assertEquals(1600,i.pages.get(1599).firstLine);assertEquals(FluxPagedText.PAGE_BYTES,FluxPagedText.readPage(i,1599).length());String same=FluxPagedText.readPage(i,0);File cache=folder.newFolder();rejected(()->FluxPagedText.replacePage(i,0,same+"x",cache,new AtomicBoolean()));File updated=FluxPagedText.replacePage(i,0,"b"+same.substring(1),cache,new AtomicBoolean());assertEquals(i.size,updated.length());try(RandomAccessFile r=new RandomAccessFile(updated,"r")){assertEquals(98,r.read());r.seek(updated.length()-1);assertEquals(10,r.read());}assertEquals(1601,scan(updated).lineCount);}
}
