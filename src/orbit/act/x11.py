"""Mouse, keyboard, displays and the user's own input on X11 (Linux).

Input goes in through the XTEST extension and is watched through RECORD. Both
come from the server without a mark of who made them, so what Orbit sends is
written down first and struck off as RECORD reports it: the rest is the user.
"""

from __future__ import annotations

import os
import threading
import time
from collections import deque

from ..types import DisplayGeometry
from .events import OSEvent

BUTTONS = {"left": 1, "middle": 2, "right": 3}
# Names from act/keys.py whose keysym is not their own character or name.
KEYSYMS = {
    "return": "Return", "tab": "Tab", "space": "space", "delete": "BackSpace", "escape": "Escape",
    "forwarddelete": "Delete", "home": "Home", "end": "End", "pageup": "Page_Up", "pagedown": "Page_Down",
    "left": "Left", "up": "Up", "right": "Right", "down": "Down", "help": "Help", "capslock": "Caps_Lock",
    "cmd": "Super_L", "shift": "Shift_L", "option": "Alt_L", "control": "Control_L", "rightcmd": "Super_R",
    "rightshift": "Shift_R", "rightoption": "Alt_R", "rightcontrol": "Control_R",
    "volumeup": "XF86_AudioRaiseVolume", "volumedown": "XF86_AudioLowerVolume", "mute": "XF86_AudioMute",
    **{f"f{n}": f"F{n}" for n in range(1, 21)},
}  # fmt: skip
MEDIA = {"volumeup": 0x1008FF13, "volumedown": 0x1008FF11, "mute": 0x1008FF12}

_local = threading.local()


def wayland() -> bool:
    """A session in which no program may see or control the others."""
    return os.environ.get("XDG_SESSION_TYPE") == "wayland" or bool(os.environ.get("WAYLAND_DISPLAY"))


def connect():
    """This thread's own connection: python-xlib's are not meant to be shared."""
    if getattr(_local, "display", None) is None:
        from Xlib import display

        _local.display = display.Display()
    return _local.display


class Sent:
    """What Orbit sent and RECORD has not reported yet."""

    LATE_S = 1.0  # RECORD is a few milliseconds behind; after this it is not coming

    def __init__(self) -> None:
        self._lock = threading.Lock()
        self._keys: deque[tuple[tuple[int, int], float]] = deque(maxlen=512)
        self._spots: deque[tuple[int, int]] = deque(maxlen=256)
        self.held: set[int] = set()  # a held key repeats by itself

    def note(self, kind: int, detail: int) -> None:
        with self._lock:
            self._keys.append(((kind, detail), time.monotonic()))

    def at(self, x: int, y: int) -> None:
        with self._lock:
            self._spots.append((x, y))

    def ours(self, kind: int, detail: int, x: int, y: int) -> bool:
        from Xlib import X

        with self._lock:
            if kind == X.MotionNotify:
                return (x, y) in self._spots
            if kind == X.KeyPress and detail in self.held:
                return True
            while self._keys and time.monotonic() - self._keys[0][1] > self.LATE_S:
                self._keys.popleft()
            for entry in self._keys:
                if entry[0] == (kind, detail):
                    self._keys.remove(entry)
                    return True
        return False


SENT = Sent()


class X11Backend:
    name = "xtest"

    def __init__(self) -> None:
        d = connect()
        if not d.has_extension("XTEST"):
            raise RuntimeError("this X server has no XTEST extension, so Orbit cannot use the mouse and keyboard")
        self._spare: int | None = None

    def _fake(self, kind: int, detail: int = 0, x: int = 0, y: int = 0) -> None:
        from Xlib import X
        from Xlib.ext import xtest

        if kind == X.MotionNotify:
            SENT.at(x, y)
        elif kind in (X.KeyPress, X.ButtonPress):
            SENT.note(kind, detail)
        if kind == X.KeyPress:
            SENT.held.add(detail)
        elif kind == X.KeyRelease:
            SENT.held.discard(detail)
        d = connect()
        xtest.fake_input(d, kind, detail, x=x, y=y)
        d.sync()

    def _key(self, name: str) -> int:
        from Xlib import XK

        sym = MEDIA.get(name) or XK.string_to_keysym(KEYSYMS.get(name, name)) or (ord(name) if len(name) == 1 else 0)
        code = connect().keysym_to_keycode(sym) if sym else 0
        if not code:
            raise ValueError(f"unavailable key on this keyboard: {name!r}")
        return code

    def _press(self, code: int, shift: bool = False) -> None:
        from Xlib import X

        held = self._key("shift") if shift else 0
        if held:
            self._fake(X.KeyPress, held)
        self._fake(X.KeyPress, code)
        self._fake(X.KeyRelease, code)
        if held:
            self._fake(X.KeyRelease, held)

    def _character(self, ch: str) -> None:
        n = ord(ch)
        sym = {"\n": 0xFF0D, "\r": 0xFF0D, "\t": 0xFF09}.get(ch) or (n if n < 0x100 else 0x01000000 | n)
        d = connect()
        for code, level in d.keysym_to_keycodes(sym):
            if level in (0, 1):
                self._press(code, shift=level == 1)
                return
        # Not on this keyboard (Hindi, an emoji): lend it a key nobody uses.
        first, last = d.display.info.min_keycode, d.display.info.max_keycode
        if self._spare is None:
            table = d.get_keyboard_mapping(first, last - first + 1)
            self._spare = next((first + i for i in range(len(table) - 1, -1, -1) if not any(table[i])), last)
        d.change_keyboard_mapping(self._spare, [(sym, sym)])
        d.sync()
        time.sleep(0.02)  # apps read the new keyboard before the key
        self._press(self._spare)
        time.sleep(0.02)
        d.change_keyboard_mapping(self._spare, [(0, 0)])
        d.sync()

    def post(self, e: OSEvent) -> None:
        from Xlib import X

        if e.kind == "sleep":
            time.sleep(e.ms / 1000.0)
        elif e.kind in ("mouse_move", "mouse_drag", "mouse_down", "mouse_up", "scroll"):
            if e.x is not None and e.y is not None:
                self._fake(X.MotionNotify, x=round(e.x), y=round(e.y))
            if e.kind in ("mouse_down", "mouse_up"):
                self._fake(X.ButtonPress if e.kind == "mouse_down" else X.ButtonRelease, BUTTONS[e.button])
            elif e.kind == "scroll":
                # The wheel is buttons 4 to 7. Line units as elsewhere: negative dy is down, positive dx is left.
                for button, n in ((4 if e.dy > 0 else 5, abs(e.dy)), (6 if e.dx > 0 else 7, abs(e.dx))):
                    for _ in range(n):
                        self._fake(X.ButtonPress, button)
                        self._fake(X.ButtonRelease, button)
        elif e.kind in ("key_down", "key_up"):
            self._fake(X.KeyPress if e.kind == "key_down" else X.KeyRelease, self._key(e.key or ""))
        elif e.kind == "unicode":
            for ch in (e.text or "").replace("\r\n", "\n"):
                self._character(ch)
        else:
            raise ValueError(f"unknown event kind {e.kind}")


def list_displays() -> list[DisplayGeometry]:
    import mss

    with mss.MSS() as sct:
        found = [
            DisplayGeometry(
                display_id=i, x=float(m["left"]), y=float(m["top"]), width_pt=float(m["width"]),
                height_pt=float(m["height"]), scale=1.0, is_main=i == 1,
            )
            for i, m in enumerate(sct.monitors[1:], 1)
        ]  # fmt: skip
    return found


def cursor_position() -> tuple[float, float]:
    p = connect().screen().root.query_pointer()
    return float(p.root_x), float(p.root_y)


def watch(monitor) -> None:
    """Tell `monitor` about the user's keys, clicks and moves until stopped."""
    from Xlib import X, display
    from Xlib.ext import record
    from Xlib.protocol import rq

    control, data = display.Display(), display.Display()
    if not control.has_extension("RECORD"):
        raise RuntimeError("this X server has no RECORD extension")
    wanted = {"core_requests": (0, 0), "core_replies": (0, 0), "ext_requests": (0, 0, 0, 0), "ext_replies": (0, 0, 0, 0),
              "delivered_events": (0, 0), "device_events": (X.KeyPress, X.MotionNotify), "errors": (0, 0),
              "client_started": False, "client_died": False}  # fmt: skip
    context = control.record_create_context(0, [record.AllClients], [wanted])

    def hear(reply) -> None:
        if reply.category == record.StartOfData:
            monitor._ready.set()
        if reply.category != record.FromServer or reply.client_swapped:
            return
        raw = reply.data
        while len(raw) >= 32:
            e, raw = rq.EventField(None).parse_binary_value(raw, data.display, None, None)
            tagged = e.type != X.KeyRelease and SENT.ours(e.type, e.detail, e.root_x, e.root_y)
            if e.type == X.KeyPress:
                monitor.handle("key_down", e.detail, tagged)
            elif e.type == X.ButtonPress:
                monitor.handle("scroll" if e.detail in (4, 5, 6, 7) else "mouse_down", None, tagged)
            elif e.type == X.MotionNotify:
                monitor.handle("mouse_move", None, tagged)

    def stop() -> None:
        control.record_disable_context(context)
        control.flush()

    monitor._x11_stop = stop
    data.record_enable_context(context, hear)
    data.record_free_context(context)
