#!/bin/bash
# Build a debug APK without Gradle, using only JDK 17 + Android SDK
# build-tools 34 / platform 34. Useful on a small VM or CI box.
#   export JAVA_HOME=/path/to/jdk17
#   export ANDROID_HOME=/path/to/android-sdk
#   bash scripts/build-debug-apk.sh
# Runs on Linux, macOS and Git Bash on Windows (d8 and apksigner run from
# their jars, and Python zips when there is no zip).
set -e
: "${JAVA_HOME:?Set JAVA_HOME to a JDK 17}"
: "${ANDROID_HOME:?Set ANDROID_HOME to an Android SDK with platform 34 + build-tools 34}"
export PATH="$JAVA_HOME/bin:$PATH"
BT="$ANDROID_HOME/build-tools/34.0.0"
AJAR="$ANDROID_HOME/platforms/android-34/android.jar"
APP="$(cd "$(dirname "$0")/.." && pwd)"
case "$(uname -s)" in MINGW*|MSYS*|CYGWIN*) SEP=";" ;; *) SEP=":" ;; esac
for PY in python3 python ""; do "$PY" -c "" 2>/dev/null && break; done  # one that runs
wp() { if [ "$SEP" = ";" ]; then cygpath -m "$1"; else echo "$1"; fi; }  # a path Java can read
addzip() {  # addzip ARCHIVE DIR PATH...: add files under DIR, as their paths from DIR
  local archive="$1" dir="$2"; shift 2
  if command -v zip >/dev/null; then (cd "$dir" && zip -q -r "$archive" "$@")
  else (cd "$dir" && "$PY" -c 'import os,sys,zipfile
z=zipfile.ZipFile(sys.argv[1],"a",zipfile.ZIP_DEFLATED)
for top in sys.argv[2:]:
    for root,_,files in os.walk(top) if os.path.isdir(top) else [("",None,[top])]:
        for f in files: z.write(os.path.join(root,f),os.path.join(root,f).replace(os.sep,"/"))
z.close()' "$archive" "$@"); fi
}
OUT="$APP/app/build/manual"
rm -rf "$OUT"; mkdir -p "$OUT/gen" "$OUT/classes" "$OUT/dex"
"$BT/aapt2" compile --dir "$APP/app/src/main/res" -o "$OUT/res.zip"
# aapt2 wants a package attribute; Gradle normally injects it from namespace.
sed 's|<manifest |<manifest package="com.prashant977.orbit" |' \
  "$APP/app/src/main/AndroidManifest.xml" > "$OUT/AndroidManifest.xml"
"$BT/aapt2" link -o "$OUT/unsigned.apk" -I "$AJAR" \
  --manifest "$OUT/AndroidManifest.xml" --java "$OUT/gen" \
  --min-sdk-version 26 --target-sdk-version 34 \
  --version-code 29 --version-name 2.9.0-mvp "$OUT/res.zip"
bash "$APP/scripts/fetch-vosk-deps.sh"
DEPS="$APP/app/build/deps"
VOSK_JAR="$DEPS/vosk-android-0.3.75/classes.jar"
JNA_JAR="$DEPS/jna-5.14.0/classes.jar"
find "$APP/app/src/main/java" "$OUT/gen" -name '*.java' > "$OUT/sources.txt"
if [ "$SEP" = ";" ]; then cygpath -m -f "$OUT/sources.txt" > "$OUT/s.txt" && mv "$OUT/s.txt" "$OUT/sources.txt"; fi
javac -encoding UTF-8 -source 8 -target 8 \
  -classpath "$(wp "$AJAR")$SEP$(wp "$VOSK_JAR")$SEP$(wp "$JNA_JAR")" \
  -d "$OUT/classes" @"$OUT/sources.txt"
jar cf "$OUT/app-classes.jar" -C "$OUT/classes" .
java -cp "$BT/lib/d8.jar" com.android.tools.r8.D8 --lib "$AJAR" --min-api 26 --output "$OUT/dex" \
  "$OUT/app-classes.jar" "$VOSK_JAR" "$JNA_JAR"
cp "$OUT/unsigned.apk" "$OUT/with-dex.apk"
addzip "$OUT/with-dex.apk" "$OUT/dex" $(cd "$OUT/dex" && ls classes*.dex)
# Native libs: libvosk.so + libjnidispatch.so (arm64 + armv7).
mkdir -p "$OUT/lib/arm64-v8a" "$OUT/lib/armeabi-v7a"
for abi in arm64-v8a armeabi-v7a; do
  cp "$DEPS/vosk-android-0.3.75/jni/$abi/libvosk.so" "$OUT/lib/$abi/"
  cp "$DEPS/jna-5.14.0/jni/$abi/libjnidispatch.so" "$OUT/lib/$abi/"
done
addzip "$OUT/with-dex.apk" "$OUT" lib
"$BT/zipalign" -f 4 "$OUT/with-dex.apk" "$OUT/aligned.apk"
KEYSTORE="${ORBIT_DEBUG_KEYSTORE:-$HOME/.android/debug.keystore}"
mkdir -p "$(dirname "$KEYSTORE")"
if [ ! -f "$KEYSTORE" ]; then
  keytool -genkeypair -keystore "$KEYSTORE" -storepass android -keypass android \
    -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Orbit Debug,O=Orbit,C=IN" >/dev/null 2>&1
fi
mkdir -p "$APP/app/build/outputs/apk/debug"
java -jar "$BT/lib/apksigner.jar" sign --ks "$KEYSTORE" --ks-pass pass:android --key-pass pass:android \
  --out "$APP/app/build/outputs/apk/debug/app-debug.apk" "$OUT/aligned.apk"
java -jar "$BT/lib/apksigner.jar" verify "$APP/app/build/outputs/apk/debug/app-debug.apk"
ls -lh "$APP/app/build/outputs/apk/debug/app-debug.apk"
