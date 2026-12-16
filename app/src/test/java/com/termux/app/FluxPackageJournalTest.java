package com.termux.app;
import org.junit.Test;
import static org.junit.Assert.*;
public class FluxPackageJournalTest {
 @Test public void updateArguments(){String[] a=FluxPackageExecution.updateArguments();assertEquals(6,a.length);assertEquals("update",a[3]);assertEquals("",a[4]);assertEquals("",a[5]);}
 @Test public void success(){assertEquals("SUCCESS",FluxPackageJournal.status(0));}
 @Test public void failure(){for(int code:new int[]{1,17,100,130,255,-1})assertEquals("FAILED",FluxPackageJournal.status(code));}
}
