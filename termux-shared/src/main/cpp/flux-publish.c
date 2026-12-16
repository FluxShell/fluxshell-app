#define _GNU_SOURCE
#include <jni.h>
#include <errno.h>
#include <fcntl.h>
#include <unistd.h>
#include <string.h>
#include <sys/syscall.h>
JNIEXPORT jint JNICALL Java_com_termux_app_FluxSftpPublish_renameNoReplace(JNIEnv *e,jclass c,jbyteArray a,jbyteArray b){
    (void)c;
    if(!a||!b)return EINVAL;
    char x[4096],y[4096];
    jsize n=(*e)->GetArrayLength(e,a),m=(*e)->GetArrayLength(e,b);
    if(n<1||m<1||n>=4096||m>=4096)return ENAMETOOLONG;
    (*e)->GetByteArrayRegion(e,a,0,n,(jbyte*)x);
    (*e)->GetByteArrayRegion(e,b,0,m,(jbyte*)y);
    if((*e)->ExceptionCheck(e)||memchr(x,0,n)||memchr(y,0,m))return EINVAL;
    x[n]=0;y[m]=0;
#ifdef SYS_renameat2
    return syscall(SYS_renameat2,AT_FDCWD,x,AT_FDCWD,y,1U)==0?0:errno;
#else
    return ENOSYS;
#endif
}
