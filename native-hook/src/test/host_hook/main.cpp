#include <dlfcn.h>
#include <cstdio>
#include <cstring>
#include <unistd.h>
#include <fcntl.h>
#include <sys/syscall.h>
#include "io_hooks.h"
int main(int argc,char**argv){
  system("mkdir -p /tmp/vspace_host_test/virt && echo hi > /tmp/vspace_host_test/virt/f.txt");
  vspace::IoAddRule("/data/data/x","/tmp/vspace_host_test/virt");
  vspace::IoSeal();
  void* h=dlopen("/tmp/vspace_host_test/libuser.so",RTLD_NOW);
  auto uo=(int(*)(const char*))dlsym(h,"user_open");
  auto us=(int(*)(const char*))dlsym(h,"user_stat");
  auto ua=(int(*)(const char*))dlsym(h,"user_access");
  printf("before: open=%d stat=%d\n", uo("/data/data/x/f.txt"), us("/data/data/x/f.txt"));
  int n=vspace::IoEnable();
  int fd=uo("/data/data/x/f.txt"); char b[8]={0}; if(fd>=0) read(fd,b,2);
  printf("patched=%d open=%d (%s) stat=%d access=%d\n", n, fd, b, us("/data/data/x/f.txt"), ua("/data/data/x/f.txt"));
  vspace::IoSetProcessName("com.instagram.android");
  int cf=vspace::IoOpenCmdlineForTest("/proc/self/cmdline"); char cb[64]={0}; ssize_t cn= cf>=0? read(cf,cb,63):-1;
  int cf2=uo("/proc/self/cmdline"); char cb2[64]={0}; ssize_t cn2= cf2>=0? read(cf2,cb2,63):-1;
  printf("cmdline=%s (%zd) via-hook=%s (%zd)\n", cb, cn, cb2, cn2);
  if (cn!=22 || strcmp(cb,"com.instagram.android")!=0 || cn2!=22 || strcmp(cb2,"com.instagram.android")!=0) return 2;
  char pp[64]; snprintf(pp,sizeof pp,"/proc/%d/cmdline",(int)getpid());
  int cf3=uo(pp); char cb3[64]={0}; ssize_t cn3= cf3>=0? read(cf3,cb3,63):-1;
  printf("pid-cmdline=%s (%zd)\n", cb3, cn3);
  if (cn3!=22 || strcmp(cb3,"com.instagram.android")!=0) return 4;
  {
    // Ham sistem cagrisiyla (kancalari atlayarak) okunan GERCEK cmdline de yeni adi gostermeli.
    char nm[16]={0}; size_t room=0; for(int i=0;i<argc;++i) room+=strlen(argv[i])+1;
    size_t L = room>12?10:(room>3?room-2:0);
    if(L){ for(size_t i=0;i<L;++i) nm[i]=(char)('a'+i%20);
      char prev[64]={0};
      int w=vspace::IoOverwriteArgvForTest(nm,prev,sizeof prev);
      int rf=(int)syscall(SYS_openat,AT_FDCWD,"/proc/self/cmdline",O_RDONLY,0); char rb[64]={0}; ssize_t rn=rf>=0?syscall(SYS_read,rf,rb,63):-1;
      printf("argv-overwrite w=%d prev=%s raw=%s (%zd)\n",w,prev,rb,rn);
      if(w!=(int)L+1 || strcmp(rb,nm)!=0) return 5;
    } else printf("argv-overwrite atlandi (test argv kisa)\n");
  }
  vspace::IoSetProcessName("");
  if (vspace::IoOpenCmdlineForTest("/proc/self/cmdline")!=-1) return 3;
  long long s[3]; vspace::IoStats(s); printf("redirects=%lld\n", s[0]);
  return (fd>=0 && us("/data/data/x/f.txt")==0)?0:1;
}
