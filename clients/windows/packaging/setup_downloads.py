"""Writes the list of files the Windows setup downloads (included by Orbit.iss).

The speech models and the voice come from the engine's own pinned lists, so
the setup and the app can never disagree about a file.

    python setup_downloads.py out\\downloads.iss codex.tgz-url codex.tgz-sha256
"""

import sys
from pathlib import Path

from orbit.audio import speaker, tts
from orbit.audio.local_speech import MODELS

CLAUDE = (
    "https://downloads.claude.ai/claude-code-releases/2.1.346/win32-x64/claude.exe",
    "04bb534359956e47bd24441143fa86687b55054b6fc4ed7951ae7428589a655a",
)


def parts(codex_url: str, codex_sha: str):
    """part -> [(name while downloading, folder in the app, file name, url, sha256, bytes or 0)]"""
    out = {}
    for part, spec in (("parakeet", "parakeet:v3"), ("hindi", "indicconformer:hi"), ("whisper", "whisper:small")):
        m = MODELS[spec]
        out[part] = [
            (f"{part}-{name}", f"models\\{m.folder}", name, f"https://huggingface.co/{m.repo}/resolve/{m.revision}/{remote}", sha, size)
            for name, (remote, size, sha) in m.files.items()
        ]  # fmt: skip
    out["voice"] = [
        (f"voice-{n}", "models\\kokoro", n, tts._FROM + n, sha, size) for n, (size, sha) in tts.FILES.items()
    ]
    out["speaker"] = [
        (f"speaker-{n}", f"models\\{speaker.FOLDER}", n, speaker.FROM, sha, size)
        for n, (size, sha) in speaker.FILES.items()
    ]
    out["claude"] = [("claude.exe", "tools\\claude", "claude.exe", *CLAUDE, 0)]
    out["codex"] = [("codex.tgz", "", "", codex_url, codex_sha, 0)]  # unpacked by the setup
    return out


def render(codex_url: str, codex_sha: str) -> str:
    files, code = ["[Files]"], ["[Code]", "procedure AddPart(const Part: String);", "begin"]
    for part, items in parts(codex_url, codex_sha).items():
        code.append(f"  if Part = '{part}' then begin")
        for temp, folder, name, url, sha, size in items:
            assert "'" not in url and '"' not in name
            code.append(f"    Want('{temp}', '{folder}\\{name}', '{url}', '{sha}');")
            if folder:
                files.append(
                    f'Source: "{{tmp}}\\{temp}"; DestDir: "{{app}}\\{folder}"; DestName: "{name}"; ExternalSize: {size or 300_000_000}; '
                    f"Check: Fetched('{temp}'); Flags: external ignoreversion skipifsourcedoesntexist"
                )
        code.append("  end;")
    code.append("end;")
    return "\n".join([*files, "", *code, ""])


if __name__ == "__main__":
    Path(sys.argv[1]).write_text(render(*sys.argv[2:4]), encoding="utf-8")
