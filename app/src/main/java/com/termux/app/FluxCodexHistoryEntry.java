package com.termux.app;
import org.json.*;
import java.util.UUID;
final class FluxCodexHistoryEntry {
 static final int MAX_TEXT=100000;
 final String id,profile,project,text;
 final long createdAt,updatedAt;
 private FluxCodexHistoryEntry(String id,String profile,String project,String text,long createdAt,long updatedAt){
  this.id=UUID.fromString(id).toString();
  if(profile==null||profile.isEmpty()||profile.length()>1024||project==null||!project.startsWith("/")||project.length()>4096||text==null||createdAt<=0||updatedAt<createdAt)throw new IllegalArgumentException("Invalid history entry");
  this.profile=profile;this.project=project;this.text=limit(text);this.createdAt=createdAt;this.updatedAt=updatedAt;
 }
 static String limit(String text){
  if(text.length()<=MAX_TEXT)return text;
  int start=text.length()-MAX_TEXT;
  if(Character.isLowSurrogate(text.charAt(start)))start++;
  return text.substring(start);
 }
 static FluxCodexHistoryEntry create(String profile,String project,String text){
  long now=System.currentTimeMillis();return new FluxCodexHistoryEntry(UUID.randomUUID().toString(),profile,project,text,now,now);
 }
 FluxCodexHistoryEntry update(String text){
  return new FluxCodexHistoryEntry(id,profile,project,text,createdAt,Math.max(updatedAt,System.currentTimeMillis()));
 }
 JSONObject toJson()throws JSONException{
  return new JSONObject().put("version",1).put("id",id).put("profile",profile).put("project",project).put("text",text).put("createdAt",createdAt).put("updatedAt",updatedAt);
 }
 static FluxCodexHistoryEntry fromJson(JSONObject json)throws JSONException{
  if(json.getInt("version")!=1)throw new IllegalArgumentException("Unsupported history version");
  return new FluxCodexHistoryEntry(json.getString("id"),json.getString("profile"),json.getString("project"),json.getString("text"),json.getLong("createdAt"),json.getLong("updatedAt"));
 }
}
