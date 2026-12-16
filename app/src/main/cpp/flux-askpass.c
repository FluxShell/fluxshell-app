#define _GNU_SOURCE
#include <sys/socket.h>
#include <sys/un.h>
#include <sys/time.h>
#include <arpa/inet.h>
#include <stddef.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include <errno.h>
#include <signal.h>

static void wipe(void *p,size_t n){volatile unsigned char *v=p;while(n--)*v++=0;}
static int transfer(int fd,void *buffer,size_t length,int sending){
    unsigned char *p=buffer;
    while(length){ssize_t n=sending?write(fd,p,length):read(fd,p,length);if(n<0&&errno==EINTR)continue;if(n<=0)return -1;p+=n;length-=(size_t)n;}
    return 0;
}
int main(int argc,char **argv){
    const char *name=getenv("FLUX_ASKPASS_SOCKET"),*hint=getenv("SSH_ASKPASS_PROMPT");
    const char *prefix="fluxshell-askpass-";
    if(argc!=2||!name||(hint&&*hint)||strncmp(name,prefix,strlen(prefix))!=0)return 1;
    const char *token=name+strlen(prefix);
    if(strlen(token)!=32||strspn(token,"0123456789abcdef")!=32)return 1;
    size_t prompt_length=strlen(argv[1]);if(!prompt_length||prompt_length>2048)return 1;
    int control=!strcmp(argv[1],"--flux-arm")||!strcmp(argv[1],"--flux-success")||!strcmp(argv[1],"--flux-close");
    signal(SIGPIPE,SIG_IGN);
    struct sockaddr_un address={0};address.sun_family=AF_UNIX;
    size_t size=strlen(name);if(size>=sizeof(address.sun_path)-1)return 1;
    memcpy(address.sun_path+1,name,size);
    int fd=socket(AF_UNIX,SOCK_STREAM,0);if(fd<0)return 1;
    struct timeval timeout={3,0};
    int result=1;unsigned char secret[1022]={0};uint32_t count=0;
    if(setsockopt(fd,SOL_SOCKET,SO_RCVTIMEO,&timeout,sizeof(timeout))<0||setsockopt(fd,SOL_SOCKET,SO_SNDTIMEO,&timeout,sizeof(timeout))<0)goto done;
    if(connect(fd,(struct sockaddr *)&address,(socklen_t)(offsetof(struct sockaddr_un,sun_path)+1+size))<0)goto done;
    struct ucred credentials;socklen_t credentials_size=sizeof(credentials);
    if(getsockopt(fd,SOL_SOCKET,SO_PEERCRED,&credentials,&credentials_size)<0||credentials.uid!=getuid())goto done;
    count=htonl((uint32_t)prompt_length);
    if(transfer(fd,&count,sizeof(count),1)||transfer(fd,argv[1],prompt_length,1)||transfer(fd,&count,sizeof(count),0))goto done;
    count=ntohl(count);if(!count||count>sizeof(secret))goto done;
    if(transfer(fd,secret,count,0))goto done;
    for(uint32_t i=0;i<count;i++)if(secret[i]==0||secret[i]==10||secret[i]==13)goto done;
    if(control){if(count!=1||secret[0]!=75)goto done;}
    else if(transfer(STDOUT_FILENO,secret,count,1))goto done;
    result=0;
done:
    wipe(secret,sizeof(secret));close(fd);return result;
}
