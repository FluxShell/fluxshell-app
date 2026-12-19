package com.termux.app;
import static com.termux.app.FluxToolHub.tr;
import androidx.appcompat.app.AlertDialog;
import android.content.Context;
import java.io.IOException;
final class FluxPackageHub {
    private FluxPackageHub(){}
    static void show(TermuxActivity a){
        if(a.isFinishing()||a.isDestroyed())return;
        FluxToolHub hub=new FluxToolHub(a,FluxNavigationStack.Page.PACKAGES,tr("Пакеты","Package Center"),tr("Управление Linux-пакетами","Linux package management"));
        hub.action(com.termux.R.drawable.ic_flux_nav_package,tr("Менеджер пакетов","Package manager"),tr("Поиск, установка и обновление","Search, install and update"),true,()->new FluxPackageManager(a).show());
        hub.action(com.termux.R.drawable.ic_flux_nav_monitor,tr("Статистика пакетов","Package statistics"),tr("Локальный каталог и установленные программы","Local catalog and installed programs"),false,()->summary(a));
        hub.link(com.termux.R.drawable.ic_flux_nav_terminal,tr("Терминал","Terminal"),tr("Управление сессиями","Session management"),false,()->FluxTerminalHub.show(a));
        hub.link(com.termux.R.drawable.ic_flux_nav_home,tr("Главная","Home"),"FluxShell",false,()->FluxNavigationStack.home(a));
        hub.open();
    }
    private static void publish(TermuxActivity a,AlertDialog d,String value){a.runOnUiThread(()->{if(!a.isFinishing()&&!a.isDestroyed()&&d.isShowing())d.setMessage(value);});}
    private static void summary(TermuxActivity a){
        if(a.isFinishing()||a.isDestroyed())return;
        Context context=a.getApplicationContext();
        AlertDialog d=new AlertDialog.Builder(a,com.termux.R.style.FluxShell_Dialog).setTitle(tr("Статистика пакетов","Package statistics")).setMessage(tr("Чтение локального каталога…","Reading local catalog…")).setPositiveButton(android.R.string.ok,null).create();
        Thread worker=new Thread(()->{
            try{
                int available=FluxPackageBackend.loadCatalog(context).size();
                if(Thread.currentThread().isInterrupted())return;
                int installed=FluxPackageBackend.loadInstalled(context).size();
                if(Thread.currentThread().isInterrupted())return;
                publish(a,d,tr("Доступно в локальном каталоге: ","Available in local catalog: ")+available+"\n\n"+tr("Установлено: ","Installed: ")+installed+"\n\n"+tr("Данные локального APT-кеша. Онлайн-репозиторий не запрашивался.","Local APT cache data. Online repository was not queried."));
            }catch(InterruptedException e){Thread.currentThread().interrupt();}catch(IOException|RuntimeException e){publish(a,d,tr("Не удалось прочитать локальный каталог пакетов.","Unable to read local package catalog."));}
        },"flux-package-summary");
        worker.setDaemon(true);d.setOnDismissListener(v->worker.interrupt());d.show();worker.start();
    }
}
