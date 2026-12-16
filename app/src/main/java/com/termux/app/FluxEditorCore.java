package com.termux.app;
import java.util.*;
import java.util.regex.*;
import java.nio.*;
import java.nio.charset.*;
final class FluxEditorCore {
 static final int MAX_BYTES=262144,MAX_QUERY=512,MAX_MATCHES=10000;
 static int validate(String text){if(text==null||text.length()>MAX_BYTES||text.indexOf(0)>=0)throw new IllegalArgumentException("Invalid editor content");try{int count=StandardCharsets.UTF_8.newEncoder().encode(CharBuffer.wrap(text)).remaining();if(count>MAX_BYTES)throw new IllegalArgumentException("File size limit");return count;}catch(CharacterCodingException e){throw new IllegalArgumentException("Invalid UTF-8 text",e);}}
 static Pattern pattern(String query,boolean sensitive){if(query==null||query.isEmpty()||query.length()>MAX_QUERY)throw new IllegalArgumentException("Invalid search query");return Pattern.compile(Pattern.quote(query),sensitive?0:Pattern.CASE_INSENSITIVE|Pattern.UNICODE_CASE);}
 static List<int[]> find(String text,String query,boolean sensitive){validate(text);Matcher m=pattern(query,sensitive).matcher(text);List<int[]> result=new ArrayList<>();while(m.find()){if(result.size()>=MAX_MATCHES)throw new IllegalArgumentException("Match limit");result.add(new int[]{m.start(),m.end()});}return result;}
 static String replaceAll(String text,String query,String replacement,boolean sensitive){validate(replacement);List<int[]> matches=find(text,query,sensitive);StringBuilder out=new StringBuilder();int previous=0;for(int[] match:matches){if((long)out.length()+match[0]-previous+replacement.length()>MAX_BYTES)throw new IllegalArgumentException("Replacement size limit");out.append(text,previous,match[0]).append(replacement);previous=match[1];}if((long)out.length()+text.length()-previous>MAX_BYTES)throw new IllegalArgumentException("Replacement size limit");out.append(text,previous,text.length());String result=out.toString();validate(result);return result;}
 static String newlineIndent(String text,int cursor){validate(text);if(cursor<0||cursor>text.length())throw new IllegalArgumentException("Invalid cursor");int start=text.lastIndexOf(10,cursor-1)+1;int end=start;while(end<cursor&&(text.charAt(end)==32||text.charAt(end)==9))end++;return (text.contains("\r\n")?"\r\n":"\n")+text.substring(start,end);}
 private FluxEditorCore(){}
}
