"""Windows and apps on a Linux desktop: X11 for the windows, the app menu's
.desktop files for the apps. A name that matches nothing is an error: it is
never passed to a shell, so a spoken name can only start something installed.

On a Wayland session no program may see or move another's windows, so there
foreground() is 0, windows() is empty, and apps and links still open."""

from __future__ import annotations

import configparser
import os
import shutil
import subprocess
import time
from pathlib import Path

from ..open_links import SCHEME, instant_link, link_error
from .open_win import ALIASES, best_match, clean_name, window_for
from .x11 import connect, wayland

FOLDERS = {
    "downloads": "DOWNLOAD", "documents": "DOCUMENTS", "my documents": "DOCUMENTS", "desktop": "DESKTOP",
    "pictures": "PICTURES", "photos folder": "PICTURES", "music": "MUSIC", "videos": "VIDEOS",
}  # fmt: skip
LINUX_ALIASES = {
    **ALIASES, "files": "files", "explorer": "files", "file explorer": "files", "file manager": "files",
    "notepad": "text editor", "cmd": "terminal", "command prompt": "terminal", "powershell": "terminal",
    "browser": "firefox", "camera": "cheese", "edge": "microsoft edge",
}  # fmt: skip


def foreground() -> int:
    if wayland() or not os.environ.get("DISPLAY"):
        return 0
    d = connect()
    got = d.screen().root.get_full_property(d.intern_atom("_NET_ACTIVE_WINDOW"), 0)
    return int(got.value[0]) if got and len(got.value) else 0


def window_title(window: int) -> str:
    """ "Title - App", as on Windows, so the app is always what follows the last dash."""
    from Xlib.error import XError

    d = connect()
    try:
        w = d.create_resource_object("window", window)
        got = w.get_full_property(d.intern_atom("_NET_WM_NAME"), 0)
        title = got.value.decode("utf-8", "replace") if got else (w.get_wm_name() or "")
        kind = w.get_wm_class()
    except XError:
        return ""  # it closed meanwhile
    app = kind[1].removeprefix("org.gnome.").replace("-", " ") if kind else ""
    if not title or not app or clean_name(title).endswith(clean_name(app)):
        return title
    return f"{title} - {app}"


def windows() -> list[tuple[int, str]]:
    """Titled app windows, front to back."""
    if wayland():
        return []
    d = connect()
    got = d.screen().root.get_full_property(d.intern_atom("_NET_CLIENT_LIST_STACKING"), 0)
    return [(int(w), t) for w in reversed(got.value if got else []) if (t := window_title(int(w)))]


def _tell(window: int, message: str, *data: int) -> None:
    """Ask the window manager, the way a taskbar does."""
    from Xlib import X
    from Xlib.protocol import event

    d = connect()
    w = d.create_resource_object("window", window)
    data = (*data, *(0,) * (5 - len(data)))
    e = event.ClientMessage(window=w, client_type=d.intern_atom(message), data=(32, data))
    d.screen().root.send_event(e, event_mask=X.SubstructureRedirectMask | X.SubstructureNotifyMask)
    d.flush()


def activate(window: int, wait_s: float = 1.0) -> bool:
    """Bring a window to the front; True once it is read back there."""
    _tell(window, "_NET_ACTIVE_WINDOW", 2)
    end = time.monotonic() + wait_s
    while foreground() != window:
        if time.monotonic() > end:
            return False
        time.sleep(0.03)
    return True


def window_op(op: str) -> None:
    window = foreground()
    if not window:
        raise RuntimeError("no window is in front")
    if op == "minimize":
        _tell(window, "WM_CHANGE_STATE", 3)
        return
    d = connect()
    both = [d.intern_atom(f"_NET_WM_STATE_MAXIMIZED_{a}") for a in ("HORZ", "VERT")]
    _tell(window, "_NET_WM_STATE", int(op == "maximize"), *both, 2)


def menu_apps() -> dict[str, str]:
    """{name in the app menu: its .desktop file}."""
    roots = [os.environ.get("XDG_DATA_HOME") or str(Path.home() / ".local/share")]
    roots += (os.environ.get("XDG_DATA_DIRS") or "/usr/local/share:/usr/share").split(":")
    roots += ["/var/lib/snapd/desktop", "/var/lib/flatpak/exports/share"]
    found: dict[str, str] = {}
    for root in dict.fromkeys(roots):
        for f in sorted(Path(root, "applications").glob("*.desktop")):
            entry = configparser.RawConfigParser(strict=False, interpolation=None, delimiters=("=",))
            try:
                entry.read(f, encoding="utf-8")
                e = entry["Desktop Entry"]
            except (OSError, KeyError, configparser.Error, UnicodeDecodeError):
                continue
            if e.get("Type") == "Application" and "true" not in (e.get("NoDisplay"), e.get("Hidden")) and e.get("Name"):
                found.setdefault(e["Name"], str(f))
    return found


def _start(*argv: str) -> None:
    subprocess.Popen(
        argv, stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, start_new_session=True
    )


class Opener:
    def __init__(self, apps: dict[str, str] | None = None):
        self._apps = apps

    def preload(self) -> None:
        """Reading the menu takes a few hundredths of a second: done when asked."""

    def __call__(self, name: str) -> str:
        """Open `name`; returns what was opened. Raises with a plain reason."""
        name = name.strip()
        link = name if SCHEME.match(name) else instant_link(name)
        if link:
            if error := link_error(link):
                raise RuntimeError(error)
            _start("xdg-open", link)
            return link
        key = clean_name(name)
        if key in FOLDERS:
            _start("xdg-open", str(user_folder(FOLDERS[key])))
            return key
        apps = self._apps or menu_apps()
        match = best_match(name, list(apps), LINUX_ALIASES)
        if match is None:
            raise RuntimeError(f'no app or folder named "{name}" in the app menu')
        window = window_for(match, windows())
        if window is None or not activate(window):
            before = foreground()
            if shutil.which("gio"):
                _start("gio", "launch", apps[match])
            else:
                _start("gtk-launch", Path(apps[match]).stem)
            end = time.monotonic() + 4.0
            while before and time.monotonic() < end and foreground() == before:
                time.sleep(0.05)
        return match


def user_folder(kind: str) -> Path:
    """Where this user keeps it: the name is in their language."""
    plain = {"DOWNLOAD": "Downloads"}.get(kind, kind.capitalize())
    try:
        out = subprocess.run(["xdg-user-dir", kind], capture_output=True, text=True, timeout=5).stdout.strip()
    except (OSError, subprocess.SubprocessError):
        out = ""
    return Path(out) if out and Path(out) != Path.home() else Path.home() / plain
