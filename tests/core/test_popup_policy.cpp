// SPDX-License-Identifier: GPL-3.0-or-later
#include <doctest/doctest.h>

#include "prosperoweb/core/popup_policy.h"

using prosperoweb::core::is_web_url;
using prosperoweb::core::new_tab_is_wanted;
using prosperoweb::core::site_of;

TEST_SUITE("popup_policy") {
  TEST_CASE("web addresses") {
    CHECK(is_web_url("https://a.example/"));
    CHECK(is_web_url("HTTP://a.example"));
    CHECK_FALSE(is_web_url("https://"));
    CHECK_FALSE(is_web_url("https:///x"));
    CHECK_FALSE(is_web_url("about:blank"));
    CHECK_FALSE(is_web_url("javascript:alert(1)"));
    CHECK_FALSE(is_web_url(""));
  }

  TEST_CASE("site of a host") {
    CHECK(site_of("example.com") == "example.com");
    CHECK(site_of("a.b.example.com") == "example.com");
    CHECK(site_of("cdn.example.co.uk") == "example.co.uk");
    CHECK(site_of("example.co.in") == "example.co.in");
    CHECK(site_of("a.github.io") == "github.io");
    CHECK(site_of("192.168.1.1") == "192.168.1.1");
    CHECK(site_of("localhost") == "localhost");
    CHECK(site_of("") == "");
  }

  TEST_CASE("scripts may only open tabs on the same site") {
    CHECK(new_tab_is_wanted("https://www.shop.example/", "https://pay.shop.example/x", false));
    CHECK_FALSE(new_tab_is_wanted("https://shop.example/", "https://ads.example.net/", false));
    CHECK_FALSE(new_tab_is_wanted("https://shop.example/", "https://shop.example.evil.net/", false));
    CHECK_FALSE(new_tab_is_wanted("https://1.2.3.4/", "https://9.2.3.4/", false));
  }

  TEST_CASE("clicked links open, empty and unusual addresses do not") {
    CHECK(new_tab_is_wanted("https://shop.example/", "https://other.example.net/", true));
    CHECK_FALSE(new_tab_is_wanted("https://shop.example/", "about:blank", true));
    CHECK_FALSE(new_tab_is_wanted("https://shop.example/", "", false));
    CHECK_FALSE(new_tab_is_wanted("about:blank", "https://ads.example.net/", false));
  }
}
