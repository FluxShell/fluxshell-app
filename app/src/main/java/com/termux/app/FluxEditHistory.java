package com.termux.app;
import java.util.ArrayDeque;
final class FluxEditHistory {
 static final int MAX_STEPS=128,MAX_UNITS=524288;
 static final class Change {
  final int start;final String before,after;
  Change(int start,String before,String after){this.start=start;this.before=before;this.after=after;}
  int weight(){return before.length()+after.length();}
 }
 private final ArrayDeque<Change> undo=new ArrayDeque<>(),redo=new ArrayDeque<>();
 private int units;
 void clear(){undo.clear();redo.clear();units=0;}
 int undoCount(){return undo.size();}
 int redoCount(){return redo.size();}
 int retainedUnits(){return units;}
 void record(int start,String before,String after){
  if(start<0||before==null||after==null)throw new IllegalArgumentException("Invalid change");
  if(before.equals(after))return;
  while(!redo.isEmpty())units-=redo.removeLast().weight();
  long weight=(long)before.length()+after.length();
  if(weight>MAX_UNITS){clear();return;}
  while(!undo.isEmpty()&&(undo.size()>=MAX_STEPS||units+weight>MAX_UNITS))units-=undo.removeFirst().weight();
  Change change=new Change(start,before,after);undo.addLast(change);units+=change.weight();
 }
 private static boolean matches(CharSequence text,int start,String expected){
  if(start<0||start>text.length()||expected.length()>text.length()-start)return false;
  for(int i=0;i<expected.length();i++)if(text.charAt(start+i)!=expected.charAt(i))return false;
  return true;
 }
 Change undo(CharSequence current){
  if(undo.isEmpty())return null;Change c=undo.peekLast();
  if(!matches(current,c.start,c.after))throw new IllegalStateException("History mismatch");
  undo.removeLast();redo.addLast(c);return new Change(c.start,c.after,c.before);
 }
 Change redo(CharSequence current){
  if(redo.isEmpty())return null;Change c=redo.peekLast();
  if(!matches(current,c.start,c.before))throw new IllegalStateException("History mismatch");
  redo.removeLast();undo.addLast(c);return c;
 }
}
