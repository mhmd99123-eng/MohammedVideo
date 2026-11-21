package com.mohammed.video;
import android.app.*;import android.graphics.Color;import android.graphics.Typeface;import android.graphics.drawable.GradientDrawable;import android.view.*;import android.widget.*;
final class Ui {
 static final int BG=0xff101415,CARD=0xff1c2325,TEXT=0xffedf3f0,MUTED=0xff9eafaa,MINT=0xffa6e3c8;
 static int dp(android.content.Context c,float n){return (int)(n*c.getResources().getDisplayMetrics().density+.5f);}
 static GradientDrawable shape(int color,int radius){GradientDrawable g=new GradientDrawable();g.setColor(color);g.setCornerRadius(radius);return g;}
 static TextView text(Activity a,String s,int size,int color){TextView v=new TextView(a);v.setText(s);v.setTextSize(size);v.setTextColor(color);v.setGravity(Gravity.CENTER_VERTICAL);return v;}
 static TextView button(Activity a,String s,Runnable r){TextView v=text(a,s,14,MINT);v.setGravity(Gravity.CENTER);v.setPadding(dp(a,14),dp(a,10),dp(a,14),dp(a,10));v.setMinHeight(dp(a,48));v.setBackground(shape(CARD,dp(a,18)));v.setOnClickListener(w->r.run());return v;}
 static LinearLayout column(Activity a){LinearLayout v=new LinearLayout(a);v.setOrientation(1);return v;}
 static LinearLayout row(Activity a){LinearLayout v=new LinearLayout(a);v.setGravity(Gravity.CENTER_VERTICAL);return v;}
 static void bold(TextView t){t.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));}
 static String time(long ms){long s=Math.max(0,ms/1000);return s>=3600?String.format(java.util.Locale.US,"%d:%02d:%02d",s/3600,s/60%60,s%60):String.format(java.util.Locale.US,"%d:%02d",s/60,s%60);}
}
