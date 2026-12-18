"""Speech-to-text on this computer: a small catalog of open models, run by
ONNX Runtime on the CPU through onnx-asr.

Specs: `parakeet:v3`, `canary:180m-flash`, `indicconformer:hi`, `whisper:small`,
`whisper:turbo`, and `hindi-english:v1`, which runs Parakeet and IndicConformer
on every utterance and keeps the one that is surer of what it heard.
A model is fetched once with `orbit speech-model install <spec>`, pinned to
one revision and checked against the hashes below. After that nothing leaves
the machine to transcribe.

Needs the `local-stt` extra (onnx-asr, onnxruntime, numpy). Orbit.dmg's
brain ships with it (hashed in scripts/brain-lock.txt) and install.sh adds it
on Python 3.12 or 3.13. Nothing installs Python packages at runtime: only
the model files are downloaded, each checked against its SHA-256.
"""

from __future__ import annotations

import asyncio
import contextlib
import hashlib
import importlib.metadata
import os
import shutil
import sys
import tempfile
import threading
import time
from concurrent.futures import ThreadPoolExecutor
from dataclasses import dataclass
from pathlib import Path
from typing import Callable, Iterable

import httpx

RATE = 16_000
# What parakeet-tdt-0.6b-v3 was trained on, from its model card.
PARAKEET_LANGUAGES = frozenset("bg hr cs da nl en et fi fr de el hu it lv lt mt pl pt ro sk sl es sv ru uk".split())
THREADS = 4  # more is slower for Parakeet on the machines measured
CHUNK = 1 << 20
# A .part file untouched this long is from a killed download, not one in progress.
STALE_PART_SECONDS = 600


UNSUPPORTED = (
    "On-device speech needs Python 3.12 or 3.13; Orbit runs on "
    f"{sys.version_info[0]}.{sys.version_info[1]} here. Install Python 3.13, delete the .venv folder in the Orbit folder, then run: make app"
)


NO_RUNTIME = (
    "On-device speech is not part of this brain (the local-stt extra). Orbit.dmg includes it; "
    "for a source install with Python 3.12 or 3.13, run in the Orbit folder: make app"
)


class LocalSpeechError(RuntimeError):
    """The local model cannot run. The message is for the user.

    `detail`: the whole reason, for brain.log, when the message is the short
    line push to talk shows (the app's overlay fits 40 characters)."""

    def __init__(self, message: str, detail: str | None = None):
        super().__init__(message)
        self.detail = detail or message


@dataclass(frozen=True)
class LocalModel:
    folder: str
    repo: str
    revision: str
    files: dict[str, tuple[str, int, str]]  # saved name: (name in the repo, bytes, sha256)
    kind: str  # onnx-asr's model type
    variant: str  # the file name suffix onnx-asr looks for
    languages: tuple[str, ...] = ()  # must be told the language, one of these; () detects it


MODELS = {
    "parakeet:v3": LocalModel(
        "parakeet-tdt-0.6b-v3-int8",
        "istupakov/parakeet-tdt-0.6b-v3-onnx",
        "676e7dfc730a954fba4463b3c03611ab513fa273",
        {
            "config.json": ("config.json", 131, "7bca5613d27a6afbd685bc7fed04a216e75370c5e62db1d14dbd97bbdc8b29cd"),
            "vocab.txt": ("vocab.txt", 93939, "d58544679ea4bc6ac563d1f545eb7d474bd6cfa467f0a6e2c1dc1c7d37e3c35d"),
            "decoder_joint-model.int8.onnx": (
                "decoder_joint-model.int8.onnx",
                18202004,
                "eea7483ee3d1a30375daedc8ed83e3960c91b098812127a0d99d1c8977667a70",
            ),
            "encoder-model.int8.onnx": (
                "encoder-model.int8.onnx",
                652183999,
                "6139d2fa7e1b086097b277c7149725edbab89cc7c7ae64b23c741be4055aff09",
            ),
        },
        "nemo-conformer-tdt",
        "int8",
    ),
    # The int8 encoder invents text on CPUs without VNNI (Intel Macs), so this
    # pairs the full-precision encoder with the int8 decoder.
    "canary:180m-flash": LocalModel(
        "canary-180m-flash-mix",
        "istupakov/canary-180m-flash-onnx",
        "a9b578f6113a23995e1e75224ead44db1582e74b",
        {
            "config.json": ("config.json", 193, "9aaa81c1b2c812b338e9ad4fbe008ce5e8f0dea54adcf7730b5409af0e494734"),
            "vocab.txt": ("vocab.txt", 53555, "2dae6fc7815f9640645e0c765522b278ee0cef49b482d91f6913e334628d3e77"),
            "decoder-model.mix.onnx": (
                "decoder-model.int8.onnx",
                85218444,
                "e606b2a5560c1d6f2438c81bca47788ba2a23fa084d2175bb3671d164dc80a2a",
            ),
            "encoder-model.mix.onnx": (
                "encoder-model.onnx",
                497039619,
                "412ba7a5e2c8c4b925ac3a3d7c2447e631c4d19c7908311a0709c3db36eb051f",
            ),
        },
        "nemo-conformer-aed",
        "mix",
        ("en", "de", "es", "fr"),
    ),
    "whisper:small": LocalModel(
        "whisper-small-quantized",
        "onnx-community/whisper-small",
        "36050c46d777d46dc4b5f43f6d90574fc38f8732",
        {
            "config.json": ("config.json", 2227, "457854d452f17661e197d74aee12b8e74fb75ba30ebfaa7426d0d61ea1e08a18"),
            "vocab.json": ("vocab.json", 1036584, "50d6a919f0a0601d56a04eb583c780d18553aa388254ba3158eb6a00f13e2c1a"),
            "added_tokens.json": (
                "added_tokens.json",
                34604,
                "9715fd2243b6f06a5858b5e32950d2853f73dd5bc201aafcf76f5082a2d8acd1",
            ),
            "encoder_model_quantized.onnx": (
                "onnx/encoder_model_quantized.onnx",
                92326160,
                "a43a83f3c5361cd591cfa7c36f14b43cf7cb22f47a415cc14a8d557be800fa92",
            ),
            "decoder_model_merged_quantized.onnx": (
                "onnx/decoder_model_merged_quantized.onnx",
                156750845,
                "ec07c3cbb64172c39791e26ee870a65ac22b458c36722bfe2776b3dbf741e0c9",
            ),
        },
        "whisper",
        "quantized",
    ),
    "whisper:turbo": LocalModel(
        "whisper-large-v3-turbo-quantized",
        "onnx-community/whisper-large-v3-turbo",
        "360ebcde2559d60bb474678be3c1de9ef347d01a",
        {
            "config.json": ("config.json", 1332, "35cd83669f75bc2867f3b3a4461850392d5e308cd6ea951c3700539883c28df1"),
            "vocab.json": ("vocab.json", 1036558, "e2aa043ef015641d363d8288e7c241c85e36a5c761fb303598e0710233344387"),
            "added_tokens.json": (
                "added_tokens.json",
                34648,
                "3c51f66c4c21f9e126970078f11ae77a78c74aee8df606ee9daba86e467108e0",
            ),
            "encoder_model_quantized.onnx": (
                "onnx/encoder_model_quantized.onnx",
                644822195,
                "d2f853dc3254fdc0079f55dd4433ea716ac98ec5574d3b475f288f2a77cebba9",
            ),
            "decoder_model_merged_quantized.onnx": (
                "onnx/decoder_model_merged_quantized.onnx",
                439936716,
                "61481bd3be3a445d5a4b9070e8f8b2c6cc4fbbbbdc9f0e7ed048a132b8b84e0d",
            ),
        },
        "whisper",
        "quantized",
    ),
    "indicconformer:hi": LocalModel(
        "indicconformer-hindi-int8",
        "meetsync/indic-conformer-onnx-sherpa",
        "e19ba0d2f49c243fe4ce79ae3334526a03e753ae",
        {
            "tokens.txt": ("tokens.txt", 73238, "743aeb755c4489bc734a6705578552b072ffb45055aeeb5db19ae7761a424882"),
            "model.int8.onnx": (
                "model.int8.onnx",
                196977855,
                "b99a01834cd1a72cd9be682a0b9543df6b152ef7dfceba88d3dbf59fbb77075d",
            ),
        },
        "indic-ctc",
        "int8",
    ),
}
DEFAULT = "parakeet:v3"
BILINGUAL = "hindi-english:v1"
# A spec made of several models: all hear the utterance, the surest one counts.
TOGETHER = {BILINGUAL: ("parakeet:v3", "indicconformer:hi")}


def parts(spec: str) -> tuple[str, ...]:
    return TOGETHER.get(spec, (spec,))


def fastest(language_code: str) -> str:
    """The quickest good model for a spoken language; "" is English and Hindi,
    whichever is spoken. Whisper always works through a 30 second window, so a
    two word command takes it seconds; the others take a fraction of one. It
    knows the languages they do not."""
    code = language_code.replace("_", "-").split("-")[0].lower()
    if code in ("", "auto", "hi"):
        return BILINGUAL
    if code in PARAKEET_LANGUAGES and (installed("parakeet:v3") or not installed("whisper:small")):
        return "parakeet:v3"
    return "whisper:small"


def is_local(spec: str) -> bool:
    return spec in MODELS or spec in TOGETHER


def models_root() -> Path:
    root = os.environ.get("ORBIT_MODELS_DIR")
    if root:
        return Path(root).expanduser()
    if sys.platform == "darwin":
        return Path.home() / "Library/Application Support/Orbit/models"
    return Path.home() / ".orbit/models"


def shipped(folder: str, sizes: dict[str, int]) -> Path | None:
    """The folder the Windows setup put next to the app, when it is complete.
    Only an administrator can write there, so later downloads go to models_root()."""
    root = os.environ.get("ORBIT_SHIPPED_MODELS")
    if not root:
        return None
    path = Path(root) / folder
    return path if all((path / n).is_file() and (path / n).stat().st_size == s for n, s in sizes.items()) else None


def model_dir(spec: str) -> Path:
    model = MODELS[spec]
    return shipped(model.folder, {n: size for n, (_, size, _) in model.files.items()}) or models_root() / model.folder


def other_copies() -> list[Path]:
    """Model folders of another app that may hold the same files (Handy)."""
    return [Path.home() / "Library/Application Support/com.pais.handy/models"] if sys.platform == "darwin" else []


def python_supported() -> bool:
    """The versions the extra's pins have wheels for (pyproject.toml)."""
    return (3, 12) <= sys.version_info[:2] < (3, 14)


def runtime_available() -> bool:
    """Whether the `local-stt` extra is installed. pip and uv write INSTALLER
    after a package's files, so an interrupted install does not count."""
    try:
        return all(
            importlib.metadata.distribution(d).read_text("INSTALLER") for d in ("onnx-asr", "onnxruntime", "numpy")
        )
    except importlib.metadata.PackageNotFoundError:
        return False


def problem(spec: str) -> str | None:
    """Why this model cannot run now and what to do about it, or None."""
    fix = f"Download it in Settings > Voice, or run: orbit speech-model install {spec}"
    if not python_supported():
        return UNSUPPORTED
    if not runtime_available():
        return NO_RUNTIME
    if not installed(spec):
        return f"The speech model {spec} is not downloaded. {fix}"
    return None


def installed(spec: str) -> bool:
    """Sizes only: the hashes were checked when the files were written."""
    if spec in TOGETHER:
        return all(installed(part) for part in parts(spec))
    folder = model_dir(spec)
    return all(
        (folder / n).is_file() and (folder / n).stat().st_size == size for n, (_, size, _) in MODELS[spec].files.items()
    )


def install(
    spec: str,
    progress: Callable[[float], None] = lambda _: None,
    *,
    copies: Iterable[Path] | None = None,
    http: httpx.Client | None = None,
) -> Path:
    """Copy or download the model. A file appears under its name only after
    its hash matched, so a stopped download never looks installed."""
    if spec in TOGETHER:
        missing = [p for p in parts(spec) if not installed(p)]
        sizes = [sum(size for _, size, _ in MODELS[p].files.values()) for p in missing]
        for i, part in enumerate(missing):
            before, size = sum(sizes[:i]), sizes[i]
            install(
                part,
                lambda done, before=before, size=size: progress((before + done * size) / sum(sizes)),
                copies=copies,
                http=http,
            )
        return models_root()
    model = MODELS[spec]
    folder = model_dir(spec)
    try:
        folder.mkdir(parents=True, exist_ok=True)
    except OSError as exc:
        raise LocalSpeechError(f"Cannot create the speech model folder: {exc.strerror or exc}") from exc
    total = sum(size for _, size, _ in model.files.values())
    done = 0
    # Parts of a download that was killed. A part that changed in the last
    # STALE_PART_SECONDS may be another installer's download in progress: on
    # Linux and macOS unlinking it would succeed and make that install fail.
    now = time.time()
    for stale in folder.glob("*.part"):
        with contextlib.suppress(OSError):
            if now - stale.stat().st_mtime > STALE_PART_SECONDS:
                stale.unlink()
    client = http or httpx.Client(follow_redirects=True, timeout=httpx.Timeout(30.0))
    try:
        for name, (remote, size, sha) in model.files.items():
            target = folder / name

            # The helper runs within this iteration with these file values.
            def save(chunks: Iterable[bytes], target=target, size=size, sha=sha, done=done) -> bool:
                digest, got = hashlib.sha256(), 0
                fd, temp_path = tempfile.mkstemp(prefix=f"{target.name}.", suffix=".part", dir=folder)
                part = Path(temp_path)
                try:
                    with os.fdopen(fd, "wb") as f:
                        for chunk in chunks:
                            got += len(chunk)
                            if got > size:
                                return False
                            f.write(chunk)
                            digest.update(chunk)
                            progress(min(1.0, (done + got) / total))
                    if digest.hexdigest() != sha:
                        return False
                    part.replace(target)
                    return True
                finally:
                    part.unlink(missing_ok=True)

            def read(path: Path) -> Iterable[bytes]:
                with path.open("rb") as f:
                    while chunk := f.read(CHUNK):
                        yield chunk

            sources = [target, *(d / model.folder / remote for d in (other_copies() if copies is None else copies))]
            try:
                ok = any(p.is_file() and p.stat().st_size == size and save(read(p)) for p in sources)
                if not ok:
                    with client.stream(
                        "GET", f"https://huggingface.co/{model.repo}/resolve/{model.revision}/{remote}"
                    ) as resp:
                        resp.raise_for_status()
                        ok = save(resp.iter_bytes(CHUNK))
            except httpx.HTTPError as exc:
                raise LocalSpeechError(
                    f"Download failed ({type(exc).__name__}). Check your connection and try again."
                ) from exc
            if not ok:
                raise LocalSpeechError(f"The downloaded file {name} is not the expected one. Try again.")
            done += size
    except OSError as exc:
        raise LocalSpeechError(f"Cannot save the speech model: {exc.strerror or exc}") from exc
    finally:
        if http is None:
            client.close()
    return folder


def remove(spec: str) -> None:
    if spec in TOGETHER:
        for part in parts(spec):
            remove(part)
        return
    folder = model_dir(spec)
    try:
        shutil.rmtree(folder)
    except OSError as exc:
        if isinstance(exc, FileNotFoundError) and not folder.exists():
            return
        raise LocalSpeechError(f"Cannot remove the speech model: {exc.strerror or exc}") from exc


def language(supported: tuple[str, ...]) -> str:
    """The user's first preferred language the model knows, else its first."""
    wanted = [os.environ.get("ORBIT_SPEECH_LANGUAGE", "")]
    if sys.platform == "darwin":
        try:
            from Foundation import NSLocale

            wanted += list(NSLocale.preferredLanguages())
        except ImportError:
            pass
    wanted.append(os.environ.get("LANG", ""))
    for tag in wanted:
        code = tag.replace("_", "-").split("-")[0].lower()
        if code in supported:
            return code
    return supported[0]


def _options():
    import onnxruntime as ort

    opts = ort.SessionOptions()
    opts.intra_op_num_threads = min(THREADS, os.cpu_count() or 1)
    opts.log_severity_level = 3
    return opts


class Model:
    sure = False

    def __init__(self, spec: str, sure: bool = False):
        """`sure`: also tell how sure it is of each transcript (`hear`)."""
        import numpy as np
        import onnx_asr

        m = MODELS[spec]
        self.np, self.spec, self.sure = np, spec, sure
        self.options = {"language": language(m.languages)} if m.languages else {}
        self.asr = onnx_asr.load_model(
            m.kind,
            str(model_dir(spec)),
            quantization=m.variant,
            sess_options=_options(),
            providers=["CPUExecutionProvider"],
        )
        if sure:
            self.asr = self.asr.with_timestamps()

    def wave(self, pcm: bytes, rate: int):
        np = self.np
        wave = np.frombuffer(pcm[: len(pcm) // 2 * 2], np.int16).astype(np.float32) / 32768
        if rate != RATE and len(wave):
            at = np.arange(int(len(wave) * RATE / rate)) * rate / RATE
            wave = np.interp(at, np.arange(len(wave)), wave).astype(np.float32)
        return wave

    def hear(self, pcm: bytes, rate: int, language_hint: str = "") -> tuple[str, float]:
        """The transcript and the mean log probability of its tokens."""
        wave = self.wave(pcm, rate)
        if len(wave) < RATE // 10:
            return "", NOTHING
        return self._hear(wave, language_hint)

    def _hear(self, wave, language_hint: str) -> tuple[str, float]:
        # The loaded model is shared. Override its default only for this utterance.
        # Whisper detects the language by default, and short commands in accented
        # English can come back in another script: an explicit hint wins.
        m = MODELS[self.spec]
        known = language_hint in m.languages or (m.kind == "whisper" and bool(language_hint))
        options = {"language": language_hint} if known else self.options
        found = self.asr.recognize(wave, sample_rate=RATE, **options)
        if not self.sure:
            return str(found).strip(), 0.0
        text = found.text.strip()
        return text, float(self.np.mean(found.logprobs)) if text and found.logprobs else NOTHING

    def transcribe(self, pcm: bytes, rate: int, language_hint: str = "") -> str:
        return self.hear(pcm, rate, language_hint)[0]


class IndicModel(Model):
    """IndicConformer knows 22 Indian languages, 256 word pieces each, one
    block after another and a blank at the end. Only Hindi's block is read, so
    a word never comes out in another script."""

    HINDI = slice(1536, 1792)

    def __init__(self, spec: str, sure: bool = True):
        import numpy as np
        import onnxruntime as ort
        from onnx_asr.preprocessors.numpy_preprocessor import create_numpy_preprocessor

        self.np, self.spec, self.sure = np, spec, sure
        folder = model_dir(spec)
        lines = (folder / "tokens.txt").read_text(encoding="utf-8").splitlines()
        self.tokens = [line.rsplit(" ", 1)[0] for line in lines][self.HINDI]
        self.features = create_numpy_preprocessor("nemo80")
        self.net = ort.InferenceSession(str(folder / "model.int8.onnx"), _options(), providers=["CPUExecutionProvider"])

    def _hear(self, wave, language_hint: str) -> tuple[str, float]:
        np = self.np
        features, length = self.features(wave[None], np.array([len(wave)], np.int64))
        (out,) = self.net.run(["log_probs"], {"processed_signal": features, "processed_signal_length": length})
        out = np.concatenate((out[0][:, self.HINDI], out[0][:, -1:]), axis=1)
        out -= np.logaddexp.reduce(out, axis=1, keepdims=True)
        blank = len(self.tokens)
        best = out.argmax(axis=1)
        new = (best != blank) & (np.diff(best, prepend=blank) != 0)
        text = "".join(self.tokens[i] for i in best[new] if self.tokens[i] != "<unk>").replace("▁", " ")
        text = " ".join(text.split())
        return text, float(out.max(axis=1)[new].mean()) + _hindi_bias(text) if text else NOTHING


# Everyday Hindi words that English does not sound like. ("ही", "दो" and "थे"
# are left out: that is how the Hindi model writes "he", "the" and "to".)
_HINDI_WORDS = frozenset(
    "करो कर करना करें करिए कीजिए करके करता करती कीजिये खोलो खोल खोलिए बंद चलाओ चला चालू लगाओ लगा दिखाओ दिखा बताओ बता बताइए सुनाओ जाओ "
    "जाइए आओ रुको रुकिए लिखो लिख भेजो भेज ढूंढो ढूँढो बढ़ाओ घटाओ हटाओ देखो पढ़ो बनाओ बना को का की के में से पर और हैं हूँ हूं हो था थी "
    "क्या कैसे कैसा कैसी कितने कितना कितनी कौन कौनसा कहाँ कहां कब क्यों मैं मैंने मुझे मेरा मेरी मेरे हम आपका आपकी तुम तुम्हारा यह इस उस "
    "इसे इसको उसे नहीं मत ऊपर नीचे आगे पीछे वापस नया नई आज कल अभी सब ठीक धन्यवाद शुक्रिया चाहिए गया गई लिए वाला वाले वाली अपना अपनी अपने "
    "जी कुछ फिर बाद पहले साथ तक रहा रही रहे चुप बस ने".split()
)


def _is_hindi(words: list[str]) -> bool:
    """Whether there is a real Hindi word among them, "खॉलो" for खोलो included."""
    if _HINDI_WORDS.intersection(words) or any(w.startswith(("खो", "खॉ", "खौ")) for w in words):
        return True
    return len(words) > 1 and words[-1] in ("लो", "दो", "है", "एक")


def _hindi_bias(text: str) -> float:
    """Each model writes the other language down as well as its own letters can,
    and the Hindi one is often sure of "गो बैक". Real Hindi words settle it."""
    words = text.split()
    if _is_hindi(words):
        return 0.1
    # Also what it makes of "up", "a" and a breath: no proof either way.
    return -0.1 if {"है", "आप", "एक"}.intersection(words) and len(words) > 2 else -0.35


def _surer(latin: tuple[str, float], hindi: tuple[str, float]) -> str:
    """What was said, from what the two models made of it. When both wrote down
    the same sounds, the words tell the language: without one real Hindi word
    it was English, and "ओपन द क्रोम" is only English in Hindi letters."""
    from ..sounds import distance, sounds

    a, b = sounds(latin[0]), sounds(hindi[0])
    if len(a) >= 4 and len(b) >= 4 and latin[1] > -1.2 and not _is_hindi(hindi[0].split()):
        if max(distance(a, b), distance(b, a)) <= 0.34:
            return latin[0]
    return max((latin, hindi), key=lambda h: h[1])[0]


NOTHING = -99.0  # less sure than any transcript
_models: dict[str, Model] = {}
_lock = threading.Lock()  # one load, and one utterance at a time


def _load(spec: str, sure: bool) -> Model:
    return (IndicModel if MODELS[spec].kind == "indic-ctc" else Model)(spec, sure)


def _run(spec: str, pcm: bytes | None, rate: int = RATE, language_hint: str = "") -> str:
    with _lock:
        wanted = parts(spec)
        together = len(wanted) > 1
        if set(_models) != set(wanted) or any(m.sure != together for m in _models.values()):
            for part in wanted:
                if why := problem(part):
                    raise LocalSpeechError(why)
            _models.clear()  # free the others first
            _models.update({part: _load(part, together) for part in wanted})
        if pcm is None:
            return ""
        if not together:
            return _models[spec].transcribe(pcm, rate, language_hint)
        # Side by side: it takes as long as the slower one, not both.
        with ThreadPoolExecutor(len(wanted)) as pool:
            heard = list(pool.map(lambda part: _models[part].hear(pcm, rate), wanted))
        return _surer(*heard)


def preload(spec: str) -> None:
    """Load the model in the background, so the first request does not wait."""
    if problem(spec) is None:
        threading.Thread(target=_run, args=(spec, None), name="speech-model", daemon=True).start()


class LocalTranscription:
    def __init__(self, spec: str, language_hint: str = ""):
        self.name = spec
        self.language_hint = language_hint
        self.last_ms = 0.0

    async def warm(self) -> None:
        """Load the model now (seconds), so the first request does not wait."""
        await asyncio.to_thread(_run, self.name, None)

    async def transcribe(self, pcm: bytes, rate: int) -> str:
        t0 = time.perf_counter()
        text = await asyncio.to_thread(_run, self.name, pcm, rate, self.language_hint)
        self.last_ms = (time.perf_counter() - t0) * 1000
        return text
