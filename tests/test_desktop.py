"""The Windows app's engine: phrases, app names, confirmations. No real input."""

import asyncio
import sys
from contextlib import aclosing
from types import SimpleNamespace

import pytest

from orbit import desktop
from orbit.desktop import Engine, Plan, quick_plan, strip_wake, stuck


MAC_KEYS = {
    "press cmd+d": "press f11",
    "press alt+tab": "press cmd+tab",
    "press alt+f4": "press cmd+w",
    "press ctrl+c": "press cmd+c",
    "press ctrl+s": "press cmd+s",
}


@pytest.mark.parametrize(
    "said, lines",
    [
        ("Show desktop.", ["press cmd+d"]),
        ("Switch window", ["press alt+tab"]),
        ("close this window", ["press alt+f4"]),
        ("Copy that.", ["press ctrl+c"]),
        ("please save", ["press ctrl+s"]),
        ("mute", ["press mute"]),
        ("volume up", ["press volumeup"] * 5),
        ("dictate open the door, and then run", ['type "open the door, and then run"']),
        ("google weather in Delhi", ['open "https://www.google.com/search?q=weather+in+Delhi"']),
        ("search YouTube for lofi & jazz", ['open "https://www.youtube.com/results?search_query=lofi+%26+jazz"']),
    ],
)
def test_phrases(said, lines):
    if sys.platform == "darwin":
        lines = [MAC_KEYS.get(line, line) for line in lines]
    assert quick_plan(said).lines == tuple(lines)


def test_open_words_and_window_changes():
    for said in ("open Notepad.", "launch notepad", "switch to Notepad", "Start Notepad please"):
        assert quick_plan(said).intent.text.lower() == "notepad"
    assert quick_plan("go to the next tab").intent.keys == ("control", "tab")
    assert quick_plan("maximise the window") == Plan("window", window="maximize")
    assert quick_plan("minimize") == Plan("window", window="minimize")
    assert quick_plan("stop").kind == "stop"
    assert quick_plan("close the deal with Sam") is None
    assert quick_plan("open settings and turn on dark mode") is None


def test_type_is_literal_only_without_a_model():
    said = "type hello, how are you"
    assert quick_plan(said, has_model=True) is None
    assert quick_plan(said, has_model=False).lines == ('type "hello, how are you"',)


def test_wake_word():
    assert strip_wake("Orbit, open Notepad.") == ("open Notepad.", True)
    assert strip_wake("Hey Orbit open it") == ("open it", True)
    assert strip_wake("orbital mechanics") == ("orbital mechanics", False)


def engine(live=False, **cfg):
    events = []
    e = Engine(SimpleNamespace(**cfg), live=live, emit=lambda event, **f: events.append((event, f)))
    return e, events


def test_whisper_gets_the_language(monkeypatch):
    np = pytest.importorskip("numpy")
    from orbit.audio import local_speech as ls

    seen = []
    m = object.__new__(ls.Model)
    m.np, m.spec, m.options = np, "whisper:small", {}
    m.asr = SimpleNamespace(recognize=lambda wave, **kw: seen.append(kw.get("language")) or "ok")
    m.transcribe(b"\0\0" * 16000, 16000, "en")
    m.transcribe(b"\0\0" * 16000, 16000, "")
    assert seen == ["en", None]


def test_needs_model_is_said_plainly(monkeypatch):
    if sys.platform != "win32":
        pytest.skip("reads the window in front")
    e, events = engine()
    monkeypatch.setattr(e, "has_model", lambda: False)
    asyncio.run(e.request("book me a flight to Goa"))
    assert events[0][1]["status"] == "needs_model"


@pytest.mark.skipif(sys.platform != "win32", reason="Win32")
@pytest.mark.parametrize("answer, moved, expected", [(True, False, True), (False, False, False), (True, True, False)])
def test_confirmation(monkeypatch, answer, moved, expected):
    from orbit.act import open_win

    front = iter([1, 2, 2] if moved else [1, 1, 1])
    monkeypatch.setattr(open_win, "foreground", lambda: next(front))
    monkeypatch.setattr(open_win, "window_title", lambda h: "Inbox - Mail")
    monkeypatch.setattr(open_win, "activate", lambda h: False)

    async def go():
        e, events = engine(live=True)
        e.loop = asyncio.get_running_loop()
        ask = asyncio.create_task(
            e._ask(SimpleNamespace(verb="press", raw="press return", args={}), SimpleNamespace(reason="may send"))
        )
        await asyncio.sleep(0)
        await e.handle({"cmd": "confirm", "id": 99, "yes": True})  # an old prompt's answer
        assert not ask.done()
        e.brain = SimpleNamespace(interrupt=lambda *a: pytest.fail("a click on Allow is not a takeover"))
        e._on_user_input("mouse_down")
        await e.handle({"cmd": "confirm", "id": 1, "yes": answer})
        return await ask

    assert asyncio.run(go()) is expected


@pytest.mark.skipif(sys.platform != "win32", reason="Win32")
class TestOpen:
    APPS = [
        "Notepad",
        "Google Chrome",
        "Word",
        "WordPad",
        "Visual Studio Code",
        "PowerPoint",
        "Uninstall Foo",
        "Foo Player",
    ]

    @pytest.mark.parametrize(
        "said, app",
        [
            ("notepad", "Notepad"),
            ("note pad", "Notepad"),
            ("chrome", "Google Chrome"),
            ("word", "Word"),
            ("VS Code", "Visual Studio Code"),
            ("power point", "PowerPoint"),
            ("foo", "Foo Player"),
            ("photoshop", None),
            ("", None),
        ],
    )
    def test_names(self, said, app):
        from orbit.act.open_win import best_match

        assert best_match(said, self.APPS) == app

    def test_unknown_names_and_schemes_never_start_anything(self, monkeypatch):
        from orbit.act import open_win

        monkeypatch.setattr(open_win, "start_apps", lambda: {"Notepad": "np"})
        monkeypatch.setattr(open_win.subprocess, "Popen", lambda *a, **k: pytest.fail("started"))
        monkeypatch.setattr(open_win.os, "startfile", lambda *a: pytest.fail("started"))
        for name in ("C:\\Windows\\System32\\format.com", "file:///C:/x.exe", "ms-settings:", "..\\evil"):
            with pytest.raises(RuntimeError):
                open_win.WindowsOpener()(name)

    def test_running_app_is_the_title_suffix(self):
        from orbit.act.open_win import window_for

        wins = [(1, "How to use Notepad - Google Chrome"), (2, "notes.txt - Notepad")]
        assert window_for("Notepad", wins) == 2
        assert window_for("Word", wins) is None


def test_prompt_offers_open_only_when_it_works():
    from orbit.brain.prompt import system_prompt

    with_open = system_prompt(platform="windows", can_open=True)
    assert 'open "Name"' in with_open and "Press win to open Start" not in with_open
    assert 'open "Name"' not in system_prompt(platform="windows")


def test_a_moving_mouse_stops_a_model_run_but_not_a_built_in_command():
    e, _ = engine()
    hits = []
    e.loop = SimpleNamespace(call_soon_threadsafe=lambda fn, *a: fn(*a))
    e.brain = SimpleNamespace(interrupt=lambda reason, *a: hits.append(reason))
    for i in range(6):
        e._on_user_input("mouse_move", at=10 + i * 0.01)
    assert hits == ["user mouse_move"] * 3  # the first few are a bumped desk
    e._quick = True
    e._on_user_input("mouse_move", at=10.1)
    e._on_user_input("mouse_down", at=10.1)
    assert hits[3:] == ["user mouse_down"]


@pytest.mark.parametrize(
    "model, thinks",
    [
        ("claude-opus-5-5", True),
        ("claude-haiku-5-5", True),
        ("claude-sonnet-5", True),
        ("claude-sonnet-4-5-20250929", False),
        ("claude-haiku-4-5", False),
    ],
)
def test_claude_models_that_think_get_room_for_the_answer(model, thinks):
    from orbit.providers.anthropic import build_payload
    from orbit.providers.base import Message

    p = build_payload(model, [Message("user", "hi")], [], 600)
    assert (p["max_tokens"] > 600) is thinks
    assert ("output_config" in p) is thinks


@pytest.mark.parametrize("tap", [True, False])
def test_a_held_key_records_through_pauses_and_a_tap_stops_at_one(monkeypatch, tap):
    import array
    import math

    from orbit import audio
    from orbit.desktop import Engine

    rate, n = 16000, 320
    quiet = bytes(n * 2)
    tone = array.array("h", (int(math.sin(i * 0.2) * 12000) for i in range(n))).tobytes()
    fed = [quiet] * 30 + [tone] * 40 + [quiet] * 100 + [tone] * 40
    sent = 0
    engine = Engine(None, live=False, emit=lambda *a, **k: None)

    async def mic():
        nonlocal sent
        for chunk in fed + [quiet] * 200:
            if not tap and sent == len(fed):
                engine.finish.set()  # the key is let go after the second phrase
            sent += 1
            yield chunk, rate

    monkeypatch.setattr(audio, "mic_chunks", mic)

    async def go():
        engine.hold = True
        if tap:
            await engine.handle({"cmd": "tap"})
        return await engine._capture()

    pcm, _ = asyncio.run(go())
    chunks = len(pcm) // (n * 2)
    assert chunks < len(fed) if tap else chunks >= len(fed)


@pytest.mark.parametrize(
    "said, wake, expected",
    [
        ("Listen, Orbit. Open Notepad.", "", ("Open Notepad.", True)),
        ("Orbit, hey, scroll down", "", ("scroll down", True)),
        ("Hey Orbit!", "", ("", True)),
        ("Listen to me", "", ("Listen to me", False)),
        ("Hey Jarvis, open Notepad", "jarvis", ("open Notepad", True)),
        ("Orbit, open Notepad", "jarvis", ("Orbit, open Notepad", False)),
    ],
)
def test_wake_phrases(said, wake, expected):
    assert strip_wake(said, wake) == expected


def test_a_conversation_goes_on_without_the_wake_word_and_never_hears_itself():
    e, events = engine()
    e.hands_wanted = True
    opened = []

    async def hands():
        opened.append(e.awake_until > 0)

    async def asked():
        e._requested = True
        e.emit("result", status="done", text="Here it is.")
        await e.handle({"cmd": "speaking", "on": True})

    e._handsfree = hands

    async def go():
        await e._guard(asked())
        await asyncio.sleep(0)
        assert opened == []  # still talking
        await e.handle({"cmd": "speaking", "on": False})
        await asyncio.sleep(0)

    asyncio.run(go())
    assert opened == [True]
    assert ("wake", {"follow": True}) in events


@pytest.mark.parametrize(
    "wake, heard, requests",
    [
        ("", ["Hey Orbit", "Thank you.", "open Notepad"], []),
        ("", ["nice weather", "Hey Orbit", "open Notepad"], ["open Notepad"]),
        ("", ["nice weather", "open Notepad"], []),
        ("*", ["Hmm.", "open the window settings"], ["open the window settings"]),
    ],
)
def test_handsfree_acts_only_on_what_it_should(monkeypatch, wake, heard, requests):
    from orbit import audio

    e, _ = engine()
    e.wake = wake
    queue, ran = list(heard), []

    class Vad:
        def __init__(self, rate):
            pass

        def feed(self, pcm, emit_speech, masked=False):
            return [SimpleNamespace(kind="end", pcm=pcm)]

    async def mic():
        for _ in heard:
            yield b"\0\0", 16000

    async def transcribe(pcm, rate, ready=None):
        return queue.pop(0)

    async def request(text):
        ran.append(text)

    monkeypatch.setattr(audio, "EnergyVAD", Vad)
    monkeypatch.setattr(audio, "mic_chunks", mic)
    e._transcribe, e.request = transcribe, request

    async def go():
        try:
            await e._handsfree()
            if e.job:
                await e.job
        finally:
            await e.mic.close()

    asyncio.run(go())
    assert ran == requests


def test_a_looping_transcript_is_noise():
    assert stuck("I'm sorry " * 100)
    assert not stuck("open Notepad and write a shopping list with milk, eggs, bread and some fruit")
    assert not stuck("volume up volume up volume up")


@pytest.mark.parametrize("said", ["Can you change your voice?", "Use a different voice.", "Switch voice"])
def test_change_voice_is_the_apps_to_do(said):
    e, events = engine()
    asyncio.run(e.request(said))
    assert events == [("change_voice", {})]


@pytest.mark.parametrize(
    "said, quits", [("Turn off yourself.", True), ("Close Orbit", True), ("turn off the music", False)]
)
def test_quit_means_orbit_only(said, quits):
    from orbit.desktop import _QUIT

    assert bool(_QUIT.fullmatch(said.strip(" .!?"))) == quits


@pytest.mark.parametrize("talked, opens", [(True, True), (False, False)])
def test_one_press_starts_a_conversation(monkeypatch, talked, opens):
    e, _ = engine()
    e._talked, opened = talked, []
    monkeypatch.setattr(e, "_voice_is_local", lambda: True)

    async def hands():
        opened.append(True)

    e._handsfree = hands

    async def go():
        e._hear(follow=True)
        await asyncio.sleep(0)

    asyncio.run(go())
    assert bool(opened) is opens


def test_the_user_can_change_or_stop_a_running_request(monkeypatch):
    from orbit import audio

    queue = ["some film dialogue", "Orbit, make it blue instead", "stop"]
    e, events = engine()
    e._talked, stopped = True, []
    e.desk = desktop._Desk(e, None, None, None)
    monkeypatch.setattr(e, "busy", lambda: True)

    class Vad:
        def __init__(self, rate): ...
        def feed(self, pcm, emit_speech, masked=False):
            return [SimpleNamespace(kind="end", pcm=pcm)]

    async def mic():
        while queue:
            yield b"\0\0", 16000

    async def transcribe(pcm, rate, ready=None):
        return queue.pop(0)

    async def stop(why):
        stopped.append(why)

    monkeypatch.setattr(audio, "EnergyVAD", Vad)
    monkeypatch.setattr(audio, "mic_chunks", mic)
    e._transcribe, e.stop = transcribe, stop

    async def go():
        await e._handsfree()
        await asyncio.sleep(0)

    asyncio.run(go())
    assert stopped == ["You said stop"]
    assert "make it blue instead" in e.desk._more() and e.desk._more() == ""


def listener(monkeypatch, heard, **state):
    """An engine whose microphone hears these sentences, one per chunk."""
    from orbit import audio

    e, events = engine()
    queue, ran = list(heard), []
    for k, v in state.items():
        setattr(e, k, v)

    class Vad:
        voiced, noise_db = True, -60.0

        def __init__(self, rate): ...
        def begin_here(self): ...
        def utterance(self):
            return b""

        def feed(self, pcm, emit_speech, masked=False):
            ev = SimpleNamespace(kind="end", pcm=pcm)
            return [SimpleNamespace(kind="start", pcm=b""), ev] if e._echo else [ev]

    async def mic():
        while queue:
            yield b"\0\0", 16000

    async def transcribe(pcm, rate, ready=None):
        return queue.pop(0)

    async def request(text):
        ran.append(text)

    monkeypatch.setattr(audio, "EnergyVAD", Vad)
    monkeypatch.setattr(audio, "mic_chunks", mic)
    e._transcribe, e.request = transcribe, request

    async def go():
        try:
            await e._handsfree()
            if e.job:
                await e.job
        finally:
            await e.mic.close()

    asyncio.run(go())
    return e, events, ran


@pytest.mark.parametrize("word", ["Wait.", "Take a rest", "okay, hold on a minute", "go ideal", "Be quiet, please."])
def test_rest_is_idle_until_the_wake_word(monkeypatch, word):
    import time

    heard = [word, "open Notepad", "Orbit, open Chrome"]
    e, events, ran = listener(monkeypatch, heard, hands_wanted=True, awake_until=time.monotonic() + 90)
    assert ("rest", {"paused": False}) in events
    assert ran == ["open Chrome"] and not e.resting


def test_rest_needs_the_word_orbit_even_when_anything_is_a_request(monkeypatch):
    _, _, ran = listener(
        monkeypatch,
        ["rest", "open the window settings", "Orbit, open Chrome"],
        wake="*",
        hands_wanted=True,
        resting=True,
    )
    assert ran == ["open Chrome"]


@pytest.mark.parametrize(
    "said", ["wait for the download to finish then open it", "pause", "rest of the page please", "sleep the computer"]
)
def test_a_longer_sentence_is_a_request(said):
    assert not desktop._REST.fullmatch(said)


class Echo:
    duck = found = False
    has_output = False

    def listen(self): ...
    def learn(self): ...
    def someone_else(self, samples):
        return True

    def same(self, samples):
        return False

    def only_me(self, samples):
        return False

    def silent(self):
        return False

    def heard(self, pcm):
        return pcm, False


@pytest.mark.parametrize(
    "heard, requests, cut",
    [
        (["sunny with a light breeze", "a sunny with light breeze", "hmm"], [], False),
        (["क्रोम खोलो"], ["क्रोम खोलो"], True),  # as on a call: no wake word
        (["No."], ["No."], True),
        (["Orbit, open Chrome"], ["open Chrome"], True),
        (["Stop."], [], True),
        (["wait"], [], True),
    ],
)
def test_the_user_can_talk_over_a_reply(monkeypatch, heard, requests, cut):
    e, _, ran = listener(
        monkeypatch,
        heard,
        hands_wanted=True,
        _speaking=True,
        _echo=Echo(),
        _reading="It is sunny, with a light breeze.",
    )
    assert ran == requests and e._hush.is_set() is cut
    assert e.resting is (heard == ["wait"])


def test_wait_puts_a_task_aside_and_continue_takes_it_up(monkeypatch):
    e, events = engine()
    ran = []

    async def stop(why):
        e.emit("result", status="stopped", text=why)

    async def act(text, plan):
        ran.append(text)

    e.stop, e._act, e.has_model = stop, act, lambda: True
    monkeypatch.setattr("orbit.act.open_win.foreground", lambda: 0)

    async def go():
        await e.request("write a poem in Notepad")
        await e._pause()
        assert e.resting and events[-1] == ("rest", {"paused": True})
        await e.request("Continue.")

    asyncio.run(go())
    assert "write a poem in Notepad" in ran[1] and "look at the screen first" in ran[1]


def test_the_mark_for_a_silent_reply_is_never_shown():
    from orbit.claude_code import QUIET, SYSTEM

    assert QUIET in SYSTEM
    assert desktop._unmarked(f"Notepad is open. {QUIET}") == "Notepad is open."


@pytest.mark.parametrize("pause_then_more", [False, True])
def test_handsfree_transcribes_in_the_pause_that_ends_a_sentence(pause_then_more, monkeypatch):
    import orbit.audio as audio

    def chunk(level):
        return (level.to_bytes(2, "little", signed=True) + (-level).to_bytes(2, "little", signed=True)) * 240

    loud, quiet = chunk(8000), chunk(0)
    sound = [quiet] * 5 + [loud] * 20 + [quiet] * 11 + ([loud] * 10 if pause_then_more else []) + [quiet] * 20
    e, _ = engine()
    e.wake = "Orbit"
    lengths, ran = [], []

    async def mic():
        for pcm in sound:
            yield pcm, 16000
            await asyncio.sleep(0)

    class Stt:
        async def transcribe(self, pcm, rate):
            lengths.append(len(pcm))
            return "Orbit, open Notepad"

    async def request(text):
        ran.append(text)

    monkeypatch.setattr(audio, "mic_chunks", mic)
    e.stt, e.request = Stt(), request

    async def go():
        await e._handsfree()
        if e.job:
            await e.job

    asyncio.run(go())
    assert ran == ["open Notepad"]
    # Started in the pause; talking on throws that one away and makes another.
    assert len(lengths) == (2 if pause_then_more else 1)
    assert lengths == sorted(lengths)


def test_a_missing_speech_model_is_downloaded_while_typing_works(monkeypatch):
    from orbit.audio import local_speech

    here, events, tries = [], [], []

    def install(spec, progress):
        tries.append(spec)
        if len(tries) == 1:
            raise local_speech.LocalSpeechError("offline")
        progress(0.5)
        here.append(spec)

    async def nothing(*_):
        pass

    class Stt(local_speech.LocalTranscription):
        def __init__(self):
            pass

        warm = nothing

    monkeypatch.setattr(local_speech, "runtime_available", lambda: True)
    monkeypatch.setattr(local_speech, "python_supported", lambda: True)
    monkeypatch.setattr(local_speech, "installed", lambda spec: spec in here)
    monkeypatch.setattr(local_speech, "install", install)
    monkeypatch.setattr("orbit.audio.make_stt", lambda spec, cfg: Stt())
    monkeypatch.setattr("orbit.audio.stt.missing_key", lambda stt: False)

    async def go():
        cfg = SimpleNamespace(stt="whisper:small", provider="fake:demo", stt_language="hi")
        engine = Engine(cfg, live=False, emit=lambda event, **f: events.append((event, f)))
        engine.loop = asyncio.get_running_loop()
        engine._start_agent = engine._start_tts = nothing
        monkeypatch.setattr(desktop.asyncio, "sleep", nothing)
        await engine._warm()

    asyncio.run(go())
    assert [f["voice"] for e, f in events if e == "ready"] == [False, True]
    assert tries == ["whisper:small"] * 2 and ("loading", {"text": "Downloading speech: 50%"}) in events
    assert not [f for e, f in events if e == "error"]


@pytest.mark.parametrize(
    "said, plan",
    [
        ("क्रोम खोलो।", "open chrome"),
        ("यूट्यूब खॉलो", "open youtube"),
        ("नीचे स्क्रॉल करो", "scroll down"),
        ("आवाज़ थोड़ा कम करो", ""),
        ("आवाज़ कम करो।", "volume down"),
        ("स्क्रीनशॉट लो है", "take a screenshot"),
        ("गो बैक", "go back"),
        ("न्यू टैब", "new tab"),
        ("यूट्यूब पर अरिजीत सिंह के गाने खोजो", "search youtube for अरिजीत सिंह के गाने"),
        ("मेरी रिपोर्ट खोलो", ""),  # the model knows which one
        ("नीचे वाला बटन दबाओ", ""),
        ("open Chrome", ""),
    ],
)
def test_hindi_commands_run_without_a_model(said, plan):
    from orbit import hindi

    assert hindi.english(said) == plan
    if plan and not (plan == "take a screenshot" and sys.platform == "linux"):  # no one key for it there
        assert desktop.quick_plan(said) is not None


def test_hindi_questions_are_answered_in_hindi():
    import time

    from orbit import hindi

    at = time.struct_time((2026, 12, 17, 16, 5, 0, 3, 351, 0))
    assert hindi.time_is(at) == "शाम के 4 बजकर 5 मिनट हुए हैं।"
    assert hindi.date_is(at) == "आज गुरुवार है, 17 दिसंबर 2026।"
    assert desktop.instant_answer("कितने बजे हैं?").endswith("हैं।")
    assert desktop.instant_answer("what time is it?").startswith("It's")
    assert desktop.strip_wake("ऑर्बिड, नोटपैड खोलो") == ("नोटपैड खोलो", True)


@pytest.mark.parametrize(("only_me", "cut"), [(False, True), (True, False)])
def test_user_speech_interrupts_during_playback_but_orbits_echo_does_not(monkeypatch, only_me, cut):
    from orbit import audio

    e, events = engine()
    e.hands_wanted = e._speaking = True
    e._reading, ran = "It is sunny.", []

    class Room(Echo):
        has_output = True

        def only_me(self, samples):
            return only_me

    e._echo = Room()

    class Vad:
        voiced, n, noise_db = True, 0, -60.0

        def __init__(self, rate): ...
        def begin_here(self): ...
        def utterance(self):
            return b""

        def feed(self, pcm, emit_speech, masked=False):
            self.n += 1
            kind = {1: "start", 8: "end"}.get(self.n)
            return [SimpleNamespace(kind=kind, pcm=pcm)] if kind else []

    async def mic():
        for _ in range(8):
            yield bytes(960), 16000

    async def transcribe(pcm, rate, ready=None):
        return "tell me about tomorrow"

    async def request(text):
        ran.append(text)

    monkeypatch.setattr(audio, "EnergyVAD", Vad)
    monkeypatch.setattr(audio, "mic_chunks", mic)
    e._transcribe, e.request = transcribe, request

    async def go():
        await e._handsfree()
        if e.job:
            await e.job

    asyncio.run(go())
    assert e._hush.is_set() is cut and e._echo.duck is False
    assert ran == (["tell me about tomorrow"] if cut else [])
    assert (("wake", {"follow": True}) in events) is cut


def test_voice_profile_can_identify_a_speaker_from_its_minimum_sample(monkeypatch):
    e, _ = engine()
    e.profile, e.voices = object(), object()

    async def user(_self, _pcm, _rate):
        return "user"

    monkeypatch.setattr(Engine, "_who", user)

    async def check():
        return await e._is_user(bytes(12480), 16000), await e._is_user(bytes(12800), 16000)

    assert asyncio.run(check()) == (False, True)


def test_interrupt_monitor_stops_speech_without_transcribing(monkeypatch):
    from orbit import audio

    e, events = engine()
    e._speaking = True

    class ActiveEcho(Echo):
        has_output = True

    class Vad:
        voiced = True
        noise_db = -60.0

        def __init__(self, rate): ...

        def feed(self, pcm, emit_speech, masked=False):
            return [SimpleNamespace(kind="start")]

        def utterance(self):
            return b"\0\0" * 8000

    async def mic():
        yield b"\0\0" * 480, 16000

    monkeypatch.setattr(audio, "mic_chunks", mic)
    monkeypatch.setattr(Engine, "_ears", lambda self, rate: Vad(rate))
    e._echo = ActiveEcho()

    asyncio.run(e._barge_monitor())

    assert e._hush.is_set()
    assert ("wake", {"follow": True}) in events


def test_sapi_voice_starts_and_stops_local_loopback(monkeypatch):
    from orbit.audio import echo

    e, events = engine()
    captured = []

    def capture(stop, _echo, ready):
        captured.append(stop)
        ready.set()
        stop.wait()

    async def monitor(self):
        return None

    monkeypatch.setattr(echo, "capture_system_output", capture)
    monkeypatch.setattr(Engine, "_barge_monitor", monitor)

    async def run():
        await e.handle({"cmd": "speaking", "on": True, "source": "sapi", "text": "Hello."})
        await asyncio.sleep(0)
        assert e._system_output_stop is not None
        await e.handle({"cmd": "speaking", "on": False})

    asyncio.run(run())
    assert captured and captured[0].is_set()
    assert e._system_output_stop is None


def test_an_unfinished_sentence_gets_more_time():
    e, _ = engine()
    for text in ("Open the", "मुझे", "Have you", "send it to", "क्रोम और"):
        assert e._patience(text) == desktop.WAIT_MS, text
    for text in ("scroll down", "क्रोम खोलो", "stop", "what time is it"):
        assert e._patience(text) == desktop.DONE_MS, text
    assert e._patience("write a poem") == desktop.PAUSE_MS


def test_the_microphone_stays_open_between_listeners(monkeypatch):
    from orbit import audio

    opened, closed = [], []

    async def mic():
        opened.append(1)
        try:
            for i in range(10):
                await asyncio.sleep(0)
                yield bytes([i, 0]), 16000
        finally:
            closed.append(1)

    monkeypatch.setattr(audio, "mic_chunks", mic)

    async def take(m, n):
        got = []
        async with aclosing(m.chunks()) as chunks:
            async for pcm, _ in chunks:
                got.append(pcm[0])
                if len(got) == n:
                    break
        return got

    async def go():
        m = desktop.Microphone()
        assert await take(m, 3) == [0, 1, 2]
        assert await take(m, 2) == [3, 4]  # nothing lost, nothing heard twice
        await m.close()
        assert closed and await take(m, 1) == [0]

    asyncio.run(go())
    assert len(opened) == 2


@pytest.mark.parametrize(
    "said, stops",
    [
        ("stop stop stop", True),
        ("I said stop", True),
        ("please stop talking", True),
        ("स्टॉप", True),
        ("अरे रुको", True),
        ("बंद करो", True),
        ("Orbit, stop", True),
        ("stop the timer", False),
        ("यूट्यूब बंद करो", False),
        ("okay", False),
        ("do it now", False),
    ],
)
def test_stop_as_people_say_it(said, stops):
    assert desktop.halts(said) is stops


@pytest.mark.parametrize(
    "text, parts",
    [
        ("open Notepad and then scroll down", ["open Notepad", "scroll down"]),
        (
            "open Chrome, search for cats, then take a screenshot",
            ["open Chrome", "search for cats", "take a screenshot"],
        ),
        ("क्रोम खोलो और नीचे स्क्रॉल करो", ["क्रोम खोलो", "नीचे स्क्रॉल करो"]),
        ("google cats and dogs", ["google cats and dogs"]),
        ("write down milk and then eggs", ["write down milk and then eggs"]),
    ],
)
def test_instructions_are_told_apart(text, parts):
    assert desktop.steps(text) == parts
    assert len(parts) == 1 or desktop.quick_plan(text) is None  # never swallowed by the first one


def test_simple_instructions_run_in_order_without_a_model(monkeypatch):
    e, _ = engine()
    ran = []

    async def act(text, plan):
        ran.append(text)

    e._act, e.has_model = act, lambda: False
    monkeypatch.setattr(desktop, "STEP_S", 0)
    monkeypatch.setattr("orbit.act.open_win.foreground", lambda: 0)
    asyncio.run(e.request("open Notepad, then new tab and then scroll down"))
    assert ran == ["open Notepad", "new tab", "scroll down"]


def test_a_long_sentence_gets_more_time():
    e, _ = engine()
    assert e._patience("open the mail from my brother") == 1000
    assert e._patience("open the mail from my brother and read the whole thing to me") == 1500
    assert e._patience("मुझे कल सुबह दिल्ली") > desktop.PAUSE_MS  # no verb yet


@pytest.mark.parametrize(
    "who, heard, requests, cut",
    [
        ("orbit", "open the window settings", [], False),  # its own voice, misheard
        ("other", "open the window settings", [], False),  # the TV
        ("other", "stop", [], True),  # anyone may stop it
        ("orbit", "stop", [], True),  # half under its own voice, and it did not say that word
        (None, "open the window settings", [], False),
        ("user", "light breeze", ["light breeze"], True),  # the user repeats its words
    ],
)
def test_only_the_users_voice_takes_over_a_reply(monkeypatch, who, heard, requests, cut):
    async def whose(self, pcm, rate):
        return who

    monkeypatch.setattr(desktop.Engine, "_who", whose)
    e, _, ran = listener(
        monkeypatch,
        [heard],
        hands_wanted=True,
        profile=SimpleNamespace(mean=1),
        voices=object(),
        _speaking=True,
        _echo=Echo(),
        _reading="It is sunny, with a light breeze.",
    )
    assert ran == requests and e._hush.is_set() is cut


def test_another_voice_is_told_so_only_when_it_calls_orbit(monkeypatch):
    import time

    async def whose(self, pcm, rate):
        return "other"

    monkeypatch.setattr(desktop.Engine, "_who", whose)
    _, events, ran = listener(
        monkeypatch, ["and now the news", "Orbit, open Chrome"], hands_wanted=True, awake_until=time.monotonic() + 90
    )
    assert ran == [] and [k for k, _ in events].count("not_you") == 1


@pytest.mark.parametrize("provider, closed", [("claude-code:x", True), ("gemini:x", False)])
@pytest.mark.parametrize("ok", [True, False])
def test_signing_out_first_ends_what_runs_on_that_plan(monkeypatch, provider, closed, ok):
    from orbit import claude_code

    order = []

    class Agent:
        async def close(self):
            order.append("closed")

    e, events = engine(provider=provider)
    e.claude = agent = Agent()
    monkeypatch.setattr(claude_code, "find_program", lambda: "claude")
    monkeypatch.setattr(claude_code, "sign_out", lambda exe: order.append("out") or ok)
    asyncio.run(e.handle({"cmd": "sign_out", "vendor": "claude-code"}))
    assert order == (["closed", "out"] if closed else ["out"])
    assert e.claude is (None if closed else agent)
    name, fields = events[-1]
    assert name == "signed_out" and fields["ok"] is ok and bool(fields["message"]) is not ok


@pytest.mark.parametrize(
    "said",
    "stop work|stop the work|stop drawing|stop the drawing now|I said stop drawing|Orbit, stop your work|stop typing please|"
    "Stub.|Stub work|रुको है|बस करोड़|रोको|काम रोको|काम बंद करो|काम रोक दो|ड्रॉइंग बंद करो".split("|"),
)
def test_stop_names_what_it_is_doing(said):
    assert desktop.halts(said)


@pytest.mark.parametrize("said", ["stop drawing and write my name", "बस काम करो", "draw a bus stop", "start the work"])
def test_a_change_is_not_a_stop(said):
    assert not desktop.halts(said)
