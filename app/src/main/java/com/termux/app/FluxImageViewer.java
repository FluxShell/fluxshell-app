package com.termux.app;
import android.app.Activity;
import android.app.Dialog;
import android.graphics.*;
import android.graphics.drawable.ColorDrawable;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.concurrent.atomic.AtomicBoolean;
final class FluxImageViewer {
 private final Dialog dialog;
 private static String tr(String ru,String en){return java.util.Locale.getDefault().getLanguage().equals("ru")?ru:en;}
 static Bitmap decode(File file,AtomicBoolean cancelled)throws IOException{return decode(file,cancelled,FluxImageSpec.MAX_SIDE);}
 static Bitmap decode(File file,AtomicBoolean cancelled,int maxSide)throws IOException{
  if(cancelled.get())throw new IOException("Cancelled");BitmapFactory.Options bounds=new BitmapFactory.Options();bounds.inJustDecodeBounds=true;BitmapFactory.decodeFile(file.getAbsolutePath(),bounds);int sample=FluxImageSpec.sample(bounds.outWidth,bounds.outHeight,maxSide);
  BitmapFactory.Options options=new BitmapFactory.Options();options.inSampleSize=sample;options.inPreferredConfig=Bitmap.Config.ARGB_8888;Bitmap bitmap=BitmapFactory.decodeFile(file.getAbsolutePath(),options);
  if(bitmap==null)throw new IOException("Image decode failed");if(cancelled.get()||bitmap.getWidth()>maxSide||bitmap.getHeight()>maxSide){bitmap.recycle();throw new IOException("Image limit exceeded");}return orient(file,bitmap,cancelled);
 }
 private static Bitmap orient(File file,Bitmap bitmap,AtomicBoolean cancelled)throws IOException{
  int orientation=1;
  try{android.media.ExifInterface exif=new android.media.ExifInterface(file.getAbsolutePath());orientation=exif.getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION,1);}catch(IOException|RuntimeException ignored){}
  if(cancelled.get()){bitmap.recycle();throw new IOException("Cancelled");}
  int rotation=FluxImageSpec.rotation(orientation);boolean mirror=FluxImageSpec.mirror(orientation);
  if(rotation==0&&!mirror)return bitmap;
  Matrix matrix=new Matrix();if(mirror)matrix.setScale(-1f,1f);if(rotation!=0)matrix.postRotate(rotation);
  Bitmap result;
  try{result=Bitmap.createBitmap(bitmap,0,0,bitmap.getWidth(),bitmap.getHeight(),matrix,true);}catch(RuntimeException|OutOfMemoryError e){bitmap.recycle();throw e;}
  if(result!=bitmap)bitmap.recycle();if(cancelled.get()){result.recycle();throw new IOException("Cancelled");}return result;
 }
 private Runnable navigation(Runnable action){return action==null?null:()->{if(!dialog.isShowing())return;dialog.dismiss();action.run();};}
 private void navigationButton(Activity activity,LinearLayout row,String title,Runnable action){
  TextView button=FluxSftpUi.action(activity,title,()->{if(action!=null)action.run();});button.setEnabled(action!=null);button.setTextColor(FluxSftpUi.mapColor(activity,action==null?FluxSftpUi.MUTED:FluxSftpUi.TEXT));button.setBackground(FluxSftpUi.ripple(activity,FluxDesignTokens.DARK.elevated));button.setAlpha(action==null?0.35f:1f);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(activity,48),1);lp.setMargins(dp(activity,4),dp(activity,8),dp(activity,4),0);row.addView(button,lp);
 }
 static FluxImageViewer show(Activity activity,String name,Bitmap bitmap,Runnable previous,Runnable next,Runnable onClosed){return new FluxImageViewer(activity,name,bitmap,previous,next,onClosed);}
 private FluxImageViewer(Activity activity,String name,Bitmap bitmap,Runnable previous,Runnable next,Runnable onClosed){
  dialog=new FluxDialog(activity,android.R.style.Theme_Material_NoActionBar);dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);LinearLayout root=new LinearLayout(activity);FluxSftpUi.form(activity,root);root.setBackgroundColor(FluxSftpUi.BG);
  LinearLayout header=new LinearLayout(activity);header.setGravity(Gravity.CENTER_VERTICAL);TextView back=FluxSftpUi.action(activity,"",dialog::dismiss);FluxSftpUi.squareIcon(activity,back,com.termux.R.drawable.ic_flux_nav_back,FluxSftpUi.TEXT);back.setContentDescription(tr("Закрыть фото","Close photo"));header.addView(back,new LinearLayout.LayoutParams(dp(activity,48),dp(activity,48)));
  TextView title=FluxSftpUi.label(activity,name,20,FluxSftpUi.TEXT);title.setTypeface(null,Typeface.BOLD);title.setMaxLines(2);title.setEllipsize(android.text.TextUtils.TruncateAt.END);title.setPadding(dp(activity,12),0,dp(activity,8),0);header.addView(title,new LinearLayout.LayoutParams(0,-2,1));root.addView(header);
  Runnable goPrevious=navigation(previous),goNext=navigation(next);ZoomView image=new ZoomView(activity,bitmap,goPrevious,goNext);image.setContentDescription(name);image.setBackgroundColor(0xFF080B0E);root.addView(image,new LinearLayout.LayoutParams(-1,0,1));
  TextView hint=FluxSftpUi.label(activity,tr("Два пальца — масштаб · двойное касание — сброс","Pinch to zoom · double tap to reset"),12,FluxSftpUi.MUTED);hint.setGravity(Gravity.CENTER);hint.setPadding(0,dp(activity,8),0,dp(activity,8));root.addView(hint);LinearLayout navigation=new LinearLayout(activity);navigationButton(activity,navigation,tr("‹ Предыдущая","‹ Previous"),goPrevious);navigationButton(activity,navigation,tr("Следующая ›","Next ›"),goNext);root.addView(navigation);
  dialog.setContentView(root);dialog.setOnDismissListener(x->{image.release();onClosed.run();});dialog.show();Window window=dialog.getWindow();if(window!=null){window.setBackgroundDrawable(new ColorDrawable(FluxSftpUi.BG));window.setLayout(-1,-1);FluxSftpUi.safeFullscreen(window,root);}
 }
 void destroy(){if(dialog.isShowing())dialog.dismiss();}
 private static int dp(Activity a,int value){return FluxSftpUi.dp(a,value);}
 private static final class ZoomView extends View {
  private Bitmap bitmap;private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);private final ScaleGestureDetector scale;private final GestureDetector gestures;private float zoom=1f,x=0f,y=0f;private boolean multiTouch;
  ZoomView(Activity a,Bitmap value,Runnable previous,Runnable next){super(a);bitmap=value;setClickable(true);scale=new ScaleGestureDetector(a,new ScaleGestureDetector.SimpleOnScaleGestureListener(){@Override public boolean onScale(ScaleGestureDetector d){float old=zoom;zoom=Math.max(1f,Math.min(5f,zoom*d.getScaleFactor()));float ratio=zoom/old;float fx=d.getFocusX()-getWidth()/2f,fy=d.getFocusY()-getHeight()/2f;x=fx-(fx-x)*ratio;y=fy-(fy-y)*ratio;clamp();invalidate();return true;}});gestures=new GestureDetector(a,new GestureDetector.SimpleOnGestureListener(){@Override public boolean onDown(MotionEvent e){return true;}@Override public boolean onDoubleTap(MotionEvent e){zoom=zoom>1f?1f:2.5f;x=0;y=0;clamp();invalidate();return true;}@Override public boolean onSingleTapConfirmed(MotionEvent e){return performClick();}@Override public boolean onFling(MotionEvent first,MotionEvent last,float vx,float vy){if(first==null||last==null||multiTouch||scale.isInProgress()||zoom>1.01f)return false;float dx=last.getX()-first.getX(),dy=last.getY()-first.getY();if(Math.abs(dx)<dp(a,80)||Math.abs(dx)<Math.abs(dy)*1.5f||Math.abs(vx)<dp(a,200))return false;Runnable action=dx<0?next:previous;if(action==null)return false;action.run();return true;}@Override public boolean onScroll(MotionEvent a,MotionEvent b,float dx,float dy){if(!scale.isInProgress()&&b.getPointerCount()==1){x-=dx;y-=dy;clamp();invalidate();}return true;}});}
  private float base(){if(bitmap==null||getWidth()==0||getHeight()==0)return 0;return Math.min((float)getWidth()/bitmap.getWidth(),(float)getHeight()/bitmap.getHeight());}
  private void clamp(){if(bitmap==null)return;float factor=base()*zoom;float mx=Math.max(0,(bitmap.getWidth()*factor-getWidth())/2f),my=Math.max(0,(bitmap.getHeight()*factor-getHeight())/2f);x=Math.max(-mx,Math.min(mx,x));y=Math.max(-my,Math.min(my,y));}
  @Override protected void onSizeChanged(int w,int h,int ow,int oh){clamp();}
  @Override protected void onDraw(Canvas c){super.onDraw(c);if(bitmap==null)return;float f=base()*zoom,w=bitmap.getWidth()*f,h=bitmap.getHeight()*f,left=(getWidth()-w)/2f+x,top=(getHeight()-h)/2f+y;c.drawBitmap(bitmap,null,new RectF(left,top,left+w,top+h),paint);}
  @Override public boolean onTouchEvent(MotionEvent e){if(e.getActionMasked()==MotionEvent.ACTION_DOWN)multiTouch=false;if(e.getPointerCount()>1)multiTouch=true;scale.onTouchEvent(e);gestures.onTouchEvent(e);return true;}
  @Override public boolean performClick(){super.performClick();return true;}
  void release(){bitmap=null;invalidate();}
 }
}
