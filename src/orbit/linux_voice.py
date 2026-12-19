"""Voice for the Linux client: speak, Orbit turns it into text on this PC,
and orbit-linux carries out the request.

    python -m orbit.linux_voice                      # microphone, Enter to start and stop
    python -m orbit.linux_voice --wav sample.wav     # a recorded request instead

The speech is recognized on this PC with an on-device model (orbit
speech-model install ...), so no audio leaves it. Each request then runs
`orbit-linux --text ...` against the brain (orbit serve), in the mode you pick:
dry-run (the default: prints what it would do, touches nothing), guide or
background. Saying "stop", "exit" or "बंद करो" ends the loop.
"""

from __future__ import annotations

import argparse
import asyncio
import shutil
import subprocess
import sys
import wave
from pathlib import Path
from typing import Callable

RATE = 16000
MODES = ("dry-run", "guide", "background")
DEFAULT_BRAIN = "ws://127.0.0.1:8765/v1/session"
STOP_WORDS = {"stop", "exit", "quit", "bye", "बंद करो", "रुको", "बस"}


def read_wav(path: str | Path) -> bytes:
    """16-bit PCM, mono, at RATE: other rates and stereo are converted."""
    with wave.open(str(path), "rb") as w:
        if w.getsampwidth() != 2:
            raise ValueError(f"{path}: needs 16-bit PCM WAV, got {8 * w.getsampwidth()}-bit")
        channels, rate, frames = w.getnchannels(), w.getframerate(), w.readframes(w.getnframes())
    if channels == 1 and rate == RATE:
        return frames
    import numpy as np

    samples = np.frombuffer(frames, dtype="<i2").astype(np.float32)
    if channels > 1:
        samples = samples.reshape(-1, channels).mean(axis=1)
    if rate != RATE and len(samples):
        n = max(1, round(len(samples) * RATE / rate))
        samples = np.interp(np.linspace(0, len(samples) - 1, n), np.arange(len(samples)), samples)
    return np.clip(samples, -32768, 32767).astype("<i2").tobytes()


def record(prompt: Callable[[str], str] = input) -> bytes:
    """Push to talk: Enter starts, Enter stops. Needs sounddevice and PortAudio
    (sudo apt install libportaudio2)."""
    import sounddevice as sd

    chunks: list[bytes] = []

    def take(data, _frames, _time, _status):
        chunks.append(bytes(data))

    prompt("Press Enter and speak; press Enter again when you finish. ")
    with sd.RawInputStream(samplerate=RATE, channels=1, dtype="int16", callback=take):
        prompt("Listening... ")
    return b"".join(chunks)


def is_stop(text: str) -> bool:
    return text.strip().strip(".!?।").lower() in STOP_WORDS


def client_command(client: str, brain: str, mode: str, text: str, seconds: int | None = None) -> list[str]:
    wait = ["--seconds", str(seconds)] if seconds else []
    return [client, "--brain", brain, "--mode", mode, *wait, "--text", text]


def find_client(explicit: str | None) -> str | None:
    if explicit:
        return explicit
    built = Path(__file__).resolve().parents[2] / "clients/target/release/orbit-linux"
    return str(built) if built.is_file() else shutil.which("orbit-linux")


async def transcribe(stt, pcm: bytes) -> str:
    if not pcm:
        return ""
    return (await stt.transcribe(pcm, RATE)).strip()


def main(argv: list[str] | None = None, run=subprocess.run, prompt: Callable[[str], str] = input) -> int:
    from .audio.stt import make_stt
    from .config import load_config

    p = argparse.ArgumentParser(prog="python -m orbit.linux_voice", description=__doc__.split("\n\n")[0])
    p.add_argument("--stt", default="hindi-english:v1", help="speech model, e.g. hindi-english:v1, parakeet:v3")
    p.add_argument("--wav", action="append", help="use this 16-bit WAV instead of the microphone (repeatable)")
    p.add_argument("--mode", choices=MODES, default="dry-run")
    p.add_argument("--brain", default=DEFAULT_BRAIN)
    p.add_argument("--client", help="path to orbit-linux (default: the one built in this folder)")
    p.add_argument("--seconds", type=int, help="how long orbit-linux may take per request")
    p.add_argument("--once", action="store_true", help="one request, then exit")
    p.add_argument("--transcribe-only", action="store_true", help="print what was heard; run nothing")
    args = p.parse_args(argv)

    client = None if args.transcribe_only else find_client(args.client)
    if not args.transcribe_only and not client:
        print(
            "orbit-linux not found: build it (cargo build --release -p orbit-linux) or pass --client", file=sys.stderr
        )
        return 2
    try:
        stt = make_stt(args.stt, load_config())
    except Exception as exc:  # unknown spec, missing model runtime
        print(f"speech-to-text {args.stt!r} is not ready: {exc}", file=sys.stderr)
        return 2

    sources = list(args.wav or [])
    status = 0
    while True:
        if args.wav:
            if not sources:
                break
            pcm = read_wav(sources.pop(0))
        else:
            try:
                pcm = record(prompt)
            except (EOFError, KeyboardInterrupt):
                break
        try:
            text = asyncio.run(transcribe(stt, pcm))
        except Exception as exc:  # model not installed, audio too long
            print(f"could not recognize the speech: {exc}", file=sys.stderr)
            return 1
        print(f"You said: {text}" if text else "Heard nothing.", flush=True)
        if text and is_stop(text):
            break
        if text and client:
            status = run(client_command(client, args.brain, args.mode, text, args.seconds)).returncode or status
        if args.once:
            break
    return status


if __name__ == "__main__":
    sys.exit(main())
