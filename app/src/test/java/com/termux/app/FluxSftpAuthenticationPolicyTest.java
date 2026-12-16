package com.termux.app;

import org.junit.Test;
import static org.junit.Assert.*;

public class FluxSftpAuthenticationPolicyTest {
    @Test public void missingPasswordRequiresPrompt(){assertTrue(FluxSftpReconnectPolicy.requiresPrompt(false,false));}
    @Test public void savedPasswordSkipsPrompt(){assertFalse(FluxSftpReconnectPolicy.requiresPrompt(false,true));}
    @Test public void agentSkipsPrompt(){assertFalse(FluxSftpReconnectPolicy.requiresPrompt(true,false));}
    @Test public void missingJumpPasswordRequiresPrompt(){boolean target=FluxSftpReconnectPolicy.requiresPrompt(false,true);boolean jump=FluxSftpReconnectPolicy.requiresPrompt(false,false);assertFalse(target);assertTrue(jump);}
    @Test public void bothSavedSkipPrompt(){assertFalse(FluxSftpReconnectPolicy.requiresPrompt(false,true)||FluxSftpReconnectPolicy.requiresPrompt(false,true));}
}
