package com.termux.app;
import android.content.Context;
import android.graphics.*;
import android.view.View;
final class FluxMetricChart extends View {
 private final double[] values;private final int color;private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
 FluxMetricChart(Context context,double[] data,int color){super(context);values=data.clone();this.color=color;}
 @Override protected void onDraw(Canvas canvas){super.onDraw(canvas);float left=8,right=getWidth()-8,top=8,bottom=getHeight()-8;if(right<=left||bottom<=top)return;paint.setStrokeWidth(1);paint.setColor(0xFF344151);for(int i=0;i<5;i++){float y=top+(bottom-top)*i/4f;canvas.drawLine(left,y,right,y,paint);}paint.setColor(color);paint.setStrokeWidth(3);paint.setStrokeCap(Paint.Cap.ROUND);float previousX=0,previousY=0;boolean previous=false;for(int i=0;i<values.length;i++){double value=values[i];if(Double.isNaN(value)){previous=false;continue;}float x=left+(right-left)*i/Math.max(1,values.length-1);float y=bottom-(float)(value/100.0)*(bottom-top);if(previous)canvas.drawLine(previousX,previousY,x,y,paint);canvas.drawCircle(x,y,2.5f,paint);previousX=x;previousY=y;previous=true;}}
}
