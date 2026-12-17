"""Reads replies aloud with Kokoro, a natural voice that runs on this computer.

Optional: `pip install kokoro-onnx==0.6.1`, then `python -m orbit.audio.tts`
downloads the model once (about 340 MB, checked against its SHA-256). Without
it the Windows app uses the voices built into Windows."""

from __future__ import annotations

import hashlib
import os
import re
import sys
import threading
from importlib.util import find_spec
from pathlib import Path
from queue import Empty, Queue

from .local_speech import models_root, shipped

_FROM = "https://github.com/thewh1teagle/kokoro-onnx/releases/download/model-files-v1.1/"
FILES = {  # name: (bytes, sha256)
    "kokoro-v1.0.onnx": (325505369, "beb0d1848dee9a49da392cc3df26958d46cfa35d321edf434f52949153f0df3a"),
    "voices-v1.0.bin": (28214398, "bca610b8308e8d99f32e6fe4197e7ec01679264efed0cac9140fe9c29f1fbf7d"),
}
VOICES = {  # shown: Kokoro's name. The first is the default.
    "Heart (woman, American)": "af_heart",
    "Bella (woman, American)": "af_bella",
    "Michael (man, American)": "am_michael",
    "Fenrir (man, American)": "am_fenrir",
    "Emma (woman, British)": "bf_emma",
    "George (man, British)": "bm_george",
    "Alpha (woman, Hindi)": "hf_alpha",
    "Omega (man, Hindi)": "hm_omega",
}
RATE = 24000  # Kokoro's
_HINDI = re.compile(r"[\u0900-\u097f]")


def folder() -> Path:
    return shipped("kokoro", {n: size for n, (size, _) in FILES.items()}) or models_root() / "kokoro"


def installed() -> bool:
    return find_spec("kokoro_onnx") is not None and all(
        (folder() / n).is_file() and (folder() / n).stat().st_size == size for n, (size, _) in FILES.items()
    )


def sentences(text: str) -> list[str]:
    """`text` as it is said: no Markdown, no web addresses, one sentence each,
    so the first is heard while the rest are still being made."""
    text = re.sub(r"\[([^\]]+)\]\([^)]*\)", r"\1", text)
    text = re.sub(r"https?://(?:www\.)?([^\s/]+)\S*", r"\1", text)
    text = re.sub(r"[*`#|]+|^\s*[-•]\s+", " ", text, flags=re.M)
    # A long sentence is split at a comma too: making it all would leave a pause.
    parts = [p for s in re.split(r"(?<=[.!?।])\s+|\n+", text) for p in re.findall(r".{45,}?[,;:](?=\s.{15})|.+", s)]
    # The first words are kept short: nothing is heard until they are made.
    if parts and (m := re.match(r"(.{12,}?[,;:]|.{25,}?(?= (?:and|but|so|because|or) ))\s+(.{12,})", parts[0])):
        parts[:1] = [m[1], m[2]]
    return [p for p in (re.sub(r"\s+", " ", p).strip() for p in parts) if re.search(r"\w", p)]


class NaturalVoice:
    def __init__(self):
        """Loads the model (a few seconds)."""
        import onnxruntime as rt
        from kokoro_onnx import Kokoro

        options = rt.SessionOptions()
        options.intra_op_num_threads = os.cpu_count() or 4  # on battery fewer fall behind the talking
        options.add_session_config_entry("session.intra_op.allow_spinning", "0")  # idle threads must not eat the CPU
        session = rt.InferenceSession(str(folder() / "kokoro-v1.0.onnx"), options, providers=["CPUExecutionProvider"])
        self._kokoro = Kokoro.from_session(session, str(folder() / "voices-v1.0.bin"))
        self._one = threading.Lock()
        self.make("Ready.", "")  # the first one is slow

    def make(self, sentence: str, voice: str):
        """(samples, rate) of one sentence."""
        name = VOICES.get(voice) or next(iter(VOICES.values()))
        lang = "en-gb" if name.startswith("b") else "en-us"
        if _HINDI.search(sentence):
            lang, name = "hi", name if name.startswith("h") else ("hm_omega" if name[1] == "m" else "hf_alpha")
        return self._kokoro.create(sentence, voice=name, lang=lang, speed=1.08)

    def say(self, text: str, voice: str, stop: threading.Event, echo=None) -> None:
        """Reads `text` through the speakers; returns when done or `stop` is set.
        `echo`: the audio.echo.Echo that has to know what is played."""
        import numpy as np
        import sounddevice as sd

        from .echo import DUCK, to_16k

        ready: Queue = Queue(maxsize=2)

        def produce() -> None:
            try:
                for s in sentences(text):
                    while echo and echo.duck and not stop.is_set():
                        stop.wait(0.05)  # the CPU is needed to understand the user
                    if stop.is_set():
                        break
                    ready.put((*self.make(s, voice), s[-1] in ".!?।"))
                ready.put(None)
            except Exception as exc:
                ready.put(exc)

        with self._one:
            maker = threading.Thread(target=produce, name="voice", daemon=True)
            maker.start()
            stream = None
            try:
                # Opened while the first words are being made: it takes a moment too.
                stream = sd.OutputStream(samplerate=RATE, channels=1, dtype="float32")
                stream.start()
                if echo:
                    echo.lag = float(getattr(stream, "latency", 0) or 0)
                step, loud, begun = RATE // 20, 1.0, False

                def play(block, known) -> None:
                    """One block, louder or softer step by step."""
                    nonlocal loud
                    was, loud = loud, DUCK if echo and echo.duck else 1.0
                    if echo:
                        echo.played(known * np.linspace(was, loud, len(known), dtype="f4"))
                    stream.write((block * np.linspace(was, loud, len(block), dtype="f4")).reshape(-1, 1))

                def next_one():
                    """The next sentence; silence meanwhile, so the echo stays in step."""
                    while begun:
                        try:
                            return ready.get_nowait()
                        except Empty:
                            play(np.zeros(step, "f4"), np.zeros(step * 2 // 3, "f4"))
                    return ready.get()

                while (item := next_one()) is not None:
                    if isinstance(item, Exception):
                        raise item
                    samples, rate, _ = item
                    samples = np.concatenate([samples, np.zeros(rate // 8 if item[2] else 0)]).astype("f4")
                    samples = np.pad(samples, (0, -len(samples) % step))
                    known, begun = to_16k(samples), True
                    for i in range(0, len(samples), step):
                        if stop.is_set():
                            return
                        play(samples[i : i + step], known[i * 2 // 3 : (i + step) * 2 // 3])
                        while echo and echo.duck and not stop.is_set():  # someone talks: wait here
                            play(np.zeros(step, "f4"), np.zeros(step * 2 // 3, "f4"))
                stream.stop()  # plays out what is buffered
            finally:
                done, stopped = not maker.is_alive(), stop.is_set()
                if stopped and stream is not None:
                    stream.abort()  # silent now, not when the maker is done
                stop.set()
                while not done:  # let the maker finish its sentence and leave
                    while not ready.empty():
                        ready.get_nowait()
                    maker.join(0.05)
                    done = not maker.is_alive()
                if stream is not None:
                    stream.close()


def fetch(into: Path, files: dict[str, tuple[str, int, str]]) -> None:
    """Download `files`, name: (url, bytes, sha256), that are not there yet. A
    file gets its name only after its hash matched."""
    import httpx

    into.mkdir(parents=True, exist_ok=True)
    for name, (url, size, sha) in files.items():
        path = into / name
        if path.is_file() and path.stat().st_size == size:
            continue
        print(f"Downloading {name} ({size / 1e6:.0f} MB)...", file=sys.stderr, flush=True)
        part, digest = path.with_suffix(".part"), hashlib.sha256()
        with httpx.stream("GET", url, follow_redirects=True, timeout=60) as r, part.open("wb") as f:
            r.raise_for_status()
            for chunk in r.iter_bytes(1 << 20):
                digest.update(chunk)
                f.write(chunk)
        if digest.hexdigest() != sha:
            part.unlink()
            raise RuntimeError(f"{name} is not the expected file; it was deleted")
        part.replace(path)


def install() -> None:
    fetch(folder(), {name: (_FROM + name, *rest) for name, rest in FILES.items()})


if __name__ == "__main__":
    install()
    sys.exit(0 if installed() else "the voice files are here, but kokoro-onnx is not installed")
