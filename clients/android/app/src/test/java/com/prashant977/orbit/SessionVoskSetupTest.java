package com.prashant977.orbit;

import com.prashant977.orbit.engine.Mode;
import com.prashant977.orbit.engine.SetupGate;
import com.prashant977.orbit.engine.TaskTrace;
import com.prashant977.orbit.engine.VoskSessionGrammar;
import com.prashant977.orbit.engine.VoskWakeGrammar;

/**
 * v2.6 sandbox tests: setup gate states from the video evidence
 * (Accessibility OFF, Always Listening OFF, Dry-run ON), Vosk
 * session grammar/dispatch decisions, the error=7 loop-breaker,
 * and trace coalescing. Pure Java; real mic/Vosk decoding remains
 * on-device-unverified.
 */
public final class SessionVoskSetupTest {
    private static int checks;

    public static void main(String[] args) {
        setupGateVideoEvidence();
        setupGateReady();
        voskSwitchPolicy();
        voskGrammarDispatch();
        endpointDecisions();
        traceCoalescing();
        System.out.println("SessionVoskSetupTest: all " + checks
                + " checks passed");
    }

    private static void setupGateVideoEvidence() {
        // Exact video state: all three blockers at once.
        SetupGate gate = new SetupGate(false, false, Mode.DRY_RUN);
        check(!gate.canExecute(), "video state cannot execute");
        check(!gate.canWake(), "video state cannot wake");
        check(!gate.allReady(), "video state not ready");
        check(gate.banner().contains("Accessibility OFF"),
                "banner names Accessibility OFF");
        check(gate.banner().contains("DRY-RUN ON")
                && gate.banner().contains("NAHI hoga"),
                "banner says task will not execute in Dry-run");
        check(gate.banner().contains("Always Listening OFF"),
                "banner names Always Listening OFF");
        check(gate.accessibilityChip().contains("OFF")
                && gate.alwaysListeningChip().contains("OFF")
                && gate.modeChip().contains("DRY-RUN"),
                "chips show all three OFF states");
        check(gate.sessionWarning().contains("nahi hoga"),
                "session start warns task will not execute");

        SetupGate dryOnly = new SetupGate(true, true, Mode.DRY_RUN);
        check(!dryOnly.canExecute() && dryOnly.canWake(),
                "dry-run alone blocks execution, not wake");
        SetupGate guide = new SetupGate(true, true, Mode.GUIDE);
        check(!guide.canExecute()
                && guide.modeChip().contains("GUIDE"),
                "guide blocks execution");
        SetupGate noAccess = new SetupGate(false, true, Mode.ACTION);
        check(!noAccess.canExecute()
                && noAccess.sessionWarning().contains("Accessibility"),
                "accessibility off blocks even in ACTION");
    }

    private static void setupGateReady() {
        SetupGate gate = new SetupGate(true, true, Mode.ACTION);
        check(gate.canExecute() && gate.canWake() && gate.allReady(),
                "all on + ACTION is ready");
        check(gate.banner().startsWith("✓ Ready"),
                "ready banner");
        check(gate.sessionWarning().isEmpty(),
                "no warning when ready");
        check(gate.modeChip().contains("ACTION"),
                "mode chip ACTION");
    }

    private static void voskSwitchPolicy() {
        // Trace: error=7 consecutive up to 20, restart 200ms.
        check(!VoskSessionGrammar.shouldSwitchToVosk(0, true, false),
                "no switch before failures");
        check(!VoskSessionGrammar.shouldSwitchToVosk(1, true, false),
                "one no-match still SpeechRecognizer retry");
        check(VoskSessionGrammar.shouldSwitchToVosk(2, true, false),
                "two no-match switches to Vosk (loop-breaker)");
        check(VoskSessionGrammar.shouldSwitchToVosk(20, true, false),
                "x20 streak would have switched at 2");
        check(!VoskSessionGrammar.shouldSwitchToVosk(5, false, false),
                "no model, no switch");
        check(!VoskSessionGrammar.shouldSwitchToVosk(5, true, true),
                "Vosk already tried, no ping-pong loop");
        check(VoskSessionGrammar.voskPrimary(true)
                && !VoskSessionGrammar.voskPrimary(false),
                "Vosk primary only when model ready");
    }

    private static void voskGrammarDispatch() {
        String en = VoskSessionGrammar.grammarJson(
                VoskWakeGrammar.MODEL_EN_IN);
        check(en.contains("\"volume kam karo\"")
                && en.contains("\"youtube kholo\"")
                && en.contains("\"[unk]\""),
                "en-in grammar has skill phrases + unk");
        String hi = VoskSessionGrammar.grammarJson(
                VoskWakeGrammar.MODEL_HI);
        check(hi.contains("वॉल्यूम कम करो") && hi.contains("[unk]"),
                "hindi grammar has skill phrases + unk");
        check(VoskSessionGrammar.isUsableGrammarResult("volume kam karo"),
                "grammar volume command dispatchable");
        check(VoskSessionGrammar.isUsableGrammarResult("youtube kholo"),
                "grammar open youtube dispatchable");
        check(!VoskSessionGrammar.isUsableGrammarResult("[unk]"),
                "unk alone not dispatchable, free re-decode instead");
        check(!VoskSessionGrammar.isUsableGrammarResult(""),
                "empty not dispatchable");
        check("chrome search google.com".equals(
                VoskSessionGrammar.normalizeHeard(
                        "[unk] chrome search google.com")),
                "free partial command normalised, unk stripped");
        check("volume kam karo".equals(
                VoskSessionGrammar.normalizeHeard(
                        "hey orbit volume kam karo")),
                "wake prefix stripped from session command");
    }

    private static void endpointDecisions() {
        check("continue".equals(VoskSessionGrammar.endpointDecision(
                1000, 0, false, false, "")),
                "early silence continues");
        check("final".equals(VoskSessionGrammar.endpointDecision(
                3000, 1300, true, false, "volume kam karo")),
                "speech + 1.2s silence endpoints");
        check("final".equals(VoskSessionGrammar.endpointDecision(
                2000, 100, true, true, "youtube kholo")),
                "vosk endpoint finalises");
        check("no-speech".equals(VoskSessionGrammar.endpointDecision(
                10_000, 0, false, false, "")),
                "10s no speech is terminal, not a loop");
        check("timeout".equals(VoskSessionGrammar.endpointDecision(
                20_000, 0, true, false, "[unk]")),
                "20s cap with no usable text times out");
        check("final".equals(VoskSessionGrammar.endpointDecision(
                20_000, 0, true, false, "chrome search google.com")),
                "20s cap keeps usable partial");
    }

    private static void traceCoalescing() {
        TaskTrace.clear();
        for (int i = 0; i < 20; i++) {
            TaskTrace.logCoalesced("recognizer-error-7",
                    "recognizer error=7 barge=false session=true"
                            + " consecutive=" + (i + 1)
                            + " restartIn=200ms");
        }
        check(TaskTrace.lineCount() == 1,
                "20 error=7 lines coalesce to one");
        check(TaskTrace.text().contains("repeated x20"),
                "coalesced line shows repeat count");
        TaskTrace.logCoalesced("session-start-listening",
                "session recognizer startListening lang=hi-IN");
        TaskTrace.logCoalesced("session-start-listening",
                "session recognizer startListening lang=hi-IN");
        check(TaskTrace.lineCount() == 2,
                "restart spam coalesced separately");
        TaskTrace.clear();
    }

    private static void check(boolean ok, String name) {
        checks++;
        if (!ok) throw new AssertionError("FAILED: " + name);
    }
}
