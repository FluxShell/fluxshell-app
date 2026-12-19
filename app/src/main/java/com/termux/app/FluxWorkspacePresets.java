package com.termux.app;
final class FluxWorkspacePresets {
    enum Action { NEW_TERMINAL,PACKAGES,FILES,SSH,MONITOR,CONTAINERS,EDITOR,SFTP,COMMANDS,TMUX,SPLIT,KEYS }
    enum Preset {
        LOCAL("Local Workspace",Action.NEW_TERMINAL,Action.PACKAGES,Action.FILES),
        SERVER("Server Workspace",Action.SSH,Action.MONITOR,Action.CONTAINERS),
        DEVELOPER("Developer Workspace",Action.EDITOR,Action.SFTP,Action.COMMANDS),
        ADVANCED("Advanced Workspace",Action.TMUX,Action.SPLIT,Action.KEYS);
        final String title;private final Action[] actions;
        Preset(String title,Action... actions){this.title=title;this.actions=actions.clone();}
        Action[] actions(){return actions.clone();}
    }
    static Preset restore(String value){if(value!=null)for(Preset p:Preset.values())if(p.name().equals(value))return p;return Preset.LOCAL;}
    private FluxWorkspacePresets(){}
}
