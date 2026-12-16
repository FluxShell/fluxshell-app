package com.termux.app;
import java.util.Arrays;
import org.junit.Test;
import static org.junit.Assert.*;
public class FluxEditHistoryTest {
 private void apply(StringBuilder text,FluxEditHistory.Change c){assertNotNull(c);text.replace(c.start,c.start+c.before.length(),c.after);}
 @Test public void insertUndoRedo(){FluxEditHistory h=new FluxEditHistory();StringBuilder s=new StringBuilder("hello!");h.record(5,"","!");apply(s,h.undo(s));assertEquals("hello",s.toString());apply(s,h.redo(s));assertEquals("hello!",s.toString());}
 @Test public void deleteAndReplace(){FluxEditHistory h=new FluxEditHistory();StringBuilder s=new StringBuilder("abc");h.record(1,"b","");s.deleteCharAt(1);h.record(1,"c","XY");s.replace(1,2,"XY");apply(s,h.undo(s));assertEquals("ac",s.toString());apply(s,h.undo(s));assertEquals("abc",s.toString());}
 @Test public void newEditClearsRedo(){FluxEditHistory h=new FluxEditHistory();h.record(0,"","a");h.undo("a");h.record(0,"","b");assertEquals(0,h.redoCount());assertNull(h.redo("b"));}
 @Test public void unicodeRoundTrip(){FluxEditHistory h=new FluxEditHistory();StringBuilder s=new StringBuilder("Привет 😀");h.record(7,"","😀");apply(s,h.undo(s));assertEquals("Привет ",s.toString());apply(s,h.redo(s));assertEquals("Привет 😀",s.toString());}
 @Test public void mismatchPreservesHistory(){FluxEditHistory h=new FluxEditHistory();h.record(0,"a","b");try{h.undo("c");fail("Expected mismatch");}catch(IllegalStateException expected){}assertEquals(1,h.undoCount());assertNotNull(h.undo("b"));}
 @Test public void limitsOperationCount(){FluxEditHistory h=new FluxEditHistory();for(int i=0;i<1000;i++)h.record(i,"","a");assertEquals(FluxEditHistory.MAX_STEPS,h.undoCount());assertTrue(h.retainedUnits()<=FluxEditHistory.MAX_UNITS);}
 @Test public void limitsMemory(){FluxEditHistory h=new FluxEditHistory();char[] data=new char[200000];Arrays.fill(data,(char)97);String value=new String(data);for(int i=0;i<10;i++)h.record(0,"",value);assertEquals(2,h.undoCount());assertEquals(400000,h.retainedUnits());}
 @Test public void clearAndOversize(){FluxEditHistory h=new FluxEditHistory();h.record(0,"","a");h.clear();assertEquals(0,h.retainedUnits());assertNull(h.undo("a"));char[] data=new char[FluxEditHistory.MAX_UNITS+1];Arrays.fill(data,(char)97);h.record(0,"",new String(data));assertEquals(0,h.undoCount());}
}
