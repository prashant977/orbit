package com.prashant977.orbit;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Handler;
import android.os.Looper;
import com.prashant977.orbit.engine.AudioLevel;
import com.prashant977.orbit.engine.AudioPreprocessor;
import com.prashant977.orbit.engine.ListeningDiagnostics;
import com.prashant977.orbit.engine.TaskTrace;
import com.prashant977.orbit.engine.VoskModelStore;
import com.prashant977.orbit.engine.VoskSessionGrammar;
import com.prashant977.orbit.engine.VoskWakeGrammar;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import org.vosk.LibVosk;
import org.vosk.LogLevel;
import org.vosk.Model;
import org.vosk.Recognizer;

/**
 * Vosk session command recognition (v2.6).
 *
 * The session SpeechRecognizer hi-IN loop is proven unreliable on
 * the user's Nothing Phone 1: error=7 no-match consecutive x20,
 * restart every 200 ms, beginning-of-speech once then error after
 * ~15 s. This engine hears the command turn with the downloaded
 * Vosk model instead: a grammar-constrained recognizer for common
 * skill phrases, live partial captions, silence endpointing, and a
 * free-form re-decode of the buffered audio when the grammar
 * cannot use what was said ("chrome search google.com").
 *
 * Single mic owner: MainActivity starts this only after the wake
 * engine yielded, and stops it before wake resumes. One turn only:
 * final, no-speech, or timeout — never a restart loop.
 */
final class VoskSessionEngine {

    interface Listener {
        void onPartial(String text);
        void onFinal(String command, boolean grammar);
        void onFailure(String reason);
    }

    private static final int SAMPLE_RATE = 16000;
    private static final int FRAME_SAMPLES = SAMPLE_RATE / 10; // 100 ms
    private static final int MAX_BUFFER_SAMPLES =
            SAMPLE_RATE * 22; // ~22 s PCM16, ~700 KB

    private final Context context;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean running;
    private Thread thread;
    private AudioRecord recorder;

    VoskSessionEngine(Context context, Listener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
    }

    boolean isRunning() { return running; }

    synchronized boolean start() {
        if (running) return true;
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            listener.onFailure("microphone permission missing");
            return false;
        }
        String modelId = OrbitPrefs.voskModel(context);
        File dir = VoskModelStore.modelDir(context.getFilesDir(), modelId);
        if (!VoskModelStore.isModelReady(dir)) {
            listener.onFailure("Vosk model not downloaded");
            return false;
        }
        running = true;
        thread = new Thread(() -> runLoop(dir, modelId),
                "orbit-vosk-session");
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
            try { t.join(1200); } catch (InterruptedException ignored) {}
        }
    }

    private void runLoop(File modelDir, String modelId) {
        Model model = null;
        Recognizer grammar = null;
        try {
            LibVosk.setLogLevel(LogLevel.WARNINGS);
            model = new Model(modelDir.getAbsolutePath());
            grammar = new Recognizer(model, SAMPLE_RATE,
                    VoskSessionGrammar.grammarJson(modelId));
            try { grammar.setWords(true); } catch (Exception ignored) {}
            recorder = openRecorder();
            if (recorder == null) {
                fail("microphone could not start (another app may hold it)");
                return;
            }
            TaskTrace.logCoalesced("vosk-session-start",
                    "vosk session listening model=" + modelId
                            + " grammar=skills + free re-decode, offline");
            ListeningDiagnostics.setLanguage("vosk-session:" + modelId);
            short[] frame = new short[FRAME_SAMPLES];
            List<short[]> buffered = new ArrayList<>();
            int bufferedSamples = 0;
            AudioPreprocessor preprocessor = new AudioPreprocessor();
            long turnStart = System.currentTimeMillis();
            long lastSpeechAt = 0;
            boolean speechHeard = false;
            String partial = "";
            String lastPostedPartial = "";
            while (running) {
                int read = recorder.read(frame, 0, frame.length);
                if (read <= 0) {
                    if (!running) break;
                    fail("microphone read failed (" + read + ")");
                    return;
                }
                long now = System.currentTimeMillis();
                float level = AudioLevel.rmsDb(frame, read);
                double raw = AudioLevel.rawRms(frame, read);
                boolean digital = AudioLevel.isDigitalSilence(frame, read);
                ListeningDiagnostics.micFrame(level, raw, "VOSK_SESSION");
                if (!digital) preprocessor.process(frame, read);
                if (bufferedSamples < MAX_BUFFER_SAMPLES) {
                    short[] copy = new short[read];
                    System.arraycopy(frame, 0, copy, 0, read);
                    buffered.add(copy);
                    bufferedSamples += read;
                }
                if (!AudioLevel.isSilent(level)) {
                    speechHeard = true;
                    lastSpeechAt = now;
                }
                boolean endpoint = grammar.acceptWaveForm(frame, read);
                String json = endpoint ? grammar.getResult()
                        : grammar.getPartialResult();
                String text = VoskWakeGrammar.extractText(json);
                if (!text.isEmpty()
                        && !"[unk]".equals(text.trim())) {
                    partial = text;
                    ListeningDiagnostics.heardPartial(text);
                    if (!text.equals(lastPostedPartial)) {
                        lastPostedPartial = text;
                        final String heard = text;
                        main.post(() -> listener.onPartial(heard));
                    }
                }
                long sinceSpeech = speechHeard ? now - lastSpeechAt : 0;
                String decision = VoskSessionGrammar.endpointDecision(
                        now - turnStart, sinceSpeech, speechHeard,
                        endpoint, partial);
                if ("continue".equals(decision)) continue;
                running = false;
                if ("no-speech".equals(decision)) {
                    fail("kuch suna nahi (Vosk session, "
                            + (VoskSessionGrammar.NO_SPEECH_TIMEOUT_MS / 1000)
                            + "s silence)");
                    return;
                }
                if ("timeout".equals(decision)) {
                    fail("command samajh nahi aaya (Vosk session timeout)");
                    return;
                }
                // Final: grammar result first, free re-decode second.
                String command = VoskSessionGrammar.normalizeHeard(partial);
                if (VoskSessionGrammar.isUsableGrammarResult(partial)) {
                    TaskTrace.log("vosk session heard (grammar): \""
                            + command + "\"");
                    ListeningDiagnostics.heardFinal(command);
                    final String heard = command;
                    main.post(() -> listener.onFinal(heard, true));
                    return;
                }
                String free = freeDecode(model, buffered);
                String freeCommand =
                        VoskSessionGrammar.normalizeHeard(free);
                if (!freeCommand.isEmpty()) {
                    TaskTrace.log("vosk session heard (free): \""
                            + freeCommand + "\"");
                    ListeningDiagnostics.heardFinal(freeCommand);
                    final String heard = freeCommand;
                    main.post(() -> listener.onFinal(heard, false));
                    return;
                }
                if (!command.isEmpty()) {
                    // Heard words, no confident skill: dispatch so
                    // bridge/clarifying reply handles it, never drop.
                    TaskTrace.log("vosk session heard (words): \""
                            + command + "\"");
                    ListeningDiagnostics.heardFinal(command);
                    final String heard = command;
                    main.post(() -> listener.onFinal(heard, true));
                    return;
                }
                fail("speech suna par command samajh nahi aaya "
                        + "(Vosk session)");
                return;
            }
        } catch (Throwable e) {
            fail("Vosk session failed: " + e.getClass().getSimpleName()
                    + " " + String.valueOf(e.getMessage()));
        } finally {
            running = false;
            try { if (recorder != null) recorder.release(); }
            catch (Exception ignored) {}
            recorder = null;
            try { if (grammar != null) grammar.close(); }
            catch (Exception ignored) {}
            try { if (model != null) model.close(); }
            catch (Exception ignored) {}
        }
    }

    /** Free-form re-decode of the buffered turn audio. */
    private String freeDecode(Model model, List<short[]> buffered) {
        Recognizer free = null;
        try {
            free = new Recognizer(model, SAMPLE_RATE);
            try { free.setWords(true); } catch (Exception ignored) {}
            for (short[] chunk : buffered) {
                free.acceptWaveForm(chunk, chunk.length);
            }
            return VoskWakeGrammar.extractText(free.getFinalResult());
        } catch (Throwable e) {
            TaskTrace.logCoalesced("vosk-session-free-fail",
                    "vosk session free re-decode failed: " + e);
            return "";
        } finally {
            try { if (free != null) free.close(); }
            catch (Exception ignored) {}
        }
    }

    private AudioRecord openRecorder() {
        try {
            AudioManager audio = (AudioManager)
                    context.getSystemService(Context.AUDIO_SERVICE);
            if (audio != null
                    && audio.getMode()
                            == AudioManager.MODE_IN_COMMUNICATION) {
                audio.setMode(AudioManager.MODE_NORMAL);
            }
        } catch (Exception ignored) {}
        int minBuffer = AudioRecord.getMinBufferSize(SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT);
        int bufferBytes = Math.max(minBuffer, FRAME_SAMPLES * 2 * 4);
        int[] sources = {
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                MediaRecorder.AudioSource.MIC,
                MediaRecorder.AudioSource.DEFAULT};
        for (int source : sources) {
            try {
                AudioRecord rec = new AudioRecord(source, SAMPLE_RATE,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT, bufferBytes);
                if (rec.getState() != AudioRecord.STATE_INITIALIZED) {
                    try { rec.release(); } catch (Exception ignored) {}
                    continue;
                }
                rec.startRecording();
                return rec;
            } catch (Exception ignored) {}
        }
        return null;
    }

    private void fail(String reason) {
        running = false;
        TaskTrace.logCoalesced("vosk-session-fail",
                "vosk session failed: " + reason);
        ListeningDiagnostics.errorText(reason);
        main.post(() -> listener.onFailure(reason));
    }
}
