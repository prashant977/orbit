"""Voice for the Linux client (orbit.linux_voice), with a stand-in recognizer."""

import types
import wave

import pytest

from orbit import linux_voice


def wav(path, seconds=2.0, rate=16000, channels=1):
    with wave.open(str(path), "wb") as w:
        w.setnchannels(channels)
        w.setsampwidth(2)
        w.setframerate(rate)
        w.writeframes(b"\x01\x00" * int(seconds * rate) * channels)
    return path


def runner(calls):
    def run(cmd):
        calls.append(cmd)
        return types.SimpleNamespace(returncode=0)

    return run


def test_a_recorded_request_runs_the_client(tmp_path, capsys):
    calls = []
    code = linux_voice.main(
        ["--stt", "fake:open the text editor", "--wav", str(wav(tmp_path / "a.wav")), "--client", "/x/orbit-linux"],
        run=runner(calls),
    )
    assert code == 0
    assert calls == [
        ["/x/orbit-linux", "--brain", linux_voice.DEFAULT_BRAIN, "--mode", "dry-run", "--text", "open the text editor"]
    ]
    assert "You said: open the text editor" in capsys.readouterr().out


def test_stop_ends_without_running_anything(tmp_path):
    calls = []
    sample = str(wav(tmp_path / "a.wav"))
    linux_voice.main(["--stt", "fake:stop", "--wav", sample, "--wav", sample, "--client", "c"], run=runner(calls))
    assert calls == []


def test_transcribe_only_needs_no_client(tmp_path, capsys):
    calls = []
    code = linux_voice.main(
        ["--stt", "fake:hello there", "--wav", str(wav(tmp_path / "a.wav")), "--transcribe-only"], run=runner(calls)
    )
    assert code == 0 and calls == [] and "You said: hello there" in capsys.readouterr().out


def test_stereo_and_other_rates_become_16k_mono(tmp_path):
    pytest.importorskip("numpy")
    pcm = linux_voice.read_wav(wav(tmp_path / "s.wav", seconds=1.0, rate=48000, channels=2))
    assert abs(len(pcm) - 2 * linux_voice.RATE) <= 2


def test_only_16_bit_wav(tmp_path):
    path = tmp_path / "8.wav"
    with wave.open(str(path), "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(1)
        w.setframerate(16000)
        w.writeframes(b"\x80" * 1600)
    with pytest.raises(ValueError, match="16-bit"):
        linux_voice.read_wav(path)


@pytest.mark.parametrize("said,stop", [("Stop.", True), ("बंद करो।", True), ("stop the music", False)])
def test_stop_words(said, stop):
    assert linux_voice.is_stop(said) is stop


def test_seconds_reach_the_client(tmp_path):
    calls = []
    sample = str(wav(tmp_path / "a.wav"))
    args = ["--stt", "fake:open files", "--wav", sample, "--client", "c", "--mode", "guide", "--seconds", "90"]
    linux_voice.main(args, run=runner(calls))
    assert calls == [
        ["c", "--brain", linux_voice.DEFAULT_BRAIN, "--mode", "guide", "--seconds", "90", "--text", "open files"]
    ]
