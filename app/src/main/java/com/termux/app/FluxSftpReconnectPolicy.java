package com.termux.app;

final class FluxSftpReconnectPolicy {
    private boolean automatic,available;
    static boolean requiresPrompt(boolean agent,boolean saved){return !agent&&!saved;}
    void automatic(){automatic=true;available=false;}
    void manual(){automatic=false;available=false;}
    void authenticated(){available=automatic;}
    boolean consume(){boolean result=available;available=false;return result;}
}
