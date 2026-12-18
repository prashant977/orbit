#!/usr/bin/env bash
# Build the app for the system this runs on: orbit_<version>_amd64.deb on Ubuntu,
# Orbit-<version>-<arch>.dmg on macOS, in clients/desktop/out. Nothing is
# signed with a certificate or published. Needs Python 3.12.
set -euo pipefail
cd "$(dirname "$0")/../.."
out=clients/desktop/out
rm -rf "$out" && mkdir -p "$out"
python3 -m venv "$out/venv"
py="$out/venv/bin/python"
"$py" -m pip install -q --disable-pip-version-check ".[desktop-app,voice,local-stt,natural-voice]" pyinstaller==6.22.3
version=$("$py" -c "import orbit; print(orbit.__version__)")

if [ "$(uname)" = Darwin ]; then
  cp app/Resources/AppIcon.icns "$out/Orbit.icns"
  extra=(--icon "$PWD/$out/Orbit.icns" --osx-bundle-identifier io.github.prashant977.orbit.desktop)
else
  extra=()
fi
"$py" -m PyInstaller --noconfirm --log-level ERROR --windowed --name Orbit \
  --distpath "$out/dist" --workpath "$out/work" --specpath "$out" \
  --collect-all orbit --collect-all kokoro_onnx --collect-all espeakng_loader --collect-all phonemizer \
  --collect-all language_tags --collect-all segments --collect-all csvw --collect-all onnx_asr --collect-submodules keyring \
  --copy-metadata keyring --exclude-module tkinter "${extra[@]}" clients/desktop/orbit_app.py

if [ "$(uname)" = Darwin ]; then
  app="$out/dist/Orbit.app"
  plist="$app/Contents/Info.plist"
  set_key() { /usr/libexec/PlistBuddy -c "Delete :$1" "$plist" 2>/dev/null || true; /usr/libexec/PlistBuddy -c "Add :$1 $2 $3" "$plist"; }
  set_key CFBundleShortVersionString string "$version"
  set_key LSUIElement bool true
  set_key LSMinimumSystemVersion string 14.0
  set_key NSMicrophoneUsageDescription string "Orbit listens for what you ask it to do."
  set_key NSAppleEventsUsageDescription string "Orbit changes the dark or light look and shuts down when you ask it to."
  codesign --force --deep --sign - "$app"  # no certificate: macOS asks the user to allow it once
  codesign --verify --deep --strict "$app"
  mkdir "$out/dmg"
  cp -R "$app" "$out/dmg/"
  ln -s /Applications "$out/dmg/Applications"
  hdiutil create -quiet -volname Orbit -srcfolder "$out/dmg" -format UDZO "$out/Orbit-$version-$(uname -m).dmg"
else
  root="$out/deb"
  mkdir -p "$root/opt" "$root/DEBIAN" "$root/usr/bin" "$root/usr/share/applications" "$root/usr/share/icons/hicolor/256x256/apps"
  cp -R "$out/dist/Orbit" "$root/opt/orbit"
  ln -s /opt/orbit/Orbit "$root/usr/bin/orbit-app"
  QT_QPA_PLATFORM=offscreen "$py" -c "
import sys
from PySide6.QtWidgets import QApplication
q = QApplication([])
from orbit.app import icon
assert icon().pixmap(256, 256).save(sys.argv[1])" "$root/usr/share/icons/hicolor/256x256/apps/orbit.png"
  cat > "$root/usr/share/applications/orbit.desktop" <<EOF
[Desktop Entry]
Type=Application
Name=Orbit
Comment=Talk to your computer, and it does the clicking and typing
Exec=/opt/orbit/Orbit
Icon=orbit
Categories=Utility;Accessibility;
EOF
  cat > "$root/DEBIAN/control" <<EOF
Package: orbit-app
Version: $version
Architecture: $(dpkg --print-architecture)
Maintainer: prashant977 <prashant977@users.noreply.github.com>
Installed-Size: $(du -sk "$root/opt" | cut -f1)
Depends: libportaudio2, libxcb-cursor0, libxcb-icccm4, libxcb-keysyms1, libxcb-shape0, libxkbcommon-x11-0, libegl1, libgl1, libdbus-1-3, libfontconfig1, libxrandr2, libxfixes3, xdg-utils, xdg-user-dirs, libglib2.0-bin, pulseaudio-utils
Recommends: gnome-keyring, speech-dispatcher, fonts-noto-core, curl
Section: utils
Priority: optional
Homepage: https://github.com/prashant977/orbit
Description: Talk to your computer, and it does the clicking and typing
 A voice assistant that sees the screen and uses the mouse and keyboard.
EOF
  dpkg-deb --root-owner-group --build "$root" "$out/orbit_${version}_$(dpkg --print-architecture).deb" >/dev/null
fi
ls -l "$out"/*.deb "$out"/*.dmg 2>/dev/null || true
