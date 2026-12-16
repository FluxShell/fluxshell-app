package com.termux.app;
import android.content.Context;
public final class FluxControlPrefs {
 public static boolean pinch(Context c){return c.getSharedPreferences("flux_controls",Context.MODE_PRIVATE).getBoolean("pinch",true);}
 static void setPinch(Context c,boolean value){c.getSharedPreferences("flux_controls",Context.MODE_PRIVATE).edit().putBoolean("pinch",value).apply();}
}
