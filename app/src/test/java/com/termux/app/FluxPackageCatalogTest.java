package com.termux.app;
import org.junit.Test;
import static org.junit.Assert.*;
public class FluxPackageCatalogTest {
 @Test public void validNames(){for(String n:new String[]{"python","openssh","libc++","nodejs-lts","python3.12"})assertTrue(FluxPackageCatalog.validName(n));}
 @Test public void invalidNames(){for(String n:new String[]{null,"","-y","../test","foo;bar","foo bar","foo/bar","$(id)"})assertFalse(FluxPackageCatalog.validName(n));}
 @Test public void searchResult(){FluxPackageCatalog.Entry e=FluxPackageCatalog.parseSearch("openssh - Secure shell client");assertNotNull(e);assertEquals("openssh",e.name);assertEquals("Secure shell client",e.description);}
 @Test public void searchFilter(){FluxPackageCatalog.Entry e=FluxPackageCatalog.parseSearch("python - Programming language");assertTrue(e.matches("PYTHON"));assertTrue(e.matches("language"));assertTrue(e.matches(""));assertFalse(e.matches("openssh"));}
 @Test public void installedVersion(){FluxPackageCatalog.Installed p=FluxPackageCatalog.parseInstalled("openssh:arm64\t1:9.9p2-1\tinstalled");assertNotNull(p);assertEquals("1:9.9p2-1",p.version);}
 @Test public void invalidRecords(){assertNull(FluxPackageCatalog.parseSearch("broken"));assertNull(FluxPackageCatalog.parseInstalled("python\t3.12\tconfig-files"));assertNull(FluxPackageCatalog.parseInstalled("python\t3.12"));assertNull(FluxPackageCatalog.parseInstalled("foo;bar\t1\tinstalled"));}
 @Test public void architecture(){assertTrue(FluxPackageCatalog.validInstalledName("python:arm64"));assertFalse(FluxPackageCatalog.validInstalledName("python:"));assertFalse(FluxPackageCatalog.validInstalledName("python:arm64:extra"));}
}
