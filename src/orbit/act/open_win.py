"""Open or switch to apps, folders and web links by name on Windows.

Names are looked up in the Start menu (Get-StartApps lists desktop and Store
apps alike) and in a fixed list of user folders. A name that matches nothing
is an error: it is never passed to a shell or run as a path, so a spoken or
model-written name can only start something already in the Start menu.
"""

from __future__ import annotations

import ctypes
import difflib
import json
import os
import re
import subprocess
import threading
import time
from ctypes import wintypes

from .._win32 import OUR_TAG
from ..open_links import SCHEME, instant_link, link_error

FOLDERS = {
    "downloads": "shell:Downloads",
    "documents": "shell:Personal",
    "my documents": "shell:Personal",
    "desktop": "shell:Desktop",
    "pictures": "shell:My Pictures",
    "photos folder": "shell:My Pictures",
    "music": "shell:My Music",
    "videos": "shell:My Video",
    "recycle bin": "shell:RecycleBinFolder",
    "this pc": "shell:MyComputerFolder",
    "my computer": "shell:MyComputerFolder",
}
# What people say -> the Start menu's English name.
ALIASES = {
    "chrome": "google chrome",
    "edge": "microsoft edge",
    "browser": "microsoft edge",
    "vs code": "visual studio code",
    "vscode": "visual studio code",
    "explorer": "file explorer",
    "files": "file explorer",
    "cmd": "command prompt",
    "calc": "calculator",
    "snipping": "snipping tool",
    "windows settings": "settings",
    "powershell": "windows powershell",
}
CREATE_NO_WINDOW = 0x08000000
SW_MINIMIZE, SW_MAXIMIZE, SW_RESTORE = 6, 3, 9


def clean_name(name: str) -> str:
    name = re.sub(r"\.exe$", "", " ".join(name.split()).strip(" .\"'").lower())
    return re.sub(r"^(?:the|my)\s+|\s+(?:app|application|program|folder)$", "", name).strip()


def best_match(name: str, names: list[str], aliases: dict[str, str] = ALIASES) -> str | None:
    """The entry `name` means, or None when nothing is clearly it."""
    want = clean_name(name)
    if not want:
        return None
    by_key: dict[str, str] = {}
    for n in names:
        by_key.setdefault(clean_name(n), n)
    for key in (want, aliases.get(want, "")):
        if key in by_key:
            return by_key[key]
    want = aliases.get(want, want)
    # All the words said, as whole words of the entry ("word" is not
    # "WordPad"); the shortest entry is the app, longer ones its extras.
    words = want.split()
    hits = [k for k in by_key if all(w in re.findall(r"[\w+#.]+", k) for w in words)]
    hits = [k for k in hits if "uninstall" not in k] or ([] if "uninstall" not in want else hits)
    if hits:
        return by_key[min(hits, key=lambda k: (not k.startswith(want), len(k)))]
    # Speech splits and joins words ("note pad", "power point") and mishears a letter.
    squeezed = {k.replace(" ", ""): k for k in by_key}
    flat = want.replace(" ", "")
    if flat in squeezed:
        return by_key[squeezed[flat]]
    close = difflib.get_close_matches(flat, squeezed, n=1, cutoff=0.84)
    return by_key[squeezed[close[0]]] if close else None


def start_apps() -> dict[str, str]:
    """{Start menu name: AppID}. About a second, so WindowsOpener caches it."""
    script = "[Console]::OutputEncoding=[Text.Encoding]::UTF8; ConvertTo-Json -Compress @(Get-StartApps)"
    out = subprocess.run(
        ["powershell.exe", "-NoProfile", "-NonInteractive", "-Command", script],
        capture_output=True,
        timeout=30,
        check=True,
        creationflags=CREATE_NO_WINDOW,
    ).stdout
    return {a["Name"]: a["AppID"] for a in json.loads(out.decode("utf-8")) if a.get("Name") and a.get("AppID")}


def _user32():
    u = ctypes.WinDLL("user32", use_last_error=True)
    u.GetForegroundWindow.restype = wintypes.HWND
    for fn in ("SetForegroundWindow", "IsIconic", "IsWindowVisible", "GetWindowTextLengthW", "IsWindow"):
        getattr(u, fn).argtypes = [wintypes.HWND]
    u.ShowWindow.argtypes = [wintypes.HWND, ctypes.c_int]
    u.GetWindowTextW.argtypes = [wintypes.HWND, wintypes.LPWSTR, ctypes.c_int]
    u.GetWindowThreadProcessId.argtypes = [wintypes.HWND, ctypes.POINTER(wintypes.DWORD)]
    u.keybd_event.argtypes = [wintypes.BYTE, wintypes.BYTE, wintypes.DWORD, ctypes.c_size_t]
    return u


def foreground() -> int | None:
    return _user32().GetForegroundWindow()


def window_pid(hwnd: int | None) -> int:
    pid = wintypes.DWORD()
    if hwnd:
        _user32().GetWindowThreadProcessId(hwnd, ctypes.byref(pid))
    return pid.value


def window_title(hwnd: int) -> str:
    u = _user32()
    buf = ctypes.create_unicode_buffer(u.GetWindowTextLengthW(hwnd) + 1)
    u.GetWindowTextW(hwnd, buf, len(buf))
    return buf.value


def windows() -> list[tuple[int, str]]:
    """Visible titled top-level windows, front to back."""
    u = _user32()
    dwm = ctypes.WinDLL("dwmapi")
    found: list[tuple[int, str]] = []

    @ctypes.WINFUNCTYPE(wintypes.BOOL, wintypes.HWND, wintypes.LPARAM)
    def each(hwnd, _):
        cloaked = wintypes.DWORD()  # suspended Store apps stay "visible" but cloaked
        dwm.DwmGetWindowAttribute(wintypes.HWND(hwnd), 14, ctypes.byref(cloaked), 4)
        if u.IsWindowVisible(hwnd) and not cloaked.value and (title := window_title(hwnd)):
            found.append((hwnd, title))
        return True

    u.EnumWindows(each, 0)
    return found


def activate(hwnd: int, wait_s: float = 1.0) -> bool:
    """Bring a window to the front; True once it is read back there."""
    u = _user32()
    if not u.IsWindow(hwnd):
        return False
    if u.IsIconic(hwnd):
        u.ShowWindow(hwnd, SW_RESTORE)
    if u.GetForegroundWindow() != hwnd and not u.SetForegroundWindow(hwnd):
        # Windows lets a background process do this only right after input of
        # its own. An unassigned key (0xE8) counts and does nothing; tagged,
        # so the input monitor knows it is ours.
        u.keybd_event(0xE8, 0, 0, OUR_TAG)
        u.keybd_event(0xE8, 0, 2, OUR_TAG)
        u.SetForegroundWindow(hwnd)
    end = time.monotonic() + wait_s
    while u.GetForegroundWindow() != hwnd:
        if time.monotonic() > end:
            return False
        time.sleep(0.03)
    return True


def window_op(op: str) -> None:
    hwnd = foreground()
    if not hwnd:
        raise RuntimeError("no window is in front")
    _user32().ShowWindow(hwnd, {"minimize": SW_MINIMIZE, "maximize": SW_MAXIMIZE, "restore": SW_RESTORE}[op])


def window_for(app: str, open_windows: list[tuple[int, str]]) -> int | None:
    """The front-most window of `app`. Windows titles end with the app's name
    ("notes.txt - Notepad"); a page that only mentions it does not count."""
    want = clean_name(app)
    for hwnd, title in open_windows:
        last = clean_name(re.split(r"\s[-\u2013\u2014]\s", title)[-1])
        if last == want:
            return hwnd
    return None


class WindowsOpener:
    def __init__(self, apps: dict[str, str] | None = None):
        self._apps = apps
        self._lock = threading.Lock()

    def preload(self) -> None:
        threading.Thread(target=self._quiet_load, name="start-apps", daemon=True).start()

    def _quiet_load(self) -> None:
        try:
            self.apps()
        except Exception:
            pass  # reported when an open needs the list

    def apps(self, refresh: bool = False) -> dict[str, str]:
        with self._lock:
            if self._apps is None or refresh:
                self._apps = start_apps()
            return self._apps

    def __call__(self, name: str) -> str:
        """Open `name`; returns what was opened. Raises with a plain reason."""
        name = name.strip()
        link = name if SCHEME.match(name) else instant_link(name)
        if link:
            if error := link_error(link):
                raise RuntimeError(error)
            os.startfile(link)
            return link
        key = clean_name(name)
        if key in FOLDERS:
            return self._shell(FOLDERS[key], key)
        match = best_match(name, list(self.apps()))
        if match is None:  # perhaps installed since the list was read
            match = best_match(name, list(self.apps(refresh=True)))
        if match is None:
            raise RuntimeError(f'no app or folder named "{name}" in the Start menu')
        hwnd = window_for(match, windows())
        if hwnd is not None and activate(hwnd):
            return match
        return self._shell("shell:AppsFolder\\" + self.apps()[match], match)

    @staticmethod
    def _shell(target: str, label: str) -> str:
        # One argument, no shell. Explorer exits 1 even when it worked.
        before = foreground()
        subprocess.Popen(["explorer.exe", target], creationflags=CREATE_NO_WINDOW)
        end = time.monotonic() + 4.0
        while time.monotonic() < end and foreground() == before:
            time.sleep(0.05)
        return label


Opener = WindowsOpener
