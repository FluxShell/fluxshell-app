package com.termux.app;
import android.app.Dialog;
import android.view.View;
import android.widget.ScrollView;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.WeakHashMap;
final class FluxNavigationStack {
 enum Page{HOME,SERVERS,FILES,TERMINALS,PACKAGES,SETTINGS}
 private static final class Entry{final Page page;final WeakReference<Dialog> dialog;Entry(Page p,Dialog d){page=p;dialog=new WeakReference<>(d);}}
 private static final WeakHashMap<TermuxActivity,ArrayList<Entry>> stacks=new WeakHashMap<>();
 private static ArrayList<Entry> entries(TermuxActivity a){ArrayList<Entry> list=stacks.get(a);if(list==null){list=new ArrayList<>();stacks.put(a,list);}for(int i=list.size()-1;i>=0;i--){Dialog d=list.get(i).dialog.get();if(d==null||!d.isShowing())list.remove(i);}return list;}
 private static Dialog find(TermuxActivity a,Page page){ArrayList<Entry> list=entries(a);for(int i=list.size()-1;i>=0;i--){Entry e=list.get(i);if(e.page==page)return e.dialog.get();}return null;}
 static boolean bring(TermuxActivity a,Page page){ArrayList<Entry> list=entries(a);for(int i=list.size()-1;i>=0;i--){if(list.get(i).page==page){while(list.size()>i+1){Dialog d=list.remove(list.size()-1).dialog.get();if(d!=null)d.dismiss();}return true;}}return false;}
 static boolean show(TermuxActivity a,Dialog d,Page page){if(a.isFinishing()||a.isDestroyed()||bring(a,page))return false;d.show();entries(a).add(new Entry(page,d));return true;}
 static void exit(TermuxActivity a){ArrayList<Entry> list=stacks.remove(a);if(list==null)return;for(int i=list.size()-1;i>=0;i--){Dialog d=list.get(i).dialog.get();if(d!=null&&d.isShowing())d.dismiss();}}
 static void home(TermuxActivity a){if(!bring(a,Page.HOME))new FluxHome(a).show();}
 static void more(TermuxActivity a){home(a);Dialog d=find(a,Page.HOME);if(d==null||d.getWindow()==null)return;View decor=d.getWindow().getDecorView();View scroll=decor.findViewWithTag("flux-home-scroll");View anchor=decor.findViewWithTag("flux-home-tools");if(scroll instanceof ScrollView&&anchor!=null)scroll.post(()->((ScrollView)scroll).smoothScrollTo(0,anchor.getTop()));}
 static boolean hasOpen(TermuxActivity a){return !entries(a).isEmpty();}
 private FluxNavigationStack(){}
}
