# Orbit for Windows

Orbit is MIT licensed. The [project README](../../README.md) has the overview.

The Windows client: the shared Rust core (`../core`) plus real Windows
backends. One binary, `orbit-windows`, talks to the brain over the loopback
WebSocket like the macOS app does.

```
orbit-windows [--brain ws://127.0.0.1:8765/v1/session] [--text "..."]
                 [--mode dry-run|background|guide] [--private APP] [--seconds N]
orbit-windows --fake ...      # fake backends, any OS: nothing captured or touched
```

Dry-run is the default. Full screen is the default capture scope; `--private
APP` (the executable name, e.g. `notepad`) binds the session to the topmost
running instance of that app (pid plus process creation time). The client
prints what it shares before the first frame, and Windows draws its yellow
capture border around it while the run lasts. `--private WindowsTerminal` is
refused: its tabs can hold other programs, so the agent could see or type into
the wrong one. Start a shell in a console window of its own (`conhost.exe
powershell`) and name the shell. Esc twice stops everything.

Command results and replies go to stdout. The exit status is 0 when the task
is done, when you stopped it with Esc twice, or when there was no `--text`
(a connection check); 1 when the brain stopped the task, `--seconds` ran out
first or the run failed (no brain, for one), with the reason on stderr; 2 for bad arguments, including a blank
`--text`. The Linux client (`orbit-linux`) shares this runner.

If every build script fails on Windows with `LNK1104: cannot open file
...build_script_build-*.exe`, the checkout path is too long: files under
`clients\target` add about 130 characters, and the linker cannot open paths
over 260. Clone to a shorter path, or point Cargo at a short folder for the
session:

```powershell
$env:CARGO_TARGET_DIR = "C:\ft"
```

## Installing the app (OrbitSetup.exe)

`clients\windows\packaging\build-setup.ps1` builds
`clients\windows\packaging\out\OrbitSetup-<version>.exe` (about 100 MB) for
Windows 10 2004 or later, x64:

```powershell
powershell -ExecutionPolicy Bypass -File clients\windows\packaging\build-setup.ps1
```

- Windows asks for administrator rights when it starts. It installs to Program
  Files with its own .NET and Python.
- It shows what Orbit looks like, then asks for the language, the voice and the
  AI, and downloads only what they need: Parakeet (English, 671 MB), with
  IndicConformer beside it for Hindi (197 MB), or Whisper (other languages, 250 MB), Kokoro (354 MB), and Claude Code or Codex. Every
  file is pinned by SHA-256; `setup_downloads.py` makes the list from the
  engine's own. Running the setup again fetches only what is missing.
- Without a connection the rest is installed. Orbit downloads the speech model
  to `~\.orbit\models` when it starts, also after a change to a language that
  needs the other one; until then typing works.
- The last step checks that the Python and .NET inside Orbit start on this PC.
- Orbit then opens with a short setup: AI and sign-in, voice, what it may do.
  Until that is finished it stays in practice mode.
- "Give Orbit administrator rights" makes a scheduled task, "Orbit
  (administrator)", that starts Orbit with them and without a question each
  time. Any mistake, or any text on the screen that misleads the model, then has
  those rights too. Turn it off in Settings, Control. Files and Settings pages
  Orbit opens do not get them. Windows' own permission questions cannot be
  answered by Orbit.
- `-TrialSetup` builds `OrbitTrial-<version>.exe`, which installs to its own
  folder for one user, to try the setup itself.
- The pictures in `packaging\pictures` are drawn by the app's own code.
- The file is not signed: SmartScreen shows "More info", "Run anyway". A PC with
  Smart App Control on blocks it.
- Uninstalling leaves `%APPDATA%\Orbit` and the keys in Credential Manager.

Gemini sign-in uses the official Gemini CLI and the Google account already
signed in there; Node.js 20 or later is required. Claude and ChatGPT use their
respective official sign-in programs. These account sign-ins are for your own
PCs. Do not give the setup to other people with them: see "Everything else"
below.

Updates: the app looks at this repository's releases for a tag `windows-<version>`
with the file `OrbitSetup-<version>.exe`, takes the newest one above its own
version, checks the SHA-256 that GitHub lists for it, and runs it with
`/SILENT /update=1`. So a release needs the version raised in `pyproject.toml`,
that tag, and that file; drafts and pre-releases are ignored.

## The Orbit app (voice control)

`clients\windows\orbit-app.cmd` builds and starts the desktop app from a source
checkout (needs the .NET 8 SDK, a `.venv` with the `voice` and `local-stt`
extras, and `orbit speech-model install` for `parakeet:v3` and `whisper:small`). It shows an animated
orb above the clock and an icon in the tray.

- **The orb.** Tap it to talk, double tap to open the panel, drag to move it,
  right click for the menu. It is grey while starting, moves with your voice
  while listening, swirls while thinking and turns amber when it asks you
  something.
- **Wake word.** Say "Hey Orbit, open Notepad", "Listen, Orbit, ..." or just
  "Orbit" and then the request. Settings can change the word, take every
  sentence it hears ("Anything I say"), or turn listening off.
- **Conversation.** One tap on the orb (or the wake word) starts it. After each
  request Orbit listens for 90 more seconds without the wake word, and each new request starts that again. It remembers
  the last few requests, so "now the next one" works. "Thank you" ends it.
- **Resting.** "Wait", "hold on", "rest" or "be quiet" makes it idle until you
  say "Orbit". In the middle of a task that stops the task, and "Orbit,
  continue" takes it up again after a look at the screen.
- **Changing your mind.** While Orbit works, "stop" ends the request and "Orbit,
  make it blue instead" changes it; so does typing in the panel. "Forget
  everything" clears what it remembers of the conversation.
- **Files.** "Find my Goa photos", "open the latest PDF in Downloads", "move it to
  Documents", "read that note to me". It sees your own folders and other drives,
  never program data, hidden files or files that look like they hold passwords
  or keys. It never overwrites, and asks before anything goes to the Recycle Bin.
- **Windows settings.** The desktop background, volume, brightness, dark mode,
  lock, sleep, shut down and restart (the last three ask first), and any page of
  Settings.
- **Show me.** "Show me where to click" draws on the screen and clicks nothing.
- **Your instructions** (Settings, Control) are followed in every request, and
  "remember for Outlook: sign with my name" is followed in that app.
- **Talking back.** Replies are read aloud with a natural voice that runs on this PC
  (Kokoro: install the `natural-voice` extra, then run
  `python -m orbit.audio.tts` once, about 350 MB). Say "change your voice" or
  pick one in Settings. Without it Orbit uses the voices built into Windows
  (Hindi needs a Hindi voice installed). By default it speaks only when you
  asked something, when it needs you, or when something went wrong; otherwise a
  soft chime says it is done (Settings, Voice, Talk back).
- **Talking over it.** While the natural voice talks, just start speaking; no
  wake word is needed. Orbit takes its own voice out of the microphone
  (`src/orbit/audio/echo.py`), falls silent when it hears someone else, and goes
  on reading if that was nobody. "Stop" works from anyone. A voice much quieter
  than Orbit's own can be missed, and with a Windows voice it does not listen
  while it talks. Esc or a tap on the orb works too. "Read the screen" reads it to you.
- **Your voice.** The first start asks you to read a few sentences
  (`VoiceForm.cs`). Orbit then answers only to you
  (`src/orbit/audio/speaker.py`). It keeps 192 numbers in `~\.orbit\voice.json`,
  no recording. Settings, Voice records again, deletes it, or turns the check
  off. From source, the 28 MB model is downloaded the first time.
- **Long requests.** The longer a sentence is, the longer a pause in it may be.
  "Open Notepad, then new tab, then scroll down" runs step by step, without an
  AI when every step is a built-in command.
- **Keys.** Hold Ctrl+Shift+Space (Ctrl+Alt+O if another app has it), speak,
  let go. A quick tap listens until you pause. You can also type in the panel.
- **Built-in commands** need no AI: "open Notepad", "open github dot com",
  "google weather in Delhi", "scroll down", "volume up", "switch window",
  "minimize the window".
- **Signing in.** "Sign in with Claude" and "Sign in with ChatGPT" (on the panel
  when needed, and in Settings) run Claude Code's and Codex's own sign-in, which
  opens the browser. Those programs keep the sign-in; Orbit never sees the
  password. It is the same account they use elsewhere on this PC. Gemini and
  DeepSeek have no sign-in for other apps: "Get a key" opens the page that makes
  one.
- **Everything else** goes to the AI service you chose, with screenshots of your
  screen. Claude and ChatGPT count toward your plan's limits. Claude Code and
  Codex run with their own tools off and get only Orbit's `screen`, `act`,
  `files`, `system` and `show` tools (`src/orbit/desk_tools.py`, with
  `claude_code.py`, `codex_agent.py`, and `key_agent.py` for keys).
  This is for your own use: Anthropic does not let an app route
  [other people's requests](https://code.claude.com/docs/en/legal-and-compliance)
  through a Claude plan. API keys are kept in Windows Credential Manager.
- **Safety.** The setup asks whether Orbit may click and type; off is practice
  mode. Risky actions wait for Allow in the panel, and no answer in
  a minute is a no. Esc twice stops everything; so does using the mouse or
  keyboard yourself (moving the mouse alone does not stop a built-in command).
- **Limits.** Windows that run as administrator can be controlled only by the
  installed app with administrator rights on.

The app (`app/`, WinForms) starts `orbit desktop`, a Python process that does
the listening, planning and input; they exchange JSON lines, documented at the
top of `src/orbit/desktop.py`. Speech is transcribed on this PC. The Rust
client described below is separate and still only plans or works in the background.

## What each part does

| Part | Windows API | Decisions (tested on any OS) |
|---|---|---|
| Process identity, window list | `OpenProcess` + `GetProcessTimes` (exited processes refused), `EnumWindows`, `IsWindowVisible`, `IsIconic`, `DWMWA_CLOAKED`, `DWMWA_EXTENDED_FRAME_BOUNDS` | `winlist.rs` |
| Capture, full screen | Windows.Graphics.Capture monitor item, D3D11 staging readback, WIC JPEG | `frame.rs` (crop, downscale to 1920 wide) |
| Capture, Private mode | one capture item per top-level window of the target, composited on black; no window or a failed window capture means no frame; `Frame.owner` is the target | `frame.rs` (composite), `winlist.rs` (paint order) |
| Accessibility | `IUIAutomation`, `ElementFromHandleBuildCache` on the target's windows, one cache request (control view, subtree) | `uia.rs` (`to_ax`, rect mapping, re-locating an element) |
| Secure fields | `IsPassword` cached; the value is never in the cache request and is read afterwards for plain fields only, never for a password field or under one; a password field is never acted on by element | `uia.rs` (`reads_value`, `plan_act`) |
| Act, background | `InvokePattern`, `TogglePattern`, `SelectionItemPattern`, `ExpandCollapsePattern`, `ValuePattern.SetValue`, `SetFocus`; raw lines as messages posted to the target's own windows (`WindowFromPoint` checked against the target; keys go to the target thread's focus window, or, when Windows reports none because the app is in the background, its caret window, active window, then topmost window). The pointer never moves. Shortcuts with modifiers need drive mode. | `uia.rs` (`plan_act`), `background.rs`, `winlist.rs` (`first_window`) |
| Act, drive | `SendInput`, every record tagged `EVENT_TAG` in `dwExtraInfo`; typed text goes one character per call with a 15 ms pause at every length (one burst lost and repeated characters in Windows 11 Notepad, and squeezing long lines down to 6 ms still corrupted 2,000-character runs, public #939); the brain refuses a Drive `type` line over 1,000 characters (about 15 s) and tells the model to split it; before each character after the first, a user key or button press, a scroll, lost hooks, a held modifier or another window in front stops the line and lets go of held keys; refused while the user holds left or right Shift, Ctrl, Alt or Win (keys the agent holds itself are left out); in Private mode every point and press must be on the target's window and keys go out only while it is in front; punctuation through `VkKeyScanExW` on the foreground layout | `keys.rs` (`drive`, `pace_typing`, `modifier_guard`, `require_on_target`) |
| Held keys and buttons | what the agent holds (`hold control`, `hold mouse`) is tracked and let go of on Esc twice, takeover, `release all`, a `SendInput` that Windows cuts short (including a character left half typed) and exit; `computer.input.nack` lists what was released | core `plan::Held`, `Input::release_all`; `keys.rs` |
| Esc twice, takeover | `WH_KEYBOARD_LL` and `WH_MOUSE_LL` on their own thread, never swallowing input; the session polls them between brain messages and before every command; if the hook loop fails (`GetMessageW` returns -1) the session stops as if Esc was pressed twice | `hooks.rs`, core `safety.rs`, `session.rs` (`poll_user`) |

Esc twice stops the session in every mode. Takeover (user input interrupting
the agent) applies while commands run or the agent holds a key or button,
and not in background or guide mode, as in the macOS app: the rest of the
batch never runs and held keys are let go.

Esc twice may not reach Orbit while a window running as administrator
has focus: Windows does not pass input meant for an elevated window to a
non-elevated process's hooks. Click a normal window first, or close the
terminal running `orbit-windows`. The client says so before the first frame.

Drive mode needs a consent UI the headless binary does not have, so
`orbit-windows` refuses `--mode drive` today (TODO in
`clients/core/src/runner.rs`). The drive fixes above are tested with fakes on
any OS and, on the Windows runner, by `tests/e2e_windows.rs`; none has run on
a real desktop yet.

The session sends `platform: "windows"` in `session.create`, so the brain plans
ctrl shortcuts (`cmd` is the Windows key there), the safety gate confirms
Shift+Delete and checks other combos for risk, and typed text goes through
the Windows shell deny rules.

## Voice requests

The MSI's Start menu client accepts `/voice` at its task prompt. It listens for
one spoken request, transcribes it with the configured `stt` provider, and
sends the resulting text to the configured planner provider. The MSI bundles
microphone input, but not the optional on-device speech runtime. Its default
OpenAI transcriber needs `OPENAI_API_KEY` or another configured provider key.
At the task prompt, type `/voice`, wait for `LISTENING NOW`, say "Orbit, say
hello," and pause briefly. Orbit detects the end automatically; press Ctrl+C
to cancel listening.

The Start menu also has **Orbit Voice Check**, a window for checking one
utterance. It shows when the microphone is listening, the recognized transcript,
and whether Orbit detected a request. It never captures the screen or runs the
planner. The window uses the configured speech-to-text provider, so its
privacy note identifies whether audio stays local or is sent for transcription.

For a fully local source-checkout test, double-click
`clients\windows\voice-test.cmd`. It uses the checkout's `.venv` and
`whisper:small`; install the `voice` and `local-stt` extras and the model first
using the commands above. Audio stays on this PC and the test does not call a
planner.

For private, offline speech recognition from a source install:

```powershell
python -m pip install -e ".[voice,local-stt]"
orbit speech-model install whisper:small
orbit run --voice --stt whisper:small --provider fake:demo --decider local --dry-run
```

The local model keeps audio on this PC; the fake planner makes no provider API
calls. This example only plans actions: dry-run mode does not click or type.

Voice requests use the same dry-run mode as typed tasks: they plan and show
what they would do but do not click or type. Realtime audio conversation and
spoken model replies are not implemented in the Windows client yet.

## Claude Desktop

Orbit's MCP server can give Claude Desktop a local screen-observation and
dry-run planning toolset without an Anthropic API key. Add this server to
`%APPDATA%\Claude\claude_desktop_config.json`, replacing the path with the
absolute path to this checkout and merging it into any existing `mcpServers`:

```json
{
  "mcpServers": {
    "orbit": {
      "command": "C:\\path\\to\\orbit\\.venv\\Scripts\\python.exe",
      "args": ["-m", "orbit.cli", "mcp"],
      "env": {
        "ORBIT_PROVIDER": "fake:demo",
        "ORBIT_DECIDER": "local"
      }
    }
  }
}
```

Restart Claude Desktop, then ask it to call `orbit_observe` to inspect the
screen and `orbit_act` to produce a safety-checked plan. Claude Desktop
receives any screen image you ask it to observe and processes it through your
Claude account. The environment keeps Orbit's own planner offline. Without
a connected app client, the MCP server is dry-run only: it cannot click or
type. The Windows preview does not yet include a desktop app that supplies a
live MCP input backend.

Coordinates: the client is per-monitor DPI aware (v2), so global points are
physical pixels and every display reports scale 1. Full-screen capture uses
the primary monitor (display 1). At startup, `--private APP` picks the monitor
showing the largest part of the app's topmost visible window. It stays on
that monitor for the session. If you move the app to another monitor, start
a new session there.

## Tests

```
make test-windows      # every decision above, on any OS
make check-windows     # the real backends type-check for x86_64-pc-windows-msvc, warnings denied
make test-clients      # plus the real brain: tests/brain_platform.rs checks ctrl is planned for this client
```

`tests/e2e_windows.rs` runs on a real Windows desktop only (the
`windows-latest` CI job sets `ORBIT_WINDOWS_E2E=1`): it starts the brain
with a scripted fake model and the fixture app (`src/bin/fixture.rs`: a Name
field, a Password field holding a known secret, a button), binds to the
fixture in Private mode, types into the field and presses the button through
UI Automation, and checks that the fixture saw the press, the secret never
appeared in any tree, every read and frame was the fixture's, a full-screen
frame is a JPEG of the primary display, and the hooks turn the user's Esc
twice into a stop while ignoring the agent's own tagged Esc.

## What has never run on real Windows

Everything under `src/win/`, the fixture app and `tests/e2e_windows.rs` have
only been type-checked (`make check-windows`); there was no Windows machine
and the `windows-latest` CI job is waiting on GitHub Actions billing. The
first run there is the real test of: capture (monitor and per-window, the
first-frame wait, resize handling), the WIC JPEG settings, the UIA cache
request and pattern calls, posted background messages, SendInput, the hooks,
the fixture's element numbering, and the MSI. The OS-neutral modules listed
above are fully tested on macOS.

## Packaging

`packaging/build-msi.ps1` builds a per-user `Orbit-<version>-x64.msi`
(WiX 5, pinned), so installation does not need administrator approval. Orbit
runs with the installing user's privileges and adds its `bin\` directory to
that user's PATH: the release client, the python.org Windows
embeddable Python in `brain\python\` (version and SHA-256 pinned in the
script), the brain and its dependencies next to it, `orbit-brain.cmd`
to start it on loopback, and `orbit.cmd`, the Start menu entry. Only
`bin\` goes on the installing user's PATH, so `bin\orbit-brain.cmd` runs the brain launcher one
folder up: `orbit-brain.cmd` (arguments pass through, e.g. `--port 8799`)
and `orbit-windows` both work by name in a new terminal (public #1105).

- **Started by hand.** `orbit-windows` run from a terminal, without
  `--fake`, starts the bundled brain itself when nothing listens at `--brain`
  (public #1213: it used to stop at "connection refused"). It finds the brain
  one folder above its own `bin\` (`brain\python\python.exe`), runs it the
  way `orbit-brain.cmd` does on the `--brain` port, waits up to a minute
  for it to listen, prints its notes (a missing model key, for one), and
  stops it when the run ends; the brain also exits when the client's pipe to
  it closes. If the brain exits before it listens, never listens, or dies
  during the run, the error ends with the brain's own output, one `brain:`
  line each. A brain that already listens is used as is. `--fake` never
  starts one (it is the Start menu entry's check), and a client outside an
  install adds how to start a brain to "cannot reach the brain".

- **What a user sees.** The installer shows the license, its progress and a
  last page that says where Orbit was installed and that it is in the
  Start menu (WiX's UI extension, pinned to the WiX version). The Start menu
  entry "Orbit" (for the installing user) runs `orbit.cmd`. It first says that the
  Windows preview plans each task and shows what it would do, and does not
  click or type yet. It starts the brain in its own minimized window through
  `orbit-brain.cmd`, unless a brain already answers. It waits up to a
  minute for the connection check to pass (`orbit-windows --fake` with no
  task: fake backends, so the check installs no input hooks and captures no
  screen), then asks for tasks and runs each one with `orbit-windows` in
  dry-run. `cmd.exe` runs both launchers, so no new program ships for them;
  the build writes them with CRLF line ends. Apps and features lists Orbit
  with links to the project and its issues, and removes it.
- **Install check.** The `msi` CI job and the release job run
  `packaging/check-msi.ps1` on the runner after the build. It installs the
  MSI silently and checks the Apps and features entry (name, version,
  publisher, uninstall command), the Start menu entry and its target, the
  installed files, that the installed brain imports, and, with the PATH a
  new terminal gets, that `orbit-brain.cmd` and `orbit-windows` are
  found by name and the brain starts by name. Then it uninstalls
  and checks that the entry, the Start menu entry and the folder are gone.

- **Signed Python.** Windows Smart App Control, which runs only signed or
  reputable code, blocked the unsigned `_asyncio.pyd` and `_overlapped.pyd` of
  the earlier standalone CPython, so the brain could not start (public #810).
  python.org's embeddable Python is signed, and the build fails unless every
  `.exe`, `.dll` and `.pyd` in it has a valid signature from an exact,
  expected signer, matched by certificate thumbprint and common name: the
  Python Software Foundation for everything except `vcruntime140.dll` and
  `vcruntime140_1.dll`, which are Microsoft's: their own signature ("Microsoft
  Windows Software Compatibility Publisher"), or the Windows system catalog's
  ("Microsoft Windows"), which Windows can report instead because it ships the
  same DLLs. The SHA-256 pin on the archive fixes the files themselves. A
  failed check lists every file that did not match.
- **Hash-locked dependencies,** as the macOS DMG does: every dependency is an
  exact pin in `pyproject.toml` (with `pywin32`, mcp's Windows-only
  dependency, under a `sys_platform == 'win32'` marker), installed from
  `scripts/brain-lock-windows.txt` (`python3 scripts/dmg_brain.py lock`
  regenerates it with `uv pip compile --python-platform x86_64-pc-windows-msvc
  --generate-hashes`) with `--require-hashes --no-deps`, wheels only, from
  PyPI only, with `PIP_CONFIG_FILE` set to the null device and no `PIP_*`
  variable from the build machine. The build fails if the lock and the pins
  differ or if pip installed anything that is not an exact pin. The embeddable
  Python has no pip, so a host Python of the same minor version installs into
  its `Lib\site-packages` through a throwaway build venv, and the brain itself
  is built offline (`--no-build-isolation --no-index`) with the locked
  setuptools.
- **Only what the brain runs,** as the macOS DMG does (`PRUNE_SITE` in
  `scripts/dmg_brain.py`). setuptools is left out after the build: its
  unsigned launchers would ship, and its `distutils-precedence.pth` would run
  at every brain start. Of pywin32 only what mcp imports stays: `pywintypes`,
  `win32api`, `win32con` and `win32job` (with `_win32sysloader` and the
  pywintypes DLL). Pythonwin, COM, ISAPI, the service host, the demos, tests,
  headers and the other extension modules are left out. The build, and the
  install check on the installed copy, import these modules and fail if they
  do not load.
- **Still unsigned:** the client and the compiled parts of some dependency
  wheels (cffi, cryptography, msgpack, pillow, pydantic-core, pywin32,
  rpds-py, websockets). The build prints them; Smart App Control judges those
  by reputation.
- **Isolated brain:** `orbit-brain.cmd` runs `python.exe -I -B`, so user
  site-packages, `PYTHONPATH` and `PYTHONUSERBASE` cannot load code into it.
- **No build-machine paths:** the client is built with `--remap-path-prefix`
  for the checkout and the cargo home, pip installs with `--no-compile`,
  `direct_url.json` and the console-script launchers are removed, byte-code is
  compiled once with
  `python -B -m compileall -f -s <stage> -p brain\python --invalidation-mode unchecked-hash`,
  and the build fails if any staged file still names the checkout, the stage
  folder or the cargo home.

It builds a file; it does not sign, upload or publish. The `msi` CI job runs it
on every pull request, with Python 3.13 as the host.

```
pwsh clients/windows/packaging/build-msi.ps1 -HostPython python
```
