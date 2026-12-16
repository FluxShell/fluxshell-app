package com.termux.app;
import org.junit.Test;
import static org.junit.Assert.*;
public class FluxPackageDetailsTest {
 @Test public void development(){assertEquals(1,FluxPackageDetails.category("python3.12"));}
 @Test public void networking(){assertEquals(2,FluxPackageDetails.category("openssh"));}
 @Test public void utilities(){assertEquals(3,FluxPackageDetails.category("tmux"));}
 @Test public void libraries(){assertEquals(4,FluxPackageDetails.category("libc++:aarch64"));}
 @Test public void other(){assertEquals(5,FluxPackageDetails.category("unknown-package"));}
 @Test public void metadata(){String s="Version: 1.2"+(char)10+"Architecture: aarch64"+(char)10+"Size: 1024";assertEquals("1.2",FluxPackageDetails.parse(s).get("Version"));assertEquals("1024",FluxPackageDetails.parse(s).get("Size"));}
 @Test public void firstRecordOnly(){String s="Version: 1"+(char)10+"Unknown: test"+(char)10+(char)10+"Version: 2";assertEquals("1",FluxPackageDetails.parse(s).get("Version"));assertEquals(1,FluxPackageDetails.parse(s).size());}
}
