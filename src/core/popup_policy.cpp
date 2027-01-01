// SPDX-License-Identifier: GPL-3.0-or-later
#include "prosperoweb/core/popup_policy.h"

#include <algorithm>
#include <cctype>
#include <vector>

#include "prosperoweb/core/url_normalizer.h"

namespace prosperoweb::core {

bool is_web_url(std::string_view url) {
  for (const std::string_view scheme : {std::string_view("https://"), std::string_view("http://")}) {
    if (url.size() <= scheme.size()) {
      continue;
    }
    const bool same = std::equal(scheme.begin(), scheme.end(), url.begin(), [](char a, char b) {
      return a == static_cast<char>(std::tolower(static_cast<unsigned char>(b)));
    });
    if (same) {
      const char first = url[scheme.size()];
      return first != '/' && first != '?' && first != '#';
    }
  }
  return false;
}

std::string site_of(std::string_view host) {
  const bool numeric = std::all_of(host.begin(), host.end(), [](char c) {
    return c == '.' || std::isdigit(static_cast<unsigned char>(c)) != 0;
  });
  if (host.empty() || host.front() == '[' || numeric) {
    return std::string(host);
  }
  std::vector<std::size_t> dots;
  for (std::size_t i = 0; i < host.size(); ++i) {
    if (host[i] == '.') {
      dots.push_back(i);
    }
  }
  if (dots.size() < 2) {
    return std::string(host);
  }
  // co.uk, com.br, co.in: a two-letter ending after a short name needs one more part.
  const std::size_t last = host.size() - dots.back() - 1;
  const std::size_t middle = dots.back() - dots[dots.size() - 2] - 1;
  const std::size_t keep = last == 2 && middle <= 3 ? 3 : 2;
  if (dots.size() < keep) {
    return std::string(host);
  }
  return std::string(host.substr(dots[dots.size() - keep] + 1));
}

bool new_tab_is_wanted(std::string_view opener_url, std::string_view new_url, bool link_clicked) {
  if (!is_web_url(new_url) || !is_web_url(opener_url)) {
    return false;
  }
  if (link_clicked) {
    return true;
  }
  return site_of(UrlNormalizer::display_host(opener_url)) ==
         site_of(UrlNormalizer::display_host(new_url));
}

}  // namespace prosperoweb::core
