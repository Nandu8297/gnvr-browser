// SPDX-License-Identifier: GPL-3.0-or-later
//
// Which new tabs a page may open. Ad pages open one on any click, so a tab is
// only wanted when it stays on the same site or when a link was clicked.
#pragma once

#include <string>
#include <string_view>

namespace prosperoweb::core {

// True for http:// and https:// addresses with a host.
bool is_web_url(std::string_view url);

// The main name of a host: "cdn.shop.example.co.uk" gives "example.co.uk".
// IP addresses and single names are returned unchanged.
std::string site_of(std::string_view host);

// opener_url: the page that asks; new_url: what it wants to open;
// link_clicked: the engine reports a clicked link, not window.open().
bool new_tab_is_wanted(std::string_view opener_url, std::string_view new_url, bool link_clicked);

}  // namespace prosperoweb::core
