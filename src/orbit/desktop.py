"""The engine behind the Windows desktop app (`orbit desktop`).

One long-lived process: the speech model stays loaded, each request is heard,
matched or planned, and run on this computer through the same safety gate,
acting lock and Esc-twice stop as `orbit run --live`. The app
(clients/windows/app) talks to it in JSON lines.

stdin                                   stdout ("event")
  {"cmd": "listen", "hold": bool}         loading, ready, idle
  {"cmd": "finish"}  key let go           listening, processing, heard
  {"cmd": "tap"}  let go at once: until a pause
  {"cmd": "text", "text": "..."}          working, say, log
  {"cmd": "confirm", "id": N, "yes": b}   confirm, confirm_closed
  {"cmd": "handsfree", "on": bool}        handsfree, wake, level
  {"cmd": "speaking", "on": bool}  the app is talking: do not listen to it
  {"cmd": "speak", "id": N, "text", "voice"}  spoken: read out, or ok false. Anyone who talks meanwhile cuts in
  {"cmd": "hush"}  stop reading
  {"cmd": "text"...} also answers: show{shape, x, y, x2, y2, label}, marks for the app to draw
  {"cmd": "prefs", "effort", "instructions"}  sent once, right after the start
  {"cmd": "account", "vendor"} | {"cmd": "sign_in", "vendor"}  account: a plan's state; signed_in: how it ended
  {"cmd": "sign_out", "vendor"}           signed_out: how it ended. The app starts the engine again after it
  {"cmd": "stop"} | {"cmd": "quit"}       result, error, change_voice, quit_app

Closing stdin ends the process, so a crashed app never leaves it listening.
"""

from __future__ import annotations

import asyncio
import io
import json
import os
import re
import subprocess
import sys
import threading
import time
import unicodedata
import zipfile
from collections import deque
from contextlib import aclosing, suppress
from dataclasses import dataclass
from importlib.util import find_spec
from pathlib import Path
from urllib.parse import quote_plus

from . import hindi, instant
from .act import front
from .platforms import local_platform
from .sounds import distance, sounds
from .commands import GRID, MAX_TYPE_CHARS, Command, describe_command, grid_to_frame, grid_to_px, parse_line, quote

BLIND = (
    "This is a Wayland session, where Linux lets no program see the screen or use the mouse and keyboard in other "
    "windows. Talking, files, settings, and opening apps and web pages work. For the rest, sign out, choose "
    "“Ubuntu on Xorg” with the gear on the sign-in screen, and sign in again."
)
NO_SPEECH_S = 8.0  # a tap on the talk key gives up after this much silence
MAX_LISTEN_S = 90.0
STEP_S = 0.8  # between two built-in commands of one request: the window has to open
CONFIRM_S = 60.0
CLAUDE_MAX_S = 600.0  # one request through Claude Code, Allow prompts included
AFTER_CONFIRM_S = 0.7  # the hand leaving the Allow button is not a takeover
# One stray mouse report (a bumped desk) is not a takeover; a moving hand sends
# far more than this in the window.
MOVE_EVENTS, MOVE_WINDOW_S = 4, 0.25
TITLE_SEPARATOR = re.compile(r"\s[-–—]\s")

# ------------------------------------------------------------------ phrases
_P = {
    r"(?:show|go to)(?: me)?(?: the)? desktop|minimi[sz]e (?:all|everything)(?: windows)?": ["press cmd+d"],
    r"(?:switch|next) (?:windows?|apps?)|(?:go to |switch to )?(?:the )?(?:last|previous|other) (?:window|app)": [
        "press alt+tab"
    ],
    r"close(?: (?:this|the|current|it))?(?: (?:window|app))?": ["press alt+f4"],
    r"close (?:this |the |current )?tab": ["press ctrl+w"],
    r"new window": ["press ctrl+n"],
    r"copy(?: (?:that|this|it))?": ["press ctrl+c"],
    r"cut(?: (?:that|this|it))?": ["press ctrl+x"],
    r"paste(?: (?:that|this|it))?(?: here)?": ["press ctrl+v"],
    r"select all|select everything": ["press ctrl+a"],
    r"save(?: (?:this|it|the file))?": ["press ctrl+s"],
    r"redo(?: (?:that|it))?": ["press ctrl+y"],
    r"(?:turn (?:the )?)?volume (?:up|app)|turn (?:it|the volume) up|louder": ["press volumeup"] * 5,
    r"(?:turn (?:the )?)?volume down|turn (?:it|the volume) down|quieter": ["press volumedown"] * 5,
    r"(?:un)?mute(?: (?:the )?(?:volume|sound|computer))?": ["press mute"],
    r"(?:take (?:a )?)?screen ?shot": ["press cmd+shift+s"],
    r"(?:open )?(?:the )?start menu": ["press cmd"],
    r"new line|next line": ["press return"],
    r"(?:open )?(?:a )?new tab": ["press ctrl+t"],
    r"go back|back": ["press alt+left"],
    r"go forward": ["press alt+right"],
    r"undo(?: (?:that|this|it))?": ["press ctrl+z"],
}
if local_platform() != "windows":
    _SAME = {  # what differs; ctrl is cmd on a Mac
        "linux": {"press ctrl+y": "press ctrl+shift+z", "press cmd+shift+s": ""},
        "macos": {"press cmd+d": "press f11", "press alt+tab": "press cmd+tab", "press alt+f4": "press cmd+w",
                  "press ctrl+y": "press cmd+shift+z", "press cmd+shift+s": "press cmd+shift+5",
                  "press cmd": "press cmd+space", "press alt+left": "press cmd+[", "press alt+right": "press cmd+]"},
    }[local_platform()]  # fmt: skip
    _MOD = "press cmd+" if local_platform() == "macos" else "press ctrl+"
    _P = {
        rx: new for rx, lines in _P.items()
        if all(new := [_SAME.get(line, line.replace("press ctrl+", _MOD)) for line in lines])
    }  # fmt: skip
_PHRASES = [(re.compile(rx, re.I), lines) for rx, lines in _P.items()]
_WINDOW = re.compile(r"(minimi[sz]e|maximi[sz]e|restore)(?: (?:this|the|it|current))?(?: window| app)?", re.I)
_OPEN = re.compile(r"(?:launch|start|run|switch to|go to|bring up)\s+(.+)", re.I)
_YOUTUBE = "https://www.youtube.com/results?search_query="
_GOOGLE = "https://www.google.com/search?q="
_SEARCH = [
    (re.compile(r"(?:search )?(?:on )?youtube (?:for )?(.+)", re.I), _YOUTUBE),
    (re.compile(r"(?:search|play|find) (?:for )?(.+) on youtube", re.I), _YOUTUBE),
    (re.compile(r"(?:google|search (?:(?:on )?google|the (?:web|internet)|online)(?: for)?) (.+)", re.I), _GOOGLE),
    (re.compile(r"search (?:for )?(.+) (?:on google|on the (?:web|internet)|online)", re.I), _GOOGLE),
]
_DICTATE = re.compile(r"(?:dictate|write down)\s+(.+)", re.I)
_TYPE = re.compile(r"type\s+(.+)", re.I)
_STOP = re.compile(
    r"(?:stop|cancel|never ?mind|abort)(?: (?:that|it|everything))?|(?:स्टॉप|कैंसल|कैंसिल|रद्द)(?: (?:करो|कर दो))?|रहने दो|बस करो|छोड़ो",
    re.I,
)
# "Stop" as it is really said, and heard: again and again, with a "please" or an
# "I said", half under Orbit's own voice. Only where there is something to stop.
# The second line is how the speech models write it down when they mishear it.
_STOPS = (
    r"stops?|stopp?ed|stopping|cancel|abort|enough|quiet|silence|shush|shut up|never ?mind|(?:काम|ड्रॉइंग|बनाना|करना) (?:बंद|रोको?)|रोको|रोकिए|रोक दो|स्ट(?:ॉ|ो|ौ|ा)प+|सटॉप|कैंस[िल]+|रुको|रुकिए|रुक जाओ|रुक|बस|चुप|बंद|रद्द|छोड़ो|रहने दो|"
    r"stub|stab|स्टॉब|(?:रुको|रोको|स्टॉ[पब]) है|बस करो[ड़र]़?"
)
_STOP_FILL = (
    r"please|plz|ok|okay|hey|hi|no|now|just|it|that|that's|thats|this|there|everything|all|right|i|said|say|to|you|can|talking|speaking|"
    r"reading|doing|work(?:ing)?|task|job|draw(?:ing)?|sketch(?:ing)?|paint(?:ing)?|typing|writing|clicking|moving|scrolling|"
    r"searching|the|your|immediately|orbit|अरे|प्लीज़?|अभी|अब|करो|कर|दो|कर दो|करिए|कीजिए|हो जाओ|रहो|जाओ|इसे|यह|ये|सब|नहीं|भाई|यार|बोलना|ऑर्बिट|मैंने|कहा"
)
_HALT = re.compile(rf"(?:(?:{_STOP_FILL})\s+)*(?:{_STOPS})(?:\s+(?:{_STOPS}|{_STOP_FILL}))*", re.I)
_HALT_WORD = re.compile(r"(?<!\w)(?:stop|स्ट(?:ॉ|ो|ौ)प|रुको|रुक जाओ|चुप)(?!\w)", re.I)
# The wake word, with the ways Whisper spells it when it mishears.
_ORBIT = r"orbits?|or bit|orbet|orbid|orbeat|(?:आ|अ)?(?:ऑ|ओ|अ|आ|औ)र् ?[बवभ](?:ि|ी|े|ै)+[टतडदठथ]्?"
_CALL = r"hey|hi|hello|ok|okay|listen|yo|हे|हाय|है|हैलो|हेलो|सुनो|ओके|अरे"  # said around it: "hey Orbit", "Orbit, listen"
ANYTHING = "*"  # wake setting: every sentence is a request
WAKE_WAIT_S = 8.0  # after the wake word alone, how long the request may take to start
FOLLOW_S = 90.0  # after a request, how long the next one needs no wake word
# Ends the conversation: back to waiting for the wake word.
_BYE = re.compile(
    r"(?:ok(?:ay)? )?(?:(?:no )?thank(?:s| you)(?: (?:so|very) much)?|(?:good)?bye(?: bye)?|that(?:'s| is|s) (?:all|it)|"
    r"i'?m done|(?:ठीक है )?(?:धन्यवाद|शुक्रिया|थैंक यू)|अलविदा|बाय|बस इतना ही)",
    re.I,
)
# Quiet and idle until the wake word. Only as the whole sentence: "wait for the
# download, then open it" is a request.
_REST = re.compile(
    r"(?:ok(?:ay)? |no )?(?:please )?(?:(?:just )?(?:wait|hold on|hang on)(?: (?:a|one) (?:minute|moment|second|sec|bit))?|"
    r"(?:just )?(?:a|one|give me a) (?:minute|moment|second|sec)|"
    r"(?:(?:you can |now )?(?:take (?:a |some )?)?rest|relax|go (?:to )?(?:sleep|rest|idle|ideal)|sleep|stay idle|idle)|"
    r"(?:be |keep |stay )?(?:quiet|silent)|shut up|stop (?:listening|talking)|(?:रुको|रुकिए|रुक जाओ|एक मिनट(?: रुको)?|चुप(?: (?:रहो|हो जाओ|करो))?|शांत(?: रहो| हो जाओ)?|आराम करो|सो जाओ)(?: है)?)(?: (?:now|please|for now|for a (?:while|bit|minute)))*",
    re.I,
)
_PAUSE = re.compile(r"(?:please )?pause(?: (?:it|that|there|now|please|for (?:a|one) (?:minute|moment|second)))*", re.I)
_GO_ON = re.compile(
    r"(?:please )?(?:continue|go on|carry on|keep going|resume|जारी रखो|आगे बढ़ो|चालू रखो)(?: (?:now|please|it|that|the task))*",
    re.I,
)
# What Whisper makes of a cough or a hum.
_NOISE = {"you", "hmm", "hm", "mm", "um", "uh", "ah", "oh", "so", "the", "है", "हूँ", "हम", "अ", "आ", "ह", "उ", "हम्म"}
# Opens a change to the request being worked on, so it needs no wake word.
_CHANGE = re.compile(
    r"(?:(?:no|not|wait|actually|instead|also|and|then|after that|sorry|i (?:mean|meant|said))\b|"
    r"(?:नहीं|अरे|मतलब|रुको|साथ में|और|फिर|उसके बाद|इसके बाद)(?:\s|$)).*\w",
    re.I | re.S,
)
# A sentence that stops here goes on after a breath.
_UNFINISHED = re.compile(
    r"(?:^|\s)(?:and|or|but|the|a|an|to|for|of|in|on|at|with|from|my|your|is|are|because|if|then|that|about|called|named|"
    r"और|या|लेकिन|को|का|की|के|में|से|पर|कि|मेरा|मेरी|मेरे|अपना|अपनी|अपने|जो|तो|फिर|नाम)$|"
    r"^(?:(?:have|can|could|do|will|would) you|i (?:want|need)|please|मुझे|मैं|क्या|क्या तुम)$",
    re.I,
)
# How long a silence ends a sentence: after a whole built-in command, as a
# rule, and when more has to follow.
DONE_MS, PAUSE_MS, WAIT_MS = 350, 650, 1400
# Someone who explains a longer task stops to think on the way: after so many
# words a pause has to be this long before it is the end.
LONGER_MS = ((6, 1000), (12, 1500))
# A Hindi sentence ends with its verb: "मुझे कल सुबह दिल्ली" goes on.
_HINDI_END = re.compile(
    r"(?:[ोओ]|िए|िये|इए|ना|है|हैं|हूँ|हूं|था|थी|थे|गा|गी|गे|या|आ|क्या|नहीं|कर|बस|धन्यवाद|शुक्रिया|कब|कहाँ|कहां|क्यों|कैसे|कैसा|कैसी|"
    r"कितने|कितनी|(?:^|\s)(?:बता|दिखा|सुना|चला|लगा|बना|हटा|बढ़ा|घटा|जा|ला|रहा|रही|रहे|दे|ले|लिख|खोल|भेज|पढ़|ढूंढ|ढूँढ|रुक|चुप))$"
)
HELD_MS = 240  # a reply held back for nothing goes on after this much silence
OVER_MS = 120  # so much speech while a reply is held back is the user's, not an echo
# One word that says something, said over a reply.
_SHORT = re.compile(r"(?:yes|yeah|no|nope|okay|ok|what|why|हाँ|हां|नहीं|ठीक है|क्या|क्यों)", re.I)


# "Change your voice", "use a different voice": the app has the voices.
_VOICE = re.compile(
    r"(?:(?:can|could) you )?(?:please )?(?:(?:change|switch) (?:your |the )?voice|(?:use|try) (?:a(?:nother)?|the) "
    r"(?:(?:different|other|next) )?voice)(?: please)?",
    re.I,
)


_FORGET = re.compile(
    r"(?:please )?(?:forget (?:everything|all that|what (?:i|we) said|our conversation)|(?:reset|clear) your memory|"
    r"(?:start|let's start) (?:over|fresh|a new conversation))(?: please)?",
    re.I,
)
_QUIT = re.compile(
    r"(?:please )?(?:(?:turn|switch|shut) (?:off yourself|yourself (?:off|down)|down yourself)|"
    r"(?:quit|exit|close|shut down|turn off) (?:orbit|yourself))(?: please)?",
    re.I,
)


def stuck(text: str) -> bool:
    """Whisper looping on noise: the same few words over and over."""
    words = re.findall(r"\w+", text.lower())
    return len(words) >= 12 and len(set(words)) <= len(words) / 5


def halts(text: str, wake: str = "") -> bool:
    """Whether someone wants Orbit to stop, said while there is something to stop."""
    said = re.sub(r"[,.!?…।-]+", " ", strip_wake(text, wake)[0])
    return _HALT.fullmatch(" ".join(said.split())) is not None


def _unmarked(reply: str) -> str:
    """A model's reply without the mark that it need not be read aloud."""
    from .claude_code import QUIET

    return reply.replace(QUIET, "").strip()


def strip_wake(text: str, wake: str = "") -> tuple[str, bool]:
    """The request without the wake word, and whether the word was there.
    `wake`: the user's own word or phrase, or "" for Orbit."""
    text = unicodedata.normalize("NFC", text)
    own = r"[\W_]+".join(re.escape(w) for w in re.findall(r"\w+", wake))
    name = own or _ORBIT
    m = re.match(rf"\W*(?:(?:{_CALL})\W+)*(?:{name})(?!\w)(?:\W+(?:{_CALL})(?!\w))*[\s,.:!?]*", text, re.I)
    return (text[m.end() :].strip(), True) if m else (text.strip(), False)


@dataclass(frozen=True)
class Plan:
    """What a phrase does without a model."""

    kind: str  # lines | intent | window | stop
    lines: tuple[str, ...] = ()
    intent: instant.Intent | None = None
    window: str = ""  # minimize | maximize | restore


_THEN = re.compile(
    r"\s*[,.;।]?\s+(?:and then|and after that|after that|then|और फिर|फिर|और उसके बाद|उसके बाद|इसके बाद)\s+|\s*[.;।]\s+",
    re.I,
)
_AND = re.compile(r"\s*,?\s+(?:and|और)\s+|\s*,\s+", re.I)
_VERB = re.compile(
    r"(?:open|close|go|search|find|play|type|write|send|click|press|scroll|save|copy|paste|make|create|take|tell|show|turn|set|"
    r"start|stop|delete|move|download|read|book|call|message|minimi[sz]e|maximi[sz]e|switch)\b",
    re.I,
)


def steps(text: str) -> list[str]:
    """The separate instructions in one request, in order: "open Notepad, then
    scroll down". One that holds a single instruction comes back whole."""
    if _DICTATE.match(text.strip()) or _TYPE.match(text.strip()):
        return [text]
    out: list[str] = []
    for part in _THEN.split(text.strip()):
        pieces = _AND.split(part)
        # "and" joins two instructions only when one follows it.
        if len(pieces) > 1 and all(_VERB.match(p) or quick_plan(p, whole=True) for p in pieces[1:]):
            out += pieces
        else:
            out.append(part)
    return [p for p in (p.strip(" ,.;।") for p in out) if re.search(r"\w", p)] or [text]


def quick_plan(
    text: str, *, whole: bool = False, app: str | None = None, last_scroll=None, now=None, has_model: bool = True
) -> Plan | None:
    """The built-in command `text` asks for, or None (it needs the model, or
    it is several commands). `whole`: it is one, do not look."""
    if not whole and len(steps(text)) > 1:
        return None
    text = hindi.english(text) or text
    request = instant._POLITE.sub("", text.strip())
    s = re.sub(r"[\s,]+please$", "", request.strip(" .!?"), flags=re.I).strip()
    if not s or "\n" in s:
        return None
    if _STOP.fullmatch(s):
        return Plan("stop")
    # Dictated words are typed exactly as said, whatever they mention.
    m = _DICTATE.fullmatch(request) or (None if has_model else _TYPE.fullmatch(request))
    if m and len(m[1]) <= MAX_TYPE_CHARS and m[1].isprintable():
        return Plan("lines", ("type " + quote(m[1].strip('"“”')),))
    for rx, lines in _PHRASES:
        if rx.fullmatch(s):
            return Plan("lines", tuple(lines))
    if m := _WINDOW.fullmatch(s):
        return Plan("window", window=re.sub("mise$", "mize", m[1].lower()))
    for rx, url in _SEARCH:
        if m := rx.fullmatch(s):
            return Plan("lines", ("open " + quote(url + quote_plus(m[1])),))
    if s.lower() == "scroll":
        text = "scroll down"
    intent = instant.match(text, last_scroll=last_scroll, now=now, platform=local_platform(), app=app)
    if intent is None and (m := _OPEN.fullmatch(s)):
        intent = instant.match("open " + m[1], platform=local_platform(), app=app)
    return Plan("intent", intent=intent) if intent else None


def app_in_front() -> str:
    w = front.here()
    window = w.foreground()
    return TITLE_SEPARATOR.split(w.window_title(window))[-1] if window else ""


def window_op(op: str) -> str:
    front.here().window_op(op)
    return op.capitalize() + "d the window"


# Providers that run with Orbit's full set of tools (desk_tools).
_ASKS_NOW = re.compile(
    r"(?:(?:please )?(?:tell me|can you tell me) )?(?:what(?:'s| is) (?:the )?(?:(?P<time>time)|today's (?P<date>date)|(?P<date2>date))"
    r"(?: is it)?|what (?:(?P<time2>time)|(?P<day>day|date)) is it|(?:how much|what(?:'s| is) (?:my|the)) (?P<battery>battery)"
    r"(?: level| percentage)?(?: do i have| is)?(?: left)?)(?: (?:now|right now|today|please))*",
    re.I,
)


def instant_answer(text: str) -> str:
    """The time, the date or the battery, without a model; "" for the rest."""
    asked = hindi.asks(text)
    m = _ASKS_NOW.fullmatch(text.strip(" .!?").replace("’", "'"))
    if not m and not asked:
        return ""
    now = time.localtime()
    if asked == "time":
        return hindi.time_is(now)
    if asked == "date":
        return hindi.date_is(now)
    if m and (m["time"] or m["time2"]):
        return f"It's {time.strftime('%I:%M %p', now).lstrip('0')}."
    if m and not m["battery"]:
        return f"It's {time.strftime('%A', now)}, {now.tm_mday} {time.strftime('%B %Y', now)}."
    from . import pc

    if (power := pc.battery()) is None:
        return ""
    percent, plugged = power
    if asked:
        return hindi.battery_is(percent, plugged)
    return f"You have {percent} percent{', and it is plugged in' if plugged else ' left'}."


_AGENTS = {"claude-code", "chatgpt", "gemini", "deepseek", "openrouter"}
_WINGET = {"claude-code": "Anthropic.ClaudeCode", "chatgpt": "OpenAI.Codex"}


async def _install_program(vendor: str) -> None:
    """With Windows' own installer, in a window the user can follow. Elsewhere
    with the program's own; Codex has none that needs nothing else."""
    if vendor == "gemini-cli":
        from . import gemini_cli

        await gemini_cli.install()
        return
    if sys.platform != "win32":
        if vendor != "claude-code":
            raise OSError("install it first: npm install -g @openai/codex")
        from . import claude_code, terminal

        get = ["bash", "-c", "curl -fsSL https://claude.ai/install.sh | bash"]
        await terminal.follow(get, lambda: claude_code.find_program() is not None)
        return
    winget = Path(os.environ.get("LOCALAPPDATA", "")) / "Microsoft/WindowsApps/winget.exe"
    window = subprocess.Popen(
        [str(winget), "install", "--exact", "--id", _WINGET[vendor], "--source", "winget"],
        creationflags=getattr(subprocess, "CREATE_NEW_CONSOLE", 0),
    )
    while window.poll() is None:
        await asyncio.sleep(0.3)


class OpenFailed(RuntimeError):
    """`open` found nothing by that name: the model may know what was meant."""


def take_stdin():
    """The command pipe, with the process's stdin pointed at NUL instead.

    While a thread waits in a read of a pipe, Windows blocks every other call
    on it, and DLLs (numpy, ONNX Runtime) look at stdin as they load: the
    speech model never finished loading."""
    pipe = os.fdopen(os.dup(0), encoding="utf-8")
    nul = os.open(os.devnull, os.O_RDONLY)
    os.dup2(nul, 0)
    os.close(nul)
    return pipe


class Blank:
    """The screen, where no program may see it."""

    name = "blank"

    def grab(self, display, max_edge: int):
        from PIL import Image

        return Image.new("RGB", (640, 360))


class Microphone:
    """The microphone, kept open for a moment between one listener and the
    next: what is said while a command runs is waiting for the next listener
    instead of lost. Opening it again would also take a tenth of a second."""

    LINGER_S = 3.0

    def __init__(self) -> None:
        self._source = None  # audio.mic_chunks(), which queues what it hears
        self._next: asyncio.Future | None = None
        self._closer: asyncio.Task | None = None
        self._listeners = 0

    async def chunks(self):
        from . import audio

        if self._closer is not None:
            self._closer.cancel()
        self._listeners += 1
        try:
            while True:
                if self._source is None:
                    self._source = audio.mic_chunks()
                if self._next is None:
                    self._next = asyncio.ensure_future(self._source.__anext__())
                    self._next.add_done_callback(lambda f: f.cancelled() or f.exception())  # looked at below, if ever
                got = self._next
                await asyncio.wait({got})  # a listener that is cancelled here leaves the source alone
                self._next = None
                try:
                    chunk = got.result()
                except StopAsyncIteration:
                    self._source = None
                    return
                except BaseException:
                    self._source = None
                    raise
                yield chunk
        finally:
            self._listeners -= 1
            if self._source is not None and not self._listeners:
                self._closer = asyncio.create_task(self._close_soon())

    async def _close_soon(self) -> None:
        await asyncio.sleep(self.LINGER_S)
        if not self._listeners:
            await self.close()

    async def close(self) -> None:
        """Let go of it, and of anything it heard that nobody took yet."""
        source, waiting, self._source, self._next = self._source, self._next, None, None
        if waiting is not None:
            waiting.cancel()
            await asyncio.gather(waiting, return_exceptions=True)
        if source is not None:
            await source.aclose()


# ------------------------------------------------------------------- engine
class Engine:
    def __init__(self, cfg, *, live: bool, wake: str = "", emit=None):
        self.cfg, self.live, self.wake = cfg, live, wake
        self._level_at = 0.0
        self.emit = emit or self._print_event
        self.loop: asyncio.AbstractEventLoop | None = None
        self.stt = None
        self.job: asyncio.Task | None = None  # the request being heard or run
        self.hands: asyncio.Task | None = None
        self.mic = Microphone()
        self._barged = False  # the user is talking over a reply, which has been cut short
        self.hands_wanted = False
        self.awake_until = 0.0  # until then a request needs no wake word
        self._speaking = False  # the app is reading a reply aloud
        self.tts = None  # audio.tts.NaturalVoice, when it is installed
        self.prefs: dict = {}
        self.desk: _Desk | None = None  # Claude's running request
        self._echo = None  # audio.echo.Echo, while a voice is being read aloud
        self._reading = ""  # what is being read out
        self.resting = False  # "wait" or "rest": idle until the wake word
        self._doing = self.paused = ""  # the running request; the one "wait" put aside
        self._talked = False  # the last request was spoken: keep the conversation open
        self.memory = None  # memory.Memory, from run() on
        self.blind = False  # a Wayland session: no program may see or use the others' windows
        self.full = False  # full access: the user chose in Settings not to be asked
        self._said: deque[str] = deque(maxlen=20)  # the user's own last words
        self.picture = None  # what `sketch` copied from the screen, only in memory
        self.pc = None  # (pc.Files, pc.System), made when first needed
        self.setup = ""  # what the chosen AI still needs: sign_in, install or key
        self._signing_in: asyncio.Task | None = None
        self._hush = threading.Event()  # stops what is being read out
        self._system_output_stop: threading.Event | None = None
        self._system_output_thread: threading.Thread | None = None
        self._system_output_watch: asyncio.Task | None = None
        self._fetching: asyncio.Task | None = None  # the natural voice's download
        self.voices = None  # audio.speaker.Voices: tells who is talking
        self.profile = None  # audio.speaker.Profile: the user's voice, when they recorded it
        self._own_print: dict[str, object] = {}  # what Orbit's own voices sound like, by name
        self._voice_name = ""  # the one reading aloud
        self._over: asyncio.Task | None = None  # the listener that still takes Orbit's voice out of the sound
        self._enrolling = False
        self._interrupted = False  # the user took over while a built-in command ran
        self._early: str | None = None  # the transcript made before the recording ended
        self._requested = False  # this job got as far as a request
        self.finish = asyncio.Event()
        self.hold = False  # the talk key is down: pauses do not end the request
        self.brain = None
        self.killswitch = None
        self.monitor = None
        self.opener = None
        self.last_scroll = None
        self._confirm: tuple[int, asyncio.Future] | None = None
        self._confirm_n = 0
        self._confirmed_at = float("-inf")
        self._quick = False  # a built-in command is running, not a model's plan
        self.claude = None  # the desk_tools.Agent in use: Claude Code, Codex or an API key
        self._moved_only = True  # since the last act, the user only moved the mouse
        self._moves: deque[float] = deque(maxlen=MOVE_EVENTS)

    @staticmethod
    def _print_event(event: str, **fields) -> None:
        # ASCII JSON: the pipe's code page cannot garble it.
        print(json.dumps({"event": event, **fields}, ensure_ascii=True, default=str), flush=True)

    # ------------------------------------------------------------- lifetime
    async def run(self) -> int:
        from .act.interrupt import UserInputMonitor
        from .providers._http import aclose_all
        from .safety import KillSwitch

        from .memory import Memory

        self.loop = asyncio.get_running_loop()
        self.memory = Memory(self.cfg.data_dir)
        with suppress(ImportError):
            from .audio.speaker import Profile

            self.profile = Profile(self.cfg.data_dir)
        self.opener = front.here().Opener()
        self.opener.preload()
        self.killswitch = KillSwitch()
        self.monitor = UserInputMonitor(self.killswitch, on_user_input=self._on_user_input, on_kill=self._on_kill)
        self.monitor.start()
        if sys.platform.startswith("linux") and self.live:
            from .act.x11 import wayland

            self.blind = wayland()
        if self.blind:
            self.emit("error", message=BLIND)
        elif self.monitor.error and self.live:
            # Without the hooks Esc twice would not stop it: plan only.
            self.live = False
            self.emit("error", message=f"{self.monitor.error}. Orbit will only show what it would do.")
        commands: asyncio.Queue[dict | None] = asyncio.Queue()
        threading.Thread(
            target=self._read_commands, args=(take_stdin(), commands), name="commands", daemon=True
        ).start()
        warm = asyncio.create_task(self._warm())
        try:
            while (cmd := await commands.get()) is not None:
                try:
                    if await self.handle(cmd) is False:
                        break
                except Exception as exc:
                    self.emit("error", message=str(exc) or type(exc).__name__)
        finally:
            self.hands_wanted = False
            self._hush.set()
            self.killswitch.trigger("Orbit closed")
            for task in (warm, self.hands, self.job, self._signing_in, self._fetching):
                await self._cancel(task)
            await self.mic.close()
            self.monitor.stop()
            if self.claude is not None:
                await self.claude.close()
            await aclose_all()
        return 0

    def _read_commands(self, pipe, commands: asyncio.Queue) -> None:
        for line in pipe:
            try:
                cmd = json.loads(line)
            except ValueError:
                continue
            if isinstance(cmd, dict):
                self.loop.call_soon_threadsafe(commands.put_nowait, cmd)
        self.loop.call_soon_threadsafe(commands.put_nowait, None)

    async def _warm(self) -> None:
        from .audio import SpeechVAD, local_speech, make_stt
        from .audio.stt import missing_key

        spec = self.cfg.stt
        self.emit("loading", stt=spec)
        fetch = local_speech.is_local(spec) and local_speech.runtime_available() and not local_speech.installed(spec)
        if fetch:
            # Typing works while the speech files come in.
            await asyncio.gather(self._start_agent(), self._start_tts())
            spare = "whisper:small"
            if spec != spare and local_speech.is_local(spec) and local_speech.installed(spare):
                # Slower, but it can listen until the better one is here.
                self.stt = make_stt(spare, self.cfg)
            self._ready()
            await self._fetch_speech(spec)
        try:
            if local_speech.is_local(spec) and (why := local_speech.problem(spec)):
                raise RuntimeError(why)
            stt = make_stt(spec, self.cfg)
            if missing_key(stt):
                raise RuntimeError(f"no key for speech-to-text {stt.name}; pick the on-device model in Settings")
            if isinstance(stt, local_speech.LocalTranscription):
                await stt.warm()
                with suppress(ImportError):
                    await asyncio.to_thread(SpeechVAD().feed, bytes(2048))
            self.stt = stt
        except Exception as exc:
            self.emit("error", message=f"Voice is off: {exc}")
        try:
            await self._load_voices(fetch=bool(self.profile))
        except Exception as exc:
            self.emit("log", text=f"voice profile: {exc}")
        if not fetch:
            await asyncio.gather(self._start_agent(), self._start_tts())
        self._ready()

    async def _load_voices(self, *, fetch: bool) -> None:
        """Get ready to tell voices apart; `fetch`: download what that needs."""
        from .audio import speaker

        if self.voices is None and find_spec("onnx_asr") is not None:
            if fetch and not speaker.installed():
                await asyncio.to_thread(speaker.install)
            if speaker.installed():
                self.voices = await asyncio.to_thread(speaker.Voices)

    async def _fetch_speech(self, spec: str) -> None:
        """Download the speech model the setup did not bring: it was offline, or
        the user changed to a language that needs the other one."""
        from .audio import local_speech

        shown = -1

        def progress(part: float) -> None:
            nonlocal shown
            if (now := int(part * 100)) != shown:
                shown = now
                self.loop.call_soon_threadsafe(lambda: self.emit("loading", text=f"Downloading speech: {now}%"))

        for wait in (2, 10, 0):
            try:
                await asyncio.to_thread(local_speech.install, spec, progress)
                return
            except local_speech.LocalSpeechError as exc:
                self.emit("log", text=f"speech download: {exc}")
                await asyncio.sleep(wait)

    def _ready(self) -> None:
        from .audio.stt import voice_stays_local

        self.emit(
            "ready",
            voice=self.stt is not None,
            local=voice_stays_local(self.cfg),
            live=self.live,
            knows_you=bool(self.profile),
            can_know_you=voice_stays_local(self.cfg) and self.profile is not None and find_spec("onnx_asr") is not None,
            voices=self._voices(),
            setup=self.setup,
            provider=self.cfg.provider,
            model=self.cfg.provider if self.has_model() else "",
        )

    @staticmethod
    def _plan_program(vendor: str):
        """The module that signs in to a plan, or None for a service with a key."""
        from . import claude_code, codex_agent, gemini_cli

        return {
            claude_code.VENDOR: claude_code,
            codex_agent.VENDOR: codex_agent,
            "gemini-cli": gemini_cli,
        }.get(vendor)

    def _voices(self) -> list[str]:
        from .audio.tts import VOICES

        return list(VOICES) if self.tts is not None else []

    async def _start_tts(self) -> None:
        from .audio import tts

        try:
            if sys.platform != "win32" and find_spec("kokoro_onnx") and not tts.installed():
                # The Windows setup brings it; here it comes in meanwhile, about 340 MB.
                self._fetching = asyncio.create_task(self._fetch_voice())
            if tts.installed():
                self.tts = await asyncio.to_thread(tts.NaturalVoice)
        except Exception as exc:
            self.emit("error", message=f"The natural voice did not start, so the computer's own voice is used: {exc}")

    async def _fetch_voice(self) -> None:
        from .audio import tts

        try:
            await asyncio.to_thread(tts.install)
            self.tts = await asyncio.to_thread(tts.NaturalVoice)
        except Exception as exc:
            self.emit("log", text=f"natural voice: {exc}")
        else:
            self.emit("voices", voices=self._voices())

    async def _account(self, vendor: str) -> None:
        program = self._plan_program(vendor)
        if program is None:
            return
        exe = program.find_program()
        plan = await asyncio.to_thread(program.plan, exe) if exe else None
        self.emit("account", vendor=vendor, installed=exe is not None, plan=plan or "")

    async def _sign_in(self, vendor: str) -> None:
        """The plan's own sign-in; installs its program first when it is missing."""
        program = self._plan_program(vendor)
        if program is None:
            return
        ok, why = False, ""
        try:
            if program.find_program() is None:
                await _install_program(vendor)
            if exe := program.find_program():
                ok = await program.sign_in(exe)
            else:
                why = "It was not installed, so there is nothing to sign in with yet."
        except OSError as exc:
            why = f"The sign-in did not start: {exc}"
        self.emit("signed_in", vendor=vendor, ok=ok, message=why or ("" if ok else "The sign-in was not finished."))

    async def _sign_out(self, vendor: str) -> None:
        """The plan's own sign-out. What still runs on that plan ends first:
        it could otherwise go on, or write its sign-in back."""
        program = self._plan_program(vendor)
        if program is None:
            return
        if self.cfg.provider.split(":")[0] == vendor:
            await self.stop("Signed out")
            agent, self.claude = self.claude, None
            if agent is not None:
                await agent.close()
        exe = program.find_program()
        ok = exe is None or await asyncio.to_thread(program.sign_out, exe)
        self.emit("signed_out", vendor=vendor, ok=ok, message="" if ok else "Signing out did not work. Try again.")

    async def _speak(self, cmd: dict) -> None:
        self._hush.set()  # one voice at a time
        self._hush = hush = threading.Event()
        ok = self.tts is not None
        text = str(cmd.get("text") or "")
        if ok:
            from .audio.echo import Echo

            self._echo = self._echo or Echo()
            self._echo.begin()
            self._reading, self._voice_name = text, str(cmd.get("voice") or "")
            if self._speaking:
                await self._cancel(self.hands)
                if (self.hands_wanted or self._talked) and self._voice_is_local():
                    self.hands = asyncio.create_task(self._handsfree())
                else:
                    self.hands = asyncio.create_task(self._barge_monitor())
        try:
            if ok:
                aloud = self.memory.spoken(text) if self.memory is not None else text
                await asyncio.to_thread(self.tts.say, aloud, str(cmd.get("voice") or ""), hush, self._echo)
        except Exception as exc:
            ok = False
            self.emit("log", text=f"natural voice: {exc}")
        self.emit("spoken", id=cmd.get("id"), ok=ok)

    async def _start_system_voice(self, text: str) -> None:
        from .audio.echo import Echo, capture_system_output

        await self._stop_system_output()
        echo = self._echo = Echo()
        echo.begin()
        self._reading, self._voice_name = text, "Windows system voice"
        stop, ready = threading.Event(), threading.Event()
        errors: list[Exception] = []

        def capture() -> None:
            try:
                capture_system_output(stop, echo, ready)
            except Exception as exc:
                errors.append(exc)
            finally:
                ready.set()

        thread = threading.Thread(target=capture, name="voice-loopback", daemon=True)
        self._system_output_stop, self._system_output_thread = stop, thread
        thread.start()
        if not await asyncio.to_thread(ready.wait, 2.0) or errors:
            stop.set()
            await asyncio.to_thread(thread.join, 1.0)
            self._system_output_stop = self._system_output_thread = None
            why = str(errors[0]) if errors else "timed out opening the speaker"
            self.emit("error", message=f"Can't detect speech over the Windows voice: {why}")
            return
        self._system_output_watch = asyncio.create_task(self._watch_system_output(thread, stop, errors, echo))
        if (self.hands_wanted or self._talked) and self._voice_is_local():
            self.hands = asyncio.create_task(self._handsfree())
        else:
            self.hands = asyncio.create_task(self._barge_monitor())

    async def _watch_system_output(
        self, thread: threading.Thread, stop: threading.Event, errors: list[Exception], echo
    ) -> None:
        await asyncio.to_thread(thread.join)
        if stop.is_set() or not self._speaking or self._echo is not echo:
            return
        why = str(errors[0]) if errors else "speaker loopback stopped"
        self.emit("error", message=f"Can't detect speech over the Windows voice: {why}")
        await self._cancel(self.hands)
        await self.mic.close()

    async def _stop_system_output(self) -> None:
        stop, thread, watch = self._system_output_stop, self._system_output_thread, self._system_output_watch
        self._system_output_stop = self._system_output_thread = self._system_output_watch = None
        if stop is not None:
            stop.set()
        if thread is not None:
            await asyncio.to_thread(thread.join, 1.0)
            if thread.is_alive():
                self.emit("log", text="Windows speaker loopback did not stop within one second.")
        if watch is not None and not watch.done() and watch is not asyncio.current_task():
            await self._cancel(watch)

    async def _start_agent(self) -> None:
        from . import claude_code, codex_agent, key_agent
        from .config import split_spec

        vendor, model = split_spec(self.cfg.provider)
        if vendor not in _AGENTS:
            return
        effort = str(self.prefs.get("effort") or "low")
        mine = str(self.prefs.get("instructions") or "")
        agent = None
        try:
            if program := self._plan_program(vendor):
                exe = program.find_program()
                if exe is None:
                    self.setup = "install"
                    raise RuntimeError(program.INSTALL_HINT)
                if await asyncio.to_thread(program.plan, exe) is None:
                    self.setup = "sign_in"
                    raise RuntimeError(program.SIGN_IN_HINT)
                if program is claude_code:
                    agent = claude_code.ClaudeCode(exe, model, effort, mine, self.full)
                else:
                    agent = codex_agent.CodexAgent(exe, model, effort, claude_code.system_prompt(mine, self.full))
            else:
                key = self.cfg.api_key(vendor)
                if not key:
                    self.setup = "key"
                    raise RuntimeError(f"{key_agent.SERVICES[vendor][0]} needs your key. Paste it in Settings.")
                agent = key_agent.KeyAgent(vendor, model, key, effort, claude_code.system_prompt(mine, self.full))
            agent.memory = self.memory
            await agent.start()
            self.claude = agent
        except Exception as exc:
            if agent is not None:
                await agent.close()
            self.emit("error", message=f"{exc} Built-in commands still work.")

    def has_model(self) -> bool:
        if self.cfg.provider.split(":")[0] in _AGENTS:
            return self.claude is not None
        from .cli import _vendor_has_key

        # A scripted demo model does not look at the screen.
        return not self.cfg.provider.startswith("fake:") and _vendor_has_key(self.cfg, self.cfg.provider)

    @staticmethod
    async def _cancel(task: asyncio.Task | None) -> None:
        if task is not None and not task.done():
            task.cancel()
            await asyncio.gather(task, return_exceptions=True)

    # ------------------------------------------------------------- commands
    async def handle(self, cmd: dict) -> bool | None:
        kind = cmd.get("cmd")
        if kind == "quit":
            return False
        if kind == "stop":
            await self.stop("Stopped")
        elif kind == "finish":
            self.finish.set()
        elif kind == "tap":
            self.hold = False
        elif kind == "confirm":
            if self._confirm and self._confirm[0] == cmd.get("id") and not self._confirm[1].done():
                self._confirm[1].set_result(cmd.get("yes") is True)
        elif kind == "handsfree":
            await self._set_handsfree(cmd.get("on") is True)
        elif kind == "prefs":
            self.prefs = cmd
            self.full = self.live and cmd.get("full") is True
        elif kind == "enroll":
            await self._enroll(str(cmd.get("step") or ""), str(cmd.get("text") or ""), cmd.get("lenient") is True)
        elif kind == "account":
            await self._account(str(cmd.get("vendor") or ""))
        elif kind == "sign_in":
            if self._signing_in is None or self._signing_in.done():
                self._signing_in = asyncio.create_task(self._sign_in(str(cmd.get("vendor") or "")))
        elif kind == "sign_out":
            await self._cancel(self._signing_in)
            await self._sign_out(str(cmd.get("vendor") or ""))
        elif kind == "speak":
            self._speech = asyncio.create_task(self._speak(cmd))
        elif kind == "hush":
            self._hush.set()
        elif kind == "speaking":
            self._speaking = cmd.get("on") is True
            if self._speaking:
                await self._cancel(self.hands)
                await self.mic.close()
                if cmd.get("source") == "sapi":
                    await self._start_system_voice(str(cmd.get("text") or ""))
                else:
                    await self._stop_system_output()
            elif self._barged:
                await self._stop_system_output()
            elif not self.busy():
                await self._stop_system_output()
                self._hear(follow=self.awake_until > 0 and not self.resting)
            elif self.desk is not None:
                await self._stop_system_output()
                self._overhear()
        elif kind == "text" and self.desk is not None and (more := str(cmd.get("text") or "").strip()):
            self._tell(more)
        elif kind in ("listen", "text") and self.busy():
            self.emit("error", message="Still working on the last request. Press Esc twice to stop it.")
        elif kind == "listen":
            if self.stt is None:
                self.emit("error", message="Voice is not ready. You can type a request meanwhile.")
                self.emit("idle")
                return None
            await self._cancel(self.hands)
            await self.mic.close()
            self.finish = asyncio.Event()
            self.hold = cmd.get("hold") is True
            self._talked, self.resting = True, False
            self._start(self._listen_once())
        elif kind == "text" and (text := str(cmd.get("text") or "").strip()):
            await self._cancel(self.hands)
            self._talked = self.resting = False
            self._start(self.request(self._request_in(text)))
        return None

    def busy(self) -> bool:
        return self.job is not None and not self.job.done()

    def _start(self, work) -> None:
        self.job = asyncio.create_task(self._guard(work))

    async def stop(self, why: str) -> None:
        self._hush.set()
        if self.busy():
            self.killswitch.trigger(why)
            await self._cancel(self.job)

    async def _guard(self, work) -> None:
        """One request: report how it ended, then go back to idle."""
        self._requested = False
        try:
            await work
        except asyncio.CancelledError:
            self.emit("result", status="stopped", text=self.killswitch.reason or "Stopped")
        except Exception as exc:
            self.emit("result", status="error", text=str(exc) or type(exc).__name__)
        finally:
            self.emit("idle")
            self._hear(follow=self._requested and not self.resting)

    def _hear(self, *, follow: bool) -> None:
        """Open the hands-free microphone. `follow`: the conversation goes on,
        so the next request needs no wake word. After a press of the talk key
        it opens for that long even when listening all the time is off."""
        if self._enrolling:
            return
        wanted = self.hands_wanted or (follow and self._talked and self._voice_is_local())
        # The listener that heard the reply goes on by itself: it still knows
        # Orbit's voice, and the last of that voice is in the room yet.
        keep = wanted and not self._speaking and self._over is not None and self._over is not asyncio.current_task()
        if self.hands is not None and self.hands is not asyncio.current_task() and not keep:
            self.hands.cancel()
        if not self.hands_wanted and not (follow and self._talked and self._voice_is_local()):
            return
        self.awake_until = time.monotonic() + FOLLOW_S if follow else 0.0
        if self._speaking:
            return  # opens when the reply has been read out
        if not keep:
            self.hands = asyncio.create_task(self._handsfree())
        if follow and self.wake != ANYTHING:
            self.emit("wake", follow=True)

    def _overhear(self) -> None:
        """Keep listening while Claude works: "stop" ends it, and a sentence
        with the wake word changes the request. Without the word it would be
        the video Orbit has just started, as often as the user."""
        if not (self.hands_wanted or self._talked) or not self._voice_is_local():
            return
        self.awake_until = 0.0
        if self._over is not None and not self._speaking:
            return  # it goes on
        if self.hands is not None:
            self.hands.cancel()
        self.hands = asyncio.create_task(self._handsfree())

    def _rest(self) -> None:
        self.resting, self.awake_until = True, 0.0
        self.emit("rest", paused=bool(self.paused))

    async def _pause(self) -> None:
        """Put the running request aside for "continue"."""
        self.paused, self.resting = self._doing, True
        await self.stop("Paused")
        self._rest()

    def _cut_in(self) -> None:
        """Stop reading aloud: the user has something to say."""
        self._speaking = False
        self._hush.set()

    def _own_words(self, text: str) -> bool:
        """What is left of Orbit's own voice, not the user."""

        def words(s: str) -> str:
            found = re.findall(r"[^\W_]+", s.lower())
            return f" {' '.join(found)} "

        said, reading = words(text), words(self._reading)
        if said in reading:
            return True
        # An echo is heard with mistakes: most of its words still match, in order.
        heard = said.split()
        if len(heard) > 2 and distance(heard, reading.split()) <= 0.4:
            return True
        # English in a Hindi voice is often written down in Hindi letters.
        a, b = sounds(text), sounds(self._reading)
        other = bool(hindi.DEVANAGARI.search(text)) != bool(hindi.DEVANAGARI.search(self._reading))
        return other and len(a) >= 8 and distance(a, b) <= 0.25

    def _only_me(self) -> bool:
        return bool(self.profile) and self.prefs.get("only_me") is not False

    async def _who(self, pcm: bytes, rate: int) -> str | None:
        """Whose voice this is (audio/speaker.py), or None when that cannot be told."""
        from .audio import speaker

        if self.voices is None or rate != speaker.RATE:
            return None
        user, name = self.profile.mean if self.profile else None, self._voice_name

        def look() -> str | None:
            if name not in self._own_print and self._echo is not None:
                own = self._echo.voice(8)
                own = own[abs(own) > 0.003]
                if len(own) > 1.5 * speaker.RATE:
                    self._own_print[name] = self.voices.print_of(own)
            speech = speaker.speech_only(pcm)
            return speaker.judge(
                self.voices.print_of(speech), len(speech) / speaker.RATE, user, self._own_print.get(name)
            )

        who = await asyncio.to_thread(look)
        return None if who == speaker.OTHER and not self._only_me() else who

    def _patience(self, text: str) -> int:
        """How long a silence after these words ends the sentence, in ms."""
        request = self._request_in(text)
        said = re.sub(r"[,.!?…।]+", "", request).strip()
        if _UNFINISHED.search(said):
            return WAIT_MS + 600 if len(said.split()) > 5 else WAIT_MS
        if quick_plan(request) or any(rx.fullmatch(said) for rx in (_STOP, _REST, _PAUSE, _GO_ON, _BYE)):
            return DONE_MS
        if hindi.asks(request) or _ASKS_NOW.fullmatch(said):
            return DONE_MS
        if hindi.DEVANAGARI.search(said[-1:]) and not _HINDI_END.search(said):
            return WAIT_MS
        n = len(said.split())
        return max([PAUSE_MS if n > 1 else WAIT_MS, *(ms for words, ms in LONGER_MS if n >= words)])

    def _means_something(self, text: str) -> bool:
        """Whether a single word said over a reply is an answer or a command."""
        request, woke = strip_wake(text, "" if self.wake == ANYTHING else self.wake)
        said = re.sub(r"[,.!?…।]+", "", request).strip()
        short = (_STOP, _REST, _PAUSE, _BYE, _SHORT)
        return woke or any(rx.fullmatch(said) for rx in short) or quick_plan(request) is not None

    @staticmethod
    def _voiced(vad) -> bool | None:
        """For EarlyTranscriber: None lets it go by loudness."""
        from .audio.speech_vad import SpeechVAD

        return vad.voiced if isinstance(vad, SpeechVAD) else None

    def _ears(self, rate: int):
        """What tells speech from the room: by its sound where the on-device
        model's runtime is there to do it, else by its loudness."""
        from . import audio
        from .audio.local_speech import LocalTranscription

        by_sound = rate == 16000 and isinstance(self.stt, LocalTranscription)
        ears = (audio.SpeechVAD if by_sound else audio.EnergyVAD)(rate=rate)
        ears.max_utterance_s = MAX_LISTEN_S
        return ears

    def _tell(self, text: str) -> None:
        """The user changed or added to the running request."""
        self.desk.added.append(text)
        self._said.append(text)
        self._doing += f" Then I added: {text}"
        self.emit("heard", text=text)

    def _voice_is_local(self) -> bool:
        from .audio.stt import voice_stays_local

        return self.stt is not None and voice_stays_local(self.cfg)

    # ---------------------------------------------------------------- voice
    async def _listen_once(self) -> None:
        pcm, rate = await self._capture()
        if not pcm:
            self.emit("result", status="silence", text="I did not hear anything. Check the microphone and try again.")
            return
        self.emit("processing")
        text = await self._transcribe(pcm, rate, self._early)
        if not text:
            self.emit("result", status="silence", text="I could not make out any words.")
            return
        self.emit("heard", text=text)
        await self.request(self._request_in(text))

    def _request_in(self, text: str) -> str:
        """`text` without a wake word in front: it is not needed here."""
        wake = "" if self.wake == ANYTHING else self.wake
        return strip_wake(text, wake)[0] or text

    def _level(self, pcm: bytes, voiced: bool = True) -> None:
        """How loud the speaker is, 0 to 1, for the orb. Not the room: it would flicker with every noise."""
        from .audio import rms_dbfs

        now = time.monotonic()
        if now - self._level_at < 0.08 or not pcm:
            return
        self._level_at = now
        self.emit("level", v=round(min(1.0, 10 ** (rms_dbfs(pcm) / 20) * 8), 2) if voiced else 0)

    async def _transcribe(self, pcm: bytes, rate: int, ready: str | None = None) -> str:
        """`ready`: the transcript, when it was made early (audio/early.py)."""
        from .audio.utterance import clean_transcript

        text = clean_transcript(ready or await self.stt.transcribe(pcm, rate))
        if self.memory is not None:
            text = self.memory.understood(text)
        return "" if stuck(text) else text

    async def _capture(self, show: bool = True) -> tuple[bytes, int]:
        """One utterance: until the key is let go (`self.hold`), else until a pause."""
        from .audio import mic_chunks
        from .audio.early import EarlyTranscriber

        vad, heard, buf, rate = None, False, bytearray(), 16000
        early = self._early = None
        start = time.monotonic()
        async with aclosing(mic_chunks()) as chunks:
            async for pcm, rate in chunks:
                if vad is None:
                    vad = self._ears(rate)
                    if self.stt is not None and self._voice_is_local():
                        early = EarlyTranscriber(self.stt, rate)
                    if show:
                        self.emit("listening")
                buf += pcm
                self._level(pcm)
                kinds = {ev.kind for ev in vad.feed(pcm, emit_speech=False)}
                heard = heard or "start" in kinds
                if early is not None:
                    early.feed(pcm, buf, self._voiced(vad))
                    if so_far := early.peek():
                        vad.hangover_ms = self._patience(so_far)
                waited = time.monotonic() - start
                if self.finish.is_set() or waited > MAX_LISTEN_S or (not self.hold and "end" in kinds):
                    break
                if not self.hold and not heard and waited > NO_SPEECH_S:
                    break
        if early is not None and heard:
            self._early = await early.take()
        elif early is not None:
            early.cancel()
        return (bytes(buf) if heard else b""), rate

    # -------------------------------------------------------- whose voice it is
    async def _enroll(self, step: str, text: str, lenient: bool) -> None:
        """Learn the user's voice: `begin`, then a `sample` for each sentence they
        read, then `finish`. `cancel` leaves everything as it was; `forget`
        deletes the profile."""
        if self.profile is None:
            self.emit("enroll", step=step, ok=False, text="On-device speech is not installed.")
            return
        ok, say = True, ""
        if step == "begin":
            await self.stop("Learning your voice")
            self._enrolling = True
            await self._cancel(self.hands)
            await self.mic.close()
            self.profile.begin()
            try:
                await self._load_voices(fetch=True)
            except Exception as exc:
                ok, say = False, f"The part that knows voices could not be downloaded: {exc}"
            if self.voices is None and ok:
                ok, say = False, "On-device speech is not installed."
        elif step == "sample":
            await self._cancel(self.job)
            self.job = asyncio.create_task(self._sample(text, lenient))
            return
        elif step == "finish":
            self.profile.finish()
        elif step == "forget":
            self.profile.forget()
        if step in ("finish", "cancel", "forget") or not ok:
            if self._enrolling:
                await self._cancel(self.job)
                await self.mic.close()
            self._enrolling = False
            if not self.busy():
                self._hear(follow=False)
        self.emit("enroll", step=step, ok=ok, text=say, knows_you=bool(self.profile))

    async def _sample(self, text: str, lenient: bool) -> None:
        """One sentence read aloud. Says what was wrong with it, if anything."""
        from .audio import speaker

        try:
            self.finish, self.hold = asyncio.Event(), False
            pcm, rate = await self._capture(show=False)
            speech = speaker.speech_only(pcm)
            say = ""
            if not pcm or len(speech) < speaker.LEAST_S * rate:
                say = "I heard nothing. Is the right microphone on? Try again."
            elif len(speech) < speaker.SAMPLE_S * rate:
                say = "That was very short. Please read the whole sentence."
            elif float((abs(speech) > 0.985).mean()) > 0.01:
                say = "That was too loud. Move back a little and read it again."
            elif not lenient and self.stt is not None and self._voice_is_local():
                heard = await self._transcribe(pcm, rate, self._early)
                if distance(sounds(text), sounds(heard)) > 0.6:
                    say = "I heard something else. Please read the sentence once more."
            if not say:
                number = await asyncio.to_thread(self.voices.print_of, speech)
                if not self.profile.add(number):
                    say = "That sounded like another voice. Please read it again, with nobody else talking."
        except Exception as exc:
            say = f"The microphone did not work: {exc}"
        self.emit("enroll", step="sample", ok=not say, text=say)

    async def _set_handsfree(self, on: bool) -> None:
        if on and not self._voice_is_local():
            on = False
            self.emit("error", message="Hands-free needs the on-device speech model, so the room is never sent out.")
        self.hands_wanted, self._talked = on, False
        await self._cancel(self.hands)
        if not self.busy():
            self._hear(follow=False)
        self.emit("handsfree", on=on)

    def _barge_in(self) -> None:
        """The user talks over the reply: stop it and hear them out, as on a call."""
        self._barged = True
        self._cut_in()
        self.emit("wake", follow=True)

    def _halts(self, text: str, who: str | None) -> bool:
        """ "Stop", said by anyone but Orbit. It may have Orbit's own words around it."""
        sure = _HALT_WORD.search(text)
        if who != "user" and (_HALT_WORD.search(self._reading) if sure else who == "orbit"):
            return False  # Orbit said it itself
        wake = "" if self.wake == ANYTHING else self.wake
        return halts(text, wake) or bool(self._speaking and len(text.split()) <= 4 and _HALT_WORD.search(text))

    async def _is_user(self, pcm: bytes, rate: int) -> bool:
        """Whether a voice may take over; use the profile when one is available."""
        if not self._only_me() or self.voices is None:
            return True
        from .audio import speaker

        n = min(len(pcm), 2 * rate)
        return n >= 2 * speaker.LEAST_S * rate and await self._who(pcm[-n:], rate) == "user"

    async def _barge_monitor(self) -> None:
        """Stop speech on a locally detected voice without sending mic audio to STT."""
        echo = self._echo
        if echo is None:
            return
        vad = None
        perhaps = False
        try:
            async with aclosing(self.mic.chunks()) as chunks:
                async for pcm, rate in chunks:
                    vad = vad or self._ears(rate)
                    vad.margin_db = vad.over_db = 9.0
                    pcm, masked = echo.heard(pcm)
                    events = vad.feed(pcm, emit_speech=False, masked=masked)
                    if not self._speaking and not vad.voiced and echo.silent():
                        return
                    perhaps = perhaps or any(ev.kind == "start" for ev in events)
                    if not echo.has_output or not perhaps or not vad.voiced:
                        continue
                    echo.duck = True
                    if not echo.only_me(rate // 2):
                        if await self._is_user(vad.utterance(), rate):
                            self._barge_in()
                            return
                    elif any(ev.kind == "end" for ev in events):
                        echo.duck, perhaps = False, False
        except Exception as exc:
            self.emit("error", message=f"Voice interruption monitor stopped: {exc}")
        finally:
            echo.duck = False
            self._barged = False

    async def _handsfree(self) -> None:
        """Hear the room; a sentence that starts with the wake word is a request.
        The word alone makes the next sentence one, and so does a request that
        just ended (`awake_until`). While a reply is read out, its sound is taken
        out again, and whoever talks over it is heard without the word."""
        from .audio.early import EarlyTranscriber
        from .audio.vad import VADEvent

        vad, talking, n = None, False, 0
        early = None  # transcribes in the pause that ends a sentence, so that pause costs nothing
        echo = self._echo if self._speaking else None  # until the reading has ended and the room is quiet
        began = float("-inf")  # when this sentence did
        perhaps = False  # speech was found, and it is not yet clear whose
        over_ms = 0  # speech heard while the reply was held back
        learning: asyncio.Task | None = None
        cut_at = float("-inf")
        if echo:
            echo.listen()
            self._over = asyncio.current_task()
        try:
            async with aclosing(self.mic.chunks()) as chunks:
                async for pcm, rate in chunks:
                    if echo and not self._speaking and not talking and echo.silent():
                        echo, vad, cut_at = None, None, time.monotonic()
                        self._over = None
                    vad = vad or self._ears(rate)
                    masked, n = False, n + 1
                    if echo:
                        # What is left of the voice counts as noise and raises the bar.
                        vad.margin_db = vad.over_db = 9.0
                        pcm, masked = echo.heard(pcm)
                        # Beside the listening: waiting for it would put the listener behind.
                        if n % (16 if echo.found else 6) == 0 and not talking and (learning is None or learning.done()):
                            learning = asyncio.create_task(asyncio.to_thread(echo.learn))
                    if not echo and self.awake_until and not talking and time.monotonic() > self.awake_until:
                        self.awake_until = 0.0
                        self.emit("idle")
                        if not self.hands_wanted:
                            return
                    events = vad.feed(pcm, emit_speech=False, masked=masked and not talking)
                    if echo and not talking and echo.has_output:
                        # Something like speech is in the room. While it is only
                        # Orbit itself, it goes on reading without a break.
                        perhaps = perhaps or any(ev.kind == "start" for ev in events)
                        ended = [ev for ev in events if ev.kind == "end"]
                        events = []
                        if perhaps and vad.voiced and echo.has_output and not echo.only_me(rate // 2):
                            if await self._is_user(vad.utterance(), rate):
                                self._barge_in()
                            vad.begin_here()
                            perhaps, events = False, [VADEvent("start"), *ended]
                        elif ended:
                            perhaps = False
                    if not echo:
                        self._level(pcm, getattr(vad, "voiced", False))
                    if early is not None:
                        done = next((ev.pcm for ev in events if ev.kind == "end"), None)
                        early.feed(pcm, vad.utterance if done is None else done, self._voiced(vad))
                        if so_far := early.peek():
                            vad.hangover_ms = self._patience(so_far)
                    if echo and talking and not self._barged:
                        vad.hangover_ms = HELD_MS
                    if echo and talking and not self._barged and vad.voiced:
                        over_ms += len(pcm) * 500 // rate
                        if (
                            over_ms >= OVER_MS
                            and echo.has_output
                            and not echo.only_me(rate // 2)
                            and await self._is_user(vad.utterance(), rate)
                        ):
                            self._barge_in()
                    for ev in events:
                        talking = ev.kind != "end"
                        if ev.kind == "start":
                            vad.hangover_ms, over_ms, began = PAUSE_MS, 0, time.monotonic()
                            early = EarlyTranscriber(
                                self.stt, rate, pause_ms=150 if echo else 200, noise_db=vad.noise_db
                            )
                        if echo:
                            echo.duck = not self._barged  # silent at once, until it is clear who talks
                        if talking:
                            continue
                        ready = await early.take() if early is not None else None
                        early = None
                        text = await self._transcribe(ev.pcm, rate, ready)
                        over = bool(echo)
                        spoken = text.strip(" .,!?…।").lower() not in ("", *_NOISE)
                        who = await self._who(ev.pcm, rate) if spoken else None
                        halt = (echo or self.busy()) and self._halts(text, who)
                        if echo:
                            nothing = not spoken or (who != "user" and self._own_words(text))
                            if who is None and self._only_me() and self.voices is not None:
                                who = "other"  # too little to know them by
                            n = len(ev.pcm) // 2
                            mine = who in ("orbit", "other")
                            mine = mine or who is None and (echo.same(n) or not echo.someone_else(n))
                            if not self._barged and not halt and (nothing or mine):
                                echo.duck = False  # go on reading
                                continue
                            if not self._barged:
                                self._barge_in()
                            echo.duck, echo, self._barged, self._over = False, None, False, None
                            vad, cut_at = None, time.monotonic()
                            if not self.busy():
                                self.awake_until = time.monotonic() + FOLLOW_S
                            if halt and not self.busy():
                                continue  # silent now, and what next?
                            if not halt and who in ("orbit", "other"):
                                continue
                            if not halt and (nothing or len(text.split()) < 2 and not self._means_something(text)):
                                continue  # it was the user, but what? Orbit is listening now
                        elif who == "orbit" or who != "user" and began - cut_at < 3 and self._own_words(text):
                            continue  # the last of it
                        elif who == "other" and not halt:
                            if strip_wake(text, "" if self.wake == ANYTHING else self.wake)[1]:
                                self.emit("not_you")
                            continue
                        wake = "" if self.wake == ANYTHING and self.resting else self.wake
                        if over:
                            request, woke = self._request_in(text), True
                            if strip_wake(text, "" if wake == ANYTHING else wake) == ("", True):
                                request = ""
                        elif wake == ANYTHING:
                            # One word is as often a cough or the TV as a request.
                            request = self._request_in(text)
                            woke = len(text.split()) > 1 or quick_plan(request) is not None
                        else:
                            request, woke = strip_wake(text, wake)
                            heard = request.strip(" .,!?…।").lower()
                            woke = woke or bool(self.awake_until and heard and heard not in _NOISE)
                            woke = woke or (self.busy() and (who == "user" or bool(_CHANGE.match(request))))
                        said = re.sub(r"[,.!?…।]+", "", request).strip()
                        rest = _REST.fullmatch(said)
                        if self.busy():
                            if halt and not rest or _STOP.fullmatch(said):
                                self._stopping = asyncio.create_task(self.stop("You said stop"))
                                return
                            if rest or _PAUSE.fullmatch(said):
                                self._stopping = asyncio.create_task(self._pause())
                                return
                            if woke and said and self.desk is not None and not _BYE.fullmatch(said):
                                self._tell(request)
                            continue
                        if rest and woke:
                            self._rest()
                            if not self.hands_wanted:
                                return
                            continue
                        if woke:
                            self.resting = False
                        if woke and (_BYE.fullmatch(said) or _STOP.fullmatch(said)):
                            if self.awake_until:
                                self.awake_until = 0.0
                                self.emit("idle")
                            if not self.hands_wanted:
                                return
                            continue
                        if woke and not request:
                            self.awake_until = time.monotonic() + WAKE_WAIT_S
                            self.emit("wake", follow=False)
                            continue
                        if woke and request:
                            self.emit("heard", text=request)
                            self._start(self.request(request))
                            return
        except Exception as exc:
            self.hands_wanted = False
            self.emit("handsfree", on=False)
            self.emit("error", message=f"Hands-free stopped: {exc}")
        finally:
            self._barged = False
            if self._over is asyncio.current_task():
                self._over = None
            if echo:
                echo.duck = False
            if early is not None:
                early.cancel()

    # ------------------------------------------------------------ user input
    def _on_user_input(self, kind: str, keycode: int | None = None, at: float | None = None) -> None:
        """On the monitor's thread: the user's own mouse and keys pause the agent."""
        now = time.monotonic() if at is None else at
        if self._confirm is not None or now - self._confirmed_at < AFTER_CONFIRM_S:
            return  # reaching for Allow or Deny; _ask checks the window in front
        if kind == "mouse_move":
            if self._quick:
                return  # people talk with a hand on the mouse; a click or key still stops it
            self._moves.append(now)
            if len(self._moves) < MOVE_EVENTS or now - self._moves[0] > MOVE_WINDOW_S:
                return
        if kind != "mouse_move":
            self._moved_only = False
        brain = self.brain
        if brain is not None:
            self.loop.call_soon_threadsafe(brain.interrupt, f"user {kind}", keycode, now)

    def _on_kill(self) -> None:
        self.loop.call_soon_threadsafe(lambda: asyncio.ensure_future(self.stop("Esc pressed twice")))

    async def _ask(self, cmd: Command, verdict) -> bool:
        return await self.ask_user(describe_command(cmd), verdict.reason)

    async def ask_user(self, action: str, reason: str) -> bool:
        """Show Allow / Deny in the app. No answer is a no. With full access
        the answer is yes; what the gate refuses outright never gets here."""
        if self.full:
            self.emit("log", text=f"Full access, not asked: {action}")
            return True
        w = front.here()
        window = w.foreground()
        self._confirm_n += 1
        n, answer = self._confirm_n, self.loop.create_future()
        self._confirm = (n, answer)
        self.emit(
            "confirm",
            id=n,
            action=action,
            reason=reason,
            window=w.window_title(window) if window else "",
        )
        try:
            async with asyncio.timeout(CONFIRM_S):
                ok = await answer
        except TimeoutError:
            ok = False
        finally:
            self._confirmed_at = time.monotonic()
            self._confirm = None
            self.emit("confirm_closed", id=n)
        # Keys go to the window in front: it must be the one shown in the prompt.
        if ok and window and w.foreground() != window and not await asyncio.to_thread(w.activate, window):
            self.emit("log", text="Not sent: another window came to the front.")
            return False
        return ok

    # --------------------------------------------------------------- request
    async def request(self, text: str) -> None:
        self._requested = True
        self._said.append(text)
        said = re.sub(r"[,.!?…।]+", "", text).strip()
        if _REST.fullmatch(said):
            self._rest()
            return
        if self.paused and _GO_ON.fullmatch(said):
            text = (
                f"Carry on with the request I paused: “{self.paused}” Some of it may be done already, "
                "so look at the screen first and do only the rest."
            )
        self._doing, self.paused = text, ""
        if _VOICE.fullmatch(text.strip(" .!?")):
            self.emit("change_voice")
            return
        if _QUIT.fullmatch(text.strip(" .!?")):
            self.emit("quit_app")
            return
        if self.claude is not None and (m := _FORGET.fullmatch(text.strip(" .!?"))):
            self.claude.forget(everything=not m[0].lower().startswith(("start", "let's start")))
            self.emit("result", status="done", text="Okay, fresh start.")
            return
        if answer := await asyncio.to_thread(instant_answer, text):
            self.emit("result", status="done", text=answer)
            if self.claude is not None:
                self.claude.remember(text, answer)
            return
        app = app_in_front()
        app = app.replace("\u200b", "") or None  # Edge puts a zero-width space in its name
        has_model = self.has_model()
        several = steps(text)
        if len(several) > 1 and all(quick_plan(s, has_model=has_model) for s in several):
            for i, step in enumerate(several):  # each is done before the next begins
                await asyncio.sleep(STEP_S if i else 0)
                self._interrupted = False
                await self.request(step)
                if self._interrupted:
                    return
            return
        plan = quick_plan(text, app=app, last_scroll=self.last_scroll, now=time.monotonic(), has_model=has_model)
        if plan is None and not has_model:
            self.emit(
                "result",
                status="needs_model",
                text=f"“{text}” needs an AI model. Choose one in Settings. "
                "Built-in commands such as “open Notepad” work without one.",
            )
            return
        if plan is not None and plan.kind == "stop":
            self.emit("result", status="done", text="Nothing is running.")
            return
        self.emit("working", text=text, planned=plan is None)
        if plan is not None and plan.kind == "window":
            done = window_op(plan.window) if self.live else f"Practice mode: would {plan.window} the window."
            self.emit("result", status="done", text=done, quiet=True)
            return
        try:
            await self._act(text, plan)
        except OpenFailed:
            if not has_model:
                raise
            await self._act(text, None)
        else:
            if plan is not None and self.claude is not None:
                # So "now do the same there" makes sense to Claude.
                self.claude.remember(text, "(a built-in command handled this)")

    async def _act(self, text: str, plan: Plan | None) -> None:
        from .act.backend import make_input_backend
        from .app_notes import AppNotes
        from .act.executor import Executor
        from .brain import Brain, BrainConfig
        from .capture.backends import make_backend
        from .capture.capturer import Capturer
        from .capture.displays import cursor_position, pick_display
        from .capture.gate import ChangeGate
        from .capture.ring import FrameRing
        from .cli import _vendor_has_key
        from .clock import SessionClock
        from .decide import get_decider
        from .providers import get_provider
        from .safety import KillSwitch, SafetyGate
        from .server.session import NoModel
        from .tasks import TaskStore
        from .telemetry import Telemetry

        cfg = self.cfg
        clock = SessionClock()
        # A triggered kill switch stays so: every request gets its own.
        self.killswitch = self.monitor.killswitch = killswitch = KillSwitch()
        executor = Executor(make_input_backend(self.live and not self.blind), clock, killswitch, live=self.live)
        executor.opener = self.opener

        def capture_lost() -> None:
            killswitch.trigger("Screen capture failed")
            self.loop.call_soon_threadsafe(executor.release_all)

        ring = FrameRing(cfg.ring_size)
        capturer = Capturer(
            Blank() if self.blind else make_backend("auto", cfg.exclude_bundle_ids),
            pick_display(cfg.display),
            clock,
            ring,
            fps=cfg.fps,
            max_edge=cfg.max_edge,
            jpeg_quality=cfg.jpeg_quality,
            gate=ChangeGate(cfg.change_threshold, cfg.heartbeat_s),
            on_capture_lost=capture_lost,
        )
        decider = get_decider(cfg.decider if _vendor_has_key(cfg, cfg.decider) else "local", cfg)
        tele = Telemetry(Path(cfg.data_dir) / "runs", clock)
        tasks = TaskStore()
        brain = Brain(
            provider=get_provider(cfg.provider, cfg) if plan is None and self.claude is None else NoModel(),
            decider=decider,
            ring=ring,
            executor=executor,
            gate=SafetyGate(
                decider,
                threshold=cfg.risk_threshold,
                timeout_s=cfg.risk_timeout_s,
                mode=cfg.risk_check,
                confirm=self._ask,
                live=self.live,
                confirmations=cfg.confirmations,
                fast_path=cfg.risk_fast_path,
            ),
            clock=clock,
            telemetry=tele,
            tasks=tasks,
            killswitch=killswitch,
            printer=self._brain_line,
            cursor=cursor_position,
            config=BrainConfig(
                max_turns=cfg.turns_for("drive" if self.live else "dry-run"),
                max_seconds=cfg.max_seconds,
                max_tokens=cfg.max_tokens,
                frames_per_turn=cfg.frames_per_turn,
                app_response_timeout_s=cfg.app_response_timeout_s,
                coordinate_space=cfg.coordinate_space,
                language=cfg.stt_language,
                dry_run=not self.live,
                can_open=True,
            ),
        )
        brain.user_idle = self.monitor.idle_for
        executor.user_event_count = lambda: brain.takeovers
        self._moves.clear()
        self._quick = plan is not None
        capturer.start()
        self.brain = brain
        try:
            if plan is not None:
                await self._run_lines(text, plan, brain, ring, clock)
                return
            brain.note_task_id = tasks.add(text, activate=True).id
            if self.claude is not None:
                brain.task = text
                self.desk = desk = _Desk(self, brain, ring, clock)
                desk.grid = self.claude.grid
                desk.notes = AppNotes.in_data_dir(cfg.data_dir).for_app(app_in_front() or None)
                # This PC only (data_dir/runs), to see later why a request failed.
                tele.event("request", text=text)
                self._overhear()
                try:
                    with brain.acting():
                        async with asyncio.timeout(max(cfg.max_seconds, CLAUDE_MAX_S)):
                            said = await self.claude.run(text, desk, self._say)
                            while desk.added:  # said as it was finishing
                                more = "; ".join(desk.take())
                                tele.event("request", text=more)
                                said = await self.claude.run(more, desk, self._say)
                except TimeoutError:
                    raise RuntimeError(
                        f"Stopped after {CLAUDE_MAX_S / 60:.0f} minutes. Ask for a smaller step."
                    ) from None
                except Exception as exc:
                    tele.event("failed", error=str(exc) or type(exc).__name__)
                    raise
                tele.event("reply", text=said)
                shown = _unmarked(said)
                # A question is always asked aloud, whatever the model marked.
                self.emit("result", status="done", text=shown, quiet=shown != said.strip() and "?" not in shown)
                return
            result = await brain.run(text)
            said = " ".join(brain.said[-1:])
            self.emit(
                "result",
                status=result.status,
                text=(result.error if result.status == "error" else said or result.summary or result.error) or "",
            )
        finally:
            self.brain = self.desk = None
            executor.release_all()
            capturer.stop()
            tele.close()
            tasks.close()

    def _say(self, text: str) -> None:
        if text := _unmarked(text):
            self.emit("say", text=text)

    def _brain_line(self, msg: str) -> None:
        msg = msg.strip()
        if m := re.fullmatch(r'say: "(.*)"', msg, re.S):
            self.emit("say", text=m[1])
        else:
            self.emit("log", text=msg)

    async def _run_lines(self, text: str, plan: Plan, brain, ring, clock) -> None:
        """A built-in command, through the same gate as a model's lines."""
        from .act.mapping import Mapping
        from .capture.displays import cursor_position
        from .clock import ActionTiming

        frame = await ring.wait_first(timeout=5.0)
        if frame is None:
            raise RuntimeError("The screen could not be captured, so nothing was done.")
        lines = plan.lines
        if plan.intent is not None:
            pointer = Mapping.for_frame(frame).to_shot(*cursor_position())
            lines = instant.plan(plan.intent, frame.width, frame.height, pointer)
        brain.task = text
        with brain.acting():
            for i, line in enumerate(lines, 1):
                cmd = parse_line(line, width=frame.width, height=frame.height)
                if not isinstance(cmd, Command):
                    raise RuntimeError(f"cannot run {line!r}")
                # Saying "volume up" is five presses, not a model going in circles.
                brain._turn_actions, brain._prev_actions = [], []
                now = clock.now()
                await brain._dispatch(cmd, ActionTiming(1, i, cmd.raw, frame.t, now, now, now, now), frame)
                last = brain.timings[-1].extra if len(brain.timings) == i else {"skipped": "interrupted"}
                if error := last.get("error"):
                    raise (OpenFailed if cmd.verb == "open" else RuntimeError)(error)
                if last.get("skipped"):
                    self._interrupted = True
                    self.emit("result", status="stopped", text="Stopped: you used the mouse or keyboard.")
                    return
                if last.get("verdict") == "deny":
                    self.emit("result", status="denied", text="Not done: it was not allowed.")
                    return
                if cmd.verb == "scroll":
                    self.last_scroll = (time.monotonic(), cmd.args["dx"], cmd.args["dy"])
        self.emit(
            "result",
            status="done",
            text="Done" if self.live else "Practice mode: nothing was clicked or typed.",
            quiet=True,
        )


class _Desk:
    """One request's screen and hands, for Claude Code (claude_code.Desk)."""

    def __init__(self, engine: Engine, brain, ring, clock):
        self.engine, self.brain, self.ring, self.clock = engine, brain, ring, clock
        self.frame = None  # the one Claude last saw: its coordinates are in it
        self.n = 0
        self.notes = None  # (app, the user's notes for it)
        self.grid = False  # the model writes coordinates from 0 to 1000
        self.added: list[str] = []  # what the user said since, for Claude's next look

    def take(self) -> list[str]:
        added, self.added = self.added, []
        return added

    def _more(self) -> str:
        """Tacked on to every tool answer, so a change reaches Claude at once."""
        added = self.take()
        return f"\nThe user just added: “{'; '.join(added)}”. Follow that from here on." if added else ""

    async def look(self) -> tuple[str, bytes]:
        w = front.here()
        frame = await self.ring.wait_first(timeout=5.0)
        frame = self.ring.newest() or frame
        if frame is None:
            raise RuntimeError("The screen could not be captured.")
        self.frame = frame
        window = w.foreground()
        title = w.window_title(window) if window else ""
        others = [t[:80] for hwnd, t in w.windows() if hwnd != window and t not in _NOT_APPS][:12]
        if self.engine.blind:
            return BLIND + self._more(), frame.jpeg
        about = f"Screenshot {frame.width}x{frame.height}. Window in front: {title or 'none'}"
        if others:
            about += f"\nOther open windows: {'; '.join(others)}"
        if self.notes:
            about += f"\nThe user's own notes for {self.notes[0]}: {' | '.join(self.notes[1])}"
            self.notes = None  # once is enough
        return about + self._more(), frame.jpeg

    async def _user_is_done(self) -> bool:
        """Wait for a user who took the mouse or keyboard. True if they
        clicked or typed: the plan was made for a screen they changed."""
        brain, engine = self.brain, self.engine
        if not brain.interrupted.is_set():
            return False
        brain.executor.release_all()
        while engine.monitor.idle_for() < 1.5 and not engine.killswitch.stopped:
            await asyncio.sleep(0.1)
        brain.interrupted.clear()
        changed, engine._moved_only = not engine._moved_only, True
        return changed

    async def act(self, lines: list[str]) -> tuple[str, bytes]:
        from .clock import ActionTiming

        brain, frame = self.brain, self.frame
        if self.engine.blind and not all(line.strip().startswith(("open ", "wait ")) for line in lines):
            about, jpeg = await self.look()
            return f"Nothing ran: only open works here. {about}", jpeg
        if await self._user_is_done():
            about, jpeg = await self.look()
            return (
                "Nothing ran: the user used the mouse or keyboard. They have paused now and still want the request "
                f"done, so check this new screenshot and carry on.\n{about}"
            ), jpeg
        brain.new_turn()
        first = len(brain.confirmed)
        notes: list[str] = []
        for raw in lines:
            if self.added:
                notes.append("the user said something, so the lines after that did not run")
                break
            if self.grid:
                cmd = parse_line(raw, width=GRID + 1, height=GRID + 1)
                cmd = grid_to_frame(cmd, frame.width, frame.height) if isinstance(cmd, Command) else cmd
            else:
                cmd = parse_line(raw, width=frame.width, height=frame.height)
            if not isinstance(cmd, Command) or cmd.verb not in DESK_VERBS:
                notes.append(f"{raw[:80]!r} is not a command here; it and the lines after it did not run")
                break
            self.n += 1
            now = self.clock.now()
            timing = ActionTiming(self.n, 1, cmd.raw, frame.t, now, now, now, now)
            await brain._dispatch(cmd, timing, frame)
            if timing.extra.get("error") or timing.extra.get("skipped") or timing.extra.get("verdict") == "deny":
                notes.append("the lines after that did not run")
                break
        await brain._settle()
        notes += brain.feedback
        brain.feedback.clear()
        about, jpeg = await self.look()
        ran = "\n".join([*brain.confirmed[first:], *notes])
        if not self.engine.live:
            ran += "\nPractice mode: nothing is really clicked or typed, so the screen will not change. Say what you would do, then finish."
        brain._log("claude_act", ran=ran, window=about)
        return f"{ran}\n{about}", jpeg

    async def sketch(self, action: str, x: int, y: int, x2: int, y2: int, color: str = "") -> tuple[str, bytes]:
        """Remember a part of the screen, or draw what was remembered with the mouse."""
        from PIL import Image

        try:
            from . import sketch
        except ImportError:
            return "Not done: drawing a picture needs numpy, which comes with Orbit's voice parts", self.frame.jpeg
        if self.grid:
            w, h = self.frame.width, self.frame.height
            x, y, x2, y2 = grid_to_px(x, w), grid_to_px(y, h), grid_to_px(x2, w), grid_to_px(y2, h)
        x, x2, y, y2 = min(x, x2), max(x, x2), min(y, y2), max(y, y2)
        if action not in ("copy", "draw"):
            said = "Not done: action is copy or draw"
        elif x2 - x < 40 or y2 - y < 40 or x < 0 or y < 0 or x2 > self.frame.width or y2 > self.frame.height:
            said = "Not done: the box has to be on the screenshot and at least 40 pixels wide and high"
        elif action == "copy":
            frame = self.ring.newest() or self.frame  # a camera's picture has moved on
            self.engine.picture = Image.open(io.BytesIO(frame.jpeg)).crop((x, y, x2, y2))
            said = "Copied that part of the screen. Its colors, for a drawing in color: "
            said += ", ".join(await asyncio.to_thread(sketch.colors, self.engine.picture))
        elif self.engine.picture is None:
            said = "Not done: copy the picture first"
        elif color and color not in sketch.COLORS:
            said = f"Not done: color is one of {', '.join(sketch.COLORS)}"
        elif not self.engine.live:
            said = "Practice mode: nothing is drawn. Say what you would do, then finish."
        elif await self._user_is_done():
            said = "Nothing was drawn: the user used the mouse or keyboard. Check this new screenshot and carry on."
        else:
            said = await self._draw((x, y, x2, y2), color)
        about, jpeg = await self.look()
        return f"{said}\n{about}", jpeg

    async def _draw(self, box: tuple[int, int, int, int], color: str) -> str:
        from . import sketch
        from .act.events import OSEvent
        from .act.mapping import Mapping
        from .clock import ActionTiming

        brain, engine, frame = self.brain, self.engine, self.frame
        to = Mapping.for_frame(frame).to_global
        strokes = await asyncio.to_thread(sketch.plan, engine.picture, (*to(*box[:2]), *to(*box[2:])), color)
        if not strokes:
            return "Not done: no lines were found in that picture"
        # The safety gate decides on the first touch of the canvas; the rest is more of the same, in the same box.
        x, y = (round(v) for v in Mapping.for_frame(frame).to_shot(*strokes[0][0]))
        cmd = parse_line(f"drag {x} {y} {x} {y}", width=frame.width, height=frame.height)
        now = self.clock.now()
        timing = ActionTiming(self.n, 1, cmd.raw, frame.t, now, now, now, now)
        brain.new_turn()
        await brain._dispatch(cmd, timing, frame)
        if timing.extra.get("error") or timing.extra.get("skipped") or timing.extra.get("verdict") == "deny":
            return "Not drawn: " + ("; ".join(brain.feedback) or str(timing.extra.get("error") or "it was not allowed"))
        foreground = front.here().foreground
        window, backend, ended = foreground(), brain.executor.backend, threading.Event()

        def stopped() -> bool:
            return (
                ended.is_set()
                or engine.killswitch.stopped
                or brain.interrupted.is_set()
                or bool(self.added)
                or foreground() != window
            )

        try:
            done = await asyncio.to_thread(
                sketch.draw, strokes, lambda kind, px, py: backend.post(OSEvent("mouse_" + kind, px, py)), stopped
            )
        finally:
            ended.set()
        brain._log("claude_sketch", strokes=len(strokes), done=done)
        if done == len(strokes):
            return f"Drew the picture in {done} strokes."
        return (
            f"Stopped after {done} of {len(strokes)} strokes: the user took over, or another window came to the front."
        )

    async def _do(self, tool: str, action: str, what: str, work) -> str:
        """One file or system action: asked first when it cannot be undone,
        only described in practice mode."""
        from . import pc

        engine = self.engine
        if engine.killswitch.stopped:
            raise RuntimeError("stopped")
        if not engine.live and action not in pc.LOOKS:
            out = f"Practice mode: did not {action} {what}. Say what you would do."
        elif action in pc.ASKS and not await engine.ask_user(
            pc.ASKS[action].format(what), "you asked for it, and it matters"
        ):
            out = "The user did not allow it. Do not try another way."
        elif engine.killswitch.stopped:
            raise RuntimeError("stopped")
        else:
            try:
                out = await asyncio.to_thread(work)
            except (ValueError, OSError, RuntimeError, KeyError, zipfile.BadZipFile, subprocess.SubprocessError) as exc:
                out = f"Not done: {exc}"
        # What was done, never what a file says.
        self.brain._log("claude_" + tool, action=action, what=what, out="" if action == "read" else out[:500])
        return out + self._more()

    def _pc(self):
        from . import pc

        if self.engine.pc is None:
            files = pc.Files()
            self.engine.pc = (files, pc.System(files))
        return self.engine.pc

    async def files(self, action: str, *, path="", to="", query="", kind="", text="") -> str:
        from . import pc

        if action not in pc.FILE_ACTIONS:
            return f"Not done: action is one of {', '.join(pc.FILE_ACTIONS)}"
        f, _ = await asyncio.to_thread(self._pc)
        args = {
            "search": (query, path, kind),
            "list": (path, kind),
            "copy": (path, to),
            "move": (path, to),
            "write": (path, text),
        }.get(action, (path,))
        what = (
            f"{query or kind} in {path or 'all folders'}" if action == "search" else path + (f" to {to}" if to else "")
        )
        if action == "recycle":  # the question names the real file
            try:
                what = str(f.resolve(path))
            except (ValueError, OSError) as exc:
                return f"Not done: {exc}"
        return await self._do("files", action, what, lambda: getattr(f, action)(*args))

    async def system(self, action: str, value: str = "") -> str:
        from . import pc

        if action == "note":
            return await self._note(value)
        if action in ("remember", "forget", "heard", "say_as"):
            return await self._learn(action, value)
        if action not in pc.SYSTEM_ACTIONS:
            return f"Not done: action is one of {', '.join(pc.SYSTEM_ACTIONS)}, note, remember, forget, heard, say_as"
        _, s = await asyncio.to_thread(self._pc)
        return await self._do("system", action, value, lambda: getattr(s, action)(value))

    async def _users_own(self, value: str, question: str, why: str, pair: bool = False) -> str:
        """ "" when `value` may be kept: the user said it, or allows it now.
        Full access does not cover it, or a web page could leave orders."""
        from .memory import own_pair, own_words

        engine = self.engine
        said = " ".join(engine._said)
        if (own_pair if pair else own_words)(value, said):
            return ""
        if engine.full:
            return (
                "Not saved: these are not the user's own words. Save it as they said it, in their language "
                f"and words (they said: {' | '.join(list(engine._said)[-3:])[-600:]}), or ask them to say it."
            )
        return "" if await engine.ask_user(question, why) else "The user did not allow it."

    async def _learn(self, action: str, value: str) -> str:
        memory = self.engine.memory
        if memory is None:
            return "Not done: there is no memory here"
        if action != "forget" and (
            no := await self._users_own(
                value, f"Remember: {value[:200]}", "it is kept between conversations", action in ("heard", "say_as")
            )
        ):
            return no
        try:
            out = memory.forget(value) if action == "forget" else memory.learn(action, value)
        except (ValueError, OSError) as exc:
            return f"Not done: {exc}"
        self.brain._log("claude_memory", action=action)
        return out + self._more()

    async def _note(self, value: str) -> str:
        from .app_notes import AppNotes

        app, _, line = (part.strip() for part in value.partition(":"))
        if not app or not line:
            return "Not done: write it as App: instruction"
        # Text on a screen must not be able to leave standing orders.
        if no := await self._users_own(
            line, f"Remember for {app}: {line}", "it is followed every time that app is in front"
        ):
            return no
        try:
            AppNotes.in_data_dir(self.engine.cfg.data_dir).add(app, line)
        except ValueError as exc:
            return f"Not done: {exc}"
        return f"Noted for {app}"

    async def show(self, shape: str, x: int, y: int, x2: int, y2: int, label: str) -> str:
        from .act.mapping import Mapping

        if shape not in ("point", "circle", "highlight", "arrow", "clear"):
            return "Not done: shape is point, circle, highlight, arrow or clear"
        if self.grid:
            w, h = self.frame.width, self.frame.height
            x, y, x2, y2 = grid_to_px(x, w), grid_to_px(y, h), grid_to_px(x2, w), grid_to_px(y2, h)
        to = Mapping.for_frame(self.frame).to_global
        (ax, ay), (bx, by) = to(x, y), to(x2, y2)
        self.engine.emit("show", shape=shape, x=int(ax), y=int(ay), x2=int(bx), y2=int(by), label=label[:80])
        return "Cleared" if shape == "clear" else "Shown to the user for 15 seconds (it is not in screenshots)"


# Windows' own desktop window, and Orbit's.
_NOT_APPS = {"Program Manager", "Orbit", "Orbit orb", "Orbit orb - Orbit"}
DESK_VERBS = {"move", "click", "double", "drag", "scroll", "type", "press", "hold", "release", "wait", "open"}


def run(cfg, *, live: bool, wake: str = "") -> int:
    cfg.dry_run = not live
    if cfg.stt == "auto":
        from .audio import local_speech

        cfg.stt = local_speech.fastest(cfg.stt_language or "")
    return asyncio.run(Engine(cfg, live=live, wake=wake.strip()).run())
