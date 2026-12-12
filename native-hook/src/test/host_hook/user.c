#include <stdio.h>
#include <fcntl.h>
#include <sys/stat.h>
#include <unistd.h>
int user_open(const char* p){ int fd=open(p,O_RDONLY); return fd; }
int user_stat(const char* p){ struct stat st; return stat(p,&st); }
int user_access(const char* p){ return access(p,F_OK); }
