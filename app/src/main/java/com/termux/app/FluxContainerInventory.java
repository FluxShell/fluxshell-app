package com.termux.app;
import java.util.*;
final class FluxContainerInventory {
 static final int MAX_CONTAINERS=2000,MAX_OUTPUT=1048576;
 static final class Entry {final String id,name,image,status;Entry(String id,String name,String image,String status){this.id=id;this.name=name;this.image=image;this.status=status;}}
 static boolean validId(String id){return id!=null&&id.matches("[0-9a-f]{64}");}
 static List<Entry> parse(String source){if(source.length()>MAX_OUTPUT)throw new IllegalArgumentException("Container output limit");List<Entry> entries=new ArrayList<>();Set<String> ids=new HashSet<>();for(String line:source.split("\\r?\\n")){if(line.trim().isEmpty())continue;String[] p=line.split("\\|",4);if(p.length!=4||!validId(p[0])||!ids.add(p[0])||entries.size()>=MAX_CONTAINERS)throw new IllegalArgumentException("Invalid container record");for(String value:p){if(value.length()>4096)throw new IllegalArgumentException("Container field limit");for(int i=0;i<value.length();i++)if(Character.isISOControl(value.charAt(i)))throw new IllegalArgumentException("Invalid container field");}entries.add(new Entry(p[0],p[1],p[2],p[3]));}return Collections.unmodifiableList(entries);}
 private FluxContainerInventory(){}
}
