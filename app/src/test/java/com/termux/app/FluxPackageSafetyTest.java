package com.termux.app;
import org.junit.Test;
import static org.junit.Assert.*;
public class FluxPackageSafetyTest {
 @Test public void exactRemoval(){assertTrue(FluxPackagePlan.onlyTargetRemoval("Remv nano [1.0]","nano"));}
 @Test public void foreignPackage(){assertFalse(FluxPackagePlan.onlyTargetRemoval("Remv vim [1.0]","nano"));}
 @Test public void dependencyRemoval(){assertFalse(FluxPackagePlan.onlyTargetRemoval("Remv nano [1.0]"+(char)10+"Remv vim [1.0]","nano"));}
 @Test public void installationSideEffect(){assertFalse(FluxPackagePlan.onlyTargetRemoval("Remv nano [1.0]"+(char)10+"Inst vim (2.0)","nano"));}
 @Test public void emptyRemoval(){assertFalse(FluxPackagePlan.onlyTargetRemoval("0 upgraded, 0 removed","nano"));}
 @Test public void purgeDenied(){assertFalse(FluxPackagePlan.onlyTargetRemoval("Purg nano [1.0]","nano"));}
 @Test public void upgradeProtection(){assertTrue(FluxPackagePlan.safeResult("Inst python (3.13)",true));assertFalse(FluxPackagePlan.safeResult("  Remv bash [5.2]",true));}
}
