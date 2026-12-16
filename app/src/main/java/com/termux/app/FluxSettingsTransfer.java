package com.termux.app;
import java.util.*;
final class FluxSettingsTransfer {
 static final String[] NUMBERS={"retries","keepalive","connect_timeout"};
 static final String[] FLAGS={"persistent","use_agent","pinch","sessions","ssh","commands","history"};
 static Map<String,Object> defaults(){Map<String,Object> m=new LinkedHashMap<>();m.put("version",1);m.put("retries",5);m.put("keepalive",30);m.put("connect_timeout",10);for(String k:FLAGS)m.put(k,!Arrays.asList("persistent","use_agent","history").contains(k));return m;}
 static boolean valid(Map<String,Object> m){if(m==null||!m.keySet().equals(defaults().keySet())||!Integer.valueOf(1).equals(m.get("version")))return false;for(String k:NUMBERS)if(!(m.get(k) instanceof Integer))return false;for(String k:FLAGS)if(!(m.get(k) instanceof Boolean))return false;return FluxSshDefaults.valid((Integer)m.get("retries"),(Integer)m.get("keepalive"),(Integer)m.get("connect_timeout"));}
 static String group(String k){return k.equals("pinch")?"flux_controls":Arrays.asList("sessions","ssh","commands","history").contains(k)?"flux_notifications":"flux_ssh_defaults";}
}
