package com.prashant977.orbit.engine;

import java.util.Locale;

/**
 * Confident partial dispatch (v2.7).
 *
 * Video evidence: wake worked ("hey or bit" score 84, detections 5),
 * the live partial clearly heard "क्रोम ओपन करो", but no final
 * transcript ever arrived, so nothing was dispatched and the queue
 * sat "running" with no current task. Waiting for a final that may
 * never come is the bug: a live partial that already matches a
 * complete, high-confidence skill (open app, volume, torch,
 * navigation, scroll, media, read screen, settings, timer) is
 * dispatched as soon as it is stable — the same partial repeated
 * briefly, or a short silence after it — without waiting for the
 * SpeechRecognizer/Vosk final.
 *
 * Safety/completeness guards:
 *  - Only complete skill intents at confidence >= 0.88 dispatch.
 *    Fragments ("chrome", "क्रोम ओपन" without करो) match no skill,
 *    so they never dispatch.
 *  - Search/email/WhatsApp/call/point-out never partial-dispatch:
 *    their slot (query/recipient) may still be growing in the
 *    partial. The final transcript handles them as before.
 *  - A trailing series connector ("... aur", "... फिर") means more
 *    command is coming: wait.
 *  - Dedupe: after a partial dispatch, the recognizer final for the
 *    same utterance (same canonical command / same skill+app) is
 *    suppressed inside a short window, so the task runs once.
 *
 * Pure Java with injected time, so the exact decisions are
 * sandbox-testable with fixtures.
 */
public final class PartialDispatch {

    /** Same confident partial seen again after this long = stable. */
    public static final long STABLE_MS = 350L;
    /** Silence after a confident partial that finalises it. */
    public static final long SILENCE_MS = 700L;
    /** Final transcripts this soon after dispatch are duplicates. */
    public static final long DEDUPE_WINDOW_MS = 3_500L;
    public static final double MIN_CONFIDENCE = 0.88;

    public enum Decision { WAIT, DISPATCH, NONE }

    public static final class Result {
        public final Decision decision;
        public final String command;   // normalised command to run
        public final String kind;      // intent kind, "" when none
        public final double confidence;
        public final String reason;

        Result(Decision d, String command, String kind,
               double confidence, String reason) {
            this.decision = d;
            this.command = command == null ? "" : command;
            this.kind = kind == null ? "" : kind;
            this.confidence = confidence;
            this.reason = reason == null ? "" : reason;
        }
    }

    private static final Result NONE =
            new Result(Decision.NONE, "", "", 0, "no confident skill");

    private String candidate = "";       // canonical candidate command
    private String candidateRaw = "";    // command as heard
    private String candidateKind = "";
    private double candidateConfidence;
    private long candidateFirstAtMs;
    private long lastPartialAtMs = -1;
    private boolean dispatched;
    private String dispatchedCanonical = "";
    private String dispatchedKind = "";
    private String dispatchedApp = "";
    private long dispatchedAtMs = -1;

    /** New listen turn: clear the candidate, keep dedupe memory. */
    public synchronized void resetTurn() {
        candidate = "";
        candidateRaw = "";
        candidateKind = "";
        candidateConfidence = 0;
        candidateFirstAtMs = 0;
        lastPartialAtMs = -1;
        dispatched = false;
    }

    /** Feed one live partial transcript. */
    public synchronized Result onPartial(String partial, long nowMs) {
        String command = PostWakeFlow.normalizeHeard(partial);
        if (command == null || command.isEmpty()) return NONE;
        if (dispatched) {
            return new Result(Decision.NONE, "", dispatchedKind, 0,
                    "already dispatched this turn");
        }
        IntentParser.Parsed parsed = IntentParser.parse(command);
        if (!isDispatchable(parsed, command)) {
            // A different/growing partial replaces the candidate:
            // stability must be re-earned for the new text.
            candidate = "";
            candidateRaw = "";
            lastPartialAtMs = nowMs;
            return NONE;
        }
        String canonical = canonical(command);
        lastPartialAtMs = nowMs;
        if (!canonical.equals(candidate)) {
            candidate = canonical;
            candidateRaw = command;
            candidateKind = parsed.kind;
            candidateConfidence = parsed.confidence;
            candidateFirstAtMs = nowMs;
            return new Result(Decision.WAIT, command, parsed.kind,
                    parsed.confidence,
                    "confident partial, stability ka wait");
        }
        if (nowMs - candidateFirstAtMs >= STABLE_MS) {
            return dispatch(nowMs, parsed,
                    "stable confident partial (final ka wait nahi)");
        }
        return new Result(Decision.WAIT, command, parsed.kind,
                parsed.confidence, "confident partial, stability ka wait");
    }

    /**
     * Silence check, called by a timer after each partial: a short
     * pause after a confident partial finalises the command even if
     * the recognizer never sends a final.
     */
    public synchronized Result onSilence(long nowMs) {
        if (dispatched || candidate.isEmpty() || lastPartialAtMs < 0) {
            return NONE;
        }
        if (nowMs - lastPartialAtMs < SILENCE_MS) {
            return new Result(Decision.WAIT, candidateRaw,
                    candidateKind, candidateConfidence,
                    "silence endpoint ka wait");
        }
        IntentParser.Parsed parsed = IntentParser.parse(candidateRaw);
        if (!isDispatchable(parsed, candidateRaw)) return NONE;
        return dispatch(nowMs, parsed,
                "silence ke baad partial final (final transcript nahi aaya)");
    }

    private Result dispatch(long nowMs, IntentParser.Parsed parsed,
                            String reason) {
        dispatched = true;
        dispatchedCanonical = candidate;
        dispatchedKind = parsed.kind;
        dispatchedApp = parsed.app == null ? "" : parsed.app;
        dispatchedAtMs = nowMs;
        return new Result(Decision.DISPATCH, candidateRaw, parsed.kind,
                parsed.confidence, reason);
    }

    /**
     * True when a recognizer final is the same utterance already
     * dispatched from its partial — suppress it so the task runs
     * exactly once. A genuinely repeated command after the window
     * (or a different command) is not suppressed.
     */
    public synchronized boolean isDuplicateFinal(String finalText,
                                                 long nowMs) {
        if (dispatchedAtMs < 0
                || nowMs - dispatchedAtMs > DEDUPE_WINDOW_MS) {
            return false;
        }
        String command = PostWakeFlow.normalizeHeard(finalText);
        if (command == null || command.isEmpty()) return false;
        if (canonical(command).equals(dispatchedCanonical)) return true;
        IntentParser.Parsed parsed = IntentParser.parse(command);
        return parsed.kind.equals(dispatchedKind)
                && !dispatchedKind.isEmpty()
                && (dispatchedApp.isEmpty()
                        || dispatchedApp.equals(parsed.app));
    }

    public synchronized boolean hasCandidate() {
        return !candidate.isEmpty() && !dispatched;
    }

    public synchronized String candidateCommand() { return candidateRaw; }

    /** Complete, safe-to-run-early skill intents only. */
    public static boolean isDispatchable(IntentParser.Parsed parsed,
                                         String command) {
        if (parsed == null || parsed.skillPlan == null
                || parsed.skillPlan.steps.isEmpty()
                || parsed.confidence < MIN_CONFIDENCE) {
            return false;
        }
        switch (parsed.kind) {
            case "open_app":
            case "volume":
            case "torch":
            case "navigation":
            case "scroll":
            case "media":
            case "read_screen":
            case "settings":
            case "timer_alarm":
                break;
            default:
                // search/email/whatsapp_message/call/point_out/unknown:
                // slot may still grow; final transcript decides.
                return false;
        }
        return !endsWithConnector(command);
    }

    /** "... aur" / "... phir" / "... और" — more command is coming. */
    public static boolean endsWithConnector(String command) {
        if (command == null) return false;
        String t = command.trim().toLowerCase(Locale.ROOT)
                .replaceAll("[,.!?]+$", "").trim();
        String[] connectors = {" aur", " phir", " and", " then",
                " और", " फिर", " उसके बाद"};
        for (String c : connectors) if (t.endsWith(c)) return true;
        return false;
    }

    /**
     * Canonical form for stability/dedupe: Devanagari skill commands
     * collapse to their English skill form, so "क्रोम ओपन करो",
     * "क्रोम खोलो" and "open chrome" are the same command.
     */
    public static String canonical(String command) {
        if (command == null) return "";
        String text = command.trim();
        String hindi = HindiNormalizer.english(text);
        if (!hindi.isEmpty()) return hindi.toLowerCase(Locale.ROOT);
        return text.toLowerCase(Locale.ROOT)
                .replaceAll("[.!?,।]+", "")
                .replaceAll("\\s+", " ").trim();
    }
}
