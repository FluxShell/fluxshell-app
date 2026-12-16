package com.termux.app;
import java.util.*;
final class FluxPackageDetails {
 static int category(String name){String n=name.split(":",2)[0];if(n.startsWith("lib"))return 4;if(n.matches("(python|nodejs|clang|gcc|rust|golang|ruby|perl|cmake|make|git|php|openjdk)([0-9.+-].*)?"))return 1;if(n.matches("(openssh|ssh|curl|wget|rsync|nmap|netcat|dnsutils|iproute2|socat|openssl)(-.*)?"))return 2;if(n.matches("(bash|zsh|fish|nano|vim|neovim|tmux|htop|coreutils|util-linux|tar|zip|unzip|busybox|grep|sed|findutils|termux-tools)(-.*)?"))return 3;return 5;}
 static Map<String,String> parse(String text){Map<String,String> m=new LinkedHashMap<>();if(text==null)return m;for(String line:text.split("\\r?\\n")){if(line.isEmpty()&&!m.isEmpty())break;int i=line.indexOf(": ");if(i<=0)continue;String k=line.substring(0,i);if(!Arrays.asList("Version","Architecture","Section","Size","Installed-Size","Depends").contains(k))continue;String v=line.substring(i+2).trim();if(!v.isEmpty()&&!m.containsKey(k))m.put(k,v.length()>512?v.substring(0,512)+"…":v);}return Collections.unmodifiableMap(m);}
}
