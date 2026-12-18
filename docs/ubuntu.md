# Orbit on Ubuntu

One script installs everything into a single folder you choose, so a second
disk can hold it all: the code, Python, Rust, Ollama, its AI model, the speech
models and every cache. Nothing goes on your system disk except the Ubuntu
packages that `apt` installs.

## What works on Ubuntu

| | |
|---|---|
| **Ubuntu** | 22.04 or 24.04, 64-bit (x86_64). Best in an X11 session ("Ubuntu on Xorg" on the login screen). Wayland works through its screen-sharing portal, which has had less testing. |
| **Typed requests** | `orbit-ubuntu ask "..."` |
| **Spoken requests** | `orbit-ubuntu talk`: press Enter, speak in Hindi or English, press Enter again. The speech is turned into text on your PC. |
| **AI** | A local model with Ollama (default `qwen3-vl:8b`), so requests and screenshots stay on your PC. A key for Gemini, OpenRouter and others works too. |
| **What it may do** | **dry-run** (default): plans every step and prints it, touches nothing. **guide**: explains and points, never acts. **background**: presses buttons and fills text fields through accessibility, without moving your mouse. |
| **Not yet on Ubuntu** | Moving the mouse and typing for you (the Windows app's "drive" mode): the Linux client refuses it until it has the same consent screen as Windows. There is no orb window or wake word yet; you use the terminal. |

## What you need

- About 25 GB free on the disk you pick (5 GB for the tools, 6 GB for
  `qwen3-vl:8b`, 1 GB for speech, the rest for updates and caches).
- 16 GB of RAM, or an NVIDIA GPU with 8 GB for a quick model. Ollama finds
  the GPU by itself when the NVIDIA driver is installed (`nvidia-smi` shows it).
  On a smaller PC use `--model qwen3-vl:4b`.
- `sudo` once, for the Ubuntu packages.
- A microphone for spoken requests (`arecord -l` lists them).

## 1. Find the big disk

```bash
lsblk -f        # every disk and partition, with its type (ext4, ntfs) and where it is mounted
df -h           # free space on each mounted disk
```

A 2 TB disk shows as about `1.8T`. Its mount point is in the MOUNTPOINTS
column, for example `/media/prashant/DATA` or `/mnt/data`.

- **Not mounted?** Open it once in the Files app, or mount it yourself:
  `sudo mkdir -p /mnt/data && sudo mount /dev/sdb1 /mnt/data` (use the name
  `lsblk` shows).
- **It must be ext4.** An NTFS or FAT disk (`ntfs`, `exfat`, `vfat` in
  `lsblk -f`) cannot hold a Python environment or Ollama's files; the script
  stops and says so.
- **It must be yours.** If you cannot write there:
  `sudo mkdir -p /mnt/data/orbit-home && sudo chown $USER: /mnt/data/orbit-home`.

## 2. Install

Replace `/mnt/data` with your disk's mount point:

```bash
mkdir -p /mnt/data/orbit-home
git clone https://github.com/prashant977/orbit.git /mnt/data/orbit-home/orbit
bash /mnt/data/orbit-home/orbit/scripts/ubuntu/install.sh --dir /mnt/data/orbit-home
```

It takes 15 to 40 minutes, most of it downloads. It shows seven steps:

1. **Ubuntu packages** with `apt` (asks for your password once): PortAudio
   for the microphone, Xvfb and GTK for the checks, build tools.
2. **Orbit's code** in `orbit-home/orbit`, updated if it is already there.
3. **Python 3.12 and Orbit's brain** in `orbit-home/orbit/.venv`. On Ubuntu
   22.04, which has Python 3.10, it fetches Python 3.12 into `orbit-home/python`.
4. **Rust and the Linux client** (`orbit-linux`), which looks at the screen and acts.
5. **Ollama** in `orbit-home/ollama`, and the model in `orbit-home/ollama/models`.
   If Ollama already runs on this PC, Orbit starts its own copy on port 11435.
6. **Speech models**: Hindi and English (about 870 MB) and the natural voice.
7. **Checks**: the test suite, the Linux client on a virtual screen, and one
   real question to your Ollama model, also on a virtual screen. At the end it
   prints `Orbit is ready`, or which check failed.

Add Orbit to your PATH so you can type `orbit-ubuntu` anywhere:

```bash
echo 'export PATH="/mnt/data/orbit-home/bin:$PATH"' >> ~/.bashrc && source ~/.bashrc
```

### Options

| Option | What it does |
|---|---|
| `--model qwen3-vl:4b` | a smaller model (any Ollama model that can read pictures) |
| `--use-system-ollama` | use the `ollama` already installed; its models for Orbit still go in `--dir` |
| `--no-ollama` | no Ollama: use a key instead (see below) |
| `--no-speech` | skip the speech models (typed requests only) |
| `--quick` | skip the full test suite |
| `--voice-sample me.wav` | also check that a recording of your voice is understood |

## 3. Use it

```bash
orbit-ubuntu start                                  # Ollama and the brain, in the background
orbit-ubuntu ask "open the text editor"             # dry run: prints each step, does nothing
orbit-ubuntu ask --mode guide "where do I change the wallpaper?"
orbit-ubuntu ask --mode background "type hello in the search box"
orbit-ubuntu talk                                   # speak instead of typing
orbit-ubuntu stop
```

While it runs, **press Esc twice** to stop everything. Say "stop" or
"बंद करो" in `talk` to end it.

Other commands: `orbit-ubuntu status`, `orbit-ubuntu logs`,
`orbit-ubuntu selftest` (one question on a virtual screen),
`orbit-ubuntu pull MODEL`.

## 4. Your voice

Orbit's Hindi and English speech model runs on your PC. To check it with a
recording, make a 5-second sample and see what Orbit heard:

```bash
arecord -f S16_LE -r 16000 -c 1 -d 5 sample.wav     # speak, for example: "Orbit, open the text editor"
orbit-ubuntu hear sample.wav
```

Any 16-bit WAV works; other rates and stereo are converted. Nothing is
recorded or kept by Orbit itself. To use only English, or another language,
change `ORBIT_STT` in `orbit-home/orbit.env` to `parakeet:v3` or
`whisper:small` and run `orbit-ubuntu setup-speech parakeet:v3`.

## 5. Choosing the model

`orbit-home/orbit.env` holds the settings. To change the model:

```bash
orbit-ubuntu pull qwen3-vl:4b
sed -i 's/^ORBIT_PROVIDER=.*/ORBIT_PROVIDER="ollama:qwen3-vl:4b"/' /mnt/data/orbit-home/orbit.env
orbit-ubuntu stop && orbit-ubuntu start
```

`OLLAMA_HOST=127.0.0.1:11434 /mnt/data/orbit-home/ollama/bin/ollama ps` shows
whether the model runs on the GPU (use port 11435 if the installer chose it). On the CPU an answer can take a minute.

**With a key instead of Ollama:** install with `--no-ollama`, then set
`ORBIT_PROVIDER="openrouter:google/gemini-3.1-flash-lite"` in `orbit.env` and
put `export OPENROUTER_API_KEY=...` in `~/.bashrc`. Requests and screenshots
then go to that service.

## Where everything goes

| Folder in `orbit-home` | What |
|---|---|
| `orbit/` | Orbit's code, its Python environment (`.venv`) and the built client |
| `ollama/` | Ollama itself and `models/` |
| `models/` | the speech models and the natural voice |
| `data/` | Orbit's memory and notes |
| `rust/`, `python/`, `cache/` | build tools and download caches |
| `logs/` | `brain.log`, `ollama.log` |
| `bin/orbit-ubuntu` | the command you use |

## Update and remove

```bash
cd /mnt/data/orbit-home/orbit && git pull
bash scripts/ubuntu/install.sh --dir /mnt/data/orbit-home --quick
```

To remove Orbit: `orbit-ubuntu stop`, delete the `orbit-home` folder, and
take the PATH line out of `~/.bashrc`.

## When something goes wrong

| You see | Do this |
|---|---|
| `no graphical session` | Run it in a terminal on the desktop, not over SSH. Over SSH: `export DISPLAY=:0` (X11 only). |
| `PortAudio library not found` | `sudo apt install libportaudio2` |
| `model '...' not found` | `orbit-ubuntu pull` then `orbit-ubuntu selftest` |
| `port 8765 is taken` | change `ORBIT_BRAIN_PORT` in `orbit.env` |
| `NTFS or FAT disk` | pick an ext4 folder |
| `The speech model ... is not downloaded` | `orbit-ubuntu setup-speech` |
| The end-to-end check fails with `gi` | `sudo apt install python3-gi gir1.2-gtk-3.0` |
| Anything else | `orbit-ubuntu logs`, and open an issue with them |

## For developers

```bash
cd orbit-home/orbit
.venv/bin/python -m pytest -q                     # brain tests
cargo test --manifest-path clients/Cargo.toml -p orbit-linux
FIXTURE_PYTHON=/usr/bin/python3 ORBIT_PYTHON=$PWD/.venv/bin/python clients/linux/scripts/e2e.sh
```

The Linux client's design, X11 and Wayland parts: [clients/README.md](../clients/README.md#linux-client).
