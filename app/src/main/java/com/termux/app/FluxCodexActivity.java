package com.termux.app;
import org.json.*;
final class FluxCodexActivity {
 private static String tr(boolean ru,String a,String b){return ru?a:b;}
 private static String clean(String value,int limit){
  if(value==null)return "";
  StringBuilder out=new StringBuilder();
  for(int i=0;i<value.length()&&i<limit;i++){
   char c=value.charAt(i);
   if(c==10||c==9||(!Character.isISOControl(c)&&Character.getType(c)!=Character.FORMAT))out.append(c);
  }
  if(value.length()>limit)out.append("…");
  return out.toString();
 }
 static String format(JSONObject event,boolean ru){
  JSONObject p=event.optJSONObject("params");if(p==null)return "";
  String method=event.optString("method");
  boolean start="item/started".equals(method),done="item/completed".equals(method);
  if(!start&&!done)return "";
  JSONObject item=p.optJSONObject("item");if(item==null)return "";
  String type=item.optString("type"),label="",detail="";
  switch(type){
   case "commandExecution":
    label=tr(ru,"Команда","Command");
    JSONArray actions=item.optJSONArray("commandActions");
    if(actions!=null&&actions.length()==1){
     JSONObject action=actions.optJSONObject(0);
     if(action!=null)switch(action.optString("type")){
      case "read":label=tr(ru,"Чтение файла","Reading file");break;
      case "listFiles":label=tr(ru,"Просмотр файлов","Listing files");break;
      case "search":label=tr(ru,"Поиск","Searching");break;
     }
    }
    detail=clean(item.optString("command"),2048);
    if(done){
     if(!item.isNull("exitCode"))detail+=" | "+tr(ru,"Код: ","Exit: ")+item.optInt("exitCode");
     if(!item.isNull("durationMs"))detail+=" | "+item.optLong("durationMs")+" ms";
     String output=clean(item.optString("aggregatedOutput",""),4096);
     if(!output.isEmpty())detail+=(char)10+output;
    }
    break;
   case "reasoning":label=tr(ru,"Анализ","Analysis");break;
   case "plan":label=tr(ru,"План","Plan");if(done)detail=clean(item.optString("text"),4096);break;
   case "fileChange":label=tr(ru,"Операция с файлами","File operation");break;
   case "mcpToolCall":case "dynamicToolCall":label=tr(ru,"Инструмент","Tool");detail=clean(item.optString("tool"),256);break;
   case "collabAgentToolCall":case "subAgentActivity":label=tr(ru,"Дополнительный агент","Sub-agent");break;
   case "webSearch":label=tr(ru,"Веб-поиск","Web search");break;
   case "imageView":label=tr(ru,"Просмотр изображения","Viewing image");break;
   default:return "";
  }
  String state=item.optString("status");
  String stateLabel;
  switch(state){
   case "inProgress":stateLabel=tr(ru,"Выполняется","Running");break;
   case "completed":stateLabel=tr(ru,"Готово","Completed");break;
   case "failed":stateLabel=tr(ru,"Ошибка","Failed");break;
   case "declined":stateLabel=tr(ru,"Отклонено","Declined");break;
   case "interrupted":stateLabel=tr(ru,"Остановлено","Interrupted");break;
   default:stateLabel=state.isEmpty()?"":tr(ru,"Обновление","Updated");
  }

  String marker=start?"▶":"•";
  if(done)switch(state){
   case "completed":marker="✓";break;
   case "failed":marker="✗";break;
   case "declined":marker="⊘";break;
  }
  return (char)10+marker+" "+label+(state.isEmpty()?"":" ["+stateLabel+"]")+(detail.isEmpty()?"":": "+detail)+(char)10;
 }
}
