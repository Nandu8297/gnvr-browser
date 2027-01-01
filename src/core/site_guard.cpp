// SPDX-License-Identifier: GPL-3.0-or-later
#include "prosperoweb/core/site_guard.h"

#include <algorithm>

namespace prosperoweb::core {

namespace {

constexpr std::string_view kMagic = "GSG1";
constexpr std::size_t kHeader = 12;  // magic, two 32-bit counts

std::uint64_t read_le(std::string_view bytes, std::size_t at, std::size_t width) {
  std::uint64_t value = 0;
  for (std::size_t i = 0; i < width; ++i) {
    value |= static_cast<std::uint64_t>(static_cast<unsigned char>(bytes[at + i])) << (8 * i);
  }
  return value;
}

bool contains(const std::vector<std::uint64_t>& hashes, std::uint64_t h) {
  return std::binary_search(hashes.begin(), hashes.end(), h);
}

}  // namespace

std::uint64_t SiteGuard::hash(std::string_view text) {
  std::uint64_t h = 0xcbf29ce484222325ULL;
  for (const char c : text) {
    h ^= static_cast<unsigned char>(c);
    h *= 0x100000001b3ULL;
  }
  return h;
}

bool SiteGuard::load(std::string_view bytes) {
  dangerous_.clear();
  ad_pages_.clear();
  if (bytes.size() < kHeader || bytes.substr(0, kMagic.size()) != kMagic) {
    return false;
  }
  const std::uint64_t bad = read_le(bytes, 4, 4);
  const std::uint64_t ads = read_le(bytes, 8, 4);
  if (bytes.size() != kHeader + (bad + ads) * 8) {
    return false;
  }
  std::size_t at = kHeader;
  auto fill = [&](std::vector<std::uint64_t>& out, std::uint64_t count) {
    out.reserve(count);
    for (std::uint64_t i = 0; i < count; ++i, at += 8) {
      out.push_back(read_le(bytes, at, 8));
    }
    return std::is_sorted(out.begin(), out.end());
  };
  const bool sorted = fill(dangerous_, bad) && fill(ad_pages_, ads);
  if (!sorted) {
    dangerous_.clear();
    ad_pages_.clear();
  }
  return sorted;
}

SiteVerdict SiteGuard::check(std::string_view host) const {
  while (!host.empty() && host.back() == '.') {
    host.remove_suffix(1);
  }
  bool ad = false;
  for (std::size_t dot = host.find('.'); dot != std::string_view::npos; dot = host.find('.')) {
    const std::uint64_t h = hash(host);
    if (contains(dangerous_, h)) {
      return SiteVerdict::Dangerous;
    }
    ad = ad || contains(ad_pages_, h);
    host.remove_prefix(dot + 1);
  }
  return ad ? SiteVerdict::AdPage : SiteVerdict::Ok;
}

}  // namespace prosperoweb::core
