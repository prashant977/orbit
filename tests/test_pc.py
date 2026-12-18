"""Files and Windows settings: what is open to Orbit, and what is not."""

import asyncio
import os
import sys
from types import SimpleNamespace

import pytest

pytestmark = pytest.mark.skipif(sys.platform != "win32", reason="Windows only")

from orbit import pc  # noqa: E402


@pytest.fixture
def no_admin(monkeypatch):
    """GitHub's Windows runs the tests with administrator rights."""
    monkeypatch.setattr(pc.ctypes, "WinDLL", lambda name: SimpleNamespace(IsUserAnAdmin=lambda: 0))


@pytest.fixture
def files(tmp_path):
    home = tmp_path / "me"
    folders = {n.lower(): home / n for n in ("Desktop", "Documents", "Pictures")}
    for p in folders.values():
        p.mkdir(parents=True)
    (home / "AppData").mkdir()
    (home / "AppData/goa.txt").write_text("x")
    (home / "Pictures/Goa trip").mkdir()
    (home / "Pictures/Goa trip/goa beach.jpg").write_bytes(b"x")
    (home / "Documents/goa plan.txt").write_text("Fly on Friday", encoding="utf-8")
    (home / "Documents/passwords.txt").write_text("x")
    (tmp_path / "outside.txt").write_text("x")
    return pc.Files(home, folders, [])


def test_search_finds_names_by_kind_and_skips_what_is_closed(files):
    assert "goa beach.jpg" in files.search("goa beach")
    both = files.search("goa")
    assert "goa plan.txt" in both and "goa.txt" not in both
    only = files.search("goa", kind="images")
    assert "beach" in only and "plan" not in only
    assert files.search("passwords") == "Nothing found."
    assert files.search("goa", kind="folder").startswith("1 found")


@pytest.mark.parametrize(
    "path",
    ["../outside.txt", "AppData/goa.txt", "Documents/passwords.txt", ".ssh/config", "\\\\server\\share\\a.txt", "C:\\Windows\\win.ini",
     "Documents/goa plan.txt:hidden", "Documents/../../outside.txt", ""],
)  # fmt: skip
def test_closed_places(files, path):
    for action in (files.read, files.open, files.recycle):
        with pytest.raises(ValueError):
            action(path)


def test_read_write_and_never_overwrite(files):
    assert "Fly on Friday" in files.read("Documents/goa plan.txt")
    files.write("Desktop/list.txt", "milk")
    with pytest.raises(FileExistsError):
        files.write("Desktop/list.txt", "eggs")
    with pytest.raises(ValueError, match="new files"):
        files.write("Desktop/run.bat", "x")
    with pytest.raises(ValueError, match="already exists"):
        files.copy("Documents/goa plan.txt", "Documents")
    assert (files.folders["desktop"] / "list.txt").read_text() == "milk"


def test_move_renames_keeps_the_extension_and_stays_inside(files):
    files.move("Documents/goa plan.txt", "kerala plan")
    files.move("Documents/kerala plan.txt", "Desktop")
    assert (files.folders["desktop"] / "kerala plan.txt").exists()
    with pytest.raises(ValueError, match="inside itself"):
        files.copy("Pictures/Goa trip", "Pictures/Goa trip/again")
    for folder in ("Pictures", "home"):
        with pytest.raises(ValueError, match="own folders"):
            files.move(folder, "Desktop/x")
    with pytest.raises(ValueError):
        files.move("Desktop/kerala plan.txt", "../../x.txt")


def test_programs_are_not_opened(files, monkeypatch, no_admin):
    opened = []
    monkeypatch.setattr(os, "startfile", opened.append)
    (files.folders["desktop"] / "setup.exe").write_bytes(b"x")
    with pytest.raises(ValueError, match="not programs"):
        files.open("Desktop/setup.exe")
    files.open("Documents/goa plan.txt")
    assert [os.path.basename(p) for p in opened] == ["goa plan.txt"]


def test_with_administrator_rights_files_open_without_them(files, monkeypatch):
    ran = []
    monkeypatch.setattr(pc.ctypes, "WinDLL", lambda name: SimpleNamespace(IsUserAnAdmin=lambda: 1))
    monkeypatch.setattr(os, "startfile", lambda p: pytest.fail("opened with administrator rights"))
    monkeypatch.setattr(pc.subprocess, "Popen", lambda line, **k: ran.append(line))
    files.open("Documents/goa plan.txt")
    assert len(ran) == 1 and "explorer.exe" in ran[0] and ran[0].endswith('goa plan.txt"')


def test_settings_pages_and_values(files, monkeypatch, no_admin):
    opened = []
    monkeypatch.setattr(os, "startfile", opened.append)
    s = pc.System(files)
    s.settings("Wi-Fi settings")
    assert opened == ["ms-settings:network-wifi"]
    for bad in (lambda: s.settings("x & calc"), lambda: s.volume("loud"), lambda: s.brightness("101"), lambda: s.theme("blue"),
                lambda: s.wallpaper("Documents/goa plan.txt")):  # fmt: skip
        with pytest.raises(ValueError):
            bad()


@pytest.mark.parametrize("live, allow, done", [(True, True, True), (True, False, False), (False, True, False)])
def test_recycling_and_power_are_asked_and_practice_mode_does_nothing(files, monkeypatch, live, allow, done):
    from orbit.desktop import _Desk

    asked, ran = [], []

    async def ask(action, reason):
        asked.append(action)
        return allow

    engine = SimpleNamespace(
        live=live, killswitch=SimpleNamespace(stopped=False), ask_user=ask, pc=(files, pc.System(files))
    )
    desk = _Desk(engine, SimpleNamespace(_log=lambda *a, **k: None), None, None)
    monkeypatch.setattr(files, "recycle", lambda p: ran.append(p) or "ok")
    monkeypatch.setattr(engine.pc[1], "shutdown", lambda v: ran.append("off") or "ok")

    async def go():
        await desk.files("recycle", path="Documents/goa plan.txt")
        await desk.system("shutdown")
        assert "1 found" in await desk.files("search", query="plan")  # looking is always fine

    asyncio.run(go())
    assert bool(ran) is done and len(asked) == (2 if live else 0)
    if live:
        assert asked[0].endswith("goa plan.txt")
