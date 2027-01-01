package app.gnvr.browser;

/** The same browser, but in its own process with its own storage that is deleted when it closes. */
public final class PrivateActivity extends BrowserActivity {
    @Override boolean isPrivate() { return true; }
}
