package com.termux.app;

final class FluxSshAuthMode {
    static final String PASSWORD="password",KEY="key",AGENT="agent";
    private FluxSshAuthMode(){}
    static String resolve(String explicit,boolean legacyAgent,String identity){
        if(explicit==null||explicit.isEmpty())return legacyAgent?AGENT:identity!=null&&!identity.isEmpty()?KEY:PASSWORD;
        if(!PASSWORD.equals(explicit)&&!KEY.equals(explicit)&&!AGENT.equals(explicit))throw new IllegalArgumentException("Invalid authentication mode");
        return explicit;
    }
    static boolean valid(String mode,String identity){
        if(KEY.equals(mode))return identity!=null&&!identity.isEmpty();
        if(PASSWORD.equals(mode))return identity==null||identity.isEmpty();
        return AGENT.equals(mode);
    }
    static boolean usesStoredSecret(String mode){return PASSWORD.equals(mode)||KEY.equals(mode);}
    static String forRole(org.json.JSONObject p,String role){
        if(!"target".equals(role)&&!"jump".equals(role))throw new IllegalArgumentException("Invalid authentication role");
        boolean jump="jump".equals(role);
        return resolve(p.optString(jump?"jump_auth_mode":"auth_mode"),p.optBoolean("use_agent"),p.optString(jump?"jump_identity":"identity"));
    }
    static boolean agent(org.json.JSONObject p,String role){return AGENT.equals(forRole(p,role));}
    static boolean splitAgent(boolean jumpEnabled,String target,String jump){return jumpEnabled&&(AGENT.equals(target)!=AGENT.equals(jump));}
    static boolean explicit(org.json.JSONObject p){return !p.optString("auth_mode").isEmpty()||(p.optBoolean("jump_enabled")&&!p.optString("jump_auth_mode").isEmpty());}
}
