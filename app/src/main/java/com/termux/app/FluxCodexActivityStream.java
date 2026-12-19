package com.termux.app;
import org.json.*;
import java.util.*;
final class FluxCodexActivityStream {
 private final Set<String> streamed=new HashSet<>();
 void reset(){streamed.clear();}
 String format(JSONObject event,boolean ru){
  JSONObject p=event.optJSONObject("params");if(p==null)return "";
  String method=event.optString("method");
  if("item/commandExecution/outputDelta".equals(method)){
   String id=p.optString("itemId");String delta=p.optString("delta");
   if(id.isEmpty()||id.length()>1024||delta.isEmpty())return "";
   if(!streamed.contains(id)&&streamed.size()>=1024)return "";
   streamed.add(id);
   StringBuilder out=new StringBuilder();
   for(int i=0;i<delta.length()&&i<4096;i++){
    char c=delta.charAt(i);
    if(c==10||c==9||(!Character.isISOControl(c)&&Character.getType(c)!=Character.FORMAT))out.append(c);
   }
   if(delta.length()>4096)out.append("…");
   return out.toString();
  }
  if("item/completed".equals(method)){
   JSONObject item=p.optJSONObject("item");
   if(item!=null&&"commandExecution".equals(item.optString("type"))&&streamed.remove(item.optString("id"))){
    try{
     JSONObject copy=new JSONObject(event.toString());
     copy.getJSONObject("params").getJSONObject("item").remove("aggregatedOutput");
     return FluxCodexActivity.format(copy,ru);
    }catch(JSONException e){return "";}
   }
  }
  return FluxCodexActivity.format(event,ru);
 }
}
