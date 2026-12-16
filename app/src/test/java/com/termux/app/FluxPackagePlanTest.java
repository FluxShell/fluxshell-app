package com.termux.app;
import org.junit.Test;
import static org.junit.Assert.*;
public class FluxPackagePlanTest {
 @Test public void install(){assertArrayEquals(new String[]{"-s","--no-remove","install","python"},FluxPackagePlan.arguments("python",true));}
 @Test public void remove(){assertArrayEquals(new String[]{"-s","remove","nano"},FluxPackagePlan.arguments("nano",false));}
 @Test public void protectedRemoval(){for(String n:new String[]{"apt","dpkg","bash","termux-tools","coreutils:aarch64"})assertFalse(FluxPackagePlan.allowed(n,false));}
 @Test public void invalidNames(){for(String n:new String[]{"-y","foo;bar","python-","python+","../test"})assertFalse(FluxPackagePlan.allowed(n,true));}
 @Test public void indirectRemoval(){assertFalse(FluxPackagePlan.safeResult("Remv bash [5.2]",false));}
 @Test public void installRemoval(){assertFalse(FluxPackagePlan.safeResult("Remv nano [1.0]",true));}
 @Test public void validPlan(){assertTrue(FluxPackagePlan.safeResult("Inst python (3.12)",true));assertTrue(FluxPackagePlan.safeResult("Remv nano [1.0]",false));assertFalse(FluxPackagePlan.safeResult("",true));}
}
