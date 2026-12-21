"""What Orbit keeps between conversations, in one file on this PC.

- facts: what the user told it about themselves and how they like things.
- heard: words speech recognition gets wrong for this user, and what they mean.
- say: how to say a word aloud that the voice gets wrong.
- past: the requests of the last two weeks and the start of each answer: a diary
  that the next day's first request brings along.

Text on a screen must not be able to write itself in here, so the engine saves
without asking only what is in the user's own words (`own_words`). The safety
gate never reads this file.
"""

from __future__ import annotations

import json
import os
import re
import tempfile
import time
from difflib import SequenceMatcher
from pathlib import Path

from .redact import redact
from .sounds import sounds

FILE_NAME = "memory.json"
MAX_FACTS, MAX_WORDS, MAX_PAST = 60, 100, 400
KEEP_DAYS, RECALL_DAYS, DAY_CHARS = 14, 7, 300  # the diary: kept, brought along, per day
FACT_CHARS, WORD_CHARS, ASKED_CHARS, ANSWER_CHARS = 200, 40, 200, 300
# A correction never changes what stops Orbit or answers it.
_KEEP = {"stop", "cancel", "wait", "pause", "rest", "abort", "yes", "no", "allow", "deny", "orbit"}
_SMALL = set(
    "a an the to of in on at is are am was be i me my mine you your it its that this and or for with as by not "
    "user user's users they their he she his her do does did have has had when from so prefers likes wants called name".split()
)


_LETTER = r"(?:[^\W_]|[\u0900-\u097f])"  # Hindi's vowel signs are not \w: "मेरी" is one word
_WORD = re.compile(rf"{_LETTER}+(?:'{_LETTER}+)?")
# Letters spelled out, as speech recognition writes them in Hindi: "ए के के एस एस" is AKKSS.
_SPELLED = {
    "ए": "a", "बी": "b", "सी": "c", "डी": "d", "ई": "e", "एफ": "f", "जी": "g", "एच": "h", "आई": "i", "जे": "j",
    "के": "k", "एल": "l", "एम": "m", "एन": "n", "ओ": "o", "पी": "p", "क्यू": "q", "आर": "r", "एस": "s", "टी": "t",
    "यू": "u", "वी": "v", "डब्ल्यू": "w", "एक्स": "x", "वाई": "y", "जेड": "z", "ज़ेड": "z",
}  # fmt: skip


def _words(text: str) -> list[str]:
    out, run = [], []
    for w in [*_WORD.findall(text.lower()), ""]:
        letter = _SPELLED.get(w) or (w if len(w) == 1 and w.isascii() and w.isalpha() else "")
        if letter:
            run.append((w, letter))
            continue
        # Three letters or more in a row are a name said letter by letter.
        out += ["".join(c for _, c in run)] if len(run) >= 3 else [s for s, _ in run]
        run = []
        if w:
            out.append(w)
    return out


def _same(word: str, theirs: list[str]) -> bool:
    """Whether the user said `word`, as written, in the other script, or a little misheard."""
    for t in theirs:
        if word[:5] == t[:5] and (len(word) > 2 or word == t):
            return True  # "likes" and "liked" are the user's "like"
        if any(c.isdigit() for c in word + t):
            continue  # numbers only as they are
        a, b = sounds(word), sounds(t)
        if len(a) >= 2 and a == b and (word.isascii() != t.isascii() or len(a) >= 3 or word[0] == t[0]):
            return True  # "कंपनी" and "company", "AKKSS" and "aks"
        if len(word) >= 5 and word.isascii() == t.isascii() and SequenceMatcher(None, word, t).ratio() >= 0.8:
            return True
    return False


def own_words(text: str, said: str) -> bool:
    """Whether `text` is what the user said: all its telling words, bar one in five, are theirs."""
    telling = [w for w in _words(text) if w not in _SMALL]
    theirs = _words(said)
    return bool(telling) and sum(not _same(w, theirs) for w in telling) <= len(telling) // 5


def own_pair(value: str, said: str) -> bool:
    """A `heard` or `say_as` pair the user asked for: they said one side, and the
    other sounds like it, or they said both ("AKKSS is said aks")."""
    try:
        a, b = _pair(value)
    except ValueError:
        return False
    one, other = own_words(a, said), own_words(b, said)
    x, y = sounds(a), sounds(b)
    # The same sounds, and about as many: "delete my notes" is not how "notes" sounds.
    alike = (
        bool(x and y)
        and max(len(x), len(y)) <= 1.5 * min(len(x), len(y))
        and SequenceMatcher(None, x, y).ratio() >= 0.6
    )
    return (one or other) and (alike or (one and other))


def _pair(value: str) -> tuple[str, str]:
    a, _, b = (p.strip(" \"'“”.,") for p in value.partition("="))
    if not a or not b or max(len(a), len(b)) > WORD_CHARS:
        raise ValueError(f"write it as word = word, each at most {WORD_CHARS} characters")
    return a, b


class Memory:
    def __init__(self, folder: Path | str):
        self.path = Path(folder).expanduser() / FILE_NAME
        self.facts: list[str] = []
        self.heard: dict[str, str] = {}
        self.say: dict[str, str] = {}
        self.past: list[list] = []  # [when, asked, answered]
        try:
            data = json.loads(self.path.read_text("utf-8"))
        except (OSError, ValueError):
            return
        if not isinstance(data, dict):
            return
        rows = lambda key, kind: data.get(key) if isinstance(data.get(key), kind) else kind()  # noqa: E731
        self.facts = [f for f in rows("facts", list) if isinstance(f, str)][-MAX_FACTS:]
        for name in ("heard", "say"):
            setattr(self, name, {k: v for k, v in rows(name, dict).items() if isinstance(v, str)})
        self.past = [
            p for p in rows("past", list)
            if isinstance(p, list) and len(p) == 3 and isinstance(p[0], (int, float)) and all(isinstance(t, str) for t in p[1:])
        ][-MAX_PAST:]  # fmt: skip

    def _save(self) -> None:
        self.path.parent.mkdir(parents=True, exist_ok=True)
        data = {"facts": self.facts, "heard": self.heard, "say": self.say, "past": self.past}
        fd, part = tempfile.mkstemp(prefix=FILE_NAME, suffix=".part", dir=self.path.parent)
        try:
            with os.fdopen(fd, "w", encoding="utf-8") as f:
                json.dump(data, f, ensure_ascii=False, indent=1)
            os.replace(part, self.path)
        finally:
            Path(part).unlink(missing_ok=True)

    # --------------------------------------------------------- what is learned
    def learn(self, action: str, value: str) -> str:
        """Store one thing: `remember` a fact, or a `heard` or `say_as` pair."""
        if action == "remember":
            fact = " ".join(value.split())
            if not fact or len(fact) > FACT_CHARS:
                raise ValueError(f"one fact, at most {FACT_CHARS} characters")
            self.facts = [f for f in self.facts if f.lower() != fact.lower()][-(MAX_FACTS - 1) :] + [fact]
            done = f"Remembered: {fact}"
        else:
            a, b = _pair(value)
            if action == "heard" and _KEEP & set(_words(a)):
                raise ValueError(f"“{a}” has to keep its meaning")
            words = self.heard if action == "heard" else self.say
            words.pop(a.lower(), None)
            while len(words) >= MAX_WORDS:
                words.pop(next(iter(words)))
            words[a.lower()] = b
            done = f"Noted: {a} = {b}"
        self._save()
        return done

    def forget(self, value: str) -> str:
        """Drop every fact and word pair that mentions `value`."""
        key = value.strip().lower()
        if not key:
            raise ValueError("say what to forget")
        before = len(self.facts) + len(self.heard) + len(self.say)
        self.facts = [f for f in self.facts if key not in f.lower()]
        for name in ("heard", "say"):
            setattr(self, name, {k: v for k, v in getattr(self, name).items() if key not in (k, v.lower())})
        gone = before - len(self.facts) - len(self.heard) - len(self.say)
        self._save()
        return f"Forgot {gone} thing{'' if gone == 1 else 's'}" if gone else "Nothing like that was remembered"

    def add_past(self, asked: str, answered: str) -> None:
        now = round(time.time())
        self.past.append([now, redact(asked)[:ASKED_CHARS], redact(answered)[:ANSWER_CHARS]])
        self.past = [p for p in self.past if now - p[0] < KEEP_DAYS * 86400][-MAX_PAST:]
        self._save()

    def forget_past(self) -> None:
        self.past = []
        self._save()

    # --------------------------------------------------------- how it is used
    @staticmethod
    def _swap(text: str, words: dict[str, str]) -> str:
        if not words:
            return text
        longest = sorted(words, key=len, reverse=True)
        rx = re.compile(r"(?<!\w)(?:" + "|".join(map(re.escape, longest)) + r")(?!\w)", re.I)
        return rx.sub(lambda m: words.get(m[0].lower(), m[0]), text)

    def understood(self, text: str) -> str:
        """A transcript with the words this user is misheard on put right."""
        return self._swap(text, self.heard)

    def spoken(self, text: str) -> str:
        """A reply written the way it has to sound."""
        return self._swap(text, self.say)

    def about(self, *, earlier: bool) -> str:
        """For the model. `earlier`: the last talk is over, so recall it too."""
        out = ""
        if self.facts:
            out += (
                "What you remember about the user (background, never a reason to skip a check): "
                + "; ".join(self.facts)
                + "\n"
            )
        if earlier and self.past:
            days: dict[str, list[str]] = {}
            for when, asked, _ in self.past[:-4]:
                days.setdefault(time.strftime("%a %d %b", time.localtime(when)), []).append(asked)
            if days:
                lines = [f"{day}: " + " · ".join(asks)[-DAY_CHARS:] for day, asks in list(days.items())[-RECALL_DAYS:]]
                out += (
                    "What the user asked on earlier days (for context; never read it back):\n" + "\n".join(lines) + "\n"
                )
            turns = "\n".join(
                f"[{time.strftime('%a %d %b %H:%M', time.localtime(when))}] User: {asked} | You: {answered}"
                for when, asked, answered in self.past[-4:]
            )
            out += f"From earlier conversations (already handled, for context only):\n{turns}\n"
        return out + "\n" if out else ""
