package com.termux.app;
import java.util.Locale;
final class FluxPackageCatalog {
 static boolean validName(String s){return s!=null&&s.length()<=255&&s.matches("[a-z0-9][a-z0-9+.-]+");}
 static boolean validInstalledName(String s){if(s==null)return false;String[] a=s.split(":",-1);return a.length==1?validName(a[0]):a.length==2&&validName(a[0])&&a[1].matches("[a-z0-9][a-z0-9-]{0,31}");}
 static final class Entry {
  final String name,description;
  Entry(String n,String d){name=n;description=d;}
  boolean matches(String query){String q=query==null?"":query.trim().toLowerCase(Locale.ROOT);return name.contains(q)||description.toLowerCase(Locale.ROOT).contains(q);}
 }
 static final class Installed {
  final String name,version;
  Installed(String n,String v){name=n;version=v;}
 }
 static Entry parseSearch(String line){if(line==null||line.length()>8192)return null;int i=line.indexOf(" - ");if(i<0)return null;String name=line.substring(0,i);if(!validName(name))return null;return new Entry(name,line.substring(i+3).trim());}
 static Installed parseInstalled(String line){if(line==null||line.length()>8192)return null;String[] a=line.split("\\t",-1);if(a.length!=3||!validInstalledName(a[0])||a[1].isEmpty()||!a[1].matches("[A-Za-z0-9.+:~\\-]+")||!"installed".equals(a[2]))return null;return new Installed(a[0],a[1]);}
}
