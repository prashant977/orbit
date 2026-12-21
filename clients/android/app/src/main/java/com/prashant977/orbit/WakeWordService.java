package com.prashant977.orbit;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.Manifest;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import com.prashant977.orbit.engine.OrbState;
import com.prashant977.orbit.engine.OrbStateBus;
import com.prashant977.orbit.engine.ListeningDiagnostics;
import com.prashant977.orbit.engine.ListeningStateMachine;
import com.prashant977.orbit.engine.RecognizerBackoff;
import com.prashant977.orbit.engine.WakePhrase;
import com.prashant977.orbit.engine.TaskTrace;
import com.prashant977.orbit.engine.AudioLevel;
import android.os.BatteryManager;
import java.util.ArrayList;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Opt-in wake-word listening: "Orbit", "Hello Orbit", "Hey Orbit",
 * "Orbit suno", "Hello Orbit suno" (+ common mishearings).
 *
 * v0.4 reliability overhaul after on-device feedback ("worked, but does
 * not keep working; fails many times"): the old loop had 500-650 ms dead
 * gaps, Hindi-only recognition (which mishears "Hello Orbit"), error
 * backoff up to ~22 s, and a fixed 6 s pause after detection with no
 * resume signal, so the user had to toggle/say it again and again.
 *
 * Now: near-immediate restart on the normal idle cadence
 * (NO_MATCH/SPEECH_TIMEOUT), small capped backoff for real errors,
 * recognizer recreation on CLIENT/RECOGNIZER_BUSY, a watchdog that
 * revives a silently-dead recognizer, alternating en-IN/en-IN/hi-IN
 * cycles, partial-result detection, fuzzy wake matching, a partial wake
 * lock while enabled, last-heard/last-error/detection-count diagnostics,
 * and automatic return to listening after a command (MainActivity sends
 * ACTION_RESUME; a short fallback timer covers the rest).
 *
 * v0.9: ERROR_SERVER_DISCONNECTED (11) and other server/network errors
 * back off exponentially (1s..30s, see RecognizerBackoff) instead of
 * restarting in a tight loop that keeps the recognition service
 * disconnected and floods diagnostics.
 *
 * Honest limits remain: Android SpeechRecognizer is not a true always-on
 * hotword engine. Depending on the phone it may use Google's service, it
 * costs battery, and some builds beep on restart. Roadmap: offline
 * openWakeWord / Vosk / Porcupine-style model + default assistant role.
 *
 * Off by default. Stopped from the toggle, notification Stop, or orb
 * long-press.
 */
public class WakeWordService extends Service {

    public static final String ACTION_STOP = "com.prashant977.orbit.STOP_WAKE_WORD";
    public static final String ACTION_RESUME = "com.prashant977.orbit.RESUME_WAKE_WORD";
    public static final String ACTION_PAUSE = "com.prashant977.orbit.PAUSE_ALWAYS_LISTENING";
    public static final String ACTION_UNPAUSE = "com.prashant977.orbit.UNPAUSE_ALWAYS_LISTENING";
    /** Session/mic-test owns the mic; this service stays foreground
     *  (microphone FGS privilege) but its recognizer is destroyed. */
    public static final String ACTION_YIELD_TO_SESSION = "com.prashant977.orbit.YIELD_TO_SESSION";
    public static final String EXTRA_COMMAND = "wake_command";
    public static final String EXTRA_START_MIC = "wake_start_mic";
    public static final String EXTRA_START_SESSION = "wake_start_session";

    private static volatile boolean running;
    private static volatile boolean paused;
    private static volatile boolean listeningNow;
    private static volatile String lastHeard = "";
    private static volatile String lastError = "";
    private static volatile String currentLanguage = "";
    private static volatile int detectionCount;
    private static volatile int restartCount;
    private static volatile boolean yieldedToSession;
    public static boolean isYieldedToSession() { return yieldedToSession; }

    public static boolean isRunning() { return running; }
    public static boolean isPaused() { return paused; }
    public static boolean isListeningNow() { return listeningNow; }
    public static String lastHeard() { return lastHeard; }
    public static String lastError() { return lastError; }
    public static String currentLanguage() { return currentLanguage; }
    public static int detectionCount() { return detectionCount; }
    public static int restartCount() { return restartCount; }

    public static String statusLine() {
        if (!running) return "Always Listening: OFF";
        if (paused) return "Always Listening: PAUSED (mic off). Resume from notification or app.";
        if (yieldedToSession) return "Always Listening: session mic owner hai "
                + "(wake recognizer yielded, foreground service active)";
        StringBuilder sb = new StringBuilder("Always Listening: ON");
        sb.append(usingVoskStatic ? " · Vosk offline wake"
                : " · SpeechRecognizer fallback (download Vosk model)");
        sb.append(listeningNow ? " · listening" : " · restarting");
        if (usingVoskStatic) {
            sb.append("\nMic level: ").append(AudioLevel.bar(voskLevelDb));
        }
        if (!currentLanguage.isEmpty()) sb.append(" · ").append(currentLanguage);
        sb.append(" · detections ").append(detectionCount);
        sb.append(" · restarts ").append(restartCount);
        if (!ListeningDiagnostics.lastPartial().isEmpty()) {
            sb.append("\nLast partial: \"")
                    .append(ListeningDiagnostics.lastPartial()).append('"');
        }
        if (!lastHeard.isEmpty()) sb.append("\nLast heard: \"").append(lastHeard).append('"');
        if (!lastError.isEmpty()) sb.append("\nLast wake note: ").append(lastError);
        return sb.toString();
    }

    // Wake matching lives in engine.WakePhrase (broad mishearings,
    // unit-tested). Languages alternate en-IN/hi-IN: wake words are
    // English, commands Hinglish; a missing pack for one language must
    // never make Orbit deaf (v1.1 language fallback).
    private static final String[] LANGUAGE_CYCLE = {"en-IN", "en-IN", "hi-IN"};

    private SpeechRecognizer recognizer;
    private VoskWakeEngine voskEngine;
    private volatile boolean usingVosk;
    private volatile boolean screenOffPaused;
    public static boolean isUsingVosk() { return usingVoskStatic; }
    private static volatile boolean usingVoskStatic;
    private static volatile float voskLevelDb = -99f;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private PowerManager.WakeLock wakeLock;
    private boolean stopping;
    private boolean handlingDetection;
    private long lastDetectionAt;
    private int consecutiveErrors;
    private int consecutiveServerErrors;
    private int rapidIdleErrors;
    private long cycleStartedAt;
    private int cycle;
    private int generation; // invalidates stale callbacks after recreation
    private int consecutiveNoMatch;
    private String lastNotifiedPartial = "";
    private long lastPartialNotifyAt;
    private boolean enUnavailable;
    private boolean hiUnavailable;
    private String pendingBareWake = null;
    private final Runnable bareWakeRunnable = () -> {
        if (pendingBareWake != null && !stopping && !paused
                && !handlingDetection) {
            pendingBareWake = null;
            onWakeDetected("");
        }
    };

    private final Runnable restartRunnable = this::startRecognizer;
    private final Runnable watchdogRunnable = () -> {
        if (stopping || handlingDetection) return;
        // No callback at all for a while: recognizer died silently.
        lastError = "watchdog: no recognizer callback, recreating";
        destroyRecognizer();
        consecutiveErrors++;
        scheduleRestart(RecognizerBackoff.delayMs(
                RecognizerBackoff.ERROR_CLIENT, consecutiveErrors, 15_000));
    };

    private final BroadcastReceiver screenReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) {
                if (OrbitPrefs.wakePauseScreenOff(context)) {
                    screenOffPaused = true;
                    destroyRecognizer();
                    listeningNow = false;
                    lastError = "paused while screen off (battery option)";
                    startAsForeground();
                }
                return;
            }
            if (Intent.ACTION_BATTERY_LOW.equals(intent.getAction())
                    || PowerManager.ACTION_POWER_SAVE_MODE_CHANGED
                            .equals(intent.getAction())) {
                if (OrbitPrefs.wakePauseLowBattery(context)
                        && batterySaverOrLow(context)) {
                    destroyRecognizer();
                    listeningNow = false;
                    lastError = "paused: Battery Saver / low battery "
                            + "(option in app; orb tap still works)";
                    startAsForeground();
                }
                return;
            }
            // Screen back on: resume listening immediately.
            screenOffPaused = false;
            if (!stopping && !paused && !handlingDetection) {
                consecutiveServerErrors = 0;
                scheduleRestart(300);
            }
        }
    };
    private boolean screenReceiverRegistered;

    @Override
    public void onCreate() {
        super.onCreate();
        try {
            IntentFilter filter = new IntentFilter();
            filter.addAction(Intent.ACTION_SCREEN_ON);
            filter.addAction(Intent.ACTION_SCREEN_OFF);
            filter.addAction(Intent.ACTION_USER_PRESENT);
            filter.addAction(Intent.ACTION_BATTERY_LOW);
            filter.addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED);
            registerReceiver(screenReceiver, filter);
            screenReceiverRegistered = true;
        } catch (Exception ignored) {}
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            OrbitPrefs.setWakeEnabled(this, false);
            stopListening();
            stopSelf();
            return START_NOT_STICKY;
        }
        stopping = false;
        running = true;
        if (ACTION_PAUSE.equals(action)) {
            pauseAlwaysListening();
            return START_STICKY;
        }
        if (ACTION_YIELD_TO_SESSION.equals(action)) {
            // Single-owner handoff: destroy wake recognizer, stay
            // foreground so the session keeps microphone FGS privilege
            // in other apps. Does NOT enable Always Listening by itself.
            yieldedToSession = true;
            handlingDetection = true;
            handler.removeCallbacks(restartRunnable);
            handler.removeCallbacks(watchdogRunnable);
            handler.removeCallbacks(bareWakeRunnable);
            destroyRecognizer();
            ListeningStateMachine.shared().force(
                    ListeningStateMachine.Owner.SESSION);
            acquireWakeLock();
            startAsForeground();
            return START_STICKY;
        }
        if (ACTION_RESUME.equals(action) && !OrbitPrefs.wakeEnabled(this)) {
            // Session ended and user never enabled Always Listening.
            stopListening();
            stopSelf();
            return START_NOT_STICKY;
        }
        yieldedToSession = false;
        OrbitPrefs.setWakeEnabled(this, true);
        if (ACTION_UNPAUSE.equals(action)) {
            paused = false;
            OrbitPrefs.setAlwaysPaused(this, false);
            acquireWakeLock();
            startAsForeground();
            scheduleRestart(200);
            return START_STICKY;
        }
        if (OrbitPrefs.alwaysPaused(this)) {
            paused = true;
            startAsForeground();
            return START_STICKY;
        }
        paused = false;
        acquireWakeLock();
        startAsForeground();
        if (ACTION_RESUME.equals(action)) {
            // Command finished: go straight back to listening. Short
            // settle only; the session recognizer is already destroyed
            // by MainActivity before it sends RESUME.
            handlingDetection = false;
            ListeningStateMachine.shared().claim(
                    ListeningStateMachine.Owner.WAKE);
            scheduleRestart(350);
        } else if (!listeningNow && !handlingDetection) {
            scheduleRestart(0);
        }
        return START_STICKY;
    }

    /** Instant, obvious pause: mic off, notification shows Resume. */
    private void pauseAlwaysListening() {
        paused = true;
        yieldedToSession = false;
        ListeningStateMachine.shared().force(
                ListeningStateMachine.Owner.PAUSED);
        OrbitPrefs.setAlwaysPaused(this, true);
        handlingDetection = false;
        handler.removeCallbacksAndMessages(null);
        destroyRecognizer();
        releaseWakeLock();
        OrbStateBus.set(OrbState.IDLE);
        startAsForeground();
    }

    @Override
    public void onDestroy() {
        if (screenReceiverRegistered) {
            try { unregisterReceiver(screenReceiver); } catch (Exception ignored) {}
            screenReceiverRegistered = false;
        }
        stopListening();
        super.onDestroy();
    }

    private void stopListening() {
        stopping = true;
        running = false;
        paused = false;
        yieldedToSession = false;
        ListeningStateMachine.shared().force(
                ListeningStateMachine.Owner.NONE);
        listeningNow = false;
        handlingDetection = false;
        handler.removeCallbacksAndMessages(null);
        destroyRecognizer();
        releaseWakeLock();
        if (OrbStateBus.current() == OrbState.LISTENING) OrbStateBus.set(OrbState.IDLE);
    }

    private void destroyRecognizer() {
        generation++;
        if (voskEngine != null) {
            voskEngine.stop();
            voskEngine = null;
        }
        usingVosk = false;
        usingVoskStatic = false;
        if (recognizer != null) {
            try { recognizer.cancel(); } catch (Exception ignored) {}
            try { recognizer.destroy(); } catch (Exception ignored) {}
            recognizer = null;
        }
        listeningNow = false;
    }

    private void acquireWakeLock() {
        try {
            if (wakeLock == null) {
                PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
                if (pm != null) {
                    wakeLock = pm.newWakeLock(
                            PowerManager.PARTIAL_WAKE_LOCK, "orbit:wake-word");
                    wakeLock.setReferenceCounted(false);
                }
            }
            if (wakeLock != null && !wakeLock.isHeld()) wakeLock.acquire(10 * 60 * 1000L); // renewed on recognizer cycles
        } catch (Exception ignored) {}
    }

    private void releaseWakeLock() {
        try {
            if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        } catch (Exception ignored) {}
    }

    private void startAsForeground() {
        String channelId = "orbit_wake_word";
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null && Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = new NotificationChannel(
                    channelId, "Orbit wake word", NotificationManager.IMPORTANCE_LOW);
            channel.setShowBadge(false);
            nm.createNotificationChannel(channel);
        }
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent openPending = PendingIntent.getActivity(
                this, 10, open, PendingIntent.FLAG_IMMUTABLE);
        Intent stop = new Intent(this, WakeWordService.class).setAction(ACTION_STOP);
        PendingIntent stopPending = PendingIntent.getService(
                this, 11, stop, PendingIntent.FLAG_IMMUTABLE);
        Intent pauseIntent = new Intent(this, WakeWordService.class)
                .setAction(paused ? ACTION_UNPAUSE : ACTION_PAUSE);
        PendingIntent pausePending = PendingIntent.getService(
                this, 12, pauseIntent, PendingIntent.FLAG_IMMUTABLE
                        | PendingIntent.FLAG_UPDATE_CURRENT);
        String text = paused
                ? "Paused — microphone is OFF. Tap Resume to listen again."
                : yieldedToSession
                ? "Session listening — bolo, Orbit sun raha hai."
                : (usingVosk ? "Vosk offline — say “Hey Orbit”. Detections: "
                        : "Say “Hello Orbit”. Detections: ") + detectionCount
                        + (lastHeard.isEmpty() ? "" : " · Last heard: " + lastHeard);
        Notification notification = new Notification.Builder(this, channelId)
                .setContentTitle(paused ? "Orbit Always Listening paused"
                        : yieldedToSession ? "Orbit session listening"
                        : "Orbit is always listening")
                .setContentText(text)
                .setSmallIcon(paused ? R.drawable.orb_idle : R.drawable.orb_listening)
                .setContentIntent(openPending)
                .addAction(new Notification.Action.Builder(null,
                        paused ? "Resume" : "Pause", pausePending).build())
                .addAction(new Notification.Action.Builder(null, "Stop", stopPending).build())
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .build();
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(2, notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
            } else {
                startForeground(2, notification);
            }
        } catch (Exception e) {
            lastError = "foreground start failed: " + e.getMessage();
        }
    }

    private boolean batterySaverOrLow(Context context) {
        try {
            PowerManager pm = (PowerManager)
                    context.getSystemService(Context.POWER_SERVICE);
            if (pm != null && pm.isPowerSaveMode()) return true;
            Intent battery = context.registerReceiver(null,
                    new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (battery != null) {
                int level = battery.getIntExtra(
                        BatteryManager.EXTRA_LEVEL, -1);
                int scale = battery.getIntExtra(
                        BatteryManager.EXTRA_SCALE, -1);
                int status = battery.getIntExtra(
                        BatteryManager.EXTRA_STATUS, -1);
                boolean charging = status
                        == BatteryManager.BATTERY_STATUS_CHARGING
                        || status == BatteryManager.BATTERY_STATUS_FULL;
                if (!charging && level >= 0 && scale > 0
                        && level * 100 / scale <= 15) return true;
            }
        } catch (Exception ignored) {}
        return false;
    }

    /**
     * Wake entry point (v2.1): Vosk offline grammar spotting is the
     * primary engine when its model is downloaded. The
     * SpeechRecognizer loop that failed on-device (error=7 cycles,
     * 0 detections) is only a clearly-labelled fallback until the
     * model setup is done; orb tap/Bolo always works either way.
     */
    private void startRecognizer() {
        if (stopping || handlingDetection || paused || yieldedToSession
                || screenOffPaused) return;
        if (OrbitPrefs.wakePauseLowBattery(this)
                && batterySaverOrLow(this)) {
            listeningNow = false;
            lastError = "paused: Battery Saver / battery <=15% "
                    + "(charge karo ya app me option OFF karo)";
            startAsForeground();
            scheduleRestart(60_000);
            return;
        }
        if (VoskWakeEngine.modelReady(this)) {
            startVoskWake();
        } else {
            lastError = "Vosk model not downloaded — SpeechRecognizer "
                    + "fallback (unreliable). App me Vosk model download karo.";
            startSpeechRecognizer();
        }
    }

    private void startVoskWake() {
        if (!ListeningStateMachine.shared().claim(
                ListeningStateMachine.Owner.WAKE)) {
            scheduleRestart(600);
            return;
        }
        acquireWakeLock();
        handler.removeCallbacks(watchdogRunnable);
        if (voskEngine != null && voskEngine.isRunning()) {
            listeningNow = true;
            return;
        }
        destroyRecognizer();
        usingVosk = true;
        usingVoskStatic = true;
        currentLanguage = "vosk:" + OrbitPrefs.voskModel(this);
        voskEngine = new VoskWakeEngine(this, new VoskWakeEngine.Listener() {
            @Override public void onWake() {
                if (!stopping && !paused && !handlingDetection) {
                    onWakeDetected("");
                }
            }
            @Override public void onStopListening() {
                pauseAlwaysListening();
            }
            @Override public void onError(String message) {
                listeningNow = false;
                lastError = message + " · retry in 10s";
                startAsForeground();
                scheduleRestart(10_000);
            }
        });
        if (voskEngine.start()) {
            listeningNow = true;
            restartCount++;
            ListeningDiagnostics.setRestarts(restartCount);
            // Keep the mic-level diagnostic fresh in the notification.
            handler.postDelayed(this::refreshVoskLevel, 2_000);
            startAsForeground();
        } else {
            listeningNow = false;
            scheduleRestart(10_000);
        }
    }

    private void refreshVoskLevel() {
        if (voskEngine != null && voskEngine.isRunning()
                && !stopping && !paused && !handlingDetection) {
            voskLevelDb = voskEngine.lastLevelDb();
            handler.postDelayed(this::refreshVoskLevel, 2_000);
        }
    }

    private void startSpeechRecognizer() {
        if (stopping || handlingDetection || paused || yieldedToSession) return;
        if (!ListeningStateMachine.shared().claim(
                ListeningStateMachine.Owner.WAKE)) {
            // Another owner (session/barge-in/test) holds the mic.
            scheduleRestart(600);
            return;
        }
        acquireWakeLock();
        handler.removeCallbacks(watchdogRunnable);
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            lastError = ListeningStateMachine.errorMeaning(
                    RecognizerBackoff.ERROR_INSUFFICIENT_PERMISSIONS);
            ListeningDiagnostics.error(
                    RecognizerBackoff.ERROR_INSUFFICIENT_PERMISSIONS);
            listeningNow = false;
            startAsForeground();
            scheduleRestart(10_000);
            return;
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            lastError = "speech recognition unavailable on this phone — "
                    + "enable Google voice typing / speech services";
            ListeningDiagnostics.errorText(lastError);
            listeningNow = false;
            scheduleRestart(10_000);
            return;
        }
        final int gen = generation;
        try {
            if (recognizer == null) {
                recognizer = SpeechRecognizer.createSpeechRecognizer(this);
                recognizer.setRecognitionListener(new Listener(gen));
            }
            String language = LANGUAGE_CYCLE[cycle++ % LANGUAGE_CYCLE.length];
            if ("en-IN".equals(language) && enUnavailable && !hiUnavailable) {
                language = "hi-IN";
            } else if ("hi-IN".equals(language) && hiUnavailable
                    && !enUnavailable) {
                language = "en-IN";
            }
            currentLanguage = language;
            ListeningDiagnostics.setLanguage(language);
            Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, language);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, language);
            intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
            intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5);
            intent.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE,
                    getPackageName());
            // Shorter windows (v1.1): partials carry detection, finals
            // must arrive fast. Long silence windows + constant
            // restarts meant "Hey Orbit" fell into dead gaps
            // (evidence: 131 restarts, 0 detections).
            intent.putExtra(
                    RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2500);
            intent.putExtra(
                    RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS,
                    1800);
            intent.putExtra(
                    RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 1200);
            cycleStartedAt = System.currentTimeMillis();
            recognizer.startListening(intent);
            listeningNow = true;
            restartCount++;
            ListeningDiagnostics.setRestarts(restartCount);
            // If nothing calls back, the recognizer is wedged: revive it.
            handler.postDelayed(watchdogRunnable, 15_000);
        } catch (Exception e) {
            listeningNow = false;
            lastError = "startListening failed: " + e.getMessage();
            destroyRecognizer();
            consecutiveErrors++;
            scheduleRestart(RecognizerBackoff.delayMs(
                    RecognizerBackoff.ERROR_CLIENT, consecutiveErrors, 0));
        }
    }

    private void scheduleRestart(long delayMs) {
        if (stopping || paused || yieldedToSession) return;
        handler.removeCallbacks(restartRunnable);
        handler.removeCallbacks(watchdogRunnable);
        handler.postDelayed(restartRunnable, Math.max(0, delayMs));
    }

    private final class Listener implements RecognitionListener {
        private final int gen;
        Listener(int gen) { this.gen = gen; }
        private boolean stale() { return gen != generation || stopping; }

        @Override public void onReadyForSpeech(Bundle params) {
            if (!stale()) listeningNow = true;
        }
        @Override public void onBeginningOfSpeech() {}
        @Override public void onRmsChanged(float rmsdB) {
            ListeningDiagnostics.rms(rmsdB);
        }
        @Override public void onBufferReceived(byte[] buffer) {}
        @Override public void onEndOfSpeech() {}
        @Override public void onEvent(int eventType, Bundle params) {}

        @Override public void onError(int error) {
            if (stale() || handlingDetection) return;
            listeningNow = false;
            long cycleMs = cycleStartedAt <= 0 ? 0
                    : System.currentTimeMillis() - cycleStartedAt;
            boolean serverError = RecognizerBackoff.isServerError(error);
            if (serverError) consecutiveServerErrors++;
            else if (!RecognizerBackoff.isIdleCadence(error)) {
                consecutiveServerErrors = 0;
            }
            if (RecognizerBackoff.isIdleCadence(error)) {
                // Quiet room cycles run for seconds; instant idle errors
                // mean the service is wedged — escalate those.
                rapidIdleErrors = cycleMs < 700 ? rapidIdleErrors + 1 : 0;
                consecutiveErrors = 0;
            } else {
                consecutiveErrors++;
            }
            if (error == RecognizerBackoff.ERROR_NO_MATCH
                    || error == RecognizerBackoff.ERROR_SPEECH_TIMEOUT) {
                consecutiveNoMatch++;
            } else {
                consecutiveNoMatch = 0;
            }
            if (error == RecognizerBackoff.ERROR_LANGUAGE_NOT_SUPPORTED
                    || error == RecognizerBackoff.ERROR_LANGUAGE_UNAVAILABLE) {
                // Drop the unavailable language; other one takes over.
                if (currentLanguage.startsWith("hi")) hiUnavailable = true;
                else enUnavailable = true;
                if (enUnavailable && hiUnavailable) {
                    enUnavailable = false; hiUnavailable = false;
                }
            }
            int count = serverError ? consecutiveServerErrors
                    : RecognizerBackoff.isIdleCadence(error)
                            ? Math.max(1, rapidIdleErrors) : consecutiveErrors;
            long delay = RecognizerBackoff.delayMs(error, count, cycleMs);
            if (error == RecognizerBackoff.ERROR_LANGUAGE_NOT_SUPPORTED
                    || error == RecognizerBackoff.ERROR_LANGUAGE_UNAVAILABLE) {
                delay = 200; // switch language immediately, stay listening
            }
            lastError = ListeningStateMachine.errorMeaning(error)
                    + (delay > 1000 ? " · retry in " + (delay / 1000) + "s" : "");
            ListeningDiagnostics.error(error);
            TaskTrace.logCoalesced("wake-recognizer-error-" + error,
                    "wake recognizer error=" + error + " consecutive=" + count
                            + " cycleMs=" + cycleMs + " lang=" + currentLanguage
                            + " restartIn=" + delay + "ms");
            switch (error) {
                case SpeechRecognizer.ERROR_RECOGNIZER_BUSY:
                case SpeechRecognizer.ERROR_CLIENT:
                    destroyRecognizer(); // wedged: recreate after backoff
                    break;
                case SpeechRecognizer.ERROR_SERVER_DISCONNECTED:
                    if (consecutiveServerErrors >= 2) destroyRecognizer();
                    break;
                default:
                    break;
            }
            scheduleRestart(delay);
        }

        @Override public void onPartialResults(Bundle partial) {
            if (stale() || handlingDetection) return;
            rememberHeard(partial, true);
            if (isStopListening(partial)) { pauseAlwaysListening(); return; }
            String command = findWakeCommand(partial);
            if (command != null && !command.isEmpty()) {
                handler.removeCallbacks(bareWakeRunnable);
                pendingBareWake = null;
                onWakeDetected(command);
            } else if (command != null) {
                // Bare "Hey Orbit" partial: give it 800ms to grow a
                // trailing command, then start the session anyway.
                // Previously bare partials were dropped and the final
                // often arrived as no-match, so nothing ever happened.
                if (pendingBareWake == null) {
                    pendingBareWake = "";
                    handler.postDelayed(bareWakeRunnable, 800);
                }
            }
        }

        @Override public void onResults(Bundle results) {
            if (stale() || handlingDetection) return;
            listeningNow = false;
            consecutiveErrors = 0;
            consecutiveServerErrors = 0;
            rapidIdleErrors = 0;
            consecutiveNoMatch = 0;
            handler.removeCallbacks(bareWakeRunnable);
            pendingBareWake = null;
            rememberHeard(results, false);
            if (isStopListening(results)) { pauseAlwaysListening(); return; }
            String command = findWakeCommand(results);
            if (command != null) {
                onWakeDetected(command);
            } else {
                scheduleRestart(150);
            }
        }
    }

    private void rememberHeard(Bundle bundle, boolean partial) {
        if (bundle == null) return;
        ArrayList<String> matches =
                bundle.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        if (matches != null && !matches.isEmpty()
                && matches.get(0) != null && !matches.get(0).trim().isEmpty()) {
            if (partial) {
                ListeningDiagnostics.heardPartial(matches.get(0));
                // Live wake partial in the notification so the user can
                // see what "Hey Orbit" is being heard as, from any app.
                long nowMs = System.currentTimeMillis();
                String heardNow = matches.get(0).trim();
                if (!heardNow.equals(lastNotifiedPartial)
                        && nowMs - lastPartialNotifyAt > 1200) {
                    lastNotifiedPartial = heardNow;
                    lastPartialNotifyAt = nowMs;
                    lastHeard = heardNow;
                    startAsForeground();
                }
            } else {
                lastHeard = matches.get(0).trim();
                ListeningDiagnostics.heardFinal(lastHeard);
            }
        }
    }

    private boolean isStopListening(Bundle bundle) {
        if (bundle == null) return false;
        ArrayList<String> matches =
                bundle.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        if (matches == null) return false;
        for (String heard : matches) {
            if (WakePhrase.isStopListening(heard)) return true;
        }
        return false;
    }

    private String findWakeCommand(Bundle bundle) {
        if (bundle == null) return null;
        ArrayList<String> matches =
                bundle.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        if (matches == null) return null;
        for (String heard : matches) {
            String command = wakeCommand(heard);
            if (command != null) return command;
        }
        return null;
    }

    /** Delegates to engine.WakePhrase (broad, unit-tested). */
    static String wakeCommand(String heard) {
        return WakePhrase.wakeCommand(heard);
    }

    private void onWakeDetected(String command) {
        long now = System.currentTimeMillis();
        if (now - lastDetectionAt < 2_500) { // partial+final duplicate guard
            scheduleRestart(300);
            return;
        }
        lastDetectionAt = now;
        detectionCount++;
        ListeningDiagnostics.setDetections(detectionCount);
        handlingDetection = true;
        yieldedToSession = true; // session owns mic from here
        listeningNow = false;
        handler.removeCallbacks(watchdogRunnable);
        handler.removeCallbacks(restartRunnable);
        handler.removeCallbacks(bareWakeRunnable);
        pendingBareWake = null;
        // Destroy (not just cancel) so the session recognizer never
        // fights this one for Android's single recognizer slot.
        destroyRecognizer();
        ListeningStateMachine.shared().force(
                ListeningStateMachine.Owner.SESSION);
        TaskTrace.log("wake detected command=\"" + command
                + "\" -> dispatch to session");
        OrbStateBus.set(OrbState.LISTENING);
        try {
            ToneGenerator tone = new ToneGenerator(AudioManager.STREAM_NOTIFICATION, 55);
            tone.startTone(ToneGenerator.TONE_PROP_ACK, 160);
            handler.postDelayed(tone::release, 400);
        } catch (Exception ignored) {}
        startAsForeground(); // refresh detection count / last heard
        Intent open = new Intent(this, MainActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        if (command != null && !command.isEmpty()) {
            open.putExtra(EXTRA_COMMAND, command);
        } else {
            // Bare "Hey Orbit" starts an ambient session (no call screen).
            open.putExtra(EXTRA_START_SESSION, true);
            open.putExtra(EXTRA_START_MIC, true);
        }
        try { startActivity(open); } catch (Exception e) {
            lastError = "could not open Orbit: " + e.getMessage();
        }
        // MainActivity sends ACTION_RESUME when the session ends. This
        // fallback only fires if the session never claimed the mic
        // (activity launch blocked); it must NOT restart the wake
        // recognizer while a session is legitimately listening.
        handler.postDelayed(() -> {
            if (stopping || paused) return;
            if (ListeningStateMachine.shared().owner()
                    == ListeningStateMachine.Owner.SESSION
                    && OrbitPrefs.wakeEnabled(this)) {
                // Session may still be active; check again later
                // instead of competing for the microphone.
                handler.postDelayed(() -> {
                    if (!stopping && !paused && yieldedToSession
                            && ListeningStateMachine.shared().owner()
                            == ListeningStateMachine.Owner.SESSION) {
                        TaskTrace.log("wake fallback: session still owner, "
                                + "not competing for mic");
                    }
                }, 20_000);
                return;
            }
            yieldedToSession = false;
            handlingDetection = false;
            scheduleRestart(200);
        }, 12_000);
    }

    private static String errorName(int error) {
        switch (error) {
            case SpeechRecognizer.ERROR_AUDIO: return "audio error";
            case SpeechRecognizer.ERROR_CLIENT: return "client error";
            case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS:
                return "insufficient permissions";
            case SpeechRecognizer.ERROR_NETWORK: return "network error";
            case SpeechRecognizer.ERROR_NETWORK_TIMEOUT: return "network timeout";
            case SpeechRecognizer.ERROR_NO_MATCH: return "no match";
            case SpeechRecognizer.ERROR_RECOGNIZER_BUSY: return "recognizer busy";
            case SpeechRecognizer.ERROR_SERVER: return "server error";
            case SpeechRecognizer.ERROR_SERVER_DISCONNECTED:
                return "server disconnected";
            case SpeechRecognizer.ERROR_SPEECH_TIMEOUT: return "speech timeout";
            case SpeechRecognizer.ERROR_TOO_MANY_REQUESTS:
                return "too many requests";
            case SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED:
                return "language not supported";
            case SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE:
                return "language unavailable";
            default: return "recognizer error";
        }
    }
}
