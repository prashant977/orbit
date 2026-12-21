package com.prashant977.orbit.engine;

/**
 * Shared listening diagnostics (v1.1): one place both WakeWordService
 * and MainActivity write what the microphone is actually doing, so the
 * Listening diagnostics panel can answer "why is it not listening?"
 * without guessing: owner, language, last partial/heard text, last
 * error with human meaning, detections/restarts, mic level.
 */
public final class ListeningDiagnostics {

    private ListeningDiagnostics() {}

    private static volatile String owner = "NONE";
    private static volatile String language = "";
    private static volatile String lastPartial = "";
    private static volatile String lastHeard = "";
    private static volatile String lastError = "";
    private static volatile int lastErrorCode;
    private static volatile int detections;
    private static volatile int restarts;
    private static volatile float lastRmsDb = -99f;
    private static volatile double lastRawRms;
    private static volatile String micSource = "";
    private static volatile long lastHeardAtMs;
    private static volatile long updatedAtMs;
    private static volatile int lastWakeScore;
    private static volatile double lastWakeConfidence = -1;
    // v2.7 plain stage status, shown at the TOP of diagnostics so
    // the answer is readable without raw trace spam: did wake work,
    // what command was heard, what skill was dispatched, and if it
    // failed, exactly why.
    private static volatile String plainHeardCommand = "";
    private static volatile String plainDispatched = "";
    private static volatile String plainFailedReason = "";
    private static final WakeCalibration.History wakeHistory =
            new WakeCalibration.History();

    public static void setOwner(String value) {
        owner = value == null ? "NONE" : value;
        updatedAtMs = System.currentTimeMillis();
    }
    public static String owner() { return owner; }

    public static void setLanguage(String value) {
        language = value == null ? "" : value;
        updatedAtMs = System.currentTimeMillis();
    }
    public static String language() { return language; }

    public static void heardPartial(String text) {
        if (text != null && !text.trim().isEmpty()) {
            lastPartial = text.trim();
            updatedAtMs = System.currentTimeMillis();
        }
    }
    public static String lastPartial() { return lastPartial; }

    public static void heardFinal(String text) {
        if (text != null && !text.trim().isEmpty()) {
            lastHeard = text.trim();
            lastPartial = lastHeard;
            lastHeardAtMs = System.currentTimeMillis();
            updatedAtMs = lastHeardAtMs;
        }
    }
    public static String lastHeard() { return lastHeard; }
    public static long lastHeardAtMs() { return lastHeardAtMs; }

    public static void error(int code) {
        lastErrorCode = code;
        lastError = ListeningStateMachine.errorMeaning(code);
        updatedAtMs = System.currentTimeMillis();
    }
    public static void errorText(String text) {
        lastErrorCode = 0;
        lastError = text == null ? "" : text;
        updatedAtMs = System.currentTimeMillis();
    }
    public static String lastError() { return lastError; }
    public static int lastErrorCode() { return lastErrorCode; }

    public static void setDetections(int value) { detections = value; }
    public static int detections() { return detections; }
    public static void setRestarts(int value) { restarts = value; }
    public static int restarts() { return restarts; }

    public static void rms(float db) { lastRmsDb = db; }
    public static float lastRmsDb() { return lastRmsDb; }
    public static void micFrame(float db, double rawRms, String source) {
        lastRmsDb = db; lastRawRms = rawRms;
        micSource = source == null ? "" : source;
        updatedAtMs = System.currentTimeMillis();
    }
    public static double lastRawRms() { return lastRawRms; }
    public static String micSource() { return micSource; }

    public static long updatedAtMs() { return updatedAtMs; }

    public static void wakeHeard(String text, int score,
                                 double confidence, boolean endpoint,
                                 boolean woke) {
        lastWakeScore = score;
        lastWakeConfidence = confidence;
        wakeHistory.add(text, score, confidence, endpoint, woke);
        updatedAtMs = System.currentTimeMillis();
    }
    public static int lastWakeScore() { return lastWakeScore; }
    public static double lastWakeConfidence() { return lastWakeConfidence; }
    public static void plainHeard(String command) {
        plainHeardCommand = command == null ? "" : command.trim();
        plainFailedReason = "";
        updatedAtMs = System.currentTimeMillis();
    }
    public static void plainDispatched(String what) {
        plainDispatched = what == null ? "" : what.trim();
        updatedAtMs = System.currentTimeMillis();
    }
    public static void plainFailed(String reason) {
        plainFailedReason = reason == null ? "" : reason.trim();
        updatedAtMs = System.currentTimeMillis();
    }
    public static void plainDone() {
        plainFailedReason = "";
        updatedAtMs = System.currentTimeMillis();
    }

    /**
     * The four plain lines at the top of diagnostics (v2.7):
     * Wake OK / Heard command / Dispatched skill / Failed reason.
     */
    public static String plainSummary() {
        StringBuilder sb = new StringBuilder();
        sb.append("Wake: ").append(detections > 0
                ? "OK ✓ (detections " + detections
                        + ", last score " + lastWakeScore + ")"
                : "abhi detect nahi hua").append('\n');
        String heard = !plainHeardCommand.isEmpty()
                ? plainHeardCommand : lastHeard;
        sb.append("Heard command: ")
                .append(heard.isEmpty() ? "—" : "\"" + heard + "\"")
                .append('\n');
        sb.append("Dispatched: ")
                .append(plainDispatched.isEmpty()
                        ? "— (abhi koi task dispatch nahi hua)"
                        : plainDispatched)
                .append('\n');
        sb.append("Failed: ")
                .append(plainFailedReason.isEmpty()
                        ? "—" : plainFailedReason);
        return sb.toString();
    }

    public static String wakeHistoryText() { return wakeHistory.format(); }
    public static void clearWakeHistory() { wakeHistory.clear(); }

    /** Multi-line panel text; caller supplies permission/service facts. */
    public static String summary(boolean micPermission,
                                 boolean recognizerAvailable,
                                 String recognitionService,
                                 boolean alwaysListeningOn,
                                 boolean alwaysPaused,
                                 boolean batteryExempt,
                                 boolean sessionMuted) {
        StringBuilder sb = new StringBuilder();
        // v2.7: plain stage lines first, raw detail below.
        sb.append(plainSummary()).append('\n');
        sb.append("Mic permission: ")
                .append(micPermission ? "granted ✓" : "MISSING ✗ — allow "
                        + "Microphone for Orbit").append('\n');
        sb.append("Speech recognizer: ")
                .append(recognizerAvailable ? "available ✓" : "UNAVAILABLE ✗");
        if (recognitionService != null && !recognitionService.isEmpty()) {
            sb.append(" (").append(recognitionService).append(')');
        }
        sb.append('\n');
        sb.append("Always Listening: ")
                .append(alwaysPaused ? "PAUSED (mic off)"
                        : alwaysListeningOn ? "ON" : "OFF").append('\n');
        sb.append("Mic owner: ").append(owner)
                .append(" · language: ")
                .append(language.isEmpty() ? "—" : language)
                .append(" · level: ")
                .append(lastRmsDb <= -90 ? "—"
                        : String.format(java.util.Locale.ROOT,
                                "%.0f dB rawRMS=%.1f source=%s", lastRmsDb,
                                lastRawRms, micSource.isEmpty() ? "?" : micSource))
                .append('\n');
        sb.append("Detections: ").append(detections)
                .append(" · recognizer restarts: ").append(restarts)
                .append('\n');
        sb.append("Last partial: ")
                .append(lastPartial.isEmpty() ? "—" : "\"" + lastPartial + "\"")
                .append('\n');
        sb.append("Last heard: ")
                .append(lastHeard.isEmpty() ? "—" : "\"" + lastHeard + "\"")
                .append('\n');
        sb.append("Wake score: ").append(lastWakeScore)
                .append(lastWakeConfidence >= 0
                        ? " · confidence "
                                + Math.round(lastWakeConfidence * 100) + "%"
                        : " · confidence —")
                .append('\n');
        sb.append(wakeHistory.format()).append('\n');
        sb.append("Last error: ")
                .append(lastError.isEmpty() ? "none" : lastError)
                .append('\n');
        sb.append("Session muted: ").append(sessionMuted ? "YES" : "no")
                .append(" · Battery unrestricted: ")
                .append(batteryExempt ? "yes ✓" : "no (may kill listening)");
        return sb.toString();
    }

    /** Checklist shown when the mic test hears nothing. */
    public static String nothingHeardChecklist(boolean micPermission,
                                               boolean recognizerAvailable,
                                               boolean batteryExempt) {
        StringBuilder sb = new StringBuilder(
                "Mic test me kuch suna nahi. Checklist:\n");
        sb.append(micPermission
                ? "1. Mic permission granted ✓\n"
                : "1. Mic permission MISSING — Settings > Apps > Orbit > "
                        + "Permissions > Microphone > Allow\n");
        sb.append(recognizerAvailable
                ? "2. Speech recognizer available ✓\n"
                : "2. No speech recognizer — enable Google voice typing / "
                        + "speech services on the phone\n");
        sb.append("3. Language pack: Google voice typing settings me "
                + "English (India) + Hindi offline pack download karo\n");
        sb.append("4. Dusri app/call mic use kar rahi ho to band karo; "
                + "phone ke paas normal awaaz me bolo\n");
        sb.append(batteryExempt
                ? "5. Battery unrestricted ✓\n"
                : "5. Battery: Orbit ko Unrestricted karo (button neeche hai)\n");
        sb.append("6. Mute ON ho to Unmute karo, phir mic test dobara chalao");
        return sb.toString();
    }
}
