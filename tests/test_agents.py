"""ChatGPT, Gemini, DeepSeek and OpenRouter with the desktop app's tools."""

import asyncio
import json

import pytest

from orbit import codex_agent, desk_tools, key_agent
from orbit.providers.base import ProviderError


class Desk:
    def __init__(self):
        self.ran = []

    async def look(self):
        return "Screenshot 100x100", b"jpeg"

    async def act(self, lines):
        self.ran.append(lines)
        return "ok", b"new"

    async def files(self, action, **kw):
        self.ran.append((action, kw["query"]))
        return "1 found"

    async def system(self, action, value):
        self.ran.append((action, value))
        return "Volume 30%"

    async def show(self, *a):
        self.ran.append(a)
        return "Shown"


def test_bad_calls_are_answers_the_model_can_correct():
    async def go():
        d = Desk()
        for name, args in (
            ("shell", {}),
            ("act", None),
            ("act", {"lines": "click 1 2"}),
            ("files", {"query": "x"}),
            ("show", {"shape": "point", "x": "5"}),
        ):
            text, jpeg = await desk_tools.call(d, name, args)
            assert jpeg is None and ("no tool" in text or text.startswith("Not done"))
        assert d.ran == []
        await desk_tools.call(d, "show", {"shape": "point", "x": 5.4, "y": 6, "extra": 1})
        assert d.ran == [("point", 5, 6, 0, 0, "")]

    asyncio.run(go())


@pytest.mark.parametrize(
    "vendor, model, grid",
    [
        ("gemini", "gemini-3.1-flash-lite", True),
        ("deepseek", "deepseek-flash", True),
        ("openrouter", "anthropic/claude", False),
    ],
)
def test_key_agent_runs_tools_until_the_answer(monkeypatch, vendor, model, grid):
    sent, said = [], []
    signed = {
        "id": "c1",
        "function": {"name": "act", "arguments": '{"lines": ["click 5 5"]}'},
        "extra_content": {"google": {"thought_signature": "s"}},
    }
    answers = [
        {"role": "assistant", "content": None, "tool_calls": [signed]},
        {
            "role": "assistant",
            "content": "",
            "tool_calls": [{"id": "c2", "function": {"name": "system", "arguments": "not json"}}],
        },
        {"role": "assistant", "content": "Done."},
    ]

    async def post(url, *, headers, payload, timeout):
        sent.append(json.loads(json.dumps(payload)))
        assert headers == {"Authorization": "Bearer k"}
        return {"choices": [{"message": answers[len(sent) - 1]}]}

    monkeypatch.setattr(key_agent, "post_json", post)
    agent, desk = key_agent.KeyAgent(vendor, model, "k", "low", "SYSTEM"), Desk()
    assert agent.grid is grid and ("0 to 1000" in agent.system) is grid
    assert asyncio.run(agent.run("click it", desk, said.append)) == "Done."
    assert desk.ran == [["click 5 5"]] and said == ["Done."]
    second = sent[1]["messages"]
    assert second[2]["tool_calls"][0]["extra_content"]  # Gemini's signature goes back
    assert (
        second[3] == {"role": "tool", "tool_call_id": "c1", "content": "ok"}
        and second[4]["content"][0]["type"] == "image_url"
    )
    assert "Not done" in sent[2]["messages"][-1]["content"]
    assert "click it" in agent._context()


def test_old_screenshots_are_dropped():
    m = [key_agent._picture(f"t{i}", b"x") for i in range(4)]
    key_agent._drop_old_pictures(m)
    assert [isinstance(x["content"], list) for x in m] == [False, False, True, True]


@pytest.mark.parametrize(
    "error, says",
    [
        ("HTTP 401 from x: bad", "did not accept the key"),
        ("HTTP 400: API key not valid", "did not accept"),
        ("HTTP 402 from x", "no credit"),
        ("HTTP 429 from x", "limit"),
    ],
)
def test_key_problems_are_said_plainly(error, says):
    assert says in key_agent.KeyAgent("gemini", "gemini-x", "k", "low", "")._problem(error)


def follow(*messages):
    replies, said, desk = [], [], Desk()

    class Client:
        async def reply(self, msg, result=None, error=None):
            replies.append(result or error)

    async def go():
        q = asyncio.Queue()
        for m in messages:
            q.put_nowait(m)
        return await codex_agent.CodexAgent("x", "", "low", "")._follow(Client(), q, desk, said.append)

    return go, desk, replies, said


def call(tool, args, n=1, method="item/tool/call"):
    return {"id": n, "method": method, "params": {"tool": tool, "callId": "a", "arguments": args}}


def test_codex_runs_orbits_tools_once_and_answers():
    done = {"method": "item/completed", "params": {"item": {"type": "agentMessage", "text": "All set."}}}
    end = {"method": "turn/completed", "params": {"turn": {"status": "completed"}}}
    go, desk, replies, said = follow(
        call("act", {"lines": ["press cmd"]}), call("act", {"lines": ["press cmd"]}, 2), done, end
    )
    assert asyncio.run(go()) == "All set." and said == ["All set."]
    assert desk.ran == [["press cmd"]] and len(replies) == 2
    assert [c["type"] for c in replies[0]["contentItems"]] == ["inputText", "inputImage"]


@pytest.mark.parametrize(
    "message",
    [
        call("shell", {}),
        call("act", {}, method="item/commandExecution/requestApproval"),
        {"method": "item/started", "params": {"item": {"type": "commandExecution"}}},
        {"method": "error", "params": {"error": {"message": "You've hit your usage limit"}}},
        None,
    ],
)
def test_codex_is_stopped_at_anything_else(message):
    go, desk, _, _ = follow(message)
    with pytest.raises(ProviderError):
        asyncio.run(go())
    assert desk.ran == []


def test_codex_is_found_only_in_install_folders_and_gets_no_keys(tmp_path, monkeypatch):
    monkeypatch.setattr(codex_agent.sys, "platform", "win32")
    env = {
        "APPDATA": str(tmp_path / "R"),
        "LOCALAPPDATA": str(tmp_path / "L"),
        "PATH": str(tmp_path),
        "OPENAI_API_KEY": "k",
        "SystemRoot": "C:\\Windows",
    }
    (tmp_path / "codex.exe").touch()
    assert codex_agent.find_program(env, tmp_path) is None
    ours = tmp_path / "tools/codex/codex.exe"
    ours.parent.mkdir(parents=True)
    ours.touch()
    assert codex_agent.find_program({**env, "ORBIT_TOOLS_DIR": str(tmp_path / "tools")}, tmp_path) == str(ours)
    child = codex_agent.child_env(env)
    assert "OPENAI_API_KEY" not in child and str(tmp_path) not in child["PATH"].split(";")


@pytest.mark.parametrize("code, plan, ok", [(0, None, True), (1, None, False), (0, "ChatGPT", False)])
def test_codex_signs_out_and_it_is_checked(monkeypatch, code, plan, ok):
    ran = []
    monkeypatch.setattr(codex_agent, "_run", lambda a: ran.append(a) or type("R", (), {"returncode": code}))
    monkeypatch.setattr(codex_agent, "plan", lambda exe: plan)
    assert codex_agent.sign_out("codex") is ok
    assert ran == [["codex", "logout"]]
