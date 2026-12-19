package com.termux.app;

import android.app.Activity;
import android.content.Context;
import androidx.appcompat.app.AlertDialog;
import android.widget.EditText;
import android.widget.Toast;
import android.view.View;
import android.view.WindowManager;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONObject;

final class FluxSshProfileCredentials {
    private FluxSshProfileCredentials() {}
    static String id(JSONObject p) { return p.optString("credential_id", ""); }
    static boolean validId(String id) { return id != null && id.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"); }
    static String newId() { return UUID.randomUUID().toString(); }
    static String route(JSONObject p){
        boolean jump=p.optBoolean("jump_enabled");String targetMode=FluxSshAuthMode.forRole(p,"target"),jumpMode=FluxSshAuthMode.forRole(p,"jump");
        JSONArray data=new JSONArray().put(p.optString("host")).put(p.optString("user")).put(p.optInt("port",22)).put(p.optString("identity")).put(FluxSshAuthMode.AGENT.equals(targetMode)).put(jump).put(jump?p.optString("jump_host"):"").put(jump?p.optString("jump_user"):"").put(jump?p.optInt("jump_port",22):0).put(jump?p.optString("jump_identity"):"");
        if(FluxSshAuthMode.splitAgent(jump,targetMode,jumpMode))data.put("split-agent-v1").put(FluxSshAuthMode.AGENT.equals(jumpMode));
        return data.toString();
    }
    static boolean eligible(JSONObject p,String role){
        if(!"target".equals(role)&&!("jump".equals(role)&&p.optBoolean("jump_enabled")))return false;
        return FluxSshAuthMode.usesStoredSecret(FluxSshAuthMode.forRole(p,role));
    }
    static boolean matchesIdentity(String expected,String actual){return expected!=null&&expected.equals(actual==null?"":actual);}
    static boolean matchesSelected(String snapshot,String role,java.io.File key){
        if(snapshot==null)return false;
        try{JSONObject p=new JSONObject(snapshot);return eligible(p,role)&&matchesIdentity(p.optString("jump".equals(role)?"jump_identity":"identity"),key==null?null:key.getName());}catch(Exception e){return false;}
    }
    static boolean isKey(JSONObject p,String role){return FluxSshAuthMode.KEY.equals(FluxSshAuthMode.forRole(p,role));}
    static byte[] readCurrent(android.content.Context a,String snapshot,String role) throws Exception {
        if(snapshot==null||android.os.Build.VERSION.SDK_INT<23)return null;
        JSONObject requested=new JSONObject(snapshot);
        String credentialId=id(requested);
        if(!validId(credentialId)||!eligible(requested,role))return null;
        String raw=a.getSharedPreferences("flux_ssh_profiles",android.content.Context.MODE_PRIVATE).getString("profiles","[]");
        JSONArray profiles=new JSONArray(raw);
        JSONObject current=null;
        for(int i=0;i<profiles.length();i++){
            JSONObject candidate=profiles.optJSONObject(i);
            if(candidate!=null&&credentialId.equals(id(candidate))){if(current!=null)return null;current=candidate;}
        }
        if(current==null||!eligible(current,role)||!route(current).equals(route(requested)))return null;
        return FluxSshCredentialStore.load(a,credentialId,role,route(current));
    }
    static boolean retire(Context a,JSONObject p) {
        if(!validId(id(p)))return true;
        boolean ok=true;
        for(String role:new String[]{"target","jump"})try{FluxSshCredentialStore.delete(a,id(p),role);}catch(Exception e){ok=false;}
        return ok;
    }
    static String endpoint(JSONObject p,String role) {
        String prefix="jump".equals(role)?"jump_":"";
        return p.optString(prefix+"user")+"@"+p.optString(prefix+"host")+":"+p.optInt(prefix+"port",22);
    }
    static final class PasswordField {
        final android.widget.LinearLayout block;
        final EditText input;
        final android.widget.CheckBox remember;
        final String role;
        final boolean had;
        final boolean unavailable;
        final android.widget.TextView heading;
        final String originalIdentity;
        String selectedIdentity;
        PasswordField(TermuxActivity a,android.widget.LinearLayout parent,JSONObject profile,String role,String title,String rememberLabel,String savedLabel,String emptyLabel,String unavailableLabel){
            this.role=role;
            block=new android.widget.LinearLayout(a);block.setOrientation(android.widget.LinearLayout.VERTICAL);
            heading=FluxSftpUi.label(a,title,14,FluxSftpUi.TEXT);block.addView(heading);
            originalIdentity=profile.optString("jump".equals(role)?"jump_identity":"identity");selectedIdentity=originalIdentity;
            boolean exists=false,unavailable=false;byte[] previous=null;
            try{previous=readCurrent(a,profile.toString(),role);exists=previous!=null;}
            catch(Exception e){exists=true;unavailable=true;}
            finally{if(previous!=null)Arrays.fill(previous,(byte)0);}
            had=exists;this.unavailable=unavailable;
            input=new EditText(a);input.setSingleLine(true);
            input.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
            input.setSaveEnabled(false);input.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(4096)});
            if(android.os.Build.VERSION.SDK_INT>=26){input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);input.setImeOptions(input.getImeOptions()|android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);}
            input.setHint(unavailable?unavailableLabel:had?savedLabel:emptyLabel);
            android.widget.LinearLayout passwordCard=FluxSftpUi.password(a,input);passwordCard.removeViewAt(0);passwordCard.setBackground(FluxSftpUi.shape(a,FluxSftpUi.BG,12));passwordCard.setPadding(FluxSftpUi.dp(a,8),FluxSftpUi.dp(a,6),FluxSftpUi.dp(a,8),FluxSftpUi.dp(a,6));block.addView(passwordCard);
            remember=new android.widget.CheckBox(a);remember.setText(rememberLabel);remember.setChecked(had);remember.setTextColor(FluxSftpUi.TEXT);remember.setButtonTintList(android.content.res.ColorStateList.valueOf(FluxSftpUi.ACCENT));block.addView(remember);
            heading.setTextSize(12);heading.setTextColor(FluxSftpUi.MUTED);heading.setPadding(0,FluxSftpUi.dp(a,10),0,FluxSftpUi.dp(a,8));
            parent.addView(block);
        }
        void mode(String identity,boolean visible){
            if(!selectedIdentity.equals(identity)){clear();selectedIdentity=identity;remember.setChecked(had&&originalIdentity.equals(identity));}
            if(!visible)clear();
            boolean key=!identity.isEmpty();boolean jump="jump".equals(role);
            heading.setText(key?FluxSftpUi.tr(jump?"Парольная фраза ключа посредника":"Парольная фраза SSH-ключа",jump?"Jump key passphrase":"SSH key passphrase"):FluxSftpUi.tr(jump?"Пароль посредника":"Пароль сервера",jump?"Jump password":"Server password"));
            remember.setText(key?FluxSftpUi.tr("Запомнить парольную фразу","Remember passphrase"):FluxSftpUi.tr("Запомнить пароль","Remember password"));
            boolean saved=had&&originalIdentity.equals(identity);
            input.setHint(saved?(unavailable?FluxSftpUi.tr("Недоступен — замените","Unavailable — replace"):FluxSftpUi.tr("Сохранено — оставьте пустым","Saved — leave blank")):(key?FluxSftpUi.tr("Если ключ защищён паролем","If the key is encrypted"):FluxSftpUi.tr("Введите пароль","Enter password")));
            block.setVisibility(visible?View.VISIBLE:View.GONE);
        }
        void clear(){input.getText().clear();}
        boolean changed(JSONObject item){return eligible(item,role)&&(remember.isChecked()!=had||input.length()>0);}
        boolean validate(JSONObject item,boolean sameRoute,String error){
            if(!eligible(item,role))return true;
            if((input.length()>0&&!remember.isChecked())||(remember.isChecked()&&input.length()==0&&(!had||!sameRoute))){input.setError(error);return false;}
            return true;
        }
        void copyOrSave(TermuxActivity a,JSONObject old,JSONObject item,boolean sameRoute)throws Exception{
            if(!eligible(item,role)||!remember.isChecked())return;
            byte[] secret=null;ByteBuffer encoded=null;
            try{
                if(input.length()>0){encoded=StandardCharsets.UTF_8.newEncoder().encode(CharBuffer.wrap(input.getText()));secret=new byte[encoded.remaining()];encoded.get(secret);}
                else if(sameRoute)secret=readCurrent(a,old.toString(),role);
                if(secret==null||secret.length==0)throw new java.security.GeneralSecurityException("Credential unavailable");
                FluxSshCredentialStore.save(a,id(item),role,route(item),secret);
            }finally{if(secret!=null)Arrays.fill(secret,(byte)0);if(encoded!=null&&encoded.hasArray())Arrays.fill(encoded.array(),(byte)0);}
        }
    }
    static boolean stageEditor(TermuxActivity a,JSONObject old,JSONObject item,PasswordField target,PasswordField jump)throws Exception{
        boolean same=route(old).equals(route(item));
        boolean rotate=!validId(id(old))||!same||target.changed(item)||jump.changed(item);
        item.put("credential_id",rotate?newId():id(old));
        if(!rotate)return false;
        try{target.copyOrSave(a,old,item,same);jump.copyOrSave(a,old,item,same);return true;}
        catch(Exception e){retire(a,item);throw e;}
    }
    static void prompt(TermuxActivity a,JSONObject p,String role,String title,String hint,String save,String cancel,String error,String success,Runnable done) {
        if(!validId(id(p))||!eligible(p,role)){done.run();return;}
        EditText input=new EditText(a);
        input.setSingleLine(true);
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        input.setSaveEnabled(false);
        input.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(4096)});
        if(android.os.Build.VERSION.SDK_INT>=26){input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);input.setImeOptions(input.getImeOptions()|android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);}
        input.setHint(hint);
        android.widget.LinearLayout form=new android.widget.LinearLayout(a);
        form.setOrientation(android.widget.LinearLayout.VERTICAL);
        FluxSftpUi.form(a,form);
        form.addView(FluxSftpUi.password(a,input));
        AlertDialog d=new AlertDialog.Builder(a,com.termux.R.style.FluxShell_Dialog).setTitle(title).setMessage(endpoint(p,role)).setView(FluxSftpUi.scroll(a,form)).setPositiveButton(save,null).setNegativeButton(cancel,null).create();
        d.setOnDismissListener(v->{input.getText().clear();done.run();});
        d.show();
        FluxSftpUi.style(a,d);
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            ByteBuffer encoded=null;byte[] secret=null;
            try{
                if(input.length()==0)throw new IllegalArgumentException();
                encoded=StandardCharsets.UTF_8.newEncoder().encode(CharBuffer.wrap(input.getText()));
                secret=new byte[encoded.remaining()];encoded.get(secret);
                FluxSshCredentialStore.save(a,id(p),role,route(p),secret);
                input.getText().clear();Toast.makeText(a,success,Toast.LENGTH_SHORT).show();d.dismiss();
            }catch(Exception e){input.setError(error);}
            finally{if(secret!=null)Arrays.fill(secret,(byte)0);if(encoded!=null&&encoded.hasArray())Arrays.fill(encoded.array(),(byte)0);}
        });
    }
}
