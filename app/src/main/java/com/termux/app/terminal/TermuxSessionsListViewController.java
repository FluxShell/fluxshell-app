package com.termux.app.terminal;

import android.annotation.SuppressLint;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.StyleSpan;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;

import com.termux.R;
import com.termux.app.TermuxActivity;
import com.termux.shared.termux.shell.command.runner.terminal.TermuxSession;
import com.termux.shared.theme.NightMode;
import com.termux.shared.theme.ThemeUtils;
import com.termux.terminal.TerminalSession;

import java.util.List;

public class TermuxSessionsListViewController extends ArrayAdapter<TermuxSession> implements AdapterView.OnItemClickListener, AdapterView.OnItemLongClickListener {

    final TermuxActivity mActivity;

    final StyleSpan boldSpan = new StyleSpan(Typeface.BOLD);
    final StyleSpan italicSpan = new StyleSpan(Typeface.ITALIC);

    public TermuxSessionsListViewController(TermuxActivity activity, List<TermuxSession> sessionList) {
        super(activity.getApplicationContext(), R.layout.item_terminal_sessions_list, sessionList);
        this.mActivity = activity;
    }

    private int dp(int value){return Math.round(value*mActivity.getResources().getDisplayMetrics().density);}
    private String tr(String ru,String en){return java.util.Locale.getDefault().getLanguage().equals("ru")?ru:en;}
    private android.graphics.drawable.GradientDrawable surface(int color,int border){android.graphics.drawable.GradientDrawable shape=new android.graphics.drawable.GradientDrawable();shape.setColor(color);shape.setCornerRadius(dp(12));shape.setStroke(dp(1),border);return shape;}
    private final class SessionCard extends android.widget.LinearLayout {
        final TextView name,description,indicator,more;
        SessionCard(){
            super(mActivity);setOrientation(HORIZONTAL);setGravity(android.view.Gravity.CENTER_VERTICAL);setPadding(dp(12),dp(10),dp(12),dp(10));setMinimumHeight(dp(68));setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS);
            indicator=new TextView(mActivity);indicator.setText("●");indicator.setTextSize(15);indicator.setGravity(android.view.Gravity.CENTER);addView(indicator,new LayoutParams(dp(24),dp(40)));
            android.widget.LinearLayout content=new android.widget.LinearLayout(mActivity);content.setOrientation(VERTICAL);content.setPadding(dp(6),0,dp(8),0);addView(content,new LayoutParams(0,-2,1));
            name=new TextView(mActivity);name.setTextSize(14);name.setTypeface(null,Typeface.BOLD);name.setTextColor(0xFFE2E8F0);name.setSingleLine(true);name.setEllipsize(TextUtils.TruncateAt.END);content.addView(name);
            description=new TextView(mActivity);description.setTextSize(12);description.setTextColor(0xFF94A3B8);description.setSingleLine(true);description.setEllipsize(TextUtils.TruncateAt.END);description.setPadding(0,dp(4),0,0);content.addView(description);
            more=new TextView(mActivity);more.setText("⋮");more.setTextSize(23);more.setGravity(android.view.Gravity.CENTER);more.setTextColor(0xFF94A3B8);more.setFocusable(false);more.setContentDescription(tr("Управление сессией","Session actions"));addView(more,new LayoutParams(dp(48),dp(48)));
        }
    }
    @SuppressLint("SetTextI18n")
    @NonNull
    @Override public View getView(int position,View convertView,@NonNull ViewGroup parent){
        SessionCard card=convertView instanceof SessionCard?(SessionCard)convertView:new SessionCard();
        TermuxSession item=getItem(position);TerminalSession session=item==null?null:item.getTerminalSession();
        boolean selected=session!=null&&session==mActivity.getCurrentSession();
        card.setBackground(surface(selected?0xFF20352F:0xFF19232F,selected?0xFF34D399:0xFF263241));
        card.more.setEnabled(session!=null);card.more.setOnClickListener(v->{if(session!=null)openSessionActions(session);});card.name.setTextColor(0xFFE2E8F0);card.description.setVisibility(View.VISIBLE);card.description.setTextColor(0xFF94A3B8);
        if(session==null){card.name.setText(tr("Терминал","Terminal"));card.description.setText(tr("Сессия недоступна","Session unavailable"));card.indicator.setTextColor(0xFF94A3B8);return card;}
        String title=session.mSessionName;
        card.name.setText(TextUtils.isEmpty(title)?tr("Терминал ","Terminal ")+(position+1):title);
        boolean running=session.isRunning();
        card.indicator.setTextColor(running?com.termux.app.FluxSshStatus.tabColor(session):session.getExitStatus()==0?0xFF94A3B8:0xFFF87171);
        String detail=running?tr("Сессия запущена","Session running"):session.getExitStatus()==0?tr("Завершена","Finished"):tr("Ошибка завершения","Exited with error")+" · "+session.getExitStatus();
        card.description.setText(detail);if(running){com.termux.app.FluxSshStatus.render(card.description,session);if(card.description.getVisibility()!=View.VISIBLE){card.description.setText(detail);card.description.setVisibility(View.VISIBLE);card.description.setTextColor(0xFF94A3B8);}}card.name.setTextColor(selected?0xFF34D399:0xFFE2E8F0);return card;
    }

    private boolean sessionAvailable(TerminalSession session){return mActivity.getTermuxService()!=null&&mActivity.getTermuxService().getTermuxSessionForTerminalSession(session)!=null;}
    private void sessionAction(android.widget.LinearLayout body,String title,int color,Runnable action){
        TextView row=new TextView(mActivity);row.setText(title);row.setTextColor(color);row.setTextSize(15);row.setGravity(android.view.Gravity.CENTER_VERTICAL);row.setPadding(dp(14),0,dp(14),0);row.setMinHeight(dp(48));row.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x3334D399),surface(0xFF19232F,0xFF263241),null));row.setFocusable(true);row.setOnClickListener(v->action.run());android.widget.LinearLayout.LayoutParams lp=new android.widget.LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(8);body.addView(row,lp);
    }
    private void openSessionActions(TerminalSession session){
        if(!sessionAvailable(session))return;
        android.widget.LinearLayout body=new android.widget.LinearLayout(mActivity);body.setOrientation(android.widget.LinearLayout.VERTICAL);body.setPadding(dp(16),dp(8),dp(16),dp(12));body.setBackgroundColor(0xFF101418);
        String title=TextUtils.isEmpty(session.mSessionName)?tr("Терминальная сессия","Terminal session"):session.mSessionName;
        androidx.appcompat.app.AlertDialog dialog=new androidx.appcompat.app.AlertDialog.Builder(mActivity,R.style.FluxShell_Dialog).setTitle(title).setView(body).setNegativeButton(tr("Закрыть","Close"),null).create();
        sessionAction(body,tr("Открыть сессию","Open session"),0xFF34D399,()->{dialog.dismiss();if(sessionAvailable(session)){mActivity.getTermuxTerminalSessionClient().setCurrentSession(session);mActivity.getDrawer().closeDrawers();}});
        sessionAction(body,tr("Переименовать","Rename"),0xFFE2E8F0,()->{dialog.dismiss();if(sessionAvailable(session))mActivity.getTermuxTerminalSessionClient().renameSession(session);});
        sessionAction(body,session.isRunning()?tr("Завершить сессию","End session"):tr("Удалить завершённую сессию","Remove finished session"),0xFFF87171,()->{dialog.dismiss();if(!sessionAvailable(session))return;if(!session.isRunning()){mActivity.getTermuxTerminalSessionClient().removeFinishedSession(session);return;}new androidx.appcompat.app.AlertDialog.Builder(mActivity,R.style.FluxShell_Dialog).setTitle(tr("Завершить сессию?","End session?")).setMessage(tr("Соединение будет закрыто. Незавершённые операции могут прерваться.","The connection will close. Pending operations may be interrupted.")).setNegativeButton(tr("Отмена","Cancel"),null).setPositiveButton(tr("Завершить","End"),(x,y)->{if(sessionAvailable(session)&&session.isRunning())session.finishIfRunning();}).show();});
        dialog.show();if(dialog.getWindow()!=null)dialog.getWindow().setBackgroundDrawable(surface(0xFF101418,0xFF263241));
    }

    @Override
    public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
        TermuxSession clickedSession = getItem(position);
        mActivity.getTermuxTerminalSessionClient().setCurrentSession(clickedSession.getTerminalSession());
        mActivity.getDrawer().closeDrawers();
    }

    @Override
    public boolean onItemLongClick(AdapterView<?> parent, View view, int position, long id) {
        final TermuxSession selectedSession = getItem(position);
        mActivity.getTermuxTerminalSessionClient().renameSession(selectedSession.getTerminalSession());
        return true;
    }

}
