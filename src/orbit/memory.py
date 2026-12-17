"""What Orbit keeps between conversations, in one file on this PC.

- facts: what the user told it about themselves and how they like things.
- heard: words speech recognition gets wrong for this user, and what they mean.
- say: how to say a word aloud that the voice gets wrong.
- past: the last requests and the start of each answer.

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
from pathlib import Path

from .redact import redact

FILE_NAME = "memory.json"
MAX_FACTS, MAX_WORDS, MAX_PAST = 40, 100, 12
FACT_CHARS, WORD_CHARS, ASKED_CHARS, ANSWER_CHARS = 200, 40, 200, 300
# A correction never changes what stops Orbit or answers it.
_KEEP = {"stop", "cancel", "wait", "pause", "rest", "abort", "yes", "no", "allow", "deny", "orbit"}
_SMALL = set(
    "a an the to of in on at is are am was be i me my mine you your it its that this and or for with as by not "
    "user user's users they their he she his her do does did have has had when from so prefers likes wants called name".split()
)


def _words(text: str) -> list[str]:
    return re.findall(r"[^\W_]+(?:'[^\W_]+)?", text.lower())


def own_words(text: str, said: str) -> bool:
    """Whether `text` is what the user said: all its telling words, bar one in five, are theirs."""
    telling = [w for w in _words(text) if w not in _SMALL]
    # "likes" and "liked" are the user's "like": the first letters decide.
    theirs = {w[:5] for w in _words(said)}
    return bool(telling) and sum(w[:5] not in theirs for w in telling) <= len(telling) // 5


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
        self.past.append([round(time.time()), redact(asked)[:ASKED_CHARS], redact(answered)[:ANSWER_CHARS]])
        del self.past[:-MAX_PAST]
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
            turns = "\n".join(
                f"[{time.strftime('%d %b %H:%M', time.localtime(when))}] User: {asked} | You: {answered}"
                for when, asked, answered in self.past[-4:]
            )
            out += f"From earlier conversations (already handled, for context only):\n{turns}\n"
        return out + "\n" if out else ""
