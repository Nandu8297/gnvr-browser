package app.gnvr.browser;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Saves settings, bookmarks, history and open tabs on the phone only. Nothing is sent anywhere. */
final class Store {
    static final int MAX_HISTORY = 500;                      // older pages are dropped after this many

    /** One saved page: its title and address. */
    static final class Page {
        final String title, url;
        Page(String title, String url) {
            this.title = title == null || title.trim().isEmpty() ? url : title;
            this.url = url;
        }
    }

    private final SharedPreferences prefs;                   // Android's small private settings file

    Store(Context c) { prefs = c.getSharedPreferences("gnvr", Context.MODE_PRIVATE); }

    String engine() { return prefs.getString("engine", "duckduckgo"); }
    void setEngine(String id) { prefs.edit().putString("engine", id).apply(); }

    boolean blockAds() { return prefs.getBoolean("blockAds", true); }
    void setBlockAds(boolean on) { prefs.edit().putBoolean("blockAds", on).apply(); }

    boolean blockNewTabs() { return prefs.getBoolean("blockNewTabs", true); }
    void setBlockNewTabs(boolean on) { prefs.edit().putBoolean("blockNewTabs", on).apply(); }

    boolean startFresh() { return prefs.getBoolean("startFresh", false); }
    void setStartFresh(boolean on) { prefs.edit().putBoolean("startFresh", on).apply(); }

    int textZoom() { return prefs.getInt("textZoom", 100); }
    void setTextZoom(int percent) { prefs.edit().putInt("textZoom", percent).apply(); }

    /** Sites where the user switched the blocker off. A copy is returned because Android's set is read-only. */
    Set<String> allowedSites() {
        return new HashSet<String>(prefs.getStringSet("allowedSites", Collections.<String>emptySet()));
    }
    void setSiteAllowed(String host, boolean allowed) {
        Set<String> sites = allowedSites();
        if (allowed) sites.add(host); else sites.remove(host);
        prefs.edit().putStringSet("allowedSites", sites).apply();
    }

    List<Page> bookmarks() { return readPages("bookmarks"); }
    List<Page> history() { return readPages("history"); }
    List<Page> tabs() { return readPages("tabs"); }
    int currentTab() { return prefs.getInt("currentTab", 0); }

    void saveTabs(List<Page> pages, int current) {
        prefs.edit().putString("tabs", toJson(pages)).putInt("currentTab", current).apply();
    }

    boolean isBookmarked(String url) {
        for (Page p : bookmarks()) if (p.url.equals(url)) return true;
        return false;
    }

    /** Adds the bookmark, or removes it if it was already there. Returns true when it was added. */
    boolean toggleBookmark(String title, String url) {
        List<Page> list = bookmarks();
        boolean removed = removeUrl(list, url);
        if (!removed) list.add(0, new Page(title, url));
        prefs.edit().putString("bookmarks", toJson(list)).apply();
        return !removed;
    }

    /** Puts the page at the top of the history. The same page is never listed twice. */
    void addHistory(String title, String url) {
        List<Page> list = history();
        removeUrl(list, url);
        list.add(0, new Page(title, url));
        while (list.size() > MAX_HISTORY) list.remove(list.size() - 1);
        prefs.edit().putString("history", toJson(list)).apply();
    }

    void removeHistory(String url) {
        List<Page> list = history();
        removeUrl(list, url);
        prefs.edit().putString("history", toJson(list)).apply();
    }

    void clearHistory() { prefs.edit().remove("history").remove("tabs").remove("currentTab").apply(); }

    private static boolean removeUrl(List<Page> list, String url) {
        boolean removed = false;
        for (int i = list.size() - 1; i >= 0; i--) {         // backwards, so removing is safe
            if (list.get(i).url.equals(url)) { list.remove(i); removed = true; }
        }
        return removed;
    }

    private List<Page> readPages(String key) {
        List<Page> pages = new ArrayList<Page>();
        try {
            JSONArray array = new JSONArray(prefs.getString(key, "[]"));
            for (int i = 0; i < array.length(); i++) {
                JSONObject o = array.getJSONObject(i);
                pages.add(new Page(o.optString("t"), o.getString("u")));
            }
        } catch (JSONException damaged) {
            pages.clear();                                   // a damaged list becomes empty, not a crash
        }
        return pages;
    }

    private static String toJson(List<Page> pages) {
        JSONArray array = new JSONArray();
        try {
            for (Page p : pages) array.put(new JSONObject().put("t", p.title).put("u", p.url));
        } catch (JSONException impossible) {
            throw new AssertionError(impossible);
        }
        return array.toString();
    }
}
