package com.termux.app;
import org.junit.Test;
import java.io.IOException;
import static org.junit.Assert.*;
public class FluxImageSpecTest {
 @Test public void extensions(){for(String name:new String[]{"a.JPG","b.jpeg","c.PNG","d.webp","e.gif","f.bmp"})assertTrue(FluxImageSpec.supported(name));}
 @Test public void rejectsOtherFiles(){assertFalse(FluxImageSpec.supported("a.jpg.exe"));assertFalse(FluxImageSpec.supported("text"));assertFalse(FluxImageSpec.supported(null));}
 @Test public void smallImage()throws Exception{assertEquals(1,FluxImageSpec.sample(800,600));}
 @Test public void largeImage()throws Exception{assertEquals(4,FluxImageSpec.sample(8000,6000));}
 @Test public void panorama()throws Exception{assertEquals(8,FluxImageSpec.sample(12000,1000));}
 @Test(expected=IOException.class) public void invalidDimensions()throws Exception{FluxImageSpec.sample(0,200);}
 @Test(expected=IOException.class) public void oversizedPixels()throws Exception{FluxImageSpec.sample(20000,20000);}
 @Test public void exifRotation(){int[] values={0,0,180,180,270,90,90,270};for(int n=1;n<=8;n++)assertEquals(values[n-1],FluxImageSpec.rotation(n));}
 @Test public void exifMirroring(){for(int n=1;n<=8;n++)assertEquals(n==2||n==4||n==5||n==7,FluxImageSpec.mirror(n));}
 @Test public void invalidExifOrientation(){assertEquals(0,FluxImageSpec.rotation(99));assertFalse(FluxImageSpec.mirror(99));}
 @Test public void thumbnailSampling()throws Exception{assertEquals(32,FluxImageSpec.sample(4000,3000,128));assertEquals(1,FluxImageSpec.sample(100,80,128));}
 @Test(expected=IOException.class) public void invalidThumbnailSize()throws Exception{FluxImageSpec.sample(100,80,0);}
 @Test public void thumbnailFileLimit(){FluxImageSpec.ThumbnailBudget b=new FluxImageSpec.ThumbnailBudget();assertFalse(b.reserve(0));assertFalse(b.reserve(FluxImageSpec.THUMBNAIL_MAX_FILE+1));assertTrue(b.reserve(FluxImageSpec.THUMBNAIL_MAX_FILE));assertEquals(1,b.attempts());}
 @Test public void thumbnailTrafficLimit(){FluxImageSpec.ThumbnailBudget b=new FluxImageSpec.ThumbnailBudget();for(int i=0;i<12;i++)assertTrue(b.reserve(FluxImageSpec.THUMBNAIL_MAX_FILE));assertEquals(FluxImageSpec.THUMBNAIL_DIRECTORY_BUDGET,b.reservedBytes());assertFalse(b.reserve(1));}
 @Test public void thumbnailAttemptLimit(){FluxImageSpec.ThumbnailBudget b=new FluxImageSpec.ThumbnailBudget();for(int i=0;i<96;i++)assertTrue(b.reserve(1));assertFalse(b.reserve(1));}
 @Test public void rejectedThumbnailDoesNotConsumeBudget(){FluxImageSpec.ThumbnailBudget b=new FluxImageSpec.ThumbnailBudget();assertFalse(b.reserve(-1));assertFalse(b.reserve(Long.MAX_VALUE));assertEquals(0,b.attempts());assertEquals(0,b.reservedBytes());}
}
