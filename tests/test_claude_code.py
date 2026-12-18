"""The Claude Code route: which program runs, with what, and what Claude may do."""

import asyncio
import json
import sys

import pytest

from orbit import claude_code as cc


def test_finds_the_program_only_in_install_folders(tmp_path, monkeypatch):
    monkeypatch.setattr(cc.sys, "platform", "win32")
    ext = tmp_path / ".vscode/extensions"
    for version in ("2.1.9", "2.1.348"):
        exe = ext / f"anthropic.claude-code-{version}-win32-x64/resources/native-binary/claude.exe"
        exe.parent.mkdir(parents=True)
        exe.touch()
    planted = tmp_path / "somewhere/claude.exe"
    planted.parent.mkdir()
    planted.touch()
    env = {"APPDATA": str(tmp_path / "Roaming"), "PATH": str(planted.parent)}
    assert "2.1.348" in cc.find_program(env, tmp_path)
    assert cc.find_program(env, tmp_path / "nobody") is None
    assert cc.find_program({**env, "ORBIT_CLAUDE_BIN": "claude.exe"}, tmp_path) is None  # not absolute
    assert cc.find_program({**env, "ORBIT_CLAUDE_BIN": str(planted)}, tmp_path) == str(planted)


def test_finds_the_program_on_ubuntu_and_macos(tmp_path, monkeypatch):
    monkeypatch.setattr(cc.sys, "platform", "linux")
    installed = tmp_path / ".local/bin/claude"
    installed.parent.mkdir(parents=True)
    installed.touch()
    assert cc.find_program({"PATH": "x"}, tmp_path) == str(installed)


@pytest.mark.parametrize(
    "status, plan",
    [
        ({"loggedIn": True, "authMethod": "claude.ai", "subscriptionType": "pro", "email": "x"}, "pro"),
        ({"loggedIn": True, "authMethod": "console"}, None),
        ({"loggedIn": False}, None),
    ],
)
def test_the_plan_it_is_signed_in_with(monkeypatch, status, plan):
    monkeypatch.setattr(cc.subprocess, "run", lambda *a, **k: type("R", (), {"stdout": json.dumps(status)}))
    assert cc.plan("claude") == plan


@pytest.mark.skipif(sys.platform != "win32", reason="elsewhere it runs in a terminal window")
@pytest.mark.parametrize("code, plan, ok", [(0, "pro", True), (1, "pro", False), (0, None, False)])
def test_sign_in_is_claude_codes_own(monkeypatch, code, plan, ok):
    ran = []

    class Window:
        returncode = code

        def __init__(self, args, **kw):
            ran.append((args, kw["env"]))

        def poll(self):
            return code

    monkeypatch.setenv("ANTHROPIC_API_KEY", "k")
    monkeypatch.setattr(cc.subprocess, "Popen", Window)
    monkeypatch.setattr(cc, "plan", lambda exe: plan)
    assert asyncio.run(cc.sign_in("claude")) is ok
    assert ran[0][0] == ["claude", "auth", "login", "--claudeai"] and "ANTHROPIC_API_KEY" not in ran[0][1]


def test_sign_in_on_ubuntu_and_macos_uses_a_terminal_window(monkeypatch):
    async def follow(argv, done, env):
        assert argv == ["claude", "auth", "login", "--claudeai"] and "ANTHROPIC_API_KEY" not in env
        return done()

    monkeypatch.setenv("ANTHROPIC_API_KEY", "k")
    monkeypatch.setattr(cc.sys, "platform", "linux")
    monkeypatch.setattr(cc.terminal, "follow", follow)
    monkeypatch.setattr(cc, "plan", lambda exe: "pro")
    assert asyncio.run(cc.sign_in("claude")) is True


@pytest.mark.parametrize("code, plan, ok", [(0, None, True), (1, None, False), (0, "pro", False)])
def test_sign_out_is_claude_codes_own_and_is_checked(monkeypatch, code, plan, ok):
    ran = []
    monkeypatch.setattr(cc.subprocess, "run", lambda a, **k: ran.append(a) or type("R", (), {"returncode": code}))
    monkeypatch.setattr(cc, "plan", lambda exe: plan)
    assert cc.sign_out("claude") is ok
    assert ran == [["claude", "auth", "logout"]]


def test_no_key_reaches_claude_code():
    env = {
        "Path": "x",
        "ANTHROPIC_API_KEY": "k",
        "ANTHROPIC_BASE_URL": "u",
        "OPENAI_API_KEY": "k",
        "CLAUDE_CODE_OAUTH_TOKEN": "t",
        "CLAUDECODE": "1",
        "CLAUDE_CONFIG_DIR": "c",
    }
    assert cc.child_env(env) == {
        "Path": "x",
        "CLAUDE_CONFIG_DIR": "c",
        "DISABLE_AUTOUPDATER": "1",
        "MCP_TOOL_TIMEOUT": "600000",
    }


def test_a_session_with_other_tools_or_a_key_is_refused():
    good = {"tools": list(cc.TOOLS), "apiKeySource": "none"}
    cc.check_session(good)
    for bad in ({"tools": [*cc.TOOLS, "Bash"]}, {"tools": []}, {"apiKeySource": "ANTHROPIC_API_KEY"}):
        with pytest.raises(cc.ClaudeCodeError):
            cc.check_session({**good, **bad})


class FakeDesk(cc.Desk):
    def __init__(self):
        self.ran = []

    async def look(self):
        return "Screenshot 10x10", b"jpg"

    async def act(self, lines):
        self.ran += lines
        return "ran", b"jpg"


def test_tool_server_needs_its_token_and_a_running_request():
    httpx = pytest.importorskip("httpx")

    async def go():
        server = cc.ToolServer()
        await server.start()
        url = f"http://127.0.0.1:{server.port}/mcp"
        call = {
            "jsonrpc": "2.0",
            "id": 1,
            "method": "tools/call",
            "params": {"name": "act", "arguments": {"lines": ["click 1 2"]}},
        }
        headers = {"Accept": "application/json, text/event-stream"}
        auth = {**headers, "Authorization": f"Bearer {server.token}"}
        try:
            async with httpx.AsyncClient(trust_env=False) as http:
                assert (await http.post(url, json=call, headers=headers)).status_code == 403
                assert (await http.post(url, json=call, headers=auth)).json()["result"]["isError"]
                server.desk = desk = FakeDesk()
                content = (await http.post(url, json=call, headers=auth)).json()["result"]["content"]
            assert desk.ran == ["click 1 2"]
            assert [c["type"] for c in content] == ["text", "image"]
        finally:
            await server.stop()

    asyncio.run(go())


@pytest.mark.parametrize(
    "result, expected",
    [
        ({"result": "Opened it."}, "Opened it."),
        ({"is_error": True, "result": "usage limit reached"}, cc.ClaudeCodeError),
    ],
)
def test_request_through_a_stand_in_program(monkeypatch, tmp_path, result, expected):
    script = tmp_path / "claude.py"
    events = [
        {"type": "system", "subtype": "init", "tools": list(cc.TOOLS), "apiKeySource": "none"},
        {"type": "assistant", "message": {"content": [{"type": "text", "text": "On it."}]}},
        {"type": "result", **result},
    ]
    script.write_text(
        f"import sys\nsys.stdin.readline()\nfor e in {[json.dumps(e) for e in events]!r}: print(e, flush=True)\n"
    )
    claude = cc.ClaudeCode("unused")
    claude._dir = str(tmp_path / "work")
    (tmp_path / "work").mkdir()
    monkeypatch.setattr(claude, "argv", lambda: [sys.executable, str(script)])
    said = []

    async def go():
        try:
            return await claude.run("open Notepad", FakeDesk(), said.append)
        finally:
            assert claude.tools.desk is None
            await claude.close()

    if expected is cc.ClaudeCodeError:
        with pytest.raises(expected, match="usage limit"):
            asyncio.run(go())
    else:
        assert asyncio.run(go()) == expected
        assert said == ["On it."]


def test_a_used_up_plan_is_said_plainly():
    async def go():
        out = asyncio.StreamReader()
        said = "You've hit your 5-hour limit · resets 5am (Asia/Kolkata)"
        out.feed_data(json.dumps({"type": "result", "is_error": True, "result": said}).encode() + b"\n")
        out.feed_eof()
        await cc.ClaudeCode("x")._follow(type("P", (), {"stdout": out}), print)

    with pytest.raises(cc.ClaudeCodeError, match="limit until 5am\\. Simple"):
        asyncio.run(go())
