package com.termux.app;
import android.content.Context;
import android.content.SharedPreferences;
import org.json.*;
final class FluxNotificationPrefs {
 private static SharedPreferences prefs(Context c){return c.getSharedPreferences("flux_notifications",Context.MODE_PRIVATE);}
 static boolean enabled(Context c,String key){return prefs(c).getBoolean(key,!key.equals("history"));}
 static void set(Context c,String key,boolean value){prefs(c).edit().putBoolean(key,value).apply();}
 static synchronized JSONArray history(Context c){try{return new JSONArray(prefs(c).getString("events","[]"));}catch(JSONException e){return new JSONArray();}}
 static synchronized void clear(Context c){prefs(c).edit().remove("events").apply();}
 static synchronized void record(Context c,String title,String text){if(!enabled(c,"history"))return;try{JSONArray old=history(c),next=new JSONArray();next.put(new JSONObject().put("time",System.currentTimeMillis()).put("title",title).put("text",text));for(int i=0;i<Math.min(49,old.length());i++)next.put(old.getJSONObject(i));prefs(c).edit().putString("events",next.toString()).apply();}catch(JSONException ignored){}}
}
