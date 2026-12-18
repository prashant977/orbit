"""Run a sign-in or an installer in a terminal window the user can follow
(Ubuntu and macOS; on Windows a program gets its own console)."""

from __future__ import annotations

import asyncio
import os
import shlex
import shutil
import subprocess
import sys
import tempfile
from typing import Callable

WAIT_S = 600.0
# In the order they are looked for: Debian's choice, GNOME's two, KDE's, plain.
_TERMINALS = (
    ("x-terminal-emulator", "-e"),
    ("gnome-terminal", "--wait", "--"),
    ("ptyxis", "--"),
    ("konsole", "-e"),
    ("xterm", "-e"),
)


async def follow(argv: list[str], done: Callable[[], bool], env: dict[str, str] | None = None) -> bool:
    """Open a window running `argv` and wait until `done`, for ten minutes at most."""
    folder = tempfile.mkdtemp(prefix="orbit-run-")
    script = os.path.join(folder, "orbit.command")
    with open(script, "w", encoding="utf-8") as f:
        f.write(f"#!/bin/sh\n{shlex.join(argv)}\necho\necho 'You can close this window.'\nsleep 3\n")
    os.chmod(script, 0o700)
    try:
        if sys.platform == "darwin":
            subprocess.run(["/usr/bin/open", "-a", "Terminal", script], check=True, timeout=20)
        else:
            found = next(((shutil.which(t[0]), *t[1:]) for t in _TERMINALS if shutil.which(t[0])), None)
            if found is None:
                raise OSError("no terminal program was found")
            subprocess.Popen([*found, script], env=env, start_new_session=True)
        end = asyncio.get_running_loop().time() + WAIT_S
        while asyncio.get_running_loop().time() < end:
            if await asyncio.to_thread(done):
                return True
            await asyncio.sleep(2)
        return False
    finally:
        shutil.rmtree(folder, ignore_errors=True)
