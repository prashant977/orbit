"""Orbit's hands and eyes on a real Ubuntu or macOS desktop, for the sandbox.

Not collected by pytest: it takes the mouse and keyboard. A small window says
what reached it; the real engine runs the built-in commands against it.

    python tests/e2e_desktop.py PICTURE.jpg
"""

from __future__ import annotations

import json
import os
import subprocess
import sys
import tempfile
import time
from pathlib import Path

WINDOW = """
import json, sys
from PySide6.QtCore import Qt, QTimer
from PySide6.QtWidgets import QApplication, QTextEdit, QVBoxLayout, QWidget
seen = {"down": [], "up": [], "moves": 0, "wheel": 0}
class Canvas(QWidget):
    def mousePressEvent(self, e): seen["down"].append([e.position().x(), e.position().y()])
    def mouseReleaseEvent(self, e): seen["up"].append([e.position().x(), e.position().y()])
    def mouseMoveEvent(self, e): seen["moves"] += 1
    def wheelEvent(self, e): seen["wheel"] += e.angleDelta().y()
app = QApplication([])
w, text, canvas = QWidget(), QTextEdit(), Canvas()
w.setWindowTitle("notes.txt - Target"); text.setAcceptRichText(False)
box = QVBoxLayout(w); box.addWidget(text); box.addWidget(canvas, 2)
w.setGeometry(120, 120, 640, 480); w.show(); w.raise_(); w.activateWindow(); text.setFocus()
def tell():
    at = lambda i: [i.mapToGlobal(i.rect().center()).x(), i.mapToGlobal(i.rect().center()).y()]
    open(sys.argv[1] + ".new", "w").write(json.dumps({**seen, "text": text.toPlainText(), "at_text": at(text), "at_canvas": at(canvas), "ratio": w.devicePixelRatioF()}))
    import os; os.replace(sys.argv[1] + ".new", sys.argv[1])
t = QTimer(); t.timeout.connect(tell); t.start(50); app.exec()
"""
results: list[tuple[str, bool, str]] = []


def check(name: str, work) -> None:
    try:
        said = work()
        results.append((name, said is not False, "" if said in (True, False, None) else str(said)))
    except Exception as exc:
        results.append((name, False, f"{type(exc).__name__}: {exc}"))
    print("ok  " if results[-1][1] else "FAIL", name, results[-1][2], flush=True)


def until(test, seconds: float = 6.0):
    end = time.monotonic() + seconds
    while time.monotonic() < end:
        if got := test():
            return got
        time.sleep(0.05)
    return False


class EngineRun:
    """`orbit desktop`, as the app runs it."""

    def __init__(self, home: str, program: list[str]) -> None:
        self.events: list[dict] = []
        env = {**os.environ, "ORBIT_DATA_DIR": home}
        args = ["desktop", "--stt", "whisper:small", "--provider", "ollama:none", "--live"]
        self.p = subprocess.Popen(
            [*program, *args], stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True, encoding="utf-8", env=env
        )
        import threading

        threading.Thread(target=self._read, daemon=True).start()

    def _read(self) -> None:
        for line in self.p.stdout:
            try:
                self.events.append(json.loads(line))
            except ValueError:
                print("engine:", line.rstrip()[:300], flush=True)

    def ask(self, text: str) -> str:
        until(lambda: any(e["event"] == "ready" for e in self.events), 60)
        before = len(self.events)
        self.p.stdin.write(json.dumps({"cmd": "text", "text": text}) + "\n")
        self.p.stdin.flush()
        until(lambda: any(e["event"] == "idle" for e in self.events[before:]), 30)
        new = self.events[before:]
        return next((f"{e['status']}: {e['text']}" for e in new if e["event"] == "result"), f"no result: {new}")

    def close(self) -> None:
        self.p.stdin.write('{"cmd": "quit"}\n')
        self.p.stdin.close()
        self.p.wait(20)


def main() -> int:
    from orbit.act.backend import live_backend
    from orbit.act.events import OSEvent, plan_events, HeldState
    from orbit.act.front import here
    from orbit.act.interrupt import UserInputMonitor
    from orbit.act.mapping import Mapping
    from orbit.capture.backends import make_backend
    from orbit.capture.displays import cursor_position, pick_display
    from orbit.commands import parse_line
    from orbit.safety.killswitch import KillSwitch

    mac = sys.platform == "darwin"
    home = tempfile.mkdtemp()
    state = os.path.join(home, "window.json")
    target = subprocess.Popen([sys.executable, "-c", WINDOW, state])
    w = here()

    def seen() -> dict:
        return json.loads(Path(state).read_text())

    check("a window opens", lambda: until(lambda: os.path.exists(state), 30))
    time.sleep(1.5)

    def find():
        found = [(h, t) for h, t in w.windows() if t.startswith("notes.txt") or (mac and "ython" in t)]
        return found[0] if found else None

    check("it is in the list of windows", lambda: until(find) or str(w.windows()))
    check("it comes to the front", lambda: (f := find()) and w.activate(f[0]) and w.foreground() == f[0])
    check("its title is read", lambda: w.window_title(w.foreground()))

    user, kills = [], []
    switch = KillSwitch()
    monitor = UserInputMonitor(switch, on_user_input=lambda k, c, at: user.append(k), on_kill=lambda: kills.append(1))
    monitor.start()
    check(
        "the keyboard and mouse are watched",
        lambda: monitor.error is None or (_ for _ in ()).throw(RuntimeError(monitor.error)),
    )

    hands = live_backend()
    ratio = 1 if mac else seen()["ratio"]
    spot = lambda name: [v * ratio for v in seen()[name]]  # noqa: E731

    def run(line: str) -> None:
        for e in plan_events(
            parse_line(line, width=4000, height=4000), Mapping(4000, 4000, 0, 0, 4000, 4000), HeldState()
        ):
            hands.post(e)

    x, y = spot("at_text")
    check(
        "the mouse goes where it is told",
        lambda: (
            run(f"move {x:.0f} {y:.0f}"),
            time.sleep(0.2),
            max(abs(cursor_position()[0] - x), abs(cursor_position()[1] - y)) < 3,
        )[-1],
    )
    run(f"click {x:.0f} {y:.0f}")
    words = "Hello, World! 100% é हिन्दी 🙂"
    check(
        "typing, with Hindi and an emoji",
        lambda: (
            (
                hands.post(OSEvent("unicode", text=words)),
                until(lambda: seen()["text"] == words) or repr(seen()["text"]),
            )[-1]
            is True
            or (_ for _ in ()).throw(RuntimeError(seen()["text"]))
        ),
    )
    mod = "cmd" if mac else "ctrl"
    check(
        "a shortcut", lambda: (run(f"press {mod}+a"), run("press backspace"), until(lambda: seen()["text"] == ""))[-1]
    )
    x, y = spot("at_canvas")
    check(
        "a drag",
        lambda: (
            run(f"drag {x - 80:.0f} {y:.0f} {x + 80:.0f} {y + 30:.0f}"),
            until(
                lambda: (
                    seen()["up"]
                    and abs(seen()["up"][-1][0] - seen()["down"][-1][0] - 160 / ratio) < 4
                    and seen()["moves"] > 3
                )
            ),
        )[-1],
    )
    check("the wheel goes down", lambda: (run(f"scroll {x:.0f} {y:.0f} 0 300"), until(lambda: seen()["wheel"] < 0))[-1])
    time.sleep(0.5)
    check(
        "its own input is not taken for the user's",
        lambda: not [k for k in user if k != "mouse_move"] or (_ for _ in ()).throw(RuntimeError(str(user))),
    )
    if not mac:
        subprocess.run(["xdotool", "key", "a"], check=True)
        check("the user's key is noticed", lambda: until(lambda: "key_down" in user))
        subprocess.run(["xdotool", "key", "Escape", "key", "Escape"], check=True)
        check("Esc twice stops it", lambda: until(lambda: kills and switch.stopped))
    monitor.stop()

    def capture():
        picture = make_backend("auto", None).grab(pick_display(0), 1280)
        picture.convert("RGB").save(sys.argv[1], quality=40)
        colors = picture.convert("RGB").getcolors(1 << 24)
        return f"{picture.size}, {len(colors)} colors" if len(colors) > 20 else False

    check("the screen is captured", capture)

    program = (
        [os.environ["ORBIT_APP"], "--engine"] if os.environ.get("ORBIT_APP") else [sys.executable, "-m", "orbit.cli"]
    )
    engine = EngineRun(home, program)

    def ask(text: str, test):
        said = engine.ask(text)
        if not until(test):
            raise RuntimeError(f"{said} | {[e for e in engine.events if e['event'] in ('error', 'log')][-4:]}")
        return said

    w.activate(find()[0])
    run("click {:.0f} {:.0f}".format(*spot("at_text")))
    check("engine: type", lambda: ask("type good morning", lambda: "good morning" in seen()["text"]))
    check(
        "engine: select all, cut",
        lambda: (engine.ask("select all"), ask("cut", lambda: seen()["text"].strip() == ""))[-1],
    )
    check("engine: paste", lambda: ask("paste", lambda: "good morning" in seen()["text"]))
    check("engine: the time", lambda: engine.ask("what time is it"))
    app = "TextEdit" if mac else "Orbit Test"
    check("engine: open an app", lambda: ask(f"open {app}", lambda: any(app in t for _, t in w.windows())))
    w.activate(find()[0])
    check(
        "engine: minimize",
        lambda: ask("minimize the window", lambda: w.window_title(w.foreground()) != "notes.txt - Target"),
    )
    check("engine: closes by itself", lambda: (engine.close(), engine.p.returncode == 0)[-1])

    from orbit import pc

    files = pc.Files()
    check("files: write, find, trash", lambda: (
        files.write("Documents/orbit sandbox.txt", "hello"), "orbit sandbox" in files.search("orbit sandbox"),
        files.recycle("Documents/orbit sandbox.txt"), not (files.folders["documents"] / "orbit sandbox.txt").exists())[-1])  # fmt: skip
    check("status", lambda: pc.System(files).status())
    target.kill()

    bad = [r for r in results if not r[1]]
    if os.environ.get("GITHUB_ACTIONS"):
        text = "%0A".join(f"{'ok  ' if ok else 'FAIL'} {n} {more}".replace("\n", " ")[:600] for n, ok, more in results)
        print(f"::{'error' if bad else 'notice'} title=desktop::{text}")
    return int(bool(bad))


if __name__ == "__main__":
    sys.exit(main())
