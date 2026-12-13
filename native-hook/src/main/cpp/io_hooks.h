#pragma once
#include <cstddef>
#include <string>

namespace vspace {
void IoAddRule(const std::string& from, const std::string& to);
void IoSeal();
int IoEnable();                    // hook'lari kurar, degistirilen GOT slot sayisini dondurur
bool IoRedirectForTest(const char* path, char* out, size_t cap);
void IoStats(long long out[3]);    // {yonlendirme sayisi, hook'lanan sembol sayisi, GOT slot sayisi}
bool IoEnabled();
// /proc/self/cmdline (ve /proc/<pid>/cmdline) okumalarini "name\0" iceren bir memfd'ye yonlendirir. Bos ad = kapali.
void IoSetProcessName(const char* name);
// Test: yonlendirme varsa okunabilir bir fd, yoksa -1 doner.
int IoOpenCmdlineForTest(const char* path);
int IoOverwriteArgvForTest(const char* name, char* prev, size_t cap);
}  // namespace vspace
