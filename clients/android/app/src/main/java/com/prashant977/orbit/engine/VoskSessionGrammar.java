package com.prashant977.orbit.engine;

import java.util.Locale;

/**
 * Vosk session-command grammar + fallback policy (v2.6). Pure Java.
 *
 * Trace evidence: session SpeechRecognizer hi-IN error=7 (no match)
 * consecutive up to 20, restart every 200 ms, beginning-of-speech
 * once then error after ~15 s. That recognizer is not a reliable
 * session ear on this phone. The downloaded Vosk model is: a
 * grammar-constrained recognizer hears the common skill phrases,
 * and buffered audio is re-decoded free-form when the grammar
 * cannot use it ("chrome search google.com" style commands).
 */
public final class VoskSessionGrammar {

    private VoskSessionGrammar() {}

    /** No-match errors before SpeechRecognizer must yield to Vosk. */
    public static final int NO_MATCH_BEFORE_VOSK = 2;
    /** Silence after speech that ends a Vosk session turn. */
    public static final long ENDPOINT_SILENCE_MS = 1_200L;
    /** No speech at all for this long = failed listen, not a loop. */
    public static final long NO_SPEECH_TIMEOUT_MS = 10_000L;
    /** Hard cap for one session turn. */
    public static final long MAX_TURN_MS = 20_000L;

    /**
     * True when the session must switch from SpeechRecognizer to
     * Vosk: model ready and the no-match streak hit the limit.
     * This is the loop-breaker for error=7 consecutive x20.
     */
    public static boolean shouldSwitchToVosk(int noMatchStreak,
            boolean voskModelReady, boolean voskAlreadyTried) {
        return voskModelReady && !voskAlreadyTried
                && noMatchStreak >= NO_MATCH_BEFORE_VOSK;
    }

    /** Vosk session is primary whenever the model is downloaded. */
    public static boolean voskPrimary(boolean voskModelReady) {
        return voskModelReady;
    }

    /** Grammar JSON for the session recognizer. */
    public static String grammarJson(String modelId) {
        if (VoskWakeGrammar.MODEL_HI.equals(modelId)) {
            return "[\"वॉल्यूम कम करो\", \"वॉल्यूम बढ़ाओ\", \"आवाज़ कम करो\","
                    + " \"आवाज़ बंद करो\", \"यूट्यूब खोलो\", \"व्हाट्सएप खोलो\","
                    + " \"क्रोम खोलो\", \"जीमेल खोलो\", \"ईमेल खोलो\","
                    + " \"टॉर्च ऑन करो\", \"टॉर्च बंद करो\", \"फ्लैशलाइट ऑन करो\","
                    + " \"स्क्रीन पढ़ो\", \"नीचे स्क्रॉल करो\", \"ऊपर स्क्रॉल करो\","
                    + " \"वापस जाओ\", \"होम जाओ\", \"स्क्रीनशॉट लो\","
                    + " \"रुको\", \"बंद करो\", \"चालू करो\", \"[unk]\"]";
        }
        // Indian-English model: English skill phrases plus the
        // Hinglish forms the model vocabulary can actually hear.
        // Free-form re-decode of buffered audio covers the rest.
        return "[\"volume down\", \"volume up\", \"volume kam karo\","
                + " \"volume badhao\", \"mute\", \"unmute\", \"awaaz kam karo\","
                + " \"open youtube\", \"youtube kholo\", \"open whatsapp\","
                + " \"whatsapp kholo\", \"open chrome\", \"chrome kholo\","
                + " \"open gmail\", \"gmail kholo\", \"email kholo\","
                + " \"open settings\", \"torch on karo\", \"torch off karo\","
                + " \"flashlight on\", \"flashlight off\", \"screen padho\","
                + " \"read screen\", \"scroll down\", \"scroll up\","
                + " \"go back\", \"go home\", \"take screenshot\","
                + " \"search\", \"chrome search\", \"youtube search\","
                + " \"ruko\", \"band karo\", \"continue karo\", \"[unk]\"]";
    }

    /**
     * Clean a Vosk result into a dispatchable command: strips
     * [unk] tokens and wake prefixes. Returns "" when nothing
     * usable was heard (caller then tries free-form re-decode).
     */
    public static String normalizeHeard(String text) {
        if (text == null) return "";
        String clean = text.toLowerCase(Locale.ROOT)
                .replace("[unk]", " ")
                .replaceAll("\\s+", " ").trim();
        if (clean.isEmpty()) return "";
        String command = PostWakeFlow.normalizeHeard(clean);
        return command == null ? "" : command;
    }

    /** A grammar result worth dispatching without free re-decode. */
    public static boolean isUsableGrammarResult(String text) {
        String command = normalizeHeard(text);
        if (command.isEmpty()) return false;
        IntentParser.Parsed parsed = IntentParser.parse(command);
        return parsed.skillPlan != null && parsed.confident();
    }

    /**
     * Endpoint decision for one Vosk session turn, pure so the
     * exact timing is sandbox-testable. Returns one of
     * "continue", "final", "no-speech", "timeout".
     */
    public static String endpointDecision(long turnElapsedMs,
            long sinceSpeechMs, boolean speechHeard,
            boolean voskEndpoint, String partial) {
        if (voskEndpoint && !normalizeHeard(partial).isEmpty()) {
            return "final";
        }
        if (speechHeard && sinceSpeechMs >= ENDPOINT_SILENCE_MS
                && !normalizeHeard(partial).isEmpty()) {
            return "final";
        }
        if (!speechHeard && turnElapsedMs >= NO_SPEECH_TIMEOUT_MS) {
            return "no-speech";
        }
        if (turnElapsedMs >= MAX_TURN_MS) {
            return normalizeHeard(partial).isEmpty()
                    ? "timeout" : "final";
        }
        return "continue";
    }
}
