package com.termux.app;

import com.jcraft.jsch.*;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

final class FluxSftpClient implements AutoCloseable {
    private static final int MAX_ENTRIES=5000;
    private JSch engine;
    private Session session;
    private JSch jumpEngine;
    private Session jumpSession;
    private ChannelSftp channel;

    static final class Entry {
        final String name;
        final boolean directory,symlink;
        final long size;
        final int modified,permissions;
        Entry(ChannelSftp.LsEntry value){
            SftpATTRS a=value.getAttrs();
            name=value.getFilename();directory=a.isDir();symlink=a.isLink();
            size=a.getSize();modified=a.getMTime();permissions=a.getPermissions();
        }
    }

    static boolean validConnection(String host,String user,int port,int keepalive,int timeout){
        return host!=null&&host.matches("[A-Za-z0-9][A-Za-z0-9.-]{0,252}")
            &&user!=null&&user.matches("[A-Za-z0-9_][A-Za-z0-9_.-]{0,63}")
            &&port>=1&&port<=65535&&keepalive>=5&&keepalive<=120&&timeout>=3&&timeout<=60;
    }

    static boolean validComponent(String name){
        if(name==null||name.isEmpty()||name.equals(".")||name.equals("..")||name.length()>255)return false;
        for(int i=0;i<name.length();i++){
            char c=name.charAt(i);
            if(Character.isISOControl(c)||c==47||c==92||c==42||c==63)return false;
        }
        return true;
    }

    static FluxSftpClient open(File knownHosts,String host,String user,int port,int keepalive,int timeout,File identity,byte[] secret)throws Exception{
        return open(knownHosts,host,user,port,keepalive,timeout,identity,secret,null,null,0,null,null,null);
    }
    static FluxSftpClient open(File knownHosts,String host,String user,int port,int keepalive,int timeout,File identity,byte[] secret,String jumpHost,String jumpUser,int jumpPort,File jumpKey,byte[] jumpSecret,String alias)throws Exception{return open(knownHosts,host,user,port,keepalive,timeout,identity,secret,jumpHost,jumpUser,jumpPort,jumpKey,jumpSecret,alias,null);}
    static FluxSftpClient open(File knownHosts,String host,String user,int port,int keepalive,int timeout,File identity,byte[] secret,String jumpHost,String jumpUser,int jumpPort,File jumpKey,byte[] jumpSecret,String alias,File agentSocket)throws Exception{return open(knownHosts,host,user,port,keepalive,timeout,identity,secret,jumpHost,jumpUser,jumpPort,jumpKey,jumpSecret,alias,agentSocket,agentSocket);}
static FluxSftpClient open(File knownHosts,String host,String user,int port,int keepalive,int timeout,File identity,byte[] secret,String jumpHost,String jumpUser,int jumpPort,File jumpKey,byte[] jumpSecret,String alias,File agentSocket,File jumpAgentSocket)throws Exception{return open(knownHosts,host,user,port,keepalive,timeout,identity,secret,jumpHost,jumpUser,jumpPort,jumpKey,jumpSecret,alias,agentSocket,jumpAgentSocket,true);}
    static FluxSftpClient open(File knownHosts,String host,String user,int port,int keepalive,int timeout,File identity,byte[] secret,String jumpHost,String jumpUser,int jumpPort,File jumpKey,byte[] jumpSecret,String alias,File agentSocket,File jumpAgentSocket,boolean withSftp)throws Exception{
        FluxSftpClient result=new FluxSftpClient();
        boolean success=false;
        try{
            if(!validConnection(host,user,port,keepalive,timeout))throw new IOException("Invalid connection settings");
            if(knownHosts==null||!knownHosts.isFile()||!knownHosts.canRead())throw new IOException("Verified known_hosts required");
            result.engine=new JSch();
            result.engine.setKnownHosts(knownHosts.getAbsolutePath());
            result.session=result.engine.getSession(user,host,port);
            result.session.setConfig("StrictHostKeyChecking","yes");
            result.session.setConfig("ForwardAgent","no");
            result.session.setConfig("PreferredAuthentications",identity==null&&agentSocket==null?"password":"publickey");
            if(agentSocket!=null){com.jcraft.jsch.FluxLocalAgentConnector.configure(result.engine,agentSocket,identity);}else if(identity!=null){
                if(!identity.isFile()||!identity.canRead())throw new IOException("Identity unavailable");
                addUnlockedIdentity(result.engine,identity,secret);
            }else{
                if(secret==null||secret.length==0)throw new IOException("Password required");
                result.session.setPassword(secret);
            }
            result.session.setServerAliveInterval(keepalive*1000);
            result.session.setServerAliveCountMax(3);
            if(jumpHost!=null){if(alias==null||!alias.matches("flux-jump-[A-Za-z0-9_-]{43}"))throw new IOException("Invalid host key alias");try{result.connectJump(knownHosts,jumpHost,jumpUser,jumpPort,keepalive,timeout,jumpKey,jumpSecret,jumpAgentSocket);}catch(Exception e){throw new IOException("Jump connection failed",e);}result.session.setHostKeyAlias(alias);result.session.setProxy(new FluxSftpJumpProxy(result.jumpSession));}
            result.session.connect(timeout*1000);
            result.session.setTimeout(Math.max(30000,timeout*1000));
            if(withSftp){result.channel=(ChannelSftp)result.session.openChannel("sftp");result.channel.connect(timeout*1000);}
            success=true;
            return result;
        }finally{
            if(secret!=null)Arrays.fill(secret,(byte)0);
            if(jumpSecret!=null)Arrays.fill(jumpSecret,(byte)0);
            if(!success)result.close();
        }
    }

    private static void addUnlockedIdentity(com.jcraft.jsch.JSch engine,File key,byte[] secret)throws Exception{
        engine.addIdentity(key.getAbsolutePath(),secret==null||secret.length==0?null:secret);
        for(com.jcraft.jsch.Identity identity:engine.getIdentityRepository().getIdentities())if(identity.isEncrypted())throw new IOException("Key passphrase required or incorrect");
    }

    private void connectJump(File known,String host,String user,int port,int keepalive,int timeout,File key,byte[] secret,File agentSocket)throws Exception{
        try{
            if(!validConnection(host,user,port,keepalive,timeout))throw new IOException("Invalid jump settings");
            jumpEngine=new JSch();
            jumpEngine.setKnownHosts(known.getAbsolutePath());
            jumpSession=jumpEngine.getSession(user,host,port);
            jumpSession.setConfig("StrictHostKeyChecking","yes");
            jumpSession.setConfig("ForwardAgent","no");
            jumpSession.setConfig("PreferredAuthentications",key==null&&agentSocket==null?"password":"publickey");
            if(agentSocket!=null){com.jcraft.jsch.FluxLocalAgentConnector.configure(jumpEngine,agentSocket,key);}else if(key!=null){if(!key.isFile()||!key.canRead())throw new IOException("Jump identity unavailable");addUnlockedIdentity(jumpEngine,key,secret);}
            else{if(secret==null||secret.length==0)throw new IOException("Jump password required");jumpSession.setPassword(secret);}
            jumpSession.setServerAliveInterval(keepalive*1000);
            jumpSession.setServerAliveCountMax(3);
            jumpSession.connect(timeout*1000);
        }finally{if(secret!=null)Arrays.fill(secret,(byte)0);}
    }

    FluxRemoteReadChannel.Result readRemote(FluxRemoteReadChannel.Request request)throws Exception{return FluxRemoteReadChannel.execute(session,request,15000);}

    FluxRemoteReadChannel.Result containerAction(FluxRemoteReadChannel.ContainerEngine engine,FluxRemoteReadChannel.ContainerAction action,String id)throws Exception{return FluxRemoteReadChannel.executeContainer(session,engine,action,id,30000);}

    FluxRemoteReadChannel.Result tmuxAction(FluxTmuxActions.Action action,String id,String name)throws Exception{return FluxRemoteReadChannel.executeTmux(session,action,id,name);}

    boolean isSftpConnected(){return session!=null&&session.isConnected()&&channel!=null&&channel.isConnected()&&(jumpSession==null||jumpSession.isConnected());}

    private ChannelSftp requireChannel()throws IOException{
        if(channel==null||!channel.isConnected())throw new IOException("SFTP disconnected");
        return channel;
    }

    String currentDirectory()throws Exception{return requireChannel().pwd();}

    List<Entry> list()throws Exception{
        ArrayList<Entry> entries=new ArrayList<>();
        final boolean[] limit={false};
        requireChannel().ls(".",value->{
            String name=value.getFilename();
            if(name.equals(".")||name.equals(".."))return ChannelSftp.LsEntrySelector.CONTINUE;
            if(entries.size()>=MAX_ENTRIES){limit[0]=true;return ChannelSftp.LsEntrySelector.BREAK;}
            entries.add(new Entry(value));
            return ChannelSftp.LsEntrySelector.CONTINUE;
        });
        if(limit[0])throw new IOException("Directory entry limit exceeded");
        entries.sort((a,b)->{
            if(a.directory!=b.directory)return a.directory?-1:1;
            return a.name.compareToIgnoreCase(b.name);
        });
        return entries;
    }

    void enter(String name)throws Exception{
        if(!validComponent(name))throw new IOException("Unsupported directory name");
        requireChannel().cd("./"+name);
    }

    void parent()throws Exception{requireChannel().cd("..");}

    static final long MAX_DOWNLOAD_BYTES=512L*1024*1024;
    interface TransferProgress{void update(long bytes,long total);}
    long download(String name,java.io.OutputStream destination,java.util.concurrent.atomic.AtomicBoolean cancelled,TransferProgress progress)throws Exception{
        if(!validComponent(name))throw new IOException("Unsupported file name");
        if(cancelled.get())throw new IOException("Transfer cancelled");
        ChannelSftp active=requireChannel();
        String remote="./"+name;
        SftpATTRS attrs=active.lstat(remote);
        if(attrs.isLink()||attrs.isDir()||(attrs.getPermissions()&0170000)!=0100000)throw new IOException("Regular files only");
        final long total=attrs.getSize();
        if(total<0||total>MAX_DOWNLOAD_BYTES)throw new IOException("File size limit exceeded");
        class BoundedOutput extends java.io.OutputStream{
            long written=0;
            private void check(int count)throws IOException{
                if(cancelled.get())throw new IOException("Transfer cancelled");
                if(count<0||written+count>total||written+count>MAX_DOWNLOAD_BYTES)throw new IOException("Unexpected file size");
            }
            @Override public void write(int value)throws IOException{check(1);destination.write(value);written++;}
            @Override public void write(byte[] buffer,int offset,int length)throws IOException{check(length);destination.write(buffer,offset,length);written+=length;}
            @Override public void flush()throws IOException{destination.flush();}
        }
        BoundedOutput output=new BoundedOutput();
        progress.update(0,total);
        active.get(remote,output,new SftpProgressMonitor(){
            public void init(int op,String src,String dest,long max){}
            public boolean count(long count){progress.update(output.written,total);return !cancelled.get();}
            public void end(){}
        });
        if(cancelled.get())throw new IOException("Transfer cancelled");
        if(output.written!=total)throw new IOException("Incomplete transfer");
        output.flush();
        progress.update(total,total);
        return output.written;
    }

    static final long MAX_UPLOAD_BYTES=512L*1024*1024;
    static final class UploadFailure extends IOException{
        final String residue;
        final boolean publicationUncertain;
        UploadFailure(Exception cause,String residue,boolean uncertain){
            super("Upload failed",cause);this.residue=residue;publicationUncertain=uncertain;
        }
    }

    String upload(String name,java.io.InputStream source,long total,java.util.concurrent.atomic.AtomicBoolean cancelled,TransferProgress progress)throws Exception{
        if(!validComponent(name))throw new IOException("Unsupported file name");
        if(total<0||total>MAX_UPLOAD_BYTES)throw new IOException("File size limit exceeded");
        if(cancelled.get())throw new IOException("Transfer cancelled");
        ChannelSftp active=requireChannel();
        if(!"1".equals(active.getExtension("hardlink@openssh.com")))throw new IOException("Safe upload unsupported");
        String cwd=active.pwd();
        if(!cwd.startsWith("/")||cwd.indexOf(42)>=0||cwd.indexOf(63)>=0||cwd.indexOf(92)>=0)throw new IOException("Unsupported remote path");
        for(int i=0;i<cwd.length();i++)if(Character.isISOControl(cwd.charAt(i)))throw new IOException("Unsupported remote path");
        String prefix=cwd.endsWith("/")?cwd:cwd+"/";
        String target=prefix+name;
        try{active.lstat(target);throw new IOException("Destination exists");}
        catch(SftpException e){if(e.id!=ChannelSftp.SSH_FX_NO_SUCH_FILE)throw e;}
        String staging=prefix+".flux-upload-"+java.util.UUID.randomUUID();
        String payload=staging+"/payload";
        boolean created=false,published=false,publicationAttempted=false,cleanupFailed=false;
        Exception failure=null;
        try{
            active.mkdir(staging);created=true;active.chmod(0700,staging);
            final long[] sent={0};
            java.io.InputStream bounded=new java.io.InputStream(){
                @Override public int read()throws IOException{
                    if(cancelled.get()||sent[0]>=total)return -1;
                    int value=source.read();if(value>=0)sent[0]++;return value;
                }
                @Override public int read(byte[] b,int off,int len)throws IOException{
                    if(len==0)return 0;
                    if(cancelled.get()||sent[0]>=total)return -1;
                    int n=source.read(b,off,(int)Math.min(len,total-sent[0]));
                    if(n>0)sent[0]+=n;return n;
                }
            };
            progress.update(0,total);
            active.put(bounded,payload,new SftpProgressMonitor(){
                long transferred=0;
                public void init(int op,String src,String dest,long max){}
                public boolean count(long count){transferred+=count;progress.update(Math.min(total,transferred),total);return !cancelled.get();}
                public void end(){}
            },ChannelSftp.OVERWRITE);
            if(cancelled.get())throw new IOException("Transfer cancelled");
            if(sent[0]!=total||source.read()!=-1)throw new IOException("Source size changed");
            SftpATTRS attrs=active.lstat(payload);
            if(attrs.isLink()||attrs.isDir()||(attrs.getPermissions()&0170000)!=0100000||attrs.getSize()!=total)throw new IOException("Incomplete upload");
            active.chmod(0600,payload);
            if(cancelled.get())throw new IOException("Transfer cancelled");
            publicationAttempted=true;
            active.hardlink(payload,target);
            published=true;
            progress.update(total,total);
        }catch(Exception e){failure=e;}
        finally{
            if(created){
                try{active.rm(payload);}catch(SftpException e){if(e.id!=ChannelSftp.SSH_FX_NO_SUCH_FILE)cleanupFailed=true;}
                try{active.rmdir(staging);}catch(SftpException e){if(e.id!=ChannelSftp.SSH_FX_NO_SUCH_FILE)cleanupFailed=true;}
            }
        }
        if(!published)throw new UploadFailure(failure,cleanupFailed?staging:null,publicationAttempted);
        return cleanupFailed?staging:null;
    }

    static boolean validMutationName(String name){
        return validComponent(name)&&!name.startsWith(".flux-upload-");
    }

    private String mutationPath(ChannelSftp active,String directory,String name)throws Exception{
        if(!validMutationName(name))throw new IOException("Unsupported file name");
        String cwd=active.pwd();
        if(!cwd.equals(directory)||!cwd.startsWith("/")||cwd.indexOf(42)>=0||cwd.indexOf(63)>=0||cwd.indexOf(92)>=0)throw new IOException("Directory changed or unsupported");
        for(int i=0;i<cwd.length();i++)if(Character.isISOControl(cwd.charAt(i)))throw new IOException("Unsupported directory");
        return (cwd.endsWith("/")?cwd:cwd+"/")+name;
    }

    private void verifyEntry(ChannelSftp active,String path,Entry expected)throws Exception{
        SftpATTRS attrs=active.lstat(path);
        int type=attrs.getPermissions()&0170000;
        if(expected.symlink||attrs.isLink()||(type!=0100000&&type!=0040000))throw new IOException("Unsupported object type");
        if(attrs.isDir()!=expected.directory||attrs.getSize()!=expected.size||attrs.getMTime()!=expected.modified||attrs.getPermissions()!=expected.permissions)throw new IOException("Object changed; refresh directory");
    }

    private void requireMissing(ChannelSftp active,String path)throws Exception{
        try{active.lstat(path);throw new IOException("Destination exists");}
        catch(SftpException e){if(e.id!=ChannelSftp.SSH_FX_NO_SUCH_FILE)throw e;}
    }

    void createDirectory(String directory,String name)throws Exception{
        if(!validMutationName(name))throw new IOException("Unsupported file name");
        ChannelSftp active=requireChannel();
        String target=mutationPath(active,directory,name);
        requireMissing(active,target);
        active.mkdir(target);
    }

    void renameEntry(String directory,Entry entry,String name)throws Exception{
        if(entry==null||!validMutationName(entry.name)||!validMutationName(name)||entry.name.equals(name))throw new IOException("Unsupported file name");
        ChannelSftp active=requireChannel();
        if("1".equals(active.getExtension("posix-rename@openssh.com")))throw new IOException("Safe rename unsupported");
        String source=mutationPath(active,directory,entry.name),target=mutationPath(active,directory,name);
        verifyEntry(active,source,entry);requireMissing(active,target);
        active.rename(source,target);
    }

    void deleteEntry(String directory,Entry entry)throws Exception{
        if(entry==null||!validMutationName(entry.name))throw new IOException("Unsupported file name");
        ChannelSftp active=requireChannel();
        String source=mutationPath(active,directory,entry.name);
        verifyEntry(active,source,entry);
        if(entry.directory)active.rmdir(source);else active.rm(source);
    }

    static final int MAX_PREVIEW_BYTES=256*1024;

    static boolean validMode(int mode){return mode>=0&&mode<=0777;}

    static String decodePreview(byte[] data)throws IOException{
        if(data.length>MAX_PREVIEW_BYTES)throw new IOException("Preview size limit exceeded");
        String text=java.nio.charset.StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
            .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
            .decode(java.nio.ByteBuffer.wrap(data)).toString();
        for(int i=0;i<text.length();i++){
            char ch=text.charAt(i);
            if(Character.isISOControl(ch)&&ch!=9&&ch!=10&&ch!=13)throw new IOException("Binary file");
        }
        return text;
    }

    String previewText(String directory,Entry entry)throws Exception{
        if(entry==null||entry.directory||entry.symlink||!validMutationName(entry.name)||(entry.permissions&0170000)!=0100000)throw new IOException("Unsupported object type");
        if(entry.size<0||entry.size>MAX_PREVIEW_BYTES)throw new IOException("Preview size limit exceeded");
        ChannelSftp active=requireChannel();
        String source=mutationPath(active,directory,entry.name);
        verifyEntry(active,source,entry);
        java.io.ByteArrayOutputStream bytes=new java.io.ByteArrayOutputStream((int)entry.size);
        java.io.OutputStream bounded=new java.io.OutputStream(){
            @Override public void write(int value)throws IOException{
                if(bytes.size()>=MAX_PREVIEW_BYTES)throw new IOException("Preview size limit exceeded");
                bytes.write(value);
            }
            @Override public void write(byte[] buffer,int offset,int length)throws IOException{
                if(length<0||length>MAX_PREVIEW_BYTES-bytes.size())throw new IOException("Preview size limit exceeded");
                bytes.write(buffer,offset,length);
            }
        };
        download(entry.name,bounded,new java.util.concurrent.atomic.AtomicBoolean(false),(a,b)->{});
        verifyEntry(active,source,entry);
        return decodePreview(bytes.toByteArray());
    }

    File snapshotFile(String directory,Entry entry,File cacheDirectory,long limit,java.util.concurrent.atomic.AtomicBoolean cancelled,TransferProgress progress)throws Exception{
        if(entry==null||entry.directory||entry.symlink||!validMutationName(entry.name)||(entry.permissions&0170000)!=0100000)throw new IOException("Unsupported object type");
        ChannelSftp active=requireChannel();String source=mutationPath(active,directory,entry.name);verifyEntry(active,source,entry);
        return FluxFileSnapshot.capture(cacheDirectory,entry.size,limit,cancelled,output->{long copied=download(entry.name,output,cancelled,progress);if(copied!=entry.size)throw new IOException("File size changed");verifyEntry(active,source,entry);});
    }

    void changePermissions(String directory,Entry entry,int mode)throws Exception{
        if(!validMode(mode))throw new IOException("Invalid permissions");
        if(entry==null||!validMutationName(entry.name)||entry.symlink)throw new IOException("Unsupported object type");
        if((entry.permissions&07000)!=0)throw new IOException("Special permission bits unsupported");
        ChannelSftp active=requireChannel();
        String source=mutationPath(active,directory,entry.name);
        verifyEntry(active,source,entry);
        active.chmod(mode,source);
        SftpATTRS after=active.lstat(source);
        if(after.isLink()||(after.getPermissions()&07777)!=mode)throw new IOException("Permission change unconfirmed");
    }

    @Override public void close(){
        try{if(channel!=null)channel.disconnect();}catch(Exception ignored){}
        try{if(session!=null)session.disconnect();}catch(Exception ignored){}
        try{if(engine!=null)engine.removeAllIdentity();}catch(Exception ignored){}
        try{if(jumpSession!=null)jumpSession.disconnect();}catch(Exception ignored){}
        try{if(jumpEngine!=null)jumpEngine.removeAllIdentity();}catch(Exception ignored){}
        jumpSession=null;jumpEngine=null;
        channel=null;session=null;engine=null;
    }
    static final class DirectorySnapshot {
        final String path;
        final List<String> directories;
        DirectorySnapshot(String path,List<String> directories){this.path=path;this.directories=java.util.Collections.unmodifiableList(new ArrayList<>(directories));}
    }
    DirectorySnapshot browseDirectories(String path,int timeout)throws Exception {
        Session owner=session;
        if(owner==null||!owner.isConnected()||timeout<3||timeout>60)throw new IOException("SSH connection unavailable");
        if(path!=null){if(!path.startsWith("/")||path.length()>4096)throw new IOException("Invalid directory path");for(int i=0;i<path.length();i++){char c=path.charAt(i);if(Character.isISOControl(c)||Character.getType(c)==Character.FORMAT||c==42||c==63||c==92)throw new IOException("Unsupported directory path");}}
        ChannelSftp picker=null;
        try{
            picker=(ChannelSftp)owner.openChannel("sftp");picker.connect(timeout*1000);
            if(path!=null)picker.cd(path);
            String current=picker.pwd();
            if(current==null||!current.startsWith("/")||current.length()>4096)throw new IOException("Invalid remote directory");
            for(int i=0;i<current.length();i++){char c=current.charAt(i);if(Character.isISOControl(c)||Character.getType(c)==Character.FORMAT||c==42||c==63||c==92)throw new IOException("Unsupported remote directory");}
            ArrayList<String> names=new ArrayList<>();final int[] scanned={0};final boolean[] exceeded={false};
            picker.ls(".",entry->{if(++scanned[0]>MAX_ENTRIES){exceeded[0]=true;return ChannelSftp.LsEntrySelector.BREAK;}String name=entry.getFilename();SftpATTRS attrs=entry.getAttrs();if(attrs.isDir()&&!attrs.isLink()&&validComponent(name)){boolean safe=true;for(int i=0;i<name.length();i++)if(Character.getType(name.charAt(i))==Character.FORMAT)safe=false;if(safe)names.add(name);}return ChannelSftp.LsEntrySelector.CONTINUE;});
            if(exceeded[0])throw new IOException("Directory entry limit exceeded");
            names.sort(String.CASE_INSENSITIVE_ORDER);return new DirectorySnapshot(current,names);
        }finally{if(picker!=null)picker.disconnect();}
    }
    FluxCodexTransport openCodexTransport(int timeout) throws Exception {
        if (channel != null) throw new IOException("Dedicated Codex connection required");
        return FluxCodexSsh.open(session, this::close, timeout);
    }
}
