package com.termux.app;
import org.junit.Test;
import java.util.Arrays;
import static org.junit.Assert.*;
public class FluxSshCredentialStoreTest {
    private static final String ID = "01234567-89ab-cdef-0123-456789abcdef";
    @Test public void stableBinding() { assertArrayEquals(FluxSshCredentialStore.aad(ID,"target","route-a"),FluxSshCredentialStore.aad(ID,"target","route-a")); }
    @Test public void separatesRoles() { assertFalse(Arrays.equals(FluxSshCredentialStore.aad(ID,"target","route-a"),FluxSshCredentialStore.aad(ID,"jump","route-a"))); }
    @Test public void separatesRoutes() { assertFalse(Arrays.equals(FluxSshCredentialStore.aad(ID,"target","route-a"),FluxSshCredentialStore.aad(ID,"target","route-b"))); }
    @Test public void separatesProfiles() { assertFalse(Arrays.equals(FluxSshCredentialStore.aad(ID,"target","route-a"),FluxSshCredentialStore.aad("11234567-89ab-cdef-0123-456789abcdef","target","route-a"))); }
    @Test(expected=IllegalArgumentException.class) public void rejectsTraversal() { FluxSshCredentialStore.recordName("../invalid","target"); }
    @Test(expected=IllegalArgumentException.class) public void rejectsUnknownRole() { FluxSshCredentialStore.recordName(ID,"invalid"); }
    @Test(expected=IllegalArgumentException.class) public void rejectsEmptyRoute() { FluxSshCredentialStore.aad(ID,"target",""); }
    @Test public void sameKeyAccepted(){assertTrue(FluxSshProfileCredentials.matchesIdentity("my_key","my_key"));}
    @Test public void differentKeyRejected(){assertFalse(FluxSshProfileCredentials.matchesIdentity("my_key","other_key"));}
    @Test public void passwordAndKeySeparated(){assertTrue(FluxSshProfileCredentials.matchesIdentity("",null));assertFalse(FluxSshProfileCredentials.matchesIdentity("my_key",null));assertFalse(FluxSshProfileCredentials.matchesIdentity("","my_key"));}
}
