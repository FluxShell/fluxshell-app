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
public class FluxPagedReplaceTest {
 @Rule public TemporaryFolder folder=new TemporaryFolder();
 private final AtomicBoolean token=new AtomicBoolean();
 private FluxPagedDraft draft(String value)throws Exception{File f=folder.newFile();Files.write(f.toPath(),value.getBytes(StandardCharsets.UTF_8));return new FluxPagedDraft(FluxPagedText.scan(f,token));}
 private String output(FluxPagedReplace.Result r)throws Exception{assertNotNull(r.file);String s=new String(Files.readAllBytes(r.file.toPath()),StandardCharsets.UTF_8);assertTrue(r.file.delete());return s;}
 @Test public void basicReplacement()throws Exception{try(FluxPagedDraft d=draft("one two one")){FluxPagedReplace.Result r=FluxPagedReplace.replace(d,"one","new",folder.getRoot(),token);assertEquals(2,r.matches);assertEquals("new two new",output(r));assertEquals("one two one",d.read(0));}}
 @Test public void unicodeReplacement()throws Exception{try(FluxPagedDraft d=draft("Привет 😀 Привет")){assertEquals("你好 😀 你好",output(FluxPagedReplace.replace(d,"Привет","你好",folder.getRoot(),token)));}}
 @Test public void repeatedPrefix()throws Exception{try(FluxPagedDraft d=draft("aaaaab aaaa")){assertEquals("aaX aaaa",output(FluxPagedReplace.replace(d,"aaab","X",folder.getRoot(),token)));}}
 @Test public void crossPageReplacement()throws Exception{char[] chars=new char[FluxPagedText.PAGE_BYTES-2];Arrays.fill(chars,(char)120);String prefix=new String(chars);try(FluxPagedDraft d=draft(prefix+"abcd end")){assertEquals(prefix+"NEW end",output(FluxPagedReplace.replace(d,"abcd","NEW",folder.getRoot(),token)));}}
 @Test public void removesMatches()throws Exception{try(FluxPagedDraft d=draft("aaaa")){assertEquals("",output(FluxPagedReplace.replace(d,"aa","",folder.getRoot(),token)));}}
 @Test public void includesEditedDraft()throws Exception{try(FluxPagedDraft d=draft("original")){d.update(0,"edited value",token);assertEquals("edited new",output(FluxPagedReplace.replace(d,"value","new",folder.getRoot(),token)));assertEquals("edited value",d.read(0));}}
 @Test public void noMatchesNoOutput()throws Exception{try(FluxPagedDraft d=draft("abc")){FluxPagedReplace.Result r=FluxPagedReplace.replace(d,"ABC","new",folder.getRoot(),token);assertNull(r.file);assertEquals(0,r.matches);assertEquals(1,folder.getRoot().list().length);}}
 @Test public void cancelledPreservesDraft()throws Exception{try(FluxPagedDraft d=draft("abc")){try{FluxPagedReplace.replace(d,"a","new",folder.getRoot(),new AtomicBoolean(true));fail("Expected cancellation");}catch(IOException expected){}assertEquals("abc",d.read(0));assertEquals(1,folder.getRoot().list().length);}}
 @Test public void rejectsExpansionBeyondLimit()throws Exception{char[] data=new char[1024*1024],replacement=new char[101];Arrays.fill(data,(char)97);Arrays.fill(replacement,(char)98);try(FluxPagedDraft d=draft(new String(data))){long original=d.size();try{FluxPagedReplace.replace(d,"a",new String(replacement),folder.getRoot(),token);fail("Expected size rejection");}catch(IOException expected){assertEquals("Replacement size limit",expected.getMessage());}assertEquals(original,d.size());assertEquals(1,folder.getRoot().list().length);}}
}
