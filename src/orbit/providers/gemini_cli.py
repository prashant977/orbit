"""Gemini CLI provider using its official Google-account authentication."""

from __future__ import annotations

import asyncio
import json
import secrets
import tempfile
from pathlib import Path
from typing import AsyncIterator, Sequence

from .. import gemini_cli
from ..redact import redact_provider_text
from .base import Frame, Message, ProviderError, StreamTiming, ToolSpec

MODELS = frozenset({"auto", "pro", "flash", "flash-lite"})
TURN_TIMEOUT_S = 120.0
PROMPT = (
    "Use the Orbit instructions and request sent on standard input. "
    "Use the attached screenshot file(s) only as screen context. "
    "Do not use Gemini CLI tools, MCP servers, extensions, or other files. "
    "Return only Orbit command lines, without Markdown."
)


class GeminiCLIProvider:
    supports_images = True
    supports_audio_in = False
    coordinate_space = "norm1000"

    def __init__(
        self,
        model: str = "pro",
        *,
        executable: str | None = None,
        timeout_s: float = TURN_TIMEOUT_S,
    ):
        model = model or "pro"
        if model not in MODELS:
            raise ValueError(f"unsupported Gemini CLI model {model!r}; choose one of {', '.join(sorted(MODELS))}")
        self.model = model
        self.name = f"gemini-cli:{model}"
        self.executable = executable
        self.timeout_s = timeout_s
        self.timing = StreamTiming()

    async def stream(
        self,
        messages: list[Message],
        *,
        images: Sequence[Frame] = (),
        tools: Sequence[ToolSpec] = (),
        max_tokens: int = 800,
    ) -> AsyncIterator[str]:
        executable = self.executable or gemini_cli.find_program()
        if executable is None:
            raise ProviderError(gemini_cli.INSTALL_HINT)
        argv = gemini_cli.command(
            executable,
            "--model",
            self.model,
            "--output-format",
            "json",
            "--approval-mode",
            "plan",
            "--allowed-mcp-server-names",
            "orbit-disabled-" + secrets.token_hex(16),
            "--extensions",
            "orbit-disabled-" + secrets.token_hex(16),
            "--skip-trust",
            "--prompt",
            PROMPT
            + (
                " Attachments: " + " ".join(f"@screen-{i}.jpg" for i in range(len(images)))
                if images
                else ""
            ),
        )
        prompt = "\n\n".join(f"[{m.role}]\n{m.content}" for m in messages)
        self.timing = StreamTiming()
        process: asyncio.subprocess.Process | None = None
        try:
            with tempfile.TemporaryDirectory(prefix="orbit-gemini-") as workdir:
                for i, frame in enumerate(images):
                    Path(workdir, f"screen-{i}.jpg").write_bytes(frame.jpeg)
                process = await asyncio.create_subprocess_exec(
                    *argv,
                    stdin=asyncio.subprocess.PIPE,
                    stdout=asyncio.subprocess.PIPE,
                    stderr=asyncio.subprocess.PIPE,
                    cwd=workdir,
                    env=gemini_cli.child_env(
                        argv[0] if argv[0].lower().endswith(("node", "node.exe")) else None
                    ),
                )
                self.timing.mark_headers()
                try:
                    async with asyncio.timeout(self.timeout_s):
                        stdout, stderr = await process.communicate(prompt.encode("utf-8"))
                except TimeoutError as exc:
                    raise ProviderError(f"Gemini CLI took longer than {self.timeout_s:.0f} seconds") from exc
                finally:
                    if process.returncode is None:  # timed out or cancelled: it must not go on
                        process.kill()
                output = stdout.decode("utf-8", "replace").strip()
                error = stderr.decode("utf-8", "replace").strip()
                if process.returncode:
                    raise ProviderError(self._failure(process.returncode, error or output))
                try:
                    result = json.loads(output)
                except ValueError:
                    raise ProviderError("Gemini CLI returned an unreadable response.") from None
                if not isinstance(result, dict):
                    raise ProviderError("Gemini CLI returned an unreadable response.")
                if result.get("error"):
                    error = result["error"]
                    detail = error.get("message", "") if isinstance(error, dict) else str(error)
                    raise ProviderError(self._failure(1, detail))
                response = result.get("response")
                if not isinstance(response, str) or not response.strip():
                    raise ProviderError("Gemini CLI returned an empty response.")
                self.timing.mark_token()
                yield response.strip() + "\n"
        except asyncio.CancelledError:
            if process is not None and process.returncode is None:
                process.kill()
                await process.wait()
            raise
        except OSError as exc:
            raise ProviderError(f"Gemini CLI could not start: {redact_provider_text(str(exc))[:200]}") from exc
        finally:
            self.timing.mark_done()

    @staticmethod
    def _failure(code: int, detail: object) -> str:
        text = redact_provider_text(str(detail or "")).strip()
        lower = text.lower()
        if any(word in lower for word in ("not authenticated", "not logged in", "sign in", "authentication")):
            return gemini_cli.SIGN_IN_HINT
        if "quota" in lower or "rate limit" in lower or "resource_exhausted" in lower:
            return "Gemini CLI reached your Google account's usage limit. Wait for it to reset and try again."
        return f"Gemini CLI failed (exit code {code})" + (f": {text[:300]}" if text else ".")


def create(model: str, _config) -> GeminiCLIProvider:
    return GeminiCLIProvider(model or "pro")
