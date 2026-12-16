package com.termux.terminal;
import java.util.*;
import java.util.regex.*;
public final class FluxTerminalSearch {
 public static final int MAX_QUERY=512,MAX_RESULTS=10000;
 public static final class Row {
  public final String text;public final boolean wraps;
  public Row(String text,boolean wraps){this.text=Objects.requireNonNull(text);this.wraps=wraps;}
 }
 public static final class Span {
  public final int row,start,end;
  Span(int row,int start,int end){this.row=row;this.start=start;this.end=end;}
 }
 public static final class Match {
  public final List<Span> spans;
  Match(List<Span> spans){this.spans=Collections.unmodifiableList(spans);}
 }
 public static final class Result {
  public final List<Match> matches;public final boolean truncated;
  Result(List<Match> matches,boolean truncated){this.matches=Collections.unmodifiableList(matches);this.truncated=truncated;}
 }
 public static Result find(List<Row> rows,int firstRow,String query,boolean caseSensitive,int limit){
  Objects.requireNonNull(rows);Objects.requireNonNull(query);
  if(query.length()>MAX_QUERY||limit<1||limit>MAX_RESULTS)throw new IllegalArgumentException("Search limits exceeded");
  List<Match> matches=new ArrayList<>();
  if(query.isEmpty())return new Result(matches,false);
  Pattern pattern=Pattern.compile(Pattern.quote(query),caseSensitive?0:Pattern.CASE_INSENSITIVE|Pattern.UNICODE_CASE);
  for(int first=0;first<rows.size();){
   StringBuilder line=new StringBuilder();int end=first;
   do{line.append(rows.get(end).text);end++;}while(end<rows.size()&&rows.get(end-1).wraps);
   Matcher matcher=pattern.matcher(line);int row=first,offset=0;
   while(matcher.find()){
    if(matches.size()==limit)return new Result(matches,true);
    while(row<end&&matcher.start()>=offset+rows.get(row).text.length()){offset+=rows.get(row).text.length();row++;}
    List<Span> spans=new ArrayList<>();int base=offset;
    for(int j=row;j<end&&base<matcher.end();j++){
     int length=rows.get(j).text.length();int left=Math.max(0,matcher.start()-base),right=Math.min(length,matcher.end()-base);
     if(left<right)spans.add(new Span(firstRow+j,left,right));base+=length;
    }
    matches.add(new Match(spans));
   }first=end;
  }return new Result(matches,false);
 }
 private FluxTerminalSearch(){}
}
