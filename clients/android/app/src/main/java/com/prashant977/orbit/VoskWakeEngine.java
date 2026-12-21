package com.prashant977.orbit;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.AudioManager;
import android.media.MediaRecorder;
import android.os.Handler;
import android.os.Looper;
import com.prashant977.orbit.engine.AudioLevel;
import com.prashant977.orbit.engine.AudioPreprocessor;
import com.prashant977.orbit.engine.WakeCalibration;
import com.prashant977.orbit.engine.ListeningDiagnostics;
import com.prashant977.orbit.engine.TaskTrace;
import com.prashant977.orbit.engine.VoskModelStore;
import com.prashant977.orbit.engine.VoskWakeGrammar;
import java.io.File;
import org.vosk.LibVosk;
import org.vosk.LogLevel;
import org.vosk.Model;
import org.vosk.Recognizer;

/**
 * Offline Vosk wake listening (v2.1). Replaces the SpeechRecognizer
 * restart loop as the primary wake engine: that loop is proven
 * unreliable on the user's Nothing Phone 1 (error=7 no-match cycles,
 * 0 detections, mic test heard=false). Here AudioRecord feeds 16 kHz
 * PCM16 straight into a grammar-constrained Vosk recognizer that can
 * only hear the wake phrases, fully offline, no Google service, no
 * restart beeps, no language-pack dependency.
 *
 * Single mic owner: WakeWordService starts/stops this engine; the
 * session recognizer only starts after stop() returns, so the two
 * never compete for the microphone.
 */
final class VoskWakeEngine {

    interface Listener {
        void onWake();
        void onStopListening();
        void onError(String message);
        default void onHeard(String text, int score, double confidence,
                             boolean endpoint, boolean woke) {}
    }

    private static final int SAMPLE_RATE = 16000;
    // 100 ms frames (v2.4): faster partials/endpointing than 250 ms,
    // still modest CPU for grammar-constrained Vosk.
    private static final int FRAME_SAMPLES = SAMPLE_RATE / 10;

    private final Context context;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean running;
    private Thread thread;
    private AudioRecord recorder;
    private Model model;
    private Recognizer recognizer;
    private volatile float lastLevelDb = -99f;
    private volatile long lastAudioAtMs;
    private volatile long lastVoiceAtMs;
    private volatile String lastPartial = "";
    private volatile String micSourceName = "";
    private volatile double lastRawRms;
    private volatile int lastScore;
    private volatile double lastConfidence = -1;
    private volatile double lastGain = 1.0;
    private final int sensitivity;
    private final boolean requirePhrase;
    private final boolean calibrationMode;
    String micSourceName() { return micSourceName; }
    double lastRawRms() { return lastRawRms; }
    private static final int[] AUDIO_SOURCES = {
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.MIC,
            MediaRecorder.AudioSource.DEFAULT,
            MediaRecorder.AudioSource.VOICE_COMMUNICATION};
    private static String sourceName(int source) {
        switch (source) {
            case MediaRecorder.AudioSource.VOICE_RECOGNITION:
                return "VOICE_RECOGNITION";
            case MediaRecorder.AudioSource.MIC: return "MIC";
            case MediaRecorder.AudioSource.VOICE_COMMUNICATION:
                return "VOICE_COMMUNICATION";
            default: return "DEFAULT";
        }
    }

    VoskWakeEngine(Context context, Listener listener) {
        this(context, listener, OrbitPrefs.wakeSensitivity(context),
                OrbitPrefs.wakeRequirePhrase(context), false);
    }

    VoskWakeEngine(Context context, Listener listener, int sensitivity,
                   boolean requirePhrase, boolean calibrationMode) {
        this.context = context.getApplicationContext();
        this.listener = listener;
        this.sensitivity = WakeCalibration.clampSensitivity(sensitivity);
        this.requirePhrase = requirePhrase;
        this.calibrationMode = calibrationMode;
    }

    int lastScore() { return lastScore; }
    double lastConfidence() { return lastConfidence; }
    double lastGain() { return lastGain; }

    boolean isRunning() { return running; }
    float lastLevelDb() { return lastLevelDb; }
    long lastAudioAtMs() { return lastAudioAtMs; }
    long lastVoiceAtMs() { return lastVoiceAtMs; }
    String lastPartial() { return lastPartial; }

    /** True when the selected model is downloaded and unpacked. */
    static boolean modelReady(Context context) {
        File dir = VoskModelStore.modelDir(
                context.getFilesDir(), OrbitPrefs.voskModel(context));
        return VoskModelStore.isModelReady(dir);
    }

    static String modelStatus(Context context) {
        String modelId = OrbitPrefs.voskModel(context);
        VoskModelStore.Spec spec = VoskModelStore.specFor(modelId);
        File dir = VoskModelStore.modelDir(context.getFilesDir(), modelId);
        if (VoskModelStore.isModelReady(dir)) {
            long mb = Math.round(VoskModelStore.dirBytes(dir) / 1_000_000.0);
            return "Vosk model ready ✓ " + spec.label + " (" + mb
                    + " MB on phone, offline)";
        }
        File part = VoskModelStore.partFile(context.getFilesDir(), modelId);
        if (part.isFile() && part.length() > 0) {
            long pct = Math.min(99, part.length() * 100 / spec.zipBytes);
            return "Vosk model partially downloaded (" + pct
                    + "%) — tap Download to resume " + spec.sizeLabel();
        }
        return "Vosk model NOT downloaded — wake word needs the "
                + spec.sizeLabel() + " offline model (" + spec.label
                + "). Orb tap / Bolo still works without it.";
    }

    synchronized boolean start() {
        if (running) return true;
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            listener.onError("microphone permission missing");
            return false;
        }
        String modelId = OrbitPrefs.voskModel(context);
        File dir = VoskModelStore.modelDir(context.getFilesDir(), modelId);
        if (!VoskModelStore.isModelReady(dir)) {
            listener.onError("Vosk model not downloaded");
            return false;
        }
        running = true;
        thread = new Thread(() -> runLoop(dir, modelId), "orbit-vosk-wake");
        thread.setDaemon(true);
        thread.start();
        return true;
    }

    synchronized void stop() {
        running = false;
        AudioRecord rec = recorder;
        if (rec != null) {
            try { rec.stop(); } catch (Exception ignored) {}
        }
        Thread t = thread;
        thread = null;
        if (t != null && t != Thread.currentThread()) {
            try { t.join(1500); } catch (InterruptedException ignored) {}
        }
    }

    private void runLoop(File modelDir, String modelId) {
        try {
            LibVosk.setLogLevel(LogLevel.WARNINGS);
            model = new Model(modelDir.getAbsolutePath());
            recognizer = new Recognizer(model, SAMPLE_RATE,
                    VoskWakeGrammar.grammarJson(modelId));
            try { recognizer.setWords(true); } catch (Exception ignored) {}
            int minBuffer = AudioRecord.getMinBufferSize(SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT);
            int bufferBytes = Math.max(minBuffer,
                    FRAME_SAMPLES * 2 * 4);
            // v2.3 mic handoff recovery: after session/TTS, Vosk got
            // digital silence (AudioManager MODE_IN_COMMUNICATION /
            // recognizer release race on Nothing OS). Try sources in
            // order; exact digital silence triggers AudioRecord
            // recreation on the next source instead of staying deaf.
            int sourceIndex = 0;
            recorder = openRecorder(AUDIO_SOURCES[sourceIndex], bufferBytes);
            if (recorder == null) {
                fail("microphone could not start (another app may hold it)");
                return;
            }
            TaskTrace.log("vosk wake listening model=" + modelId
                    + " grammar=orbit phrases, offline source="
                    + micSourceName);
            ListeningDiagnostics.setLanguage("vosk:" + modelId);
            short[] frame = new short[FRAME_SAMPLES];
            long silentSince = System.currentTimeMillis();
            long digitalSince = silentSince;
            boolean silenceReported = false;
            int recoveries = 0;
            AudioPreprocessor preprocessor = new AudioPreprocessor();
            String candidateText = "";
            int candidateScore = 0;
            long candidateAtMs = 0;
            int candidateRepeats = 0;
            long lastWakeAtMs = 0;
            while (running) {
                int read = recorder.read(frame, 0, frame.length);
                if (read <= 0) {
                    if (!running) break;
                    fail("microphone read failed (" + read
                            + ") — call or another app may hold the mic");
                    return;
                }
                long now = System.currentTimeMillis();
                lastAudioAtMs = now;
                float level = AudioLevel.rmsDb(frame, read);
                double raw = AudioLevel.rawRms(frame, read);
                boolean digital = AudioLevel.isDigitalSilence(frame, read);
                lastLevelDb = level;
                lastRawRms = raw;
                ListeningDiagnostics.micFrame(level, raw, micSourceName);
                if (!digital) {
                    lastGain = preprocessor.process(frame, read);
                }
                if (!digital) digitalSince = now;
                if (!AudioLevel.isSilent(level)) {
                    lastVoiceAtMs = now;
                    silentSince = now;
                    silenceReported = false;
                    recoveries = 0;
                } else if (digital && now - digitalSince > 6_000
                        && recoveries < AUDIO_SOURCES.length) {
                    // Session recognizer heard speech recently but Vosk
                    // gets exact zeros: mic handoff left AudioRecord
                    // muted. Recreate on next source.
                    boolean sessionHeardRecently =
                            now - ListeningDiagnostics.lastHeardAtMs() < 180_000;
                    recoveries++;
                    sourceIndex = (sourceIndex + 1) % AUDIO_SOURCES.length;
                    TaskTrace.log("vosk digital silence recovery "
                            + recoveries + ": recreating AudioRecord source="
                            + sourceName(AUDIO_SOURCES[sourceIndex])
                            + " sessionHeardRecently=" + sessionHeardRecently
                            + " rawRMS=" + raw);
                    try { recorder.stop(); } catch (Exception ignored) {}
                    try { recorder.release(); } catch (Exception ignored) {}
                    recorder = null;
                    // Let Android/Nothing OS release the mic path.
                    try { Thread.sleep(350); } catch (InterruptedException ignored) {}
                    if (!running) break;
                    recorder = openRecorder(AUDIO_SOURCES[sourceIndex],
                            bufferBytes);
                    if (recorder == null) {
                        fail("microphone recovery failed on source "
                                + sourceName(AUDIO_SOURCES[sourceIndex]));
                        return;
                    }
                    digitalSince = System.currentTimeMillis();
                    silentSince = digitalSince;
                    continue;
                } else if (!silenceReported
                        && now - silentSince > 20_000) {
                    silenceReported = true;
                    TaskTrace.logCoalesced("vosk-silence",
                            "vosk wake: silence for 20s source=" + micSourceName
                                    + " rawRMS=" + Math.round(raw)
                                    + " — bolo to level bar move hona chahiye");
                    ListeningDiagnostics.errorText(
                            "Vosk silence source=" + micSourceName
                                    + " rawRMS=" + Math.round(raw)
                                    + " — mic permission/other app check karo");
                }
                boolean endpoint = recognizer.acceptWaveForm(frame, read);
                String json = endpoint
                        ? recognizer.getResult()
                        : recognizer.getPartialResult();
                String text = VoskWakeGrammar.extractText(json);
                double confidence = VoskWakeGrammar.extractConfidence(json);
                int score = WakeCalibration.score(text, confidence);
                boolean distinct = !text.isEmpty()
                        && !text.equals(lastPartial);
                if (!text.isEmpty()) {
                    lastPartial = text;
                    lastScore = score;
                    lastConfidence = confidence;
                    ListeningDiagnostics.heardPartial(text);
                }
                boolean passes = WakeCalibration.shouldWake(
                        text, score, sensitivity, requirePhrase);
                // Debounce: strong exact partials wake immediately;
                // weaker misrecognitions need endpoint or a repeated
                // partial, so one TV/conversation fragment cannot wake.
                boolean trigger = false;
                if (passes) {
                    if (text.equals(candidateText)) candidateRepeats++;
                    else {
                        candidateText = text;
                        candidateScore = score;
                        candidateRepeats = 1;
                    }
                    candidateAtMs = now;
                    trigger = endpoint || score >= 90 || candidateRepeats >= 2;
                } else if (endpoint && candidateScore > 0
                        && now - candidateAtMs <= 1_200
                        && sensitivity >= 70
                        && WakeCalibration.shouldWake(candidateText,
                                candidateScore, sensitivity, requirePhrase)) {
                    // Final collapsed to [unk] right after a wake
                    // partial: at high sensitivity, trust the partial.
                    text = candidateText;
                    score = candidateScore;
                    trigger = true;
                    candidateScore = 0;
                } else if (endpoint) {
                    candidateText = "";
                    candidateScore = 0;
                    candidateRepeats = 0;
                }
                if (distinct || endpoint && !text.isEmpty()) {
                    ListeningDiagnostics.wakeHeard(
                            text, score, confidence, endpoint, trigger);
                    final String heardText = text;
                    final int heardScore = score;
                    final double heardConf = confidence;
                    final boolean heardEndpoint = endpoint;
                    final boolean heardWake = trigger;
                    main.post(() -> listener.onHeard(heardText, heardScore,
                            heardConf, heardEndpoint, heardWake));
                }
                if (VoskWakeGrammar.isStopText(text) && !calibrationMode) {
                    running = false;
                    main.post(listener::onStopListening);
                    break;
                }
                if (trigger && now - lastWakeAtMs > 1_500) {
                    lastWakeAtMs = now;
                    ListeningDiagnostics.heardFinal(text);
                    TaskTrace.log("vosk wake matched \"" + text
                            + "\" score=" + score
                            + " sensitivity=" + sensitivity
                            + " threshold="
                            + WakeCalibration.thresholdFor(sensitivity)
                            + " conf=" + (confidence < 0 ? "—"
                                    : Math.round(confidence * 100) + "%")
                            + " gain=" + String.format(
                                    java.util.Locale.ROOT, "%.1f", lastGain)
                            + " source=" + micSourceName
                            + (calibrationMode ? " calibration" : ""));
                    candidateText = "";
                    candidateScore = 0;
                    candidateRepeats = 0;
                    if (!calibrationMode) {
                        running = false;
                        main.post(listener::onWake);
                        break;
                    }
                    // Calibration keeps listening for the full 5 s so
                    // the user sees every phrase Vosk heard.
                    try { recognizer.reset(); } catch (Exception ignored) {}
                }
            }
        } catch (Throwable e) {
            // Native load/model errors must never crash the service.
            fail("Vosk wake failed: " + e.getClass().getSimpleName()
                    + " " + String.valueOf(e.getMessage()));
        } finally {
            cleanup();
        }
    }

    private AudioRecord openRecorder(int source, int bufferBytes) {
        try {
            AudioManager audio = (AudioManager)
                    context.getSystemService(Context.AUDIO_SERVICE);
            if (audio != null
                    && audio.getMode() == AudioManager.MODE_IN_COMMUNICATION) {
                // Session left communication mode; wake AudioRecord can
                // be digitally silent until mode returns to normal.
                audio.setMode(AudioManager.MODE_NORMAL);
                TaskTrace.log("vosk: AudioManager mode reset "
                        + "IN_COMMUNICATION -> NORMAL before mic open");
            }
        } catch (Exception ignored) {}
        try {
            AudioRecord rec = new AudioRecord(source, SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, bufferBytes);
            if (rec.getState() != AudioRecord.STATE_INITIALIZED) {
                try { rec.release(); } catch (Exception ignored) {}
                return null;
            }
            rec.startRecording();
            micSourceName = sourceName(source);
            return rec;
        } catch (Exception e) {
            return null;
        }
    }

    private void fail(String message) {
        running = false;
        TaskTrace.log("vosk wake error: " + message);
        ListeningDiagnostics.errorText(message);
        main.post(() -> listener.onError(message));
    }

    private void cleanup() {
        try { if (recorder != null) recorder.release(); }
        catch (Exception ignored) {}
        recorder = null;
        try { if (recognizer != null) recognizer.close(); }
        catch (Exception ignored) {}
        recognizer = null;
        try { if (model != null) model.close(); }
        catch (Exception ignored) {}
        model = null;
    }
}
