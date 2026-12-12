// Host testi: sinyal isleyicisi cokme blogunu yazar ve sureci (varsayilan davranisla) oldurmeye devam eder.
#include <signal.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/wait.h>
#include <unistd.h>

#include <fstream>
#include <sstream>
#include <string>

#include "crash_handler.h"

static std::string Slurp(const char* p) {
    std::ifstream f(p);
    std::stringstream s;
    s << f.rdbuf();
    return s.str();
}

static int Run(const char* path, int mode) {
    pid_t pid = fork();
    if (pid == 0) {
        vspace::InstallCrashHandler(path, "com.clonex.app:v0");
        if (mode == 0) { *reinterpret_cast<volatile int*>(0) = 1; }
        else if (mode == 1) { abort(); }
        _exit(0);
    }
    int st = 0;
    waitpid(pid, &st, 0);
    return st;
}

#define CHECK(c) do { if (!(c)) { fprintf(stderr, "BASARISIZ: %s (satir %d)\n", #c, __LINE__); return 1; } } while (0)

int main() {
    const char* path = "/tmp/vspace_crash_test.log";
    unlink(path);
    int st = Run(path, 0);
    CHECK(WIFSIGNALED(st) && WTERMSIG(st) == SIGSEGV);   // devredilen varsayilan davranis: surec yine olur
    std::string t = Slurp(path);
    CHECK(t.find("=== CLONEX_CRASH") != std::string::npos);
    CHECK(t.find("proc=com.clonex.app:v0 ") != std::string::npos);
    CHECK(t.find("kind=NATIVE") != std::string::npos);
    CHECK(t.find("SIGSEGV") != std::string::npos);
    CHECK(t.find("geri izleme") != std::string::npos);
    unlink(path);
    st = Run(path, 1);
    CHECK(WIFSIGNALED(st) && WTERMSIG(st) == SIGABRT);
    t = Slurp(path);
    CHECK(t.find("SIGABRT") != std::string::npos);
    st = Run("/tmp/vspace_crash_none.log", 2);
    CHECK(WIFEXITED(st) && WEXITSTATUS(st) == 0);
    puts("crash_handler testleri: OK");
    return 0;
}
