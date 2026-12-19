import threading

import pytest

np = pytest.importorskip("numpy")
from orbit.audio import tts  # noqa: E402 (after the skip)


def test_text_is_said_one_plain_sentence_at_a_time():
    assert tts.sentences(
        "**Done!** See [the page](https://a.b/c).\n- It costs 3.5 rupees. Go to https://www.akkss.com/x?y=1 now"
    ) == [
        "Done!",
        "See the page.",
        "It costs 3.5 rupees.",
        "Go to akkss.com now",
    ]
    assert tts.sentences(" ... ") == []
    long = "I can run your PC for you, like opening apps, browsing the web, writing and filling things in, or taking photos."
    assert " ".join(tts.sentences(long)) == long and len(tts.sentences(long)) == 3
    assert tts.sentences(long)[0] == "I can run your PC for you,"


class Stream:
    written = 0
    after = None

    def __init__(self, **_):
        Stream.written = 0

    def write(self, block):
        Stream.written += len(block)
        if Stream.after:
            Stream.after()

    def start(self): ...
    def stop(self): ...
    def abort(self): ...
    def close(self): ...


@pytest.fixture
def voice(monkeypatch):
    sd = pytest.importorskip("sounddevice")
    monkeypatch.setattr(sd, "OutputStream", Stream)
    v = tts.NaturalVoice.__new__(tts.NaturalVoice)
    v._one = threading.Lock()
    v.make = lambda s, name: (np.zeros(2400, "f4"), 24000)
    Stream.after = None
    return v


def test_every_sentence_is_played(voice):
    voice.say("One. Two. Three. Four. Five.", "", threading.Event())
    assert Stream.written == 5 * 6000  # 2400 of speech and 3000 of pause, in whole blocks of 1200


def test_hush_ends_it_at_once(voice):
    stop = threading.Event()
    Stream.after = stop.set
    voice.say("One. Two. Three. Four. Five. Six.", "", stop)
    assert Stream.written == 1200


def test_a_failure_is_reported(voice):
    def fail(*_):
        raise RuntimeError("no")

    voice.make = fail
    with pytest.raises(RuntimeError, match="no"):
        voice.say("One.", "", threading.Event())


def test_synthesis_uses_a_natural_speaking_rate():
    v = tts.NaturalVoice.__new__(tts.NaturalVoice)
    calls = []

    class Kokoro:
        def create(self, sentence, **options):
            calls.append((sentence, options))

    v._kokoro = Kokoro()
    v.make("Hello there.", "")
    assert calls == [("Hello there.", {"voice": "af_heart", "lang": "en-us", "speed": 0.98})]
