package com.termux.app;
import java.io.*;
import java.nio.file.Files;
import org.junit.Test;
import org.junit.Rule;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;
public class FluxPreviewCacheTest {
 @Rule public TemporaryFolder folder=new TemporaryFolder();
 private static void age(File directory)throws Exception{assertTrue(directory.setLastModified(System.currentTimeMillis()-FluxPreviewCache.MAX_AGE-60000));}
 private static File part(File directory)throws Exception{return File.createTempFile("flux-preview-",".part",directory);}
 @Test public void independentSessions()throws Exception{File root=folder.newFolder();try(FluxPreviewCache.Lease first=FluxPreviewCache.open(root);FluxPreviewCache.Lease second=FluxPreviewCache.open(root)){assertNotEquals(first.directory,second.directory);assertTrue(first.directory.isDirectory());assertTrue(second.directory.isDirectory());}}
 @Test public void staleSessionRemoved()throws Exception{File root=folder.newFolder();File directory;try(FluxPreviewCache.Lease lease=FluxPreviewCache.open(root)){directory=lease.directory;part(directory);}age(directory);assertEquals(1,FluxPreviewCache.sweep(root,System.currentTimeMillis()));assertFalse(directory.exists());}
 @Test public void activeSessionPreserved()throws Exception{File root=folder.newFolder();try(FluxPreviewCache.Lease lease=FluxPreviewCache.open(root)){File file=part(lease.directory);age(lease.directory);assertEquals(0,FluxPreviewCache.sweep(root,System.currentTimeMillis()));assertTrue(file.exists());}}
 @Test public void recentSessionPreserved()throws Exception{File root=folder.newFolder();File directory;try(FluxPreviewCache.Lease lease=FluxPreviewCache.open(root)){directory=lease.directory;part(directory);}assertEquals(0,FluxPreviewCache.sweep(root,System.currentTimeMillis()));assertTrue(directory.exists());}
 @Test public void unknownFilesPreserved()throws Exception{File root=folder.newFolder();File directory;try(FluxPreviewCache.Lease lease=FluxPreviewCache.open(root)){directory=lease.directory;part(directory);assertTrue(new File(directory,"keep.txt").createNewFile());}age(directory);assertEquals(0,FluxPreviewCache.sweep(root,System.currentTimeMillis()));assertTrue(new File(directory,"keep.txt").exists());assertEquals(3,directory.list().length);}
 @Test public void symlinkNotFollowed()throws Exception{File root=folder.newFolder(),outside=folder.newFolder();File target=part(outside);File directory;try(FluxPreviewCache.Lease lease=FluxPreviewCache.open(root)){directory=lease.directory;Files.createSymbolicLink(new File(directory,"flux-preview-link.part").toPath(),target.toPath());}age(directory);assertEquals(0,FluxPreviewCache.sweep(root,System.currentTimeMillis()));assertTrue(target.exists());}
}
