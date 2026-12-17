"""OrbitSetup.exe downloads the same pinned files the engine looks for."""

import importlib.util
from pathlib import Path

from orbit.audio import local_speech, tts

PACKAGING = Path(__file__).resolve().parents[1] / "clients/windows/packaging"
SETUP = (PACKAGING / "Orbit.iss").read_text(encoding="utf-8-sig")


def _downloads():
    spec = importlib.util.spec_from_file_location("setup_downloads", PACKAGING / "setup_downloads.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def test_every_part_is_pinned_and_lands_where_the_engine_looks():
    module = _downloads()
    parts = module.parts("https://registry.npmjs.org/codex.tgz", "a" * 64)
    files = [f for items in parts.values() for f in items]
    assert all(url.startswith("https://") and len(sha) == 64 for _, _, _, url, sha, _ in files)
    assert len({f[0] for f in files}) == len(files), "two downloads share a name"
    for part, spec in (("parakeet", "parakeet:v3"), ("hindi", "indicconformer:hi"), ("whisper", "whisper:small")):
        model = local_speech.MODELS[spec]
        assert {f[2] for f in parts[part]} == set(model.files)
        assert {f[1] for f in parts[part]} == {f"models\\{model.folder}"}
    assert {f[2] for f in parts["voice"]} == set(tts.FILES)
    text = module.render("https://registry.npmjs.org/codex.tgz", "a" * 64)
    for part in parts:
        assert f"if Part = '{part}' then" in text and f"AddPart('{part}')" in SETUP


def test_the_setup_pictures_are_there():
    pictures = PACKAGING / "pictures"
    assert len(list(pictures.glob("orb-*.png"))) == 36 and "#define Frames 36" in SETUP
    for name in ("tour-listen", "tour-think", "tour-answer", "panel-ask", "panel-ready"):
        assert f"'{name}.png'" in SETUP and (pictures / f"{name}.png").is_file()
