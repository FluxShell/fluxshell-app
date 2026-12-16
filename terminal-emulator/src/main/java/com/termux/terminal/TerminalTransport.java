package com.termux.terminal;
public interface TerminalTransport {
 byte[] receive(byte[] data,int count);
 byte[] send(byte[] data,int count);
 byte[] resize(int columns,int rows);
 default byte[] drainControl(){return new byte[0];}
 void finish();
}
