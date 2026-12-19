package com.termux.app;
import org.json.*;
import java.util.UUID;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
final class FluxCodexHistoryIdentity {
 static boolean valid(String id){return id!=null&&id.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");}
 static String ensure(JSONObject profile)throws JSONException{
  String id=profile.optString("history_id");if(!valid(id)){id=UUID.randomUUID().toString();profile.put("history_id",id);}return id;
 }
 static boolean migrate(JSONArray profiles)throws JSONException{
  java.util.HashSet<String> seen=new java.util.HashSet<>();boolean changed=false;
  for(int i=0;i<profiles.length();i++){
   JSONObject p=profiles.optJSONObject(i);if(p==null)continue;
   String id=p.optString("history_id");
   if(!valid(id)||seen.contains(id)){
    do{id=UUID.randomUUID().toString();}while(seen.contains(id));
    p.put("history_id",id);changed=true;
   }
   seen.add(id);
  }
  return changed;
 }
 static String route(JSONObject p){
  boolean jump=p.optBoolean("jump_enabled");
  return new JSONArray().put(p.optString("host")).put(p.optString("user")).put(p.optInt("port",22)).put(jump).put(jump?p.optString("jump_host"):"").put(jump?p.optString("jump_user"):"").put(jump?p.optInt("jump_port",22):0).toString();
 }
 static String scope(JSONObject p)throws Exception{
  String id=p.optString("history_id");if(!valid(id))throw new IllegalArgumentException("History identity unavailable");
  byte[] digest=MessageDigest.getInstance("SHA-256").digest(route(p).getBytes(StandardCharsets.UTF_8));
  StringBuilder out=new StringBuilder(id).append(":");for(byte b:digest){int n=b&255;out.append(Character.forDigit(n>>>4,16)).append(Character.forDigit(n&15,16));}return out.toString();
 }
}
