package com.termux.app;

final class FluxSftpOrder {
    private FluxSftpOrder(){}
    static boolean visible(String name,String query,boolean hidden){return (hidden||!name.startsWith("."))&&name.toLowerCase(java.util.Locale.ROOT).contains(query.toLowerCase(java.util.Locale.ROOT));}
    static int compare(int mode,boolean ad,String an,long as,int am,boolean bd,String bn,long bs,int bm){
        if(ad!=bd)return ad?-1:1;
        int name=an.compareToIgnoreCase(bn);if(name==0)name=an.compareTo(bn);
        switch(mode){
            case 1:return -Integer.signum(name);
            case 2:if(!ad){int n=Long.compare(as,bs);if(n!=0)return n;}break;
            case 3:if(!ad){int n=Long.compare(bs,as);if(n!=0)return n;}break;
            case 4:{int n=Long.compare(bm&0xffffffffL,am&0xffffffffL);if(n!=0)return n;}break;
            case 5:{int n=Long.compare(am&0xffffffffL,bm&0xffffffffL);if(n!=0)return n;}break;
            default:break;
        }
        return name;
    }
}
