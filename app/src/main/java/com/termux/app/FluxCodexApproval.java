package com.termux.app;
import org.json.*;
final class FluxCodexApproval {
 static boolean supported(String method){
  return "item/commandExecution/requestApproval".equals(method)||"item/fileChange/requestApproval".equals(method);
 }
 static boolean valid(JSONObject request,String thread,String turn){
  if(request==null||thread==null||turn==null||thread.isEmpty()||turn.isEmpty()||!supported(request.optString("method")))return false;
  Object id=request.opt("id");
  if(!(id instanceof Number)&&!(id instanceof String))return false;
  if(id.toString().isEmpty()||id.toString().length()>1024)return false;
  JSONObject p=request.optJSONObject("params");
  if(p==null||!thread.equals(p.optString("threadId"))||!turn.equals(p.optString("turnId")))return false;
  String item=p.optString("itemId");
  return !item.isEmpty()&&item.length()<=1024;
 }
 static JSONObject response(JSONObject request,String decision)throws JSONException{
  if(request==null||!supported(request.optString("method")))throw new IllegalArgumentException("Unsupported approval");
  if(!"decline".equals(decision)&&!"cancel".equals(decision))throw new IllegalArgumentException("Approval escalation disabled");
  Object id=request.get("id");
  if(!(id instanceof Number)&&!(id instanceof String))throw new IllegalArgumentException("Invalid approval id");
  return FluxCodexClient.object("id",id,"result",FluxCodexClient.object("decision",decision));
 }
}
