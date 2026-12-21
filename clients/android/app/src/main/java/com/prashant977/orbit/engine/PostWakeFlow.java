package com.prashant977.orbit.engine;

import java.util.List;
import java.util.Locale;

/**
 * Post-wake turn state machine (v2.5).
 *
 * "Sunne ke baad ye kaam nahi karta": wake was heard, typed commands
 * worked, but the voice turn after wake could die silently. Audit
 * found the concrete holes this class now owns, in pure Java so the
 * exact decisions are sandbox-testable:
 *
 *  1. A barge-in recognizer ran during the short "Haan, bolo."
 *     greeting, consumed the start of the user's command, and was
 *     then cancelled by the TTS-done callback — the command was lost
 *     and the fresh session recognizer heard only silence (error=7).
 *     Fix: no barge-in listening for short utterances; a usable
 *     barge partial is dispatched, never discarded.
 *  2. TTS callbacks carried one shared utterance id, so a flushed
 *     utterance's onDone/onError cleared sessionSpeaking for the
 *     utterance actually speaking and started/cancelled recognizers
 *     mid-command. Fix: per-utterance generation; stale callbacks
 *     are ignored; greeting completion fires listen exactly once,
 *     by callback OR timeout, whichever first.
 *  3. Session recognizer errors restarted forever (or paused
 *     silently after N server errors) with no terminal state.
 *     Fix: one automatic retry (spoken+caption prompt for
 *     no-speech), then a clean, visible return to wake listening.
 *     Speech that began but produced no final (error=7 with a real
 *     partial) is dispatched from the partial instead of dropped.
 *  4. Confident instant skills were gated on Fast Mode; with it off
 *     (or the Claude bridge newly signed-in) "volume kam karo" went
 *     to bridge/AI planning and waited. Fix: a confident skill
 *     always routes first, bridge/AI only for the rest. Devanagari
 *     transcripts ("वॉल्यूम कम करो") normalise to the same skill the
 *     typed Roman text hits (see SkillRouter/HindiNormalizer).
 *  5. Greeting echo ("haan bolo volume kam karo") and wake-prefixed
 *     commands are stripped; a bare wake greets+listens and is
 *     never queued as an unknown task.
 *
 * Every stage produces one visible line:
 * Heard -> Route -> Execute -> Verify -> Done/Failed(reason).
 */
public final class PostWakeFlow {

    public enum Stage {
        WAKE, GREETING, LISTENING, HEARD, ROUTE, EXECUTE, VERIFY,
        DONE, FAILED, RETURN_WAKE
    }

    public enum FailureAction {
        /** Dispatch the partial transcript as the command. */
        DISPATCH_PARTIAL,
        /** Speak+caption "dobara bolo", then listen once more. */
        RETRY_WITH_PROMPT,
        /** Caption+trace only, settle, listen once more. */
        RETRY_QUIET,
        /** Terminal: visible reason, back to wake listening. */
        RETURN_TO_WAKE
    }

    public static final class Failure {
        public final FailureAction action;
        public final String reason;
        public final String partialCommand;
        Failure(FailureAction a, String r, String p) {
            action = a; reason = r; partialCommand = p == null ? "" : p;
        }
    }

    /** One automatic retry after the first listen failure. */
    public static final int MAX_LISTEN_ATTEMPTS = 2;
    /** Utterances at/under this length get no barge-in recognizer. */
    public static final int BARGE_MIN_CHARS = 32;
    /** Session recognizer with no callback this long is wedged. */
    public static final long RECOGNIZER_WATCHDOG_MS = 12_000L;
    /** Settle after cancelling a recognizer before starting the next. */
    public static final long RECOGNIZER_SETTLE_MS = 450L;

    private int wakeGeneration;
    private int greetingGeneration = -1;
    private boolean greetingListenFired;
    private int listenAttempts;
    private Stage stage = Stage.RETURN_WAKE;
    private String lastHeard = "";

    public synchronized int beginWake() {
        wakeGeneration++;
        greetingListenFired = false;
        listenAttempts = 0;
        stage = Stage.WAKE;
        return wakeGeneration;
    }

    public synchronized int wakeGeneration() { return wakeGeneration; }
    public synchronized Stage stage() { return stage; }
    public synchronized int listenAttempts() { return listenAttempts; }
    public synchronized String lastHeard() { return lastHeard; }

    /** Register a spoken utterance; returns its generation id. */
    public synchronized int beginGreeting() {
        greetingGeneration = ++wakeGeneration;
        greetingListenFired = false;
        stage = Stage.GREETING;
        return greetingGeneration;
    }

    /**
     * Greeting finished (TTS callback) or timed out. Returns true
     * exactly once per greeting — the caller must start listening —
     * and false for stale/flushed callbacks and duplicates.
     */
    public synchronized boolean greetingFinished(int generation) {
        if (generation != greetingGeneration || greetingListenFired) {
            return false;
        }
        greetingListenFired = true;
        stage = Stage.LISTENING;
        return true;
    }

    /** Interrupt/end: any in-flight TTS callback becomes stale. */
    public synchronized void invalidateUtterance() {
        greetingGeneration = ++wakeGeneration;
        greetingListenFired = true;
    }

    /** Any TTS callback: true only if it is the current utterance. */
    public synchronized boolean isCurrentUtterance(int generation) {
        return generation == greetingGeneration;
    }

    public synchronized void listenStarted() {
        listenAttempts++;
        stage = Stage.LISTENING;
    }

    /** A real command was heard: fresh retry budget for next turn. */
    public synchronized void commandHeard(String command) {
        lastHeard = command == null ? "" : command;
        listenAttempts = 0;
        stage = Stage.HEARD;
    }

    public synchronized void setStage(Stage next) {
        if (next != null) stage = next;
    }

    /**
     * Decide what a session-recognizer failure means. Never a silent
     * hang and never an endless restart loop: partial rescue, one
     * retry, then terminal return-to-wake with a visible reason.
     */
    public synchronized Failure onRecognizerFailure(int error,
            String partial, boolean speechBegan) {
        String partialCommand = usablePartial(partial);
        if (!partialCommand.isEmpty() && speechBegan
                && RecognizerBackoff.isIdleCadence(error)) {
            // Heard speech, no final transcript: run what was heard.
            stage = Stage.HEARD;
            return new Failure(FailureAction.DISPATCH_PARTIAL,
                    "speech suna par final nahi aaya (error=" + error
                            + ") — partial se command chala raha hun",
                    partialCommand);
        }
        String meaning = ListeningStateMachine.errorMeaning(error);
        if (listenAttempts < MAX_LISTEN_ATTEMPTS) {
            boolean noSpeech = RecognizerBackoff.isIdleCadence(error);
            return new Failure(noSpeech
                            ? FailureAction.RETRY_WITH_PROMPT
                            : FailureAction.RETRY_QUIET,
                    meaning, "");
        }
        stage = Stage.FAILED;
        return new Failure(FailureAction.RETURN_TO_WAKE,
                "do baar sunne ki koshish ke baad bhi command nahi mila ("
                        + meaning + ")", "");
    }

    /** Empty final transcript: same one-retry-then-return contract. */
    public synchronized Failure onEmptyResult() {
        if (listenAttempts < MAX_LISTEN_ATTEMPTS) {
            return new Failure(FailureAction.RETRY_WITH_PROMPT,
                    "khaali transcript aaya", "");
        }
        stage = Stage.FAILED;
        return new Failure(FailureAction.RETURN_TO_WAKE,
                "do baar khaali transcript — command nahi mila", "");
    }

    // ------------------------------------------------------------ heard text

    /**
     * Normalise a heard transcript into the command to dispatch:
     * strips a leading greeting echo and wake phrase. Returns ""
     * for a bare wake (greet+listen, never an unknown task) and
     * null for empty/greeting-echo-only input.
     */
    public static String normalizeHeard(String heard) {
        if (heard == null) return null;
        String text = heard.trim().replaceAll("\\s+", " ");
        if (text.isEmpty()) return null;
        text = stripGreetingEcho(text);
        if (text.isEmpty()) return null;
        String rest = WakePhrase.wakeCommand(text);
        if (rest != null) return rest; // "" = bare wake
        return text;
    }

    public static boolean isBareWake(String heard) {
        String n = normalizeHeard(heard);
        return n != null && n.isEmpty();
    }

    private static String stripGreetingEcho(String text) {
        String low = text.toLowerCase(Locale.ROOT);
        String[] echoes = {"haan bolo", "haan, bolo", "han bolo",
                "हाँ बोलो", "हां बोलो", "haan sun raha hun",
                "हाँ सुन रहा हूँ"};
        for (String echo : echoes) {
            if (low.equals(echo)) return "";
            if (low.startsWith(echo + " ") || low.startsWith(echo + ", ")) {
                return text.substring(echo.length())
                        .replaceAll("^[,.!\\- ]+", "").trim();
            }
        }
        return text;
    }

    /**
     * A partial worth dispatching when no final arrives: at least
     * two words, not bare wake/echo, and either a confident skill or
     * a plain command. Single fragments ("volume") are not guessed.
     */
    public static String usablePartial(String partial) {
        String command = normalizeHeard(partial);
        if (command == null || command.isEmpty()) return "";
        if (command.split("\\s+").length < 2) return "";
        return command;
    }

    /**
     * Pick the best recognizer alternative, not blindly matches[0]:
     * the first that normalises to a confident instant skill wins;
     * otherwise the first non-empty, non-bare-wake alternative;
     * otherwise matches[0] (bare wake still greets).
     */
    public static String bestAlternative(List<String> matches) {
        if (matches == null || matches.isEmpty()) return "";
        String firstCommand = null;
        for (String match : matches) {
            if (match == null || match.trim().isEmpty()) continue;
            String command = normalizeHeard(match);
            if (command == null || command.isEmpty()) continue;
            if (firstCommand == null) firstCommand = match;
            IntentParser.Parsed parsed = IntentParser.parse(command);
            if (parsed.skillPlan != null && parsed.confident()) {
                return match;
            }
        }
        if (firstCommand != null) return firstCommand;
        String first = matches.get(0);
        return first == null ? "" : first;
    }

    // ------------------------------------------------------------ routing

    /**
     * Route decision with the v2.5 guarantee: a confident instant
     * skill ALWAYS runs first — Fast Mode off, Claude bridge
     * signed-in, or local AI on must never make "volume kam karo"
     * wait on planning. Bridge/AI only see non-skill commands.
     */
    public static DispatchRouter.Route routeFor(String command,
            boolean fastMode, boolean aiOrBridgeReady,
            boolean engineInstant, boolean hasPlan) {
        IntentParser.Parsed parsed = IntentParser.parse(
                command == null ? "" : command);
        boolean skill = parsed.skillPlan != null
                && !parsed.skillPlan.steps.isEmpty()
                && parsed.confident();
        if (skill && hasPlan) return DispatchRouter.Route.SKILL;
        return DispatchRouter.decide(fastMode, aiOrBridgeReady,
                engineInstant, hasPlan, skill, false);
    }

    /** Barge-in listening only while a longer reply is speaking. */
    public static boolean shouldBargeListen(String spoken) {
        return spoken != null && spoken.trim().length() > BARGE_MIN_CHARS;
    }

    /** Hard TTS deadline; short greetings resolve in ~3.5 s max. */
    public static long ttsTimeoutMs(String spoken) {
        int len = spoken == null ? 0 : spoken.trim().length();
        return Math.min(35_000L, 2_500L + len * 80L);
    }

    /** One visible stage line for caption + trace + log. */
    public static String stageLine(Stage stage, String detail) {
        String label;
        switch (stage) {
            case WAKE: label = "Wake"; break;
            case GREETING: label = "Greeting"; break;
            case LISTENING: label = "Listening"; break;
            case HEARD: label = "Heard"; break;
            case ROUTE: label = "Route"; break;
            case EXECUTE: label = "Execute"; break;
            case VERIFY: label = "Verify"; break;
            case DONE: label = "Done"; break;
            case FAILED: label = "Failed"; break;
            default: label = "Return to wake"; break;
        }
        return "Post-wake " + label
                + (detail == null || detail.trim().isEmpty()
                        ? "" : ": " + detail.trim());
    }
}
