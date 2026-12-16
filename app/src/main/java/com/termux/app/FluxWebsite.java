package com.termux.app;
import android.content.Intent;
import android.content.ActivityNotFoundException;
import android.net.Uri;
import android.widget.Toast;
final class FluxWebsite {
 enum Page {
 HOME("","en.html"),DOCS("docs.html","docs-en.html"),PACKAGES("packages.html","packages-en.html"),DOWNLOAD("download.html","download-en.html"),CHANGELOG("changelog.html","changelog-en.html");
 final String ru,en;
 Page(String r,String e){ru=r;en=e;}
 }
 static void open(TermuxActivity a,Page p){
 if(a.isFinishing()||a.isDestroyed())return;
 boolean ru="ru".equals(a.getResources().getConfiguration().locale.getLanguage());
 Intent i=new Intent(Intent.ACTION_VIEW,Uri.parse("https://fluxshell.github.io/"+(ru?p.ru:p.en)));i.addCategory(Intent.CATEGORY_BROWSABLE);
 try{a.startActivity(i);}catch(ActivityNotFoundException|SecurityException e){Toast.makeText(a,ru?"Браузер недоступен":"Browser unavailable",Toast.LENGTH_LONG).show();}
 }
}
