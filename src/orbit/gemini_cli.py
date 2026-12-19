"""Use the official Gemini CLI with its own Google-account sign-in."""

from __future__ import annotations

import asyncio
import os
import re
import shutil
import subprocess
import sys
from pathlib import Path

PACKAGE_ENTRY = Path("node_modules") / "@google" / "gemini-cli" / "bundle" / "gemini.js"
INSTALL_PAGE = "https://geminicli.com/docs/get-started/installation/"
INSTALL_HINT = (
    "Install Node.js 20 or later, then choose Gemini in Orbit and sign in with Google. "
    f"Gemini CLI installation instructions: {INSTALL_PAGE}"
)
SIGN_IN_HINT = "Gemini CLI needs a Google sign-in. Choose Gemini in Orbit Settings and select Sign in with Google."
_NO_WINDOW = getattr(subprocess, "CREATE_NO_WINDOW", 0)


def _node_candidates(env: dict[str, str], home: Path) -> list[Path]:
    roots = [
        Path(env.get("ProgramFiles", r"C:\Program Files")) / "nodejs",
        Path(env.get("ProgramFiles(x86)", r"C:\Program Files (x86)")) / "nodejs",
        Path(env.get("LOCALAPPDATA", home / "AppData/Local")) / "Programs" / "nodejs",
    ]
    path = env.get("PATH", "").split(os.pathsep)
    roots.extend(Path(p) for p in path if p and os.path.isabs(p) and os.path.realpath(p) != os.getcwd())
    return [root / ("node.exe" if sys.platform == "win32" else "node") for root in roots]


def find_node(env: dict[str, str] | None = None, home: Path | None = None) -> str | None:
    env = os.environ if env is None else env
    home = home or Path.home()
    return next((str(p) for p in _node_candidates(env, home) if p.is_file()), None)


def _prefixes(env: dict[str, str], home: Path) -> list[Path]:
    prefixes: list[Path] = []
    for key in ("NPM_CONFIG_PREFIX", "npm_config_prefix"):
        if value := env.get(key):
            prefixes.append(Path(value))
    if sys.platform == "win32":
        prefixes.extend(
            [
                Path(env.get("APPDATA", home / "AppData/Roaming")) / "npm",
                Path(env.get("LOCALAPPDATA", home / "AppData/Local")) / "npm",
            ]
        )
    else:
        prefixes.extend(
            [
                home / ".npm-global",
                Path("/usr/local"),
                Path("/usr"),
            ]
        )
    return prefixes


def find_program(env: dict[str, str] | None = None, home: Path | None = None) -> str | None:
    """Find Gemini CLI's installed entry point without searching the working directory."""
    env = os.environ if env is None else env
    home = home or Path.home()
    explicit = (env.get("ORBIT_GEMINI_CLI_BIN") or "").strip()
    if explicit and os.path.isabs(explicit) and Path(explicit).is_file():
        return explicit if not explicit.lower().endswith(".js") or find_node(env, home) else None
    for prefix in _prefixes(env, home):
        entry = prefix / PACKAGE_ENTRY
        if entry.is_file():
            return str(entry) if find_node(env, home) else None
    if sys.platform != "win32":
        found = shutil.which("gemini", path=env.get("PATH", ""))
        if found and os.path.isabs(found) and os.path.realpath(found) != os.getcwd():
            return found
    return None


def command(executable: str, *args: str, env: dict[str, str] | None = None) -> list[str]:
    """Build a direct Node invocation for the installed CLI entry point."""
    env = os.environ if env is None else env
    if executable.lower().endswith(".js"):
        node = find_node(env)
        if node is None:
            raise OSError(INSTALL_HINT)
        return [node, executable, *args]
    return [executable, *args]


def child_env(node: str | None = None, env: dict[str, str] | None = None) -> dict[str, str]:
    """Pass the user's Gemini CLI sign-in and network settings, but no API keys."""
    env = os.environ if env is None else env
    keep = {
        "HOME",
        "USER",
        "LOGNAME",
        "LANG",
        "TMPDIR",
        "SYSTEMROOT",
        "WINDIR",
        "SYSTEMDRIVE",
        "COMSPEC",
        "ComSpec",
        "PATHEXT",
        "USERPROFILE",
        "HOMEDRIVE",
        "HOMEPATH",
        "USERNAME",
        "APPDATA",
        "LOCALAPPDATA",
        "PROGRAMDATA",
        "TEMP",
        "TMP",
        "HTTPS_PROXY",
        "HTTP_PROXY",
        "NO_PROXY",
        "ALL_PROXY",
        "https_proxy",
        "http_proxy",
        "no_proxy",
        "all_proxy",
        "SSL_CERT_FILE",
        "SSL_CERT_DIR",
    }
    out = {k: v for k, v in env.items() if k in keep or k.startswith("LC_")}
    paths = []
    if node:
        paths.append(str(Path(node).parent))
    if sys.platform == "win32":
        root = env.get("SYSTEMROOT") or env.get("SystemRoot") or r"C:\Windows"
        paths.extend([os.path.join(root, "System32"), root])
    else:
        paths.extend(["/usr/local/bin", "/usr/bin", "/bin"])
    out["PATH"] = os.pathsep.join(dict.fromkeys(paths))
    return out


def _npm_cli(node: str) -> Path | None:
    candidate = Path(node).parent / "node_modules" / "npm" / "bin" / "npm-cli.js"
    return candidate if candidate.is_file() else None


async def install() -> None:
    """Install the official CLI for the current user after an explicit UI action."""
    node = find_node()
    if node is None:
        raise OSError(INSTALL_HINT)
    try:
        version = subprocess.run(
            [node, "--version"], capture_output=True, text=True, timeout=5, check=False
        ).stdout.strip()
    except (OSError, subprocess.SubprocessError):
        version = ""
    match = re.fullmatch(r"v?(\d+)\.\d+(?:\.\d+)?", version)
    if not match or int(match.group(1)) < 20:
        raise OSError("Gemini CLI needs Node.js 20 or later. " + INSTALL_HINT)
    npm = _npm_cli(node)
    if npm is None:
        raise OSError("npm was not found beside Node.js. Install Node.js 20 or later, then try again.")
    window = subprocess.Popen(
        [node, str(npm), "install", "--global", "@google/gemini-cli"],
        cwd=str(Path.home()),
        env=child_env(node),
        creationflags=getattr(subprocess, "CREATE_NEW_CONSOLE", 0),
    )
    if await asyncio.to_thread(window.wait) != 0 or find_program() is None:
        raise OSError("Gemini CLI did not install. Check the npm window for the error, then try again.")


async def sign_in(executable: str) -> bool:
    """Open Gemini CLI's own interactive Google sign-in; Orbit never handles the password."""
    argv = command(executable)
    node = argv[0] if argv[0].lower().endswith(("node", "node.exe")) else find_node()
    try:
        window = subprocess.Popen(
            argv,
            cwd=str(Path.home()),
            env=child_env(node),
            creationflags=getattr(subprocess, "CREATE_NEW_CONSOLE", 0),
        )
    except OSError:
        return False
    return await asyncio.to_thread(window.wait) == 0


def plan(_executable: str | None) -> None:
    """Gemini CLI has no documented non-requesting sign-in status command."""
    return None
