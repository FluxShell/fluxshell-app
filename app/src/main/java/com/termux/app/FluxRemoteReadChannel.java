package com.termux.app;
import com.jcraft.jsch.ChannelExec;
import com.jcraft.jsch.Session;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
final class FluxRemoteReadChannel {
 static final int MAX_OUTPUT=1048576;
 enum Request {
  CPU("LC_ALL=C head -n 1 /proc/stat"),MEMORY("LC_ALL=C cat /proc/meminfo"),DISK("LC_ALL=C df -Pk /"),UPTIME("LC_ALL=C cat /proc/uptime"),
  DOCKER("LC_ALL=C docker ps -a --no-trunc --format \"{{.ID}}|{{.Names}}|{{.Image}}|{{.Status}}\""),
  PODMAN("LC_ALL=C podman ps -a --no-trunc --format \"{{.ID}}|{{.Names}}|{{.Image}}|{{.Status}}\""),
  TMUX("LC_ALL=C tmux list-panes -a -F \"#{session_id}|#{window_id}|#{pane_id}|#{window_active}|#{pane_active}|#{pane_dead}\""),
  TMUX_SESSION_NAMES("LC_ALL=C tmux list-sessions -F \"#{session_id}|#{session_name}\""),
  TMUX_WINDOW_NAMES("LC_ALL=C tmux list-windows -a -F \"#{window_id}|#{window_name}\"");
  final String command;Request(String command){this.command=command;}
 }
 enum ContainerEngine {DOCKER("docker"),PODMAN("podman");final String executable;ContainerEngine(String name){executable=name;}}
 enum ContainerAction {START("start"),STOP("stop"),RESTART("restart"),LOGS("logs --tail 200");final String operation;ContainerAction(String value){operation=value;}}
 static String containerCommand(ContainerEngine engine,ContainerAction action,String id){if(engine==null||action==null||!FluxContainerInventory.validId(id))throw new IllegalArgumentException("Invalid container request");return "LC_ALL=C "+engine.executable+" "+action.operation+" "+id;}
 static Result executeContainer(Session session,ContainerEngine engine,ContainerAction action,String id,int timeoutMs)throws Exception{return executeCommand(session,containerCommand(engine,action,id),timeoutMs);}
 enum FailureKind {COMMAND_MISSING,PERMISSION,DAEMON,NO_TMUX_SERVER,TIMEOUT,DISCONNECTED,OUTPUT_LIMIT,FORMAT,OTHER}
 static FailureKind classifyExit(int code,String stderr){String text=stderr.toLowerCase(java.util.Locale.ROOT);if(code==127)return FailureKind.COMMAND_MISSING;if(code==126||text.contains("permission denied")||text.contains("access denied")||text.contains("operation not permitted"))return FailureKind.PERMISSION;if(text.contains("cannot connect to the docker daemon")||text.contains("is the docker daemon running"))return FailureKind.DAEMON;if(text.contains("no server running")||text.trim().equals("no sessions")||(code==1&&text.contains("error connecting to ")&&text.contains("(no such file or directory)"))||(code==1&&text.contains("failed to connect to server: no such file or directory")))return FailureKind.NO_TMUX_SERVER;return FailureKind.OTHER;}
 static final class RemoteFailure extends IOException{final FailureKind kind;RemoteFailure(FailureKind kind){super("Remote request failed: "+kind.name());this.kind=kind;}}
 static FailureKind failureKind(Exception e){if(e instanceof RemoteFailure)return ((RemoteFailure)e).kind;if(e instanceof java.net.SocketTimeoutException)return FailureKind.TIMEOUT;if(e instanceof IllegalArgumentException)return FailureKind.FORMAT;String message=e.getMessage();if("SSH connection unavailable".equals(message)||"SSH disconnected".equals(message))return FailureKind.DISCONNECTED;if("Remote response limit exceeded".equals(message))return FailureKind.OUTPUT_LIMIT;return FailureKind.OTHER;}
 static Result executeTmux(Session session,FluxTmuxActions.Action action,String id,String name)throws Exception{return executeCommand(session,FluxTmuxActions.command(action,id,name),15000);}
 static final class Result {final String output,stderr;final long durationMillis;Result(String output,String stderr,long durationMillis){this.output=output;this.stderr=stderr;this.durationMillis=durationMillis;}}
 static int readChunk(InputStream in,ByteArrayOutputStream out,byte[] buffer,int remaining)throws IOException{
  int available=in.available();if(available<=0)return 0;if(remaining<=0)throw new IOException("Remote response limit exceeded");
  int count=in.read(buffer,0,Math.min(buffer.length,Math.min(available,remaining)));if(count<=0)return 0;out.write(buffer,0,count);return count;
 }
 static Result execute(Session session,Request request,int timeoutMs)throws Exception{
  if(request==null)throw new IllegalArgumentException("Invalid remote request");return executeCommand(session,request.command,timeoutMs);
 }
 private static Result executeCommand(Session session,String command,int timeoutMs)throws Exception{
  if(timeoutMs<1000||timeoutMs>30000)throw new IllegalArgumentException("Invalid timeout");
  if(session==null||!session.isConnected())throw new IOException("SSH connection unavailable");
  long start=System.nanoTime(),deadline=start+TimeUnit.MILLISECONDS.toNanos(timeoutMs);ChannelExec channel=(ChannelExec)session.openChannel("exec");
  try{
   channel.setPty(false);channel.setInputStream(null);channel.setCommand(command);
   InputStream stdout=channel.getInputStream(),stderr=channel.getExtInputStream();
   ByteArrayOutputStream output=new ByteArrayOutputStream(),errors=new ByteArrayOutputStream();byte[] buffer=new byte[8192];
   channel.connect(Math.min(timeoutMs,10000));
   while(true){
    if(Thread.currentThread().isInterrupted())throw new InterruptedIOException("Remote request cancelled");
    if(System.nanoTime()-deadline>=0)throw new java.net.SocketTimeoutException("Remote request timeout");
    if(!session.isConnected())throw new IOException("SSH disconnected");
    int n=readChunk(stdout,output,buffer,MAX_OUTPUT-output.size()-errors.size());
    n+=readChunk(stderr,errors,buffer,MAX_OUTPUT-output.size()-errors.size());
    if(channel.isClosed()&&stdout.available()==0&&stderr.available()==0)break;
    if(n==0)Thread.sleep(15);
   }
   int code=channel.getExitStatus();if(code!=0)throw new RemoteFailure(classifyExit(code,new String(errors.toByteArray(),StandardCharsets.UTF_8)));
   return new Result(new String(output.toByteArray(),StandardCharsets.UTF_8),new String(errors.toByteArray(),StandardCharsets.UTF_8),TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start));
  }finally{channel.disconnect();}
 }
 private FluxRemoteReadChannel(){}
}
