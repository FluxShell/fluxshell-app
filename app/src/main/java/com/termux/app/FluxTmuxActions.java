package com.termux.app;
final class FluxTmuxActions {
 enum Action {NEW_SESSION,RENAME_SESSION,NEW_WINDOW,RENAME_WINDOW,SPLIT_HORIZONTAL,SPLIT_VERTICAL}
 static boolean validName(String name){return name!=null&&name.matches("[A-Za-z0-9_-]{1,48}");}
 static boolean needsName(Action action){return action==Action.NEW_SESSION||action==Action.RENAME_SESSION||action==Action.NEW_WINDOW||action==Action.RENAME_WINDOW;}
 private static String quote(String value){return (char)39+value+(char)39;}
 private static String target(String value,String pattern){if(value==null||!value.matches(pattern))throw new IllegalArgumentException("Invalid tmux target");return quote(value);}
 static String command(Action action,String id,String name){if(action==null)throw new IllegalArgumentException();if(needsName(action)&&!validName(name))throw new IllegalArgumentException("Invalid name");String prefix="LC_ALL=C tmux ";switch(action){case NEW_SESSION:return prefix+"new-session -d -s "+quote(name);case RENAME_SESSION:return prefix+"rename-session -t "+target(id,"\\$[0-9]{1,10}")+" "+quote(name);case NEW_WINDOW:target(id,"\\$[0-9]{1,10}");return prefix+"new-window -d -t "+quote(id+":")+" -n "+quote(name);case RENAME_WINDOW:return prefix+"rename-window -t "+target(id,"@[0-9]{1,10}")+" "+quote(name);case SPLIT_HORIZONTAL:return prefix+"split-window -d -h -t "+target(id,"%[0-9]{1,10}");case SPLIT_VERTICAL:return prefix+"split-window -d -v -t "+target(id,"%[0-9]{1,10}");default:throw new IllegalArgumentException();}}
 private FluxTmuxActions(){}
}
