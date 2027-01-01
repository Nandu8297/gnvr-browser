// SPDX-License-Identifier: GPL-3.0-or-later
//
// Lists of hosts that a page must not lead to: virus, phishing and scam sites,
// and pages that only show pop-up ads. Each host is stored as one 64-bit hash
// in a sorted array (site-guard.bin, scripts/ps5/addons/build-site-guard.py),
// so 200000 hosts need under 2 MB and a lookup takes a few comparisons.
#pragma once

#include <cstdint>
#include <string>
#include <string_view>
#include <vector>

namespace prosperoweb::core {

enum class SiteVerdict : std::uint8_t { Ok, Dangerous, AdPage };

class SiteGuard {
 public:
  // Parses the file contents. Returns false and stays empty if it is damaged.
  bool load(std::string_view bytes);
  // A host also matches when a parent of it is listed ("x.bad.example").
  SiteVerdict check(std::string_view host) const;
  std::size_t size() const { return dangerous_.size() + ad_pages_.size(); }

  static std::uint64_t hash(std::string_view text);  // FNV-1a

 private:
  std::vector<std::uint64_t> dangerous_;
  std::vector<std::uint64_t> ad_pages_;
};

}  // namespace prosperoweb::core
