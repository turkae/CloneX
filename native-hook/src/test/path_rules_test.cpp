// Host testi: g++ -std=c++17 -I../main/cpp ../main/cpp/path_rules.cpp path_rules_test.cpp && ./a.out
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include "path_rules.h"

static int failures = 0;
#define CHECK(cond)                                                          \
    do {                                                                     \
        if (!(cond)) {                                                       \
            std::fprintf(stderr, "FAIL %s:%d %s\n", __FILE__, __LINE__, #cond); \
            ++failures;                                                      \
        }                                                                    \
    } while (0)

static std::string R(const vspace::RuleSet& rs, const char* in) {
    char out[4096];
    return rs.Redirect(in, out, sizeof out) ? std::string(out) : std::string("<none>");
}

int main() {
    vspace::RuleSet rs;
    const char* v = "/data/user/0/com.clonex.app/virtual/space_2/com.whatsapp";
    rs.Add("/data/data/com.whatsapp", std::string(v) + "/data");
    rs.Add("/data/user/0/com.whatsapp/", std::string(v) + "/data");
    rs.Add("/sdcard/Android/data/com.whatsapp", std::string(v) + "/sdcard");
    rs.Add("/sdcard/Android/data/com.whatsapp/files", std::string(v) + "/special");
    rs.Seal();

    CHECK(R(rs, "/data/data/com.whatsapp") == std::string(v) + "/data");
    CHECK(R(rs, "/data/data/com.whatsapp/databases/msgstore.db") == std::string(v) + "/data/databases/msgstore.db");
    CHECK(R(rs, "/data/user/0/com.whatsapp/files/x") == std::string(v) + "/data/files/x");
    CHECK(R(rs, "/sdcard/Android/data/com.whatsapp/cache") == std::string(v) + "/sdcard/cache");
    // daha uzun kural onceliklidir
    CHECK(R(rs, "/sdcard/Android/data/com.whatsapp/files/a") == std::string(v) + "/special/a");
    // sinir kontrolu: com.whatsapp.w4b baska pakettir
    CHECK(R(rs, "/data/data/com.whatsapp.w4b/files") == "<none>");
    CHECK(R(rs, "/data/data/com.other/files") == "<none>");
    // goreli yollar yonlendirilmez
    CHECK(R(rs, "files/x") == "<none>");
    CHECK(R(rs, "") == "<none>");
    // yol kacisi denemeleri
    CHECK(R(rs, "/data/data/com.other/../com.whatsapp/files") == std::string(v) + "/data/files");
    CHECK(R(rs, "/data//data/com.whatsapp//files/./x") == std::string(v) + "/data/files/x");
    CHECK(R(rs, "//data/data/com.whatsapp/x") == std::string(v) + "/data/x");
    // sanal alan icinden kacis: yonlendirilmis yol tekrar yonlendirilmez
    CHECK(R(rs, (std::string(v) + "/data/x").c_str()) == "<none>");

    char out[4096];
    CHECK(rs.Reverse((std::string(v) + "/data/files/a").c_str(), out, sizeof out));
    CHECK(std::string(out) == "/data/user/0/com.whatsapp/files/a" || std::string(out) == "/data/data/com.whatsapp/files/a");

    // tampon tasmasi
    char tiny[8];
    CHECK(!rs.Redirect("/data/data/com.whatsapp/files", tiny, sizeof tiny));

    char norm[64];
    CHECK(vspace::NormalizePath("/a/b/../c/./d//e", norm, sizeof norm) && std::strcmp(norm, "/a/c/d/e") == 0);
    CHECK(vspace::NormalizePath("/../..", norm, sizeof norm) && std::strcmp(norm, "/") == 0);

    // kod dosyasi korumasi: yalnizca sanal konteyner icindeki dex/jar/apk/odex
    CHECK(vspace::IsGuestCodeFile("/data/user/0/com.clonex.app/virtual/space_1/com.instagram.android/data/code_cache/x.dex"));
    CHECK(vspace::IsGuestCodeFile("/data/data/com.clonex.app/virtual/space_0/p/data/app_dex/a.jar"));
    CHECK(vspace::IsGuestCodeFile("/data/user/0/com.clonex.app/virtual/space_2/p/data/files/b.odex"));
    CHECK(!vspace::IsGuestCodeFile("/data/user/0/com.clonex.app/virtual/space_1/p/data/files/note.txt"));
    CHECK(!vspace::IsGuestCodeFile("/data/user/0/com.clonex.app/files/x.dex"));
    CHECK(!vspace::IsGuestCodeFile("relative/virtual/space_1/x.dex"));
    CHECK(!vspace::IsGuestCodeFile(nullptr));

    if (failures) return 1;
    std::puts("path_rules_test: OK");
    return 0;
}
