package com.termux.app;
import android.content.Context;
import java.io.File;
final class FluxCodexHistoryAccess {
 static FluxCodexHistoryStore open(Context context,boolean create)throws Exception{
  if(!FluxCodexHistoryKey.supported())throw new IllegalStateException("Encrypted history unavailable");
  return new FluxCodexHistoryStore(new File(context.getNoBackupFilesDir(),"flux-ai-history-v1"),FluxCodexHistoryKey.get(create));
 }
}
