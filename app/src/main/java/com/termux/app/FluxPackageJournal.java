package com.termux.app;
import android.content.*;
import android.widget.*;
import androidx.appcompat.app.AlertDialog;
import com.termux.terminal.TerminalSession;
import org.json.*;
import java.util.*;
final class FluxPackageJournal {
 private static final int LIMIT=30;
 private static SharedPreferences prefs(Context c){return c.getSharedPreferences("flux_package_journal",Context.MODE_PRIVATE);}
 private static JSONArray rows(Context c){try{return new JSONArray(prefs(c).getString("rows","[]"));}catch(Exception e){return new JSONArray();}}
 private static void save(Context c,JSONArray r){prefs(c).edit().putString("rows",r.toString()).apply();}
 static String status(int code){return code==0?"SUCCESS":"FAILED";}
 static synchronized void start(Context c,TerminalSession s,String mode,String name){try{JSONArray old=rows(c),next=new JSONArray();JSONObject item=new JSONObject();item.put("id",s.mHandle).put("mode",mode).put("package",name).put("time",System.currentTimeMillis()).put("status","RUNNING");next.put(item);for(int i=0;i<Math.min(LIMIT-1,old.length());i++){JSONObject entry=old.optJSONObject(i);if(entry!=null)next.put(entry);}save(c,next);}catch(Exception ignored){}}
 static synchronized void finish(Context c,TerminalSession s){try{JSONArray all=rows(c);for(int i=0;i<all.length();i++){JSONObject item=all.optJSONObject(i);if(item!=null&&s.mHandle.equals(item.optString("id"))&&"RUNNING".equals(item.optString("status"))){int code=s.getExitStatus();item.put("status",status(code)).put("code",code).put("finished",System.currentTimeMillis());save(c,all);return;}}}catch(Exception ignored){}}
 static synchronized void recover(Context c){try{JSONArray all=rows(c);boolean changed=false;for(int i=0;i<all.length();i++){JSONObject item=all.optJSONObject(i);if(item!=null&&"RUNNING".equals(item.optString("status"))){item.put("status","INTERRUPTED");changed=true;}}if(changed)save(c,all);}catch(Exception ignored){}}
 private static String tr(String ru,String en){return Locale.getDefault().getLanguage().equals("ru")?ru:en;}
 private static synchronized CharSequence report(Context c){JSONArray all=rows(c);android.text.SpannableStringBuilder b=new android.text.SpannableStringBuilder();for(int i=0;i<Math.min(LIMIT,all.length());i++){JSONObject item=all.optJSONObject(i);if(item==null)continue;String mode=item.optString("mode"),state=item.optString("status");String operation=mode.equals("install")?tr("Установка","Installation"):mode.equals("remove")?tr("Удаление","Removal"):mode.equals("update")?tr("Обновление индексов","Refresh indexes"):mode.equals("upgrade")?tr("Обновление пакетов","Upgrade packages"):mode;String label=state.equals("SUCCESS")?tr("Успешно","Successful"):state.equals("FAILED")?tr("Ошибка","Failed"):state.equals("RUNNING")?tr("Выполняется","Running"):state.equals("INTERRUPTED")?tr("Прервано","Interrupted"):state;b.append(operation).append(" ").append(item.optString("package")).append(String.valueOf((char)10));int from=b.length();b.append(label);int color=state.equals("SUCCESS")?0xff39c99a:state.equals("FAILED")?0xffff7777:0xffe6b85c;b.setSpan(new android.text.style.ForegroundColorSpan(color),from,b.length(),33);if(item.has("code"))b.append("  |  ").append(tr("Код: ","Code: ")).append(String.valueOf(item.optInt("code")));b.append(String.valueOf((char)10)).append(java.text.DateFormat.getDateTimeInstance().format(new Date(item.optLong("time")))).append(String.valueOf((char)10)).append(String.valueOf((char)10));}return b.length()==0?tr("Журнал пуст","History is empty"):b;}
 static void show(TermuxActivity a){if(a.isFinishing()||a.isDestroyed())return;new AlertDialog.Builder(a,com.termux.R.style.FluxShell_Dialog).setTitle(tr("Журнал операций","Operation history")).setMessage(report(a)).setPositiveButton(tr("Закрыть","Close"),null).show();}
}
