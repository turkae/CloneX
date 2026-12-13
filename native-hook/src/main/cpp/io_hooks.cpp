// libc dosya sistemi fonksiyonlarinin PLT hook'lari: yollari sanal alana yonlendirir.
#include "io_hooks.h"

#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <limits.h>
#include <stdarg.h>
#include <stdio.h>
#include <string.h>
#include <stdlib.h>
#include <sys/types.h>
#include <unistd.h>

#include <stdint.h>
#include <sys/syscall.h>
#include <sys/stat.h>

#include <atomic>
#include <mutex>
#include <vector>

#include "elf_hook.h"
#include "log.h"
#include "path_rules.h"

#ifndef O_TMPFILE
#define O_TMPFILE (020000000 | O_DIRECTORY)
#endif

namespace vspace {
namespace {

RuleSet g_rules;
std::atomic<bool> g_enabled{false};
std::atomic<long long> g_redirects{0};
std::atomic<long long> g_slots{0};
std::vector<HookEntry> g_entries;
std::mutex g_rehook_mutex;
thread_local bool t_in_rehook = false;
std::atomic<bool> g_rehook_pending{false};

struct Redirected {
    char buf[PATH_MAX];
    // errno, yonlendirme mantigi tarafindan degistirilmez: cagri oncesi deger korunur (surucu/runtime errno'ya bakar).
    const char* Get(const char* in) {
        const int saved = errno;
        const char* out = in;
        if (g_enabled.load(std::memory_order_relaxed) && in && in[0] == '/' &&
            g_rules.Redirect(in, buf, sizeof buf)) {
            g_redirects.fetch_add(1, std::memory_order_relaxed);
            out = buf;
        }
        errno = saved;
        return out;
    }
};

// ---- Surec adi: /proc/self/cmdline ----
// Meta/Instagram gibi uygulamalar "ana surec miyim" kararini /proc/self/cmdline'dan da verir; klon :vN adini gormemeli.
char g_cmdline[256];
std::atomic<bool> g_has_cmdline{false};

#ifndef SYS_memfd_create
#if defined(__aarch64__)
#define SYS_memfd_create 279
#elif defined(__arm__)
#define SYS_memfd_create 385
#elif defined(__x86_64__)
#define SYS_memfd_create 319
#elif defined(__i386__)
#define SYS_memfd_create 356
#endif
#endif

bool IsOwnCmdlinePath(const char* p) {
    if (!p || p[0] != '/' || strncmp(p, "/proc/", 6) != 0) return false;
    if (strcmp(p, "/proc/self/cmdline") == 0) return true;
    char mine[64];
    snprintf(mine, sizeof mine, "/proc/%d/cmdline", static_cast<int>(getpid()));
    return strcmp(p, mine) == 0;
}

// Eslesirse icinde sanal cmdline olan (okunabilir, basa sarilmis) bir memfd dondurur; yoksa -1.
int OpenVirtualCmdline(const char* p) {
    if (!g_has_cmdline.load(std::memory_order_relaxed) || !IsOwnCmdlinePath(p)) return -1;
    const int e = errno;
    int fd = static_cast<int>(syscall(SYS_memfd_create, "cmdline", 1u /*MFD_CLOEXEC*/));
    if (fd >= 0) {
        const size_t n = strlen(g_cmdline) + 1;   // sondaki NUL dahil (gercek cmdline gibi)
        if (write(fd, g_cmdline, n) != static_cast<ssize_t>(n)) { close(fd); fd = -1; }
        else lseek(fd, 0, SEEK_SET);
    }
    errno = e;
    return fd;
}

// ---- Kod dosyasi (dex/jar/apk/odex...) salt-okunur korumasi ----
// Yazmak icin acilan kod dosyalari izlenir; kapanista / yeniden adlandirmada chmod 0444. Okumak icin acilan
// (ART dex yukleyici) kod dosyalari acilistan once 0444 yapilir.
struct TrackedFd { int fd; char path[512]; };
constexpr int kMaxTracked = 64;
TrackedFd g_tracked[kMaxTracked];
std::atomic<int> g_tracked_count{0};
std::mutex g_tracked_mutex;

inline bool IsWriteOpen(int flags) { return (flags & (O_WRONLY | O_RDWR | O_CREAT | O_TRUNC | O_APPEND)) != 0; }

void GuardBeforeOpen(const char* path, int flags) {
    if (!IsGuestCodeFile(path) || IsWriteOpen(flags)) return;
    const int e = errno;
    chmod(path, 0444);
    errno = e;
}

int GuardAfterOpen(const char* path, int flags, int fd) {
    if (fd < 0 || !IsWriteOpen(flags) || !IsGuestCodeFile(path) || strlen(path) >= sizeof(TrackedFd::path)) return fd;
    const int e = errno;
    {
        std::lock_guard<std::mutex> lock(g_tracked_mutex);
        for (auto& t : g_tracked) {
            if (t.fd == -1 || t.path[0] == 0) { t.fd = fd; strncpy(t.path, path, sizeof t.path - 1); t.path[sizeof t.path - 1] = 0; g_tracked_count++; break; }
        }
    }
    errno = e;
    return fd;
}

// fd izlenen bir kod dosyasiysa yolunu alir (ve izlemeyi birakir).
bool TakeTracked(int fd, char* out, size_t cap) {
    if (g_tracked_count.load(std::memory_order_relaxed) == 0) return false;
    std::lock_guard<std::mutex> lock(g_tracked_mutex);
    for (auto& t : g_tracked) {
        if (t.path[0] != 0 && t.fd == fd) {
            strncpy(out, t.path, cap - 1); out[cap - 1] = 0;
            t.path[0] = 0; t.fd = -1; g_tracked_count--;
            return true;
        }
    }
    return false;
}

void GuardAfterClose(const char* path) {
    const int e = errno;
    chmod(path, 0444);
    errno = e;
}

void GuardAfterRename(int rc, const char* dest) {
    if (rc != 0 || !IsGuestCodeFile(dest)) return;
    GuardAfterClose(dest);
}

template <typename T>
T Resolve(const char* name) {
    return reinterpret_cast<T>(dlsym(RTLD_DEFAULT, name));
}

// dlopen'dan sonra yeni modulleri kancala. Guvenlik:
//  - try_lock: baska bir thread zaten kancalama yapiyorsa (ve linker kilidini bekliyorsa) kilitlenme yerine atla;
//  - errno/dlerror durumu korunur (dlopen basari yolunu bozmasin);
//  - yeniden giris engellenir.
void Rehook() {
    if (t_in_rehook || !g_enabled.load(std::memory_order_relaxed)) return;
    const int saved_errno = errno;
    t_in_rehook = true;
    if (g_rehook_mutex.try_lock()) {
        g_slots += HookAllModules(g_entries);
        g_rehook_mutex.unlock();
    } else {
        g_rehook_pending.store(true);
    }
    t_in_rehook = false;
    errno = saved_errno;
}

// ---- orijinal fonksiyon isaretcileri ----
using open_t = int (*)(const char*, int, ...);
using openat_t = int (*)(int, const char*, int, ...);
using open2_t = int (*)(const char*, int);
using openat2_t = int (*)(int, const char*, int);
using openat_raw_t = int (*)(int, const char*, int, int);
using stat_t = int (*)(const char*, void*);
using fstatat_t = int (*)(int, const char*, void*, int);
using access_t = int (*)(const char*, int);
using faccessat_t = int (*)(int, const char*, int, int);
using mkdir_t = int (*)(const char*, mode_t);
using mkdirat_t = int (*)(int, const char*, mode_t);
using path_t = int (*)(const char*);
using unlinkat_t = int (*)(int, const char*, int);
using rename_t = int (*)(const char*, const char*);
using renameat_t = int (*)(int, const char*, int, const char*);
using renameat2_t = int (*)(int, const char*, int, const char*, unsigned);
using opendir_t = void* (*)(const char*);
using readlink_t = ssize_t (*)(const char*, char*, size_t);
using readlinkat_t = ssize_t (*)(int, const char*, char*, size_t);
using chmod_t = int (*)(const char*, mode_t);
using fchmodat_t = int (*)(int, const char*, mode_t, int);
using truncate_t = int (*)(const char*, off_t);
using statfs_t = int (*)(const char*, void*);
using fopen_t = void* (*)(const char*, const char*);
using symlink_t = int (*)(const char*, const char*);
using utimensat_t = int (*)(int, const char*, const void*, int);
using realpath_t = char* (*)(const char*, char*);
using close_t = int (*)(int);
using fdsan_close_t = int (*)(int, uint64_t);
using dlopen_t = void* (*)(const char*, int);
using dlopen_ext_t = void* (*)(const char*, int, const void*);

open_t o_open, o_open64;
openat_t o_openat, o_openat64;
open2_t o_open_2;
openat2_t o_openat_2;
openat_raw_t o___openat;
stat_t o_stat, o_stat64, o_lstat, o_lstat64, o_statfs, o_statfs64, o_statvfs, o_statvfs64;
fstatat_t o_fstatat, o_fstatat64;
access_t o_access;
faccessat_t o_faccessat;
mkdir_t o_mkdir;
mkdirat_t o_mkdirat;
path_t o_rmdir, o_unlink, o_remove, o_chdir;
unlinkat_t o_unlinkat;
rename_t o_rename;
renameat_t o_renameat;
renameat2_t o_renameat2;
opendir_t o_opendir;
readlink_t o_readlink;
readlinkat_t o_readlinkat;
chmod_t o_chmod;
fchmodat_t o_fchmodat;
truncate_t o_truncate, o_truncate64;
fopen_t o_fopen, o_fopen64;
symlink_t o_symlink, o_link;
utimensat_t o_utimensat;
realpath_t o_realpath;
close_t o_close;
fdsan_close_t o_fdsan_close;
dlopen_t o_dlopen;
dlopen_ext_t o_android_dlopen_ext;

#define MODE_ARG(flags, mode)                          \
    mode_t mode = 0;                                   \
    if ((flags) & (O_CREAT | O_TMPFILE)) {             \
        va_list ap;                                    \
        va_start(ap, flags);                           \
        mode = static_cast<mode_t>(va_arg(ap, int));   \
        va_end(ap);                                    \
    }

int h_open(const char* p, int flags, ...) { MODE_ARG(flags, mode) { int cf = OpenVirtualCmdline(p); if (cf >= 0) return cf; } Redirected r; const char* q = r.Get(p); GuardBeforeOpen(q, flags); return GuardAfterOpen(q, flags, o_open(q, flags, mode)); }
int h_open64(const char* p, int flags, ...) { MODE_ARG(flags, mode) { int cf = OpenVirtualCmdline(p); if (cf >= 0) return cf; } Redirected r; const char* q = r.Get(p); GuardBeforeOpen(q, flags); return GuardAfterOpen(q, flags, o_open64(q, flags, mode)); }
int h_openat(int fd, const char* p, int flags, ...) { MODE_ARG(flags, mode) { int cf = OpenVirtualCmdline(p); if (cf >= 0) return cf; } Redirected r; const char* q = r.Get(p); GuardBeforeOpen(q, flags); return GuardAfterOpen(q, flags, o_openat(fd, q, flags, mode)); }
int h_openat64(int fd, const char* p, int flags, ...) { MODE_ARG(flags, mode) { int cf = OpenVirtualCmdline(p); if (cf >= 0) return cf; } Redirected r; const char* q = r.Get(p); GuardBeforeOpen(q, flags); return GuardAfterOpen(q, flags, o_openat64(fd, q, flags, mode)); }
int h_open_2(const char* p, int flags) { { int cf = OpenVirtualCmdline(p); if (cf >= 0) return cf; } Redirected r; const char* q = r.Get(p); GuardBeforeOpen(q, flags); return GuardAfterOpen(q, flags, o_open_2(q, flags)); }
int h_openat_2(int fd, const char* p, int flags) { { int cf = OpenVirtualCmdline(p); if (cf >= 0) return cf; } Redirected r; const char* q = r.Get(p); GuardBeforeOpen(q, flags); return GuardAfterOpen(q, flags, o_openat_2(fd, q, flags)); }
int h___openat(int fd, const char* p, int flags, int mode) { { int cf = OpenVirtualCmdline(p); if (cf >= 0) return cf; } Redirected r; const char* q = r.Get(p); GuardBeforeOpen(q, flags); return GuardAfterOpen(q, flags, o___openat(fd, q, flags, mode)); }

// close / fdsan: yazilan kod dosyalari kapanista salt-okunur yapilir (Java FileOutputStream android_fdsan_close_with_tag kullanir).
int h_close(int fd) {
    char path[512];
    if (TakeTracked(fd, path, sizeof path)) { int rc = o_close(fd); GuardAfterClose(path); return rc; }
    return o_close(fd);
}
int h_android_fdsan_close_with_tag(int fd, uint64_t tag) {
    char path[512];
    if (TakeTracked(fd, path, sizeof path)) { int rc = o_fdsan_close(fd, tag); GuardAfterClose(path); return rc; }
    return o_fdsan_close(fd, tag);
}

int h_stat(const char* p, void* s) { Redirected r; return o_stat(r.Get(p), s); }
int h_stat64(const char* p, void* s) { Redirected r; return o_stat64(r.Get(p), s); }
int h_lstat(const char* p, void* s) { Redirected r; return o_lstat(r.Get(p), s); }
int h_lstat64(const char* p, void* s) { Redirected r; return o_lstat64(r.Get(p), s); }
int h_statfs(const char* p, void* s) { Redirected r; return o_statfs(r.Get(p), s); }
int h_statfs64(const char* p, void* s) { Redirected r; return o_statfs64(r.Get(p), s); }
int h_statvfs(const char* p, void* s) { Redirected r; return o_statvfs(r.Get(p), s); }
int h_statvfs64(const char* p, void* s) { Redirected r; return o_statvfs64(r.Get(p), s); }
int h_fstatat(int fd, const char* p, void* s, int f) { Redirected r; return o_fstatat(fd, r.Get(p), s, f); }
int h_fstatat64(int fd, const char* p, void* s, int f) { Redirected r; return o_fstatat64(fd, r.Get(p), s, f); }

int h_access(const char* p, int m) { Redirected r; return o_access(r.Get(p), m); }
int h_faccessat(int fd, const char* p, int m, int f) { Redirected r; return o_faccessat(fd, r.Get(p), m, f); }
int h_mkdir(const char* p, mode_t m) { Redirected r; return o_mkdir(r.Get(p), m); }
int h_mkdirat(int fd, const char* p, mode_t m) { Redirected r; return o_mkdirat(fd, r.Get(p), m); }
int h_rmdir(const char* p) { Redirected r; return o_rmdir(r.Get(p)); }
int h_unlink(const char* p) { Redirected r; return o_unlink(r.Get(p)); }
int h_remove(const char* p) { Redirected r; return o_remove(r.Get(p)); }
int h_chdir(const char* p) { Redirected r; return o_chdir(r.Get(p)); }
int h_unlinkat(int fd, const char* p, int f) { Redirected r; return o_unlinkat(fd, r.Get(p), f); }

int h_rename(const char* a, const char* b) { Redirected r1, r2; const char* d = r2.Get(b); int rc = o_rename(r1.Get(a), d); GuardAfterRename(rc, d); return rc; }
int h_renameat(int fa, const char* a, int fb, const char* b) { Redirected r1, r2; const char* d = r2.Get(b); int rc = o_renameat(fa, r1.Get(a), fb, d); GuardAfterRename(rc, d); return rc; }
int h_renameat2(int fa, const char* a, int fb, const char* b, unsigned fl) { Redirected r1, r2; const char* d = r2.Get(b); int rc = o_renameat2(fa, r1.Get(a), fb, d, fl); GuardAfterRename(rc, d); return rc; }
int h_symlink(const char* a, const char* b) { Redirected r1, r2; return o_symlink(r1.Get(a), r2.Get(b)); }
int h_link(const char* a, const char* b) { Redirected r1, r2; return o_link(r1.Get(a), r2.Get(b)); }

void* h_opendir(const char* p) { Redirected r; return o_opendir(r.Get(p)); }
int h_chmod(const char* p, mode_t m) { Redirected r; return o_chmod(r.Get(p), m); }
int h_fchmodat(int fd, const char* p, mode_t m, int f) { Redirected r; return o_fchmodat(fd, r.Get(p), m, f); }
int h_truncate(const char* p, off_t l) { Redirected r; return o_truncate(r.Get(p), l); }
int h_truncate64(const char* p, off_t l) { Redirected r; return o_truncate64(r.Get(p), l); }
void* h_fopen(const char* p, const char* m) { { int cf = OpenVirtualCmdline(p); if (cf >= 0) { FILE* f = fdopen(cf, "r"); if (f) return f; close(cf); } } Redirected r; return o_fopen(r.Get(p), m); }
void* h_fopen64(const char* p, const char* m) { { int cf = OpenVirtualCmdline(p); if (cf >= 0) { FILE* f = fdopen(cf, "r"); if (f) return f; close(cf); } } Redirected r; return o_fopen64(r.Get(p), m); }
int h_utimensat(int fd, const char* p, const void* t, int f) { Redirected r; return o_utimensat(fd, r.Get(p), t, f); }

// readlink: sonuc sanal yol ise gercek yola geri cevrilir (uygulama kendi yolunu gorur).
static ssize_t FixLink(ssize_t n, char* buf, size_t size) {
    if (n <= 0 || !g_enabled.load()) return n;
    char tmp[PATH_MAX];
    char out[PATH_MAX];
    size_t len = static_cast<size_t>(n) < sizeof(tmp) - 1 ? static_cast<size_t>(n) : sizeof(tmp) - 1;
    memcpy(tmp, buf, len);
    tmp[len] = '\0';
    if (g_rules.Reverse(tmp, out, sizeof out)) {
        size_t ol = strlen(out);
        if (ol <= size) {
            memcpy(buf, out, ol);
            return static_cast<ssize_t>(ol);
        }
    }
    return n;
}
ssize_t h_readlink(const char* p, char* buf, size_t sz) { Redirected r; return FixLink(o_readlink(r.Get(p), buf, sz), buf, sz); }
ssize_t h_readlinkat(int fd, const char* p, char* buf, size_t sz) { Redirected r; return FixLink(o_readlinkat(fd, r.Get(p), buf, sz), buf, sz); }
char* h_realpath(const char* p, char* resolved) { Redirected r; return o_realpath(r.Get(p), resolved); }

// Native kodun dlopen("libX.so") (yol'suz) cagrisi klon linker namespace'inde bulunamazsa
// CLONEX_LIBDIR/libX.so ile yeniden denenir (ornegin WhatsApp "libs.so").
bool LibDirCandidate(const char* f, char* out, size_t cap) {
    if (!f || !*f || strchr(f, '/')) return false;
    const char* dir = getenv("CLONEX_LIBDIR");
    if (!dir || !*dir) return false;
    if (snprintf(out, cap, "%s/%s", dir, f) >= static_cast<int>(cap)) return false;
    return access(out, R_OK) == 0;
}

void* h_dlopen(const char* f, int flags) {
    Redirected r;
    void* h = o_dlopen(r.Get(f), flags);
    char cand[1024];
    if (!h && LibDirCandidate(f, cand, sizeof cand)) h = o_dlopen(cand, flags);
    if (h || g_rehook_pending.exchange(false)) Rehook();
    return h;
}
void* h_android_dlopen_ext(const char* f, int flags, const void* ext) {
    Redirected r;
    void* h = o_android_dlopen_ext(r.Get(f), flags, ext);
    char cand[1024];
    if (!h && LibDirCandidate(f, cand, sizeof cand)) {
        h = o_android_dlopen_ext(cand, flags, ext);
        if (!h) h = o_android_dlopen_ext(cand, flags, nullptr);
    }
    if (h || g_rehook_pending.exchange(false)) Rehook();
    return h;
}

template <typename F>
void Add(const char* name, F& orig, void* replacement) {
    orig = Resolve<F>(name);
    if (orig) g_entries.push_back({name, replacement});
}

}  // namespace

// Cekirdegin /proc/<pid>/cmdline'i okudugu argv blogunu (mm->arg_start..arg_end) yerinde yeniden yazar: ham sistem
// cagrisiyla (libc kancalarini atlayan) /proc/self/cmdline okuyan kutuphaneler de klonun surec adini gorur.
// Dondurur: yazilan bayt sayisi, basarisizsa -1. out_prev (varsa) onceki ilk argumani alir.
static int OverwriteArgv(const char* name, char* prev, size_t prev_cap) {
    if (!name || !*name) return -1;
    int fd = static_cast<int>(syscall(SYS_openat, AT_FDCWD, "/proc/self/stat", O_RDONLY | O_CLOEXEC, 0));
    if (fd < 0) return -1;
    char buf[1024];
    ssize_t n = read(fd, buf, sizeof buf - 1);
    close(fd);
    if (n <= 0) return -1;
    buf[n] = 0;
    // comm parantez icinde bosluk icerebilir: son ')' sonrasi alanlardan say. ')' sonrasi ilk alan 3. alan (state).
    char* p = strrchr(buf, ')');
    if (!p) return -1;
    ++p;
    unsigned long long f[2] = {0, 0};
    int field = 3;
    while (*p) {
        while (*p == ' ') ++p;
        if (!*p) break;
        if (field == 48 || field == 49) f[field - 48] = strtoull(p, nullptr, 10);
        while (*p && *p != ' ') ++p;
        ++field;
        if (field > 49) break;
    }
    const uintptr_t start = static_cast<uintptr_t>(f[0]), end = static_cast<uintptr_t>(f[1]);
    const size_t len = strlen(name) + 1;
    if (start == 0 || end <= start || end - start < len || end - start > (1u << 16)) return -1;
    char* a = reinterpret_cast<char*>(start);
    if (prev && prev_cap) { strncpy(prev, a, prev_cap - 1); prev[prev_cap - 1] = 0; }
    memset(a, 0, end - start);
    memcpy(a, name, len);
    return static_cast<int>(len);
}

void IoSetProcessName(const char* name) {
    if (!name || !*name) { g_has_cmdline = false; return; }
    OverwriteArgv(name, nullptr, 0);
    strncpy(g_cmdline, name, sizeof g_cmdline - 1);
    g_cmdline[sizeof g_cmdline - 1] = 0;
    g_has_cmdline = true;
}
int IoOverwriteArgvForTest(const char* name, char* prev, size_t cap) { return OverwriteArgv(name, prev, cap); }
int IoOpenCmdlineForTest(const char* path) { return OpenVirtualCmdline(path); }

void IoAddRule(const std::string& from, const std::string& to) { g_rules.Add(from, to); }
void IoSeal() { g_rules.Seal(); }
bool IoEnabled() { return g_enabled.load(); }

bool IoRedirectForTest(const char* path, char* out, size_t cap) { return g_rules.Redirect(path, out, cap); }

void IoStats(long long out[3]) {
    out[0] = g_redirects.load();
    out[1] = static_cast<long long>(g_entries.size());
    out[2] = g_slots.load();
}

int IoEnable() {
    std::lock_guard<std::mutex> lock(g_rehook_mutex);
    if (!g_rules.sealed()) return -1;
    if (g_enabled.exchange(true)) return 0;
    g_entries.clear();
#define H(name) Add(#name, o_##name, reinterpret_cast<void*>(&h_##name))
    H(open); H(open64); H(openat); H(openat64); H(open_2); H(openat_2); H(__openat);
    H(stat); H(stat64); H(lstat); H(lstat64); H(statfs); H(statfs64); H(statvfs); H(statvfs64);
    H(fstatat); H(fstatat64); H(access); H(faccessat);
    H(mkdir); H(mkdirat); H(rmdir); H(unlink); H(unlinkat); H(remove); H(chdir);
    H(rename); H(renameat); H(renameat2); H(symlink); H(link);
    H(opendir); H(readlink); H(readlinkat); H(realpath);
    H(chmod); H(fchmodat); H(truncate); H(truncate64); H(fopen); H(fopen64); H(utimensat);
    H(dlopen); H(android_dlopen_ext);
    H(close);
    Add("android_fdsan_close_with_tag", o_fdsan_close, reinterpret_cast<void*>(&h_android_fdsan_close_with_tag));
#undef H
    VLOGI("io hook: %zu sembol, %zu kural", g_entries.size(), g_rules.size());
    int n = HookAllModules(g_entries);
    g_slots += n;
    return n;
}

}  // namespace vspace
