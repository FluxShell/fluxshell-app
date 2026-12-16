package com.termux.app;
import java.util.*;
import org.junit.Test;
import static org.junit.Assert.*;
public class FluxSettingsTransferTest {
 @Test public void defaults(){assertTrue(FluxSettingsTransfer.valid(FluxSettingsTransfer.defaults()));}
 @Test public void wrongVersion(){Map<String,Object> m=FluxSettingsTransfer.defaults();m.put("version",2);assertFalse(FluxSettingsTransfer.valid(m));}
 @Test public void extraSecret(){Map<String,Object> m=FluxSettingsTransfer.defaults();m.put("password","test");assertFalse(FluxSettingsTransfer.valid(m));}
 @Test public void missingField(){Map<String,Object> m=FluxSettingsTransfer.defaults();m.remove("pinch");assertFalse(FluxSettingsTransfer.valid(m));}
 @Test public void wrongType(){Map<String,Object> m=FluxSettingsTransfer.defaults();m.put("ssh","true");assertFalse(FluxSettingsTransfer.valid(m));}
 @Test public void invalidRange(){Map<String,Object> m=FluxSettingsTransfer.defaults();m.put("retries",99);assertFalse(FluxSettingsTransfer.valid(m));}
}
