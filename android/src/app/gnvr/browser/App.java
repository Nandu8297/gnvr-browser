package app.gnvr.browser;

import android.app.ActivityManager;
import android.app.Application;
import android.content.Context;
import android.util.Log;
import android.webkit.WebView;
import java.io.BufferedInputStream;
import java.io.File;
import java.io.InputStream;
import java.util.List;

/** Runs once when the app's process starts, before any screen is shown. */
public final class App extends Application {
    static final String TAG = "Gnvr";                       // name used in the phone's log
    private static final String PRIVATE = "private";         // name of the private storage folder
    private Blocklist blocklist;                             // loaded once, then shared by all tabs

    @Override public void onCreate() {
        super.onCreate();
        if (isPrivateProcess()) {
            deletePrivateData();                             // remove anything left from last time
            usePrivateFolder();                              // cookies and cache go in their own folder
        } else if (!privateProcessRunning()) {
            deletePrivateData();                             // also clean up after a sudden stop
        }
        new Thread("blocklist") {                            // load the list without slowing the start
            @Override public void run() { blocklist(); }
        }.start();
    }

    /** Gives the ad list. The first caller loads it, and others wait a few milliseconds for it. */
    synchronized Blocklist blocklist() {
        if (blocklist == null) {
            try {
                InputStream in = new BufferedInputStream(getAssets().open("blocklist.bin"));
                try { blocklist = Blocklist.read(in); } finally { in.close(); }
            } catch (java.io.IOException e) {
                Log.e(TAG, "Could not read the blocklist", e);
                blocklist = Blocklist.empty();
            }
        }
        return blocklist;
    }

    /** Private tabs run in a second process whose name ends with ":private". */
    static boolean isPrivateProcess() {
        try {                                                // this method exists since Android 9
            Object name = Application.class.getMethod("getProcessName").invoke(null);
            return String.valueOf(name).endsWith(":" + PRIVATE);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);              // cannot happen: the app needs Android 10
        }
    }

    /** Must run before the first WebView exists. If it fails we stop, so private data is never mixed. */
    private static void usePrivateFolder() {
        try {
            WebView.class.getMethod("setDataDirectorySuffix", String.class).invoke(null, PRIVATE);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Private mode is not available", e);
        }
    }

    private boolean privateProcessRunning() {
        ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
        List<ActivityManager.RunningAppProcessInfo> all = am.getRunningAppProcesses();
        if (all == null) return true;                        // not sure, so do not delete now
        for (ActivityManager.RunningAppProcessInfo p : all) {
            if (p.processName.endsWith(":" + PRIVATE)) return true;
        }
        return false;
    }

    /** Deletes the folders app_webview_private and WebView_private. */
    void deletePrivateData() {
        File[] roots = {getFilesDir().getParentFile(), getCacheDir()};
        for (File root : roots) {
            File[] children = root.listFiles();
            if (children == null) continue;
            for (File f : children) if (f.getName().endsWith("_" + PRIVATE)) deleteTree(f);
        }
    }

    private static void deleteTree(File f) {
        File[] children = f.listFiles();
        if (children != null) for (File c : children) deleteTree(c);
        if (!f.delete()) Log.w(TAG, "Could not delete " + f.getName());
    }
}
