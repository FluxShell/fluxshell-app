package com.termux.app;
final class FluxTmuxNavigation {
 static String select(String session,String window,String pane){if(session==null||window==null||pane==null||!session.matches("\\$[0-9]{1,10}")||!window.matches("@[0-9]{1,10}")||!pane.matches("%[0-9]{1,10}"))throw new IllegalArgumentException("Invalid tmux target");return "switch-client -t "+(char)39+session+(char)39+" ; select-window -t "+(char)39+session+":"+window+(char)39+" ; select-pane -t "+(char)39+pane+(char)39;}
 private FluxTmuxNavigation(){}
}
