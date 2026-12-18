#!/usr/bin/env bash
# Orbit on Ubuntu, with everything inside one folder you choose: the code,
# Python, Rust, Ollama, its models, the speech models and the caches. Point
# --dir at a second disk to keep the system disk free.
#
#   bash install.sh --dir /media/$USER/DATA/orbit-home
#
# Then:  /media/$USER/DATA/orbit-home/bin/orbit-ubuntu start
#        /media/$USER/DATA/orbit-home/bin/orbit-ubuntu ask "open the text editor"
#
# Options:
#   --dir PATH             the folder for everything (required)
#   --model NAME           the Ollama model (default qwen3-vl:8b; qwen3-vl:4b needs less memory)
#   --no-ollama            skip Ollama (use a key or another server instead)
#   --use-system-ollama    use an Ollama already installed on this PC, models still in --dir
#   --ollama-archive FILE  install Ollama from this downloaded ollama-linux-amd64.tar.zst
#   --no-speech            skip the speech models (about 900 MB)
#   --no-model             skip downloading the Ollama model now
#   --quick                skip the full Python test suite (the other checks still run)
#   --voice-sample FILE    also check that a 16-bit WAV of your voice is understood
#   --repo URL --branch B  where to get Orbit (default: prashant977/orbit, main)
#
# Needs: Ubuntu 22.04 or 24.04 (x86_64), sudo for the system packages, and
# about 25 GB free in --dir with the default model.
set -euo pipefail

DIR=""
MODEL="qwen3-vl:8b"
OLLAMA=install
OLLAMA_ARCHIVE=""
SPEECH=1
PULL=1
QUICK=0
VOICE_SAMPLE=""
REPO="https://github.com/prashant977/orbit.git"
BRANCH=""
RUST_TOOLCHAIN="1.98.1"

say() { printf '\n\033[1;36m==> %s\033[0m\n' "$*"; }
warn() { printf '\033[1;33m!! %s\033[0m\n' "$*" >&2; }
die() { printf '\033[1;31mxx %s\033[0m\n' "$*" >&2; exit 1; }

while [ $# -gt 0 ]; do
  case "$1" in
    --dir) DIR=${2:?--dir needs a folder}; shift 2 ;;
    --model) MODEL=${2:?--model needs a name}; shift 2 ;;
    --no-ollama) OLLAMA=none; shift ;;
    --use-system-ollama) OLLAMA=system; shift ;;
    --ollama-archive) OLLAMA_ARCHIVE=${2:?}; shift 2 ;;
    --no-speech) SPEECH=0; shift ;;
    --no-model) PULL=0; shift ;;
    --quick) QUICK=1; shift ;;
    --voice-sample) VOICE_SAMPLE=$(readlink -f "${2:?}"); shift 2 ;;
    --repo) REPO=${2:?}; shift 2 ;;
    --branch) BRANCH=${2:?}; shift 2 ;;
    -h|--help) sed -n '2,25p' "$0"; exit 0 ;;
    *) die "unknown option $1 (see --help)" ;;
  esac
done

[ -n "$DIR" ] || die "say where to install: --dir /path/on/your/big/disk (find it with: lsblk -f; df -h)"
[ "$(uname -s)" = Linux ] || die "this script is for Ubuntu"
[ "$(uname -m)" = x86_64 ] || die "only x86_64 is supported for now"
. /etc/os-release 2>/dev/null || true
[ "${ID:-}" = ubuntu ] || warn "this is ${PRETTY_NAME:-not Ubuntu}; the steps are written for Ubuntu 22.04 and 24.04"

mkdir -p "$DIR" || die "cannot create $DIR (is the disk mounted, and is it yours? try: sudo chown $USER \"$DIR\")"
DIR=$(cd "$DIR" && pwd)
[ -w "$DIR" ] || die "$DIR is not writable by $USER (try: sudo chown $USER \"$DIR\")"
case "$(stat -f -c %T "$DIR" 2>/dev/null)" in
  msdos|vfat|exfat|fuseblk|ntfs|ntfs3)
    die "$DIR is on an NTFS or FAT disk, which cannot hold a Python venv or Ollama's files. Pick a folder on an ext4 disk (lsblk -f shows each disk's type)" ;;
esac
FREE_GB=$(df -BG --output=avail "$DIR" | tail -1 | tr -dc 0-9)
[ "${FREE_GB:-0}" -ge 15 ] || warn "only ${FREE_GB} GB free in $DIR; the default model and tools need about 25 GB"

# Everything Orbit, Python, Rust, Ollama and the models write goes in $DIR.
mkdir -p "$DIR"/{bin,cache/pip,tmp,models,data,logs,rust}
export PIP_CACHE_DIR="$DIR/cache/pip" TMPDIR="$DIR/tmp"
export RUSTUP_HOME="$DIR/rust/rustup" CARGO_HOME="$DIR/rust/cargo"
export ORBIT_MODELS_DIR="$DIR/models" ORBIT_DATA_DIR="$DIR/data"
export UV_CACHE_DIR="$DIR/cache/uv" UV_PYTHON_INSTALL_DIR="$DIR/python"
export PATH="$CARGO_HOME/bin:$PATH"

say "1/7 System packages (needs sudo once)"
PKGS=(git curl ca-certificates zstd build-essential pkg-config python3 python3-venv python3-dev
      libportaudio2 xvfb at-spi2-core dbus dbus-x11 python3-gi gir1.2-gtk-3.0 x11-utils)
missing=()
for p in "${PKGS[@]}"; do dpkg -s "$p" >/dev/null 2>&1 || missing+=("$p"); done
if [ ${#missing[@]} -gt 0 ]; then
  sudo apt-get update
  sudo apt-get install -y "${missing[@]}"
else
  echo "all present"
fi

say "2/7 Orbit's code in $DIR/orbit"
if [ -d "$DIR/orbit/.git" ]; then
  git -C "$DIR/orbit" pull --ff-only || warn "could not update $DIR/orbit; using it as it is"
else
  git clone ${BRANCH:+--branch "$BRANCH"} "$REPO" "$DIR/orbit"
fi
cd "$DIR/orbit"

say "3/7 Python 3.12 and the brain"
PY=""
for c in python3.13 python3.12 python3; do
  if command -v "$c" >/dev/null && "$c" -c 'import sys; sys.exit(not (3, 12) <= sys.version_info[:2] < (3, 14))'; then
    PY=$(command -v "$c"); break
  fi
done
if [ -z "$PY" ]; then
  # Ubuntu 22.04 has Python 3.10: uv brings 3.12 into $DIR/python.
  [ -x "$DIR/bin/uv" ] || curl -LsSf https://astral.sh/uv/install.sh | env UV_INSTALL_DIR="$DIR/bin" UV_NO_MODIFY_PATH=1 sh
  "$DIR/bin/uv" python install 3.12
  PY=$("$DIR/bin/uv" python find 3.12)
fi
echo "using $PY ($("$PY" --version))"
[ -x .venv/bin/python ] || "$PY" -m venv .venv
.venv/bin/python -m pip install --disable-pip-version-check -q --upgrade pip
.venv/bin/python -m pip install --disable-pip-version-check -q -e ".[voice,local-stt,natural-voice,dev]"
.venv/bin/orbit --version

say "4/7 Rust $RUST_TOOLCHAIN and the Linux client (orbit-linux)"
# An existing rustup is reused; its toolchain still goes in $DIR/rust.
if ! command -v rustup >/dev/null; then
  curl --proto '=https' --tlsv1.2 -sSf https://sh.rustup.rs |
    sh -s -- -y --no-modify-path --profile minimal --default-toolchain "$RUST_TOOLCHAIN"
fi
rustup toolchain install "$RUST_TOOLCHAIN" --profile minimal --no-self-update
rustup run "$RUST_TOOLCHAIN" cargo build --release --locked --manifest-path clients/Cargo.toml -p orbit-linux
ln -sf "$DIR/orbit/clients/target/release/orbit-linux" "$DIR/bin/orbit-linux"

OLLAMA_BIN=""
OLLAMA_PORT=11434
if [ "$OLLAMA" != none ]; then
  say "5/7 Ollama, with its models in $DIR/ollama/models"
  mkdir -p "$DIR/ollama/models"
  if [ "$OLLAMA" = system ]; then
    OLLAMA_BIN=$(command -v ollama) || die "--use-system-ollama: no ollama on PATH"
  else
    if [ ! -x "$DIR/ollama/bin/ollama" ]; then
      archive=$OLLAMA_ARCHIVE
      if [ -z "$archive" ]; then
        archive="$DIR/tmp/ollama-linux-amd64.tar.zst"
        curl -fL --retry 3 -o "$archive" \
          https://github.com/ollama/ollama/releases/latest/download/ollama-linux-amd64.tar.zst
      fi
      tar --zstd -xf "$archive" -C "$DIR/ollama"
      [ -n "$OLLAMA_ARCHIVE" ] || rm -f "$archive"
    fi
    OLLAMA_BIN="$DIR/ollama/bin/ollama"
  fi
  "$OLLAMA_BIN" --version 2>/dev/null | tail -1 || true
  # A system Ollama service may already hold 11434: ours uses 11435 then.
  # A rerun keeps the port it chose the first time.
  if [ -f "$DIR/orbit.env" ]; then
    OLLAMA_PORT=$(sed -n 's/^ORBIT_OLLAMA_PORT="\(.*\)"$/\1/p' "$DIR/orbit.env")
    OLLAMA_PORT=${OLLAMA_PORT:-11434}
  elif curl -fs "http://127.0.0.1:11434/api/version" >/dev/null 2>&1; then
    OLLAMA_PORT=11435
  fi
fi

cat >"$DIR/orbit.env" <<EOF
# Written by scripts/ubuntu/install.sh. Read by bin/orbit-ubuntu.
ORBIT_HOME_DIR="$DIR"
ORBIT_MODELS_DIR="$DIR/models"
ORBIT_DATA_DIR="$DIR/data"
ORBIT_OLLAMA_BIN="$OLLAMA_BIN"
ORBIT_OLLAMA_PORT="$OLLAMA_PORT"
ORBIT_OLLAMA_MODEL="$MODEL"
ORBIT_PROVIDER="${OLLAMA_BIN:+ollama:$MODEL}"
ORBIT_STT="hindi-english:v1"
ORBIT_BRAIN_PORT="8765"
EOF
install -m 755 scripts/ubuntu/orbit-ubuntu "$DIR/bin/orbit-ubuntu"
ORB="$DIR/bin/orbit-ubuntu"

if [ -n "$OLLAMA_BIN" ]; then
  "$ORB" start-ollama
  if [ "$PULL" = 1 ]; then
    "$ORB" pull "$MODEL" || warn "could not download $MODEL now; later run: $ORB pull $MODEL"
  fi
fi

say "6/7 Speech models (on this PC, in $DIR/models)"
if [ "$SPEECH" = 1 ]; then
  .venv/bin/orbit speech-model install hindi-english:v1 || warn "speech model download failed; later run: $ORB setup-speech"
  .venv/bin/python -m orbit.audio.tts || warn "natural voice download failed; Orbit works without it"
else
  echo "skipped (--no-speech)"
fi

say "7/7 Checks"
FAILED=()
if [ "$QUICK" = 0 ]; then
  mkdir -p .scratch
  .venv/bin/python -m pytest -p no:cacheprovider -q --basetemp "$DIR/tmp/pytest" || FAILED+=("Python tests")
fi
rustup run "$RUST_TOOLCHAIN" cargo test --release --locked --manifest-path clients/Cargo.toml -p orbit-linux -q ||
  FAILED+=("Linux client tests")
PATH="$(dirname "$(rustup which --toolchain "$RUST_TOOLCHAIN" cargo)"):$PATH" \
  FIXTURE_PYTHON=$("$ORB" gtk-python) ORBIT_PYTHON="$DIR/orbit/.venv/bin/python" \
  clients/linux/scripts/e2e.sh || FAILED+=("Linux end-to-end on a virtual screen")
if [ -n "$OLLAMA_BIN" ] && [ "$PULL" = 1 ]; then
  "$ORB" selftest || FAILED+=("one request through Ollama")
fi
if [ -n "$VOICE_SAMPLE" ]; then
  "$ORB" hear "$VOICE_SAMPLE" || FAILED+=("your voice sample")
fi

echo
if [ ${#FAILED[@]} -eq 0 ]; then
  say "Orbit is ready in $DIR"
else
  warn "Installed in $DIR, but these checks failed: ${FAILED[*]}"
fi
cat <<EOF

Use it:
  $ORB start                       # Ollama and the brain, in the background
  $ORB ask "open the text editor"  # prints what it would do (dry run)
  $ORB ask --mode guide "where is the Wi-Fi setting?"
  $ORB talk                        # speak instead of typing
  $ORB stop

Add it to your PATH:  echo 'export PATH="$DIR/bin:\$PATH"' >> ~/.bashrc
EOF
[ ${#FAILED[@]} -eq 0 ]
