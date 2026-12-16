#ifndef _GNU_SOURCE
#define _GNU_SOURCE
#endif
#include <sys/stat.h>
#include <fcntl.h>
#include <unistd.h>
#include <dirent.h>
#include <errno.h>
#include <stdlib.h>
#include <string.h>
static int same(int fd,const char *name,const struct stat *s){struct stat t;if(fstatat(fd,name,&t,AT_SYMLINK_NOFOLLOW))return errno;return t.st_dev==s->st_dev&&t.st_ino==s->st_ino?0:EBUSY;}
static int visit(int fd,const char *name,int keep,int depth,dev_t dev){struct stat s,t;if(depth>128)return ELOOP;if(fstatat(fd,name,&s,AT_SYMLINK_NOFOLLOW))return errno;if(s.st_dev!=dev)return EXDEV;if(!S_ISDIR(s.st_mode)){if(depth==0)return ENOTDIR;return unlinkat(fd,name,0)?errno:0;}int child=openat(fd,name,O_RDONLY|O_DIRECTORY|O_NOFOLLOW|O_CLOEXEC);if(child<0)return errno;int e=0;if(fstat(child,&t))e=errno;else if(s.st_ino!=t.st_ino||s.st_dev!=t.st_dev)e=EBUSY;if(!e)e=same(fd,name,&s);if(e){close(child);return e;}DIR *d=fdopendir(child);if(!d){e=errno;close(child);return e;}struct dirent *entry;while(!e){errno=0;entry=readdir(d);if(!entry){e=errno;break;}if(!strcmp(entry->d_name,".")||!strcmp(entry->d_name,".."))continue;e=same(fd,name,&s);if(e)break;e=visit(child,entry->d_name,0,depth+1,dev);}if(!e){rewinddir(d);while(1){errno=0;entry=readdir(d);if(!entry){e=errno;break;}if(strcmp(entry->d_name,".")&&strcmp(entry->d_name,"..")){e=EBUSY;break;}}}if(closedir(d)&&!e)e=errno;if(!e)e=same(fd,name,&s);if(!e&&!keep&&unlinkat(fd,name,AT_REMOVEDIR))e=errno;return e;}
static int run(const char *path,int keep){if(!path||path[0]!=47)return EINVAL;char *p=strdup(path);if(!p)return ENOMEM;char *name=strrchr(p,47);*name++=0;if(!*name||!strcmp(name,".")||!strcmp(name,"..")){free(p);return EINVAL;}int fd=open("/",O_PATH|O_DIRECTORY|O_CLOEXEC);if(fd<0){int e=errno;free(p);return e;}int e=0;char *save=NULL;for(char *n=strtok_r(p,"/",&save);n;n=strtok_r(NULL,"/",&save)){if(!strcmp(n,".")||!strcmp(n,"..")){e=EINVAL;break;}int next=openat(fd,n,O_PATH|O_DIRECTORY|O_NOFOLLOW|O_CLOEXEC);if(next<0){e=errno;break;}close(fd);fd=next;}struct stat s;if(!e){if(fstat(fd,&s))e=errno;else e=visit(fd,name,keep,0,s.st_dev);}close(fd);free(p);return e;}
#ifdef FLUX_DELETE_TEST
int main(int argc,char **argv){return argc==3?run(argv[1],atoi(argv[2])):EINVAL;}
#else
#include <jni.h>
JNIEXPORT jint JNICALL Java_com_termux_shared_file_FluxNativeDelete_removeNative(JNIEnv *env,jclass cls,jbyteArray data,jboolean keep){(void)cls;if(!data)return EINVAL;jsize n=(*env)->GetArrayLength(env,data);if(n<=0||n>65536)return EINVAL;char *p=malloc((size_t)n+1);if(!p)return ENOMEM;(*env)->GetByteArrayRegion(env,data,0,n,(jbyte*)p);if((*env)->ExceptionCheck(env)){free(p);return EINVAL;}p[n]=0;int e=memchr(p,0,n)?EINVAL:run(p,keep);free(p);return e;}
#endif
