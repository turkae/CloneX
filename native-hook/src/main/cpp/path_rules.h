// Saf (Android'den bagimsiz) yol yonlendirme kurallari. Host uzerinde de test edilir.
#pragma once
#include <cstddef>
#include <string>
#include <vector>

namespace vspace {

struct Rule {
    std::string from;  // gercek yol oneki (sonda '/' yok)
    std::string to;    // sanal yol oneki  (sonda '/' yok)
};

class RuleSet {
public:
    // Kurallar eklendikten sonra Seal() cagrilmali; Seal'den sonra Redirect/Reverse thread-safe'tir.
    void Add(const std::string& from, const std::string& to);
    void Seal();
    bool sealed() const { return sealed_; }
    size_t size() const { return rules_.size(); }

    // path bir kuralla eslesiyorsa out'a yazar ve true doner. Mutlak olmayan yollar yonlendirilmez.
    bool Redirect(const char* path, char* out, size_t cap) const;
    // Sanal yolu gercek yola cevirir (readlink sonuclari icin).
    bool Reverse(const char* path, char* out, size_t cap) const;

private:
    bool Apply(const char* path, char* out, size_t cap, bool reverse) const;
    std::vector<Rule> rules_;
    bool sealed_ = false;
};

// '//' , '/./' ve '/../' parcalarini sozdizimsel olarak sadelestirir. Basarisizsa false.
bool NormalizePath(const char* path, char* out, size_t cap);

}  // namespace vspace
