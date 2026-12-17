"""Whose voice it is, and the voice profile on disk."""

import json

import pytest

np = pytest.importorskip("numpy")

from orbit.audio import speaker  # noqa: E402
from orbit.audio.local_speech import _surer  # noqa: E402
from orbit.sounds import distance, sounds  # noqa: E402


def unit(*at):
    v = np.zeros(192, "f4")
    for i, x in at:
        v[i] = x
    return v / np.linalg.norm(v)


USER, ORBIT = unit((0, 1)), unit((1, 1))


@pytest.mark.parametrize(
    "heard, seconds, who",
    [
        (unit((0, 1), (2, 1)), 1.5, "user"),
        (unit((1, 1), (2, 1)), 1.5, "orbit"),
        (unit((2, 1)), 1.5, "other"),
        (unit((0, 0.15), (2, 1)), 0.5, None),  # too little to tell
        (None, 0.2, None),
    ],
)
def test_judge(heard, seconds, who):
    assert speaker.judge(heard, seconds, USER, ORBIT) == who


def test_without_a_profile_nobody_is_turned_away():
    assert speaker.judge(unit((2, 1)), 2.0, None, ORBIT) is None
    assert speaker.judge(ORBIT, 2.0, None, ORBIT) == "orbit"


def test_the_profile_is_kept_and_forgotten(tmp_path):
    p = speaker.Profile(tmp_path)
    assert not p
    p.begin()
    assert p.add(unit((0, 1), (2, 0.2))) and p.add(unit((0, 1), (3, 0.2)))
    assert not p.add(unit((5, 1)))  # someone else read that one
    p.finish()
    again = speaker.Profile(tmp_path)
    assert again and float(again.mean @ USER) > 0.95
    assert set(json.loads((tmp_path / "voice.json").read_text())) == {"model", "voice"}  # no recording
    again.forget()
    assert not again and not speaker.Profile(tmp_path) and not (tmp_path / "voice.json").exists()


def test_a_damaged_profile_is_no_profile(tmp_path):
    (tmp_path / "voice.json").write_text('{"model": "campplus-speaker", "voice": [1, 2]}')
    assert not speaker.Profile(tmp_path)


def test_the_same_sounds_in_two_scripts():
    assert distance(sounds("weather for today"), sounds("वेदर फॉर टुडे")) < 0.2
    assert distance(sounds("weather for today"), sounds("क्रोम खोलो")) > 0.4


def test_english_in_hindi_letters_is_written_as_english():
    assert _surer(("Search the weather", -0.5), ("सर्च द वेदर", -0.2)) == "Search the weather"
    assert _surer(("Chrome Colo", -0.2), ("क्रोम खॉलो", -0.3 + 0.2)) == "क्रोम खॉलो"
    assert _surer(("Screenshot lower", -0.5), ("स्क्रीनशॉट लो", -0.2)) == "स्क्रीनशॉट लो"
    assert _surer(("Chrome cologne", -0.5), ("क्रोम खोलो", -0.2)) == "क्रोम खोलो"
