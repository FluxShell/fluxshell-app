package com.termux.app;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicBoolean;
final class FluxPagedSearch {
 static final int MAX_QUERY=512;
 static final class Match {
  final int startPage,startOffset,endPage,endOffset;
  Match(int p,int o,int ep,int eo){startPage=p;startOffset=o;endPage=ep;endOffset=eo;}
 }
 private FluxPagedSearch(){}
 private static void cancel(AtomicBoolean token)throws IOException{if(token.get())throw new IOException("Search cancelled");}
 static Match find(FluxPagedDraft draft,String query,int startPage,int startOffset,AtomicBoolean token)throws IOException{
  if(query==null||query.isEmpty()||query.length()>MAX_QUERY)throw new IOException("Invalid search query");
  if(startPage<0||startPage>=draft.pageCount()||startOffset<0)throw new IOException("Invalid search position");
  cancel(token);int length=query.length();int[] prefix=new int[length],pages=new int[length],offsets=new int[length];
  for(int i=1,j=0;i<length;i++){while(j>0&&query.charAt(i)!=query.charAt(j))j=prefix[j-1];if(query.charAt(i)==query.charAt(j))j++;prefix[i]=j;}
  int matched=0,ring=0;
  for(int page=startPage;page<draft.pageCount();page++){
   cancel(token);String text=draft.read(page);int start=page==startPage?startOffset:0;if(start>text.length())throw new IOException("Invalid search position");
   for(int i=start;i<text.length();i++){
    if((i&4095)==0)cancel(token);char ch=text.charAt(i);pages[ring]=page;offsets[ring]=i;ring=(ring+1)%length;
    while(matched>0&&query.charAt(matched)!=ch)matched=prefix[matched-1];
    if(query.charAt(matched)==ch)matched++;
    if(matched==length){cancel(token);return new Match(pages[ring],offsets[ring],page,i+1);}
   }
  }
  cancel(token);return null;
 }
}
