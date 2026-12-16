package com.termux.app;

import org.junit.Test;
import static org.junit.Assert.*;

public class FluxSshAuthModeTest {
    @Test public void legacyPassword(){assertEquals("password",FluxSshAuthMode.resolve(null,false,""));}
    @Test public void legacyKey(){assertEquals("key",FluxSshAuthMode.resolve("",false,"test_key"));}
    @Test public void legacyAgent(){assertEquals("agent",FluxSshAuthMode.resolve(null,true,"test_key"));}
    @Test public void explicitChoiceOverridesLegacy(){assertEquals("password",FluxSshAuthMode.resolve("password",true,""));assertEquals("agent",FluxSshAuthMode.resolve("agent",false,""));}
    @Test public void validatesIdentity(){assertFalse(FluxSshAuthMode.valid("key",""));assertFalse(FluxSshAuthMode.valid("password","test_key"));assertTrue(FluxSshAuthMode.valid("agent",""));}
    @Test public void separatesSecretAndAgent(){assertTrue(FluxSshAuthMode.usesStoredSecret("password"));assertTrue(FluxSshAuthMode.usesStoredSecret("key"));assertFalse(FluxSshAuthMode.usesStoredSecret("agent"));}
    @Test(expected=IllegalArgumentException.class) public void rejectsUnknownMode(){FluxSshAuthMode.resolve("invalid",false,"");}
    @Test public void independentAgentDetection(){assertTrue(FluxSshAuthMode.splitAgent(true,"agent","password"));assertTrue(FluxSshAuthMode.splitAgent(true,"key","agent"));}
    @Test public void legacyRouteRemainsCompatible(){assertFalse(FluxSshAuthMode.splitAgent(true,"password","key"));assertFalse(FluxSshAuthMode.splitAgent(true,"agent","agent"));assertFalse(FluxSshAuthMode.splitAgent(false,"agent","password"));}
}
