"""A picture as pencil strokes: the outlines as lines, the dark parts as hatching.

A model cannot copy a face by guessing coordinates, so this traces the pixels.
Everything runs on this computer (numpy and Pillow)."""

from __future__ import annotations

import math
import time
from typing import Callable

import numpy as np
from PIL import Image, ImageEnhance, ImageFilter, ImageOps

Stroke = list[tuple[float, float]]

SIZE = 640  # the picture is traced at this many pixels along its longer edge
SHADES = ((0.50, 9, 1), (0.34, 9, -1), (0.18, 6, 1))  # darker than, pixels between the lines, slope
MAX_S = 75.0  # how long the drawing may take
# The colours of Paint's own palette, so each one is a single click there.
COLORS = {
    "black": 0x000000, "dark gray": 0x7F7F7F, "dark red": 0x880015, "red": 0xED1C24, "orange": 0xFF7F27,
    "yellow": 0xFFF200, "green": 0x22B14C, "turquoise": 0x00A2E8, "indigo": 0x3F48CC, "purple": 0xA349A4,
    "white": 0xFFFFFF, "light gray": 0xC3C3C3, "brown": 0xB97A57, "rose": 0xFFAEC9, "gold": 0xFFC90E,
    "light yellow": 0xEFE4B0, "lime": 0xB5E61D, "light turquoise": 0x99D9EA, "blue-gray": 0x7092BE, "lavender": 0xC8BFE7,
}  # fmt: skip
MAX_COLORS, COLOR_GAP, COLOR_MAX_S = 7, 5.0, 30.0  # screen pixels between the lines of a colour
STEP = 4.0  # screen pixels between two points of a curve
PEN_S = 0.012  # to put the pen down and lift it


def _thin(ink: np.ndarray) -> np.ndarray:
    """Lines one pixel wide (Zhang and Suen)."""
    ink = np.pad(ink, 1).astype(np.uint8)
    while True:
        before = ink.sum()
        for first in (True, False):
            n = [
                np.roll(ink, s, (0, 1)) for s in ((1, 0), (1, -1), (0, -1), (-1, -1), (-1, 0), (-1, 1), (0, 1), (1, 1))
            ]
            around = sum(n)
            turns = sum((n[i] == 0) & (n[(i + 1) % 8] == 1) for i in range(8))
            up, right, down, left = n[0], n[2], n[4], n[6]
            a, b = (up * right * down, right * down * left) if first else (up * right * left, up * down * left)
            ink[(ink == 1) & (around >= 2) & (around <= 6) & (turns == 1) & (a == 0) & (b == 0)] = 0
        if ink.sum() == before:
            return ink[1:-1, 1:-1].astype(bool)


def _trace(ink: np.ndarray) -> list[Stroke]:
    """Follow the thin lines from end to end."""
    left = {(int(x), int(y)) for y, x in np.argwhere(ink)}
    around = ((1, 0), (0, 1), (-1, 0), (0, -1), (1, 1), (-1, 1), (-1, -1), (1, -1))

    def walk(at: tuple[int, int]) -> Stroke:
        path, way = [at], (0, 0)
        while True:
            x, y = path[-1]
            near = [(dx, dy) for dx, dy in around if (x + dx, y + dy) in left]
            if not near:
                return path
            way = max(near, key=lambda d: (d[0] * way[0] + d[1] * way[1]) / math.hypot(*d))  # straight on
            path.append((x + way[0], y + way[1]))
            left.discard(path[-1])

    ends = [p for p in left if sum((p[0] + dx, p[1] + dy) in left for dx, dy in around) == 1]
    out = []
    for p in [*ends, *sorted(left)]:
        if p in left:
            left.discard(p)
            out.append(walk(p)[::-1][:-1] + walk(p))
    return out


def _hatch(area: np.ndarray, gap: int, slope: int) -> list[Stroke]:
    """Parallel slanted lines over the True part of `area`."""
    h, w = area.shape
    out: list[Stroke] = []
    for start in range(-h, w + h, gap):
        ys = np.arange(h)
        xs = start + slope * ys
        on = (xs >= 0) & (xs < w)
        on[on] = area[ys[on], xs[on]]
        edges = np.flatnonzero(np.diff(np.concatenate([[0], on.astype(np.int8), [0]])))
        out += [
            [(float(xs[a]), float(a)), (float(xs[b - 1]), float(b - 1))]
            for a, b in zip(edges[::2], edges[1::2])
            if b - a >= 7
        ]
    return out


def _smooth(path: Stroke) -> Stroke:
    """Without the steps the pixels left in it; the ends stay."""
    p = np.array(path, float)
    for _ in range(3):
        p[1:-1] = (p[:-2] + 2 * p[1:-1] + p[2:]) / 4
    return [(float(x), float(y)) for x, y in p]


def _sized(picture: Image.Image) -> Image.Image:
    scale = SIZE / max(picture.size)
    return picture.resize([max(8, round(s * scale)) for s in picture.size], Image.Resampling.LANCZOS)


def length(path: Stroke) -> float:
    return sum(math.dist(a, b) for a, b in zip(path, path[1:]))


def trace(picture: Image.Image) -> tuple[list[Stroke], list[Stroke], tuple[int, int]]:
    """(outlines, shading, size): strokes in the pixels of a picture that large."""
    grey = _sized(ImageOps.autocontrast(ImageOps.grayscale(picture), cutoff=1))

    def blurred(radius: float) -> np.ndarray:
        return np.asarray(grey.filter(ImageFilter.GaussianBlur(radius)), float) / 255

    near, far = blurred(1.2), blurred(3.0)
    lines = [_smooth(s) for s in _trace(_thin(near - far < -0.016)) if len(s) >= 9]
    tone = blurred(2.6)
    return lines, [s for dark, gap, slope in SHADES for s in _hatch(tone < dark, gap, slope)], grey.size


def _nearest(picture: Image.Image) -> np.ndarray:
    """For every pixel, which of COLORS is the closest to the eye."""
    vivid = ImageEnhance.Color(_sized(picture.convert("RGB")).filter(ImageFilter.MedianFilter(9))).enhance(1.8)
    lab = np.asarray(vivid.filter(ImageFilter.GaussianBlur(4)).convert("LAB"), float)
    swatches = Image.new("RGB", (len(COLORS), 1))
    swatches.putdata([(c >> 16, c >> 8 & 255, c & 255) for c in COLORS.values()])
    known = np.asarray(swatches.convert("LAB"), float)[0]
    # Pillow stores a and b as signed bytes.
    lab[..., 1:], known[:, 1:] = (lab[..., 1:] + 128) % 256, (known[:, 1:] + 128) % 256
    # The hue counts more than the brightness: pale skin is not grey.
    return ((lab[:, :, None] - known) ** 2 @ np.array([0.35, 1.0, 1.0])).argmin(axis=2)


def colors(picture: Image.Image) -> list[str]:
    """The colours that make up the picture, the largest first, without the paper's white."""
    near = _nearest(picture)
    share = np.bincount(near.ravel(), minlength=len(COLORS)) / near.size
    names = list(COLORS)
    return [names[i] for i in np.argsort(-share) if share[i] > 0.01 and names[i] != "white"][:MAX_COLORS]


def _in_order(strokes: list[Stroke]) -> list[Stroke]:
    """Each next stroke starts near where the last one ended."""
    if not strokes:
        return []
    ends = np.array([[s[0], s[-1]] for s in strokes])
    left = np.ones(len(strokes), bool)
    out, at = [], ends[0][0]
    for _ in strokes:
        far = np.abs(ends - at).sum(axis=2)
        far[~left] = np.inf
        i, end = divmod(int(far.argmin()), 2)
        left[i] = False
        out.append(strokes[i][::-1] if end else strokes[i])
        at = ends[i][1 - end]
    return out


def points(stroke: Stroke) -> list[tuple[float, float, float]]:
    """(x, y, seconds to wait after it): slower where the line bends."""
    if len(stroke) == 2:
        (x1, y1), (x2, y2) = stroke
        n = max(2, math.ceil(math.dist(*stroke) / 12))
        return [(x1 + (x2 - x1) * i / n, y1 + (y2 - y1) * i / n, 0.003) for i in range(n + 1)]
    kept = [stroke[0]]
    for p in stroke[1:-1]:
        if math.dist(p, kept[-1]) >= STEP:
            kept.append(p)
    kept.append(stroke[-1])
    out = [(*kept[0], 0.004)]
    for a, b, c in zip(kept, kept[1:], kept[2:]):
        bend = abs(
            math.remainder(math.atan2(c[1] - b[1], c[0] - b[0]) - math.atan2(b[1] - a[1], b[0] - a[0]), math.tau)
        )
        out.append((*b, 0.003 + 0.007 * min(1.0, bend / 0.6)))
    return [*out, (*kept[-1], 0.004)]


def seconds(stroke: Stroke) -> float:
    return PEN_S + sum(p[2] for p in points(stroke))


def plan(picture: Image.Image, box: tuple[float, float, float, float], color: str = "") -> list[Stroke]:
    """The strokes that draw `picture` inside `box` (x1, y1, x2, y2): the
    outlines, then the shading. What does not fit in MAX_S is left out, the
    shortest lines first, and the shading evenly. With `color`, one of COLORS:
    only the parts of that colour, filled in for a thick pen."""
    if color:
        area = _nearest(picture) == list(COLORS).index(color)
        (h, w), lines, shading = area.shape, [], []
    else:
        lines, shading, (w, h) = trace(picture)
    x1, y1, x2, y2 = box
    k = 0.96 * min((x2 - x1) / w, (y2 - y1) / h)
    ox, oy = (x1 + x2 - k * w) / 2, (y1 + y2 - k * h) / 2

    def placed(strokes: list[Stroke]) -> list[Stroke]:
        return [[(ox + k * x, oy + k * y) for x, y in s] for s in strokes]

    if color:
        shading = _hatch(area, max(1, round(COLOR_GAP * math.sqrt(2) / k)), 1)
    most = COLOR_MAX_S if color else MAX_S
    left, kept = most * 0.7, []
    for s in placed(sorted(lines, key=length, reverse=True)):
        if (left := left - seconds(s)) < 0:
            break
        kept.append(s)
    dark = placed(shading)
    room = most - sum(map(seconds, kept))
    dark = dark[:: max(1, math.ceil(sum(map(seconds, dark)) / room))]
    return _in_order(kept) + _in_order(dark)


def draw(strokes: list[Stroke], post: Callable[[str, float, float], None], stopped: Callable[[], bool]) -> int:
    """Draw with the mouse: `post` takes move, down, drag or up. Returns how
    many strokes were finished; `stopped` is asked before every point."""
    for done, stroke in enumerate(strokes):
        if stopped():
            return done
        path = points(stroke)
        x, y, _ = path[0]
        post("move", x, y)
        time.sleep(PEN_S / 2)
        post("down", x, y)
        try:
            for x, y, wait in path[1:]:
                if stopped():
                    return done
                post("drag", x, y)
                time.sleep(wait)
        finally:
            post("up", x, y)
        time.sleep(PEN_S / 2)
    return len(strokes)
