package com.termux.app;
import org.junit.Test;
import java.io.*;
import static org.junit.Assert.*;
public class FluxPackageBackendTest {
 @Test public void sorted(){assertEquals("bash",FluxPackageBackend.catalog("python - Language"+(char)10+"bash - Shell").get(0).name);}
 @Test public void duplicates(){assertEquals(1,FluxPackageBackend.catalog("python - A"+(char)10+"python - B").size());}
 @Test public void invalid(){assertEquals(0,FluxPackageBackend.catalog("broken record").size());}
 @Test public void empty(){assertTrue(FluxPackageBackend.installed("").isEmpty());}
 @Test public void installedOnly(){String a="bash"+(char)9+"5.2"+(char)9;assertEquals(1,FluxPackageBackend.installed(a+"installed"+(char)10+a+"config-files").size());}
 @Test public void boundedRead()throws Exception{assertEquals("abc",FluxPackageBackend.read(new ByteArrayInputStream(new byte[]{97,98,99}),3));}
 @Test(expected=IOException.class) public void oversized()throws Exception{FluxPackageBackend.read(new ByteArrayInputStream(new byte[5]),4);}
}
