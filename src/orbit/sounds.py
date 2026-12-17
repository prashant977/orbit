"""Whether two transcripts sound alike, also when one is in Hindi letters and the other is not."""

from __future__ import annotations

import re


def distance(part, whole) -> float:
    """How much of `part` has to change for it to be somewhere in `whole`, 0 to 1."""
    row = [0] * (len(whole) + 1)
    for i, a in enumerate(part, 1):
        was, row = row, [i]
        for j, b in enumerate(whole, 1):
            row.append(min(was[j - 1] + (a != b), was[j] + 1, row[j - 1] + 1))
    return min(row) / max(1, len(part))


LETTERS = str.maketrans(
    {c: k for k, cs in {
        "K": "ckqgकखगघ", "S": "sjzxचछजझशषस", "T": "tdटठडढतथदध", "P": "pbपबभ", "F": "fvwफव", "N": "mnमनणङञंँ", "R": "lrलरळ",
    }.items() for c in cs}
)  # fmt: skip


def sounds(text: str) -> str:
    """The consonants, roughly, so that "weather" and "वेदर" look alike."""
    text = re.sub(r"tion|[cst]+h", lambda m: "t" if m[0] == "th" else "sn" if m[0] == "tion" else "s", text.lower())
    text = re.sub(r"gh|wh|ph", lambda m: {"gh": "", "wh": "w", "ph": "f"}[m[0]], text)
    return re.sub(r"(.)\1+", r"\1", re.sub(r"[^A-Z]+", "", text.translate(LETTERS)))
