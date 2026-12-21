#!/bin/bash
# Fetch pinned Vosk + JNA AARs from Maven Central (Apache 2.0),
# SHA-256 verified, into app/build/deps. Used by the manual build
# and unit tests; Gradle users get the same artifacts via
# app/build.gradle dependencies.
set -e
APP="$(cd "$(dirname "$0")/.." && pwd)"
DEPS="$APP/app/build/deps"
mkdir -p "$DEPS"
fetch() {
  url="$1"; file="$2"; sha="$3"
  if [ -f "$DEPS/$file" ] && echo "$sha  $DEPS/$file" | sha256sum -c - >/dev/null 2>&1; then
    echo "deps: $file cached, sha256 OK"
    return
  fi
  echo "deps: downloading $file"
  curl -sL --fail -o "$DEPS/$file.tmp" "$url"
  echo "$sha  $DEPS/$file.tmp" | sha256sum -c -
  mv "$DEPS/$file.tmp" "$DEPS/$file"
}
fetch "https://repo1.maven.org/maven2/com/alphacephei/vosk-android/0.3.75/vosk-android-0.3.75.aar" \
  "vosk-android-0.3.75.aar" \
  "ab2f8b91ac8051561aa325546b35fed9a68b36b8121bac5c6fb927525c4adfad"
fetch "https://repo1.maven.org/maven2/net/java/dev/jna/jna/5.14.0/jna-5.14.0.aar" \
  "jna-5.14.0.aar" \
  "81a8b9afc65f9d6b205338c25908af8de0ff8411a00985104c9d83fffdfab380"
# Extract classes.jar + native libs for the manual pipeline.
for aar in vosk-android-0.3.75 jna-5.14.0; do
  rm -rf "$DEPS/$aar"
  mkdir -p "$DEPS/$aar"
  (cd "$DEPS/$aar" && unzip -qo "$DEPS/$aar.aar" classes.jar 'jni/*' 'jni/*/*')  # some unzips stop one folder deep
done
echo "deps: ready in $DEPS"
