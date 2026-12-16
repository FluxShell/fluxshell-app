package com.termux.app;
import java.util.*;
final class FluxMetricHistory {
 static final int LIMIT=60;private final ArrayDeque<Double> values=new ArrayDeque<>();
 void add(double value){if(Double.isInfinite(value)||(!Double.isNaN(value)&&(value<0||value>100)))throw new IllegalArgumentException("Invalid metric");while(values.size()>=LIMIT)values.removeFirst();values.addLast(value);}
 double[] snapshot(){double[] result=new double[values.size()];int i=0;for(double value:values)result[i++]=value;return result;}
 static double[] stats(double[] values){double min=100,max=0,sum=0;int count=0;for(double value:values){if(Double.isNaN(value))continue;min=Math.min(min,value);max=Math.max(max,value);sum+=value;count++;}return count==0?new double[]{Double.NaN,Double.NaN,Double.NaN}:new double[]{min,sum/count,max};}
}
