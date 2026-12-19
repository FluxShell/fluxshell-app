package com.termux.app;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;
@RunWith(RobolectricTestRunner.class)
@Config(manifest=Config.NONE,sdk=28,application=android.app.Application.class)
public class FluxUpdaterManifestTest {
 private JSONObject manifest(long code)throws Exception{return new JSONObject().put("schema",1).put("packageName","com.fluxshell").put("channel","alpha").put("versionCode",code).put("versionName","0.1.0-alpha.4.3.1").put("size",41943040L).put("sha256",String.format("%064d",0)).put("notes","Test release");}
 private JSONObject legacy(long code)throws Exception{JSONObject j=manifest(code);j.remove("schema");j.remove("packageName");return j;}
 @Test public void oldLegacyManifest()throws Exception{assertNull(FluxUpdater.parseManifest(legacy(8),12));}
 @Test public void equalLegacyManifest()throws Exception{assertNull(FluxUpdater.parseManifest(legacy(12),12));}
 @Test public void latestInstalled()throws Exception{assertNull(FluxUpdater.parseManifest(manifest(13),13));}
 @Test public void validNewUpdate()throws Exception{FluxUpdater.Update u=FluxUpdater.parseManifest(manifest(13),12);assertNotNull(u);assertEquals(13L,u.code);assertEquals("0.1.0-alpha.4.3.1",u.version);}
 @Test public void legacyCannotAuthorizeUpdate(){assertThrows(java.io.IOException.class,()->FluxUpdater.parseManifest(legacy(14),13));}
 @Test public void invalidChecksum(){assertThrows(java.io.IOException.class,()->FluxUpdater.parseManifest(manifest(14).put("sha256","invalid"),13));}
 @Test public void wrongPackage(){assertThrows(java.io.IOException.class,()->FluxUpdater.parseManifest(manifest(14).put("packageName","invalid.package"),13));}
 @Test public void wrongSchema(){assertThrows(java.io.IOException.class,()->FluxUpdater.parseManifest(manifest(14).put("schema",2),13));}
 @Test public void oversizedApk(){assertThrows(java.io.IOException.class,()->FluxUpdater.parseManifest(manifest(14).put("size",134217729L),13));}
 @Test public void wrongChannel(){assertThrows(java.io.IOException.class,()->FluxUpdater.parseManifest(manifest(14).put("channel","unknown"),13));}
 @Test public void partialLegacyManifest()throws Exception{JSONObject j=manifest(8);j.remove("packageName");assertThrows(org.json.JSONException.class,()->FluxUpdater.parseManifest(j,13));}
 @Test public void invalidVersion(){assertThrows(java.io.IOException.class,()->FluxUpdater.parseManifest(manifest(14).put("versionName","invalid"),13));}
}
