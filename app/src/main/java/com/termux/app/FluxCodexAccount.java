package com.termux.app;
import org.json.*;
import java.util.*;
final class FluxCodexAccount {
 static final class Window {
  final int remaining;final long resetsAt,duration;
  Window(int remaining,long resetsAt,long duration){this.remaining=remaining;this.resetsAt=resetsAt;this.duration=duration;}
 }
 static Window window(JSONObject o){if(o==null)return null;Object raw=o.opt("usedPercent");if(!(raw instanceof Number))return null;double used=((Number)raw).doubleValue();if(used<0||used>100||used!=Math.floor(used))return null;return new Window(100-(int)used,Math.max(0,o.optLong("resetsAt",0)),Math.max(0,o.optLong("windowDurationMins",0)));}
 static final class Limits {
  final Window primary,secondary;final Boolean allowed;final String plan;
  Limits(Window primary,Window secondary,Boolean allowed,String plan){this.primary=primary;this.secondary=secondary;this.allowed=allowed;this.plan=plan;}
 }
 static Limits limits(JSONObject response){JSONObject bucket=response.optJSONObject("rateLimits");Object allowed=response.opt("ordinaryUsageAllowed");if(bucket==null){if(!(allowed instanceof Boolean))return null;return new Limits(null,null,(Boolean)allowed,"");}return new Limits(window(bucket.optJSONObject("primary")),window(bucket.optJSONObject("secondary")),allowed instanceof Boolean?(Boolean)allowed:null,safe(bucket.optString("planType",""),64));}
 static String safe(String value,int max){if(value==null||value.length()>max)return "";for(int i=0;i<value.length();i++){char c=value.charAt(i);if(Character.isISOControl(c)||Character.getType(c)==Character.FORMAT)return "";}return value.trim();}
 static final class Model {
  final String id,name,defaultEffort;final boolean isDefault;final List<String> efforts;
  Model(String id,String name,String defaultEffort,boolean isDefault,List<String> efforts){this.id=id;this.name=name;this.defaultEffort=defaultEffort;this.isDefault=isDefault;this.efforts=Collections.unmodifiableList(new ArrayList<>(efforts));}
 }
 static List<Model> models(JSONObject response){List<Model> result=new ArrayList<>();Set<String> seen=new HashSet<>();JSONArray data=response.optJSONArray("data");if(data==null)return result;for(int i=0;i<data.length()&&i<500;i++){JSONObject m=data.optJSONObject(i);if(m==null||m.optBoolean("hidden",true))continue;String id=safe(m.optString("model",""),256),name=safe(m.optString("displayName",""),256);if(id.isEmpty()||!seen.add(id))continue;List<String> efforts=new ArrayList<>();JSONArray options=m.optJSONArray("supportedReasoningEfforts");if(options!=null)for(int j=0;j<options.length()&&j<32;j++){JSONObject option=options.optJSONObject(j);if(option==null)continue;String effort=safe(option.optString("reasoningEffort",""),64);if(!effort.isEmpty()&&!efforts.contains(effort))efforts.add(effort);}String def=safe(m.optString("defaultReasoningEffort",""),64);result.add(new Model(id,name.isEmpty()?id:name,efforts.contains(def)?def:"",m.optBoolean("isDefault",false),efforts));}return result;}
 private FluxCodexAccount(){}
}
