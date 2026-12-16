package com.termux.app;
import org.junit.Test;
import static org.junit.Assert.*;
public class FluxPackageExecutionTest {
 @Test public void hash(){assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",FluxPackageExecution.fingerprint("abc"));}
 @Test public void trailingNewline(){assertEquals(FluxPackageExecution.fingerprint("abc"),FluxPackageExecution.fingerprint("abc"+(char)10));}
 @Test public void install(){String[] a=FluxPackageExecution.arguments("install","python","Inst python (3.12)");assertEquals("install",a[3]);assertEquals("python",a[4]);}
 @Test public void remove(){assertEquals("remove",FluxPackageExecution.arguments("remove","nano","Remv nano [1]")[3]);}
 @Test(expected=IllegalArgumentException.class) public void protectedRemoval(){FluxPackageExecution.arguments("remove","bash","Remv bash [5]");}
 @Test(expected=IllegalArgumentException.class) public void unsafeUpgrade(){FluxPackageExecution.arguments("upgrade","","Remv nano [1]");}
 @Test(expected=IllegalArgumentException.class) public void unknownOperation(){FluxPackageExecution.arguments("purge","nano","Remv nano [1]");}
}
