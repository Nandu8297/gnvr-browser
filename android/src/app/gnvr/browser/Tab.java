package app.gnvr.browser;

import android.os.Bundle;
import android.webkit.WebView;
import java.util.concurrent.atomic.AtomicInteger;

/** One browser tab. Its page view is only created when the tab is really opened. */
final class Tab {
    WebView web;                                             // null while the tab is asleep
    Bundle savedState;                                       // back/forward list of a sleeping tab
    String url;                                              // address of the page
    String title = "";                                       // title of the page
    boolean desktop;                                         // true when "Desktop site" is on
    boolean child;                                           // opened from another page or app
    boolean waiting;                                         // a new tab that is not approved yet
    String openerHost;                                       // site that wants to open this tab
    String tappedLink;                                       // link under the finger at that moment
    boolean failed;                                          // the page could not be loaded
    int progress = 100;                                      // loading progress, 0 to 100
    long lastUsed;                                           // to find the tab not used for longest
    String upgradedUrl;                                      // the http address we last changed to https
    long upgradedAt;                                         // when we changed it
    volatile String pageHost;                                // host of the page, also read by network threads
    final AtomicInteger blocked = new AtomicInteger();       // how many ads and trackers were stopped

    Tab(String url) { this.url = url; }
}
