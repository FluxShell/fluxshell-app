package com.termux.app;
import org.junit.Test;
import static org.junit.Assert.*;
public class FluxSshDefaultsTest {
 @Test public void defaults(){assertTrue(FluxSshDefaults.valid(5,30,10));}
 @Test public void minimum(){assertTrue(FluxSshDefaults.valid(0,5,3));}
 @Test public void maximum(){assertTrue(FluxSshDefaults.valid(10,120,60));}
 @Test public void invalidRetries(){assertFalse(FluxSshDefaults.valid(-1,30,10));assertFalse(FluxSshDefaults.valid(11,30,10));}
 @Test public void invalidKeepalive(){assertFalse(FluxSshDefaults.valid(5,4,10));assertFalse(FluxSshDefaults.valid(5,121,10));}
 @Test public void invalidTimeout(){assertFalse(FluxSshDefaults.valid(5,30,2));assertFalse(FluxSshDefaults.valid(5,30,61));}
}
