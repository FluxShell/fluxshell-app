package com.termux.app;

import org.junit.Test;
import static org.junit.Assert.*;
import java.io.File;

public class FluxSftpClientTest {
    @Test public void acceptsNormalConnection(){
        assertTrue(FluxSftpClient.validConnection("example.org","user",22,30,10));
    }
    @Test public void rejectsInvalidConnection(){
        assertFalse(FluxSftpClient.validConnection("-host","user",22,30,10));
        assertFalse(FluxSftpClient.validConnection("example.org","bad user",22,30,10));
        assertFalse(FluxSftpClient.validConnection("example.org","user",0,30,10));
        assertFalse(FluxSftpClient.validConnection("example.org","user",65536,30,10));
        assertFalse(FluxSftpClient.validConnection("example.org","user",22,0,10));
        assertFalse(FluxSftpClient.validConnection("example.org","user",22,30,61));
    }
    @Test public void acceptsFileNames(){
        assertTrue(FluxSftpClient.validComponent("my files"));
        assertTrue(FluxSftpClient.validComponent(".config"));
        assertTrue(FluxSftpClient.validComponent("Документы"));
    }
    @Test public void rejectsAmbiguousPaths(){
        for(String name:new String[]{"",".","..","../etc","a/b","a\\b","a*b","a?b","a\nb"})assertFalse(name,FluxSftpClient.validComponent(name));
    }
    @Test public void rejectsMissingKnownHostsAndClearsSecret()throws Exception{
        byte[] secret={1,2,3};
        try{
            FluxSftpClient.open(null,"example.invalid","user",22,30,10,null,secret);
            fail("Missing known_hosts accepted");
        }catch(java.io.IOException expected){}
        assertArrayEquals(new byte[3],secret);
    }
    @Test public void downloadRejectsDisconnectedClient()throws Exception{
        FluxSftpClient client=new FluxSftpClient();
        java.io.ByteArrayOutputStream out=new java.io.ByteArrayOutputStream();
        try{client.download("file.txt",out,new java.util.concurrent.atomic.AtomicBoolean(false),(a,b)->{});fail("Disconnected download accepted");}
        catch(java.io.IOException expected){}
        assertEquals(0,out.size());
    }
    @Test public void downloadRejectsPathTraversal()throws Exception{
        FluxSftpClient client=new FluxSftpClient();
        try{client.download("../file",new java.io.ByteArrayOutputStream(),new java.util.concurrent.atomic.AtomicBoolean(false),(a,b)->{});fail("Traversal accepted");}
        catch(java.io.IOException expected){assertEquals("Unsupported file name",expected.getMessage());}
    }
    @Test public void downloadRejectsCancelledRequest()throws Exception{
        FluxSftpClient client=new FluxSftpClient();
        try{client.download("file.txt",new java.io.ByteArrayOutputStream(),new java.util.concurrent.atomic.AtomicBoolean(true),(a,b)->{});fail("Cancelled transfer accepted");}
        catch(java.io.IOException expected){assertEquals("Transfer cancelled",expected.getMessage());}
    }
    @Test public void uploadRejectsTraversal()throws Exception{
        try{new FluxSftpClient().upload("../file",new java.io.ByteArrayInputStream(new byte[0]),0,new java.util.concurrent.atomic.AtomicBoolean(false),(a,b)->{});fail();}
        catch(java.io.IOException e){assertEquals("Unsupported file name",e.getMessage());}
    }
    @Test public void uploadRejectsOversize()throws Exception{
        try{new FluxSftpClient().upload("file",new java.io.ByteArrayInputStream(new byte[0]),FluxSftpClient.MAX_UPLOAD_BYTES+1,new java.util.concurrent.atomic.AtomicBoolean(false),(a,b)->{});fail();}
        catch(java.io.IOException e){assertEquals("File size limit exceeded",e.getMessage());}
    }
    @Test public void uploadRejectsCancelledRequest()throws Exception{
        try{new FluxSftpClient().upload("file",new java.io.ByteArrayInputStream(new byte[0]),0,new java.util.concurrent.atomic.AtomicBoolean(true),(a,b)->{});fail();}
        catch(java.io.IOException e){assertEquals("Transfer cancelled",e.getMessage());}
    }
    @Test public void uploadRejectsDisconnectedClient()throws Exception{
        try{new FluxSftpClient().upload("file",new java.io.ByteArrayInputStream(new byte[0]),0,new java.util.concurrent.atomic.AtomicBoolean(false),(a,b)->{});fail();}
        catch(java.io.IOException e){assertEquals("SFTP disconnected",e.getMessage());}
    }
    @Test public void mutationNamesRejectTraversalAndStaging(){
        for(String name:new String[]{"",".","..","../file","dir/file","a*b","a?b",".flux-upload-test"})assertFalse(name,FluxSftpClient.validMutationName(name));
        assertTrue(FluxSftpClient.validMutationName("project files"));
        assertTrue(FluxSftpClient.validMutationName(".config"));
    }
    @Test public void createDirectoryRejectsInvalidName()throws Exception{
        try{new FluxSftpClient().createDirectory("/home/user","../test");fail();}
        catch(java.io.IOException e){assertEquals("Unsupported file name",e.getMessage());}
    }
    @Test public void createDirectoryRejectsDisconnectedClient()throws Exception{
        try{new FluxSftpClient().createDirectory("/home/user","test");fail();}
        catch(java.io.IOException e){assertEquals("SFTP disconnected",e.getMessage());}
    }
    @Test public void deleteRejectsMissingEntry()throws Exception{
        try{new FluxSftpClient().deleteEntry("/home/user",null);fail();}
        catch(java.io.IOException e){assertEquals("Unsupported file name",e.getMessage());}
    }
    @Test public void renameRejectsMissingEntry()throws Exception{
        try{new FluxSftpClient().renameEntry("/home/user",null,"test");fail();}
        catch(java.io.IOException e){assertEquals("Unsupported file name",e.getMessage());}
    }
    @Test public void previewAcceptsUtf8()throws Exception{
        String value="Hello\nПривет\t123";
        assertEquals(value,FluxSftpClient.decodePreview(value.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }
    @Test public void previewRejectsBinary()throws Exception{
        try{FluxSftpClient.decodePreview(new byte[]{65,0,66});fail();}
        catch(java.io.IOException expected){}
    }
    @Test public void previewRejectsMalformedUtf8()throws Exception{
        try{FluxSftpClient.decodePreview(new byte[]{(byte)0xC3,0x28});fail();}
        catch(java.io.IOException expected){}
    }
    @Test public void previewRejectsOversize()throws Exception{
        try{FluxSftpClient.decodePreview(new byte[FluxSftpClient.MAX_PREVIEW_BYTES+1]);fail();}
        catch(java.io.IOException expected){}
    }
    @Test public void chmodValidatesMode(){
        assertTrue(FluxSftpClient.validMode(0000));
        assertTrue(FluxSftpClient.validMode(0600));
        assertTrue(FluxSftpClient.validMode(0644));
        assertTrue(FluxSftpClient.validMode(0755));
        assertFalse(FluxSftpClient.validMode(-1));
        assertFalse(FluxSftpClient.validMode(01000));
        assertFalse(FluxSftpClient.validMode(04755));
    }
    @Test public void chmodRejectsSpecialModes()throws Exception{
        try{new FluxSftpClient().changePermissions("/home/user",null,04755);fail();}
        catch(java.io.IOException e){assertEquals("Invalid permissions",e.getMessage());}
    }
    @Test public void chmodRejectsMissingEntry()throws Exception{
        try{new FluxSftpClient().changePermissions("/home/user",null,0644);fail();}
        catch(java.io.IOException e){assertEquals("Unsupported object type",e.getMessage());}
    }
    @Test public void disconnectedClientRejectsOperations()throws Exception{
        FluxSftpClient client=new FluxSftpClient();
        try{client.list();fail("Disconnected operation accepted");}
        catch(java.io.IOException expected){}
        client.close();client.close();
    }
}
