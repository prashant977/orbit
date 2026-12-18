# Orbit on Windows

## What you need

- 64-bit Windows 10 (version 2004 or later) or Windows 11.
- About 2 GB free for Orbit and its speech models, plus 6 GB for a local
  Ollama model if you want one. Both can go on another drive (step 4).
- A microphone. Typing works without one.
- An AI: a Claude or ChatGPT plan, a key (Gemini, DeepSeek, OpenRouter,
  Anthropic, OpenAI), or Ollama on your PC with no key and no cost.

## 1. Install

1. Download **`OrbitSetup`** from the
   [latest release](https://github.com/prashant977/orbit/releases/latest)
   (about 100 MB).
2. Open it. Orbit is not signed yet, so Windows may say "Windows protected your
   PC": click **More info**, then **Run anyway**. A PC with Smart App Control on
   blocks it.
3. Windows asks for administrator rights; Orbit installs to Program Files with
   its own Python and .NET, so there is nothing else to install.
4. Pick your language, the voice and the AI. The setup downloads only what
   they need: Hindi and English speech (870 MB), English only (671 MB), or
   other languages (250 MB); the natural voice (354 MB); and the sign-in
   program for a Claude or ChatGPT plan. Without a connection it installs the
   rest and fetches the speech model when Orbit starts.
5. The last step checks that Orbit's Python and .NET start on this PC.

## 2. The first start

Orbit opens with a short setup:

- **AI and sign-in.** Sign in with your plan, paste a key, or pick
  **Ollama (runs on this PC, no key)**. Keys are kept in Windows Credential
  Manager.
- **Your voice.** Read a few sentences so Orbit answers only to you, not to
  the TV or itself. The recordings are not kept: `%USERPROFILE%\.orbit\voice.json`
  holds numbers that describe your voice.
- **What it may do.** Off means practice mode: Orbit shows what it would do and
  touches nothing. Start there. Until the setup is finished it stays in
  practice mode.

Then say **"Hey Orbit, open Notepad"**, or hold **Ctrl+Shift+Space** and
speak, or type. Say **"stop"**, or press **Esc twice**, to stop it.

## 3. Things to try

| Say | What happens |
|---|---|
| "Hey Orbit, open YouTube and search for lo-fi music" | opens it and searches |
| "Turn on dark mode and set the volume to 30" | changes Windows settings |
| "Open Notepad, then write a shopping list, then save it" | all three, in order |
| "ऑर्बिट, क्रोम खोलो और दिल्ली का मौसम बताओ" | does it, and answers in Hindi |
| "Show me where to change the font" | marks the spot, touches nothing |
| "Remember that I like short answers" | keeps it for next time |

## 4. Ollama on Windows, with the models on another drive

Ollama runs the AI on your own PC: no key, no cost, and screenshots stay on
the PC.

1. Install Ollama for Windows from [ollama.com/download](https://ollama.com/download).
2. Keep its models on a big drive (here `D:`). In PowerShell:

   ```powershell
   setx OLLAMA_MODELS "D:\Ollama\models"
   ```

   Then quit Ollama from the tray icon (right-click, Quit) and start it again
   from the Start menu, so it reads the new folder.
3. Download a model that can read the screen. With 8 GB of GPU memory or
   16 GB of RAM:

   ```powershell
   ollama pull qwen3-vl:8b
   ```

   On a smaller PC use `qwen3-vl:4b`. `ollama ps` shows whether it runs on the GPU.
4. In Orbit: right-click the orb, **Settings > AI**, choose
   **Ollama (runs on this PC, no key)** and the model.

## 5. Settings worth knowing

- **Settings > Control > Full access** is off by default. With it on, Orbit
  sends, deletes and buys without asking, even if it misheard you.
- **Administrator rights**: windows that run as administrator are out of reach
  unless you give Orbit those rights in the setup. Anything that misleads
  the model then has them too.
- **Settings > Voice** deletes your voice profile. **Settings > AI** removes a
  saved key or signs a plan out.

## 6. Update and remove

- **Update:** right-click the orb, **Check for updates**, or open a newer
  `OrbitSetup` and choose **Update Orbit**. Settings, sign-in and memory stay.
- **Remove:** Windows Settings > Apps > Installed apps > Orbit > Uninstall.
  That leaves `%APPDATA%\Orbit` and the keys in Credential Manager; delete
  those too if you want nothing left.

## 7. Run it from source

You need [Python 3.12](https://www.python.org/downloads/) and the
[.NET 8 SDK](https://dotnet.microsoft.com/download/dotnet/8.0). To keep it on
`D:`, clone it there:

```powershell
git clone https://github.com/prashant977/orbit.git D:\orbit
cd D:\orbit
py -3.12 -m venv .venv
.venv\Scripts\python -m pip install -e ".[voice,local-stt,natural-voice]"

setx ORBIT_MODELS_DIR "D:\orbit-models"        # optional: speech models on D: (open a new terminal after)
.venv\Scripts\orbit speech-model install hindi-english:v1
.venv\Scripts\python -m orbit.audio.tts

clients\windows\orbit-app.cmd
```

If you move or rename the folder later, run the `pip install` line again.
Tests: `.venv\Scripts\python -m pip install -e ".[dev]"`, then
`.venv\Scripts\python -m pytest -q tests`.

## When something goes wrong

| You see | Do this |
|---|---|
| "Windows protected your PC" | More info, Run anyway (the file is not signed yet) |
| Orbit does not hear you | Windows Settings > Privacy & security > Microphone must allow desktop apps, and the right microphone must be the Windows default (Settings > System > Sound) |
| Ollama: model not found | `ollama pull qwen3-vl:8b`, then pick it in Settings > AI |
| It clicks the wrong thing | Use practice mode, and try a larger model or a plan |
| Anything else | open an [issue](https://github.com/prashant977/orbit/issues) with what you said and what happened |

More detail: the [Windows guide for developers](../clients/windows/README.md).
