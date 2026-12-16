package com.termux.app;

import org.junit.Test;
import static org.junit.Assert.*;

public class FluxSftpReconnectPolicyTest {
    @Test public void initialFailureDoesNotRetry(){FluxSftpReconnectPolicy p=new FluxSftpReconnectPolicy();p.automatic();assertFalse(p.consume());}
    @Test public void authenticatedSessionCanReconnect(){FluxSftpReconnectPolicy p=new FluxSftpReconnectPolicy();p.automatic();p.authenticated();assertTrue(p.consume());}
    @Test public void failedReconnectDoesNotRepeat(){FluxSftpReconnectPolicy p=new FluxSftpReconnectPolicy();p.automatic();p.authenticated();assertTrue(p.consume());p.automatic();assertFalse(p.consume());}
    @Test public void manualAuthenticationDoesNotReuseSecretsAutomatically(){FluxSftpReconnectPolicy p=new FluxSftpReconnectPolicy();p.automatic();p.authenticated();p.manual();p.authenticated();assertFalse(p.consume());}
    @Test public void successfulReconnectRenewsPermission(){FluxSftpReconnectPolicy p=new FluxSftpReconnectPolicy();p.automatic();p.authenticated();assertTrue(p.consume());p.automatic();p.authenticated();assertTrue(p.consume());assertFalse(p.consume());}
}
