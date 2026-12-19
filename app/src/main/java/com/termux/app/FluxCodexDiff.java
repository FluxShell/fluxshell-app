package com.termux.app;
import org.json.*;
import java.util.*;
final class FluxCodexDiff {
 static final int MAX_FILES=100,MAX_DIFF=65536,MAX_TOTAL=262144;
 static final class Entry {
  final String path,diff;
  final int added,removed;
  final boolean truncated;
  Entry(String path,String diff,boolean truncated){
   this.path=path;this.diff=diff;this.truncated=truncated;
   int a=0,r=0;boolean hunk=false;
   for(String line:diff.split(String.valueOf((char)10))){
    if(line.startsWith("@@")){hunk=true;continue;}
    if(line.startsWith("diff --git")){hunk=false;continue;}
    if(!hunk)continue;
    if(line.startsWith("+"))a++;
    else if(line.startsWith("-"))r++;
   }
   added=a;removed=r;
  }
 }
 static List<Entry> parse(JSONObject event){
  List<Entry> result=new ArrayList<>();
  JSONObject p=event.optJSONObject("params");if(p==null)return result;
  String method=event.optString("method");
  JSONArray changes=null;
  if("item/fileChange/patchUpdated".equals(method))changes=p.optJSONArray("changes");
  else if("item/started".equals(method)||"item/completed".equals(method)){
   JSONObject item=p.optJSONObject("item");
   if(item!=null&&"fileChange".equals(item.optString("type")))changes=item.optJSONArray("changes");
  }
  if(changes==null)return result;
  int total=0;
  for(int i=0;i<changes.length()&&result.size()<MAX_FILES&&total<MAX_TOTAL;i++){
   JSONObject c=changes.optJSONObject(i);if(c==null)continue;
   String path=c.optString("path"),diff=c.optString("diff");
   if(path.isEmpty()||path.length()>4096)continue;
   int limit=Math.min(MAX_DIFF,MAX_TOTAL-total);
   boolean truncated=diff.length()>limit;
   if(truncated)diff=diff.substring(0,limit);
   result.add(new Entry(path,diff,truncated));total+=diff.length();
  }
  return result;
 }
}
