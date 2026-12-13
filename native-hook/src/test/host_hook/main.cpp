#include <dlfcn.h>
#include <cstdio>
#include <cstring>
#include <unistd.h>
#include <fcntl.h>
#include "io_hooks.h"
int main(){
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
  vspace::IoSetProcessName("");
  if (vspace::IoOpenCmdlineForTest("/proc/self/cmdline")!=-1) return 3;
  long long s[3]; vspace::IoStats(s); printf("redirects=%lld\n", s[0]);
  return (fd>=0 && us("/data/data/x/f.txt")==0)?0:1;
}
