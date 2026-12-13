#include "path_rules.h"

#include <algorithm>
#include <cstring>

namespace vspace {

static std::string StripTrailingSlash(std::string s) {
    while (s.size() > 1 && s.back() == '/') s.pop_back();
    return s;
}

void RuleSet::Add(const std::string& from, const std::string& to) {
    if (sealed_ || from.empty() || to.empty() || from[0] != '/' || to[0] != '/') return;
    rules_.push_back({StripTrailingSlash(from), StripTrailingSlash(to)});
}

void RuleSet::Seal() {
    // En uzun onek once: ic ice kurallarda dogru eslesme icin.
    std::stable_sort(rules_.begin(), rules_.end(),
                     [](const Rule& a, const Rule& b) { return a.from.size() > b.from.size(); });
    sealed_ = true;
}

bool NormalizePath(const char* path, char* out, size_t cap) {
    if (!path || path[0] != '/' || cap < 2) return false;
    size_t len = 0;
    const char* p = path;
    while (*p) {
        while (*p == '/') ++p;
        if (!*p) break;
        const char* seg = p;
        while (*p && *p != '/') ++p;
        size_t n = static_cast<size_t>(p - seg);
        if (n == 1 && seg[0] == '.') continue;
        if (n == 2 && seg[0] == '.' && seg[1] == '.') {
            while (len > 0 && out[len - 1] != '/') --len;
            if (len > 0) --len;  // onceki '/' karakterini de at
            continue;
        }
        if (len + 1 + n + 1 > cap) return false;
        out[len++] = '/';
        memcpy(out + len, seg, n);
        len += n;
    }
    if (len == 0) out[len++] = '/';
    out[len] = '\0';
    return true;
}

static bool PrefixMatch(const char* path, size_t plen, const std::string& prefix) {
    if (plen < prefix.size()) return false;
    if (memcmp(path, prefix.data(), prefix.size()) != 0) return false;
    return plen == prefix.size() || path[prefix.size()] == '/';
}

bool RuleSet::Apply(const char* path, char* out, size_t cap, bool reverse) const {
    if (!path || path[0] != '/' || rules_.empty()) return false;
    char normalized[4096];
    const char* subject = path;
    size_t plen = strlen(path);
    // '..' veya '//' veya '/./' iceriyorsa once sadelestir (yol kacisini engeller).
    if (strstr(path, "..") || strstr(path, "//") || strstr(path, "/./")) {
        if (!NormalizePath(path, normalized, sizeof(normalized))) return false;
        subject = normalized;
        plen = strlen(normalized);
    }
    for (const Rule& r : rules_) {
        const std::string& src = reverse ? r.to : r.from;
        const std::string& dst = reverse ? r.from : r.to;
        if (!PrefixMatch(subject, plen, src)) continue;
        size_t rest = plen - src.size();
        if (dst.size() + rest + 1 > cap) return false;
        memcpy(out, dst.data(), dst.size());
        memcpy(out + dst.size(), subject + src.size(), rest);
        out[dst.size() + rest] = '\0';
        return true;
    }
    return false;
}

bool RuleSet::Redirect(const char* path, char* out, size_t cap) const {
    return Apply(path, out, cap, false);
}

bool RuleSet::Reverse(const char* path, char* out, size_t cap) const {
    return Apply(path, out, cap, true);
}

bool IsGuestCodeFile(const char* path) {
    if (!path || path[0] != '/') return false;
    if (!strstr(path, "/virtual/space_")) return false;
    const size_t n = strlen(path);
    static const char* kExt[] = {".dex", ".jar", ".apk", ".odex", ".vdex", ".oat", ".art"};
    for (const char* e : kExt) {
        const size_t m = strlen(e);
        if (n > m && strcmp(path + n - m, e) == 0) return true;
    }
    return false;
}

}  // namespace vspace
