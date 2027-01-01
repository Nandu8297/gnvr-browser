# Gnvr Browser

A small, fast and private web browser for Android 10 and newer. The APK is under 1 MB and uses the phone's own
Chromium engine (Android System WebView), so security updates for the engine arrive through the Play Store.

**Download:** [`dist/gnvr-browser-1.1.0.apk`](dist/gnvr-browser-1.1.0.apk)

## Features

- Tabs that come back after a restart, bookmarks, history, find in page, desktop site, print to PDF
- Downloads, file uploads, full screen video, text size, four search engines
- Can be your default browser

## Security

- **HTTPS first:** http pages are changed to https. If a site has no https you are asked before it opens.
- **Bad certificates are always blocked.**
- **Ads, trackers and known bad hosts are blocked** with a list of about 86,000 hosts inside the app.
- **Private tabs** use a separate process and folder, which is deleted when they close. Screenshots are off.
- **Unwanted new tabs are blocked**, also when a page opens an ad after you tap something else. You can still open them.
- Third-party cookies are blocked. Tracking parts such as `utm_source` are removed from links.
- Camera, microphone and location always ask first.
- The app has no account, no analytics and no server of its own.

## Limits

- "Sign in with Google" can be refused by Google in browsers that use Android System WebView.
- `blob:` downloads and browser extensions are not supported.
- The blocklist changes only when you run the update tool and make a new APK.

## Build

```sh
sudo apt-get install aapt apksigner zipalign dalvik-exchange libandroid-23-java openjdk-21-jdk-headless
python3 tools/update_blocklist.py   # optional: newest ad list
./android/build.sh                  # tests, builds and signs
```

Use your own key with `GNVR_KEYSTORE` and `GNVR_KEYSTORE_PASS`. Never put the key in this repository.
For a new version, increase `versionCode` and `versionName` in `android/AndroidManifest.xml`.

## PS5 tile (jailbroken consoles only)

`dist/gnvr-browser-ps5-1.1.0.pkg` adds a **Gnvr** tile to the Media row. It opens the Gnvr start page, with DuckDuckGo
search and favorites, in the PS5's own browser. GitHub Pages must be on for this repository, or the tile shows an error.
It is not a separate browser, so the Android ad blocking and security rules do not apply on the PS5.

**Block new tabs** on the start page (on by default) shows websites in a protected frame that cannot open new tabs or
replace the page. Some big sites refuse frames and open normally, without this protection.

The packer sets firmware 2.00 as the minimum. The package has not been tested on a console. Build it with
`./ps5/build.sh`. The packer comes from [kvnhrt/ps5-browser-app](https://github.com/kvnhrt/ps5-browser-app) (GPL-3.0)
and is downloaded during the build.

## Files

| File | What it does |
|---|---|
| `android/src/.../BrowserActivity.java` | The screen, tabs and security rules |
| `android/src/.../UrlTools.java` | Address, search and HTTPS rules |
| `android/src/.../Blocklist.java` | Fast lookup in the ad list |
| `android/src/.../Store.java` | Settings, bookmarks and history on the phone |
| `android/src/.../App.java` | Start-up and private storage |
| `start-page/index.html` | Start page with search and favorites |
| `android/test/Tests.java` | Tests |

The ad list comes from [StevenBlack/hosts](https://github.com/StevenBlack/hosts) (MIT, see `THIRD_PARTY.txt`).
