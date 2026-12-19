package com.termux.app;
import java.util.*;
final class FluxCodexDiffStore {
 private final LinkedHashMap<String,FluxCodexDiff.Entry> entries=new LinkedHashMap<>();
 synchronized void clear(){entries.clear();}
 synchronized int size(){return entries.size();}
 synchronized List<FluxCodexDiff.Entry> snapshot(){return new ArrayList<>(entries.values());}
 synchronized boolean update(List<FluxCodexDiff.Entry> changes){
  boolean updated=false;
  for(FluxCodexDiff.Entry entry:changes){
   if(!entries.containsKey(entry.path)&&entries.size()>=FluxCodexDiff.MAX_FILES)continue;
   int total=entry.diff.length();
   for(FluxCodexDiff.Entry old:entries.values())if(!old.path.equals(entry.path))total+=old.diff.length();
   if(total>FluxCodexDiff.MAX_TOTAL)continue;
   entries.put(entry.path,entry);updated=true;
  }
  return updated;
 }
}
