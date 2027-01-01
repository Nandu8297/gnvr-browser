package app.gnvr.browser;

import java.io.ByteArrayInputStream;
import java.io.FileInputStream;
import java.io.IOException;

/** Small tests that run on a normal computer: address rules, HTTPS rules and the ad list. */
public final class Tests {
    private static int passed, failed;

    private static void eq(Object expected, Object got, String what) {
        if (expected == null ? got == null : expected.equals(got)) { passed++; return; }
        failed++;
        System.out.println("FAIL " + what + "\n  expected: " + expected + "\n  got:      " + got);
    }

    public static void main(String[] a) throws Exception {
        String ddg = "https://duckduckgo.com/?q=";
        String[][] typed = {
            {"example.com", "https://example.com"}, {"  example.com/a b ", ddg + "example.com%2Fa+b"},
            {"EXAMPLE.com/Path?q=1#x", "https://EXAMPLE.com/Path?q=1#x"}, {"http://example.com", "http://example.com"},
            {"HTTPS://example.com", "HTTPS://example.com"}, {"hello world", ddg + "hello+world"},
            {"c# & c++", ddg + "c%23+%26+c%2B%2B"}, {"3.5", ddg + "3.5"}, {"node.js", "https://node.js"},
            {"me@example.com", ddg + "me%40example.com"}, {"192.168.1.1:8080/x", "http://192.168.1.1:8080/x"},
            {"999.1.1.1", ddg + "999.1.1.1"}, {"localhost:3000", "http://localhost:3000"}, {"8.8.8.8", "https://8.8.8.8"},
            {"javascript:alert(1)", ddg + "javascript%3Aalert%281%29"}, {"file:///etc/hosts", ddg + "file%3A%2F%2F%2Fetc%2Fhosts"},
            {"http://", ddg + "http%3A%2F%2F"}, {"a..com", ddg + "a..com"}, {".com", ddg + ".com"}, {"example.", ddg + "example."},
            {"नमस्ते", ddg + "%E0%A4%A8%E0%A4%AE%E0%A4%B8%E0%A5%8D%E0%A4%A4%E0%A5%87"}, {"xn--e1afmkfd.xn--p1ai", "https://xn--e1afmkfd.xn--p1ai"},
            {"example.com:99999999", ddg + "example.com%3A99999999"}, {"what is 2.0/3", ddg + "what+is+2.0%2F3"},
        };
        for (String[] t : typed) eq(t[1], UrlTools.toUrl(t[0], "duckduckgo"), "toUrl " + t[0]);
        eq(null, UrlTools.toUrl("   ", "google"), "empty");
        eq(null, UrlTools.toUrl(null, "google"), "null");
        eq("https://www.google.com/search?q=cat", UrlTools.toUrl("cat", "google"), "google");
        eq(ddg + "cat", UrlTools.toUrl("cat", "unknown"), "unknown engine");

        eq("evil.com", UrlTools.hostOf("https://bank.com@evil.com/x"), "user part is ignored");
        eq("evil.com", UrlTools.hostOf("https://evil.com\\@bank.com/"), "backslash trick");
        eq("evil.com", UrlTools.hostOf("https://EVIL.com.:443?a@b"), "dot, port, query");
        eq("[::1]", UrlTools.hostOf("http://[::1]:8080/"), "ipv6");
        eq(null, UrlTools.hostOf("file:///x"), "file");
        eq(null, UrlTools.hostOf("intent://x#Intent;end"), "intent");

        eq(true, UrlTools.needsUpgrade("http://example.com/"), "http internet");
        eq(true, UrlTools.needsUpgrade("HTTP://example.com/"), "HTTP capital letters");
        eq(false, UrlTools.needsUpgrade("https://example.com/"), "https");
        for (String local : new String[] {"192.168.0.1", "10.1.2.3", "172.16.0.1", "172.31.9.9", "127.0.0.1", "nas.local", "localhost"})
            eq(false, UrlTools.needsUpgrade("http://" + local + "/"), "local " + local);
        for (String pub : new String[] {"172.32.0.1", "11.0.0.1", "192.169.0.1", "10.evil.com", "192.168.1.1.evil.com", "localhost.evil.com"})
            eq(true, UrlTools.needsUpgrade("http://" + pub + "/"), "public " + pub);
        eq("https://a.com/x?y=:80", UrlTools.upgrade("http://a.com:80/x?y=:80"), "port 80");
        eq("https://a.com", UrlTools.upgrade("HTTP://a.com"), "no path");

        eq("https://a.com/?id=5&b=#h", UrlTools.stripTracking("https://a.com/?utm_source=x&id=5&fbclid=9&b=#h"), "strip");
        eq("https://a.com/p", UrlTools.stripTracking("https://a.com/p?utm_source=x"), "strip all");
        eq("https://a.com/p?a=1&&b", UrlTools.stripTracking("https://a.com/p?a=1&&b"), "keep exact");
        eq("https://a.com/#/?utm_x=1", UrlTools.stripTracking("https://a.com/#/?utm_x=1"), "fragment only");
        eq("https://a.com/?r=utm_source", UrlTools.stripTracking("https://a.com/?r=utm_source"), "value kept");

        eq("example.com", UrlTools.siteOf("a.b.example.com"), "site");
        eq("example.co.uk", UrlTools.siteOf("cdn.example.co.uk"), "site co.uk");
        eq("192.168.1.1", UrlTools.siteOf("192.168.1.1"), "site ip");
        eq("t.co", UrlTools.siteOf("t.co"), "short site");
        eq(true, UrlTools.newTabIsWanted("www.files.com", null, "https://dl.files.com/a"), "same site opens");
        eq(true, UrlTools.newTabIsWanted("files.com", "https://host.net/a#x", "https://host.net/a"), "tapped link opens");
        eq(false, UrlTools.newTabIsWanted("files.com", "https://host.net/a", "https://casino.example/"), "ad instead of link");
        eq(false, UrlTools.newTabIsWanted("files.com", null, "https://casino.example/"), "ad on empty space");
        eq(false, UrlTools.newTabIsWanted("files.com", null, "https://files.com.evil.net/"), "look-alike");
        eq(false, UrlTools.newTabIsWanted("files.com", null, "about:blank"), "blank tab");
        eq(false, UrlTools.newTabIsWanted(null, null, "https://a.com/"), "unknown opener");

        eq("a_b.pdf", UrlTools.safeFileName("a/b.pdf"), "slash");
        eq("_.._x", UrlTools.safeFileName("../../x"), "folders");
        eq("download", UrlTools.safeFileName("..."), "dots");
        eq("cod_gpj.apk", UrlTools.safeFileName("cod\u202Egpj.apk"), "hidden direction letter");
        StringBuilder big = new StringBuilder();
        for (int i = 0; i < 300; i++) big.append('a');
        eq(120, UrlTools.safeFileName(big + ".pdf").length(), "long name");

        FileInputStream in = new FileInputStream(a[0]);
        Blocklist list = Blocklist.read(in);
        in.close();
        eq(true, list.size() > 50000, "list size");
        for (String bad : new String[] {"doubleclick.net", "ad.doubleclick.net", "stats.g.doubleclick.net", "www.google-analytics.com", "pagead2.googlesyndication.com"})
            eq(true, list.blocks(bad), "blocks " + bad);
        for (String good : new String[] {"example.com", "www.google.com", "github.com", "raw.githubusercontent.com", "www.youtube.com", "i.ytimg.com",
            "googlevideo.com", "fonts.gstatic.com", "cdn.jsdelivr.net", "cdnjs.cloudflare.com", "duckduckgo.com", "en.wikipedia.org", "accounts.google.com",
            "www.irctc.co.in", "onlinesbi.sbi", "com", ""})
            eq(false, list.blocks(good), "allows " + good);
        eq(false, list.blocks(null), "null host");
        eq(false, Blocklist.empty().blocks("doubleclick.net"), "empty list");
        try { Blocklist.read(new ByteArrayInputStream(new byte[20])); eq("error", "none", "broken file"); }
        catch (IOException ok) { passed++; }

        long start = System.nanoTime();
        int n = 0;
        for (int i = 0; i < 200000; i++) if (list.blocks("assets" + i + ".cdn.example.com")) n++;
        System.out.println("One lookup: " + (System.nanoTime() - start) / 200000 + " ns (" + n + " matches)");
        System.out.println(passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
