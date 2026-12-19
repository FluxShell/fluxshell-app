package com.termux.app;

import android.graphics.Typeface;
import android.text.*;
import android.text.style.ForegroundColorSpan;
import android.view.*;
import android.widget.*;
import java.util.*;
final class FluxCodexDiffViewer {
 static void show(TermuxActivity a,List<FluxCodexDiff.Entry> entries,boolean ru){
  if(a.isFinishing()||a.isDestroyed()||entries.isEmpty())return;
  FluxUi ui=new FluxUi(a);FluxUi.Screen screen=ui.screen(ru?"Изменения проекта":"Project changes");LinearLayout root=screen.body;
  int pad=Math.round(12*a.getResources().getDisplayMetrics().density);root.setPadding(pad,pad,pad,pad);
  root.setBackgroundColor(ui.p.background);
  Spinner files=new Spinner(a);ArrayList<String> labels=new ArrayList<>();
  for(FluxCodexDiff.Entry entry:entries)labels.add(entry.path+"  +"+entry.added+" / -"+entry.removed+(entry.truncated?" …":""));
  ArrayAdapter<String> adapter=new ArrayAdapter<>(a,android.R.layout.simple_spinner_item,labels);adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);files.setAdapter(adapter);root.addView(files);
  TextView info=new TextView(a);info.setTextColor(ui.p.muted);root.addView(info);
  ScrollView scroll=new ScrollView(a);HorizontalScrollView horizontal=new HorizontalScrollView(a);
  TextView code=new TextView(a);code.setTypeface(Typeface.MONOSPACE);code.setTextSize(12);code.setTextColor(ui.p.text);code.setTextIsSelectable(true);code.setPadding(pad,pad,pad,pad);
  horizontal.addView(code);scroll.addView(horizontal);root.addView(scroll,new LinearLayout.LayoutParams(-1,ui.dp(360)));
  files.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
   public void onNothingSelected(AdapterView<?> parent){}
   public void onItemSelected(AdapterView<?> parent,View view,int position,long id){
    if(position<0||position>=entries.size())return;
    FluxCodexDiff.Entry entry=entries.get(position);
    info.setText((ru?"Только просмотр":"Preview only")+" | +"+entry.added+" / -"+entry.removed+(entry.truncated?(ru?" | Обрезано":" | Truncated"):""));
    SpannableStringBuilder text=new SpannableStringBuilder();boolean hunk=false;
    for(String line:entry.diff.split(String.valueOf((char)10),-1)){
     int start=text.length();text.append(line).append((char)10);int color=0;
     if(line.startsWith("@@")){hunk=true;color=ui.p.secondary;}
     else if(line.startsWith("diff --git")){hunk=false;color=ui.p.muted;}
     else if(hunk&&line.startsWith("+"))color=ui.p.primary;
     else if(hunk&&line.startsWith("-"))color=ui.p.error;
     if(color!=0)text.setSpan(new ForegroundColorSpan(color),start,text.length(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }
    code.setText(text);scroll.scrollTo(0,0);horizontal.scrollTo(0,0);
   }
  });
  screen.show();
 }
}
