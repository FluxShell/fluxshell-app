package com.termux.app;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.*;
import android.view.*;
import android.widget.*;
import com.termux.R;
final class FluxCenterRow {
 private static int dp(TermuxActivity a,int n){return Math.round(n*a.getResources().getDisplayMetrics().density);}
 private static GradientDrawable shape(TermuxActivity a,int c,int radius){GradientDrawable d=new GradientDrawable();d.setColor(c);d.setCornerRadius(dp(a,radius));return d;}
 static LinearLayout create(TermuxActivity a,FluxDesignTokens.Palette p,int icon,String title,String subtitle,boolean primary,Runnable action){LinearLayout row=new LinearLayout(a);row.setGravity(Gravity.CENTER_VERTICAL);row.setMinimumHeight(dp(a,68));row.setPadding(dp(a,12),dp(a,10),dp(a,12),dp(a,10));row.setBackground(new RippleDrawable(ColorStateList.valueOf(0x224ADE80),shape(a,primary?p.elevated:p.surface,14),shape(a,Color.WHITE,14)));ImageView image=new ImageView(a);image.setImageResource(icon);image.setColorFilter(p.primary);image.setPadding(dp(a,9),dp(a,9),dp(a,9),dp(a,9));image.setBackground(shape(a,p.background,12));image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);row.addView(image,new LinearLayout.LayoutParams(dp(a,44),dp(a,44)));LinearLayout text=new LinearLayout(a);text.setOrientation(LinearLayout.VERTICAL);text.setPadding(dp(a,12),0,dp(a,8),0);TextView titleView=new TextView(a);titleView.setText(title);titleView.setTextSize(15);titleView.setTextColor(primary?p.primary:p.text);titleView.setTypeface(null,Typeface.BOLD);text.addView(titleView);if(!subtitle.isEmpty()){TextView desc=new TextView(a);desc.setText(subtitle);desc.setTextSize(12);desc.setTextColor(p.muted);desc.setPadding(0,dp(a,3),0,0);text.addView(desc);}row.addView(text,new LinearLayout.LayoutParams(0,-2,1));ImageView arrow=new ImageView(a);arrow.setImageResource(R.drawable.ic_flux_nav_chevron);arrow.setColorFilter(p.muted);arrow.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);row.addView(arrow,new LinearLayout.LayoutParams(dp(a,20),dp(a,20)));row.setFocusable(true);row.setClickable(true);row.setOnClickListener(v->action.run());return row;}
 private FluxCenterRow(){}
}
