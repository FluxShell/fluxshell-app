package com.termux.app;
import org.json.*;
final class FluxCodexPolicy {
 static boolean validWorkspace(String path){
  if(path==null||path.length()>4096||!path.startsWith("/")||path.endsWith("/")||path.contains("//"))return false;
  String[] parts=path.substring(1).split("/");
  if(parts.length<3)return false;
  for(String part:parts)if(part.isEmpty()||part.equals(".")||part.equals(".."))return false;
  for(int i=0;i<path.length();i++)if(Character.isISOControl(path.charAt(i))||Character.getType(path.charAt(i))==Character.FORMAT)return false;
  return true;
 }
 static JSONObject sandbox(String cwd,boolean write)throws JSONException{
  if(!write)return FluxCodexClient.object("type","readOnly","networkAccess",false);
  if(!validWorkspace(cwd))throw new IllegalArgumentException("Invalid workspace");
  return FluxCodexClient.object("type","workspaceWrite","networkAccess",false,"writableRoots",new JSONArray().put(cwd),"excludeSlashTmp",true,"excludeTmpdirEnvVar",true);
 }
 static boolean verify(JSONObject policy,String cwd,boolean write){
  if(policy==null||!Boolean.FALSE.equals(policy.opt("networkAccess")))return false;
  if(!write)return "readOnly".equals(policy.optString("type"));
  if(!validWorkspace(cwd)||!"workspaceWrite".equals(policy.optString("type")))return false;
  if(!Boolean.TRUE.equals(policy.opt("excludeSlashTmp"))||!Boolean.TRUE.equals(policy.opt("excludeTmpdirEnvVar")))return false;
  JSONArray roots=policy.optJSONArray("writableRoots");
  return roots!=null&&roots.length()==1&&cwd.equals(roots.optString(0));
 }
}
