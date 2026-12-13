// Async-signal-safe cokme kaydedici: malloc/stdio kullanmadan sabit tamponlara yazar.
#include "crash_handler.h"

#include <fcntl.h>
#include <signal.h>
#include <string.h>
#include <sys/prctl.h>
#include <sys/syscall.h>
#include <time.h>
#include <unistd.h>
#include <unwind.h>

#include <errno.h>
#include <ucontext.h>

#include <atomic>
#include <cstdint>

#include "log.h"

namespace vspace {
namespace {

constexpr int kSignals[] = {SIGSEGV, SIGABRT, SIGBUS, SIGFPE, SIGILL, SIGSYS};
constexpr int kNumSignals = sizeof(kSignals) / sizeof(kSignals[0]);
constexpr int kMaxFrames = 40;
constexpr int kMaxReports = 8;

struct sigaction g_old[kNumSignals];
char g_path[512];
char g_proc[128];
std::atomic<bool> g_installed{false};
std::atomic<int> g_reports{0};
std::atomic<int> g_in_handler{0};

// ---- minik bicimlendirici (async-signal-safe) ----
struct Out {
    char buf[16384];
    size_t n = 0;
    void Str(const char* s) { while (s && *s && n + 1 < sizeof buf) buf[n++] = *s++; }
    void Ch(char c) { if (n + 1 < sizeof buf) buf[n++] = c; }
    void Dec(long long v) {
        if (v < 0) { Ch('-'); v = -v; }
        char t[24]; int k = 0;
        do { t[k++] = static_cast<char>('0' + v % 10); v /= 10; } while (v && k < 23);
        while (k) Ch(t[--k]);
    }
    void Hex(uint64_t v) {
        Str("0x");
        char t[20]; int k = 0;
        do { t[k++] = "0123456789abcdef"[v & 0xf]; v >>= 4; } while (v && k < 19);
        while (k) Ch(t[--k]);
    }
};

const char* SigName(int s) {
    switch (s) {
        case SIGSEGV: return "SIGSEGV";
        case SIGABRT: return "SIGABRT";
        case SIGBUS: return "SIGBUS";
        case SIGFPE: return "SIGFPE";
        case SIGILL: return "SIGILL";
        case SIGSYS: return "SIGSYS";
        default: return "SIG?";
    }
}

// Async-signal-safe "guvenli okuma": bellek erisilemezse SIGSEGV yerine EFAULT doner (pipe'a write ile).
int g_probe[2] = {-1, -1};
bool SafeRead(uintptr_t addr, void* dst, size_t n) {
    if (g_probe[0] < 0 || n == 0 || n > 4096) return false;
    ssize_t w = write(g_probe[1], reinterpret_cast<const void*>(addr), n);
    if (w != static_cast<ssize_t>(n)) {
        if (w > 0) { char junk[64]; ssize_t left = w; while (left > 0) { ssize_t r = read(g_probe[0], junk, left > 64 ? 64 : static_cast<size_t>(left)); if (r <= 0) break; left -= r; } }
        return false;
    }
    size_t got = 0;
    while (got < n) { ssize_t r = read(g_probe[0], static_cast<char*>(dst) + got, n - got); if (r <= 0) return false; got += static_cast<size_t>(r); }
    return true;
}

struct Trace {
    uintptr_t pc[kMaxFrames];
    int n = 0;
};

_Unwind_Reason_Code UnwindCb(struct _Unwind_Context* ctx, void* arg) {
    Trace* t = static_cast<Trace*>(arg);
    uintptr_t pc = _Unwind_GetIP(ctx);
    if (pc == 0) return _URC_END_OF_STACK;
    if (t->n < kMaxFrames) t->pc[t->n++] = pc;
    return t->n >= kMaxFrames ? _URC_END_OF_STACK : _URC_NO_REASON;
}

uint64_t ParseHex(const char*& p) {
    uint64_t v = 0;
    for (;; ++p) {
        char c = *p;
        int d;
        if (c >= '0' && c <= '9') d = c - '0';
        else if (c >= 'a' && c <= 'f') d = c - 'a' + 10;
        else break;
        v = (v << 4) | static_cast<uint64_t>(d);
    }
    return v;
}

// /proc/self/maps'i parca parca okuyup her kare icin modul + dosya ofseti yazar.
void ResolveFrames(Out& o, const Trace& t) {
    int fd = open("/proc/self/maps", O_RDONLY | O_CLOEXEC);
    bool found[kMaxFrames] = {false};
    char rd[2048];
    char line[640];
    size_t ll = 0;
    if (fd >= 0) {
        ssize_t r;
        while ((r = read(fd, rd, sizeof rd)) > 0) {
            for (ssize_t i = 0; i < r; ++i) {
                char c = rd[i];
                if (c != '\n') { if (ll + 1 < sizeof line) line[ll++] = c; continue; }
                line[ll] = 0; ll = 0;
                const char* p = line;
                uint64_t s = ParseHex(p);
                if (*p != '-') continue;
                ++p;
                uint64_t e = ParseHex(p);
                // "rwxp OFFSET dev inode   path"
                while (*p == ' ') ++p;
                while (*p && *p != ' ') ++p;   // perms
                while (*p == ' ') ++p;
                uint64_t off = ParseHex(p);
                while (*p == ' ') ++p;
                while (*p && *p != ' ') ++p;   // dev
                while (*p == ' ') ++p;
                while (*p && *p != ' ') ++p;   // inode
                while (*p == ' ') ++p;
                const char* path = *p ? p : "[anonim]";
                for (int k = 0; k < t.n; ++k) {
                    if (!found[k] && t.pc[k] >= s && t.pc[k] < e) {
                        found[k] = true;
                        o.Str("  #"); o.Dec(k); o.Str(" pc "); o.Hex(t.pc[k] - s + off); o.Ch(' '); o.Str(path); o.Ch('\n');
                    }
                }
            }
        }
        close(fd);
    }
    for (int k = 0; k < t.n; ++k)
        if (!found[k]) { o.Str("  #"); o.Dec(k); o.Str(" pc "); o.Hex(t.pc[k]); o.Str(" (modül bulunamadı)\n"); }
}

void Chain(int idx, int sig, siginfo_t* info, void* ctx) {
    const struct sigaction& old = g_old[idx];
    if (old.sa_flags & SA_SIGINFO) {
        if (old.sa_sigaction) { old.sa_sigaction(sig, info, ctx); return; }
    } else if (old.sa_handler != SIG_DFL && old.sa_handler != SIG_IGN) {
        old.sa_handler(sig);
        return;
    }
    // Varsayilana don; hata veren komut tekrar calisip sureci oldurur. SIGABRT icin yeniden gonder.
    struct sigaction dfl;
    memset(&dfl, 0, sizeof dfl);
    dfl.sa_handler = SIG_DFL;
    sigaction(sig, &dfl, nullptr);
    if (sig == SIGABRT) {
        sigset_t set;
        sigemptyset(&set);
        sigaddset(&set, SIGABRT);
        sigprocmask(SIG_UNBLOCK, &set, nullptr);
        syscall(SYS_tgkill, getpid(), static_cast<pid_t>(syscall(SYS_gettid)), SIGABRT);
    }
}

void Handler(int sig, siginfo_t* info, void* ctx) {
    int idx = 0;
    for (int i = 0; i < kNumSignals; ++i) if (kSignals[i] == sig) idx = i;
    const int saved_errno = errno;
    if (g_in_handler.fetch_add(1) == 0 && g_reports.load() < kMaxReports) {
        g_reports.fetch_add(1);
        static Out o;   // alternatif sinyal yiginini sisirmemek icin statik (g_in_handler tek giris saglar)
        o.n = 0;
        struct timespec ts;
        clock_gettime(CLOCK_REALTIME, &ts);
        char tname[32] = {0};
        prctl(PR_GET_NAME, tname, 0, 0, 0);
        o.Str("=== CLONEX_CRASH time="); o.Dec(static_cast<long long>(ts.tv_sec) * 1000 + ts.tv_nsec / 1000000);
        o.Str(" proc="); o.Str(g_proc);
        o.Str(" pid="); o.Dec(getpid());
        o.Str(" kind=NATIVE thread="); o.Str(tname);
        o.Str(" tid="); o.Dec(static_cast<long long>(syscall(SYS_gettid)));
        o.Str(" ===\n");
        o.Str("sinyal "); o.Dec(sig); o.Str(" ("); o.Str(SigName(sig)); o.Str(")");
        if (info) { o.Str(", kod "); o.Dec(info->si_code); o.Str(", hata adresi "); o.Hex(reinterpret_cast<uintptr_t>(info->si_addr)); }
        o.Ch('\n');
        Trace t;
#if defined(__aarch64__)
        if (ctx) {
            auto* uc = static_cast<ucontext_t*>(ctx);
            o.Str("pc="); o.Hex(uc->uc_mcontext.pc); o.Str(" lr="); o.Hex(uc->uc_mcontext.regs[30]);
            o.Str(" sp="); o.Hex(uc->uc_mcontext.sp); o.Ch('\n');
            t.pc[t.n++] = static_cast<uintptr_t>(uc->uc_mcontext.pc);
            t.pc[t.n++] = static_cast<uintptr_t>(uc->uc_mcontext.regs[30]);
            // Saklayicilar: x8 = ham sistem cagrisi numarasi (tgkill=131, kill=129, exit_group=94), x0-x2 argumanlari.
            o.Str("regs:");
            for (int r = 0; r < 31; ++r) { o.Str(" x"); o.Dec(r); o.Ch('='); o.Hex(uc->uc_mcontext.regs[r]); }
            o.Ch('\n');
            // Hata ayiklama bilgisi olmayan kutuphanelerde (Meta lib'leri) kare isaretcisi zinciri kopar:
            // yigindaki "BL/BLR sonrasi" donus adreslerini tarayip gercek cagri zincirini kur.
            const uintptr_t sp = static_cast<uintptr_t>(uc->uc_mcontext.sp);
            uint64_t stack[384];                        // 3 KB yigin (alternatif sinyal yigini kucuk): erisilemeyen kisim atlanir
            size_t words = 0;
            for (size_t chunk = 0; chunk < 3; ++chunk) {
                if (!SafeRead((sp & ~7ul) + chunk * 1024, stack + chunk * 128, 1024)) break;
                words = (chunk + 1) * 128;
            }
            for (size_t i = 0; i < words && t.n < kMaxFrames; ++i) {
                uint64_t v = stack[i];
                if (v < 0x1000000000ull || v > 0x7fffffffffffull || (v & 3)) continue;
                uint32_t ins = 0;
                if (!SafeRead(static_cast<uintptr_t>(v) - 4, &ins, 4)) continue;
                bool bl = (ins & 0xFC000000u) == 0x94000000u, blr = (ins & 0xFFFFFC1Fu) == 0xD63F0000u;
                if (!bl && !blr) continue;
                bool dup = false;
                for (int k = 0; k < t.n; ++k) if (t.pc[k] == v) dup = true;
                if (!dup) t.pc[t.n++] = static_cast<uintptr_t>(v);
            }
        }
#endif
        Trace u;
        _Unwind_Backtrace(UnwindCb, &u);
        for (int i = 0; i < u.n && t.n < kMaxFrames; ++i) {
            bool dup = false;
            for (int k = 0; k < t.n; ++k) if (t.pc[k] == u.pc[i]) dup = true;
            if (!dup) t.pc[t.n++] = u.pc[i];
        }
        o.Str("geri izleme (ilk ikisi pc/lr, sonrakiler yığın taraması + çözücü):\n");
        ResolveFrames(o, t);
        o.Ch('\n');
        int fd = open(g_path, O_WRONLY | O_CREAT | O_APPEND | O_CLOEXEC, 0600);
        if (fd >= 0) {
            size_t off = 0;
            while (off < o.n) {
                ssize_t w = write(fd, o.buf + off, o.n - off);
                if (w <= 0) break;
                off += static_cast<size_t>(w);
            }
            fsync(fd);
            close(fd);
        }
    }
    g_in_handler.fetch_sub(1);
    errno = saved_errno;
    Chain(idx, sig, info, ctx);
}

}  // namespace

bool InstallCrashHandler(const char* log_path, const char* process_name) {
    if (!log_path || !*log_path) return false;
    strncpy(g_path, log_path, sizeof g_path - 1);
    strncpy(g_proc, process_name ? process_name : "?", sizeof g_proc - 1);
    if (g_installed.exchange(true)) return true;
    if (pipe2(g_probe, O_CLOEXEC | O_NONBLOCK) != 0) g_probe[0] = g_probe[1] = -1;  // yol guncellendi; isleyiciler zaten kurulu
    bool ok = true;
    for (int i = 0; i < kNumSignals; ++i) {
        struct sigaction sa;
        memset(&sa, 0, sizeof sa);
        sigemptyset(&sa.sa_mask);
        sa.sa_sigaction = Handler;
        sa.sa_flags = SA_SIGINFO | SA_ONSTACK;
        if (sigaction(kSignals[i], &sa, &g_old[i]) != 0) ok = false;
    }
    VLOGI("cokme isleyicisi kuruldu: %s", g_path);
    return ok;
}

}  // namespace vspace
