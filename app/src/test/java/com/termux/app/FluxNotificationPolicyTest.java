package com.termux.app;
import org.junit.Test;
import static org.junit.Assert.*;
public class FluxNotificationPolicyTest {
 @Test public void allExitCodes(){for(int i=0;i<256;i++)assertEquals(i,FluxNotificationPolicy.parseExitCode(i+String.valueOf((char)10)));}
 @Test public void invalidCodes(){for(String s:new String[]{null,"","256"+(char)10,"-1"+(char)10,"0","abc"+(char)10,"0"+(char)10+"1"+(char)10})assertEquals(-1,FluxNotificationPolicy.parseExitCode(s));}
 @Test public void handles(){assertTrue(FluxNotificationPolicy.validHandle("12345678-1234-1234-1234-123456789abc"));assertFalse(FluxNotificationPolicy.validHandle("../test"));assertFalse(FluxNotificationPolicy.validHandle(null));}
 @Test public void reconnect(){int s=FluxNotificationPolicy.nextSshState(0,"connected");assertEquals(1,s);s=FluxNotificationPolicy.nextSshState(s,"retry_wait 1 2 5");assertEquals(2,s);assertEquals(2,FluxNotificationPolicy.nextSshState(s,"retry_connect 2 5"));assertEquals(1,FluxNotificationPolicy.nextSshState(s,"connected"));}
 @Test public void invalidStates(){for(String s:new String[]{null,"","retry_wait fake","retry_connect 99","connecting"})assertEquals(1,FluxNotificationPolicy.nextSshState(1,s));}
 @Test public void noFalseDisconnect(){assertEquals(0,FluxNotificationPolicy.nextSshState(0,"retry_wait 1 2 5"));assertEquals(1,FluxNotificationPolicy.nextSshState(1,"connected"));}
}
