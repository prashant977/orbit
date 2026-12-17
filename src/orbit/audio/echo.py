"""Takes Orbit's own voice back out of the microphone, so it can listen while it talks.

What was played is known exactly. The room between speaker and microphone is a
short filter: it is learned from the last few seconds by least squares, and
what it predicts is subtracted. Windows' own echo removal did nothing on the
laptop this was made on."""

from __future__ import annotations

import threading
import time

import numpy as np

RATE = 16000
TAPS, LEAD = 512, 64  # 32 ms of room, starting 4 ms before the loudest path
WINDOW = 4 * RATE  # learned from this much
EARLY, LATE = int(0.3 * RATE), int(1.2 * RATE)  # where the sound may arrive, around the time it was handed over
PEAK = 20  # how far a real echo stands out of the correlation; chance gives about 7
FIND_S = 1.2  # no echo found by then: headphones, or the sound is off
MASK = 0.4  # less than this share of the echo left over: that is the echo, not the user
DUCK = 0.0  # how loud Orbit is while someone else talks: it waits, as on a call


GOOD = 0.2  # the room is known once no more than this share of the sound is left over
OTHERS = 0.35  # a sound with more than this share unexplained has someone else in it
SETTLE_S = 0.35  # from handing over the last sound until it has left the room


class Echo:
    def __init__(self) -> None:
        self._lock = threading.Lock()
        self._room: np.ndarray | None = None  # kept between replies: the laptop is still the same
        self.duck = False
        self.begin()
        self.listen()

    # ------------------------------------------------- the voice's thread
    def begin(self) -> None:
        """A new reply, on a new output stream."""
        with self._lock:
            self._ref, self._ref_t0 = bytearray(), 0.0
            self._loud_at = 0.0
            self._shift: int | None = None  # sample i of the microphone is sample i - shift of the voice
        self.duck = False

    def played(self, block: np.ndarray) -> None:
        """`block`: 16 kHz float samples, just before they go to the speakers.
        Every block of the reply has to come through here, silence too."""
        with self._lock:
            if not self._ref_t0:
                self._ref_t0 = time.monotonic()
            self._ref += block.astype("f4").tobytes()
            if float(np.abs(block).max(initial=0.0)) > 0.003:
                self._loud_at = time.monotonic()

    def _voice(self, start: int, end: int) -> np.ndarray:
        """Samples start to end of the voice, with silence around it."""
        out = np.zeros(end - start, "f4")
        with self._lock:
            a, b = max(start, 0), min(end, len(self._ref) // 4)
            if b > a:
                out[a - start : b - start] = np.frombuffer(bytes(self._ref[a * 4 : b * 4]), "f4")
        return out

    # ------------------------------------------------------ the listener
    def listen(self) -> None:
        """The microphone was just opened."""
        self._mic, self._heard, self._mic_t0 = np.zeros(0, "f4"), 0, float("inf")
        self._shift, self._left, self._recent = None, 1.0, 0.0

    def heard(self, pcm: bytes) -> tuple[bytes, bool]:
        """(the microphone without Orbit's voice, whether this is only Orbit's voice)."""
        x = np.frombuffer(pcm, "<i2").astype("f4") / 32768
        first, self._heard = self._heard, self._heard + len(x)
        self._mic = np.concatenate([self._mic, x])[-WINDOW:]
        # Chunks can wait in a queue, never arrive early: the earliest start is the right one.
        self._mic_t0 = min(self._mic_t0, time.monotonic() - self._heard / RATE)
        if not self._ref_t0:
            return pcm, False
        starting = time.monotonic() - self._ref_t0 < FIND_S
        if self._shift is None or self._room is None:
            return pcm, starting
        start = first - self._shift + LEAD
        echo = np.convolve(self._voice(start - TAPS + 1, start + len(x)), self._room, "valid")
        left = x - echo
        self._recent = max(float(echo @ echo), 0.5 * self._recent)  # it rings on between two words
        masked = starting and self._left > GOOD or float(left @ left) < MASK * self._recent
        return (np.clip(left, -1, 1) * 32767).astype("<i2").tobytes(), masked

    def silent(self) -> bool:
        """Whether Orbit was already silent when the last chunk was recorded:
        a voice that goes on in there is not its own."""
        return self._mic_t0 + self._heard / RATE - self._loud_at > SETTLE_S

    def learn(self) -> None:
        """Find the echo in the last seconds and fit the room to it. Call it
        twice a second, and not while the user talks: that would be fitted too."""
        mic, last = self._mic, self._heard
        if not self._ref_t0 or len(mic) < RATE // 2:
            return
        first = last - len(mic)
        mic = mic - mic.mean()
        shift = self._find(mic, first)
        if shift is None or (fit := self._fit(mic, first, shift)) is None:
            return
        self._room, self._left = fit
        self._shift = shift

    def _find(self, mic: np.ndarray, first: int) -> int | None:
        """Where in the voice these samples are, when there is an echo in them."""
        last = first + len(mic)
        nominal = round((self._ref_t0 - self._mic_t0) * RATE)
        # Where in the voice is this? Phase only, so one loud vowel does not decide.
        base = first - nominal - LATE
        voice = self._voice(base, last - nominal + EARLY)
        if float(voice @ voice) < 1e-5 * len(voice):
            return None
        n = 1 << (len(voice) + len(mic)).bit_length()
        cross = np.fft.rfft(voice, n) * np.conj(np.fft.rfft(mic, n))
        match = np.abs(np.fft.irfft(cross / (np.abs(cross) + 1e-9), n))[: EARLY + LATE]
        at = int(np.argmax(match))
        if match[at] < PEAK * np.median(match):
            return None
        return first - (base + at)

    def _fit(self, mic: np.ndarray, first: int, shift: int) -> tuple[np.ndarray, float] | None:
        """The room that explains these samples best, and the share it leaves unexplained."""
        start = first - shift + LEAD
        x, N = self._voice(start, start + len(mic)), 2 * len(mic)
        if float(x @ x) < 1e-5 * len(x):
            return None
        X, Y = np.fft.rfft(x, N), np.fft.rfft(mic, N)
        auto = np.fft.irfft(np.abs(X) ** 2, N)[:TAPS]
        cross = np.fft.irfft(Y * np.conj(X), N)[:TAPS]
        i = np.arange(TAPS)
        a = auto[np.abs(i[:, None] - i)]
        a[i, i] += auto[0] * 1e-3
        room = np.linalg.solve(a, cross).astype("f4")
        rest = mic[TAPS:] - np.convolve(x, room)[TAPS : len(mic)]
        return room, float(rest @ rest) / max(float(mic[TAPS:] @ mic[TAPS:]), 1e-9)

    def someone_else(self, samples: int) -> bool:
        """Whether the last `samples` hold more than Orbit's own voice."""
        if self._shift is None:
            return not self._ref_t0 or time.monotonic() - self._ref_t0 > FIND_S  # headphones
        mic, last = self._mic[-max(samples, RATE // 2) :], self._heard
        mic, first = mic - mic.mean(), last - len(mic)
        fit = self._fit(mic, first, self._shift)
        if fit is not None and fit[1] > OTHERS and (shift := self._find(mic, first)) is not None:
            fit = self._fit(mic, first, shift)  # the playback slipped
        return fit is None or fit[1] > OTHERS


def to_16k(samples: np.ndarray) -> np.ndarray:
    """24 kHz to 16 kHz."""
    m = len(samples) * 2 // 3
    return np.fft.irfft(np.fft.rfft(samples)[: m // 2 + 1], m).astype("f4") * (m / max(1, len(samples)))
