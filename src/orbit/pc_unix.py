"""Volume, background, power and settings on Ubuntu and macOS, for pc.py."""

from __future__ import annotations

import re
import shutil
import subprocess
import sys
import threading
from datetime import datetime
from pathlib import Path

MAC = sys.platform == "darwin"
POWER_WAIT_S = 20

LINUX_PAGES = {
    "home": "", "settings": "", "background": "background", "wallpaper": "background", "colors": "background",
    "display": "display", "night light": "display", "sound": "sound", "notifications": "notifications", "power": "power",
    "battery": "power", "multitasking": "multitasking", "bluetooth": "bluetooth", "printers": "printers", "mouse": "mouse",
    "touchpad": "mouse", "keyboard": "keyboard", "network": "network", "wifi": "wifi", "vpn": "network", "apps": "applications",
    "accounts": "online-accounts", "accessibility": "universal-access", "privacy": "privacy", "about": "system",
    "date and time": "system", "language": "system", "update": "system",
}  # fmt: skip
MAC_PAGES = {
    "home": "", "settings": "", "background": "com.apple.Wallpaper-Settings.extension",
    "wallpaper": "com.apple.Wallpaper-Settings.extension", "display": "com.apple.Displays-Settings.extension",
    "sound": "com.apple.Sound-Settings.extension", "notifications": "com.apple.Notifications-Settings.extension",
    "battery": "com.apple.Battery-Settings.extension", "power": "com.apple.Battery-Settings.extension",
    "bluetooth": "com.apple.BluetoothSettings", "network": "com.apple.Network-Settings.extension",
    "wifi": "com.apple.wifi-settings-extension", "keyboard": "com.apple.Keyboard-Settings.extension",
    "mouse": "com.apple.Mouse-Settings.extension", "touchpad": "com.apple.Trackpad-Settings.extension",
    "printers": "com.apple.Print-Scan-Settings.extension", "colors": "com.apple.Appearance-Settings.extension",
    "accessibility": "com.apple.Accessibility-Settings.extension", "update": "com.apple.Software-Update-Settings.extension",
    "privacy": "com.apple.settings.PrivacySecurity.extension",
}  # fmt: skip
PAGES = MAC_PAGES if MAC else LINUX_PAGES


def _run(*argv: str) -> str:
    """Fixed commands with checked values, never through a shell."""
    try:
        done = subprocess.run(argv, capture_output=True, text=True, timeout=20, stdin=subprocess.DEVNULL)
    except (OSError, subprocess.SubprocessError) as exc:
        raise RuntimeError(f"{Path(argv[0]).name} did not run: {exc}") from None
    if done.returncode:
        raise RuntimeError((done.stderr or done.stdout).strip()[:200] or f"{Path(argv[0]).name} failed")
    return done.stdout.strip()


def known_folder(name: str) -> Path:
    if MAC:
        return Path.home() / {"videos": "Movies"}.get(name, name.capitalize())
    from .act.open_linux import user_folder

    return user_folder({"downloads": "DOWNLOAD"}.get(name, name.upper()))


def launch(what: str) -> None:
    subprocess.Popen(
        ["/usr/bin/open" if MAC else "xdg-open", what],
        stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, start_new_session=True,
    )  # fmt: skip


def trash(p: Path) -> None:
    if not MAC:
        _run("gio", "trash", "--", str(p))
        return
    from Foundation import NSURL, NSFileManager

    url = NSURL.fileURLWithPath_(str(p))
    ok, _, error = NSFileManager.defaultManager().trashItemAtURL_resultingItemURL_error_(url, None, None)
    if not ok:
        raise RuntimeError(f"macOS did not move {p.name} to the Trash: {error}")


def battery() -> tuple[int, bool] | None:
    """(percent, plugged in), or None without a battery."""
    if MAC:
        said = _run("/usr/bin/pmset", "-g", "batt")
        m = re.search(r"(\d+)%", said)
        return (int(m[1]), "AC Power" in said) if m else None
    for b in sorted(Path("/sys/class/power_supply").glob("BAT*")):
        try:
            return int((b / "capacity").read_text()), (b / "status").read_text().strip() != "Discharging"
        except (OSError, ValueError):
            continue
    return None


def get_volume() -> tuple[int, bool]:
    if MAC:
        said = _run("/usr/bin/osascript", "-e", "get volume settings")
        return int(re.search(r"output volume:(\d+)", said)[1]), "output muted:true" in said
    level = re.search(r"(\d+)%", _run("pactl", "get-sink-volume", "@DEFAULT_SINK@"))
    return int(level[1]) if level else 0, _run("pactl", "get-sink-mute", "@DEFAULT_SINK@").endswith("yes")


def set_volume(percent: int) -> None:
    if MAC:
        _run("/usr/bin/osascript", "-e", f"set volume output volume {percent} output muted {str(percent == 0).lower()}")
    else:
        _run("pactl", "set-sink-volume", "@DEFAULT_SINK@", f"{percent}%")
        _run("pactl", "set-sink-mute", "@DEFAULT_SINK@", str(int(percent == 0)))


class System:
    def __init__(self, files):
        self.files = files
        self._wallpapers: list[str] = []  # the ones before, for "put it back"
        self._power: threading.Timer | None = None

    def _wallpaper(self, path: str | None = None) -> str:
        """The picture behind the desktop; sets it when `path` is given."""
        if MAC:
            from AppKit import NSScreen, NSWorkspace
            from Foundation import NSURL

            space, screens = NSWorkspace.sharedWorkspace(), NSScreen.screens()
            now = space.desktopImageURLForScreen_(screens[0])
            for screen in screens if path else ():
                ok, error = space.setDesktopImageURL_forScreen_options_error_(
                    NSURL.fileURLWithPath_(path), screen, {}, None
                )
                if not ok:
                    raise RuntimeError(f"macOS did not take that picture: {error}")
            return str(now.path()) if now else ""
        schema = "org.gnome.desktop.background"
        now = _run("gsettings", "get", schema, "picture-uri").strip("'")
        if path:
            uri = path if path.startswith("file:") else Path(path).as_uri()
            for key in ("picture-uri", "picture-uri-dark"):
                _run("gsettings", "set", schema, key, uri)
        return now

    def wallpaper(self, value: str) -> str:
        from .pc import WALLPAPERS

        if value.strip().lower() == "previous":
            if not self._wallpapers:
                raise ValueError("no earlier background is known since Orbit started")
            path = self._wallpapers.pop()
            self._wallpaper(path)
        else:
            p = self.files.resolve(value)
            if p.suffix.lower() not in WALLPAPERS or not p.is_file():
                raise ValueError("the background must be a .jpg, .png or .bmp picture")
            path = str(p)
            if before := self._wallpaper(path):
                self._wallpapers.append(before)
        return f"The desktop background is now {path}"

    def volume(self, value: str) -> str:
        from .pc import _percent

        set_volume(_percent(value))
        return f"Volume {get_volume()[0]}%"

    def brightness(self, value: str) -> str:
        from .pc import _percent

        n = _percent(value)
        if MAC:
            raise RuntimeError("macOS lets no app set the brightness; the keyboard's brightness keys do")
        _run(
            "gdbus", "call", "--session", "--dest", "org.gnome.SettingsDaemon.Power",
            "--object-path", "/org/gnome/SettingsDaemon/Power", "--method", "org.freedesktop.DBus.Properties.Set",
            "org.gnome.SettingsDaemon.Power.Screen", "Brightness", f"<int32 {n}>",
        )  # fmt: skip
        return f"Brightness {n}%"

    def theme(self, value: str) -> str:
        want = value.strip().lower()
        if want not in ("dark", "light"):
            raise ValueError("the theme is dark or light")
        if MAC:
            dark = str(want == "dark").lower()
            script = f'tell application "System Events" to tell appearance preferences to set dark mode to {dark}'
            _run("/usr/bin/osascript", "-e", script)
        else:
            scheme = "prefer-dark" if want == "dark" else "default"
            _run("gsettings", "set", "org.gnome.desktop.interface", "color-scheme", scheme)
        return f"The computer is in {want} mode"

    def settings(self, value: str) -> str:
        want = " ".join(value.lower().replace("wi-fi", "wifi").split())
        page = PAGES.get(want, PAGES.get(re.sub(r" (settings|page)$", "", want)))
        if page is None:
            raise ValueError(f"settings pages: {', '.join(PAGES)}")
        if MAC:
            launch(f"x-apple.systempreferences:{page}")
        else:
            subprocess.Popen(
                ["gnome-control-center", *([page] if page else [])],
                stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, start_new_session=True,
            )  # fmt: skip
        return f"Opened the {want or 'home'} page of Settings"

    def lock(self, value: str = "") -> str:
        if MAC:
            _run("/usr/bin/pmset", "displaysleepnow")
            return "Turned the screen off; the Mac asks for the password as set under Lock Screen"
        _run("loginctl", "lock-session")
        return "Locked"

    def _later(self, argv: tuple[str, ...], what: str) -> str:
        self.cancel_shutdown()
        self._power = threading.Timer(POWER_WAIT_S, _run, argv)
        self._power.daemon = True
        self._power.start()
        return f"{what} in {POWER_WAIT_S} seconds. The cancel_shutdown action stops it."

    def shutdown(self, value: str = "") -> str:
        mac = ("/usr/bin/osascript", "-e", 'tell application "System Events" to shut down')
        return self._later(mac if MAC else ("systemctl", "poweroff"), "Shutting down")

    def restart(self, value: str = "") -> str:
        mac = ("/usr/bin/osascript", "-e", 'tell application "System Events" to restart')
        return self._later(mac if MAC else ("systemctl", "reboot"), "Restarting")

    def cancel_shutdown(self, value: str = "") -> str:
        if self._power is not None:
            self._power.cancel()
            self._power = None
        return "Cancelled"

    def sleep(self, value: str = "") -> str:
        _run(*(("/usr/bin/pmset", "sleepnow") if MAC else ("systemctl", "suspend")))
        return "Slept"

    def status(self, value: str = "") -> str:
        from .pc import _size

        rows = [datetime.now().strftime("%A %d %B %Y, %H:%M")]
        if power := battery():
            rows.append(f"battery {power[0]}%, {'plugged in' if power[1] else 'on battery'}")
        try:
            level, muted = get_volume()
            rows.append(f"volume {level}%{' (muted)' if muted else ''}")
        except (RuntimeError, TypeError):
            pass
        disk = shutil.disk_usage(self.files.home)
        rows.append(f"{_size(disk.free)} free of {_size(disk.total)}")
        return "\n".join(rows)
