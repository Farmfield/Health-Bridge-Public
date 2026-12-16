package se.farmfield.healthbridge;
import android.app.Activity;import android.graphics.Color;import android.graphics.drawable.GradientDrawable;import android.view.Gravity;import android.view.View;import android.widget.*;
final class HomeUi {
 static int dp(Activity a,int v){return BridgeUi.dp(a,v);}
 static void line(Activity a,LinearLayout p){View v=new View(a);v.setBackgroundColor(0xff414349);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,dp(a,1));lp.topMargin=dp(a,4);p.addView(v,lp);}
 static LinearLayout card(Activity a,LinearLayout p){return se.farmfield.healthui.SharedUi.card(a,p);}
 static LinearLayout heading(Activity a,LinearLayout p,int icon,String title){return se.farmfield.healthui.SharedUi.heading(a,p,icon,title);}
 static void action(Activity a,LinearLayout p,int icon,String title,Runnable run){se.farmfield.healthui.SharedUi.action(a,p,icon,R.drawable.ui_chevron,title,run);}
 static TextView permission(Activity a,LinearLayout p,int icon,String title,String description){LinearLayout row=new LinearLayout(a);row.setGravity(Gravity.CENTER_VERTICAL);ImageView im=new ImageView(a);im.setImageResource(icon);row.addView(im,new LinearLayout.LayoutParams(dp(a,26),dp(a,32)));LinearLayout words=BridgeUi.column(a);LinearLayout.LayoutParams wp=new LinearLayout.LayoutParams(0,-2,1);wp.setMargins(dp(a,14),0,dp(a,8),0);row.addView(words,wp);BridgeUi.text(a,words,title,16,BridgeUi.INK,true);BridgeUi.text(a,words,description,11,BridgeUi.MUTED,false);TextView badge=new TextView(a);badge.setTextSize(13);badge.setPadding(dp(a,10),dp(a,5),dp(a,10),dp(a,5));row.addView(badge);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.topMargin=dp(a,20);p.addView(row,lp);return badge;}
 static void ready(Activity a,TextView badge,boolean ready){badge.setText(ready?"✓  On":"Access needed");badge.setTextColor(ready?0xffabf39c:0xffffc17a);badge.setBackground(BridgeUi.background(a,ready?0xff164320:0xff493620,18));}
}
