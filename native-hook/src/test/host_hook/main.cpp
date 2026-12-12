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
  long long s[3]; vspace::IoStats(s); printf("redirects=%lld\n", s[0]);
  return (fd>=0 && us("/data/data/x/f.txt")==0)?0:1;
}
