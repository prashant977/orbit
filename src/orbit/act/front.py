"""The window in front, the other windows and opening apps, on this OS.

Each module has foreground, window_title, windows, activate, window_op and Opener.
"""

from __future__ import annotations

import importlib
import sys

MODULE = {"win32": "open_win", "darwin": "open_mac"}.get(sys.platform, "open_linux")


def here():
    return importlib.import_module("." + MODULE, __package__)
