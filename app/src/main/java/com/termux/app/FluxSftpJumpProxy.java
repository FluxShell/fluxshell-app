package com.termux.app;
import com.jcraft.jsch.*;
import java.io.*;
import java.net.Socket;
final class FluxSftpJumpProxy implements Proxy {
 private final Session jump;
 private ChannelDirectTCPIP channel;
 private InputStream in;
 private OutputStream out;
 FluxSftpJumpProxy(Session jump){this.jump=jump;}
 public void connect(SocketFactory factory,String host,int port,int timeout)throws Exception{
  if(!jump.isConnected())throw new IOException("Jump disconnected");
  try{channel=(ChannelDirectTCPIP)jump.openChannel("direct-tcpip");channel.setHost(host);channel.setPort(port);in=channel.getInputStream();out=channel.getOutputStream();channel.connect(timeout);}catch(Exception e){close();throw e;}
 }
 public InputStream getInputStream(){return in;}
 public OutputStream getOutputStream(){return out;}
 public Socket getSocket(){return null;}
 public void close(){if(channel!=null)channel.disconnect();channel=null;in=null;out=null;}
}
