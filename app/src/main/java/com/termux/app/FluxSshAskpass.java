package com.termux.app;

import android.content.Context;
import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.os.SystemClock;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

final class FluxSshAskpass {
    private static final int MAX_SECRET=1022;
    private static final ScheduledThreadPoolExecutor TIMER=new ScheduledThreadPoolExecutor(1,r->{Thread t=new Thread(r,"FluxAskpassExpiry");t.setDaemon(true);return t;});
    static {TIMER.setRemoveOnCancelPolicy(true);}
    private FluxSshAskpass(){}
    static boolean validSecret(byte[] secret){
        if(secret==null||secret.length==0||secret.length>MAX_SECRET)return false;
        for(byte b:secret)if(b==0||b==10||b==13)return false;
        return true;
    }
    static Lease open(Context context,String profile,String role,String prompt)throws Exception{return open(context,profile,role,prompt,false);}
    static Lease openPersistent(Context context,String profile,String role,String prompt)throws Exception{return open(context,profile,role,prompt,true);}
    private static Lease open(Context context,String profile,String role,String prompt,boolean persistent)throws Exception{
        if(prompt==null||prompt.isEmpty()||prompt.getBytes(StandardCharsets.UTF_8).length>2048)throw new IOException("Invalid authentication request");
        byte[] probe=FluxSshProfileCredentials.readCurrent(context,profile,role);
        if(probe==null)return null;
        try{if(!validSecret(probe))throw new IOException("Unsupported authentication secret");}finally{Arrays.fill(probe,(byte)0);}
        return new Lease(context.getApplicationContext(),profile,role,prompt,persistent);
    }
    static final class Lease implements Closeable {
        final String socketName="fluxshell-askpass-"+UUID.randomUUID().toString().replace("-","");
        private final LocalServerSocket server;
        private final AtomicBoolean closed=new AtomicBoolean();
        private final FluxSshAskpassGate gate;
        private final long deadline;
        private final ScheduledFuture<?> expiry;
        private volatile LocalSocket peer;
        Lease(Context context,String profile,String role,String prompt,boolean persistent)throws IOException{
            gate=persistent?new FluxSshAskpassGate(32):null;
            long lifetime=persistent?TimeUnit.HOURS.toMillis(12):120000L;
            deadline=SystemClock.elapsedRealtime()+lifetime;
            server=new LocalServerSocket(socketName);
            byte[] expected=prompt.getBytes(StandardCharsets.UTF_8);
            expiry=TIMER.schedule(this::close,lifetime,TimeUnit.MILLISECONDS);
            Thread worker=new Thread(()->serve(context,profile,role,expected),"FluxAskpass");worker.setDaemon(true);worker.start();
        }
        private void serve(Context context,String profile,String role,byte[] expected){
            int rejected=0;
            try{
                while(rejected<8&&!closed.get()&&SystemClock.elapsedRealtime()<deadline){
                    try(LocalSocket client=server.accept()){
                        peer=client;
                        if(closed.get()||client.getPeerCredentials().getUid()!=android.os.Process.myUid()){rejected++;continue;}
                        client.setSoTimeout(2000);
                        DataInputStream in=new DataInputStream(client.getInputStream());
                        int n=in.readInt();if(n<=0||n>2048){rejected++;continue;}
                        byte[] request=new byte[n];in.readFully(request);
                        if(closed.get()||SystemClock.elapsedRealtime()>=deadline)return;
                        DataOutputStream out=new DataOutputStream(client.getOutputStream());
                        String command=new String(request,StandardCharsets.UTF_8);
                        if(gate!=null&&command.startsWith("--flux-")){
                            boolean stop=command.equals("--flux-close");
                            boolean accepted=stop||(command.equals("--flux-arm")&&gate.arm())||(command.equals("--flux-success")&&gate.success());
                            if(!accepted){rejected++;continue;}
                            out.writeInt(1);out.writeByte(75);out.flush();if(stop)return;continue;
                        }
                        if(!MessageDigest.isEqual(request,expected)){rejected++;continue;}
                        byte[] secret=FluxSshProfileCredentials.readCurrent(context,profile,role);
                        try{
                            if(!validSecret(secret)||closed.get()||SystemClock.elapsedRealtime()>=deadline)return;
                            if(gate!=null&&!gate.consume()){rejected++;continue;}
                            out.writeInt(secret.length);out.write(secret);out.flush();
                            if(gate==null)return;
                        }finally{if(secret!=null)Arrays.fill(secret,(byte)0);}
                    }catch(Exception ignored){rejected++;}finally{peer=null;}
                }
            }finally{close();}
        }
        public void close(){
            if(!closed.compareAndSet(false,true))return;
            expiry.cancel(false);
            if(gate!=null)gate.close();
            LocalSocket client=peer;if(client!=null)try{client.close();}catch(IOException ignored){}
            try{server.close();}catch(IOException ignored){}
        }
    }
}
