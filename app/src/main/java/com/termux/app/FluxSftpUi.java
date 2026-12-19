package com.termux.app;
import android.content.*;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.*;
import android.text.method.*;
import android.view.*;
import android.widget.*;
import androidx.appcompat.app.AlertDialog;
import java.util.Locale;
final class FluxSftpUi {
 static final int BG=0xFF0B1018,SURFACE=0xFF141D2A,ACCENT=0xFF4ADE80,TEXT=0xFFF1F5F9,MUTED=0xFF94A3B8;
 static int dp(Context c,int n){return Math.round(n*c.getResources().getDisplayMetrics().density);}
 static String tr(String ru,String en){return Locale.getDefault().getLanguage().equals("ru")?ru:en;}
 static GradientDrawable shape(Context c,int color,int radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(c,radius));return d;}
 static Drawable ripple(Context c,int color){return new RippleDrawable(ColorStateList.valueOf(0x224ADE80),shape(c,color,12),shape(c,Color.WHITE,12));}
 static TextView label(Context c,String value,int size,int color){TextView v=new TextView(c);v.setText(value);v.setTextSize(size);v.setTextColor(color);return v;}
 static void form(Context c,LinearLayout v){v.setOrientation(LinearLayout.VERTICAL);v.setPadding(dp(c,16),dp(c,10),dp(c,16),dp(c,12));v.setBackgroundColor(BG);}
 static LinearLayout card(Context c,LinearLayout parent){LinearLayout v=new LinearLayout(c);v.setOrientation(LinearLayout.VERTICAL);v.setPadding(dp(c,16),dp(c,14),dp(c,16),dp(c,14));v.setBackground(shape(c,SURFACE,16));LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(c,12);parent.addView(v,lp);return v;}
 static TextView action(Context c,String value,Runnable callback){TextView v=label(c,value,14,ACCENT);v.setGravity(Gravity.CENTER);v.setMinHeight(dp(c,48));v.setPadding(dp(c,12),dp(c,8),dp(c,12),dp(c,8));v.setBackground(ripple(c,0xFF203B30));v.setFocusable(true);v.setOnClickListener(w->callback.run());return v;}
 static ArrayAdapter<String> adapter(Context c,java.util.List<String> values){ArrayAdapter<String> a=new ArrayAdapter<String>(c,android.R.layout.simple_spinner_item,values){@Override public View getView(int position,View convert,ViewGroup parent){View v=super.getView(position,convert,parent);if(v instanceof TextView){((TextView)v).setTextColor(TEXT);v.setPadding(dp(c,10),dp(c,8),dp(c,10),dp(c,8));}return v;}@Override public View getDropDownView(int position,View convert,ViewGroup parent){View v=super.getDropDownView(position,convert,parent);if(v instanceof TextView){((TextView)v).setTextColor(TEXT);v.setBackgroundColor(SURFACE);v.setMinimumHeight(dp(c,48));}return v;}};a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);return a;}
 static void spinner(Context c,LinearLayout parent,Spinner v){v.setMinimumHeight(dp(c,52));v.setBackgroundTintList(ColorStateList.valueOf(ACCENT));LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,dp(c,52));lp.topMargin=dp(c,4);parent.addView(v,lp);}
 static ScrollView scroll(Context c,LinearLayout form){ScrollView v=new ScrollView(c);v.setFillViewport(false);v.addView(form);return v;}
 static LinearLayout password(Context c,EditText field){LinearLayout card=new LinearLayout(c);card.setOrientation(LinearLayout.VERTICAL);card.setPadding(dp(c,10),dp(c,8),dp(c,10),dp(c,8));card.setBackground(shape(c,SURFACE,12));TextView caption=label(c,String.valueOf(field.getHint()),12,MUTED);card.addView(caption);LinearLayout row=new LinearLayout(c);row.setGravity(Gravity.CENTER_VERTICAL);field.setTextColor(TEXT);field.setHintTextColor(MUTED);field.setTextSize(15);field.setBackground(shape(c,0xFF202C3C,12));field.setPadding(dp(c,10),0,dp(c,10),0);field.setSaveEnabled(false);field.setSaveFromParentEnabled(false);field.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);field.setTypeface(Typeface.DEFAULT);field.setTransformationMethod(PasswordTransformationMethod.getInstance());row.addView(field,new LinearLayout.LayoutParams(0,dp(c,48),1));TextView toggle=action(c,tr("Показать","Show"),()->{});toggle.setTextSize(12);toggle.setContentDescription(tr("Показать пароль","Show password"));toggle.setOnClickListener(v->{boolean hidden=field.getTransformationMethod() instanceof PasswordTransformationMethod;int cursor=field.getSelectionEnd();field.setTransformationMethod(hidden?HideReturnsTransformationMethod.getInstance():PasswordTransformationMethod.getInstance());if(cursor>=0&&cursor<=field.length())field.setSelection(cursor);toggle.setText(hidden?tr("Скрыть","Hide"):tr("Показать","Show"));toggle.setContentDescription(hidden?tr("Скрыть пароль","Hide password"):tr("Показать пароль","Show password"));});LinearLayout.LayoutParams toggleParams=new LinearLayout.LayoutParams(-2,dp(c,48));toggleParams.leftMargin=dp(c,6);row.addView(toggle,toggleParams);card.addView(row);return card;}
 static final class StyledBuilder extends AlertDialog.Builder {
  private final Context context;
  StyledBuilder(Context c){super(c,com.termux.R.style.FluxShell_Dialog);context=c;}
  @Override public AlertDialog show(){AlertDialog dialog=super.show();style(context,dialog);return dialog;}
 }
 static void style(Context c,AlertDialog d){
  Window w=d.getWindow();if(w!=null){w.setBackgroundDrawable(shape(c,BG,22));w.setLayout(Math.max(dp(c,120),Math.min(c.getResources().getDisplayMetrics().widthPixels-dp(c,32),dp(c,480))),-2);w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);}
  TextView message=d.findViewById(android.R.id.message);if(message!=null){message.setTextColor(TEXT);message.setTextSize(14);message.setLineSpacing(dp(c,3),1f);}
  ListView list=d.getListView();if(list!=null){list.setBackgroundColor(BG);list.setDivider(new ColorDrawable(0xFF334155));list.setDividerHeight(dp(c,1));list.setPadding(dp(c,8),dp(c,4),dp(c,8),dp(c,4));list.setClipToPadding(false);}
  for(int id:new int[]{AlertDialog.BUTTON_POSITIVE,AlertDialog.BUTTON_NEGATIVE,AlertDialog.BUTTON_NEUTRAL}){
   Button button=d.getButton(id);if(button==null||button.getVisibility()!=View.VISIBLE)continue;
   boolean primary=id==AlertDialog.BUTTON_POSITIVE;String caption=button.getText().toString().trim();boolean danger=primary&&(caption.equalsIgnoreCase("Delete")||caption.equalsIgnoreCase("Remove")||caption.equalsIgnoreCase("Удалить"));
   button.setAllCaps(false);button.setLetterSpacing(0f);button.setTextSize(14);button.setMinHeight(dp(c,48));button.setMinimumHeight(dp(c,48));button.setPadding(dp(c,14),dp(c,6),dp(c,14),dp(c,6));button.setBackgroundTintList(null);button.setTextColor(primary?(danger?0xFFFFE4E6:0xFF0B1018):id==AlertDialog.BUTTON_NEUTRAL?ACCENT:MUTED);button.setBackground(ripple(c,primary?(danger?0xFF991B1B:ACCENT):SURFACE));
   if(button.getLayoutParams() instanceof ViewGroup.MarginLayoutParams){ViewGroup.MarginLayoutParams lp=(ViewGroup.MarginLayoutParams)button.getLayoutParams();lp.setMarginStart(Math.max(lp.getMarginStart(),dp(c,6)));button.setLayoutParams(lp);}
  }
 }
 static TextView vectorIcon(Context c,int resource,int tint,int size){TextView v=new TextView(c);Drawable icon=androidx.core.content.ContextCompat.getDrawable(c,resource);if(icon!=null){icon=icon.mutate();icon.setTint(tint);icon.setBounds(0,0,dp(c,size),dp(c,size));v.setCompoundDrawables(null,icon,null,null);}v.setGravity(Gravity.CENTER);v.setPadding(0,dp(c,12),0,0);v.setBackground(shape(c,0xFF203B30,12));return v;}
 static void mode(TermuxActivity a,DialogInterface.OnClickListener callback){
  LinearLayout body=new LinearLayout(a);form(a,body);TextView subtitle=label(a,tr("Выберите режим работы","Choose a connection mode"),14,MUTED);subtitle.setPadding(0,0,0,dp(a,14));body.addView(subtitle);
  AlertDialog d=new StyledBuilder(a).setTitle(tr("Работа с файлами","File access")).setView(body).setNegativeButton(tr("Отмена","Cancel"),null).create();
  for(int i=0;i<2;i++){
   final int index=i;LinearLayout tile=card(a,body);tile.setOrientation(LinearLayout.HORIZONTAL);tile.setGravity(Gravity.CENTER_VERTICAL);tile.setBackground(ripple(a,SURFACE));tile.setFocusable(true);
   TextView icon=vectorIcon(a,i==0?com.termux.R.drawable.ic_flux_drawer_folder:com.termux.R.drawable.ic_flux_ui_keyboard,ACCENT,24);tile.addView(icon,new LinearLayout.LayoutParams(dp(a,48),dp(a,48)));
   LinearLayout info=new LinearLayout(a);info.setOrientation(LinearLayout.VERTICAL);info.setPadding(dp(a,12),0,dp(a,8),0);tile.addView(info,new LinearLayout.LayoutParams(0,-2,1));
   TextView title=label(a,i==0?tr("Файловый менеджер","File manager"):tr("Консольный SFTP","SFTP console"),16,TEXT);title.setTypeface(null,Typeface.BOLD);info.addView(title);
   TextView description=label(a,i==0?tr("Просмотр и передача файлов","Browse and transfer files"):tr("Управление через команды","Command-line file management"),13,MUTED);description.setPadding(0,dp(a,4),0,0);info.addView(description);
   tile.addView(label(a,"›",24,MUTED));tile.setOnClickListener(v->{d.dismiss();callback.onClick(d,index);});
  }
  TextView footer=label(a,tr("Защищённое соединение SSH · SFTP","Secure SSH connection · SFTP"),12,MUTED);footer.setGravity(Gravity.CENTER);footer.setPadding(0,dp(a,6),0,dp(a,4));body.addView(footer);d.show();style(a,d);
 }
 static ImageView image(Context c,int resource,int tint){ImageView v=new ImageView(c);v.setImageResource(resource);v.setColorFilter(tint);v.setScaleType(ImageView.ScaleType.CENTER_INSIDE);return v;}
 static void actionIcon(Context c,TextView view,int resource,int tint,boolean above){Drawable icon=androidx.core.content.ContextCompat.getDrawable(c,resource);if(icon==null)return;icon=icon.mutate();icon.setTint(tint);icon.setBounds(0,0,dp(c,20),dp(c,20));view.setCompoundDrawablePadding(dp(c,5));if(above)view.setCompoundDrawables(null,icon,null,null);else view.setCompoundDrawablesRelative(icon,null,null,null);}
 static void menuAction(Context c,LinearLayout parent,String title,int resource,boolean danger,Runnable action){LinearLayout row=new LinearLayout(c);row.setGravity(Gravity.CENTER_VERTICAL);row.setPadding(dp(c,12),dp(c,6),dp(c,12),dp(c,6));row.setBackground(ripple(c,SURFACE));row.setFocusable(true);row.setMinimumHeight(dp(c,48));int tint=danger?0xFFFB7185:ACCENT;row.addView(image(c,resource,tint),new LinearLayout.LayoutParams(dp(c,24),dp(c,24)));TextView label=label(c,title,14,danger?tint:TEXT);label.setPadding(dp(c,12),0,0,0);row.addView(label,new LinearLayout.LayoutParams(0,-2,1));LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(c,6);parent.addView(row,lp);row.setOnClickListener(v->action.run());}
 static void safeFullscreen(Window window,View root){
  if(window==null)return;
  int left=root.getPaddingLeft(),top=root.getPaddingTop(),right=root.getPaddingRight(),bottom=root.getPaddingBottom();
  androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window,false);
  androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root,(view,insets)->{
   androidx.core.graphics.Insets bars=insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars()|androidx.core.view.WindowInsetsCompat.Type.displayCutout());
   androidx.core.graphics.Insets keyboard=insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.ime());
   view.setPadding(left+bars.left,top+bars.top,right+bars.right,bottom+Math.max(bars.bottom,keyboard.bottom));return insets;
  });
  androidx.core.view.ViewCompat.requestApplyInsets(root);
 }
 static void compactButton(Context c,TextView button,int resource,int tint){
  button.setGravity(Gravity.CENTER);button.setIncludeFontPadding(false);button.setPadding(dp(c,8),0,dp(c,8),0);button.setMinHeight(dp(c,48));button.setMinimumHeight(dp(c,48));button.setSingleLine(true);button.setTextSize(12);actionIcon(c,button,resource,tint,false);button.setCompoundDrawablePadding(dp(c,5));
 }
 static void squareIcon(Context c,TextView button,int resource,int tint){
  button.setText("");button.setGravity(Gravity.CENTER);button.setPadding(dp(c,14),0,dp(c,14),0);actionIcon(c,button,resource,tint,false);button.setCompoundDrawablePadding(0);
 }
 private FluxSftpUi(){}
}
