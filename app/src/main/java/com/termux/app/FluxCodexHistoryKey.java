package com.termux.app;
import android.os.Build;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import java.security.*;
import javax.crypto.*;
final class FluxCodexHistoryKey {
 private static final String ALIAS="flux_ai_history_aes_v1";
 static boolean supported(){return Build.VERSION.SDK_INT>=23;}
 static synchronized SecretKey get(boolean create)throws Exception{
  if(!supported())throw new GeneralSecurityException("History encryption unavailable");
  KeyStore store=KeyStore.getInstance("AndroidKeyStore");store.load(null);
  Key existing=store.getKey(ALIAS,null);
  if(existing!=null){
   if(!(existing instanceof SecretKey))throw new GeneralSecurityException("Invalid history key");
   return (SecretKey)existing;
  }
  if(!create)throw new GeneralSecurityException("History key unavailable");
  KeyGenerator generator=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
  generator.init(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).setRandomizedEncryptionRequired(true).build());
  return generator.generateKey();
 }
}
