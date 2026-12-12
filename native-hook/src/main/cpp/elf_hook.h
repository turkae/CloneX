#pragma once
#include <vector>

namespace vspace {

struct HookEntry {
    const char* symbol;
    void* replacement;
};

// Yuklu tum ELF modullerinin GOT/PLT girdilerinde `symbol` adini `replacement` ile degistirir.
// Idempotenttir; yeni yuklenen kutuphaneler icin tekrar cagrilabilir. Degistirilen slot sayisini dondurur.
int HookAllModules(const std::vector<HookEntry>& entries);

}  // namespace vspace
