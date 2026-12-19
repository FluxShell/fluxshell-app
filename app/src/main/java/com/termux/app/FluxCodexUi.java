package com.termux.app;
import androidx.appcompat.app.AlertDialog;
import android.os.*;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import org.json.JSONObject;
import java.util.Locale;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
final class FluxCodexUi {
    private static FluxCodexUi activeSession;
    private FluxUi.Screen sessionScreen;
    private boolean screenAttached;
    private int savedScrollY;
    private boolean followOnReturn=true;
    static boolean reopen(TermuxActivity activity){
        FluxCodexUi current=activeSession;
        if(current==null||current.a!=activity||!current.visible()||current.sessionScreen==null)return false;
        if(current.sessionScreen.dialog.isShowing())return true;
        current.sessionScreen.show();
        current.screenAttached=current.sessionScreen.dialog.isShowing();
        if(current.screenAttached){current.updateSendState();if(current.followOnReturn)current.followAnswer(true);else current.scroll.post(()->current.scroll.scrollTo(0,current.savedScrollY));return true;}
        current.close();return false;
    }
    static void destroyFor(TermuxActivity activity){
        FluxCodexUi current=activeSession;
        if(current!=null&&current.a==activity){
            current.close();
            if(current.sessionScreen!=null)current.sessionScreen.dialog.dismiss();
        }
    }
    private void confirmEndSession(){
        if(!visible())return;
        new FluxSftpUi.StyledBuilder(a).setTitle(tr("Завершить AI-сессию","End AI session")).setMessage(tr("Соединение с Codex будет закрыто. Текущий контекст и несохранённая переписка будут потеряны. Выполняемая задача может быть прервана.","The Codex connection will close. Current context and unsaved conversation will be lost. A running task may be interrupted.")).setNegativeButton(android.R.string.cancel,null).setPositiveButton(tr("Завершить","End"),(dialog,which)->{close();if(sessionScreen!=null)sessionScreen.dialog.dismiss();}).show();
    }
    private final TermuxActivity a;
    private final FluxSftpClient connection;
    private final int timeout;
    private final String historyScope;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final AtomicBoolean closed=new AtomicBoolean();
    private final Handler main=new Handler(Looper.getMainLooper());
    private final StringBuilder pending=new StringBuilder();
    private boolean scheduled;
    private volatile FluxCodexClient client;
    private String outcome="";
    private FluxUi design;
    private LinearLayout conversation;
    private TextView activeAnswer;
    private io.noties.markwon.Markwon markdown;
    private final java.util.Map<TextView,String> rawMessages=new java.util.WeakHashMap<>();
    private void copyMessage(String value){
        if(value==null||value.isEmpty())return;
        android.content.ClipboardManager cb=(android.content.ClipboardManager)a.getSystemService(android.content.Context.CLIPBOARD_SERVICE);
        if(cb==null)return;
        android.content.ClipData clip=android.content.ClipData.newPlainText("Flux AI",value);
        if(android.os.Build.VERSION.SDK_INT>=33){android.os.PersistableBundle extras=new android.os.PersistableBundle();extras.putBoolean("android.content.extra.IS_SENSITIVE",true);clip.getDescription().setExtras(extras);}
        cb.setPrimaryClip(clip);Toast.makeText(a,tr("Скопировано","Copied"),Toast.LENGTH_SHORT).show();
    }
    private void renderMarkdown(TextView view,String value){
        if(markdown==null)markdown=io.noties.markwon.Markwon.create(a);
        android.text.SpannableString rendered=new android.text.SpannableString(markdown.render(markdown.parse(value)));
        for(android.text.style.ClickableSpan span:rendered.getSpans(0,rendered.length(),android.text.style.ClickableSpan.class))rendered.removeSpan(span);
        view.setText(rendered);view.setMovementMethod(null);view.setTextIsSelectable(true);
    }
    private void renderCode(LinearLayout card,org.commonmark.node.FencedCodeBlock block){
        LinearLayout panel=new LinearLayout(a);panel.setOrientation(LinearLayout.VERTICAL);panel.setPadding(dp(10),dp(8),dp(10),dp(10));panel.setBackground(design.shape(design.p.background,10));spacedView(card,panel,-2);
        LinearLayout bar=new LinearLayout(a);bar.setGravity(Gravity.CENTER_VERTICAL);panel.addView(bar);
        String code=block.getLiteral();String info=block.getInfo();if(info==null||info.trim().isEmpty())info="code";if(info.length()>40)info=info.substring(0,40);
        bar.addView(design.text(info,12,design.p.muted),new LinearLayout.LayoutParams(0,-2,1));
        Button copy=iconButton(com.termux.R.drawable.ic_flux_sftp_copy,tr("Копировать код","Copy code"),()->copyMessage(code));bar.addView(copy,new LinearLayout.LayoutParams(dp(44),dp(44)));
        HorizontalScrollView horizontal=new HorizontalScrollView(a);horizontal.setFillViewport(false);panel.addView(horizontal,new LinearLayout.LayoutParams(-1,-2));
        TextView body=design.text(code,13,design.p.text);body.setTypeface(android.graphics.Typeface.MONOSPACE);body.setTextIsSelectable(true);body.setHorizontallyScrolling(true);body.setPadding(0,dp(8),0,0);horizontal.addView(body,new android.widget.FrameLayout.LayoutParams(-2,-2));
    }
    private void finishAnswer(){
        flushAnswer();TextView view=activeAnswer;if(view==null)return;String raw=rawMessages.get(view);if(raw==null||raw.isEmpty())return;
        try{
            if(markdown==null)markdown=io.noties.markwon.Markwon.create(a);
            org.commonmark.node.Node document=markdown.parse(raw);
            java.util.ArrayList<org.commonmark.node.Node> nodes=new java.util.ArrayList<>();
            boolean hasCode=false;for(org.commonmark.node.Node node=document.getFirstChild();node!=null;node=node.getNext()){nodes.add(node);if(node instanceof org.commonmark.node.FencedCodeBlock)hasCode=true;}
            if(!hasCode||nodes.size()>100){renderMarkdown(view,raw);return;}
            LinearLayout card=(LinearLayout)view.getParent();LinearLayout rendered=new LinearLayout(a);rendered.setOrientation(LinearLayout.VERTICAL);
            for(org.commonmark.node.Node node:nodes){
                if(node instanceof org.commonmark.node.FencedCodeBlock){renderCode(rendered,(org.commonmark.node.FencedCodeBlock)node);continue;}
                TextView text=design.text("",15,design.p.text);text.setLineSpacing(dp(4),1f);
                android.text.SpannableString spans=new android.text.SpannableString(markdown.render(node));
                for(android.text.style.ClickableSpan span:spans.getSpans(0,spans.length(),android.text.style.ClickableSpan.class))spans.removeSpan(span);
                text.setText(spans);text.setMovementMethod(null);text.setTextIsSelectable(true);spacedView(rendered,text,-2);
            }
            card.addView(rendered);view.setVisibility(View.GONE);
        }catch(RuntimeException e){view.setVisibility(View.VISIBLE);view.setText(raw);}
    }

    private TextView messageCard(String title,String content,boolean user){
        LinearLayout card=new LinearLayout(a);card.setOrientation(LinearLayout.VERTICAL);card.setPadding(dp(12),dp(4),dp(12),dp(10));card.setBackground(design.shape(user?design.p.elevated:design.p.background,18));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.topMargin=dp(6);lp.bottomMargin=dp(2);if(user)lp.leftMargin=dp(36);
        TextView heading=design.text(title,13,user?design.p.secondary:design.p.primary);heading.setTypeface(null,android.graphics.Typeface.BOLD);heading.setPadding(0,0,0,dp(2));LinearLayout header=new LinearLayout(a);header.setGravity(Gravity.CENTER_VERTICAL);card.addView(header);header.addView(heading,new LinearLayout.LayoutParams(0,-2,1));
        TextView body=design.text(content,15,design.p.text);body.setTextIsSelectable(true);body.setLineSpacing(dp(4),1f);card.addView(body);rawMessages.put(body,content);Button copy=iconButton(com.termux.R.drawable.ic_flux_sftp_copy,tr("Копировать сообщение","Copy message"),()->copyMessage(rawMessages.get(body)));header.addView(copy,new LinearLayout.LayoutParams(dp(44),dp(44)));
        conversation.addView(card,lp);while(conversation.getChildCount()>40)conversation.removeViewAt(0);return body;
    }
    private void beginMessage(String text){
        flushAnswer();messageCard(tr("Вы","You"),text,true);activeAnswer=messageCard("Codex","",false);
        rememberText("\n"+tr("Вы: ","You: ")+text+"\n\nCodex: ");followAnswer(true);
    }
    private void rememberText(String text){if(recordHistory){synchronized(historyText){historyText.append(text);int excess=historyText.length()-FluxCodexHistoryEntry.MAX_TEXT;if(excess>0){if(Character.isLowSurrogate(historyText.charAt(excess)))excess++;historyText.delete(0,excess);}}}}
    private void flushAnswer(){String chunk;synchronized(pending){chunk=pending.toString();pending.setLength(0);scheduled=false;}if(!visible()||activeAnswer==null||chunk.isEmpty())return;String previous=rawMessages.get(activeAnswer);String all=(previous==null?"":previous)+chunk;int start=Math.max(0,all.length()-100000);if(start>0&&Character.isLowSurrogate(all.charAt(start)))start++;String raw=all.substring(start);rawMessages.put(activeAnswer,raw);boolean follow=nearBottom();activeAnswer.setText(raw);followAnswer(follow);}

    private String errorCategory="";
    private String friendlyError(){switch(errorCategory){
        case "sessionBudgetExceeded":return tr("Лимит диалога исчерпан. Создайте новый диалог.","Conversation budget exhausted. Start a new conversation.");
        case "usageLimitExceeded":return tr("Лимит Codex исчерпан. Дождитесь восстановления.","Codex usage limit reached. Wait for reset.");
        case "rateLimitExceeded":return tr("Слишком много запросов. Повторите позже.","Too many requests. Try again later.");
        case "unauthorized":return tr("Требуется авторизация Codex на сервере.","Codex authorization required on server.");
        case "sandboxError":return tr("Ошибка изолированной среды Codex.","Codex sandbox error.");
        case "modelNotFound":return tr("Модель недоступна.","Model unavailable.");
        case "contextWindowExceeded":return tr("Превышен размер контекста.","Context window exceeded.");
        case "serverOverloaded":case "policyCapacityUnavailable":return tr("Сервис временно перегружен.","Service temporarily overloaded.");
        case "responseStreamDisconnected":case "responseStreamConnectionFailed":case "responseTooManyFailedAttempts":case "httpConnectionFailed":return tr("Соединение с сервисом прервано.","Service connection interrupted.");
        case "badRequest":return tr("Сервер отклонил запрос.","Server rejected the request.");
        default:return tr("Codex не смог завершить запрос.","Codex could not complete the request.");
    }}

    private final java.util.Map<String,StringBuilder> streamedMessages=new java.util.HashMap<>();
    private int streamedSize;
    private void updateControlAppearance(){for(Button b:new Button[]{send,stop,accountButton,historyButton,diffButton,directoryButton,newDialogButton,effortButton,activityToggle,refreshButton,settingsToggle})if(b!=null)b.setAlpha(b.isEnabled()?1f:0.45f);if(stop!=null)stop.setVisibility(stop.isEnabled()?View.VISIBLE:View.GONE);}
    private final java.util.Set<String> completedMessages=new java.util.HashSet<>();
    private void captureError(JSONObject error){if(error==null)return;Object info=error.opt("codexErrorInfo");String code=info instanceof String?(String)info:"";if(info instanceof JSONObject){java.util.Iterator<String> keys=((JSONObject)info).keys();if(keys.hasNext())code=keys.next();}String allowed="usageLimitExceeded sessionBudgetExceeded rateLimitExceeded contextWindowExceeded sandboxError unauthorized badRequest modelNotFound serverOverloaded internalServerError responseStreamDisconnected responseStreamConnectionFailed responseTooManyFailedAttempts httpConnectionFailed policyCapacityUnavailable other";errorCategory=java.util.Arrays.asList(allowed.split(" ")).contains(code)?code:"unknown";}
    private void completedMessage(JSONObject item){if(item==null||!"agentMessage".equals(item.optString("type")))return;String id=item.optString("id");if(id.isEmpty()||id.length()>1024||completedMessages.size()>=1024||!completedMessages.add(id))return;String full=item.optString("text");StringBuilder prefix=streamedMessages.remove(id);if(prefix==null)append(full);else{streamedSize-=prefix.length();if(full.startsWith(prefix.toString()))append(full.substring(prefix.length()));}}
    private Button accountButton,effortButton,settingsToggle,refreshButton;
    private LinearLayout settingsPanel;
    private TextView compactLimits,quotaNotice;
    private void updateQuotaNotice(){
        if(quotaNotice==null)return;
        String message=sessionBudgetBlocked?tr("Лимит диалога исчерпан. Создайте новый диалог.","Conversation budget exhausted. Start a new conversation."):quotaBlocked?tr("Отправка недоступна: проверьте лимиты Codex.","Sending unavailable: check Codex limits."):selectedModel==null?tr("Выберите доступную модель.","Select an available model."):"";
        quotaNotice.setText(message);quotaNotice.setVisibility(message.isEmpty()?View.GONE:View.VISIBLE);
    }

    private boolean settingsExpanded=false;
    private FluxUi.Screen settingsScreen;
    private Button iconButton(int resource,String description,Runnable action){
        Button b=new androidx.appcompat.widget.AppCompatButton(a){
            @Override protected void onDraw(android.graphics.Canvas canvas){
                super.onDraw(canvas);
                android.graphics.drawable.Drawable icon=androidx.core.content.ContextCompat.getDrawable(a,resource);
                if(icon==null)return;
                icon=icon.mutate();icon.setTint(design.p.text);
                int size=dp(20),left=(getWidth()-size)/2,top=(getHeight()-size)/2;
                icon.setBounds(left,top,left+size,top+size);icon.draw(canvas);
            }
        };
        b.setText("");b.setContentDescription(description);b.setAllCaps(false);
        b.setMinWidth(0);b.setMinimumWidth(0);b.setMinHeight(0);b.setMinimumHeight(0);
        b.setPadding(0,0,0,0);b.setGravity(Gravity.CENTER);b.setBackgroundTintList(null);
        b.setBackground(design.ripple(design.p.background));b.setOnClickListener(v->action.run());
        return b;
    }
    private void showSettings(){
        if(!visible()||!screenAttached||settingsPanel==null)return;
        if(settingsScreen!=null&&settingsScreen.dialog.isShowing())return;
        settingsScreen=design.screen(tr("Настройки Flux AI","Flux AI settings"));
        if(settingsPanel.getParent() instanceof android.view.ViewGroup)((android.view.ViewGroup)settingsPanel.getParent()).removeView(settingsPanel);
        settingsPanel.setVisibility(View.VISIBLE);
        settingsScreen.body.addView(settingsPanel,new LinearLayout.LayoutParams(-1,-2));
        settingsScreen.action(tr("Готово","Done"),true,()->settingsScreen.dialog.dismiss());
        settingsScreen.dialog.setOnDismissListener(d->{settingsExpanded=false;updateSettingsTitle();});
        settingsExpanded=true;settingsScreen.show();
    }
    private boolean nearBottom(){
        if(scroll==null||scroll.getChildCount()==0)return true;
        return scroll.getChildAt(0).getHeight()-scroll.getHeight()-scroll.getScrollY()<=dp(100);
    }
    private void followAnswer(boolean follow){
        if(follow&&scroll!=null)scroll.post(()->{if(visible()&&screenAttached&&scroll.getChildCount()>0)scroll.scrollTo(0,Math.max(0,scroll.getChildAt(0).getHeight()-scroll.getHeight()));});
    }
    private void setSettingsExpanded(boolean expanded){
        settingsExpanded=expanded;
        if(expanded)showSettings();else if(settingsScreen!=null&&settingsScreen.dialog.isShowing())settingsScreen.dialog.dismiss();
        updateSettingsTitle();
    }
    private void updateSettingsTitle(){
        if(settingsToggle==null)return;
        String model=selectedModel==null?tr("Настройки Flux AI","Flux AI settings"):selectedModel.name;
        if(selectedEffort!=null)model+=" · "+effortLabel(selectedEffort);
        settingsToggle.setText(model+" ▾");
    }
    private void updateCompactLimits(FluxCodexAccount.Limits limits){
        if(compactLimits==null)return;
        if(limits==null){compactLimits.setText(tr("Лимиты недоступны","Limits unavailable"));return;}
        String primary=limits.primary==null?"—":limits.primary.remaining+"%";
        String secondary=limits.secondary==null?"—":limits.secondary.remaining+"%";
        compactLimits.setText(tr("Основной: ","Primary: ")+primary+"  ·  "+tr("Доп.: ","Secondary: ")+secondary);
        compactLimits.setTextColor(Boolean.FALSE.equals(limits.allowed)?design.p.warning:design.p.muted);
    }

    private TextView accountSummary;
    private LinearLayout limitCards;
    private java.util.List<FluxCodexAccount.Model> catalog=java.util.Collections.emptyList();
    private FluxCodexAccount.Model selectedModel;
    private String selectedEffort;
    private boolean accountLoading,taskRunning,historyBusy,resettingThread;
    private boolean quotaBlocked=true,sessionBudgetBlocked=false;
    private boolean choiceOpen;
    private Button newDialogButton;
    private final Runnable quotaRefresh=this::refreshQuota;
    private boolean idleUi(){return visible()&&!accountLoading&&!taskRunning&&!historyBusy&&!resettingThread&&!choiceOpen&&!directoryOpen&&!directoryLoading;}
    private void updateSendState(){if(send!=null){boolean idle=idleUi();send.setEnabled(idle&&!quotaBlocked&&!sessionBudgetBlocked&&selectedModel!=null);newDialogButton.setEnabled(idle);if(refreshButton!=null)refreshButton.setEnabled(idle);accountButton.setEnabled(idle);effortButton.setEnabled(idle&&selectedModel!=null&&!selectedModel.efforts.isEmpty());updateControlAppearance();}}
    private void applyQuota(FluxCodexAccount.Limits limits){quotaBlocked=limits==null||!Boolean.TRUE.equals(limits.allowed);renderLimits(limits);updateQuotaNotice();updateSendState();}
    private void scheduleQuota(){main.removeCallbacks(quotaRefresh);if(visible())main.postDelayed(quotaRefresh,60000);}
    private void metadataFailure(Exception error){
        if(!visible())return;
        accountLoading=false;quotaBlocked=true;updateCompactLimits(null);updateQuotaNotice();
        if(error instanceof FluxCodexClient.RpcException){
            accountSummary.setText(tr("Данные Codex временно недоступны","Codex metadata temporarily unavailable"));
            accountButton.setEnabled(true);updateSendState();scheduleQuota();
        }else{
            accountSummary.setText(tr("Соединение прервано. Переподключитесь к серверу.","Connection interrupted. Reconnect to server."));
            close();accountButton.setEnabled(false);directoryButton.setEnabled(false);historyButton.setEnabled(false);updateSendState();
        }
    }
    private void refreshQuota(){if(!idleUi()){scheduleQuota();return;}accountLoading=true;updateSendState();worker.execute(()->{try{FluxCodexAccount.Limits limits=FluxCodexAccount.limits(ensureClient().readRateLimits());main.post(()->{if(!visible())return;accountLoading=false;applyQuota(limits);scheduleQuota();});}catch(Exception e){main.post(()->metadataFailure(e));}});}

    private FluxCodexClient ensureClient() throws Exception {
        if(closed.get())throw new java.io.IOException("Session closed");
        if(client==null){FluxCodexClient c=new FluxCodexClient(connection.openCodexTransport(timeout),this::event);c.setApprovalHandler(this::decideApproval);client=c;if(closed.get()){c.close();throw new java.io.IOException("Session closed");}try{c.initialize();}catch(Exception e){client=null;c.close();throw new java.io.IOException("Codex initialization failed");}}
        return client;
    }
    private String durationText(long minutes){if(minutes>=1440&&minutes%1440==0)return minutes/1440+tr(" дн."," days");if(minutes>=60&&minutes%60==0)return minutes/60+tr(" ч."," h");return minutes+tr(" мин"," min");}
    private String effortLabel(String effort){if(effort==null)return "";switch(effort){case "low":return tr("Низкий","Low");case "medium":return tr("Средний","Medium");case "high":return tr("Высокий","High");case "xhigh":return tr("Очень высокий","Extra high");case "max":return tr("Максимальный","Maximum");case "ultra":return tr("Ультра","Ultra");default:return effort;}}
    private String limitText(String title,FluxCodexAccount.Window w){
        if(w==null)return title+": "+tr("Нет данных","Unavailable");
        String value=title+": "+w.remaining+"% "+tr("осталось","remaining");
        if(w.duration>0)value+=" / "+durationText(w.duration);
        if(w.resetsAt>0&&w.resetsAt<Long.MAX_VALUE/1000)value+="\n"+tr("Сброс: ","Reset: ")+java.text.DateFormat.getDateTimeInstance().format(new java.util.Date(w.resetsAt*1000));
        return value;
    }
    private void renderLimit(String title,FluxCodexAccount.Window w){
        LinearLayout card=new LinearLayout(a);card.setOrientation(LinearLayout.VERTICAL);card.setPadding(dp(10),dp(6),dp(10),dp(6));card.setBackground(design.shape(design.p.surface,12));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.topMargin=dp(6);limitCards.addView(card,lp);
        if(w==null){card.addView(design.text(title+": "+tr("Нет данных","Unavailable"),13,design.p.muted));return;}
        LinearLayout row=new LinearLayout(a);row.setGravity(Gravity.CENTER_VERTICAL);card.addView(row);
        row.addView(design.text(title+(w.duration>0?" / "+durationText(w.duration):""),13,design.p.text),new LinearLayout.LayoutParams(0,-2,1));
        int color=w.remaining==0?design.p.error:w.remaining<=20?design.p.warning:design.p.primary;
        row.addView(design.text(w.remaining+"%",15,color));
        ProgressBar bar=new ProgressBar(a,null,android.R.attr.progressBarStyleHorizontal);bar.setMax(100);bar.setProgress(w.remaining);bar.setProgressTintList(android.content.res.ColorStateList.valueOf(color));bar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(design.p.elevated));LinearLayout.LayoutParams bp=new LinearLayout.LayoutParams(-1,dp(5));bp.topMargin=dp(4);bp.bottomMargin=dp(4);card.addView(bar,bp);
        if(w.resetsAt>0&&w.resetsAt<Long.MAX_VALUE/1000)card.addView(design.text(tr("Восстановление: ","Reset: ")+java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM,java.text.DateFormat.SHORT).format(new java.util.Date(w.resetsAt*1000)),12,design.p.muted));
    }
    private void renderLimits(FluxCodexAccount.Limits limits){
        updateCompactLimits(limits);limitCards.removeAllViews();
        if(limits==null){accountSummary.setText(tr("Лимиты недоступны","Limits unavailable"));return;}
        accountSummary.setText(Boolean.FALSE.equals(limits.allowed)?tr("Использование ограничено сервером","Usage restricted by server"):tr("Лимиты Codex","Codex limits"));
        renderLimit(tr("Основной","Primary"),limits.primary);renderLimit(tr("Дополнительный","Secondary"),limits.secondary);
    }
    private android.content.SharedPreferences modelPreferences(){return a.getSharedPreferences("flux_ai_model_settings_v1",android.content.Context.MODE_PRIVATE);}
    private void saveModelSelection(){
        if(historyScope==null||selectedModel==null)return;
        modelPreferences().edit().putString(historyScope+".model",selectedModel.id).putString(historyScope+".effort",selectedEffort==null?"":selectedEffort).apply();
    }
    private void restoreModelSelection(){
        String wanted=selectedModel==null?"":selectedModel.id;
        String effort=selectedEffort;
        if(wanted.isEmpty()&&historyScope!=null){wanted=modelPreferences().getString(historyScope+".model","");effort=modelPreferences().getString(historyScope+".effort","");}
        FluxCodexAccount.Model match=null;
        for(FluxCodexAccount.Model m:catalog)if(m.id.equals(wanted)){match=m;break;}
        if(match==null)for(FluxCodexAccount.Model m:catalog)if(m.isDefault){match=m;break;}
        if(match==null&&!catalog.isEmpty())match=catalog.get(0);
        selectedModel=match;selectedEffort=null;
        if(match!=null){if(match.id.equals(wanted)&&match.efforts.contains(effort))selectedEffort=effort;else if(match.efforts.contains(match.defaultEffort))selectedEffort=match.defaultEffort;}
        updateAccountButton();
    }
    private void updateAccountButton(){accountButton.setText(selectedModel==null?tr("Модель","Model"):selectedModel.name);if(effortButton!=null)effortButton.setText(selectedEffort==null?tr("Рассуждение","Reasoning"):effortLabel(selectedEffort));updateSettingsTitle();}
    private LinearLayout compactRow(LinearLayout parent){
        LinearLayout row=new LinearLayout(a);row.setOrientation(LinearLayout.HORIZONTAL);row.setGravity(Gravity.CENTER_VERTICAL);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.topMargin=dp(8);parent.addView(row,lp);return row;
    }
    private void compactCell(LinearLayout row,View child,float weight){
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(44),weight);if(row.getChildCount()>0)lp.leftMargin=dp(8);row.addView(child,lp);
    }
    private void spacedView(LinearLayout parent,View child,int height){
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,height);lp.topMargin=dp(8);parent.addView(child,lp);
    }
    private Button compactButton(String label,boolean primary,Runnable action){
        Button b=design.button(label,primary,action);b.setMinHeight(0);b.setMinimumHeight(0);b.setMinWidth(0);b.setMinimumWidth(0);b.setTextSize(13);b.setPadding(dp(8),dp(4),dp(8),dp(4));b.setSingleLine(true);b.setEllipsize(android.text.TextUtils.TruncateAt.END);return b;
    }
    private void showChoice(String title,String[] labels,int selected,java.util.function.IntConsumer action){
        if(!visible())return;
        FluxUi.Screen choice=design.screen(title);
        choiceOpen=true;updateSendState();choice.dialog.setOnDismissListener(d->{choiceOpen=false;updateSendState();scheduleQuota();});
        for(int i=0;i<labels.length;i++){
            final int index=i;
            LinearLayout row=new LinearLayout(a);row.setGravity(android.view.Gravity.CENTER_VERTICAL);row.setPadding(dp(12),dp(8),dp(12),dp(8));row.setBackground(design.ripple(i==selected?design.p.elevated:design.p.surface));
            TextView label=design.text(labels[i],14,i==selected?design.p.primary:design.p.text);row.addView(label,new LinearLayout.LayoutParams(0,-2,1));
            if(i==selected){android.widget.ImageView check=new android.widget.ImageView(a);check.setImageResource(com.termux.R.drawable.ic_flux_nav_check);check.setColorFilter(design.p.primary);row.addView(check,new LinearLayout.LayoutParams(dp(20),dp(20)));}
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(8);row.setMinimumHeight(dp(48));choice.body.addView(row,lp);row.setOnClickListener(v->{choice.dialog.dismiss();if(visible())action.accept(index);});
        }
        choice.footer.setVisibility(View.VISIBLE);choice.footer.addView(compactButton(tr("Отмена","Cancel"),false,choice.dialog::dismiss),new LinearLayout.LayoutParams(-1,dp(44)));choice.show();if(!choice.dialog.isShowing()){choiceOpen=false;updateSendState();scheduleQuota();}
    }
    private void chooseEffort(FluxCodexAccount.Model model){
        if(!visible())return;
        if(model.efforts.isEmpty()){selectedModel=model;selectedEffort=null;updateAccountButton();saveModelSelection();return;}
        String[] options=model.efforts.toArray(new String[0]);
        String[] labels=new String[options.length];for(int i=0;i<options.length;i++)labels[i]=effortLabel(options[i]);
        int selected=model==selectedModel?model.efforts.indexOf(selectedEffort):model.efforts.indexOf(model.defaultEffort);
        showChoice(tr("Уровень рассуждения","Reasoning effort"),labels,selected,index->{selectedModel=model;selectedEffort=options[index];updateAccountButton();saveModelSelection();});
    }
    private void chooseModel(){
        if(!visible()||catalog.isEmpty())return;
        final java.util.List<FluxCodexAccount.Model> choices=new java.util.ArrayList<>(catalog);
        String[] names=new String[choices.size()];for(int i=0;i<names.length;i++){FluxCodexAccount.Model m=choices.get(i);names[i]=m.name+(m.isDefault?tr(" • По умолчанию"," • Default"):"");}
        int selected=-1;for(int i=0;i<choices.size();i++)if(selectedModel!=null&&choices.get(i).id.equals(selectedModel.id))selected=i;
        showChoice(tr("Модель Codex","Codex model"),names,selected,index->chooseEffort(choices.get(index)));
    }
    private void loadInitialAccount(){
        if(!idleUi())return;
        accountLoading=true;updateSendState();accountSummary.setText(tr("Загрузка данных Codex…","Loading Codex data…"));
        worker.execute(()->{try{
            FluxCodexClient c=ensureClient();
            FluxCodexAccount.Limits limits=FluxCodexAccount.limits(c.readRateLimits());
            java.util.List<FluxCodexAccount.Model> models=c.loadModels();
            main.post(()->{if(!visible())return;accountLoading=false;catalog=models;restoreModelSelection();applyQuota(limits);scheduleQuota();});
        }catch(Exception e){main.post(()->metadataFailure(e));}});
    }
    private void loadAccount(){
        if(!idleUi())return;
        accountLoading=true;updateSendState();accountSummary.setText(tr("Загрузка данных Codex…","Loading Codex data…"));
        worker.execute(()->{try{
            FluxCodexClient c=ensureClient();
            FluxCodexAccount.Limits limits=FluxCodexAccount.limits(c.readRateLimits());
            java.util.List<FluxCodexAccount.Model> models=c.loadModels();
            main.post(()->{if(!visible())return;accountLoading=false;accountButton.setEnabled(true);catalog=models;restoreModelSelection();
                applyQuota(limits);
                scheduleQuota();chooseModel();
            });
        }catch(Exception e){main.post(()->metadataFailure(e));}});
    }
    private Button directoryButton;
    private boolean directoryLoading;
    private boolean directoryOpen;
    private void confirmNewDialog(){
        if(!idleUi())return;
        new FluxSftpUi.StyledBuilder(a).setTitle(tr("Новый диалог","New conversation")).setMessage(tr("Текущая переписка будет очищена. Сохранённая история и черновик останутся.","Current conversation will be cleared. Saved history and draft will remain.")).setNegativeButton(android.R.string.cancel,null).setPositiveButton(tr("Создать","Create"),(dialog,which)->resetConversation()).show();
    }
    private void resetConversation(){
        if(!idleUi())return;
        resettingThread=true;accountButton.setEnabled(false);directoryButton.setEnabled(false);project.setEnabled(false);historyButton.setEnabled(false);updateSendState();
        worker.execute(()->{try{
            if(client!=null)client.resetThread();
            if(historySession!=null){historySession.close();historySession=null;}
            recordHistory=false;synchronized(historyText){historyText.setLength(0);}
            streamedMessages.clear();streamedSize=0;completedMessages.clear();activityStream.reset();diffStore.clear();outcome="";errorCategory="";
            main.post(()->{if(!visible())return;
                synchronized(pending){pending.setLength(0);scheduled=false;}
                synchronized(activityPending){activityPending.setLength(0);activityScheduled=false;}
                activeAnswer=null;rawMessages.clear();conversation.removeAllViews();activityText.setText("");activityToggle.setVisibility(View.GONE);activityScroll.setVisibility(View.GONE);activityToggle.setText(tr("Действия агента ▸","Agent activity ▸"));
                diffButton.setEnabled(false);diffButton.setText(tr("Изменения (0)","Changes (0)"));
                project.setEnabled(true);directoryButton.setEnabled(true);accountButton.setEnabled(true);
                boolean historyAvailable=historyScope!=null&&FluxCodexHistoryKey.supported();rememberHistory.setEnabled(historyAvailable);historyButton.setEnabled(historyAvailable);
                sessionBudgetBlocked=false;updateQuotaNotice();resettingThread=false;status.setTextColor(design.p.primary);status.setText(tr("Новый диалог • Только чтение","New conversation • Read-only"));updateSendState();scheduleQuota();
            });
        }catch(Exception e){main.post(()->{if(!visible())return;status.setText(tr("Не удалось сбросить диалог. Переподключитесь к серверу.","Could not reset conversation. Reconnect to server."));close();updateSendState();});}});
    }
    private void openDirectoryPicker(){
        if(!idleUi()||!project.isEnabled())return;
        directoryOpen=true;refreshButton.setEnabled(false);effortButton.setEnabled(false);newDialogButton.setEnabled(false);send.setEnabled(false);accountButton.setEnabled(false);directoryButton.setEnabled(false);project.setEnabled(false);updateControlAppearance();
        FluxUi.Screen picker=design.screen(tr("Рабочая директория","Working directory"));
        TextView pathLabel=design.text("",14,design.p.text);picker.body.addView(pathLabel);
        TextView loading=design.text("",12,design.p.muted);picker.body.addView(loading);
        android.widget.ListView folders=new android.widget.ListView(a);folders.setNestedScrollingEnabled(true);picker.body.addView(folders,new LinearLayout.LayoutParams(-1,0,1));picker.root.removeView(picker.scroll);picker.scroll.removeView(picker.body);picker.root.addView(picker.body,1,new LinearLayout.LayoutParams(-1,0,1));
        final String[] current={null};
        final Button[] actions=new Button[3];
        class Navigator {
            void load(String path){
                if(directoryLoading||!visible()||!directoryOpen)return;
                directoryLoading=true;loading.setText(tr("Загрузка каталога…","Loading directory…"));folders.setEnabled(false);for(Button b:actions)b.setEnabled(false);
                worker.execute(()->{try{
                    FluxSftpClient.DirectorySnapshot result=connection.browseDirectories(path,timeout);
                    main.post(()->{directoryLoading=false;if(!visible())return;if(!picker.dialog.isShowing()){finishDirectoryPicker();return;}
                        current[0]=result.path;pathLabel.setText(result.path);loading.setText(result.directories.size()+tr(" папок"," folders"));
                        folders.setAdapter(new android.widget.ArrayAdapter<String>(a,android.R.layout.simple_list_item_1,result.directories){@Override public View getView(int position,View convertView,android.view.ViewGroup parent){TextView row=(TextView)super.getView(position,convertView,parent);row.setTextColor(design.p.text);row.setText(getItem(position));row.setTextSize(14);row.setMinHeight(dp(44));row.setCompoundDrawablePadding(dp(12));android.graphics.drawable.Drawable icon=androidx.appcompat.content.res.AppCompatResources.getDrawable(a,com.termux.R.drawable.ic_flux_nav_folder);if(icon!=null){icon=icon.mutate();icon.setTint(design.p.primary);icon.setBounds(0,0,dp(20),dp(20));row.setCompoundDrawables(icon,null,null,null);}return row;}});
                        folders.setOnItemClickListener((parent,view,index,id)->load(result.path.equals("/")?"/"+result.directories.get(index):result.path+"/"+result.directories.get(index)));
                        folders.setEnabled(true);actions[0].setEnabled(!result.path.equals("/"));actions[1].setEnabled(true);actions[2].setEnabled(true);
                    });
                }catch(Exception e){main.post(()->{directoryLoading=false;if(!visible())return;if(!picker.dialog.isShowing()){finishDirectoryPicker();return;}loading.setText(tr("Не удалось прочитать каталог","Cannot read directory"));folders.setEnabled(current[0]!=null);actions[0].setEnabled(current[0]!=null&&!current[0].equals("/"));actions[1].setEnabled(current[0]!=null);actions[2].setEnabled(true);});}});
            }
        }
        Navigator nav=new Navigator();
        actions[0]=compactButton(tr("Выше","Up"),false,()->{String path=current[0];if(path!=null&&!path.equals("/")){int i=path.lastIndexOf(47);nav.load(i<=0?"/":path.substring(0,i));}});
        actions[1]=compactButton(tr("Выбрать","Select"),true,()->{if(current[0]!=null&&!directoryLoading){project.setText(current[0]);picker.dialog.dismiss();}});
        actions[2]=compactButton(tr("Домой","Home"),false,()->nav.load(null));
        picker.footer.setVisibility(View.VISIBLE);LinearLayout toolbar=new LinearLayout(a);toolbar.setOrientation(LinearLayout.HORIZONTAL);for(int i=0;i<actions.length;i++){LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(44),i==1?1.4f:1f);if(i>0)lp.leftMargin=dp(8);toolbar.addView(actions[i],lp);}picker.footer.addView(toolbar,new LinearLayout.LayoutParams(-1,-2));
        picker.dialog.setOnDismissListener(d->{directoryOpen=false;if(!directoryLoading)finishDirectoryPicker();});picker.show();
        if(!picker.dialog.isShowing()){directoryOpen=false;finishDirectoryPicker();return;}
        String initial=project.getText().toString().trim();nav.load(initial.startsWith("/")?initial:null);
    }
    private void finishDirectoryPicker(){if(!visible()||directoryOpen||directoryLoading)return;project.setEnabled(true);directoryButton.setEnabled(true);accountButton.setEnabled(true);updateSendState();}
    private EditText project,prompt;
    private CheckBox writeMode,rememberHistory;
    private Button historyButton;
    private FluxCodexHistorySession historySession;
    private final StringBuilder historyText=new StringBuilder();
    private volatile boolean recordHistory;
    private final FluxCodexApprovalController approvals=new FluxCodexApprovalController();
    private AlertDialog approvalDialog;
    private FluxCodexApprovalController.Pending displayedApproval;
    private TextView status,activityText;
    private ScrollView activityScroll;
    private Button activityToggle,diffButton;
    private final FluxCodexDiffStore diffStore=new FluxCodexDiffStore();
    private final StringBuilder activityPending=new StringBuilder();
    private boolean activityScheduled;
    private final FluxCodexActivityStream activityStream=new FluxCodexActivityStream();
    private Button send,stop;
    private final ExecutorService control=Executors.newSingleThreadExecutor();
    private ScrollView scroll;
    private FluxCodexUi(TermuxActivity a,FluxSftpClient c,int timeout,String historyScope){this.a=a;connection=c;this.timeout=timeout;this.historyScope=historyScope;}
    static void show(TermuxActivity a,FluxSftpClient connection,String title,int timeout){show(a,connection,title,timeout,null);}
    static void show(TermuxActivity a,FluxSftpClient connection,String title,int timeout,String historyScope){if(reopen(a)){new Thread(connection::close,"flux-ai-unused-connection").start();return;}FluxCodexUi previous=activeSession;if(previous!=null){previous.close();if(previous.sessionScreen!=null)previous.sessionScreen.dialog.dismiss();}FluxCodexUi next=new FluxCodexUi(a,connection,timeout,historyScope);activeSession=next;try{next.open(title);}catch(RuntimeException e){next.close();throw e;}}
    private String tr(String ru,String en){return "ru".equals(Locale.getDefault().getLanguage())?ru:en;}
    private int dp(int n){return Math.round(n*a.getResources().getDisplayMetrics().density);}
    private boolean visible(){return !closed.get()&&!a.isFinishing()&&!a.isDestroyed();}
    private void open(String title){
        if(!visible()){close();return;}
        FluxUi ui=new FluxUi(a);design=ui;
        FluxUi.Screen screen=ui.screen("Flux AI");sessionScreen=screen;
        LinearLayout chat=screen.body;
        chat.setPadding(dp(12),dp(4),dp(12),dp(8));
        LinearLayout root=ui.column();root.setPadding(dp(12),0,dp(12),dp(6));
        screen.root.addView(root,1,new LinearLayout.LayoutParams(-1,-2));
        TextView server=ui.text(title,13,ui.p.muted);root.addView(server);
        status=ui.text(tr("Удалённый Codex • Только чтение","Remote Codex • Read-only"),13,ui.p.primary);status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);root.addView(status);
        LinearLayout summaryRow=compactRow(root);
        settingsToggle=compactButton(tr("Настройки Flux AI ▾","Flux AI settings ▾"),false,()->setSettingsExpanded(!settingsExpanded));compactCell(summaryRow,settingsToggle,3f);
        refreshButton=iconButton(com.termux.R.drawable.ic_flux_nav_refresh,tr("Обновить лимиты","Refresh limits"),()->{if(idleUi())refreshQuota();});refreshButton.setBackground(ui.ripple(ui.p.elevated));LinearLayout.LayoutParams refreshParams=new LinearLayout.LayoutParams(dp(44),dp(44));refreshParams.leftMargin=dp(8);summaryRow.addView(refreshButton,refreshParams);
        compactLimits=ui.text(tr("Загрузка лимитов…","Loading limits…"),12,ui.p.muted);spacedView(root,compactLimits,-2);quotaNotice=ui.text("",12,ui.p.warning);spacedView(root,quotaNotice,-2);updateQuotaNotice();
        settingsPanel=new LinearLayout(a);settingsPanel.setOrientation(LinearLayout.VERTICAL);settingsPanel.setVisibility(View.GONE);
        spacedView(settingsPanel,compactButton(tr("Как подключить Codex","How to connect Codex"),false,()->FluxCodexSetupUi.show(a)),dp(44));
        project=new EditText(a);project.setSingleLine(true);project.setHint("/home/user/project");project.setTextColor(ui.p.text);project.setHintTextColor(ui.p.muted);project.setTextSize(14);project.setPadding(dp(12),dp(10),dp(12),dp(10));project.setBackground(ui.shape(ui.p.surface,12));project.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);LinearLayout pathRow=compactRow(settingsPanel);compactCell(pathRow,project,2.4f);
        directoryButton=compactButton(tr("Папка","Folder"),false,this::openDirectoryPicker);compactCell(pathRow,directoryButton,1f);
        LinearLayout modelRow=compactRow(settingsPanel);accountButton=compactButton(tr("Модель","Model"),false,this::loadAccount);compactCell(modelRow,accountButton,1.3f);effortButton=compactButton(tr("Рассуждение","Reasoning"),false,()->{if(idleUi()&&selectedModel!=null)chooseEffort(selectedModel);});compactCell(modelRow,effortButton,1f);
        accountSummary=ui.text("",12,ui.p.muted);spacedView(settingsPanel,accountSummary,-2);
        limitCards=new LinearLayout(a);limitCards.setOrientation(LinearLayout.VERTICAL);settingsPanel.addView(limitCards);
        newDialogButton=iconButton(com.termux.R.drawable.ic_flux_nav_plus,tr("Новый диалог","New conversation"),this::confirmNewDialog);
        writeMode=new CheckBox(a);writeMode.setChecked(false);writeMode.setEnabled(false);writeMode.setVisibility(View.GONE);settingsPanel.addView(writeMode);
        rememberHistory=new CheckBox(a);rememberHistory.setText(tr("Зашифрованная история","Encrypted history"));rememberHistory.setTextColor(ui.p.text);rememberHistory.setChecked(false);rememberHistory.setEnabled(historyScope!=null&&FluxCodexHistoryKey.supported());settingsPanel.addView(rememberHistory);rememberHistory.setOnCheckedChangeListener((button,checked)->{if(checked)new FluxSftpUi.StyledBuilder(a).setTitle(tr("Конфиденциальность истории","History privacy")).setMessage(tr("Переписка может содержать конфиденциальные данные проекта. История сохраняется локально в зашифрованном виде.","Conversations may contain sensitive project data. History is encrypted and stored locally.")).setPositiveButton(android.R.string.ok,null).setNegativeButton(android.R.string.cancel,(x,y)->rememberHistory.setChecked(false)).setOnCancelListener(x->rememberHistory.setChecked(false)).show();});
        TextView consent=ui.text(tr("Данные проекта могут передаваться в OpenAI.","Project data may be sent to OpenAI."),11,ui.p.muted);settingsPanel.addView(consent);

        historyButton=iconButton(com.termux.R.drawable.ic_flux_nav_history,tr("История","History"),this::openHistory);historyButton.setEnabled(historyScope!=null&&FluxCodexHistoryKey.supported());
        diffButton=compactButton(tr("Изменения (0)","Changes (0)"),false,()->FluxCodexDiffViewer.show(a,diffStore.snapshot(),"ru".equals(Locale.getDefault().getLanguage())));diffButton.setEnabled(false);spacedView(settingsPanel,diffButton,dp(44));
        conversation=new LinearLayout(a);conversation.setOrientation(LinearLayout.VERTICAL);chat.addView(conversation,new LinearLayout.LayoutParams(-1,-2));scroll=screen.scroll;
        activityToggle=compactButton(tr("Действия агента ▸","Agent activity ▸"),false,()->{boolean show=activityScroll.getVisibility()!=View.VISIBLE;activityScroll.setVisibility(show?View.VISIBLE:View.GONE);activityToggle.setText(show?tr("Действия агента ▾","Agent activity ▾"):tr("Действия агента ▸","Agent activity ▸"));});spacedView(chat,activityToggle,dp(44));activityToggle.setVisibility(View.GONE);
        activityScroll=new ScrollView(a);activityText=ui.text("",12,ui.p.text);activityText.setLineSpacing(dp(3),1f);activityText.setTextIsSelectable(true);activityText.setPadding(dp(12),dp(8),dp(12),dp(8));activityScroll.setBackground(ui.shape(ui.p.elevated,14));activityScroll.addView(activityText);activityScroll.setVisibility(View.GONE);chat.addView(activityScroll,new LinearLayout.LayoutParams(-1,dp(140)));
        screen.footer.setVisibility(View.VISIBLE);screen.footer.setPadding(dp(12),dp(6),dp(12),dp(8));screen.footer.setBackgroundColor(ui.p.background);
        prompt=new EditText(a);prompt.setHint(tr("Напишите задачу...","Describe a task..."));prompt.setTextColor(ui.p.text);prompt.setHintTextColor(ui.p.muted);prompt.setTextSize(15);prompt.setPadding(dp(12),dp(8),dp(12),dp(8));prompt.setBackground(ui.shape(ui.p.elevated,20));prompt.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_MULTI_LINE);prompt.setMinLines(1);prompt.setMaxLines(5);prompt.setMinHeight(dp(48));prompt.setGravity(Gravity.CENTER_VERTICAL);prompt.setIncludeFontPadding(false);
        LinearLayout controls=new LinearLayout(a);controls.setOrientation(LinearLayout.HORIZONTAL);controls.setGravity(Gravity.BOTTOM);screen.footer.addView(controls,new LinearLayout.LayoutParams(-1,-2));
        controls.addView(prompt,new LinearLayout.LayoutParams(0,-2,1));
        stop=compactButton("■",false,this::interrupt);stop.setContentDescription(tr("Остановить","Stop"));stop.setEnabled(false);LinearLayout.LayoutParams stopParams=new LinearLayout.LayoutParams(dp(48),dp(48));stopParams.leftMargin=dp(8);controls.addView(stop,stopParams);
        send=compactButton("↑",true,this::submit);send.setTextSize(25);send.setIncludeFontPadding(false);send.setGravity(Gravity.CENTER);send.setPadding(0,0,0,0);send.setBackground(ui.shape(ui.p.primary,24));send.setContentDescription(tr("Отправить","Send"));LinearLayout.LayoutParams sendParams=new LinearLayout.LayoutParams(dp(48),dp(48));sendParams.leftMargin=dp(8);controls.addView(send,sendParams);
        
        FluxSftpUi.actionIcon(a,diffButton,com.termux.R.drawable.ic_flux_nav_code,ui.p.primary,false);
        FluxSftpUi.actionIcon(a,activityToggle,com.termux.R.drawable.ic_flux_nav_terminal,ui.p.primary,false);
        
        LinearLayout header=(LinearLayout)screen.root.getChildAt(0);header.setGravity(Gravity.CENTER_VERTICAL);header.setPadding(dp(8),dp(4),dp(12),dp(4));header.getChildAt(0).setLayoutParams(new LinearLayout.LayoutParams(dp(44),dp(44)));
        header.addView(newDialogButton,new LinearLayout.LayoutParams(dp(44),dp(44)));
        header.addView(historyButton,new LinearLayout.LayoutParams(dp(44),dp(44)));
        Button settings=iconButton(com.termux.R.drawable.ic_settings,tr("Настройки","Settings"),this::showSettings);header.addView(settings,new LinearLayout.LayoutParams(dp(44),dp(44)));
        spacedView(settingsPanel,compactButton(tr("Завершить AI-сессию","End AI session"),false,this::confirmEndSession),dp(48));
        updateSettingsTitle();
        updateSendState();screen.dialog.setOnDismissListener(d->{savedScrollY=scroll.getScrollY();followOnReturn=nearBottom();screenAttached=false;if(approvalDialog!=null)approvalDialog.dismiss();if(!visible())close();});screen.show();screenAttached=screen.dialog.isShowing();if(!screenAttached)close();else loadInitialAccount();
    }
    private String decideApproval(JSONObject request){
        FluxCodexApprovalController.Pending pending=approvals.begin();if(pending==null)return "decline";
        main.post(()->{if(!visible()||!screenAttached||sessionScreen==null||!sessionScreen.dialog.isShowing()||pending.isDone()){pending.decide("decline");return;}
            String kind=request.optString("method");
            String operation=kind.contains("fileChange")?tr("Изменение файлов","File modification"):tr("Выполнение команды","Command execution");
            AlertDialog dialog=new FluxSftpUi.StyledBuilder(a).setTitle(tr("Запрос разрешения","Permission request")).setMessage(operation+"\n\n"+tr("Дополнительные привилегии запрещены. Запрос будет отклонён через 30 секунд.","Additional privileges are disabled. Request will be declined after 30 seconds.")).setNegativeButton(tr("Отклонить","Decline"),(x,y)->pending.decide("decline")).setPositiveButton(tr("Отменить операцию","Cancel operation"),(x,y)->pending.decide("cancel")).create();
            displayedApproval=pending;approvalDialog=dialog;dialog.setOnDismissListener(x->{pending.decide("decline");if(approvalDialog==dialog){approvalDialog=null;displayedApproval=null;}});dialog.show();
        });
        try{return pending.await(30,TimeUnit.SECONDS);}finally{approvals.finish(pending);main.post(()->{if(displayedApproval==pending&&approvalDialog!=null)approvalDialog.dismiss();});}
    }
    private volatile String taskStage="idle";
    private void stage(String code,String ru,String en){
        taskStage=code;
        android.util.Log.i("FluxAI","Stage: "+code);
        main.post(()->{if(visible()&&taskRunning)status.setText(tr(ru,en));});
    }
    private void interrupt(){
        if(!visible()||!stop.isEnabled())return;
        FluxCodexClient target=client;String expectedTurn=target==null?null:target.activeTurnId();if(expectedTurn==null){if(taskRunning){status.setText(tr("Подключение отменено","Connection cancelled"));flushAnswer();if(activeAnswer!=null)activeAnswer.append(tr("\nПодключение отменено пользователем.","\nConnection cancelled by user."));send.setEnabled(false);stop.setEnabled(false);updateControlAppearance();close();}return;}
        approvals.cancel();stop.setEnabled(false);updateControlAppearance();status.setText(tr("Остановка задания…","Stopping task…"));
        control.execute(()->{try{target.interruptTurn(expectedTurn);}catch(Exception e){main.post(()->{if(visible()){status.setText(tr("Ошибка остановки","Stop failed"));send.setEnabled(false);close();}});}});
    }
    private void submit(){
        if(!idleUi()||!send.isEnabled()||quotaBlocked||sessionBudgetBlocked||selectedModel==null)return;
        String cwd=project.getText().toString().trim();String text=prompt.getText().toString();final boolean write=writeMode.isChecked();
        if(!cwd.startsWith("/")||cwd.length()>4096){project.setError(tr("Укажите абсолютный путь","Enter an absolute path"));return;}
        if(text.trim().isEmpty()||text.length()>65536){prompt.setError(tr("Проверьте длину задачи","Check task length"));return;}
        if(write&&!FluxCodexPolicy.validWorkspace(cwd)){project.setError(tr("Укажите отдельную папку проекта","Enter a dedicated project directory"));return;}
        if(write){status.setText(tr("Редактирование пока не активировано: требуется проверка удалённой песочницы","Editing not yet enabled: remote sandbox verification required"));return;}
        taskRunning=true;refreshButton.setEnabled(false);setSettingsExpanded(false);newDialogButton.setEnabled(false);effortButton.setEnabled(false);final FluxCodexAccount.Model taskModel=selectedModel;final String taskEffort=selectedEffort;accountButton.setEnabled(false);recordHistory=rememberHistory.isChecked()&&historyScope!=null&&FluxCodexHistoryKey.supported();rememberHistory.setEnabled(false);historyButton.setEnabled(false);writeMode.setEnabled(false);diffStore.clear();diffButton.setEnabled(false);diffButton.setText(tr("Изменения (0)","Changes (0)"));project.setEnabled(false);directoryButton.setEnabled(false);send.setEnabled(false);prompt.setText("");updateControlAppearance();status.setTextColor(design.p.warning);status.setText(tr("Подготовка задачи…","Preparing task…"));beginMessage(text);stop.setEnabled(true);updateControlAppearance();
        worker.execute(()->{try{
            if(closed.get())return;
            stage("connection","Проверка соединения…","Checking connection…");FluxCodexClient c=ensureClient();if(!c.hasThread()){stage("thread_start","Создание диалога…","Creating conversation…");c.startThread(cwd,write);}
            outcome="";errorCategory="";streamedMessages.clear();streamedSize=0;completedMessages.clear();activityStream.reset();stage("turn_start","Отправка задачи…","Submitting task…");client.startTurn(text,taskModel,taskEffort);stage("turn_events","Ожидание ответа Codex…","Waiting for Codex response…");main.post(()->{if(visible()&&client.isTurnActive()){stop.setEnabled(true);updateControlAppearance();}});while(!closed.get()&&(client.isTurnActive()||client.hasPendingInterrupt()))client.nextEvent();
            android.util.Log.i("FluxAI","Turn loop finished");if("failed".equals(outcome))append("\n["+friendlyError()+"]\n");saveHistory(cwd);
            main.post(()->{if(visible()){historyButton.setEnabled(historyScope!=null&&FluxCodexHistoryKey.supported());stop.setEnabled(false);status.setTextColor("completed".equals(outcome)?design.p.primary:"interrupted".equals(outcome)?design.p.muted:design.p.error);status.setText("interrupted".equals(outcome)?tr("Задание остановлено","Task interrupted"):"completed".equals(outcome)?tr("Готово","Completed"):("failed".equals(outcome)?friendlyError():tr("Задача завершилась без подтверждения успеха","Task ended without confirmed success")));if("completed".equals(outcome)==false&&prompt.getText().length()==0)prompt.setText(text);finishAnswer();taskRunning=false;if("usageLimitExceeded".equals(errorCategory))quotaBlocked=true;if("sessionBudgetExceeded".equals(errorCategory))sessionBudgetBlocked=true;updateQuotaNotice();accountButton.setEnabled(true);updateSendState();scheduleQuota();}});
        }catch(Exception e){main.post(()->{if(visible()){android.util.Log.w("FluxAI","Task failed at "+taskStage+": "+e.getClass().getSimpleName());String failure=e instanceof java.net.SocketTimeoutException?tr("Превышено время ожидания Codex","Codex response timed out"):tr("Соединение прервано","Connection interrupted");status.setText(failure+" ["+taskStage+"]");status.setTextColor(design.p.error);flushAnswer();if(activeAnswer!=null){String raw=rawMessages.get(activeAnswer);String result=(raw==null?"":raw)+"\n\n"+failure+" ["+taskStage+"]";rawMessages.put(activeAnswer,result);activeAnswer.setText(result);}if(prompt.getText().length()==0)prompt.setText(text);send.setEnabled(false);stop.setEnabled(false);updateControlAppearance();close();}});}});
    }
    private void event(JSONObject event){JSONObject p=event.optJSONObject("params");if(p==null)return;String m=event.optString("method");if("flux/approvalDenied".equals(m)){appendActivity("cancel".equals(p.optString("decision"))?tr("\n[Защита] Операция отменена.\n","\n[Security] Operation cancelled.\n"):tr("\n[Защита] Запрос дополнительных разрешений отклонён.\n","\n[Security] Additional permission request declined.\n"));return;}if(diffStore.update(FluxCodexDiff.parse(event)))main.post(()->{if(visible()){int count=diffStore.size();diffButton.setEnabled(count>0);diffButton.setText(tr("Изменения (","Changes (")+count+")");}});String activity=activityStream.format(event,"ru".equals(Locale.getDefault().getLanguage()));if(!activity.isEmpty())appendActivity(activity);if("item/agentMessage/delta".equals(m)){String id=p.optString("itemId"),delta=p.optString("delta");if(!id.isEmpty()&&id.length()<=1024&&!delta.isEmpty()&&!completedMessages.contains(id)&&(streamedMessages.containsKey(id)||streamedMessages.size()<1024)&&delta.length()<=100000-streamedSize){StringBuilder buffer=streamedMessages.get(id);if(buffer==null){buffer=new StringBuilder();streamedMessages.put(id,buffer);}buffer.append(delta);streamedSize+=delta.length();append(delta);}}else if("item/completed".equals(m)){completedMessage(p.optJSONObject("item"));}else if("error".equals(m)){captureError(p.optJSONObject("error"));}else if("turn/completed".equals(m)){JSONObject t=p.optJSONObject("turn");if(t!=null){outcome=t.optString("status");captureError(t.optJSONObject("error"));org.json.JSONArray items=t.optJSONArray("items");if(items!=null)for(int i=0;i<items.length()&&i<1024;i++)completedMessage(items.optJSONObject(i));}}}
    private void appendActivity(String text){if(closed.get())return;synchronized(activityPending){activityPending.append(text);if(activityPending.length()>50000)activityPending.delete(0,activityPending.length()-50000);if(activityScheduled)return;activityScheduled=true;}main.postDelayed(()->{String chunk;synchronized(activityPending){chunk=activityPending.toString();activityPending.setLength(0);activityScheduled=false;}if(visible()){activityToggle.setVisibility(View.VISIBLE);String all=activityText.getText().toString()+chunk;activityText.setText(all.length()>50000?all.substring(all.length()-50000):all);if(screenAttached&&activityScroll.getVisibility()==View.VISIBLE)activityScroll.post(()->activityScroll.scrollTo(0,Math.max(0,activityText.getHeight()-activityScroll.getHeight())));}},80);}
    private void append(String text){if(closed.get())return;rememberText(text);synchronized(pending){pending.append(text);int excess=pending.length()-100000;if(excess>0){if(Character.isLowSurrogate(pending.charAt(excess)))excess++;pending.delete(0,excess);}if(scheduled)return;scheduled=true;}main.postDelayed(this::flushAnswer,40);}
    private void saveHistory(String cwd){
        if(!recordHistory||closed.get())return;
        try{
            if(historySession==null)historySession=new FluxCodexHistorySession(FluxCodexHistoryAccess.open(a,true),historyScope);
            String snapshot;synchronized(historyText){snapshot=historyText.toString();}
            if(!historySession.save(cwd,snapshot)){
                recordHistory=false;historySession.close();historySession=null;
                synchronized(historyText){historyText.setLength(0);}
                main.post(()->{if(visible()){rememberHistory.setChecked(false);Toast.makeText(a,tr("Сохранение истории остановлено","History saving stopped"),Toast.LENGTH_SHORT).show();}});
            }
        }catch(Exception e){main.post(()->{if(visible())Toast.makeText(a,tr("Не удалось сохранить историю","Could not save history"),Toast.LENGTH_LONG).show();});}
    }
    private void openHistory(){
        if(!idleUi()||historyScope==null||!historyButton.isEnabled())return;
        historyBusy=true;historyButton.setEnabled(false);updateSendState();
        worker.execute(()->{
            try{
                java.io.File dir=new java.io.File(a.getNoBackupFilesDir(),"flux-ai-history-v1");
                java.util.List<FluxCodexHistoryEntry> entries=dir.exists()?FluxCodexHistoryAccess.open(a,false).list(historyScope):java.util.Collections.emptyList();
                main.post(()->{if(visible()&&screenAttached)FluxCodexHistoryViewer.show(a,entries,"ru".equals(Locale.getDefault().getLanguage()),this::deleteHistory);});
            }catch(Exception e){main.post(()->{if(visible())Toast.makeText(a,tr("История недоступна","History unavailable"),Toast.LENGTH_LONG).show();});}
            finally{main.post(()->{if(visible()){historyBusy=false;historyButton.setEnabled(true);updateSendState();}});}
        });
    }
    private void deleteHistory(String id){
        if(!idleUi()||historyScope==null||!historyButton.isEnabled())return;
        historyBusy=true;updateSendState();historyButton.setEnabled(false);
        worker.execute(()->{
            boolean ok=false;
            try{ok=FluxCodexHistoryAccess.open(a,false).delete(historyScope,id);if(ok&&historySession!=null&&historySession.owns(id)){historySession.close();historySession=null;recordHistory=false;synchronized(historyText){historyText.setLength(0);}}}catch(Exception ignored){}
            final boolean removed=ok;
            main.post(()->{if(visible()){historyBusy=false;historyButton.setEnabled(true);updateSendState();if(!recordHistory){rememberHistory.setChecked(false);}Toast.makeText(a,removed?tr("Диалог удалён","Conversation deleted"):tr("Ошибка удаления","Delete failed"),Toast.LENGTH_SHORT).show();}});
        });
    }
    private void close(){if(!closed.compareAndSet(false,true))return;if(activeSession==this)activeSession=null;screenAttached=false;if(settingsScreen!=null){settingsScreen.dialog.dismiss();settingsScreen=null;}main.removeCallbacks(quotaRefresh);recordHistory=false;synchronized(historyText){historyText.setLength(0);}approvals.close();main.post(()->{if(approvalDialog!=null)approvalDialog.dismiss();});worker.shutdownNow();control.shutdownNow();new Thread(()->{try{FluxCodexClient c=client;if(c!=null)c.close();else connection.close();}catch(Exception ignored){}},"flux-ai-close").start();}
}
