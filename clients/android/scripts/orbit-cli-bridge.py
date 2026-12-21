#!/usr/bin/env python3
"""Orbit Termux CLI bridge (v2.3, no API key).

Runs ONLY on 127.0.0.1 in Termux. Orbit sends a complex-task prompt
with a locally generated token; this bridge invokes the user's own
signed-in agent CLI (Claude Code / Codex) in locked-down planner
mode and returns its text. Orbit validates/executes/verifies.

- Login is done by the user with the official CLI command in
  Termux/browser. This script never reads credential files/tokens.
- API-key environment variables are stripped from the child env, so
  the subscription sign-in is what is used (desktop Orbit pattern).
- Claude: --tools "" (no shell/files/web), no setting sources,
  no session persistence. Codex: --sandbox read-only --ephemeral.
- Antigravity (agy): status only; no planner route yet (honest).
Personal use on your own phone only.
"""
import json, os, secrets, shutil, subprocess, sys
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path

PORT = 8091
TOKEN_FILE = Path.home() / ".orbit-bridge-token"

def token():
    if TOKEN_FILE.exists():
        t = TOKEN_FILE.read_text().strip()
        if t: return t
    t = secrets.token_urlsafe(24)
    TOKEN_FILE.write_text(t)
    try: TOKEN_FILE.chmod(0o600)
    except OSError: pass
    return t

def child_env():
    return {k: v for k, v in os.environ.items()
            if not k.upper().startswith(("ANTHROPIC_", "CLAUDE", "OPENAI_", "ORBIT_"))
            and not k.upper().endswith(("_API_KEY", "_TOKEN"))}

def run(argv, timeout=120):
    try:
        r = subprocess.run(argv, capture_output=True, text=True,
                           stdin=subprocess.DEVNULL, env=child_env(),
                           cwd=str(Path.home()), timeout=timeout)
        return r.returncode, (r.stdout or "") + (r.stderr or "")
    except FileNotFoundError:
        return 127, "not installed"
    except subprocess.TimeoutExpired:
        return 124, "timeout"

def claude_argv(args):
    """Native claude if present, else proot Ubuntu claude (v2.3).
    Android/Termux is not an officially supported Claude Code
    platform (no Android binary; glibc vs Bionic), so the wizard
    installs Claude inside proot Ubuntu and the bridge calls it
    there. Login still happens officially by the user."""
    if shutil.which("claude"):
        return ["claude"] + args
    if shutil.which("proot-distro"):
        inner = "export PATH=\"$HOME/.local/bin:$PATH\"; exec claude " + " ".join(
            "'" + a.replace("'", "'\\''") + "'" for a in args)
        return ["proot-distro", "login", "ubuntu", "--", "bash", "-lc", inner]
    return None

def status(provider):
    if provider == "claude":
        argv = claude_argv(["auth", "status"])
        if argv is None: return "missing"
        code, out = run(argv, 60)
        try:
            data = json.loads(out[out.find("{"):out.rfind("}")+1])
        except Exception:
            low = out.lower()
            if "not installed" in low or "command not found" in low:
                return "missing"
            if "not logged" in low or "signed out" in low:
                return "signed-out"
            return "unknown"
        if data.get("loggedIn") is True and data.get("authMethod") == "claude.ai":
            return "signed-in"
        return "signed-out"
    if provider == "codex":
        if not shutil.which("codex"): return "missing"
        code, out = run(["codex", "login", "status"], 20)
        low = out.lower()
        if code != 0 or "not logged in" in low: return "signed-out"
        if "chatgpt" in low: return "signed-in"
        if "api key" in low: return "api-key-only"
        return "unknown"
    if provider == "agy":
        if not shutil.which("agy"): return "missing"
        code, _ = run(["agy", "login", "--status"], 20)
        return "signed-in" if code == 0 else "signed-out"
    return "unknown"

def plan(provider, prompt):
    st = status(provider)
    if st != "signed-in":
        return {"ok": False, "error": f"{provider} CLI status: {st}. "
                "Termux me official login command chalao."}
    if provider == "claude":
        argv = claude_argv(["-p", "--output-format", "json",
                "--tools", "", "--allowedTools", "",
                "--setting-sources", "", "--no-session-persistence",
                prompt])
        if argv is None:
            return {"ok": False, "error": "claude CLI status: missing"}
        code, out = run(argv, 180)
        if code != 0:
            return {"ok": False, "error": "Claude CLI failed: " + out[:300]}
        try:
            data = json.loads(out)
            if data.get("apiKeySource") not in (None, "none"):
                return {"ok": False, "error": "Claude would use an API key; stopped."}
            return {"ok": True, "text": str(data.get("result") or "")}
        except Exception:
            return {"ok": True, "text": out}
    if provider == "codex":
        argv = ["codex", "exec", "--skip-git-repo-check",
                "--sandbox", "read-only", "--ephemeral", prompt]
        code, out = run(argv, 180)
        if code != 0:
            return {"ok": False, "error": "Codex CLI failed: " + out[:300]}
        return {"ok": True, "text": out}
    return {"ok": False, "error": "Antigravity planner route not available yet; app handoff use karo."}

class Handler(BaseHTTPRequestHandler):
    def log_message(self, *a): pass
    def send_json(self, code, obj):
        body = json.dumps(obj).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers(); self.wfile.write(body)
    def authorized(self):
        return secrets.compare_digest(
            self.headers.get("X-Orbit-Token", ""), token())
    def do_GET(self):
        if not self.authorized():
            return self.send_json(403, {"ok": False, "error": "bad token"})
        if self.path.startswith("/status"):
            from urllib.parse import urlparse, parse_qs
            q = parse_qs(urlparse(self.path).query)
            provider = (q.get("provider") or ["claude"])[0]
            return self.send_json(200, {"ok": True, "provider": provider,
                                        "status": status(provider)})
        self.send_json(404, {"ok": False, "error": "not found"})
    def do_POST(self):
        if not self.authorized():
            return self.send_json(403, {"ok": False, "error": "bad token"})
        if self.path != "/plan":
            return self.send_json(404, {"ok": False, "error": "not found"})
        try:
            length = min(int(self.headers.get("Content-Length", "0")), 65536)
            data = json.loads(self.rfile.read(length) or b"{}")
        except Exception:
            return self.send_json(400, {"ok": False, "error": "bad json"})
        provider = str(data.get("provider") or "claude")
        prompt = str(data.get("prompt") or "")[:8000]
        if not prompt:
            return self.send_json(400, {"ok": False, "error": "empty prompt"})
        self.send_json(200, plan(provider, prompt))

if __name__ == "__main__":
    print("Orbit CLI bridge on http://127.0.0.1:%d" % PORT)
    print("Bridge token (Orbit app me paste karo):", token())
    print("Providers: claude / codex / agy(status only). Ctrl+C to stop.")
    HTTPServer(("127.0.0.1", PORT), Handler).serve_forever()
