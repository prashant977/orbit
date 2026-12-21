# Orbit for Android (v2.9.0-mvp, versionCode 29)

Orbit's Android client: a reliable Hindi/Hinglish/English voice
assistant that controls the phone. Wake naturally — "Orbit",
"Hey Orbit", "Hello Orbit", "Hi Orbit", "Orbit suno" — it hears,
acts, verifies, speaks briefly, and keeps listening for follow-ups
without the wake word. Interrupt it while it speaks ("ruko") and it
stops and listens. No Code Studio / VS Code in this phase (deferred);
Termux exists only to host llama.cpp + the tiny Orbit Brain.

Dependency-light: native Android APIs only, no AndroidX, no
third-party libraries.

## What's new in v2.6: setup gate + Vosk session recognition

Video/trace evidence: Accessibility OFF, Always Listening OFF,
session SpeechRecognizer hi-IN error=7 consecutive up to 20 with
200 ms restarts, beginning-of-speech once then error after ~15 s,
Output said "Dry-run ON" — the user could not tell the task would
never execute. v2.6: three big setup chips at the top
(Accessibility / Always Listening / ACTION-vs-DRY-RUN) with a plain
banner and one-tap fixes; wake/session start warns clearly when
blocked. Session commands are heard by the downloaded Vosk model
(grammar skills + free-form re-decode of buffered audio, live
partial captions, silence endpointing) as primary, and
SpeechRecognizer yields to Vosk after 2 no-match errors — the
error=7 restart loop cannot run. Repetitive trace lines coalesce.
Skills, Claude bridge (signed-in), cursor touch, captions,
context/queue/barge-in and safety kept; no API key, no Code Studio.

Phone test: install v2.6 over v2.5; top chips must read
Accessibility ON, Always Listening ON, ACTION (tap any red chip to
fix); Vosk model ready; "Hey Orbit" -> "Haan, bolo." ->
"volume kam karo" -> Vosk Heard caption -> Route Skill -> Done.
Then "chrome search google.com" for free-form session hearing.

## What's new in v2.5: post-wake execution fix only

User evidence: Claude bridge signed-in, typed skill works, then
"Sunne ke baad ye kaam nahi karta" (after hearing, it does not do
the task). Audit of wake -> greeting -> session recognizer ->
dispatch found: barge-in recognizer during the short greeting ate
the command start and was cancelled on TTS-done; one shared TTS
utterance id let flushed callbacks cancel the live recognizer;
session errors looped/paused silently with no terminal state;
confident skills were Fast-Mode-gated so bridge/AI could make
"volume kam karo" wait; Devanagari voice transcripts did not hit
the same skills as typed Roman; MODE_IN_COMMUNICATION could mute
the recognizer mic. v2.5 fixes exactly that path: no barge-in for
short utterances, per-utterance TTS generation + timeout, partial
rescue, one retry with spoken+caption prompt then clean return to
wake, skill-first always, Hindi normalisation in SkillRouter,
normal audio mode, visible Heard -> Route -> Execute -> Verify ->
Done/Failed stage lines (caption + trace). All v2.4 features kept.

Sandbox tests: previous 354 + PostWakeFlowTest 66 = 420 checks.
Real mic/TTS/recognizer behaviour still needs the Nothing Phone 1.

Phone test: install v2.5 over v2.4; Accessibility ON; banner
ACTION; "Hey Orbit" -> "Haan, bolo." -> "volume kam karo".
Expected caption/trace: Post-wake Heard -> Route Skill (instant),
no Claude/AI wait -> Execute -> Verify -> Done, volume drops.
If it fails, screenshot the trace (stage + Failed reason).

## What's new in v2.4: wake calibration + cursor touch + orb captions

User evidence: typed skill works, only wake fails; Claude bridge is
signed in. Also requested: cursor/touch planning with wait for
success, and text with the orb toggleable by voice and in app.

- **Wake calibration:** exact-only Vosk grammar could turn an
  Indian/Hinglish "Orbit" heard as "or bit" into [unk]. Grammar now
  includes misrecognitions (or bit/orbet/orbat/arbit, Hindi variants),
  100 ms frames, word confidence, wake score + sensitivity slider
  (default 70, threshold 64), optional require Hey/Hello/Hi phrase,
  partial-trigger debounce, last-10 heard phrases, live mic level/RMS/
  source, model selector Indian English/Hindi with download status,
  and a real 5-second Vosk calibration test (not SpeechRecognizer)
  showing exactly what Vosk heard. Audio preprocessing: high-pass +
  smoothed gain normalization + noise gate + soft clipping.
- **Cursor touch planner:** Claude bridge/local plan can emit
  touch_tap/long_press/swipe/drag/scroll/point_at with target label
  and/or normalized 0-1000 coords plus expect
  (any_change/foreground_change/package:/text:/text_gone:). Executor
  animates a visual cursor to the target, runs the Accessibility
  gesture, waits for gesture callback, then polls screen/package/text
  until success or timeout; failure feeds retry/replan with exact
  reason. Normal tap_text and point-out also use cursor; point-out
  never taps. Dry-run/guide shows cursor preview without executing.
  Risky targets (send/delete/pay/call) remain confirmation-gated.
- **Android context pack:** Claude bridge planner receives a stable
  Android interface prefix (navigation/gestures, screens/settings,
  packages/deep links, element schema, touch/cursor actions,
  wait-for-success options, Nothing OS quirks, shortcuts, safety);
  local fallback gets a compact form. Current screen + command +
  queue/context are appended per task. In-app help lists shortcuts.
- **Orb captions:** heard text, Orbit reply and status/cursor text in
  a readable bubble near the floating orb, auto-hide 4.5 s, safe
  position/size. Toggle in app or by voice: "text dikhao" /
  "captions on", "text band karo" / "captions off". Persisted,
  default ON.

Sandbox tests: EngineParsingTest 142 + SandboxIntegrationTest 96 +
VoskWakeTest 58 + AppHandoffTest 15 + CliBridgeTest 23 +
TouchCaptionTest 20 checks. Real wake/mic/cursor/gesture behaviour
needs the Nothing Phone 1; no on-device claim.

Phone calibration test: install v2.4 over v2.3; Accessibility ON;
banner ACTION; captions ON; sensitivity 70; Indian English model
ready (try Hindi if calibration heard text is closer in Hindi);
tap "5-second Vosk wake calibration", say "Hey Orbit" 5 times in
natural voice. Expected: mic level moves, last heard phrases show
partial/final + score/confidence, wakes count >0. If heard "or bit"
score 74, sensitivity 70 should wake; if nothing heard, check mic
level/source; if false wakes, lower sensitivity or require phrase.
Then home screen: "Hey Orbit" -> "Haan, bolo." -> "volume kam karo".
Touch test: dry-run a tap plan to see cursor preview; action mode
tap Search and confirm cursor moves, tap lands, success verified.

---

## What's new in v2.3: trace fixes + Claude setup wizard

From v2.2 on-device trace: session heard "ऑर्बिट", dispatched it as
unknown, attempted an unverified Codex bridge, spoke a 420-char
explanation, then Vosk got digital silence after session/TTS. Also:
"Claude setup nahi ho raha" and the Claude login page did not open
from Termux; bridge token was visible in a screenshot.

- **Bare wake** ("Orbit", "Hey/Hello/Hi Orbit", "ऑर्बिट") only greets
  "Haan, bolo." and listens. No queue, no AI, no bridge. Wake+command
  strips the wake phrase and runs the command.
- **Unknown reply** is one short spoken sentence; detailed options are
  log/UI only. TTS is capped at a sentence boundary (220 chars).
- **Bridge gating:** provider defaults to none for routing until a
  status check verifies that exact provider+token as signed-in.
  Missing/signed-out/down bridges are never attempted for unknown
  tasks. Token field is masked, saved token is never refilled into
  the field, clear/rotate guidance is in the UI, token never logged.
- **Vosk mic recovery:** AudioManager communication mode is reset,
  session recognizer is destroyed + audio restored + 700 ms settle
  before wake reacquires, exact digital silence recreates
  AudioRecord across VOICE_RECOGNITION/MIC/DEFAULT/
  VOICE_COMMUNICATION, diagnostics show dB + raw RMS + source.
- **Session recognizer:** longer complete-silence endpointing, live
  partials, speech-began-but-no-final tracking with a repeat prompt.
- **Claude setup wizard:** honest platform note — Claude Code
  officially supports macOS/Windows/Ubuntu/Debian/Alpine, not
  Android/Termux (no Android binary; glibc/musl vs Bionic). Native
  Termux npm install will fail. Wizard gives per-step copy buttons
  with expected output for the unofficial proot Ubuntu route
  (official installer `curl -fsSL https://claude.ai/install.sh | bash`
  inside Ubuntu, `claude auth login`, `claude auth status --text`),
  browser-open fix (termux-api, `BROWSER=termux-open-url`, xdg-open
  shim, copy login URL to Chrome, paste auth code back), an error
  decoder (native binary, glibc, PATH, DNS, 403, browser, OAuth,
  memory, permission, Node), login-URL detection with Open button,
  and status that distinguishes bridge down / claude missing /
  signed out / signed in. Bridge calls Claude inside proot Ubuntu
  when native `claude` is absent. Alternatives remain Codex bridge
  or Gemini/Claude app handoff — no endless setup loop.

Sandbox tests: EngineParsingTest 142 + SandboxIntegrationTest 96 +
VoskWakeTest 46 + AppHandoffTest 15 + CliBridgeTest 23 checks.
Real mic/Vosk, Termux/proot Claude login and bridge need the
Nothing Phone 1; no on-device claim.

Phone test: install v2.3 over v2.2; Accessibility ON; banner ACTION;
say "Hey Orbit" (only "Haan, bolo."), then "volume kam karo".
Unknown command should get a short reply. End session and confirm
Vosk wake diagnostics show level/rawRMS/source and wake still works.
For Claude: follow wizard steps in order; if login page does not
open, paste terminal output into the decoder box and tap
"Error samjhao / login page kholo".

---

## What's new in v2.2: simple skills first, NO API key

User choices: local AI is slow, "We dont want to use api key", and
"We want to login our already subscriptions". So v2.2 has **no
Gemini/Claude API-key entry and no integrated cloud planner**.

- **Default route: deterministic device skills, no AI wait** —
  open apps/UI/settings, YouTube search, volume/mute, torch, media,
  navigation/scroll, read screen, point/show numbers, email compose,
  WhatsApp/SMS compose, calls, alarms/timers, web search, with
  Hindi/Hinglish/English parsing, verification, timing and safety
  confirmations. Vosk offline wake, context/queue/barge-in kept.
- **Subscription app handoff (legitimate, no key):** "Gemini kholo",
  "Claude kholo", "Gemini se poochho ...", "Claude se poochho ..."
  open the installed Gemini/Claude/ChatGPT app if present, else the
  official web URL (gemini.google.com / claude.ai / chatgpt.com) in
  the browser. Prompt is prefilled via share intent where supported,
  otherwise copied to clipboard with a "prompt copy ho gaya, paste
  karke send karo" toast. **User logs in only inside the official
  app/browser and reviews/sends themselves.** Orbit never sees or
  stores credentials/cookies, has no embedded WebView login, and does
  not scrape or bypass subscription/API restrictions. Honest
  limitation: a subscription login cannot be embedded as an API, so
  Orbit cannot silently plan with Gemini/Claude — handoff only.
- **Optional local tiny Brain** remains an offline fallback if
  already set up, now **default OFF** (one-time migration); Termux
  is not required for normal use. Unknown/complex tasks with no
  Brain get an honest clarifying reply with options (simple skill,
  app handoff, optional Brain, "kya bol sakta hun") instead of
  silent failure.
- UI simplified: no API-key/cloud setup clutter; Gemini/Claude
  handoff buttons + explanation on the main screen.

Sandbox tests: EngineParsingTest 132 + SandboxIntegrationTest 96 +
VoskWakeTest 42 + AppHandoffTest 8 checks. Real app handoff,
subscription login, mic/Vosk wake and device actions need the
Nothing Phone 1; no on-device claim.

Phone test: install v2.2 over v2.1; Accessibility ON; banner ACTION;
"volume kam karo" and "YouTube par lo-fi search karo" should route
Skill (instant). Then "Gemini se poochho kal ka plan banao" — Gemini
app/browser opens, prompt copied/prefilled, paste/review/send there.
Same for Claude. Complex unknown command should explain options.

---

## What's new in v2.1: Vosk offline wake + v0.1 recognizer restore

v2.0 on-device evidence (Nothing Phone 1): session listening
notification up, orb visible, but wake/session recognizer looped
error=7 (no match), mic test heard=false, hi-IN/en-IN fallback
churn, battery 15-20%. Screen recording was NOT on; this was not a
screen-recording mic conflict. Root cause: the SpeechRecognizer
restart loop does not reliably hear/match on this phone.

Fix, two parts:

1. **Vosk offline wake (primary).** Grammar-constrained Vosk
   (vosk-android 0.3.75 + JNA 5.14, Apache 2.0) fed by AudioRecord
   16 kHz PCM16 in the microphone foreground service. Grammar:
   orbit / hey orbit / hello orbit / hi orbit / orbit suno /
   stop listening / [unk] (Hindi model: ऑर्बिट phrases). Model
   downloads in-app with progress + resume + unzip + validation:
   Indian English small 36 MB zip (recommended) or Hindi small
   42 MB zip, Apache 2.0, app-private storage, never bundled.
   Without the model, wake clearly falls back to SpeechRecognizer
   and the app says so; orb tap/Bolo always works. Diagnostics
   show wake engine, live partial, detections and a mic level bar
   (RMS dB) plus digital-silence detection, so a dead/blocked mic
   is distinguishable from a deaf recognizer. Battery: pause on
   Battery Saver / <=15% (default ON, charging exempt), optional
   pause while screen off, minimal wake lock.
2. **Session/Bolo recognizer restored to the v0.1 working config.**
   Regression comparison (earliest preserved source is v0.4; v0.1
   source was overwritten by later builds): v0.4 session was
   single-shot, FREE_FORM, hi-IN fixed, partial=false, no silence
   extras, no MAX_RESULTS/CALLING_PACKAGE/PREFER_OFFLINE. Later
   versions changed session default language to en-IN, flipped
   language after 2 no-matches, added LANGUAGE_PREFERENCE,
   MAX_RESULTS=5, CALLING_PACKAGE, PREFER_OFFLINE=false and short
   silence extras (1800/1200/700); wake silence windows also
   shrank 2500/1800/1200 -> 1200/800/500. v2.1 restores hi-IN
   default, minimal intent (FREE_FORM + LANGUAGE + PARTIAL flag),
   language flips only on language-unavailable errors, and the
   longer wake-fallback silence windows.

Sandbox tests: EngineParsingTest 132 + SandboxIntegrationTest 96 +
VoskWakeTest 42 checks (grammar, Vosk JSON, audio level/silence,
model unzip/validation/zip-slip, state transitions). APK checks:
versionCode 21, arm64+armeabi-v7a libvosk.so/libjnidispatch.so in
APK, apksigner verify. Native Vosk decoding, real mic level and
wake matching need the Nothing Phone 1; no on-device claim.

Phone setup: install v2.1 over v2.0; Accessibility ON; banner
ACTION; tap "Download Vosk wake model" (36 MB, Wi-Fi); wait for
"Vosk model ready"; enable Always Listening; go to home screen;
say "Hey Orbit" in natural voice; check notification/diagnostics
for Vosk partial + mic level + detection; then "volume kam karo".
If level bar stays silent, mic is blocked/held; if level moves
but no partial, share diagnostics screenshot.

---

## Architecture (governing design, v2.0)

1. **Listening** (`ListeningStateMachine`, `WakePhrase`,
   `ListeningDiagnostics`): wake/orb/Bolo share ONE mic owner state
   machine (WAKE -> SESSION -> BARGE_IN -> WAKE), live partial
   transcript on screen + notification, en-IN/hi-IN language
   fallback, broad wake matching incl. mishearings and partials.
   WakeWordService stays foreground (microphone FGS) and yields the
   mic to the session instead of competing with it.
2. **Understanding** (`IntentParser`): fast intent + slots +
   confidence (<50 ms parse target).
3. **Routing** (`DispatchRouter`): Skill instant / Plan Cache
   instant / Tiny Brain Qwen2.5-0.5B for complex + chat / rule
   fallback. Every heard command logs Heard -> route -> queue ->
   execution -> verification -> terminal result. No silent
   heard-but-did-nothing.
4. **Execution** (`ExecutorPolicy`): Android APIs/deep links/intents
   first, Accessibility tap/type/scroll second, tiny-Brain replan
   on failure. Skills: open app, YouTube search, volume/mute, torch,
   media, scroll/nav, read screen, point out (overlay ring),
   show numbers + "number N", screenshot, web search, settings
   screens, alarm/timer, email open/compose, WhatsApp open/message,
   SMS compose, call via dialer.
5. **Verification** (`Verifier`): every action read-back/checked;
   exact failure reason, never silence. Unknown -> tiny Brain plan
   or one clarifying question.
6. **Conversation**: context window, task-series queue,
   add/modify/cancel/interrupt, follow-ups in session, queue
   watchdog + clear-stuck button, stale Thinking preemption.
7. **Safety** (`SafetyGate`): send/call/delete/pay always confirm;
   email/WhatsApp/SMS compose + user taps Send (never silent send);
   prominent ACTION/DRY-RUN/GUIDE banner, mode persists; password
   fields never read or typed.
8. **Performance budgets** (`PerformanceBudget`): skill parse
   <50 ms, skill execution <1 s where Android allows, cache
   instant, tiny Brain 1-3 s target, instant orb acknowledgement,
   timing line per task.
9. **Diagnostics/self-test**: Listening diagnostics panel (mic
   permission, recognizer service, language, owner, last
   partial/heard, last error meaning, detections/restarts, battery
   exemption), 5 s mic test, wake-word live-partial test,
   simulated heard-command dispatch test, Action Self-Test.
   "What can I say?" / "kya bol sakta hun" lists commands
   (Voice Access interaction model; Hindi/Hinglish is Orbit's gap).

Wake roadmap (research: `workspace/orbit-research/`): v2.0
recognizer ownership/language/live partials; v2.1 Vosk grammar
spotting prototype; v2.2 custom openWakeWord "Orbit" model.

## Test report (honest)

Sandbox: Linux VM, **no /dev/kvm**, so no accelerated Android
emulator; ARM Nothing Phone 1 mic/SpeechRecognizer/YouTube/
Accessibility/OEM behaviour cannot be faithfully emulated here.
Sandbox network policy also intercepts Java TCP, so the mock
llama-server runs through AiPlanner's transport seam (parser,
timeout, coverage, cache = real production code; HTTP wire is
phone-verified).

Sandbox-verified (`bash scripts/run-unit-tests.sh`):
- EngineParsingTest: **132 checks** — wake variants/mishearings/
  Hindi, state machine, language fallback, diagnostics, queue,
  planner, safety, Hindi normalizer, memory, AI plan parsing.
- SandboxIntegrationTest: **96 checks** — simulated end-to-end
  heard -> intent -> route -> mock execute -> verify -> terminal
  for volume, YouTube search, open app, torch, email, WhatsApp,
  read screen, settings, point out; memory; email/WhatsApp/call
  confirmation gates; wake/barge-in transitions; queue series/
  pause/stuck recovery; YouTube accessibility-tree fixtures
  (home/search/results, password excluded); mock Brain valid/
  invalid-JSON/slow-timeout/health/plan-cache; skill-fail replan
  feedback; performance budget line.
- APK static checks (`bash scripts/check-apk.sh`): aapt2 badging/
  permissions/manifest FGS types, apksigner verify, dex strings
  for listening/dispatch/skills, Code Studio strings absent.

Needs Nothing Phone 1 verification: real mic + SpeechRecognizer
service/language packs, wake detection in other apps, YouTube/
WhatsApp/Gmail UI behaviour, Accessibility gestures, overlay
highlight position, TTS barge-in echo, OEM battery/mic privacy,
tiny-Brain latency on device. **No on-device claim is made.**

Phone test: install v2.0 over v1.0; Accessibility ON; confirm mode
banner (ACTION for action tests); Listening diagnostics -> Test
wake word, say "Hey Orbit", watch live partial; from another app
"Hey Orbit volume kam karo"; orb tap + Bolo follow-up without wake
word; "YouTube par lo-fi search karo"; "screen par Search dikhao";
"Rahul ko WhatsApp par message bhejo ki kal milte hain" (confirm,
check typed message, you tap Send); interrupt with "ruko, pehle
volume kam karo". If anything fails: screenshot Listening
diagnostics + trace (Heard/Route/terminal) + Last AI request.

---

## History

## What's new in v1.0: FAST + LIGHTWEIGHT, action self-tests

User: "very fast and lightweight" + "search and actions are not
working", then chose: **"Use hybrid fast mode: skills first, AI for
complex tasks"** and **"Use a very low model that just plans action
and sometime talks to user"**.

Architecture: **Hybrid Fast Mode default ON.** Route per task is logged:
Skill (instant) / AI plan cache / Local AI planner (tiny brain) /
Rule fallback. Known actions (open app, YouTube/app search, volume,
media, torch, brightness, scroll/nav, alarm/timer, call with
confirmation) run as instant skills via direct Android APIs/deep
links, verified with timing. Unknown/complex/ambiguous, questions and
follow-ups go to the tiny Orbit Brain. Skill parse uncertain or skill
execution fails -> escalate to tiny AI planner with failure context.
Dry-run: skills show plan, touch nothing.

**Orbit Brain (tiny planner + chat), default Qwen2.5-0.5B-Instruct
Q4_K_M (~0.40 GB, bartowski HF)** — best Hindi/Hinglish + JSON balance
at tiny size. Alternatives verified 2026-12-20: SmolLM2-360M Q4_K_M
271 MB (fastest, English, weak Hindi), Llama-3.2-1B Q4_K_M 808 MB
(stronger, slower, Hindi weaker than Qwen), Qwen2.5-1.5B Q4_K_M
~0.99 GB (stronger planner). Brain only plans actions + short chat;
Coder 3B/1.5B is optional Code Studio only.
Brain server: `llama-server -m ~/planner.gguf --host 127.0.0.1 --port 8081 -c 1024 -t 4 --threads-batch 8 -b 512 -ub 256 --parallel 1 --alias qwen2.5-0.5b-instruct`

- **Fast Planner vs Coder, separated.** Actions use the Fast Planner
  model (default `qwen2.5-1.5b-instruct`); Code Studio uses the Coder
  model (default `qwen2.5-coder-3b-instruct`). Both names persisted.
  Verified HF downloads (bartowski, 2026-12-20): Qwen2.5-1.5B-Instruct
  Q4_K_M ~0.99 GB and Qwen2.5-0.5B-Instruct Q4_K_M ~0.40 GB (fastest,
  weaker). One-tap download buttons + "Copy Fast Planner start command".
  WARNING: running the 3B Coder as planner will be slow on Nothing
  Phone 1. One llama-server serves one model at a time on :8081; swap
  the GGUF/server when switching planner<->coder work.
- **Fast Planner server command (Termux, NP1 tuned):**
  `llama-server -m ~/planner.gguf --host 127.0.0.1 --port 8081 -c 1536 -t 4 --threads-batch 8 -b 512 -ub 256 --parallel 1 --alias qwen2.5-1.5b-instruct`
  (drop `--alias ...` if your llama.cpp is old and errors on it).
- **Tiny planner prompt** (<1100 chars system, target <350 tokens total
  for common tasks): compact actions, context capped 320 chars, screen
  summary only when grounding is needed (tap/type/read-screen), plan
  `max_tokens` 96, temperature 0, JSON mode, 1-3 high-level steps.
- **AI plan cache**: validated plans originally made by local AI are
  cached by normalized command+context+mode; repeats log "AI plan cache
  hit (planned by local AI earlier, 0ms)". Risky/personal/credential
  commands are never cached. Clear button + hit-rate shown.
- **Instant ack + timing**: "Karta hun…" immediately; every task logs
  heard->AI plan ms, execution ms, total ms; planner average + cache
  stats in the Command section. Fast mode toggle default ON.
- **Warm model**: tiny warmup request on session start (single-flight,
  skipped if AI busy) so the first real plan avoids cold start.
  Streaming/speculative execution is NOT implemented: HttpURLConnection
  non-streaming + tiny output is simpler/safer here; documented honestly.
- **Action Self-Test panel**: Test volume down/up, YouTube search
  dry-run, YouTube search real, open app, scroll. Each shows AI plan,
  coverage/replans, step execution, verification, foreground package,
  exact failure reason and timing.
- **Accessibility OFF is detected before action tasks** that need it,
  with a clear prompt — never silent failure. Volume/open-app/YouTube
  deep-link can still run; verification limits are stated.
- Lightweight: no new dependencies, trace/log caps kept, step sleeps
  reduced, screen snapshots skipped for common tasks.

### Troubleshooting decision tree (search/actions not working)

1. Run **Action Self-Test** for the failing action. Read its output.
2. "Accessibility OFF" -> enable Orbit Accessibility, rerun test.
3. "AI actions toggle OFF" -> turn it ON (else no AI planning).
4. Self-test FAIL with timeout/connection -> **Test AI connection**;
   check Diagnostics **Last AI request** (endpoint/model/HTTP/latency).
   Server down? Start Fast Planner command in Termux. Wrong IP? Fix
   endpoint. Planner model name mismatch? Set Fast Planner field.
5. AI plan shown but Coverage MISSING after replans -> model too weak/
   prompt confused: try 1.5B planner (not 0.5B), say command simpler,
   share Last AI request screenshot.
6. Plan OK but step FAIL -> read exact reason + foreground package:
   element not found (screen changed), intent failed (app missing),
   verify failed (query/results not visible). Share self-test output.
7. Everything works but slow -> check Timing line: plan ms dominates =
   use 0.5B/1.5B planner + Fast mode + repeat command (cache hit);
   execution ms dominates = app/Accessibility verification waits.

### Phone benchmark (v1.0)

1. Install over v0.9, Accessibility ON, AI actions ON, Fast mode ON.
2. Download Fast Planner 1.5B, copy start command, run in Termux,
   Test AI connection passes.
3. Self-tests: volume, YouTube dry, YouTube real, open app, scroll.
4. Say "volume kam karo" twice: 1st = AI plan timing, 2nd = cache hit.
5. "YouTube kholo aur lo-fi search karo, volume kam karo" and note
   Timing lines. Expected honestly: cache hits near-instant; fresh
   1.5B plans seconds-scale on NP1 (not instant), 0.5B faster/weaker,
   3B planner much slower. No on-device claim until measured.

## What's new in v0.9: single-flight AI, planner latency, recognizer backoff

Screenshot evidence (v0.7, 00:56 IST): `AiTimeoutException` after 45 s,
a trace flooded with repeated "AI endpoint saved" + "Code Studio AI
start/done" lines, then an endless rapid `recognizer error=11
barge=true` loop after an orb tap.

Root causes:

- **No single-flight control.** Every "Ask Offline AI" tap spawned a new
  thread + HTTP request. llama-server on the phone serves one generation
  at a time, so duplicate Code Studio requests queued inside the server,
  starved the task planner, and the planner hit its 45 s timeout. The
  Ask button also stayed enabled, and saving AI settings traced an
  identical line before every request.
- **Planner prompt too big / timeout too short for a cold 3B plan** on
  the Nothing Phone 1, with 448 max output tokens.
- **Recognizer error 11 (server disconnected) restarted in a tight
  loop**: every error posted its own restart runnable, they stacked, and
  the barge-in listener hammered an already-disconnected service.

v0.9 fixes:

- **AiGateway single-flight**: only one local-AI HTTP request runs at a
  time across task planner + Code Studio. Planner has priority — an
  active Code Studio generation is cancelled (HTTP disconnect) when a
  task needs planning; queued planner work runs before queued Code
  Studio work; identical Code Studio asks are deduplicated; a newer
  Code Studio ask supersedes an older queued one; queue wait counts
  against the caller's timeout and fails terminally, never hangs.
  Trace shows queued/started-after-wait/cancelled clearly. Ask button
  disables while running; duplicate taps are ignored with a toast.
- **Planner latency**: compact stable system prompt (<1600 chars,
  prompt-cache friendly; mode/context/screen moved to the user turn),
  context capped 900 chars, screen 1200 chars / 18 elements, plan
  `max_tokens` 256, temperature 0, OpenAI-style `response_format:
  json_object` (llama.cpp grammar-backed JSON) with one automatic retry
  without it if an older server rejects it. Default AI timeout is now
  **90 s** (range 10-180; existing 45 s setting migrates once), with the
  existing elapsed Thinking timer, 10 s heartbeat and orb-tap cancel.
  If planner latency exceeds 35 s or times out, Orbit recommends the
  1.5B model; **"Use 1.5B model (faster planning)"** sets
  `qwen2.5-coder-1.5b-instruct` everywhere (download/start that GGUF in
  Termux via Setup Dev Engine, then restart llama-server).
- **Recognizer backoff** (`RecognizerBackoff`, shared by session,
  barge-in and wake-word recognizers): server/network errors back off
  exponentially 1 s -> 2 s -> 4 s -> ... -> 30 s cap (too-many-requests
  starts at 5 s); busy/client 0.8 s -> 15 s cap; quiet-room idle
  cadence still restarts in 200 ms unless cycles error instantly.
  After 4 consecutive server errors barge-in listening pauses for that
  utterance and **tap-the-orb to interrupt** is the fallback; only one
  pending restart runnable exists at a time, so restarts cannot stack.
- **Diagnostics**: Last AI request + human-readable error summary first
  (e.g. "Local AI ne time par jawab nahi diya..."), full stack trace
  collapsed behind "Show full stack trace". Trace coalesces repeated
  lines into one "(repeated xN)" line and is capped at 160 lines.
  AI settings only trace when something actually changed.
- Kept from v0.8: local AI plans YouTube search/volume (no pre-AI
  bypass), visible `Sending to local AI` trace, verification + max 2
  AI replans, ambient Hey Orbit/barge-in/context/task queue/Always
  Listening, endpoint + Test AI connection, cancel, Dev Tools/Code
  Studio, safety gates, dry-run default.
- Unit tests: `scripts/run-unit-tests.sh` — 83 checks (gateway
  single-flight/dedupe/preempt/supersede/queue-timeout, backoff delays
  and pause threshold, trace coalescing, prompt size, plus v0.8 routing/
  parsing/coverage).

### Phone test: v0.9 performance/reliability

1. Install v0.9 over v0.8. Accessibility ON, AI actions ON, **Test AI
   connection** passes. AI timeout should now show **90**.
2. Code Studio: type a prompt, tap **Ask Offline AI** repeatedly.
   Expected: button disables ("Asking AI…"), duplicate taps toast
   "already AI ke paas hai", trace has ONE Code Studio start/done pair.
3. While Code Studio AI is thinking, give a task:
   `volume kam karo`. Expected: trace "AI gateway: task planner queued
   ... preempt/cancel", Code Studio shows "cancel ho gayi: task planner
   ko priority mili", then `Sending to local AI` + `Local AI plan` +
   verified volume. No 45 s timeout from queueing.
4. Dry-run ON: `YouTube kholo aur lo-fi search karo, volume kam karo`
   still shows Sending to local AI + AI plans (v0.8 behaviour kept).
5. Barge-in: make Orbit speak a long reply and interrupt with "ruko".
   If the recognizer disconnects repeatedly, trace shows ONE coalesced
   `recognizer error=11 ... (repeated xN)` line with growing
   `restartIn=`, then "barge-in paused ... orb tap karo" — orb tap must
   still interrupt instantly.
6. Diagnostics: Last AI request and human error summary are at the top;
   stack trace only after "Show full stack trace".
7. If planning still takes >35 s, tap **Use 1.5B model**, download the
   smaller model in Setup Dev Engine, restart llama-server with it in
   Termux, and repeat step 3 — planning should be much faster.


## What's new in v0.8: local AI plans search + volume, verified execution

On-device report (v0.7, Accessibility ON, AI test passed): "instruction
engine is not working properly, opened youtube but unable to search and
reduce volume", and "instructions are not reaching to AI I guess".

Root causes found by auditing every route (typed, orb voice, wake-word
command, ambient follow-up, task series — all converge on
`runCommand -> TaskQueue -> runSingleTask -> AiPlanner`):

- Instructions *did* reach the AI, but the AI's action vocabulary had
  **no volume action at all**, so volume steps were rejected/dropped.
  Roman-Hindi "volume kam karo" also matched no instant/rule command.
- YouTube search depended on fragile AI-chosen tap_text "Search" +
  type + enter with no wait-for-foreground and no verification; the
  rule fallback only extracted queries *after* "search", missing
  "lo-fi search karo" / "YouTube par X search karo".
- The AI toggle and model name were **not persisted** (toggle always
  reset ON, model always reset to default on restart).
- Nothing in the UI proved whether an instruction reached the AI.

v0.8 architecture (user correction: "these should be planned by local AI"):

- **Local AI plans** YouTube search and volume. There is no pre-AI
  deterministic intent bypass: search/volume commands are non-instant
  and go to `AiPlanner` whenever "Use offline AI for actions" is ON.
  Deterministic code only validates parameters/safety, executes the
  AI's chosen primitives, verifies each step, and feeds failures back
  to the AI for replan (max 2 replans, coverage + execution failures).
- AI action vocabulary now includes composable primitives:
  `youtube_search(query)`, `search_in_app(query)`,
  `tap_content_description`, `type_text`, `press_enter`,
  `volume_up/down(percent-points)`, `set_volume(percent)`, `mute`,
  `unmute`, plus the previous actions. The prompt includes few-shot
  examples for YouTube search, volume, and compound series; temperature
  0, JSON only, trailing-comma repair, coverage validation.
- Executor primitives verify: volume by AudioManager read-back percent,
  YouTube search by foreground package + query/results visible (deep
  link first, accessibility UI fallback), generic search by
  tap-Search/type/submit/verify, open-app by foreground package.
  Failures name the exact step and trigger AI replan instead of silent
  partial work. One retry for tap/type/search/open steps.
- **Visible AI trace:** log shows `Sending to local AI: "<command>" |
  endpoint | model | attempt | time`, then `Local AI plan: ...`,
  execution verification and replan attempts. Diagnostics has a
  copyable **Last AI request** section (command, endpoint, model, start
  time, HTTP status, latency, plan steps or exact error).
- If an instruction does not reach AI, UI says why: instant/trivial
  command, AI toggle OFF, AI unreachable/timeout (then labelled rule
  fallback), queue paused, or confirmation waiting.
- AI toggle (default ON) and model name are now persisted.
- Rule fallback parsing for search/volume exists **only** for AI
  OFF/down/invalid-after-replans, and is labelled as rule fallback.
- Unit tests: `scripts/run-unit-tests.sh` (routing to AI, fallback
  parsing, series splitting, coverage validation).

### Phone test: prove instructions reach the local AI

1. Install v0.8 over v0.7. Accessibility ON. **Use offline AI for
   actions ON**. Tap **Test AI connection** — must pass.
2. **Dry-run ON**, type or say:
   `YouTube kholo aur lo-fi search karo, volume kam karo`
   Expected in log, before any execution: queue with 3 tasks, then
   `Sending to local AI: "lo-fi search karo" ...` and
   `Sending to local AI: "volume kam karo" ...`, each followed by
   `Local AI plan:` steps (youtube_search / volume_down). Dry-run
   touches nothing. Diagnostics → Last AI request shows HTTP status,
   latency and plan steps.
3. **Dry-run OFF**: `YouTube par Lata Mangeshkar songs search karo`
   → Sending to local AI → AI plan → YouTube results verified.
4. `volume kam karo` → AI plan volume_down → spoken verified percent.
   Then `awaaz aadhi kar do`, `volume 30 percent karo`, `mute karo`,
   `unmute karo`.
5. Follow-up with YouTube open: `usme lo-fi search karo`.
6. Turn AI toggle OFF and repeat `volume kam karo`: log must say AI ko
   instruction NAHI bheji (toggle OFF) and label the rule fallback.
7. If a step fails, log must show the exact failed step and
   `local AI ko failure feedback dekar replan` attempts (max 2), then a
   terminal done/failed result. Copy Diagnostics → Last AI request +
   task trace if it still fails.


## What's new in v0.7: freeze / stuck-Thinking fix

On-device report: model downloaded and accessible on an IP, but tapping
the orb left Orbit stuck in **Thinking**, the task never executed, and
the app froze. Likely causes fixed in v0.7:

- AI endpoint was hardcoded to `127.0.0.1:8081`, so a model server
  reachable only on a LAN IP could never be used; cleartext HTTP to LAN
  IPs was also blocked by the network-security config.
- The planner HTTP read timeout was 120 s with no `max_tokens` cap and
  a large context/screen prompt, so a small local model could generate
  for minutes while the orb sat in Thinking.
- Engine processing, the accessibility screen snapshot and context
  file writes ran on/near the UI thread; the log grew unbounded.
- The session recognizer restarted while a task was thinking and wake
  listening could resume mid-task, so recognizers competed for the mic.
- Confirmation dialogs could wait invisibly behind another app with
  no timeout, and no task phase had a watchdog/terminal-state guarantee.

v0.7 fixes:

- **Configurable AI endpoint** in the app (default
  `http://127.0.0.1:8081`). Enter `192.168.1.20:8081` or the full URL,
  tap **Save AI endpoint**, then **Test AI connection** to see
  reachable/model/response time or a clear error.
- **Hard timeouts everywhere:** AI connect 3 s, total planner timeout
  configurable (default 45 s, 10-90 s), execution watchdog, 60 s
  confirmation timeout, recognizer/TTS watchdogs.
- **Visible Thinking timer + heartbeat:** session panel shows elapsed
  seconds and phase; every 10 s Orbit logs "AI/task soch raha hai…".
- **Cancel that works while Thinking:** tap the orb or the
  **✕ Cancel current task** button. The HTTP request is disconnected,
  the worker interrupted, and the task ends as cancelled immediately.
- **Smaller/faster planner requests:** capped context turns, screen
  elements and prompt size, `max_tokens` cap for plan JSON,
  temperature 0, concise JSON only. On AI timeout/error/invalid output
  Orbit falls back to the rule planner instead of hanging.
- **Terminal state per task:** every task ends done / failed /
  cancelled / timeout with a spoken + logged result, then the queue
  continues or Orbit returns to listening.
- **Diagnostics last-task trace:** timestamped tap → listening →
  heard → planning → HTTP → steps → result, visible and copyable at
  the bottom of the app. If a hang remains, screenshot/copy this trace.
- Confirmation brings Orbit to the foreground (amber Asking orb) so
  you are never waiting on an invisible dialog.
- All network/AI/accessibility/file work is off the UI thread; orb tap
  gives immediate pulse/toast feedback.

### Troubleshooting: model accessible on IP but task hangs

1. In Orbit, set **AI endpoint** to the exact address, e.g.
   `http://192.168.1.20:8081` (not just the IP of another device),
   Save, then **Test AI connection**. It must say reachable with a
   response time. If not, the app cannot use the model yet.
2. If llama-server runs in Termux on the same phone, `127.0.0.1:8081`
   is simplest. For a LAN IP it must bind all interfaces, e.g.
   `llama-server --host 0.0.0.0 --port 8081 ...`, only on trusted
   Wi-Fi. Never expose it to the public internet.
3. Keep **Dry-run ON** for the first test. Assign a non-instant task
   and watch the Thinking elapsed timer. Within the timeout you must
   get a plan, an answer, a rule fallback, or a clear error.
4. During Thinking, tap the orb: the task must cancel immediately and
   the orb must leave Thinking. That proves the UI is not frozen.
5. Check mode: Dry-run shows the plan and touches nothing by design;
   turn Dry-run OFF for real execution. Guide mode never acts.
6. If it still hangs, open **Diagnostics**, copy/screenshot the
   **last-task trace** plus the endpoint/Test AI result and share it.

### v0.7 phone test

1. Install v0.7 over v0.6 on the Nothing Phone 1; confirm it opens and
   the floating orb appears.
2. Set the AI endpoint (loopback or LAN IP), tap **Test AI
   connection**, confirm reachable/model/time.
3. Dry-run ON: assign a non-instant task; confirm Thinking timer and
   heartbeat update and the task reaches plan/answer/fallback.
4. Start another AI task and tap the orb during Thinking; confirm
   instant cancel and return to listening/idle.
5. Dry-run OFF: safe task such as "open YouTube"; confirm a spoken
   terminal result. Then a series of tasks; each must finish.
6. Stop the AI server or enter a wrong endpoint; confirm a clear
   error + rule fallback within the timeout, not a freeze.

## What's new in v0.6: ambient session, barge-in, task queue + context

Prashant clarified: *"I don't need a call mode explicitly, but when I say
Hey Orbit it should listen; when it speaks and I speak it should stop
and listen to me and continue the task I told it; it should have a
context window so it can listen to a series of tasks I assign."*

So v0.6 removes the call screen entirely. There is no Start Call button,
no call timer, no End Call UX.

### Ambient session (not a call)

- Say **"Hey Orbit"** / **"Hello Orbit"** (Always Listening), tap the
  floating orb, or tap **Bolo / Listen**. Orbit opens an ambient
  session shown by the floating orb state (idle / listening / thinking /
  speaking / asking) plus the session panel on the main screen:
  session status, current task, task queue, context summary and
  transcript/log.
- Orbit greets briefly ("Haan, sun raha hun"), listens, works, speaks
  results, then **listens again automatically**. Follow-ups need no
  wake word inside the session window (default **90 seconds** after the
  last interaction; 60s / 90s / 180s buttons in the panel). When the
  window expires, Orbit returns to wake-word listening.
- End/pause anytime: **Stop session** button, "session band karo",
  "bye Orbit", Mute, or the Always Listening notification Pause/Stop.

### Barge-in: talk over Orbit, it stops and listens

- While Orbit speaks, it keeps listening. Say **"stop" / "wait" /
  "ruko" / "band karo" / "suno"**, say any clear instruction, or tap
  the orb (in-app or floating): TTS stops immediately, orb switches to
  Listening, and Orbit captures what you say next.
- If the interruption contains an instruction — *"ruko, pehle volume
  kam karo"* — that task jumps to the front of the queue, the
  interrupted task is re-queued right behind it, and the series
  **continues** afterwards with context intact.
- Echo guard: partial speech that matches what Orbit itself is saying
  is ignored; tap-to-interrupt is the reliable fallback on speakerphone.

### Context window

`engine/ConversationContext.java` persists
`conversation-context.json` in app storage across interruptions and
restarts: recent turns, current goal, entities (app / topic), completed
tasks, pending queue and the last AI plan. It is sent to the offline AI
planner on every non-instant task, so follow-ups like "usko kholo",
"aur batao" and "nahi, Chrome me karo" resolve against the session.
**Clear context** button wipes it. Passwords/credentials are never stored.

### Series of tasks (queue)

- Assign many tasks in one utterance or across turns:
  *"YouTube kholo, lo-fi search karo, phir volume kam karo, uske baad
  WhatsApp kholo"* — Orbit splits, queues and executes sequentially,
  reporting progress in the panel/log. Dry-run shows the full series plan.
- While Orbit works it keeps listening, so you can say:
  - **"aur ye bhi karo …"** — add a task to the queue
  - **"nahi, Chrome me karo"** — modify the next task
  - **"ye wala cancel"** — cancel current/next task
  - **"sab band karo"** — cancel everything
  - **"ruko"** — pause the queue · **"continue karo"** — resume
- Instant commands stay instant; other tasks are planned by offline AI
  with the context window; safety confirmations (amber orb) are unchanged.

### Always Listening

Unchanged from v0.5: explicit toggle, OFF until enabled once, then
remembered; continuous wake-word listening with auto-resume, persistent
notification with Pause/Resume/Stop, "stop listening" by voice, battery
exemption prompt. A bare wake word now starts an ambient session instead
of a call; trailing commands run directly inside the session.

Honest Android limits: `SpeechRecognizer` is not a true always-on
hotword engine. Barge-in during TTS is best-effort — speaker echo can
fool or mask detection, background/screen-off mic restrictions apply,
recognition may use Google's service depending on the phone, and
continuous listening costs battery/heat on the Nothing Phone 1.
Roadmap: offline hotword (openWakeWord/Vosk) + default assistant role.

### v0.6 phone test

1. Install v0.6 over v0.5 on the Nothing Phone 1. Confirm there is **no
   call screen / Start Call button**; the Ambient Session panel shows
   status, queue and context.
2. Enable Always Listening, leave the app, say **"Hey Orbit"** — orb
   goes Listening, Orbit says "Haan, sun raha hun".
3. Say: **"YouTube kholo aur lo-fi search karo"** — check the queue
   shows both tasks and Orbit works through them (dry-run first if ON).
4. While Orbit speaks, interrupt: **"ruko, pehle volume kam karo"** —
   Orbit should stop speaking, listen, do volume first, then continue
   the series.
5. Assign a series: **"Chrome kholo, phir volume kam karo, uske baad
   WhatsApp kholo"**, then a follow-up with no wake word:
   **"aur ye bhi karo, screen padho"**.
6. Say **"sab band karo"** — queue clears. Say **"Hey Orbit"** again
   and a follow-up referencing context ("usko kholo").
7. With Dev Engine AI running, ask a question + follow-up ("aur
   batao"); stop the AI server and confirm Orbit explains and falls
   back to rules instead of hanging.

## What's new in v0.4: wake-word reliability, orb size, Termux un-stuck

On-device feedback from the Nothing Phone 1: wake word worked but did
not keep working (had to say it again and again, failed many times),
no orb size option, and Termux setup stuck at 4%.

### Wake word reliability overhaul

Root causes in the v0.3 loop: 500-650 ms dead gaps between recognizer
cycles, Hindi-only recognition (mishears "Hello Orbit"), error backoff
up to ~22 s, and a fixed 6 s pause after detection with no resume
signal — so listening often was not actually listening.

v0.4 changes in `WakeWordService`:

- Near-immediate restart (150 ms) on the normal idle cadence
  (`NO_MATCH` / `SPEECH_TIMEOUT`); small capped backoff (max 4 s) only
  for real network/server errors.
- Recognizer is destroyed and recreated on `RECOGNIZER_BUSY` / `CLIENT`
  errors, and a 15 s watchdog revives a silently-dead recognizer.
- Alternating recognition languages `en-IN, en-IN, hi-IN` so English
  wake phrases and Hindi commands both get heard; longer silence
  windows (2.5 s complete / 1.8 s possibly-complete) mean fewer
  restarts and more chance to catch "Hello Orbit <command>" whole.
- Partial-result detection when a trailing command is already present,
  plus fuzzy wake matching: `orbit`, `hello/hey/hi orbit`,
  `orbit suno`, `orbit ji`, mishearings like "or bit" / "orbet", and
  Devanagari ऑर्बिट forms.
- Partial wake lock while enabled, foreground notification shows
  detection count and last heard text.
- After a command finishes, MainActivity sends `ACTION_RESUME` and
  listening returns automatically — no re-toggling. A fallback timer
  resumes listening even if that signal never arrives.
- In-app wake status line: listening/restarting, language, detection
  and restart counts, last heard text, last error (also in the status
  header). "Allow Orbit to run in background (battery)" button opens
  the battery-optimisation exemption screen — Nothing OS/Android
  killing the service is a common cause of "stops working".

Honest limit, unchanged: Android `SpeechRecognizer` is not a true
always-on hotword engine. It may use Google's service, costs battery,
and some builds beep on restart. Roadmap: offline openWakeWord / Vosk
model + default assistant role. v0.4 maximises reliability within the
recognizer loop; it does not make it Google-Assistant-grade.

### Orb size option

Slider plus S 48 / M 60 / L 84 / XL 120 presets (range 48-120 dp,
default 60 dp), persisted in SharedPreferences and applied live to the
floating orb without restart (overlay listens for the preference and
also accepts a resize intent). The header orb previews the size.

### Termux setup stuck at 4%

Likely causes: slow pkg mirror, a package/config prompt waiting for
input (looks frozen), one huge silent download, low storage, or
battery optimisation killing Termux. The old setup was one big
`pkg upgrade` + install block with no progress and no resume.

v0.4: `scripts/termux-setup.sh` and the in-app copied setup are now
resumable/idempotent with `[Step X/7 · %]` progress, `termux-wake-lock`
first, storage check, `pkg update` retry x3 with mirror guidance,
non-interactive upgrade (`--force-confold`, no conffile prompts),
per-package installs that skip already-installed packages and retry
once, and clear failure messages. Ctrl+C and rerun safely resumes.

In the app, **"Termux stuck? Fix setup"** copies recovery commands
(`dpkg --configure -a`, `apt --fix-broken install`, `pkg update`,
mirror guidance) and opens Termux, with troubleshooting text: keep
Termux foreground on Wi-Fi, plugged in, check ~3 GB free storage,
disable battery optimisation for Termux, `termux-change-repo` if a
download freezes at the same %.

If the stuck % was the in-app model download instead: Download status
now shows detailed state/reason (paused waiting for network/Wi-Fi,
insufficient space, cannot resume, bytes and %), the download id is
persisted across app restarts (and rediscovered if lost), and
**"Model download stuck? Retry model download"** cancels the stuck
download, deletes the partial file and starts fresh.

### v0.4 phone test

1. Install v0.4 over v0.3. Set orb size with the slider/presets while
   the floating orb is visible — it should resize live; kill and
   reopen Orbit, size should persist.
2. Allow background running (battery button), turn wake word ON, and
   check the wake status line shows listening + language. Say
   "Hello Orbit" several times over a few minutes, with commands
   ("Hello Orbit open Chrome"), and confirm listening resumes after
   each command without touching the toggle. Note last-heard/last-error
   if it misses.
3. Termux: rerun setup (step 2) and confirm step progress prints and
   installed packages are skipped. If it stalls, use
   "Termux stuck? Fix setup", then rerun setup.
4. Model download: check Download status detail; if stuck, use Retry.

## What's new in v0.2: repo orb, repo engine, wake word, one-click setup

### Graphics taken from the repo

The orb you see is Orbit's own artwork, not a redraw:

- `assets/orbit-states.png` (Idle / Listening / Thinking / Asking you /
  Speaking) is cut into transparent state drawables by
  `scripts/extract-orb-assets.py` (flood-fill the navy sheet background,
  feather the glow) and drives the floating orb, the app header and the
  notification icon. Idle breathes, listening pulses, thinking sways,
  asking is amber and still, speaking bounces — after the Swift
  `BuddyView` motion in `app/Sources/OrbitClient/UI/`.
- `assets/orbit-logo.png` is the launcher/adaptive icon;
  `docs/assets/orb.png` is bundled as the hero orb.
- Colours are the desktop palette from `docs/index.html`:
  navy `#0B1425`, field `#16213D`, ink `#F1F6FF`, soft `#B9C6DA`,
  line `#2B3A5C`, pink `#FF8AD6`, cyan `#79D8F2`, amber `#FFB04A`,
  with pill buttons and field cards like the desktop app.
- Orbit is MIT-licensed (repo `LICENSE`); these assets come from the
  same repo and keep that attribution.

### Engine code ported from the repo

New `engine/` package, ported from the Python brain, not invented:

| Android | Ported from | What it does |
|---|---|---|
| `engine/InstantCommands.java` | `src/orbit/instant.py` | Instant grammar before any model: open/scroll (notches, pages, "again" within 15 s)/back/home/type/tap; tasky phrases fall through to the planner |
| `engine/HindiNormalizer.java` | `src/orbit/hindi.py` | Devanagari + Hinglish built-ins ("क्रोम खोलो", "Chrome kholo", "नीचे स्क्रॉल करो"), loan words, time/date/battery questions |
| `engine/SafetyGate.java` | `src/orbit/safety/`, `clients/core/src/safety.rs`, `protocol/README.md` | Dry-run posts nothing, guide never acts, send/delete/pay/call/message/git push ask first (amber orb), credentials refused, stop interrupts |
| `engine/MemoryStore.java` | `src/orbit/memory.py` | `memory.json` on the phone: facts, heard-word fixes, say-as, past; `remember that…`, `forget…`, `when I say X I mean Y`, `what do you remember`. Memory never changes safety rules |
| `engine/Mode.java` | `protocol/README.md` | dry-run (default) / guide / background / action modes |
| `engine/OrbState.java` + `OrbStateBus.java` | `assets/orbit-states.png`, Swift `BuddyState`/`BuddyModel` | One published orb state across app, overlay and wake-word service |
| `engine/OrbitEngine.java` | brain seam (`src/orbit/brain/`, desktop session flow) | heard-fixes → memory/time/stop → Hindi → instant → planner → safety gate → steps |

What stays brain-side for now: model planning over screenshots, provider
accounts/keys, vision grounding, routines, and the WebSocket protocol
session. The Android step list is deliberately the same shape those
return, so dry-run/guide/confirmations keep working when they plug in.

Try the ported engine: `क्रोम खोलो`, `scroll down a page`, then `again`,
`remember that I like short answers`, `what do you remember`,
`forget short answers`, `कितने बजे हैं`, `stop`.

### Wake word: "Orbit", "Hello Orbit", "Hey Orbit"

Opt-in toggle in the app, **off by default**, with a battery/privacy
explanation. When on, a foreground `WakeWordService` (persistent
notification with Stop) listens with Android `SpeechRecognizer` in a
careful restart loop with backoff, and detects `orbit`, `hello orbit`,
`hey orbit`, `orbit suno`, `hello orbit suno` (plus ऑर्बिट forms).
"Hey Orbit open YouTube" runs the trailing command; bare "Hello Orbit"
opens Orbit ready for mic input. The orb turns listening, with a short
acknowledgement tone. Stop from the toggle, the notification, Hide/Stop,
or orb long-press.

Honest limits: the MVP wake word uses Android's speech recognizer, which
may use Google's service depending on the phone; it costs battery, some
phones beep on recognizer restart, and it is **not guaranteed always-on**
like Google Assistant's privileged hotword. Roadmap: a true offline wake
word (openWakeWord / Vosk / Porcupine-style model) and the default
digital assistant role (`VoiceInteractionService`).

### One-click Dev Engine setup (in the app)

**Setup Dev Engine** panel, with live status (Termux installed? model
downloaded? VS Code :8080 / AI :8081 reachable?):

1. **Install Termux** — opens the official F-Droid page
   (`https://f-droid.org/en/packages/com.termux/`). Orbit does not bundle
   or redistribute the Termux APK; Android cannot silently install
   another app. If Termux is already installed, the button opens it.
2. **One-click setup** — copies the full Termux setup commands and opens
   Termux; you paste, review and press Enter. Orbit never silently runs
   shell commands. (Termux `RUN_COMMAND` stays a consent-gated next step:
   it needs `allow-external-apps=true` in Termux.)
3. **Download offline AI model in-app** — Android `DownloadManager`
   downloads the open-source Qwen2.5-Coder GGUF from Hugging Face
   (`bartowski/Qwen2.5-Coder-3B-Instruct-GGUF`, file
   `Qwen2.5-Coder-3B-Instruct-Q4_K_M.gguf`, 1,929,903,360 bytes ≈ 1.9 GB;
   or the 1.5B fallback, 986,048,800 bytes ≈ 0.99 GB) to
   `Downloads/Orbit/`, with notification progress and an in-app status
   button. Wi-Fi recommended. Nothing Phone 1 (8/128): 3B is the sweet
   spot, 1.5B is faster.
4. **Copy model move + start AI command** — copies
   `cp ~/storage/downloads/Orbit/<model>.gguf ~/model.gguf` +
   `~/orbit-dev/start-dev.sh ai` and opens Termux for you to run it.
   Then the Offline AI panel talks to llama.cpp on `:8081`.


## What's new in v0.3: launch-crash fix + offline AI plans actions

### Launch-crash hardening (v0.2 closed immediately on Nothing Phone 1)

Startup is now a minimal safe path: `OrbitApplication` only installs a
crash logger; `MainActivity.onCreate` guards engine/UI/orb/TTS init
separately and shows a fallback screen with the error instead of closing.
WebView is created lazily on first Preview tap (a broken WebView provider
can no longer crash launch), TTS initialises after the first frame,
network/file status checks are guarded background work, orb bitmaps were
downscaled (384→256 px), a regex flag Android does not reliably support
(`Pattern.UNICODE_CHARACTER_CLASS`) was removed from static init, and the
manual build now emits Java 8 bytecode instead of Java 17. A
**Diagnostics** section in the app shows/copies/clears the last recorded
error, so future on-device failures are diagnosable without adb.

### Offline AI plans actions and answers

Toggle **"Use offline AI for actions"** is ON by default. Instant
commands (open/scroll/back/home/type/tap, memory, time) still run with
no model. Everything else goes to `engine/AiPlanner.java`, which sends
the command (Hindi/English), mode, safety rules and a visible-screen
summary (clickable/editable labels; password contents never included) to
`http://127.0.0.1:8081/v1/chat/completions` (llama.cpp, model name field
in the app, default `qwen2.5-coder-3b-instruct`).

The model must reply with one JSON object:

```json
{"answer":"short reply in the user's language",
 "steps":[{"action":"open_app|tap_text|type_text|scroll|back|home|recents|notifications|quick_settings|press_enter|read_screen|wait|done",
            "target":"app name / visible text / scroll direction",
            "text":"text to type","reason":"short why"}]}
```

Orbit parses robustly (code fences/prose tolerated), validates every
step against an allowlist (max 8 steps), rejects unknown actions,
credentials, shell commands and arbitrary URLs from the model, and runs
the plan through `SafetyGate`: dry-run/guide show the AI plan + answer
and touch nothing; send/delete/pay/call/message/git-push ask first
(amber orb); action mode executes validated steps sequentially, stops
on the first failed step or on "stop". Questions ("screen par kya hai,
summarise karo", coding help, general asks) return the offline AI
answer in the log and by voice. If :8081 is down, Orbit says so, points
to Setup Dev Engine (`~/orbit-dev/start-dev.sh ai`), and falls back to
the rule-based plan — it never hangs or crashes the UI.

Test: start the Dev Engine AI, keep Dry-run ON, ask
`YouTube khol ke lo-fi search karo`, `screen par kya hai summarise karo`,
`ek chai shop ki landing page ka plan banao`; then Action mode with a
safe command, and `message bhejo` to see the confirmation gate.


## What works

- **Main screen** with Orbit branding, permission status, text command
  input, microphone input (Android `SpeechRecognizer`, Hindi first),
  example commands, and a log/output area.
- **Dry-run is the default.** Orbit shows its step-by-step plan and
  touches nothing until you switch dry-run off.
- **Floating orb** overlay: drag to move, tap to open Orbit,
  long-press to hide/stop.
- **Accessibility Service** that can:
  - list visible UI nodes (text / content description / bounds /
    clickable / editable) — **password contents are never read**;
  - tap by visible text, type into the focused/editable field
    (never a password field), scroll/swipe, tap coordinates;
  - press Back / Home / Recents / Notifications.
- **Hindi/English commands**, for example:
  - `open YouTube`, `WhatsApp kholo`, `Settings kholo`, `open Spotify`
    (generic open-app by launcher label)
  - `open YouTube and search lo-fi music`
  - `back`, `home`, `recent apps`, `notifications`
  - `scroll down`, `neeche scroll`, `scroll up`
  - `tap Search`, `Search dabao`, `type hello`, `hello likho`
  - `screen padho`, `read screen`, `kya dikh raha hai`
- **Safety:** commands containing send/delete/pay/buy/remove or
  bhejo/hatao (and `git push`) ask for confirmation first in action
  mode. Password fields are blocked. Hiding the orb / pressing Stop
  ends acting.
- **Spoken replies** via Android TextToSpeech (Hindi, English fallback).

## Dev Tools: the old-phone setup

The combined setup turns an old Android phone into a small dev + AI box:

| Layer | What | Where |
|---|---|---|
| Voice/orb | This Orbit app | Floating orb + Accessibility |
| Linux/dev | Termux (from F-Droid) | git, Node, Python, SSH, tmux |
| Editor | code-server (VS Code in browser) | `http://127.0.0.1:8080` |
| Website preview | Your dev server | `http://127.0.0.1:5173` |
| Local AI | llama.cpp + a GGUF model | `http://127.0.0.1:8081` |

In the app, **Dev Tools** buttons open Termux, VS Code, website preview
and local AI, and copy the setup commands. Voice/text commands work too:
`open VS Code`, `VS Code kholo`, `open Termux`, `website preview dikhao`,
`local AI kholo`, `git status`, `git push`.

**Git safety:** Orbit never silently runs shell commands. `git status` /
`git push` are copied to the clipboard and Termux is opened so you review
and run them yourself. `git push` also needs the risky-command
confirmation. A future Termux `RUN_COMMAND` integration
(`com.termux.RUN_COMMAND`, needs `allow-external-apps=true` in Termux)
must keep that explicit consent.

### Termux setup

1. Install **Termux from F-Droid** — the Play Store version is outdated.
2. Copy `scripts/termux-setup.sh` to the phone and run it in Termux,
   or tap **Copy Termux setup commands** in Orbit and paste them.
   It installs git, Node.js, Python, OpenSSH, tmux, `tur-repo`,
   `code-server` and `llama-cpp`, and creates `~/orbit-dev/start-dev.sh`.
3. Start the dev layer:

   ```bash
   ~/orbit-dev/start-dev.sh        # VS Code on 8080
   ~/orbit-dev/start-dev.sh ai     # + llama-server on 8081 (needs ~/model.gguf)
   ```

   VS Code password: `cat ~/.config/code-server/config.yaml` in Termux.
4. Website preview:

   ```bash
   cd ~/projects/your-site && npm install
   npm run dev -- --host 0.0.0.0 --port 5173
   # open http://127.0.0.1:5173  (Orbit > Dev Tools > Website Preview)
   ```

5. Git over SSH (one time):

   ```bash
   ssh-keygen -t ed25519 -C "old-phone"
   cat ~/.ssh/id_ed25519.pub   # add to GitHub > Settings > SSH and GPG keys
   git config --global user.name "Your Name"
   git config --global user.email "you@example.com"
   git clone git@github.com:USERNAME/REPOSITORY.git
   # push flow: git add . && git commit -m "message" && git push
   ```

### Battery, heat and security

- Keep the phone plugged in; limit charging to **80%** if the phone
  supports it. Local AI makes old phones hot — give it airflow.
- Disable **battery optimisation** for Termux and Orbit, and use
  `termux-wake-lock` (the start script does) so Android does not kill
  code-server/llama-server in the background.
- **Never expose code-server to the internet.** The start script binds
  it to `127.0.0.1`. For laptop access use the same Wi-Fi with care,
  or better **Tailscale** / SSH port forwarding.
- Local model size by RAM (GGUF `Q4_K_M`, context ~4096):
  - 4–6 GB RAM: 0.5B–1.5B (e.g. Qwen2.5-Coder 1.5B)
  - 8 GB RAM: 1B–3B
  - 12 GB+ RAM: 3B comfortably; 7B–8B works but slowly

## Install / test on your phone

### Option A: debug APK (fastest)

```bash
# On a computer with JDK 17 + Android SDK (platform 34, build-tools 34):
cd clients/android
gradle assembleDebug        # or open this folder in Android Studio and Run
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

No Gradle wrapper is committed yet; Android Studio will offer to create
one, or use a system Gradle 8.x. Then on the phone:

1. Open **Orbit**.
2. Tap **Enable Accessibility Service** → Installed apps → Orbit → On.
3. Tap **Allow floating orb** → allow display over other apps.
4. Tap **Show floating orb**.
5. Keep **Dry-run ON** and try `open YouTube`, `VS Code kholo`,
   `screen padho`. Check the plan in the log.
6. Turn dry-run OFF and try `open YouTube`, then `scroll down`,
   then `back`. Try a risky phrase like `message bhejo` and confirm
   Orbit asks first.
7. Dev Tools: install Termux from F-Droid, run the setup script,
   start `~/orbit-dev/start-dev.sh`, then tap **Open VS Code**.
8. v0.2 checks: the header/floating orb should be the repo glass orb and
   change state (listening/thinking/amber asking/speaking). Try
   `क्रोम खोलो`, `scroll down a page` then `again`,
   `remember that I like short answers`, `what do you remember`.
   Turn on **Wake word listening**, say "Hello Orbit", then a command;
   stop it from the notification. In **Setup Dev Engine**, check the
   status line, then download the 1.5B or 3B model on Wi-Fi and watch
   Download status.

### Option B: Android Studio

Open `clients/android` as a project, let it sync (JDK 17, compileSdk 34),
connect the phone with USB debugging, and press **Run**.

## Permissions, explained

- **Accessibility Service** — Orbit's eyes/hands: read visible UI,
  tap, type, scroll. Only on your command; password fields blocked.
  This is a powerful permission: only install Orbit builds you trust.
- **Display over other apps** — the floating orb.
- **Microphone** — voice commands via Android speech recognition.
  Note: depending on the phone, Android may send audio to Google for
  recognition; typed commands always stay on-device in this MVP.
- **Notifications / foreground service** — keeps the orb alive with a
  visible notification.
- **Internet** — reserved for the future AI provider / brain connection;
  the MVP planner itself is offline. Local dev endpoints are loopback.
- No `QUERY_ALL_PACKAGES`: generic open-app only queries launcher apps.

## Limitations (MVP)

- Rule-based planner: it understands the command shapes above, not
  arbitrary multi-step requests yet.
- Wake word is an opt-in loop over Android speech recognition (see
  v0.4 notes above): much more reliable restart/resume behaviour, but
  still battery cost, possible Google recognition service, possible
  restart beeps, not guaranteed always-on. True offline wake word and
  the default assistant role are roadmap items.
- No screenshot/vision yet; planning uses the accessibility tree.
  Games and custom-drawn apps may expose little text.
- Speech recognition quality depends on the phone's Android recognizer.
- Accessibility automation is restricted on the Play Store; this MVP is
  meant for personal sideloading first.
- Local AI quality/speed is limited by the old phone; small models help
  with snippets, they do not replace a frontier model.

## Next steps

1. **AI provider planner:** replace/augment `CommandPlanner` rules with
   Gemini/OpenRouter (API key), Ollama on a PC/old phone, or llama.cpp
   on-device (`http://127.0.0.1:8081/v1`), returning the same step list
   so dry-run and confirmations keep working.
2. **Orbit brain protocol:** add `android` to the client/brain WebSocket
   protocol (`protocol/orbit-protocol.v1.json`): `session.create`
   platform `android`, accessibility-tree elements instead of desktop
   elements, tap/swipe/type/back/home actions, dry-run default,
   confirm requests, and a client-side refusal in guide mode.
3. **Vision:** optional `MediaProjection` screenshots for screens with
   poor accessibility trees, with the same privacy rules as desktop.
4. **Wake word + conversation:** replace the recognizer loop with a true
   offline wake word (openWakeWord/Vosk/Porcupine-style), add the default
   assistant role, barge-in "stop", and Hindi/English local STT
   (whisper.cpp / Parakeet-class models).
5. **Termux RUN_COMMAND** with explicit consent for git/dev commands,
   plus a Gradle wrapper and signed release builds.

## One open-source tool: Orbit + Dev Engine

The goal is **one open-source tool** you install on the phone to run
offline AI, write code with that offline AI, and do web development
end to end — no required cloud account or API key for the core flow.
Cloud providers (Gemini/OpenRouter) remain optional later.

Honest packaging note: a single APK cannot literally bundle full
desktop VS Code + Node + Git + llama.cpp in this MVP without a much
larger native packaging effort. So this MVP is **one Orbit app + one
guided Dev Engine setup**:

- **Orbit app (this APK):** voice/orb, device control, built-in Code
  Studio editor, WebView preview, and an Offline AI panel.
- **Orbit Dev Engine (one Termux setup script):** the Linux layer with
  code-server (full VS Code in the browser, port 8080), Node/Git/SSH,
  website preview (5173) and llama.cpp offline AI (8081).

Roadmap to fold more into the APK itself: bundle llama.cpp via JNI,
JGit for Git operations, and a richer editor — in that order.

### Target device: Nothing Phone 1 (8 GB RAM / 128 GB)

- Snapdragon 778G+ with 8 GB RAM is a good fit; 128 GB storage is
  plenty for models, VS Code and projects.
- **Recommended offline coding model: Qwen2.5-Coder 3B Instruct
  Q4_K_M**, context **4096**, saved as `~/model.gguf` in Termux.
- Faster fallback: Qwen2.5-Coder 1.5B Instruct Q4_K_M.
- Expect useful snippets and small pages, not frontier-model quality;
  generation will be slower than cloud AI and the phone will warm up.

### Web development flow

1. **Create project** in Code Studio (or in Termux under `~/projects`).
2. **Ask offline AI** in the Offline AI panel
   (`http://127.0.0.1:8081/v1/chat/completions`).
3. **Insert** the response into the editor and review/edit it.
4. **Preview** instantly in the built-in WebView, or run a Vite/Node
   dev server in Termux and preview on port 5173. For full VS Code,
   open code-server on port 8080.
5. **Git:** `git add` / `git commit` / `git push` via the Termux
   bridge — Orbit copies the command and opens Termux; `git push`
   always needs confirmation and is never run silently.

## Can Orbit control the whole Android device by voice?

Near-whole-device control, yes — with the right permissions:

- **Accessibility Service** gives Orbit eyes and hands: open apps and
  Settings, tap by visible text, type, scroll/swipe, read the screen,
  and global actions: **Back, Home, Recents, Notifications,
  Quick Settings, and Lock Screen** (Android 9+).
- **Overlay permission** gives the floating orb over other apps.
- **Microphone + foreground service** give voice input and keep the
  orb alive.

Try: `open YouTube`, `Settings kholo`, `scroll down`, `back`, `home`,
`quick settings`, `phone lock karo`, `screen padho`.

What Orbit **cannot** do, by Android design:

- Bypass the lock screen, PIN/password/biometric prompts, or act
  inside banking/secure windows that block accessibility/screenshots.
- Read or type into password fields (Orbit refuses by design).
- Control apps that deliberately block accessibility services.

Roadmap, not guaranteed in this MVP: becoming the **default digital
assistant** (`VoiceInteractionService` / assistant role, like
Siri/Google Assistant home-button invocation) and a true offline
always-on wake word. Today: tap the orb, tap Speak, or opt in to the
"Hello Orbit" wake-word toggle.
Send/delete/pay/call/message actions always ask for confirmation.

### Termux CLI bridge (subscription, no API key)

Desktop Orbit pattern: agent CLIs signed in with the user's plan
(`claude auth status`, `codex login status`, `agy login --status`),
API keys stripped from the child environment, locked-down planner
mode, personal use on your own device. Android equivalent:
`scripts/orbit-cli-bridge.py` runs in Termux on 127.0.0.1:8091
behind a locally generated token. In-app: choose provider
(Claude plan / ChatGPT plan / Antigravity / none), copy setup
commands, run official CLI login in Termux/browser yourself, paste
bridge token, check status. Complex tasks then route Skill ->
plan cache -> CLI bridge -> optional local Brain -> clarifying
reply. Claude: `--tools ""`, no setting sources, no session
persistence, API-key sessions refused. Codex: `--sandbox read-only
--ephemeral`. Antigravity: status only, no planner route yet.
Honest limits: Claude Code has no official Android build (ARM64
Termux needs glibc-runner/proot workarounds); Codex in Termux has
DNS/browser login quirks. Phone verification needed.


## v2.8 macros + observe-first control

Ideas (own implementation, no copied code) from
patrickdass93/android-phone-control-skill (MIT, SKILL.md: observe-first,
doctor/lock/active-app checks, find-text/tap-text, re-observe after
actions, screen text is untrusted) and MacroDroid (macrodroid.com /
Play listing: trigger -> actions -> constraints, variables, macros).

- Voice macros: `macro banao morning: volume kam karo; torch off karo`,
  `morning macro chalao`, `macro list dikhao`, `morning macro delete karo`.
  Constraints: `sirf charging par`, `sirf wifi par`, `battery 20 se upar`.
  Variables: `{battery}`, `{time}`, `{wifi}`.
- Observe-first skills: `phone check karo` / `battery kitni hai`
  (battery, charging, Wi-Fi, foreground, mode), `screen par Search hai kya`
  (find label + bounds, no tap).
- Android context pack updated with observe-first loop + macro model.
