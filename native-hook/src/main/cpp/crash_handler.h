#pragma once
namespace vspace {
// SIGSEGV/SIGABRT/SIGBUS/SIGFPE/SIGILL/SIGSYS icin sinyal isleyicisi kurar. Cokme bilgisi (sinyal, adres, geri izleme)
// log_path dosyasina "=== CLONEX_CRASH ..." blogu olarak eklenir; sonra onceki isleyiciye (debuggerd/ART) devredilir.
bool InstallCrashHandler(const char* log_path, const char* process_name);
}  // namespace vspace
