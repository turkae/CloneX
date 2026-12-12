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
}  // namespace vspace
