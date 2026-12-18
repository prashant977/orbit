"""Windows and apps on macOS. A name that matches nothing is an error: it is
never passed to a shell, so a spoken name can only start something installed."""

from __future__ import annotations

import subprocess
import time
from pathlib import Path

from ..open_links import SCHEME, instant_link, link_error
from .open_win import ALIASES, best_match, clean_name, window_for

FOLDERS = {
    "downloads": "Downloads", "documents": "Documents", "my documents": "Documents", "desktop": "Desktop",
    "pictures": "Pictures", "photos folder": "Pictures", "music": "Music", "videos": "Movies", "movies": "Movies",
    "recycle bin": ".Trash", "trash": ".Trash",
}  # fmt: skip
MAC_ALIASES = {
    **ALIASES, "files": "finder", "explorer": "finder", "file explorer": "finder", "browser": "safari",
    "notepad": "textedit", "cmd": "terminal", "command prompt": "terminal", "powershell": "terminal",
    "camera": "photo booth", "settings": "system settings", "snipping tool": "screenshot", "paint": "preview",
}  # fmt: skip
WHERE = ("/Applications", "/System/Applications", "/Applications/Utilities", "/System/Applications/Utilities")


def _listed() -> list[dict]:
    """The windows on the screen, front to back."""
    import Quartz as Q

    shown = Q.CGWindowListCopyWindowInfo(
        Q.kCGWindowListOptionOnScreenOnly | Q.kCGWindowListExcludeDesktopElements, Q.kCGNullWindowID
    )
    return [w for w in shown or [] if w.get("kCGWindowLayer") == 0 and w.get("kCGWindowAlpha", 1) > 0]


def _title(w: dict) -> str:
    app, name = w.get("kCGWindowOwnerName") or "", w.get("kCGWindowName") or ""
    return f"{name} - {app}" if name and name != app else app


def foreground() -> int:
    listed = _listed()
    return int(listed[0]["kCGWindowNumber"]) if listed else 0


def window_title(window: int) -> str:
    """ "Title - App". The title needs the Screen Recording permission; the app does not."""
    return next((_title(w) for w in _listed() if w["kCGWindowNumber"] == window), "")


def windows() -> list[tuple[int, str]]:
    return [(int(w["kCGWindowNumber"]), t) for w in _listed() if (t := _title(w))]


def _pid(window: int) -> int:
    return next((int(w["kCGWindowOwnerPID"]) for w in _listed() if w["kCGWindowNumber"] == window), 0)


def activate(window: int, wait_s: float = 1.0) -> bool:
    """Bring a window's app to the front; True once it is read back there."""
    from AppKit import NSRunningApplication

    pid = _pid(window)
    app = NSRunningApplication.runningApplicationWithProcessIdentifier_(pid) if pid else None
    if app is None:
        return False
    app.activateWithOptions_(2)  # also when another app is active
    end = time.monotonic() + wait_s
    while _pid(foreground()) != pid:
        if time.monotonic() > end:
            return False
        time.sleep(0.03)
    return True


def window_op(op: str) -> None:
    import ApplicationServices as A

    pid = _pid(foreground())
    if not pid:
        raise RuntimeError("no window is in front")
    err, window = A.AXUIElementCopyAttributeValue(A.AXUIElementCreateApplication(pid), "AXFocusedWindow", None)
    if err or window is None:
        raise RuntimeError("macOS did not let Orbit change that window (allow Orbit under Accessibility)")
    if op == "minimize":
        err = A.AXUIElementSetAttributeValue(window, "AXMinimized", True)
    else:  # the green button's zoom makes it large, and small again
        err, button = A.AXUIElementCopyAttributeValue(window, "AXZoomButton", None)
        err = err or A.AXUIElementPerformAction(button, "AXPress")
    if err:
        raise RuntimeError("that window cannot be changed this way")


def installed_apps() -> dict[str, str]:
    found = {"Finder": "/System/Library/CoreServices/Finder.app"}
    for where in (*WHERE, Path.home() / "Applications"):
        for p in sorted(Path(where).glob("*.app")):
            found.setdefault(p.stem, str(p))
    return found


def _open(*args: str) -> None:
    subprocess.run(["/usr/bin/open", *args], check=True, timeout=20, capture_output=True)


class Opener:
    def __init__(self, apps: dict[str, str] | None = None):
        self._apps = apps

    def preload(self) -> None:
        """The folders are read when asked: it takes no time."""

    def __call__(self, name: str) -> str:
        """Open `name`; returns what was opened. Raises with a plain reason."""
        name = name.strip()
        link = name if SCHEME.match(name) else instant_link(name)
        if link:
            if error := link_error(link):
                raise RuntimeError(error)
            _open(link)
            return link
        key = clean_name(name)
        if key in FOLDERS:
            _open(str(Path.home() / FOLDERS[key]))
            return key
        apps = self._apps or installed_apps()
        match = best_match(name, list(apps), MAC_ALIASES)
        if match is None:
            raise RuntimeError(f'no app or folder named "{name}" on this Mac')
        _open("-a", apps[match])  # switches to it when it runs already
        end = time.monotonic() + 4.0
        while time.monotonic() < end and window_for(match, windows()[:1]) is None:
            time.sleep(0.05)
        return match
