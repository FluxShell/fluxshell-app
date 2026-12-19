package com.termux.app;

import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import androidx.appcompat.app.AlertDialog;
import com.termux.terminal.TerminalSession;
import com.termux.view.TerminalView;
import com.termux.view.TerminalViewClient;
import java.util.ArrayList;
import java.util.Locale;

final class FluxSplitWorkspace {
    private final TermuxActivity activity;
    private final TerminalViewClient viewClient;
    private final TerminalView primary;
    private final LinearLayout workspace;
    private final FrameLayout holder;
    private final TextView divider;
    private TerminalView secondary;
    private TerminalSession secondarySession,pendingSwap;
    private boolean switching=false,horizontal=false;
    private int ratio=50;
    private float secondaryDownX,secondaryDownY,secondaryLastY,scrollRemainder;
    private boolean secondaryDragging,secondaryGestureCancelled,dividerDragging,dividerGestureCancelled;
    private float dividerDown;
    private int dividerStartRatio,dividerPreviewRatio;

    private int touchSlop(){return android.view.ViewConfiguration.get(activity).getScaledTouchSlop();}

    private boolean secondaryTouch(View view,MotionEvent event){
        if(secondary==null||switching)return true;
        switch(event.getActionMasked()){
            case MotionEvent.ACTION_DOWN:
                secondaryDownX=event.getX();secondaryDownY=event.getY();secondaryLastY=event.getY();
                scrollRemainder=0;secondaryDragging=false;secondaryGestureCancelled=false;return true;
            case MotionEvent.ACTION_POINTER_DOWN:
                secondaryGestureCancelled=true;return true;
            case MotionEvent.ACTION_MOVE:
                if(secondaryGestureCancelled)return true;
                if(!secondaryDragging&&(Math.abs(event.getY()-secondaryDownY)>touchSlop()||Math.abs(event.getX()-secondaryDownX)>touchSlop()))secondaryDragging=true;
                if(secondaryDragging){
                    scrollRemainder+=secondaryLastY-event.getY();
                    int lineHeight=secondary.fluxHistoryLineHeight();
                    int rows=(int)(scrollRemainder/lineHeight);
                    if(rows!=0){secondary.fluxScrollReadOnlyHistory(rows);scrollRemainder-=rows*lineHeight;}
                }
                secondaryLastY=event.getY();return true;
            case MotionEvent.ACTION_UP:
                if(!secondaryDragging&&!secondaryGestureCancelled&&Math.abs(event.getX()-secondaryDownX)<=touchSlop()&&Math.abs(event.getY()-secondaryDownY)<=touchSlop())view.performClick();
                secondaryDragging=false;scrollRemainder=0;return true;
            case MotionEvent.ACTION_CANCEL:
                secondaryDragging=false;secondaryGestureCancelled=true;scrollRemainder=0;return true;
            default:return true;
        }
    }

    private boolean dividerTouch(View view,MotionEvent event){
        if(secondary==null||switching)return true;
        float position=horizontal?event.getRawX():event.getRawY();
        switch(event.getActionMasked()){
            case MotionEvent.ACTION_DOWN:
                dividerDown=position;dividerStartRatio=ratio;dividerPreviewRatio=ratio;dividerDragging=false;dividerGestureCancelled=false;return true;
            case MotionEvent.ACTION_POINTER_DOWN:
                dividerGestureCancelled=true;dividerDragging=false;refresh();return true;
            case MotionEvent.ACTION_MOVE:
                if(dividerGestureCancelled)return true;
                float delta=position-dividerDown;
                if(Math.abs(delta)>touchSlop())dividerDragging=true;
                if(dividerDragging){
                    int available=horizontal?workspace.getWidth()-divider.getWidth():workspace.getHeight()-divider.getHeight();
                    if(available>0)dividerPreviewRatio=Math.max(30,Math.min(70,dividerStartRatio+Math.round(delta*100f/available)));
                    divider.setText(horizontal?dividerPreviewRatio+"%":dividerPreviewRatio+" / "+(100-dividerPreviewRatio));
                }
                return true;
            case MotionEvent.ACTION_UP:
                if(dividerGestureCancelled){dividerDragging=false;refresh();return true;}
                if(dividerDragging){
                    ratio=dividerPreviewRatio;dividerDragging=false;applyLayout();
                }else if(Math.abs(position-dividerDown)<=touchSlop())view.performClick();
                return true;
            case MotionEvent.ACTION_CANCEL:
                dividerDragging=false;dividerGestureCancelled=true;refresh();return true;
            default:return true;
        }
    }

    FluxSplitWorkspace(TermuxActivity a,TerminalViewClient client){
        activity=a;viewClient=client;primary=a.getTerminalView();
        workspace=a.findViewById(com.termux.R.id.flux_split_workspace);
        holder=a.findViewById(com.termux.R.id.flux_split_secondary);
        divider=a.findViewById(com.termux.R.id.flux_split_divider);
        divider.setOnClickListener(v->showMenu());
        divider.setOnTouchListener(this::dividerTouch);
        divider.setContentDescription(tr("Настройки двух терминалов","Split screen settings"));
    }

    private String tr(String ru,String en){return Locale.getDefault().getLanguage().equals("ru")?ru:en;}
    private int dp(int value){return Math.round(value*activity.getResources().getDisplayMetrics().density);}
    private void message(String value){Toast.makeText(activity,value,Toast.LENGTH_SHORT).show();}
    private boolean member(TerminalSession session){
        return session!=null&&activity.getTermuxService()!=null&&activity.getTermuxService().getTermuxSessionForTerminalSession(session)!=null;
    }
    private String title(TerminalSession session){
        return session==null||session.mSessionName==null?tr("Терминал","Terminal"):session.mSessionName;
    }

    private void splitAction(FluxUi ui,FluxUi.Screen screen,String title,String description,boolean selected,Runnable run){android.widget.LinearLayout card=ui.card(screen.body);android.widget.Button button=ui.button(title,selected,run);button.setGravity(android.view.Gravity.START|android.view.Gravity.CENTER_VERTICAL);card.addView(button,new android.widget.LinearLayout.LayoutParams(-1,-2));if(!description.isEmpty()){android.widget.TextView subtitle=ui.text(description,13,ui.p.muted);subtitle.setPadding(ui.dp(4),ui.dp(8),ui.dp(4),0);card.addView(subtitle);}}
    private void finishChoice(FluxUi.Screen screen,FluxUi.Screen parent){screen.dialog.dismiss();if(parent!=null)parent.dialog.dismiss();}
    void showMenu(){
        if(activity.isFinishing()||activity.isDestroyed()||switching)return;
        if(secondary==null){chooseSession();return;}
        FluxUi ui=new FluxUi(activity);FluxUi.Screen screen=ui.screen(tr("Два терминала","Split screen"));android.widget.LinearLayout hero=ui.card(screen.body);hero.addView(ui.text(tr("Разделённый экран","Split workspace"),22,ui.p.primary));hero.addView(ui.text(tr("Активная панель: ","Active panel: ")+title(activity.getCurrentSession()),15,ui.p.text));hero.addView(ui.text(tr("Вторая панель: ","Second panel: ")+title(secondarySession),14,ui.p.muted));ui.section(screen.body,tr("УПРАВЛЕНИЕ ПАНЕЛЯМИ","PANEL MANAGEMENT"));
        splitAction(ui,screen,tr("Поменять панели местами","Swap panels"),tr("Переключить активный терминал","Switch active terminal"),false,()->{screen.dialog.dismiss();swap();});
        splitAction(ui,screen,tr("Выбрать второй терминал","Choose second terminal"),tr("Открытые локальные и SSH-сессии","Open local and SSH sessions"),false,()->chooseSession(screen));
        splitAction(ui,screen,tr("Расположение панелей","Panel orientation"),horizontal?tr("Рядом","Side by side"):tr("Друг под другом","Top and bottom"),false,()->chooseOrientation(screen));
        splitAction(ui,screen,tr("Размеры панелей","Panel proportions"),ratio+" / "+(100-ratio),false,()->chooseRatio(screen));
        screen.action(tr("Закрыть разделение","Exit split screen"),false,()->{screen.dialog.dismiss();close();});screen.show();
    }

    private void chooseSession(){chooseSession(null);}
    private void chooseSession(FluxUi.Screen parent){
        TermuxService service=activity.getTermuxService();
        TerminalSession current=activity.getCurrentSession();
        if(service==null||current==null||current.getEmulator()==null||viewClient==null){message(tr("Терминал ещё не готов","Terminal not ready"));return;}
        ArrayList<TerminalSession> choices=new ArrayList<>();
        for(int i=0;i<service.getTermuxSessionsSize();i++){
            if(service.getTermuxSession(i)==null)continue;
            TerminalSession session=service.getTermuxSession(i).getTerminalSession();
            if(session!=null&&session!=current&&session.isRunning()&&session.getEmulator()!=null)choices.add(session);
        }
        if(choices.isEmpty()){message(tr("Откройте ещё одну локальную или SSH-сессию","Open another local or SSH session first"));return;}
        FluxUi ui=new FluxUi(activity);FluxUi.Screen screen=ui.screen(tr("Второй терминал","Second terminal"));android.widget.LinearLayout currentCard=ui.card(screen.body);currentCard.addView(ui.text(tr("ТЕКУЩАЯ СЕССИЯ","CURRENT SESSION"),12,ui.p.muted));currentCard.addView(ui.text(title(current),20,ui.p.text));ui.section(screen.body,tr("ДОСТУПНЫЕ СЕССИИ","AVAILABLE SESSIONS")+" ("+choices.size()+")");
        for(TerminalSession session:choices){boolean selected=session==secondarySession;splitAction(ui,screen,title(session),selected?tr("Текущая вторая панель","Current second panel"):tr("Активная сессия","Running session"),selected,()->{finishChoice(screen,parent);open(session);});}screen.show();
    }

    private void open(TerminalSession session){
        if(!member(session)||!session.isRunning()||session==activity.getCurrentSession()||switching)return;
        if(secondary==null){
            secondary=new TerminalView(activity,null);
            secondary.setTerminalViewClient(viewClient);
            secondary.setTextSize(activity.getPreferences().getFontSize());
            java.io.File font=new java.io.File(activity.getFilesDir(),"home/.termux/font.ttf");
            try{secondary.setTypeface(font.isFile()?Typeface.createFromFile(font):Typeface.MONOSPACE);}
            catch(Exception e){secondary.setTypeface(Typeface.MONOSPACE);}
            secondary.setOnClickListener(v->swap());
            secondary.setFocusableInTouchMode(false);secondary.setFocusable(false);
            secondary.setOnTouchListener(this::secondaryTouch);
            holder.addView(secondary,new FrameLayout.LayoutParams(-1,-1));
        }else secondary.attachSession(null);
        secondarySession=session;
        boolean reveal=divider.getVisibility()!=View.VISIBLE;
        holder.setVisibility(View.VISIBLE);divider.setVisibility(View.VISIBLE);
        if(reveal)FluxUiMotion.enter(divider);
        applyLayout();
        secondary.attachSession(session);
        activity.getDrawer().closeDrawers();
        primary.requestFocus();
        refresh();
    }

    private void chooseOrientation(){chooseOrientation(null);}
    private void chooseOrientation(FluxUi.Screen parent){FluxUi ui=new FluxUi(activity);FluxUi.Screen screen=ui.screen(tr("Расположение панелей","Panel orientation"));splitAction(ui,screen,tr("Друг под другом","Top and bottom"),tr("Вертикальное расположение","Vertical layout"),!horizontal,()->{finishChoice(screen,parent);horizontal=false;applyLayout();});splitAction(ui,screen,tr("Рядом","Side by side"),tr("Горизонтальное расположение","Horizontal layout"),horizontal,()->{finishChoice(screen,parent);horizontal=true;applyLayout();});screen.show();}

    private void chooseRatio(){chooseRatio(null);}
    private void chooseRatio(FluxUi.Screen parent){FluxUi ui=new FluxUi(activity);FluxUi.Screen screen=ui.screen(tr("Размеры панелей","Panel proportions"));int[] values={30,50,70};for(int value:values){splitAction(ui,screen,value+" / "+(100-value),tr("Размер активной панели: ","Active panel size: ")+value+"%",ratio==value,()->{finishChoice(screen,parent);ratio=value;applyLayout();});}screen.show();}

    private void applyLayout(){
        if(secondary==null)return;
        workspace.setOrientation(horizontal?LinearLayout.HORIZONTAL:LinearLayout.VERTICAL);
        primary.setLayoutParams(horizontal?new LinearLayout.LayoutParams(0,-1,ratio):new LinearLayout.LayoutParams(-1,0,ratio));
        holder.setLayoutParams(horizontal?new LinearLayout.LayoutParams(0,-1,100-ratio):new LinearLayout.LayoutParams(-1,0,100-ratio));
        divider.setLayoutParams(horizontal?new LinearLayout.LayoutParams(dp(48),-1):new LinearLayout.LayoutParams(-1,dp(40)));
        workspace.requestLayout();refresh();
    }

    private void swap(){
        if(switching||secondary==null||!member(secondarySession)||activity.getTermuxTerminalSessionClient()==null)return;
        activity.getTermuxTerminalSessionClient().setCurrentSession(secondarySession);
        primary.requestFocus();
    }

    void beforeSwitch(TerminalSession target){
        if(secondary==null||target!=secondarySession||switching)return;
        switching=true;pendingSwap=activity.getCurrentSession();
        secondary.attachSession(null);secondarySession=null;
    }

    void afterSwitch(){
        if(!switching)return;
        TerminalSession old=pendingSwap;pendingSwap=null;switching=false;
        if(secondary==null)return;
        if(!member(old)||old==activity.getCurrentSession()){close();return;}
        secondarySession=old;secondary.attachSession(old);refresh();
    }

    void update(TerminalSession session){
        if(secondary!=null&&secondarySession==session&&secondary.mEmulator!=null&&!switching)secondary.fluxRefreshReadOnlyHistory();
    }

    void refresh(){
        if(secondary==null||switching)return;
        if(!member(secondarySession)||secondarySession==activity.getCurrentSession()){close();return;}
        if(!dividerDragging)divider.setText(horizontal?"⇄":"⇄  "+title(secondarySession)+"  ·  "+tr("Настройки","Settings"));
        secondary.setContentDescription(title(secondarySession)+" · "+tr("Нажмите для переключения","Tap to activate"));
        secondary.invalidate();
    }

    void close(){
        switching=false;pendingSwap=null;secondarySession=null;
        secondaryDragging=false;secondaryGestureCancelled=true;dividerDragging=false;dividerGestureCancelled=true;scrollRemainder=0;
        if(secondary!=null){secondary.attachSession(null);holder.removeView(secondary);secondary=null;}
        divider.animate().cancel();divider.setAlpha(1f);
        holder.setVisibility(View.GONE);divider.setVisibility(View.GONE);
        workspace.setOrientation(LinearLayout.VERTICAL);
        primary.setLayoutParams(new LinearLayout.LayoutParams(-1,0,1));
        holder.setLayoutParams(new LinearLayout.LayoutParams(-1,0,1));
        workspace.requestLayout();
    }
}
