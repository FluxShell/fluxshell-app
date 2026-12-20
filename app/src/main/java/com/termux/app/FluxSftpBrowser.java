package com.termux.app;

import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.widget.*;
import androidx.appcompat.app.AlertDialog;
import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;

final class FluxSftpBrowser {
    static final int REQUEST_IMPORT=0x4654,REQUEST_EXPORT=0x4655;
    private int documentRequest=0;
    private File pendingExport;
    private TextView exportButton,mkdirButton;
    private final TermuxActivity activity;
    private final String name,host,user;
    private final int port,keepalive,timeout;
    private final File knownHosts,identity;
    private final String jumpHost,jumpUser,jumpAlias;
    private final int jumpPort;
    private final File jumpKey,agentSocket;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private FluxSftpClient client;
    private Dialog screen;
    private TextView status,path,up,refresh,counter,connectionRetry,workspaceButton;
    private FluxWorkspacePanel workspacePanel;
    private int workspaceTab=-1;
    FluxSftpBrowser withWorkspaceTab(int tab){if(tab< -1||tab>4)throw new IllegalArgumentException();workspaceTab=tab;return this;}
    private FluxCodeEditor codeEditor;
    private final android.os.Handler thumbnailHandler=new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable thumbnailTask=this::loadVisibleThumbnail;
    private final android.util.LruCache<FluxSftpClient.Entry,android.graphics.Bitmap> thumbnails=new android.util.LruCache<FluxSftpClient.Entry,android.graphics.Bitmap>(8*1024*1024){
        @Override protected int sizeOf(FluxSftpClient.Entry key,android.graphics.Bitmap bitmap){return bitmap.getByteCount();}
    };
    private final java.util.Set<FluxSftpClient.Entry> thumbnailAttempted=java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<FluxSftpClient.Entry,Boolean>());
    private FluxImageSpec.ThumbnailBudget thumbnailBudget=new FluxImageSpec.ThumbnailBudget();
    private java.util.concurrent.atomic.AtomicBoolean thumbnailCancel;
    private int thumbnailGeneration;
    private FluxImageViewer imageViewer;
    private FluxLargeEditor largeEditor;
    private ProgressBar progress;
    private TextView cancelTransfer,uploadButton;
    private java.util.concurrent.atomic.AtomicBoolean transferCancel;
    private EditText search;
    private TextView sortButton,hiddenButton;
    private int sortMode=0;
    private boolean showHidden=true;
    private ListView list;
    private BaseAdapter adapter;
    private final ArrayList<FluxSftpClient.Entry> entries=new ArrayList<>(),filtered=new ArrayList<>();
    private boolean closed=false,busy=false,ready=false;
    private final FluxDesignTokens.Palette palette=FluxDesignTokens.DARK;
    private final int bg=palette.background,surface=palette.surface,text=palette.text,muted=palette.muted,accent=palette.primary;

    FluxSftpBrowser(TermuxActivity a,String name,String host,String user,int port,int keepalive,int timeout,File known,File identity){
        this(a,name,host,user,port,keepalive,timeout,known,identity,null,null,0,null,null);
    }
    FluxSftpBrowser(TermuxActivity a,String name,String host,String user,int port,int keepalive,int timeout,File known,File identity,String jumpHost,String jumpUser,int jumpPort,File jumpKey,String jumpAlias){this(a,name,host,user,port,keepalive,timeout,known,identity,jumpHost,jumpUser,jumpPort,jumpKey,jumpAlias,null);}
    FluxSftpBrowser(TermuxActivity a,String name,String host,String user,int port,int keepalive,int timeout,File known,File identity,String jumpHost,String jumpUser,int jumpPort,File jumpKey,String jumpAlias,File agentSocket){
        this.agentSocket=agentSocket;this.jumpHost=jumpHost;this.jumpUser=jumpUser;this.jumpPort=jumpPort;this.jumpKey=jumpKey;this.jumpAlias=jumpAlias;
        activity=a;this.name=name;this.host=host;this.user=user;this.port=port;this.keepalive=keepalive;this.timeout=timeout;knownHosts=known;this.identity=identity;
    }

    private String tr(String ru,String en){return Locale.getDefault().getLanguage().equals("ru")?ru:en;}
    private int dp(int value){return Math.round(value*activity.getResources().getDisplayMetrics().density);}
    private GradientDrawable shape(int color){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(12));return d;}
    private TextView label(String value,int size,int color){TextView v=new TextView(activity);v.setText(value);v.setTextSize(size);v.setTextColor(color);return v;}
    private TextView button(String title,Runnable action){
        TextView v=label(title,14,accent);v.setGravity(android.view.Gravity.CENTER);v.setMinHeight(dp(48));v.setPadding(dp(8),0,dp(8),0);
        v.setBackground(FluxSftpUi.ripple(activity,surface));
        v.setFocusable(true);v.setOnClickListener(w->action.run());return v;
    }
    private boolean available(){return !activity.isFinishing()&&!activity.isDestroyed();}
    private String size(long bytes){
        if(bytes<1024)return bytes+" B";
        if(bytes<1048576)return String.format(Locale.getDefault(),"%.1f KB",bytes/1024.0);
        if(bytes<1073741824)return String.format(Locale.getDefault(),"%.1f MB",bytes/1048576.0);
        return String.format(Locale.getDefault(),"%.1f GB",bytes/1073741824.0);
    }

    private String credentialProfile;
    private String historyScope(){try{return credentialProfile==null?null:FluxCodexHistoryIdentity.scope(new org.json.JSONObject(credentialProfile));}catch(Exception e){return null;}}
    private Runnable manualAuthentication;
    FluxSftpBrowser withManualAuthentication(Runnable action){manualAuthentication=action;return this;}
    static boolean agentAvailable(File socket){
        if(socket==null)return false;
        try{return android.system.OsConstants.S_ISSOCK(android.system.Os.stat(socket.getAbsolutePath()).st_mode);}catch(Exception e){return false;}
    }
    private boolean usesAgent(){return agentSocket!=null||(jumpHost!=null&&jumpAgentSocket()!=null);}
    private void manualAfterFailure(){
        if(usesAgent()&&manualAuthentication!=null){Runnable action=manualAuthentication;close();if(available())action.run();}
        else authenticate();
    }
    private final FluxSftpReconnectPolicy reconnectPolicy=new FluxSftpReconnectPolicy();
    FluxSftpBrowser withCredentialProfile(String profile){credentialProfile=profile;return this;}
    private byte[] authenticationSecret(EditText input,boolean useSaved,String role)throws Exception{
        if(input.length()==0){
            byte[] saved=useSaved?FluxSshProfileCredentials.readCurrent(activity,credentialProfile,role):null;
            return saved==null?new byte[0]:saved;
        }
        ByteBuffer encoded=StandardCharsets.UTF_8.newEncoder().encode(CharBuffer.wrap(input.getText()));
        try{byte[] result=new byte[encoded.remaining()];encoded.get(result);return result;}
        finally{if(encoded.hasArray())Arrays.fill(encoded.array(),(byte)0);}
    }

    boolean trySavedAuthentication(){
        if(closed||busy||!available()||credentialProfile==null)return false;
        if(agentSocket!=null&&!agentAvailable(agentSocket))return false;
        if(jumpHost!=null&&jumpAgentSocket()!=null&&!agentAvailable(jumpAgentSocket()))return false;
        byte[] secret=null,jumpSecret=null;
        boolean prepared=false;
        try{
            if(agentSocket==null&&FluxSshProfileCredentials.matchesSelected(credentialProfile,"target",identity))secret=FluxSshProfileCredentials.readCurrent(activity,credentialProfile,"target");
            if(jumpHost!=null&&jumpAgentSocket()==null&&FluxSshProfileCredentials.matchesSelected(credentialProfile,"jump",jumpKey))jumpSecret=FluxSshProfileCredentials.readCurrent(activity,credentialProfile,"jump");
            if(secret==null)secret=new byte[0];
            if(jumpSecret==null)jumpSecret=new byte[0];
            if(FluxSftpReconnectPolicy.requiresPrompt(agentSocket!=null,secret.length>0))return false;
            if(jumpHost!=null&&FluxSftpReconnectPolicy.requiresPrompt(jumpAgentSocket()!=null,jumpSecret.length>0))return false;
            prepared=true;
        }catch(Exception e){return false;}
        finally{if(!prepared){if(secret!=null)Arrays.fill(secret,(byte)0);if(jumpSecret!=null)Arrays.fill(jumpSecret,(byte)0);}}
        reconnectPolicy.automatic();
        if(workspaceTab>=0)openStandaloneWorkspace(secret,jumpSecret);else if(status==null)show(secret,jumpSecret);else connectWithSecrets(secret,jumpSecret);
        return true;
    }

    private void retryConnection(){
        if(closed||busy)return;
        if(client!=null){load(()->{});return;}
        if(reconnectPolicy.consume()&&trySavedAuthentication())return;
        manualAfterFailure();
    }

    private LinearLayout authenticationCard(LinearLayout parent,String heading,String endpoint,File key,File agent){
        LinearLayout card=FluxSftpUi.card(activity,parent);LinearLayout header=new LinearLayout(activity);header.setGravity(android.view.Gravity.CENTER_VERTICAL);
        ImageView icon=FluxSftpUi.image(activity,com.termux.R.drawable.ic_flux_ui_server,accent);icon.setBackground(FluxSftpUi.shape(activity,0xFF20352F,12));icon.setPadding(dp(10),dp(10),dp(10),dp(10));header.addView(icon,new LinearLayout.LayoutParams(dp(44),dp(44)));
        LinearLayout info=new LinearLayout(activity);info.setOrientation(android.widget.LinearLayout.VERTICAL);info.setPadding(dp(12),0,0,0);TextView title=label(heading,15,text);title.setTypeface(null,android.graphics.Typeface.BOLD);info.addView(title);TextView address=label(endpoint,12,muted);address.setMaxLines(2);address.setEllipsize(android.text.TextUtils.TruncateAt.END);info.addView(address);header.addView(info,new LinearLayout.LayoutParams(0,-2,1));card.addView(header);
        String method=agent!=null?tr("SSH-агент","SSH agent"):key!=null?tr("SSH-ключ","SSH key"):tr("Пароль","Password");TextView mode=label(method,12,accent);mode.setGravity(android.view.Gravity.CENTER_VERTICAL);FluxSftpUi.actionIcon(activity,mode,com.termux.R.drawable.ic_flux_sftp_shield,accent,false);mode.setPadding(0,dp(8),0,dp(8));card.addView(mode);return card;
    }
    void authenticate(){
        if(closed||busy)return;
        if(!available()){close();return;}
        reconnectPolicy.manual();
        LinearLayout form=new LinearLayout(activity);FluxSftpUi.form(activity,form);
        LinearLayout targetCard=authenticationCard(form,name,user+"@"+host+":"+port,identity,agentSocket);
        EditText password=new EditText(activity);password.setSingleLine(true);password.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        password.setHint(identity==null?tr("Пароль сервера","Server password"):tr("Парольная фраза ключа","Key passphrase"));password.setSaveEnabled(false);if(android.os.Build.VERSION.SDK_INT>=26)password.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        LinearLayout passwordCard=FluxSftpUi.password(activity,password);passwordCard.removeViewAt(0);passwordCard.setPadding(0,0,0,0);targetCard.addView(passwordCard);
        if(agentSocket!=null){passwordCard.setVisibility(View.GONE);targetCard.addView(label(tr("Используются ключи SSH-агента","Uses SSH agent identities"),12,muted));}
        else if(identity!=null){TextView keyName=label(identity.getName(),12,muted);keyName.setPadding(0,dp(6),0,0);targetCard.addView(keyName);}
        EditText jumpPassword=new EditText(activity);jumpPassword.setSingleLine(true);jumpPassword.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);jumpPassword.setSaveEnabled(false);if(android.os.Build.VERSION.SDK_INT>=26)jumpPassword.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        if(jumpHost!=null){
            LinearLayout jumpCard=authenticationCard(form,"ProxyJump",jumpUser+"@"+jumpHost+":"+jumpPort,jumpKey,jumpAgentSocket());
            jumpPassword.setHint(jumpKey==null?tr("Пароль посредника","Jump password"):tr("Парольная фраза ключа","Key passphrase"));
            LinearLayout input=FluxSftpUi.password(activity,jumpPassword);input.removeViewAt(0);input.setPadding(0,0,0,0);jumpCard.addView(input);
            if(jumpAgentSocket()!=null){input.setVisibility(View.GONE);jumpCard.addView(label(tr("Используются ключи SSH-агента","Uses SSH agent identities"),12,muted));}
            else if(jumpKey!=null){TextView keyName=label(jumpKey.getName(),12,muted);keyName.setPadding(0,dp(6),0,0);jumpCard.addView(keyName);}
        }
        LinearLayout security=FluxSftpUi.card(activity,form);security.setBackground(FluxSftpUi.shape(activity,0xFF152A25,12));TextView secureTitle=label(tr("Защищённое подключение","Secure connection"),13,accent);FluxSftpUi.actionIcon(activity,secureTitle,com.termux.R.drawable.ic_flux_sftp_shield,accent,false);security.addView(secureTitle);TextView note=label(tr("Пустое поле использует сохранённый пароль, если он доступен. Введённые пароли не сохраняются автоматически. Проверка ключей сервера обязательна.","An empty field uses saved credentials when available. Entered passwords are not saved automatically. Host key verification is required."),12,muted);note.setPadding(0,dp(8),0,0);security.addView(note);
        AlertDialog auth=new FluxSftpUi.StyledBuilder(activity).setTitle(workspaceTab<0?tr("Авторизация SFTP","SFTP authentication"):tr("Авторизация SSH","SSH authentication")).setView(FluxSftpUi.scroll(activity,form)).setPositiveButton(tr("Подключиться","Connect"),null).setNegativeButton(tr("Отмена","Cancel"),null).create();
        final boolean[] submitted={false};

        auth.setOnDismissListener(d->{jumpPassword.getText().clear();password.getText().clear();if(!submitted[0]&&status==null)close();});
        auth.show();
        FluxSftpUi.style(activity,auth);auth.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            byte[] secret=null,jumpSecret=null;
            EditText failed=password;
            try{
                secret=authenticationSecret(password,agentSocket==null&&FluxSshProfileCredentials.matchesSelected(credentialProfile,"target",identity),"target");
                if(agentSocket==null&&identity==null&&secret.length==0)throw new IllegalArgumentException();
                failed=jumpPassword;
                jumpSecret=jumpHost==null?new byte[0]:authenticationSecret(jumpPassword,jumpAgentSocket()==null&&FluxSshProfileCredentials.matchesSelected(credentialProfile,"jump",jumpKey),"jump");
                if(jumpHost!=null&&jumpAgentSocket()==null&&jumpKey==null&&jumpSecret.length==0)throw new IllegalArgumentException();
            }catch(Exception e){
                if(secret!=null)Arrays.fill(secret,(byte)0);
                if(jumpSecret!=null)Arrays.fill(jumpSecret,(byte)0);
                failed.setError(tr("Введите пароль или проверьте сохранённый пароль","Enter a password or check the saved password"));return;
            }
            jumpPassword.getText().clear();
            password.getText().clear();submitted[0]=true;auth.dismiss();
            if(!available()){Arrays.fill(secret,(byte)0);Arrays.fill(jumpSecret,(byte)0);close();return;}
            if(workspaceTab>=0)openStandaloneWorkspace(secret,jumpSecret);else if(status==null)show(secret,jumpSecret);else connectWithSecrets(secret,jumpSecret);
        });
    }

    private void openStandaloneWorkspace(byte[] secret,byte[] jumpSecret){
        if(closed||!available()){Arrays.fill(secret,(byte)0);Arrays.fill(jumpSecret,(byte)0);close();return;}
        if(activity.fluxSftpBrowser!=null&&activity.fluxSftpBrowser!=this)activity.fluxSftpBrowser.destroyBrowser();activity.fluxSftpBrowser=this;
        LinearLayout form=new LinearLayout(activity);FluxSftpUi.form(activity,form);
        LinearLayout card=authenticationCard(form,name,user+"@"+host+":"+port,identity,agentSocket);
        if(jumpHost!=null){TextView route=label("ProxyJump",12,muted);route.setPadding(0,dp(6),0,dp(6));card.addView(route);}
        TextView description=label(tr("Устанавливаем защищённое соединение…","Establishing secure connection…"),14,muted);description.setPadding(0,dp(12),0,dp(10));card.addView(description);
        ProgressBar bar=new ProgressBar(activity,null,android.R.attr.progressBarStyleHorizontal);bar.setIndeterminate(true);bar.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(accent));bar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFF2A3535));card.addView(bar,new LinearLayout.LayoutParams(-1,dp(6)));
        TextView hint=label(tr("Проверка ключа сервера и авторизация","Host key verification and authentication"),12,muted);hint.setPadding(0,dp(10),0,dp(4));card.addView(hint);
        AlertDialog progressDialog=new FluxSftpUi.StyledBuilder(activity).setTitle(tr("Подключение","Connecting")).setView(form).setNegativeButton(tr("Отмена","Cancel"),(d,i)->close()).create();screen=progressDialog;progressDialog.setOnCancelListener(d->close());progressDialog.show();FluxSftpUi.style(activity,progressDialog);
        worker.execute(()->{Exception failure=null;try{client=FluxSftpClient.open(knownHosts,host,user,port,keepalive,timeout,identity,secret,jumpHost,jumpUser,jumpPort,jumpKey,jumpSecret,jumpAlias,agentSocket,jumpAgentSocket(),false);}catch(Exception e){failure=e;}finally{Arrays.fill(secret,(byte)0);Arrays.fill(jumpSecret,(byte)0);}final Exception error=failure;activity.runOnUiThread(()->{
            if(closed)return;if(!available()){close();return;}progressDialog.dismiss();screen=null;
            if(error!=null){final boolean[] retry={false};AlertDialog failed=new FluxSftpUi.StyledBuilder(activity).setTitle(tr("Ошибка подключения","Connection failed")).setMessage(connectionError(error)).setPositiveButton(tr("Изменить способ входа","Change authentication method"),(d,w)->retry[0]=true).setNegativeButton(tr("Закрыть","Close"),null).create();screen=failed;failed.setOnDismissListener(d->{screen=null;if(retry[0]&&available()&&!closed)manualAfterFailure();else close();});failed.show();FluxSftpUi.style(activity,failed);return;}
            if(workspaceTab==4){
                FluxSftpClient ai=client;client=null;
                try{close();FluxCodexUi.show(activity,ai,user+"@"+host,timeout,historyScope());}
                catch(RuntimeException e){new Thread(ai::close,"flux-ai-failed").start();android.widget.Toast.makeText(activity,"Flux AI: connection error",android.widget.Toast.LENGTH_LONG).show();}
                return;
            }
            workspacePanel=FluxWorkspacePanel.show(activity,client,worker,workspaceTab,this::close);
        });});
    }
    private void connectWithSecrets(byte[] secret,byte[] jumpSecret){
        if(closed||busy){Arrays.fill(secret,(byte)0);Arrays.fill(jumpSecret,(byte)0);return;}
        load(()->{try{client=FluxSftpClient.open(knownHosts,host,user,port,keepalive,timeout,identity,secret,jumpHost,jumpUser,jumpPort,jumpKey,jumpSecret,jumpAlias,agentSocket,jumpAgentSocket());}finally{Arrays.fill(secret,(byte)0);Arrays.fill(jumpSecret,(byte)0);}});
    }
    private String connectionError(Exception failure){
        String reason="";boolean jump=false;
        Throwable e=failure;
        for(int i=0;e!=null&&i<8;i++,e=e.getCause()){
            String m=e.getMessage()==null?"":e.getMessage().toLowerCase(Locale.ROOT);
            if(m.equals("jump connection failed"))jump=true;
            if(m.contains("hostkey")||m.contains("host key")||m.contains("known_hosts"))reason="host";
            else if(m.contains("agent"))reason="agent";
            else if(m.contains("passphrase")||m.contains("pass phrase"))reason="phrase";
            else if(m.contains("invalid privatekey")||m.contains("invalid private key"))reason="key";
            else if(m.contains("auth fail")||m.contains("auth cancel")||m.contains("authentication")||m.contains("password required"))reason="auth";
            else if(m.contains("timeout")||m.contains("timed out")||m.contains("connection refused")||m.contains("unreachable"))reason="network";
        }
        String prefix=jump?tr("Посредник: ","Jump host: "):"";
        switch(reason){
            case "host":return prefix+tr("Ключ сервера не подтверждён или изменился. Проверьте его через SSH.","Host key unknown or changed. Verify through SSH.");
            case "agent":return prefix+tr("SSH-агент недоступен или не смог выполнить авторизацию. Выберите другой способ входа.","SSH agent unavailable or authentication failed. Choose another method.");
            case "phrase":return prefix+tr("Парольная фраза ключа отсутствует или неверна. Повторите подключение.","Missing or incorrect key passphrase. Reconnect.");
            case "key":return prefix+tr("Не удалось прочитать SSH-ключ.","Cannot read SSH key.");
            case "auth":return prefix+tr("Ошибка авторизации. Проверьте выбранный ключ или пароль.","Authentication failed. Check identity or password.");
            case "network":return prefix+tr("Ошибка сети или тайм-аут подключения.","Network error or connection timeout.");
            default:return prefix+(usesAgent()?tr("Подключение через SSH-агент не удалось. Попробуйте другой способ входа.","SSH agent connection failed. Try another authentication method."):tr("Подключение не удалось. Нажмите повторное подключение.","Connection failed. Press reconnect."));
        }
    }

    private boolean knownDirectory(){return ready&&path!=null&&path.getText().toString().startsWith("/");}

    private void setBusy(boolean value){
        if(value)cancelThumbnail();else thumbnailHandler.post(this::scheduleThumbnail);
        busy=value;progress.setVisibility(value?View.VISIBLE:View.GONE);if(workspaceButton!=null)workspaceButton.setVisibility(!value&&ready&&client!=null?View.VISIBLE:View.GONE);if(value&&connectionRetry!=null)connectionRetry.setVisibility(View.GONE);
        up.setEnabled(knownDirectory()&&!busy);refresh.setEnabled(!busy);refresh.setContentDescription(ready?tr("Обновить","Refresh"):tr("Повторить подключение","Reconnect"));list.setEnabled(ready&&!busy);uploadButton.setEnabled(knownDirectory()&&!busy);uploadButton.setAlpha(uploadButton.isEnabled()?1f:0.4f);exportButton.setEnabled(!busy);exportButton.setAlpha(exportButton.isEnabled()?1f:0.4f);mkdirButton.setEnabled(knownDirectory()&&!busy);mkdirButton.setAlpha(mkdirButton.isEnabled()?1f:0.4f);
        up.setAlpha(up.isEnabled()?1f:0.4f);refresh.setAlpha(refresh.isEnabled()?1f:0.4f);
    }

    private interface Operation{void run()throws Exception;}
    private void load(Operation operation){
        if(closed||busy)return;
        final boolean connecting=client==null;
        setBusy(true);status.setText(connecting?tr("Защищённое подключение к серверу…","Establishing secure connection…"):tr("Загрузка каталога…","Loading directory…"));status.setTextColor(connecting?accent:muted);
        worker.execute(()->{
            try{
                operation.run();
                if(connecting)activity.runOnUiThread(()->{if(!closed&&busy){status.setText(tr("Авторизация пройдена. Получаем список файлов…","Authenticated. Loading files…"));status.setTextColor(accent);}});
                String directory=client.currentDirectory();List<FluxSftpClient.Entry> result=client.list();
                activity.runOnUiThread(()->{
                    if(closed)return;if(!available()){close();return;}
                    resetThumbnailListing();entries.clear();entries.addAll(result);ready=true;path.setText(directory);reconnectPolicy.authenticated();
                    status.setText(tr("SFTP подключено","SFTP connected"));status.setTextColor(accent);filter();setBusy(false);
                });
            }catch(Exception e){
                if(client!=null&&!client.isSftpConnected()){client.close();client=null;}
                boolean hasClient=client!=null;
                activity.runOnUiThread(()->{
                    if(closed)return;if(!available()){close();return;}
                    ready=hasClient;entries.clear();filter();path.setText("—");
                    status.setText(hasClient?tr("Ошибка чтения каталога. Попробуйте обновить.","Cannot read directory. Try refreshing."):connectionError(e));
                    status.setTextColor(0xFFF87171);setBusy(false);connectionRetry.setText(hasClient?tr("Обновить каталог","Refresh directory"):(usesAgent()?tr("Изменить способ входа","Change authentication method"):tr("Повторить подключение","Reconnect")));connectionRetry.setVisibility(View.VISIBLE);
                });
            }
        });
    }

    private String[] sortLabels(){return new String[]{tr("Имя: А → Я","Name: A to Z"),tr("Имя: Я → А","Name: Z to A"),tr("Размер: по возрастанию","Size: smallest first"),tr("Размер: по убыванию","Size: largest first"),tr("Сначала новые","Newest first"),tr("Сначала старые","Oldest first")};}
    private String sortShort(){return new String[]{tr("Имя ↑","Name ↑"),tr("Имя ↓","Name ↓"),tr("Размер ↑","Size ↑"),tr("Размер ↓","Size ↓"),tr("Новые","Newest"),tr("Старые","Oldest")}[sortMode];}
    private void chooseSort(){if(closed)return;new FluxSftpUi.StyledBuilder(activity).setTitle(tr("Сортировка файлов","Sort files")).setSingleChoiceItems(sortLabels(),sortMode,(dialog,which)->{if(which>=0&&which<6){sortMode=which;filter();}dialog.dismiss();}).setNegativeButton(tr("Отмена","Cancel"),null).show();}
    private void filter(){
        String q=search.getText().toString().trim();filtered.clear();
        for(FluxSftpClient.Entry e:entries)if(FluxSftpOrder.visible(e.name,q,showHidden))filtered.add(e);
        filtered.sort((a,b)->FluxSftpOrder.compare(sortMode,a.directory&&!a.symlink,a.name,a.size,a.modified,b.directory&&!b.symlink,b.name,b.size,b.modified));
        counter.setText(filtered.size()+" / "+entries.size());counter.setContentDescription(tr("Объекты: ","Entries: ")+filtered.size()+" / "+entries.size());
        if(sortButton!=null){sortButton.setText(sortShort());sortButton.setContentDescription(tr("Сортировка: ","Sort: ")+sortLabels()[sortMode]);}
        if(hiddenButton!=null){hiddenButton.setText(showHidden?tr("Скрытые: да","Hidden: on"):tr("Скрытые: нет","Hidden: off"));hiddenButton.setSelected(showHidden);hiddenButton.setTextColor(showHidden?accent:muted);hiddenButton.setContentDescription(showHidden?tr("Скрыть скрытые файлы","Hide hidden files"):tr("Показать скрытые файлы","Show hidden files"));}
        adapter.notifyDataSetChanged();
    }

    private File uploadDirectory()throws java.io.IOException{
        File home=new File(activity.getFilesDir().getCanonicalFile(),"home");
        if(!home.isDirectory()||!home.equals(home.getCanonicalFile()))throw new java.io.IOException("Unsafe home");
        File directory=new File(home,"FluxShell-Uploads");
        if(!directory.isDirectory()&&!directory.mkdir())throw new java.io.IOException("Cannot create upload directory");
        if(!directory.equals(directory.getCanonicalFile()))throw new java.io.IOException("Unsafe upload directory");
        return directory;
    }

    private boolean safeUploadFile(File file,File directory)throws java.io.IOException{
        return directory.equals(file.getParentFile())&&file.equals(file.getCanonicalFile())&&file.isFile()&&file.canRead()&&!file.getName().startsWith(".")&&FluxSftpClient.validComponent(file.getName())&&file.length()<=FluxSftpClient.MAX_UPLOAD_BYTES;
    }

    private void chooseUpload(){
        if(closed||busy||!knownDirectory())return;
        new FluxSftpUi.StyledBuilder(activity)
            .setTitle(tr("Источник файла","File source"))
            .setItems(new String[]{tr("Память телефона","Phone storage"),tr("Файлы FluxShell","FluxShell files")},(d,w)->{
                if(w==0)pickDocument(REQUEST_IMPORT,null);else chooseLocalUpload();
            }).setNegativeButton(tr("Отмена","Cancel"),null).show();
    }

    private File downloadDirectory()throws java.io.IOException{
        File home=new File(activity.getFilesDir().getCanonicalFile(),"home");
        File directory=new File(home,"FluxShell-Downloads");
        if(!home.equals(home.getCanonicalFile())||!directory.isDirectory()||!directory.equals(directory.getCanonicalFile()))throw new java.io.IOException("Downloads unavailable");
        return directory;
    }

    private boolean safeExport(File file,File directory)throws java.io.IOException{
        return file!=null&&directory.equals(file.getParentFile())&&file.equals(file.getCanonicalFile())&&file.isFile()&&!file.getName().startsWith(".")&&file.length()<=FluxSftpClient.MAX_DOWNLOAD_BYTES;
    }

    private void chooseExport(){
        if(closed||busy)return;
        try{
            File directory=downloadDirectory();File[] files=directory.listFiles();
            if(files==null)throw new java.io.IOException();
            ArrayList<File> choices=new ArrayList<>();
            for(File f:files)if(safeExport(f,directory))choices.add(f);
            choices.sort((a,b)->a.getName().compareToIgnoreCase(b.getName()));
            if(choices.isEmpty())throw new java.io.IOException();
            if(choices.size()>500)choices.subList(500,choices.size()).clear();
            String[] labels=new String[choices.size()];
            for(int i=0;i<choices.size();i++)labels[i]=choices.get(i).getName()+" · "+size(choices.get(i).length());
            new FluxSftpUi.StyledBuilder(activity)
                .setTitle(tr("Экспорт скачанного файла","Export downloaded file"))
                .setItems(labels,(d,w)->pickDocument(REQUEST_EXPORT,choices.get(w)))
                .setNegativeButton(tr("Отмена","Cancel"),null).show();
        }catch(Exception e){Toast.makeText(activity,tr("Нет доступных скачанных файлов","No downloaded files available"),Toast.LENGTH_SHORT).show();}
    }

    private void pickDocument(int request,File file){
        if(closed||busy||documentRequest!=0||!available()||activity.fluxSftpBrowser!=this)return;
        android.content.Intent intent=new android.content.Intent(request==REQUEST_IMPORT?android.content.Intent.ACTION_OPEN_DOCUMENT:android.content.Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(android.content.Intent.CATEGORY_OPENABLE);
        intent.setType(request==REQUEST_IMPORT?"*/*":"application/octet-stream");
        if(request==REQUEST_IMPORT)intent.addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
        else{intent.addFlags(android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION);intent.putExtra(android.content.Intent.EXTRA_TITLE,file.getName());}
        documentRequest=request;pendingExport=file;setBusy(true);screen.setCancelable(false);
        try{activity.startActivityForResult(intent,request);}
        catch(Exception e){
            documentRequest=0;pendingExport=null;screen.setCancelable(true);setBusy(false);
            Toast.makeText(activity,tr("Системный выбор файлов недоступен","System file picker unavailable"),Toast.LENGTH_SHORT).show();
        }
    }

    void documentResult(int request,int result,android.content.Intent data){
        if(closed||request!=documentRequest)return;
        File export=pendingExport;documentRequest=0;pendingExport=null;
        if(!available()){close();return;}
        if(result!=android.app.Activity.RESULT_OK||data==null||data.getData()==null||!"content".equals(data.getData().getScheme())){
            screen.setCancelable(true);setBusy(false);return;
        }
        android.net.Uri uri=data.getData();
        copyDocument(request,uri,export);
    }

    private String documentName(android.net.Uri uri)throws java.io.IOException{
        try(android.database.Cursor cursor=activity.getContentResolver().query(uri,new String[]{android.provider.OpenableColumns.DISPLAY_NAME},null,null,null)){
            if(cursor==null||!cursor.moveToFirst())throw new java.io.IOException("File name unavailable");
            String name=cursor.getString(0);
            if(!FluxSftpClient.validComponent(name)||name.startsWith("."))throw new java.io.IOException("Unsupported file name");
            return name;
        }
    }

    private long copyBounded(java.io.InputStream input,java.io.OutputStream output,java.util.concurrent.atomic.AtomicBoolean cancelled)throws java.io.IOException{
        if(input==null||output==null)throw new java.io.IOException("Stream unavailable");
        byte[] buffer=new byte[65536];long total=0,last=0;
        try{
            while(true){
                if(cancelled.get())throw new java.io.IOException("Cancelled");
                int n=input.read(buffer);if(n<0)break;if(n==0)continue;
                if(total+n>FluxSftpClient.MAX_UPLOAD_BYTES)throw new java.io.IOException("Size limit exceeded");
                if(cancelled.get())throw new java.io.IOException("Cancelled");
                output.write(buffer,0,n);total+=n;
                long now=android.os.SystemClock.elapsedRealtime();
                if(now-last>=150){
                    last=now;final long copied=total;
                    activity.runOnUiThread(()->{if(!closed&&transferCancel==cancelled&&!cancelled.get())status.setText(tr("Копирование: ","Copying: ")+size(copied));});
                }
            }
            if(cancelled.get())throw new java.io.IOException("Cancelled");
            output.flush();return total;
        }finally{Arrays.fill(buffer,(byte)0);}
    }

    private File importDocument(android.net.Uri uri,java.util.concurrent.atomic.AtomicBoolean cancelled)throws Exception{
        String name=documentName(uri);
        File directory=uploadDirectory(),target=new File(directory,name);
        if(!target.equals(target.getCanonicalFile())||target.exists())throw new java.io.IOException("Destination exists");
        File staging=File.createTempFile(".flux-import-",".part",directory);
        try{
            try(java.io.InputStream input=activity.getContentResolver().openInputStream(uri);java.io.FileOutputStream output=new java.io.FileOutputStream(staging)){
                copyBounded(input,output,cancelled);output.getFD().sync();
            }
            if(cancelled.get())throw new java.io.IOException("Cancelled");
            FluxSftpPublish.publish(staging,target);
            return target;
        }finally{staging.delete();}
    }

    private void exportDocument(android.net.Uri uri,File file,java.util.concurrent.atomic.AtomicBoolean cancelled)throws Exception{
        if(!safeExport(file,downloadDirectory())||cancelled.get())throw new java.io.IOException("Invalid source");
        java.io.FileDescriptor fd=android.system.Os.open(file.getAbsolutePath(),android.system.OsConstants.O_RDONLY|android.system.OsConstants.O_NOFOLLOW|android.system.OsConstants.O_NONBLOCK,0);
        try(java.io.FileInputStream input=new java.io.FileInputStream(fd)){
            android.system.StructStat stat=android.system.Os.fstat(fd);
            if(!android.system.OsConstants.S_ISREG(stat.st_mode)||stat.st_size<0||stat.st_size>FluxSftpClient.MAX_DOWNLOAD_BYTES||cancelled.get())throw new java.io.IOException("Invalid source");
            try(java.io.OutputStream output=activity.getContentResolver().openOutputStream(uri,"wt")){
                long copied=copyBounded(input,output,cancelled);
                if(copied!=stat.st_size)throw new java.io.IOException("Source size changed");
            }
        }finally{try{android.system.Os.close(fd);}catch(Exception ignored){}}
    }

    private void copyDocument(int request,android.net.Uri uri,File export){
        final boolean importing=request==REQUEST_IMPORT;
        final java.util.concurrent.atomic.AtomicBoolean cancelled=new java.util.concurrent.atomic.AtomicBoolean(false);
        transferCancel=cancelled;setBusy(true);progress.setIndeterminate(true);
        cancelTransfer.setText(tr("Отменить копирование","Cancel copy"));cancelTransfer.setEnabled(true);cancelTransfer.setVisibility(View.VISIBLE);
        status.setText(tr("Копирование файла…","Copying file…"));status.setTextColor(accent);
        worker.execute(()->{
            File imported=null;boolean success=false;String reason="";
            try{
                if(importing)imported=importDocument(uri,cancelled);else exportDocument(uri,export,cancelled);
                success=true;
            }catch(Exception e){reason=e.getMessage()==null?"":e.getMessage();}
            final File file=imported;final boolean ok=success;final String error=reason;
            activity.runOnUiThread(()->{
                if(closed)return;if(!available()){close();return;}
                transferCancel=null;cancelTransfer.setVisibility(View.GONE);screen.setCancelable(true);progress.setIndeterminate(true);setBusy(false);
                status.setText(ok?tr("Копирование завершено","Copy complete"):cancelled.get()?tr("Копирование отменено","Copy cancelled"):"Destination exists".equals(error)?tr("Файл уже существует в FluxShell","File already exists in FluxShell"):tr("Ошибка копирования","Copy failed"));
                status.setTextColor(ok?accent:0xFFF87171);
                if(ok&&importing&&file!=null){
                    new FluxSftpUi.StyledBuilder(activity)
                        .setTitle(tr("Файл импортирован","File imported"))
                        .setMessage(file.getName()+"\n"+size(file.length())+"\n\n"+tr("Загрузить в текущий каталог сервера?","Upload to current server directory?")+"\n"+path.getText())
                        .setPositiveButton(tr("Загрузить","Upload"),(d,w)->startUpload(file))
                        .setNegativeButton(tr("Позже","Later"),null).show();
                }else if(!ok&&!importing){
                    new FluxSftpUi.StyledBuilder(activity)
                        .setTitle(tr("Экспорт не завершён","Export incomplete"))
                        .setMessage(tr("В выбранном хранилище мог остаться неполный файл. Проверьте его через файловый менеджер. Оригинал в FluxShell сохранён.","The selected storage may contain an incomplete file. Check it in the file manager. The original in FluxShell is preserved."))
                        .setPositiveButton("OK",null).show();
                }
            });
        });
    }

    private void chooseLocalUpload(){
        if(closed||busy||!ready)return;
        try{
            File directory=uploadDirectory();
            File[] files=directory.listFiles();
            if(files==null)throw new java.io.IOException();
            ArrayList<File> choices=new ArrayList<>();
            for(File f:files)if(safeUploadFile(f,directory))choices.add(f);
            choices.sort((a,b)->a.getName().compareToIgnoreCase(b.getName()));
            if(choices.isEmpty()){
                new FluxSftpUi.StyledBuilder(activity).setTitle(tr("Загрузка на сервер","Upload to server"))
                    .setMessage(tr("Поместите нужные файлы в ~/FluxShell-Uploads через терминал. Максимальный размер: 512 МиБ.","Place files in ~/FluxShell-Uploads using the terminal. Maximum size: 512 MiB.")).setPositiveButton("OK",null).show();return;
            }
            if(choices.size()>500)choices.subList(500,choices.size()).clear();
            String[] labels=new String[choices.size()];
            for(int i=0;i<choices.size();i++)labels[i]=choices.get(i).getName()+" · "+size(choices.get(i).length());
            new FluxSftpUi.StyledBuilder(activity).setTitle(tr("Выберите файл · до 500 объектов","Choose file · up to 500 entries")).setItems(labels,(d,w)->{
                File file=choices.get(w);
                new FluxSftpUi.StyledBuilder(activity).setTitle(tr("Загрузить на сервер?","Upload to server?"))
                    .setMessage(file.getName()+"\n"+size(file.length())+"\n\n"+path.getText()+"\n"+tr("Перезапись запрещена. Права нового файла: 600.","Overwrite prohibited. New file permissions: 600."))
                    .setPositiveButton(tr("Загрузить","Upload"),(dialog,which)->startUpload(file)).setNegativeButton(tr("Отмена","Cancel"),null).show();
            }).setNegativeButton(tr("Отмена","Cancel"),null).show();
        }catch(Exception e){new FluxSftpUi.StyledBuilder(activity).setMessage(tr("Папка загрузок недоступна","Upload directory unavailable")).setPositiveButton("OK",null).show();}
    }

    private void startUpload(File file){
        if(closed||busy||!knownDirectory())return;
        final java.util.concurrent.atomic.AtomicBoolean cancelled=new java.util.concurrent.atomic.AtomicBoolean(false);
        transferCancel=cancelled;setBusy(true);screen.setCancelable(false);
        progress.setIndeterminate(false);progress.setMax(100);progress.setProgress(0);
        cancelTransfer.setEnabled(true);cancelTransfer.setText(tr("Отменить загрузку","Cancel upload"));cancelTransfer.setVisibility(View.VISIBLE);
        status.setText(tr("Подготовка загрузки…","Preparing upload…"));status.setTextColor(accent);
        worker.execute(()->{
            boolean complete=false,uncertain=false;
            String residue=null,error="";
            List<FluxSftpClient.Entry> refreshed=null;
            try{
                if(!safeUploadFile(file,uploadDirectory()))throw new java.io.IOException("Invalid source");
                java.io.FileDescriptor fd=android.system.Os.open(file.getAbsolutePath(),android.system.OsConstants.O_RDONLY|android.system.OsConstants.O_NOFOLLOW|android.system.OsConstants.O_NONBLOCK,0);
                try(java.io.FileInputStream input=new java.io.FileInputStream(fd)){
                    android.system.StructStat stat=android.system.Os.fstat(fd);
                    if(!android.system.OsConstants.S_ISREG(stat.st_mode))throw new java.io.IOException("Invalid source");
                    final long[] lastUpdate={0};
                    residue=client.upload(file.getName(),input,stat.st_size,cancelled,(bytes,total)->{
                        long now=android.os.SystemClock.elapsedRealtime();
                        if(bytes!=total&&now-lastUpdate[0]<150)return;lastUpdate[0]=now;
                        int percent=total==0?100:(int)Math.min(100,bytes*100/total);
                        activity.runOnUiThread(()->{
                            if(closed||transferCancel!=cancelled||cancelled.get())return;
                            progress.setProgress(percent);status.setText(tr("Загрузка: ","Uploading: ")+percent+"% · "+size(bytes)+" / "+size(total));
                        });
                    });
                    complete=true;
                }finally{try{android.system.Os.close(fd);}catch(Exception ignored){}}
                try{refreshed=client.list();}catch(Exception ignored){}
            }catch(FluxSftpClient.UploadFailure e){residue=e.residue;uncertain=e.publicationUncertain;}
            catch(Exception e){error=e.getMessage()==null?"":e.getMessage();}
            final boolean ok=complete,verify=uncertain;
            final String remaining=residue,reason=error;
            final List<FluxSftpClient.Entry> updated=refreshed;
            activity.runOnUiThread(()->{
                if(closed)return;if(!available()){close();return;}
                transferCancel=null;cancelTransfer.setVisibility(View.GONE);screen.setCancelable(true);progress.setIndeterminate(true);setBusy(false);
                if(updated!=null){entries.clear();entries.addAll(updated);filter();}
                String result=ok?tr("Файл загружен","Upload complete"):verify?tr("Проверьте наличие файла на сервере","Verify destination on server"):cancelled.get()?tr("Загрузка отменена","Upload cancelled"):"Destination exists".equals(reason)?tr("Файл уже существует","File already exists"):"Safe upload unsupported".equals(reason)?tr("Сервер не поддерживает безопасную загрузку","Server does not support safe uploads"):tr("Ошибка загрузки","Upload failed");
                status.setText(result);status.setTextColor(ok?accent:0xFFF87171);
                if(remaining!=null||verify)new FluxSftpUi.StyledBuilder(activity).setTitle(result).setMessage((verify?tr("Результат публикации не подтверждён. Обновите каталог.\n","Publication unconfirmed. Refresh the directory.\n"):"")+(remaining!=null?tr("Возможно, остался временный каталог:\n","Temporary directory may remain:\n")+remaining:"")).setPositiveButton("OK",null).show();
            });
        });
    }

    private void download(FluxSftpClient.Entry entry){
        if(closed||busy||!ready||!FluxSftpClient.validComponent(entry.name)||entry.symlink||entry.directory)return;
        if(entry.size<0||entry.size>FluxSftpClient.MAX_DOWNLOAD_BYTES){new FluxSftpUi.StyledBuilder(activity).setMessage(tr("Максимальный размер файла: 512 МБ","Maximum file size: 512 MB")).setPositiveButton("OK",null).show();return;}
        new FluxSftpUi.StyledBuilder(activity).setTitle(tr("Скачать файл?","Download file?"))
            .setMessage(entry.name+"\n"+size(entry.size)+"\n\n~/FluxShell-Downloads\n"+tr("Существующие файлы не перезаписываются.","Existing files will not be overwritten."))
            .setNegativeButton(tr("Отмена","Cancel"),null).setPositiveButton(tr("Скачать","Download"),(d,w)->startDownload(entry.name)).show();
    }

    private void startDownload(String filename){
        if(closed||busy||!ready)return;
        final java.util.concurrent.atomic.AtomicBoolean cancelled=new java.util.concurrent.atomic.AtomicBoolean(false);
        transferCancel=cancelled;setBusy(true);
        progress.setIndeterminate(false);progress.setMax(100);progress.setProgress(0);
        cancelTransfer.setEnabled(true);cancelTransfer.setText(tr("Отменить скачивание","Cancel download"));cancelTransfer.setVisibility(View.VISIBLE);
        status.setText(tr("Подготовка скачивания…","Preparing download…"));status.setTextColor(accent);
        worker.execute(()->{
            File temporary=null;boolean success=false;boolean exists=false;
            try{
                File base=activity.getFilesDir().getCanonicalFile();
                File home=new File(base,"home");
                if(!home.isDirectory()||!home.equals(home.getCanonicalFile()))throw new java.io.IOException("Invalid home directory");
                File directory=new File(home,"FluxShell-Downloads");
                if(!directory.isDirectory()&&!directory.mkdir())throw new java.io.IOException("Cannot create download directory");
                if(!directory.equals(directory.getCanonicalFile()))throw new java.io.IOException("Unsafe download directory");
                File target=new File(directory,filename);
                if(!target.equals(target.getCanonicalFile())||target.exists()){exists=true;throw new java.io.IOException("Destination exists");}
                temporary=File.createTempFile(".flux-download-",".part",directory);
                final long[] lastUpdate={0};
                try(java.io.FileOutputStream output=new java.io.FileOutputStream(temporary)){
                    client.download(filename,output,cancelled,(bytes,total)->{
                        long now=android.os.SystemClock.elapsedRealtime();
                        if(bytes!=total&&now-lastUpdate[0]<150)return;
                        lastUpdate[0]=now;
                        int percent=total==0?100:(int)Math.min(100,bytes*100/total);
                        activity.runOnUiThread(()->{
                            if(closed||transferCancel!=cancelled||cancelled.get())return;
                            progress.setProgress(percent);
                            status.setText(tr("Скачивание: ","Downloading: ")+percent+"% · "+size(bytes)+" / "+size(total));
                        });
                    });
                    output.getFD().sync();
                }
                if(cancelled.get())throw new java.io.IOException("Cancelled");
                FluxSftpPublish.publish(temporary,target);
                success=true;
            }catch(android.system.ErrnoException e){
                exists=e.errno==android.system.OsConstants.EEXIST;
            }catch(Exception ignored){}
            finally{if(temporary!=null)temporary.delete();}
            final boolean complete=success,collision=exists;
            activity.runOnUiThread(()->{
                if(closed)return;if(!available()){close();return;}
                transferCancel=null;cancelTransfer.setVisibility(View.GONE);
                progress.setIndeterminate(true);setBusy(false);
                status.setText(complete?tr("Файл скачан","Download complete"):collision?tr("Файл уже существует","File already exists"):cancelled.get()?tr("Скачивание отменено","Download cancelled"):tr("Ошибка скачивания","Download failed"));
                status.setTextColor(complete?accent:cancelled.get()?muted:0xFFF87171);
                if(complete)new FluxSftpUi.StyledBuilder(activity).setTitle(tr("Файл скачан","Download complete")).setMessage("~/FluxShell-Downloads/"+filename).setPositiveButton("OK",null).setNeutralButton(tr("Экспорт","Export"),(d,w)->{try{File f=new File(downloadDirectory(),filename);if(safeExport(f,downloadDirectory()))pickDocument(REQUEST_EXPORT,f);}catch(Exception ignored){Toast.makeText(activity,tr("Файл недоступен","File unavailable"),Toast.LENGTH_SHORT).show();}}).show();
            });
        });
    }

    private interface NameAction{void run(String value);}

    private void askName(String title,String initial,NameAction action){
        if(closed||busy||!ready)return;
        EditText input=new EditText(activity);input.setSingleLine(true);input.setText(initial);input.setSelectAllOnFocus(true);
        input.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(255)});
        AlertDialog dialog=new FluxSftpUi.StyledBuilder(activity)
            .setTitle(title).setView(input).setPositiveButton(tr("Сохранить","Save"),null)
            .setNegativeButton(tr("Отмена","Cancel"),null).create();
        dialog.show();FluxSftpUi.style(activity,dialog);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            String name=input.getText().toString();
            if(!FluxSftpClient.validMutationName(name)||name.equals(initial)||name.trim().isEmpty()){input.setError(tr("Недопустимое или прежнее имя","Invalid or unchanged name"));return;}
            dialog.dismiss();action.run(name);
        });
    }

    private void mutate(Operation operation){
        if(closed||busy||!ready)return;
        setBusy(true);status.setText(tr("Выполнение операции…","Working…"));status.setTextColor(muted);
        worker.execute(()->{
            boolean completed=false;String error="";List<FluxSftpClient.Entry> refreshed=null;
            try{operation.run();completed=true;}catch(Exception e){error=e.getMessage()==null?"":e.getMessage();}
            try{refreshed=client.list();}catch(Exception ignored){}
            final boolean ok=completed;final String reason=error;final List<FluxSftpClient.Entry> result=refreshed;
            activity.runOnUiThread(()->{
                if(closed)return;if(!available()){close();return;}
                entries.clear();if(result!=null)entries.addAll(result);filter();setBusy(false);
                String message;
                if(ok)message=result!=null?tr("Операция выполнена","Operation completed"):tr("Операция выполнена. Обновите каталог.","Operation completed. Refresh directory.");
                else if("Destination exists".equals(reason))message=tr("Объект с таким именем уже существует","Destination already exists");
                else if("Safe rename unsupported".equals(reason))message=tr("Безопасное переименование на этом сервере пока недоступно","Safe rename is not yet available on this server");
                else if("Object changed; refresh directory".equals(reason))message=tr("Объект изменился. Повторите выбор.","Object changed. Select it again.");
                else message=tr("Операция не подтверждена. Проверьте каталог и права доступа.","Operation unconfirmed. Check directory and permissions.");
                status.setText(message);status.setTextColor(ok?accent:0xFFF87171);
                if(!ok||result==null)new FluxSftpUi.StyledBuilder(activity).setMessage(message).setPositiveButton("OK",null).show();
            });
        });
    }

    private void createFolder(){
        if(closed||busy||!knownDirectory())return;
        final String directory=path.getText().toString();
        askName(tr("Новый каталог","New directory"),"",name->mutate(()->client.createDirectory(directory,name)));
    }

    private void saveEditorCopy(String directory,String original,String target,String value,java.util.function.Consumer<Boolean> done){
        if(closed||busy||!ready||client==null||target.equals(original)||!FluxSftpClient.validMutationName(target)){done.accept(false);return;}
        try{FluxEditorCore.validate(value);}catch(IllegalArgumentException e){done.accept(false);return;}
        byte[] bytes=value.getBytes(java.nio.charset.StandardCharsets.UTF_8);setBusy(true);status.setText(tr("Сохранение копии…","Saving copy…"));
        worker.execute(()->{boolean success=false;try{if(!directory.equals(client.currentDirectory()))throw new java.io.IOException("Directory changed");client.upload(target,new java.io.ByteArrayInputStream(bytes),bytes.length,new java.util.concurrent.atomic.AtomicBoolean(false),(copied,total)->{});success=true;}catch(Exception ignored){}finally{java.util.Arrays.fill(bytes,(byte)0);}final boolean ok=success;activity.runOnUiThread(()->{if(closed)return;setBusy(false);status.setText(ok?tr("Копия сохранена","Copy saved"):tr("Сохранение не подтверждено","Save unconfirmed"));status.setTextColor(ok?accent:0xFFF87171);done.accept(ok);});});
    }
    private boolean thumbnailEligible(FluxSftpClient.Entry entry){
        return !entry.directory&&!entry.symlink&&(entry.permissions&0170000)==0100000&&FluxSftpClient.validMutationName(entry.name)&&FluxImageSpec.supported(entry.name)&&entry.size>0&&entry.size<=FluxImageSpec.THUMBNAIL_MAX_FILE;
    }
    private void cancelThumbnail(){
        thumbnailHandler.removeCallbacks(thumbnailTask);if(thumbnailCancel!=null)thumbnailCancel.set(true);
    }
    private void resetThumbnailListing(){
        cancelThumbnail();thumbnailGeneration++;thumbnails.evictAll();thumbnailAttempted.clear();thumbnailBudget=new FluxImageSpec.ThumbnailBudget();
    }
    private boolean thumbnailAvailable(){
        return !closed&&!busy&&ready&&client!=null&&list!=null&&list.isShown()&&screen!=null&&screen.isShowing()&&workspacePanel==null&&largeEditor==null&&codeEditor==null&&imageViewer==null;
    }
    private void scheduleThumbnail(){
        if(!thumbnailAvailable()||thumbnailCancel!=null)return;thumbnailHandler.removeCallbacks(thumbnailTask);thumbnailHandler.postDelayed(thumbnailTask,180);
    }
    private void displayThumbnail(ImageView icon,android.graphics.Bitmap bitmap){
        icon.clearColorFilter();icon.setPadding(0,0,0,0);icon.setScaleType(ImageView.ScaleType.CENTER_CROP);icon.setClipToOutline(true);icon.setImageBitmap(bitmap);
    }
    private void bindThumbnail(ImageView icon,FluxSftpClient.Entry entry){
        if(!thumbnailEligible(entry))return;icon.setTag(entry);android.graphics.Bitmap cached=thumbnails.get(entry);
        if(cached!=null)displayThumbnail(icon,cached);else scheduleThumbnail();
    }
    private void updateVisibleThumbnail(FluxSftpClient.Entry entry,android.graphics.Bitmap bitmap){
        if(list==null)return;for(int n=0;n<list.getChildCount();n++){View row=list.getChildAt(n);if(!(row instanceof LinearLayout))continue;LinearLayout layout=(LinearLayout)row;if(layout.getChildCount()==0)continue;View first=layout.getChildAt(0);if(first instanceof ImageView&&first.getTag()==entry)displayThumbnail((ImageView)first,bitmap);}
    }
    private void loadVisibleThumbnail(){
        if(!thumbnailAvailable()||thumbnailCancel!=null)return;
        FluxSftpClient.Entry selected=null;int start=Math.max(0,list.getFirstVisiblePosition()),end=Math.min(filtered.size(),start+list.getChildCount());
        for(int i=start;i<end;i++){FluxSftpClient.Entry item=filtered.get(i);if(thumbnailEligible(item)&&thumbnails.get(item)==null&&!thumbnailAttempted.contains(item)&&thumbnailBudget.canReserve(item.size)){selected=item;break;}}
        if(selected==null||!thumbnailBudget.reserve(selected.size))return;
        final FluxSftpClient.Entry entry=selected;thumbnailAttempted.add(entry);final int generation=thumbnailGeneration;final FluxSftpClient connection=client;final String directory=path.getText().toString();
        final java.util.concurrent.atomic.AtomicBoolean token=new java.util.concurrent.atomic.AtomicBoolean(false);thumbnailCancel=token;
        try{worker.execute(()->{
            File temporary=null;android.graphics.Bitmap decoded=null;
            try{if(!token.get()){temporary=connection.snapshotFile(directory,entry,previewCache(),FluxImageSpec.THUMBNAIL_MAX_FILE,token,(copied,total)->{});decoded=FluxImageViewer.decode(temporary,token,FluxImageSpec.THUMBNAIL_SIDE);}}
            catch(Exception|OutOfMemoryError ignored){}
            finally{if(temporary!=null&&!temporary.delete())android.util.Log.w("FluxShell","Thumbnail cleanup failed");}
            final android.graphics.Bitmap result=decoded;
            activity.runOnUiThread(()->{
                if(thumbnailCancel==token)thumbnailCancel=null;
                if(closed||token.get()||generation!=thumbnailGeneration){if(result!=null)result.recycle();if(!closed&&generation==thumbnailGeneration&&token.get())thumbnailAttempted.remove(entry);if(!closed)scheduleThumbnail();return;}
                if(result!=null){thumbnails.put(entry,result);updateVisibleThumbnail(entry,result);}scheduleThumbnail();
            });
        });}catch(java.util.concurrent.RejectedExecutionException ignored){thumbnailCancel=null;}
    }
    private File previewCache()throws java.io.IOException{
        return FluxPreviewCache.directory(activity.getCacheDir());
    }
    private FluxSftpClient.Entry photoNeighbor(FluxSftpClient.Entry entry,int step){
        int index=filtered.indexOf(entry);if(index<0)return null;
        for(int i=index+step;i>=0&&i<filtered.size();i+=step){FluxSftpClient.Entry item=filtered.get(i);if(!item.directory&&!item.symlink&&(item.permissions&0170000)==0100000&&FluxSftpClient.validMutationName(item.name)&&FluxImageSpec.supported(item.name)&&item.size>=0&&item.size<=FluxFileSnapshot.MAX_BYTES)return item;}
        return null;
    }
    private Runnable photoNavigation(String directory,FluxSftpClient.Entry entry){
        if(entry==null)return null;return ()->{if(!closed&&!busy&&ready&&client!=null&&directory.equals(path.getText().toString()))previewImage(entry);};
    }
    private void previewImage(FluxSftpClient.Entry entry){
        if(closed||busy||!ready||client==null||entry.directory||entry.symlink||!FluxImageSpec.supported(entry.name))return;
        if(entry.size<0||entry.size>FluxFileSnapshot.MAX_BYTES){new FluxSftpUi.StyledBuilder(activity).setMessage(tr("Изображение больше 100 МиБ","Image exceeds 100 MiB")).setPositiveButton("OK",null).show();return;}
        final String directory=path.getText().toString();final java.util.concurrent.atomic.AtomicBoolean cancelled=new java.util.concurrent.atomic.AtomicBoolean(false);transferCancel=cancelled;setBusy(true);screen.setCancelable(false);cancelTransfer.setText(tr("Отменить просмотр","Cancel preview"));cancelTransfer.setEnabled(true);cancelTransfer.setVisibility(View.VISIBLE);status.setText(tr("Загрузка изображения…","Loading image…"));status.setTextColor(accent);
        worker.execute(()->{File temporary=null;android.graphics.Bitmap decoded=null;final long[] last={0};try{
            temporary=client.snapshotFile(directory,entry,previewCache(),FluxFileSnapshot.MAX_BYTES,cancelled,(bytes,total)->{long now=android.os.SystemClock.elapsedRealtime();if(now-last[0]<150&&bytes!=total)return;last[0]=now;activity.runOnUiThread(()->{if(!closed&&transferCancel==cancelled&&!cancelled.get())status.setText(tr("Загрузка фото: ","Loading photo: ")+size(bytes)+" / "+size(total));});});
            decoded=FluxImageViewer.decode(temporary,cancelled);
        }catch(Exception|OutOfMemoryError ignored){}finally{if(temporary!=null&&!temporary.delete())android.util.Log.w("FluxShell","Preview cache cleanup failed");}
        final android.graphics.Bitmap result=decoded;activity.runOnUiThread(()->{
            if(closed||!available()){if(result!=null)result.recycle();if(!closed)close();return;}
            transferCancel=null;cancelTransfer.setVisibility(View.GONE);screen.setCancelable(true);progress.setIndeterminate(true);setBusy(false);
            if(cancelled.get()){if(result!=null)result.recycle();status.setText(tr("Просмотр отменён","Preview cancelled"));return;}
            if(result==null){status.setText(tr("Не удалось открыть изображение","Cannot open image"));status.setTextColor(0xFFF87171);new FluxSftpUi.StyledBuilder(activity).setMessage(tr("Не удалось прочитать изображение. Проверьте формат, размер и доступную память.","Cannot decode image. Check format, size and available memory.")).setPositiveButton("OK",null).show();return;}
            status.setText(tr("Изображение открыто","Image opened"));status.setTextColor(accent);imageViewer=FluxImageViewer.show(activity,entry.name,result,photoNavigation(directory,photoNeighbor(entry,-1)),photoNavigation(directory,photoNeighbor(entry,1)),()->{imageViewer=null;scheduleThumbnail();});
        });});
    }

    private void previewLargeFile(FluxSftpClient.Entry entry){
        if(closed||busy||!ready||client==null||entry.directory||entry.symlink)return;
        if(entry.size<0||entry.size>FluxFileSnapshot.MAX_BYTES){new FluxSftpUi.StyledBuilder(activity).setMessage(tr("Файл больше 100 МиБ","File exceeds 100 MiB")).setPositiveButton("OK",null).show();return;}
        final String directory=path.getText().toString();final java.util.concurrent.atomic.AtomicBoolean cancelled=new java.util.concurrent.atomic.AtomicBoolean(false);transferCancel=cancelled;setBusy(true);screen.setCancelable(false);cancelTransfer.setText(tr("Отменить открытие","Cancel opening"));cancelTransfer.setEnabled(true);cancelTransfer.setVisibility(View.VISIBLE);status.setText(tr("Загрузка большого файла…","Loading large file…"));status.setTextColor(accent);
        worker.execute(()->{File temporary=null;FluxPagedDraft opened=null;final long[] last={0};try{
            temporary=client.snapshotFile(directory,entry,previewCache(),FluxFileSnapshot.MAX_BYTES,cancelled,(bytes,total)->{long now=android.os.SystemClock.elapsedRealtime();if(now-last[0]<150&&bytes!=total)return;last[0]=now;activity.runOnUiThread(()->{if(!closed&&transferCancel==cancelled&&!cancelled.get())status.setText(tr("Загрузка текста: ","Loading text: ")+size(bytes)+" / "+size(total));});});opened=new FluxPagedDraft(FluxPagedText.scan(temporary,cancelled));temporary=null;
        }catch(Exception ignored){}finally{if(temporary!=null&&!temporary.delete())android.util.Log.w("FluxShell","Snapshot cleanup failed");}final FluxPagedDraft draft=opened;
        activity.runOnUiThread(()->{if(closed||!available()){if(draft!=null)try{draft.close();}catch(java.io.IOException ignored){}if(!closed)close();return;}transferCancel=null;cancelTransfer.setVisibility(View.GONE);screen.setCancelable(true);progress.setIndeterminate(true);setBusy(false);
            if(draft==null||cancelled.get()){if(draft!=null)try{draft.close();}catch(java.io.IOException ignored){}status.setText(cancelled.get()?tr("Открытие отменено","Opening cancelled"):tr("Не удалось прочитать файл UTF-8","Cannot read UTF-8 file"));status.setTextColor(cancelled.get()?muted:0xFFF87171);return;}
            status.setText(tr("Большой файл открыт","Large file opened"));status.setTextColor(accent);
            largeEditor=FluxLargeEditor.show(activity,entry.name,draft,worker,(target,file,token)->{if(token.get()||!FluxSftpClient.validMutationName(target)||target.equals(entry.name)||!directory.equals(client.currentDirectory()))throw new java.io.IOException("Invalid destination");try(java.io.FileInputStream input=new java.io.FileInputStream(file)){client.upload(target,input,file.length(),token,(copied,total)->{});}},()->{largeEditor=null;if(!closed&&!busy&&ready&&client!=null)load(()->{});});
        });});
    }

    private void previewFile(FluxSftpClient.Entry entry){
        if(entry.size>FluxSftpClient.MAX_PREVIEW_BYTES){previewLargeFile(entry);return;}
        if(closed||busy||!ready||entry.directory||entry.symlink)return;
        final String directory=path.getText().toString();
        setBusy(true);status.setText(tr("Чтение файла…","Reading file…"));status.setTextColor(muted);
        worker.execute(()->{
            String value=null,error="";
            try{value=client.previewText(directory,entry);}catch(Exception e){error=e.getMessage()==null?"":e.getMessage();}
            final String content=value,reason=error;
            activity.runOnUiThread(()->{
                if(closed)return;if(!available()){close();return;}
                setBusy(false);
                if(content==null){
                    String message="Preview size limit exceeded".equals(reason)?tr("Файл больше 256 КиБ","File exceeds 256 KiB"):tr("Не удалось открыть текстовый файл UTF-8","Cannot open UTF-8 text file");
                    status.setText(message);status.setTextColor(0xFFF87171);
                    new FluxSftpUi.StyledBuilder(activity).setMessage(message).setPositiveButton("OK",null).show();return;
                }
                status.setText(tr("Файл прочитан","File opened"));status.setTextColor(accent);
                codeEditor=FluxCodeEditor.show(activity,entry.name,content,(target,editedContent,done)->saveEditorCopy(directory,entry.name,target,editedContent,done),()->{codeEditor=null;if(!closed&&!busy&&ready&&client!=null)load(()->{});});
            });
        });
    }

    private void editPermissions(FluxSftpClient.Entry entry){
        if(closed||busy||!ready||entry.symlink)return;
        if((entry.permissions&07000)!=0){
            new FluxSftpUi.StyledBuilder(activity)
                .setMessage(tr("Изменение объектов со специальными битами доступа пока недоступно.","Objects with special permission bits cannot be modified yet.")).setPositiveButton("OK",null).show();return;
        }
        final String directory=path.getText().toString();
        final int originalMode=entry.permissions&0777;
        final int[] mode={originalMode};
        LinearLayout form=new LinearLayout(activity);form.setOrientation(LinearLayout.VERTICAL);form.setPadding(dp(12),dp(8),dp(12),dp(8));
        form.addView(label(entry.name,16,text));
        TextView summary=label(String.format(Locale.ROOT,"%03o",mode[0]),28,accent);summary.setGravity(android.view.Gravity.CENTER);form.addView(summary);
        CheckBox[] boxes=new CheckBox[9];
        String[] groups={tr("Владелец","Owner"),tr("Группа","Group"),tr("Остальные","Others")};
        String[] names={tr("Чтение","Read"),tr("Запись","Write"),tr("Запуск","Execute")};
        for(int row=0;row<3;row++){
            form.addView(label(groups[row],14,text));
            LinearLayout options=new LinearLayout(activity);
            for(int col=0;col<3;col++){
                int index=row*3+col,bit=1<<(8-index);
                CheckBox box=new CheckBox(activity);boxes[index]=box;
                box.setText(names[col]);box.setTextSize(12);box.setChecked((mode[0]&bit)!=0);
                box.setOnCheckedChangeListener((v,checked)->{
                    if(checked)mode[0]|=bit;else mode[0]&=~bit;
                    summary.setText(String.format(Locale.ROOT,"%03o",mode[0]));
                });
                options.addView(box,new LinearLayout.LayoutParams(0,-2,1));
            }
            form.addView(options);
        }
        LinearLayout presets=new LinearLayout(activity);
        for(int preset:new int[]{0600,0644,0700,0755}){
            TextView quick=button(String.format(Locale.ROOT,"%03o",preset),()->{
                for(int i=0;i<boxes.length;i++)boxes[i].setChecked((preset&(1<<(8-i)))!=0);
            });
            presets.addView(quick,new LinearLayout.LayoutParams(0,dp(48),1));
        }
        form.addView(presets);
        form.addView(label(tr("Права изменяются только для выбранного объекта. Для каталогов запуск разрешает вход внутрь.","Only the selected object is modified. Execute permission allows directory traversal."),12,muted));
        ScrollView scroll=new ScrollView(activity);scroll.addView(form);
        new FluxSftpUi.StyledBuilder(activity)
            .setTitle(tr("Права доступа","Permissions")).setView(scroll).setNegativeButton(tr("Отмена","Cancel"),null)
            .setPositiveButton(tr("Применить","Apply"),(d,w)->{
                final int selected=mode[0];
                if(selected==originalMode)return;
                new FluxSftpUi.StyledBuilder(activity)
                    .setTitle(tr("Изменить права?","Change permissions?"))
                    .setMessage(directory+"\n"+entry.name+"\n\n"+String.format(Locale.ROOT,"%03o → %03o",originalMode,selected))
                    .setNegativeButton(tr("Отмена","Cancel"),null)
                    .setPositiveButton(tr("Подтвердить","Confirm"),(dialog,which)->mutate(()->client.changePermissions(directory,entry,selected))).show();
            }).show();
    }

    private String fileExtension(FluxSftpClient.Entry e){int dot=e.name.lastIndexOf(46);return dot<0?"":e.name.substring(dot+1).toLowerCase(Locale.ROOT);}
    private int fileIcon(FluxSftpClient.Entry e){
        if(e.symlink)return com.termux.R.drawable.ic_flux_sftp_link;if(e.directory)return com.termux.R.drawable.ic_flux_ui_folder;
        switch(fileExtension(e)){
            case "png":case "jpg":case "jpeg":case "webp":case "gif":case "svg":return com.termux.R.drawable.ic_flux_sftp_image;
            case "zip":case "gz":case "xz":case "tar":case "7z":case "rar":case "deb":case "apk":return com.termux.R.drawable.ic_flux_sftp_archive;
            case "java":case "kt":case "py":case "js":case "ts":case "json":case "xml":case "sh":case "conf":case "yaml":case "yml":case "html":case "css":case "c":case "cpp":case "rs":return com.termux.R.drawable.ic_flux_sftp_code;
            default:return com.termux.R.drawable.ic_flux_sftp_file;
        }
    }
    private int fileTint(FluxSftpClient.Entry e){int icon=fileIcon(e);if(e.symlink)return 0xFF2DD4BF;if(e.directory)return 0xFFFBBF24;if(icon==com.termux.R.drawable.ic_flux_sftp_image)return 0xFFC084FC;if(icon==com.termux.R.drawable.ic_flux_sftp_code)return 0xFF60A5FA;if(icon==com.termux.R.drawable.ic_flux_sftp_archive)return 0xFFFB923C;return muted;}
    private String fileKind(FluxSftpClient.Entry e){return e.symlink?tr("Символическая ссылка","Symbolic link"):e.directory?tr("Папка","Folder"):tr("Файл","File");}
    private void fileMenuAction(LinearLayout body,AlertDialog dialog,String directory,String title,int icon,boolean danger,Runnable action){FluxSftpUi.menuAction(activity,body,title,icon,danger,()->{dialog.dismiss();if(!closed&&!busy&&ready&&directory.equals(path.getText().toString()))action.run();});}
    private void entryActions(FluxSftpClient.Entry e){
        if(closed||busy||!ready)return;
        final String directory=path.getText().toString();
        final boolean regular=!e.directory&&!e.symlink&&(e.permissions&0170000)==0100000;
        final boolean editable=!e.symlink&&FluxSftpClient.validMutationName(e.name)&&((e.permissions&0170000)==0100000||(e.permissions&0170000)==0040000);
        final boolean component=FluxSftpClient.validComponent(e.name);
        LinearLayout body=new LinearLayout(activity);FluxSftpUi.form(activity,body);body.setBackground(FluxSftpUi.shape(activity,bg,22));
        View handle=new View(activity);handle.setBackground(FluxSftpUi.shape(activity,0xFF475569,3));LinearLayout.LayoutParams handleParams=new LinearLayout.LayoutParams(dp(36),dp(4));handleParams.gravity=android.view.Gravity.CENTER_HORIZONTAL;handleParams.bottomMargin=dp(16);body.addView(handle,handleParams);
        LinearLayout summary=new LinearLayout(activity);summary.setGravity(android.view.Gravity.CENTER_VERTICAL);ImageView icon=FluxSftpUi.image(activity,fileIcon(e),fileTint(e));icon.setBackground(FluxSftpUi.shape(activity,surface,12));icon.setPadding(dp(12),dp(12),dp(12),dp(12));summary.addView(icon,new LinearLayout.LayoutParams(dp(52),dp(52)));
        LinearLayout title=new LinearLayout(activity);title.setOrientation(android.widget.LinearLayout.VERTICAL);title.setPadding(dp(12),0,0,0);TextView filename=label(e.name,17,text);filename.setTypeface(null,android.graphics.Typeface.BOLD);filename.setMaxLines(3);filename.setEllipsize(android.text.TextUtils.TruncateAt.END);title.addView(filename);title.addView(label(fileKind(e)+(regular?" · "+size(e.size):""),12,muted));summary.addView(title,new LinearLayout.LayoutParams(0,-2,1));body.addView(summary);
        LinearLayout metadata=FluxSftpUi.card(activity,body);LinearLayout.LayoutParams metadataParams=(LinearLayout.LayoutParams)metadata.getLayoutParams();metadataParams.topMargin=dp(12);metadata.setLayoutParams(metadataParams);metadata.addView(label(tr("Права доступа: ","Permissions: ")+Integer.toOctalString(e.permissions&0777),13,text));TextView modified=label(tr("Изменён: ","Modified: ")+java.text.DateFormat.getDateTimeInstance().format(new java.util.Date(Integer.toUnsignedLong(e.modified)*1000L)),12,muted);modified.setPadding(0,dp(6),0,0);metadata.addView(modified);
        AlertDialog dialog=new FluxSftpUi.StyledBuilder(activity).setView(FluxSftpUi.scroll(activity,body)).setNegativeButton(tr("Закрыть","Close"),null).create();
        if(regular&&component)fileMenuAction(body,dialog,directory,tr("Скачать файл","Download file"),com.termux.R.drawable.ic_flux_sftp_download,false,()->download(e));
        if(regular&&editable&&FluxImageSpec.supported(e.name))fileMenuAction(body,dialog,directory,tr("Просмотр фото","View image"),com.termux.R.drawable.ic_flux_sftp_image,false,()->previewImage(e));else if(regular&&editable)fileMenuAction(body,dialog,directory,tr("Открыть текст","Open text"),com.termux.R.drawable.ic_flux_sftp_code,false,()->previewFile(e));
        if(editable)fileMenuAction(body,dialog,directory,tr("Переименовать","Rename"),com.termux.R.drawable.ic_flux_sftp_rename,false,()->askName(tr("Новое имя","New name"),e.name,name->mutate(()->client.renameEntry(directory,e,name))));
        if(component)fileMenuAction(body,dialog,directory,tr("Копировать путь","Copy path"),com.termux.R.drawable.ic_flux_sftp_copy,false,()->{android.content.ClipboardManager clipboard=(android.content.ClipboardManager)activity.getSystemService(android.content.Context.CLIPBOARD_SERVICE);if(clipboard!=null){clipboard.setPrimaryClip(android.content.ClipData.newPlainText("SFTP path",directory+(directory.endsWith("/")?"":"/")+e.name));Toast.makeText(activity,tr("Путь скопирован","Path copied"),Toast.LENGTH_SHORT).show();}});
        if(editable){fileMenuAction(body,dialog,directory,tr("Права доступа","Permissions"),com.termux.R.drawable.ic_flux_sftp_shield,false,()->editPermissions(e));fileMenuAction(body,dialog,directory,tr("Удалить объект","Delete object"),com.termux.R.drawable.ic_flux_sftp_trash,true,()->new FluxSftpUi.StyledBuilder(activity).setTitle(tr("Удалить объект?","Delete object?")).setMessage(directory+"\\n"+e.name+"\\n\\n"+tr("Удаление необратимо. Каталог можно удалить только если он пуст.","Deletion is permanent. Only empty directories can be removed.")).setNegativeButton(tr("Отмена","Cancel"),null).setPositiveButton(tr("Удалить","Delete"),(x,y)->mutate(()->client.deleteEntry(directory,e))).show());}
        dialog.show();FluxSftpUi.style(activity,dialog);if(dialog.getWindow()!=null)dialog.getWindow().setGravity(android.view.Gravity.BOTTOM|android.view.Gravity.CENTER_HORIZONTAL);
    }
    private void select(FluxSftpClient.Entry e){if(busy||!ready||closed)return;if(e.directory&&!e.symlink&&FluxSftpClient.validComponent(e.name)){load(()->client.enter(e.name));return;}if(!e.symlink&&!e.directory&&(e.permissions&0170000)==0100000&&FluxSftpClient.validMutationName(e.name)&&FluxImageSpec.supported(e.name)){previewImage(e);return;}entryActions(e);}

    private void show(byte[] secret,byte[] jumpSecret){
        if(activity.fluxSftpBrowser!=null&&activity.fluxSftpBrowser!=this)activity.fluxSftpBrowser.destroyBrowser();
        activity.fluxSftpBrowser=this;
        screen=new FluxDialog(activity);screen.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        LinearLayout body=new LinearLayout(activity);body.setOrientation(LinearLayout.VERTICAL);body.setPadding(dp(14),dp(12),dp(14),dp(12));body.setBackgroundColor(bg);
        LinearLayout header=new LinearLayout(activity);header.setGravity(android.view.Gravity.CENTER_VERTICAL);
        TextView back=button("←",()->{if(transferCancel==null&&documentRequest==0)screen.dismiss();else Toast.makeText(activity,tr("Сначала завершите или отмените передачу","Finish or cancel the transfer first"),Toast.LENGTH_SHORT).show();});back.setContentDescription(tr("Закрыть SFTP","Close SFTP"));header.addView(back,new LinearLayout.LayoutParams(dp(48),dp(48)));
        TextView title=label(name,22,text);title.setSingleLine(true);title.setEllipsize(android.text.TextUtils.TruncateAt.END);title.setTypeface(null,android.graphics.Typeface.BOLD);title.setPadding(dp(12),0,dp(6),0);header.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        refresh=button("↻",()->{retryConnection();});refresh.setContentDescription(tr("Обновить","Refresh"));header.addView(refresh,new LinearLayout.LayoutParams(dp(48),dp(48)));LinearLayout.LayoutParams headerParams=new LinearLayout.LayoutParams(-1,-2);headerParams.bottomMargin=dp(12);body.addView(header,headerParams);FluxSftpUi.squareIcon(activity,back,com.termux.R.drawable.ic_flux_nav_back,text);FluxSftpUi.squareIcon(activity,refresh,com.termux.R.drawable.ic_flux_nav_refresh,accent);
        LinearLayout connectionCard=FluxSftpUi.card(activity,body);connectionCard.setPadding(dp(14),dp(10),dp(14),dp(10));
        status=label("",14,accent);status.setTypeface(null,android.graphics.Typeface.BOLD);status.setPadding(0,dp(4),0,dp(4));status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);LinearLayout connectionRow=new LinearLayout(activity);connectionRow.setGravity(android.view.Gravity.CENTER_VERTICAL);ImageView connectionIcon=FluxSftpUi.image(activity,com.termux.R.drawable.ic_flux_nav_server,accent);connectionIcon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);connectionRow.addView(connectionIcon,new LinearLayout.LayoutParams(dp(24),dp(24)));status.setPadding(dp(10),dp(4),dp(4),dp(4));connectionRow.addView(status,new LinearLayout.LayoutParams(0,-2,1));connectionCard.addView(connectionRow,new LinearLayout.LayoutParams(-1,-2));
        progress=new ProgressBar(activity,null,android.R.attr.progressBarStyleHorizontal);progress.setIndeterminate(true);progress.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(accent));progress.setProgressTintList(android.content.res.ColorStateList.valueOf(accent));progress.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFF2A3535));LinearLayout.LayoutParams progressParams=new LinearLayout.LayoutParams(-1,dp(4));progressParams.topMargin=dp(6);progressParams.bottomMargin=dp(6);connectionCard.addView(progress,progressParams);
        connectionRetry=FluxSftpUi.action(activity,tr("Повторить подключение","Reconnect"),()->{if(closed||busy)return;retryConnection();});connectionRetry.setVisibility(View.GONE);LinearLayout.LayoutParams retryParams=new LinearLayout.LayoutParams(-1,dp(48));retryParams.topMargin=dp(12);connectionCard.addView(connectionRetry,retryParams);
        workspaceButton=FluxSftpUi.action(activity,tr("Управление сервером","Server workspace"),()->{if(closed||busy||!ready||client==null)return;workspacePanel=FluxWorkspacePanel.show(activity,client,worker);});workspaceButton.setVisibility(View.GONE);workspaceButton.setText(tr("Управление","Manage"));workspaceButton.setContentDescription(tr("Управление сервером","Server workspace"));workspaceButton.setTextSize(12);workspaceButton.setPadding(dp(10),0,dp(10),0);LinearLayout.LayoutParams workspaceParams=new LinearLayout.LayoutParams(-2,dp(48));workspaceParams.leftMargin=dp(8);connectionRow.addView(workspaceButton,workspaceParams);
        cancelTransfer=button(tr("Отменить скачивание","Cancel download"),()->{
            if(transferCancel!=null){
                transferCancel.set(true);cancelTransfer.setEnabled(false);
                cancelTransfer.setText(tr("Отмена…","Cancelling…"));
                status.setText(tr("Отмена передачи…","Cancelling transfer…"));
            }
        });
        cancelTransfer.setTextColor(0xFFFCA5A5);cancelTransfer.setBackground(FluxSftpUi.ripple(activity,0xFF451F2B));cancelTransfer.setTextSize(13);cancelTransfer.setVisibility(View.GONE);LinearLayout.LayoutParams cancelParams=new LinearLayout.LayoutParams(-1,dp(48));cancelParams.bottomMargin=dp(8);body.addView(cancelTransfer,cancelParams);
        LinearLayout location=new LinearLayout(activity);location.setGravity(android.view.Gravity.CENTER_VERTICAL);location.setBackground(FluxSftpUi.shape(activity,surface,16));
        up=button("↑",()->load(()->client.parent()));up.setContentDescription(tr("На уровень выше","Parent directory"));FluxSftpUi.squareIcon(activity,up,com.termux.R.drawable.ic_flux_sftp_up,accent);location.addView(up,new LinearLayout.LayoutParams(dp(48),dp(48)));
        path=label("—",14,accent);path.setTypeface(android.graphics.Typeface.MONOSPACE);path.setPadding(dp(12),dp(8),dp(6),dp(8));path.setTextIsSelectable(true);location.addView(path,new LinearLayout.LayoutParams(0,-2,1));body.addView(location);
        search=new EditText(activity);search.setSingleLine(true);search.setHint(tr("Поиск файлов","Search files"));search.setTextColor(text);search.setHintTextColor(muted);search.setPadding(dp(12),0,dp(12),0);search.setBackground(shape(surface));FluxSftpUi.actionIcon(activity,search,com.termux.R.drawable.ic_flux_nav_search,muted,false);LinearLayout.LayoutParams searchParams=new LinearLayout.LayoutParams(-1,dp(48));searchParams.topMargin=dp(8);body.addView(search,searchParams);
        LinearLayout filterBar=new LinearLayout(activity);filterBar.setGravity(android.view.Gravity.CENTER_VERTICAL);filterBar.setPadding(dp(4),dp(6),0,dp(6));
        counter=label("",12,muted);counter.setMaxLines(2);filterBar.addView(counter,new LinearLayout.LayoutParams(0,-2,1));
        sortButton=FluxSftpUi.action(activity,sortShort(),this::chooseSort);sortButton.setTextSize(12);sortButton.setPadding(dp(10),0,dp(10),0);filterBar.addView(sortButton,new LinearLayout.LayoutParams(-2,dp(48)));
        hiddenButton=FluxSftpUi.action(activity,tr("Скрытые: да","Hidden: on"),()->{showHidden=!showHidden;filter();});hiddenButton.setTextSize(12);hiddenButton.setPadding(dp(10),0,dp(10),0);LinearLayout.LayoutParams hiddenParams=new LinearLayout.LayoutParams(-2,dp(48));hiddenParams.leftMargin=dp(6);filterBar.addView(hiddenButton,hiddenParams);body.addView(filterBar);
        list=new ListView(activity);list.setBackgroundColor(bg);list.setDivider(new android.graphics.drawable.ColorDrawable(bg));list.setDividerHeight(dp(6));list.setClipToPadding(false);
        adapter=new BaseAdapter(){
            public int getCount(){return filtered.size();}
            public Object getItem(int position){return filtered.get(position);}
            public long getItemId(int position){return position;}
            public View getView(int position,View convert,android.view.ViewGroup parent){
                FluxSftpClient.Entry e=filtered.get(position);
                LinearLayout row=new LinearLayout(activity);row.setGravity(android.view.Gravity.CENTER_VERTICAL);row.setPadding(dp(12),dp(10),dp(12),dp(10));row.setMinimumHeight(dp(68));row.setBackground(FluxSftpUi.ripple(activity,surface));row.setDescendantFocusability(android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS);
                ImageView icon=FluxSftpUi.image(activity,fileIcon(e),fileTint(e));icon.setBackground(FluxSftpUi.shape(activity,palette.elevated,12));icon.setPadding(dp(9),dp(9),dp(9),dp(9));row.addView(icon,new LinearLayout.LayoutParams(dp(42),dp(42)));bindThumbnail(icon,e);
                LinearLayout info=new LinearLayout(activity);info.setOrientation(LinearLayout.VERTICAL);info.setPadding(dp(12),0,dp(8),0);
                TextView filename=label(e.name,15,text);filename.setMaxLines(2);filename.setEllipsize(android.text.TextUtils.TruncateAt.END);info.addView(filename);
                info.addView(label(e.symlink?tr("Ссылка","Link"):e.directory?tr("Каталог","Directory"):size(e.size),12,muted));row.addView(info,new LinearLayout.LayoutParams(0,-2,1));TextView more=label("",20,muted);FluxSftpUi.actionIcon(activity,more,com.termux.R.drawable.ic_flux_sftp_more,muted,false);more.setGravity(android.view.Gravity.CENTER);more.setBackground(FluxSftpUi.ripple(activity,surface));more.setContentDescription(tr("Действия файла: ","File actions: ")+e.name);more.setFocusable(false);more.setOnClickListener(v->entryActions(e));row.addView(more,new LinearLayout.LayoutParams(dp(48),dp(48)));return row;
            }
        };
        list.setAdapter(adapter);list.setOnItemClickListener((parent,view,position,id)->{if(position>=0&&position<filtered.size())select(filtered.get(position));});list.setOnItemLongClickListener((parent,view,position,id)->{if(position>=0&&position<filtered.size())entryActions(filtered.get(position));return true;});body.addView(list,new LinearLayout.LayoutParams(-1,0,1));
        search.addTextChangedListener(new android.text.TextWatcher(){public void beforeTextChanged(CharSequence s,int start,int count,int after){}public void onTextChanged(CharSequence s,int start,int before,int count){filter();}public void afterTextChanged(android.text.Editable e){}});
        LinearLayout fileActions=new LinearLayout(activity);fileActions.setGravity(android.view.Gravity.CENTER_VERTICAL);fileActions.setPadding(0,dp(10),0,0);fileActions.setBackgroundColor(bg);
        uploadButton=button(tr("Загрузить","Upload"),this::chooseUpload);uploadButton.setContentDescription(tr("Загрузить файл на сервер","Upload file to server"));uploadButton.setTextSize(12);uploadButton.setBackground(FluxSftpUi.ripple(activity,0xFF15271F));FluxSftpUi.compactButton(activity,uploadButton,com.termux.R.drawable.ic_flux_sftp_upload,accent);
        fileActions.addView(uploadButton,new LinearLayout.LayoutParams(0,dp(52),1));
        exportButton=button(tr("Экспорт","Export"),this::chooseExport);exportButton.setContentDescription(tr("Экспорт в память телефона","Export to phone storage"));exportButton.setTextSize(12);exportButton.setBackground(FluxSftpUi.ripple(activity,palette.elevated));FluxSftpUi.compactButton(activity,exportButton,com.termux.R.drawable.ic_flux_sftp_download,accent);
        LinearLayout.LayoutParams exportParams=new LinearLayout.LayoutParams(0,dp(52),1);exportParams.leftMargin=dp(4);fileActions.addView(exportButton,exportParams);
        mkdirButton=button(tr("Папка","Folder"),this::createFolder);mkdirButton.setContentDescription(tr("Создать удалённый каталог","Create remote directory"));mkdirButton.setTextSize(12);mkdirButton.setBackground(FluxSftpUi.ripple(activity,palette.elevated));FluxSftpUi.compactButton(activity,mkdirButton,com.termux.R.drawable.ic_flux_sftp_folder_add,accent);
        LinearLayout.LayoutParams mkdirParams=new LinearLayout.LayoutParams(0,dp(52),1);mkdirParams.leftMargin=dp(4);fileActions.addView(mkdirButton,mkdirParams);body.addView(fileActions);

        body.setFocusableInTouchMode(true);body.requestFocus();screen.setContentView(body);screen.setOnDismissListener(d->close());screen.show();FluxUiMotion.enter(header);FluxUiMotion.enter(fileActions);
        android.view.Window w=screen.getWindow();if(w!=null){w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(bg));w.setLayout(-1,-1);w.setStatusBarColor(bg);w.setNavigationBarColor(bg);w.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN|android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);}
        FluxSftpUi.safeFullscreen(w,body);
        filter();connectWithSecrets(secret,jumpSecret);
    }

    void destroyBrowser(){
        close();
        if(screen!=null&&screen.isShowing())screen.dismiss();
    }

    private void close(){
        if(closed)return;closed=true;cancelThumbnail();thumbnailHandler.removeCallbacksAndMessages(null);thumbnailGeneration++;thumbnails.evictAll();thumbnailAttempted.clear();if(largeEditor!=null){largeEditor.destroy();largeEditor=null;}if(imageViewer!=null){imageViewer.destroy();imageViewer=null;}if(codeEditor!=null){codeEditor.destroy();codeEditor=null;}if(workspacePanel!=null){workspacePanel.close();workspacePanel=null;}
        documentRequest=0;pendingExport=null;
        if(activity.fluxSftpBrowser==this)activity.fluxSftpBrowser=null;
        if(transferCancel!=null)transferCancel.set(true);
        worker.execute(()->{if(client!=null){client.close();client=null;}});worker.shutdown();
    }
 private File independentJumpAgent;
 private boolean independentJumpAgentSet;
 public FluxSftpBrowser withJumpAgent(File socket){independentJumpAgent=socket;independentJumpAgentSet=true;return this;}
 private File jumpAgentSocket(){return independentJumpAgentSet?independentJumpAgent:agentSocket;}
}
