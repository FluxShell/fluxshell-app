package com.termux.terminal;
import junit.framework.TestCase;
public final class FluxSearchBufferTest extends TestCase {
 public void testRealBufferHistoryAndWrap(){TerminalBuffer buffer=new TerminalBuffer(8,20,3);String first="123456er",second="ror";for(int i=0;i<first.length();i++)buffer.setChar(i,0,first.charAt(i),0L);for(int i=0;i<second.length();i++)buffer.setChar(i,1,second.charAt(i),0L);buffer.setLineWrap(0);buffer.scrollDownOneLine(0,3,0L);FluxSearchSnapshot snapshot=buffer.fluxSearchSnapshot();assertEquals(-1,snapshot.firstRow);FluxTerminalSearch.Result result=snapshot.find("error",false);assertEquals(1,result.matches.size());assertEquals(2,result.matches.get(0).spans.size());assertEquals(-1,result.matches.get(0).spans.get(0).row);assertTrue(snapshot.sameRow(-1,buffer.fluxSearchRow(-1)));buffer.clearTranscript();assertFalse(snapshot.sameRow(-1,buffer.fluxSearchRow(-1)));}
}
