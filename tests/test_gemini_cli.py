"""The Gemini CLI adapter uses account auth without leaking API keys."""

import asyncio
import json
from pathlib import Path

import pytest

from orbit import gemini_cli
from orbit.cli import _key_vendor
from orbit.providers import get_provider
from orbit.providers.base import Frame, Message, ProviderError


def test_gemini_cli_is_registered_and_needs_no_api_key():
    assert _key_vendor("gemini-cli:pro") is None
    assert get_provider("gemini-cli:pro").name == "gemini-cli:pro"


def test_gemini_cli_sends_prompt_and_screenshot_without_api_keys(monkeypatch):
    seen = {}
    monkeypatch.setattr(gemini_cli, "find_program", lambda: "gemini.js")
    monkeypatch.setattr(gemini_cli, "find_node", lambda *args: "/node/bin/node")
    monkeypatch.setenv("OPENAI_API_KEY", "do-not-forward")
    monkeypatch.setenv("GEMINI_API_KEY", "do-not-forward")

    class Process:
        returncode = 0

        async def communicate(self, prompt):
            seen["prompt"] = prompt.decode()
            return json.dumps({"response": 'say "ready"'}).encode(), b""

    async def spawn(*args, **kwargs):
        seen["args"] = args
        seen["kwargs"] = kwargs
        assert Path(kwargs["cwd"], "screen-0.jpg").read_bytes() == b"jpeg"
        return Process()

    monkeypatch.setattr("orbit.providers.gemini_cli.asyncio.create_subprocess_exec", spawn)
    provider = get_provider("gemini-cli:pro")
    result = asyncio.run(
        _collect(
            provider,
            [Message("user", "Open the settings window")],
            [Frame(b"jpeg", width=1, height=1, t=0)],
        )
    )

    assert result == ['say "ready"\n']
    assert "Open the settings window" in seen["prompt"]
    assert "--approval-mode" in seen["args"] and "plan" in seen["args"]
    assert "--extensions" in seen["args"]
    assert "--allowed-mcp-server-names" in seen["args"]
    assert "OPENAI_API_KEY" not in seen["kwargs"]["env"]
    assert "GEMINI_API_KEY" not in seen["kwargs"]["env"]


def test_gemini_cli_auth_error_gives_sign_in_guidance(monkeypatch):
    monkeypatch.setattr(gemini_cli, "find_program", lambda: "gemini.js")
    monkeypatch.setattr(gemini_cli, "find_node", lambda *args: "/node/bin/node")

    class Process:
        returncode = 1

        async def communicate(self, _prompt):
            return b"", b"Not authenticated"

    async def spawn(*_args, **_kwargs):
        return Process()

    monkeypatch.setattr("orbit.providers.gemini_cli.asyncio.create_subprocess_exec", spawn)

    with pytest.raises(ProviderError, match="sign-in"):
        asyncio.run(_collect(get_provider("gemini-cli:pro"), [Message("user", "Hello")]))


async def _collect(provider, messages, images=()):
    return [chunk async for chunk in provider.stream(messages, images=images)]
