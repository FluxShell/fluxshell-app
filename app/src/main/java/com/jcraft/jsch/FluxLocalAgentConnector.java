package com.jcraft.jsch;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import java.io.*;
import java.util.*;
public final class FluxLocalAgentConnector implements AgentConnector {
 private final File path;
 private FluxLocalAgentConnector(File p){path=p;}
 public String getName(){return "FluxShell SSH Agent";}
 private LocalSocket open()throws IOException{LocalSocket s=new LocalSocket();try{s.connect(new LocalSocketAddress(path.getAbsolutePath(),LocalSocketAddress.Namespace.FILESYSTEM));s.setSoTimeout(3000);if(s.getPeerCredentials().getUid()!=android.os.Process.myUid())throw new IOException("Agent owner mismatch");return s;}catch(IOException|RuntimeException e){try{s.close();}catch(IOException ignored){}throw e;}}
 public boolean isAvailable(){try(LocalSocket s=open()){return true;}catch(IOException|RuntimeException e){return false;}}
 public void query(Buffer b)throws AgentProxyException{try{int n=b.getLength();if(n<5||n>262144)throw new IOException("Invalid request length");byte[] request=new byte[n];b.getByte(request);int type=request[4]&255;if(type!=11&&type!=13)throw new IOException("Unsupported agent operation");try(LocalSocket s=open()){s.getOutputStream().write(request);s.getOutputStream().flush();DataInputStream in=new DataInputStream(s.getInputStream());int size=in.readInt();if(size<1||size>262144)throw new IOException("Invalid reply length");byte[] reply=new byte[size];in.readFully(reply);b.reset();b.checkFreeSize(size);b.putByte(reply);}}catch(IOException|RuntimeException e){throw new AgentProxyException("Agent unavailable",e);}}
 public static void configure(JSch engine,File socket,File key)throws Exception{FluxLocalAgentConnector c=new FluxLocalAgentConnector(socket);AgentIdentityRepository repo=new AgentIdentityRepository(c);byte[] blob=null;if(key!=null){KeyPair pair=KeyPair.load(engine,key.getAbsolutePath());try{blob=pair.getPublicKeyBlob();if(blob==null||blob.length==0)throw new IOException("Selected public key unavailable");}finally{pair.dispose();}}final byte[] selected=blob;IdentityRepository filtered=new IdentityRepository(){public String getName(){return c.getName();}public int getStatus(){return repo.getStatus();}public Vector<Identity> getIdentities(){Vector<Identity> list=repo.getIdentities();if(selected!=null){Iterator<Identity> i=list.iterator();while(i.hasNext())if(!Arrays.equals(selected,i.next().getPublicKeyBlob()))i.remove();}return list;}public boolean add(byte[] b){return false;}public boolean remove(byte[] b){return false;}public void removeAll(){}};if(filtered.getIdentities().isEmpty())throw new IOException("No matching unlocked agent key");engine.setIdentityRepository(filtered);}
}
