package com.termux.app;
import java.util.Locale;
import java.io.IOException;
final class FluxImageSpec {
 static final int MAX_SIDE=2048;
 static final long MAX_SOURCE_PIXELS=100000000L;
 static boolean supported(String name){if(name==null)return false;int dot=name.lastIndexOf(46);if(dot<0)return false;String ext=name.substring(dot+1).toLowerCase(Locale.ROOT);return ext.equals("jpg")||ext.equals("jpeg")||ext.equals("png")||ext.equals("webp")||ext.equals("gif")||ext.equals("bmp");}
 static int sample(int w,int h)throws IOException{return sample(w,h,MAX_SIDE);}
 static int sample(int w,int h,int maxSide)throws IOException{if(maxSide<1||maxSide>MAX_SIDE)throw new IOException("Invalid preview size");if(w<=0||h<=0||w>32768||h>32768||(long)w*h>MAX_SOURCE_PIXELS)throw new IOException("Image dimensions unsupported");int sample=1;while((w+sample-1)/sample>maxSide||(h+sample-1)/sample>maxSide)sample*=2;return sample;}
 static int rotation(int orientation){switch(orientation){case 3:case 4:return 180;case 5:case 8:return 270;case 6:case 7:return 90;default:return 0;}}
 static boolean mirror(int orientation){return orientation==2||orientation==4||orientation==5||orientation==7;}
 static final int THUMBNAIL_SIDE=128;
 static final long THUMBNAIL_MAX_FILE=4L*1024*1024,THUMBNAIL_DIRECTORY_BUDGET=48L*1024*1024;
 static final class ThumbnailBudget {
  static final int MAX_ATTEMPTS=96;
  private long bytes;private int attempts;
  boolean canReserve(long size){return size>0&&size<=THUMBNAIL_MAX_FILE&&attempts<MAX_ATTEMPTS&&size<=THUMBNAIL_DIRECTORY_BUDGET-bytes;}
  boolean reserve(long size){if(!canReserve(size))return false;bytes+=size;attempts++;return true;}
  long reservedBytes(){return bytes;}
  int attempts(){return attempts;}
 }
 private FluxImageSpec(){}
}
