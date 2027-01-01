// SPDX-License-Identifier: GPL-3.0-or-later
#include <algorithm>
#include <string>
#include <vector>

#include <doctest/doctest.h>

#include "prosperoweb/core/site_guard.h"

using prosperoweb::core::SiteGuard;
using prosperoweb::core::SiteVerdict;

namespace {

void put(std::string& out, std::uint64_t value, int width) {
  for (int i = 0; i < width; ++i) {
    out.push_back(static_cast<char>((value >> (8 * i)) & 0xff));
  }
}

std::string file_of(const std::vector<std::string>& bad, const std::vector<std::string>& ads) {
  std::string out = "GSG1";
  put(out, bad.size(), 4);
  put(out, ads.size(), 4);
  for (const auto* list : {&bad, &ads}) {
    std::vector<std::uint64_t> hashes;
    for (const auto& host : *list) {
      hashes.push_back(SiteGuard::hash(host));
    }
    std::sort(hashes.begin(), hashes.end());
    for (const auto h : hashes) {
      put(out, h, 8);
    }
  }
  return out;
}

}  // namespace

TEST_SUITE("site_guard") {
  TEST_CASE("the hash is the one the Python tool uses") {
    CHECK(SiteGuard::hash("") == 0xcbf29ce484222325ULL);
    CHECK(SiteGuard::hash("a") == 0xaf63dc4c8601ec8cULL);
  }

  TEST_CASE("listed hosts and their subdomains are found") {
    SiteGuard guard;
    REQUIRE(guard.load(file_of({"virus.example", "b.test.example"}, {"pop.example"})));
    CHECK(guard.size() == 3);
    CHECK(guard.check("virus.example") == SiteVerdict::Dangerous);
    CHECK(guard.check("a.b.virus.example") == SiteVerdict::Dangerous);
    CHECK(guard.check("virus.example.") == SiteVerdict::Dangerous);
    CHECK(guard.check("x.pop.example") == SiteVerdict::AdPage);
    CHECK(guard.check("test.example") == SiteVerdict::Ok);
    CHECK(guard.check("notvirus.example") == SiteVerdict::Ok);
    CHECK(guard.check("virus.example.org") == SiteVerdict::Ok);
    CHECK(guard.check("localhost") == SiteVerdict::Ok);
    CHECK(guard.check("") == SiteVerdict::Ok);
  }

  TEST_CASE("damaged files are refused") {
    const std::string good = file_of({"virus.example"}, {"pop.example"});
    SiteGuard guard;
    CHECK_FALSE(guard.load(""));
    CHECK_FALSE(guard.load(good.substr(0, good.size() - 1)));
    CHECK_FALSE(guard.load("XXXX" + good.substr(4)));
    CHECK(guard.size() == 0);
    CHECK(guard.check("virus.example") == SiteVerdict::Ok);
  }
}
