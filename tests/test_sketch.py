"""A picture turned into pencil strokes, and drawn with the mouse."""

import math

import pytest

pytest.importorskip("numpy")
from PIL import Image, ImageDraw

from orbit import sketch


@pytest.fixture
def face():
    p = Image.new("RGB", (300, 360), "white")
    d = ImageDraw.Draw(p)
    d.ellipse((40, 40, 260, 330), outline="black", width=5)
    d.ellipse((90, 130, 120, 150), fill="black")
    d.ellipse((180, 130, 210, 150), fill="black")
    d.rectangle((110, 250, 190, 290), fill=(237, 28, 36))
    return p


def test_it_stays_on_the_canvas_and_in_time(face):
    box = (400, 200, 900, 700)
    strokes = sketch.plan(face, box)
    assert len(strokes) > 10
    assert all(400 <= x <= 900 and 200 <= y <= 700 for s in strokes for x, y in s)
    assert sum(map(sketch.seconds, strokes)) <= sketch.MAX_S


def test_a_busy_picture_is_cut_to_the_time():
    noise = Image.effect_noise((400, 400), 120).convert("RGB")
    assert sum(map(sketch.seconds, sketch.plan(noise, (0, 0, 1500, 1500)))) <= sketch.MAX_S * 1.05


def test_the_lines_are_where_the_picture_has_them(face):
    canvas = Image.new("L", (300, 360), 255)
    d = ImageDraw.Draw(canvas)
    for s in sketch.plan(face, (0, 0, 300, 360)):
        d.line(s, fill=0, width=3)
    for x, y in ((150, 42), (150, 328), (105, 140), (195, 140)):  # the outline and both eyes
        assert canvas.crop((x - 12, y - 12, x + 12, y + 12)).getextrema()[0] == 0
    assert canvas.crop((130, 170, 170, 220)).getextrema()[0] == 255  # nothing on the bare cheek


def test_an_empty_picture_has_no_lines():
    assert sketch.plan(Image.new("RGB", (200, 200), "white"), (0, 0, 500, 500)) == []


def test_colors(face):
    assert "red" in sketch.colors(face) and "green" not in sketch.colors(face)
    red = [p for s in sketch.plan(face, (0, 0, 300, 360), "red") for p in s]
    assert red and all(100 <= x <= 200 and 235 <= y <= 305 for x, y in red)


def test_a_curve_has_no_jumps():
    ring = [(100 * math.cos(a / 50), 100 * math.sin(a / 50)) for a in range(300)]
    path = sketch.points(ring)
    assert max(math.dist(a[:2], b[:2]) for a, b in zip(path, path[1:])) < 8


def test_stop_lifts_the_pen_at_once(monkeypatch):
    monkeypatch.setattr(sketch.time, "sleep", lambda s: None)
    sent = []
    done = sketch.draw([[(0, 0), (500, 0)]] * 3, lambda *e: sent.append(e), lambda: len(sent) > 50)
    assert done == 1 and sent[-1][0] == "up" and len(sent) <= 52
    assert [e[0] for e in sent].count("down") == [e[0] for e in sent].count("up")
