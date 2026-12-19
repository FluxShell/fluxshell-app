package com.termux.app;
final class FluxDesignTokens {
    static final int SPACE_XS=4, SPACE_SM=8, SPACE_MD=12, SPACE_LG=16, SPACE_XL=24;
    static final int RADIUS_SM=8, RADIUS_MD=12, RADIUS_LG=16, RADIUS_XL=24;
    static final int TOUCH_MIN=48, ICON_SM=18, ICON_MD=24, ICON_LG=32;
    static final int TYPE_CAPTION=12, TYPE_BODY=14, TYPE_LABEL=16, TYPE_TITLE=20, TYPE_HEADLINE=28;
    static final class Palette {
        final int background,surface,elevated,primary,secondary,text,muted,warning,error,onPrimary,border;
        Palette(int background,int surface,int elevated,int primary,int secondary,int text,int muted,int warning,int error,int onPrimary,int border){
            this.background=background;this.surface=surface;this.elevated=elevated;this.primary=primary;this.secondary=secondary;this.text=text;this.muted=muted;this.warning=warning;this.error=error;this.onPrimary=onPrimary;this.border=border;
        }
    }
    static final Palette DARK=new Palette(0xFF0B1018,0xFF141D2A,0xFF202C3C,0xFF4ADE80,0xFF60A5FA,0xFFF1F5F9,0xFF94A3B8,0xFFFBBF24,0xFFFB7185,0xFF0B1018,0xFF334155);
    static final Palette LIGHT=new Palette(0xFFF8FAFC,0xFFFFFFFF,0xFFE2E8F0,0xFF166534,0xFF1D4ED8,0xFF0F172A,0xFF475569,0xFF854D0E,0xFFBE123C,0xFFFFFFFF,0xFFCBD5E1);
    static Palette palette(boolean dark){return dark?DARK:LIGHT;}
    static double channel(int value){double v=value/255.0;return v<=0.04045?v/12.92:Math.pow((v+0.055)/1.055,2.4);}
    static double luminance(int color){return 0.2126*channel((color>>16)&255)+0.7152*channel((color>>8)&255)+0.0722*channel(color&255);}
    static double contrast(int a,int b){double x=luminance(a),y=luminance(b);return (Math.max(x,y)+0.05)/(Math.min(x,y)+0.05);}
    private FluxDesignTokens(){}
}
