"""Who is talking: the user, Orbit itself, or someone else.

CAM++ (Alibaba's 3D-Speaker, Apache-2.0) turns a second of speech into 192
numbers that are close together for one person whatever is said, in Hindi as in
English. The user reads a few sentences once; the average of their numbers is
kept in `voice.json` on this computer. The recordings are not kept.

Measured on 27 people through a simulated room with noise: from 0.8 s of speech
on, Orbit's own eight voices passed for a given user in 0.3% of the comparisons
or less, and other people about one time in 25.
"""

from __future__ import annotations

import json
import os
import tempfile
import threading
from importlib.util import find_spec
from pathlib import Path

from .local_speech import models_root, shipped

RATE = 16000
FOLDER = "campplus-speaker"
FROM = (
    "https://huggingface.co/csukuangfj/speaker-embedding-models/resolve/7829dca2f727a909e19d85983779c16db91a8f98/"
    "3dspeaker_speech_campplus_sv_zh_en_16k-common_advanced.onnx"
)
FILES = {  # name: (bytes, sha256)
    "speaker.onnx": (28281165, "53cab20ba8f2eb2f6e2d89ecc18e88ef3222169b61b4419cbc13666744a4574b"),
}
PROFILE = "voice.json"

LEAST_S = 0.4  # less speech than this says nothing about who it was
SURE_S = 0.8  # from here on the numbers can be trusted
ALIKE = 0.30  # this close to the profile: the user
SAMPLE_S = 1.6  # how much speech a sample sentence needs
SAMPLE_ALIKE = 0.35  # samples further apart than this are not one person in one room

USER, ORBIT, OTHER = "user", "orbit", "other"


def folder() -> Path:
    return shipped(FOLDER, {n: size for n, (size, _) in FILES.items()}) or models_root() / FOLDER


def installed() -> bool:
    return find_spec("onnx_asr") is not None and all(
        (folder() / n).is_file() and (folder() / n).stat().st_size == size for n, (size, _) in FILES.items()
    )


def install() -> None:
    from .tts import fetch

    fetch(folder(), {name: (FROM, *rest) for name, rest in FILES.items()})


def speech_only(pcm: bytes):
    """The 20 ms pieces with sound in them, end to end, as floats."""
    import numpy as np

    x = np.frombuffer(pcm[: len(pcm) // 640 * 640], "<i2").astype("f4").reshape(-1, 320) / 32768
    if not len(x):
        return x.reshape(-1)
    loud = np.sqrt((x * x).mean(1))
    return x[loud > max(0.06 * float(np.quantile(loud, 0.98)), 3e-4)].reshape(-1)


class Voices:
    """Tells voices apart. Loads the model (a tenth of a second)."""

    def __init__(self) -> None:
        import onnxruntime as ort
        from onnx_asr.preprocessors.numpy_preprocessor import create_numpy_preprocessor

        opts = ort.SessionOptions()
        opts.intra_op_num_threads, opts.log_severity_level = 2, 3
        self._features = create_numpy_preprocessor("wespeaker")
        self._net = ort.InferenceSession(str(folder() / "speaker.onnx"), opts, providers=["CPUExecutionProvider"])

    def print_of(self, speech):
        """The 192 numbers of this speech (float samples), or None when it is too short."""
        import numpy as np

        if len(speech) < LEAST_S * RATE:
            return None
        x = speech[-10 * RATE :]
        feats, _ = self._features(x[None].astype("f4"), np.array([len(x)], np.int64))
        feats = feats[0] if feats.shape[2] == 80 else feats[0].T
        (out,) = self._net.run(None, {"x": (feats - feats.mean(0))[None].astype("f4")})
        return out[0] / (np.linalg.norm(out[0]) + 1e-9)


class Profile:
    """The user's voice, as kept in voice.json."""

    def __init__(self, folder: Path | str) -> None:
        self.path = Path(folder).expanduser() / PROFILE
        self.mean = None
        self._samples: list = []
        self._lock = threading.Lock()
        try:
            import numpy as np

            data = json.loads(self.path.read_text("utf-8"))
            v = np.array(data["voice"], "f4")
            if data["model"] == FOLDER and v.shape == (192,) and np.isfinite(v).all() and np.linalg.norm(v) > 0.5:
                self.mean = v / np.linalg.norm(v)
        except (ImportError, OSError, ValueError, KeyError, TypeError):
            pass

    def __bool__(self) -> bool:
        return self.mean is not None

    def begin(self) -> None:
        self._samples = []

    def add(self, print_) -> bool:
        """One more sample; False when it is not the voice of the ones before."""
        if self._samples and max(float(print_ @ s) for s in self._samples) < SAMPLE_ALIKE:
            return False
        self._samples.append(print_)
        return True

    def finish(self) -> None:
        import numpy as np

        mean = np.mean(self._samples, axis=0)
        mean = mean / np.linalg.norm(mean)
        self.path.parent.mkdir(parents=True, exist_ok=True)
        fd, part = tempfile.mkstemp(prefix=PROFILE, suffix=".part", dir=self.path.parent)
        try:
            with os.fdopen(fd, "w", encoding="utf-8") as f:
                json.dump({"model": FOLDER, "voice": [round(float(v), 6) for v in mean]}, f)
            os.replace(part, self.path)
        finally:
            Path(part).unlink(missing_ok=True)
        self.mean, self._samples = mean, []

    def forget(self) -> None:
        self.path.unlink(missing_ok=True)
        self.mean, self._samples = None, []


def judge(print_, seconds: float, user, orbit) -> str | None:
    """USER, ORBIT, OTHER, or None when nobody can say. `user` and `orbit` are
    the numbers of the two voices that are known, or None."""
    if print_ is None or (user is None and orbit is None):
        return None
    mine = float(print_ @ user) if user is not None else -1.0
    own = float(print_ @ orbit) if orbit is not None else -1.0
    if own > 0.35 and own > mine + 0.08:
        return ORBIT
    if user is None:
        return None
    if mine >= ALIKE or (seconds < SURE_S and mine >= 0.2):
        return USER
    return OTHER if seconds >= SURE_S or mine < 0.1 else None
