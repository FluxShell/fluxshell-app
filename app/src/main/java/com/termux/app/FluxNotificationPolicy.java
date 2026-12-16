package com.termux.app;
final class FluxNotificationPolicy {
 static boolean validHandle(String h){return h!=null&&h.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");}
 static int parseExitCode(String s){if(s==null||!s.endsWith(String.valueOf((char)10)))return -1;String n=s.substring(0,s.length()-1);if(!n.matches("[0-9]{1,3}"))return -1;int code=Integer.parseInt(n);return code<=255?code:-1;}
 static int nextSshState(int previous,String state){if("connected".equals(state))return 1;if(previous==1&&state!=null&&(state.matches("retry_wait ([1-9]|10) (2|4|8|16|32)( ([1-9]|10))?")||state.matches("retry_connect ([1-9]|10)( ([1-9]|10))?")))return 2;return previous;}
}
