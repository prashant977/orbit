package com.prashant977.orbit.engine;

/**
 * Restart policy for Android SpeechRecognizer.
 *
 * Screenshot evidence (v0.7): while Orbit was speaking, the barge-in
 * recognizer died with ERROR_SERVER_DISCONNECTED (11) and was restarted
 * every ~400 ms (in practice faster, as restart runnables stacked up),
 * flooding the trace and hammering the recognition service. That tight
 * loop can also keep the service disconnected ("too many requests").
 *
 * Policy:
 *  - Normal idle cadence (NO_MATCH / SPEECH_TIMEOUT) restarts fast so
 *    wake-word listening has no long deaf gap — UNLESS cycles are
 *    completing implausibly fast, which means the service is erroring
 *    instantly; then escalate like a real error.
 *  - Server/network/too-many-requests errors back off exponentially
 *    1s -> 2s -> 4s -> 8s -> 16s -> 30s cap.
 *  - Busy/client errors back off 0.8s -> 1.6s -> 3.2s -> ... -> 15s cap.
 *  - After {@link #PAUSE_AFTER_SERVER_ERRORS} consecutive server errors,
 *    barge-in listening pauses for the rest of the utterance and the
 *    user interrupts by tapping the orb instead.
 *
 * Error codes mirror android.speech.SpeechRecognizer constants; kept as
 * plain ints so this class is unit-testable without the Android runtime.
 */
public final class RecognizerBackoff {

    public static final int ERROR_NETWORK_TIMEOUT = 1;
    public static final int ERROR_NETWORK = 2;
    public static final int ERROR_AUDIO = 3;
    public static final int ERROR_SERVER = 4;
    public static final int ERROR_CLIENT = 5;
    public static final int ERROR_SPEECH_TIMEOUT = 6;
    public static final int ERROR_NO_MATCH = 7;
    public static final int ERROR_RECOGNIZER_BUSY = 8;
    public static final int ERROR_INSUFFICIENT_PERMISSIONS = 9;
    public static final int ERROR_TOO_MANY_REQUESTS = 10;
    public static final int ERROR_SERVER_DISCONNECTED = 11;
    public static final int ERROR_LANGUAGE_NOT_SUPPORTED = 12;
    public static final int ERROR_LANGUAGE_UNAVAILABLE = 13;

    /** Consecutive server-disconnect errors before barge-in pauses. */
    public static final int PAUSE_AFTER_SERVER_ERRORS = 4;
    /** Session listening gives up (until orb tap) after this many errors. */
    public static final int PAUSE_SESSION_AFTER_ERRORS = 6;

    private RecognizerBackoff() {}

    public static boolean isServerError(int error) {
        return error == ERROR_SERVER_DISCONNECTED
                || error == ERROR_SERVER
                || error == ERROR_NETWORK
                || error == ERROR_NETWORK_TIMEOUT
                || error == ERROR_TOO_MANY_REQUESTS;
    }

    public static boolean isIdleCadence(int error) {
        return error == ERROR_NO_MATCH || error == ERROR_SPEECH_TIMEOUT;
    }

    /**
     * Delay before restarting the recognizer.
     *
     * @param error            SpeechRecognizer error code
     * @param consecutive      consecutive errors of this kind (1 = first)
     * @param cycleDurationMs  how long the just-finished listen cycle ran;
     *                         near-instant idle errors indicate a wedged
     *                         service, not a quiet room
     */
    public static long delayMs(int error, int consecutive, long cycleDurationMs) {
        int n = Math.max(1, consecutive);
        if (isIdleCadence(error)) {
            // Quiet room: restart almost immediately (wake-word cadence).
            // Instant error cycles (<700 ms) repeatedly = service trouble.
            if (cycleDurationMs >= 700 || n <= 3) return 200;
            return Math.min(10_000L, 500L << Math.min(n - 3, 4)); // 1s..8s
        }
        if (isServerError(error)) {
            long base = error == ERROR_TOO_MANY_REQUESTS ? 5_000L : 1_000L;
            return Math.min(30_000L, base << Math.min(n - 1, 5));
        }
        switch (error) {
            case ERROR_RECOGNIZER_BUSY:
            case ERROR_CLIENT:
            case ERROR_AUDIO:
                return Math.min(15_000L, 800L << Math.min(n - 1, 4));
            case ERROR_INSUFFICIENT_PERMISSIONS:
                return 15_000L;
            case ERROR_LANGUAGE_NOT_SUPPORTED:
            case ERROR_LANGUAGE_UNAVAILABLE:
                return Math.min(5_000L, 300L << Math.min(n - 1, 4));
            default:
                return Math.min(15_000L, 1_000L << Math.min(n - 1, 4));
        }
    }

    /** True when barge-in listening should pause (tap-to-interrupt only). */
    public static boolean shouldPauseBargeIn(int error, int consecutiveServerErrors) {
        return isServerError(error)
                && consecutiveServerErrors >= PAUSE_AFTER_SERVER_ERRORS;
    }
}
