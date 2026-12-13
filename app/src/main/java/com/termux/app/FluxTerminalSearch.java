package com.termux.app;

import android.graphics.Color;
import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.widget.*;
import androidx.appcompat.app.AlertDialog;
import com.termux.terminal.TerminalSession;
import com.termux.terminal.TerminalEmulator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class FluxTerminalSearch {
    private static final int MAX_ROWS=2000,MAX_CHARS=500000,MAX_MATCHES=10000;
    private static final class Row {
        final int number;final String text;
        Row(int number,String text){this.number=number;this.text=text;}
    }
    private static final class Match {
        final int row,start,end;
        Match(int row,int start,int end){this.row=row;this.start=start;this.end=end;}
    }
    private final TermuxActivity activity;
    private final ArrayList<Row> rows=new ArrayList<>();
    private final ArrayList<Match> matches=new ArrayList<>();
    private TerminalSession session;
    private EditText query;
    private TextView counter,preview,info;
    private ScrollView scroll;
    private int selected=0;
    private boolean truncated=false,capped=false;
    FluxTerminalSearch(TermuxActivity a){activity=a;}
    private String tr(String ru,String en){return Locale.getDefault().getLanguage().equals("ru")?ru:en;}
    private int dp(int n){return Math.round(n*activity.getResources().getDisplayMetrics().density);}
    private void message(String value){Toast.makeText(activity,value,Toast.LENGTH_SHORT).show();}
    private TextView label(String value,int size,int color){TextView v=new TextView(activity);v.setText(value);v.setTextSize(size);v.setTextColor(color);return v;}
    private boolean capture(){
        if(session==null||activity.getCurrentSession()!=session||session.getEmulator()==null)return false;
        TerminalEmulator emulator=session.getEmulator();rows.clear();int chars=0;
        int oldest=-emulator.getScreen().getActiveTranscriptRows();
        int newest=emulator.getRows()-1;
        int first=Math.max(oldest,newest-MAX_ROWS+1);
        for(int row=newest;row>=first;row--){
            String line=emulator.getScreen().getSelectedText(0,row,emulator.getColumns(),row,false);
            if(line==null)line="";
            if(chars+line.length()>MAX_CHARS)break;
            rows.add(new Row(row,line));chars+=line.length();
        }
        Collections.reverse(rows);
        truncated=rows.isEmpty()||rows.get(0).number>oldest;
        return true;
    }
    private Pattern pattern(){String value=query.getText().toString();return value.isEmpty()?null:Pattern.compile(Pattern.quote(value),Pattern.CASE_INSENSITIVE|Pattern.UNICODE_CASE);}
    private void find(){
        matches.clear();capped=false;Pattern p=pattern();
        if(p!=null)for(int i=0;i<rows.size();i++){Matcher m=p.matcher(rows.get(i).text);while(m.find()){if(matches.size()>=MAX_MATCHES){capped=true;break;}matches.add(new Match(i,m.start(),m.end()));}if(capped)break;}
        selected=matches.isEmpty()?0:matches.size()-1;render();
    }
    private void render(){
        info.setText(tr("Строк в снимке: ","Snapshot rows: ")+rows.size()+(truncated?tr(" · история ограничена"," · history limited"):""));
        if(matches.isEmpty()){counter.setText("0 / 0");preview.setText(query.length()==0?tr("Введите текст для поиска","Enter text to search"):tr("Совпадений нет","No matches"));return;}
        counter.setText((selected+1)+" / "+matches.size()+(capped?"+":""));
        Match current=matches.get(selected);Pattern p=pattern();SpannableStringBuilder result=new SpannableStringBuilder();
        for(int i=Math.max(0,current.row-2);i<=Math.min(rows.size()-1,current.row+2);i++){
            String line=rows.get(i).text;int offset=result.length();result.append(line);
            Matcher m=p.matcher(line);
            while(m.find()){
                boolean active=i==current.row&&m.start()==current.start;
                result.setSpan(new BackgroundColorSpan(active?0xFFFBBF24:0xFF854D0E),offset+m.start(),offset+m.end(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                result.setSpan(new ForegroundColorSpan(active?Color.BLACK:0xFFFEF3C7),offset+m.start(),offset+m.end(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            result.append("\n");
        }
        preview.setText(result);scroll.scrollTo(0,0);
    }
    private void step(int direction){if(matches.isEmpty())return;selected=(selected+direction+matches.size())%matches.size();render();}
    private void add(LinearLayout row,String title,Runnable action){Button b=new Button(activity);b.setText(title);b.setAllCaps(false);b.setTextSize(12);b.setMinHeight(dp(48));b.setPadding(dp(4),0,dp(4),0);b.setOnClickListener(v->action.run());row.addView(b,new LinearLayout.LayoutParams(0,-2,1));}
    void show(){
        if(activity.isFinishing()||activity.isDestroyed())return;session=activity.getCurrentSession();
        if(!capture()){message(tr("Нет доступной истории терминала","Terminal history unavailable"));return;}
        LinearLayout body=new LinearLayout(activity);body.setOrientation(LinearLayout.VERTICAL);body.setPadding(dp(14),dp(8),dp(14),dp(8));body.setBackgroundColor(0xFF090D13);
        query=new EditText(activity);query.setSingleLine(true);query.setHint(tr("Текст для поиска","Search text"));query.setTextColor(0xFFE2E8F0);query.setHintTextColor(0xFF94A3B8);query.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(256)});body.addView(query);
        info=label("",12,0xFF94A3B8);body.addView(info);
        counter=label("",16,0xFF34D399);counter.setGravity(android.view.Gravity.CENTER);counter.setPadding(0,dp(8),0,dp(8));body.addView(counter);
        LinearLayout controls=new LinearLayout(activity);add(controls,tr("Назад","Previous"),()->step(-1));add(controls,tr("Далее","Next"),()->step(1));add(controls,tr("Обновить","Refresh"),()->{if(capture())find();else message(tr("Сессия изменилась","Session changed"));});body.addView(controls);
        scroll=new ScrollView(activity);preview=label("",13,0xFFE2E8F0);preview.setTypeface(Typeface.MONOSPACE);preview.setTextIsSelectable(true);preview.setPadding(dp(10),dp(10),dp(10),dp(10));preview.setBackgroundColor(0xFF19232F);scroll.addView(preview);body.addView(scroll,new LinearLayout.LayoutParams(-1,dp(150)));
        query.addTextChangedListener(new android.text.TextWatcher(){public void beforeTextChanged(CharSequence s,int start,int count,int after){}public void onTextChanged(CharSequence s,int start,int before,int count){find();}public void afterTextChanged(android.text.Editable e){}});
        find();
        AlertDialog dialog=new AlertDialog.Builder(activity,com.termux.R.style.FluxShell_Dialog).setTitle(tr("Поиск в терминале","Terminal search")).setView(body).setPositiveButton(tr("Перейти","Reveal"),null).setNegativeButton(tr("Закрыть","Close"),null).create();
        dialog.show();dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{if(matches.isEmpty())return;Row row=rows.get(matches.get(selected).row);if(activity.getTerminalView().fluxRevealHistoryRow(session,row.number,row.text)){dialog.dismiss();}else message(tr("История изменилась. Нажмите Обновить.","History changed. Tap Refresh."));});
    }
}
