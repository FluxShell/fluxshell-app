package com.termux.app;
import java.util.concurrent.*;
final class FluxCodexApprovalController implements AutoCloseable {
 private Pending current;
 private boolean closed;
 static final class Pending {
  private final CompletableFuture<String> result=new CompletableFuture<>();
  boolean isDone(){return result.isDone();}
  boolean decide(String decision){
   if(!"decline".equals(decision)&&!"cancel".equals(decision))return false;
   return result.complete(decision);
  }
  String await(long timeout,TimeUnit unit){
   try{return result.get(timeout,unit);}
   catch(InterruptedException e){result.complete("decline");Thread.currentThread().interrupt();return "decline";}
   catch(TimeoutException|ExecutionException e){result.complete("decline");return result.getNow("decline");}
  }
 }
 synchronized Pending begin(){
  if(closed||current!=null)return null;
  current=new Pending();return current;
 }
 synchronized void finish(Pending pending){
  if(current==pending){pending.decide("decline");current=null;}
 }
 synchronized void cancel(){
  if(current!=null)current.decide("cancel");
 }
 @Override public synchronized void close(){
  closed=true;if(current!=null){current.decide("decline");current=null;}
 }
}
