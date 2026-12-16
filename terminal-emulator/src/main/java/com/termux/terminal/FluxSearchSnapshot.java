package com.termux.terminal;
import java.util.*;
public final class FluxSearchSnapshot {
 public final int firstRow,columns;
 public final boolean limited;
 private final List<FluxTerminalSearch.Row> rows;
 public FluxSearchSnapshot(int firstRow,int columns,List<FluxTerminalSearch.Row> rows,boolean limited){this.firstRow=firstRow;this.columns=columns;this.rows=Collections.unmodifiableList(new ArrayList<>(rows));this.limited=limited;}
 public int size(){return rows.size();}
 public FluxTerminalSearch.Row row(int y){int i=y-firstRow;return i>=0&&i<rows.size()?rows.get(i):null;}
 public boolean sameRow(int y,FluxTerminalSearch.Row actual){FluxTerminalSearch.Row expected=row(y);return expected!=null&&actual!=null&&expected.wraps==actual.wraps&&expected.text.equals(actual.text);}
 public FluxTerminalSearch.Result find(String query,boolean exact){return FluxTerminalSearch.find(rows,firstRow,query,exact,FluxTerminalSearch.MAX_RESULTS);}
 public int[] cells(FluxTerminalSearch.Span span){FluxTerminalSearch.Row r=row(span.row);if(r==null||span.start<0||span.end>r.text.length()||span.start>=span.end)return new int[]{0,0};int col=0,lastStart=0,lastEnd=0,left=columns,right=0;for(int i=0;i<r.text.length();){int cp=r.text.codePointAt(i),next=i+Character.charCount(cp),w=WcWidth.width(cp);if(w>0){lastStart=col;col=Math.min(columns,col+w);lastEnd=col;}else if(lastEnd==0){lastStart=0;lastEnd=Math.min(1,columns);}if(i<span.end&&next>span.start){left=Math.min(left,lastStart);right=Math.max(right,lastEnd);}if(next>=span.end)break;i=next;}return left<right?new int[]{left,right}:new int[]{0,0};}
}
