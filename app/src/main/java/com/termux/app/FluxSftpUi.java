package com.termux.app;

import android.content.*;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.*;
import android.text.InputType;
import android.text.method.*;
import android.view.*;
import android.widget.*;
import androidx.appcompat.app.AlertDialog;
import java.util.Locale;

/** Shared Graphite Emerald components used by SFTP, server workspace, SFTP auth and dialog forms. */
final class FluxSftpUi {
    static final int BG=0xFF0A0D0F,SURFACE=0xFF14191C,ACCENT=0xFF34D9A0,TEXT=0xFFE9F0ED,MUTED=0xFF98A6A1;
    static final int BTN_SECONDARY=0,BTN_PRIMARY=1,BTN_DANGER=2;

    static FluxDesignTokens.Palette palette(Context c){
        boolean dark=(c.getResources().getConfiguration().uiMode&android.content.res.Configuration.UI_MODE_NIGHT_MASK)!=android.content.res.Configuration.UI_MODE_NIGHT_NO;
        return FluxDesignTokens.palette(dark);
    }
    static boolean isDark(Context c){return (c.getResources().getConfiguration().uiMode&android.content.res.Configuration.UI_MODE_NIGHT_MASK)!=android.content.res.Configuration.UI_MODE_NIGHT_NO;}
    static int mapColor(Context c,int color){
        FluxDesignTokens.Palette p=palette(c);
        if(color==TEXT||color==0xFFF1F5F9)return p.text;
        if(color==MUTED||color==0xFF94A3B8)return p.muted;
        if(color==ACCENT||color==0xFF4ADE80)return p.primary;
        if(color==BG||color==0xFF0B1018)return p.background;
        if(color==SURFACE||color==0xFF141D2A)return p.surface;
        if(color==0xFF1D2428||color==0xFF202C3C||color==0xFF20262C)return p.elevated;
        if(color==0xFF2A3535||color==0xFF334155)return p.border;
        if(color==0xFF15271F||color==0xFF203B30||color==0xFF152A25)return isDark(c)?0xFF15271F:0xFFE6F4EE;
        if(color==0xFFF87171||color==0xFFFB7185)return p.error;
        if(color==0xFFFBBF24)return p.warning;
        if(color==0xFF60A5FA)return p.secondary;
        if(color==0xFF451F2B)return isDark(c)?0xFF3A1B20:0xFFFDE8E8;
        if(color==0xFFFCA5A5)return isDark(c)?0xFFFCA5A5:0xFF991B1B;
        return color;
    }
    static int dp(Context c,int n){return Math.round(n*c.getResources().getDisplayMetrics().density);}
    static String tr(String ru,String en){return Locale.getDefault().getLanguage().equals("ru")?ru:en;}
    static GradientDrawable shape(Context c,int color,int radius){
        GradientDrawable d=new GradientDrawable();d.setColor(mapColor(c,color));d.setCornerRadius(dp(c,radius));return d;
    }
    static GradientDrawable shapeStroke(Context c,int color,int radius,int strokeColor){
        GradientDrawable d=shape(c,color,radius);if(strokeColor!=0)d.setStroke(Math.max(1,dp(c,1)),mapColor(c,strokeColor));return d;
    }
    static Drawable ripple(Context c,int color){return rippleStroke(c,color,0,12);}
    static Drawable rippleStroke(Context c,int color,int strokeColor,int radius){
        int rippleColor=isDark(c)?0x3334D9A0:0x33166A4E;
        return new RippleDrawable(ColorStateList.valueOf(rippleColor),shapeStroke(c,color,radius,strokeColor),shape(c,0,radius));
    }
    static int onColor(int background){
        double white=FluxDesignTokens.contrast(0xFFFFFFFF,background),dark=FluxDesignTokens.contrast(0xFF101614,background);
        return white>=dark?0xFFFFFFFF:0xFF101614;
    }
    static ColorStateList inkStates(Context c,int color){
        FluxDesignTokens.Palette p=palette(c);
        return new ColorStateList(new int[][]{{-android.R.attr.state_enabled},{}},new int[]{p.muted,mapColor(c,color)});
    }
    static TextView label(Context c,String value,int size,int color){
        TextView v=new TextView(c);v.setText(value);v.setTextSize(size);v.setTextColor(mapColor(c,color));return v;
    }
    static void form(Context c,LinearLayout v){
        v.setOrientation(LinearLayout.VERTICAL);v.setPadding(dp(c,18),dp(c,8),dp(c,18),dp(c,12));v.setBackgroundColor(palette(c).surface);
    }
    static LinearLayout card(Context c,LinearLayout parent){
        LinearLayout v=new LinearLayout(c);v.setOrientation(LinearLayout.VERTICAL);
        v.setPadding(dp(c,14),dp(c,10),dp(c,14),dp(c,10));
        v.setBackground(shapeStroke(c,palette(c).elevated,14,0xFF2A3535));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(c,8);parent.addView(v,lp);return v;
    }
    static void styleButton(Context c,TextView b,int kind,boolean primary){
        int k=primary?BTN_PRIMARY:kind;FluxDesignTokens.Palette p=palette(c);
        int fill=k==BTN_PRIMARY?p.primary:k==BTN_DANGER?p.error:p.elevated;
        int stroke=k==BTN_SECONDARY?0xFF2A3535:0;
        int ink=k==BTN_SECONDARY?p.text:onColor(fill);
        b.setGravity(Gravity.CENTER);b.setIncludeFontPadding(false);b.setMinHeight(dp(c,48));b.setMinimumHeight(dp(c,48));
        b.setPadding(dp(c,10),dp(c,4),dp(c,10),dp(c,4));b.setTextSize(13);b.setTypeface(Typeface.DEFAULT,Typeface.BOLD);
        b.setBackground(rippleStroke(c,fill,stroke,10));b.setTextColor(inkStates(c,ink));
        b.setFocusable(true);b.setClickable(true);
    }
    static TextView action(Context c,String value,Runnable callback){
        TextView v=label(c,value,13,TEXT);styleButton(c,v,BTN_SECONDARY,false);v.setOnClickListener(w->callback.run());return v;
    }
    static TextView primaryAction(Context c,String value,Runnable callback){
        TextView v=label(c,value,13,TEXT);styleButton(c,v,BTN_PRIMARY,false);v.setOnClickListener(w->callback.run());return v;
    }
    static TextView dangerAction(Context c,String value,Runnable callback){
        TextView v=label(c,value,13,TEXT);styleButton(c,v,BTN_DANGER,false);v.setOnClickListener(w->callback.run());return v;
    }
    static TextView iconButton(Context c,int resource,String description,int tint,boolean primary,Runnable callback){
        TextView v=label(c,"",13,TEXT);styleButton(c,v,primary?BTN_PRIMARY:BTN_SECONDARY,primary);
        v.setPadding(dp(c,14),0,dp(c,14),0);actionIcon(c,v,resource,primary?onColor(palette(c).primary):tint,false);
        v.setText("");v.setCompoundDrawablePadding(0);v.setContentDescription(description);
        v.setOnClickListener(w->callback.run());return v;
    }
    static ArrayAdapter<String> adapter(Context c,java.util.List<String> values){
        final FluxDesignTokens.Palette p=palette(c);
        ArrayAdapter<String> a=new ArrayAdapter<String>(c,android.R.layout.simple_spinner_item,values){
            @Override public View getView(int position,View convert,ViewGroup parent){
                View v=super.getView(position,convert,parent);if(v instanceof TextView){TextView t=(TextView)v;t.setTextColor(p.text);t.setTextSize(14);t.setPadding(0,0,0,0);}return v;
            }
            @Override public View getDropDownView(int position,View convert,ViewGroup parent){
                View v=super.getDropDownView(position,convert,parent);if(v instanceof TextView){TextView t=(TextView)v;t.setTextColor(p.text);t.setTextSize(14);t.setBackgroundColor(p.elevated);t.setPadding(dp(c,12),dp(c,10),dp(c,12),dp(c,10));t.setMinimumHeight(dp(c,48));}return v;
            }
        };
        a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);return a;
    }
    static Drawable dropdown(Context c){
        FluxDesignTokens.Palette p=palette(c);
        GradientDrawable box=shapeStroke(c,p.elevated,10,0xFF2A3535);
        android.graphics.drawable.Drawable chevron=androidx.core.content.ContextCompat.getDrawable(c,com.termux.R.drawable.ic_flux_nav_chevron);
        if(chevron==null)return box;
        chevron=chevron.mutate();chevron.setTint(p.muted);
        LayerDrawable layers=new LayerDrawable(new android.graphics.drawable.Drawable[]{box,chevron});
        layers.setLayerGravity(1,Gravity.END|Gravity.CENTER_VERTICAL);layers.setLayerInset(1,0,0,dp(c,14),0);
        return layers;
    }
    static void spinner(Context c,LinearLayout parent,Spinner v){
        v.setMinimumHeight(dp(c,48));v.setBackground(dropdown(c));v.setBackgroundTintList(null);
        v.setPadding(dp(c,12),0,dp(c,42),0);v.setPopupBackgroundDrawable(shapeStroke(c,palette(c).elevated,12,0xFF2A3535));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,dp(c,48));lp.topMargin=dp(c,6);lp.bottomMargin=dp(c,2);parent.addView(v,lp);
    }
    static TextView fieldLabel(Context c,String text){
        TextView v=label(c,text,12,MUTED);v.setTypeface(null,Typeface.BOLD);v.setPadding(dp(c,2),dp(c,8),dp(c,2),dp(c,4));return v;
    }
    static void styleInput(Context c,EditText e){
        FluxDesignTokens.Palette p=palette(c);
        e.setTextColor(p.text);e.setHintTextColor(p.muted);e.setTextSize(14);e.setBackground(shapeStroke(c,p.elevated,10,0xFF2A3535));
        e.setPadding(dp(c,12),0,dp(c,12),0);e.setMinHeight(dp(c,48));e.setMinimumHeight(dp(c,48));
    }
    static EditText input(Context c,LinearLayout parent,String label,String hint,String value,int inputType){
        if(label!=null&&!label.isEmpty())parent.addView(fieldLabel(c,label));
        EditText e=new EditText(c);e.setSingleLine(true);e.setHint(hint);e.setText(value==null?"":value);e.setInputType(inputType);e.setContentDescription(label==null||label.isEmpty()?hint:label);
        styleInput(c,e);parent.addView(e,new LinearLayout.LayoutParams(-1,dp(c,48)));return e;
    }
    static EditText inputInRow(Context c,LinearLayout parent,String hint,String value,int inputType){
        EditText e=new EditText(c);e.setSingleLine(true);e.setHint(hint);e.setText(value==null?"":value);e.setInputType(inputType);e.setContentDescription(hint);
        styleInput(c,e);return e;
    }
    static ScrollView scroll(Context c,LinearLayout form){
        ScrollView v=new ScrollView(c);v.setFillViewport(false);v.setBackgroundColor(palette(c).surface);v.addView(form);return v;
    }
    static LinearLayout password(Context c,EditText field){
        FluxDesignTokens.Palette p=palette(c);
        LinearLayout wrap=new LinearLayout(c);wrap.setOrientation(LinearLayout.VERTICAL);
        String caption=field.getHint()==null?"":String.valueOf(field.getHint());
        wrap.addView(fieldLabel(c,caption));
        LinearLayout row=new LinearLayout(c);row.setGravity(Gravity.CENTER_VERTICAL);
        field.setSaveEnabled(false);field.setSaveFromParentEnabled(false);field.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        field.setTypeface(Typeface.DEFAULT);field.setTransformationMethod(PasswordTransformationMethod.getInstance());
        styleInput(c,field);row.addView(field,new LinearLayout.LayoutParams(0,dp(c,48),1));
        TextView toggle=action(c,tr("Показать","Show"),()->{});toggle.setTextSize(12);toggle.setPadding(dp(c,10),0,dp(c,10),0);toggle.setContentDescription(tr("Показать пароль","Show password"));
        toggle.setOnClickListener(v->{
            boolean hidden=field.getTransformationMethod() instanceof PasswordTransformationMethod;int cursor=field.getSelectionEnd();
            field.setTransformationMethod(hidden?HideReturnsTransformationMethod.getInstance():PasswordTransformationMethod.getInstance());
            if(cursor>=0&&cursor<=field.length())field.setSelection(cursor);
            toggle.setText(hidden?tr("Скрыть","Hide"):tr("Показать","Show"));
            toggle.setContentDescription(hidden?tr("Скрыть пароль","Hide password"):tr("Показать пароль","Show password"));
        });
        LinearLayout.LayoutParams toggleParams=new LinearLayout.LayoutParams(-2,dp(c,48));toggleParams.leftMargin=dp(c,6);row.addView(toggle,toggleParams);
        wrap.addView(row);return wrap;
    }
    static final class StyledBuilder extends FluxDialog.Builder {StyledBuilder(Context c){super(c);}}
    static void style(Context c,AlertDialog d){FluxDialog.style(d);}
    static TextView vectorIcon(Context c,int resource,int tint,int size){
        TextView v=new TextView(c);Drawable icon=androidx.core.content.ContextCompat.getDrawable(c,resource);
        if(icon!=null){icon=icon.mutate();icon.setTint(mapColor(c,tint));icon.setBounds(0,0,dp(c,size),dp(c,size));v.setCompoundDrawables(null,icon,null,null);}
        v.setGravity(Gravity.CENTER);v.setPadding(0,dp(c,12),0,0);v.setBackground(shape(c,0xFF15271F,12));return v;
    }
    static void mode(TermuxActivity a,DialogInterface.OnClickListener callback){
        LinearLayout body=new LinearLayout(a);form(a,body);TextView subtitle=label(a,tr("Выберите режим работы","Choose a connection mode"),14,MUTED);subtitle.setPadding(0,0,0,dp(a,12));body.addView(subtitle);
        AlertDialog d=new StyledBuilder(a).setTitle(tr("Работа с файлами","File access")).setView(body).setNegativeButton(tr("Отмена","Cancel"),null).create();
        for(int i=0;i<2;i++){
            final int index=i;LinearLayout tile=card(a,body);tile.setOrientation(LinearLayout.HORIZONTAL);tile.setGravity(Gravity.CENTER_VERTICAL);tile.setBackground(rippleStroke(a,palette(a).elevated,0xFF2A3535,14));tile.setFocusable(true);
            TextView icon=vectorIcon(a,i==0?com.termux.R.drawable.ic_flux_drawer_folder:com.termux.R.drawable.ic_flux_ui_keyboard,ACCENT,24);tile.addView(icon,new LinearLayout.LayoutParams(dp(a,44),dp(a,44)));
            LinearLayout info=new LinearLayout(a);info.setOrientation(LinearLayout.VERTICAL);info.setPadding(dp(a,12),0,dp(a,8),0);tile.addView(info,new LinearLayout.LayoutParams(0,-2,1));
            TextView title=label(a,i==0?tr("Файловый менеджер","File manager"):tr("Консольный SFTP","SFTP console"),15,TEXT);title.setTypeface(null,Typeface.BOLD);info.addView(title);
            TextView description=label(a,i==0?tr("Просмотр и передача файлов","Browse and transfer files"):tr("Управление через команды","Command-line file management"),12,MUTED);description.setPadding(0,dp(a,3),0,0);info.addView(description);
            tile.addView(label(a,"›",22,MUTED));tile.setOnClickListener(v->{d.dismiss();callback.onClick(d,index);});
        }
        TextView footer=label(a,tr("Защищённое соединение SSH · SFTP","Secure SSH connection · SFTP"),12,MUTED);footer.setGravity(Gravity.CENTER);footer.setPadding(0,dp(a,6),0,dp(a,4));body.addView(footer);d.show();style(a,d);
    }
    static ImageView image(Context c,int resource,int tint){
        ImageView v=new ImageView(c);v.setImageResource(resource);v.setColorFilter(mapColor(c,tint));v.setScaleType(ImageView.ScaleType.CENTER_INSIDE);return v;
    }
    static void actionIcon(Context c,TextView view,int resource,int tint,boolean above){
        Drawable icon=androidx.core.content.ContextCompat.getDrawable(c,resource);if(icon==null)return;
        icon=icon.mutate();icon.setTint(mapColor(c,tint));icon.setBounds(0,0,dp(c,20),dp(c,20));
        view.setCompoundDrawablePadding(dp(c,5));if(above)view.setCompoundDrawables(null,icon,null,null);else view.setCompoundDrawablesRelative(icon,null,null,null);
    }
    static void menuAction(Context c,LinearLayout parent,String title,int resource,boolean danger,Runnable action){
        LinearLayout row=new LinearLayout(c);row.setGravity(Gravity.CENTER_VERTICAL);row.setPadding(dp(c,12),dp(c,8),dp(c,12),dp(c,8));
        row.setBackground(rippleStroke(c,palette(c).elevated,0xFF2A3535,10));row.setFocusable(true);row.setClickable(true);row.setMinimumHeight(dp(c,48));
        int tint=danger?0xFFF87171:ACCENT;row.addView(image(c,resource,tint),new LinearLayout.LayoutParams(dp(c,22),dp(c,22)));
        TextView label=label(c,title,14,danger?0xFFF87171:TEXT);label.setPadding(dp(c,12),0,0,0);row.addView(label,new LinearLayout.LayoutParams(0,-2,1));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(c,6);parent.addView(row,lp);row.setOnClickListener(v->action.run());
    }
    static void safeFullscreen(Window window,View root){
        if(window==null)return;
        int left=root.getPaddingLeft(),top=root.getPaddingTop(),right=root.getPaddingRight(),bottom=root.getPaddingBottom();
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window,false);
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root,(view,insets)->{
            androidx.core.graphics.Insets bars=insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars()|androidx.core.view.WindowInsetsCompat.Type.displayCutout());
            androidx.core.graphics.Insets keyboard=insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.ime());
            view.setPadding(left+bars.left,top+bars.top,right+bars.right,bottom+Math.max(bars.bottom,keyboard.bottom));return insets;
        });
        androidx.core.view.ViewCompat.requestApplyInsets(root);
    }
    static void compactButton(Context c,TextView button,int resource,int tint){
        button.setGravity(Gravity.CENTER);button.setIncludeFontPadding(false);button.setPadding(dp(c,6),0,dp(c,6),0);
        button.setMinHeight(dp(c,48));button.setMinimumHeight(dp(c,48));button.setSingleLine(false);button.setMaxLines(2);button.setTextSize(12);
        actionIcon(c,button,resource,tint,false);button.setCompoundDrawablePadding(dp(c,4));
    }
    static void squareIcon(Context c,TextView button,int resource,int tint){
        button.setText("");button.setGravity(Gravity.CENTER);button.setPadding(dp(c,14),0,dp(c,14),0);button.setMinWidth(dp(c,48));button.setMinimumWidth(dp(c,48));button.setMinHeight(dp(c,48));button.setMinimumHeight(dp(c,48));
        actionIcon(c,button,resource,tint,false);button.setCompoundDrawablePadding(0);
    }
    private FluxSftpUi(){}
}
