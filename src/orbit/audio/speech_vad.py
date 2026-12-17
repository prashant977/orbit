"""Voice activity by what it sounds like, not by how loud it is.

EnergyVAD waits for a sound well above the room, so it misses someone who
talks softly or sits away from the microphone, and takes a door for speech.
Here Silero VAD (silero_vad.onnx, MIT, https://github.com/snakers4/silero-vad)
says how likely each 32 ms is speech. Everything else (the start, the pause
that ends an utterance, the echo mask) works as in EnergyVAD.
"""

from __future__ import annotations

from dataclasses import dataclass, field
from pathlib import Path

from .vad import EnergyVAD

FILE = Path(__file__).with_name("silero_vad.onnx")
RATE, FRAME, CONTEXT = 16000, 512, 64
START, STAY = 0.5, 0.3  # how likely speech must be to begin, and to go on
GAIN_TO, GAIN_MAX = 0.1, 30.0  # a quiet microphone is turned up to about this level first


_session = None


def _net():
    global _session
    if _session is None:
        import onnxruntime as ort

        opts = ort.SessionOptions()
        opts.intra_op_num_threads = opts.inter_op_num_threads = 1
        opts.log_severity_level = 3
        _session = ort.InferenceSession(str(FILE), opts, providers=["CPUExecutionProvider"])
    return _session


@dataclass
class SpeechVAD(EnergyVAD):
    hangover_ms: int = 700
    noise_escape_ms: int = 0  # a fan is not speech to begin with
    over_db: float = 0.0  # also this far above the room (while Orbit itself talks)
    _likely: bool = False
    _rest: bytes = b""
    _level: float = 0.0  # the loudest of the last seconds, for the gain
    _state: object = field(default=None, repr=False)
    _context: object = field(default=None, repr=False)

    def _is_voice(self, pcm: bytes, db: float) -> bool:
        import numpy as np

        if self._state is None:
            self._state = np.zeros((2, 1, 128), np.float32)
            self._context = np.zeros((1, CONTEXT), np.float32)
        data = self._rest + pcm
        whole = len(data) - len(data) % (FRAME * 2)
        self._rest = data[whole:]
        likely = None
        for at in range(0, whole, FRAME * 2):
            x = np.frombuffer(data[at : at + FRAME * 2], "<i2").astype(np.float32)[None] / 32768
            self._level = max(self._level * 0.99, float(np.sqrt(np.mean(x * x))))
            x = x * min(GAIN_MAX, max(1.0, GAIN_TO / max(self._level, 1e-5)))
            out, self._state = _net().run(
                ["output", "stateN"],
                {
                    "input": np.concatenate((self._context, x), axis=1),
                    "state": self._state,
                    "sr": np.array(RATE, np.int64),
                },
            )
            self._context = x[:, -CONTEXT:]
            likely = max(likely or 0.0, float(out[0, 0]))
        if likely is not None:
            self._likely = likely > (STAY if self._active or self._likely else START)
        return self._likely and (not self.over_db or db > self.noise_db + self.over_db)
