package app.gnvr.browser;

import java.net.URLEncoder;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** Pure Java helpers for web addresses. No Android code here, so a normal computer can test it. */
final class UrlTools {
    // Search engines the user can choose. Each row is: id, name shown, address before the search words.
    static final String[][] ENGINES = {
        {"duckduckgo", "DuckDuckGo", "https://duckduckgo.com/?q="},
        {"google", "Google", "https://www.google.com/search?q="},
        {"brave", "Brave Search", "https://search.brave.com/search?q="},
        {"bing", "Bing", "https://www.bing.com/search?q="},
    };

    // Extra address parts that only exist to track people. They are removed from links.
    private static final Set<String> TRACKERS = new HashSet<String>(Arrays.asList(
        "fbclid", "gclid", "dclid", "gbraid", "wbraid", "msclkid", "yclid", "twclid", "ttclid",
        "igshid", "mc_eid", "mc_cid", "_hsenc", "_hsmi", "mkt_tok", "vero_id", "oly_anon_id", "oly_enc_id"));

    private UrlTools() {}                                   // nobody needs an object of this class

    /** Turns what the user typed into a full address: a website, or a search. */
    static String toUrl(String typed, String engineId) {
        String text = typed == null ? "" : typed.trim();    // remove spaces at both ends
        if (text.isEmpty()) return null;                    // nothing typed, nothing to open
        String lower = text.toLowerCase(Locale.ROOT);       // lower case copy, only for comparing
        if (lower.startsWith("http://") || lower.startsWith("https://")) {
            return hostOf(text) != null ? text : searchUrl(text, engineId);   // full address already
        }
        if (looksLikeHost(text)) {                          // for example "example.com/page"
            String host = hostOf("https://" + text);
            if (host != null) return (isLocalHost(host) ? "http://" : "https://") + text;
        }
        return searchUrl(text, engineId);                   // everything else is a search
    }

    /** Builds the search address for the chosen engine. */
    static String searchUrl(String words, String engineId) {
        String base = ENGINES[0][2];                        // DuckDuckGo unless another one matches
        for (String[] e : ENGINES) if (e[0].equals(engineId)) base = e[2];
        try {
            return base + URLEncoder.encode(words, "UTF-8"); // makes spaces and symbols safe in an address
        } catch (java.io.UnsupportedEncodingException e) {
            throw new AssertionError(e);                    // cannot happen: UTF-8 always exists
        }
    }

    /** True for "example.com", "192.168.1.1:8080/x" or "localhost"; false for normal words. */
    private static boolean looksLikeHost(String text) {
        for (int i = 0; i < text.length(); i++) if (Character.isWhitespace(text.charAt(i))) return false;
        if (text.indexOf('@') >= 0 && text.indexOf('/') < 0) return false;   // an email address is a search
        String host = text.split("[/?#]", 2)[0];            // keep only the part before the path
        int colon = host.lastIndexOf(':');
        if (colon >= 0) {                                   // a port may follow the host
            if (!host.substring(colon + 1).matches("\\d{1,5}")) return false;
            host = host.substring(0, colon);
        }
        if (host.equalsIgnoreCase("localhost")) return true;
        if (host.matches("\\d{1,3}(\\.\\d{1,3}){3}")) return isIpv4(host);
        int dot = host.lastIndexOf('.');
        if (dot <= 0 || dot == host.length() - 1 || host.contains("..")) return false;
        String end = host.substring(dot + 1);               // "com", "in", "org" ...
        if (end.length() < 2) return false;
        for (int i = 0; i < end.length(); i++) {
            char c = end.charAt(i);
            if (!Character.isLetter(c) && !(end.startsWith("xn--"))) return false;
        }
        return true;
    }

    private static boolean isIpv4(String host) {
        if (!host.matches("\\d{1,3}(\\.\\d{1,3}){3}")) return false;
        for (String part : host.split("\\.")) if (Integer.parseInt(part) > 255) return false;
        return true;
    }

    /** Returns the lower-case host of an http or https address, or null when there is none. */
    static String hostOf(String url) {
        if (url == null) return null;
        int start = url.indexOf("://");
        if (start < 0) return null;
        String scheme = url.substring(0, start).toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https")) return null;
        String rest = url.substring(start + 3).split("[/?#\\\\]", 2)[0];  // cut path, query and fragment
        rest = rest.substring(rest.lastIndexOf('@') + 1);    // "bank.com@evil.com" really opens evil.com
        if (rest.startsWith("[")) {                          // IPv6 looks like [::1]:8080
            int end = rest.indexOf(']');
            return end < 0 ? null : rest.substring(0, end + 1).toLowerCase(Locale.ROOT);
        }
        int colon = rest.indexOf(':');
        if (colon >= 0) rest = rest.substring(0, colon);     // drop the port
        while (rest.endsWith(".")) rest = rest.substring(0, rest.length() - 1);
        return rest.isEmpty() ? null : rest.toLowerCase(Locale.ROOT);
    }

    /** The main name of a site: "cdn.shop.example.co.uk" gives "example.co.uk". */
    static String siteOf(String host) {
        if (host == null || host.startsWith("[") || isIpv4(host)) return host;
        String[] p = host.split("\\.");
        int keep = 2;                                        // normally two parts, such as example.com
        if (p.length > 2 && p[p.length - 1].length() == 2 && p[p.length - 2].length() <= 3) keep = 3;   // co.uk, com.br
        if (p.length <= keep) return host;
        StringBuilder s = new StringBuilder(p[p.length - keep]);
        for (int i = p.length - keep + 1; i < p.length; i++) s.append('.').append(p[i]);
        return s.toString();
    }

    /**
     * Decides if a page may open a new tab. Allowed: the same site, or exactly the link that was tapped.
     * Everything else is how ad tabs work: you tap one thing and the page opens something different.
     */
    static boolean newTabIsWanted(String openerHost, String tappedLink, String newUrl) {
        String host = hostOf(newUrl);
        if (host == null || openerHost == null) return false;
        if (siteOf(host).equals(siteOf(openerHost))) return true;
        return tappedLink != null && noFragment(tappedLink).equals(noFragment(newUrl));
    }

    private static String noFragment(String url) {
        int hash = url.indexOf('#');
        return hash < 0 ? url : url.substring(0, hash);
    }

    /** Home network devices (router, NAS) usually have no HTTPS, so they are not forced to use it. */
    static boolean isLocalHost(String host) {
        if (host == null) return false;
        if (host.equals("localhost") || host.endsWith(".localhost") || host.endsWith(".local")
            || host.endsWith(".lan") || host.endsWith(".home.arpa") || host.equals("[::1]")) return true;
        if (host.startsWith("[fe80:") || host.startsWith("[fd") || host.startsWith("[fc")) return true;
        if (!isIpv4(host)) return false;
        String[] p = host.split("\\.");
        int a = Integer.parseInt(p[0]), b = Integer.parseInt(p[1]);
        return a == 10 || a == 127 || (a == 192 && b == 168) || (a == 172 && b >= 16 && b <= 31)
            || (a == 169 && b == 254);
    }

    /** True when this is an unsafe http page on the internet. */
    static boolean needsUpgrade(String url) {
        if (url == null || !url.regionMatches(true, 0, "http://", 0, 7)) return false;
        String host = hostOf(url);
        return host != null && !isLocalHost(host);
    }

    /** http://site/x becomes https://site/x. The old port 80 is removed. */
    static String upgrade(String url) {
        String rest = url.substring(7);
        int end = 0;
        while (end < rest.length() && "/?#".indexOf(rest.charAt(end)) < 0) end++;
        String authority = rest.substring(0, end);
        if (authority.endsWith(":80")) authority = authority.substring(0, authority.length() - 3);
        return "https://" + authority + rest.substring(end);
    }

    /** Removes tracking parts such as utm_source and fbclid. Everything else stays exactly the same. */
    static String stripTracking(String url) {
        int q = url.indexOf('?');
        int hash = url.indexOf('#');
        if (q < 0 || (hash >= 0 && hash < q)) return url;    // no question mark part
        String fragment = hash >= 0 ? url.substring(hash) : "";
        String query = url.substring(q + 1, hash >= 0 ? hash : url.length());
        StringBuilder kept = new StringBuilder();
        boolean removed = false;
        for (String part : query.split("&", -1)) {
            String name = part.split("=", 2)[0].toLowerCase(Locale.ROOT);
            if (name.startsWith("utm_") || TRACKERS.contains(name)) { removed = true; continue; }
            if (kept.length() > 0) kept.append('&');
            kept.append(part);
        }
        if (!removed) return url;                            // nothing found, return the original
        return url.substring(0, q) + (kept.length() > 0 ? "?" + kept : "") + fragment;
    }

    /** Makes a download name safe: no folders, no hidden files, not too long. */
    static String safeFileName(String name) {
        String n = name == null ? "" : name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}\\u202A-\\u202E\\u2066-\\u2069]", "_").trim();
        while (n.startsWith(".")) n = n.substring(1);
        if (n.isEmpty()) n = "download";
        if (n.length() > 120) {                              // keep the ending, for example ".pdf"
            int dot = n.lastIndexOf('.');
            String ext = dot > 0 && n.length() - dot <= 12 ? n.substring(dot) : "";
            n = n.substring(0, 120 - ext.length()) + ext;
        }
        return n;
    }
}
