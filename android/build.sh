#!/usr/bin/env bash
# Tests the code, then builds and signs the APK. Works on Ubuntu 24.04 with these packages:
#   sudo apt-get install aapt apksigner zipalign dalvik-exchange libandroid-23-java openjdk-21-jdk-headless
# To sign with your own key set GNVR_KEYSTORE (file) and GNVR_KEYSTORE_PASS (password).
set -euo pipefail                                       # stop at the first error
cd "$(dirname "$0")"
unset JAVA_TOOL_OPTIONS _JAVA_OPTIONS                   # keeps the output readable

LIB=/usr/share/java/com.android.android-23.jar          # Android classes to compile against
OUT=build
rm -rf "$OUT" && mkdir -p "$OUT"/{gen,stubs,classes,test,assets} ../dist

echo "1. Tests"
javac -nowarn -encoding UTF-8 -d "$OUT/test" src/app/gnvr/browser/{UrlTools,Blocklist}.java test/Tests.java
java -cp "$OUT/test" app.gnvr.browser.Tests assets/blocklist.bin

echo "2. Pictures, texts and manifest"
cp assets/blocklist.bin "$OUT/assets/"
cp ../start-page/index.html "$OUT/assets/start.html"
aapt package -f -m -J "$OUT/gen" -M AndroidManifest.xml -S res -A "$OUT/assets" -I "$LIB" -0 bin -F "$OUT/base.apk"

echo "3. Compile"
JAVAC=(javac -nowarn -encoding UTF-8 -source 8 -target 8 -Xlint:-options)
"${JAVAC[@]}" -bootclasspath "$LIB" -d "$OUT/stubs" $(find stubs -name '*.java')
"${JAVAC[@]}" -bootclasspath "$OUT/stubs:$LIB" -d "$OUT/classes" $(find src "$OUT/gen" -name '*.java')

echo "4. Convert for Android"
dalvik-exchange --dex --min-sdk-version=28 --output="$OUT/classes.dex" "$OUT/classes"
(cd "$OUT" && aapt add -f base.apk classes.dex >/dev/null)
zipalign -f 4 "$OUT/base.apk" "$OUT/aligned.apk"

echo "5. Sign"
KEY=${GNVR_KEYSTORE:-$OUT/test-key.p12}
export GNVR_KEYSTORE_PASS=${GNVR_KEYSTORE_PASS:-test-only}
if [ ! -f "$KEY" ]; then
  echo "   No key given, making a temporary one. An update must use the same key as the installed app."
  keytool -genkeypair -storetype PKCS12 -keystore "$KEY" -storepass "$GNVR_KEYSTORE_PASS" -alias gnvr \
    -keyalg RSA -keysize 3072 -validity 10000 -dname "CN=Gnvr Browser" 2>/dev/null
fi
VERSION=$(sed -n 's/.*versionName="\([^"]*\)".*/\1/p' AndroidManifest.xml)
APK="../dist/gnvr-browser-$VERSION.apk"
apksigner sign --v2-signing-enabled true --v3-signing-enabled true --ks "$KEY" --ks-pass env:GNVR_KEYSTORE_PASS --out "$APK" "$OUT/aligned.apk"
rm -f "$APK.idsig"
apksigner verify "$APK"
echo "Ready: dist/$(basename "$APK")"
