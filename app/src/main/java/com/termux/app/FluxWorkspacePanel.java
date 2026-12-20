package com.termux.app;

import android.app.Dialog;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.view.*;
import android.widget.*;
import androidx.appcompat.app.AlertDialog;
import java.util.*;
import java.util.concurrent.*;

/** Compact server workspace: monitoring, Docker, Podman and tmux over one SFTP/SSH session. */
final class FluxWorkspacePanel {
    private final TermuxActivity activity;
    private final FluxSftpClient client;
    private final ExecutorService worker;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private final Dialog dialog;
    private LinearLayout body,content,buttonsRow;
    private TextView status;
    private ProgressBar progress;
    private final TextView[] tabs=new TextView[4];
    private volatile boolean active=true;
    private volatile int generation;
    private boolean loading,actionInProgress;
    private int selected,initialTab;
    private Runnable onClosed=()->{};
    private long[] previousCpu;
    private final FluxMetricHistory cpuHistory=new FluxMetricHistory(),ramHistory=new FluxMetricHistory();
    private final Runnable tick=this::refresh;
    private FluxDesignTokens.Palette p;

    private static final class Data {
        long[] cpu;FluxRemoteMetrics.Memory memory;FluxRemoteMetrics.Disk disk;long uptime;
        List<FluxContainerInventory.Entry> containers;List<FluxTmuxInventory.Pane> panes;
        Map<String,String> sessionNames=Collections.emptyMap(),windowNames=Collections.emptyMap();
    }

    private FluxWorkspacePanel(TermuxActivity a,FluxSftpClient c,ExecutorService w){
        activity=a;client=c;worker=w;p=FluxSftpUi.palette(a);dialog=new FluxDialog(a);
    }
    static FluxWorkspacePanel show(TermuxActivity a,FluxSftpClient c,ExecutorService w){return show(a,c,w,0,()->{});}
    static FluxWorkspacePanel show(TermuxActivity a,FluxSftpClient c,ExecutorService w,int tab,Runnable onClosed){
        if(tab<0||tab>3)throw new IllegalArgumentException();
        FluxWorkspacePanel panel=new FluxWorkspacePanel(a,c,w);panel.initialTab=tab;panel.onClosed=onClosed;panel.open();return panel;
    }
    private int dp(int n){return FluxSftpUi.dp(activity,n);}
    private String tr(String ru,String en){return FluxSftpUi.tr(ru,en);}
    private TextView label(String value,int size,int color){return FluxSftpUi.label(activity,value,size,color);}

    private void open(){
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        body=new LinearLayout(activity);body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(14),dp(10),dp(14),dp(12));body.setBackgroundColor(p.background);
        LinearLayout header=new LinearLayout(activity);header.setGravity(Gravity.CENTER_VERTICAL);
        TextView back=FluxSftpUi.iconButton(activity,com.termux.R.drawable.ic_flux_nav_back,tr("Назад","Back"),FluxSftpUi.TEXT,false,this::close);
        header.addView(back,new LinearLayout.LayoutParams(dp(48),dp(48)));
        TextView title=label(tr("Управление сервером","Server workspace"),20,FluxSftpUi.TEXT);title.setTypeface(null,Typeface.BOLD);title.setPadding(dp(10),0,dp(6),0);
        header.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        TextView refresh=FluxSftpUi.iconButton(activity,com.termux.R.drawable.ic_flux_nav_refresh,tr("Обновить","Refresh"),FluxSftpUi.ACCENT,false,this::refresh);
        header.addView(refresh,new LinearLayout.LayoutParams(dp(48),dp(48)));
        LinearLayout.LayoutParams headerParams=new LinearLayout.LayoutParams(-1,-2);headerParams.bottomMargin=dp(8);body.addView(header,headerParams);

        String[] names={tr("Мониторинг","Monitoring"),"Docker","Podman","tmux"};
        int[] icons={com.termux.R.drawable.ic_flux_nav_monitor,com.termux.R.drawable.ic_flux_nav_boxes,com.termux.R.drawable.ic_flux_nav_package,com.termux.R.drawable.ic_flux_nav_tmux};
        LinearLayout tabRow=new LinearLayout(activity);tabRow.setOrientation(LinearLayout.HORIZONTAL);
        for(int i=0;i<tabs.length;i++){
            final int index=i;tabs[i]=label(names[i],12,FluxSftpUi.TEXT);tabs[i].setGravity(Gravity.CENTER);tabs[i].setMaxLines(1);
            tabs[i].setTag(icons[i]);tabs[i].setOnClickListener(v->select(index));
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(48),1);lp.setMargins(i==0?0:dp(2),0,i==3?0:dp(2),dp(8));tabRow.addView(tabs[i],lp);
        }
        body.addView(tabRow);

        status=label("",12,FluxSftpUi.MUTED);
        status.setPadding(dp(10),dp(7),dp(10),dp(7));
        status.setBackground(FluxSftpUi.shapeStroke(activity,p.elevated,10,0xFF2A3535));
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);body.addView(status);
        progress=new ProgressBar(activity,null,android.R.attr.progressBarStyleHorizontal);progress.setIndeterminate(true);
        progress.setIndeterminateTintList(ColorStateList.valueOf(p.primary));progress.setProgressBackgroundTintList(ColorStateList.valueOf(p.border));
        LinearLayout.LayoutParams pp=new LinearLayout.LayoutParams(-1,dp(3));pp.topMargin=dp(4);body.addView(progress,pp);
        content=new LinearLayout(activity);content.setOrientation(LinearLayout.VERTICAL);content.setPadding(0,dp(6),0,dp(8));
        ScrollView scroll=new ScrollView(activity);scroll.setClipToPadding(false);scroll.setFillViewport(true);scroll.addView(content);
        body.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        dialog.setContentView(body);
        dialog.setOnDismissListener(d->{active=false;generation++;handler.removeCallbacksAndMessages(null);Runnable callback=onClosed;onClosed=()->{};callback.run();});
        dialog.show();
        Window window=dialog.getWindow();
        if(window!=null){window.setBackgroundDrawable(new ColorDrawable(p.background));window.setLayout(-1,-1);window.setStatusBarColor(p.background);window.setNavigationBarColor(p.background);window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);FluxSftpUi.safeFullscreen(window,body);}
        select(initialTab);
    }
    void close(){active=false;generation++;handler.removeCallbacksAndMessages(null);if(dialog.isShowing())dialog.dismiss();}
    private void styleTab(TextView tab,boolean activeTab){
        int fill=activeTab?p.primary:p.elevated,stroke=activeTab?0:0xFF2A3535,ink=activeTab?FluxSftpUi.onColor(p.primary):p.text;
        tab.setSelected(activeTab);tab.setTypeface(null,Typeface.BOLD);tab.setTextColor(FluxSftpUi.inkStates(activity,ink));
        tab.setBackground(FluxSftpUi.rippleStroke(activity,fill,stroke,10));
        Object tag=tab.getTag();if(tag instanceof Integer)FluxSftpUi.actionIcon(activity,tab,(Integer)tag,activeTab?FluxSftpUi.onColor(p.primary):p.primary,false);
    }
    private void select(int tab){
        if(actionInProgress)return;selected=tab;generation++;previousCpu=null;handler.removeCallbacks(tick);
        for(int i=0;i<tabs.length;i++)styleTab(tabs[i],i==selected);
        content.removeAllViews();status.setTextColor(FluxSftpUi.MUTED);status.setText(tr("Получение данных…","Loading data…"));refresh();
    }
    private String request(int token,FluxRemoteReadChannel.Request type)throws Exception{
        if(!active||token!=generation)throw new java.io.InterruptedIOException();return client.readRemote(type).output;
    }
    private Map<String,String> readNames(int token,FluxRemoteReadChannel.Request type,boolean sessions){
        try{return FluxTmuxNames.parse(request(token,type),sessions);}catch(Exception e){return Collections.emptyMap();}
    }
    private Data collect(int token,int tab)throws Exception{
        Data d=new Data();
        switch(tab){
            case 0:d.cpu=FluxRemoteMetrics.cpu(request(token,FluxRemoteReadChannel.Request.CPU));d.memory=FluxRemoteMetrics.memory(request(token,FluxRemoteReadChannel.Request.MEMORY));d.disk=FluxRemoteMetrics.disk(request(token,FluxRemoteReadChannel.Request.DISK));d.uptime=FluxRemoteMetrics.uptime(request(token,FluxRemoteReadChannel.Request.UPTIME));break;
            case 1:d.containers=FluxContainerInventory.parse(request(token,FluxRemoteReadChannel.Request.DOCKER));break;
            case 2:d.containers=FluxContainerInventory.parse(request(token,FluxRemoteReadChannel.Request.PODMAN));break;
            case 3:
                try{d.panes=FluxTmuxInventory.parse(request(token,FluxRemoteReadChannel.Request.TMUX));}catch(FluxRemoteReadChannel.RemoteFailure e){if(e.kind!=FluxRemoteReadChannel.FailureKind.NO_TMUX_SERVER)throw e;d.panes=Collections.emptyList();}
                if(!d.panes.isEmpty()){d.sessionNames=readNames(token,FluxRemoteReadChannel.Request.TMUX_SESSION_NAMES,true);d.windowNames=readNames(token,FluxRemoteReadChannel.Request.TMUX_WINDOW_NAMES,false);}
                break;
            default:throw new IllegalArgumentException();
        }
        return d;
    }
    private void refresh(){
        handler.removeCallbacks(tick);if(!active||loading)return;loading=true;final int token=generation,tab=selected;
        progress.setVisibility(View.VISIBLE);status.setTextColor(FluxSftpUi.MUTED);status.setText(tr("Обновление данных…","Refreshing data…"));
        try{worker.execute(()->{Data data=null;FluxRemoteReadChannel.FailureKind failure=null;try{data=collect(token,tab);}catch(Exception e){failure=FluxRemoteReadChannel.failureKind(e);}final Data result=data;final FluxRemoteReadChannel.FailureKind reason=failure;handler.post(()->complete(token,result,reason));});}
        catch(RejectedExecutionException e){complete(token,null,FluxRemoteReadChannel.FailureKind.OTHER);}
    }
    private void addCompactAction(LinearLayout parent,TextView action,int top,int bottom){
        LinearLayout row=new LinearLayout(activity);row.setOrientation(LinearLayout.HORIZONTAL);row.setGravity(Gravity.START);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,dp(48));
        lp.topMargin=dp(top);lp.bottomMargin=dp(bottom);row.addView(action,lp);parent.addView(row,new LinearLayout.LayoutParams(-1,-2));
    }
    private void detail(LinearLayout parent,String value,int size,int color,int topMargin){
        TextView view=label(value,size,color);view.setPadding(0,dp(topMargin),0,0);parent.addView(view);
    }
    private void complete(int token,Data data,FluxRemoteReadChannel.FailureKind reason){
        loading=false;if(!active)return;if(token!=generation){refresh();return;}
        progress.setVisibility(View.GONE);content.removeAllViews();
        if(data==null){
            previousCpu=null;status.setTextColor(p.error);status.setText(tr("Не удалось получить данные","Unable to retrieve data"));
            LinearLayout card=FluxSftpUi.card(activity,content);card.addView(label(failureMessage(reason),14,FluxSftpUi.TEXT));
            TextView retry=FluxSftpUi.primaryAction(activity,tr("Повторить","Retry"),this::refresh);addCompactAction(card,retry,10,0);return;
        }
        status.setTextColor(p.primary);status.setText(tr("Данные обновлены","Data updated"));
        if(selected==0){
            double cpu=previousCpu==null?Double.NaN:FluxRemoteMetrics.cpuUsage(previousCpu,data.cpu);previousCpu=data.cpu;cpuHistory.add(cpu);ramHistory.add(data.memory.ramUsage());
            LinearLayout row1=metricRow();
            addMetric(row1,"CPU",cpu,Double.isNaN(cpu)?tr("Ожидание второго измерения","Waiting for second sample"):tr("Загрузка процессора","Processor usage"));
            addMetric(row1,"RAM",data.memory.ramUsage(),amount(data.memory.total-data.memory.available,data.memory.total));
            LinearLayout row2=metricRow();
            addMetric(row2,"Swap",data.memory.swapUsage(),data.memory.swapTotal==0?tr("Не настроен","Not configured"):amount(data.memory.swapTotal-data.memory.swapFree,data.memory.swapTotal));
            addMetric(row2,tr("Диск /","Disk /"),data.disk.usage,amount(data.disk.used,data.disk.total));
            LinearLayout uptime=FluxSftpUi.card(activity,content);uptime.setPadding(dp(12),dp(8),dp(12),dp(8));
            LinearLayout upRow=new LinearLayout(activity);upRow.setGravity(Gravity.CENTER_VERTICAL);
            TextView upLabel=label(tr("Время работы сервера","Server uptime"),13,FluxSftpUi.MUTED);upRow.addView(upLabel,new LinearLayout.LayoutParams(0,-2,1));
            upRow.addView(label(String.format(Locale.ROOT,"%dd %02dh %02dm",data.uptime/86400,(data.uptime/3600)%24,(data.uptime/60)%60),16,FluxSftpUi.TEXT));uptime.addView(upRow);
            historyChart(tr("История CPU","CPU history"),cpuHistory,p.primary);
            historyChart(tr("История RAM","RAM history"),ramHistory,0xFF60A5FA);
            handler.postDelayed(tick,5000);
        }else if(selected==1||selected==2){
            status.setText(tr("Контейнеры: ","Containers: ")+data.containers.size());
            for(FluxContainerInventory.Entry e:data.containers){
                LinearLayout card=FluxSftpUi.card(activity,content);card.addView(label(e.name,16,FluxSftpUi.TEXT));
                detail(card,e.image,12,FluxSftpUi.MUTED,3);
                detail(card,e.status,12,e.status.startsWith("Up")?p.primary:FluxSftpUi.MUTED,3);
                detail(card,"ID: "+e.id.substring(0,12),11,FluxSftpUi.MUTED,2);
                containerActions(card,e,selected);
            }
            if(data.containers.isEmpty()){LinearLayout empty=FluxSftpUi.card(activity,content);empty.addView(label(tr("Контейнеров нет","No containers"),14,FluxSftpUi.MUTED));}
        }else{
            TextView newSession=FluxSftpUi.primaryAction(activity,tr("+ Новая tmux-сессия","+ New tmux session"),()->confirmTmux(FluxTmuxActions.Action.NEW_SESSION,null));newSession.setTextSize(12);
            addCompactAction(content,newSession,0,8);
            Set<String> sessions=new HashSet<>();Set<String> windows=new HashSet<>();
            for(FluxTmuxInventory.Pane pane:data.panes){
                sessions.add(pane.session);windows.add(pane.window);
                LinearLayout card=FluxSftpUi.card(activity,content);
                TextView paneTitle=label(tr("Панель ","Pane ")+pane.pane,15,FluxSftpUi.TEXT);paneTitle.setTypeface(null,Typeface.BOLD);card.addView(paneTitle);
                detail(card,tr("Сессия: ","Session: ")+FluxTmuxNames.display(data.sessionNames,pane.session),12,FluxSftpUi.TEXT,4);
                detail(card,tr("Окно: ","Window: ")+FluxTmuxNames.display(data.windowNames,pane.window),12,FluxSftpUi.MUTED,2);
                detail(card,pane.dead?tr("Завершена","Exited"):pane.windowActive&&pane.paneActive?tr("Активное окно и панель","Active window and pane"):tr("Доступна","Available"),12,pane.dead?p.error:p.primary,4);
                TextView manage=FluxSftpUi.action(activity,tr("Управление","Manage"),()->tmuxMenu(pane));manage.setTextSize(12);addCompactAction(card,manage,8,0);
            }
            status.setText(tr("Сессии: ","Sessions: ")+sessions.size()+" · "+tr("Окна: ","Windows: ")+windows.size()+" · "+tr("Панели: ","Panes: ")+data.panes.size());
            if(data.panes.isEmpty()){LinearLayout empty=FluxSftpUi.card(activity,content);empty.addView(label(tr("Нет активных панелей tmux","No active tmux panes"),14,FluxSftpUi.MUTED));}
        }
    }
    private void containerActions(LinearLayout card,FluxContainerInventory.Entry entry,int tab){
        FluxRemoteReadChannel.ContainerAction[] actions=FluxRemoteReadChannel.ContainerAction.values();
        String[] labels={tr("Запустить","Start"),tr("Остановить","Stop"),tr("Перезапустить","Restart"),tr("Логи","Logs")};
        LinearLayout line=new LinearLayout(activity);line.setOrientation(LinearLayout.HORIZONTAL);line.setPadding(0,dp(6),0,0);
        for(int i=0;i<actions.length;i++){
            final int index=i;TextView button=label(labels[i],12,FluxSftpUi.TEXT);
            FluxSftpUi.styleButton(activity,button,index==1?FluxSftpUi.BTN_DANGER:index==0?FluxSftpUi.BTN_PRIMARY:FluxSftpUi.BTN_SECONDARY,false);
            button.setTextSize(11.5f);button.setPadding(dp(2),0,dp(2),0);button.setMaxLines(2);
            button.setOnClickListener(v->confirmContainer(entry,tab,actions[index],labels[index]));
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(48),1);lp.setMargins(i==0?0:dp(2),0,i==3?0:dp(2),0);line.addView(button,lp);
        }
        card.addView(line);
    }
    private void confirmContainer(FluxContainerInventory.Entry entry,int tab,FluxRemoteReadChannel.ContainerAction action,String title){
        if(!active||loading||selected!=tab)return;
        if(action==FluxRemoteReadChannel.ContainerAction.LOGS){runContainer(entry,tab,action);return;}
        String engine=tab==1?"Docker":"Podman";
        AlertDialog d=new FluxSftpUi.StyledBuilder(activity).setTitle(title).setMessage(engine+" · "+entry.name+"\nID: "+entry.id.substring(0,12)+"\n\n"+tr("Операция изменит состояние выбранного контейнера и может прервать работающие процессы.","This operation changes the selected container state and may interrupt running processes.")).setPositiveButton(title,(x,w)->runContainer(entry,tab,action)).setNegativeButton(tr("Отмена","Cancel"),null).create();
        d.show();FluxSftpUi.style(activity,d);
    }
    private void runContainer(FluxContainerInventory.Entry entry,int tab,FluxRemoteReadChannel.ContainerAction action){
        if(!active||loading||selected!=tab)return;handler.removeCallbacks(tick);loading=true;actionInProgress=true;progress.setVisibility(View.VISIBLE);
        status.setTextColor(FluxSftpUi.MUTED);status.setText(action==FluxRemoteReadChannel.ContainerAction.LOGS?tr("Получение логов…","Loading logs…"):tr("Выполнение операции…","Working…"));
        for(TextView button:tabs)button.setEnabled(false);FluxRemoteReadChannel.ContainerEngine engine=tab==1?FluxRemoteReadChannel.ContainerEngine.DOCKER:FluxRemoteReadChannel.ContainerEngine.PODMAN;
        try{worker.execute(()->{FluxRemoteReadChannel.Result result=null;try{result=client.containerAction(engine,action,entry.id);}catch(Exception ignored){}final FluxRemoteReadChannel.Result answer=result;handler.post(()->finishContainer(entry,action,answer));});}
        catch(RejectedExecutionException e){finishContainer(entry,action,null);}
    }
    private void finishContainer(FluxContainerInventory.Entry entry,FluxRemoteReadChannel.ContainerAction action,FluxRemoteReadChannel.Result result){
        loading=false;actionInProgress=false;if(!active)return;for(TextView button:tabs)button.setEnabled(true);progress.setVisibility(View.GONE);
        if(action==FluxRemoteReadChannel.ContainerAction.LOGS&&result!=null){status.setText(tr("Логи получены","Logs loaded"));showContainerLogs(entry,result);return;}
        String message=result==null?tr("Результат не подтверждён. Проверьте состояние контейнера.","Result unconfirmed. Check container status."):tr("Операция выполнена","Operation completed");
        Toast.makeText(activity,message,Toast.LENGTH_LONG).show();refresh();
    }
    private void showContainerLogs(FluxContainerInventory.Entry entry,FluxRemoteReadChannel.Result result){
        String value=result.output+(result.stderr.isEmpty()?"":"\n--- stderr ---\n"+result.stderr);
        if(value.length()>65536)value=tr("Показан конец журнала\n","Showing end of log\n")+value.substring(value.length()-65536);
        if(value.isEmpty())value=tr("Журнал пуст","Log is empty");
        TextView text=label(value,12,FluxSftpUi.TEXT);text.setTypeface(Typeface.MONOSPACE);text.setTextIsSelectable(true);text.setPadding(dp(12),dp(10),dp(12),dp(10));
        ScrollView scroll=new ScrollView(activity);scroll.setBackgroundColor(p.elevated);scroll.addView(text);
        LinearLayout form=new LinearLayout(activity);FluxSftpUi.form(activity,form);
        form.addView(label(tr("Последние 200 строк · снимок журнала","Last 200 lines · log snapshot"),12,FluxSftpUi.MUTED));
        LinearLayout.LayoutParams slp=new LinearLayout.LayoutParams(-1,dp(300));slp.topMargin=dp(8);form.addView(scroll,slp);
        AlertDialog d=new FluxSftpUi.StyledBuilder(activity).setTitle(entry.name).setView(form).setPositiveButton(tr("Закрыть","Close"),null).create();
        if(d.getWindow()!=null)d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        d.show();if(d.getWindow()!=null)d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);FluxSftpUi.style(activity,d);
    }
    private void tmuxMenu(FluxTmuxInventory.Pane pane){
        if(!active||loading||selected!=3)return;
        String[] names={tr("Переименовать сессию","Rename session"),tr("Создать окно","New window"),tr("Переименовать окно","Rename window"),tr("Разделить горизонтально","Split horizontally"),tr("Разделить вертикально","Split vertically")};
        FluxTmuxActions.Action[] actions={FluxTmuxActions.Action.RENAME_SESSION,FluxTmuxActions.Action.NEW_WINDOW,FluxTmuxActions.Action.RENAME_WINDOW,FluxTmuxActions.Action.SPLIT_HORIZONTAL,FluxTmuxActions.Action.SPLIT_VERTICAL};
        String[] ids={pane.session,pane.session,pane.window,pane.pane,pane.pane};
        AlertDialog d=new FluxSftpUi.StyledBuilder(activity).setTitle("tmux · "+pane.pane).setItems(names,(x,i)->confirmTmux(actions[i],ids[i])).setNegativeButton(tr("Отмена","Cancel"),null).create();
        d.show();FluxSftpUi.style(activity,d);
    }
    private String tmuxTitle(FluxTmuxActions.Action action){
        switch(action){case NEW_SESSION:return tr("Создать сессию","New session");case RENAME_SESSION:return tr("Переименовать сессию","Rename session");case NEW_WINDOW:return tr("Создать окно","New window");case RENAME_WINDOW:return tr("Переименовать окно","Rename window");case SPLIT_HORIZONTAL:return tr("Разделить горизонтально","Split horizontally");case SPLIT_VERTICAL:return tr("Разделить вертикально","Split vertically");default:throw new IllegalArgumentException();}
    }
    private void confirmTmux(FluxTmuxActions.Action action,String id){
        if(!active||loading||selected!=3)return;
        LinearLayout form=new LinearLayout(activity);FluxSftpUi.form(activity,form);
        form.addView(label(id==null?tr("Новая отсоединённая сессия","New detached session"):tr("Объект tmux: ","tmux target: ")+id,13,FluxSftpUi.MUTED));
        final EditText input;
        if(FluxTmuxActions.needsName(action)){
            input=FluxSftpUi.input(activity,form,tr("Название","Name"),tr("Например: work","e.g. work"),"",android.text.InputType.TYPE_CLASS_TEXT);
            input.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(48)});
            TextView hint=label(tr("Латинские буквы, цифры, дефис и подчёркивание","Letters, numbers, hyphen and underscore"),11,FluxSftpUi.MUTED);hint.setPadding(dp(2),dp(5),0,0);form.addView(hint);
        }else input=null;
        AlertDialog d=new FluxSftpUi.StyledBuilder(activity).setTitle(tmuxTitle(action)).setView(form).setPositiveButton(tr("Подтвердить","Confirm"),null).setNegativeButton(tr("Отмена","Cancel"),null).create();
        d.show();FluxSftpUi.style(activity,d);
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            String name=input==null?"":input.getText().toString();
            if(FluxTmuxActions.needsName(action)&&!FluxTmuxActions.validName(name)){input.setError(tr("Некорректное название","Invalid name"));return;}
            d.dismiss();runTmux(action,id,name);
        });
    }
    private void runTmux(FluxTmuxActions.Action action,String id,String name){
        if(!active||loading||selected!=3)return;loading=true;actionInProgress=true;handler.removeCallbacks(tick);progress.setVisibility(View.VISIBLE);
        status.setText(tr("Выполнение операции tmux…","Running tmux operation…"));for(TextView button:tabs)button.setEnabled(false);
        try{worker.execute(()->{boolean success=false;try{if(active){client.tmuxAction(action,id,name);success=true;}}catch(Exception ignored){}final boolean ok=success;handler.post(()->finishTmux(ok));});}
        catch(RejectedExecutionException e){finishTmux(false);}
    }
    private void finishTmux(boolean ok){
        loading=false;actionInProgress=false;if(!active)return;for(TextView button:tabs)button.setEnabled(true);progress.setVisibility(View.GONE);
        Toast.makeText(activity,ok?tr("Операция выполнена","Operation completed"):tr("Результат не подтверждён. Проверьте список сессий.","Result unconfirmed. Check session list."),Toast.LENGTH_LONG).show();refresh();
    }
    private String amount(long used,long total){return String.format(Locale.ROOT,"%.2f / %.2f GiB",used/1048576.0,total/1048576.0);}
    private LinearLayout metricRow(){
        LinearLayout row=new LinearLayout(activity);row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(8);content.addView(row,lp);return row;
    }
    private void addMetric(LinearLayout row,String title,double value,String detailText){
        LinearLayout card=new LinearLayout(activity);card.setOrientation(LinearLayout.VERTICAL);card.setPadding(dp(12),dp(9),dp(12),dp(9));
        card.setBackground(FluxSftpUi.shapeStroke(activity,p.elevated,14,0xFF2A3535));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,-2,1);lp.setMargins(title.equals("CPU")||title.startsWith("Swap")?0:dp(3),0,title.equals("CPU")||title.startsWith("Swap")?dp(3):0,0);row.addView(card,lp);
        card.addView(label(title,12,FluxSftpUi.MUTED));
        card.addView(label(Double.isNaN(value)?"—":String.format(Locale.ROOT,"%.1f%%",value),22,FluxSftpUi.TEXT));
        if(!Double.isNaN(value)){
            ProgressBar bar=new ProgressBar(activity,null,android.R.attr.progressBarStyleHorizontal);bar.setIndeterminate(false);bar.setMax(1000);bar.setProgress((int)Math.round(value*10));
            bar.setProgressTintList(ColorStateList.valueOf(value>=90?p.error:value>=75?p.warning:p.primary));bar.setProgressBackgroundTintList(ColorStateList.valueOf(p.border));
            LinearLayout.LayoutParams blp=new LinearLayout.LayoutParams(-1,dp(4));blp.topMargin=dp(4);blp.bottomMargin=dp(4);card.addView(bar,blp);
        }
        card.addView(label(detailText,11,FluxSftpUi.MUTED));
    }
    private void historyChart(String title,FluxMetricHistory history,int color){
        double[] values=history.snapshot(),stats=FluxMetricHistory.stats(values);
        LinearLayout card=FluxSftpUi.card(activity,content);card.setPadding(dp(12),dp(8),dp(12),dp(8));
        card.addView(label(title,14,FluxSftpUi.TEXT));
        card.addView(label(tr("Последние измерения: ","Recent samples: ")+values.length+" / 60",11,FluxSftpUi.MUTED));
        FluxMetricChart chart=new FluxMetricChart(activity,values,color);chart.setContentDescription(title);
        LinearLayout.LayoutParams clp=new LinearLayout.LayoutParams(-1,dp(84));clp.topMargin=dp(4);card.addView(chart,clp);
        String detail=Double.isNaN(stats[1])?tr("Ожидание данных","Waiting for data"):String.format(Locale.ROOT,"Min %.1f%% · Avg %.1f%% · Max %.1f%%",stats[0],stats[1],stats[2]);
        card.addView(label(detail,11,FluxSftpUi.MUTED));
    }
    private String failureMessage(FluxRemoteReadChannel.FailureKind reason){
        if(reason==null)reason=FluxRemoteReadChannel.FailureKind.OTHER;
        String tool=selected==1?"Docker":selected==2?"Podman":selected==3?"tmux":tr("Системная команда","System command");
        switch(reason){
            case COMMAND_MISSING:return selected==3?tr("tmux не установлен на сервере. Установите его самостоятельно при необходимости.","tmux is not installed on the server. Install it manually if needed."):tool+" "+tr("не установлен или не найден в PATH. FluxShell не устанавливает контейнерные движки автоматически.","is not installed or not found in PATH. FluxShell never installs container engines automatically.");
            case PERMISSION:return tr("Недостаточно прав доступа: пользователь SSH не может обращаться к ","Permission denied: the SSH user cannot access ")+tool+"."+tr(" Проверьте группу docker/podman или права пользователя."," Check docker/podman group membership or user permissions.");
            case DAEMON:return tr("Служба Docker/Podman недоступна или не запущена.","Docker/Podman daemon is unavailable or not running.");
            case NO_TMUX_SERVER:return tr("Нет запущенного сервера tmux.","No running tmux server.");
            case TIMEOUT:return tr("Превышено время ожидания ответа сервера.","Request timed out.");
            case DISCONNECTED:return tr("SSH-соединение потеряно. Подключитесь повторно.","SSH disconnected. Reconnect.");
            case OUTPUT_LIMIT:return tr("Ответ сервера превышает допустимый размер.","Server response exceeds size limit.");
            case FORMAT:return tr("Неподдерживаемый формат ответа сервера.","Unsupported server response format.");
            default:return tr("Ошибка соединения или неизвестная ошибка. Проверьте подключение и доступность службы.","Connection error or unknown failure. Check connectivity and service availability.");
        }
    }
}
