package com.termux.app;
import java.io.*;
import java.nio.file.Files;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.Test;
import org.junit.Rule;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;
public class FluxFileSnapshotTest {
    @Rule public TemporaryFolder folder=new TemporaryFolder();
    interface Attempt{void run()throws Exception;}
    private void rejected(Attempt attempt)throws Exception{try{attempt.run();fail("Expected IOException");}catch(IOException expected){}}
    private void empty(File directory){assertNotNull(directory.list());assertEquals(0,directory.list().length);}
    @Test public void exactBytes()throws Exception{File d=folder.newFolder();byte[] value={1,2,3,4};File f=FluxFileSnapshot.capture(d,4,8,new AtomicBoolean(),o->o.write(value));assertArrayEquals(value,Files.readAllBytes(f.toPath()));assertTrue(f.delete());empty(d);}
    @Test public void emptyFile()throws Exception{File d=folder.newFolder();File f=FluxFileSnapshot.capture(d,0,8,new AtomicBoolean(),o->{});assertEquals(0,f.length());}
    @Test public void rejectsOverflow()throws Exception{File d=folder.newFolder();rejected(()->FluxFileSnapshot.capture(d,2,8,new AtomicBoolean(),o->o.write(new byte[3])));empty(d);}
    @Test public void rejectsShortTransfer()throws Exception{File d=folder.newFolder();rejected(()->FluxFileSnapshot.capture(d,4,8,new AtomicBoolean(),o->o.write(1)));empty(d);}
    @Test public void cancellationBeforeTransfer()throws Exception{File d=folder.newFolder();rejected(()->FluxFileSnapshot.capture(d,4,8,new AtomicBoolean(true),o->fail("Transfer started")));empty(d);}
    @Test public void cancellationDuringTransfer()throws Exception{File d=folder.newFolder();AtomicBoolean c=new AtomicBoolean();rejected(()->FluxFileSnapshot.capture(d,4,8,c,o->{o.write(1);c.set(true);o.write(2);}));empty(d);}
    @Test public void cancellationAfterTransfer()throws Exception{File d=folder.newFolder();AtomicBoolean c=new AtomicBoolean();rejected(()->FluxFileSnapshot.capture(d,1,8,c,o->{o.write(1);c.set(true);}));empty(d);}
    @Test public void rejectsLimit()throws Exception{File d=folder.newFolder();rejected(()->FluxFileSnapshot.capture(d,FluxFileSnapshot.MAX_BYTES+1,FluxFileSnapshot.MAX_BYTES,new AtomicBoolean(),o->fail("Transfer started")));empty(d);}
    @Test public void cleanupOnFailure()throws Exception{File d=folder.newFolder();rejected(()->FluxFileSnapshot.capture(d,4,8,new AtomicBoolean(),o->{o.write(1);throw new IOException("Disconnected");}));empty(d);}
}
