#!/data/data/com.termux/files/usr/bin/bash
# Orbit Brain setup for Termux — resumable and idempotent (v2.0).
# Only llama.cpp for the tiny Orbit Brain. Code Studio / VS Code are
# deferred to a later phase and are NOT installed here.
#
# Install Termux from F-Droid (not Play Store), then run:
#   bash termux-setup.sh
# Stuck? Ctrl+C, run termux-change-repo, rerun — installed steps skip.
set -u
export DEBIAN_FRONTEND=noninteractive

step() { echo; echo "[Step $1/4] $2"; }
have() { dpkg -s "$1" >/dev/null 2>&1; }
install_pkg() {
  if have "$1"; then echo "  $1 already installed ✓"; return 0; fi
  pkg install -y "$1" || pkg install -y "$1"
}

echo "== Orbit Brain setup (llama.cpp only) =="
termux-wake-lock 2>/dev/null || true

step 1 "Updating package lists (retry x3)"
ok=0
for i in 1 2 3; do
  if pkg update -y; then ok=1; break; fi
  echo "pkg update failed (try $i/3). Stuck? Ctrl+C, termux-change-repo, rerun."
  sleep 3
done
[ "$ok" = 1 ] || { echo "Change mirror and rerun."; exit 1; }

step 2 "Installing tmux/curl"
for p in tmux curl; do install_pkg "$p" || exit 1; done

step 3 "Installing TUR repo (llama.cpp)"
install_pkg tur-repo || exit 1
pkg update -y || true

step 4 "Installing llama.cpp"
install_pkg llama-cpp || exit 1

termux-setup-storage || true
echo
echo "Done. Orbit app se Orbit Brain Qwen2.5-0.5B download karo,"
echo "phir 'Copy Orbit Brain start command' Termux me chalao."
echo "Local AI: http://127.0.0.1:8081"
echo "Disable battery optimisation for Termux + Orbit."
