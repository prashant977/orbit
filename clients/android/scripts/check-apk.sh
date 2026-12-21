#!/bin/bash
# APK static checks (sandbox): manifest, permissions, FGS types,
# signing, dex strings. Usage: bash scripts/check-apk.sh [apk]
set -e
: "${ANDROID_HOME:?Set ANDROID_HOME to an Android SDK with build-tools 34}"
[ -n "${JAVA_HOME:-}" ] && export PATH="$JAVA_HOME/bin:$PATH"
BT="$ANDROID_HOME/build-tools/34.0.0"
APK="${1:-app/build/outputs/apk/debug/app-debug.apk}"
echo "== aapt2 badging =="
"$BT/aapt2" dump badging "$APK" | head -20
echo "== permissions =="
"$BT/aapt2" dump permissions "$APK"
echo "== manifest services/FGS =="
"$BT/aapt2" dump xmltree "$APK" --file AndroidManifest.xml \
  | grep -E "service|foregroundServiceType|RECORD_AUDIO|SYSTEM_ALERT|FOREGROUND_SERVICE" || true
echo "== apksigner verify =="
"$BT/apksigner" verify --verbose "$APK" | head -20
echo "== dex strings (listening/dispatch/skills) =="
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
(cd "$TMP" && unzip -q "$OLDPWD/$APK" classes.dex 2>/dev/null || unzip -q "$APK" classes.dex)
for needle in "Heard" "Sending to local AI" "Route: Skill" "Listening diagnostics" \
  "Test microphone" "ACTION MODE" "WHATSAPP_MESSAGE" "COMPOSE_EMAIL" \
  "POINT_OUT" "Hey Orbit" "Terminal result" \
  "Vosk model" "vosk wake" "Download Vosk" \
  "Post-wake " "Return to wake" \
  "Suna nahi. Dobara bolo." "no Claude/AI wait" \
  "Setup adhoora hai" "Accessibility OFF" "Always Listening OFF" \
  "vosk session listening" "switching to Vosk session" \
  "partial dispatch" "Heard command" "Dispatched:" "queue watchdog"; do
  if strings "$TMP/classes.dex" | grep -q "$needle"; then
    echo "  dex contains: $needle"
  else
    echo "  MISSING in dex: $needle"; exit 1
  fi
done
for absent in "Code Studio" "code-server" "Ask Offline AI"; do
  if strings "$TMP/classes.dex" | grep -q "$absent"; then
    echo "  WARNING still in dex: $absent"
  else
    echo "  dex absent (deferred): $absent"
  fi
done
echo "== native libs =="
unzip -l "$APK" | grep -E "lib/.*\.so" || { echo "MISSING native libs"; exit 1; }
unzip -l "$APK" | grep -q "lib/arm64-v8a/libvosk.so" \
  || { echo "MISSING arm64 libvosk.so"; exit 1; }
unzip -l "$APK" | grep -q "lib/arm64-v8a/libjnidispatch.so" \
  || { echo "MISSING arm64 libjnidispatch.so"; exit 1; }
echo "  arm64 libvosk.so + libjnidispatch.so present"
ls -lh "$APK"
echo "check-apk: OK"
