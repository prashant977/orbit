<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="assets/orbit-logo-dark.png">
    <img src="assets/orbit-logo-light.png" alt="Orbit" width="340">
  </picture>
</p>

<p align="center"><b>Talk to your PC. It does the work.</b></p>

<p align="center">
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-MIT-6fd3f0" alt="License: MIT"></a>
  <img src="https://img.shields.io/badge/Windows-10%20%7C%2011-4f6ef7" alt="Windows 10 and 11">
  <img src="https://img.shields.io/badge/speech-on%20your%20PC-ff7ad0" alt="Speech is recognized on your PC">
</p>

Orbit is an open-source voice assistant that operates Windows for you, in Hindi and English. Say "Hey Orbit, find my latest PDF and open it", and it looks at the screen, moves the mouse, types, and tells you when it is done. Your speech is turned into text on your own PC, and you choose the AI that does the thinking.

![The Orbit orb in five states: idle, listening, thinking, asking you in amber, and speaking](assets/orbit-states.png)

[Website](https://prashant977.github.io/orbit/) · [Features](#features) · [Compare](#how-it-compares) · [Install](#install) · [Privacy](#what-leaves-your-pc) · [Safety](#safety) · [Reference](docs/reference.md)

## Features

### Talk naturally

- **Wake word.** "Hey Orbit, open Notepad." Pick your own word, or hold Ctrl+Shift+Space to talk. You can type too.
- **A real conversation.** For 90 seconds after each request you can carry on without the wake word.
- **Interrupt it.** Start talking while Orbit talks, and it falls silent and listens, as on a call. "Stop" or "wait" also ends what it is doing, and "Orbit, make it blue instead" changes it.
- **Natural voice.** Replies are read aloud by a voice that runs on your PC, with eight to choose from. By default it speaks only when it matters and chimes otherwise.
- **Hindi and English, mixed as you like.** Two speech models listen side by side, and Orbit answers in the language you spoke.
- **Knows your voice.** Read a few sentences once, and Orbit answers only to you, not to the TV or itself. The recordings are not kept. Anyone can still say "stop".
- **Long requests.** Take your time: it waits while you think, then does every step in the order you said it.

### Get things done

- **Any app.** Orbit sees the screen and clicks, types, drags and scrolls the way you would.
- **Files.** Find, open, read, copy, move, rename and recycle files by asking. It never overwrites one.
- **Windows settings.** Volume, brightness, dark mode, wallpaper, lock, sleep, and any Settings page.
- **Show me.** "Show me where to click" draws on your screen and touches nothing.
- **Reads to you.** Ask it to read out the page, message or document in front of you.

### Remembers you

- **Facts and preferences.** "Remember that I like short answers" still holds after a restart.
- **Your pronunciation.** "When I say X, I mean Y" corrects a word it mishears, for good.
- **Its pronunciation.** "Say Jaipur like Jye-poor" corrects how it talks.
- **Rules per app.** "Remember for Outlook: sign with my name."
- **Forgets on request.** "Forget that", or "forget everything" to clear the conversation.

### Quick, and light on your plan

- **Instant commands.** "Open Notepad", "scroll down", "volume up", "what time is it" and more run without any AI.
- **Fast speech recognition.** Short commands took about 0.3 to 0.5 seconds to recognize on a Core i5-11300H laptop, down from 2.6 to 4 seconds with the earlier model.
- **Fewer tokens.** Plain questions are sent without a screenshot.

### Your choice of AI

Sign in with a **Claude** or **ChatGPT** plan, use a key for **Gemini, DeepSeek, OpenRouter, Anthropic or OpenAI**, or run a local model with **Ollama**.

### You stay in control

- **Asks first** before it sends, deletes or pays, unless you turn on full access.
- **Practice mode** shows what it would do and touches nothing.
- **Esc twice** stops everything. So does using the mouse or keyboard yourself.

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

## Install

**Download `OrbitSetup` from the [Releases page](https://github.com/prashant977/orbit/releases)** and open it. It works on Windows 10 (2004 or later) and Windows 11, 64-bit.

**Updating:** right-click the orb and choose “Check for updates”, or open a newer `OrbitSetup` and choose “Update Orbit”. Both keep your settings, sign-in and memory. Orbit can tell you when a new version is out; it asks GitHub once a day and sends nothing about you.

- You need nothing else: Python and .NET come with it, and the last step checks that they work.
- The file is about 100 MB. While it installs, it downloads what you choose: the speech models for your languages (670 MB for English, 870 MB with Hindi, 250 MB for others), a natural voice (354 MB) and the sign-in program of your AI (up to about 300 MB).
- It is not signed yet, so Windows may say "Windows protected your PC". Click **More info**, then **Run anyway**. A PC with Smart App Control on blocks it.
- If the download is interrupted, try again or install anyway: Orbit fetches its speech model by itself when it starts.

### From source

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

### Things to try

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

## What leaves your PC

| | Where it goes |
|---|---|
| Your voice | Nowhere. The Windows app turns it into text on your PC |
| Your voice profile | Nowhere. `%USERPROFILE%\.orbit\voice.json` holds numbers that describe your voice, no recording. Delete it in Settings > Voice |
| Your request, recent conversation and remembered facts | The AI you chose |
| Screenshots | The AI you chose, with requests that need the screen |
| API keys | Windows Credential Manager, then only to the service they belong to |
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

Orbit is early. The voice app has been developed on one Windows 11 laptop, the installer is not signed, and ChatGPT, Gemini and DeepSeek have so far been tested only with stand-ins. The repository also holds macOS and Linux clients that this project does not currently test.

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
