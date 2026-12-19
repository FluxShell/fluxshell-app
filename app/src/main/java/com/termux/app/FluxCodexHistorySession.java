package com.termux.app;
final class FluxCodexHistorySession {
 private final FluxCodexHistoryStore store;
 private final String scope;
 private FluxCodexHistoryEntry entry;
 private boolean closed;
 FluxCodexHistorySession(FluxCodexHistoryStore store,String scope){
  if(store==null||scope==null||scope.isEmpty())throw new IllegalArgumentException("Invalid history session");
  this.store=store;this.scope=scope;
 }
 synchronized boolean save(String project,String text)throws Exception{
  if(closed||text==null||text.trim().isEmpty())return false;
  if(entry!=null&&!entry.project.equals(project))throw new IllegalArgumentException("Project changed");
  FluxCodexHistoryEntry next=entry==null?FluxCodexHistoryEntry.create(scope,project,text):entry.update(text);
  if(entry==null)store.save(next);else if(!store.updateExisting(next)){closed=true;entry=null;return false;}entry=next;return true;
 }
 synchronized boolean owns(String id){return entry!=null&&entry.id.equals(id);}
 synchronized void close(){closed=true;entry=null;}
}
