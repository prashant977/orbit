"""Requests through the user's ChatGPT plan: their own sign-in to OpenAI's
Codex program, which runs locked down (providers/chatgpt.py) with Orbit's
tools and nothing else. Orbit never reads the sign-in."""

from __future__ import annotations

import asyncio
import base64
import contextlib
import json
import os
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path
from typing import Callable

from . import desk_tools, terminal
from .providers import chatgpt
from .providers.base import ProviderError

VENDOR = "chatgpt"
SIGN_IN_HINT = "ChatGPT is not signed in. Press “Sign in with ChatGPT” in Orbit."
INSTALL_HINT = "OpenAI's Codex program, which signs in to ChatGPT, was not found. Press “Sign in with ChatGPT” in Orbit to install it."
_NO_WINDOW = getattr(subprocess, "CREATE_NO_WINDOW", 0)
_INNER = "vendor/x86_64-pc-windows-msvc/bin/codex.exe"


def find_program(env=None, home: Path | None = None) -> str | None:
    """The Codex program, from Orbit's own folder or its usual install folders.
    PATH and the current folder are never searched."""
    env = os.environ if env is None else env
    home = home or Path.home()
    if explicit := (env.get("ORBIT_CODEX_BIN") or "").strip():
        return explicit if os.path.isabs(explicit) and os.path.isfile(explicit) else None
    roaming = Path(env.get("APPDATA") or home / "AppData/Roaming")
    local = Path(env.get("LOCALAPPDATA") or home / "AppData/Local")
    npm = roaming / "npm/node_modules/@openai"
    if sys.platform != "win32":
        places = [home / ".local/bin/codex", home / ".npm-global/bin/codex"]
        places += [Path(p, "codex") for p in ("/opt/homebrew/bin", "/usr/local/bin", "/usr/bin")]
        return next((str(p) for p in places if p.is_file()), None)
    # The one in Orbit's own folder first: only an administrator can replace it.
    places = [Path(tools) / "codex/codex.exe"] if (tools := env.get("ORBIT_TOOLS_DIR")) else []
    places += [
        npm / "codex/node_modules/@openai/codex-win32-x64" / _INNER,
        npm / "codex-win32-x64" / _INNER,
        home / ".local/bin/codex.exe",
        *sorted((local / "Microsoft/WinGet/Packages").glob("OpenAI.Codex_*/codex*.exe")),
    ]
    return next((str(p) for p in places if p.is_file()), None)


def child_env(env=None) -> dict[str, str]:
    """What Windows programs need, and no keys."""
    env = os.environ if env is None else env
    keep = {
        "SYSTEMROOT", "WINDIR", "SYSTEMDRIVE", "USERPROFILE", "HOMEDRIVE", "HOMEPATH", "USERNAME", "APPDATA", "LOCALAPPDATA",
        "PROGRAMDATA", "TEMP", "TMP", "CODEX_HOME", "HTTPS_PROXY", "HTTP_PROXY", "NO_PROXY", "SSL_CERT_FILE",
    }  # fmt: skip
    out = {k: v for k, v in env.items() if k.upper() in keep}
    if sys.platform != "win32":
        keep = {
            "HOME",
            "USER",
            "LOGNAME",
            "LANG",
            "TMPDIR",
            "DISPLAY",
            "WAYLAND_DISPLAY",
            "XDG_RUNTIME_DIR",
            "SSH_AUTH_SOCK",
        }
        out |= {k: v for k, v in env.items() if k in keep}
        out["PATH"] = "/opt/homebrew/bin:/usr/local/bin:/usr/bin:/bin"  # npm's codex needs node
        return out
    root = env.get("SYSTEMROOT") or env.get("SystemRoot") or r"C:\Windows"
    out["PATH"] = os.pathsep.join([os.path.join(root, "System32"), root])
    return out


def _run(argv: list[str], timeout: float = 20):
    try:
        return subprocess.run(
            argv, capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=timeout,
            stdin=subprocess.DEVNULL, env=child_env(), cwd=str(Path.home()), creationflags=_NO_WINDOW,
        )  # fmt: skip
    except (OSError, subprocess.SubprocessError):
        return None


def plan(exe: str) -> str | None:
    """ "ChatGPT" when signed in with a ChatGPT account, else None."""
    return "ChatGPT" if chatgpt.login_status(exe, _run) == "chatgpt" else None


async def sign_in(exe: str) -> bool:
    """Codex's own sign-in, in its own window: it opens the browser."""
    if sys.platform != "win32":
        return await terminal.follow([exe, "login"], lambda: plan(exe) is not None, child_env())
    window = subprocess.Popen(
        [exe, "login"],
        env=child_env(),
        cwd=str(Path.home()),
        creationflags=getattr(subprocess, "CREATE_NEW_CONSOLE", 0),
    )
    while window.poll() is None:
        await asyncio.sleep(0.3)
    return window.returncode == 0 and await asyncio.to_thread(plan, exe) is not None


def sign_out(exe: str) -> bool:
    """Codex's own sign-out, for everything that uses Codex on this PC."""
    done = _run([exe, "logout"])
    return done is not None and done.returncode == 0 and plan(exe) is None


def _tools() -> list[dict]:
    return [
        {"type": "function", "name": n, "description": d, "inputSchema": desk_tools.schema(n)}
        for n, d in desk_tools.DESC.items()
    ]


class CodexAgent(desk_tools.Agent):
    def __init__(self, exe: str, model: str, effort: str, system: str, argv: list[str] | None = None):
        super().__init__()
        self.exe, self.system, self.effort = exe, system, effort
        self.model = "" if model in ("", "default") else model
        self._argv = argv
        self._dir: str | None = None
        self._client: chatgpt.CodexClient | None = None

    async def start(self) -> None:
        self._argv = self._argv or await asyncio.to_thread(chatgpt.launch_argv, self.exe, _run)
        self._dir = self._dir or tempfile.mkdtemp(prefix="orbit-codex-")
        transport = chatgpt.ProcessTransport(self._argv, self._dir, child_env())
        await transport.start()
        client = chatgpt.CodexClient(transport)
        try:
            await client.start()
            await chatgpt.verify_no_mcp(client, chatgpt.disabled_mcp_servers(self._argv))
            if not client.account:
                raise ProviderError(SIGN_IN_HINT)
        except BaseException:
            await client.close()
            raise
        self._client = client

    async def run(self, text: str, desk, on_say: Callable[[str], None]) -> str:
        if self._client is None or self._client.closed:
            await self.start()
        client = self._client
        params = {
            "baseInstructions": self.system,
            "sandbox": "read-only",
            "approvalPolicy": "never",
            "ephemeral": True,
            "dynamicTools": _tools(),
            "config": {"web_search": "disabled"},
            "serviceName": "orbit",
            "cwd": self._dir,
        }
        if self.model:
            params["model"] = self.model
        thread = str((((await client.request("thread/start", params)) or {}).get("thread") or {}).get("id") or "")
        if not thread:
            raise ProviderError("ChatGPT did not start")
        queue = client.subscribe(thread)
        turn, finished, said = "", False, "(stopped before it was finished)"
        try:
            about, jpeg = await desk.look()
            words = f"{self._context()}{about}\n\nThe user says: {text}"
            first = [{"type": "image", "url": _url(jpeg)}, {"type": "text", "text": words, "text_elements": []}]
            started = await client.request("turn/start", {"threadId": thread, "input": first, "effort": self.effort})
            turn = str(((started or {}).get("turn") or {}).get("id") or "")
            said = await self._follow(client, queue, desk, on_say)
            finished = True
            return said
        finally:
            self.remember(text, said)
            client.unsubscribe(thread)
            if turn and not finished and not client.closed:
                stop = asyncio.ensure_future(
                    client.request("turn/interrupt", {"threadId": thread, "turnId": turn}, timeout=5)
                )
                stop.add_done_callback(lambda t: t.cancelled() or t.exception())

    async def _follow(self, client, queue, desk, on_say) -> str:
        said, answered = "", {}
        while True:
            msg = await queue.get()
            if msg is None:
                raise ProviderError("ChatGPT's Codex program stopped. Ask again to restart it.")
            method, params = msg.get("method"), msg.get("params") or {}
            item = params.get("item") or {}
            if "id" in msg:
                if method != "item/tool/call" or params.get("namespace") or params.get("tool") not in desk_tools.DESC:
                    await chatgpt.ChatGPTProvider._deny(client, msg)
                    raise ProviderError(
                        f"Codex asked for {method or 'a tool'}, which Orbit does not allow, so it was stopped."
                    )
                # A call can be delivered again after a lost connection: it runs once.
                call = str(params.get("callId") or f"request {msg['id']}")
                if call not in answered:
                    args = params.get("arguments")
                    if isinstance(args, str):
                        with contextlib.suppress(ValueError):
                            args = json.loads(args)
                    out, jpeg = await desk_tools.call(desk, params["tool"], args)
                    content = [{"type": "inputText", "text": out}]
                    if jpeg:
                        content.append({"type": "inputImage", "imageUrl": _url(jpeg)})
                    answered[call] = {"success": True, "contentItems": content}
                await client.reply(msg, answered[call])
            elif method == "item/started":
                kind = item.get("type")
                if kind not in chatgpt.ALLOWED_ITEMS or (
                    kind == "dynamicToolCall" and item.get("tool") not in desk_tools.DESC
                ):
                    raise ProviderError(f"Codex started a {kind} step, which Orbit does not allow, so it was stopped.")
            elif (
                method == "item/completed"
                and item.get("type") == "agentMessage"
                and str(item.get("text") or "").strip()
            ):
                said = str(item["text"]).strip()
                on_say(said)
            elif method == "error" and not params.get("willRetry"):
                raise ProviderError(_problem((params.get("error") or {}).get("message")))
            elif method == "turn/completed":
                end = params.get("turn") or {}
                if end.get("status") == "failed":
                    raise ProviderError(_problem((end.get("error") or {}).get("message")))
                return said

    async def close(self) -> None:
        if self._client is not None:
            await self._client.close()
        if self._dir:
            shutil.rmtree(self._dir, ignore_errors=True)


def _url(jpeg: bytes) -> str:
    return "data:image/jpeg;base64," + base64.b64encode(jpeg).decode("ascii")


def _problem(message: object) -> str:
    said = str(message or "the request failed")[:300]
    if "usage limit" in said.lower():
        return "You've used up your ChatGPT plan's limit for now. Simple commands like “open Notepad” still work."
    return f"ChatGPT: {said}"
