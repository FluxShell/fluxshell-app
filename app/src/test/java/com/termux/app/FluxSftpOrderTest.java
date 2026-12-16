package com.termux.app;
import org.junit.Test;
import static org.junit.Assert.*;
public class FluxSftpOrderTest {
    @Test public void foldersFirst(){for(int mode=0;mode<6;mode++)assertTrue(FluxSftpOrder.compare(mode,true,"z",100,10,false,"a",1,20)<0);}
    @Test public void nameDirections(){assertTrue(FluxSftpOrder.compare(0,false,"alpha",0,0,false,"Beta",0,0)<0);assertTrue(FluxSftpOrder.compare(1,false,"alpha",0,0,false,"Beta",0,0)>0);}
    @Test public void sizeDirections(){assertTrue(FluxSftpOrder.compare(2,false,"z",1,0,false,"a",9,0)<0);assertTrue(FluxSftpOrder.compare(3,false,"z",1,0,false,"a",9,0)>0);}
    @Test public void dateDirections(){assertTrue(FluxSftpOrder.compare(4,false,"a",0,20,false,"b",0,10)<0);assertTrue(FluxSftpOrder.compare(5,false,"a",0,20,false,"b",0,10)>0);}
    @Test public void unsignedTimestamp(){assertTrue(FluxSftpOrder.compare(4,false,"a",0,-1,false,"b",0,100)<0);}
    @Test public void deterministicTies(){assertTrue(FluxSftpOrder.compare(2,false,"a",10,0,false,"b",10,0)<0);}
    @Test public void hiddenAndSearch(){assertFalse(FluxSftpOrder.visible(".config","",false));assertTrue(FluxSftpOrder.visible(".config","CONFIG",true));assertFalse(FluxSftpOrder.visible("file.txt","zip",true));}
}
