<h1 align="center">Orbit</h1>

<p align="center">
  <a href="https://orbit.akkss.com/#video"><img src="assets/readme/hero.png" alt="Talk to your PC. It does the work. Orbit is an open-source voice assistant for Windows and Ubuntu, in English and Hindi. Watch the video, 52 seconds."></a>
</p>

<p align="center">
  <a href="https://github.com/prashant977/orbit/releases/latest"><img src="assets/readme/download.png" alt="Download for Windows" height="52"></a>
  &nbsp;
  <a href="docs/ubuntu.md"><img src="assets/readme/ubuntu.png" alt="Install on Ubuntu" height="52"></a>
</p>

<p align="center">
  <a href="https://orbit.akkss.com/"><img src="assets/readme/website.png" alt="Visit the website" height="52"></a>
</p>

<p align="center">
  Step by step: <a href="docs/windows.md">Windows guide</a> · <a href="docs/ubuntu.md">Ubuntu guide</a>
</p>

<p align="center">
  <a href="https://github.com/prashant977/orbit/releases/latest"><img src="https://img.shields.io/github/v/release/prashant977/orbit?label=release&color=79d8f2" alt="Latest release"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-MIT-79d8f2" alt="License: MIT"></a>
  <img src="https://img.shields.io/badge/Windows-10%20%7C%2011-4f6ef7" alt="Windows 10 and 11">
  <img src="https://img.shields.io/badge/Ubuntu-22.04%20%7C%2024.04-e95420" alt="Ubuntu 22.04 and 24.04">
  <img src="https://img.shields.io/badge/speech-on%20your%20PC-ff8ad6" alt="Speech is recognized on your PC">
</p>

<p align="center">
  <a href="#what-it-does">What it does</a> ·
  <a href="#install">Install</a> ·
  <a href="#things-to-try">Things to try</a> ·
  <a href="#how-it-compares">Compare</a> ·
  <a href="#what-leaves-your-pc">Privacy</a> ·
  <a href="#safety">Safety</a> ·
  <a href="docs/reference.md">Reference</a>
</p>

Say "Hey Orbit, find my latest PDF and open it". Orbit looks at the screen, moves the mouse, types, and tells you when it is done. Your speech is turned into text on your own PC, and you choose the AI that does the thinking.

## What it does

<table>
<tr>
<td width="50%" valign="top">
<img src="assets/readme/steps.webp" alt="A shopping list written and saved in Notepad, with three steps ticked off">
<h3>Several steps, in order</h3>
<p>Take your time over a long request. Orbit waits while you think, then does each step in the order you said it, in any app.</p>
</td>
<td width="50%" valign="top">
<img src="assets/readme/hindi.webp" alt="The volume turned down to 50 after a request in Hindi">
<h3>Hindi and English, mixed</h3>
<p>Two speech models listen side by side, and Orbit answers in the language you spoke.</p>
</td>
</tr>
<tr>
<td width="50%" valign="top">
<img src="assets/readme/asks.webp" alt="The orb in amber, asking whether to send a message, with Allow and Don’t">
<h3>It asks first</h3>
<p>Before it sends, deletes or pays, Orbit turns amber and waits for you. Practice mode shows what it would do and touches nothing.</p>
</td>
<td width="50%" valign="top">
<img src="assets/readme/stop.webp" alt="Orbit falls silent in the middle of a sentence after the word stop">
<h3>Interrupt it like a call</h3>
<p>Start talking and it falls silent and listens. “Stop” or “wait” ends what it is doing, and so does pressing Esc twice.</p>
</td>
</tr>
</table>

<sub>Pictures from the video: illustrations, not screenshots.</sub>

| | |
|---|---|
| **Knows your voice** | Read a few sentences once, and Orbit answers only to you, not to the TV or itself. The recordings are not kept. Anyone can still say "stop". |
| **Remembers you** | "Remember that I like short answers" still holds after a restart. "Forget that" removes it. |
| **Learns words** | "When I say X, I mean Y" corrects what it mishears. "Say Jaipur like Jye-poor" corrects how it talks. |
| **Quick** | "Open Notepad", "volume up" and more run without any AI. Short commands took about 0.3 to 0.5 seconds to recognize on a Core i5-11300H laptop. |
| **Your choice of AI** | Sign in with a **Claude** or **ChatGPT** plan, use a key for **Gemini, DeepSeek, OpenRouter, Anthropic or OpenAI**, or run a local model with **Ollama**. |

<details>
<summary><b>All features</b></summary>

- **Wake word.** "Hey Orbit, open Notepad." Pick your own word, or hold Ctrl+Shift+Space to talk. You can type too.
- **Conversation.** For 90 seconds after each request you can carry on without the wake word.
- **Change your mind.** "Orbit, make it blue instead" changes the request it is working on.
- **Natural voice.** Eight voices that run on your PC. By default Orbit speaks only when it matters and chimes otherwise.
- **Any app.** It sees the screen and clicks, types, drags and scrolls the way you would.
- **Draws.** "Draw a pencil sketch of me in Paint" traces the camera picture or photo on your screen and draws it with the mouse, in black or in color.
- **Files.** Find, open, read, copy, move, rename and recycle files by asking. It never overwrites one.
- **Windows settings.** Volume, brightness, dark mode, wallpaper, lock, sleep, and any Settings page.
- **Show me.** "Show me where to click" draws on your screen and touches nothing.
- **Reads to you.** Ask it to read out the page, message or document in front of you.
- **Rules per app.** "Remember for Outlook: sign with my name."
- **Takeover.** Using the mouse or keyboard yourself stops it.
- **Fewer tokens.** Plain questions are sent without a screenshot.

</details>

## Install

1. **[Download `OrbitSetup`](https://github.com/prashant977/orbit/releases/latest)** from the latest release, for 64-bit Windows 10 (2004 or later) or Windows 11.
2. **Open it.** Orbit is not signed yet, so Windows may say "Windows protected your PC". Click **More info**, then **Run anyway**. A PC with Smart App Control on blocks it.
3. **Follow the first start.** It asks which AI to use, lets you record your voice, and asks whether Orbit may click and type.

You need nothing else: Python and .NET come with it, and the last step checks that they work.

Step by step, with Ollama on another drive: the [Windows guide](docs/windows.md).

**Ubuntu 22.04 or 24.04:** one script puts Orbit, Ollama and the speech models in a folder you choose, on any disk, and checks that they work. See the [Ubuntu guide](docs/ubuntu.md). On Ubuntu Orbit takes typed and spoken requests in the terminal, in dry-run, guide and background modes; moving the mouse for you is Windows-only for now.

<details>
<summary><b>Download sizes and updates</b></summary>

- The file is about 100 MB. While it installs, it downloads what you choose: the speech models for your languages (670 MB for English, 870 MB with Hindi, 250 MB for others), a natural voice (354 MB) and the sign-in program of your AI (up to about 300 MB).
- If the download is interrupted, try again or install anyway: Orbit fetches its speech model by itself when it starts.
- To update, right-click the orb and choose "Check for updates", or open a newer `OrbitSetup` and choose "Update Orbit". Both keep your settings, sign-in and memory. Orbit can tell you when a new version is out; it asks GitHub once a day and sends nothing about you.

</details>

<details>
<summary><b>Run it from source</b></summary>

You need [Python 3.12](https://www.python.org/downloads/) and the [.NET 8 SDK](https://dotnet.microsoft.com/download/dotnet/8.0).

```powershell
git clone https://github.com/prashant977/orbit.git
cd orbit
py -3.12 -m venv .venv
.venv\Scripts\python -m pip install -e ".[voice,local-stt,natural-voice]"

# Speech models, downloaded once (about 1.3 GB together)
.venv\Scripts\orbit speech-model install hindi-english:v1   # Hindi and English
.venv\Scripts\orbit speech-model install whisper:small      # other languages, slower
.venv\Scripts\python -m orbit.audio.tts                  # the natural voice

clients\windows\orbit-app.cmd
```

The first start asks which AI to use, sets up the voice, and asks whether Orbit may click and type. If you move or rename the folder later, run the `pip install` line again.

To build an installer, see the [Windows guide](clients/windows/README.md#installing-the-app-orbitsetupexe).

</details>

## Things to try

| Say | What happens |
|---|---|
| "Hey Orbit, open YouTube and search for lo-fi music" | Opens it and searches |
| "Find my Goa photos" | Searches your files |
| "Turn on dark mode and set the volume to 30" | Changes Windows settings |
| "Open Notepad, then write a shopping list, then save it" | Does all three, in order |
| "ऑर्बिट, क्रोम खोलो और दिल्ली का मौसम बताओ" | Does it, and answers in Hindi |
| "What does this error mean?" | Looks at the screen and explains |
| "Show me where to change the font" | Marks the spot for you |
| "Remember that I like short answers" | Keeps it for next time |

## How it works

![The Orbit orb in five states: idle, listening, thinking, asking you in amber, and speaking](assets/orbit-states.png)

```mermaid
flowchart LR
    V[Your voice] --> S[Speech to text<br/>on your PC]
    S --> I{Built-in<br/>command?}
    I -->|yes| G[Safety gate]
    I -->|no| A[The AI you chose<br/>sees the screen]
    M[(Memory<br/>on your PC)] --> A
    A --> G
    G -->|fine| D[Mouse, keyboard,<br/>files, settings]
    G -->|risky| Q[Asks you]
    Q -->|Allow| D
    D -->|new screenshot| A
```

## How it compares

Checked on 17 December 2026 against each product's own page, linked in the heading. "Not stated" means that page does not say, not that the answer is no.

| | **Orbit** | [OpenAI Skydive](https://openai.com/index/meet-skydive/) | [Claude computer use](https://support.claude.com/en/articles/14128542-let-claude-use-your-computer) | [Windows Copilot Actions](https://support.microsoft.com/en-us/windows/ai/ai-features/experimental-agentic-features) | [Windows Voice Access](https://support.microsoft.com/en-us/accessibility/windows/voice-access/set-up-voice-access) |
|---|---|---|---|---|---|
| **Runs on** | Windows 10, 11 | macOS; Windows "soon" | macOS, Windows | Windows 11 | Windows 11 |
| **Who can use it** | Anyone, with a supported AI plan, key or local model | ChatGPT Pro (not in the EEA, UK or Switzerland) or Business Premium | Claude Pro, Max, Ultra; beta on Team and Enterprise | Windows Insiders, preview | Everyone on 22H2 or later |
| **Open source** | Yes, MIT | No | No | No | No |
| **Choice of AI** | Claude, ChatGPT, Gemini, DeepSeek, OpenRouter, Ollama | OpenAI's GPT-6 family | Claude | Not stated | Spoken command list |
| **Plans tasks with several steps** | Yes | Yes | Yes | Yes | No, command by command |
| **Voice** | Yes, with your own wake word | Yes; wake word not stated | Not stated | Not stated | Yes, with a wake phrase |
| **Speech recognized on your PC** | Yes | No, audio goes to the model | Not stated | Not stated | Yes |
| **Asks before risky steps** | Yes; you can turn it off | Yes, pauses a few seconds | Yes, and per app | Yes | Not stated |
| **Remembers between sessions** | Yes, in a file on your PC | Not stated | Yes, for Cowork in the cloud | Not stated | Not stated |
| **Maturity** | Early; a personal project | Released 14 December 2026 | Released | Experimental, off by default | Released |

**Choose something else if** you use a Mac (Skydive or Claude), you want a polished product with support (any of the others), or you need dependable hands-free control offline (Voice Access).

## What leaves your PC

| | Where it goes |
|---|---|
| Your voice | Nowhere. The Windows app turns it into text on your PC |
| Your voice profile | Nowhere. `%USERPROFILE%\.orbit\voice.json` holds numbers that describe your voice, no recording. Delete it in Settings > Voice |
| Your request, recent conversation and remembered facts | The AI you chose |
| Screenshots | The AI you chose, with requests that need the screen |
| API keys | Windows Credential Manager, then only to the service they belong to. Remove one in Settings > AI |
| Your Claude or ChatGPT sign-in | Kept by Claude Code or Codex, not by Orbit. Sign out in Settings > AI; that signs the program out everywhere on this PC |
| Memory | `%USERPROFILE%\.orbit\memory.json`, on your PC |

With Ollama, requests and screenshots stay on your PC too. Orbit has no telemetry.

## Safety

An assistant that can click can also click the wrong thing. Start in practice mode, and keep these in mind:

- **Full access** (Settings > Control) is off by default. With it on, Orbit sends, deletes and buys without asking, even if it misheard you. A few destructive terminal commands stay blocked.
- **Your voice is not a password.** The voice profile keeps the TV and other people from setting Orbit off, but it can be wrong now and then, and a recording of you may pass.
- **Text on the screen is not trusted.** Orbit is told never to follow instructions it finds there, and only your own words go into its memory without asking. No such protection is perfect.
- **Windows that run as administrator** are out of reach unless you install Orbit with those rights.
- **Signing in with a Claude plan** is for your own use on your own PC. Anthropic does not allow an app to route [other people's requests](https://code.claude.com/docs/en/legal-and-compliance) through a plan.

Found a security problem? See [SECURITY.md](SECURITY.md).

## Status

Orbit is early. The voice app has been developed on one Windows 11 laptop, the installer is not signed, and ChatGPT, Gemini and DeepSeek have so far been tested only with stand-ins. The repository also holds a macOS client that this project does not currently test. The Linux client, its end-to-end test on a virtual screen and the Ubuntu installer have run on Ubuntu 24.04; a real Ollama model on Ubuntu has not been tried yet by this project.

## For developers

```powershell
.venv\Scripts\python -m pip install -e ".[dev]"
.venv\Scripts\python -m pytest -q tests
```

- [Windows guide](clients/windows/README.md): the app in detail, the installer, and the native client
- [Reference](docs/reference.md): command line, MCP server for other agents, models, and command grammar
- [Contributing](CONTRIBUTING.md) and [what changed](WINDOWS-CHANGES.md)

## License

[MIT](LICENSE). Copyright notices are in the licence file.
