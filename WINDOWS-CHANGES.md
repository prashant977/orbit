# What changed in Orbit for Windows

Orbit includes MIT-licensed code; the copyright notices are in `LICENSE`.

## Changes made

- The Windows Start menu prompt accepts `/voice` for one spoken request.
  Speech is transcribed with the configured speech-to-text provider and sent
  to the configured planner provider. It remains a dry run: it plans actions
  but does not click or type.
- The Windows MSI now bundles the optional `sounddevice` microphone package.
  Its exact version and hashes are included in
  [`scripts/brain-lock-windows.txt`](scripts/brain-lock-windows.txt), and both
  the MSI build and install check verify that microphone support imports.
- The Windows voice path uses `SoundCard` loopback capture to cancel the
  built-in SAPI voice from the microphone, so speaking can interrupt either
  the natural or Windows voice locally.
- Updated the Windows and project READMEs to explain voice setup and current
  limitations.
- Added Windows instructions for using the existing Orbit MCP server from
  Claude Desktop. Configured Claude Desktop's MCP entry to use the project
  virtual environment and force Orbit's planner/decider to offline demo
  providers; Claude Desktop itself can use the user's Claude subscription.

## Checks run

- Windows dependency lock matches the declared pins (37 exact, hashed
  packages).
- Voice CLI arguments parse successfully.
- Updated PowerShell packaging scripts parse successfully.
- The launcher is ASCII and contains the `/voice` route.
- Installed the project and microphone dependencies in `.venv` with
  `pip install -e ".[voice]"`.
- `tests/test_audio_cli.py`: 24 passed.
- Claude Desktop MCP configuration parses and the stdio MCP handshake
  initialized successfully, listing all nine tools.
- Ran a local `fake:demo` dry run on the Windows desktop. It captured a local
  frame for the demo, planned actions, posted no input, and made no provider
  API calls.

## Windows app (voice control)

- New desktop app in `clients/windows/app` (tray icon, hold-to-talk, Allow or
  Don't, settings), started with `clients/windows/orbit-app.cmd`. Its engine is
  the new `orbit desktop` command (`src/orbit/desktop.py`).
- `open <app or website>` now works on Windows (`src/orbit/act/open_win.py`).
- On-device Whisper now honours the chosen language. It ignored it before, and
  could hear English as Hindi.
- Claude 5 models get enough `max_tokens` for their thinking.
- A floating 3D orb (`OrbForm.cs`), a wake word, and requests through the
  user's own Claude Code sign-in (`src/orbit/claude_code.py`).
- Files and Windows settings without clicking (`src/orbit/pc.py`), marks that
  show where to click (`GuideForm.cs`), changing a running request, standing
  and per-app instructions.
- Replies read aloud (`src/orbit/audio/tts.py`, a natural on-device voice;
  `Voice.cs`, Windows' own voices, when it is not installed), a conversation that goes on without the wake
  word, memory of recent requests, reading the screen out, guidance for the
  Camera app and screen recording, and a log of each Claude request in
  `~/.orbit/runs`.
- Run in practice mode with a real Claude sign-in: describing the screen,
  spoken replies and memory of the last request worked. Real clicks and typing
  and a live microphone through this app have not been tested.

### Quieter, and it can be interrupted

- Replies are read aloud only when needed; "wait" and "rest"; "Orbit, continue".
- "Orbit, ...", "stop" and "wait" are heard while Orbit talks. Tried here on
  the laptop's own speakers and microphone, with a second synthetic voice in
  the user's place; not with a person, or on other hardware.

### Setup program and more AI services

- `clients/windows/packaging/build-setup.ps1` and `Orbit.iss` build
  `OrbitSetup-<version>.exe`. It looks like the app, shows how Orbit works, and
  downloads only the speech model, voice and sign-in program that are chosen:
  the file went from 719 MB to about 100 MB.
- A missing speech model is downloaded when Orbit starts, and typing works
  meanwhile.
- Sign-in with a ChatGPT plan (through Codex), and keys for Gemini, DeepSeek and
  OpenRouter, with the same tools as Claude.
- First-run setup in the app; optional administrator rights.
- Tried here: a copy of the setup that needs no administrator rights was
  installed, used in practice mode with Claude, and removed.
- Not tried: the administrator install and task, a real request to ChatGPT,
  Gemini or DeepSeek (no account or key here; tests use stand-ins), another PC.

### Faster, cheaper, and it remembers

- Speech is recognized with Parakeet when it is downloaded and the language is
  one it knows (`--stt auto`; Hindi stays on Whisper), and hands-free speech is
  transcribed in the pause that ends a sentence. On the laptop used here a short
  command took about 0.3 to 0.5 seconds instead of 2.6 to 4.
- Claude Sonnet at low effort is the default. Plain talk is sent without a
  screenshot, and the time, date and battery need no model.
- `src/orbit/memory.py` keeps facts, misheard words, how to say a word, and the
  last requests in `~/.orbit/memory.json`. Only the user's own words are kept
  without asking.
- Settings > Control > Full access: nothing is asked before it runs. Off by
  default; hard denials, Esc twice and "stop" still work.
- Not tried: these through the app with a real microphone.

### Logo, README and website

- The logo and app icon are the app's own orb. New README, landing page
  (`docs/index.html`) and `docs/reference.md`.
- Updates are looked for in this project's own repository.

## Still outstanding

This section predates the Windows app above and the .NET and Rust toolchains
now on this machine; it describes the Rust client and the MSI.

This is a first voice-enabled CLI increment, not the complete Windows app.
The Windows client still has no desktop GUI, continuous full-duplex realtime
audio conversation, or spoken model replies. Speech-to-text lets spoken
requests use any configured planner provider; realtime audio remains limited
to providers that expose a compatible realtime API.

The full MSI build and real microphone test were not run here: this machine
does not have Cargo/Rust or the .NET SDK required by the packaging workflow,
and its installed Python is 3.12 while the MSI build requires a Python 3.13
host.

The Orbit MCP integration without a connected app client is dry-run only:
it can show a screen image to Claude Desktop and return planned actions, but
cannot click or type. Claude Desktop receives observed images through the
Claude service. No Anthropic API key is used by Orbit's MCP process. The
Claude Desktop config is written, but the app has not spawned the MCP process
yet; restart Claude Desktop to load the new server entry.

## Orbit project identity

- Renamed the Python package, distribution, command, environment variables,
  configuration paths, MCP tools, Windows executable, fixture, MSI, install
  directory, Start menu entry, launchers, and related source paths to Orbit.
- The MSI uses a new product identity so it can coexist with an earlier
  installation.
- The repository remains an MIT-licensed personal fork. Its `origin` is the
  owner's own repository, and `upstream` is the original project (fetch only).

## Orbit validation

- The targeted safety, MSI packaging, release-file, and voice tests passed:
  `python -m pytest -q tests/test_gate_self_launch.py tests/test_windows_msi_installer.py tests/test_windows_msi_python.py tests/test_release_files.py tests/test_msi_paths.py tests/test_msi_rustflags.py tests/test_audio_cli.py`.
- `orbit --version`, `orbit --help`, the legacy `orbit --version` alias,
  and the `orbit` Python import all passed.
- The renamed PowerShell packaging scripts parsed successfully.
- The Orbit MCP entry initialized on Windows; local observe returned a frame
  and the fake-provider dry-run finished without input injection or API calls.
- The MSI build/install and native Rust tests remain unverified: Cargo/Rust
  and the .NET SDK are unavailable here. Claude Desktop itself still needs a
  restart before it can load the renamed `orbit` server entry.

## 0.3.0

- Hindi and English without a setting: Parakeet and AI4Bharat's IndicConformer
  hear every sentence and the surer one counts. Replies come in the language
  that was spoken, and common commands said in Hindi run without a model.
- Speech is told from noise by its sound (Silero VAD), not its loudness, so a
  soft voice is heard. A sentence that is plainly unfinished gets more time, a
  finished command less. The microphone stays open between requests.
- Talking over a reply silences it at once and needs no wake word.
- Orbit checks for updates, and OrbitSetup updates an installed copy without
  asking everything again.

## 0.3.1

- A voice profile (`src/orbit/audio/speaker.py`, `VoiceForm.cs`): the user reads
  a few sentences, and Orbit then tells them from itself, the TV and other
  people. Only 192 numbers are kept.
- Orbit no longer hears itself: a longer room model (100 ms), a check of the
  pattern of tones (`audio/echo.py`), and one listener that goes on until the
  last of its voice has left the room.
- "Stop" counts when it is repeated, has a "please" around it, or comes half
  under Orbit's own voice, from anyone.
- Longer sentences get longer pauses, requests may last 90 seconds, and several
  instructions in one request are done one by one, in order.
- English is written in English letters when both speech models heard the same
  sounds and there is no Hindi word in it.
- The setup checks that the included Python and .NET start.

## 0.3.2

- Settings, AI has **Sign out** for a Claude or ChatGPT plan and **Remove key**
  for a service with a key. A plan's sign-out is its own program's (`claude auth
  logout`, `codex logout`), so it holds for everything on this PC that uses that
  program, and Settings says so first. What still runs on the plan is ended
  before it, and the result is checked rather than assumed.
- **Drawing a picture.** A new tool, `sketch` (`src/orbit/sketch.py`), copies a
  part of the screen, such as the camera's view, and draws it in the app in
  front: the outlines and the shading traced on this PC, then drawn with the
  mouse point by point, slower where a line bends. In colour it fills in one of
  Paint's own colours at a time, then draws the outlines on top. It stays inside
  the canvas, takes up to about 75 seconds (30 for each colour), and lifts the
  pen at once on "stop", Esc twice, the user's own mouse or keyboard, or another
  window in front.
- "Stop work", "stop drawing", "काम बंद करो" and the like stop a running request.
  Only a bare "stop" did. Said in eight synthetic voices, "stop work", "stop
  drawing", "stop your work" and "काम बंद करो" went from never to nearly always.
- Every drag glides: a small step each 5 ms, slow at both ends, instead of eight
  jumps. "Stop" ends it on the way and lets the button go.
