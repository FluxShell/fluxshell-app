package com.termux.app;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import androidx.drawerlayout.widget.DrawerLayout;
import com.google.android.material.button.MaterialButton;
import com.termux.R;

final class FluxDrawerUi {
    private static final int BG=0xFF101418,SURFACE=0xFF19232F,ACCENT=0xFF34D399,TEXT=0xFFE2E8F0,MUTED=0xFF98A6A1;
    private FluxDrawerUi(){}
    private static int dp(Context c,int n){return FluxSftpUi.dp(c,n);}
    private static String tr(String ru,String en){return FluxSftpUi.tr(ru,en);}
    private static void style(TermuxActivity a,TextView button,boolean primary,boolean left){
        if(button==null)return;
        button.setAllCaps(false);button.setLetterSpacing(0f);button.setTextSize(14);button.setTextColor(primary?0xFF052E24:TEXT);button.setMinHeight(dp(a,48));
        button.setGravity(left?Gravity.START|Gravity.CENTER_VERTICAL:Gravity.CENTER);
        button.setPadding(dp(a,12),0,dp(a,12),0);
        if(button instanceof MaterialButton){MaterialButton b=(MaterialButton)button;b.setCornerRadius(dp(a,12));b.setStrokeWidth(0);b.setBackgroundTintList(ColorStateList.valueOf(primary?ACCENT:SURFACE));b.setIconGravity(MaterialButton.ICON_GRAVITY_START);b.setIconPadding(dp(a,12));b.setIconTint(ColorStateList.valueOf(primary?0xFF052E24:ACCENT));}
        else button.setBackground(FluxSftpUi.ripple(a,primary?ACCENT:SURFACE));
    }
    private static TextView navigation(TermuxActivity a,String title,int icon,Runnable action){
        TextView item=new TextView(a);item.setText(title);style(a,item,false,true);item.setFocusable(true);item.setClickable(true);
        Drawable drawable=androidx.core.content.ContextCompat.getDrawable(a,icon);
        if(drawable!=null){drawable=drawable.mutate();drawable.setTint(ACCENT);drawable.setBounds(0,0,dp(a,22),dp(a,22));item.setCompoundDrawablesRelative(drawable,null,null,null);}
        item.setCompoundDrawablePadding(dp(a,12));item.setOnClickListener(v->{a.getDrawer().closeDrawers();action.run();});return item;
    }
    private static void addNavigation(TermuxActivity a,LinearLayout parent,int position,TextView view){LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,dp(a,48));lp.leftMargin=dp(a,8);lp.rightMargin=dp(a,8);lp.topMargin=dp(a,4);lp.bottomMargin=dp(a,4);parent.addView(view,position,lp);}
    private static void compactNavigation(TermuxActivity a,View panel,ListView sessions,TextView keyboard,TextView create){
        if(!(panel instanceof LinearLayout)||sessions==null||sessions.getParent()!=panel)return;
        LinearLayout parent=(LinearLayout)panel;int end=parent.indexOfChild(sessions)-1;if(end<=1)return;
        LinearLayout navigation=new LinearLayout(a);navigation.setOrientation(LinearLayout.VERTICAL);
        while(parent.indexOfChild(sessions)>2){View child=parent.getChildAt(1);ViewGroup.LayoutParams lp=child.getLayoutParams();parent.removeViewAt(1);navigation.addView(child,lp);}
        android.widget.ScrollView scroll=new android.widget.ScrollView(a);scroll.setTag("flux_drawer_navigation_v2");scroll.setFillViewport(false);scroll.setVerticalScrollBarEnabled(false);scroll.addView(navigation,new android.widget.FrameLayout.LayoutParams(-1,-2));parent.addView(scroll,1,new LinearLayout.LayoutParams(-1,-2));
        if(keyboard!=null&&create!=null&&keyboard.getParent()==create.getParent()&&keyboard.getParent() instanceof LinearLayout){LinearLayout footer=(LinearLayout)keyboard.getParent();footer.setPadding(dp(a,8),dp(a,6),dp(a,8),dp(a,8));LinearLayout.LayoutParams kl=new LinearLayout.LayoutParams(0,dp(a,48),1);kl.rightMargin=dp(a,6);keyboard.setLayoutParams(kl);create.setLayoutParams(new LinearLayout.LayoutParams(0,dp(a,48),1));}
        Runnable resize=()->{int height=panel.getHeight();if(height<=0)return;int content=0;for(int i=0;i<navigation.getChildCount();i++){View child=navigation.getChildAt(i);if(child.getVisibility()==View.GONE)continue;ViewGroup.LayoutParams lp=child.getLayoutParams();content+=lp.height>0?lp.height:dp(a,40);if(lp instanceof ViewGroup.MarginLayoutParams){ViewGroup.MarginLayoutParams m=(ViewGroup.MarginLayoutParams)lp;content+=m.topMargin+m.bottomMargin;}}int reserved=dp(a,112);for(int i=0;i<parent.getChildCount();i++){View child=parent.getChildAt(i);if(child!=scroll&&child!=sessions)reserved+=child.getHeight();}int desired=Math.min(content,Math.max(0,height-reserved));if(scroll.getLayoutParams().height!=desired){ViewGroup.LayoutParams lp=scroll.getLayoutParams();lp.height=desired;scroll.setLayoutParams(lp);}};
        panel.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,orr,ob)->resize.run());panel.post(resize);
    }
    static void install(TermuxActivity a){
        DrawerLayout drawer=a.getDrawer();View panel=a.findViewById(R.id.left_drawer);if(panel==null||drawer==null)return;
        if(panel.findViewWithTag("flux_drawer_navigation_v2")!=null)return;
        panel.setBackgroundColor(BG);
        int[] ids={R.id.flux_home,R.id.flux_ssh_servers,R.id.flux_command_library,R.id.flux_rename_active};
        for(int id:ids){TextView item=a.findViewById(id);style(a,item,false,true);if(item!=null){ViewGroup.LayoutParams lp=item.getLayoutParams();lp.height=dp(a,48);item.setLayoutParams(lp);}}
        TextView rename=a.findViewById(R.id.flux_rename_active);if(rename!=null){rename.setText(tr("Переименовать сессию","Rename session"));rename.setTextColor(MUTED);rename.setVisibility(View.GONE);}
        View commands=a.findViewById(R.id.flux_command_library);
        if(commands!=null&&commands.getParent() instanceof LinearLayout){LinearLayout parent=(LinearLayout)commands.getParent();if(parent.getOrientation()==LinearLayout.VERTICAL){int position=parent.indexOfChild(commands);addNavigation(a,parent,position,navigation(a,"SFTP",R.drawable.ic_flux_drawer_folder,()->new FluxSshProfiles(a).showSftp()));addNavigation(a,parent,position+1,navigation(a,tr("Управление серверами","Server workspace"),R.drawable.ic_flux_drawer_workspace,()->new FluxSshProfiles(a).showWorkspace(0)));addNavigation(a,parent,position+2,navigation(a,"Flux AI",R.drawable.ic_flux_nav_code,()->new FluxSshProfiles(a).showCodex()));}}
        if(commands!=null&&commands.getParent() instanceof LinearLayout){LinearLayout parent=(LinearLayout)commands.getParent();if(parent.getOrientation()==LinearLayout.VERTICAL)addNavigation(a,parent,parent.indexOfChild(commands)+1,navigation(a,tr("SSH-ключи","SSH keys"),R.drawable.ic_flux_ui_key,()->new FluxSshKeys(a).show()));}
        ListView sessions=a.findViewById(R.id.terminal_sessions_list);
        if(sessions!=null){sessions.setBackgroundColor(BG);sessions.setDivider(new android.graphics.drawable.ColorDrawable(BG));sessions.setDividerHeight(dp(a,6));sessions.setPadding(dp(a,8),dp(a,4),dp(a,8),dp(a,4));sessions.setClipToPadding(false);
            if(sessions.getParent() instanceof LinearLayout){LinearLayout parent=(LinearLayout)sessions.getParent();if(parent.getOrientation()==LinearLayout.VERTICAL){TextView heading=FluxSftpUi.label(a,tr("АКТИВНЫЕ СЕССИИ","ACTIVE SESSIONS"),12,MUTED);heading.setPadding(dp(a,16),dp(a,12),dp(a,8),dp(a,8));parent.addView(heading,parent.indexOfChild(sessions),new LinearLayout.LayoutParams(-1,-2));}}}
        TextView keyboard=a.findViewById(R.id.toggle_keyboard_button),create=a.findViewById(R.id.new_session_button);style(a,keyboard,false,false);style(a,create,true,false);if(keyboard!=null)keyboard.setTextSize(12);if(create!=null)create.setTextSize(12);
        compactNavigation(a,panel,sessions,keyboard,create);
        drawer.addOnLayoutChangeListener((v,l,t,right,b,ol,ot,orr,ob)->{int width=right-l;if(width<=0)return;int desired=Math.min(dp(a,360),Math.min((int)(width*0.85f),width-dp(a,56)));if(desired>0&&panel.getLayoutParams().width!=desired){ViewGroup.LayoutParams lp=panel.getLayoutParams();lp.width=desired;panel.setLayoutParams(lp);}});
        drawer.addDrawerListener(new DrawerLayout.SimpleDrawerListener(){@Override public void onDrawerOpened(View opened){if(opened!=panel)return;a.termuxSessionListNotifyUpdated();InputMethodManager keyboard=(InputMethodManager)a.getSystemService(Context.INPUT_METHOD_SERVICE);if(keyboard!=null)keyboard.hideSoftInputFromWindow(opened.getWindowToken(),0);}});
    }
}
