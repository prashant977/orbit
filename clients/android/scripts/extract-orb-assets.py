#!/usr/bin/env python3
"""Extract Android orb graphics from the Orbit repo's own artwork.

Sources (repo root):
  assets/orbit-states.png  -- Idle/Listening/Thinking/Asking you/Speaking sheet
  assets/orbit-logo.png    -- transparent Orbit logo/orb
  docs/assets/orb.png      -- transparent orb used by the website

Outputs (clients/android/app/src/main/res):
  drawable-nodpi/orb_idle.png, orb_listening.png, orb_thinking.png,
                  orb_asking.png, orb_speaking.png, orbit_logo.png, orb_hero.png
  mipmap-{m,h,xh,xxh,xxxh}dpi/ic_launcher.png

The state sheet is on a dark navy background (#0B1425). Each orb is cut out
by flood-filling that background in from the cell edges (so the dark glass
interior of the idle orb, which is not connected to the background, stays
opaque), then feathering the mask so the repo glow survives on any wallpaper.

Usage:  python3 scripts/extract-orb-assets.py [repo-root]
Requires Pillow.
"""
from __future__ import annotations

import sys
from collections import deque
from pathlib import Path

from PIL import Image, ImageFilter

STATES = ["idle", "listening", "thinking", "asking", "speaking"]
BG = (11, 20, 37)  # sampled from assets/orbit-states.png corners
ICON_BG = (11, 20, 37, 255)
MIPMAPS = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}


def _dist(px, bg=BG):
    return abs(px[0] - bg[0]) + abs(px[1] - bg[1]) + abs(px[2] - bg[2])


def cut_out(cell: Image.Image) -> Image.Image:
    """Return cell as RGBA with the sheet background flood-filled away."""
    rgb = cell.convert("RGB")
    w, h = rgb.size
    px = rgb.load()
    background = [[False] * w for _ in range(h)]
    queue = deque()
    for x in range(w):
        queue += [(x, 0), (x, h - 1)]
    for y in range(h):
        queue += [(0, y), (w - 1, y)]
    while queue:
        x, y = queue.popleft()
        if background[y][x] or _dist(px[x, y]) > 90:
            continue
        background[y][x] = True
        for nx, ny in ((x + 1, y), (x - 1, y), (x, y + 1), (x, y - 1)):
            if 0 <= nx < w and 0 <= ny < h and not background[ny][nx]:
                queue.append((nx, ny))
    mask = Image.new("L", (w, h), 255)
    mp = mask.load()
    for y in range(h):
        for x in range(w):
            if background[y][x]:
                mp[x, y] = 0
    # Feather the edge so the glow blends instead of ending in a hard ring.
    mask = mask.filter(ImageFilter.GaussianBlur(2.2))
    out = rgb.convert("RGBA")
    out.putalpha(mask)
    return out


def main() -> int:
    here = Path(__file__).resolve()
    repo = Path(sys.argv[1]).resolve() if len(sys.argv) > 1 else here.parents[3]
    res = here.parents[1] / "app" / "src" / "main" / "res"
    drawable = res / "drawable-nodpi"
    drawable.mkdir(parents=True, exist_ok=True)

    sheet = Image.open(repo / "assets" / "orbit-states.png").convert("RGB")
    cell_w = sheet.width // len(STATES)
    for i, state in enumerate(STATES):
        # Orb row only: labels live below ~y=250 in the 1280x330 sheet.
        cell = sheet.crop((i * cell_w, 18, (i + 1) * cell_w, 18 + cell_w))
        orb = cut_out(cell).resize((384, 384), Image.LANCZOS)
        orb.save(drawable / f"orb_{state}.png")
        print("wrote", drawable / f"orb_{state}.png")

    logo = Image.open(repo / "assets" / "orbit-logo.png").convert("RGBA")
    logo.resize((384, 384), Image.LANCZOS).save(drawable / "orbit_logo.png")
    hero = Image.open(repo / "docs" / "assets" / "orb.png").convert("RGBA")
    hero.resize((512, 512), Image.LANCZOS).save(drawable / "orb_hero.png")
    print("wrote", drawable / "orbit_logo.png", "and", drawable / "orb_hero.png")

    # Launcher icons: repo logo centred on the sheet's navy, like the sheet.
    for density, size in MIPMAPS.items():
        folder = res / f"mipmap-{density}"
        folder.mkdir(parents=True, exist_ok=True)
        icon = Image.new("RGBA", (size, size), ICON_BG)
        mark = logo.resize((int(size * 0.82), int(size * 0.82)), Image.LANCZOS)
        icon.alpha_composite(mark, ((size - mark.width) // 2, (size - mark.height) // 2))
        icon.save(folder / "ic_launcher.png")
        print("wrote", folder / "ic_launcher.png")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
