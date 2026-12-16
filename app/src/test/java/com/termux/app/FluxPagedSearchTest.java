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
public class FluxPagedSearchTest {
 @Rule public TemporaryFolder folder=new TemporaryFolder();
 private final AtomicBoolean token=new AtomicBoolean();
 private FluxPagedDraft draft(String value)throws Exception{File f=folder.newFile();Files.write(f.toPath(),value.getBytes(StandardCharsets.UTF_8));return new FluxPagedDraft(FluxPagedText.scan(f,token));}
 private FluxPagedDraft boundary()throws Exception{File f=folder.newFile();byte[] block=new byte[FluxPagedText.PAGE_BYTES];Arrays.fill(block,(byte)120);block[block.length-2]=97;block[block.length-1]=98;try(FileOutputStream out=new FileOutputStream(f)){out.write(block);out.write("cd end".getBytes(StandardCharsets.UTF_8));}return new FluxPagedDraft(FluxPagedText.scan(f,token));}
 @Test public void exactMatch()throws Exception{try(FluxPagedDraft d=draft("one two three")){FluxPagedSearch.Match m=FluxPagedSearch.find(d,"two",0,0,token);assertNotNull(m);assertEquals(4,m.startOffset);assertEquals(7,m.endOffset);}}
 @Test public void repeatedPrefix()throws Exception{try(FluxPagedDraft d=draft("aaaaab")){FluxPagedSearch.Match m=FluxPagedSearch.find(d,"aaab",0,0,token);assertEquals(2,m.startOffset);assertEquals(6,m.endOffset);}}
 @Test public void unicode()throws Exception{try(FluxPagedDraft d=draft("a Привет 😀 z")){FluxPagedSearch.Match m=FluxPagedSearch.find(d,"Привет 😀",0,0,token);assertEquals(2,m.startOffset);assertEquals(11,m.endOffset);}}
 @Test public void acrossPages()throws Exception{try(FluxPagedDraft d=boundary()){FluxPagedSearch.Match m=FluxPagedSearch.find(d,"abcd",0,0,token);assertEquals(0,m.startPage);assertEquals(FluxPagedText.PAGE_BYTES-2,m.startOffset);assertEquals(1,m.endPage);assertEquals(2,m.endOffset);}}
 @Test public void changedPages()throws Exception{try(FluxPagedDraft d=boundary()){d.update(0,"new ",token);d.update(1,"value",token);FluxPagedSearch.Match m=FluxPagedSearch.find(d,"new value",0,0,token);assertEquals(0,m.startPage);assertEquals(1,m.endPage);assertEquals(5,m.endOffset);}}
 @Test public void nextMatchAndEnd()throws Exception{try(FluxPagedDraft d=draft("abc abc")){FluxPagedSearch.Match m=FluxPagedSearch.find(d,"abc",0,3,token);assertEquals(4,m.startOffset);assertNull(FluxPagedSearch.find(d,"abc",0,7,token));assertNull(FluxPagedSearch.find(d,"ABC",0,0,token));}}
 @Test(expected=IOException.class) public void cancellation()throws Exception{try(FluxPagedDraft d=draft("abc")){FluxPagedSearch.find(d,"abc",0,0,new AtomicBoolean(true));}}
 @Test(expected=IOException.class) public void invalidQuery()throws Exception{try(FluxPagedDraft d=draft("abc")){FluxPagedSearch.find(d,"",0,0,token);}}
}
