package com.prashant977.orbit.engine;

/**
 * Single-owner microphone state machine (v1.1).
 *
 * Root cause class behind "it is not listening to me": two recognizers
 * (WakeWordService + MainActivity session/barge-in) could exist with no
 * explicit ownership, so Android's one-recognizer-at-a-time reality made
 * one of them silently deaf (RECOGNIZER_BUSY / CLIENT / no-match loops).
 *
 * Exactly one owner may hold the microphone at a time:
 *   NONE -> WAKE -> SESSION -> BARGE_IN -> SESSION -> WAKE ...
 *   NONE/WAKE/SESSION -> MIC_TEST -> WAKE/NONE
 *   any -> PAUSED -> WAKE/NONE
 *
 * Pure Java (no Android imports) so transitions, language fallback and
 * error meanings are unit-testable. The static instance is the shared
 * registry both the service and the activity consult before starting
 * any recognizer.
 */
public final class ListeningStateMachine {

    public enum Owner { NONE, WAKE, SESSION, BARGE_IN, MIC_TEST, PAUSED }

    private static final ListeningStateMachine SHARED =
            new ListeningStateMachine();

    public static ListeningStateMachine shared() { return SHARED; }

    private Owner owner = Owner.NONE;
    private long ownerSinceMs;

    public synchronized Owner owner() { return owner; }
    public synchronized long ownerSinceMs() { return ownerSinceMs; }

    /**
     * Claim the microphone for {@code next}. Same-owner claims are a
     * no-op success (restart of the same loop). Legal handoffs always
     * succeed; illegal jumps (e.g. WAKE -> BARGE_IN without a session)
     * are rejected so the caller can route through SESSION first.
     */
    public synchronized boolean claim(Owner next) {
        if (next == null) return false;
        if (owner == next) return true;
        if (!isLegal(owner, next)) return false;
        owner = next;
        ownerSinceMs = System.currentTimeMillis();
        ListeningDiagnostics.setOwner(next.name());
        return true;
    }

    /** Force-set owner for recovery paths (service destroyed, pause). */
    public synchronized void force(Owner next) {
        owner = next == null ? Owner.NONE : next;
        ownerSinceMs = System.currentTimeMillis();
        ListeningDiagnostics.setOwner(owner.name());
    }

    /** Release only if {@code expected} still owns the mic. */
    public synchronized boolean release(Owner expected) {
        if (owner != expected) return false;
        owner = Owner.NONE;
        ownerSinceMs = System.currentTimeMillis();
        ListeningDiagnostics.setOwner(Owner.NONE.name());
        return true;
    }

    public static boolean isLegal(Owner from, Owner to) {
        if (from == to) return true;
        if (to == Owner.NONE || to == Owner.PAUSED) return true;
        switch (from) {
            case NONE:
                return to == Owner.WAKE || to == Owner.SESSION
                        || to == Owner.MIC_TEST;
            case WAKE:
                // Wake detection hands straight to a session (or test).
                return to == Owner.SESSION || to == Owner.MIC_TEST;
            case SESSION:
                return to == Owner.BARGE_IN || to == Owner.WAKE
                        || to == Owner.MIC_TEST;
            case BARGE_IN:
                return to == Owner.SESSION || to == Owner.WAKE;
            case MIC_TEST:
                return to == Owner.WAKE || to == Owner.SESSION;
            case PAUSED:
                return to == Owner.WAKE || to == Owner.SESSION
                        || to == Owner.MIC_TEST;
            default:
                return false;
        }
    }

    // ---------------------------------------------------- language fallback

    /**
     * Next recognition language. Wake phrases are English ("Hey Orbit")
     * but commands are Hinglish, so alternate en-IN / hi-IN. A language
     * the service reports unavailable/not-supported is dropped for the
     * other one immediately; repeated no-match also flips language so a
     * missing Hindi offline pack can never make Orbit permanently deaf.
     */
    public static String nextLanguage(String current, int lastError,
                                      int consecutiveNoMatch,
                                      boolean enAvailable,
                                      boolean hiAvailable) {
        boolean curHi = current != null && current.startsWith("hi");
        if (lastError == RecognizerBackoff.ERROR_LANGUAGE_NOT_SUPPORTED
                || lastError == RecognizerBackoff.ERROR_LANGUAGE_UNAVAILABLE) {
            return curHi ? "en-IN" : "hi-IN";
        }
        if (!enAvailable && hiAvailable) return "hi-IN";
        if (!hiAvailable && enAvailable) return "en-IN";
        if (consecutiveNoMatch >= 2) return curHi ? "en-IN" : "hi-IN";
        return curHi ? "en-IN" : "hi-IN"; // plain alternation
    }

    /** Human meaning + what to do, for diagnostics (never a bare code). */
    public static String errorMeaning(int error) {
        switch (error) {
            case RecognizerBackoff.ERROR_NO_MATCH:
                return "no match (7) — normal quiet-room cycle, "
                        + "still listening; speak closer / check mic test";
            case RecognizerBackoff.ERROR_SPEECH_TIMEOUT:
                return "speech timeout (6) — normal idle cycle, "
                        + "still listening";
            case RecognizerBackoff.ERROR_INSUFFICIENT_PERMISSIONS:
                return "microphone permission missing (9) — allow "
                        + "Microphone for Orbit in Settings > Apps";
            case RecognizerBackoff.ERROR_LANGUAGE_NOT_SUPPORTED:
                return "language not supported (12) — switching "
                        + "en-IN/hi-IN automatically";
            case RecognizerBackoff.ERROR_LANGUAGE_UNAVAILABLE:
                return "language pack unavailable (13) — download the "
                        + "Hindi/English offline speech pack in Google "
                        + "voice typing settings; Orbit switches language";
            case RecognizerBackoff.ERROR_RECOGNIZER_BUSY:
                return "recognizer busy (8) — another recognizer held "
                        + "the mic; ownership handoff will retry";
            case RecognizerBackoff.ERROR_CLIENT:
                return "client error (5) — recognizer recreated";
            case RecognizerBackoff.ERROR_AUDIO:
                return "audio error (3) — mic may be used by another "
                        + "app/call; close it and retry";
            case RecognizerBackoff.ERROR_SERVER_DISCONNECTED:
                return "speech service disconnected (11) — backing off, "
                        + "tap orb to interrupt meanwhile";
            case RecognizerBackoff.ERROR_SERVER:
                return "speech server error (4) — retrying with backoff";
            case RecognizerBackoff.ERROR_NETWORK:
            case RecognizerBackoff.ERROR_NETWORK_TIMEOUT:
                return "network error (" + error + ") — speech service "
                        + "may need internet or an offline language pack";
            case RecognizerBackoff.ERROR_TOO_MANY_REQUESTS:
                return "too many requests (10) — resting the speech "
                        + "service briefly";
            default:
                return "recognizer error (" + error + ")";
        }
    }
}
