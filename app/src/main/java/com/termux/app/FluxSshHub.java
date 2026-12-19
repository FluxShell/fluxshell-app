package com.termux.app;
import static com.termux.app.FluxToolHub.tr;
final class FluxSshHub {
    private FluxSshHub(){}
    static void show(TermuxActivity a){
        FluxToolHub hub=new FluxToolHub(a,FluxNavigationStack.Page.SERVERS,tr("Серверы","Server Center"),tr("Управление инфраструктурой","Infrastructure management"));
        hub.action(com.termux.R.drawable.ic_flux_nav_server,tr("SSH-подключения","SSH connections"),"SSH / ProxyJump",true,()->new FluxSshProfiles(a).show());
        hub.section(tr("Инфраструктура","Infrastructure"));
        hub.action(com.termux.R.drawable.ic_flux_nav_transfer,"SFTP",tr("Удалённые файлы","Remote files"),false,()->new FluxSshProfiles(a).showSftp());
        hub.action(com.termux.R.drawable.ic_flux_nav_code,"Flux AI",tr("Удалённый AI-помощник","Remote AI assistant"),false,()->new FluxSshProfiles(a).showCodex());
        hub.action(com.termux.R.drawable.ic_flux_nav_monitor,tr("Мониторинг","Monitoring"),"CPU / RAM / Disk",false,()->new FluxSshProfiles(a).showWorkspace(0));
        hub.action(com.termux.R.drawable.ic_flux_nav_boxes,"Docker",tr("Контейнеры и журналы","Containers and logs"),false,()->new FluxSshProfiles(a).showWorkspace(1));
        hub.action(com.termux.R.drawable.ic_flux_nav_boxes,"Podman",tr("Контейнеры и журналы","Containers and logs"),false,()->new FluxSshProfiles(a).showWorkspace(2));
        hub.action(com.termux.R.drawable.ic_flux_nav_tmux,"Tmux",tr("Сессии, окна и панели","Sessions, windows and panes"),false,()->new FluxSshProfiles(a).showWorkspace(3));
        hub.section(tr("Подключения и ключи","Connections and keys"));
        hub.action(com.termux.R.drawable.ic_flux_nav_key,tr("SSH-ключи","SSH keys"),tr("Управление ключами","Manage keys"),false,()->new FluxSshKeys(a).show());
        hub.action(com.termux.R.drawable.ic_flux_nav_history,tr("История подключений","Connection history"),tr("Недавние серверы","Recent servers"),false,()->new FluxSshProfiles(a).showRecent());
        hub.link(com.termux.R.drawable.ic_flux_nav_home,tr("Главная","Home"),"FluxShell",false,()->FluxNavigationStack.home(a));
        hub.open();
    }
}
