package com.termux.app;

final class FluxSshAskpassGate {
    private final int limit;
    private int issued=0,state=0;
    FluxSshAskpassGate(int limit){if(limit<1)throw new IllegalArgumentException();this.limit=limit;}
    synchronized boolean arm(){if(state==2||state==3||issued>=limit)return false;state=1;return true;}
    synchronized boolean consume(){if(state!=1||issued>=limit)return false;issued++;state=2;return true;}
    synchronized boolean success(){if(state!=1&&state!=2)return false;state=0;return true;}
    synchronized void close(){state=3;}
}
