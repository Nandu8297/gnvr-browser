package app.gnvr.browser;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.net.Uri;
import android.net.http.SslError;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.os.SystemClock;
import android.print.PrintAttributes;
import android.print.PrintManager;
import android.text.InputType;
import android.text.format.Formatter;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.webkit.DownloadListener;
import android.webkit.GeolocationPermissions;
import android.webkit.HttpAuthHandler;
import android.webkit.PermissionRequest;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.ServiceWorkerClient;
import android.webkit.ServiceWorkerController;
import android.webkit.SslErrorHandler;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebStorage;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;
import java.io.ByteArrayInputStream;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** The browser screen: address bar, page, bottom buttons, tabs and all security rules. */
public class BrowserActivity extends Activity {
    static final String HOME = "file:///android_asset/start.html";   // start page inside the app
    private static final int MAX_LIVE_TABS = 4;              // more open pages than this are put to sleep
    private static final int NOTICE_TIME = 8000;             // a "blocked" message stays for 8 seconds
    private static final int REQ_FILE = 1, REQ_SITE_PERMISSION = 2, REQ_LOCATION = 3;
    private static boolean freshStartDone;                   // "Start fresh" runs once per process

    private static List<Store.Page> privateTabs = Collections.emptyList();   // only in memory, never saved

    private Store store;                                     // settings, bookmarks, history
    private final List<Tab> tabs = new ArrayList<Tab>();     // every open tab
    private Tab current;                                     // the tab on screen

    private FrameLayout pageArea;                            // where the web page is shown
    private EditText address;                                // address and search field
    private ImageButton security, reload, back, forward;     // buttons that change with the page
    private TextView tabCount;                               // number in the small square
    private ProgressBar progress;                            // thin loading line
    private LinearLayout topBar, bottomBar, findBar;         // the three bars
    private EditText findField;                              // text field of "Find in page"
    private TextView findResult;                             // for example "2/9"

    private LinearLayout notice;                             // the message "New tab blocked"
    private TextView noticeText;
    private Runnable noticeAction;                           // what its Open button does
    private Tab popup;                                       // a new tab that waits for a decision
    private final Runnable noticeEnd = new Runnable() {      // runs when the message time is over
        @Override public void run() { hideNotice(); dropPopup(); }
    };

    private View fullscreenView;                             // a video that fills the screen
    private WebChromeClient.CustomViewCallback fullscreenCallback;
    private ValueCallback<Uri[]> fileCallback;               // waits for the file the user picks
    private PermissionRequest waitingPermission;             // waits for Android's camera/mic answer
    private String waitingGeoOrigin;                         // waits for Android's location answer
    private GeolocationPermissions.Callback waitingGeo;

    // These are read by network threads too, so they are replaced as a whole and never edited.
    private volatile boolean blockAds;
    private volatile Set<String> allowedSites = Collections.emptySet();
    private volatile Set<String> httpAllowed = Collections.emptySet();
    private volatile Set<String> openedAnyway = Collections.emptySet();   // blocked hosts the user opened

    /** PrivateActivity changes this to true. */
    boolean isPrivate() { return false; }

    // ------------------------------------------------------------------ start and stop

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        store = new Store(this);
        blockAds = store.blockAds();
        allowedSites = store.allowedSites();
        if (isPrivate()) {                                   // no screenshots of private tabs
            getWindow().setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE);
        } else if (!freshStartDone && store.startFresh()) {
            clearEverything();                               // the user wants a clean start every time
        }
        freshStartDone = true;
        buildScreen();
        filterServiceWorkers();
        CookieManager.getInstance().setAcceptCookie(true);   // needed for logins; third party ones are off
        for (Store.Page p : isPrivate() ? privateTabs : store.tabs()) {   // bring back the open tabs
            Tab t = new Tab(p.url);
            t.title = p.title;
            tabs.add(t);
        }
        String link = saved == null ? linkFrom(getIntent()) : null;
        if (link != null) openTab(link).child = true;
        else if (tabs.isEmpty()) openTab(HOME);
        else show(tabs.get(Math.max(0, Math.min(store.currentTab(), tabs.size() - 1))));
    }

    @Override protected void onNewIntent(Intent intent) {    // another app opened a link with Gnvr
        super.onNewIntent(intent);
        setIntent(intent);
        String link = linkFrom(intent);
        if (link != null) openTab(link).child = true;
    }

    /** Only normal web links are accepted from other apps. */
    private static String linkFrom(Intent intent) {
        if (intent == null || !Intent.ACTION_VIEW.equals(intent.getAction())) return null;
        String url = intent.getDataString();
        return UrlTools.hostOf(url) != null ? url : null;
    }

    @Override protected void onResume() {
        super.onResume();
        if (current != null && current.web != null) current.web.onResume();
    }

    @Override protected void onPause() {
        if (current != null && current.web != null) current.web.onPause();   // saves battery
        saveTabs();
        CookieManager.getInstance().flush();                 // write logins to storage now
        super.onPause();
    }

    @Override protected void onDestroy() {
        if (fileCallback != null) { fileCallback.onReceiveValue(null); fileCallback = null; }
        pageArea.removeCallbacks(noticeEnd);
        dropPopup();
        for (Tab t : tabs) destroyWeb(t);
        boolean endPrivate = isPrivate() && isFinishing();
        if (endPrivate) {
            clearWebData();
            ((App) getApplication()).deletePrivateData();
        }
        super.onDestroy();
        if (endPrivate) android.os.Process.killProcess(android.os.Process.myPid());  // clears its memory
    }

    private void saveTabs() {
        List<Store.Page> pages = new ArrayList<Store.Page>();
        for (Tab t : tabs) if (isHome(t.url) || isWeb(t.url)) pages.add(new Store.Page(t.title, t.url));
        if (isPrivate()) privateTabs = pages;                // private tabs are never written down
        else store.saveTabs(pages, Math.max(0, tabs.indexOf(current)));
    }

    private void clearWebData() {
        CookieManager.getInstance().removeAllCookies(null);
        CookieManager.getInstance().flush();
        WebStorage.getInstance().deleteAllData();            // data that sites saved on the phone
        GeolocationPermissions.getInstance().clearAll();
        WebView w = new WebView(this);
        w.clearCache(true);                                  // saved pictures and files
        w.clearSslPreferences();
        w.destroy();
    }

    private void clearEverything() {
        clearWebData();
        store.clearHistory();
    }

    // ------------------------------------------------------------------ screen

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private ImageButton button(int icon, String label, View.OnClickListener action) {
        ImageButton b = new ImageButton(this);
        b.setImageResource(icon);
        b.setContentDescription(label);                      // read aloud by screen readers
        b.setScaleType(ImageView.ScaleType.CENTER);
        b.setImageTintList(ColorStateList.valueOf(getColor(R.color.text)));
        android.util.TypedValue ripple = new android.util.TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, ripple, true);
        b.setBackgroundResource(ripple.resourceId);
        b.setOnClickListener(action);
        return b;
    }

    private EditText field(String hint) {
        EditText e = new EditText(this);
        e.setSingleLine(true);
        e.setHint(hint);
        e.setTextColor(getColor(R.color.text));
        e.setHintTextColor(getColor(R.color.muted));
        e.setTextSize(16);
        e.setSelectAllOnFocus(true);
        e.setBackgroundResource(R.drawable.field);
        e.setPadding(dp(16), 0, dp(16), 0);
        return e;
    }

    private void buildScreen() {
        int barColor = getColor(isPrivate() ? R.color.bar_private : R.color.bar);
        getWindow().setStatusBarColor(barColor);
        getWindow().setNavigationBarColor(barColor);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(barColor);

        topBar = new LinearLayout(this);                     // security, address, reload
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        security = button(R.drawable.ic_search, "Site security", new View.OnClickListener() {
            @Override public void onClick(View v) { showSiteInfo(); }
        });
        topBar.addView(security, new LinearLayout.LayoutParams(dp(48), dp(52)));
        address = field(isPrivate() ? "Search or type address (private)" : "Search or type address");
        address.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        int noLearning = isPrivate() ? 0x1000000 : 0;        // asks the keyboard not to remember words
        address.setImeOptions(EditorInfo.IME_ACTION_GO | EditorInfo.IME_FLAG_NO_FULLSCREEN | noLearning);
        address.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int action, KeyEvent key) {
                if (key != null && key.getAction() != KeyEvent.ACTION_DOWN) return true;   // act only once
                go(address.getText().toString());
                return true;
            }
        });
        address.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View v, boolean focused) { updateAddress(); }
        });
        topBar.addView(address, new LinearLayout.LayoutParams(0, dp(44), 1));
        reload = button(R.drawable.ic_reload, "Reload", new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (current == null || current.web == null) return;
                if (current.progress < 100) current.web.stopLoading(); else current.web.reload();
            }
        });
        topBar.addView(reload, new LinearLayout.LayoutParams(dp(48), dp(52)));
        root.addView(topBar, new LinearLayout.LayoutParams(-1, dp(56)));   // -1 means full width

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        root.addView(progress, new LinearLayout.LayoutParams(-1, dp(3)));

        pageArea = new FrameLayout(this);
        pageArea.setFocusableInTouchMode(true);              // can take the focus away from the address
        FrameLayout stack = new FrameLayout(this);           // the message lies on top of the page
        stack.addView(pageArea, new FrameLayout.LayoutParams(-1, -1));
        buildNotice();
        stack.addView(notice, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        root.addView(stack, new LinearLayout.LayoutParams(-1, 0, 1));

        buildFindBar();
        root.addView(findBar, new LinearLayout.LayoutParams(-1, dp(56)));

        bottomBar = new LinearLayout(this);                  // back, forward, home, tabs, menu
        bottomBar.setGravity(Gravity.CENTER_VERTICAL);
        back = button(R.drawable.ic_back, "Back", new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (current != null && current.web != null && current.web.canGoBack()) current.web.goBack();
            }
        });
        forward = button(R.drawable.ic_forward, "Forward", new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (current != null && current.web != null && current.web.canGoForward()) current.web.goForward();
            }
        });
        ImageButton home = button(R.drawable.ic_home, "Home", new View.OnClickListener() {
            @Override public void onClick(View v) { if (current != null) navigate(current, HOME); }
        });
        tabCount = new TextView(this);
        tabCount.setGravity(Gravity.CENTER);
        tabCount.setTextColor(getColor(R.color.text));
        tabCount.setTextSize(12);
        tabCount.setBackgroundResource(R.drawable.tab_box);
        FrameLayout tabButton = new FrameLayout(this);
        tabButton.addView(tabCount, new FrameLayout.LayoutParams(dp(26), dp(24), Gravity.CENTER));
        tabButton.setFocusable(true);
        tabButton.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showTabs(); }
        });
        ImageButton menu = button(R.drawable.ic_more, "Menu", new View.OnClickListener() {
            @Override public void onClick(View v) { showMenu(); }
        });
        for (View v : new View[] {back, forward, home, tabButton, menu}) {
            bottomBar.addView(v, new LinearLayout.LayoutParams(0, dp(52), 1));   // equal widths
        }
        root.addView(bottomBar, new LinearLayout.LayoutParams(-1, dp(52)));
        setContentView(root);
    }

    private void buildNotice() {
        notice = new LinearLayout(this);
        notice.setGravity(Gravity.CENTER_VERTICAL);
        notice.setBackgroundColor(getColor(R.color.field));
        notice.setVisibility(View.GONE);
        notice.setClickable(true);                           // taps here do not reach the page below
        noticeText = new TextView(this);
        noticeText.setTextColor(getColor(R.color.text));
        noticeText.setTextSize(14);
        noticeText.setMaxLines(2);
        noticeText.setPadding(dp(16), dp(10), dp(8), dp(10));
        notice.addView(noticeText, new LinearLayout.LayoutParams(0, -2, 1));
        TextView open = new TextView(this);
        open.setText("Open");
        open.setTextColor(getColor(R.color.accent));
        open.setTextSize(15);
        open.setGravity(Gravity.CENTER);
        open.setFocusable(true);
        open.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Runnable action = noticeAction;
                hideNotice();
                if (action != null) action.run();
            }
        });
        notice.addView(open, new LinearLayout.LayoutParams(dp(72), dp(52)));
        notice.addView(button(R.drawable.ic_close, "Close message", new View.OnClickListener() {
            @Override public void onClick(View v) { noticeEnd.run(); }
        }), new LinearLayout.LayoutParams(dp(48), dp(52)));
    }

    private void showNotice(String text, Runnable open) {
        pageArea.removeCallbacks(noticeEnd);                 // restart the 8 seconds
        noticeText.setText(text);
        noticeAction = open;
        notice.setVisibility(View.VISIBLE);
        pageArea.postDelayed(noticeEnd, NOTICE_TIME);
    }

    private void hideNotice() {
        pageArea.removeCallbacks(noticeEnd);
        noticeAction = null;
        notice.setVisibility(View.GONE);
    }

    private void buildFindBar() {
        findBar = new LinearLayout(this);
        findBar.setGravity(Gravity.CENTER_VERTICAL);
        findBar.setPadding(dp(8), 0, 0, 0);
        findBar.setVisibility(View.GONE);                    // hidden until chosen in the menu
        findField = field("Find in page");
        findField.setInputType(InputType.TYPE_CLASS_TEXT);
        findField.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(android.text.Editable s) {
                if (current != null && current.web != null) current.web.findAllAsync(s.toString());
            }
        });
        findBar.addView(findField, new LinearLayout.LayoutParams(0, dp(42), 1));
        findResult = new TextView(this);
        findResult.setTextColor(getColor(R.color.muted));
        findResult.setGravity(Gravity.CENTER);
        findBar.addView(findResult, new LinearLayout.LayoutParams(dp(56), -2));
        ImageButton up = button(R.drawable.ic_back, "Previous match", new View.OnClickListener() {
            @Override public void onClick(View v) { if (current != null && current.web != null) current.web.findNext(false); }
        });
        ImageButton down = button(R.drawable.ic_forward, "Next match", new View.OnClickListener() {
            @Override public void onClick(View v) { if (current != null && current.web != null) current.web.findNext(true); }
        });
        ImageButton close = button(R.drawable.ic_close, "Close find", new View.OnClickListener() {
            @Override public void onClick(View v) { closeFind(); }
        });
        for (View v : new View[] {up, down, close}) findBar.addView(v, new LinearLayout.LayoutParams(dp(44), dp(52)));
    }

    private void closeFind() {
        findBar.setVisibility(View.GONE);
        findField.setText("");
        if (current != null && current.web != null) current.web.clearMatches();
        hideKeyboard();
    }

    private void hideKeyboard() {
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        imm.hideSoftInputFromWindow(pageArea.getWindowToken(), 0);
        pageArea.requestFocus();
    }

    private void toast(String text) { Toast.makeText(this, text, Toast.LENGTH_LONG).show(); }

    private AlertDialog.Builder dialog(String title, String message) {
        return new AlertDialog.Builder(this).setTitle(title).setMessage(message);
    }

    /** Shows a dialog only while the screen still exists. This avoids a well known crash. */
    private void showSafely(AlertDialog.Builder b) {
        if (!isFinishing() && !isDestroyed()) b.show();
    }

    // ------------------------------------------------------------------ updating the bars

    private static boolean isHome(String url) { return url != null && url.startsWith(HOME); }

    private static boolean isWeb(String url) { return UrlTools.hostOf(url) != null; }

    private void updateAddress() {
        if (current == null) return;
        String url = current.url;
        if (address.hasFocus()) {                            // editing: show the whole address
            String full = isHome(url) || url == null ? "" : url;
            if (!full.contentEquals(address.getText())) address.setText(full);
            address.selectAll();
        } else {                                             // reading: the site name matters most
            String host = UrlTools.hostOf(url);
            address.setText(host == null ? "" : host);
        }
    }

    private void updateBars() {
        if (current == null) return;
        if (!address.hasFocus()) updateAddress();            // do not disturb typing
        boolean secure = current.url != null && current.url.startsWith("https://");
        boolean unsafe = isWeb(current.url) && !secure;
        security.setImageResource(secure ? R.drawable.ic_lock : unsafe ? R.drawable.ic_warning : R.drawable.ic_search);
        security.setImageTintList(ColorStateList.valueOf(getColor(unsafe ? R.color.danger : R.color.text)));
        boolean loading = current.progress < 100;
        progress.setVisibility(loading ? View.VISIBLE : View.INVISIBLE);
        progress.setProgress(current.progress);
        reload.setImageResource(loading ? R.drawable.ic_close : R.drawable.ic_reload);
        reload.setContentDescription(loading ? "Stop" : "Reload");
        boolean canBack = current.web != null && current.web.canGoBack();
        boolean canForward = current.web != null && current.web.canGoForward();
        back.setAlpha(canBack ? 1f : 0.35f);
        forward.setAlpha(canForward ? 1f : 0.35f);
        tabCount.setText(String.valueOf(tabs.size()));
        ((View) tabCount.getParent()).setContentDescription(tabs.size() + " tabs");
    }

    // ------------------------------------------------------------------ tabs

    private Tab openTab(String url) {
        Tab t = new Tab(url);
        int at = current == null ? tabs.size() : tabs.indexOf(current) + 1;
        tabs.add(Math.min(Math.max(at, 0), tabs.size()), t); // next to the tab you are in
        show(t);
        return t;
    }

    private void show(Tab t) {
        if (fullscreenView != null) leaveFullscreen();
        if (findBar.getVisibility() == View.VISIBLE) closeFind();
        if (current != null && current != t && current.web != null) current.web.onPause();
        current = t;
        t.lastUsed = SystemClock.elapsedRealtime();
        if (t.web == null) {                                 // the tab was asleep or is new
            createWeb(t);
            boolean restored = t.savedState != null && t.web.restoreState(t.savedState) != null;
            t.savedState = null;
            if (!restored) navigate(t, t.url == null ? HOME : t.url);
        }
        pageArea.removeAllViews();
        pageArea.addView(t.web, new FrameLayout.LayoutParams(-1, -1));
        t.web.onResume();
        hideKeyboard();
        sleepOldTabs();
        updateAddress();
        updateBars();
    }

    /** Keeps the phone fast: only a few pages stay in memory, others remember their state. */
    private void sleepOldTabs() {
        while (true) {
            int live = 0;
            Tab oldest = null;
            for (Tab t : tabs) {
                if (t.web == null) continue;
                live++;
                if (t != current && (oldest == null || t.lastUsed < oldest.lastUsed)) oldest = t;
            }
            if (live <= MAX_LIVE_TABS || oldest == null) return;
            Bundle state = new Bundle();
            if (oldest.web.saveState(state) != null) oldest.savedState = state;
            destroyWeb(oldest);
        }
    }

    /** Throws away a new tab that was not approved. */
    private void dropPopup() {
        if (popup == null) return;
        final Tab old = popup;
        popup = null;
        destroyWeb(old);
    }

    /** Puts an approved new tab next to the page that opened it. */
    private void acceptPopup(Tab child) {
        hideNotice();
        child.waiting = false;
        if (popup == child) popup = null;
        tabs.add(current == null ? tabs.size() : tabs.indexOf(current) + 1, child);
        show(child);
    }

    /** Checks the first address of a new tab. Returns true when the tab may open. */
    private boolean checkPopup(final Tab child, final String url) {
        if (child != popup) return false;                    // already thrown away
        String real = url.startsWith("blob:") ? url.substring(5) : url;   // a file made by a page names its site
        if (UrlTools.newTabIsWanted(child.openerHost, child.tappedLink, real) && !isBadPage(url)) {
            acceptPopup(child);
            return true;
        }
        String host = UrlTools.hostOf(url);
        showNotice("New tab blocked" + (host == null ? "" : ": " + host), new Runnable() {
            @Override public void run() {
                if (child != popup || child.web == null) return;
                allowBadPage(url);
                acceptPopup(child);
                if (isWeb(url)) navigate(child, url);
            }
        });
        return false;
    }

    /** True when the page itself is on the list of ad and malware hosts. */
    private boolean isBadPage(String url) {
        String host = UrlTools.hostOf(url);
        return blockAds && host != null && !openedAnyway.contains(host) && !allowedSites.contains(host)
            && ((App) getApplication()).blocklist().blocks(host);
    }

    private void allowBadPage(String url) {
        String host = UrlTools.hostOf(url);
        if (host == null) return;
        Set<String> copy = new HashSet<String>(openedAnyway);
        copy.add(host);                                      // remembered only until the app closes
        openedAnyway = copy;
    }

    private void closeTab(Tab t) {
        int index = tabs.indexOf(t);
        if (index < 0) return;
        tabs.remove(index);
        destroyWeb(t);
        if (t != current) { updateBars(); return; }
        current = null;
        int next = t.child ? index - 1 : index;              // a child tab returns to its parent
        if (!tabs.isEmpty()) show(tabs.get(Math.max(0, Math.min(next, tabs.size() - 1))));
        else if (isPrivate()) finishAndRemoveTask();         // last private tab closed: delete everything
        else openTab(HOME);
    }

    private void destroyWeb(Tab t) {
        if (t.web == null) return;
        WebView w = t.web;
        t.web = null;                                        // first forget it, so nobody uses it again
        t.progress = 100;
        pageArea.removeView(w);
        w.stopLoading();
        w.destroy();
    }

    private void go(String typed) {
        String url = UrlTools.toUrl(typed, store.engine());
        hideKeyboard();
        if (url != null && current != null) navigate(current, url);
    }

    /** The one place that starts loading an address, so the safety rules always apply. */
    private void navigate(Tab t, String url) {
        if (t.web == null) return;
        if (isHome(url)) {
            t.web.loadUrl(HOME + "#e=" + store.engine());    // tell the page which search engine to use
            return;
        }
        String clean = UrlTools.stripTracking(url);
        if (mustUpgrade(clean)) {
            loadUpgraded(t, clean);
        } else {
            t.web.loadUrl(clean);
        }
    }

    private boolean mustUpgrade(String url) {
        return UrlTools.needsUpgrade(url) && !httpAllowed.contains(UrlTools.hostOf(url));
    }

    private void loadUpgraded(Tab t, String httpUrl) {
        long now = SystemClock.elapsedRealtime();
        if (httpUrl.equals(t.upgradedUrl) && now - t.upgradedAt < 10000) {
            t.upgradedUrl = null;                            // the site sends us back to http: ask the user
            askInsecure(t, httpUrl);
            return;
        }
        t.upgradedUrl = httpUrl;
        t.upgradedAt = now;
        t.web.loadUrl(UrlTools.upgrade(httpUrl));
    }

    private void askInsecure(final Tab t, final String httpUrl) {
        final String host = UrlTools.hostOf(httpUrl);
        showSafely(dialog("This site is not secure",
                host + " does not offer a secure (HTTPS) connection. Other people on the network could read or "
                + "change this page. Do not type passwords or card numbers there.")
            .setPositiveButton("Go back", null)
            .setNegativeButton("Open anyway", new DialogInterface.OnClickListener() {
                @Override public void onClick(DialogInterface d, int which) {
                    Set<String> copy = new HashSet<String>(httpAllowed);
                    copy.add(host);                          // remembered only until the app closes
                    httpAllowed = copy;
                    if (t.web != null) t.web.loadUrl(httpUrl);
                }
            }));
    }

    // ------------------------------------------------------------------ the web page

    private void createWeb(final Tab t) {
        final WebView w = new WebView(this);
        t.web = w;
        w.setBackgroundColor(isHome(t.url) ? getColor(R.color.bar) : Color.WHITE);
        WebSettings s = w.getSettings();
        s.setJavaScriptEnabled(true);                        // almost every website needs it
        s.setDomStorageEnabled(true);                        // storage that websites use
        s.setDatabaseEnabled(true);
        s.setAllowFileAccess(false);                         // websites cannot read files on the phone
        s.setAllowContentAccess(false);
        s.setAllowFileAccessFromFileURLs(false);
        s.setAllowUniversalAccessFromFileURLs(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);   // no http parts in https pages
        s.setJavaScriptCanOpenWindowsAutomatically(false);   // no pop-ups without a tap
        s.setSupportMultipleWindows(true);                   // links for a new window open a new tab
        s.setMediaPlaybackRequiresUserGesture(true);         // no surprise sound
        s.setBuiltInZoomControls(true);                      // zoom with two fingers
        s.setDisplayZoomControls(false);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setTextZoom(store.textZoom());
        s.setGeolocationEnabled(true);                       // a site must still ask first
        applyDesktop(t);
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, false);   // stops tracking between sites
        w.setWebViewClient(new PageClient(t));
        w.setWebChromeClient(new PageChrome(t));
        w.setFindListener(new WebView.FindListener() {
            @Override public void onFindResultReceived(int active, int count, boolean done) {
                findResult.setText(count == 0 ? "0" : (active + 1) + "/" + count);
            }
        });
        w.setDownloadListener(new DownloadListener() {
            @Override public void onDownloadStart(String url, String agent, String disposition, String mime, long size) {
                if (t.waiting) return;                       // a hidden new tab may not download
                askDownload(url, agent, disposition, mime, size);
                closeIfBlank(t);
            }
        });
        w.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) { return showLinkMenu(w); }
        });
    }

    /** A link for a new window sometimes only starts a download. Then the empty tab is closed again. */
    private void closeIfBlank(final Tab t) {
        if (!t.child || !"about:blank".equals(t.url)) return;
        pageArea.post(new Runnable() {                       // after the page has finished this step
            @Override public void run() { if (tabs.size() > 1) closeTab(t); }
        });
    }

    private void applyDesktop(Tab t) {
        WebSettings s = t.web.getSettings();
        s.setUserAgentString(null);                          // null restores the normal name
        if (t.desktop) {
            String mobile = s.getUserAgentString();
            s.setUserAgentString(mobile.replaceFirst("\\(Linux; Android[^)]*\\)", "(X11; Linux x86_64)")
                .replace(" Mobile ", " "));
        }
    }

    /** An empty answer that is sent instead of an ad. */
    private static WebResourceResponse emptyAnswer(int code, String reason, String text) {
        return new WebResourceResponse("text/plain", "utf-8", code, reason,
            new HashMap<String, String>(), new ByteArrayInputStream(text.getBytes()));
    }

    /** Service workers load things in the background of a site, so they need the ad list as well. */
    private void filterServiceWorkers() {
        final App app = (App) getApplication();
        ServiceWorkerController.getInstance().setServiceWorkerClient(new ServiceWorkerClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebResourceRequest request) {
                boolean stop = blockAds && app.blocklist().blocks(UrlTools.hostOf(request.getUrl().toString()));
                return stop ? emptyAnswer(403, "Blocked", "") : null;
            }
        });
    }

    /** Decides what a page may load and where it may go. */
    private final class PageClient extends WebViewClient {
        private final Tab t;
        PageClient(Tab t) { this.t = t; }

        // Android 7+ calls this one. The compile library is older, so there is no @Override here.
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest r) {
            String url = r.getUrl().toString();
            String scheme = String.valueOf(r.getUrl().getScheme()).toLowerCase(java.util.Locale.ROOT);
            if (!r.isForMainFrame()) {                       // a frame inside the page
                return !(scheme.equals("http") || scheme.equals("https") || scheme.equals("about")
                    || scheme.equals("blob") || scheme.equals("data") || scheme.equals("javascript"));
            }
            if (t.waiting) {                                 // first address of a new tab
                if (url.equals("about:blank")) return false; // the real address comes later
                if (!checkPopup(t, url)) return true;
            }
            if (isBadPage(url) && !allowedSites.contains(UrlTools.hostOf(t.url))) {                            // the page tries to send you to an ad
                final String bad = url;
                if (t == current) showNotice("Ad page blocked: " + UrlTools.hostOf(url), new Runnable() {
                    @Override public void run() {
                        allowBadPage(bad);
                        navigate(t, bad);
                    }
                });
                return true;
            }
            if (scheme.equals("http") || scheme.equals("https")) {
                t.pageHost = UrlTools.hostOf(url);           // redirects only pass through here
                if (mustUpgrade(url)) { loadUpgraded(t, url); return true; }
                if (r.hasGesture() && !r.isRedirect()) {     // a link the user tapped
                    String clean = UrlTools.stripTracking(url);
                    if (!clean.equals(url)) { view.loadUrl(clean); return true; }
                }
                return false;                                // normal page, let it load
            }
            if (scheme.equals("about") || scheme.equals("blob") || scheme.equals("javascript")) return false;
            if (scheme.equals("file")) return !isHome(url);  // only our own start page
            if (scheme.equals("data") || scheme.equals("content")) return true;
            if (r.hasGesture()) askOpenApp(t, url);          // mailto:, tel:, other apps
            return true;
        }

        // Runs on a network thread for every file of every page, so it must be quick.
        @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest r) {
            String url = r.getUrl().toString();
            String host = UrlTools.hostOf(url);
            if (r.isForMainFrame()) {
                t.pageHost = host;
                t.blocked.set(0);                            // new page, count from zero
                if (mustUpgrade(url)) {                      // safety net, for example for http forms
                    return emptyAnswer(403, "Blocked", "Gnvr blocked an insecure page: " + url);
                }
                return null;                                 // null means: load it normally
            }
            String page = t.pageHost;
            if (!blockAds || host == null || host.equals(page)) return null;
            if (page != null && allowedSites.contains(page)) return null;
            if (!((App) getApplication()).blocklist().blocks(host)) return null;
            t.blocked.incrementAndGet();
            return emptyAnswer(403, "Blocked", "");
        }

        @Override public void onPageStarted(WebView view, String url, android.graphics.Bitmap icon) {
            if (t.waiting && isWeb(url) && !checkPopup(t, url)) {   // safety net, normally checked earlier
                view.stopLoading();
                return;
            }
            t.url = url;
            t.pageHost = UrlTools.hostOf(url);
            t.title = "";
            t.failed = false;
            t.progress = 5;
            view.setBackgroundColor(isHome(url) ? getColor(R.color.bar) : Color.WHITE);
            if (t == current) updateBars();
        }

        @Override public void onPageFinished(WebView view, String url) {
            t.url = url;
            t.progress = 100;
            if (view.getTitle() != null) t.title = view.getTitle();
            if (!isPrivate() && !t.failed && isWeb(url)) store.addHistory(t.title, url);
            if (t == current) updateBars();
        }

        @Override public void doUpdateVisitedHistory(WebView view, String url, boolean isReload) {
            t.url = url;                                     // sites that change page without loading
            if (t == current) updateBars();
        }

        @Override public void onReceivedError(WebView view, WebResourceRequest r, WebResourceError error) {
            if (!r.isForMainFrame()) return;
            t.failed = true;                                 // do not put this page in the history
            if (t.upgradedUrl == null) return;
            String failed = r.getUrl().toString();
            if (failed.equals(UrlTools.upgrade(t.upgradedUrl)) && SystemClock.elapsedRealtime() - t.upgradedAt < 120000) {
                String http = t.upgradedUrl;                 // https did not work for this site
                t.upgradedUrl = null;
                askInsecure(t, http);
            }
        }

        @Override public void onReceivedSslError(WebView view, SslErrorHandler handler, SslError error) {
            handler.cancel();                                // never continue with a bad certificate
            String bad = UrlTools.hostOf(error.getUrl());
            if (bad == null || !bad.equals(t.pageHost)) return;   // only a small part of the page failed
            t.failed = true;
            if (t.upgradedUrl != null && bad.equals(UrlTools.hostOf(t.upgradedUrl))) {
                String http = t.upgradedUrl;                 // an old http site without real https
                t.upgradedUrl = null;
                askInsecure(t, http);
                return;
            }
            String why;
            switch (error.getPrimaryError()) {
                case SslError.SSL_EXPIRED: why = "Its security certificate has expired."; break;
                case SslError.SSL_IDMISMATCH: why = "Its certificate belongs to a different site."; break;
                case SslError.SSL_NOTYETVALID: why = "Its certificate is not valid yet. Check the date on your phone."; break;
                case SslError.SSL_UNTRUSTED: why = "Its certificate is not from a trusted company."; break;
                default: why = "Its security certificate is not valid.";
            }
            showSafely(dialog("Page blocked for your safety", "Gnvr did not open " + bad + ". " + why)
                .setPositiveButton("OK", null));
        }

        @Override public void onReceivedHttpAuthRequest(WebView view, final HttpAuthHandler handler, final String host, String realm) {
            if (t != current || isFinishing()) { handler.cancel(); return; }
            LinearLayout box = new LinearLayout(BrowserActivity.this);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setPadding(dp(24), dp(12), dp(24), 0);
            final EditText user = field("User name"), password = field("Password");
            user.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            password.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
            LinearLayout.LayoutParams gap = new LinearLayout.LayoutParams(-1, dp(44));
            gap.topMargin = dp(8);
            box.addView(user, gap);
            box.addView(password, gap);
            boolean secure = !httpAllowed.contains(host) && !UrlTools.isLocalHost(host);
            showSafely(new AlertDialog.Builder(BrowserActivity.this).setTitle("Sign in to " + host)
                .setMessage(secure ? null : "Warning: this connection may not be secure.")
                .setView(box)
                .setPositiveButton("Sign in", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        handler.proceed(user.getText().toString(), password.getText().toString());
                    }
                })
                .setNegativeButton("Cancel", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) { handler.cancel(); }
                })
                .setOnCancelListener(new DialogInterface.OnCancelListener() {
                    @Override public void onCancel(DialogInterface d) { handler.cancel(); }
                }));
        }

        // Android 8+ calls this when a page crashes or uses too much memory. Without it the app would close.
        public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
            Log.w(App.TAG, "Page process ended, crashed=" + detail.didCrash());
            if (t.web != view) { view.destroy(); return true; }
            destroyWeb(t);
            if (t == current) {
                if (detail.didCrash()) {                     // do not open the same page again and again
                    t.url = HOME;
                    toast("The page stopped working and was closed.");
                }
                show(t);
            }
            return true;                                     // true means: handled, keep the app open
        }
    }

    /** Title, progress, pop-ups, full screen video, uploads and permission questions. */
    private final class PageChrome extends WebChromeClient {
        private final Tab t;
        PageChrome(Tab t) { this.t = t; }

        @Override public void onProgressChanged(WebView view, int value) {
            t.progress = value;
            if (t == current) updateBars();
        }

        @Override public void onReceivedTitle(WebView view, String title) { t.title = title == null ? "" : title; }

        @Override public boolean onCreateWindow(WebView view, boolean isDialog, boolean byUser, Message result) {
            if (!byUser || t != current) return false;       // pop-up without a tap: blocked
            dropPopup();                                     // only one new tab can wait
            final Tab child = new Tab("about:blank");
            child.child = true;                              // Back returns to the page that opened it
            child.openerHost = UrlTools.hostOf(t.url);
            WebView.HitTestResult hit = view.getHitTestResult();
            if (hit.getType() == WebView.HitTestResult.SRC_ANCHOR_TYPE) child.tappedLink = hit.getExtra();
            boolean free = !store.blockNewTabs() || isHome(t.url)
                || (child.openerHost != null && allowedSites.contains(child.openerHost));
            createWeb(child);
            if (free) {
                acceptPopup(child);
            } else {
                child.waiting = true;                        // stays invisible until its address is checked
                popup = child;
                pageArea.postDelayed(new Runnable() {        // some new tabs never get an address
                    @Override public void run() {
                        if (child == popup && notice.getVisibility() != View.VISIBLE) checkPopup(child, "about:blank");
                    }
                }, 2000);
            }
            ((WebView.WebViewTransport) result.obj).setWebView(child.web);   // the page loads in this tab
            result.sendToTarget();
            return true;
        }

        @Override public void onCloseWindow(WebView window) {
            if (t == popup) noticeEnd.run(); else closeTab(t);
        }

        @Override public void onShowCustomView(View view, CustomViewCallback callback) {
            if (fullscreenView != null || t != current) { callback.onCustomViewHidden(); return; }
            fullscreenView = view;
            fullscreenCallback = callback;
            view.setBackgroundColor(Color.BLACK);
            ((ViewGroup) getWindow().getDecorView()).addView(view, new FrameLayout.LayoutParams(-1, -1));
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        }

        @Override public void onHideCustomView() { leaveFullscreen(); }

        @Override public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
            if (fileCallback != null) fileCallback.onReceiveValue(null);   // cancel an older question
            fileCallback = callback;
            Intent pick = params.createIntent();
            if (params.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE) pick.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            try {
                startActivityForResult(pick, REQ_FILE);
            } catch (ActivityNotFoundException e) {
                fileCallback = null;
                toast("No app found to choose files.");
                return false;
            }
            return true;
        }

        @Override public void onPermissionRequest(final PermissionRequest request) {
            askSitePermission(t, request);
        }

        @Override public void onPermissionRequestCanceled(PermissionRequest request) {
            if (request == waitingPermission) waitingPermission = null;
        }

        @Override public void onGeolocationPermissionsShowPrompt(final String origin, final GeolocationPermissions.Callback callback) {
            if (t != current) { callback.invoke(origin, false, false); return; }
            final Runnable no = new Runnable() {
                @Override public void run() { callback.invoke(origin, false, false); }
            };
            ask("Share your location?", UrlTools.hostOf(origin) + " wants to know where you are.", new Runnable() {
                @Override public void run() {
                    if (has(Manifest.permission.ACCESS_FINE_LOCATION) || has(Manifest.permission.ACCESS_COARSE_LOCATION)) {
                        callback.invoke(origin, true, false);   // false: ask again next time
                    } else {
                        waitingGeo = callback;
                        waitingGeoOrigin = origin;
                        requestPermissions(new String[] {Manifest.permission.ACCESS_FINE_LOCATION,
                            Manifest.permission.ACCESS_COARSE_LOCATION}, REQ_LOCATION);
                    }
                }
            }, no);
        }
    }

    private void leaveFullscreen() {
        if (fullscreenView == null) return;
        ((ViewGroup) getWindow().getDecorView()).removeView(fullscreenView);
        fullscreenView = null;
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE);
        WebChromeClient.CustomViewCallback c = fullscreenCallback;
        fullscreenCallback = null;
        if (c != null) c.onCustomViewHidden();
    }

    // ------------------------------------------------------------------ permissions

    private boolean has(String permission) { return checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED; }

    /** A yes/no question. Closing it in any other way counts as no. */
    private void ask(String title, String text, final Runnable yes, final Runnable no) {
        if (isFinishing() || isDestroyed()) { no.run(); return; }
        dialog(title, text)
            .setPositiveButton("Allow", new DialogInterface.OnClickListener() {
                @Override public void onClick(DialogInterface d, int which) { yes.run(); }
            })
            .setNegativeButton("Block", new DialogInterface.OnClickListener() {
                @Override public void onClick(DialogInterface d, int which) { no.run(); }
            })
            .setOnCancelListener(new DialogInterface.OnCancelListener() {
                @Override public void onCancel(DialogInterface d) { no.run(); }
            }).show();
    }

    private void askSitePermission(Tab t, final PermissionRequest request) {
        final Runnable no = new Runnable() { @Override public void run() { request.deny(); } };
        final List<String> needed = new ArrayList<String>();   // permissions Android has to give us
        List<String> names = new ArrayList<String>();          // the same in normal words
        for (String r : request.getResources()) {
            if (r.equals(PermissionRequest.RESOURCE_VIDEO_CAPTURE)) {
                names.add("camera");
                needed.add(Manifest.permission.CAMERA);
            } else if (r.equals(PermissionRequest.RESOURCE_AUDIO_CAPTURE)) {
                names.add("microphone");
                needed.add(Manifest.permission.RECORD_AUDIO);
            } else if (r.equals(PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID)) {
                names.add("protected video player");
            } else { request.deny(); return; }                 // unknown requests are refused
        }
        if (t != current || names.isEmpty()) { request.deny(); return; }
        ask("Allow access?", request.getOrigin().getHost() + " wants to use your "
            + android.text.TextUtils.join(" and ", names) + ".", new Runnable() {
            @Override public void run() {
                List<String> missing = new ArrayList<String>();
                for (String p : needed) if (!has(p)) missing.add(p);
                if (missing.isEmpty()) { request.grant(request.getResources()); return; }
                if (waitingPermission != null) waitingPermission.deny();
                waitingPermission = request;
                requestPermissions(missing.toArray(new String[0]), REQ_SITE_PERMISSION);
            }
        }, no);
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        boolean all = results.length > 0, any = false;
        for (int r : results) {
            all &= r == PackageManager.PERMISSION_GRANTED;
            any |= r == PackageManager.PERMISSION_GRANTED;
        }
        if (code == REQ_SITE_PERMISSION && waitingPermission != null) {
            PermissionRequest r = waitingPermission;
            waitingPermission = null;
            if (all) r.grant(r.getResources()); else r.deny();
        } else if (code == REQ_LOCATION && waitingGeo != null) {
            GeolocationPermissions.Callback c = waitingGeo;
            waitingGeo = null;
            c.invoke(waitingGeoOrigin, any, false);            // approximate location is enough
        }
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        if (code != REQ_FILE || fileCallback == null) return;
        Uri[] files = null;                                    // null tells the page: cancelled
        if (result == RESULT_OK && data != null) {
            ClipData many = data.getClipData();
            if (many != null && many.getItemCount() > 0) {
                files = new Uri[many.getItemCount()];
                for (int i = 0; i < files.length; i++) files[i] = many.getItemAt(i).getUri();
            } else {
                files = WebChromeClient.FileChooserParams.parseResult(result, data);
            }
        }
        if (files != null) {                                   // a page may never get the app's own files
            for (Uri u : files) if (u == null || !"content".equals(u.getScheme())) { files = null; break; }
        }
        fileCallback.onReceiveValue(files);
        fileCallback = null;
    }

    // ------------------------------------------------------------------ other apps, links, downloads

    /** Opens mail, phone or another app, but only after the user agrees. */
    private void askOpenApp(final Tab t, String url) {
        final Intent intent;
        try {
            if (url.regionMatches(true, 0, "intent:", 0, 7)) {
                intent = Intent.parseUri(url, Intent.URI_INTENT_SCHEME);
                intent.setComponent(null);                     // a site may not choose a hidden screen
                intent.setSelector(null);
                Bundle none = null;
                intent.setClipData(null);
                intent.replaceExtras(none);                    // and may not pass hidden values
            } else {
                intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            }
        } catch (URISyntaxException e) { return; }             // not a valid link, ignore it
        final String fallback = fallbackOf(url);
        intent.addCategory(Intent.CATEGORY_BROWSABLE);         // only screens made for web links
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);        // also removes any file permission flags
        String host = isWeb(t.url) ? UrlTools.hostOf(t.url) : "This page";
        closeIfBlank(t);
        showSafely(dialog("Open another app?", host + " wants to open another app.")
            .setNegativeButton("Stay here", null)
            .setPositiveButton("Open", new DialogInterface.OnClickListener() {
                @Override public void onClick(DialogInterface d, int which) {
                    try {
                        startActivity(intent);
                    } catch (ActivityNotFoundException e) {
                        if (fallback != null && t.web != null) navigate(t, fallback);
                        else if (fallback != null) openTab(fallback);
                        else toast("No app can open this link.");
                    } catch (SecurityException e) {
                        toast("That app does not allow this.");
                    }
                }
            }));
    }

    /** Some app links include a normal web address to use when the app is not installed. */
    private static String fallbackOf(String url) {
        if (!url.regionMatches(true, 0, "intent:", 0, 7)) return null;
        try {
            String f = Intent.parseUri(url, Intent.URI_INTENT_SCHEME).getStringExtra("browser_fallback_url");
            return isWeb(f) ? f : null;
        } catch (URISyntaxException e) { return null; }
    }

    private boolean showLinkMenu(final WebView w) {
        WebView.HitTestResult hit = w.getHitTestResult();
        final int type = hit.getType();
        final boolean image = type == WebView.HitTestResult.IMAGE_TYPE || type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE;
        final boolean link = type == WebView.HitTestResult.SRC_ANCHOR_TYPE || type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE;
        if (!image && !link) return false;                     // normal text: let the user select it
        final String extra = hit.getExtra();
        if (!link) { linkMenu(null, extra); return true; }
        Handler h = new Handler(Looper.getMainLooper()) {      // the page answers a moment later
            @Override public void handleMessage(Message m) {
                String url = m.getData().getString("url");
                linkMenu(url != null ? url : image ? null : extra, image ? extra : null);
            }
        };
        w.requestFocusNodeHref(h.obtainMessage());
        return true;
    }

    private void linkMenu(final String link, final String image) {
        final List<String> names = new ArrayList<String>();
        final List<Runnable> actions = new ArrayList<Runnable>();
        if (isWeb(link)) {
            names.add("Open in new tab");
            actions.add(new Runnable() { @Override public void run() { openTab(link).child = true; } });
        }
        if (link != null) {
            names.add("Copy link");
            actions.add(new Runnable() { @Override public void run() { copy(link); } });
            names.add("Share link");
            actions.add(new Runnable() { @Override public void run() { share(link); } });
        }
        if (isWeb(image)) {
            names.add("Open image");
            actions.add(new Runnable() { @Override public void run() { openTab(image).child = true; } });
            names.add("Save image");
            actions.add(new Runnable() { @Override public void run() {
                askDownload(image, WebSettings.getDefaultUserAgent(BrowserActivity.this), null, null, -1);
            } });
        }
        if (!names.isEmpty()) showSafely(menu(link != null ? link : image, names, actions));
    }

    private AlertDialog.Builder menu(String title, List<String> names, final List<Runnable> actions) {
        String shown = title != null && title.length() > 90 ? title.substring(0, 90) + "…" : title;
        return new AlertDialog.Builder(this).setTitle(shown)
            .setItems(names.toArray(new String[0]), new DialogInterface.OnClickListener() {
                @Override public void onClick(DialogInterface d, int which) { actions.get(which).run(); }
            });
    }

    private void copy(String text) {
        ClipboardManager c = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        c.setPrimaryClip(ClipData.newPlainText("link", text));
        toast("Copied");
    }

    private void share(String text) {
        Intent send = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text);
        startActivity(Intent.createChooser(send, "Share"));
    }

    private void askDownload(final String url, final String agent, String disposition, final String mime, long size) {
        if (!isWeb(url)) { toast("This kind of download is not supported yet."); return; }
        final String name = UrlTools.safeFileName(URLUtil.guessFileName(url, disposition, mime));
        StringBuilder text = new StringBuilder(name);
        if (size > 0) text.append("\nSize: ").append(Formatter.formatFileSize(this, size));
        text.append("\nFrom: ").append(UrlTools.hostOf(url));
        if (url.startsWith("http://")) text.append("\n\nWarning: this download is not encrypted.");
        if (name.toLowerCase(java.util.Locale.ROOT).matches(".*\\.(apk|apks|xapk|exe|msi|bat|jar)$")) {
            text.append("\n\nWarning: this is a program. Only continue if you trust the site.");
        }
        showSafely(dialog("Download this file?", text.toString())
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Download", new DialogInterface.OnClickListener() {
                @Override public void onClick(DialogInterface d, int which) { download(url, agent, mime, name); }
            }));
    }

    private void download(String url, String agent, String mime, String name) {
        try {
            DownloadManager.Request r = new DownloadManager.Request(Uri.parse(url));
            if (mime != null && !mime.isEmpty()) r.setMimeType(mime);
            String cookies = CookieManager.getInstance().getCookie(url);
            if (cookies != null) r.addRequestHeader("Cookie", cookies);   // for files behind a login
            if (agent != null) r.addRequestHeader("User-Agent", agent);
            r.setTitle(name);
            r.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            r.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name);
            ((DownloadManager) getSystemService(Context.DOWNLOAD_SERVICE)).enqueue(r);
            toast("Downloading " + name);
        } catch (RuntimeException e) {                         // for example: download app switched off
            Log.e(App.TAG, "Download failed", e);
            toast("The download could not start: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------ dialogs of the browser

    private void showSiteInfo() {
        if (current == null || !isWeb(current.url)) { address.requestFocus(); return; }
        final Tab t = current;
        final String host = UrlTools.hostOf(t.url);
        final boolean allowed = allowedSites.contains(host);
        String text = (t.url.startsWith("https://") ? "Secure connection (HTTPS)." : "NOT secure. Do not type passwords here.")
            + "\nAds and trackers blocked on this page: " + t.blocked.get()
            + (blockAds && !allowed ? "" : "\nThe blocker is off for this site.");
        AlertDialog.Builder b = dialog(host, text).setPositiveButton("OK", null);
        if (blockAds && !isPrivate()) {
            b.setNeutralButton(allowed ? "Turn blocker on" : "Turn blocker off here", new DialogInterface.OnClickListener() {
                @Override public void onClick(DialogInterface d, int which) {
                    store.setSiteAllowed(host, !allowed);
                    allowedSites = store.allowedSites();
                    if (t.web != null) t.web.reload();
                }
            });
        }
        showSafely(b);
    }

    private void showTabs() {
        final AlertDialog[] box = new AlertDialog[1];          // lets the list close its own dialog
        final ListView list = new ListView(this);
        final BaseAdapter adapter = new BaseAdapter() {
            @Override public int getCount() { return tabs.size(); }
            @Override public Object getItem(int i) { return tabs.get(i); }
            @Override public long getItemId(int i) { return i; }
            @Override public View getView(int i, View old, ViewGroup parent) {
                final Tab t = tabs.get(i);
                LinearLayout row = new LinearLayout(BrowserActivity.this);
                row.setGravity(Gravity.CENTER_VERTICAL);
                TextView name = new TextView(BrowserActivity.this);
                String host = UrlTools.hostOf(t.url);
                String title = isHome(t.url) ? "Start page" : t.title == null || t.title.isEmpty() ? String.valueOf(host) : t.title;
                name.setText(host == null ? title : title + "\n" + host);
                name.setMaxLines(2);
                name.setTextSize(16);
                name.setTextColor(getColor(t == current ? R.color.accent : R.color.text));
                name.setPadding(dp(24), dp(12), dp(8), dp(12));
                row.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
                ImageButton x = button(R.drawable.ic_close, "Close tab", new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        boolean last = tabs.size() == 1;
                        closeTab(t);
                        if (last) box[0].dismiss(); else notifyDataSetChanged();
                    }
                });
                row.addView(x, new LinearLayout.LayoutParams(dp(56), dp(56)));
                row.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { box[0].dismiss(); show(t); }
                });
                return row;
            }
        };
        list.setAdapter(adapter);
        AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle(isPrivate() ? "Private tabs" : "Tabs").setView(list)
            .setPositiveButton("New tab", new DialogInterface.OnClickListener() {
                @Override public void onClick(DialogInterface d, int which) { openTab(HOME); }
            })
            .setNegativeButton("Close all", new DialogInterface.OnClickListener() {
                @Override public void onClick(DialogInterface d, int which) { closeAll(); }
            });
        if (!isPrivate()) b.setNeutralButton("Private tab", new DialogInterface.OnClickListener() {
            @Override public void onClick(DialogInterface d, int which) { openPrivate(); }
        });
        box[0] = b.show();
    }

    private void closeAll() {
        for (Tab t : tabs) destroyWeb(t);
        tabs.clear();
        current = null;
        if (isPrivate()) finishAndRemoveTask(); else openTab(HOME);
    }

    private void openPrivate() { startActivity(new Intent(this, PrivateActivity.class)); }

    private void showMenu() {
        if (current == null) return;
        final Tab t = current;
        List<String> names = new ArrayList<String>();
        List<Runnable> run = new ArrayList<Runnable>();
        names.add("New tab");
        run.add(new Runnable() { @Override public void run() { openTab(HOME); } });
        if (!isPrivate()) {
            names.add("New private tab");
            run.add(new Runnable() { @Override public void run() { openPrivate(); } });
            if (isWeb(t.url)) {
                names.add(store.isBookmarked(t.url) ? "Remove bookmark" : "Add bookmark");
                run.add(new Runnable() { @Override public void run() {
                    toast(store.toggleBookmark(t.title, t.url) ? "Bookmark added" : "Bookmark removed");
                } });
            }
        }
        names.add("Bookmarks");
        run.add(new Runnable() { @Override public void run() { showPages(true); } });
        if (!isPrivate()) {
            names.add("History");
            run.add(new Runnable() { @Override public void run() { showPages(false); } });
        }
        names.add("Downloads");
        run.add(new Runnable() { @Override public void run() {
            try { startActivity(new Intent(DownloadManager.ACTION_VIEW_DOWNLOADS)); }
            catch (ActivityNotFoundException e) { toast("Open the Files app and look in Downloads."); }
        } });
        if (isWeb(t.url)) {
            names.add("Share page");
            run.add(new Runnable() { @Override public void run() { share(t.url); } });
            names.add("Find in page");
            run.add(new Runnable() { @Override public void run() {
                findBar.setVisibility(View.VISIBLE);
                findField.requestFocus();
                ((InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE)).showSoftInput(findField, 0);
            } });
            names.add(t.desktop ? "Mobile site" : "Desktop site");
            run.add(new Runnable() { @Override public void run() {
                t.desktop = !t.desktop;
                if (t.web != null) { applyDesktop(t); t.web.reload(); }
            } });
            names.add("Print or save as PDF");
            run.add(new Runnable() { @Override public void run() {
                if (t.web == null) return;
                String title = t.title.isEmpty() ? "Web page" : t.title;
                ((PrintManager) getSystemService(Context.PRINT_SERVICE)).print(title,
                    t.web.createPrintDocumentAdapter(title), new PrintAttributes.Builder().build());
            } });
        }
        if (!isPrivate()) {
            names.add("Settings");
            run.add(new Runnable() { @Override public void run() { showSettings(); } });
        } else {
            names.add("Close private tabs and delete data");
            run.add(new Runnable() { @Override public void run() { closeAll(); } });
        }
        showSafely(menu(null, names, run));
    }

    /** The bookmark list or the history list. A long press removes one row. */
    private void showPages(final boolean bookmarks) {
        final List<Store.Page> pages = bookmarks ? store.bookmarks() : store.history();
        String title = bookmarks ? "Bookmarks" : "History";
        if (pages.isEmpty()) {
            showSafely(dialog(title, bookmarks ? "No bookmarks yet. Open a page, then choose Add bookmark in the menu."
                : "No history yet.").setPositiveButton("OK", null));
            return;
        }
        String[] rows = new String[pages.size()];
        for (int i = 0; i < rows.length; i++) rows[i] = pages.get(i).title + "\n" + UrlTools.hostOf(pages.get(i).url);
        AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle(title)
            .setItems(rows, new DialogInterface.OnClickListener() {
                @Override public void onClick(DialogInterface d, int which) {
                    if (current != null) navigate(current, pages.get(which).url);
                }
            }).setPositiveButton("Close", null);
        final AlertDialog d = b.show();
        if (isPrivate()) return;                               // private tabs only read bookmarks
        d.getListView().setOnItemLongClickListener(new android.widget.AdapterView.OnItemLongClickListener() {
            @Override public boolean onItemLongClick(android.widget.AdapterView<?> a, View v, int which, long id) {
                Store.Page p = pages.get(which);
                if (bookmarks) store.toggleBookmark(p.title, p.url); else store.removeHistory(p.url);
                d.dismiss();
                toast("Removed");
                return true;
            }
        });
    }

    private void showSettings() {
        List<String> names = new ArrayList<String>();
        List<Runnable> run = new ArrayList<Runnable>();
        String engineName = UrlTools.ENGINES[0][1];
        for (String[] e : UrlTools.ENGINES) if (e[0].equals(store.engine())) engineName = e[1];
        names.add("Search engine: " + engineName);
        run.add(new Runnable() { @Override public void run() { chooseEngine(); } });
        names.add("Block ads and trackers: " + (blockAds ? "On" : "Off"));
        run.add(new Runnable() { @Override public void run() {
            store.setBlockAds(!blockAds);
            blockAds = store.blockAds();
            showSettings();
        } });
        names.add("Block unwanted new tabs: " + (store.blockNewTabs() ? "On" : "Off"));
        run.add(new Runnable() { @Override public void run() {
            store.setBlockNewTabs(!store.blockNewTabs());
            showSettings();
        } });
        names.add("Start fresh every time (delete cookies and history): " + (store.startFresh() ? "On" : "Off"));
        run.add(new Runnable() { @Override public void run() {
            store.setStartFresh(!store.startFresh());
            showSettings();
        } });
        names.add("Text size: " + store.textZoom() + "%");
        run.add(new Runnable() { @Override public void run() {
            int next = store.textZoom() >= 150 ? 100 : store.textZoom() + 25;   // 100, 125, 150, 100 ...
            store.setTextZoom(next);
            for (Tab t : tabs) if (t.web != null) t.web.getSettings().setTextZoom(next);
            showSettings();
        } });
        names.add("Clear browsing data");
        run.add(new Runnable() { @Override public void run() { askClear(); } });
        names.add("Set as default browser");
        run.add(new Runnable() { @Override public void run() {
            try { startActivity(new Intent("android.settings.MANAGE_DEFAULT_APPS_SETTINGS")); }
            catch (ActivityNotFoundException e) { toast("Open Android Settings, then Apps, then Default apps."); }
        } });
        showSafely(menu("Settings", names, run).setPositiveButton("Close", null));
    }

    private void chooseEngine() {
        List<String> names = new ArrayList<String>();
        List<Runnable> run = new ArrayList<Runnable>();
        for (final String[] e : UrlTools.ENGINES) {
            names.add(e[1]);
            run.add(new Runnable() { @Override public void run() {
                store.setEngine(e[0]);
                toast(e[1] + " is now your search engine");
                if (current != null && isHome(current.url)) navigate(current, HOME);
            } });
        }
        showSafely(menu("Search engine", names, run));
    }

    private void askClear() {
        showSafely(dialog("Clear browsing data?", "This deletes cookies, saved files, site data and history. "
                + "You will be signed out of websites and the start page favorites are reset. Bookmarks stay.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Clear", new DialogInterface.OnClickListener() {
                @Override public void onClick(DialogInterface d, int which) {
                    closeAll();                                // open pages could write their data again
                    clearEverything();
                    toast("Browsing data deleted");
                }
            }));
    }

    // The Back button: leave video, close find, go back one page, close the tab, leave the app.
    @SuppressWarnings("deprecation")
    @Override public void onBackPressed() {
        if (fullscreenView != null) { leaveFullscreen(); return; }
        if (findBar.getVisibility() == View.VISIBLE) { closeFind(); return; }
        if (address.hasFocus()) { hideKeyboard(); return; }
        if (current != null && current.web != null && current.web.canGoBack()) { current.web.goBack(); return; }
        if (tabs.size() > 1 && current != null && current.child) { closeTab(current); return; }
        if (isPrivate()) finishAndRemoveTask(); else moveTaskToBack(true);
    }
}
