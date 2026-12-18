"""Orbit's app on Ubuntu and macOS: the orb, the panel, Settings and the voice
profile (`orbit app`). The Windows app is clients/windows/app; both drive the
same engine (desktop.py) in JSON lines.
"""

from __future__ import annotations

import json
import os
import shutil
import sys
import time
from pathlib import Path

import numpy as np
from PySide6.QtCore import QPointF, QProcess, QProcessEnvironment, QRectF, Qt, QTimer, QUrl, Signal
from PySide6.QtGui import (
    QAction,
    QColor,
    QCursor,
    QDesktopServices,
    QFont,
    QFontMetricsF,
    QGuiApplication,
    QIcon,
    QImage,
    QPainter,
    QPainterPath,
    QPen,
    QPixmap,
)
from PySide6.QtWidgets import (
    QApplication,
    QCheckBox,
    QComboBox,
    QDialog,
    QFormLayout,
    QFrame,
    QHBoxLayout,
    QLabel,
    QLineEdit,
    QMenu,
    QMessageBox,
    QPlainTextEdit,
    QProgressBar,
    QPushButton,
    QScrollArea,
    QSizePolicy,
    QSystemTrayIcon,
    QVBoxLayout,
    QWidget,
)

MAC = sys.platform == "darwin"
RELEASES = "https://github.com/prashant977/orbit/releases"
CLAUDE = "claude-code:claude-sonnet-5-5"
# (id, name, models, the variable its key goes in, where a key is made). No variable: an account, or nothing.
SERVICES = (
    ("claude-code", "Claude (sign in with my plan)", ("claude-sonnet-5-5", "claude-opus-5-5", "claude-haiku-5-5"), "", ""),
    ("chatgpt", "ChatGPT (sign in with my plan)", ("default",), "", ""),
    ("gemini", "Google Gemini (key)", ("gemini-3.1-flash-lite",), "GEMINI_API_KEY", "https://aistudio.google.com/apikey"),
    ("deepseek", "DeepSeek (key)", ("deepseek-flash",), "DEEPSEEK_API_KEY", "https://platform.deepseek.com/api_keys"),
    ("openrouter", "OpenRouter (key)", ("google/gemini-3.1-flash-lite", "anthropic/claude-haiku-5.5"), "OPENROUTER_API_KEY",
     "https://openrouter.ai/settings/keys"),
    ("anthropic", "Claude API (key)", ("claude-opus-5-5", "claude-sonnet-5-5", "claude-haiku-5-5"), "ANTHROPIC_API_KEY",
     "https://platform.claude.com/settings/keys"),
    ("openai", "OpenAI API (key)", ("gpt-6-luna",), "OPENAI_API_KEY", "https://platform.openai.com/api-keys"),
    ("ollama", "Ollama (runs on this computer, no key)", (), "", ""),
)  # fmt: skip
PLANS = {"claude-code": "Claude", "chatgpt": "ChatGPT"}
ENGLISH = (
    "Hey Orbit, open my browser and find the weather for tomorrow.",
    "Please read the last message to me, and then write a short answer.",
    "Turn the volume down a little, and play some quiet music.",
    "Stop what you are doing, and wait until I call you again.",
    "I would like to see the photos from our trip last summer.",
)
BOTH = (
    ENGLISH[0],
    "ऑर्बिट, क्रोम खोलो और कल दिल्ली का मौसम बताओ।",
    ENGLISH[1],
    "आवाज़ थोड़ी कम करो और कोई अच्छा सा गाना चलाओ।",
    ENGLISH[3],
    "मुझे अपने दोस्त को एक छोटा सा मैसेज लिखना है।",
)
STYLE = """
QWidget { background: #14161f; color: white; font-size: 14px; }
QLabel#dim { color: #9aa0b8; font-size: 12px; }
QLabel#title { font-size: 17px; font-weight: 600; }
QPushButton { background: #2a2e42; border: 0; border-radius: 8px; padding: 8px 14px; }
QPushButton:hover { background: #363b55; }
QPushButton:disabled { color: #6b7086; }
QPushButton#main { background: #5b6cff; font-weight: 600; }
QPushButton#main[busy="true"] { background: #d14b5a; }
QLineEdit, QPlainTextEdit, QComboBox { background: #1e2130; border: 1px solid #343850; border-radius: 8px; padding: 7px; }
QProgressBar { background: #1e2130; border: 0; border-radius: 4px; max-height: 8px; }
QProgressBar::chunk { background: #5b6cff; }
QCheckBox::indicator { width: 16px; height: 16px; border: 1px solid #5a607c; border-radius: 4px; background: #1e2130; }
QCheckBox::indicator:checked { background: #5b6cff; border-color: #5b6cff; }
QScrollBar:vertical { background: transparent; width: 8px; }
QScrollBar::handle:vertical { background: #343850; border-radius: 4px; min-height: 30px; }
QScrollBar::add-line, QScrollBar::sub-line, QScrollBar::add-page, QScrollBar::sub-page { background: transparent; height: 0; }
QPushButton#main:disabled { background: #2a2e42; }
QFrame#panel { border: 1px solid #343850; border-radius: 14px; }
"""


# ---------------------------------------------------------------- settings
def config_file() -> Path:
    if MAC:
        return Path.home() / "Library/Application Support/Orbit/settings.json"
    return Path(os.environ.get("XDG_CONFIG_HOME") or Path.home() / ".config") / "orbit/settings.json"


class Settings(dict):
    DEFAULTS = {
        "live": None,  # None: the first-run question is not answered
        "full": False,
        "provider": CLAUDE,
        "hands_free": True,
        "wake": "",
        "voice": "",
        "effort": "low",
        "instructions": "",
        "speak": "needed",
        "language": "auto",
        "only_me": True,
        "voice_asked": False,
    }

    def __init__(self) -> None:
        super().__init__(self.DEFAULTS)
        try:
            saved = json.loads(config_file().read_text(encoding="utf-8"))
            self.update({k: v for k, v in saved.items() if k in self.DEFAULTS})
        except (OSError, ValueError, AttributeError):
            pass

    def save(self) -> None:
        config_file().parent.mkdir(parents=True, exist_ok=True)
        config_file().write_text(json.dumps(self, indent=1), encoding="utf-8")


def read_key(service: str) -> str:
    """From the system's own store of passwords (Keychain, or GNOME's)."""
    import keyring

    try:
        return keyring.get_password("Orbit", service) or ""
    except keyring.errors.KeyringError:
        return ""


def write_key(service: str, key: str) -> None:
    import keyring

    if key:
        keyring.set_password("Orbit", service, key)
    elif read_key(service):
        keyring.delete_password("Orbit", service)


# --------------------------------------------------------------------- orb
TARGETS = {  # state: how fast the light moves, how bright it is
    "off": (0.12, 0.05),
    "idle": (0.35, 0.25),
    "listening": (0.9, 0.55),
    "thinking": (2.4, 0.75),
    "acting": (1.7, 0.65),
    "asking": (0.8, 0.6),
    "speaking": (1.1, 0.6),
}


def ball(size: int, r: float, t: float, energy: float, level: float, warm: float, gray: float) -> np.ndarray:
    """The glass ball, premultiplied BGRA: the same light as in the Windows app's OrbForm.cs."""
    reach = size / 2
    r = r * (1 + 0.16 * level + 0.02 * np.sin(t * 1.7))
    v, u = (np.mgrid[0:size, 0:size].astype("f4") + 0.5 - reach) / np.float32(r)
    energy += level * 0.6
    d, angle, max_d = np.hypot(u, v), np.arctan2(v, u), (reach - 1) / r
    q = d / (1 + (0.012 + 0.07 * level) * (np.sin(angle * 3 + t * 2.1) + np.sin(angle * 5 - t * 2.9) * 0.6))
    cover = np.clip((1 - q) * r / 1.4 + 0.5, 0, 1)
    fade = np.clip((max_d - d) / (max_d - 1), 0, 1)
    halo = np.exp(-np.maximum(0, q - 1) * 5.5) * fade * fade * (0.10 + 0.55 * energy)
    hx, hy = 0.5 + 0.5 * np.sin(angle + t * 1.3), 0.5 + 0.5 * np.sin(angle * 2 - t)
    out = np.stack([halo, halo * (0.35 + 0.30 * hy), halo * (0.35 + 0.65 * hx), halo], axis=-1)

    k = np.minimum(q, 0.9999) / np.maximum(d, 1e-4)
    nx, ny = u * k, v * k
    nz = np.sqrt(np.maximum(0, 1 - nx * nx - ny * ny))
    red, green, blue = 0.02, 0.02, 0.07
    for layer in range(3):  # three shells of light inside the glass, each turning on its own: depth
        depth = 1 - 0.27 * layer
        ca, sa = (np.cos(t * 0.6), -np.sin(t * 0.6)) if layer == 1 else (np.sin(t * 0.6), np.cos(t * 0.6))
        ax, ay, az = depth * (nx * ca + nz * sa), depth * ny, depth * (nz * ca - nx * sa)
        for i in range(2):
            ax = ax + 0.55 * np.sin(ay * 2.3 + t * 1.1 + layer * 2.1)
            ay = ay + 0.55 * np.sin(az * 2.1 - t * 0.9 + i)
            az = az + 0.45 * np.sin(ax * 2.0 + t * 0.7)
        band = np.exp(-np.abs(np.sin(ax * 1.5 + ay * 1.2 + layer)) * (4.2 - 2.0 * energy))
        hue, hue2 = 0.5 + 0.5 * np.sin(az * 1.4 + layer * 1.7 + t * 0.5), 0.5 + 0.5 * np.sin(ay * 1.8 - t * 0.4)
        gain = band * (0.45 + 0.9 * energy) * (0.8 if layer else 0.95)
        red = red + gain * (0.10 + 1.05 * hue * hue + 0.25 * hue2)
        green = green + gain * (0.75 * (1 - hue) + 0.30 * hue * hue2 + 0.08)
        blue = blue + gain * (1.10 - 0.45 * hue * hue2)
    # Glass: shade away from the light, a bright rim, and two reflections.
    shade = 0.55 + 0.6 * np.maximum(0, -0.45 * nx - 0.65 * ny + 0.61 * nz)
    rim = (1 - nz) ** 2.6
    spec = np.maximum(0, -0.40 * nx - 0.62 * ny + 0.675 * nz) ** 60 * 0.95
    low = np.maximum(0, 0.50 * nx + 0.70 * ny + 0.51 * nz) ** 22 * 0.22
    glass = (
        blue * shade + rim + spec + low,
        green * shade + rim * (0.50 + 0.2 * hy) + spec + low * 0.9,
        red * shade + rim * (0.35 + 0.5 * hx) + spec + low * 0.8,
    )
    for i, c in enumerate(glass):
        out[..., i] += (1 - np.exp(-1.45 * c) - out[..., i]) * cover
    out[..., 3] += (1 - out[..., 3]) * cover
    if warm > 0.01:
        light = (out[..., :3] @ np.array([0.4, 0.5, 0.3], "f4"))[..., None]
        out[..., :3] += (light * np.array([0.25, 0.85, 1.45], "f4") - out[..., :3]) * warm
    if gray > 0.01:
        light = (out[..., :3] @ np.array([0.2, 0.5, 0.3], "f4"))[..., None]
        out[..., :3] += (light - out[..., :3]) * gray * 0.85
    alpha = np.clip(out[..., 3:] * (d <= max_d)[..., None], 0, 1)
    out = np.concatenate([np.clip(out[..., :3], 0, alpha), alpha], axis=-1)
    return np.ascontiguousarray((out * 255).astype("u1"))


def floating():
    return Qt.WindowType.Tool | Qt.WindowType.FramelessWindowHint | Qt.WindowType.WindowStaysOnTopHint


def see_through(w: QWidget) -> None:
    w.setAttribute(Qt.WidgetAttribute.WA_TranslucentBackground)
    w.setAttribute(Qt.WidgetAttribute.WA_ShowWithoutActivating)
    w.setAttribute(Qt.WidgetAttribute.WA_MacAlwaysShowToolWindow)
    w.setStyleSheet("background: transparent")


def plate(p: QPainter, inner: QRectF, text: str, flags: int) -> None:
    """`text` in `inner`, on a dark rounded plate around it."""
    p.setPen(QPen(QColor(150, 160, 255, 70), 1))
    p.setBrush(QColor(20, 22, 32, 235))
    p.drawRoundedRect(inner.adjusted(-12, -8, 12, 8), 12, 12)
    p.setPen(QColor("white"))
    p.drawText(inner, flags, text)


class Orb(QWidget):
    """The floating glass ball. One tap talks, a double tap opens the panel, dragging moves it."""

    tapped, opened = Signal(), Signal()
    W, H, MARGIN, RADIUS = 380, 250, 78, 44

    def __init__(self) -> None:
        super().__init__(None, floating() | Qt.WindowType.WindowDoesNotAcceptFocus)
        self.setWindowTitle("Orbit orb")
        see_through(self)
        self.setFixedSize(self.W, self.H)
        self.state, self.caption = "off", ""
        self.t = self.level = self.target = 0.0
        self.speed, self.energy, self.warm, self.gray = 0.3, 0.2, 0.0, 1.0
        self._last, self._skip, self._grab, self._moved = time.monotonic(), False, None, False
        self._frames = QTimer(self, interval=33)
        self._frames.timeout.connect(self._frame)
        self._single = QTimer(self, singleShot=True)
        self._single.timeout.connect(self.tapped.emit)
        self._quiet = QTimer(self, singleShot=True)
        self._quiet.timeout.connect(lambda: self.say(""))
        self._frames.start()

    def set(self, state: str) -> None:
        self.state = state
        if state not in ("listening", "speaking"):
            self.target = 0.0

    def say(self, caption: str, seconds: float = 0) -> None:
        self.caption = caption if len(caption) < 200 else caption[:197] + "…"
        self._quiet.stop()
        if seconds:
            self._quiet.start(int(seconds * 1000))
        self.update()

    def _frame(self) -> None:
        # A resting ball moves slowly: half the frames do.
        self._skip = not self._skip
        if self._skip and self.state in ("idle", "off", "speaking") and self.target < 0.05:
            return
        now = time.monotonic()
        dt, self._last = min(0.1, now - self._last), now
        self.step(dt)
        self.update()

    def step(self, dt: float) -> None:
        speed, energy = TARGETS[self.state]
        ease = 1 - np.exp(-dt * 5)
        self.speed += (speed - self.speed) * ease
        self.energy += (energy - self.energy) * ease
        self.warm += ((self.state == "asking") - self.warm) * ease
        self.gray += ((self.state == "off") - self.gray) * ease
        self.level += (self.target - self.level) * (1 - np.exp(-dt * (9 if self.target > self.level else 3.5)))
        self.t += dt * self.speed * (1 + self.level)

    def paintEvent(self, _) -> None:
        p = QPainter(self)
        p.setRenderHint(QPainter.RenderHint.Antialiasing)
        ratio = self.devicePixelRatioF()
        size = int(2 * (self.MARGIN - 1) * ratio)
        pixels = ball(size, self.RADIUS * ratio, self.t, self.energy, self.level, self.warm, self.gray)
        image = QImage(pixels.data, size, size, size * 4, QImage.Format.Format_ARGB32_Premultiplied)
        image.setDevicePixelRatio(ratio)
        p.drawImage(QPointF(self.W - 2 * self.MARGIN + 1, self.H - 2 * self.MARGIN + 1), image)
        if self.caption:
            font = QFont(self.font())
            font.setPixelSize(14)
            p.setFont(font)
            bottom = self.H - self.MARGIN - self.RADIUS - 40
            flags = int(Qt.TextFlag.TextWordWrap)
            text = QFontMetricsF(font).boundingRect(QRectF(0, 0, self.W - 50, 400), flags, self.caption)
            h = min(text.height(), bottom - 14)
            plate(p, QRectF(self.W - text.width() - 26, bottom - h, text.width() + 2, h), self.caption, flags)
        p.end()

    def mousePressEvent(self, e) -> None:
        if e.button() == Qt.MouseButton.LeftButton:
            self._grab, self._moved = e.globalPosition().toPoint() - self.pos(), False

    def mouseMoveEvent(self, e) -> None:
        if self._grab is None:
            return
        to = e.globalPosition().toPoint() - self._grab
        self._moved |= (to - self.pos()).manhattanLength() > QApplication.startDragDistance()
        if self._moved:
            self.move(to)

    def mouseReleaseEvent(self, _) -> None:
        if self._grab is not None and not self._moved:
            self._single.start(QApplication.doubleClickInterval())  # unless a second tap follows
        self._grab = None

    def mouseDoubleClickEvent(self, _) -> None:
        self._single.stop()
        self._grab = None
        self.opened.emit()


class Guide(QWidget):
    """Marks over the whole screen that show where something is. Clicks go through it."""

    def __init__(self) -> None:
        through = Qt.WindowType.WindowTransparentForInput | Qt.WindowType.WindowDoesNotAcceptFocus
        super().__init__(None, floating() | through)
        self.setWindowTitle("Orbit")
        see_through(self)
        self.marks: list[tuple[str, QPointF, QPointF, str]] = []
        self._off = QTimer(self, singleShot=True, interval=15000)
        self._off.timeout.connect(self.wipe)

    def mark(self, shape: str, x: int, y: int, x2: int, y2: int, text: str) -> None:
        # The engine counts X11's pixels on Linux and points on a Mac; Qt counts points.
        ratio = 1 if MAC else QGuiApplication.primaryScreen().devicePixelRatio()
        area = QGuiApplication.primaryScreen().virtualGeometry()
        self.setGeometry(area)
        off = QPointF(area.topLeft())
        self.marks.append((shape, QPointF(x, y) / ratio - off, QPointF(x2, y2) / ratio - off, text))
        self._off.start()
        self.show()
        self.update()

    def wipe(self) -> None:
        self.marks.clear()
        self.hide()

    def paintEvent(self, _) -> None:
        p = QPainter(self)
        p.setRenderHint(QPainter.RenderHint.Antialiasing)
        for shape, a, b, text in self.marks:
            path, box = QPainterPath(), QRectF(a, b).normalized()
            at = QPointF(box.left(), box.bottom() + 10)
            if shape == "circle":
                path.addEllipse(box)
            elif shape == "highlight":
                path.addRect(box)
            else:  # an arrow that ends at the spot; "point" comes in from the lower right
                tip, tail = (b, a) if shape == "arrow" else (a, a + QPointF(70, 70))
                turn = np.arctan2(tail.y() - tip.y(), tail.x() - tip.x())
                path.moveTo(tail)
                path.lineTo(tip)
                for side in (0.5, -0.5):
                    path.moveTo(tip)
                    path.lineTo(tip + QPointF(24 * np.cos(turn + side), 24 * np.sin(turn + side)))
                at = QPointF(tail.x(), tail.y() + 8)
            for color, width in (("#141620", 9), ("#7a5cff", 5)):
                cap, join = Qt.PenCapStyle.RoundCap, Qt.PenJoinStyle.RoundJoin
                p.strokePath(path, QPen(QColor(color), width, Qt.PenStyle.SolidLine, cap, join))
            if text:
                wrap = int(Qt.TextFlag.TextWordWrap)
                size = QFontMetricsF(p.font()).boundingRect(QRectF(0, 0, 320, 200), wrap, text)
                x = min(max(0, at.x()), self.width() - size.width() - 28)
                y = min(max(0, at.y()), self.height() - size.height() - 20)
                plate(p, QRectF(x + 12, y + 8, size.width() + 2, size.height() + 1), text, wrap)
        p.end()


# ------------------------------------------------------------------ engine
class Engine(QProcess):
    event, died = Signal(dict), Signal(str)

    def __init__(self, parent) -> None:
        super().__init__(parent)
        self._buffer, self._error, self._stopping = b"", "", False
        self.readyReadStandardOutput.connect(self._read)
        self.readyReadStandardError.connect(self._read_error)
        self.finished.connect(lambda *_: None if self._stopping else self.died.emit(self._error))

    def begin(self, s: Settings) -> None:
        self.end()
        self._buffer, self._error, self._stopping = b"", "", False
        args = ["desktop", "--stt", "whisper:small" if s["language"] == "other" else "auto"]
        args += ["--stt-language", "en" if s["language"] == "en" else "auto", "--provider", s["provider"]]
        args += ["--wake=" + s["wake"]] if s["wake"] else []
        args += ["--live"] if s["live"] else []
        # The packaged app is one program: it runs itself as the engine.
        args = ["--engine", *args] if getattr(sys, "frozen", False) else ["-I", "-B", "-m", "orbit.cli", *args]
        env = QProcessEnvironment.systemEnvironment()
        env.insert("PYTHONUTF8", "1")
        for service, _, _, variable, _ in SERVICES:
            if variable and (key := read_key(service)):
                env.insert(variable, key)  # to this one process
        self.setProcessEnvironment(env)
        self.setWorkingDirectory(str(Path.home()))
        self.start(sys.executable, args)
        prefs = {k: s[k] for k in ("effort", "instructions", "full", "only_me")}
        self.send(cmd="prefs", **prefs)

    def send(self, **command) -> None:
        if self.state() != QProcess.ProcessState.NotRunning:
            self.write(json.dumps(command).encode() + b"\n")

    def _read(self) -> None:
        self._buffer += bytes(self.readAllStandardOutput().data())
        *lines, self._buffer = self._buffer.split(b"\n")
        for line in lines:
            try:
                e = json.loads(line)
            except ValueError:
                continue
            if isinstance(e, dict):
                self.event.emit(e)

    def _read_error(self) -> None:
        text = bytes(self.readAllStandardError().data()).decode("utf-8", "replace").strip()
        self._error = text.splitlines()[-1] if text else self._error

    def end(self) -> None:
        if self.state() == QProcess.ProcessState.NotRunning:
            return
        self._stopping = True
        self.send(cmd="quit")
        self.closeWriteChannel()
        if not self.waitForFinished(5000):
            self.kill()
            self.waitForFinished(1000)


# ----------------------------------------------------------------- windows
def button(text: str, act, main: bool = False) -> QPushButton:
    b = QPushButton(text)
    b.clicked.connect(lambda: act())
    if main:
        b.setObjectName("main")
    return b


def label(text: str = "", name: str = "") -> QLabel:
    w = QLabel(text)
    w.setWordWrap(True)
    w.setTextFormat(Qt.TextFormat.PlainText)
    w.setObjectName(name)
    return w


def row(*widgets) -> QHBoxLayout:
    h = QHBoxLayout()
    for w in widgets:
        h.addWidget(w)
    h.addStretch()
    return h


class VoiceDialog(QDialog):
    """Learns the user's voice from a few sentences they read aloud."""

    def __init__(self, engine: Engine, hindi: bool) -> None:
        super().__init__()
        self.engine, self.sentences = engine, BOTH if hindi else ENGLISH
        self.at, self.tries, self.finished_ok = -1, 0, False
        self.setWindowTitle("Teach Orbit your voice")
        self.setMinimumSize(540, 320)
        self.head, self.text, self.hint = label("About one minute", "dim"), label(), label()
        self.text.setStyleSheet("font-size: 21px; font-weight: 600")
        self.text.setText(f"Read {len(self.sentences)} short sentences aloud, so Orbit knows your voice.")
        self.hint.setText(
            "It then listens to you, and not to itself, the TV or other people. The recordings are not kept: only "
            "numbers that describe your voice, on this computer."
        )
        self.meter = QProgressBar(textVisible=False, maximum=100)
        self.go, self.later = button("Start", self._go, main=True), button("Later", self.reject)
        box = QVBoxLayout(self)
        box.setContentsMargins(24, 20, 24, 16)
        for w in (self.head, self.text, self.meter, self.hint):
            box.addWidget(w, 1 if w is self.text else 0)
        box.addLayout(row(self.go, self.later))

    def _go(self) -> None:
        if self.finished_ok:
            self.accept()
            return
        self.go.setEnabled(False)
        if self.at < 0:
            self.hint.setText("Getting ready…")
            self.engine.send(cmd="enroll", step="begin")
        else:
            self._record()

    def _record(self) -> None:
        self.head.setText(f"Sentence {self.at + 1} of {len(self.sentences)}")
        self.text.setText(self.sentences[self.at])
        if not self.tries:
            self.hint.setText("Read it aloud now, the way you usually talk.")
        self.engine.send(cmd="enroll", step="sample", text=self.sentences[self.at], lenient=self.tries >= 2)

    def answer(self, step: str, ok: bool, text: str) -> None:
        self.meter.setValue(0)
        if not ok:
            self.tries += 1
            self.hint.setText(text)
            self.go.setText("Try again")
            again = step != "begin" and self.tries < 3
            self.go.setEnabled(not again)
            if step == "begin":
                self.at = -1
            elif again:
                self._record()  # at once: they are sitting in front of it
            return
        self.tries = 0
        if step == "finish":
            self.finished_ok = True
            self.head.setText("Done")
            self.text.setText("Orbit knows your voice now.")
            self.hint.setText("It answers only to you. You can change that in Settings. Anyone can still say “stop”.")
            self.go.setText("Finish")
            self.go.setEnabled(True)
            self.later.hide()
            return
        self.at += 1
        if self.at < len(self.sentences):
            self._record()
        else:
            self.hint.setText("Saving…")
            self.engine.send(cmd="enroll", step="finish")


class SettingsDialog(QDialog):
    def __init__(self, app: App) -> None:
        super().__init__()
        self.app, s = app, app.settings
        self.setWindowTitle("Orbit Settings")
        self.setMinimumSize(560, 600)
        page = QWidget()
        form = QFormLayout(page)
        form.setFieldGrowthPolicy(QFormLayout.FieldGrowthPolicy.AllNonFixedFieldsGrow)
        form.setVerticalSpacing(12)
        form.setContentsMargins(10, 10, 18, 10)
        if s["live"] is None:
            form.addRow(label("Welcome to Orbit", "title"))
            form.addRow(
                label(
                    "Say what you want, and Orbit does it on this computer. It looks at the screen only while it works "
                    "on a request, and sends that picture to the AI you choose. Press Esc twice, or say “stop”, to "
                    "stop it at any time."
                )
            )
            if MAC:
                form.addRow(
                    label(
                        "macOS will ask you to allow Orbit under Privacy & Security: Microphone, Screen Recording, "
                        "Accessibility and Input Monitoring. Quit and open Orbit again after allowing them.",
                        "dim",
                    )
                )
        self.service, self.model, self.key = QComboBox(), QComboBox(editable=True), QLineEdit()
        self.key.setEchoMode(QLineEdit.EchoMode.Password)
        for id_, name, *_ in SERVICES:
            self.service.addItem(name, id_)
        self.state = label("Checking…", "dim")
        self.state.setSizePolicy(QSizePolicy.Policy.Preferred, QSizePolicy.Policy.Fixed)
        self.state.setWordWrap(False)  # in a form, a label that wraps asks for far too much height
        self.sign_in = button("Sign in", lambda: self._account("sign_in"))
        self.sign_out = button("Sign out", self._sign_out)
        self.get_key = button("Get a key", lambda: QDesktopServices.openUrl(QUrl(self._chosen()[4])))
        form.addRow("AI", self.service)
        form.addRow("Model", self.model)
        form.addRow("Key", self.key)
        form.addRow("", self.state)
        form.addRow("", row(self.sign_in, self.sign_out, self.get_key))
        self.effort = self._choice(s["effort"], low="Quick", medium="Careful", high="Very careful, slower")
        form.addRow("Thinking", self.effort)
        self.language = self._choice(
            s["language"], auto="Hindi and English", en="English", other="Any language (slower)"
        )
        form.addRow("You speak", self.language)
        self.hands = self._check("Listen all the time for the wake word", s["hands_free"])
        self.wake = QLineEdit("" if s["wake"] == "*" else s["wake"], placeholderText="Orbit")
        self.anything = self._check("No wake word: answer anything I say", s["wake"] == "*")
        form.addRow("", self.hands)
        form.addRow("Wake word", self.wake)
        form.addRow("", self.anything)
        self.voice = QComboBox()
        self.voices(app.natural)
        form.addRow("Orbit's voice", self.voice)
        self.speak = self._choice(
            s["speak"], needed="When there is something to say", always="Every reply", never="Never read replies aloud"
        )
        form.addRow("Read aloud", self.speak)
        self.only_me = self._check("Answer only to my voice", s["only_me"])
        self.forget = button("Delete my voice", lambda: app.engine.send(cmd="enroll", step="forget"))
        self.teach = button("Record my voice", app.teach)
        form.addRow("", self.only_me)
        form.addRow("", row(self.teach, self.forget))
        self.instructions = QPlainTextEdit(s["instructions"])
        self.instructions.setMaximumHeight(80)
        form.addRow("Your instructions", self.instructions)
        self.live = self._check("Let Orbit click and type on this computer", s["live"] is not False)
        self.full = self._check("Full access: never ask for permission", s["full"])
        form.addRow("", self.live)
        form.addRow("", self.full)
        scroll = QScrollArea(widgetResizable=True, frameShape=QFrame.Shape.NoFrame)
        scroll.setWidget(page)
        box = QVBoxLayout(self)
        box.addWidget(scroll)
        box.addLayout(row(button("Save", self._save, main=True), button("Cancel", self.reject)))
        id_, _, model = s["provider"].partition(":")
        self.service.setCurrentIndex(max(0, self.service.findData(id_)))
        self.service.currentIndexChanged.connect(lambda: self._show(self._chosen()[2][0] if self._chosen()[2] else ""))
        self._show(model)
        self.knows_you()

    @staticmethod
    def _choice(now: str, **choices: str) -> QComboBox:
        c = QComboBox()
        for id_, text in choices.items():
            c.addItem(text, id_)
        c.setCurrentIndex(max(0, c.findData(now)))
        return c

    @staticmethod
    def _check(text: str, on: bool) -> QCheckBox:
        c = QCheckBox(text)
        c.setChecked(bool(on))
        return c

    def _chosen(self) -> tuple:
        return SERVICES[self.service.currentIndex()]

    def _show(self, model: str) -> None:
        id_, _, models, variable, _ = self._chosen()
        self.model.clear()
        self.model.addItems(models)
        self.model.setCurrentText(model)
        saved = bool(variable) and bool(read_key(id_))
        self.key.setEnabled(bool(variable))
        self.key.setText("")
        self.key.setPlaceholderText(
            "Saved. Paste a new one to replace it" if saved else "Paste it here" if variable else "Not needed"
        )
        plan = id_ in PLANS
        self.sign_in.setVisible(plan)
        self.sign_in.setText(f"Sign in with {PLANS.get(id_, '')}")
        self.sign_out.setVisible(saved)
        self.sign_out.setText("Remove key" if saved else "Sign out")
        self.get_key.setVisible(bool(variable))
        self.state.setVisible(plan)
        self.state.setText("Checking…")
        if plan:
            self._account("account")

    def _account(self, what: str) -> None:
        self.app.engine.send(cmd=what, vendor=self._chosen()[0])
        if what == "sign_in":
            self.state.setText("Follow the window and the browser page that open…")

    def account(self, service: str, installed: bool, plan: str) -> None:
        if service != self._chosen()[0]:
            return
        missing = (
            "Not signed in." if installed else f"The program that signs in to {PLANS[service]} is not installed yet."
        )
        self.state.setText(f"Signed in: {plan}" if plan else missing)
        self.sign_out.setVisible(bool(plan))
        self.sign_in.setVisible(not plan)

    def _sign_out(self) -> None:
        id_ = self._chosen()[0]
        if id_ not in PLANS:
            write_key(id_, "")
            self._show(self.model.currentText())
            return
        ask = f"Sign out of {PLANS[id_]}? Everything on this computer that uses this sign-in is signed out too."
        if QMessageBox.question(self, "Orbit", ask) == QMessageBox.StandardButton.Yes:
            self._account("sign_out")

    def voices(self, names: list[str]) -> None:
        self.voice.clear()
        self.voice.addItems(names or ["The computer's own voice"])
        self.voice.setCurrentText(self.app.settings["voice"])

    def knows_you(self) -> None:
        self.teach.setEnabled(self.app.can_know_you)
        self.only_me.setEnabled(self.app.knows_you)
        self.forget.setVisible(self.app.knows_you)

    def _save(self) -> None:
        s, (id_, _, _, variable, _) = self.app.settings, self._chosen()
        model, key = self.model.currentText().strip(), self.key.text().strip()
        if not model:
            self.state.setVisible(True)
            self.state.setText("Type the name of the model, such as qwen3-vl:4b.")
            return
        if variable and key:
            try:
                write_key(id_, key)
            except Exception as exc:  # keyring's own errors, and those of the store behind it
                QMessageBox.warning(self, "Orbit", f"The key was not saved: {exc}")
                return
        s.update(
            provider=f"{id_}:{model}",
            effort=self.effort.currentData(),
            language=self.language.currentData(),
            hands_free=self.hands.isChecked(),
            wake="*" if self.anything.isChecked() else self.wake.text().strip(),
            voice=self.voice.currentText() if self.app.natural else s["voice"],
            speak=self.speak.currentData(),
            only_me=self.only_me.isChecked(),
            instructions=self.instructions.toPlainText().strip()[:2000],
            live=self.live.isChecked(),
            full=self.full.isChecked(),
        )
        s.save()
        self.accept()


class Panel(QWidget):
    """What was said, a box to type in, and Orbit's questions."""

    def __init__(self, app: App) -> None:
        super().__init__(None, floating())
        self.setWindowTitle("Orbit")
        self.setAttribute(Qt.WidgetAttribute.WA_MacAlwaysShowToolWindow)
        self.setFixedSize(380, 330)
        frame = QFrame(objectName="panel")
        outer = QVBoxLayout(self)
        outer.setContentsMargins(0, 0, 0, 0)
        outer.addWidget(frame)
        box = QVBoxLayout(frame)
        box.setContentsMargins(18, 14, 18, 14)
        self.title, self.text = label("Starting…", "title"), label()
        top = QHBoxLayout()
        top.addWidget(self.title, 1)
        top.addWidget(button("Settings", app.open_settings))
        top.addWidget(button("Close", self.hide))
        box.addLayout(top)
        self.text.setAlignment(Qt.AlignmentFlag.AlignTop)
        self.text.setTextInteractionFlags(Qt.TextInteractionFlag.TextSelectableByMouse)
        scroll = QScrollArea(widgetResizable=True, frameShape=QFrame.Shape.NoFrame)
        scroll.setWidget(self.text)
        box.addWidget(scroll, 1)
        self.yes = button("Allow", lambda: app.answer(True), main=True)
        self.no = button("Don't", lambda: app.answer(False))
        self.ask = QLineEdit(placeholderText="Or type what you want")
        self.ask.returnPressed.connect(app.typed)
        self.setup = button("", app.set_up, main=True)
        self.talk = button("Talk", app.talk, main=True)
        self.hands = QCheckBox("Listen for the wake word")
        self.hands.clicked.connect(app.hands_free)
        for w in (self.yes, self.no, self.setup, self.talk, self.ask, self.hands):
            box.addWidget(w)
        self.setup.hide()
        self.confirm(False)

    def confirm(self, on: bool) -> None:
        for w in (self.yes, self.no):
            w.setVisible(on)
        for w in (self.talk, self.ask, self.hands):
            w.setVisible(not on)
        self.setup.setVisible(not on and bool(self.setup.text()))

    def busy(self, on: bool) -> None:
        self.talk.setText("Stop" if on else "Talk")
        self.talk.setProperty("busy", on)
        self.talk.style().polish(self.talk)


# --------------------------------------------------------------------- app
def cut(s: str, n: int) -> str:
    return s if len(s) <= n else s[:n] + "… (cut)"


class App:
    def __init__(self) -> None:
        self.settings = Settings()
        self.ready = self.voice = self.busy = self.resting = self.speaking = self.reopen = False
        self.knows_you = self.can_know_you = False
        self.natural: list[str] = []
        self.need, self.confirm_id, self.speech_id = "", 0, 0
        self.form: SettingsDialog | None = None
        self.lesson: VoiceDialog | None = None
        self.orb, self.guide, self.panel = Orb(), Guide(), Panel(self)
        self.engine = Engine(self.orb)
        self.engine.event.connect(self.on_event)
        self.engine.died.connect(self.on_died)
        self.plain = QProcess(self.orb)  # the computer's own voice, until the natural one is here
        self.plain.finished.connect(lambda *_: self.stop_talking())
        self.menu = QMenu()
        for text, act in (
            ("Open or close the panel", self.toggle),
            ("Stop what Orbit is doing", lambda: self.engine.send(cmd="stop")),
            ("Teach Orbit my voice", self.teach),
            ("Settings", self.open_settings),
            ("Look for a new version", lambda: QDesktopServices.openUrl(QUrl(RELEASES))),
            ("Quit Orbit", self.quit),
        ):
            action = QAction(text, self.menu)
            action.triggered.connect(lambda _=False, act=act: act())
            self.menu.addAction(action)
        self.tray = QSystemTrayIcon(icon())
        self.tray.setToolTip("Orbit")
        self.tray.setContextMenu(self.menu)
        self.tray.show()
        self.orb.setContextMenuPolicy(Qt.ContextMenuPolicy.CustomContextMenu)
        self.orb.customContextMenuRequested.connect(lambda _: self.menu.popup(QCursor.pos()))
        self.orb.tapped.connect(self.talk)
        self.orb.opened.connect(self.toggle)
        area = QGuiApplication.primaryScreen().availableGeometry()
        self.orb.move(area.right() - Orb.W, area.bottom() - Orb.H)
        self.panel.move(area.right() - 400, area.bottom() - 480)
        self.orb.show()
        self.start()
        if self.settings["live"] is None:
            QTimer.singleShot(300, self.open_settings)

    # ------------------------------------------------------------- window
    def toggle(self) -> None:
        if self.panel.isVisible():
            self.panel.hide()
        else:
            self.panel.show()
            self.panel.activateWindow()
            self.panel.ask.setFocus()

    def open_settings(self) -> None:
        if self.form is not None:
            self.form.raise_()
            return
        self.form = SettingsDialog(self)
        self.form.activateWindow()
        saved = self.form.exec()
        self.form = None
        if saved:
            self.start()
        elif self.settings["live"] is None:
            self.orb.say("Practice mode until you finish the setup. Double tap me.", 10)

    def set_up(self) -> None:
        service = self.settings["provider"].split(":")[0]
        if service in PLANS:
            self.panel.setup.setEnabled(False)
            self.engine.send(cmd="sign_in", vendor=service)
        else:
            self.open_settings()

    def teach(self) -> None:
        if not self.can_know_you or self.lesson is not None:
            return
        self.settings["voice_asked"] = True
        self.settings.save()
        self.lesson = VoiceDialog(self.engine, self.settings["language"] != "en")
        self.lesson.exec()
        if not self.lesson.finished_ok:
            self.engine.send(cmd="enroll", step="cancel")
        self.lesson = None

    def quit(self) -> None:
        self.orb.hide()
        self.panel.hide()
        self.plain.kill()
        self.engine.end()
        QApplication.quit()

    # ----------------------------------------------------------- talking
    @property
    def idle(self) -> str:
        return "off" if self.resting else "idle"

    def talk_back(self, text: str) -> None:
        if self.settings["speak"] == "never" or not text:
            return
        self.speaking = True
        self.orb.set("speaking")
        self.engine.send(cmd="speaking", on=True)
        if self.natural:
            self.speech_id += 1
            self.engine.send(cmd="speak", id=self.speech_id, text=text, voice=self.settings["voice"])
            return
        program = "/usr/bin/say" if MAC else shutil.which("spd-say")
        if program:
            self.plain.start(program, ["--", text] if MAC else ["--wait", "--", text])
        else:
            self.stop_talking()

    def stop_talking(self) -> None:
        if not self.speaking:
            return
        self.speaking = False
        self.plain.kill()
        self.engine.send(cmd="hush")
        if not self.busy:
            self.orb.set(self.idle)
        self.engine.send(cmd="speaking", on=False)

    def next_voice(self) -> None:
        say = "The natural voices are still on their way. Ask me again in a few minutes."
        if self.natural:
            at = self.natural.index(self.settings["voice"]) if self.settings["voice"] in self.natural else 0
            self.settings["voice"] = self.natural[(at + 1) % len(self.natural)]
            self.settings.save()
            say = "How is this voice? Say “change your voice” for the next one."
        self.show_text(say, 10)
        self.talk_back(say)

    def talk(self) -> None:
        if self.busy:
            self.engine.send(cmd="stop")
            return
        self.stop_talking()
        if self.voice:
            self.busy = True
            self.engine.send(cmd="listen", hold=False)
        else:
            self.toggle()

    def typed(self) -> None:
        text = self.panel.ask.text().strip()
        if not text or not self.ready:
            return
        self.panel.ask.clear()
        self.stop_talking()
        self.busy = self.reopen = True
        self.panel.hide()  # requests act on the app behind it
        QTimer.singleShot(250, lambda: self.engine.send(cmd="text", text=text))

    def hands_free(self) -> None:
        self.settings["hands_free"] = self.panel.hands.isChecked()
        self.settings.save()
        self.engine.send(cmd="handsfree", on=self.settings["hands_free"])

    def answer(self, yes: bool) -> None:
        self.panel.confirm(False)
        self.stop_talking()
        self.engine.send(cmd="confirm", id=self.confirm_id, yes=yes)

    # ------------------------------------------------------------- engine
    def start(self) -> None:
        self.stop_talking()
        self.ready = self.voice = self.busy = self.resting = False
        self.panel.setup.setText("")
        self.panel.setup.setEnabled(True)
        self.panel.confirm(False)
        self.panel.title.setText("Starting…")
        self.orb.set("off")
        self.orb.say("Waking up…")
        self.engine.begin(self.settings)

    def on_died(self, error: str) -> None:
        self.ready = self.voice = self.busy = False
        self.panel.title.setText("Orbit's engine stopped")
        self.panel.text.setText(error or "Open Settings and press Save to start it again.")
        self.orb.set("off")
        self.orb.say("Orbit stopped. Double tap for details.")

    def show_text(self, text: str, seconds: float = 0) -> None:
        self.panel.text.setText(text)
        self.orb.say(text, seconds)

    def working(self, title: str, state: str) -> None:
        self.busy, self.resting = True, False
        self.panel.title.setText(title)
        self.panel.busy(True)
        self.orb.set(state)

    def on_event(self, e: dict) -> None:
        if act := getattr(self, "on_" + str(e.get("event")), None):
            act(e)

    def on_loading(self, e: dict) -> None:
        if text := e.get("text"):
            self.orb.say(f"{text} You can type meanwhile.")

    def on_ready(self, e: dict) -> None:
        self.ready, self.voice = True, e["voice"]
        self.knows_you, self.can_know_you = e["knows_you"], e["can_know_you"] and e["voice"]
        self.on_voices(e)
        self.need = e["setup"]
        name = PLANS.get(self.settings["provider"].split(":")[0], "your AI")
        self.panel.setup.setText(
            "" if not self.need else "Add your key" if self.need == "key" else f"Sign in with {name}"
        )
        self.panel.confirm(False)
        self.panel.title.setText("Ready" if e["live"] else "Practice mode")
        hands = self.voice and e["local"]
        self.panel.hands.setEnabled(hands)
        if self.form:
            self.form.knows_you()
        self.orb.set("idle")
        wake = self.settings["wake"]
        if self.need:
            hint = f"Double tap to set up {name}."
        elif not e["model"]:
            hint = "Simple commands only. Double tap to see why."
        elif not self.voice:
            hint = "Voice is off. Double tap to type."
        elif not self.settings["hands_free"]:
            hint = "Tap me once, then just talk."
        else:
            hint = "I'm listening. Just speak." if wake == "*" else f"Say “{wake or 'Hey Orbit'}…”"
        self.orb.say(hint, 10)
        if hands and self.settings["hands_free"]:
            self.engine.send(cmd="handsfree", on=True)
        asked = self.settings["voice_asked"] or self.settings["live"] is None
        if self.can_know_you and not self.knows_you and not asked and not self.form:
            QTimer.singleShot(0, self.teach)  # once, right after the setup

    def on_voices(self, e: dict) -> None:
        self.natural = list(e["voices"])
        if self.form:
            self.form.voices(self.natural)

    def on_listening(self, _) -> None:
        self.working("Listening…", "listening")
        self.show_text("Speak now.")

    def on_wake(self, e: dict) -> None:
        self.stop_talking()  # the user cut in
        self.resting = False
        self.orb.set("listening")
        self.panel.title.setText("Go on, I'm listening" if e.get("follow") else "Yes?")
        if not e.get("follow"):
            self.orb.say("Yes?")

    def on_rest(self, e: dict) -> None:
        self.resting = True
        name = self.settings["wake"] if self.settings["wake"] not in ("", "*") else "Orbit"
        paused = e.get("paused")
        self.panel.title.setText("Paused" if paused else "Resting")
        self.show_text(f"Say “{name}, continue” to go on." if paused else f"Say “{name}” when you need me.", 5)
        if not self.busy:
            self.orb.set("off")

    def on_level(self, e: dict) -> None:
        self.orb.target = float(e["v"])
        if self.lesson:
            self.lesson.meter.setValue(int(e["v"] * 100))

    def on_enroll(self, e: dict) -> None:
        self.knows_you = bool(e.get("knows_you", self.knows_you))
        if self.form:
            self.form.knows_you()
        if self.lesson:
            self.lesson.answer(str(e.get("step")), e.get("ok") is True, str(e.get("text") or ""))

    def on_not_you(self, _) -> None:
        self.orb.say("That did not sound like you. I answer only to your voice; Settings changes that.", 6)

    def on_processing(self, _) -> None:
        self.working("Understanding…", "thinking")
        self.orb.say("")

    def on_heard(self, e: dict) -> None:
        self.working("Heard", "thinking")
        self.show_text(f"“{e['text']}”")

    def on_show(self, e: dict) -> None:
        if e["shape"] == "clear":
            self.guide.wipe()
        else:
            self.guide.mark(e["shape"], e["x"], e["y"], e["x2"], e["y2"], e["label"])

    def on_working(self, e: dict) -> None:
        self.guide.wipe()
        self.working("Working…" if e.get("planned") else "Doing it…", "acting")
        self.reopen |= self.panel.isVisible()  # out of the way of Orbit's own clicks
        self.panel.hide()

    def on_say(self, e: dict) -> None:
        self.show_text(e["text"])

    def on_confirm(self, e: dict) -> None:
        self.confirm_id = e["id"]
        self.panel.title.setText("Allow this?")
        where = f"\nIn: {cut(e['window'], 60)}" if e["window"] else ""
        self.panel.text.setText(f"{cut(e['action'], 160)}\nWhy it asks: {cut(e['reason'], 60)}{where}")
        self.panel.confirm(True)
        self.orb.set("asking")
        self.orb.say("")
        self.panel.show()
        self.talk_back("I need your permission. Please check the panel.")

    def on_confirm_closed(self, _) -> None:
        self.panel.confirm(False)
        if self.busy:
            self.panel.title.setText("Working…")
            self.panel.hide()
            self.orb.set("acting")

    def on_handsfree(self, e: dict) -> None:
        self.panel.hands.setChecked(e["on"])

    def on_account(self, e: dict) -> None:
        if self.form:
            self.form.account(e["vendor"], e["installed"], e["plan"])

    def on_signed_in(self, e: dict) -> None:
        self.panel.setup.setEnabled(True)
        if not e["ok"]:
            self.show_text(e["message"], 10)
        if self.form:
            self.engine.send(cmd="account", vendor=e["vendor"])
            if not e["ok"]:
                self.form.state.setText(e["message"])
        elif e["ok"]:
            self.start()

    def on_signed_out(self, e: dict) -> None:
        self.show_text(e["message"] or "Signed out.", 8)
        if self.form:
            self.engine.send(cmd="account", vendor=e["vendor"])

    def on_spoken(self, e: dict) -> None:
        if e["id"] == self.speech_id:
            self.stop_talking()

    def on_quit_app(self, _) -> None:
        QTimer.singleShot(0, self.quit)

    def on_change_voice(self, _) -> None:
        self.next_voice()

    def on_result(self, e: dict) -> None:
        if not (text := e.get("text")):
            return
        self.show_text(text, min(15, max(4, len(text) / 12)))
        if e.get("status") not in ("silence", "stopped") and (self.settings["speak"] == "always" or not e.get("quiet")):
            self.talk_back(text)

    def on_error(self, e: dict) -> None:
        self.show_text(e["message"], 12)

    def on_idle(self, _) -> None:
        self.busy = False
        self.panel.busy(False)
        self.panel.confirm(False)
        self.panel.title.setText("Ready" if self.settings["live"] else "Practice mode")
        self.orb.set("speaking" if self.speaking else self.idle)
        if self.reopen:
            self.reopen = False
            self.panel.show()


def icon() -> QIcon:
    size = 256
    pixels = ball(size, 100, 5.0, 0.75, 0.0, 0.0, 0.0)
    return QIcon(
        QPixmap.fromImage(QImage(pixels.data, size, size, size * 4, QImage.Format.Format_ARGB32_Premultiplied))
    )


def main() -> int:
    if sys.platform.startswith("linux") and os.environ.get("DISPLAY"):
        # On Wayland too: only as an X11 window may the orb choose its place.
        os.environ.setdefault("QT_QPA_PLATFORM", "xcb")
    qt = QApplication(sys.argv[:1])
    qt.setApplicationName("Orbit")
    qt.setQuitOnLastWindowClosed(False)
    qt.setStyleSheet(STYLE)
    qt.setWindowIcon(icon())
    if MAC:
        from AppKit import NSApplication

        NSApplication.sharedApplication().setActivationPolicy_(1)  # no Dock icon: the orb and the menu bar are enough
    app = App()
    qt.aboutToQuit.connect(app.engine.end)
    return qt.exec()


if __name__ == "__main__":
    sys.exit(main())
