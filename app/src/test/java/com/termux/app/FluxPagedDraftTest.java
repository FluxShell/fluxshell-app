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
public class FluxPagedDraftTest {
 @Rule public TemporaryFolder folder=new TemporaryFolder();
 private final AtomicBoolean active=new AtomicBoolean();
 interface Attempt{void run()throws Exception;}
 private void rejected(Attempt attempt)throws Exception{try{attempt.run();fail("Expected IOException");}catch(IOException expected){}}
 private File file()throws Exception{File f=folder.newFile();byte[] block=new byte[FluxPagedText.PAGE_BYTES];Arrays.fill(block,(byte)97);block[block.length-1]=10;try(FileOutputStream out=new FileOutputStream(f)){out.write(block);out.write("Привет\n".getBytes(StandardCharsets.UTF_8));}return f;}
 private FluxPagedDraft draft(File f)throws Exception{return new FluxPagedDraft(FluxPagedText.scan(f,active));}
 @Test public void initialPages()throws Exception{try(FluxPagedDraft d=draft(file())){assertEquals(2,d.pageCount());assertFalse(d.modified());assertEquals("Привет\n",d.read(1));assertEquals(3,d.lineCount());}}
 @Test public void multipleChanges()throws Exception{File source=file();byte[] original=Files.readAllBytes(source.toPath());try(FluxPagedDraft d=draft(source)){d.update(0,"Начало\n",active);d.update(1,"Конец\n",active);assertEquals(2,d.changedPages());assertEquals("Начало\n",d.read(0));assertEquals("Конец\n",d.read(1));File result=d.materialize(active);assertEquals("Начало\nКонец\n",new String(Files.readAllBytes(result.toPath()),StandardCharsets.UTF_8));assertEquals(d.size(),result.length());assertArrayEquals(original,Files.readAllBytes(source.toPath()));assertTrue(result.delete());}}
 @Test public void recalculatesLines()throws Exception{try(FluxPagedDraft d=draft(file())){assertEquals(2,d.firstLine(1));d.update(0,"a\nb\nc\n",active);assertEquals(4,d.firstLine(1));assertEquals(5,d.lineCount());}}
 @Test public void restoresOriginal()throws Exception{try(FluxPagedDraft d=draft(file())){String original=d.read(0);long size=d.size();d.update(0,"modified",active);assertTrue(d.modified());d.update(0,original,active);assertFalse(d.modified());assertEquals(size,d.size());assertEquals(0,d.changedPages());}}
 @Test public void rejectsOversizedEdit()throws Exception{try(FluxPagedDraft d=draft(file())){char[] chars=new char[FluxPagedText.MAX_EDIT_BYTES+1];Arrays.fill(chars,(char)97);rejected(()->d.update(0,new String(chars),active));assertFalse(d.modified());}}
 @Test public void rejectsBinaryEdit()throws Exception{try(FluxPagedDraft d=draft(file())){rejected(()->d.update(0,"a\u0000b",active));assertFalse(d.modified());}}
 @Test public void cancellationPreservesDraft()throws Exception{try(FluxPagedDraft d=draft(file())){d.update(1,"saved draft",active);AtomicBoolean cancelled=new AtomicBoolean(true);rejected(()->d.update(1,"replacement",cancelled));rejected(()->d.materialize(cancelled));assertEquals("saved draft",d.read(1));}}
 @Test public void cleansOwnedFiles()throws Exception{File source=file();FluxPagedDraft d=draft(source);d.update(0,"temporary",active);assertEquals(2,folder.getRoot().list().length);d.close();assertEquals(0,folder.getRoot().list().length);d.close();rejected(()->d.read(0));}
 @Test public void locateOriginalLine()throws Exception{try(FluxPagedDraft d=draft(file())){FluxPagedDraft.LinePosition p=d.locate(2);assertEquals(1,p.page);assertEquals(0,p.offset);}}
 @Test public void locateEditedLine()throws Exception{try(FluxPagedDraft d=draft(file())){d.update(0,"a\nb\nc\n",active);FluxPagedDraft.LinePosition p=d.locate(3);assertEquals(0,p.page);assertEquals(4,p.offset);p=d.locate(4);assertEquals(1,p.page);assertEquals(0,p.offset);}}
 @Test public void rejectInvalidLine()throws Exception{try(FluxPagedDraft d=draft(file())){rejected(()->d.locate(0));rejected(()->d.locate(d.lineCount()+1));}}
}
