package com.termux.app;
import static com.termux.app.FluxToolHub.tr;
final class FluxFilesHub {
    private FluxFilesHub(){}
    static void show(TermuxActivity a){
        if(a.isFinishing()||a.isDestroyed())return;
        FluxToolHub hub=new FluxToolHub(a,FluxNavigationStack.Page.FILES,tr("Файлы","File Center"),tr("Локальные и удалённые файлы","Local and remote files"));
        hub.action(com.termux.R.drawable.ic_flux_nav_folder,tr("Локальные файлы","Local files"),tr("Файловый менеджер","File manager"),true,()->new FluxFiles(a).show());
        hub.section(tr("Удалённая работа","Remote workspace"));
        hub.action(com.termux.R.drawable.ic_flux_nav_transfer,"SFTP",tr("Передача и управление файлами","File transfer and management"),false,()->new FluxSshProfiles(a).showSftp());
        hub.action(com.termux.R.drawable.ic_flux_nav_code,tr("Редактор кода","Code editor"),tr("Редактирование удалённых файлов","Edit remote files"),false,()->new FluxSshProfiles(a).showWorkspace(-1));
        hub.link(com.termux.R.drawable.ic_flux_nav_server,tr("Серверы","Servers"),"SSH / ProxyJump",false,()->FluxSshHub.show(a));
        hub.link(com.termux.R.drawable.ic_flux_nav_home,tr("Главная","Home"),"FluxShell",false,()->FluxNavigationStack.home(a));
        hub.open();
    }
}
