package com.termux.app;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import android.system.Os;
import android.system.OsConstants;
import android.system.ErrnoException;
final class FluxSftpPublish {
    private static native int renameNoReplace(byte[] from,byte[] to);
    static void publish(File from,File to)throws Exception{
        try{System.loadLibrary("local-socket");}catch(LinkageError e){throw new IOException("Atomic publish unavailable",e);}
        int error=renameNoReplace(from.getAbsolutePath().getBytes(StandardCharsets.UTF_8),to.getAbsolutePath().getBytes(StandardCharsets.UTF_8));
        if(error==0)return;
        if(error==OsConstants.ENOSYS||error==OsConstants.EINVAL||error==OsConstants.EOPNOTSUPP){Os.link(from.getAbsolutePath(),to.getAbsolutePath());return;}
        throw new ErrnoException("renameat2",error);
    }
}
