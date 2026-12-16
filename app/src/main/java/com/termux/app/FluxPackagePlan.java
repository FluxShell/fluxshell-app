package com.termux.app;
import java.util.*;
final class FluxPackagePlan {
 private static final Set<String> PROTECTED=new HashSet<>(Arrays.asList("apt","dpkg","bash","dash","coreutils","termux-tools","termux-keyring","libc++","libandroid-support","util-linux","openssl","libopenssl","ca-certificates","libapt-pkg","libdpkg"));
 static boolean protectedPackage(String name){return name!=null&&PROTECTED.contains(name.split(":",2)[0]);}
 static boolean allowed(String name,boolean install){if(!FluxPackageCatalog.validInstalledName(name))return false;String base=name.split(":",2)[0];return !base.endsWith("+")&&!base.endsWith("-")&&(install||!protectedPackage(name));}
 static String[] arguments(String name,boolean install){if(!allowed(name,install))throw new IllegalArgumentException("Invalid package operation");return install?new String[]{"-s","--no-remove","install",name}:new String[]{"-s","remove",name};}
 static boolean onlyTargetRemoval(String text,String name){if(!allowed(name,false)||!safeResult(text,false))return false;boolean found=false;for(String raw:text.split("\\r?\\n")){String line=raw.trim();if(line.startsWith("Inst ")||line.startsWith("Conf ")||line.startsWith("Purg "))return false;if(line.startsWith("Remv ")){String[] parts=line.split("\\s+");if(parts.length<2||!FluxPackageCatalog.validInstalledName(parts[1]))return false;if(!parts[1].equals(name)&&!(name.indexOf(":")<0&&parts[1].split(":",2)[0].equals(name)))return false;found=true;}}return found;}
 static boolean safeResult(String text,boolean install){if(text==null||text.trim().isEmpty()||text.length()>32768)return false;for(String raw:text.split("\\r?\\n")){String line=raw.trim();if(line.startsWith("Remv ")||line.startsWith("Purg ")){String[] parts=line.split("\\s+");if(parts.length<2||install||!FluxPackageCatalog.validInstalledName(parts[1])||protectedPackage(parts[1]))return false;}}return true;}
}
