package com.termux.app;
import org.json.*;
import java.io.*;
final class FluxCodexClient implements Closeable {
    interface Events { void receive(JSONObject notification) throws Exception; }
    private final FluxCodexTransport transport;
    private final Events events;
    private long sequence;
    private final java.util.concurrent.ScheduledExecutorService watchdog=java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r->{Thread t=new Thread(r,"flux-codex-watchdog");t.setDaemon(true);return t;});
    private final java.util.concurrent.atomic.AtomicBoolean timedOut=new java.util.concurrent.atomic.AtomicBoolean();
    private final class Deadline {
        private final java.util.concurrent.atomic.AtomicInteger state=new java.util.concurrent.atomic.AtomicInteger();
        private final java.util.concurrent.ScheduledFuture<?> timer;
        Deadline(long seconds){
            timer=watchdog.schedule(()->{
                if(!state.compareAndSet(0,2))return;
                timedOut.set(true);
                try{transport.close();}catch(IOException ignored){}
            },seconds,java.util.concurrent.TimeUnit.SECONDS);
        }
        void finish() throws IOException {
            state.compareAndSet(0,1);
            timer.cancel(false);
            if(state.get()==2)throw timeoutError();
        }
    }
    private Deadline deadline(long seconds){return new Deadline(seconds);}
    private IOException timeoutError(){return new java.net.SocketTimeoutException("Codex response timeout");}
    private long interruptRequest;
    private synchronized long nextId() throws IOException {if(sequence==Long.MAX_VALUE)throw new IOException("RPC sequence exhausted");return ++sequence;}
    interface ApprovalHandler { String decide(JSONObject request) throws Exception; }
    private ApprovalHandler approvalHandler;
    void setApprovalHandler(ApprovalHandler handler){approvalHandler=handler;}
    private boolean initialized;
    private boolean workspaceWrite;
    private String workspacePath;
    private volatile String threadId, activeTurn;
    private String lastCompleted;
    FluxCodexClient(FluxCodexTransport transport, Events events) { this.transport=transport; this.events=events; }
    static JSONObject object(Object... fields) throws JSONException {
        JSONObject result=new JSONObject();
        for(int i=0;i<fields.length;i+=2) result.put((String)fields[i],fields[i+1]);
        return result;
    }
    private void send(JSONObject message) throws Exception { transport.sendFrame(message.toString()); }
    private JSONObject read() throws Exception {
        String frame=transport.readFrame();
        if(frame==null) throw new EOFException("Codex disconnected");
        return new JSONObject(frame);
    }
    private void deny(JSONObject request) throws Exception {
        String method=request.getString("method"); Object id=request.get("id");
        if(FluxCodexApproval.supported(method)){
            boolean matched=FluxCodexApproval.valid(request,threadId,activeTurn);
            String decision="decline";
            if(matched&&approvalHandler!=null){String answer=approvalHandler.decide(request);if("cancel".equals(answer))decision="cancel";}
            send(FluxCodexApproval.response(request,decision));
            if(matched&&events!=null)events.receive(object("method","flux/approvalDenied","params",object("threadId",threadId,"turnId",activeTurn,"kind",method,"decision",decision)));
        }
        else send(object("id",id,"error",object("code",-32601,"message","Request not supported")));
    }
    private boolean startingTurn;
    private final java.util.ArrayList<JSONObject> earlyEvents=new java.util.ArrayList<>();
    private long earlyEventSize;
    private void notification(JSONObject event) throws Exception {
        JSONObject params=event.optJSONObject("params");if(params==null)return;
        if(params.has("threadId")&&(threadId==null||!threadId.equals(params.optString("threadId"))))return;
        String method=event.optString("method");
        JSONObject turn=params.optJSONObject("turn");
        String eventTurn=method.startsWith("turn/")&&turn!=null?turn.optString("id"):params.optString("turnId");
        if(startingTurn){if(eventTurn.isEmpty()||!threadId.equals(params.optString("threadId")))return;earlyEventSize+=event.toString().length();if(earlyEvents.size()>=2048||earlyEventSize>8388608)throw new IOException("Early event buffer exceeded");earlyEvents.add(event);return;}
        String expected=activeTurn;if(expected==null)return;
        if(!expected.equals(eventTurn)||!threadId.equals(params.optString("threadId")))return;
        if("turn/completed".equals(method)){if(turn==null)return;String status=turn.optString("status");if(!"completed".equals(status)&&!"failed".equals(status)&&!"interrupted".equals(status))return;lastCompleted=expected;activeTurn=null;}
        if(events!=null)events.receive(event);
    }
    static final class RpcException extends IOException {RpcException(String method){super("Codex RPC rejected: "+method);}}
    private JSONObject request(String method,JSONObject params) throws Exception {
        Deadline timer=deadline(60);
        try{return requestInternal(method,params);}catch(Exception e){if(timedOut.get())throw timeoutError();throw e;}finally{timer.finish();}
    }
    private JSONObject requestInternal(String method,JSONObject params) throws Exception {
        long id=nextId(); send(object("id",id,"method",method,"params",params));
        for(int frames=0;frames<100000;frames++){
            JSONObject m=read();
            if(m.has("method")){if(m.has("id"))deny(m);else notification(m);continue;}
            if(consumeInterrupt(m))continue;
            Object reply=m.opt("id");
            if(!(reply instanceof Number)||((Number)reply).longValue()!=id)throw new IOException("Unexpected RPC response");
            if(m.has("error")){if(!(m.opt("error") instanceof JSONObject))throw new IOException("Invalid RPC error response");throw new RpcException(method);}
            return m.getJSONObject("result");
        }
        throw new IOException("RPC notification limit exceeded");
    }
    void initialize() throws Exception {
        if(initialized)throw new IOException("Already initialized");
        request("initialize",object("clientInfo",object("name","fluxshell","title","FluxShell","version","0.1.0-alpha.4.4.7")));
        send(object("method","initialized")); initialized=true;
    }
    private void requireIdle() throws IOException {
        if(!initialized||activeTurn!=null||hasPendingInterrupt())throw new IOException("Codex connection is not idle");
    }
    JSONObject readRateLimits() throws Exception {
        requireIdle();return request("account/rateLimits/read",object("excludeResetCreditDetails",true));
    }
    JSONObject listModels(String cursor) throws Exception {
        requireIdle();JSONObject params=object("includeHidden",false,"limit",50);if(cursor!=null){if(cursor.length()>8192)throw new IOException("Invalid model cursor");params.put("cursor",cursor);}return request("model/list",params);
    }
    String startReadOnlyThread(String cwd) throws Exception {return startThread(cwd,false);}
    String startThread(String cwd,boolean write) throws Exception {
        if(!initialized||threadId!=null||cwd==null||!cwd.startsWith("/")||cwd.length()>4096)throw new IOException("Invalid project directory or state");
        for(int i=0;i<cwd.length();i++)if(Character.isISOControl(cwd.charAt(i)))throw new IOException("Invalid project directory");
        if(write&&!FluxCodexPolicy.validWorkspace(cwd))throw new IOException("Invalid workspace");
        JSONObject params=object("cwd",cwd,"sandbox",write?"workspace-write":"read-only","approvalPolicy","on-request","approvalsReviewer","user","ephemeral",true);
        if(write)params.put("config",object("sandbox_workspace_write.writable_roots",new JSONArray().put(cwd),"sandbox_workspace_write.network_access",false,"sandbox_workspace_write.exclude_slash_tmp",true,"sandbox_workspace_write.exclude_tmpdir_env_var",true));
        JSONObject result=request("thread/start",params);
        JSONObject sandbox=result.optJSONObject("sandbox");
        if(!FluxCodexPolicy.verify(sandbox,cwd,write)||(write&&!cwd.equals(result.optString("cwd")))||!"on-request".equals(result.optString("approvalPolicy"))||!"user".equals(result.optString("approvalsReviewer"))){close();throw new IOException("Unsafe server policy");}
        threadId=result.getJSONObject("thread").getString("id");if(threadId.trim().isEmpty()||threadId.length()>1024){close();throw new IOException("Invalid thread identifier");}workspaceWrite=write;workspacePath=cwd;return threadId;
    }
    java.util.List<FluxCodexAccount.Model> loadModels() throws Exception {
        requireIdle();java.util.LinkedHashMap<String,FluxCodexAccount.Model> models=new java.util.LinkedHashMap<>();java.util.Set<String> cursors=new java.util.HashSet<>();String cursor=null;
        for(int page=0;page<10;page++){
            JSONObject response=listModels(cursor);
            for(FluxCodexAccount.Model model:FluxCodexAccount.models(response)){if(!models.containsKey(model.id)&&models.size()>=500)throw new IOException("Model catalog limit exceeded");models.putIfAbsent(model.id,model);}
            if(response.isNull("nextCursor"))return new java.util.ArrayList<>(models.values());
            cursor=response.getString("nextCursor");if(cursor.isEmpty())return new java.util.ArrayList<>(models.values());
            if(cursor.length()>8192||!cursors.add(cursor))throw new IOException("Invalid model pagination");
        }
        throw new IOException("Model pagination limit exceeded");
    }
    String startTurn(String prompt) throws Exception {return startTurn(prompt,null,null);}
    String startTurn(String prompt,FluxCodexAccount.Model model,String effort) throws Exception {
        if(threadId==null||activeTurn!=null||prompt==null||prompt.trim().isEmpty()||prompt.length()>65536)throw new IOException("Invalid task or state");
        JSONObject params=object("threadId",threadId,"input",new JSONArray().put(object("type","text","text",prompt)),"approvalPolicy","on-request","approvalsReviewer","user","sandboxPolicy",FluxCodexPolicy.sandbox(workspacePath,workspaceWrite));
        if(model!=null){if(model.id.isEmpty()||!model.id.equals(FluxCodexAccount.safe(model.id,256)))throw new IOException("Invalid model");params.put("model",model.id);}
        if(effort!=null){if(model==null||!model.efforts.contains(effort))throw new IOException("Unsupported reasoning effort");params.put("effort",effort);}
        JSONObject r;earlyEvents.clear();earlyEventSize=0;startingTurn=true;
        try{r=request("turn/start",params);}catch(Exception e){earlyEvents.clear();earlyEventSize=0;throw e;}finally{startingTurn=false;}
        String id=r.getJSONObject("turn").getString("id");if(id.trim().isEmpty()||id.length()>1024){close();throw new IOException("Invalid turn identifier");} if(id.equals(lastCompleted)){close();throw new IOException("Reused turn identifier");}activeTurn=id;
        try{for(JSONObject event:earlyEvents)notification(event);}finally{earlyEvents.clear();earlyEventSize=0;}
        JSONObject turn=r.getJSONObject("turn");String status=turn.optString("status");if(activeTurn!=null&&("completed".equals(status)||"failed".equals(status)||"interrupted".equals(status))){notification(object("method","turn/completed","params",object("threadId",threadId,"turn",turn)));}return id;
    }
    void resetThread() throws Exception {
        requireIdle();
        if(threadId==null)return;
        JSONObject result=request("thread/unsubscribe",object("threadId",threadId));
        String status=result.optString("status");
        if(!"unsubscribed".equals(status)&&!"notLoaded".equals(status)&&!"notSubscribed".equals(status))throw new IOException("Thread unsubscribe not confirmed");
        threadId=null;workspacePath=null;workspaceWrite=false;lastCompleted=null;earlyEvents.clear();earlyEventSize=0;
    }
    boolean hasThread(){return threadId!=null;}
    boolean isTurnActive(){return activeTurn!=null;}
    String activeTurnId(){return activeTurn;}
    synchronized boolean interruptTurn() throws Exception {return interruptTurn(activeTurn);}
    synchronized boolean interruptTurn(String expectedTurn) throws Exception {
        String turn=activeTurn;
        if(turn==null||!turn.equals(expectedTurn)||interruptRequest!=0)return false;
        long id=nextId();interruptRequest=id;
        try{send(object("id",id,"method","turn/interrupt","params",object("threadId",threadId,"turnId",turn)));return true;}catch(Exception e){interruptRequest=0;throw e;}
    }
    private synchronized boolean consumeInterrupt(JSONObject message) throws IOException {
        Object id=message.opt("id");
        if(interruptRequest==0||!(id instanceof Number)||((Number)id).longValue()!=interruptRequest)return false;
        interruptRequest=0;
        if(message.has("error")||!(message.opt("result") instanceof JSONObject))throw new IOException("Codex interrupt rejected");
        return true;
    }
    synchronized boolean hasPendingInterrupt(){return interruptRequest!=0;}
    JSONObject nextEvent() throws Exception {
        Deadline timer=deadline(180);
        try{return nextEventInternal();}catch(Exception e){if(timedOut.get())throw timeoutError();throw e;}finally{timer.finish();}
    }
    private JSONObject nextEventInternal() throws Exception {
        while(true){JSONObject m=read();if(!m.has("method")){if(consumeInterrupt(m))return object("method","flux/interruptAcknowledged");throw new IOException("Unexpected response");}if(m.has("id")){deny(m);continue;}notification(m);return m;}
    }
    @Override public void close() throws IOException { watchdog.shutdownNow();transport.close(); }
}
