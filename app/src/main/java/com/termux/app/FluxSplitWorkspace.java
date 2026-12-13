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

    void showMenu(){
        if(activity.isFinishing()||activity.isDestroyed()||switching)return;
        if(secondary==null){chooseSession();return;}
        new AlertDialog.Builder(activity,com.termux.R.style.FluxShell_Dialog)
            .setTitle(tr("Два терминала","Split screen"))
            .setItems(new String[]{tr("Поменять панели местами","Swap panels"),tr("Выбрать второй терминал","Choose second terminal"),tr("Расположение панелей","Panel orientation"),tr("Размеры панелей","Panel proportions"),tr("Закрыть разделение","Exit split screen")},(d,w)->{
                if(w==0)swap();
                else if(w==1)chooseSession();
                else if(w==2)chooseOrientation();
                else if(w==3)chooseRatio();
                else close();
            }).setNegativeButton(tr("Отмена","Cancel"),null).show();
    }

    private void chooseSession(){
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
        String[] names=new String[choices.size()];
        for(int i=0;i<choices.size();i++)names[i]=title(choices.get(i));
        new AlertDialog.Builder(activity,com.termux.R.style.FluxShell_Dialog)
            .setTitle(tr("Второй терминал","Second terminal"))
            .setItems(names,(d,w)->open(choices.get(w))).setNegativeButton(tr("Отмена","Cancel"),null).show();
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

    private void chooseOrientation(){
        new AlertDialog.Builder(activity,com.termux.R.style.FluxShell_Dialog)
            .setTitle(tr("Расположение","Orientation"))
            .setSingleChoiceItems(new String[]{tr("Друг под другом","Top and bottom"),tr("Рядом","Side by side")},horizontal?1:0,(d,w)->{horizontal=w==1;d.dismiss();applyLayout();})
            .setNegativeButton(tr("Отмена","Cancel"),null).show();
    }

    private void chooseRatio(){
        int[] values={30,50,70};
        new AlertDialog.Builder(activity,com.termux.R.style.FluxShell_Dialog)
            .setTitle(tr("Размер активной панели","Active panel size"))
            .setSingleChoiceItems(new String[]{"30 / 70","50 / 50","70 / 30"},ratio==30?0:ratio==70?2:1,(d,w)->{ratio=values[w];d.dismiss();applyLayout();})
            .setNegativeButton(tr("Отмена","Cancel"),null).show();
    }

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
