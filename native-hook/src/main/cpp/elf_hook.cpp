// Minimal PLT/GOT hook motoru: dl_iterate_phdr + dinamik bolum ayristirma.
// REL/RELA/JMPREL ve Android packed relocations (APS2) desteklenir.
#include "elf_hook.h"

#include <elf.h>
#include <errno.h>
#include <link.h>
#include <sys/mman.h>
#include <unistd.h>

#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <string>
#include <unordered_set>

#include "log.h"

#ifndef DT_ANDROID_REL
#define DT_ANDROID_REL 0x6000000f
#define DT_ANDROID_RELSZ 0x60000010
#define DT_ANDROID_RELA 0x60000011
#define DT_ANDROID_RELASZ 0x60000012
#endif

#if defined(__LP64__)
#define ELF_R_SYM(i) ELF64_R_SYM(i)
#define ELF_R_TYPE(i) ELF64_R_TYPE(i)
#else
#define ELF_R_SYM(i) ELF32_R_SYM(i)
#define ELF_R_TYPE(i) ELF32_R_TYPE(i)
#endif

#if defined(__aarch64__)
#define R_JUMP_SLOT R_AARCH64_JUMP_SLOT
#define R_GLOB_DAT R_AARCH64_GLOB_DAT
#define R_ABS R_AARCH64_ABS64
#elif defined(__arm__)
#define R_JUMP_SLOT R_ARM_JUMP_SLOT
#define R_GLOB_DAT R_ARM_GLOB_DAT
#define R_ABS R_ARM_ABS32
#elif defined(__x86_64__)
#define R_JUMP_SLOT R_X86_64_JUMP_SLOT
#define R_GLOB_DAT R_X86_64_GLOB_DAT
#define R_ABS R_X86_64_64
#elif defined(__i386__)
#define R_JUMP_SLOT R_386_JMP_SLOT
#define R_GLOB_DAT R_386_GLOB_DAT
#define R_ABS R_386_32
#else
#error "Desteklenmeyen mimari"
#endif

namespace vspace {
namespace {

struct Region {
    uintptr_t start, end;
    int prot;
};

std::vector<Region> ReadMaps() {
    std::vector<Region> out;
    FILE* f = fopen("/proc/self/maps", "re");
    if (!f) return out;
    char line[512];
    while (fgets(line, sizeof line, f)) {
        unsigned long s = 0, e = 0;
        char perms[8] = {0};
        if (sscanf(line, "%lx-%lx %7s", &s, &e, perms) != 3) continue;
        int prot = 0;
        if (perms[0] == 'r') prot |= PROT_READ;
        if (perms[1] == 'w') prot |= PROT_WRITE;
        if (perms[2] == 'x') prot |= PROT_EXEC;
        out.push_back({s, e, prot});
    }
    fclose(f);
    return out;
}

// maps adres sirasindadir: ikili aramayla bolgeyi bul.
const Region* FindRegion(const std::vector<Region>& maps, uintptr_t addr) {
    size_t lo = 0, hi = maps.size();
    while (lo < hi) {
        size_t mid = (lo + hi) / 2;
        if (addr < maps[mid].start) hi = mid;
        else if (addr >= maps[mid].end) lo = mid + 1;
        else return &maps[mid];
    }
    return nullptr;
}

int ProtOf(const std::vector<Region>& maps, uintptr_t addr) {
    const Region* r = FindRegion(maps, addr);
    return r ? r->prot : -1;
}

// [addr, addr+len) tamamen okunabilir (PROT_READ) bolgelerde mi? "---p" sayfalara (guard/PROT_NONE) dokunmayi engeller.
bool Readable(const std::vector<Region>& maps, uintptr_t addr, size_t len) {
    if (len == 0) return true;
    const uintptr_t end = addr + len;
    if (end < addr) return false;
    uintptr_t cur = addr;
    while (cur < end) {
        const Region* r = FindRegion(maps, cur);
        if (!r || !(r->prot & PROT_READ)) return false;
        cur = r->end;
    }
    return true;
}

bool PatchSlot(const std::vector<Region>& maps, uintptr_t slot, void* value) {
    if (slot % sizeof(void*) != 0) return false;
    const int prot = ProtOf(maps, slot);
    if (prot <= 0 || !(prot & PROT_READ)) return false;   // okunamayan sayfaya hic dokunma (SIGSEGV riski)
    void** p = reinterpret_cast<void**>(slot);
    if (*p == value) return false;
    const uintptr_t page_size = static_cast<uintptr_t>(sysconf(_SC_PAGESIZE));
    const uintptr_t page = slot & ~(page_size - 1);
    bool changed_prot = false;
    if (!(prot & PROT_WRITE)) {
        if (mprotect(reinterpret_cast<void*>(page), page_size, prot | PROT_WRITE) != 0) {
            VLOGW("mprotect(RW) basarisiz slot=%p: %s", reinterpret_cast<void*>(slot), strerror(errno));
            return false;
        }
        changed_prot = true;
    }
    *p = value;
    if (changed_prot && mprotect(reinterpret_cast<void*>(page), page_size, prot) != 0)
        VLOGW("mprotect(geri al) basarisiz sayfa=%p: %s", reinterpret_cast<void*>(page), strerror(errno));
    return true;
}

struct Reader {
    const uint8_t* p;
    const uint8_t* end;
    bool ok = true;
    int64_t Sleb() {
        int64_t result = 0;
        int shift = 0;
        uint8_t byte;
        do {
            if (p >= end) { ok = false; return 0; }
            byte = *p++;
            result |= static_cast<int64_t>(byte & 0x7f) << shift;
            shift += 7;
        } while (byte & 0x80);
        if (shift < 64 && (byte & 0x40)) result |= -(static_cast<int64_t>(1) << shift);
        return result;
    }
};

// bionic .dynamic d_ptr degerlerini goreli birakir; glibc mutlak yapar. Ikisini de destekle.
inline uintptr_t Abs(uintptr_t bias, uintptr_t ptr) { return ptr >= bias && bias != 0 ? ptr : bias + ptr; }

struct Module {
    uintptr_t bias = 0;
    const ElfW(Sym)* symtab = nullptr;
    const char* strtab = nullptr;
    uintptr_t jmprel = 0;
    size_t pltrelsz = 0;
    bool pltrel_is_rela = false;
    uintptr_t rel = 0, rela = 0;
    size_t relsz = 0, relasz = 0;
    uintptr_t arel = 0, arela = 0;
    size_t arelsz = 0, arelasz = 0;
};

struct Ctx {
    const std::vector<HookEntry>* entries;
    std::vector<Region> maps;
    bool maps_loaded = false;
    int patched = 0;
    int new_modules = 0;
};

// Daha once yamalanan modullerin yukleme adresleri. Her dlopen'da TUM modulleri ve /proc/self/maps'i bastan
// taramak (yuzlerce kutuphane x linker kilidi altinda) ana is parcacigini saniyelerce dondurur: yalnizca YENI moduller islenir.
// Cagrilar io_hooks'taki g_rehook_mutex ile seri hale getirilir.
std::unordered_set<uintptr_t> g_done;
unsigned long long g_last_subs = 0;

void HandleReloc(const Module& m, Ctx* ctx, uintptr_t r_offset, uintptr_t r_info) {
    const uint32_t type = static_cast<uint32_t>(ELF_R_TYPE(r_info));
    if (type != R_JUMP_SLOT && type != R_GLOB_DAT && type != R_ABS) return;
    const uint32_t sym = static_cast<uint32_t>(ELF_R_SYM(r_info));
    if (sym == 0) return;
    if (!Readable(ctx->maps, reinterpret_cast<uintptr_t>(&m.symtab[sym]), sizeof(ElfW(Sym)))) return;
    const char* name = m.strtab + m.symtab[sym].st_name;
    if (!Readable(ctx->maps, reinterpret_cast<uintptr_t>(name), 1)) return;
    for (const HookEntry& e : *ctx->entries) {
        if (strcmp(name, e.symbol) == 0) {
            if (PatchSlot(ctx->maps, m.bias + r_offset, e.replacement)) ctx->patched++;
            break;
        }
    }
}

void WalkRel(const Module& m, Ctx* ctx, uintptr_t table, size_t bytes, bool rela) {
    if (!table || !bytes) return;
    if (!Readable(ctx->maps, Abs(m.bias, table), bytes)) return;
    if (rela) {
        auto* r = reinterpret_cast<const ElfW(Rela)*>(Abs(m.bias, table));
        for (size_t i = 0; i < bytes / sizeof(ElfW(Rela)); ++i) HandleReloc(m, ctx, r[i].r_offset, r[i].r_info);
    } else {
        auto* r = reinterpret_cast<const ElfW(Rel)*>(Abs(m.bias, table));
        for (size_t i = 0; i < bytes / sizeof(ElfW(Rel)); ++i) HandleReloc(m, ctx, r[i].r_offset, r[i].r_info);
    }
}

// Android APS2 packed relocations (bionic linker_reloc_iterator.h ile ayni algoritma).
void WalkPacked(const Module& m, Ctx* ctx, uintptr_t table, size_t bytes, bool rela) {
    if (!table || bytes < 4) return;
    if (!Readable(ctx->maps, Abs(m.bias, table), bytes)) return;
    const uint8_t* data = reinterpret_cast<const uint8_t*>(Abs(m.bias, table));
    if (memcmp(data, "APS2", 4) != 0) return;
    Reader rd{data + 4, data + bytes};
    const uint64_t count = static_cast<uint64_t>(rd.Sleb());
    uint64_t r_offset = static_cast<uint64_t>(rd.Sleb());
    uint64_t r_info = 0;
    int64_t r_addend = 0;
    (void)r_addend;
    constexpr uint64_t kByInfo = 1, kByDelta = 2, kByAddend = 4, kHasAddend = 8;
    for (uint64_t idx = 0; idx < count && rd.ok;) {
        const uint64_t group_size = static_cast<uint64_t>(rd.Sleb());
        const uint64_t flags = static_cast<uint64_t>(rd.Sleb());
        uint64_t group_delta = 0;
        if (flags & kByDelta) group_delta = static_cast<uint64_t>(rd.Sleb());
        if (flags & kByInfo) r_info = static_cast<uint64_t>(rd.Sleb());
        const uint64_t addend_mode = flags & (kHasAddend | kByAddend);
        if (addend_mode == (kHasAddend | kByAddend)) r_addend += rd.Sleb();
        else if (addend_mode == 0) r_addend = 0;
        for (uint64_t i = 0; i < group_size && rd.ok; ++i) {
            if (flags & kByDelta) r_offset += group_delta;
            else r_offset += static_cast<uint64_t>(rd.Sleb());
            if (!(flags & kByInfo)) r_info = static_cast<uint64_t>(rd.Sleb());
            if (addend_mode == kHasAddend) r_addend += rd.Sleb();
            if (rd.ok) HandleReloc(m, ctx, static_cast<uintptr_t>(r_offset), static_cast<uintptr_t>(r_info));
        }
        idx += group_size;
        if (group_size == 0) break;  // sonsuz donguyu engelle
    }
    (void)rela;
}

bool SkipModule(const char* name) {
    if (!name || !*name) return true;  // ana yurutulebilir / vdso
    // libc, dinamik baglayici ve kendimiz: kendi ic cagrilari PLT uzerinden gecmez, hook'lamak yalnizca risktir.
    static const char* kSkip[] = {"/libc.so", "/libdl.so", "/linker", "/ld-linux", "/ld-android", "/libvspace.so", "[vdso]"};
    for (const char* s : kSkip)
        if (strstr(name, s)) return true;
    // GPU/satici suruculeri (Adreno libGLESv2_adreno / libllvm-glnext, vulkan.*, egl/*) ASLA yamalanmaz: kendi
    // dosya/errno beklentileri vardir ve yonlendirme onlarda abort() tetikleyebilir.
    static const char* kVendorPrefix[] = {"/vendor/", "/odm/", "/vendor_dlkm/", "/odm_dlkm/", "/product/", "/system_ext/",
                                          "/apex/com.android.vndk", "/system/vendor/"};
    for (const char* s : kVendorPrefix)
        if (strncmp(name, s, strlen(s)) == 0) return true;
    static const char* kGpu[] = {"/egl/", "libGLES", "libEGL", "libvulkan", "/vulkan.", "libllvm", "libadreno", "libgsl", "libOpenCL", "libRSDriver"};
    for (const char* s : kGpu)
        if (strstr(name, s)) return true;
    // /system ve /apex: yalnizca Java dosya IO'sunu tasiyan kutuphaneler (yonlendirme icin gerekli).
    if (strncmp(name, "/system/", 8) == 0 || strncmp(name, "/apex/", 6) == 0) {
        static const char* kJavaIo[] = {"/libjavacore.so", "/libopenjdk.so", "/libandroid_runtime.so", "/libnativeloader.so", "/libart.so"};
        for (const char* s : kJavaIo)
            if (strstr(name, s)) return false;
        return true;
    }
    return false;
}

int Callback(struct dl_phdr_info* info, size_t size, void* data) {
    Ctx* ctx = static_cast<Ctx*>(data);
    // dlpi_subs: kaldirilan modul sayisi. Degistiyse adresler yeniden kullanilmis olabilir: bilinenleri unut.
    if (size >= offsetof(struct dl_phdr_info, dlpi_subs) + sizeof(info->dlpi_subs) && info->dlpi_subs != g_last_subs) {
        g_last_subs = info->dlpi_subs;
        g_done.clear();
    }
    if (g_done.count(static_cast<uintptr_t>(info->dlpi_addr))) return 0;
    if (SkipModule(info->dlpi_name)) { g_done.insert(static_cast<uintptr_t>(info->dlpi_addr)); return 0; }
    const ElfW(Dyn)* dyn = nullptr;
    for (int i = 0; i < info->dlpi_phnum; ++i) {
        if (info->dlpi_phdr[i].p_type == PT_DYNAMIC) {
            dyn = reinterpret_cast<const ElfW(Dyn)*>(info->dlpi_addr + info->dlpi_phdr[i].p_vaddr);
            break;
        }
    }
    if (!dyn) return 0;
    g_done.insert(static_cast<uintptr_t>(info->dlpi_addr));
    ++ctx->new_modules;
    if (!ctx->maps_loaded) { ctx->maps = ReadMaps(); ctx->maps_loaded = true; }   // maps yalnizca yeni modul varsa okunur
    Module m;
    m.bias = info->dlpi_addr;
    for (const ElfW(Dyn)* d = dyn; d->d_tag != DT_NULL; ++d) {
        switch (d->d_tag) {
            case DT_SYMTAB: m.symtab = reinterpret_cast<const ElfW(Sym)*>(Abs(m.bias, d->d_un.d_ptr)); break;
            case DT_STRTAB: m.strtab = reinterpret_cast<const char*>(Abs(m.bias, d->d_un.d_ptr)); break;
            case DT_JMPREL: m.jmprel = d->d_un.d_ptr; break;
            case DT_PLTRELSZ: m.pltrelsz = d->d_un.d_val; break;
            case DT_PLTREL: m.pltrel_is_rela = (d->d_un.d_val == DT_RELA); break;
            case DT_REL: m.rel = d->d_un.d_ptr; break;
            case DT_RELSZ: m.relsz = d->d_un.d_val; break;
            case DT_RELA: m.rela = d->d_un.d_ptr; break;
            case DT_RELASZ: m.relasz = d->d_un.d_val; break;
            case DT_ANDROID_REL: m.arel = d->d_un.d_ptr; break;
            case DT_ANDROID_RELSZ: m.arelsz = d->d_un.d_val; break;
            case DT_ANDROID_RELA: m.arela = d->d_un.d_ptr; break;
            case DT_ANDROID_RELASZ: m.arelasz = d->d_un.d_val; break;
            default: break;
        }
    }
    if (!m.symtab || !m.strtab) return 0;
    // Tablolar okunamiyorsa (kismen eslenmis / korumali modul) bu modulu atla.
    if (!Readable(ctx->maps, reinterpret_cast<uintptr_t>(m.symtab), sizeof(ElfW(Sym))) ||
        !Readable(ctx->maps, reinterpret_cast<uintptr_t>(m.strtab), 1))
        return 0;
    WalkRel(m, ctx, m.jmprel, m.pltrelsz, m.pltrel_is_rela);
    WalkRel(m, ctx, m.rel, m.relsz, false);
    WalkRel(m, ctx, m.rela, m.relasz, true);
    WalkPacked(m, ctx, m.arel, m.arelsz, false);
    WalkPacked(m, ctx, m.arela, m.arelasz, true);
    return 0;
}

}  // namespace

int HookAllModules(const std::vector<HookEntry>& entries) {
    Ctx ctx;
    ctx.entries = &entries;
    dl_iterate_phdr(Callback, &ctx);
    return ctx.patched;
}

}  // namespace vspace
