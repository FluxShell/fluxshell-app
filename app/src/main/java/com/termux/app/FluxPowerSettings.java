package com.termux.app;
import android.content.*;
import android.os.*;
import android.net.Uri;
import android.provider.Settings;
import android.widget.Toast;
import androidx.appcompat.app.AlertDialog;
final class FluxPowerSettings {
 private static String tr(String ru,String en){return java.util.Locale.getDefault().getLanguage().equals("ru")?ru:en;}
 private static void launch(TermuxActivity a,Intent i){try{a.startActivity(i);}catch(RuntimeException e){Toast.makeText(a,tr("Настройки недоступны","Settings unavailable"),Toast.LENGTH_SHORT).show();}}
 static void show(TermuxActivity a){if(a.isFinishing()||a.isDestroyed())return;PowerManager p=(PowerManager)a.getSystemService(Context.POWER_SERVICE);String optimization=p==null||Build.VERSION.SDK_INT<23?tr("Недоступно","Unavailable"):p.isIgnoringBatteryOptimizations(a.getPackageName())?tr("Исключение разрешено","Exemption allowed"):tr("Оптимизация действует","Optimization active");String saver=p==null?tr("Неизвестно","Unknown"):p.isPowerSaveMode()?tr("Включено","Enabled"):tr("Выключено","Disabled");int sessions=a.getTermuxService()==null?0:a.getTermuxService().getTermuxSessionsSize();String message="Connection Guard: "+(a.getTermuxService()!=null&&a.getTermuxService().fluxGuardEnabled()?tr("Включён","Enabled"):tr("Выключен","Disabled"))+(char)10+tr("Оптимизация батареи: ","Battery optimization: ")+optimization+(char)10+tr("Энергосбережение: ","Battery saver: ")+saver+(char)10+tr("Открытые сессии: ","Open sessions: ")+sessions+(char)10+(char)10+tr("Android может ограничивать фоновую работу. Изменения системных настроек выполняются только пользователем.","Android may restrict background execution. System settings are changed only by the user.");AlertDialog.Builder b=new AlertDialog.Builder(a,com.termux.R.style.FluxShell_Dialog).setTitle(tr("Фоновая работа","Background operation")).setMessage(message).setPositiveButton(tr("Готово","Done"),null).setNeutralButton(tr("Приложение","App settings"),(x,y)->launch(a,new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+a.getPackageName()))));if(Build.VERSION.SDK_INT>=23)b.setNegativeButton(tr("Батарея","Battery settings"),(x,y)->launch(a,new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)));b.show();}
}
