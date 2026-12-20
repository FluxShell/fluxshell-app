package com.termux.app;

import android.app.Dialog;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.text.InputFilter;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicBoolean;

final class FluxLargeEditor {
 interface SaveCopy{void save(String target,File file,AtomicBoolean cancelled)throws Exception;}
 private final TermuxActivity activity;private final String name;private FluxPagedDraft draft;private final ExecutorService worker;private final SaveCopy publisher;private final Runnable onClosed;private final Dialog dialog;
 private EditText editor;private TextView status,pageInfo,cancelButton;private int page=-1;private int totalPages;private long totalLines=1;private String baseline="";private boolean busy,closed,dirty;private final FluxEditHistory history=new FluxEditHistory();private boolean applyingHistory,syntaxRunning;private int syntaxRevision;
 private final android.os.Handler syntaxHandler=new android.os.Handler(android.os.Looper.getMainLooper());private final Runnable syntaxTask=this::requestSyntax;
 private String lastQuery="";private AtomicBoolean operation;
 private String tr(String ru,String en){return java.util.Locale.getDefault().getLanguage().equals("ru")?ru:en;}
 private int dp(int n){return FluxSftpUi.dp(activity,n);}
 static FluxLargeEditor show(TermuxActivity a,String name,FluxPagedDraft draft,ExecutorService worker,SaveCopy save,Runnable close){return new FluxLargeEditor(a,name,draft,worker,save,close);}
 private FluxLargeEditor(TermuxActivity a,String n,FluxPagedDraft d,ExecutorService w,SaveCopy p,Runnable c){activity=a;name=n;draft=d;worker=w;publisher=p;onClosed=c;totalPages=d.pageCount();dialog=new FluxDialog(a,android.R.style.Theme_Material_NoActionBar);open();}
 private TextView action(LinearLayout row,String title,Runnable run){TextView v=FluxSftpUi.action(activity,title,()->{if(!busy&&!closed)run.run();});v.setTextSize(12);v.setPadding(dp(6),dp(8),dp(6),dp(8));LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,-2,1);lp.setMargins(dp(3),dp(4),dp(3),dp(4));row.addView(v,lp);return v;}
 private void open(){
  dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);dialog.setCancelable(false);dialog.setOnKeyListener((d,key,event)->{if(key!=android.view.KeyEvent.KEYCODE_BACK)return false;if(event.getAction()==android.view.KeyEvent.ACTION_UP&&!event.isCanceled())confirmClose();return true;});LinearLayout root=new LinearLayout(activity);FluxSftpUi.form(activity,root);
  LinearLayout header=new LinearLayout(activity);header.setGravity(Gravity.CENTER_VERTICAL);TextView back=FluxSftpUi.action(activity,"",this::confirmClose);FluxSftpUi.squareIcon(activity,back,com.termux.R.drawable.ic_flux_nav_back,FluxSftpUi.TEXT);back.setContentDescription(tr("Закрыть","Close"));header.addView(back,new LinearLayout.LayoutParams(dp(48),dp(48)));
  TextView title=FluxSftpUi.label(activity,name,21,FluxSftpUi.TEXT);title.setTypeface(null,Typeface.BOLD);title.setMaxLines(2);title.setEllipsize(android.text.TextUtils.TruncateAt.END);title.setPadding(dp(10),0,0,0);header.addView(title,new LinearLayout.LayoutParams(0,-2,1));root.addView(header);
  pageInfo=FluxSftpUi.label(activity,"",12,FluxSftpUi.MUTED);pageInfo.setPadding(0,dp(8),0,dp(8));root.addView(pageInfo);
  LinearLayout nav=new LinearLayout(activity);action(nav,tr("Назад","Previous"),()->{if(page>0)runJob(page-1,0,null);});action(nav,tr("Страница","Page"),()->jump(false));action(nav,tr("Строка","Line"),()->jump(true));action(nav,tr("Далее","Next"),()->{if(page+1<totalPages)runJob(page+1,0,null);});root.addView(nav);LinearLayout searchRow=new LinearLayout(activity);action(searchRow,tr("Найти текст","Find text"),this::search);action(searchRow,tr("Найти далее","Find next"),()->{if(lastQuery.isEmpty())search();else runJob(page,0,null,lastQuery);});action(searchRow,tr("Заменить всё","Replace all"),this::askReplace);root.addView(searchRow);LinearLayout historyRow=new LinearLayout(activity);action(historyRow,tr("Отменить","Undo"),()->applyHistory(true));action(historyRow,tr("Повторить","Redo"),()->applyHistory(false));root.addView(historyRow);
  editor=new EditText(activity);editor.setTextColor(FluxSftpUi.TEXT);editor.setTextSize(14);editor.setTypeface(Typeface.MONOSPACE);editor.setGravity(Gravity.TOP|Gravity.START);editor.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_MULTI_LINE|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);editor.setTypeface(Typeface.MONOSPACE);editor.setHorizontallyScrolling(true);editor.setBackground(FluxSftpUi.shape(activity,FluxDesignTokens.DARK.elevated,12));editor.setPadding(dp(12),dp(12),dp(12),dp(12));editor.setSaveEnabled(false);editor.setSaveFromParentEnabled(false);editor.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);editor.setFilters(new InputFilter[]{new InputFilter.LengthFilter(FluxPagedText.MAX_EDIT_BYTES)});if(android.os.Build.VERSION.SDK_INT>=26)editor.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);LinearLayout.LayoutParams field=new LinearLayout.LayoutParams(-1,0,1);field.topMargin=dp(8);field.bottomMargin=dp(8);root.addView(editor,field);
  editor.addTextChangedListener(new android.text.TextWatcher(){
   private String removed="";
   public void beforeTextChanged(CharSequence value,int start,int count,int after){if(!applyingHistory)removed=value.subSequence(start,start+count).toString();}
   public void onTextChanged(CharSequence value,int start,int before,int count){if(!applyingHistory)history.record(start,removed,value.subSequence(start,start+count).toString());}
   public void afterTextChanged(android.text.Editable value){removed="";if(!applyingHistory)scheduleSyntax();}
  });

  status=FluxSftpUi.label(activity,"",12,FluxSftpUi.MUTED);status.setPadding(0,dp(6),0,dp(6));root.addView(status);
  LinearLayout footer=new LinearLayout(activity);TextView save=action(footer,tr("Сохранить копию","Save copy"),this::askSave);save.setTextColor(FluxDesignTokens.DARK.onPrimary);save.setBackground(FluxSftpUi.ripple(activity,FluxSftpUi.ACCENT));action(footer,tr("Закрыть","Close"),this::confirmClose);root.addView(footer);
  cancelButton=FluxSftpUi.action(activity,tr("Отменить операцию","Cancel operation"),()->{if(operation!=null)operation.set(true);cancelButton.setEnabled(false);});cancelButton.setTextColor(FluxDesignTokens.DARK.error);cancelButton.setBackground(FluxSftpUi.ripple(activity,0xFF451F2B));cancelButton.setVisibility(View.GONE);root.addView(cancelButton);
  dialog.setContentView(root);dialog.setOnDismissListener(x->release());dialog.show();Window window=dialog.getWindow();if(window!=null){window.setBackgroundDrawable(new ColorDrawable(FluxSftpUi.BG));window.setLayout(-1,-1);window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE|WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);FluxSftpUi.safeFullscreen(window,root);}root.setFocusableInTouchMode(true);root.requestFocus();runJob(0,0,null);
 }
 private EditText input(String hint){EditText v=FluxSftpUi.inputInRow(activity,null,hint,"",android.text.InputType.TYPE_CLASS_TEXT);return v;}
 private void jump(boolean line){if(page<0)return;LinearLayout form=new LinearLayout(activity);FluxSftpUi.form(activity,form);String jumpLabel=line?tr("Номер строки","Line number"):tr("Номер страницы","Page number");form.addView(FluxSftpUi.fieldLabel(activity,jumpLabel));EditText v=input(jumpLabel);v.setInputType(InputType.TYPE_CLASS_NUMBER);v.setFilters(new InputFilter[]{new InputFilter.LengthFilter(10)});form.addView(v,new LinearLayout.LayoutParams(-1,dp(48)));androidx.appcompat.app.AlertDialog a=new FluxSftpUi.StyledBuilder(activity).setTitle(line?tr("Перейти к строке","Go to line"):tr("Перейти к странице","Go to page")).setView(form).setPositiveButton(tr("Перейти","Go"),null).setNegativeButton(tr("Отмена","Cancel"),null).create();a.show();FluxSftpUi.style(activity,a);a.getButton(-1).setOnClickListener(x->{try{long n=Long.parseLong(v.getText().toString());if(n<1||(!line&&n>totalPages))throw new NumberFormatException();a.dismiss();if(line)runJob(page,n,null);else runJob((int)n-1,0,null);}catch(NumberFormatException e){v.setError(tr("Некорректный номер","Invalid number"));}});}
 private void search(){
  if(page<0||busy||closed)return;LinearLayout form=new LinearLayout(activity);FluxSftpUi.form(activity,form);String searchLabel=tr("Текст для поиска","Search text");form.addView(FluxSftpUi.fieldLabel(activity,searchLabel));EditText v=input(searchLabel);v.setFilters(new InputFilter[]{new InputFilter.LengthFilter(FluxPagedSearch.MAX_QUERY)});v.setText(lastQuery);form.addView(v,new LinearLayout.LayoutParams(-1,dp(48)));TextView hint=FluxSftpUi.label(activity,tr("Поиск от курсора до конца файла с учётом регистра.","Search from cursor to end of file, case sensitive."),12,FluxSftpUi.MUTED);hint.setPadding(0,dp(8),0,dp(8));form.addView(hint);
  androidx.appcompat.app.AlertDialog a=new FluxSftpUi.StyledBuilder(activity).setTitle(tr("Поиск по файлу","Search file")).setView(form).setPositiveButton(tr("Найти","Find"),null).setNegativeButton(tr("Отмена","Cancel"),null).create();a.show();FluxSftpUi.style(activity,a);a.getButton(-1).setOnClickListener(x->{String query=v.getText().toString();if(query.isEmpty()){v.setError(tr("Введите текст","Enter text"));return;}lastQuery=query;a.dismiss();runJob(page,0,null,query);});
 }
 private void askReplace(){
  if(page<0||busy||closed)return;
  LinearLayout form=new LinearLayout(activity);FluxSftpUi.form(activity,form);String findLabel=tr("Найти","Find"),replaceLabel=tr("Заменить на","Replace with");form.addView(FluxSftpUi.fieldLabel(activity,findLabel));EditText query=input(findLabel),replacement=input(replaceLabel);form.addView(FluxSftpUi.fieldLabel(activity,replaceLabel));
  query.setFilters(new InputFilter[]{new InputFilter.LengthFilter(FluxPagedReplace.MAX_QUERY)});replacement.setFilters(new InputFilter[]{new InputFilter.LengthFilter(FluxPagedReplace.MAX_REPLACEMENT)});query.setText(lastQuery);form.addView(query,new LinearLayout.LayoutParams(-1,dp(48)));
  LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,dp(48));form.addView(replacement,lp);
  TextView hint=FluxSftpUi.label(activity,tr("Замена всех совпадений во всём черновике с учётом регистра. Оригинал на сервере не изменится.","Replace all case-sensitive matches in the draft. The remote original is preserved."),12,FluxSftpUi.MUTED);hint.setPadding(0,dp(12),0,dp(8));form.addView(hint);
  androidx.appcompat.app.AlertDialog a=new FluxSftpUi.StyledBuilder(activity).setTitle(tr("Заменить всё","Replace all")).setView(form).setPositiveButton(tr("Заменить","Replace"),null).setNegativeButton(tr("Отмена","Cancel"),null).create();a.show();FluxSftpUi.style(activity,a);
  a.getButton(-1).setOnClickListener(v->{String q=query.getText().toString(),r=replacement.getText().toString();if(q.isEmpty()){query.setError(tr("Введите текст","Enter text"));return;}a.dismiss();new FluxSftpUi.StyledBuilder(activity).setTitle(tr("Подтвердите замену","Confirm replacement")).setMessage(tr("Изменить все совпадения в текущем черновике?","Change every match in the current draft?")).setNegativeButton(tr("Отмена","Cancel"),null).setPositiveButton(tr("Заменить всё","Replace all"),(x,w)->runReplace(q,r)).show();});
 }
 private void runReplace(String query,String replacement){
  if(busy||closed||page<0)return;final int previous=page;final String value=editor.getText().toString();final boolean edited=!value.equals(baseline);final AtomicBoolean token=new AtomicBoolean();operation=token;setBusy(true);status.setText(tr("Замена по всему файлу…","Replacing throughout file…"));status.setTextColor(FluxSftpUi.ACCENT);
  worker.execute(()->{
   File result=null;FluxPagedDraft candidate=null;String content=null,error=null;long matches=0,lines=1,last=1,length=0;int pages=1;
   try{
    if(edited)draft.update(previous,value,token);
    FluxPagedReplace.Result replaced=FluxPagedReplace.replace(draft,query,replacement,draft.cacheDirectory(),token);result=replaced.file;matches=replaced.matches;
    if(matches>0){
     candidate=new FluxPagedDraft(FluxPagedText.scan(result,token));result=null;content=candidate.read(0);lines=candidate.lineCount();length=candidate.size();pages=candidate.pageCount();for(int i=0;i<content.length();i++)if(content.charAt(i)==10)last++;
     if(token.get())throw new IOException("Cancelled");FluxPagedDraft old=draft;draft=candidate;candidate=null;try{old.close();}catch(IOException ignored){android.util.Log.w("FluxShell","Previous draft cleanup failed");}
    }
   }catch(Exception e){error=e.getMessage()==null?"Replacement failed":e.getMessage();}
   finally{if(result!=null&&!result.delete())android.util.Log.w("FluxShell","Replacement cleanup failed");if(candidate!=null)try{candidate.close();}catch(IOException ignored){}}
   final String text=content,reason=error;final long count=matches,lineCount=lines,lastLine=last,bytes=length;final int pageCount=pages;
   activity.runOnUiThread(()->{
    if(closed)return;operation=null;setBusy(false);if(edited)dirty=true;
    if(reason!=null){status.setText(token.get()?tr("Замена отменена","Replacement cancelled"):"Replacement size limit".equals(reason)?tr("Результат превысит 100 МиБ","Result exceeds 100 MiB"):tr("Замена не завершена","Replacement incomplete"));status.setTextColor(0xFFF87171);return;}
    if(count==0){status.setText(tr("Совпадений нет","No matches"));status.setTextColor(FluxSftpUi.MUTED);return;}
    dirty=true;page=0;totalPages=pageCount;totalLines=lineCount;baseline=text;loadContent(text,true);editor.setSelection(0);pageInfo.setText("1 / "+totalPages+" · "+tr("Строки ","Lines ")+"1–"+lastLine+" / "+totalLines);status.setText(tr("Заменено: ","Replaced: ")+count+" · "+String.format(java.util.Locale.ROOT,"%.2f MiB",bytes/1048576.0));status.setTextColor(FluxSftpUi.ACCENT);
   });
  });
 }
 private void askSave(){if(page<0)return;LinearLayout form=new LinearLayout(activity);FluxSftpUi.form(activity,form);TextView hint=FluxSftpUi.label(activity,tr("Оригинал останется без изменений. Существующие файлы не перезаписываются.","The original is preserved. Existing files are not overwritten."),13,FluxSftpUi.MUTED);hint.setPadding(0,0,0,dp(12));form.addView(hint);EditText v=input(tr("Имя новой копии","New copy name"));v.setText(name+".edited");form.addView(v);androidx.appcompat.app.AlertDialog a=new FluxSftpUi.StyledBuilder(activity).setTitle(tr("Сохранить на сервер","Save to server")).setView(form).setPositiveButton(tr("Сохранить","Save"),null).setNegativeButton(tr("Отмена","Cancel"),null).create();a.show();FluxSftpUi.style(activity,a);a.getButton(-1).setOnClickListener(x->{String target=v.getText().toString();if(target.equals(name)||!FluxSftpClient.validMutationName(target)){v.setError(tr("Введите другое имя файла","Enter a different file name"));return;}a.dismiss();runJob(page,0,target);});}
 private void applyHistory(boolean undo){
  if(busy||closed||page<0)return;
  try{
   FluxEditHistory.Change change=undo?history.undo(editor.getText()):history.redo(editor.getText());
   if(change==null){status.setText(undo?tr("Нет изменений для отмены","Nothing to undo"):tr("Нет изменений для повтора","Nothing to redo"));return;}
   applyingHistory=true;
   try{editor.getText().replace(change.start,change.start+change.before.length(),change.after);editor.setSelection(Math.min(editor.length(),change.start+change.after.length()));}
   finally{applyingHistory=false;}
   status.setText(undo?tr("Изменение отменено","Change undone"):tr("Изменение повторено","Change redone"));status.setTextColor(FluxSftpUi.ACCENT);scheduleSyntax();
  }catch(IllegalStateException e){history.clear();status.setText(tr("История изменений сброшена","Edit history reset"));status.setTextColor(0xFFF87171);}
 }
 private void loadContent(String value,boolean reset){
  if(reset||!editor.getText().toString().equals(value))history.clear();applyingHistory=true;
  try{editor.setText(value);}finally{applyingHistory=false;}scheduleSyntax();
 }
 private void scheduleSyntax(){syntaxRevision++;syntaxHandler.removeCallbacks(syntaxTask);if(!closed&&!busy)syntaxHandler.postDelayed(syntaxTask,350);}
 private void clearSyntax(){
  android.text.Editable text=editor.getText();
  for(android.text.style.ForegroundColorSpan span:text.getSpans(0,text.length(),android.text.style.ForegroundColorSpan.class))text.removeSpan(span);
 }
 private void requestSyntax(){
  if(closed||busy||syntaxRunning||editor==null)return;
  if(editor.length()>65536){clearSyntax();return;}
  final String value=editor.getText().toString();final int revision=syntaxRevision;syntaxRunning=true;
  try{worker.execute(()->{
   java.util.ArrayList<FluxEditorSyntax.Token> tokens=new java.util.ArrayList<>();
   try{for(FluxEditorSyntax.Token token:FluxEditorSyntax.scan(name,value)){if(tokens.size()>=4096)break;tokens.add(token);}}
   catch(RuntimeException ignored){tokens.clear();}
   activity.runOnUiThread(()->{
    syntaxRunning=false;if(closed)return;
    if(busy||revision!=syntaxRevision){if(!busy){syntaxHandler.removeCallbacks(syntaxTask);syntaxHandler.postDelayed(syntaxTask,100);}return;}
    clearSyntax();android.text.Editable text=editor.getText();
    for(FluxEditorSyntax.Token token:tokens)if(token.start>=0&&token.end>token.start&&token.end<=text.length())text.setSpan(new android.text.style.ForegroundColorSpan(token.color),token.start,token.end,android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
   });
  });}catch(java.util.concurrent.RejectedExecutionException ignored){syntaxRunning=false;}
 }
 private void setBusy(boolean value){busy=value;editor.setEnabled(!value);cancelButton.setVisibility(value?View.VISIBLE:View.GONE);cancelButton.setEnabled(value);}
 private void runJob(int destination,long line,String target){runJob(destination,line,target,null);}
 private void runJob(int destination,long line,String target,String query){
  if(busy||closed)return;final int previous=page;final int searchOffset=Math.max(0,editor.getSelectionEnd());final String value=editor.getText().toString();final boolean edited=previous>=0&&!value.equals(baseline);final AtomicBoolean token=new AtomicBoolean();operation=token;setBusy(true);status.setText(target==null?tr("Обработка страницы…","Processing page…"):tr("Сборка и отправка копии…","Preparing and uploading copy…"));status.setTextColor(FluxSftpUi.ACCENT);
  worker.execute(()->{String content=null,error=null;int next=destination,offset=0,selectionEnd=-1;boolean crossPage=false;long first=1,last=1,lines=1,bytes=0;boolean saved=false;File output=null;
   try{if(edited)draft.update(previous,value,token);if(token.get())throw new IOException("Cancelled");if(line>0){FluxPagedDraft.LinePosition position=draft.locate(line);next=position.page;offset=position.offset;}if(query!=null){FluxPagedSearch.Match match=FluxPagedSearch.find(draft,query,previous,searchOffset,token);if(match==null)throw new IOException("Search not found");next=match.startPage;offset=match.startOffset;crossPage=match.endPage!=next;selectionEnd=crossPage?Integer.MAX_VALUE:match.endOffset;}content=draft.read(next);first=draft.firstLine(next);last=first;for(int i=0;i<content.length();i++)if(content.charAt(i)==10)last++;lines=draft.lineCount();bytes=draft.size();if(target!=null){output=draft.materialize(token);publisher.save(target,output,token);saved=true;}}
   catch(Exception failure){error=failure.getMessage();if(error==null)error="Operation failed";}finally{if(output!=null&&!output.delete())android.util.Log.w("FluxShell","Editor output cleanup failed");}
   final String text=content,reason=error;final int selected=next,cursor=offset,matchEnd=selectionEnd;final boolean cross=crossPage;final long start=first,end=last,count=lines,length=bytes;final boolean complete=saved;
   activity.runOnUiThread(()->{if(closed)return;operation=null;setBusy(false);if(edited)dirty=true;if(reason!=null){status.setText(token.get()?tr("Операция отменена","Operation cancelled"):"Search not found".equals(reason)?tr("До конца файла совпадений нет","No more matches to end of file"):"Invalid line number".equals(reason)?tr("Строка вне диапазона","Line out of range"):tr("Операция не завершена. Проверьте размер, место и соединение.","Operation incomplete. Check size, free space and connection."));status.setTextColor(0xFFF87171);return;}boolean resetHistory=page!=selected;page=selected;totalLines=count;baseline=text;loadContent(text,resetHistory);editor.setSelection(Math.min(cursor,editor.length()),matchEnd<0?Math.min(cursor,editor.length()):Math.min(matchEnd,editor.length()));pageInfo.setText((page+1)+" / "+totalPages+" · "+tr("Строки ","Lines ")+start+"–"+end+" / "+totalLines);if(complete)dirty=false;status.setText((complete?tr("Копия сохранена","Copy saved"):dirty?tr("Есть изменения","Modified"):tr("Готово","Ready"))+" · "+String.format(java.util.Locale.ROOT,"%.2f MiB",length/1048576.0));if(query!=null)status.setText(cross?tr("Совпадение продолжается на следующей странице","Match continues on the next page"):tr("Совпадение найдено","Match found"));status.setTextColor(FluxSftpUi.ACCENT);});
  });
 }
 private void confirmClose(){if(busy||closed)return;if(!dirty&&editor.getText().toString().equals(baseline)){destroy();return;}new FluxSftpUi.StyledBuilder(activity).setTitle(tr("Несохранённые изменения","Unsaved changes")).setMessage(tr("Закрыть редактор без сохранения копии?","Close without saving a copy?")).setNegativeButton(tr("Продолжить","Continue"),null).setPositiveButton(tr("Закрыть","Close"),(d,w)->destroy()).show();}
 void destroy(){release();if(dialog.isShowing())dialog.dismiss();}
 private void release(){if(closed)return;closed=true;syntaxHandler.removeCallbacksAndMessages(null);history.clear();if(operation!=null)operation.set(true);worker.execute(()->{try{draft.close();}catch(IOException e){android.util.Log.w("FluxShell","Draft cleanup failed");}});onClosed.run();}
}
