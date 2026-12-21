"""The six tools a model gets in the desktop app, the same for every provider,
and the conversation kept between requests."""

from __future__ import annotations

import sys
import time
from collections import deque
from typing import Callable

MAX_LINES = 60
REMEMBER, FORGET_AFTER_S = 5, 15 * 60  # requests kept for context, until this long a silence

DESC = {
    "screen": "See the screen as it is now.",
    "act": "Run command lines on the PC in order, then see the screen. One command per string.",
    "files": "The user's files. action: search (query = words in the name, kind = image, video, audio, document or "
    "folder, path = where to look, optional) | list (path, kind optional; newest first) | read (path: text or Word) | "
    "open (path: file or folder) | copy or move (path, to = folder or new name; move also renames) | new_folder (path) | "
    "write (path to a new .txt, .md or .csv, text) | recycle (path).",
    "system": "Windows itself. action: status (time, battery, volume, disk) | wallpaper (value = picture path, or "
    "previous) | volume or brightness (value = 0 to 100) | theme (value = dark or light) | settings (value = page, such "
    "as wifi, bluetooth, display, sound, background, update) | lock | sleep | shutdown | restart | cancel_shutdown | "
    "note (value = App: instruction to remember for that app, only when the user asks) | remember (value = one lasting "
    "fact or preference the user told you) | forget (value = a word in what to drop) | heard (value = what was "
    "transcribed = what the user really said) | say_as (value = word = spelled the way it sounds).",
    "show": "Draw on the screen to show the user where something is, without clicking. shape: point (x, y) | "
    "circle or highlight (box from x, y to x2, y2) | arrow (from x, y to x2, y2) | clear. label: a few words.",
    "sketch": "Draw a detailed pencil sketch of a picture that is on the screen, such as a photo or the camera's view. "
    "action: copy (the box from x, y to x2, y2 is the picture; answers with its colors) | draw (the box is the empty "
    "canvas of the app in front; draws the copied picture there with the mouse, in up to about a minute). "
    "color: for a drawing in color, one of the colors copy named: draws only the parts in that color.",
}
if sys.platform != "win32":
    DESC["system"] = DESC["system"].replace("Windows itself", "The computer itself")
_TEXT, _NUMBER = {"type": "string"}, {"type": "integer"}
_FIELDS = {
    "screen": ({}, []),
    "act": ({"lines": {"type": "array", "items": _TEXT}}, ["lines"]),
    "files": ({k: _TEXT for k in ("action", "path", "to", "query", "kind", "text")}, ["action"]),
    "system": ({"action": _TEXT, "value": _TEXT}, ["action"]),
    "show": ({"shape": _TEXT, **{k: _NUMBER for k in ("x", "y", "x2", "y2")}, "label": _TEXT}, ["shape"]),
    "sketch": (
        {"action": _TEXT, **{k: _NUMBER for k in ("x", "y", "x2", "y2")}, "color": _TEXT},
        ["action", "x", "y", "x2", "y2"],
    ),
}


def schema(name: str) -> dict:
    fields, required = _FIELDS[name]
    return {"type": "object", "properties": fields, "required": required, "additionalProperties": False}


async def call(desk, name: str, args: object) -> tuple[str, bytes | None]:
    """Run one tool call from a model: (text, JPEG or None). A bad call is an
    answer the model can correct, not a failure of the request."""
    if name not in _FIELDS:
        return f"There is no tool {name!r}.", None
    fields, required = _FIELDS[name]
    if not isinstance(args, dict) or any(args.get(k) is None for k in required):
        return f"Not done: {name} needs {', '.join(required)}", None
    args = {k: v for k, v in args.items() if k in fields and v is not None}
    for k, v in args.items():
        kind = fields[k]["type"]
        if kind == "integer" and isinstance(v, float):
            args[k] = v = round(v)
        fits = {"string": str, "integer": int, "array": list}[kind]
        if not isinstance(v, fits) or (kind == "array" and not all(isinstance(i, str) for i in v)):
            return f"Not done: {k} must be {'a list of strings' if kind == 'array' else 'a ' + kind}", None
    if name == "screen":
        return await desk.look()
    if name == "act":
        return await desk.act(args["lines"][:MAX_LINES])
    if name == "files":
        args = {"path": "", "to": "", "query": "", "kind": "", "text": "", **args}
        return await desk.files(args.pop("action"), **args), None
    if name == "system":
        return await desk.system(args["action"], args.get("value", "")), None
    place = [args.get(k, 0) for k in ("x", "y", "x2", "y2")]
    if name == "sketch":
        return await desk.sketch(args["action"], *place, args.get("color", ""))
    return await desk.show(args["shape"], *place, args.get("label", "")), None


class Agent:
    """A model that runs requests with the tools above. Subclasses: Claude
    Code, Codex, and a plain API key."""

    grid = False  # it writes coordinates on a 0-1000 grid

    def __init__(self) -> None:
        self.memory = None  # memory.Memory: what is kept between conversations
        self._past: deque[tuple[str, str]] = deque(maxlen=REMEMBER)
        self._past_at = 0.0

    def remember(self, asked: str, answered: str) -> None:
        self._past.append((asked[:500], answered[:600]))
        if self.memory is not None:
            self.memory.add_past(asked, answered)
        self._past_at = time.monotonic()

    def forget(self, everything: bool = True) -> None:
        """The conversation; `everything`: also the diary of earlier days."""
        self._past.clear()
        if everything and self.memory is not None:
            self.memory.forget_past()

    def _context(self) -> str:
        """The conversation so far, for a request that refers to it."""
        if time.monotonic() - self._past_at > FORGET_AFTER_S:
            self._past.clear()
        known = self.memory.about(earlier=not self._past) if self.memory is not None else ""
        if not self._past:
            return known
        turns = "\n".join(f"User: {asked}\nYou: {answered}" for asked, answered in self._past)
        return f"{known}Earlier in this conversation (already handled, for context only):\n{turns}\n\n"

    async def start(self) -> None: ...

    async def run(self, text: str, desk, on_say: Callable[[str], None]) -> str:
        """One request, start to finish. Returns the model's closing words."""
        raise NotImplementedError

    async def close(self) -> None: ...
