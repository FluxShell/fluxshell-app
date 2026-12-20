package com.termux.app;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.text.*;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.content.Context;
import android.widget.*;
import com.termux.view.TerminalView;
import com.termux.terminal.*;
import java.util.Locale;
import java.util.concurrent.*;
final class FluxTerminalSearchPanel {
 private final TermuxActivity activity;private final TerminalView view;private final TerminalSession session;
 private final Handler handler=new Handler(Looper.getMainLooper());
 private final ExecutorService worker=Executors.newSingleThreadExecutor();
 private FluxDialog popup;private EditText query;private TextView status;private CheckBox exact;private Button previous,next,copy;
 private Future<?> running;private boolean closed;private int generation,index;
 private FluxSearchSnapshot snapshot;private com.termux.terminal.FluxTerminalSearch.Result result;
 private final Runnable delayed=this::search;
 private final View.OnAttachStateChangeListener attachListener=new View.OnAttachStateChangeListener(){public void onViewAttachedToWindow(View v){}public void onViewDetachedFromWindow(View v){if(popup!=null)popup.dismiss();}};
 static void show(TermuxActivity a,TerminalView v){if(v!=null&&v.getCurrentSession()!=null)new FluxTerminalSearchPanel(a,v).open();}
 private FluxTerminalSearchPanel(TermuxActivity a,TerminalView v){activity=a;view=v;session=v.getCurrentSession();}
 private String tr(String ru,String en){return Locale.getDefault().getLanguage().equals("ru")?ru:en;}
 private int dp(int n){return Math.round(n*activity.getResources().getDisplayMetrics().density);}
 private Button button(String text,String description,Runnable action){FluxUi ui=new FluxUi(activity);Button b=ui.button(text,false,action);b.setTextColor(new android.content.res.ColorStateList(new int[][]{{-android.R.attr.state_enabled},{}},new int[]{ui.p.muted,ui.p.primary}));b.setTextSize(19);b.setMinWidth(0);b.setMinimumWidth(0);b.setPadding(dp(4),0,dp(4),0);b.setContentDescription(description);return b;}
 private void open(){FluxUi ui=new FluxUi(activity);
  LinearLayout body=new LinearLayout(activity);body.setOrientation(android.widget.LinearLayout.VERTICAL);body.setPadding(dp(8),dp(3),dp(8),dp(3));GradientDrawable background=new GradientDrawable();background.setColor(ui.p.surface);background.setCornerRadius(dp(16));body.setBackground(background);
  LinearLayout first=new LinearLayout(activity);first.setGravity(Gravity.CENTER_VERTICAL);query=new EditText(activity);query.setSingleLine(true);query.setTextColor(ui.p.text);query.setBackground(ui.shape(ui.p.elevated,12));query.setPadding(dp(12),0,dp(12),0);query.setHintTextColor(ui.p.muted);query.setHint(tr("Поиск по терминалу","Search terminal"));query.setTextSize(15);query.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);query.setFilters(new InputFilter[]{new InputFilter.LengthFilter(com.termux.terminal.FluxTerminalSearch.MAX_QUERY)});first.addView(query,new LinearLayout.LayoutParams(0,dp(48),1));first.addView(button("×",tr("Закрыть поиск","Close search"),()->popup.dismiss()),new LinearLayout.LayoutParams(dp(48),dp(48)));body.addView(first);
  LinearLayout controls=new LinearLayout(activity);controls.setGravity(Gravity.CENTER_VERTICAL);previous=button("↑",tr("Предыдущее совпадение","Previous match"),()->navigate(-1));next=button("↓",tr("Следующее совпадение","Next match"),()->navigate(1));controls.addView(previous,new LinearLayout.LayoutParams(dp(48),dp(48)));controls.addView(next,new LinearLayout.LayoutParams(dp(48),dp(48)));exact=new CheckBox(activity);exact.setText("Aa");exact.setTextColor(ui.p.text);exact.setButtonTintList(new android.content.res.ColorStateList(new int[][]{{android.R.attr.state_checked},{}},new int[]{ui.p.primary,ui.p.muted}));exact.setContentDescription(tr("Учитывать регистр","Match case"));controls.addView(exact);controls.addView(button("↻",tr("Обновить историю","Refresh history"),this::schedule),new LinearLayout.LayoutParams(0,dp(48),1));copy=button("⧉",tr("Копировать совпадение","Copy match"),this::copyMatch);controls.addView(copy,new LinearLayout.LayoutParams(0,dp(48),1));controls.addView(button("⇊",tr("В конец терминала","Terminal bottom"),()->{popup.dismiss();view.fluxScrollToBottom();}),new LinearLayout.LayoutParams(0,dp(48),1));body.addView(controls);
  status=new TextView(activity);status.setTextColor(ui.p.primary);status.setTextSize(12);status.setPadding(dp(6),dp(2),dp(6),dp(4));body.addView(status);status.setText(tr("Введите текст для поиска","Enter search text"));navigationEnabled(false);
  popup=new FluxDialog(activity);popup.requestWindowFeature(Window.FEATURE_NO_TITLE);popup.setContentView(body);popup.setCanceledOnTouchOutside(true);popup.setOnDismissListener(d->close());Window popupWindow=popup.getWindow();if(popupWindow!=null){popupWindow.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));popupWindow.setGravity(Gravity.TOP);popupWindow.setLayout(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT);popupWindow.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);popupWindow.addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN);popupWindow.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);}view.addOnAttachStateChangeListener(attachListener);
  query.addTextChangedListener(new TextWatcher(){public void beforeTextChanged(CharSequence s,int start,int count,int after){}public void onTextChanged(CharSequence s,int start,int before,int count){schedule();}public void afterTextChanged(Editable e){}});exact.setOnCheckedChangeListener((b,c)->schedule());query.setOnEditorActionListener((v,a,event)->{if(result!=null&&!result.matches.isEmpty())navigate(1);else schedule();return true;});query.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH|android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
  if(!activity.isFinishing()&&!activity.isDestroyed())popup.show();query.requestFocus();query.post(()->{if(!closed){InputMethodManager im=(InputMethodManager)activity.getSystemService(Context.INPUT_METHOD_SERVICE);if(im!=null)im.showSoftInput(query,InputMethodManager.SHOW_IMPLICIT);}});
 }
 private void navigationEnabled(boolean enabled){previous.setEnabled(enabled);next.setEnabled(enabled);copy.setEnabled(enabled);}
 private void schedule(){if(closed)return;generation++;handler.removeCallbacks(delayed);if(running!=null)running.cancel(true);result=null;snapshot=null;view.fluxClearSearch();navigationEnabled(false);if(query.length()==0){status.setText(tr("Введите текст для поиска","Enter search text"));return;}status.setText(tr("Поиск…","Searching…"));handler.postDelayed(delayed,220);}
 private void search(){if(closed)return;if(view.getCurrentSession()!=session||activity.isFinishing()||activity.isDestroyed()){popup.dismiss();return;}String text=query.getText().toString();if(text.isEmpty())return;final int request=generation;final boolean sensitive=exact.isChecked();final FluxSearchSnapshot captured=view.fluxCaptureSearch();if(captured==null){status.setText(tr("Терминал недоступен","Terminal unavailable"));return;}running=worker.submit(()->{try{com.termux.terminal.FluxTerminalSearch.Result found=captured.find(text,sensitive);if(Thread.currentThread().isInterrupted())return;handler.post(()->{if(closed||request!=generation)return;if(view.getCurrentSession()!=session){popup.dismiss();return;}snapshot=captured;result=found;index=Math.max(0,found.matches.size()-1);render();});}catch(RuntimeException error){handler.post(()->{if(!closed&&request==generation)status.setText(tr("Ошибка поиска","Search failed"));});}});}
 private void navigate(int direction){if(closed||result==null||result.matches.isEmpty())return;if(view.getCurrentSession()!=session){popup.dismiss();return;}index=(index+direction+result.matches.size())%result.matches.size();render();}
 private void render(){int total=result.matches.size();if(!view.fluxShowSearchResult(snapshot,result,index)){status.setText(tr("История изменилась — обновляем…","History changed — refreshing…"));schedule();return;}navigationEnabled(total>0);String label=total==0?tr("Совпадений нет","No matches"):(index+1)+" / "+total+(result.truncated?"+":"");if(snapshot.limited)label+=" · "+tr("Часть истории","Partial history");status.setText(label);}
 private void copyMatch(){
  if(closed||snapshot==null||result==null||result.matches.isEmpty())return;
  if(!view.fluxShowSearchResult(snapshot,result,index)){schedule();return;}
  StringBuilder text=new StringBuilder();
  for(com.termux.terminal.FluxTerminalSearch.Span span:result.matches.get(index).spans){com.termux.terminal.FluxTerminalSearch.Row row=snapshot.row(span.row);if(row==null||span.start<0||span.end>row.text.length()||span.start>=span.end)return;text.append(row.text,span.start,span.end);}
  if(text.length()==0)return;android.content.ClipboardManager clipboard=(android.content.ClipboardManager)activity.getSystemService(Context.CLIPBOARD_SERVICE);if(clipboard!=null){clipboard.setPrimaryClip(android.content.ClipData.newPlainText("FluxShell",text.toString()));Toast.makeText(activity,tr("Совпадение скопировано","Match copied"),Toast.LENGTH_SHORT).show();}
 }
 private void close(){if(closed)return;closed=true;generation++;handler.removeCallbacksAndMessages(null);if(running!=null)running.cancel(true);worker.shutdownNow();view.removeOnAttachStateChangeListener(attachListener);view.fluxClearSearch();if(query!=null){InputMethodManager im=(InputMethodManager)activity.getSystemService(Context.INPUT_METHOD_SERVICE);if(im!=null)im.hideSoftInputFromWindow(query.getWindowToken(),0);}}
}
