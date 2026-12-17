"""Requests through an API key, for the services that speak OpenAI's chat
format: Gemini, DeepSeek and OpenRouter. The same tools as with Claude."""

from __future__ import annotations

import base64
import json
import re
from typing import Callable

from . import desk_tools
from .commands import NORM1000, model_space
from .providers._http import post_json
from .providers.base import ProviderError

SERVICES = {  # vendor: (name, address)
    "gemini": ("Gemini", "https://generativelanguage.googleapis.com/v1beta/openai"),
    "deepseek": ("DeepSeek", "https://api.deepseek.com"),
    "openrouter": ("OpenRouter", "https://openrouter.ai/api/v1"),
}
MAX_STEPS = 60
PICTURES = 2  # older screenshots are dropped: they cost the most and are out of date
GRID_HINT = (
    "\n\nCoordinates: in every command and in `show`, write X and Y on a grid from 0 to 1000 across the screenshot "
    "(0 0 is the top left, 1000 1000 the bottom right), not in pixels. Scroll amounts stay in pixels."
)


class KeyAgent(desk_tools.Agent):
    def __init__(self, vendor: str, model: str, key: str, effort: str, system: str, base: str = ""):
        super().__init__()
        self.name, address = SERVICES[vendor]
        self.vendor, self.model, self.key, self.effort = vendor, model, key, effort
        self.base = base or address
        # deepseek-flash lands on the target on the grid and misses in pixels (providers/deepseek.py).
        self.grid = vendor == "deepseek" or model_space(model) == NORM1000
        self.system = system + (GRID_HINT if self.grid else "")

    def _payload(self, messages: list[dict]) -> dict:
        p = {
            "model": self.model,
            "messages": messages,
            "max_tokens": 8000,
            "tools": [
                {"type": "function", "function": {"name": n, "description": d, "parameters": desk_tools.schema(n)}}
                for n, d in desk_tools.DESC.items()
            ],
        }
        if self.vendor == "deepseek":
            p["thinking"] = {"type": "disabled"}
        elif self.vendor == "gemini":
            p["reasoning_effort"] = self.effort
        return p

    async def _ask(self, messages: list[dict]) -> dict:
        try:
            data = await post_json(
                self.base + "/chat/completions",
                headers={"Authorization": f"Bearer {self.key}"},
                payload=self._payload(messages),
                timeout=120,
            )
        except ProviderError as exc:
            raise ProviderError(self._problem(str(exc))) from exc
        try:
            return data["choices"][0]["message"]
        except (KeyError, IndexError, TypeError):
            raise ProviderError(f"{self.name} sent an answer Orbit could not read.") from None

    def _problem(self, error: str) -> str:
        m = re.search(r"HTTP (\d+)", error)
        code = m[1] if m else ""
        if code in ("401", "403") or "api key not valid" in error.lower():
            return f"{self.name} did not accept the key. Paste a new one in Settings."
        if code == "402":
            return f"Your {self.name} account has no credit left."
        if code == "429":
            return f"{self.name} says you've reached its limit. Wait a little, or check your account with them."
        return f"{self.name}: {error}"[:300]

    async def run(self, text: str, desk, on_say: Callable[[str], None]) -> str:
        said = "(stopped before it was finished)"
        try:
            about, jpeg = await desk.look()
            messages = [
                {"role": "system", "content": self.system},
                _picture(f"{self._context()}{about}\n\nThe user says: {text}", jpeg),
            ]
            for _ in range(MAX_STEPS):
                _drop_old_pictures(messages)
                answer = await self._ask(messages)
                # Sent back as it came: Gemini signs its tool calls and wants the signature again.
                messages.append(answer)
                words = str(answer.get("content") or "").strip()
                calls = answer.get("tool_calls") or []
                if words:
                    on_say(words)
                if not calls:
                    said = words
                    return said
                seen = None
                for c in calls:
                    f = c.get("function") or {}
                    try:
                        args = json.loads(f.get("arguments") or "{}")
                    except ValueError:
                        args = None
                    out, jpeg = await desk_tools.call(desk, str(f.get("name")), args)
                    seen = jpeg or seen
                    messages.append({"role": "tool", "tool_call_id": c.get("id") or "", "content": out})
                if seen:  # a tool's answer can only be text
                    messages.append(_picture("The screen now.", seen))
            raise ProviderError("That took too many steps. Ask for a smaller step.")
        finally:
            self.remember(text, said)


def _picture(text: str, jpeg: bytes) -> dict:
    url = "data:image/jpeg;base64," + base64.b64encode(jpeg).decode("ascii")
    return {
        "role": "user",
        "content": [{"type": "image_url", "image_url": {"url": url}}, {"type": "text", "text": text}],
    }


def _drop_old_pictures(messages: list[dict]) -> None:
    with_picture = [m for m in messages if m["role"] == "user" and isinstance(m["content"], list)]
    for m in with_picture[:-PICTURES]:
        m["content"] = m["content"][1]["text"] + " (an earlier screenshot)"
