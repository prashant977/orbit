"""Executor: runs validated commands as OS input (live) or prints them (dry-run)."""

from __future__ import annotations

import asyncio
import math
import threading
import time
from copy import deepcopy
from dataclasses import dataclass, field, replace
from typing import Callable

from ..clock import SessionClock
from ..commands import ELEMENT_VERBS, Command
from ..safety.killswitch import KillSwitch
from ..types import Frame
from .events import HeldState, OSEvent, plan_events, release_all
from .mapping import Mapping

INPUT_VERBS = {"move", "click", "double", "drag", "scroll", "type", "press", "hold", "release", "wait"}
# A live drag: how fast it goes, within which times, and how often it moves.
GLIDE_PX_S, GLIDE_MIN_S, GLIDE_MAX_S, GLIDE_STEP_S = 1600.0, 0.15, 0.8, 0.005


@dataclass
class ExecResult:
    command: Command
    events: list[OSEvent] = field(default_factory=list)
    posted_t: float | None = None  # session time the last OS event was posted
    # A remote client's own clock when it posted the input (its ack's `at`),
    # comparable with frames' `captured`; None for local input.
    posted_client_t: float | None = None
    injected: bool = False
    error: str | None = None
    opened_app: str | None = None


class Executor:
    def __init__(self, backend, clock: SessionClock, killswitch: KillSwitch | None = None, live: bool = False):
        self.backend = backend
        self.clock = clock
        self.killswitch = killswitch or KillSwitch()
        self.live = live
        self.user_event_count: Callable[[], int] | None = None
        # Opens an app, folder or link by name and returns the name it opened
        # (act/open_win.py on Windows). None: `open` needs the app client.
        self.opener: Callable[[str], str] | None = None
        self.held = HeldState()
        # Where the last posted pointer event went, and where the held mouse
        # button went down: release_all lets go there.
        self.pointer: tuple[float, float] | None = None
        self.pressed_at: tuple[float, float] | None = None

    async def execute(self, cmd: Command, frame: Frame | None) -> ExecResult:
        res = ExecResult(cmd)
        if cmd.verb in ELEMENT_VERBS:
            # Only a client that sent the element table can act on its ids.
            res.error = "element commands need a client with an element table"
            return res
        if cmd.verb == "open" and self.live:
            if self.opener is None:
                # Opening apps and folders is done by the Orbit app client.
                res.error = "open needs the Orbit app client"
                return res
            if self.killswitch.stopped:
                res.error = "stopped by kill switch"
                return res
            try:
                res.opened_app = await asyncio.to_thread(self.opener, cmd.args["text"])
                res.injected = True
            except Exception as exc:
                res.error = str(exc)
            res.posted_t = self.clock.now()
            return res
        if cmd.verb == "copy" and self.live:
            res.error = "copy needs the Orbit app client"
            return res
        if cmd.verb not in INPUT_VERBS:
            res.posted_t = self.clock.now()
            return res
        try:
            mapping = Mapping.for_frame(frame) if frame is not None else None
            res.events = plan_events(cmd, mapping, deepcopy(self.held))
        except Exception as exc:
            res.error = str(exc)
            return res
        try:
            await self._post_events(res)
        except BaseException:
            self.release_all()
            raise
        if res.error:
            self.release_all()
        res.posted_t = self.clock.now()
        res.injected = self.live and res.error is None
        return res

    async def _post_events(self, res: ExecResult) -> None:
        prev: OSEvent | None = None
        count = self.user_event_count if self.live and res.command.verb == "type" else None
        before = count() if count is not None else 0
        posted, gliding = 0, False
        for index, ev in enumerate(res.events, 1):
            if self.killswitch.stopped:
                res.error = "stopped by kill switch"
                break
            if ev.kind == "sleep":
                if not gliding:
                    await asyncio.sleep(ev.ms / 1000.0)
                continue
            if self.live and ev.kind == "mouse_drag":
                after = res.events[index : index + 2]
                gliding = len(after) == 2 and after[1].kind == "mouse_drag"
                if gliding:  # on the way to the end of the same straight drag
                    continue
                if self.pointer is not None:
                    await self._glide(self.pointer, ev)
                    if self.killswitch.stopped:
                        res.error = "stopped by kill switch"
                        break
            if self.live and prev is not None and prev.kind == "mouse_move" and ev.kind == "mouse_down":
                await asyncio.sleep(0.015)  # let the target see hover before the press
            if self.killswitch.stopped:
                res.error = "stopped by kill switch"
                break
            self.backend.post(ev)
            posted = index
            if self.live and ev.kind == "unicode":
                # Backends pace each chunk synchronously. Let queued stops run
                # before the next chunk or a following command such as Enter.
                await asyncio.sleep(0)
                if self.killswitch.stopped:
                    res.error = "stopped by kill switch"
                    break
                if count is not None and count() != before:
                    res.error = "typing interrupted by user input"
                    break
            if ev.kind == "key_down" and ev.key not in self.held.keys:
                self.held.keys.append(ev.key)
            elif ev.kind == "key_up" and ev.key in self.held.keys:
                self.held.keys.remove(ev.key)
            elif ev.kind == "mouse_down":
                self.held.button = ev.button
                # `hold mouse` goes down where the last move left the pointer.
                self.pressed_at = (ev.x, ev.y) if ev.x is not None and ev.y is not None else self.pointer
            elif ev.kind == "mouse_up":
                self.held.button = None
                self.pressed_at = None
            if ev.x is not None and ev.y is not None:
                self.pointer = (ev.x, ev.y)
            prev = ev
        if self.live and res.error:
            # The CLI reports these events as posted. Omit the unsent tail.
            del res.events[posted:]

    async def _glide(self, start: tuple[float, float], end: OSEvent) -> None:
        """Drag from `start` towards `end` the way a hand does: many small
        steps, gently off and gently in. On a thread, because the event loop's
        timer is too coarse on Windows (about 16 ms)."""
        (x1, y1), x2, y2 = start, end.x, end.y
        far = math.dist(start, (x2, y2))
        lasts = min(GLIDE_MAX_S, max(GLIDE_MIN_S, far / GLIDE_PX_S))
        steps = min(round(lasts / GLIDE_STEP_S), math.ceil(far / 2))
        lock, over = threading.Lock(), False

        def move() -> None:
            began = time.perf_counter()
            for i in range(1, steps):
                t = i / steps
                part = t * t * (3 - 2 * t)
                with lock:
                    if over or self.killswitch.stopped:
                        return
                    self.backend.post(replace(end, x=x1 + (x2 - x1) * part, y=y1 + (y2 - y1) * part))
                time.sleep(max(0.0, began + lasts * t - time.perf_counter()))

        try:
            await asyncio.to_thread(move)
        finally:
            with lock:  # cancelled: nothing may move once the button is let go
                over = True

    def release_all(self) -> list[OSEvent]:
        """Let go of every held key and button: Esc twice, a stop, a failed
        line, a lost screen or the end of a run. A held mouse button is
        dragged back to where it went down and let go there, since a button
        fires where it is released. Posts even after the kill switch: it only
        lets go. A `release all` line from the planner is planned like any
        line and lets go where the pointer is."""
        back = self.pressed_at if self.held.button else None
        self.pressed_at = None
        evs = release_all(self.held)
        if back is not None:
            x, y = back
            evs = [OSEvent("mouse_drag", x, y, button=evs[0].button)] + [
                OSEvent("mouse_up", x, y, button=e.button) if e.kind == "mouse_up" else e for e in evs
            ]
            self.pointer = back
        for ev in evs:
            try:
                self.backend.post(ev)
            except Exception:
                pass
        return evs
