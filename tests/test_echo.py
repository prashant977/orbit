"""Listening while talking: Orbit's own voice goes, the user's stays."""

import time

import pytest

np = pytest.importorskip("numpy")

from orbit.audio import EnergyVAD  # noqa: E402
from orbit.audio.echo import RATE, Echo, to_16k  # noqa: E402

BLOCK = 480


def speech(seconds, seed):
    """Noise with the loudness of speech: syllables and gaps."""
    rng = np.random.default_rng(seed)
    n = int(seconds * RATE)
    x = np.convolve(rng.normal(size=n), np.ones(8) / 8, "same")
    return (x * np.clip(np.sin(np.arange(n) * 2 * np.pi * 3 / RATE), 0, 1) * 0.3).astype("f4")


def run(monkeypatch, room, user=None, seconds=6):
    voice, now = speech(seconds, 1), [100.0]
    monkeypatch.setattr(time, "monotonic", lambda: now[0])
    heard = np.convolve(voice, room)[: len(voice)]
    heard = heard + np.random.default_rng(2).normal(size=len(voice)) * 0.0005
    if user is not None:
        heard[-len(user) :] += user
    e, vad, out, starts = Echo(), EnergyVAD(rate=RATE), [], []
    e.begin()
    e.listen()
    for i in range(0, len(voice) - BLOCK + 1, BLOCK):
        e.played(voice[i : i + BLOCK])
        now[0] += BLOCK / RATE
        pcm, masked = e.heard((np.clip(heard[i : i + BLOCK], -1, 1) * 32767).astype("<i2").tobytes())
        out.append(np.frombuffer(pcm, "<i2") / 32768)
        starts += [i / RATE for ev in vad.feed(pcm, emit_speech=False, masked=masked) if ev.kind == "start"]
        if i // BLOCK % 16 == 0 and not vad.utterance():
            e.learn()
    return np.concatenate(out), heard, starts


def room():
    r = np.zeros(4000, "f4")
    r[3000:3200] = np.random.default_rng(3).normal(size=200) * np.exp(-np.arange(200) / 40) * 0.2
    return r


def test_its_own_voice_is_taken_out_and_opens_nothing(monkeypatch):
    out, heard, starts = run(monkeypatch, room())
    tail = slice(3 * RATE, None)
    assert np.mean(out[tail] ** 2) < np.mean(heard[: len(out)][tail] ** 2) / 10
    assert starts == []


def test_the_user_is_heard_over_it(monkeypatch):
    _, _, starts = run(monkeypatch, room(), user=speech(1.5, 9) * 0.5)
    assert starts and 4.3 < starts[0] < 5.2


def test_headphones_leave_the_microphone_as_it_is(monkeypatch):
    out, heard, starts = run(monkeypatch, np.zeros(1), user=speech(1.5, 9) * 0.5)
    assert np.allclose(out, heard[: len(out)], atol=1e-3)
    assert starts and starts[0] > 4.3


def test_to_16k_keeps_the_sound():
    t = np.arange(24000) / 24000
    out = to_16k(np.sin(2 * np.pi * 440 * t))
    assert len(out) == 16000
    assert np.allclose(out[1000:15000], np.sin(2 * np.pi * 440 * np.arange(16000) / 16000)[1000:15000], atol=0.01)
