package com.termux.app;
import android.widget.*;
import android.view.*;
import java.util.*;
import java.text.DateFormat;
final class FluxCodexHistoryViewer {
 interface Delete {void remove(String id);}
 static void show(TermuxActivity a,List<FluxCodexHistoryEntry> entries,boolean ru,Delete delete){
  if(a.isFinishing()||a.isDestroyed())return;
  FluxUi ui=new FluxUi(a);FluxUi.Screen screen=ui.screen(ru?"История Flux AI":"Flux AI history");
  if(entries.isEmpty()){LinearLayout card=ui.card(screen.body);card.addView(ui.text(ru?"Нет сохранённых диалогов":"No saved conversations",15,ui.p.muted));}
  for(FluxCodexHistoryEntry e:entries){LinearLayout card=ui.card(screen.body);TextView path=ui.text(e.project,15,ui.p.text);path.setMaxLines(2);path.setTypeface(null,android.graphics.Typeface.BOLD);card.addView(path);card.addView(ui.text(DateFormat.getDateTimeInstance().format(new Date(e.updatedAt)),12,ui.p.muted));card.setBackground(ui.ripple(ui.p.surface));card.setFocusable(true);card.setOnClickListener(v->detail(a,e,ru,delete,screen));}
  screen.show();
 }
 private static void detail(TermuxActivity a,FluxCodexHistoryEntry e,boolean ru,Delete delete,FluxUi.Screen parent){
  FluxUi ui=new FluxUi(a);FluxUi.Screen screen=ui.screen(ru?"Переписка":"Conversation");
  LinearLayout card=ui.card(screen.body);card.addView(ui.text(e.project,14,ui.p.primary));card.addView(ui.text(DateFormat.getDateTimeInstance().format(new Date(e.updatedAt)),12,ui.p.muted));
  TextView text=ui.text(e.text,15,ui.p.text);text.setTextIsSelectable(true);text.setLineSpacing(ui.dp(4),1f);screen.body.addView(text);
  screen.action(ru?"Удалить диалог":"Delete conversation",false,()->new FluxSftpUi.StyledBuilder(a).setMessage(ru?"Удалить сохранённый диалог?":"Delete saved conversation?").setNegativeButton(android.R.string.cancel,null).setPositiveButton(ru?"Удалить":"Delete",(v,w)->{screen.dialog.dismiss();parent.dialog.dismiss();delete.remove(e.id);}).show());screen.show();
 }
}
