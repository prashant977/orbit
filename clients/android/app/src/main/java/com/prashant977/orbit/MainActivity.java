package com.prashant977.orbit;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.provider.Settings;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.text.InputType;
import android.text.method.PasswordTransformationMethod;
import android.text.TextUtils;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.FrameLayout;
import android.widget.Toast;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.prashant977.orbit.engine.AiPlanner;
import com.prashant977.orbit.engine.AppHandoff;
import com.prashant977.orbit.engine.CliBridge;
import com.prashant977.orbit.engine.ConversationContext;
import com.prashant977.orbit.engine.TaskQueue;
import com.prashant977.orbit.engine.Mode;
import com.prashant977.orbit.engine.OrbitEngine;
import com.prashant977.orbit.engine.OrbState;
import com.prashant977.orbit.engine.OrbStateBus;
import com.prashant977.orbit.engine.SafetyGate;
import com.prashant977.orbit.engine.RecognizerBackoff;
import com.prashant977.orbit.engine.TaskTrace;
import com.prashant977.orbit.engine.PlanCache;
import com.prashant977.orbit.engine.SkillRouter;
import com.prashant977.orbit.engine.ListeningDiagnostics;
import com.prashant977.orbit.engine.ListeningStateMachine;
import com.prashant977.orbit.engine.DispatchRouter;
import com.prashant977.orbit.engine.ExecutorPolicy;
import com.prashant977.orbit.engine.IntentParser;
import com.prashant977.orbit.engine.PerformanceBudget;
import com.prashant977.orbit.engine.Verifier;
import com.prashant977.orbit.engine.PostWakeFlow;

/**
 * Orbit Android MVP home screen.
 *
 * Voice/orb assistant (v2.0). Code Studio/VS Code deferred to a later
 * phase; Termux only hosts the tiny Orbit Brain (llama.cpp). Dry-run is the default: Orbit shows its plan and touches
 * nothing until the user deliberately switches to action mode.
 */
public class MainActivity extends Activity {

    // Desktop Orbit palette (docs/index.html): navy, field, ink, soft,
    // line, pink, cyan, amber. The orb art is the repo's own state sheet.
    static final int NAVY = Color.rgb(11, 20, 37);
    static final int DEEP = Color.rgb(7, 13, 25);
    static final int FIELD = Color.rgb(22, 33, 61);
    static final int INK = Color.rgb(241, 246, 255);
    static final int SOFT = Color.rgb(185, 198, 218);
    static final int LINE = Color.rgb(43, 58, 92);
    static final int PINK = Color.rgb(255, 138, 214);
    static final int CYAN = Color.rgb(121, 216, 242);
    static final int AMBER = Color.rgb(255, 176, 74);

    private ImageView orbView;
    private TextView orbStateView;
    private TextView setupStatusView;
    private TextView wakeStatusView;
    private TextView voskStatusView;
    private TextView modeBannerView;
    private TextView setupGateView;
    private Button accessibilityChip;
    private Button alwaysListeningChip;
    private Button modeChip;
    private VoskSessionEngine voskSessionEngine;
    private boolean voskSessionActive;
    private boolean voskSessionTried;
    private TextView listeningDiagView;
    private TextView heardLiveView;
    private TextView wakeCalibrationView;
    private TextView wakeSensitivityLabel;
    private SeekBar wakeSensitivitySeek;
    private Switch wakeRequirePhraseSwitch;
    private VoskWakeEngine calibrationEngine;
    private boolean wakeCalibrationActive;
    private int wakeCalibrationWakes;
    private String wakeCalibrationHeard = "";
    private boolean micTestActive;
    private long micTestStartedAt;
    private String micTestHeard = "";
    private int pendingMicAction; // 1 speak 3 wake 4 session 5 mic-test
    private String sessionLanguage = "hi-IN"; // v0.1 working default
    private volatile long speechBeganAt;
    private volatile String lastSessionPartial = "";
    // v2.7 confident partial dispatch: a complete skill heard in a
    // live partial runs without waiting for a final that may never
    // arrive (video: "क्रोम ओपन करो" heard, nothing executed).
    private final com.prashant977.orbit.engine.PartialDispatch
            partialDispatch =
            new com.prashant977.orbit.engine.PartialDispatch();
    private Runnable partialSilenceRunnable;
    private volatile int speechNoFinalCount;
    private int sessionNoMatchCount;
    private boolean listenAfterTask;
    private long lastDispatchAt;
    private String lastDispatchText = "";
    private TextView orbSizeLabel;
    private SeekBar orbSizeSeek;
    private Switch captionsSwitch;
    private Switch wakeSwitch;
    private Switch guideSwitch;
    private Switch aiSwitch;
    private EditText aiModelInput; // Fast Planner model
    private Switch fastModeSwitch;
    private TextView perfView;
    private TextView selfTestView;
    private volatile long taskPlanMs = -1;
    private volatile long taskExecStartedAt;
    private volatile String lastTiming = "Timing: no task yet";
    private volatile String lastRoute = "—";
    private EditText aiEndpointInput;
    private EditText aiTimeoutInput;
    private TextView aiStatusView;
    private TextView traceView;
    private TextView lastAiView;
    private Button cancelTaskButton;
    private TextView lastErrorView;
    private boolean suppressWakeListener;
    private OrbitEngine engine;
    private volatile int executionGeneration;
    private long modelDownloadId = -1;
    private boolean modelDownloadLarge = true;
    // ---- Ambient session (no call screen) ----
    // "Hey Orbit" opens a session: floating orb state + this panel/log.
    // Follow-ups need no wake word inside the session window; barge-in
    // stops TTS and listens; a task queue + context window carry a
    // series of assigned tasks across turns and interruptions.
    private View mainScrollView;
    private TextView sessionStatusView;
    private TextView queueView;
    private TextView contextView;
    private TextView transcriptView;
    private Button sessionMuteButton;
    private Button sessionSpeakerButton;
    private boolean sessionActive;
    private boolean sessionMuted;
    private boolean sessionSpeakerOn = true;
    private boolean sessionSpeaking;
    private boolean bargeListenOnly;
    private long sessionStartedAt;
    private long lastInteractionAt;
    private int sessionWindowSeconds = 90;
    private int sessionListenFailures;
    private String currentSpokenText = "";
    private final android.os.Handler sessionHandler =
            new android.os.Handler(android.os.Looper.getMainLooper());
    private final java.util.List<String> sessionTurns = new ArrayList<>();
    private AudioFocusRequest sessionAudioFocus;
    private int previousAudioMode = AudioManager.MODE_NORMAL;
    private ConversationContext conversationContext;
    private final TaskQueue taskQueue = new TaskQueue();
    private boolean taskRunning;
    private volatile Thread activeWorkerThread;
    private volatile int activeTaskGeneration;
    private volatile long taskStartedAt;
    private volatile String taskPhase = "";
    private volatile long taskDeadlineAt;
    private volatile int taskDeadlineGeneration;
    private TaskQueue.Item taskDeadlineItem;
    private OrbitEngine.Result taskTimeoutFallback;
    private String taskTimeoutCommand = "";
    private Mode taskTimeoutMode = Mode.DRY_RUN;
    // v0.8 AI-planned execution: context for failure -> AI replan loop.
    private volatile String replanCommand = "";
    private volatile Mode replanMode = Mode.DRY_RUN;
    private volatile boolean replanAiEnabled;
    private volatile int replanAttempts;
    private final Runnable taskHeartbeatRunnable = new Runnable() {
        @Override public void run() {
            if (!taskRunning) return;
            long elapsed = elapsedTaskSeconds();
            if (sessionStatusView != null) {
                sessionStatusView.setText("Session: Thinking… " + elapsed + "s"
                        + "\nPhase: " + taskPhase
                        + "\nCurrent task: " + (taskQueue.current() == null
                                ? "—" : taskQueue.current().text)
                        + "\nOrb tap / Cancel button = turant cancel");
                sessionStatusView.setTextColor(CYAN);
            }
            if (elapsed > 0 && elapsed % 10 == 0) {
                TaskTrace.logCoalesced("heartbeat", "heartbeat phase=" + taskPhase
                        + " elapsed=" + elapsed + "s");
                refreshTraceView();
                log("AI/task soch raha hai… " + elapsed
                        + "s (cancel ke liye orb tap karo)");
            }
            sessionHandler.postDelayed(this, 1000);
        }
    };
    private final Runnable taskWatchdogRunnable = new Runnable() {
        @Override public void run() {
        if (!taskRunning) return;
        if (taskDeadlineGeneration != executionGeneration) return;
        TaskQueue.Item current = taskQueue.current();
        if (current == null || current != taskDeadlineItem) return;
        if (taskQueue.isPaused()) {
            taskDeadlineAt = System.currentTimeMillis() + 10_000;
            sessionHandler.postDelayed(this, 5000);
            return;
        }
        long overdue = System.currentTimeMillis() - taskDeadlineAt;
        if (overdue < 0) {
            sessionHandler.postDelayed(this,
                    Math.min(5000, -overdue + 50));
            return;
        }
        trace("WATCHDOG timeout phase=" + taskPhase
                + " elapsed=" + elapsedTaskSeconds() + "s");
        if (taskTimeoutFallback != null) {
            OrbitEngine.Result fallback = taskTimeoutFallback;
            String command = taskTimeoutCommand;
            Mode mode = taskTimeoutMode;
            taskTimeoutFallback = null;
            AiPlanner.cancelActive();
            executionGeneration++;
            activeTaskGeneration = executionGeneration;
            taskPhase = "AI timeout — rule fallback";
            log("Offline AI timeout. Rule-based plan se aage badh raha hun.");
            speak("AI slow hai. Rule plan use kar raha hun.");
            handleResult(fallback, command, mode, "", false);
            return;
        }
        TaskQueue.Item item = current;
        cancelCurrentTaskInternal("watchdog timeout " + taskPhase, false);
        String result = "Timeout: " + taskPhase + " "
                + elapsedTaskSeconds() + "s me complete nahi hua. Cancel kar diya.";
        log("Orbit: " + result);
        addTranscript("Orbit", result);
        noteOrbitTurn(result);
        speak(result);
        finishCurrentTask(item, false, result);
        }
    };
    private AlertDialog confirmationDialog;
    private boolean activityForeground;
    private long recognizerStartedAt;
    private long lastSetupCheckAt;
    private long speakingStartedAt;
    private final Runnable sessionTimeoutRunnable = () -> {
        if (!sessionActive || taskRunning || sessionSpeaking) {
            scheduleSessionTimeout();
            return;
        }
        long idleMs = System.currentTimeMillis() - lastInteractionAt;
        if (idleMs >= sessionWindowSeconds * 1000L) {
            log("Session window khatam. Wake word se dobara bulao: \"Hey Orbit\".");
            endSession(false);
        } else {
            scheduleSessionTimeout();
        }
    };

    /** Queue watchdog (v1.1): a stale Thinking task must never block
     *  every later heard command forever. */
    private final Runnable queueWatchdogRunnable = new Runnable() {
        @Override public void run() {
            try { checkStaleTask(); } catch (Throwable ignored) {}
            sessionHandler.postDelayed(this, 5_000);
        }
    };

    private final OrbStateBus.Listener orbListener = state -> {
        if (orbView != null) orbView.setImageResource(state.drawableRes);
        if (orbStateView != null) {
            orbStateView.setText(state == OrbState.IDLE
                    ? (sessionActive ? "Session active — bolo, sun raha hun"
                            : "Idle — say Hey Orbit or tap Speak")
                    : state.label);
            orbStateView.setTextColor(state == OrbState.ASKING ? AMBER : SOFT);
        }
        refreshSessionPanel();
    };
    private TextView statusView;
    private TextView logView;
    private EditText commandInput;
    private Switch dryRunSwitch;
    private SpeechRecognizer speechRecognizer;
    private TextToSpeech tts;
    private boolean ttsReady;
    private Button errorToggleButton;
    private boolean showFullError;
    // v0.9 recognizer backoff state (error-11 tight-loop fix).
    private int consecutiveRecognizerErrors;
    private int consecutiveServerErrors;
    private long recognizerCycleStartedAt;
    private boolean bargePausedForSpeech;
    private boolean bargePauseLogged;
    private Runnable recognizerRestartRunnable;
    private boolean recognizerActive;
    // v2.5 post-wake turn state (see engine/PostWakeFlow).
    private final PostWakeFlow postWake = new PostWakeFlow();
    private int currentUtteranceGen = -1;
    private boolean pendingListenAfterSpeech;
    private boolean awaitingPostWakeCommand;
    private long lastRecognizerCancelAt;
    private volatile long lastPartialAtMs;

    private static final Map<String, String> KNOWN_APPS = new HashMap<>();
    static {
        KNOWN_APPS.put("youtube", "com.google.android.youtube");
        KNOWN_APPS.put("whatsapp", "com.whatsapp");
        KNOWN_APPS.put("settings", "com.android.settings");
        KNOWN_APPS.put("chrome", "com.android.chrome");
        KNOWN_APPS.put("maps", "com.google.android.apps.maps");
        KNOWN_APPS.put("google maps", "com.google.android.apps.maps");
        KNOWN_APPS.put("gmail", "com.google.android.gm");
        KNOWN_APPS.put("play store", "com.android.vending");
        KNOWN_APPS.put("termux", "com.termux");
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // Crash-safe startup: minimal path first, heavy/optional features
        // (WebView, TTS, network status checks) are lazy and guarded, so a
        // broken optional component can never stop Orbit from opening.
        try { CrashLog.install(this); } catch (Throwable ignored) {}
        try {
            engine = new OrbitEngine(getFilesDir());
        } catch (Throwable t) {
            CrashLog.record(this, "engine init", t);
            engine = null;
        }
        try {
            conversationContext = new ConversationContext(getFilesDir());
        } catch (Throwable t) {
            CrashLog.record(this, "context init", t);
        }
        try {
            modelDownloadId = OrbitPrefs.get(this)
                    .getLong(OrbitPrefs.KEY_MODEL_DOWNLOAD_ID, -1);
            modelDownloadLarge = OrbitPrefs.get(this)
                    .getBoolean(OrbitPrefs.KEY_MODEL_DOWNLOAD_LARGE, true);
        } catch (Throwable ignored) {}
        try {
            buildUi();
        } catch (Throwable t) {
            CrashLog.record(this, "buildUi", t);
            showFallbackUi(t);
            return;
        }
        try {
            OrbStateBus.addListener(orbListener);
            orbListener.onOrbState(OrbStateBus.current());
        } catch (Throwable t) {
            CrashLog.record(this, "orb state", t);
        }
        // TTS is optional: initialise after first frame, never block launch.
        try {
            new android.os.Handler(android.os.Looper.getMainLooper())
                    .postDelayed(() -> { try { initTts(); } catch (Throwable t) {
                        CrashLog.record(this, "tts init", t); } }, 900);
        } catch (Throwable ignored) {}
        try { handleWakeIntent(getIntent()); } catch (Throwable t) {
            CrashLog.record(this, "wake intent", t);
        }
        log("Orbit ready. Mode=" + currentMode().wireName
                + ("action".equals(currentMode().wireName)
                        ? " — task sach me hoga."
                        : " — sirf plan dikhega, task NAHI hoga. "
                                + "Upar ACTION chip tap karo."));
        log(OrbitPrefs.aiEnabled(this)
                ? "Offline AI planning ON: search/volume/compound commands "
                        + "LOCAL AI plan karega (Sending to local AI log dikhega)."
                : "Offline AI planning OFF hai: AI ko instruction nahi jayegi, "
                        + "rule fallback chalega. Toggle ON karo AI planning ke liye.");
        String lastError = CrashLog.read(this);
        if (!lastError.isEmpty()) {
            log("Last recorded error: " + humanErrorSummary(lastError)
                    + " (Diagnostics me details hai)");
        }
    }

    /** Last-resort screen if the full UI fails to build. */
    private void showFallbackUi(Throwable error) {
        try {
            TextView tv = new TextView(this);
            tv.setTextColor(INK);
            tv.setBackgroundColor(NAVY);
            tv.setPadding(dp(24), dp(24), dp(24), dp(24));
            tv.setText("Orbit could not build its full screen, but it is alive.\n\n"
                    + "Error: " + error + "\n\n"
                    + "Please screenshot this and send it to the developer. "
                    + "Full log is saved in the app (Diagnostics).");
            setContentView(tv);
        } catch (Throwable ignored) {}
    }

    @Override
    protected void onResume() {
        super.onResume();
        activityForeground = true;
        try { refreshStatus(); } catch (Throwable t) {
            CrashLog.record(this, "refreshStatus", t);
        }
        try { refreshSetupStatus(); } catch (Throwable t) {
            CrashLog.record(this, "refreshSetupStatus", t);
        }
        if (wakeSwitch != null) {
            suppressWakeListener = true;
            try { wakeSwitch.setChecked(WakeWordService.isRunning()
                    || OrbitPrefs.wakeEnabled(this)); }
            finally { suppressWakeListener = false; }
        }
        // Always Listening: if the user enabled it once, keep it alive
        // across app switches / screen-on without asking again.
        if (!sessionActive && !taskRunning && OrbitPrefs.wakeEnabled(this)
                && !OrbitPrefs.alwaysPaused(this)
                && checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                        == PackageManager.PERMISSION_GRANTED) {
            try {
                Intent intent = new Intent(this, WakeWordService.class)
                        .setAction(WakeWordService.ACTION_RESUME);
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent);
                else startService(intent);
            } catch (Exception ignored) {}
        }
        refreshWakeStatus();
        refreshModeBanner();
        refreshListeningDiagnostics();
        sessionHandler.removeCallbacks(queueWatchdogRunnable);
        sessionHandler.postDelayed(queueWatchdogRunnable, 5_000);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode,
                                           String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        boolean granted = grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED;
        trace("mic permission result code=" + requestCode + " granted=" + granted);
        if (!granted) {
            log("Microphone permission nahi mili — Orbit sun nahi sakta. "
                    + "Settings > Apps > Orbit > Permissions > Microphone > Allow karo, "
                    + "ya neeche type karke command do.");
            refreshListeningDiagnostics();
            return;
        }
        // v1.1: granting permission immediately resumes what the user
        // tapped (previously nothing happened and it looked deaf).
        int action = pendingMicAction;
        pendingMicAction = 0;
        if (action == 3 || requestCode == 3) {
            if (wakeSwitch != null) {
                suppressWakeListener = true;
                wakeSwitch.setChecked(true);
                suppressWakeListener = false;
            }
            startWakeWord();
        } else if (action == 5) {
            startMicTest();
        } else {
            startSession(true);
        }
        refreshListeningDiagnostics();
    }

    @Override
    protected void onPause() {
        activityForeground = false;
        super.onPause();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleWakeIntent(intent);
    }

    /** Wake word heard: start/continue the ambient session. */
    private void handleWakeIntent(Intent intent) {
        if (intent == null) return;
        String command = intent.getStringExtra(WakeWordService.EXTRA_COMMAND);
        boolean startMic = intent.getBooleanExtra(WakeWordService.EXTRA_START_MIC, false);
        boolean startSession = intent.getBooleanExtra(
                WakeWordService.EXTRA_START_SESSION, false);
        boolean interrupt = intent.getBooleanExtra(EXTRA_INTERRUPT, false);
        intent.removeExtra(WakeWordService.EXTRA_COMMAND);
        intent.removeExtra(WakeWordService.EXTRA_START_MIC);
        intent.removeExtra(WakeWordService.EXTRA_START_SESSION);
        intent.removeExtra(EXTRA_INTERRUPT);
        if (interrupt) { onOrbTapped(); return; }
        if (command != null && !command.trim().isEmpty()) {
            if (commandInput != null) commandInput.setText(command);
            postWake.beginWake();
            postWakeStage(PostWakeFlow.Stage.WAKE,
                    "wake + command suna");
            startSession(false);
            dispatchHeard("wake-word", command);
        } else if (startSession || startMic) {
            log("Heard: \"Hey Orbit\" (wake only, no trailing command) — "
                    + "session listening start kar raha hun, ab command bolo.");
            addTranscript("You", "Hey Orbit");
            startSession(true);
        }
    }

    public static final String EXTRA_INTERRUPT = "orbit_interrupt";

    /** Tap orb: immediate feedback; cancel thinking task, else barge-in/listen. */
    private void onOrbTapped() {
        trace("orb tap taskRunning=" + taskRunning + " speaking=" + sessionSpeaking
                + " phase=" + taskPhase);
        toast(taskRunning && !sessionSpeaking
                ? "Orbit: current task cancel kar raha hun…"
                : "Orbit: sun raha hun…");
        touchSession();
        if (taskRunning && !sessionSpeaking) {
            cancelCurrentTask("orb tap cancel");
            return;
        }
        if (sessionSpeaking) {
            interruptSpeaking();
            log("Interrupted. Haan, sun raha hun — bolo.");
            startSessionListening();
            return;
        }
        sessionMuted = false; // orb tap always means "sunao/suno"
        touchSession();
        if (!sessionActive) startSession(true);
        else startSessionListening();
    }

    @Override
    protected void onDestroy() {
        sessionActive = false;
        postWake.invalidateUtterance();
        // Never leave the yielded wake service deaf if the activity
        // dies mid-session: hand the mic back to wake listening.
        if (OrbitPrefs.wakeEnabled(this)
                && !OrbitPrefs.alwaysPaused(this)) {
            try {
                Intent resume = new Intent(this, WakeWordService.class)
                        .setAction(WakeWordService.ACTION_RESUME);
                if (Build.VERSION.SDK_INT >= 26) {
                    startForegroundService(resume);
                } else startService(resume);
            } catch (Exception ignored) {}
        }
        try { AiPlanner.cancelActive(); } catch (Exception ignored) {}
        Thread worker = activeWorkerThread;
        if (worker != null) worker.interrupt();
        sessionHandler.removeCallbacksAndMessages(null);
        OrbStateBus.removeListener(orbListener);
        if (speechRecognizer != null) speechRecognizer.destroy();
        if (tts != null) tts.shutdown();
        super.onDestroy();
    }

    // --------------------------------------------------------------------- UI

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(24), dp(20), dp(24));
        root.setBackgroundColor(NAVY);
        scroll.addView(root);
        mainScrollView = scroll;

        // Hero: the repo orb itself, like the desktop landing page.
        LinearLayout hero = new LinearLayout(this);
        hero.setOrientation(LinearLayout.HORIZONTAL);
        hero.setGravity(android.view.Gravity.CENTER_VERTICAL);
        orbView = new ImageView(this);
        orbView.setImageResource(R.drawable.orb_idle);
        orbView.setContentDescription("Orbit orb — tap to interrupt and talk");
        orbView.setOnClickListener(v -> onOrbTapped());
        orbView.setLayoutParams(new LinearLayout.LayoutParams(dp(92), dp(92)));
        hero.addView(orbView);
        LinearLayout heroText = new LinearLayout(this);
        heroText.setOrientation(LinearLayout.VERTICAL);
        heroText.setPadding(dp(14), 0, 0, 0);
        TextView title = text("Orbit", 34, INK);
        title.setTypeface(android.graphics.Typeface.create("sans", android.graphics.Typeface.BOLD));
        heroText.addView(title);
        heroText.addView(text("Talk to your phone. It does the work.",
                15, SOFT));
        orbStateView = text("Idle", 14, CYAN);
        heroText.addView(orbStateView);
        hero.addView(heroText);
        root.addView(hero);
        root.addView(text("Hindi/English voice assistant + offline AI dev tools. "
                + "Dry-run first, asks before risky steps.", 13, SOFT));

        // Prominent mode banner (v1.1): user must always know whether
        // Orbit will touch the phone or only show a plan.
        modeBannerView = text("", 15, AMBER);
        modeBannerView.setPadding(dp(12), dp(10), dp(12), dp(10));
        root.addView(modeBannerView);
        // Setup gate (v2.6): three big chips for the states that
        // decide whether a heard task can execute at all. Video
        // evidence: Accessibility OFF + Always Listening OFF +
        // Dry-run ON while listening — user could not tell.
        setupGateView = text("", 14, AMBER);
        setupGateView.setPadding(dp(12), dp(8), dp(12), dp(8));
        root.addView(setupGateView);
        accessibilityChip = button("", v -> startActivity(
                new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        root.addView(accessibilityChip);
        alwaysListeningChip = button("", v -> {
            if (WakeWordService.isRunning()
                    || OrbitPrefs.wakeEnabled(this)) {
                stopWakeWord();
                if (wakeSwitch != null) {
                    suppressWakeListener = true;
                    wakeSwitch.setChecked(false);
                    suppressWakeListener = false;
                }
            } else {
                startWakeWord();
                if (wakeSwitch != null) {
                    suppressWakeListener = true;
                    wakeSwitch.setChecked(true);
                    suppressWakeListener = false;
                }
            }
            refreshSetupGate();
        });
        root.addView(alwaysListeningChip);
        modeChip = button("", v -> {
            // One tap to ACTION: dry-run + guide off, persisted.
            OrbitPrefs.setMode(this, "action");
            if (dryRunSwitch != null) dryRunSwitch.setChecked(false);
            if (guideSwitch != null) guideSwitch.setChecked(false);
            log("ACTION mode ON — ab task sach me execute hoga.");
            refreshModeBanner();
            refreshStatus();
            refreshSetupGate();
        });
        root.addView(modeChip);
        statusView = text("", 14, INK);
        statusView.setPadding(0, dp(14), 0, dp(8));
        root.addView(statusView);

        root.addView(section("1. Permissions"));
        root.addView(button("Enable Accessibility Service", v ->
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))));
        root.addView(button("Allow floating orb (overlay)", v -> {
            Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            startActivity(intent);
        }));
        root.addView(button("Show floating orb", v -> {
            if (!Settings.canDrawOverlays(this)) {
                toast("Pehle overlay permission do.");
                return;
            }
            if (Build.VERSION.SDK_INT >= 33
                    && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 2);
            }
            startService(new Intent(this, OverlayService.class));
            log("Orb shown. Drag to move, tap to open Orbit, long-press to hide.");
        }));
        root.addView(button("Hide floating orb / Stop", v -> {
            cancelCurrentTaskInternal("hide/stop", false);
            taskQueue.cancelAll();
            taskRunning = false;
            endSession(false);
            stopService(new Intent(this, OverlayService.class));
            stopWakeWord();
            if (wakeSwitch != null) {
                suppressWakeListener = true;
                wakeSwitch.setChecked(false);
                suppressWakeListener = false;
            }
            OrbStateBus.set(OrbState.IDLE);
            log("Orb hidden. Orbit stopped acting and wake word is OFF.");
        }));

        // Orb size: slider + presets, persisted, applied live to overlay.
        orbSizeLabel = text("", 13, SOFT);
        root.addView(orbSizeLabel);
        orbSizeSeek = new SeekBar(this);
        orbSizeSeek.setMax(OrbitPrefs.ORB_SIZE_MAX_DP - OrbitPrefs.ORB_SIZE_MIN_DP);
        orbSizeSeek.setProgress(OrbitPrefs.orbSizeDp(this) - OrbitPrefs.ORB_SIZE_MIN_DP);
        orbSizeSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (fromUser) setOrbSize(OrbitPrefs.ORB_SIZE_MIN_DP + progress, false);
            }
            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {
                setOrbSize(OrbitPrefs.orbSizeDp(MainActivity.this), true);
            }
        });
        root.addView(orbSizeSeek);
        LinearLayout orbSizeRow = new LinearLayout(this);
        orbSizeRow.setOrientation(LinearLayout.HORIZONTAL);
        int[] orbSizes = {48, 60, 84, 120};
        String[] orbSizeNames = {"S 48", "M 60", "L 84", "XL 120"};
        for (int i = 0; i < orbSizes.length; i++) {
            final int sizeDp = orbSizes[i];
            Button b = button(orbSizeNames[i], v -> setOrbSize(sizeDp, true));
            b.setTextSize(12);
            b.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
            orbSizeRow.addView(b);
        }
        root.addView(orbSizeRow);
        updateOrbSizeLabel();
        captionsSwitch = new Switch(this);
        captionsSwitch.setText("Orb captions / text bubble (voice: text dikhao / text band karo)");
        captionsSwitch.setTextColor(INK);
        captionsSwitch.setChecked(OrbitPrefs.captionsEnabled(this));
        captionsSwitch.setOnCheckedChangeListener((b, checked) -> {
            OrbitPrefs.setCaptionsEnabled(this, checked);
            if (checked) {
                showOrbCaption("Orbit: captions ON");
                log("Orb captions ON.");
            } else {
                try {
                    startService(new Intent(this, OverlayService.class)
                            .setAction(OverlayService.ACTION_CAPTIONS_OFF));
                } catch (Exception ignored) {}
                log("Orb captions OFF. Bolo \"text dikhao\" dobara ON karne ke liye.");
            }
        });
        root.addView(captionsSwitch);

        root.addView(section("Ambient Session — “Hey Orbit”"));
        root.addView(text("Koi call screen nahi. \"Hey Orbit\" bolo, Orbit "
                + "sunega, kaam karega, bolega — aur bolte hue tum bolo to "
                + "ruk kar tumhe sunega. Ek saath series of tasks de sakte ho; "
                + "context yaad rahega, follow-up ke liye wake word dobara "
                + "nahi bolna padega (session window tak).", 12, SOFT));
        sessionStatusView = text("Session: idle", 14, CYAN);
        root.addView(sessionStatusView);
        queueView = text("Task queue: empty", 13, INK);
        queueView.setTextIsSelectable(true);
        root.addView(queueView);
        contextView = text("Context: —", 12, SOFT);
        contextView.setTextIsSelectable(true);
        root.addView(contextView);
        transcriptView = text("", 13, Color.rgb(220, 240, 255));
        transcriptView.setTextIsSelectable(true);
        root.addView(transcriptView);
        LinearLayout sessionRow = new LinearLayout(this);
        sessionRow.setOrientation(LinearLayout.HORIZONTAL);
        Button listenBtn = button("🎤 Bolo / Listen", v -> {
            sessionMuted = false; // explicit tap always unmutes
            touchSession();
            if (!sessionActive) startSession(true);
            else startSessionListening();
        });
        sessionMuteButton = button("Mute", v -> toggleSessionMute());
        sessionSpeakerButton = button("Speaker on", v -> toggleSessionSpeaker());
        for (Button b : new Button[]{listenBtn, sessionMuteButton, sessionSpeakerButton}) {
            b.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
            sessionRow.addView(b);
        }
        root.addView(sessionRow);
        LinearLayout sessionRow2 = new LinearLayout(this);
        sessionRow2.setOrientation(LinearLayout.HORIZONTAL);
        Button pauseBtn = button("⏸ Pause tasks", v -> pauseQueue(true));
        Button resumeBtn = button("▶ Continue", v -> resumeQueue());
        Button stopBtn = button("⏹ Stop session", v -> endSession(true));
        for (Button b : new Button[]{pauseBtn, resumeBtn, stopBtn}) {
            b.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
            sessionRow2.addView(b);
        }
        root.addView(sessionRow2);
        cancelTaskButton = button("✕ Cancel current task (AI/task turant roko)",
                v -> cancelCurrentTask("cancel button"));
        root.addView(cancelTaskButton);
        LinearLayout windowRow = new LinearLayout(this);
        windowRow.setOrientation(LinearLayout.HORIZONTAL);
        for (int secs : new int[]{60, 90, 180}) {
            Button b = button("Follow-up " + secs + "s", v -> {
                sessionWindowSeconds = secs;
                log("Session follow-up window: " + secs + " seconds.");
                touchSession();
                refreshSessionPanel();
            });
            b.setTextSize(12);
            b.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
            windowRow.addView(b);
        }
        root.addView(windowRow);
        root.addView(button("Clear context", v -> {
            if (conversationContext != null) conversationContext.clear();
            sessionTurns.clear();
            log("Context clear kar diya.");
            refreshSessionPanel();
        }));

        root.addView(section("Always Listening — “Hello Orbit”"));
        wakeSwitch = new Switch(this);
        wakeSwitch.setText("Always Listening (Orbit / Hello Orbit / Hey Orbit)");
        wakeSwitch.setTextColor(INK);
        wakeSwitch.setChecked(false); // opt-in, off by default
        wakeSwitch.setOnCheckedChangeListener((b, checked) -> {
            if (suppressWakeListener) return;
            if (checked) startWakeWord(); else stopWakeWord();
        });
        root.addView(wakeSwitch);
        root.addView(text("v2.1: wake word ab Vosk OFFLINE engine se sunta hai "
                + "(grammar: Orbit / Hey Orbit / Hello Orbit / Hi Orbit / "
                + "Orbit suno). Pehle neeche Vosk model download karo (36 MB, "
                + "ek baar), phir Always Listening ON karo. Model ke bina wake "
                + "word purane SpeechRecognizer fallback par rahega jo is phone "
                + "par unreliable hai — orb tap / Bolo tab bhi kaam karega. "
                + "Audio bilkul phone par rehta hai, Google service nahi. "
                + "Notification me Pause/Stop hai; \"stop listening\" bolne se "
                + "pause ho jayega. Battery: offline wake mic hamesha ready "
                + "rakhta hai, kuch battery lagegi; Battery Saver/low battery "
                + "par auto-pause option neeche hai.",
                12, SOFT));
        voskStatusView = text(VoskWakeEngine.modelStatus(this), 12, CYAN);
        voskStatusView.setTextIsSelectable(true);
        root.addView(voskStatusView);
        root.addView(button("⬇ Download Vosk wake model (offline, ek baar)", v -> {
            if (voskStatusView != null) {
                voskStatusView.setText("Downloading Vosk model…");
            }
            VoskModelDownloader.download(this, new VoskModelDownloader.Callback() {
                @Override public void onProgress(int percent, String note) {
                    if (voskStatusView != null) voskStatusView.setText(note);
                }
                @Override public void onDone(String note) {
                    if (voskStatusView != null) {
                        voskStatusView.setText(note + "\n"
                                + VoskWakeEngine.modelStatus(MainActivity.this));
                    }
                    log(note);
                    toast(note);
                    if (OrbitPrefs.wakeEnabled(MainActivity.this)) {
                        startWakeWord();
                    }
                }
                @Override public void onError(String message) {
                    if (voskStatusView != null) {
                        voskStatusView.setText(message + "\n"
                                + VoskWakeEngine.modelStatus(MainActivity.this));
                    }
                    log(message);
                }
            });
        }));
        root.addView(button("Wake model: Indian English 36 MB (recommended)", v -> {
            OrbitPrefs.setVoskModel(this,
                    com.prashant977.orbit.engine.VoskWakeGrammar.MODEL_EN_IN);
            refreshWakeStatus();
            log("Vosk wake model: Indian English. Download karke Always Listening ON karo.");
        }));
        root.addView(button("Wake model: Hindi 42 MB (ऑर्बिट सुनो)", v -> {
            OrbitPrefs.setVoskModel(this,
                    com.prashant977.orbit.engine.VoskWakeGrammar.MODEL_HI);
            refreshWakeStatus();
            log("Vosk wake model: Hindi. Download karke Always Listening ON karo.");
        }));
        Switch pauseScreenOff = new Switch(this);
        pauseScreenOff.setText("Pause wake listening when screen is OFF (battery)");
        pauseScreenOff.setTextColor(INK);
        pauseScreenOff.setChecked(OrbitPrefs.wakePauseScreenOff(this));
        pauseScreenOff.setOnCheckedChangeListener((b, checked) -> {
            OrbitPrefs.setWakePauseScreenOff(this, checked);
            log(checked ? "Screen OFF par wake pause hoga (battery bachegi)."
                    : "Screen OFF par bhi wake sunega (zyada battery).");
        });
        root.addView(pauseScreenOff);
        Switch pauseLowBattery = new Switch(this);
        pauseLowBattery.setText("Pause wake on Battery Saver / battery ≤15%");
        pauseLowBattery.setTextColor(INK);
        pauseLowBattery.setChecked(OrbitPrefs.wakePauseLowBattery(this));
        pauseLowBattery.setOnCheckedChangeListener((b, checked) -> {
            OrbitPrefs.setWakePauseLowBattery(this, checked);
            log(checked ? "Low battery/Battery Saver par wake auto-pause ON."
                    : "Low battery par bhi wake chalega.");
        });
        root.addView(pauseLowBattery);
        wakeStatusView = text(WakeWordService.statusLine(), 12, CYAN);
        wakeStatusView.setTextIsSelectable(true);
        root.addView(wakeStatusView);
        root.addView(button("Refresh wake-word status", v -> refreshWakeStatus()));
        root.addView(button("Allow Orbit to run in background (battery)", v -> {
            try {
                Intent intent = new Intent(
                        Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:" + getPackageName()));
                startActivity(intent);
                log("Battery optimisation OFF karne se wake word zyada reliably chalega. "
                        + "Termux ke liye bhi Settings > Apps > Termux > Battery > Unrestricted karo.");
            } catch (Exception e) {
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            }
        }));

        root.addView(section("Listening diagnostics — mic check"));
        listeningDiagView = text("Listening diagnostics loading…", 12, CYAN);
        listeningDiagView.setTextIsSelectable(true);
        root.addView(listeningDiagView);
        heardLiveView = text("Heard (live): —", 13, INK);
        heardLiveView.setTextIsSelectable(true);
        root.addView(heardLiveView);
        root.addView(button("🎤 Test microphone (5 seconds)", v -> startMicTest()));
        root.addView(button("👂 Test wake word (Vosk) — bolo \"Hey Orbit\"", v -> startWakeCalibration()));
        root.addView(button("Refresh listening diagnostics", v -> refreshListeningDiagnostics()));
        root.addView(button("Clear stuck task / queue (Thinking atka ho to)", v -> clearStuckQueue()));
        root.addView(text("Mic test: button dabao aur bolo \"Hey Orbit volume kam karo\". "
                + "Partial/final suna hua yahi dikhega. Kuch na sune to checklist aayegi.",
                12, SOFT));

        root.addView(section("Wake calibration — Hey Orbit test"));
        root.addView(text("Typed skill kaam karta hai par wake fail ho to yahi "
                + "calibrate karo. Sensitivity zyada = wake asaan, par TV/"
                + "baatcheet se false wake bhi zyada. Default 70 rakho, "
                + "phir 5-second test me 5 baar \"Hey Orbit\" bolo.",
                12, SOFT));
        wakeSensitivityLabel = text("", 13, INK);
        root.addView(wakeSensitivityLabel);
        wakeSensitivitySeek = new SeekBar(this);
        wakeSensitivitySeek.setMax(100);
        wakeSensitivitySeek.setProgress(OrbitPrefs.wakeSensitivity(this));
        wakeSensitivitySeek.setOnSeekBarChangeListener(
                new SeekBar.OnSeekBarChangeListener() {
                    @Override public void onProgressChanged(SeekBar bar,
                            int progress, boolean fromUser) {
                        updateWakeSensitivityLabel(progress);
                    }
                    @Override public void onStartTrackingTouch(SeekBar bar) {}
                    @Override public void onStopTrackingTouch(SeekBar bar) {
                        OrbitPrefs.setWakeSensitivity(MainActivity.this,
                                bar.getProgress());
                        log("Wake sensitivity " + bar.getProgress()
                                + " (threshold score "
                                + com.prashant977.orbit.engine.WakeCalibration
                                        .thresholdFor(bar.getProgress())
                                + "). Always Listening restart karke test karo.");
                        if (OrbitPrefs.wakeEnabled(MainActivity.this)) {
                            stopService(new Intent(MainActivity.this,
                                    WakeWordService.class));
                            sessionHandler.postDelayed(
                                    MainActivity.this::startWakeWord, 500);
                        }
                    }
                });
        root.addView(wakeSensitivitySeek);
        updateWakeSensitivityLabel(OrbitPrefs.wakeSensitivity(this));
        wakeRequirePhraseSwitch = new Switch(this);
        wakeRequirePhraseSwitch.setText(
                "Require Hey/Hello/Hi Orbit (bare Orbit se wake nahi)");
        wakeRequirePhraseSwitch.setTextColor(INK);
        wakeRequirePhraseSwitch.setChecked(
                OrbitPrefs.wakeRequirePhrase(this));
        wakeRequirePhraseSwitch.setOnCheckedChangeListener((b, checked) -> {
            OrbitPrefs.setWakeRequirePhrase(this, checked);
            log(checked
                    ? "Wake phrase required: Hey/Hello/Hi Orbit bolo."
                    : "Bare Orbit se bhi wake hoga.");
            if (OrbitPrefs.wakeEnabled(this)) {
                stopService(new Intent(this, WakeWordService.class));
                sessionHandler.postDelayed(this::startWakeWord, 500);
            }
        });
        root.addView(wakeRequirePhraseSwitch);
        wakeCalibrationView = text("Wake calibration: test nahi chal raha.\n"
                + com.prashant977.orbit.engine.ListeningDiagnostics
                        .wakeHistoryText(), 12, CYAN);
        wakeCalibrationView.setTextIsSelectable(true);
        root.addView(wakeCalibrationView);
        root.addView(button("👂 5-second Vosk wake calibration — Hey Orbit x5",
                v -> startWakeCalibration()));
        root.addView(button("Clear wake heard history", v -> {
            com.prashant977.orbit.engine.ListeningDiagnostics
                    .clearWakeHistory();
            refreshWakeCalibrationView("History clear kar di.");
        }));

        root.addView(section("2. Command"));
        dryRunSwitch = new Switch(this);
        dryRunSwitch.setText("Dry-run mode (plan only, touch nothing)");
        dryRunSwitch.setTextColor(INK);
        // Persisted (v1.1): previously dry-run reset ON every launch,
        // so Orbit heard commands, showed a plan and never acted.
        dryRunSwitch.setChecked(!"action".equals(OrbitPrefs.mode(this))
                && !"guide".equals(OrbitPrefs.mode(this)));
        dryRunSwitch.setOnCheckedChangeListener((b, checked) -> {
            if (checked) OrbitPrefs.setMode(this, "dry_run");
            else if (guideSwitch == null || !guideSwitch.isChecked()) {
                OrbitPrefs.setMode(this, "action");
            }
            log(checked ? "Dry-run ON. Main sirf plan dikhaunga, phone touch nahi karunga."
                    : "ACTION mode ON. Orbit sach me action karega; risky par pehle poochunga.");
            refreshModeBanner();
            refreshStatus();
        });
        root.addView(dryRunSwitch);
        guideSwitch = new Switch(this);
        guideSwitch.setText("Guide mode (explain only, never act)");
        guideSwitch.setTextColor(INK);
        guideSwitch.setChecked("guide".equals(OrbitPrefs.mode(this)));
        guideSwitch.setOnCheckedChangeListener((b, checked) -> {
            OrbitPrefs.setMode(this, checked ? "guide"
                    : dryRunSwitch != null && dryRunSwitch.isChecked()
                    ? "dry_run" : "action");
            log(checked ? "Guide mode ON. Main sirf bataunga, touch nahi karunga."
                    : "Guide mode OFF.");
            refreshModeBanner();
            refreshStatus();
        });
        refreshModeBanner();
        root.addView(guideSwitch);

        aiSwitch = new Switch(this);
        aiSwitch.setText("Optional local Brain for complex tasks (offline, no API key)");
        aiSwitch.setTextColor(INK);
        aiSwitch.setChecked(OrbitPrefs.aiEnabled(this)); // default ON, persisted
        aiSwitch.setOnCheckedChangeListener((b, checked) -> {
            OrbitPrefs.setAiEnabled(this, checked);
            log(checked
                    ? "Offline AI planning ON. Search/volume jaise commands "
                            + "LOCAL AI plan karega; steps safety-check + verify honge."
                    : "Offline AI planning OFF. AI ko instruction NAHI jayegi; "
                            + "sirf rule fallback chalega.");
        });
        root.addView(aiSwitch);
        fastModeSwitch = new Switch(this);
        fastModeSwitch.setText("Simple Fast Mode: device skills first, no AI wait — recommended");
        fastModeSwitch.setTextColor(INK);
        fastModeSwitch.setChecked(OrbitPrefs.fastMode(this));
        AiPlanner.setFastMode(fastModeSwitch.isChecked());
        fastModeSwitch.setOnCheckedChangeListener((b, checked) -> {
            OrbitPrefs.setFastMode(this, checked);
            AiPlanner.setFastMode(checked);
            log(checked ? "Fast mode ON: chhota planner prompt, plan cache, "
                    + "screen summary sirf jab zaroori."
                    : "Fast mode OFF: bada prompt/context (slow).");
        });
        root.addView(fastModeSwitch);
        root.addView(text("No API key needed. Known device actions skills se "
                + "instant honge. Complex sawal ke liye apni existing "
                + "Gemini/Claude subscription official app/browser me use "
                + "karo: Orbit prompt copy/prefill karke app khol dega, "
                + "login aur send tum wahi karoge. Orbit credentials "
                + "nahi dekhta. Local Brain sirf optional offline fallback hai.",
                12, SOFT));
        LinearLayout handoffRow = new LinearLayout(this);
        handoffRow.setOrientation(LinearLayout.HORIZONTAL);
        Button geminiBtn = button("Gemini kholo", v ->
                dispatchHeard("ui", "Gemini se poochho hello"));
        Button claudeBtn = button("Claude kholo", v ->
                dispatchHeard("ui", "Claude se poochho hello"));
        geminiBtn.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        claudeBtn.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        handoffRow.addView(geminiBtn);
        handoffRow.addView(claudeBtn);
        root.addView(handoffRow);
        root.addView(section("Subscription CLI bridge (Termux, no API key)"));
        root.addView(text("Desktop Orbit jaisa: apni Claude/ChatGPT subscription "
                + "se Termux me official CLI login karo (claude auth login / "
                + "codex login). Orbit credentials nahi dekhta. Complex task "
                + "localhost bridge se signed-in CLI ko jayega, locked-down "
                + "planner mode me; Orbit plan validate/execute/verify karega. "
                + "Personal use, apne phone par. ARM64 Termux par Claude Code "
                + "unofficial hai (glibc/proot lag sakta hai); Codex login me "
                + "DNS/browser quirks aa sakte hain.", 12, SOFT));
        root.addView(text("⚠ Sach ye hai: Claude Code Android/Termux par "
                + "officially supported NAHI hai (official platforms macOS/"
                + "Windows/Ubuntu/Debian/Alpine). Native Termux install "
                + "fail hoga. Neeche wizard proot Ubuntu route deta hai "
                + "(unofficial, ~600 MB+), ya bina jhanjhat Claude/Gemini "
                + "app handoff use karo. Bridge tabhi chalega jab status "
                + "check me signed-in verify ho.", 12, AMBER));
        // Foolproof wizard: per-step copy button + expected output.
        for (String[] step : CliBridge.CLAUDE_WIZARD) {
            root.addView(text(step[0] + "\nExpected: " + step[2], 12, SOFT));
            final String cmd = step[1];
            root.addView(button("Copy: " + step[0], v -> {
                DevTools.copy(this, "Orbit Claude setup", cmd);
                DevTools.openTermux(this);
                toast("Command copy ho gaya, Termux me paste karo");
                log("Wizard command copy: " + step[0]);
            }));
        }
        root.addView(text("Login page browser me nahi khul raha? "
                + "Terminal me dikha https login URL copy karke Chrome me "
                + "kholo, login approve karo, mila auth code Termux me "
                + "paste karke Enter dabao (code dikhega nahi). Neeche "
                + "terminal output paste karne par Orbit login URL dhoondh "
                + "kar Open button dega aur error ka matlab bhi batayega.",
                12, SOFT));
        final EditText setupOutputInput = new EditText(this);
        setupOutputInput.setHint("Termux ka error / login URL yaha paste karo");
        setupOutputInput.setTextColor(INK);
        setupOutputInput.setHintTextColor(Color.GRAY);
        setupOutputInput.setMinLines(2);
        root.addView(setupOutputInput);
        root.addView(button("Error samjhao / login page kholo", v -> {
            String pasted = setupOutputInput.getText().toString();
            String url = CliBridge.extractLoginUrl(pasted);
            log("Setup decoder: " + CliBridge.decodeSetupError(pasted));
            if (!url.isEmpty()) {
                log("Login URL mila — browser me khol raha hun. Login ke "
                        + "baad auth code Termux me paste karna.");
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW,
                            android.net.Uri.parse(url)));
                } catch (Exception e) {
                    DevTools.copy(this, "Claude login URL", url);
                    toast("Login URL copy ho gaya, Chrome me paste karo");
                }
            } else {
                toast("Error ka matlab log me hai");
            }
        }));
        final EditText bridgeTokenInput = new EditText(this);
        bridgeTokenInput.setHint("Bridge token paste karo (hidden rahega)");
        // Masked by default (v2.3): screenshot me token dikh gaya tha.
        // Existing saved token is NOT put back into the field.
        bridgeTokenInput.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        bridgeTokenInput.setTransformationMethod(
                PasswordTransformationMethod.getInstance());
        bridgeTokenInput.setTextColor(INK);
        bridgeTokenInput.setHintTextColor(Color.GRAY);
        bridgeTokenInput.setSingleLine(true);
        root.addView(bridgeTokenInput);
        root.addView(text("Saved token: "
                + CliBridge.maskToken(OrbitPrefs.bridgeToken(this))
                + ". Token kabhi screenshot/log me mat dikhao. Rotate "
                + "karna ho to Termux me rm ~/.orbit-bridge-token karke "
                + "bridge restart karo, naya token yaha paste karo.",
                12, SOFT));
        root.addView(button("Clear saved bridge token", v -> {
            OrbitPrefs.setBridgeToken(this, "");
            OrbitPrefs.clearBridgeVerified(this);
            OrbitPrefs.setBridgeProvider(this, "none");
            bridgeTokenInput.setText("");
            log("Bridge token clear. Provider none hai; bridge route band.");
            toast("Token clear ho gaya");
        }));
        LinearLayout bridgeRow = new LinearLayout(this);
        bridgeRow.setOrientation(LinearLayout.HORIZONTAL);
        String[][] providers = {{"None", "none"}, {"Claude plan", "claude"},
                {"ChatGPT plan", "codex"}, {"Antigravity", "agy"}};
        for (String[] pr : providers) {
            final String id = pr[1];
            Button b = button(pr[0], v -> {
                String typed = bridgeTokenInput.getText().toString().trim();
                if (!typed.isEmpty()) OrbitPrefs.setBridgeToken(this, typed);
                OrbitPrefs.setBridgeProvider(this, id);
                log("CLI bridge provider chuna: " + id + ". Route tabhi "
                        + "chalega jab 'Check CLI bridge status' me "
                        + "signed-in verify hoga. Token hidden hai.");
                toast("Provider: " + id + " — ab status check karo");
            });
            b.setTextSize(11);
            b.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
            bridgeRow.addView(b);
        }
        root.addView(bridgeRow);
        root.addView(button("Copy Termux CLI bridge setup commands", v -> {
            DevTools.copy(this, "Orbit CLI bridge setup", CliBridge.setupCommands());
            DevTools.openTermux(this);
            log("Bridge setup commands copied. Termux me paste/review/run karo, "
                    + "official CLI login karo, phir bridge token yaha paste karo.");
            toast("Bridge setup copied");
        }));
        root.addView(button("Check CLI bridge status", v -> {
            String typed = bridgeTokenInput.getText().toString().trim();
            if (!typed.isEmpty()) OrbitPrefs.setBridgeToken(this, typed);
            final String provider = OrbitPrefs.bridgeProvider(this);
            final String token = OrbitPrefs.bridgeToken(this);
            if ("none".equals(provider)) {
                log("Bridge provider None hai. Pehle Claude/ChatGPT plan "
                        + "chuno, wizard complete karo, phir status check.");
                toast("Pehle provider chuno");
                return;
            }
            new Thread(() -> {
                String msg;
                try {
                    String status = CliBridge.status(provider, token);
                    if ("signed-in".equals(status)) {
                        OrbitPrefs.setBridgeVerified(this, provider,
                                CliBridge.tokenFingerprint(token));
                    } else {
                        OrbitPrefs.clearBridgeVerified(this);
                    }
                    msg = CliBridge.describeStatus(provider, status, "");
                } catch (Exception e) {
                    OrbitPrefs.clearBridgeVerified(this);
                    msg = CliBridge.describeStatus(provider, "",
                            CliBridge.redact(String.valueOf(e.getMessage()), token));
                }
                final String out = msg;
                runOnUiThread(() -> { log(out); toast(out); });
            }, "orbit-bridge-status").start();
        }));
        root.addView(text("Optional local Brain (tiny planner + chat): Qwen2.5-0.5B "
                + "Instruct default — sirf action planning + short baat-cheet. "
                + "Known actions skills se instant honge; unknown/complex "
                + "tiny AI plan karega.",
                12, SOFT));
        aiModelInput = new EditText(this);
        aiModelInput.setText(OrbitPrefs.plannerModel(this));
        aiModelInput.setHint("Orbit Brain model (tiny planner + chat)");
        aiModelInput.setTextColor(INK);
        aiModelInput.setHintTextColor(Color.GRAY);
        root.addView(aiModelInput);
        perfView = text("Timing: no task yet · " + PlanCache.stats(), 12, CYAN);
        root.addView(perfView);
        root.addView(button("Clear AI plan cache", v -> {
            PlanCache.clear(); refreshPerf(); log("AI plan cache clear kar diya.");
        }));
        aiEndpointInput = new EditText(this);
        aiEndpointInput.setText(OrbitPrefs.aiEndpoint(this));
        aiEndpointInput.setHint("AI endpoint: 127.0.0.1:8081 ya 192.168.1.20:8081");
        aiEndpointInput.setTextColor(INK);
        aiEndpointInput.setHintTextColor(Color.GRAY);
        aiEndpointInput.setSingleLine(true);
        root.addView(aiEndpointInput);
        aiTimeoutInput = new EditText(this);
        aiTimeoutInput.setText(String.valueOf(OrbitPrefs.aiTimeoutSeconds(this)));
        aiTimeoutInput.setHint("AI timeout seconds (10-180, default 90)");
        aiTimeoutInput.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        aiTimeoutInput.setTextColor(INK);
        aiTimeoutInput.setHintTextColor(Color.GRAY);
        aiTimeoutInput.setSingleLine(true);
        root.addView(aiTimeoutInput);
        LinearLayout aiEndpointRow = new LinearLayout(this);
        aiEndpointRow.setOrientation(LinearLayout.HORIZONTAL);
        Button saveEndpointBtn = button("Save AI endpoint", v -> {
            saveAiEndpointSettings();
            log("AI endpoint saved: " + aiEndpoint()
                    + " · timeout " + aiTimeoutSeconds() + "s");
            refreshSetupStatus();
        });
        Button testAiBtn = button("Test AI connection", v -> testAiConnection());
        saveEndpointBtn.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        testAiBtn.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        aiEndpointRow.addView(saveEndpointBtn);
        aiEndpointRow.addView(testAiBtn);
        root.addView(aiEndpointRow);
        aiStatusView = text("Offline AI endpoint: " + OrbitPrefs.aiEndpoint(this)
                + " (checking…)", 12, SOFT);
        root.addView(aiStatusView);
        root.addView(button("Use Orbit Brain 0.5B (qwen2.5-0.5b-instruct, default)", v -> {
            // One-tap switch guidance: set model name everywhere; user
            // still downloads/starts that GGUF in Termux (Orbit cannot
            // silently swap the running llama-server model).
            if (aiModelInput != null) aiModelInput.setText(AiPlanner.FAST_MODEL);
            OrbitPrefs.setPlannerModel(this, AiPlanner.FAST_MODEL);
            saveAiEndpointSettings();
            log("Model " + AiPlanner.FAST_MODEL + " set kar diya. "
                    + "Agar 1.5B GGUF download/start nahi hai to Setup Dev "
                    + "Engine se 'Download smaller model' karo, phir Termux me "
                    + "llama-server usi model se restart karo. Planning "
                    + "3B se kaafi fast hogi, quality thodi kam.");
            toast("1.5B model set — Termux me server restart karo");
        }));

        commandInput = new EditText(this);
        commandInput.setHint("Type a command… e.g. YouTube par lo-fi search karo");
        commandInput.setTextColor(INK);
        commandInput.setHintTextColor(Color.GRAY);
        root.addView(commandInput);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        Button run = button("Run", v -> runCommand(commandInput.getText().toString()));
        Button mic = button("🎤 Speak", v -> startListening());
        run.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        mic.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(run);
        row.addView(mic);
        root.addView(row);

        String[] examples = {
                "open YouTube", "WhatsApp kholo", "screen padho", "scroll down",
                "volume kam karo", "torch on karo", "local AI kholo", "screen padho",
                "remember that I like short answers", "what do you remember"
        };
        LinearLayout exampleRow = null;
        for (int i = 0; i < examples.length; i++) {
            if (i % 2 == 0) {
                exampleRow = new LinearLayout(this);
                exampleRow.setOrientation(LinearLayout.HORIZONTAL);
                root.addView(exampleRow);
            }
            final String example = examples[i];
            Button b = button(example, v -> {
                commandInput.setText(example);
                runCommand(example);
            });
            b.setTextSize(12);
            b.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
            exampleRow.addView(b);
        }

        root.addView(section("Action Self-Test — search/actions check"));
        root.addView(text("Har test local AI plan, step execution, verification "
                + "aur timing dikhayega. Accessibility OFF hoga to test wahi "
                + "bolega, silent fail nahi hoga.", 12, SOFT));
        selfTestView = text("Self-test: abhi koi test nahi chala.", 12, INK);
        root.addView(selfTestView);
        root.addView(button("Test volume down/up (AI plan + verify)", v ->
                runSelfTest("volume")));
        root.addView(button("Test YouTube search — dry-run plan only", v ->
                runSelfTest("youtube_dry")));
        root.addView(button("Test YouTube search — real execution", v ->
                runSelfTest("youtube_real")));
        root.addView(button("Test open app (YouTube)", v ->
                runSelfTest("open_app")));
        root.addView(button("Test scroll down", v -> runSelfTest("scroll")));
        root.addView(button("Test heard-command dispatch (simulated voice)", v ->
                runDispatchSelfTest()));
        root.addView(button("Test email compose (confirmation, no send)", v ->
                dispatchHeard("self-test", "email bhejo ki test message")));
        root.addView(button("Test WhatsApp open", v ->
                dispatchHeard("self-test", "WhatsApp kholo")));
        root.addView(button("Test point out Search (highlight only)", v ->
                dispatchHeard("self-test", "screen par Search dikhao")));
        root.addView(button("Test flashlight on/off", v -> {
            dispatchHeard("self-test", "torch on karo");
            sessionHandler.postDelayed(() ->
                    dispatchHeard("self-test", "torch off karo"), 2500);
        }));

                final LinearLayout advanced = new LinearLayout(this);
        advanced.setOrientation(LinearLayout.VERTICAL);
        advanced.setVisibility(View.GONE);
        root.addView(button("Advanced: Termux + Orbit Brain setup (show/hide)", v -> {
            boolean show = advanced.getVisibility() != View.VISIBLE;
            advanced.setVisibility(show ? View.VISIBLE : View.GONE);
            log(show ? "Advanced Termux/Brain section dikha diya."
                    : "Advanced sections chhupa diye — orb/session upar hai.");
        }));
        root.addView(advanced);
advanced.addView(section("Termux + Orbit Brain setup"));
        advanced.addView(text("Android cannot silently install Termux or run its "
                + "shell. So: one tap to install, one tap to copy+open setup, "
                + "and the offline AI model downloads right here in the app.",
                13, SOFT));
        setupStatusView = text("", 13, INK);
        advanced.addView(setupStatusView);
        advanced.addView(button("1. Install Termux (F-Droid) / Open Termux", v -> {
            if (DevEngineSetup.isTermuxInstalled(this)) {
                DevTools.openTermux(this);
            } else {
                log("Termux install page khol raha hun (official F-Droid). "
                        + "Install karke wapas aao, phir step 2.");
                DevEngineSetup.openTermuxInstallPage(this);
            }
        }));
        advanced.addView(button("2. One-click setup: copy commands + open Termux", v -> {
            DevTools.copy(this, "Orbit Dev Engine setup", DevTools.SETUP_COMMANDS);
            boolean opened = DevTools.openTermux(this);
            log(opened
                    ? "Setup commands copied. Termux me paste karo, review karo, Enter dabao."
                    : "Setup commands copied. Pehle Termux install karo, phir paste karo.");
            toast("Setup commands copied");
        }));
        advanced.addView(button("3a. Download Orbit Brain stronger — Qwen2.5-1.5B (~0.99 GB)", v ->
                confirmPlannerDownload(false)));
        advanced.addView(button("Download Orbit Brain DEFAULT — Qwen2.5-0.5B Instruct (~0.40 GB)", v ->
                confirmPlannerDownload(true)));
        advanced.addView(button("Download Brain alt — SmolLM2-360M Q4_K_M (271 MB, English fastest)", v -> {
            long id = DevEngineSetup.downloadBrainFile(this,
                    DevEngineSetup.BRAIN_SMOL_URL, DevEngineSetup.BRAIN_SMOL_FILE);
            log(id < 0 ? "SmolLM2 download start nahi hua."
                    : "SmolLM2-360M download started (271 MB). Hindi kamzor hai; Qwen 0.5B default better hai.");
        }));
        advanced.addView(button("Download Brain alt — Llama-3.2-1B Q4_K_M (808 MB)", v -> {
            long id = DevEngineSetup.downloadBrainFile(this,
                    DevEngineSetup.BRAIN_LLAMA_URL, DevEngineSetup.BRAIN_LLAMA_FILE);
            log(id < 0 ? "Llama download start nahi hua."
                    : "Llama-3.2-1B download started (808 MB). Qwen 0.5B se slow, Hindi kamzor.");
        }));
        advanced.addView(button("Copy Orbit Brain start command (Termux)", v -> {
            String cmd = DevEngineSetup.plannerStartCommand(true);
            DevTools.copy(this, "Orbit Fast Planner start", cmd);
            DevTools.openTermux(this);
            log("Fast Planner command copied. Termux me paste karo:\n" + cmd);
        }));
        advanced.addView(button("Download status", v -> {
            String status = DevEngineSetup.downloadStatus(this, modelDownloadId);
            log(status);
            toast(status);
            refreshSetupStatus();
        }));
        advanced.addView(button("Check Brain/Termux status", v -> refreshSetupStatus()));
        advanced.addView(button("Termux stuck? Fix setup", v -> {
            DevTools.copy(this, "Orbit Termux recovery", DevTools.RECOVERY_COMMANDS);
            boolean opened = DevTools.openTermux(this);
            log("Termux setup stuck at a few percent? Common causes: slow mirror, "
                    + "a prompt waiting for input, big downloads, low storage, or "
                    + "Android battery optimisation killing Termux.\n"
                    + "1) Keep Termux foreground, Wi-Fi on, phone plugged in.\n"
                    + "2) If frozen, press Ctrl+C in Termux.\n"
                    + "3) Paste the copied recovery commands and run them.\n"
                    + "4) Rerun Setup step 2 — it resumes and skips installed packages.\n"
                    + "5) Still frozen at same %: run termux-change-repo and pick "
                    + "another mirror. Disable battery optimisation for Termux."
                    + (opened ? "\nTermux opened with recovery commands copied."
                            : "\nPehle Termux install karo."));
            toast("Recovery commands copied");
        }));
        root.addView(section("Diagnostics"));
        // v0.9: human summary + Last AI request FIRST; stack trace is
        // collapsed behind a toggle instead of flooding the screen.
        root.addView(text("Last AI request (proof instruction AI tak gayi ya nahi).",
                13, CYAN));
        lastAiView = text(AiPlanner.lastAiRequestSummary(), 12,
                Color.rgb(190, 255, 220));
        lastAiView.setTextIsSelectable(true);
        root.addView(lastAiView);
        root.addView(button("Copy last AI request", v -> {
            DevTools.copy(this, "Orbit last AI request",
                    AiPlanner.lastAiRequestSummary());
            toast("Last AI request copied");
        }));
        lastErrorView = text("", 12, Color.rgb(255, 200, 160));
        lastErrorView.setTextIsSelectable(true);
        refreshErrorView();
        root.addView(lastErrorView);
        errorToggleButton = button("Show full stack trace", v -> {
            showFullError = !showFullError;
            errorToggleButton.setText(showFullError
                    ? "Hide full stack trace" : "Show full stack trace");
            refreshErrorView();
        });
        root.addView(errorToggleButton);
        LinearLayout errorRow = new LinearLayout(this);
        errorRow.setOrientation(LinearLayout.HORIZONTAL);
        Button copyErrorBtn = button("Copy last error log", v -> {
            String err = CrashLog.read(this);
            DevTools.copy(this, "Orbit last error",
                    err.isEmpty() ? "No recorded errors." : err);
            toast("Error log copied");
        });
        Button clearErrorBtn = button("Clear error log", v -> {
            CrashLog.clear(this);
            showFullError = false;
            if (errorToggleButton != null) {
                errorToggleButton.setText("Show full stack trace");
            }
            refreshErrorView();
        });
        copyErrorBtn.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        clearErrorBtn.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        errorRow.addView(copyErrorBtn);
        errorRow.addView(clearErrorBtn);
        root.addView(errorRow);
        root.addView(text("Last-task trace (tap → heard → AI → steps → result). "
                + "Hang ho to iska screenshot bhejo.", 13, CYAN));
        traceView = text(TaskTrace.text(), 11, Color.rgb(190, 230, 255));
        traceView.setTextIsSelectable(true);
        root.addView(traceView);
        LinearLayout traceRow = new LinearLayout(this);
        traceRow.setOrientation(LinearLayout.HORIZONTAL);
        Button copyTraceBtn = button("Copy task trace", v -> {
            DevTools.copy(this, "Orbit task trace", TaskTrace.text());
            toast("Task trace copied");
        });
        Button clearTraceBtn = button("Clear trace", v -> {
            TaskTrace.clear();
            refreshTraceView();
        });
        copyTraceBtn.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        clearTraceBtn.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        traceRow.addView(copyTraceBtn);
        traceRow.addView(clearTraceBtn);
        root.addView(traceRow);

        root.addView(section("Output"));
        logView = text("", 14, Color.rgb(220, 230, 255));
        logView.setTextIsSelectable(true);
        root.addView(logView);

        styleInputs(root);
        setContentView(scroll);
    }

    /** Desktop field styling for every input: field navy, line stroke, pill-ish. */
    private void styleInputs(View view) {
        if (view instanceof EditText) {
            EditText input = (EditText) view;
            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.RECTANGLE);
            bg.setCornerRadius(dp(14));
            bg.setColor(FIELD);
            bg.setStroke(dp(1), LINE);
            input.setBackground(bg);
            input.setPadding(dp(14), dp(10), dp(14), dp(10));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.setMargins(0, dp(4), 0, dp(4));
            input.setLayoutParams(lp);
        }
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) styleInputs(group.getChildAt(i));
        }
    }

    private TextView text(String value, int sp, int color) {
        TextView tv = new TextView(this);
        tv.setText(value);
        tv.setTextSize(sp);
        tv.setTextColor(color);
        tv.setPadding(0, dp(4), 0, dp(4));
        return tv;
    }

    private TextView section(String value) {
        TextView tv = text(value, 18, INK);
        tv.setTypeface(android.graphics.Typeface.create("sans", android.graphics.Typeface.BOLD));
        tv.setPadding(0, dp(18), 0, dp(6));
        return tv;
    }

    private Button button(String label, View.OnClickListener listener) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(INK);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setCornerRadius(dp(22)); // desktop pill buttons
        bg.setColor(FIELD);
        bg.setStroke(dp(1), LINE);
        b.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(0, dp(4), 0, dp(4));
        b.setLayoutParams(lp);
        b.setOnClickListener(listener);
        return b;
    }

    private Mode currentMode() {
        if (guideSwitch != null && guideSwitch.isChecked()) return Mode.GUIDE;
        if (dryRunSwitch != null && dryRunSwitch.isChecked()) return Mode.DRY_RUN;
        return Mode.ACTION;
    }

    private void startWakeWord() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            pendingMicAction = 3;
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 3);
            wakeSwitch.setChecked(false);
            toast("Microphone permission do, phir wake word ON karo.");
            return;
        }
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 2);
        }
        OrbitPrefs.setWakeEnabled(this, true);
        Intent intent = new Intent(this, WakeWordService.class);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent);
        else startService(intent);
        if (!VoskWakeEngine.modelReady(this)) {
            log("⚠ Vosk model download nahi hai — wake word unreliable "
                    + "fallback par hai. Pehle 'Download Vosk wake model' dabao.");
        }
        log("Wake word ON. Bolo: \"Hello Orbit\" ya \"Hey Orbit open YouTube\". "
                + "Command ke baad Orbit khud dobara sunna start karega. "
                + "Notification se Stop kar sakte ho. Battery optimisation OFF "
                + "rakhne se ye zyada reliably chalega.");
        String warn = setupGate().sessionWarning();
        if (!warn.isEmpty()) {
            log("⚠ " + warn);
            showOrbCaption("⚠ " + warn);
        }
        refreshWakeStatus();
        refreshSetupGate();
    }

    private void stopWakeWord() {
        OrbitPrefs.setWakeEnabled(this, false);
        stopService(new Intent(this, WakeWordService.class));
        OrbStateBus.set(OrbState.IDLE);
        log("Wake word OFF.");
        refreshWakeStatus();
    }

    /** After a command finishes, return to wake listening automatically. */
    private void resumeWakeListening() {
        if (taskRunning || sessionActive) return;
        refreshWakeStatus();
        if (!OrbitPrefs.wakeEnabled(this)) {
            // Stop the yielded foreground holder too.
            try { stopService(new Intent(this, WakeWordService.class)); }
            catch (Exception ignored) {}
            ListeningStateMachine.shared().force(
                    ListeningStateMachine.Owner.NONE);
            return;
        }
        // Destroy session recognizer BEFORE wake recognizer restarts:
        // one mic owner at a time, no busy/deaf overlap. Also restore
        // AudioManager mode/focus (MODE_IN_COMMUNICATION can leave
        // Vosk AudioRecord digitally silent on Nothing OS) and give
        // the mic a settle delay before Vosk reacquires it (v2.3).
        destroySessionRecognizer();
        restoreSessionAudio();
        ListeningStateMachine.shared().force(
                ListeningStateMachine.Owner.WAKE);
        trace("mic handoff session->wake: recognizer destroyed, "
                + "audio mode restored, settle 700ms");
        sessionHandler.postDelayed(() -> {
            if (taskRunning || sessionActive) return;
            try {
                Intent intent = new Intent(this, WakeWordService.class)
                        .setAction(WakeWordService.ACTION_RESUME);
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent);
                else startService(intent);
            } catch (Exception ignored) {}
        }, 700);
    }

    private void refreshWakeStatus() {
        if (wakeStatusView != null) {
            wakeStatusView.setText(WakeWordService.statusLine());
        }
        if (voskStatusView != null && !VoskModelDownloader.isDownloading()) {
            voskStatusView.setText(VoskWakeEngine.modelStatus(this));
        }
        refreshListeningDiagnostics();
    }

    /** Setup gate chips + banner (v2.6). Safe before UI built. */
    private void refreshSetupGate() {
        if (setupGateView == null) return;
        runOnUiThread(() -> {
            com.prashant977.orbit.engine.SetupGate gate =
                    new com.prashant977.orbit.engine.SetupGate(
                            isAccessibilityEnabled(),
                            WakeWordService.isRunning()
                                    || OrbitPrefs.wakeEnabled(this),
                            currentMode());
            setupGateView.setText(gate.banner());
            setupGateView.setTextColor(gate.allReady()
                    ? Color.rgb(120, 230, 160) : AMBER);
            if (accessibilityChip != null) {
                accessibilityChip.setText(gate.accessibilityChip());
            }
            if (alwaysListeningChip != null) {
                alwaysListeningChip.setText(gate.alwaysListeningChip());
            }
            if (modeChip != null) modeChip.setText(gate.modeChip());
        });
    }

    private com.prashant977.orbit.engine.SetupGate setupGate() {
        return new com.prashant977.orbit.engine.SetupGate(
                isAccessibilityEnabled(),
                WakeWordService.isRunning() || OrbitPrefs.wakeEnabled(this),
                currentMode());
    }

    private void refreshModeBanner() {
        if (modeBannerView == null) return;
        Mode mode = currentMode();
        String text;
        int color;
        if (mode == Mode.ACTION) {
            text = "● ACTION MODE — Orbit sach me phone par action karega";
            color = Color.rgb(120, 230, 160);
        } else if (mode == Mode.GUIDE) {
            text = "● GUIDE MODE — Orbit sirf bataega, phone touch NAHI karega";
            color = AMBER;
        } else {
            text = "● DRY-RUN MODE — Orbit sirf plan dikhaega, phone touch "
                    + "NAHI karega. Action ke liye Dry-run OFF karo.";
            color = AMBER;
        }
        modeBannerView.setText(text);
        modeBannerView.setTextColor(color);
        refreshSetupGate();
    }

    private String recognitionServiceName() {
        try {
            String flat = Settings.Secure.getString(getContentResolver(),
                    "voice_recognition_service");
            if (flat != null && !flat.isEmpty()) {
                ComponentName cn = ComponentName.unflattenFromString(flat);
                if (cn != null) return cn.flattenToShortString();
            }
        } catch (Exception ignored) {}
        try {
            List<ResolveInfo> services = getPackageManager()
                    .queryIntentServices(
                            new Intent("android.speech.RecognitionService"), 0);
            if (services != null && !services.isEmpty()
                    && services.get(0).serviceInfo != null) {
                return services.get(0).serviceInfo.packageName;
            }
        } catch (Exception ignored) {}
        return "";
    }

    private boolean batteryExempt() {
        try {
            android.os.PowerManager pm = (android.os.PowerManager)
                    getSystemService(POWER_SERVICE);
            return pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
        } catch (Exception e) {
            return false;
        }
    }

    private void refreshListeningDiagnostics() {
        if (listeningDiagView == null) return;
        runOnUiThread(() -> {
            if (listeningDiagView == null) return;
            boolean mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                    == PackageManager.PERMISSION_GRANTED;
            listeningDiagView.setText(ListeningDiagnostics.summary(
                    mic,
                    SpeechRecognizer.isRecognitionAvailable(this),
                    recognitionServiceName(),
                    OrbitPrefs.wakeEnabled(this) || WakeWordService.isRunning(),
                    OrbitPrefs.alwaysPaused(this) || WakeWordService.isPaused(),
                    batteryExempt(),
                    sessionMuted)
                    + "\nMode: " + currentMode().wireName
                    + " · Queue: " + (taskQueue.isPaused() ? "PAUSED"
                            : taskRunning ? "running" : "idle")
                    + " · current=" + (taskQueue.current() == null ? "—"
                            : taskQueue.current().text)
                    + " · pending=" + taskQueue.pendingCount()
                    + (taskRunning ? " · Thinking " + elapsedTaskSeconds()
                            + "s (" + taskPhase + ")" : "")
                    + "\n" + VoskWakeEngine.modelStatus(this)
                    + "\nWake engine: "
                    + (WakeWordService.isUsingVosk()
                            ? "Vosk offline ✓" : "SpeechRecognizer fallback")
                    + " · Mic level: "
                    + com.prashant977.orbit.engine.AudioLevel.bar(
                            ListeningDiagnostics.lastRmsDb()));
            refreshWakeCalibrationView(null);
            if (heardLiveView != null) {
                String partial = ListeningDiagnostics.lastPartial();
                heardLiveView.setText("Heard (live): "
                        + (partial.isEmpty() ? "—" : "\"" + partial + "\""));
            }
        });
    }

    /** Clear a stuck Thinking/paused queue and listen again. */
    private void clearStuckQueue() {
        trace("clear stuck queue taskRunning=" + taskRunning
                + " paused=" + taskQueue.isPaused()
                + " pending=" + taskQueue.pendingCount());
        cancelCurrentTaskInternal("clear stuck queue", false);
        int cancelled = taskQueue.cancelAll();
        taskQueue.resume();
        taskRunning = false;
        log("Stuck queue clear kar diya (" + cancelled
                + " task cancel). Ab bolo, sun raha hun.");
        addTranscript("Orbit", "Queue clear. Bolo, kya karna hai?");
        refreshSessionPanel();
        refreshListeningDiagnostics();
        if (sessionActive) {
            sessionMuted = false;
            startSessionListening();
        } else {
            startSession(true);
        }
    }

    /**
     * Queue watchdog (v2.7): every inconsistent queue state recovers
     * visibly — running with no current task (the video state),
     * pending work nobody started, ghost current, stale task.
     * Heard -> Route -> Execute -> Done/Failed always terminal.
     */
    private void checkStaleTask() {
        long now = System.currentTimeMillis();
        long elapsed = taskStartedAt <= 0 ? 0 : now - taskStartedAt;
        com.prashant977.orbit.engine.QueueWatchdog.Action action =
                com.prashant977.orbit.engine.QueueWatchdog.evaluate(
                        taskRunning, taskQueue.current() != null,
                        taskQueue.pendingCount(), taskQueue.isPaused(),
                        taskStartedAt, taskDeadlineAt, now);
        if (action == com.prashant977.orbit.engine.QueueWatchdog
                .Action.NONE) {
            return;
        }
        String reason = com.prashant977.orbit.engine.QueueWatchdog
                .reason(action, taskPhase, elapsed);
        trace("queue watchdog " + action + " elapsed=" + elapsed
                + "ms phase=" + taskPhase + " pending="
                + taskQueue.pendingCount());
        switch (action) {
            case RUNNING_NO_CURRENT: {
                // "Queue: running · current=— · pending=0": the flag
                // lied. Clear it, fail visibly, listen again.
                taskRunning = false;
                taskPhase = "";
                sessionHandler.removeCallbacks(taskHeartbeatRunnable);
                sessionHandler.removeCallbacks(taskWatchdogRunnable);
                postWakeStage(PostWakeFlow.Stage.FAILED, reason);
                ListeningDiagnostics.plainFailed(reason);
                log("Queue watchdog: " + reason);
                refreshSessionPanel();
                refreshListeningDiagnostics();
                if (taskQueue.pendingCount() > 0) {
                    processNextTask();
                } else if (sessionActive && !sessionMuted
                        && !sessionSpeaking) {
                    startSessionListening();
                }
                return;
            }
            case START_PENDING: {
                log("Queue watchdog: " + reason);
                processNextTask();
                return;
            }
            case GHOST_CURRENT: {
                TaskQueue.Item ghost = taskQueue.current();
                postWakeStage(PostWakeFlow.Stage.FAILED, reason
                        + (ghost == null ? "" : ": " + ghost.text));
                ListeningDiagnostics.plainFailed(reason);
                taskQueue.finishCurrent(false, "watchdog: " + reason);
                refreshSessionPanel();
                processNextTask();
                return;
            }
            default: { // STALE_TASK
                TaskQueue.Item stuck = taskQueue.current();
                log("Purana task atka hua tha (" + (elapsed / 1000)
                        + "s, " + taskPhase + ") — cancel karke queue "
                        + "aage badha raha hun taaki naya command na ruke.");
                cancelCurrentTaskInternal("queue watchdog stale", false);
                taskRunning = false;
                if (stuck != null) {
                    taskQueue.finishCurrent(false,
                            "watchdog: stale task cancelled");
                }
                postWakeStage(PostWakeFlow.Stage.FAILED, reason);
                ListeningDiagnostics.plainFailed(reason);
                refreshSessionPanel();
                refreshListeningDiagnostics();
                processNextTask();
            }
        }
    }

    private void updateOrbSizeLabel() {
        if (orbSizeLabel != null) {
            orbSizeLabel.setText("Floating orb size: "
                    + OrbitPrefs.orbSizeDp(this) + " dp (48–120)");
        }
    }

    private void setOrbSize(int sizeDp, boolean announce) {
        int clamped = OrbitPrefs.clampOrbSize(sizeDp);
        OrbitPrefs.setOrbSizeDp(this, clamped);
        if (orbSizeSeek != null) {
            orbSizeSeek.setProgress(clamped - OrbitPrefs.ORB_SIZE_MIN_DP);
        }
        updateOrbSizeLabel();
        // Preview in the header, scaled into a sensible range.
        if (orbView != null) {
            int preview = dp(Math.max(56, Math.min(120, clamped + 24)));
            orbView.setLayoutParams(new LinearLayout.LayoutParams(preview, preview));
        }
        if (OverlayService.isRunning()) {
            try {
                startService(new Intent(this, OverlayService.class)
                        .setAction(OverlayService.ACTION_RESIZE));
            } catch (Exception ignored) {}
        }
        if (announce) log("Orb size: " + clamped + " dp. "
                + (OverlayService.isRunning()
                        ? "Floating orb par live apply ho gaya."
                        : "Floating orb ON karne par ye size lagega."));
    }

    private void saveDownloadState() {
        try {
            OrbitPrefs.get(this).edit()
                    .putLong(OrbitPrefs.KEY_MODEL_DOWNLOAD_ID, modelDownloadId)
                    .putBoolean(OrbitPrefs.KEY_MODEL_DOWNLOAD_LARGE, modelDownloadLarge)
                    .apply();
        } catch (Exception ignored) {}
    }

    private void confirmPlannerDownload(boolean tiny) {
        String name = tiny ? "Qwen2.5-0.5B-Instruct Q4_K_M (~0.40 GB, fastest)"
                : "Qwen2.5-1.5B-Instruct Q4_K_M (~0.99 GB, recommended planner)";
        if (DevEngineSetup.isPlannerDownloaded(tiny)) {
            log(name + " pehle se Downloads/Orbit me hai ✓. "
                    + "'Copy Fast Planner start command' chalao.");
            toast("Planner already downloaded");
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("Download Fast Planner model?")
                .setMessage(name + "\n\nOpen-source model from Hugging Face "
                        + "(bartowski GGUF). Ye sirf ACTION planning ke liye hai; "
                        + "Wi-Fi recommended.")
                .setPositiveButton("Download", (d, w) -> {
                    modelDownloadId = DevEngineSetup.downloadPlanner(this, tiny);
                    log(modelDownloadId < 0
                            ? "Planner download start nahi hua. Wi-Fi/storage check karo."
                            : "Fast Planner download started: " + name);
                    refreshSetupStatus();
                })
                .setNegativeButton("Don't", null)
                .show();
    }

    /** In-app action self-test: AI plan + execution + verification + timing. */
    private void runSelfTest(String kind) {
        if (taskRunning) { toast("Pehle current task complete/cancel karo"); return; }
        saveAiEndpointSettings();
        final String command;
        final boolean dryOnly;
        switch (kind) {
            case "volume": command = "volume kam karo"; dryOnly = false; break;
            case "youtube_dry": command = "YouTube par lo-fi search karo"; dryOnly = true; break;
            case "youtube_real": command = "YouTube par lo-fi search karo"; dryOnly = false; break;
            case "open_app": command = "open YouTube"; dryOnly = false; break;
            default: command = "scroll down"; dryOnly = false; break;
        }
        boolean needsAcc = !"volume".equals(kind);
        if (needsAcc && OrbitAccessibilityService.getInstance() == null) {
            String msg = "SELF-TEST FAIL [" + kind + "]: Accessibility OFF hai. "
                    + "'Enable Accessibility Service' se Orbit ON karo, phir test chalao.";
            if (selfTestView != null) selfTestView.setText(msg);
            log(msg); toast("Accessibility OFF");
            return;
        }
        if (aiSwitch != null && !aiSwitch.isChecked()
                && SkillRouter.match(command) == null) {
            String msg = "SELF-TEST [" + kind + "]: offline AI actions toggle OFF hai — "
                    + "AI plan nahi banega. Toggle ON karo.";
            if (selfTestView != null) selfTestView.setText(msg);
            log(msg);
            return;
        }
        if (selfTestView != null) selfTestView.setText(
                "Self-test [" + kind + "] chal raha hai: \"" + command + "\"…");
        final String endpoint = aiEndpoint();
        final String model = OrbitPrefs.plannerModel(this);
        final int timeoutMs = aiTimeoutSeconds() * 1000;
        new Thread(() -> {
            long t0 = System.currentTimeMillis();
            StringBuilder out = new StringBuilder();
            out.append("SELF-TEST [").append(kind).append("] \"")
                    .append(command).append("\"\n");
            out.append("Accessibility: ")
                    .append(OrbitAccessibilityService.getInstance() == null ? "OFF" : "ON")
                    .append(" · foreground=").append(foregroundPackage()).append("\n");
            try {
                CommandPlanner.Plan skill = OrbitPrefs.fastMode(this)
                        ? SkillRouter.match(command) : null;
                if (skill != null && !dryOnly) {
                    out.append("Route: Skill (instant)\nPlan:\n")
                            .append(skill.describe()).append("\n");
                    long e0 = System.currentTimeMillis();
                    for (CommandPlanner.Step step : skill.steps) {
                        String r = executeStep(step);
                        out.append("→ ").append(step.action).append(": ")
                                .append(r).append(" [fg=")
                                .append(foregroundPackage()).append("]\n");
                        if (isStepFailure(r)) {
                            out.append("Skill FAIL, tiny AI escalate hoga real task me. Reason: ")
                                    .append(r).append("\n");
                            break;
                        }
                    }
                    if ("volume".equals(kind)) {
                        out.append("→ restore VOLUME_UP: ").append(executeStep(
                                new CommandPlanner.Step(
                                        CommandPlanner.Action.VOLUME_UP, "20",
                                        "restore"))).append("\n");
                    }
                    out.append("Execution: ")
                            .append(System.currentTimeMillis() - e0).append("ms\n");
                    throw new SelfTestDone();
                }
                long p0 = System.currentTimeMillis();
                AiPlanner.AiResult ai = AiPlanner.plan(command,
                        AiPlanner.needsScreen(command) ? screenSummaryForAi()
                                : "fg=" + foregroundPackage(),
                        dryOnly ? Mode.DRY_RUN : Mode.ACTION, model,
                        contextForAi(), endpoint, timeoutMs);
                long planMs = System.currentTimeMillis() - p0;
                String coverage = AiPlanner.coverageFeedback(command, ai.plan);
                int replans = 0;
                while (!coverage.isEmpty() && replans < 2) {
                    replans++;
                    ai = AiPlanner.replan(command, screenSummaryForAi(),
                            dryOnly ? Mode.DRY_RUN : Mode.ACTION, model,
                            contextForAi(), endpoint, timeoutMs,
                            ai.plan.describe(), coverage);
                    coverage = AiPlanner.coverageFeedback(command, ai.plan);
                }
                out.append("AI plan (").append(planMs).append("ms, replans=")
                        .append(replans).append("):\n").append(ai.plan.describe())
                        .append("\nCoverage: ")
                        .append(coverage.isEmpty() ? "OK" : "MISSING: " + coverage)
                        .append("\n");
                if (dryOnly) {
                    out.append("Dry-run: execution skipped (plan only).\n");
                } else if (!coverage.isEmpty() || ai.plan.steps.isEmpty()) {
                    out.append("FAIL: AI plan incomplete, execute nahi kiya.\n");
                } else {
                    long e0 = System.currentTimeMillis();
                    for (CommandPlanner.Step step : ai.plan.steps) {
                        String r = executeStep(step);
                        out.append("→ ").append(step.action).append(": ")
                                .append(r).append(" [fg=")
                                .append(foregroundPackage()).append("]\n");
                        if (isStepFailure(r)) {
                            out.append("FAIL reason: ").append(r).append("\n");
                            break;
                        }
                    }
                    if ("volume".equals(kind)) {
                        String back = executeStep(new CommandPlanner.Step(
                                CommandPlanner.Action.VOLUME_UP, "20",
                                "restore volume"));
                        out.append("→ restore VOLUME_UP: ").append(back).append("\n");
                    }
                    out.append("Execution: ")
                            .append(System.currentTimeMillis() - e0).append("ms\n");
                }
            } catch (SelfTestDone done) {
                // skill route already reported above
            } catch (Exception e) {
                out.append("FAIL: ").append(e.getClass().getSimpleName())
                        .append(": ").append(e.getMessage()).append("\n")
                        .append("Check Last AI request + Test AI connection.\n");
            }
            out.append("Total: ").append(System.currentTimeMillis() - t0).append("ms");
            final String shown = out.toString();
            trace("self-test " + kind + " done total="
                    + (System.currentTimeMillis() - t0) + "ms");
            runOnUiThread(() -> {
                if (selfTestView != null) selfTestView.setText(shown);
                log(shown);
                refreshPerf();
            });
        }, "orbit-self-test").start();
    }

    private static final class SelfTestDone extends Exception {}

    private void refreshSetupStatus() {
        if (setupStatusView == null) return;
        try { refreshSetupStatusInner(); } catch (Throwable t) {
            CrashLog.record(this, "setup status", t);
        }
    }

    private void refreshSetupStatusInner() {
        long now = System.currentTimeMillis();
        if (now - lastSetupCheckAt < 8000
                && setupStatusView.getText().length() > 0) return;
        lastSetupCheckAt = now;
        boolean termux = DevEngineSetup.isTermuxInstalled(this);
        boolean brain05 = DevEngineSetup.isPlannerDownloaded(true);
        boolean brain15 = DevEngineSetup.isPlannerDownloaded(false);
        final String endpoint = aiEndpoint();
        setupStatusView.setText("Termux: " + (termux ? "installed ✓" : "not installed")
                + "\nOrbit Brain 0.5B: " + (brain05 ? "downloaded ✓" : "not downloaded")
                + " · 1.5B: " + (brain15 ? "downloaded ✓" : "not downloaded")
                + "\nLocal AI " + endpoint + " checking…");
        new Thread(() -> {
            AiPlanner.Health health = AiPlanner.healthCheck(endpoint);
            runOnUiThread(() -> {
                if (setupStatusView == null) return;
                String baseText = setupStatusView.getText().toString();
                int cut = baseText.indexOf("\nLocal AI");
                if (cut > 0) baseText = baseText.substring(0, cut);
                setupStatusView.setText(baseText
                        + "\nLocal AI " + endpoint + " "
                        + (health.reachable
                                ? "reachable ✓ " + health.millis + "ms"
                                : "not reachable ✗"));
                if (aiStatusView != null) {
                    aiStatusView.setText("Offline AI endpoint: " + endpoint + " — "
                            + (health.reachable
                                    ? "reachable ✓ " + health.millis + "ms · "
                                            + health.detail
                                    : "not reachable ✗ · " + health.detail));
                }
            });
        }, "orbit-ai-status").start();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void refreshStatus() {
        if (statusView == null) return;
        boolean accessibility = isAccessibilityEnabled();
        boolean overlay = Settings.canDrawOverlays(this);
        statusView.setText("Accessibility: " + (accessibility ? "ON ✓" : "OFF — enable it above")
                + "\nFloating orb permission: " + (overlay ? "granted ✓" : "not granted")
                + "\nMode: " + currentMode().wireName
                + " · Wake word: " + (WakeWordService.isRunning() ? "ON" : "OFF")
                + " · Orb: " + OrbStateBus.current().label
                + "\n" + WakeWordService.statusLine());
        refreshSetupGate();
    }

    private boolean isAccessibilityEnabled() {
        if (OrbitAccessibilityService.isRunning()) return true;
        String enabled = Settings.Secure.getString(
                getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (TextUtils.isEmpty(enabled)) return false;
        ComponentName expected = new ComponentName(this, OrbitAccessibilityService.class);
        for (String part : enabled.split(":")) {
            ComponentName cn = ComponentName.unflattenFromString(part);
            if (expected.equals(cn)) return true;
        }
        return false;
    }

    private void log(String message) {
        runOnUiThread(() -> {
            if (logView == null) return;
            String old = logView.getText().toString();
            String next = (old.isEmpty() ? "" : old + "\n") + message;
            if (next.length() > 12_000) {
                next = next.substring(next.length() - 12_000);
            }
            logView.setText(next);
        });
    }

    private void trace(String event) {
        TaskTrace.log(event);
        refreshTraceView();
    }

    private void refreshTraceView() {
        if (traceView == null) return;
        runOnUiThread(() -> {
            if (traceView != null) traceView.setText(TaskTrace.text());
            if (lastAiView != null) {
                lastAiView.setText(AiPlanner.lastAiRequestSummary());
            }
        });
    }

    /** Diagnostics: human error first, stack trace only on demand. */
    private void refreshErrorView() {
        if (lastErrorView == null) return;
        String saved = CrashLog.read(this);
        if (saved.isEmpty()) {
            lastErrorView.setText("No recorded errors. If Orbit ever closes "
                    + "unexpectedly, the reason will appear here.");
            return;
        }
        lastErrorView.setText(showFullError
                ? saved.substring(0, Math.min(6000, saved.length()))
                : "Last error: " + humanErrorSummary(saved));
    }

    static String humanErrorSummary(String saved) {
        if (saved == null || saved.trim().isEmpty()) return "none";
        String[] lines = saved.trim().split("\\n");
        String where = lines.length > 0 ? lines[0] : "";
        // First line is "<millis> <where>"; drop the timestamp.
        where = where.replaceFirst("^\\d+\\s+", "");
        String detail = "";
        for (int i = 1; i < lines.length; i++) {
            String line = lines[i].trim();
            if (!line.isEmpty() && !line.startsWith("at ")) { detail = line; break; }
        }
        if (detail.contains("AiTimeoutException")) {
            return "Local AI ne time par jawab nahi diya ("
                    + detail.substring(detail.indexOf(':') + 1).trim()
                    + "). Model slow/busy ho sakta hai — 1.5B model ya "
                    + "zyada timeout try karo. [" + where + "]";
        }
        if (detail.contains("ConnectException")) {
            return "Local AI server se connect nahi hua (" + detail
                    + "). llama-server chal raha hai? Test AI connection dabao. ["
                    + where + "]";
        }
        String summary = (where.isEmpty() ? "" : where + ": ")
                + (detail.isEmpty() ? lines[0] : detail);
        return summary.length() > 320 ? summary.substring(0, 320) : summary;
    }

    private String aiEndpoint() {
        String value = aiEndpointInput == null
                ? OrbitPrefs.aiEndpoint(this)
                : aiEndpointInput.getText().toString().trim();
        return AiPlanner.normalizeBase(value);
    }

    private int aiTimeoutSeconds() {
        try {
            int value = Integer.parseInt(aiTimeoutInput == null ? "90"
                    : aiTimeoutInput.getText().toString().trim());
            return Math.max(10, Math.min(180, value));
        } catch (Exception e) {
            return OrbitPrefs.aiTimeoutSeconds(this);
        }
    }

    private void saveAiEndpointSettings() {
        String endpoint = aiEndpoint();
        int timeout = aiTimeoutSeconds();
        String model = aiModelInput == null ? OrbitPrefs.plannerModel(this)
                : aiModelInput.getText().toString().trim();
        boolean changed = !endpoint.equals(OrbitPrefs.aiEndpoint(this))
                || timeout != OrbitPrefs.aiTimeoutSeconds(this)
                || !model.equals(OrbitPrefs.plannerModel(this));
        if (changed) lastSetupCheckAt = 0;
        OrbitPrefs.setAiEndpoint(this, endpoint);
        OrbitPrefs.setAiTimeoutSeconds(this, timeout);
        if (aiSwitch != null) OrbitPrefs.setAiEnabled(this, aiSwitch.isChecked());
        if (aiModelInput != null) OrbitPrefs.setPlannerModel(this, model);
        AiPlanner.setFastMode(OrbitPrefs.fastMode(this));
        if (aiEndpointInput != null
                && !endpoint.equals(aiEndpointInput.getText().toString())) {
            aiEndpointInput.setText(endpoint);
        }
        if (aiTimeoutInput != null
                && !String.valueOf(timeout).equals(
                        aiTimeoutInput.getText().toString())) {
            aiTimeoutInput.setText(String.valueOf(timeout));
        }
        // v0.9: only trace real changes. This runs before every task/ask
        // and previously flooded the trace with identical lines.
        if (changed) {
            trace("AI settings saved endpoint=" + endpoint
                    + " timeout=" + timeout + "s planner=" + model);
        }
    }

    private void testAiConnection() {
        saveAiEndpointSettings();
        final String endpoint = aiEndpoint();
        if (aiStatusView != null) {
            aiStatusView.setText("Offline AI endpoint: " + endpoint + " — testing…");
        }
        trace("AI health check start " + endpoint);
        new Thread(() -> {
            AiPlanner.Health health = AiPlanner.healthCheck(endpoint);
            trace("AI health check " + (health.reachable ? "OK" : "FAILED")
                    + " " + health.millis + "ms " + health.detail);
            runOnUiThread(() -> {
                String text = "Offline AI endpoint: " + endpoint + " — "
                        + (health.reachable
                                ? "reachable ✓ " + health.millis + "ms · " + health.detail
                                : "NOT reachable ✗ " + health.millis + "ms · "
                                        + health.detail
                                        + "\nCheck: llama-server chal raha hai? "
                                        + "IP/port sahi hai? Termux me --host 0.0.0.0 "
                                        + "use kiya tha LAN IP ke liye?");
                if (aiStatusView != null) aiStatusView.setText(text);
                log(text);
                toast(health.reachable ? "AI reachable" : "AI not reachable");
            });
        }, "orbit-ai-health").start();
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    // --------------------------------------------------------------- commands

    /**
     * Entry point for every utterance/typed command. Handles queue
     * controls first, then splits a series into queued tasks and runs
     * them one by one. Context is recorded for follow-ups.
     */
    /**
     * Every heard final transcript enters here (v1.1): visible Heard
     * log + transcript + mode, then immediate enqueue/route. A heard
     * command must never silently disappear.
     */
    private void dispatchHeard(String source, String heard) {
        String text = heard == null ? "" : heard.trim();
        if (text.isEmpty()) {
            log("Heard: (empty final transcript from " + source
                    + ") — dobara bolo ya type karo.");
            if (sessionActive && !sessionMuted) {
                handleFailureDecision(postWake.onEmptyResult());
            }
            return;
        }
        postWakeStage(PostWakeFlow.Stage.HEARD,
                "\"" + text + "\" (" + source + ")");
        ListeningDiagnostics.heardFinal(text);
        lastDispatchAt = System.currentTimeMillis();
        lastDispatchText = text;
        log("Heard (" + source + "): \"" + text + "\" · Mode: "
                + currentMode().wireName
                + (currentMode() == Mode.ACTION
                        ? " (action hoga)" : " (plan only, touch nahi hoga)"));
        trace("dispatch heard source=" + source + " text=" + text
                + " mode=" + currentMode().wireName
                + " queuePaused=" + taskQueue.isPaused()
                + " taskRunning=" + taskRunning
                + " pending=" + taskQueue.pendingCount());
        refreshListeningDiagnostics();
        runCommand(text);
    }

    private void runCommand(String input) {
        String command = input == null ? "" : input.trim();
        if (command.isEmpty()) { toast("Pehle command bolo ya likho."); return; }
        touchSession();
        trace("command received: " + command);
        // Bare wake (v2.3 trace fix): "ऑर्बिट" heard in session was
        // dispatched as unknown -> bridge -> long TTS. Bare wake only
        // greets and listens; wake+command strips the wake phrase.
        String wakeRest = com.prashant977.orbit.engine.WakePhrase
                .wakeCommand(command);
        if (wakeRest != null && wakeRest.isEmpty()) {
            trace("bare wake -> greet + listen, no queue/AI/bridge");
            addTranscript("You", command);
            if (!sessionActive) {
                startSession(true);
            } else if (!taskRunning && !sessionSpeaking) {
                String reply = "Haan, bolo.";
                addTranscript("Orbit", reply);
                noteOrbitTurn(reply);
                speakSession(reply);
            } else if (sessionSpeaking) {
                pendingListenAfterSpeech = true;
                log("Haan, sun raha hun. Bolna khatam hote hi sununga.");
            } else {
                log("Haan, sun raha hun. Current task ke baad bolo.");
                listenAfterTask = true;
            }
            return;
        }
        if (wakeRest != null && !wakeRest.isEmpty()
                && !wakeRest.equals(command)) {
            trace("wake phrase stripped, command=" + wakeRest);
            command = wakeRest;
        }
        checkStaleTask(); // stale Thinking never blocks a new command
        String lowCmd = command.toLowerCase(Locale.ROOT);

        // ---- queue / session controls (work even while Orbit speaks) ----
        if (lowCmd.equals("stop listening") || lowCmd.contains("sunna band")) {
            pauseAlwaysListening();
            addTranscript("Orbit", "Theek hai, sunna band kar diya.");
            return;
        }
        if (TaskQueue.isCancelAll(command)) {
            cancelCurrentTaskInternal("cancel all", false);
            int cancelled = taskQueue.cancelAll();
            taskRunning = false;
            interruptSpeaking();
            String reply = "Sab band kar diya. " + cancelled + " task cancel.";
            log("Orbit: " + reply);
            addTranscript("Orbit", reply);
            noteOrbitTurn(reply);
            syncContextQueue();
            refreshSessionPanel();
            if (sessionActive) startSessionListening();
            else resumeWakeListening();
            return;
        }
        if (TaskQueue.isCancelOne(command)) {
            cancelCurrentTaskInternal("cancel one", false);
            TaskQueue.Item cancelled = taskQueue.cancelOne();
            taskRunning = false;
            interruptSpeaking();
            String reply = cancelled == null
                    ? "Cancel karne ke liye koi task nahi hai."
                    : "Cancel kar diya: " + cancelled.text;
            log("Orbit: " + reply);
            addTranscript("Orbit", reply);
            noteOrbitTurn(reply);
            syncContextQueue();
            refreshSessionPanel();
            processNextTask();
            return;
        }
        if (TaskQueue.isPause(command)) {
            pauseQueue(true);
            return;
        }
        if (TaskQueue.isResume(command)) {
            resumeQueue();
            return;
        }
        String added = TaskQueue.addedTask(command);
        if (added != null && !added.isEmpty()) {
            java.util.List<TaskQueue.Item> items = taskQueue.enqueueSeries(added);
            log("Queue me add kar diya (" + items.size() + " task): " + added);
            addTranscript("You", command);
            noteUserTurn(command);
            syncContextQueue();
            refreshSessionPanel();
            processNextTask();
            return;
        }
        String correction = TaskQueue.correction(command);
        if (correction != null && (taskRunning || taskQueue.pendingCount() > 0)) {
            TaskQueue.Item changed = taskQueue.modifyNext(correction);
            log("Samajh gaya, badal diya. Agla task: " + changed.text);
            addTranscript("You", command);
            noteUserTurn(command);
            syncContextQueue();
            refreshSessionPanel();
            processNextTask();
            return;
        }
        if (lowCmd.equals("baat karo") || lowCmd.equals("orbit se baat karo")
                || lowCmd.equals("session start karo") || lowCmd.equals("hey orbit")
                || lowCmd.equals("hello orbit") || lowCmd.equals("orbit")) {
            startSession(true);
            return;
        }
        if (lowCmd.equals("session band karo") || lowCmd.equals("bye orbit")
                || lowCmd.equals("alvida")) {
            endSession(true);
            return;
        }

        if (handleMacroCommand(command)) return;

        // ---- normal command / series of tasks ----
        // Typed and voice share this dispatch; a real command
        // resets the post-wake retry budget either way (v2.5).
        awaitingPostWakeCommand = false;
        postWake.commandHeard(command);
        if (!sessionActive) startSession(false);
        log("\nYou: " + command);
        addTranscript("You", command);
        noteUserTurn(command);
        java.util.List<TaskQueue.Item> items = taskQueue.enqueueSeries(command);
        if (items.size() > 1) {
            StringBuilder sb = new StringBuilder();
            sb.append(items.size()).append(" tasks queue me daal diye:\n");
            for (int i = 0; i < items.size(); i++) {
                sb.append(i + 1).append(". ").append(items.get(i).text).append('\n');
            }
            log(sb.toString().trim());
            speak(items.size() + " tasks samajh gaya. Ek ek karke karta hun.");
        }
        syncContextQueue();
        refreshSessionPanel();
        if (taskQueue.isPaused()) {
            // v1.1: a fresh explicit command means "act now". A queue
            // paused by an old "ruko" must not swallow every later
            // heard command (heard-but-does-not-act root cause).
            taskQueue.resume();
            log("Queue PAUSED thi — naya command mila, isliye resume karke "
                    + "abhi dispatch kar raha hun. Rokna ho to \"ruko\" bolo.");
        } else if (taskRunning) {
            log("Current task chal raha hai; ye queue position "
                    + (taskQueue.pendingCount() + 1)
                    + " par hai aur apni baari par chalega.");
        }
        log("Dispatch: " + items.size() + " task queue me · Mode: "
                + currentMode().wireName + " · pending="
                + taskQueue.pendingCount());
        processNextTask();
    }

    private void noteUserTurn(String command) {
        sessionTurns.add("You: " + command);
        if (conversationContext != null) {
            conversationContext.addTurn("You", command);
            conversationContext.noteUserCommand(command);
        }
    }

    private void noteOrbitTurn(String reply) {
        if (reply == null || reply.trim().isEmpty()) return;
        sessionTurns.add("Orbit: " + reply.trim());
        if (conversationContext != null) {
            conversationContext.addTurn("Orbit", reply.trim());
        }
    }

    private void syncContextQueue() {
        if (conversationContext != null) {
            conversationContext.setPending(taskQueue.pendingTexts());
        }
    }

    private void pauseQueue(boolean announce) {
        taskQueue.pause();
        interruptSpeaking();
        String reply = "Ruk gaya. Queue pause hai — \"continue karo\" bolo to aage badhunga.";
        log("Orbit: " + reply);
        addTranscript("Orbit", reply);
        noteOrbitTurn(reply);
        refreshSessionPanel();
        if (announce && sessionActive) startSessionListening();
    }

    private void resumeQueue() {
        taskQueue.resume();
        log("Orbit: Continue kar raha hun.");
        addTranscript("Orbit", "Continue kar raha hun.");
        refreshSessionPanel();
        processNextTask();
    }

    /** Run queued tasks sequentially; progress is shown in the panel/log. */
    private void processNextTask() {
        if (taskRunning) { refreshSessionPanel(); return; }
        TaskQueue.Item item = taskQueue.next();
        if (item == null && taskQueue.current() != null && !taskRunning) {
            // Ghost current task (finished/cancelled without clearing)
            // must never block every later heard command forever.
            trace("queue ghost current cleared: "
                    + taskQueue.current().text);
            postWakeStage(PostWakeFlow.Stage.FAILED,
                    "atka hua purana task clear kiya, queue aage badhi");
            taskQueue.finishCurrent(false, "ghost task cleared (v2.5)");
            processNextTask();
            return;
        }
        if (item == null) {
            refreshSessionPanel();
            if (taskQueue.isPaused()) {
                log("Queue paused hai. \"continue karo\" bolo ya naya "
                        + "command do — main sun raha hun.");
                if (sessionActive && !sessionMuted && !sessionSpeaking) {
                    sessionHandler.postDelayed(this::startSessionListening, 400);
                }
            } else if (sessionActive) {
                // Series finished: stay in session for follow-ups.
                sessionHandler.postDelayed(() -> {
                    if (sessionActive && !taskRunning && !sessionSpeaking
                            && !sessionMuted) startSessionListening();
                }, 400);
            } else if (!sessionActive) {
                resumeWakeListening();
            }
            return;
        }
        taskRunning = true;
        refreshSessionPanel();
        log("▶ Task: " + item.text
                + (taskQueue.pendingCount() > 0
                        ? "  (" + taskQueue.pendingCount() + " aur queue me)" : ""));
        trace("task start: " + item.text);
        runSingleTask(item);
        // Do NOT restart the recognizer while AI/task is thinking: that
        // competed for the mic and could wedge the session. Barge-in
        // listening starts only while Orbit is speaking; follow-up
        // listening resumes when the task reaches a terminal state.
    }

    private void finishCurrentTask(boolean ok, String result) {
        finishCurrentTask(taskQueue.current(), ok, result);
    }

    private void finishCurrentTask(TaskQueue.Item expected, boolean ok,
                                   String result) {
        TaskQueue.Item current = taskQueue.current();
        if (expected != null && current != expected) {
            // Already cancelled/interrupted and queue moved on. Still
            // clear running flags if nothing is actually current, or
            // every later command queues behind a ghost task.
            trace("finishCurrentTask mismatch expected=" + expected.text
                    + " current=" + (current == null ? "null" : current.text));
            if (current == null && taskRunning) {
                taskRunning = false;
                sessionHandler.removeCallbacks(taskHeartbeatRunnable);
                sessionHandler.removeCallbacks(taskWatchdogRunnable);
                processNextTask();
            }
            return;
        }
        taskQueue.finishCurrent(ok, result);
        taskRunning = false;
        taskPhase = "";
        activeWorkerThread = null;
        sessionHandler.removeCallbacks(taskHeartbeatRunnable);
        sessionHandler.removeCallbacks(taskWatchdogRunnable);
        trace("task terminal ok=" + ok + " result=" + result
                + " elapsed=" + elapsedTaskSeconds() + "s");
        log("■ Terminal result: " + (ok ? "DONE" : "FAILED/CANCELLED")
                + " — " + result);
        postWakeStage(ok ? PostWakeFlow.Stage.DONE
                        : PostWakeFlow.Stage.FAILED,
                (lastRoute == null ? "" : lastRoute + " · ") + result);
        if (ok) ListeningDiagnostics.plainDone();
        else ListeningDiagnostics.plainFailed(result);
        refreshListeningDiagnostics();
        if (OrbStateBus.current() == OrbState.THINKING) {
            OrbStateBus.set(sessionActive ? OrbState.LISTENING : OrbState.IDLE);
        }
        if (current != null && conversationContext != null) {
            conversationContext.noteCompleted(current.text, result);
        }
        syncContextQueue();
        touchSession();
        refreshSessionPanel();
        if (listenAfterTask && taskQueue.pendingCount() == 0
                && sessionActive && !sessionMuted && !sessionSpeaking) {
            listenAfterTask = false;
            sessionHandler.postDelayed(this::startSessionListening, 400);
            return;
        }
        processNextTask();
    }

    private long elapsedTaskSeconds() {
        return taskStartedAt <= 0 ? 0
                : Math.max(0, (System.currentTimeMillis() - taskStartedAt) / 1000);
    }

    private void startTaskHeartbeat() {
        sessionHandler.removeCallbacks(taskHeartbeatRunnable);
        sessionHandler.post(taskHeartbeatRunnable);
    }

    private void startTaskWatchdog(TaskQueue.Item item, int generation,
                                   long timeoutMs, String phase,
                                   OrbitEngine.Result fallback,
                                   String fallbackCommand, Mode fallbackMode) {
        taskPhase = phase;
        taskDeadlineItem = item;
        taskDeadlineGeneration = generation;
        taskDeadlineAt = System.currentTimeMillis() + timeoutMs;
        taskTimeoutFallback = fallback;
        taskTimeoutCommand = fallbackCommand == null ? "" : fallbackCommand;
        taskTimeoutMode = fallbackMode == null ? Mode.DRY_RUN : fallbackMode;
        sessionHandler.removeCallbacks(taskWatchdogRunnable);
        sessionHandler.postDelayed(taskWatchdogRunnable,
                Math.min(timeoutMs + 50, 5000));
        trace("watchdog armed phase=" + phase + " timeout="
                + (timeoutMs / 1000) + "s");
    }

    /** Stop AI/worker/dialog/recognizer work without touching the queue. */
    private void cancelCurrentTaskInternal(String reason, boolean announce) {
        trace("cancel current task: " + reason);
        executionGeneration++;
        activeTaskGeneration = executionGeneration;
        taskTimeoutFallback = null;
        sessionHandler.removeCallbacks(taskWatchdogRunnable);
        sessionHandler.removeCallbacks(taskHeartbeatRunnable);
        try { AiPlanner.cancelActive(); } catch (Exception ignored) {}
        Thread worker = activeWorkerThread;
        if (worker != null) {
            try { worker.interrupt(); } catch (Exception ignored) {}
        }
        activeWorkerThread = null;
        if (confirmationDialog != null) {
            try { confirmationDialog.dismiss(); } catch (Exception ignored) {}
            confirmationDialog = null;
        }
        if (sessionSpeaking) interruptSpeaking();
        cancelRecognizer();
        if (OrbStateBus.current() == OrbState.THINKING
                || OrbStateBus.current() == OrbState.ASKING) {
            OrbStateBus.set(sessionActive ? OrbState.LISTENING : OrbState.IDLE);
        }
        if (announce) toast("Task cancel kar diya");
    }

    /** User-facing cancel: current task reaches a terminal state now. */
    private void cancelCurrentTask(String reason) {
        TaskQueue.Item current = taskQueue.current();
        if (!taskRunning || current == null) {
            trace("cancel requested but no task running");
            if (sessionSpeaking) {
                interruptSpeaking();
                startSessionListening();
            } else if (sessionActive && !sessionMuted) {
                startSessionListening();
            }
            return;
        }
        String result = "Cancelled by user (" + reason + ") after "
                + elapsedTaskSeconds() + "s.";
        cancelCurrentTaskInternal(reason, true);
        log("Orbit: " + result);
        addTranscript("Orbit", result);
        noteOrbitTurn(result);
        speak(result);
        finishCurrentTask(current, false, result);
    }

    private void runSingleTask(TaskQueue.Item item) {
        final String command = item.text;
        final Mode mode = currentMode();
        final int generation = ++executionGeneration;
        activeTaskGeneration = generation;
        taskStartedAt = System.currentTimeMillis();
        replanAttempts = 0;
        taskPhase = "planning";
        taskPlanMs = -1; taskExecStartedAt = 0;
        OrbStateBus.set(OrbState.THINKING);
        ListeningDiagnostics.plainDispatched(
                "\"" + command + "\" (" + mode.wireName + ")");
        log("▶ Execution start: \"" + command + "\" · Mode: "
                + mode.wireName + " · queue pending="
                + taskQueue.pendingCount());
        log("Karta hun…"); // instant ack, no silent wait
        trace("planning start mode=" + mode.wireName + " command=" + command);
        log("Route decision pending: skill/cache/tiny-AI check chal raha hai…");
        startTaskHeartbeat();
        // Hard overall planning deadline even before we know if AI is needed.
        startTaskWatchdog(item, generation,
                (aiTimeoutSeconds() + 15) * 1000L,
                "planning", null, command, mode);
        final boolean useAiSetting = aiSwitch != null ? aiSwitch.isChecked()
                : OrbitPrefs.aiEnabled(this);
        final String model = aiModelInput == null ? AiPlanner.DEFAULT_MODEL
                : aiModelInput.getText().toString().trim();
        final String endpoint = aiEndpoint();
        final int aiTimeoutMs = aiTimeoutSeconds() * 1000;
        saveAiEndpointSettings();
        AppHandoff.Request handoff = AppHandoff.parse(command);
        if (handoff != null) {
            handleAppHandoff(item, handoff, mode);
            return;
        }

        // Engine, accessibility snapshot, context file reads and HTTP all
        // run OFF the UI thread. The orb/UI must stay responsive and the
        // cancel button/orb tap must work while AI is thinking.
        Thread planner = new Thread(() -> {
            OrbitEngine.Result result;
            try {
                trace("engine process start");
                OrbitEngine localEngine = engine;
                if (localEngine == null) {
                    localEngine = new OrbitEngine(getFilesDir());
                    engine = localEngine;
                }
                result = localEngine.process(command, mode);
                trace("engine process done instant=" + result.instant
                        + " steps=" + (result.plan == null ? 0 : result.plan.steps.size()));
            } catch (Throwable t) {
                CrashLog.record(this, "engine.process", t);
                trace("engine error " + t);
                runOnUiThread(() -> {
                    if (generation != executionGeneration) return;
                    OrbStateBus.set(OrbState.IDLE);
                    String msg = "Engine error — " + t.getMessage()
                            + ". Diagnostics/trace me log saved hai.";
                    log("Orbit: " + msg);
                    speak(msg);
                    finishCurrentTask(item, false, msg);
                });
                return;
            }
            if (generation != executionGeneration) {
                trace("planning abandoned after engine (cancelled)");
                return;
            }
            final OrbitEngine.Result ruleResult = result;
            // Hybrid Fast Mode: confident skill first (instant), tiny AI
            // only for unknown/complex. Skill failure escalates to AI
            // via execute() replan (replanAiEnabled set in handleResult).
            IntentParser.Parsed parsedIntent = IntentParser.parse(command);
            trace("understanding " + parsedIntent.describe());
            // v2.5: confident instant skill ALWAYS first. Fast Mode
            // off / Claude bridge signed-in / local AI on must never
            // make a known command ("volume kam karo", Devanagari
            // included) wait on planning — that was a post-wake
            // "suna par kaam nahi kiya" path.
            if (result.plan != null) {
                CommandPlanner.Plan skill = parsedIntent.skillPlan;
                if (skill != null && !skill.steps.isEmpty()
                        && parsedIntent.confident()) {
                    taskPlanMs = 0;
                    runOnUiThread(() -> {
                        if (generation != executionGeneration) return;
                        sessionHandler.removeCallbacks(taskWatchdogRunnable);
                        taskTimeoutFallback = null;
                        lastRoute = "Skill (instant)";
                        postWakeStage(PostWakeFlow.Stage.ROUTE,
                                "Skill (instant), no Claude/AI wait — "
                                        + command);
                        log("Route: Skill (instant) — " + parsedIntent.describe()
                                + "\nMechanism: " + ExecutorPolicy.describe(skill)
                                + "\n" + skill.describe()
                                + (useAiSetting ? "\nFail hua to tiny AI ko escalate karunga." : ""));
                        OrbitEngine.Result r = new OrbitEngine.Result(skill, "",
                                true, ruleResult.verdict, ruleResult.effectiveCommand);
                        handleResult(r, command, mode, "", useAiSetting);
                    });
                    return;
                }
            }
            boolean bridgeReady = CliBridge.canRoute(
                    OrbitPrefs.bridgeProvider(this), OrbitPrefs.bridgeToken(this),
                    OrbitPrefs.bridgeVerifiedProvider(this),
                    OrbitPrefs.bridgeVerifiedFingerprint(this));
            if (!bridgeReady && CliBridge.configured(
                    OrbitPrefs.bridgeProvider(this),
                    OrbitPrefs.bridgeToken(this))) {
                trace("bridge configured but NOT verified signed-in; "
                        + "bridge route skipped (status check pehle)");
            }
            boolean useAi = (useAiSetting || bridgeReady)
                    && !result.instant && result.plan != null;
            if (!useAi) {
                runOnUiThread(() -> {
                    if (generation != executionGeneration) return;
                    if (!ruleResult.effectiveCommand.equals(command)) {
                        log("Samjha: " + ruleResult.effectiveCommand);
                    }
                    if (!useAiSetting && !ruleResult.instant) {
                        log("AI ko instruction NAHI bheji: offline AI actions "
                                + "toggle OFF hai. Rule fallback plan use kar raha hun.");
                    } else if (ruleResult.instant) {
                        log("AI ko instruction NAHI bheji: ye instant/trivial "
                                + "command hai (\"" + command + "\"). Compound, "
                                + "search aur volume commands AI ko jaate hain.");
                    } else if (ruleResult.plan == null) {
                        log("AI ko instruction NAHI bheji: local direct answer "
                                + "(memory/time/stop).");
                    }
                    lastRoute = ruleResult.instant ? "Skill (instant)" : "Rule fallback";
                    log("Route: " + lastRoute);
                    handleResult(ruleResult, command, mode, "", false);
                });
                return;
            }
            try {
                trace("screen snapshot start");
                String context = contextForAi();
                // v1.0 plan cache: validated plan originally made by local AI.
                String cacheKey = PlanCache.key(command, context, mode);
                if (OrbitPrefs.fastMode(this)) {
                    AiPlanner.AiResult cached = PlanCache.get(cacheKey);
                    if (cached != null
                            && AiPlanner.coverageFeedback(command, cached.plan).isEmpty()) {
                        taskPlanMs = 0;
                        runOnUiThread(() -> {
                            if (generation != executionGeneration) return;
                            sessionHandler.removeCallbacks(taskWatchdogRunnable);
                            taskTimeoutFallback = null;
                            lastRoute = "AI plan cache"; log("Route: AI plan cache hit (planned by local AI earlier, "
                                    + "0ms):\n" + cached.plan.describe());
                            refreshPerf();
                            OrbitEngine.Result r = new OrbitEngine.Result(
                                    cached.plan, cached.answer, false,
                                    ruleResult.verdict, ruleResult.effectiveCommand);
                            handleResult(r, command, mode, cached.answer, true);
                        });
                        return;
                    }
                }
                final String planCacheKey = cacheKey;
                long planStarted = System.currentTimeMillis();
                runOnUiThread(() -> {
                    if (generation != executionGeneration) return;
                    taskPhase = "AI planning " + endpoint;
                    log("Local AI se plan maang raha hun (" + endpoint
                            + ", timeout " + aiTimeoutSeconds()
                            + "s, cancel: orb tap)…");
                    // Watchdog covers plan + up to 2 coverage replans.
                    startTaskWatchdog(item, generation,
                            (aiTimeoutMs + 8000L) * 3L,
                            taskPhase, ruleResult, command, mode);
                });
                // AI plans; deterministic code only VALIDATES coverage and
                // feeds gaps back to the AI (max 2 replans).
                AiPlanner.AiResult ai = null;
                String feedback = "";
                for (int attempt = 0; attempt <= 2; attempt++) {
                    if (generation != executionGeneration) return;
                    String screen = (!OrbitPrefs.fastMode(this)
                            || AiPlanner.needsScreen(command) || attempt > 0)
                            ? screenSummaryForAi()
                            : "fg=" + foregroundPackage();
                    log("Sending to local AI: \"" + command + "\""
                            + " | endpoint=" + endpoint
                            + " | model=" + model
                            + " | attempt=" + (attempt + 1)
                            + " | time=" + new java.text.SimpleDateFormat(
                                    "HH:mm:ss", Locale.ROOT)
                                    .format(new java.util.Date()));
                    trace("AI plan attempt=" + attempt + " screenChars="
                            + screen.length() + " contextChars=" + context.length());
                    if (bridgeReady) {
                        ai = CliBridge.plan(OrbitPrefs.bridgeProvider(this),
                                OrbitPrefs.bridgeToken(this), command, screen,
                                context, mode,
                                attempt == 0 ? "" : "PREVIOUS PLAN FAILED: "
                                        + feedback + " Return a NEW complete JSON plan.");
                    } else if (attempt == 0) {
                        ai = AiPlanner.plan(command, screen, mode, model,
                                context, endpoint, aiTimeoutMs);
                    } else {
                        final int attemptNo = attempt;
                        runOnUiThread(() -> {
                            if (generation != executionGeneration) return;
                            taskPhase = "AI replan " + attemptNo + "/2";
                            log("AI plan incomplete — local AI ko feedback dekar "
                                    + "replan maang raha hun (" + attemptNo + "/2)…");
                        });
                        ai = AiPlanner.replan(command, screen, mode, model,
                                context, endpoint, aiTimeoutMs,
                                ai.plan.describe(), feedback);
                    }
                    feedback = AiPlanner.coverageFeedback(command, ai.plan);
                    if (feedback.isEmpty()) {
                        PlanCache.put(planCacheKey, command, ai);
                    }
                    trace("AI coverage attempt=" + attempt + " feedback="
                            + (feedback.isEmpty() ? "ok" : feedback));
                    if (feedback.isEmpty()) break;
                }
                taskPlanMs = System.currentTimeMillis() - planStarted;
                final AiPlanner.AiResult finalAi = ai;
                final String finalFeedback = feedback;
                runOnUiThread(() -> {
                    if (generation != executionGeneration) {
                        trace("AI result ignored (cancelled/superseded)");
                        return;
                    }
                    sessionHandler.removeCallbacks(taskWatchdogRunnable);
                    taskTimeoutFallback = null;
                    if (!ruleResult.effectiveCommand.equals(command)) {
                        log("Samjha: " + ruleResult.effectiveCommand);
                    }
                    if (!finalFeedback.isEmpty()) {
                        String msg = "Local AI ka plan 2 replans ke baad bhi "
                                + "incomplete hai (" + finalFeedback + "). "
                                + "Rule fallback plan use kar raha hun.";
                        log(msg);
                        trace("AI coverage failed after replans, rule fallback");
                        handleResult(ruleResult, command, mode, "", false);
                        return;
                    }
                    if (conversationContext != null) {
                        conversationContext.setLastPlan(finalAi.plan.describe());
                    }
                    lastRoute = bridgeReady ? "Termux CLI bridge (" + OrbitPrefs.bridgeProvider(this) + " plan, no API key)" : "Local AI planner (tiny brain)";
                    log("Route: Local AI planner (tiny brain)\nLocal AI plan:\n" + finalAi.plan.describe());
                    if (AiPlanner.plannerSlow()) {
                        log("Note: planner slow tha ("
                                + AiPlanner.lastPlannerLatencyMs()
                                + "ms). 1.5B model se planning kaafi fast "
                                + "hogi — 'Use 1.5B model' button dabao.");
                    }
                    OrbitEngine.Result aiResult = new OrbitEngine.Result(
                            finalAi.plan, finalAi.answer, false, ruleResult.verdict,
                            ruleResult.effectiveCommand);
                    handleResult(aiResult, command, mode, finalAi.answer, true);
                });
            } catch (Exception e) {
                if (!(e instanceof AiPlanner.AiCancelledException)) {
                    CrashLog.record(this, "ai planner", e);
                    refreshErrorView();
                }
                trace("AI planner failed " + e);
                runOnUiThread(() -> {
                    if (generation != executionGeneration) return;
                    sessionHandler.removeCallbacks(taskWatchdogRunnable);
                    taskTimeoutFallback = null;
                    String msg = "Local AI planning unavailable (" + endpoint + "): "
                            + e.getMessage()
                            + ". Test AI connection se endpoint check karo. "
                            + (AiPlanner.plannerSlow()
                                    ? "Planner slow/timeout hua — 1.5B model "
                                            + "('Use 1.5B model' button) ya "
                                            + "timeout badhao. " : "")
                            + "Ab rule fallback plan use kar raha hun.";
                    log(msg);
                    if (aiStatusView != null) aiStatusView.setText(msg);
                    handleResult(ruleResult, command, mode, "", false);
                });
            }
        }, "orbit-planner");
        activeWorkerThread = planner;
        planner.start();
    }

    /** Visible-screen summary for the AI prompt. Passwords never included. */
    private String screenSummaryForAi() {
        try {
            OrbitAccessibilityService service = OrbitAccessibilityService.getInstance();
            if (service == null) return "(accessibility service OFF)";
            StringBuilder sb = new StringBuilder();
            sb.append("Foreground app package: ")
                    .append(service.foregroundPackage()).append('\n');
            int shown = 0;
            for (OrbitAccessibilityService.UiNode node : service.snapshot(24)) {
                if (node.label().isEmpty() && node.hint.isEmpty() && !node.editable) continue;
                String label = node.label().isEmpty() ? node.hint : node.label();
                sb.append("- ").append(label);
                if (node.editable) sb.append(" [text field]");
                else if (node.clickable) sb.append(" [clickable]");
                sb.append('\n');
                if (++shown >= 18) break;
            }
            return sb.length() == 0 ? "(nothing readable on screen)" : sb.toString();
        } catch (Throwable t) {
            return "(screen snapshot failed)";
        }
    }


    /** No-API-key subscription handoff: open official app/browser,
     *  copy/prefill prompt, user logs in and sends there themselves. */
    private void handleAppHandoff(TaskQueue.Item item,
                                  AppHandoff.Request req, Mode mode) {
        lastRoute = "App handoff (subscription, no API key)";
        String web = req.appName.equals("Gemini")
                ? "https://gemini.google.com/"
                : req.appName.equals("Claude")
                        ? "https://claude.ai/"
                        : "https://chatgpt.com/";
        log("Route: " + lastRoute + "\n" + req.describe()
                + "\nPrompt: " + req.prompt
                + "\nLogin sirf official " + req.appName
                + " app/browser me hoga; Orbit credentials/cookies "
                + "nahi dekhta ya store karta.");
        if (mode == Mode.DRY_RUN || mode == Mode.GUIDE) {
            String reply = "Dry-run: " + req.appName
                    + " kholkar prompt copy kar dunga, tum paste karke "
                    + "send karna. Abhi kuch touch nahi kiya.";
            speak(reply);
            finishCurrentTask(item, true, reply);
            return;
        }
        DevTools.copy(this, "Orbit prompt for " + req.appName, req.prompt);
        boolean opened = false;
        try {
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("text/plain");
            send.setPackage(req.packageName);
            send.putExtra(Intent.EXTRA_TEXT, req.prompt);
            send.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(send);
            opened = true;
        } catch (Exception ignored) {}
        if (!opened) {
            try {
                Intent launch = getPackageManager()
                        .getLaunchIntentForPackage(req.packageName);
                if (launch != null) {
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(launch);
                    opened = true;
                }
            } catch (Exception ignored) {}
        }
        if (!opened) {
            try {
                Intent browser = new Intent(Intent.ACTION_VIEW,
                        android.net.Uri.parse(web));
                browser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(browser);
                opened = true;
            } catch (Exception ignored) {}
        }
        String reply = opened
                ? req.appName + " khol diya. Prompt copy ho gaya hai — "
                        + "paste karke review karo, phir send karo. "
                        + "Subscription login wahi official app/browser "
                        + "me hoga."
                : req.appName + " app/browser khul nahi paya. Prompt "
                        + "copy ho gaya hai; app install karke ya "
                        + web + " kholkar paste karo.";
        toast("Prompt copy ho gaya, paste karke send karo");
        log("Orbit: " + reply);
        addTranscript("Orbit", reply);
        noteOrbitTurn(reply);
        speak(reply);
        finishCurrentTask(item, opened, reply);
    }

    private void handleResult(OrbitEngine.Result result, String input,
                              Mode mode, String aiAnswer, boolean aiPlanned) {
        replanCommand = input;
        replanMode = mode;
        replanAiEnabled = aiPlanned;
        // replanAttempts reset per task in runSingleTask
        if (result.plan != null && !result.plan.steps.isEmpty()) {
            boolean allUnknown = true;
            for (CommandPlanner.Step st : result.plan.steps) {
                if (st.action != CommandPlanner.Action.UNKNOWN) {
                    allUnknown = false; break;
                }
            }
            if (allUnknown && (aiAnswer == null || aiAnswer.isEmpty())) {
                String reply = AppHandoff.unknownReply(input);
                lastRoute = "Clarifying question (short spoken reply)";
                log("Route: " + lastRoute + "\nOrbit: " + reply
                        + "\n" + AppHandoff.unknownOptions(input));
                addTranscript("Orbit", reply);
                noteOrbitTurn(reply);
                speak(reply);
                finishCurrentTask(true, reply);
                return;
            }
        }
        if (result.plan == null || result.plan.steps.isEmpty()) {
            String reply = aiAnswer != null && !aiAnswer.isEmpty()
                    ? aiAnswer : result.reply;
            if (reply == null || reply.trim().isEmpty()) {
                reply = "Samajh nahi aaya: \"" + input + "\". Thoda aur "
                        + "batao — kya karna hai? Jaise: YouTube kholo, "
                        + "volume kam karo, ya screen padho.";
                log("Route: clarifying question (no skill/AI plan)");
            }
            if (SafetyGate.isStop(input)) {
                executionGeneration++;
                interruptSpeaking();
            }
            log("Orbit: " + reply);
            addTranscript("Orbit", reply);
            noteOrbitTurn(reply);
            speak(reply);
            if (OrbStateBus.current() == OrbState.THINKING) OrbStateBus.set(OrbState.IDLE);
            finishCurrentTask(true, reply);
            return;
        }
        CommandPlanner.Plan plan = result.plan;
        if (conversationContext != null) {
            conversationContext.setLastPlan(plan.describe());
        }
        if (aiAnswer != null && !aiAnswer.isEmpty()) {
            log("Offline AI: " + aiAnswer);
            addTranscript("Orbit", aiAnswer);
            noteOrbitTurn(aiAnswer);
        }
        log((mode == Mode.DRY_RUN ? "Plan (dry-run, nothing touched):\n"
                : mode == Mode.GUIDE ? "Guide plan (main sirf bataunga):\n" : "Plan:\n")
                + plan.describe()
                + (result.instant ? "\n(route: Skill instant — no AI wait)"
                        : aiPlanned
                                ? "\n(route: " + lastRoute + "; safety-validated, verified step by step)"
                                : "\n(route: Rule fallback — AI unavailable/OFF)"));
        if (mode == Mode.DRY_RUN || mode == Mode.GUIDE) {
            previewTouchPlan(plan);
            OrbStateBus.set(OrbState.IDLE);
            String spoken = aiAnswer != null && !aiAnswer.isEmpty() ? aiAnswer
                    : mode == Mode.GUIDE
                    ? "Guide mode. Plan ready hai, maine kuch touch nahi kiya."
                    : "Dry run. Plan ready hai, maine kuch touch nahi kiya.";
            speak(spoken);
            lastTiming = "Timing: heard→plan " + taskPlanMs + "ms · total "
                    + (System.currentTimeMillis() - taskStartedAt) + "ms (dry-run)";
            log(lastTiming); refreshPerf();
            finishCurrentTask(true, mode == Mode.GUIDE ? "guide plan shown" : "dry-run plan shown");
            return;
        }
        if (result.verdict.decision == SafetyGate.Decision.DENY) {
            OrbStateBus.set(OrbState.IDLE);
            log("Orbit: " + result.verdict.reason);
            addTranscript("Orbit", result.verdict.reason);
            noteOrbitTurn(result.verdict.reason);
            speak(result.verdict.reason);
            finishCurrentTask(false, result.verdict.reason);
            return;
        }
        if (plan.risky || result.verdict.decision == SafetyGate.Decision.CONFIRM) {
            OrbStateBus.set(OrbState.ASKING); // amber: Orbit asks first
            taskPhase = "waiting confirmation";
            trace("confirmation needed risky=" + plan.risky
                    + " foreground=" + activityForeground);
            addTranscript("Orbit", "Ye risky hai. Allow karun? " + plan.describe());
            log("Confirmation waiting: AI plan ready hai, execution Allow/Don't par ruka hai.");
            speak("Ye risky hai. Orbit app me Allow ya Don't dabao.");
            if (!activityForeground) {
                try {
                    Intent bring = new Intent(this, MainActivity.class);
                    bring.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                            | Intent.FLAG_ACTIVITY_SINGLE_TOP
                            | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
                    startActivity(bring);
                    trace("confirmation: brought Orbit to foreground");
                } catch (Exception e) {
                    trace("confirmation foreground failed " + e);
                }
            }
            final int confirmGeneration = executionGeneration;
            TaskQueue.Item current = taskQueue.current();
            if (current != null) {
                startTaskWatchdog(current, confirmGeneration, 60_000,
                        "waiting confirmation", null, input, mode);
            }
            confirmationDialog = new AlertDialog.Builder(this)
                    .setTitle("Orbit asks first")
                    .setMessage("Ye command risky lagti hai:\n\n\"" + plan.original
                            + "\"\n\n" + plan.describe() + "\n\nAllow karun?"
                            + "\n\n60 seconds me jawab nahi mila to cancel ho jayega.")
                    .setPositiveButton("Allow", (d, w) -> {
                        confirmationDialog = null;
                        sessionHandler.removeCallbacks(taskWatchdogRunnable);
                        trace("confirmation allowed");
                        if (confirmGeneration == executionGeneration) execute(plan);
                    })
                    .setNegativeButton("Don't", (d, w) -> {
                        confirmationDialog = null;
                        sessionHandler.removeCallbacks(taskWatchdogRunnable);
                        trace("confirmation declined");
                        OrbStateBus.set(OrbState.IDLE);
                        log("Cancelled. Kuch nahi kiya.");
                        addTranscript("Orbit", "Theek hai, nahi kiya. Aur bolo?");
                        noteOrbitTurn("Theek hai, nahi kiya.");
                        speakSession("Theek hai, nahi kiya. Aur bolo?");
                        finishCurrentTask(false, "user declined");
                    })
                    .setOnCancelListener(d -> {
                        confirmationDialog = null;
                        sessionHandler.removeCallbacks(taskWatchdogRunnable);
                        trace("confirmation dialog cancelled");
                        OrbStateBus.set(OrbState.IDLE);
                        finishCurrentTask(false, "confirmation cancelled");
                    })
                    .show();
            return;
        }
        if (needsAccessibility(plan)
                && OrbitAccessibilityService.getInstance() == null) {
            String msg = "Accessibility OFF hai — ye action nahi chal sakta. "
                    + "Upar 'Enable Accessibility Service' se Orbit ON karo, "
                    + "phir dobara bolo. Plan ready tha:\n" + plan.describe();
            log("Orbit: " + msg);
            addTranscript("Orbit", msg);
            speak("Accessibility OFF hai. Pehle Orbit Accessibility ON karo.");
            OrbStateBus.set(OrbState.ASKING);
            finishCurrentTask(false, "Accessibility OFF — action blocked");
            return;
        }
        execute(plan);
    }

    private boolean needsAccessibility(CommandPlanner.Plan plan) {
        return ExecutorPolicy.needsAccessibility(plan);
    }

    private void refreshPerf() {
        runOnUiThread(() -> {
            if (perfView != null) perfView.setText(lastTiming
                    + "\nPlanner avg: " + (AiPlanner.avgPlannerMs() < 0 ? "—"
                            : AiPlanner.avgPlannerMs() + "ms")
                    + " (" + AiPlanner.plannerCount() + " plans)"
                    + " · " + PlanCache.stats());
        });
    }

    private void execute(CommandPlanner.Plan plan) {
        taskExecStartedAt = System.currentTimeMillis();
        final int generation = executionGeneration;
        activeTaskGeneration = generation;
        taskPhase = "executing " + plan.steps.size() + " steps";
        OrbStateBus.set(OrbState.THINKING);
        postWakeStage(PostWakeFlow.Stage.EXECUTE,
                plan.steps.size() + " step(s): " + plan.describe()
                        .replace("\n", " | "));
        trace("execution start steps=" + plan.steps.size()
                + " aiPlanned=" + replanAiEnabled
                + " replanAttempt=" + replanAttempts);
        final String commandForReplan = replanCommand;
        final Mode modeForReplan = replanMode;
        final boolean aiForReplan = replanAiEnabled;
        final String modelForReplan = aiModelInput == null
                ? AiPlanner.DEFAULT_MODEL : aiModelInput.getText().toString().trim();
        final String endpointForReplan = aiEndpoint();
        final int aiTimeoutForReplan = aiTimeoutSeconds() * 1000;
        TaskQueue.Item current = taskQueue.current();
        if (current != null) {
            long timeoutMs = Math.min(420_000L,
                    20_000L + plan.steps.size() * 15_000L
                            + (aiForReplan ? aiTimeoutForReplan * 2L : 0L));
            startTaskWatchdog(current, generation, timeoutMs,
                    taskPhase, null, plan.original, currentMode());
        }
        Thread executor = new Thread(() -> {
            String lastResult = "Done.";
            boolean failed = false;
            String failedStep = "";
            for (CommandPlanner.Step step : plan.steps) {
                if (generation != executionGeneration) {
                    lastResult = "Stopped.";
                    failed = true;
                    break;
                }
                while (taskQueue.isPaused() && generation == executionGeneration) {
                    sleep(300);
                }
                if (generation != executionGeneration) {
                    lastResult = "Stopped.";
                    failed = true;
                    break;
                }
                if (currentMode() == Mode.BACKGROUND
                        && !SafetyGate.backgroundMayRun(step.action.name())) {
                    lastResult = "Background mode: app-switch step skipped ("
                            + step.describe + ").";
                    log("→ " + lastResult);
                    continue;
                }
                trace("step start " + step.action + " " + step.describe
                        + " foreground=" + foregroundPackage());
                long stepStarted = System.currentTimeMillis();
                try {
                    lastResult = executeStep(step);
                    // A step that may have sent, paid or deleted is never done twice.
                    if (isStepFailure(lastResult) && isRetryable(step.action)
                            && !plan.risky && !SafetyGate.isRisky(step.argument + " " + step.describe)
                            && generation == executionGeneration) {
                        trace("step retry once " + step.action
                                + " firstResult=" + lastResult);
                        log("→ Step verify nahi hua, ek baar retry: " + step.describe);
                        sleep(400);
                        lastResult = executeStep(step);
                    }
                } catch (Throwable t) {
                    CrashLog.record(this, "executeStep", t);
                    lastResult = "Step failed: " + t.getMessage();
                }
                trace("step done " + step.action + " in "
                        + (System.currentTimeMillis() - stepStarted)
                        + "ms foreground=" + foregroundPackage()
                        + " result=" + lastResult);
                if (step.action == CommandPlanner.Action.SCROLL_DOWN
                        || step.action == CommandPlanner.Action.SCROLL_UP) {
                    int n = parseAmount(step.argument);
                    if (engine != null) engine.instant().noteScroll(
                            step.action == CommandPlanner.Action.SCROLL_DOWN ? n : -n);
                }
                log("→ " + lastResult);
                if (isStepFailure(lastResult)) {
                    failedStep = step.action + " " + step.describe;
                    failed = true;
                    break;
                }
                sleep(150);
            }
            // Execution failure -> feed back to LOCAL AI for replan (max 2).
            if (failed && aiForReplan && replanAttempts < 2
                    && generation == executionGeneration
                    && !"Stopped.".equals(lastResult)) {
                replanAttempts++;
                final int attempt = replanAttempts;
                final String failure = "Step failed: " + failedStep
                        + " | Result: " + lastResult
                        + " | Foreground: " + foregroundPackage();
                trace("AI execution replan attempt=" + attempt + " " + failure);
                runOnUiThread(() -> {
                    if (generation != executionGeneration) return;
                    taskPhase = "AI replan " + attempt + "/2 after step failure";
                    log("Step fail hua — local AI ko failure feedback dekar "
                            + "replan maang raha hun (" + attempt + "/2)…");
                });
                try {
                    AiPlanner.AiResult ai = AiPlanner.replan(commandForReplan,
                            screenSummaryForAi(), modeForReplan, modelForReplan,
                            contextForAi(), endpointForReplan, aiTimeoutForReplan,
                            plan.describe(), failure);
                    String coverage = AiPlanner.coverageFeedback(commandForReplan, ai.plan);
                    if (!coverage.isEmpty() || ai.plan.steps.isEmpty()) {
                        throw new IllegalStateException(
                                "replan incomplete: " + coverage);
                    }
                    runOnUiThread(() -> {
                        if (generation != executionGeneration) return;
                        log("Local AI replan " + attempt + ":\n" + ai.plan.describe());
                        OrbitEngine.Result result = new OrbitEngine.Result(
                                ai.plan, ai.answer, false,
                                SafetyGate.check(commandForReplan, modeForReplan),
                                commandForReplan);
                        handleResult(result, commandForReplan, modeForReplan,
                                ai.answer, true);
                    });
                    return;
                } catch (Exception e) {
                    if (!(e instanceof AiPlanner.AiCancelledException)) {
                        CrashLog.record(this, "ai replan", e);
                    }
                    trace("AI replan failed " + e);
                    lastResult = lastResult + " Local AI replan bhi fail: "
                            + e.getMessage();
                }
            }
            postWakeStage(PostWakeFlow.Stage.VERIFY,
                    (failed ? "step verify FAIL: " + failedStep + " — "
                            : "step(s) verified — ") + lastResult);
            if (engine != null) engine.memory().addPast(plan.original, lastResult);
            final String doneText = lastResult;
            final boolean ok = !failed;
            runOnUiThread(() -> {
                if (generation != executionGeneration) {
                    trace("execution result ignored (cancelled/superseded)");
                    return;
                }
                sessionHandler.removeCallbacks(taskWatchdogRunnable);
                OrbStateBus.set(OrbState.IDLE);
                long execMs = taskExecStartedAt <= 0 ? 0
                        : System.currentTimeMillis() - taskExecStartedAt;
                lastTiming = PerformanceBudget.timingLine(lastRoute,
                        0, Math.max(0, taskPlanMs), execMs,
                        System.currentTimeMillis() - taskStartedAt);
                log(lastTiming); refreshPerf();
                addTranscript("Orbit", doneText);
                noteOrbitTurn(doneText);
                speak(doneText);
                finishCurrentTask(ok, doneText);
            });
        }, "orbit-executor");
        activeWorkerThread = executor;
        executor.start();
    }

    private static boolean isRetryable(CommandPlanner.Action action) {
        switch (action) {
            case OPEN_APP:
            case TAP_TEXT:
            case TAP_CONTENT_DESCRIPTION:
            case TYPE_TEXT:
            case PRESS_ENTER:
            case YOUTUBE_SEARCH:
            case SEARCH_IN_APP:
            case TOUCH:
                return true;
            default:
                return false;
        }
    }

    private String foregroundPackage() {
        OrbitAccessibilityService service = OrbitAccessibilityService.getInstance();
        return service == null ? "(accessibility OFF)" : service.foregroundPackage();
    }

    private static boolean isStepFailure(String r) {
        return Verifier.isFailure(r);
    }

    private static int parseAmount(String argument) {
        try {
            return Math.max(1, Math.min(10, Integer.parseInt(argument.trim())));
        } catch (Exception e) {
            return 1;
        }
    }

    /** Dry-run/guide cursor preview: show planned touch, execute nothing. */
    private void previewTouchPlan(CommandPlanner.Plan plan) {
        OrbitAccessibilityService service =
                OrbitAccessibilityService.getInstance();
        for (CommandPlanner.Step step : plan.steps) {
            if (step.action == CommandPlanner.Action.TOUCH) {
                com.prashant977.orbit.engine.TouchPlan touch =
                        com.prashant977.orbit.engine.TouchPlan.decode(step.argument);
                if (touch != null) {
                    int[] pts = resolveTouchPoints(touch, service);
                    if (pts != null) {
                        showCursor(pts[0], pts[1], pts[2], pts[3],
                                touch.target, 900);
                        showOrbCaption("Preview: " + touch.describe());
                    }
                }
            } else if (step.action == CommandPlanner.Action.TAP_TEXT
                    || step.action == CommandPlanner.Action.POINT_OUT) {
                if (service != null) {
                    android.graphics.Rect b = service.pointOutBounds(step.argument);
                    if (b != null) {
                        showCursor(b.centerX(), b.centerY(), -1, -1,
                                step.argument, 900);
                    }
                }
            }
        }
    }

    private void showCursor(int x, int y, int x2, int y2,
                            String label, long durationMs) {
        try {
            Intent intent = new Intent(this, OverlayService.class)
                    .setAction(OverlayService.ACTION_CURSOR)
                    .putExtra(OverlayService.EXTRA_X, x)
                    .putExtra(OverlayService.EXTRA_Y, y)
                    .putExtra(OverlayService.EXTRA_X2, x2)
                    .putExtra(OverlayService.EXTRA_Y2, y2)
                    .putExtra(OverlayService.EXTRA_LABEL,
                            label == null ? "" : label)
                    .putExtra(OverlayService.EXTRA_DURATION, durationMs);
            startService(intent);
        } catch (Exception ignored) {}
    }

    /** Resolve normalized/target touch to absolute pixels [x,y,x2,y2]. */
    private int[] resolveTouchPoints(
            com.prashant977.orbit.engine.TouchPlan touch,
            OrbitAccessibilityService service) {
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        int x = touch.x * dm.widthPixels / 1000;
        int y = touch.y * dm.heightPixels / 1000;
        int x2 = touch.x2 > 0 ? touch.x2 * dm.widthPixels / 1000 : -1;
        int y2 = touch.y2 > 0 ? touch.y2 * dm.heightPixels / 1000 : -1;
        if (!touch.target.isEmpty() && service != null) {
            android.graphics.Rect bounds = service.pointOutBounds(touch.target);
            if (bounds != null) {
                int dx = bounds.centerX() - x;
                int dy = bounds.centerY() - y;
                x = bounds.centerX();
                y = bounds.centerY();
                if (x2 >= 0) x2 += dx;
                if (y2 >= 0) y2 += dy;
            } else if (!touch.hasCoords()) {
                return null;
            }
        }
        if (touch.kind == com.prashant977.orbit.engine.TouchPlan.Kind.SCROLL
                && x2 < 0) {
            x2 = x;
            y2 = Math.max(0, y - dm.heightPixels / 3);
        }
        return new int[]{x, y, x2, y2};
    }

    /**
     * Touch executor (v2.4): cursor moves to target, Accessibility
     * gesture runs, then wait-for-success polls screen/package/text
     * until timeout. Failure returns exact reason for retry/replan.
     */
    private String executeTouchStep(CommandPlanner.Step step) {
        OrbitAccessibilityService service =
                OrbitAccessibilityService.getInstance();
        if (service == null) return needAccessibility();
        com.prashant977.orbit.engine.TouchPlan touch =
                com.prashant977.orbit.engine.TouchPlan.decode(step.argument);
        if (touch == null) return "Touch plan invalid tha — replan chahiye.";
        int[] pts = resolveTouchPoints(touch, service);
        if (pts == null) {
            return "\"" + touch.target + "\" screen par nahi mila "
                    + "(foreground=" + foregroundPackage() + ").";
        }
        com.prashant977.orbit.engine.TouchWait.Snapshot before =
                service.touchSnapshot();
        trace("touch start " + touch.describe()
                + " px=" + pts[0] + "," + pts[1] + "→" + pts[2] + "," + pts[3]
                + " foreground=" + before.foregroundPackage);
        showOrbCaption("Cursor: " + touch.describe());
        showCursor(pts[0], pts[1], pts[2], pts[3], touch.target, 750);
        sleep(780); // let cursor arrive before the real gesture
        if (touch.kind == com.prashant977.orbit.engine.TouchPlan.Kind.POINT) {
            return "Cursor \"" + touch.target
                    + "\" par dikhaya (tap nahi kiya, verified target).";
        }
        boolean gestureOk = service.touchGesture(touch.kind,
                pts[0], pts[1],
                pts[2] >= 0 ? pts[2] : pts[0],
                pts[3] >= 0 ? pts[3] : pts[1],
                touch.durationMs);
        if (!gestureOk) {
            return "Touch gesture complete nahi hua: " + touch.describe()
                    + " (foreground=" + foregroundPackage() + ").";
        }
        long deadline = System.currentTimeMillis() + touch.timeoutMs;
        com.prashant977.orbit.engine.TouchWait.Verdict verdict =
                new com.prashant977.orbit.engine.TouchWait.Verdict(
                        false, "waiting");
        while (System.currentTimeMillis() <= deadline) {
            com.prashant977.orbit.engine.TouchWait.Snapshot after =
                    service.touchSnapshot();
            verdict = com.prashant977.orbit.engine.TouchWait.evaluate(
                    before, after, touch.expect);
            if (verdict.success) {
                trace("touch success " + touch.describe()
                        + " wait=" + verdict.reason);
                showOrbCaption("Done ✓ " + verdict.reason);
                return "Touch " + touch.kind.name().toLowerCase(Locale.ROOT)
                        + (touch.target.isEmpty() ? ""
                                : " \"" + touch.target + "\"")
                        + " complete, success verified: " + verdict.reason
                        + " (foreground=" + foregroundPackage() + ").";
            }
            sleep(300);
        }
        trace("touch wait timeout " + touch.describe()
                + " reason=" + verdict.reason);
        return "Touch ke baad success verify nahi hua (" + touch.timeoutMs
                + "ms): " + verdict.reason
                + " (foreground=" + foregroundPackage() + ").";
    }

    private String executeStep(CommandPlanner.Step step) {
        OrbitAccessibilityService service = OrbitAccessibilityService.getInstance();
        switch (step.action) {
            case OPEN_TERMUX:
                runOnUiThread(() -> DevTools.openTermux(this));
                return "Opening Termux.";
            case OPEN_URL:
                runOnUiThread(() -> DevTools.openUrl(this, step.argument));
                return "Opening " + step.argument;
            case COPY_COMMAND: {
                final String[] result = new String[1];
                java.util.concurrent.CountDownLatch latch =
                        new java.util.concurrent.CountDownLatch(1);
                runOnUiThread(() -> {
                    try {
                        result[0] = DevTools.copyCommandAndOpenTermux(
                                this, step.argument);
                    } finally {
                        latch.countDown();
                    }
                });
                try {
                    if (!latch.await(2, java.util.concurrent.TimeUnit.SECONDS)) {
                        return "Termux command copy timeout. Orbit app kholkar dobara try karo.";
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return "Stopped.";
                }
                return result[0] == null
                        ? "Copied '" + step.argument + "'. Run it in Termux after reviewing."
                        : result[0];
            }
            case OPEN_APP: {
                if (!openApp(step.argument)) {
                    return "App nahi mila: " + step.argument
                            + ". Check the name, or install it first.";
                }
                String pkg = KNOWN_APPS.get(
                        step.argument.toLowerCase(Locale.ROOT).trim());
                if (pkg != null && service != null) {
                    boolean foreground = service.waitForPackage(pkg, 6000);
                    trace("open_app verify app=" + step.argument
                            + " expected=" + pkg + " foreground="
                            + service.foregroundPackage() + " ok=" + foreground);
                    if (!foreground) {
                        return "App khulna verify nahi hua: " + step.argument
                                + " (foreground=" + service.foregroundPackage() + ").";
                    }
                } else {
                    sleep(900);
                }
                return "Opened " + step.argument
                        + " (foreground=" + foregroundPackage() + ").";
            }
            case YOUTUBE_SEARCH:
                return youtubeSearch(step.argument);
            case SEARCH_IN_APP:
                return searchInApp(step.argument);
            case READ_SCREEN:
                if (service == null) return needAccessibility();
                return service.readScreenSummary();
            case BACK:
                return service != null && service.globalBack() ? "Back." : needAccessibility();
            case HOME:
                return service != null && service.globalHome() ? "Home." : needAccessibility();
            case RECENTS:
                return service != null && service.globalRecents()
                        ? "Recents opened." : needAccessibility();
            case SPLIT_SCREEN:
                return service != null && service.globalSplitScreen()
                        ? "Split screen: pick the second app below." : needAccessibility();
            case LAST_APP:
                return service != null && service.globalLastApp()
                        ? "Switched to the last app." : needAccessibility();
            case POWER_MENU:
                return service != null && service.globalPowerMenu()
                        ? "Power menu opened." : needAccessibility();
            case QUICK_SETTINGS:
                return service != null && service.globalQuickSettings()
                        ? "Quick Settings opened." : needAccessibility();
            case LOCK_SCREEN:
                return service != null && service.globalLockScreen()
                        ? "Screen locked." : "Lock screen is phone/Android version par available nahi, ya accessibility OFF hai.";
            case NOTIFICATIONS:
                return service != null && service.globalNotifications()
                        ? "Notifications opened." : needAccessibility();
            case SCROLL_DOWN:
            case SCROLL_UP: {
                if (service == null) return needAccessibility();
                boolean down = step.action == CommandPlanner.Action.SCROLL_DOWN;
                int times = parseAmount(step.argument);
                boolean ok = false;
                for (int i = 0; i < times; i++) {
                    ok = service.scroll(down);
                    if (i + 1 < times) sleep(350);
                }
                return ok ? "Scrolled " + (down ? "down" : "up") + " x" + times + "."
                        : needAccessibility();
            }
            case VOLUME_UP:
            case VOLUME_DOWN:
            case SET_VOLUME:
            case MUTE:
            case UNMUTE:
                return executeVolume(step);
            case TAP_TEXT:
            case TAP_CONTENT_DESCRIPTION:
                if (service == null) return needAccessibility();
                if (step.argument.startsWith("#")) {
                    int n = parseAmount(step.argument.substring(1));
                    return service.tapNumbered(n)
                            ? "Number " + n + " tap kar diya (verified)."
                            : "Number " + n + " screen par nahi mila — "
                                    + "\"numbers dikhao\" dobara bolo.";
                }
                // Cursor-first tap with wait-for-success (v2.4); fall
                // back to accessibility click if bounds unavailable.
                android.graphics.Rect tapBounds =
                        service.pointOutBounds(step.argument);
                if (tapBounds != null) {
                    com.prashant977.orbit.engine.TouchPlan tapPlan =
                            new com.prashant977.orbit.engine.TouchPlan(
                                    com.prashant977.orbit.engine.TouchPlan.Kind.TAP,
                                    step.argument, 0, 0, 0, 0, 80,
                                    "any_change", 4000);
                    String touchResult = executeTouchStep(
                            new CommandPlanner.Step(
                                    CommandPlanner.Action.TOUCH,
                                    tapPlan.encode(), step.describe));
                    if (!isStepFailure(touchResult)) return touchResult;
                    trace("cursor tap fallback to clickByText: " + touchResult);
                }
                return service.clickByText(step.argument)
                        ? "Tapped \"" + step.argument + "\" (foreground="
                                + foregroundPackage() + ")."
                        : "\"" + step.argument + "\" screen par nahi mila"
                                + " (foreground=" + foregroundPackage() + ").";
            case TYPE_TEXT:
                if (service == null) return needAccessibility();
                return service.setText(step.argument)
                        ? "Typed \"" + step.argument + "\"."
                        : "Koi text field nahi mila, ya field password hai (main wahan type nahi karta).";
            case CAPTIONS: {
                boolean on = "on".equalsIgnoreCase(step.argument);
                OrbitPrefs.setCaptionsEnabled(this, on);
                runOnUiThread(() -> {
                    if (captionsSwitch != null) captionsSwitch.setChecked(on);
                });
                if (on) {
                    showOrbCaption("Orbit: captions ON");
                    return "Orb captions ON kar diye (verified setting).";
                }
                try {
                    startService(new Intent(this, OverlayService.class)
                            .setAction(OverlayService.ACTION_CAPTIONS_OFF));
                } catch (Exception ignored) {}
                return "Orb captions OFF kar diye (verified setting).";
            }
            case TOUCH:
                return executeTouchStep(step);
            case WAIT: {
                int secs = parseAmount(step.argument);
                sleep(Math.min(10, secs) * 1000L);
                return "Waited " + secs + "s.";
            }
            case PRESS_ENTER:
                return service != null && service.pressEnter()
                        ? "Enter pressed." : "Enter nahi bhej paya; search button tap karo.";
            case MEDIA_PLAY: case MEDIA_PAUSE:
            case MEDIA_NEXT: case MEDIA_PREVIOUS:
                return executeMedia(step);
            case TORCH_ON: case TORCH_OFF:
                return executeTorch(step.action == CommandPlanner.Action.TORCH_ON);
            case SET_BRIGHTNESS:
                return executeBrightness(step.argument);
            case SET_TIMER: {
                try {
                    Intent i = new Intent(android.provider.AlarmClock.ACTION_SET_TIMER);
                    i.putExtra(android.provider.AlarmClock.EXTRA_LENGTH,
                            parseAmount(step.argument) * 60);
                    i.putExtra(android.provider.AlarmClock.EXTRA_SKIP_UI, false);
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(i);
                    return "Timer intent khola: " + step.argument + " minute.";
                } catch (Exception e) {
                    return "Timer intent fail: " + e.getMessage();
                }
            }
            case SET_ALARM: {
                try {
                    String[] parts = step.argument.replace("am", "").replace("pm", "")
                            .split(":");
                    int h = Integer.parseInt(parts[0]);
                    int min = parts.length > 1 ? Integer.parseInt(parts[1]) : 0;
                    if (step.argument.contains("pm") && h < 12) h += 12;
                    if (step.argument.contains("am") && h == 12) h = 0;
                    Intent i = new Intent(android.provider.AlarmClock.ACTION_SET_ALARM);
                    i.putExtra(android.provider.AlarmClock.EXTRA_HOUR, h);
                    i.putExtra(android.provider.AlarmClock.EXTRA_MINUTES, min);
                    i.putExtra(android.provider.AlarmClock.EXTRA_SKIP_UI, false);
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(i);
                    return "Alarm intent khola: " + h + ":" + min + ".";
                } catch (Exception e) {
                    return "Alarm intent fail: " + e.getMessage();
                }
            }
            case CALL_CONTACT: {
                // Confirmation gate already ran (risky plan). Dialer only;
                // user presses call. No silent calling.
                try {
                    Intent i = new Intent(Intent.ACTION_DIAL);
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(i);
                    return "Dialer khola " + step.argument
                            + " ke liye — number chun kar call dabao.";
                } catch (Exception e) {
                    return "Dialer fail: " + e.getMessage();
                }
            }
            case OPEN_EMAIL: {
                try {
                    Intent i = new Intent(Intent.ACTION_MAIN);
                    i.addCategory(Intent.CATEGORY_APP_EMAIL);
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(i);
                    sleep(900);
                    return "Email app khola (foreground="
                            + foregroundPackage() + ").";
                } catch (Exception e) {
                    if (openApp("gmail")) {
                        return "Gmail khola (foreground="
                                + foregroundPackage() + ").";
                    }
                    return "Email app nahi mila: " + e.getMessage();
                }
            }
            case COMPOSE_EMAIL: {
                // Confirmation gate already ran. Compose only; user taps
                // Send in the mail app. Never silent send.
                String[] parts = step.argument.split("\\|", -1);
                String to = parts.length > 0 ? parts[0].trim() : "";
                String subject = parts.length > 1 ? parts[1].trim() : "";
                String body = parts.length > 2 ? parts[2].trim() : "";
                try {
                    Intent i = new Intent(Intent.ACTION_SENDTO,
                            Uri.parse("mailto:"
                                    + (to.contains("@") ? Uri.encode(to) : "")));
                    if (!subject.isEmpty()) i.putExtra(Intent.EXTRA_SUBJECT, subject);
                    if (!body.isEmpty()) i.putExtra(Intent.EXTRA_TEXT, body);
                    if (!to.isEmpty() && !to.contains("@")) {
                        i.putExtra(Intent.EXTRA_EMAIL, new String[]{to});
                    }
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(i);
                    sleep(1000);
                    return "Email compose khola"
                            + (to.isEmpty() ? "" : " to=" + to)
                            + " (foreground=" + foregroundPackage()
                            + "). Check karke Send tum dabao — maine bheja nahi.";
                } catch (Exception e) {
                    return "Email compose fail: " + e.getMessage();
                }
            }
            case WHATSAPP_MESSAGE: {
                // Confirmation gate already ran. Prepare chat + typed
                // message; user taps Send. Never silent send.
                String[] parts = step.argument.split("\\|", 2);
                String who = parts.length > 0 ? parts[0].trim() : "";
                String text = parts.length > 1 ? parts[1].trim() : "";
                String digits = who.replaceAll("[^0-9]", "");
                if (digits.length() >= 10) {
                    try {
                        Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(
                                "https://wa.me/" + digits + "?text="
                                        + Uri.encode(text)));
                        i.setPackage("com.whatsapp");
                        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        startActivity(i);
                        sleep(1200);
                        return "WhatsApp chat khola " + who
                                + " ke liye, message ready hai (foreground="
                                + foregroundPackage()
                                + "). Send tum dabao — maine bheja nahi.";
                    } catch (Exception e) {
                        return "WhatsApp chat fail: " + e.getMessage();
                    }
                }
                if (!openApp("whatsapp")) {
                    return "WhatsApp app nahi mila.";
                }
                if (service == null) return needAccessibility();
                service.waitForPackage("com.whatsapp", 6000);
                sleep(700);
                if (!service.clickByText("Search")
                        && !service.clickSearchButton()) {
                    return "WhatsApp Search button nahi mila (foreground="
                            + foregroundPackage() + ").";
                }
                sleep(700);
                if (!service.setText(who)) {
                    return "WhatsApp me \"" + who
                            + "\" search type verify nahi hua.";
                }
                sleep(1000);
                if (!service.clickByText(who)) {
                    return "WhatsApp chat \"" + who
                            + "\" nahi mila — naam exact bolo ya number do.";
                }
                sleep(900);
                if (!text.isEmpty() && !service.typeInMessageField(text)) {
                    return "WhatsApp chat khula lekin message type verify "
                            + "nahi hua: \"" + text + "\".";
                }
                return "WhatsApp chat \"" + who + "\" khola, message type "
                        + "kar diya (verified). Send tum dabao — maine bheja nahi.";
            }
            case POINT_OUT: {
                if (service == null) return needAccessibility();
                android.graphics.Rect bounds =
                        service.pointOutBounds(step.argument);
                if (bounds == null) {
                    return "\"" + step.argument
                            + "\" screen par nahi mila (foreground="
                            + foregroundPackage() + ").";
                }
                showCursor(bounds.centerX(), bounds.centerY(), -1, -1,
                        step.argument, 900);
                try {
                    Intent hl = new Intent(this, OverlayService.class)
                            .setAction(OverlayService.ACTION_HIGHLIGHT)
                            .putExtra(OverlayService.EXTRA_X, bounds.left)
                            .putExtra(OverlayService.EXTRA_Y, bounds.top)
                            .putExtra(OverlayService.EXTRA_W, bounds.width())
                            .putExtra(OverlayService.EXTRA_H, bounds.height())
                            .putExtra(OverlayService.EXTRA_LABEL, step.argument);
                    startService(hl);
                } catch (Exception ignored) {}
                return "Ye raha \"" + step.argument + "\" — highlight kar "
                        + "diya (tap nahi kiya).";
            }
            case OPEN_SETTINGS: {
                String action;
                switch (step.argument) {
                    case "wifi": action = Settings.ACTION_WIFI_SETTINGS; break;
                    case "bluetooth": action = Settings.ACTION_BLUETOOTH_SETTINGS; break;
                    case "display": action = Settings.ACTION_DISPLAY_SETTINGS; break;
                    case "battery": action = Settings.ACTION_BATTERY_SAVER_SETTINGS; break;
                    case "sound": action = Settings.ACTION_SOUND_SETTINGS; break;
                    case "accessibility": action = Settings.ACTION_ACCESSIBILITY_SETTINGS; break;
                    case "apps": action = Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS; break;
                    default: action = Settings.ACTION_SETTINGS; break;
                }
                try {
                    Intent i = new Intent(action);
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(i);
                    sleep(800);
                    return step.argument + " settings kholi (foreground="
                            + foregroundPackage() + ").";
                } catch (Exception e) {
                    return "Settings nahi khuli: " + e.getMessage();
                }
            }
            case HELP:
                return com.prashant977.orbit.engine.AndroidContextPack.helpText();
            case SHOW_NUMBERS: {
                if (service == null) return needAccessibility();
                java.util.List<String[]> items = service.numberedItems();
                if (items.isEmpty()) {
                    return "Screen par tappable items nahi mile (foreground="
                            + foregroundPackage() + ").";
                }
                StringBuilder sb = new StringBuilder(
                        "Numbers dikhaye. Bolo \"number N\": ");
                for (int i = 0; i < items.size(); i++) {
                    sb.append(i + 1).append("=").append(items.get(i)[0])
                            .append(i + 1 < items.size() ? ", " : "");
                    try {
                        Intent hl = new Intent(this, OverlayService.class)
                                .setAction(OverlayService.ACTION_HIGHLIGHT)
                                .putExtra(OverlayService.EXTRA_X,
                                        Integer.parseInt(items.get(i)[1]))
                                .putExtra(OverlayService.EXTRA_Y,
                                        Integer.parseInt(items.get(i)[2]))
                                .putExtra(OverlayService.EXTRA_W,
                                        Integer.parseInt(items.get(i)[3]))
                                .putExtra(OverlayService.EXTRA_H,
                                        Integer.parseInt(items.get(i)[4]))
                                .putExtra(OverlayService.EXTRA_LABEL,
                                        String.valueOf(i + 1));
                        startService(hl);
                    } catch (Exception ignored) {}
                }
                return sb.toString();
            }
            case SCREENSHOT:
                if (service == null) return needAccessibility();
                return service.takeScreenshot()
                        ? "Screenshot le liya (verified action)."
                        : "Screenshot nahi le paya (Android version/app restriction).";
            case WEB_SEARCH: {
                try {
                    Intent i = new Intent(Intent.ACTION_WEB_SEARCH);
                    i.putExtra(android.app.SearchManager.QUERY, step.argument);
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(i);
                    sleep(900);
                    return "Web search khola: \"" + step.argument
                            + "\" (foreground=" + foregroundPackage() + ").";
                } catch (Exception e) {
                    return "Web search fail: " + e.getMessage();
                }
            }
            case SMS_COMPOSE: {
                String[] parts = step.argument.split("\\|", 2);
                String who = parts.length > 0 ? parts[0].trim() : "";
                String text = parts.length > 1 ? parts[1].trim() : "";
                String digits = who.replaceAll("[^+0-9]", "");
                try {
                    Intent i = new Intent(Intent.ACTION_SENDTO, Uri.parse(
                            "smsto:" + (digits.length() >= 10 ? digits : "")));
                    i.putExtra("sms_body", text);
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(i);
                    sleep(900);
                    return "SMS compose khola " + who
                            + " ke liye (foreground=" + foregroundPackage()
                            + "). Send tum dabao — maine bheja nahi.";
                } catch (Exception e) {
                    return "SMS compose fail: " + e.getMessage();
                }
            }
            case DEVICE_STATUS: {
                int[] bat = batteryState();
                return "Phone check: battery " + bat[0] + "%"
                        + (bat[1] == 1 ? ", charging" : ", charging nahi")
                        + ", Wi-Fi " + (wifiConnected() ? "connected" : "off/not connected")
                        + ", foreground=" + foregroundPackage()
                        + ", mode=" + currentMode().wireName + ".";
            }
            case FIND_ON_SCREEN: {
                if (service == null) return needAccessibility();
                android.graphics.Rect b = service.pointOutBounds(step.argument);
                if (b == null) {
                    return "\"" + step.argument + "\" screen par nahi mila (foreground="
                            + foregroundPackage() + "). Scroll karke dobara try karo ya numbers dikhao bolo.";
                }
                return "\"" + step.argument + "\" screen par mila (bounds "
                        + b.left + "," + b.top + " se " + b.right + "," + b.bottom
                        + "). Tap karna hai to bolo: tap " + step.argument;
            }
            default:
                return step.describe;
        }
    }


    /** {percent, charging?1:0} from sticky battery intent. */
    private int[] batteryState() {
        try {
            android.content.Intent i = registerReceiver(null,
                    new android.content.IntentFilter(
                            android.content.Intent.ACTION_BATTERY_CHANGED));
            if (i == null) return new int[]{-1, 0};
            int level = i.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1);
            int scale = i.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100);
            int status = i.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1);
            int pct = level >= 0 && scale > 0 ? level * 100 / scale : -1;
            boolean charging = status == android.os.BatteryManager.BATTERY_STATUS_CHARGING
                    || status == android.os.BatteryManager.BATTERY_STATUS_FULL;
            return new int[]{pct, charging ? 1 : 0};
        } catch (Exception e) { return new int[]{-1, 0}; }
    }

    private boolean wifiConnected() {
        try {
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager)
                    getSystemService(CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            android.net.Network n = cm.getActiveNetwork();
            android.net.NetworkCapabilities caps =
                    n == null ? null : cm.getNetworkCapabilities(n);
            return caps != null && caps.hasTransport(
                    android.net.NetworkCapabilities.TRANSPORT_WIFI);
        } catch (Exception e) { return false; }
    }

    /** Voice macros (v2.8): save/run/list/delete, constraint-checked. */
    private boolean handleMacroCommand(String command) {
        com.prashant977.orbit.engine.MacroRoutine.Parsed parsed =
                com.prashant977.orbit.engine.MacroRoutine.parse(command);
        if (parsed.op == com.prashant977.orbit.engine.MacroRoutine.Op.NONE) {
            return false;
        }
        java.util.Map<String, com.prashant977.orbit.engine.MacroRoutine.Macro> macros =
                com.prashant977.orbit.engine.MacroRoutine.deserialize(
                        OrbitPrefs.get(this).getString("macros", ""));
        String reply;
        switch (parsed.op) {
            case SAVE:
                macros.put(parsed.macro.name, parsed.macro);
                OrbitPrefs.get(this).edit().putString("macros",
                        com.prashant977.orbit.engine.MacroRoutine.serialize(macros)).apply();
                reply = "Macro save ho gaya: " + parsed.macro.describe()
                        + ". Chalane ke liye bolo: " + parsed.macro.name + " macro chalao";
                break;
            case LIST:
                if (macros.isEmpty()) {
                    reply = "Koi macro nahi hai. Banao: macro banao morning: volume kam karo; torch off karo";
                } else {
                    StringBuilder sb = new StringBuilder("Macros:\n");
                    for (com.prashant977.orbit.engine.MacroRoutine.Macro m : macros.values()) {
                        sb.append("- ").append(m.describe()).append("\n");
                    }
                    reply = sb.toString().trim();
                }
                break;
            case DELETE:
                reply = macros.remove(parsed.name) != null
                        ? "Macro delete ho gaya: " + parsed.name
                        : "Macro nahi mila: " + parsed.name;
                OrbitPrefs.get(this).edit().putString("macros",
                        com.prashant977.orbit.engine.MacroRoutine.serialize(macros)).apply();
                break;
            default: { // RUN
                com.prashant977.orbit.engine.MacroRoutine.Macro macro =
                        macros.get(parsed.name);
                if (macro == null) {
                    reply = "Macro nahi mila: " + parsed.name
                            + ". \"macro list dikhao\" bolo.";
                    break;
                }
                int[] bat = batteryState();
                String blocker = com.prashant977.orbit.engine.MacroRoutine
                        .constraintBlocker(macro, bat[1] == 1,
                                wifiConnected(), bat[0]);
                if (!blocker.isEmpty()) {
                    reply = "Macro \"" + macro.name + "\" nahi chalaya: " + blocker + ".";
                    break;
                }
                String time = new java.text.SimpleDateFormat("h:mm a",
                        java.util.Locale.ROOT).format(new java.util.Date());
                java.util.List<String> expanded = new java.util.ArrayList<>();
                for (String c : macro.commands) {
                    expanded.add(com.prashant977.orbit.engine.MacroRoutine
                            .expand(c, bat[0], time, wifiConnected()));
                }
                reply = "Macro \"" + macro.name + "\" chala raha hun: "
                        + String.join(" -> ", expanded);
                log("Orbit: " + reply);
                addTranscript("Orbit", reply);
                noteOrbitTurn(reply);
                for (String c : expanded) taskQueue.enqueueSeries(c);
                syncContextQueue();
                refreshSessionPanel();
                if (taskQueue.isPaused()) taskQueue.resume();
                processNextTask();
                return true;
            }
        }
        log("Orbit: " + reply);
        addTranscript("Orbit", reply);
        noteOrbitTurn(reply);
        speak(reply.length() > 220 ? reply.substring(0, 220) : reply);
        return true;
    }

    private String executeMedia(CommandPlanner.Step step) {
        try {
            AudioManager audio = (AudioManager) getSystemService(AUDIO_SERVICE);
            if (audio == null) return "Media control available nahi hai.";
            int code;
            switch (step.action) {
                case MEDIA_PLAY: code = android.view.KeyEvent.KEYCODE_MEDIA_PLAY; break;
                case MEDIA_PAUSE: code = android.view.KeyEvent.KEYCODE_MEDIA_PAUSE; break;
                case MEDIA_NEXT: code = android.view.KeyEvent.KEYCODE_MEDIA_NEXT; break;
                default: code = android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS; break;
            }
            long now = android.os.SystemClock.uptimeMillis();
            audio.dispatchMediaKeyEvent(new android.view.KeyEvent(
                    now, now, android.view.KeyEvent.ACTION_DOWN, code, 0));
            audio.dispatchMediaKeyEvent(new android.view.KeyEvent(
                    now, now, android.view.KeyEvent.ACTION_UP, code, 0));
            return "Media " + step.action + " bhej diya (playing="
                    + audio.isMusicActive() + ").";
        } catch (Exception e) {
            return "Media control fail: " + e.getMessage();
        }
    }

    private String executeTorch(boolean on) {
        try {
            android.hardware.camera2.CameraManager cm =
                    (android.hardware.camera2.CameraManager)
                            getSystemService(CAMERA_SERVICE);
            if (cm == null) return "Torch available nahi hai.";
            for (String id : cm.getCameraIdList()) {
                Boolean flash = cm.getCameraCharacteristics(id).get(
                        android.hardware.camera2.CameraCharacteristics
                                .FLASH_INFO_AVAILABLE);
                if (flash != null && flash) {
                    cm.setTorchMode(id, on);
                    return "Torch " + (on ? "ON" : "OFF") + " kar diya.";
                }
            }
            return "Torch wala camera nahi mila.";
        } catch (Exception e) {
            return "Torch fail: " + e.getMessage();
        }
    }

    private String executeBrightness(String arg) {
        try {
            if (!Settings.System.canWrite(this)) {
                Intent i = new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS,
                        Uri.parse("package:" + getPackageName()));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
                return "Brightness ke liye 'Modify system settings' permission "
                        + "chahiye — settings khol diya, allow karke dobara bolo.";
            }
            int current = Settings.System.getInt(getContentResolver(),
                    Settings.System.SCREEN_BRIGHTNESS, 128);
            int target;
            if (arg.startsWith("+") || arg.startsWith("-")) {
                target = current + Integer.parseInt(arg) * 255 / 100;
            } else {
                target = Integer.parseInt(arg) * 255 / 100;
            }
            target = Math.max(10, Math.min(255, target));
            Settings.System.putInt(getContentResolver(),
                    Settings.System.SCREEN_BRIGHTNESS_MODE,
                    Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
            Settings.System.putInt(getContentResolver(),
                    Settings.System.SCREEN_BRIGHTNESS, target);
            int after = Settings.System.getInt(getContentResolver(),
                    Settings.System.SCREEN_BRIGHTNESS, -1);
            return "Brightness " + Math.round(after * 100f / 255)
                    + "% kar di (verified).";
        } catch (Exception e) {
            return "Brightness fail: " + e.getMessage();
        }
    }

    /** Executor primitive: volume step; verify by read-back. */
    private String executeVolume(CommandPlanner.Step step) {
        AudioManager audio = (AudioManager) getSystemService(AUDIO_SERVICE);
        if (audio == null) return "Volume control available nahi hai.";
        int max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        if (max <= 0) return "Volume control available nahi hai.";
        int before = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
        int beforePct = Math.round(before * 100f / max);
        trace("volume start action=" + step.action + " arg=" + step.argument
                + " before=" + before + "/" + max + " (" + beforePct + "%)");
        if (step.action == CommandPlanner.Action.MUTE) {
            audio.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                    AudioManager.ADJUST_MUTE, AudioManager.FLAG_SHOW_UI);
            sleep(250);
            boolean muted = audio.isStreamMute(AudioManager.STREAM_MUSIC)
                    || audio.getStreamVolume(AudioManager.STREAM_MUSIC) == 0;
            trace("volume verify mute ok=" + muted);
            return muted ? "Muted. Volume pehle " + beforePct + "% tha, ab mute verified."
                    : "Mute verify nahi hua (level "
                            + volumePercent(audio) + "%).";
        }
        if (step.action == CommandPlanner.Action.UNMUTE) {
            audio.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                    AudioManager.ADJUST_UNMUTE, AudioManager.FLAG_SHOW_UI);
            sleep(250);
            int pct = volumePercent(audio);
            boolean ok = !audio.isStreamMute(AudioManager.STREAM_MUSIC);
            trace("volume verify unmute ok=" + ok + " pct=" + pct);
            return ok ? "Unmuted. Volume ab " + pct + "% hai (verified)."
                    : "Unmute verify nahi hua (level " + pct + "%).";
        }
        int targetPct;
        if (step.action == CommandPlanner.Action.SET_VOLUME) {
            targetPct = CommandPlanner.clampPercent(parsePercentArg(step.argument, 50));
        } else {
            int delta = CommandPlanner.clampDelta(parsePercentArg(step.argument, 20));
            targetPct = CommandPlanner.clampPercent(beforePct
                    + (step.action == CommandPlanner.Action.VOLUME_UP ? delta : -delta));
        }
        int targetLevel = Math.round(targetPct * max / 100f);
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, targetLevel,
                AudioManager.FLAG_SHOW_UI);
        sleep(300);
        int afterPct = volumePercent(audio);
        trace("volume verify target=" + targetPct + "% after=" + afterPct + "%");
        // One hardware step of rounding tolerance.
        int tolerance = Math.max(4, Math.round(100f / max) + 1);
        if (Math.abs(afterPct - targetPct) <= tolerance) {
            return "Volume " + beforePct + "% se " + afterPct
                    + "% kar diya (verified).";
        }
        return "Volume verify nahi hua: target " + targetPct
                + "%, actual " + afterPct + "%.";
    }

    private int volumePercent(AudioManager audio) {
        int max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        if (max <= 0) return 0;
        return Math.round(audio.getStreamVolume(AudioManager.STREAM_MUSIC)
                * 100f / max);
    }

    private static int parsePercentArg(String argument, int fallback) {
        try {
            String digits = argument == null ? ""
                    : argument.replaceAll("[^0-9]", "");
            return digits.isEmpty() ? fallback : Integer.parseInt(digits);
        } catch (Exception e) {
            return fallback;
        }
    }

    /**
     * Executor primitive chosen by the AI plan: YouTube search via deep
     * link, verified; UI-automation fallback inside the primitive.
     */
    private String youtubeSearch(String query) {
        OrbitAccessibilityService service = OrbitAccessibilityService.getInstance();
        String encoded = Uri.encode(query == null ? "" : query.trim());
        trace("youtube_search start query=" + query
                + " foreground=" + foregroundPackage());
        String[] urls = {
                "https://www.youtube.com/results?search_query=" + encoded,
                "youtube://results?search_query=" + encoded
        };
        boolean launched = false;
        for (String url : urls) {
            try {
                Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
                intent.setPackage("com.google.android.youtube");
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(intent);
                launched = true;
                trace("youtube_search deep link launched " + url);
                break;
            } catch (Exception e) {
                trace("youtube_search deep link failed " + url + " " + e);
            }
        }
        if (!launched) {
            if (!openApp("youtube")) {
                return "YouTube app nahi mila, search nahi ho paya: \"" + query + "\".";
            }
        }
        if (service == null) {
            return "YouTube search khola, lekin Accessibility OFF hai isliye "
                    + "query/results verify nahi hua: \"" + query + "\".";
        }
        boolean foreground = service.waitForPackage(
                "com.google.android.youtube", 7000);
        trace("youtube_search foreground verify ok=" + foreground
                + " foreground=" + service.foregroundPackage());
        if (foreground && service.waitForQueryVisible(query, 6000)) {
            return "YouTube par \"" + query
                    + "\" search kar diya — results verified.";
        }
        // Deep link landed without visible query: UI automation fallback.
        if (foreground) {
            trace("youtube_search query not visible, UI fallback");
            String uiResult = service.searchInCurrentApp(query);
            if (!isStepFailure(uiResult)) {
                return "YouTube par \"" + query + "\" search kar diya — "
                        + uiResult;
            }
            return "YouTube search verify nahi hua: \"" + query
                    + "\" (foreground=" + service.foregroundPackage()
                    + ", UI fallback: " + uiResult + ").";
        }
        return "YouTube search verify nahi hua: \"" + query
                + "\" (foreground=" + service.foregroundPackage() + ").";
    }

    /** Executor primitive: search in foreground/context app, verified. */
    private String searchInApp(String query) {
        OrbitAccessibilityService service = OrbitAccessibilityService.getInstance();
        if (service == null) return needAccessibility();
        String foreground = service.foregroundPackage();
        trace("search_in_app executor foreground=" + foreground + " query=" + query);
        // Context follow-up while YouTube is foreground uses the reliable
        // YouTube primitive the AI could also have chosen directly.
        if ("com.google.android.youtube".equals(foreground)) {
            return youtubeSearch(query);
        }
        return service.searchInCurrentApp(query);
    }

    private String needAccessibility() {
        return "Accessibility service OFF hai. Upar wale button se Orbit ko enable karo.";
    }

    private boolean openApp(String name) {
        String lower = name.toLowerCase(Locale.ROOT).trim();
        if (lower.equals("camera")) {
            try {
                Intent intent = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(intent);
                return true;
            } catch (Exception ignored) {
                return false;
            }
        }
        String pkg = KNOWN_APPS.get(lower);
        if (pkg != null && launchPackage(pkg)) return true;
        // Generic: match a launcher app label, e.g. "open Spotify".
        Intent launcher = new Intent(Intent.ACTION_MAIN);
        launcher.addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> apps = getPackageManager()
                .queryIntentActivities(launcher, PackageManager.MATCH_ALL);
        ResolveInfo best = null;
        for (ResolveInfo info : apps) {
            String label = info.loadLabel(getPackageManager()).toString()
                    .toLowerCase(Locale.ROOT);
            if (label.equals(lower)) { best = info; break; }
            if (best == null && label.contains(lower)) best = info;
        }
        if (best != null) {
            return launchPackage(best.activityInfo.packageName);
        }
        return pkg != null && launchPackage(pkg);
    }

    private boolean launchPackage(String pkg) {
        Intent intent = getPackageManager().getLaunchIntentForPackage(pkg);
        if (intent == null) return false;
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(intent);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }


    // ------------------------------------------------------- Ambient session

    /**
     * Ambient conversation, not a call: "Hey Orbit" opens a session shown
     * by the floating orb + session panel. Orbit listens, works through a
     * queue of tasks with a persistent context window, speaks results,
     * and stops speaking the moment the user barges in. Follow-ups need
     * no wake word inside the session window; after it expires Orbit
     * returns to wake-word listening.
     */
    /** Wake -> session mic handoff (service stays foreground). */
    private void yieldMicToSession() {
        try {
            Intent intent = new Intent(this, WakeWordService.class)
                    .setAction(WakeWordService.ACTION_YIELD_TO_SESSION);
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent);
            else startService(intent);
        } catch (Exception e) {
            trace("yield mic to session failed " + e);
        }
        ListeningStateMachine.shared().force(
                ListeningStateMachine.Owner.SESSION);
    }

    private void destroySessionRecognizer() {
        cancelRecognizer();
        try {
            if (speechRecognizer != null) speechRecognizer.destroy();
        } catch (Exception ignored) {}
        speechRecognizer = null;
        recognizerActive = false;
    }

    private void startSession(boolean greetAndListen) {
        new Thread(() -> AiPlanner.warmup(aiEndpoint(),
                OrbitPrefs.plannerModel(this)), "orbit-warmup").start();
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            pendingMicAction = 4;
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 4);
            toast("Microphone permission do, phir bolo.");
            if (!greetAndListen) {
                // Typed commands still work without the mic.
                sessionActive = true;
                touchSession();
                refreshSessionPanel();
            }
            return;
        }
        try {
            boolean wasActive = sessionActive;
            sessionActive = true;
            sessionMuted = false;
            sessionSpeakerOn = OrbitPrefs.sessionSpeaker(this);
            if (!wasActive) sessionStartedAt = System.currentTimeMillis();
            touchSession();
            // Single-owner handoff: wake recognizer destroyed, service
            // stays foreground (mic FGS privilege) while session listens.
            yieldMicToSession();
            setupSessionAudio();
            if (tts == null) { try { initTts(); } catch (Throwable ignored) {} }
            updateSessionButtons();
            refreshSessionPanel();
            scheduleSessionTimeout();
            if (greetAndListen && !wasActive) {
                postWake.beginWake();
                awaitingPostWakeCommand = true;
                // Fresh recognizer for the post-wake turn: a stale
                // recognizer/barge listener from the last session
                // must not eat this command (v2.5).
                destroySessionRecognizer();
                lastSessionPartial = "";
                speechBeganAt = 0;
                String greeting = "Haan, bolo.";
                addTranscript("Orbit", greeting);
                noteOrbitTurn(greeting);
                postWakeStage(PostWakeFlow.Stage.WAKE,
                        "suna, greeting ke baad command sununga");
                log("Session active. Follow-up ke liye wake word dobara nahi "
                        + "bolna padega (" + sessionWindowSeconds + "s window). "
                        + "Series of tasks ek saath de sakte ho.");
                speakSession(greeting);
            } else if (greetAndListen) {
                // Wake again mid-session: never silently drop it.
                awaitingPostWakeCommand = true;
                if (sessionSpeaking) {
                    pendingListenAfterSpeech = true;
                    postWakeStage(PostWakeFlow.Stage.WAKE,
                            "suna, bolna khatam hote hi sununga");
                } else if (taskRunning) {
                    listenAfterTask = true;
                    postWakeStage(PostWakeFlow.Stage.WAKE,
                            "suna, current task ke baad sununga");
                } else {
                    startSessionListening();
                }
            }
        } catch (Throwable t) {
            CrashLog.record(this, "startSession", t);
            toast("Session start nahi hua: " + t.getMessage());
        }
    }

    private void endSession(boolean announce) {
        if (!sessionActive && !taskRunning) {
            refreshSessionPanel();
            return;
        }
        sessionActive = false;
        sessionSpeaking = false;
        bargeListenOnly = false;
        awaitingPostWakeCommand = false;
        pendingListenAfterSpeech = false;
        postWake.invalidateUtterance();
        postWakeStage(PostWakeFlow.Stage.RETURN_WAKE,
                "session khatam, wake listening par wapas");
        sessionHandler.removeCallbacks(sessionTimeoutRunnable);
        cancelRecognizer();
        if (tts != null) tts.stop();
        restoreSessionAudio();
        OrbStateBus.set(OrbState.IDLE);
        saveSessionTranscript();
        syncContextQueue();
        refreshSessionPanel();
        if (announce) {
            log("Session band. Context yaad hai; \"Hey Orbit\" se dobara bulao.");
            toast("Session ended");
        }
        resumeWakeListening();
        refreshWakeStatus();
    }

    private void touchSession() {
        lastInteractionAt = System.currentTimeMillis();
        sessionListenFailures = 0;
        if (sessionActive) scheduleSessionTimeout();
    }

    private void scheduleSessionTimeout() {
        sessionHandler.removeCallbacks(sessionTimeoutRunnable);
        if (sessionActive) {
            sessionHandler.postDelayed(sessionTimeoutRunnable, 5_000);
        }
    }

    private boolean sessionWindowOpen() {
        return sessionActive && System.currentTimeMillis() - lastInteractionAt
                < sessionWindowSeconds * 1000L;
    }

    private void refreshSessionPanel() {
        runOnUiThread(() -> {
            if (sessionStatusView != null) {
                TaskQueue.Item current = taskQueue.current();
                sessionStatusView.setText(!sessionActive
                        ? "Session: idle — \"Hey Orbit\" bolo"
                        : "Session: " + OrbStateBus.current().label
                                + (taskRunning
                                        ? " · " + elapsedTaskSeconds() + "s · "
                                                + taskPhase
                                        : "")
                                + (sessionMuted ? " · muted" : "")
                                + (taskQueue.isPaused() ? " · queue paused" : "")
                                + "\nCurrent task: "
                                + (current == null ? "—" : current.text)
                                + "\nFollow-up window: " + sessionWindowSeconds
                                + "s (wake word dobara nahi chahiye)");
                sessionStatusView.setTextColor(
                        OrbStateBus.current() == OrbState.ASKING ? AMBER : CYAN);
            }
            if (queueView != null) {
                String queue = taskQueue.describe();
                queueView.setText("Task queue:\n"
                        + (queue.isEmpty() ? "empty" : queue));
            }
            if (contextView != null) {
                contextView.setText(conversationContext == null
                        ? "Context: —"
                        : conversationContext.summaryForUi());
            }
            updateSessionButtons();
        });
    }

    private void updateSessionButtons() {
        if (sessionMuteButton != null) {
            sessionMuteButton.setText(sessionMuted ? "Unmute" : "Mute");
        }
        if (sessionSpeakerButton != null) {
            sessionSpeakerButton.setText(
                    sessionSpeakerOn ? "Speaker on" : "Speaker off");
        }
    }

    private void setupSessionAudio() {
        try {
            AudioManager audio = (AudioManager) getSystemService(AUDIO_SERVICE);
            if (audio == null) return;
            previousAudioMode = audio.getMode();
            // v2.5: do NOT switch to MODE_IN_COMMUNICATION for the
            // session. On Nothing OS that path can leave the
            // recognizer/Vosk mic digitally silent (v2.3 evidence)
            // while typed commands keep working — exactly the
            // post-wake failure. Normal mode + transient duck focus
            // is enough for TTS + SpeechRecognizer.
            if (audio.getMode()
                    == AudioManager.MODE_IN_COMMUNICATION) {
                audio.setMode(AudioManager.MODE_NORMAL);
                trace("audio mode IN_COMMUNICATION -> NORMAL "
                        + "for session listening");
            }
            AudioAttributes attrs = new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build();
            sessionAudioFocus = new AudioFocusRequest.Builder(
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(attrs)
                    .build();
            audio.requestAudioFocus(sessionAudioFocus);
        } catch (Exception ignored) {}
    }

    private void restoreSessionAudio() {
        try {
            AudioManager audio = (AudioManager) getSystemService(AUDIO_SERVICE);
            if (audio == null) return;
            if (sessionAudioFocus != null) {
                audio.abandonAudioFocusRequest(sessionAudioFocus);
            }
            if (audio.getMode()
                    == AudioManager.MODE_IN_COMMUNICATION) {
                audio.setMode(AudioManager.MODE_NORMAL);
            }
        } catch (Exception ignored) {}
        sessionAudioFocus = null;
    }

    private void toggleSessionMute() {
        sessionMuted = !sessionMuted;
        if (sessionMuted) {
            cancelRecognizer();
            OrbStateBus.set(OrbState.IDLE);
            log("Muted — mic off. Unmute karke bolo.");
        } else {
            touchSession();
            startSessionListening();
        }
        updateSessionButtons();
        refreshSessionPanel();
    }

    private void toggleSessionSpeaker() {
        sessionSpeakerOn = !sessionSpeakerOn;
        OrbitPrefs.setSessionSpeaker(this, sessionSpeakerOn);
        try {
            AudioManager audio = (AudioManager) getSystemService(AUDIO_SERVICE);
            if (audio != null) audio.setSpeakerphoneOn(sessionSpeakerOn);
        } catch (Exception ignored) {}
        if (!sessionSpeakerOn && sessionSpeaking) interruptSpeaking();
        updateSessionButtons();
    }

    private void saveSessionTranscript() {
        if (sessionTurns.isEmpty()) return;
        try {
            StringBuilder sb = new StringBuilder();
            for (String turn : sessionTurns) sb.append(turn).append('\n');
            File file = new File(getFilesDir(), "session-transcript.txt");
            try (FileOutputStream out = new FileOutputStream(file, true)) {
                out.write(("\n--- Orbit session "
                        + new java.util.Date() + " ---\n" + sb)
                        .getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception ignored) {}
    }

    /** Full context window for the offline AI planner. */
    private String contextForAi() {
        StringBuilder sb = new StringBuilder();
        if (conversationContext != null) {
            String summary = conversationContext.summaryForAi();
            if (!summary.isEmpty()) sb.append(summary).append('\n');
        }
        if (engine != null && !OrbitPrefs.fastMode(this)) {
            sb.append(engine.memory().earlierDays());  // too long for the fast planner's prompt
        }
        if (!OrbitPrefs.fastMode(this)) {
            String queue = taskQueue.describe();
            if (queue.length() > 300) queue = queue.substring(0, 300);
            sb.append("Task queue now:\n")
                    .append(queue.isEmpty() ? "(empty)" : queue);
        }
        String out = sb.toString().trim();
        int cap = OrbitPrefs.fastMode(this) ? 320 : 1000;
        return out.length() > cap ? out.substring(0, cap) : out;
    }

    /** Caption bubble near floating orb (v2.4), toggle persisted. */
    private void showOrbCaption(String text) {
        if (!OrbitPrefs.captionsEnabled(this)) return;
        if (text == null || text.trim().isEmpty()) return;
        try {
            Intent intent = new Intent(this, OverlayService.class)
                    .setAction(OverlayService.ACTION_CAPTION)
                    .putExtra(OverlayService.EXTRA_CAPTION, text.trim());
            startService(intent);
        } catch (Exception ignored) {}
    }

    private void addTranscript(String who, String message) {
        if (message == null || message.trim().isEmpty()) return;
        showOrbCaption(who + ": " + message.trim());
        runOnUiThread(() -> {
            if (transcriptView == null) return;
            String old = transcriptView.getText().toString();
            String line = who + ": " + message.trim();
            String next = old.isEmpty() ? line : old + "\n" + line;
            // Keep the panel readable: last ~3000 chars.
            if (next.length() > 3000) next = next.substring(next.length() - 3000);
            transcriptView.setText(next);
        });
    }

    /**
     * Feed a live session partial to confident-partial dispatch
     * (v2.7). A complete high-confidence skill that is stable, or
     * followed by a short silence, dispatches immediately — the
     * recognizer final is no longer a single point of failure.
     */
    private void onSessionPartial(String partial) {
        if (!sessionActive || sessionMuted || taskRunning
                || sessionSpeaking || bargeListenOnly || micTestActive) {
            return;
        }
        com.prashant977.orbit.engine.PartialDispatch.Result result =
                partialDispatch.onPartial(partial,
                        System.currentTimeMillis());
        if (result.decision
                == com.prashant977.orbit.engine.PartialDispatch
                        .Decision.DISPATCH) {
            dispatchPartialCommand(result);
            return;
        }
        if (result.decision
                == com.prashant977.orbit.engine.PartialDispatch
                        .Decision.WAIT) {
            // Silence endpoint: if no newer partial/final arrives
            // within SILENCE_MS, this partial IS the command.
            if (partialSilenceRunnable != null) {
                sessionHandler.removeCallbacks(partialSilenceRunnable);
            }
            partialSilenceRunnable = () -> {
                partialSilenceRunnable = null;
                if (!sessionActive || taskRunning || sessionSpeaking) {
                    return;
                }
                com.prashant977.orbit.engine.PartialDispatch.Result r =
                        partialDispatch.onSilence(
                                System.currentTimeMillis());
                if (r.decision
                        == com.prashant977.orbit.engine.PartialDispatch
                                .Decision.DISPATCH) {
                    dispatchPartialCommand(r);
                }
            };
            sessionHandler.postDelayed(partialSilenceRunnable,
                    com.prashant977.orbit.engine.PartialDispatch
                            .SILENCE_MS + 60);
        }
    }

    /** Run a command dispatched from its live partial (v2.7). */
    private void dispatchPartialCommand(
            com.prashant977.orbit.engine.PartialDispatch.Result result) {
        if (partialSilenceRunnable != null) {
            sessionHandler.removeCallbacks(partialSilenceRunnable);
            partialSilenceRunnable = null;
        }
        trace("partial dispatch: \"" + result.command + "\" kind="
                + result.kind + " conf=" + result.confidence
                + " (" + result.reason + ")");
        postWakeStage(PostWakeFlow.Stage.HEARD,
                "\"" + result.command + "\" (partial se dispatch)");
        ListeningDiagnostics.plainHeard(result.command);
        ListeningDiagnostics.plainDispatched(
                "Skill " + result.kind + ": \"" + result.command + "\"");
        showOrbCaption("Heard: " + result.command);
        // Stop the ear that heard it; its late final is deduped.
        cancelRecognizer();
        lastSessionPartial = "";
        speechBeganAt = 0;
        voskSessionTried = false;
        sessionNoMatchCount = 0;
        handleSessionUtterance(result.command);
        refreshListeningDiagnostics();
    }

    /** True when a final is the utterance already partial-dispatched. */
    private boolean isDuplicateFinal(String heard) {
        boolean dup = partialDispatch.isDuplicateFinal(heard,
                System.currentTimeMillis());
        if (dup) {
            trace("final deduped (partial se already dispatch ho gaya): \""
                    + heard + "\"");
        }
        return dup;
    }

    /** Utterance heard inside the session (follow-up, no wake word). */
    private void handleSessionUtterance(String heard) {
        String raw = heard == null ? "" : heard.trim();
        String normalized = PostWakeFlow.normalizeHeard(raw);
        if (normalized == null) {
            // Empty / greeting-echo only: retry once, then return
            // to wake — never a silent hang (v2.5).
            handleFailureDecision(postWake.onEmptyResult());
            return;
        }
        if (normalized.isEmpty()) {
            // Bare wake inside the session: greet + listen only,
            // never an unknown task / bridge call.
            touchSession();
            addTranscript("You", raw);
            postWakeStage(PostWakeFlow.Stage.WAKE,
                    "bare wake, command bolo");
            if (!taskRunning && !sessionSpeaking) {
                speakSession("Haan, bolo.");
            } else if (sessionSpeaking) {
                pendingListenAfterSpeech = true;
            } else {
                listenAfterTask = true;
            }
            return;
        }
        String text = normalized;
        awaitingPostWakeCommand = false;
        postWake.commandHeard(text);
        ListeningDiagnostics.plainHeard(text);
        touchSession();
        String low = text.toLowerCase(Locale.ROOT);
        if (low.equals("session band karo") || low.equals("bye orbit")
                || low.equals("alvida")) {
            log("Heard (session): \"" + text + "\" — session band kar raha hun.");
            addTranscript("You", text);
            addTranscript("Orbit", "Theek hai, session band kar raha hun. Bye!");
            endSession(true);
            return;
        }
        dispatchHeard("session", text);
    }

    private void speakSession(String message) {
        String shortMessage = message == null ? "" : message.trim();
        // Never a TTS monologue (v2.3): cap at a sentence boundary.
        if (shortMessage.length() > 220) {
            int cut = shortMessage.lastIndexOf(". ", 220);
            if (cut < 80) cut = shortMessage.lastIndexOf("।", 220);
            shortMessage = cut >= 80
                    ? shortMessage.substring(0, cut + 1)
                    : shortMessage.substring(0, 220);
            trace("TTS capped to " + shortMessage.length()
                    + " chars (full text log/UI me hai)");
        }
        currentSpokenText = shortMessage;
        // v2.5: per-utterance generation. A flushed utterance's
        // onDone/onError must not clear speaking state or cancel
        // the recognizer for the utterance actually speaking.
        final int gen = postWake.beginGreeting();
        currentUtteranceGen = gen;
        if (!sessionSpeakerOn || !ttsReady || tts == null
                || shortMessage.isEmpty()) {
            sessionSpeaking = false;
            if (OrbStateBus.current() == OrbState.SPEAKING) {
                OrbStateBus.set(OrbState.IDLE);
            }
            trace("TTS unavailable/off gen=" + gen
                    + " — seedha listening par ja raha hun");
            if (postWake.greetingFinished(gen)
                    && sessionActive && !taskRunning) {
                sessionHandler.postDelayed(this::startSessionListening,
                        PostWakeFlow.RECOGNIZER_SETTLE_MS);
            } else if (taskRunning) {
                listenAfterTask = true;
            }
            return;
        }
        sessionSpeaking = true;
        bargePausedForSpeech = false;
        bargePauseLogged = false;
        consecutiveServerErrors = 0;
        speakingStartedAt = System.currentTimeMillis();
        trace("TTS start gen=" + gen + " chars=" + shortMessage.length());
        OrbStateBus.set(OrbState.SPEAKING);
        long ttsTimeout = PostWakeFlow.ttsTimeoutMs(shortMessage);
        sessionHandler.postDelayed(() -> {
            if (gen == currentUtteranceGen && sessionSpeaking
                    && System.currentTimeMillis() - speakingStartedAt
                            >= ttsTimeout - 100) {
                trace("TTS watchdog timeout gen=" + gen
                        + ", stopping speech and listening");
                postWakeStage(PostWakeFlow.Stage.GREETING,
                        "TTS timeout, ab sun raha hun");
                interruptSpeaking();
                if (sessionActive && !sessionMuted && !taskRunning) {
                    startSessionListening();
                }
            }
        }, ttsTimeout);
        String spoken = engine != null ? engine.memory().spoken(shortMessage)
                : shortMessage;
        int speakResult = tts.speak(spoken, TextToSpeech.QUEUE_FLUSH,
                null, "orbit-session-" + gen);
        if (speakResult != TextToSpeech.SUCCESS) {
            // No utterance callbacks will fire: resolve now instead
            // of hanging in "speaking" until the watchdog.
            trace("TTS speak() failed gen=" + gen + " result="
                    + speakResult + " — seedha listening");
            onTtsFinished("orbit-session-" + gen);
            return;
        }
        // Barge-in only for longer replies (v2.5). During the short
        // greeting the barge recognizer consumed the command start
        // and was cancelled on TTS-done, losing the command.
        if (PostWakeFlow.shouldBargeListen(shortMessage)) {
            sessionHandler.postDelayed(() -> {
                if (gen == currentUtteranceGen && sessionSpeaking
                        && !sessionMuted) startBargeInListening();
            }, 300);
        }
    }

    /** User barged in: stop talking, listen, keep task/context alive. */
    private void interruptSpeaking() {
        if (tts != null) tts.stop();
        boolean wasSpeaking = sessionSpeaking;
        sessionSpeaking = false;
        bargeListenOnly = false;
        currentSpokenText = "";
        currentUtteranceGen = -1;
        postWake.invalidateUtterance();
        cancelRecognizer();
        OrbStateBus.set(OrbState.LISTENING);
        if (wasSpeaking) log("Interrupted — ruk gaya, sun raha hun.");
        touchSession();
    }

    /** Visible stage line: trace + log + orb caption (if enabled). */
    private void postWakeStage(PostWakeFlow.Stage stage, String detail) {
        String line = PostWakeFlow.stageLine(stage, detail);
        trace(line);
        showOrbCaption(line);
    }

    /**
     * Terminal/retry handling for a failed post-wake listen (v2.5):
     * partial rescue, one retry, then clean return to wake. Never
     * an endless error loop, never a silent hang.
     */
    private void handleFailureDecision(PostWakeFlow.Failure failure) {
        if (failure == null) return;
        switch (failure.action) {
            case DISPATCH_PARTIAL: {
                postWakeStage(PostWakeFlow.Stage.HEARD,
                        failure.reason + ": \"" + failure.partialCommand
                                + "\"");
                lastSessionPartial = "";
                speechBeganAt = 0;
                handleSessionUtterance(failure.partialCommand);
                return;
            }
            case RETRY_WITH_PROMPT: {
                postWakeStage(PostWakeFlow.Stage.FAILED,
                        failure.reason + " — ek baar aur sun raha hun");
                log("Suna nahi (" + failure.reason
                        + "). Dobara bolo.");
                addTranscript("Orbit", "Suna nahi. Dobara bolo.");
                // speakSession's finish starts the one retry listen;
                // with speaker/TTS off it falls back to listening.
                speakSession("Suna nahi. Dobara bolo.");
                return;
            }
            case RETRY_QUIET: {
                postWakeStage(PostWakeFlow.Stage.FAILED,
                        failure.reason + " — retry kar raha hun");
                scheduleRecognizerRestart(
                        PostWakeFlow.RECOGNIZER_SETTLE_MS + 350, false);
                return;
            }
            default: { // RETURN_TO_WAKE
                postWakeStage(PostWakeFlow.Stage.FAILED, failure.reason);
                log("Orbit: " + failure.reason
                        + ". \"Hey Orbit\" bolkar dobara bulao, "
                        + "ya type karke command do.");
                addTranscript("Orbit", failure.reason
                        + ". Hey Orbit bolkar dobara bulao.");
                toast("Suna nahi — Hey Orbit dobara bolo");
                endSession(false); // resumes wake listening
            }
        }
    }

    private void handleRecognizerFailure(int error) {
        PostWakeFlow.Failure failure = postWake.onRecognizerFailure(
                error, lastSessionPartial, speechBeganAt > 0);
        trace("post-wake recognizer failure error=" + error
                + " attempt=" + postWake.listenAttempts()
                + " action=" + failure.action
                + " reason=" + failure.reason);
        if (error == RecognizerBackoff.ERROR_RECOGNIZER_BUSY
                || error == RecognizerBackoff.ERROR_CLIENT
                || error == RecognizerBackoff.ERROR_AUDIO
                || RecognizerBackoff.isServerError(error)) {
            // Wedged recognizer: recreate fresh for the retry.
            destroySessionRecognizer();
        }
        speechBeganAt = 0;
        if (failure.action
                != PostWakeFlow.FailureAction.DISPATCH_PARTIAL) {
            lastSessionPartial = "";
        }
        handleFailureDecision(failure);
    }

    private static boolean isBargeInStop(String heard) {
        if (heard == null) return false;
        String t = heard.trim().toLowerCase(Locale.ROOT)
                .replaceAll("[.!?,]", "");
        return t.equals("stop") || t.equals("wait") || t.equals("ruko")
                || t.equals("ruk jao") || t.equals("band karo")
                || t.equals("suno") || t.equals("sunno")
                || t.equals("रुको") || t.equals("बंद करो") || t.equals("सुनो")
                || t.startsWith("stop ") || t.startsWith("ruko ")
                || t.startsWith("wait ");
    }

    /**
     * Clear user speech during TTS that is not Orbit's own echo.
     * Echo guard: ignore partials that are substrings of what Orbit is
     * currently saying; anything else with real words is a barge-in.
     */
    private boolean isUserBargeIn(String heard) {
        if (heard == null) return false;
        String t = heard.trim().toLowerCase(Locale.ROOT)
                .replaceAll("[.!?,]", "").trim();
        if (t.length() < 3) return false;
        if (isBargeInStop(t)) return true;
        String spoken = currentSpokenText.toLowerCase(Locale.ROOT);
        if (!spoken.isEmpty() && spoken.contains(t)) return false; // echo
        return t.split("\\s+").length >= 2;
    }

    private void pauseAlwaysListening() {
        OrbitPrefs.setAlwaysPaused(this, true);
        try {
            Intent intent = new Intent(this, WakeWordService.class)
                    .setAction(WakeWordService.ACTION_PAUSE);
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent);
            else startService(intent);
        } catch (Exception ignored) {}
        log("Always Listening paused. Mic off hai; notification ya app se Resume karo.");
        refreshWakeStatus();
    }


    // ------------------------------------------------------------------ voice

    private boolean ensureRecognizer() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) return false;
        if (speechRecognizer == null) {
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this);
            speechRecognizer.setRecognitionListener(new RecognitionListener() {
                @Override public void onReadyForSpeech(Bundle params) {
                    recognizerActive = true;
                    ListeningDiagnostics.setLanguage(sessionLanguage);
                    if (!bargeListenOnly) OrbStateBus.set(OrbState.LISTENING);
                    refreshSessionPanel();
                    refreshListeningDiagnostics();
                }
                @Override public void onBeginningOfSpeech() {
                    speechBeganAt = System.currentTimeMillis();
                    TaskTrace.logCoalesced("recognizer-begin-speech",
                            "recognizer beginning of speech owner="
                            + ListeningDiagnostics.owner());
                    refreshTraceView();
                }
                @Override public void onRmsChanged(float rmsdB) {
                    ListeningDiagnostics.rms(rmsdB);
                }
                @Override public void onBufferReceived(byte[] buffer) {}
                @Override public void onEndOfSpeech() {}
                @Override public void onError(int error) {
                    recognizerActive = false;
                    long cycleMs = recognizerCycleStartedAt <= 0 ? 0
                            : System.currentTimeMillis() - recognizerCycleStartedAt;
                    boolean serverError = RecognizerBackoff.isServerError(error);
                    if (serverError) consecutiveServerErrors++;
                    else if (!RecognizerBackoff.isIdleCadence(error)) {
                        consecutiveServerErrors = 0;
                    }
                    consecutiveRecognizerErrors++;
                    ListeningDiagnostics.error(error);
                    if (error == RecognizerBackoff.ERROR_NO_MATCH
                            || error == RecognizerBackoff.ERROR_SPEECH_TIMEOUT) {
                        sessionNoMatchCount++;
                    } else {
                        sessionNoMatchCount = 0;
                    }
                    if (error == RecognizerBackoff.ERROR_LANGUAGE_NOT_SUPPORTED
                            || error == RecognizerBackoff.ERROR_LANGUAGE_UNAVAILABLE) {
                        sessionLanguage = ListeningStateMachine.nextLanguage(
                                sessionLanguage, error, sessionNoMatchCount,
                                true, true);
                        sessionNoMatchCount = 0;
                        trace("session language fallback -> " + sessionLanguage
                                + " after error=" + error);
                    }
                    long delay = RecognizerBackoff.delayMs(error,
                            serverError ? consecutiveServerErrors
                                    : consecutiveRecognizerErrors, cycleMs);
                    if (error == RecognizerBackoff.ERROR_LANGUAGE_NOT_SUPPORTED
                            || error == RecognizerBackoff.ERROR_LANGUAGE_UNAVAILABLE) {
                        delay = 200;
                    }
                    refreshListeningDiagnostics();
                    if (micTestActive) {
                        finishMicTest(false, error);
                        return;
                    }
                    // Coalesced: error-11 loops become ONE trace line.
                    TaskTrace.logCoalesced("recognizer-error-" + error,
                            "recognizer error=" + error
                                    + " barge=" + bargeListenOnly
                                    + " session=" + sessionActive
                                    + " consecutive=" + consecutiveRecognizerErrors
                                    + " restartIn=" + delay + "ms");
                    refreshTraceView();
                    if (bargeListenOnly) {
                        // Speech heard during TTS but no final:
                        // dispatch the partial, never discard it.
                        String partialCommand =
                                PostWakeFlow.usablePartial(
                                        lastSessionPartial);
                        if (!partialCommand.isEmpty()
                                && speechBeganAt > 0
                                && RecognizerBackoff.isIdleCadence(error)
                                && isUserBargeIn(partialCommand)) {
                            trace("barge partial rescue: \""
                                    + partialCommand + "\"");
                            lastSessionPartial = "";
                            speechBeganAt = 0;
                            onBargeIn(partialCommand);
                            return;
                        }
                        if (!sessionSpeaking || sessionMuted) return;
                        if (RecognizerBackoff.shouldPauseBargeIn(
                                error, consecutiveServerErrors)) {
                            bargePausedForSpeech = true;
                            if (!bargePauseLogged) {
                                bargePauseLogged = true;
                                log("Barge-in mic pause: recognizer baar-baar "
                                        + "disconnect ho raha hai (error "
                                        + error + "). Orbit ko rokne ke liye "
                                        + "orb tap karo.");
                                trace("barge-in paused after "
                                        + consecutiveServerErrors
                                        + " server errors; tap-to-interrupt");
                            }
                            return;
                        }
                        scheduleRecognizerRestart(delay, true);
                        return;
                    }
                    if (sessionActive) {
                        if (sessionMuted) {
                            postWakeStage(PostWakeFlow.Stage.FAILED,
                                    "mic muted hai (error=" + error + ")");
                            return;
                        }
                        if (!sessionWindowOpen()) {
                            postWakeStage(PostWakeFlow.Stage.FAILED,
                                    "session window khatam (error="
                                            + error + ")");
                            endSession(false);
                            return;
                        }
                        // v2.6 loop-breaker: 2 no-match errors and
                        // SpeechRecognizer yields to Vosk session
                        // recognition instead of restarting forever
                        // (trace: error=7 consecutive x20, 200ms).
                        if (com.prashant977.orbit.engine
                                .VoskSessionGrammar.shouldSwitchToVosk(
                                        sessionNoMatchCount,
                                        VoskWakeEngine.modelReady(
                                                MainActivity.this),
                                        voskSessionTried)) {
                            trace("session recognizer no-match x"
                                    + sessionNoMatchCount
                                    + " — switching to Vosk session");
                            log("SpeechRecognizer sun nahi raha "
                                    + "(error=7). Vosk offline se "
                                    + "sun raha hun.");
                            destroySessionRecognizer();
                            voskSessionTried = false;
                            sessionHandler.postDelayed(
                                    MainActivity.this
                                            ::startSessionListening, 450);
                            return;
                        }
                        // v2.5: one retry, then clean return to
                        // wake — replaces the endless restart loop
                        // and the silent pause after server errors.
                        handleRecognizerFailure(error);
                        return;
                    }
                    OrbStateBus.set(OrbState.IDLE);
                    log("Voice samajh nahi aayi (error " + error + "). Dobara bolo ya type karo.");
                    resumeWakeListening();
                }
                @Override public void onResults(Bundle results) {
                    recognizerActive = false;
                    consecutiveRecognizerErrors = 0;
                    consecutiveServerErrors = 0;
                    ArrayList<String> matches = results.getStringArrayList(
                            SpeechRecognizer.RESULTS_RECOGNITION);
                    String heard = PostWakeFlow.bestAlternative(matches);
                    trace("recognizer heard: " + heard);
                    ListeningDiagnostics.heardFinal(heard);
                    sessionNoMatchCount = 0;
                    if (micTestActive) {
                        micTestHeard = heard;
                        finishMicTest(!heard.trim().isEmpty(), 0);
                        return;
                    }
                    if (bargeListenOnly) {
                        if (isUserBargeIn(heard)) {
                            onBargeIn(heard);
                        } else if (sessionSpeaking && !sessionMuted) {
                            scheduleRecognizerRestart(300, true);
                        }
                        return;
                    }
                    if (sessionActive) {
                        if (!heard.trim().isEmpty()
                                && isDuplicateFinal(heard)) {
                            // Already dispatched from the partial;
                            // running the final too would double-act.
                            lastSessionPartial = "";
                            speechBeganAt = 0;
                            return;
                        }
                        if (!heard.trim().isEmpty()) {
                            lastSessionPartial = "";
                            speechBeganAt = 0;
                            voskSessionTried = false;
                            handleSessionUtterance(heard);
                        } else if (!sessionMuted) {
                            handleFailureDecision(
                                    postWake.onEmptyResult());
                        }
                        return;
                    }
                    if (!heard.trim().isEmpty()) {
                        commandInput.setText(heard);
                        dispatchHeard("speak-button", heard);
                    } else {
                        log("Heard: (empty) — dobara bolo ya type karo.");
                        resumeWakeListening();
                    }
                }
                @Override public void onPartialResults(Bundle partialResults) {
                    ArrayList<String> matches = partialResults.getStringArrayList(
                            SpeechRecognizer.RESULTS_RECOGNITION);
                    if (matches == null || matches.isEmpty()) return;
                    // Live partial transcript: user sees Orbit hearing.
                    ListeningDiagnostics.heardPartial(matches.get(0));
                    lastSessionPartial = matches.get(0);
                    lastPartialAtMs = System.currentTimeMillis();
                    if (micTestActive) {
                        micTestHeard = matches.get(0);
                        if (heardLiveView != null) {
                            heardLiveView.setText("Mic test suna (live): \""
                                    + micTestHeard + "\""
                                    + wakeTestNote(micTestHeard));
                        }
                        return;
                    }
                    if (heardLiveView != null) {
                        heardLiveView.setText("Heard (live): \""
                                + matches.get(0) + "\"");
                    }
                    if (!bargeListenOnly) {
                        // v2.7: confident partial dispatch — do not
                        // wait for a final that may never arrive.
                        onSessionPartial(matches.get(0));
                        return;
                    }
                    for (String heard : matches) {
                        if (isUserBargeIn(heard)) {
                            onBargeIn(heard);
                            return;
                        }
                    }
                }
                @Override public void onEvent(int eventType, Bundle params) {}
            });
        }
        return true;
    }

    /**
     * Barge-in: Orbit stops speaking immediately and listens. If the
     * interruption already contained an instruction ("ruko, pehle volume
     * kam karo"), that instruction is queued at the front and the series
     * continues with context intact.
     */
    private void onBargeIn(String heard) {
        interruptSpeaking();
        String text = heard == null ? "" : heard.trim();
        String rest = text.replaceFirst(
                "(?i)^(stop|wait|ruko|ruk jao|band karo|suno|sunno)[, ]+", "")
                .trim();
        log("Heard (barge-in): \"" + text + "\" — ruk gaya, dispatch kar raha hun.");
        addTranscript("You", text);
        if (!rest.isEmpty() && !isBargeInStop(text)) {
            // The interruption itself is the new instruction: run it next,
            // ahead of the remaining queue, keeping context.
            noteUserTurn(text);
            executionGeneration++; // stop current plan steps
            taskRunning = false;
            taskQueue.interruptCurrentFor(rest);
            syncContextQueue();
            refreshSessionPanel();
            processNextTask();
        } else {
            // Pure stop: pause the series and listen for what's next.
            if (taskRunning || taskQueue.pendingCount() > 0) {
                taskQueue.pause();
                log("Queue pause hai. Naya instruction bolo, ya \"continue karo\".");
                refreshSessionPanel();
            }
            startSessionListening();
        }
    }

    private void cancelRecognizer() {
        stopVoskSession();
        if (partialSilenceRunnable != null) {
            sessionHandler.removeCallbacks(partialSilenceRunnable);
            partialSilenceRunnable = null;
        }
        if (recognizerRestartRunnable != null) {
            sessionHandler.removeCallbacks(recognizerRestartRunnable);
            recognizerRestartRunnable = null;
        }
        recognizerActive = false;
        lastRecognizerCancelAt = System.currentTimeMillis();
        try { if (speechRecognizer != null) speechRecognizer.cancel(); }
        catch (Exception ignored) {}
    }

    /**
     * Single pending recognizer restart (v0.9). Previously every error
     * posted its own restart runnable; they stacked up and fired in a
     * tight error-11 loop. Now a new schedule replaces the old one.
     */
    private void scheduleRecognizerRestart(long delayMs, boolean barge) {
        if (recognizerRestartRunnable != null) {
            sessionHandler.removeCallbacks(recognizerRestartRunnable);
        }
        recognizerRestartRunnable = () -> {
            recognizerRestartRunnable = null;
            if (barge) startBargeInListening();
            else startSessionListening();
        };
        sessionHandler.postDelayed(recognizerRestartRunnable,
                Math.max(150, delayMs));
    }

    private Intent recognizerIntent(boolean partial) {
        // v2.1 regression restore: the v0.1/v0.4 session config that
        // DID match on this phone was minimal — FREE_FORM, hi-IN,
        // partial flag, nothing else. Later versions added language
        // alternation (en-IN default), LANGUAGE_PREFERENCE, MAX_RESULTS,
        // CALLING_PACKAGE, PREFER_OFFLINE=false and short silence
        // extras (1800/1200/700); on-device that became error=7
        // no-match loops and mic test heard=false. Restored exactly;
        // language only flips on language-unavailable errors.
        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, sessionLanguage);
        intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, partial);
        // v2.3: speech began but error=7 before final. Give Hindi
        // endpointing a little more complete-silence time; nothing
        // else added back (v0.1 minimal config otherwise restored).
        intent.putExtra(RecognizerIntent
                .EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2500);
        intent.putExtra(RecognizerIntent
                .EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS,
                1800);
        return intent;
    }

    /** Stop the Vosk session turn, if any (single mic owner). */
    private void stopVoskSession() {
        voskSessionActive = false;
        VoskSessionEngine engine = voskSessionEngine;
        voskSessionEngine = null;
        if (engine != null) {
            try { engine.stop(); } catch (Exception ignored) {}
        }
    }

    /**
     * Vosk session turn (v2.6): primary command ear when the model
     * is downloaded. Grammar skills + free re-decode, live partial
     * captions, one terminal result — replaces the hi-IN error=7
     * restart loop. SpeechRecognizer is only the fallback.
     */
    private boolean startVoskSessionListening() {
        if (!VoskWakeEngine.modelReady(this)) return false;
        partialDispatch.resetTurn();
        stopVoskSession();
        // Single mic owner: SpeechRecognizer must release first.
        try { if (speechRecognizer != null) speechRecognizer.cancel(); }
        catch (Exception ignored) {}
        recognizerActive = false;
        voskSessionActive = true;
        voskSessionTried = true;
        bargeListenOnly = false;
        partialDispatch.resetTurn();
        recognizerStartedAt = System.currentTimeMillis();
        recognizerCycleStartedAt = recognizerStartedAt;
        lastPartialAtMs = 0;
        OrbStateBus.set(OrbState.LISTENING);
        refreshSessionPanel();
        postWake.listenStarted();
        postWakeStage(PostWakeFlow.Stage.LISTENING,
                "bolo, Vosk offline sun raha hai");
        showOrbCaption("Listening… bolo");
        voskSessionEngine = new VoskSessionEngine(this,
                new VoskSessionEngine.Listener() {
            @Override public void onPartial(String text) {
                lastSessionPartial = text;
                lastPartialAtMs = System.currentTimeMillis();
                speechBeganAt = speechBeganAt == 0
                        ? System.currentTimeMillis() : speechBeganAt;
                if (heardLiveView != null) {
                    heardLiveView.setText("Heard (live, Vosk): \""
                            + text + "\"");
                }
                showOrbCaption("Heard: " + text);
                // v2.7: same confident-partial dispatch as the
                // SpeechRecognizer path.
                onSessionPartial(text);
            }
            @Override public void onFinal(String command, boolean grammar) {
                voskSessionActive = false;
                voskSessionTried = false;
                sessionNoMatchCount = 0;
                lastSessionPartial = "";
                speechBeganAt = 0;
                trace("vosk session final grammar=" + grammar
                        + " command=\"" + command + "\"");
                if (isDuplicateFinal(command)) return;
                if (sessionActive && !sessionMuted) {
                    handleSessionUtterance(command);
                }
            }
            @Override public void onFailure(String reason) {
                voskSessionActive = false;
                postWakeStage(PostWakeFlow.Stage.FAILED, reason);
                if (!sessionActive || sessionMuted || taskRunning
                        || sessionSpeaking) return;
                // One SpeechRecognizer fallback turn, never a loop:
                // voskSessionTried stays true until a command lands.
                log("Vosk session: " + reason
                        + ". Ek baar SpeechRecognizer se sun raha hun.");
                sessionHandler.postDelayed(
                        MainActivity.this::startSessionListening, 500);
            }
        });
        boolean started = voskSessionEngine.start();
        if (!started) {
            voskSessionActive = false;
            voskSessionEngine = null;
        }
        return started;
    }

    /** Session turn: listen for follow-ups, no wake word needed. */
    private void startSessionListening() {
        // v2.5: no silent guard returns — every blocked listen is
        // traced and either queued or terminal with a reason.
        if (!sessionActive) {
            trace("session listening skipped: session inactive");
            return;
        }
        if (sessionMuted) {
            postWakeStage(PostWakeFlow.Stage.FAILED,
                    "mic muted hai, unmute karke bolo");
            return;
        }
        if (sessionSpeaking) {
            pendingListenAfterSpeech = true;
            trace("session listening queued after speech");
            return;
        }
        if (taskRunning) {
            listenAfterTask = true;
            trace("session listening queued after task");
            log("Task chal raha hai; khatam hote hi sununga. "
                    + "Beech me rokna ho to orb tap karo.");
            return;
        }
        long sinceCancel = System.currentTimeMillis()
                - lastRecognizerCancelAt;
        if (sinceCancel < PostWakeFlow.RECOGNIZER_SETTLE_MS) {
            // Recognizer cancel is async; starting instantly is the
            // ERROR_RECOGNIZER_BUSY / lost-command race.
            scheduleRecognizerRestart(
                    PostWakeFlow.RECOGNIZER_SETTLE_MS - sinceCancel,
                    false);
            return;
        }
        yieldMicToSession();
        ListeningStateMachine.shared().force(
                ListeningStateMachine.Owner.SESSION);
        if (!sessionWindowOpen() && !taskRunning) {
            postWakeStage(PostWakeFlow.Stage.FAILED,
                    "session window khatam");
            endSession(false);
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            pendingMicAction = 4;
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 4);
            postWakeStage(PostWakeFlow.Stage.FAILED,
                    "microphone permission chahiye");
            log("Microphone permission chahiye sunne ke liye — Allow karo, "
                    + "phir main khud sunna start karunga.");
            refreshListeningDiagnostics();
            return;
        }
        // Setup gate warning (v2.6): never listen silently when
        // the task cannot execute.
        String setupWarning = setupGate().sessionWarning();
        if (!setupWarning.isEmpty()) {
            log("⚠ " + setupWarning);
            showOrbCaption("⚠ " + setupWarning);
            refreshSetupGate();
        }
        // Vosk primary (v2.6): downloaded model hears the command;
        // SpeechRecognizer hi-IN error=7 loop is only fallback.
        if (!voskSessionTried
                && com.prashant977.orbit.engine.VoskSessionGrammar
                        .voskPrimary(VoskWakeEngine.modelReady(this))) {
            if (startVoskSessionListening()) return;
            voskSessionTried = true;
        }
        if (!ensureRecognizer()) {
            postWakeStage(PostWakeFlow.Stage.FAILED,
                    "speech recognition available nahi");
            log("Speech recognition available nahi — Google voice typing "
                    + "enable karo, ya neeche type karke command do.");
            refreshListeningDiagnostics();
            endSession(false);
            return;
        }
        if (recognizerActive && !bargeListenOnly) {
            long activeMs = System.currentTimeMillis()
                    - recognizerStartedAt;
            if (activeMs < PostWakeFlow.RECOGNIZER_WATCHDOG_MS) {
                TaskTrace.logCoalesced("session-already-active",
                        "session listening already active " + activeMs + "ms");
                refreshTraceView();
                return;
            }
            trace("stale recognizerActive " + activeMs
                    + "ms — recreating recognizer");
            destroySessionRecognizer();
            if (!ensureRecognizer()) {
                handleFailureDecision(postWake.onEmptyResult());
                return;
            }
        }
        bargeListenOnly = false;
        partialDispatch.resetTurn();
        recognizerStartedAt = System.currentTimeMillis();
        recognizerCycleStartedAt = recognizerStartedAt;
        lastPartialAtMs = 0;
        OrbStateBus.set(OrbState.LISTENING);
        refreshSessionPanel();
        postWake.listenStarted();
        postWakeStage(PostWakeFlow.Stage.LISTENING,
                "bolo, command sun raha hun (attempt "
                        + postWake.listenAttempts() + "/"
                        + PostWakeFlow.MAX_LISTEN_ATTEMPTS + ")");
        final long listenStartedAt = recognizerStartedAt;
        sessionHandler.postDelayed(() -> {
            if (sessionActive && !sessionMuted && !sessionSpeaking
                    && !taskRunning && recognizerActive
                    && recognizerStartedAt == listenStartedAt
                    && System.currentTimeMillis() - listenStartedAt
                            >= PostWakeFlow.RECOGNIZER_WATCHDOG_MS
                    - 100) {
                // No callback at all: wedged recognizer. Terminal
                // retry/return handling, never a silent hang.
                TaskTrace.logCoalesced("recognizer-watchdog",
                        "recognizer watchdog: no callback in "
                        + PostWakeFlow.RECOGNIZER_WATCHDOG_MS + "ms");
                refreshTraceView();
                cancelRecognizer();
                handleRecognizerFailure(
                        RecognizerBackoff.ERROR_CLIENT);
            }
        }, PostWakeFlow.RECOGNIZER_WATCHDOG_MS);
        try {
            if (recognizerActive) speechRecognizer.cancel();
            recognizerActive = true;
            ListeningDiagnostics.setLanguage(sessionLanguage);
            speechRecognizer.startListening(recognizerIntent(true));
            TaskTrace.logCoalesced("session-start-listening",
                    "session recognizer startListening lang=" + sessionLanguage);
            refreshTraceView();
        } catch (Exception e) {
            recognizerActive = false;
            consecutiveRecognizerErrors++;
            trace("session listening failed " + e);
            handleRecognizerFailure(RecognizerBackoff.ERROR_CLIENT);
        }
    }

    /** While Orbit speaks, listen for the user barging in. */
    private void startBargeInListening() {
        if (!sessionSpeaking || sessionMuted) return;
        if (bargePausedForSpeech) return; // tap-to-interrupt fallback
        if (recognizerActive && bargeListenOnly) return;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) return;
        if (!ensureRecognizer()) return;
        bargeListenOnly = true;
        ListeningStateMachine.shared().force(
                ListeningStateMachine.Owner.BARGE_IN);
        recognizerCycleStartedAt = System.currentTimeMillis();
        try {
            if (recognizerActive) speechRecognizer.cancel();
            recognizerActive = true;
            speechRecognizer.startListening(recognizerIntent(true));
        } catch (Exception e) {
            recognizerActive = false;
            consecutiveRecognizerErrors++;
            scheduleRecognizerRestart(RecognizerBackoff.delayMs(
                    RecognizerBackoff.ERROR_CLIENT,
                    consecutiveRecognizerErrors, 0), true);
        }
    }

    private void startListening() {
        if (sessionSpeaking) { onOrbTapped(); return; }
        if (sessionActive) { startSessionListening(); return; }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            pendingMicAction = 1;
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 1);
            toast("Microphone permission do, phir Speak dabao.");
            return;
        }
        startSession(true);
    }

    private String wakeTestNote(String heard) {
        String command = com.prashant977.orbit.engine.WakePhrase
                .wakeCommand(heard);
        if (command == null) return " — wake phrase match NAHI hua";
        return command.isEmpty()
                ? " — WAKE MATCH ✓ (session start hoga)"
                : " — WAKE MATCH ✓ command=\"" + command + "\"";
    }

    private void updateWakeSensitivityLabel(int sensitivity) {
        if (wakeSensitivityLabel != null) {
            wakeSensitivityLabel.setText("Wake sensitivity: " + sensitivity
                    + "/100 · wake score threshold "
                    + com.prashant977.orbit.engine.WakeCalibration
                            .thresholdFor(sensitivity));
        }
    }

    private void refreshWakeCalibrationView(String note) {
        if (wakeCalibrationView == null) return;
        runOnUiThread(() -> {
            if (wakeCalibrationView == null) return;
            String model = OrbitPrefs.voskModel(this);
            wakeCalibrationView.setText(
                    (note == null || note.isEmpty() ? "" : note + "\n")
                    + "Model: " + model + "\n"
                    + VoskWakeEngine.modelStatus(this) + "\n"
                    + "Sensitivity: " + OrbitPrefs.wakeSensitivity(this)
                    + " · threshold "
                    + com.prashant977.orbit.engine.WakeCalibration
                            .thresholdFor(OrbitPrefs.wakeSensitivity(this))
                    + " · require phrase: "
                    + (OrbitPrefs.wakeRequirePhrase(this) ? "yes" : "no")
                    + "\nMic level: "
                    + com.prashant977.orbit.engine.AudioLevel.bar(
                            ListeningDiagnostics.lastRmsDb())
                    + " rawRMS=" + Math.round(
                            ListeningDiagnostics.lastRawRms())
                    + " source=" + ListeningDiagnostics.micSource()
                    + "\nLast Vosk partial: \""
                    + ListeningDiagnostics.lastPartial() + "\""
                    + " score=" + ListeningDiagnostics.lastWakeScore()
                    + (ListeningDiagnostics.lastWakeConfidence() >= 0
                            ? " conf=" + Math.round(ListeningDiagnostics
                                    .lastWakeConfidence() * 100) + "%"
                            : " conf=—")
                    + "\n" + ListeningDiagnostics.wakeHistoryText());
        });
    }

    /** Real 5-second Vosk wake calibration (not SpeechRecognizer). */
    private void startWakeCalibration() {
        if (wakeCalibrationActive) return;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            pendingMicAction = 5;
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 5);
            log("Wake calibration ke liye Microphone permission Allow karo.");
            return;
        }
        if (!VoskWakeEngine.modelReady(this)) {
            String msg = "Vosk model ready nahi hai. Pehle model select "
                    + "karke download karo: Indian English recommended; "
                    + "Hindi model tab try karo jab tum ऑर्बिट सुनो zyada "
                    + "bolte ho.\n" + VoskWakeEngine.modelStatus(this);
            log(msg);
            refreshWakeCalibrationView(msg);
            return;
        }
        yieldMicToSession();
        destroySessionRecognizer();
        restoreSessionAudio();
        ListeningStateMachine.shared().force(
                ListeningStateMachine.Owner.MIC_TEST);
        wakeCalibrationActive = true;
        wakeCalibrationWakes = 0;
        wakeCalibrationHeard = "";
        OrbStateBus.set(OrbState.LISTENING);
        refreshWakeCalibrationView(
                "Calibration chal raha hai (5s) — Hey Orbit 5 baar bolo.");
        log("Vosk wake calibration start. Hey Orbit 5 baar natural voice me bolo.");
        trace("wake calibration start model=" + OrbitPrefs.voskModel(this)
                + " sensitivity=" + OrbitPrefs.wakeSensitivity(this));
        calibrationEngine = new VoskWakeEngine(this,
                new VoskWakeEngine.Listener() {
                    @Override public void onWake() {}
                    @Override public void onStopListening() {}
                    @Override public void onError(String message) {
                        runOnUiThread(() -> {
                            log("Wake calibration error: " + message);
                            refreshWakeCalibrationView(
                                    "Calibration error: " + message);
                        });
                    }
                    @Override public void onHeard(String text, int score,
                            double confidence, boolean endpoint,
                            boolean woke) {
                        wakeCalibrationHeard = text;
                        if (woke) wakeCalibrationWakes++;
                        refreshWakeCalibrationView(
                                "Calibration suna: \"" + text
                                        + "\" score=" + score
                                        + (woke ? " WAKE ✓" : ""));
                        refreshListeningDiagnostics();
                    }
                }, OrbitPrefs.wakeSensitivity(this),
                OrbitPrefs.wakeRequirePhrase(this), true);
        // Give WakeWordService time to release AudioRecord.
        sessionHandler.postDelayed(() -> {
            if (!wakeCalibrationActive || calibrationEngine == null) return;
            if (!calibrationEngine.start()) {
                finishWakeCalibration("Vosk calibration start nahi hua.");
            }
        }, 450);
        sessionHandler.postDelayed(() -> {
            if (wakeCalibrationActive) {
                finishWakeCalibration(null);
            }
        }, 5_450);
    }

    private void finishWakeCalibration(String error) {
        if (!wakeCalibrationActive) return;
        wakeCalibrationActive = false;
        if (calibrationEngine != null) {
            calibrationEngine.stop();
            calibrationEngine = null;
        }
        String result;
        if (error != null) {
            result = error;
        } else if (wakeCalibrationWakes > 0) {
            result = "Wake calibration PASS ✓ wakes="
                    + wakeCalibrationWakes
                    + " last heard=\"" + wakeCalibrationHeard + "\"";
        } else {
            result = "Wake calibration: wake match nahi hua. Last heard=\""
                    + wakeCalibrationHeard + "\" score="
                    + ListeningDiagnostics.lastWakeScore()
                    + ". Sensitivity 85 karke dobara test karo; phir bhi "
                    + "na ho to dusra model (Hindi/Indian English) try karo.";
        }
        log(result);
        trace("wake calibration done wakes=" + wakeCalibrationWakes
                + " heard=" + wakeCalibrationHeard);
        refreshWakeCalibrationView(result);
        OrbStateBus.set(OrbState.IDLE);
        if (sessionActive) {
            ListeningStateMachine.shared().force(
                    ListeningStateMachine.Owner.SESSION);
            sessionHandler.postDelayed(this::startSessionListening, 500);
        } else {
            resumeWakeListening();
        }
        refreshListeningDiagnostics();
    }

    /** 5-second mic/wake test with live partials and exact checklist. */
    private void startMicTest() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            pendingMicAction = 5;
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 5);
            log("Mic test ke liye Microphone permission Allow karo.");
            return;
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            String msg = ListeningDiagnostics.nothingHeardChecklist(
                    true, false, batteryExempt());
            log(msg);
            if (heardLiveView != null) heardLiveView.setText(msg);
            refreshListeningDiagnostics();
            return;
        }
        yieldMicToSession();
        ListeningStateMachine.shared().force(
                ListeningStateMachine.Owner.MIC_TEST);
        if (!ensureRecognizer()) {
            log("Speech recognizer available nahi hai.");
            refreshListeningDiagnostics();
            return;
        }
        micTestActive = true;
        micTestHeard = "";
        micTestStartedAt = System.currentTimeMillis();
        bargeListenOnly = false;
        OrbStateBus.set(OrbState.LISTENING);
        if (heardLiveView != null) {
            heardLiveView.setText("Mic test chal raha hai (5s) — bolo: "
                    + "\"Hey Orbit volume kam karo\"");
        }
        log("Mic test start (lang=" + sessionLanguage
                + "). Bolo: \"Hey Orbit volume kam karo\"");
        trace("mic test start lang=" + sessionLanguage);
        sessionHandler.postDelayed(() -> {
            if (micTestActive) finishMicTest(
                    !micTestHeard.trim().isEmpty(), 0);
        }, 5_000);
        try {
            if (recognizerActive) speechRecognizer.cancel();
            recognizerActive = true;
            speechRecognizer.startListening(recognizerIntent(true));
        } catch (Exception e) {
            finishMicTest(false, RecognizerBackoff.ERROR_CLIENT);
        }
        refreshListeningDiagnostics();
    }

    private void finishMicTest(boolean heardSomething, int error) {
        if (!micTestActive) return;
        micTestActive = false;
        cancelRecognizer();
        long ms = System.currentTimeMillis() - micTestStartedAt;
        String result;
        if (heardSomething) {
            result = "Mic test PASS ✓ (" + ms + "ms) Suna: \""
                    + micTestHeard + "\"" + wakeTestNote(micTestHeard);
        } else {
            result = "Mic test FAIL ✗ (" + ms + "ms)"
                    + (error != 0 ? " — "
                            + ListeningStateMachine.errorMeaning(error) : "")
                    + "\n" + ListeningDiagnostics.nothingHeardChecklist(
                            checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                                    == PackageManager.PERMISSION_GRANTED,
                            SpeechRecognizer.isRecognitionAvailable(this),
                            batteryExempt());
            result += "\nLanguage: " + sessionLanguage
                    + " (v0.1 config; flip sirf language-unavailable par)";
        }
        log(result);
        trace("mic test done heard=" + heardSomething + " error=" + error
                + " text=" + micTestHeard);
        if (heardLiveView != null) heardLiveView.setText(result);
        OrbStateBus.set(OrbState.IDLE);
        if (sessionActive) {
            ListeningStateMachine.shared().force(
                    ListeningStateMachine.Owner.SESSION);
            sessionHandler.postDelayed(this::startSessionListening, 500);
        } else {
            resumeWakeListening();
        }
        refreshListeningDiagnostics();
    }

    /** Simulated heard command through the real dispatch path. */
    private void runDispatchSelfTest() {
        String simulated = "volume kam karo";
        StringBuilder out = new StringBuilder();
        out.append("DISPATCH SELF-TEST (simulated heard)\n");
        out.append("Heard: \"").append(simulated).append("\"\n");
        out.append("Mode: ").append(currentMode().wireName)
                .append(currentMode() == Mode.ACTION
                        ? " (action hoga)" : " (PLAN ONLY — Dry-run/Guide OFF karo action ke liye)")
                .append("\n");
        out.append("Queue before: paused=").append(taskQueue.isPaused())
                .append(" running=").append(taskRunning)
                .append(" pending=").append(taskQueue.pendingCount())
                .append("\n");
        CommandPlanner.Plan skill = SkillRouter.match(simulated);
        out.append("Route: ").append(skill != null
                ? "Skill (instant) " + skill.describe()
                : "Tiny AI planner").append("\n");
        out.append("Dispatching through Heard -> queue -> route -> "
                + "execution -> terminal result. Log dekho.\n");
        if (selfTestView != null) selfTestView.setText(out.toString());
        log(out.toString().trim());
        if (!sessionActive) startSession(false);
        dispatchHeard("self-test-simulated", simulated);
        // Restore volume only if ACTION mode actually changed it.
        // Dry-run/Guide self-test must never touch the phone.
        if (currentMode() != Mode.ACTION) return;
        sessionHandler.postDelayed(() -> {
            try {
                String back = executeStep(new CommandPlanner.Step(
                        CommandPlanner.Action.VOLUME_UP, "20",
                        "dispatch self-test restore"));
                log("Dispatch self-test volume restore: " + back);
            } catch (Exception ignored) {}
        }, 4_000);
    }

    private void initTts() {
        if (tts != null) return;
        tts = new TextToSpeech(this, status -> {
            if (status == TextToSpeech.SUCCESS) {
                int result = tts.setLanguage(new Locale("hi", "IN"));
                if (result == TextToSpeech.LANG_MISSING_DATA
                        || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                    tts.setLanguage(Locale.ENGLISH);
                }
                ttsReady = true;
                tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                    @Override public void onStart(String id) {
                        OrbStateBus.set(OrbState.SPEAKING);
                    }
                    @Override public void onDone(String id) { onTtsFinished(id); }
                    @Override public void onError(String id) { onTtsFinished(id); }
                });
            }
        });
    }

    private void onTtsFinished(String utteranceId) {
        runOnUiThread(() -> {
            int gen = -1;
            if (utteranceId != null
                    && utteranceId.startsWith("orbit-session-")) {
                try {
                    gen = Integer.parseInt(utteranceId.substring(
                            "orbit-session-".length()));
                } catch (NumberFormatException ignored) {}
            }
            if (gen < 0 || !postWake.isCurrentUtterance(gen)) {
                // Flushed/stale utterance: must not clear speaking
                // state or cancel the live recognizer (v2.5).
                trace("stale TTS callback ignored id=" + utteranceId);
                return;
            }
            if (!postWake.greetingFinished(gen)) {
                trace("duplicate TTS finish ignored gen=" + gen);
                return;
            }
            sessionSpeaking = false;
            currentUtteranceGen = -1;
            String partialCommand = bargeListenOnly
                    ? PostWakeFlow.usablePartial(lastSessionPartial) : "";
            boolean rescuePartial = !partialCommand.isEmpty()
                    && isUserBargeIn(partialCommand);
            bargeListenOnly = false;
            currentSpokenText = "";
            cancelRecognizer();
            if (OrbStateBus.current() == OrbState.SPEAKING) {
                OrbStateBus.set(OrbState.IDLE);
            }
            touchSession();
            if (rescuePartial && sessionActive) {
                // User spoke over the reply and no final arrived:
                // run what was heard instead of discarding it.
                postWakeStage(PostWakeFlow.Stage.HEARD,
                        "TTS ke dauraan suna: \"" + partialCommand
                                + "\"");
                lastSessionPartial = "";
                speechBeganAt = 0;
                handleSessionUtterance(partialCommand);
                refreshSessionPanel();
                return;
            }
            lastSessionPartial = "";
            speechBeganAt = 0;
            boolean wantListen = pendingListenAfterSpeech
                    || awaitingPostWakeCommand || sessionActive;
            pendingListenAfterSpeech = false;
            if (sessionActive && !sessionMuted && !taskRunning
                    && wantListen) {
                sessionHandler.postDelayed(this::startSessionListening,
                        PostWakeFlow.RECOGNIZER_SETTLE_MS);
            } else if (taskRunning) {
                listenAfterTask = true;
            }
            refreshSessionPanel();
        });
    }

    private void speak(String message) {
        // All spoken replies go through the session path so barge-in
        // listening is active whenever Orbit talks.
        if (!sessionActive) startSession(false);
        speakSession(message);
    }
}
