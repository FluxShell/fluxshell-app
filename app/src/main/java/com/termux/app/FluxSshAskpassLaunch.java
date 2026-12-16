package com.termux.app;

import android.content.Context;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import org.json.JSONObject;

public final class FluxSshAskpassLaunch {
    private static final java.util.Map<com.termux.terminal.TerminalSession,Prepared> ACTIVE=new java.util.WeakHashMap<>();
    static synchronized void bind(com.termux.terminal.TerminalSession session,Prepared prepared){if(session==null){prepared.close();return;}Prepared old=ACTIVE.put(session,prepared);if(old!=null)old.close();}
    public static synchronized void release(com.termux.terminal.TerminalSession session){Prepared old=ACTIVE.remove(session);if(old!=null)old.close();}
    private FluxSshAskpassLaunch(){}
    static String passwordPrompt(String user,String host){return user+"@"+host+"\u0027s password: ";}
    static String keyPrompt(String path){if(path.length()>100)throw new IllegalArgumentException("Unsupported key path length");return "Enter passphrase for key \u0027"+path+"\u0027: ";}
    static final class Prepared {
        final File executable;
        final String[] arguments;
        final FluxSshAskpass.Lease target,jump;
        Prepared(File executable,String[] arguments,FluxSshAskpass.Lease target,FluxSshAskpass.Lease jump){this.executable=executable;this.arguments=arguments;this.target=target;this.jump=jump;}
        void close(){if(target!=null)target.close();if(jump!=null)jump.close();}
    }
    static String shellQuote(String value){
        if(value==null||value.indexOf(39)>=0||value.indexOf(37)>=0||value.indexOf(0)>=0||value.indexOf(10)>=0||value.indexOf(13)>=0)throw new IllegalArgumentException("Invalid proxy argument");
        String q=String.valueOf((char)39);return q+value+q;
    }
    static String shellCommand(List<String> values){StringBuilder command=new StringBuilder();for(String value:values){if(command.length()>0)command.append(" ");command.append(shellQuote(value));}return command.toString();}
    static void environment(List<String> args,File helper,FluxSshAskpass.Lease lease){
        args.addAll(Arrays.asList("-u","SSH_ASKPASS_PROMPT","-u","SSH_ASKPASS","-u","SSH_ASKPASS_REQUIRE","-u","FLUX_ASKPASS_SOCKET"));
        if(lease!=null)args.addAll(Arrays.asList("SSH_ASKPASS="+helper.getAbsolutePath(),"SSH_ASKPASS_REQUIRE=force","FLUX_ASKPASS_SOCKET="+lease.socketName));
    }
    static void options(List<String> args,File key,FluxSshAskpass.Lease lease,int keepalive,int timeout,String mode,File agent,boolean strict){
        args.addAll(Arrays.asList("-F","/dev/null","-a","-o","ForwardAgent=no","-o","StrictHostKeyChecking="+(strict?"yes":"ask"),"-o","PermitLocalCommand=no","-o","IdentityAgent="+(agent==null?"none":agent.getAbsolutePath()),"-o","ControlMaster=no","-o","ControlPath=none","-o","BatchMode=no","-o","ServerAliveInterval="+keepalive,"-o","ServerAliveCountMax=3","-o","ConnectTimeout="+timeout,"-o","ConnectionAttempts=1"));
        if(key!=null)args.addAll(Arrays.asList("-o","IdentitiesOnly=yes","-i",key.getAbsolutePath()));
        if(lease==null&&mode!=null){
            if(FluxSshAuthMode.PASSWORD.equals(mode))args.addAll(Arrays.asList("-o","PreferredAuthentications=password,keyboard-interactive","-o","PubkeyAuthentication=no"));
            else if(FluxSshAuthMode.KEY.equals(mode))args.addAll(Arrays.asList("-o","PreferredAuthentications=publickey,keyboard-interactive","-o","PasswordAuthentication=no"));
            else if(FluxSshAuthMode.AGENT.equals(mode)){args.addAll(Arrays.asList("-o","PreferredAuthentications=publickey","-o","PasswordAuthentication=no","-o","KbdInteractiveAuthentication=no"));if(key==null)args.addAll(Arrays.asList("-o","IdentityFile=none"));}
        }
        if(lease!=null){args.addAll(Arrays.asList("-o","KbdInteractiveAuthentication=no","-o","NumberOfPasswordPrompts=1"));if(key==null)args.addAll(Arrays.asList("-o","PreferredAuthentications=password","-o","PubkeyAuthentication=no"));else args.addAll(Arrays.asList("-o","PreferredAuthentications=publickey","-o","PasswordAuthentication=no"));}
    }
    static FluxSshAskpass.Lease lease(Context context,JSONObject p,String role,String user,String host,File key)throws Exception{return lease(context,p,role,user,host,key,false);}
    static FluxSshAskpass.Lease lease(Context context,JSONObject p,String role,String user,String host,File key,boolean persistent)throws Exception{
        if(!FluxSshProfileCredentials.eligible(p,role))return null;
        byte[] probe=FluxSshProfileCredentials.readCurrent(context,p.toString(),role);
        if(probe==null)return null;
        Arrays.fill(probe,(byte)0);
        String prompt=key==null?passwordPrompt(user,host):keyPrompt(key.getAbsolutePath());return persistent?FluxSshAskpass.openPersistent(context,p.toString(),role,prompt):FluxSshAskpass.open(context,p.toString(),role,prompt);
    }
    static Prepared prepare(Context context,JSONObject p,File ssh,File key,File jumpKey,String alias,int keepalive,int timeout)throws Exception{return prepare(context,p,ssh,key,jumpKey,alias,keepalive,timeout,true);}
    static Prepared prepare(Context context,JSONObject p,File ssh,File key,File jumpKey,String alias,int keepalive,int timeout,boolean allowSaved)throws Exception{return prepareClient(context,p,ssh,key,jumpKey,alias,keepalive,timeout,false,allowSaved);}
    static Prepared prepareSftp(Context context,JSONObject p,File ssh,File key,File jumpKey,String alias,int keepalive,int timeout)throws Exception{return prepareSftp(context,p,ssh,key,jumpKey,alias,keepalive,timeout,true);}
    static Prepared prepareSftp(Context context,JSONObject p,File ssh,File key,File jumpKey,String alias,int keepalive,int timeout,boolean allowSaved)throws Exception{return prepareClient(context,p,ssh,key,jumpKey,alias,keepalive,timeout,true,allowSaved);}
    private static Prepared prepareClient(Context context,JSONObject p,File ssh,File key,File jumpKey,String alias,int keepalive,int timeout,boolean console,boolean allowSaved)throws Exception{
        if(!console&&p.optBoolean("persistent"))return null;
        boolean explicit=FluxSshAuthMode.explicit(p),throughJump=p.optBoolean("jump_enabled");
        if(!explicit&&p.optBoolean("use_agent"))return null;
        String tm=FluxSshAuthMode.forRole(p,"target"),jm=FluxSshAuthMode.forRole(p,"jump");
        String user=p.optString("user"),host=p.optString("host").toLowerCase(Locale.ROOT);int port=p.optInt("port",22);
        String ju=p.optString("jump_user"),jh=p.optString("jump_host").toLowerCase(Locale.ROOT);int jp=p.optInt("jump_port",22);
        if(throughJump&&(alias==null||!alias.matches("flux-jump-[A-Za-z0-9_-]{43}")))throw new IOException("Invalid host alias");
        File agent=new File(context.getFilesDir(),"home/.ssh/fluxshell-agent/agent.sock");
        File targetAgent=FluxSshAuthMode.AGENT.equals(tm)?agent:null,jumpAgent=throughJump&&FluxSshAuthMode.AGENT.equals(jm)?agent:null;
        if((targetAgent!=null||jumpAgent!=null)&&!FluxSftpBrowser.agentAvailable(agent))throw new IOException("SSH agent unavailable");
        File helper=new File(context.getApplicationInfo().nativeLibraryDir,"libflux-askpass.so"),env=new File(ssh.getParentFile(),"env");
        FluxSshAskpass.Lease target=null,jump=null;
        try{
            if(allowSaved){target=lease(context,p,"target",user,throughJump?alias:host,key);if(throughJump)jump=lease(context,p,"jump",ju,jh,jumpKey);}
            if(!explicit&&target==null&&jump==null)return null;
            File client=console?new File(ssh.getParentFile(),"sftp"):ssh;
            if(!client.canExecute()||!ssh.canExecute()||!env.canExecute()||((target!=null||jump!=null)&&!helper.canExecute()))throw new IOException("Authentication helper unavailable");
            ArrayList<String> args=new ArrayList<>();environment(args,helper,target);args.add(client.getAbsolutePath());options(args,key,target,keepalive,timeout,explicit?tm:null,targetAgent,throughJump||target!=null||jump!=null);
            if(console){args.remove("-a");args.addAll(Arrays.asList("-S",ssh.getAbsolutePath()));}else args.add("-t");
            if(throughJump){ArrayList<String> proxy=new ArrayList<>();proxy.add(env.getAbsolutePath());environment(proxy,helper,jump);proxy.add(ssh.getAbsolutePath());options(proxy,jumpKey,jump,keepalive,timeout,explicit?jm:null,jumpAgent,true);proxy.addAll(Arrays.asList("-p",String.valueOf(jp),"-l",ju,"-W",host+":"+port,jh));args.addAll(Arrays.asList("-o","HostKeyAlias="+alias,"-o","ProxyCommand="+shellCommand(proxy)));}
            args.addAll(Arrays.asList(console?"-P":"-p",String.valueOf(port),user+"@"+host));return new Prepared(env,args.toArray(new String[0]),target,jump);
        }catch(Exception e){if(target!=null)target.close();if(jump!=null)jump.close();throw e;}
    }
    static Prepared preparePersistent(Context context,JSONObject p,File wrapper,String[] original,File key,File jumpKey,String alias)throws Exception{
        if(!p.optBoolean("persistent"))return null;
        boolean throughJump=p.optBoolean("jump_enabled");
        if(throughJump&&(alias==null||!alias.matches("flux-jump-[A-Za-z0-9_-]{43}")))throw new IOException("Invalid host alias");
        FluxSshAskpass.Lease target=null,jump=null;
        try{
            target=lease(context,p,"target",p.optString("user"),throughJump?alias:p.optString("host").toLowerCase(Locale.ROOT),key,true);
            if(throughJump)jump=lease(context,p,"jump",p.optString("jump_user"),p.optString("jump_host").toLowerCase(Locale.ROOT),jumpKey,true);
            if(target==null&&jump==null)return null;
            if(wrapper.length()>32768||!wrapper.canExecute())throw new IOException("Native wrapper unavailable");
            boolean supported=false;try(java.io.BufferedReader reader=new java.io.BufferedReader(new java.io.FileReader(wrapper))){String line;while((line=reader.readLine())!=null)if(line.contains("FLUX_NATIVE_ASKPASS_V1"))supported=true;}
            if(!supported)throw new IOException("Native authentication requires updated flux-ssh");
            File helper=new File(context.getApplicationInfo().nativeLibraryDir,"libflux-askpass.so"),env=new File(wrapper.getParentFile(),"env");
            if(!helper.canExecute()||!env.canExecute())throw new IOException("Authentication helper unavailable");
            ArrayList<String> args=new ArrayList<>();environment(args,helper,null);
            args.addAll(Arrays.asList("FLUX_NATIVE_HELPER="+helper.getAbsolutePath(),"FLUX_NATIVE_TARGET="+(target==null?"":target.socketName),"FLUX_NATIVE_JUMP="+(jump==null?"":jump.socketName),wrapper.getAbsolutePath()));
            args.addAll(Arrays.asList(original));return new Prepared(env,args.toArray(new String[0]),target,jump);
        }catch(Exception e){if(target!=null)target.close();if(jump!=null)jump.close();throw e;}
    }
}
