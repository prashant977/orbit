package com.prashant977.orbit;

import com.prashant977.orbit.engine.AiGateway;
import com.prashant977.orbit.engine.AiPlanner;
import com.prashant977.orbit.engine.RecognizerBackoff;
import com.prashant977.orbit.engine.TaskTrace;
import com.prashant977.orbit.engine.PlanCache;
import com.prashant977.orbit.engine.SkillRouter;
import com.prashant977.orbit.engine.Mode;
import com.prashant977.orbit.engine.OrbitEngine;
import com.prashant977.orbit.engine.TaskQueue;
import com.prashant977.orbit.engine.ListeningDiagnostics;
import com.prashant977.orbit.engine.ListeningStateMachine;
import com.prashant977.orbit.engine.WakePhrase;

import java.io.File;
import java.nio.file.Files;
import java.util.List;

/**
 * Plain-main unit tests (no JUnit dependency in this MVP).
 * Run: scripts/run-unit-tests.sh
 *
 * v0.9 focus: single-flight AI gateway (planner preempts Code Studio,
 * duplicate Code Studio asks dropped), recognizer error-11 backoff,
 * coalesced trace, compact planner prompt / 90s default timeout.
 * v0.8 focus: search/volume instructions must reach the LOCAL AI planner
 * (non-instant), compound series split without losing parts, fallback
 * parsing (AI OFF/down only), and AI-plan coverage validation.
 */
public final class EngineParsingTest {
    private static int checks;

    public static void main(String[] args) throws Exception {
        File tmp = Files.createTempDirectory("orbit-test").toFile();
        OrbitEngine engine = new OrbitEngine(tmp);

        // --- Routing: search/volume are NON-instant => go to AiPlanner ---
        assertNonInstant(engine, "volume kam karo");
        assertNonInstant(engine, "awaaz kam karo");
        assertNonInstant(engine, "reduce volume");
        assertNonInstant(engine, "volume 30 percent karo");
        assertNonInstant(engine, "mute");
        assertNonInstant(engine, "YouTube par lo-fi search karo");
        assertNonInstant(engine, "lo-fi search karo");
        assertNonInstant(engine, "search lo-fi on YouTube");
        assertNonInstant(engine, "usme lo-fi search karo");
        assertNonInstant(engine, "open YouTube and search lo-fi");

        // Trivial instant commands may stay instant.
        check(engine.process("open YouTube", Mode.ACTION).instant,
                "open YouTube alone is instant");
        check(engine.process("scroll down", Mode.ACTION).instant,
                "scroll down is instant");

        // --- Fallback parsing (only used when AI OFF/down/invalid) ---
        assertPlan("YouTube par Lata Mangeshkar songs search karo",
                CommandPlanner.Action.YOUTUBE_SEARCH, "Lata Mangeshkar songs");
        assertPlan("search lo-fi on YouTube",
                CommandPlanner.Action.YOUTUBE_SEARCH, "lo-fi");
        assertPlan("usme lo-fi search karo",
                CommandPlanner.Action.SEARCH_IN_APP, "lo-fi");
        assertPlan("volume kam karo", CommandPlanner.Action.VOLUME_DOWN, "20");
        assertPlan("awaaz thoda kam karo", CommandPlanner.Action.VOLUME_DOWN, "10");
        assertPlan("volume badhao", CommandPlanner.Action.VOLUME_UP, "20");
        assertPlan("volume 30 percent karo", CommandPlanner.Action.SET_VOLUME, "30");
        assertPlan("awaaz aadhi kar do", CommandPlanner.Action.SET_VOLUME, "50");
        assertPlan("mute karo", CommandPlanner.Action.MUTE, "");
        assertPlan("unmute karo", CommandPlanner.Action.UNMUTE, "");

        // --- Series splitting keeps every part with parameters ---
        List<String> parts = TaskQueue.splitSeries(
                "YouTube kholo aur lo-fi search karo, volume kam karo");
        check(parts.size() == 3, "series splits into 3, got " + parts);
        check(parts.get(1).contains("lo-fi"), "search query preserved: " + parts);
        check(parts.get(2).contains("volume"), "volume task preserved: " + parts);

        List<String> english = TaskQueue.splitSeries(
                "open YouTube and search lo-fi");
        check(english.size() == 2, "english compound splits, got " + english);

        List<String> query = TaskQueue.splitSeries("search lo-fi and chill");
        check(query.size() == 1, "query with 'and' stays one task, got " + query);

        // --- Coverage validation feeds gaps back to AI ---
        CommandPlanner.Plan onlyOpen = new CommandPlanner.Plan("x", false);
        onlyOpen.steps.add(new CommandPlanner.Step(
                CommandPlanner.Action.OPEN_APP, "youtube", "Open youtube"));
        check(!AiPlanner.coverageFeedback(
                "open YouTube and search lo-fi", onlyOpen).isEmpty(),
                "missing search detected");
        check(!AiPlanner.coverageFeedback("volume kam karo", onlyOpen).isEmpty(),
                "missing volume detected");

        CommandPlanner.Plan good = new CommandPlanner.Plan("x", false);
        good.steps.add(new CommandPlanner.Step(
                CommandPlanner.Action.YOUTUBE_SEARCH, "lo-fi", "search"));
        good.steps.add(new CommandPlanner.Step(
                CommandPlanner.Action.VOLUME_DOWN, "20", "volume"));
        check(AiPlanner.coverageFeedback("lo-fi search karo", good).isEmpty(),
                "search covered");
        check(AiPlanner.coverageFeedback("volume kam karo", good).isEmpty(),
                "volume covered");

        testAiGateway();
        testRecognizerBackoff();
        testTraceCoalescing();
        testFastPlanner();
        testListeningV11();
        check(AiPlanner.DEFAULT_TIMEOUT_MS == 90_000,
                "planner default timeout 90s for 3B cold plan");
        check(AiPlanner.systemPromptChars() < 1600,
                "compact planner prompt, chars=" + AiPlanner.systemPromptChars());

        testDesktopParity();
        System.out.println("EngineParsingTest: all " + checks + " checks passed");
    }

    // --- v0.9 single-flight gateway ---
    private static void testAiGateway() throws Exception {
        AiGateway gateway = new AiGateway();
        AiGateway.Lease code = gateway.acquire(
                AiGateway.Priority.CODE_STUDIO, "Code Studio", "code:abc", 1000);
        check(gateway.isBusy(), "gateway busy while Code Studio runs");

        // Identical Code Studio ask while running: duplicate, rejected.
        boolean duplicateRejected = false;
        try {
            gateway.acquire(AiGateway.Priority.CODE_STUDIO,
                    "Code Studio", "code:abc", 100);
        } catch (AiGateway.DuplicateRequestException e) {
            duplicateRejected = true;
        }
        check(duplicateRejected, "duplicate Code Studio ask rejected");

        // Planner preempts active Code Studio via its cancel action.
        final boolean[] codeCancelled = {false};
        code.setCancelAction(() -> {
            codeCancelled[0] = true;
            code.close(); // HTTP disconnect -> request thread releases slot
        });
        AiGateway.Lease planner = gateway.acquire(
                AiGateway.Priority.PLANNER, "task planner", "", 5000);
        check(codeCancelled[0], "planner preempted Code Studio request");
        check(planner.wasQueued, "planner waited for the single slot");

        // Queued Code Studio superseded by a newer Code Studio ask, and
        // planner priority: queue code, then planner, release planner ->
        // planner (queued second) must win over code (queued first) is
        // covered by grant order; here verify supersede + dedupe in queue.
        final String[] queuedOutcome = {""};
        Thread queuedCode = new Thread(() -> {
            try {
                AiGateway.Lease lease = gateway.acquire(
                        AiGateway.Priority.CODE_STUDIO, "Code Studio",
                        "code:old", 5000);
                lease.close();
                queuedOutcome[0] = "granted";
            } catch (Exception e) {
                queuedOutcome[0] = e.getMessage();
            }
        });
        queuedCode.start();
        Thread.sleep(150);
        Thread newerCode = new Thread(() -> {
            try {
                AiGateway.Lease lease = gateway.acquire(
                        AiGateway.Priority.CODE_STUDIO, "Code Studio",
                        "code:new", 5000);
                lease.close();
            } catch (Exception ignored) {}
        });
        newerCode.start();
        Thread.sleep(150);
        planner.close();
        queuedCode.join(5000);
        newerCode.join(5000);
        check(queuedOutcome[0].contains("superseded"),
                "queued Code Studio superseded by newer ask: " + queuedOutcome[0]);
        check(!gateway.isBusy(), "gateway idle after all leases closed");

        // Queue wait timeout is terminal, never a hang.
        AiGateway.Lease held = gateway.acquire(
                AiGateway.Priority.PLANNER, "task planner", "", 1000);
        boolean timedOut = false;
        try {
            gateway.acquire(AiGateway.Priority.CODE_STUDIO,
                    "Code Studio", "code:xyz", 200);
        } catch (AiGateway.CancelledException e) {
            timedOut = e.getMessage().contains("timed out");
        }
        check(timedOut, "queued AI request times out terminally");
        held.close();
    }

    // --- v0.9 recognizer backoff (error 11 tight-loop fix) ---
    private static void testRecognizerBackoff() {
        int disc = RecognizerBackoff.ERROR_SERVER_DISCONNECTED;
        check(RecognizerBackoff.delayMs(disc, 1, 100) == 1000,
                "error11 first backoff 1s");
        check(RecognizerBackoff.delayMs(disc, 2, 100) == 2000,
                "error11 second backoff 2s");
        check(RecognizerBackoff.delayMs(disc, 3, 100) == 4000,
                "error11 third backoff 4s");
        check(RecognizerBackoff.delayMs(disc, 10, 100) == 30_000,
                "error11 backoff capped 30s");
        check(!RecognizerBackoff.shouldPauseBargeIn(disc, 3),
                "barge-in still retrying at 3 server errors");
        check(RecognizerBackoff.shouldPauseBargeIn(disc, 4),
                "barge-in pauses at 4 server errors (tap fallback)");
        check(RecognizerBackoff.delayMs(
                        RecognizerBackoff.ERROR_NO_MATCH, 1, 5000) == 200,
                "quiet-room idle cadence restarts fast");
        check(RecognizerBackoff.delayMs(
                        RecognizerBackoff.ERROR_NO_MATCH, 8, 100) >= 1000,
                "instant idle-error cycles escalate backoff");
        check(RecognizerBackoff.delayMs(
                        RecognizerBackoff.ERROR_TOO_MANY_REQUESTS, 1, 100) == 5000,
                "too-many-requests backs off harder");
        check(RecognizerBackoff.delayMs(
                        RecognizerBackoff.ERROR_RECOGNIZER_BUSY, 3, 100) == 3200,
                "busy recognizer exponential backoff");
    }

    // --- v0.9 trace coalescing ---
    private static void testTraceCoalescing() {
        TaskTrace.clear();
        for (int i = 0; i < 25; i++) {
            TaskTrace.logCoalesced("recognizer-error-11",
                    "recognizer error=11 barge=true session=true");
        }
        check(TaskTrace.lineCount() == 1,
                "25 identical errors coalesce to 1 line, got "
                        + TaskTrace.lineCount());
        check(TaskTrace.text().contains("repeated x25"),
                "coalesced line shows repeat count: " + TaskTrace.text());
        TaskTrace.log("AI gateway: task planner queued");
        TaskTrace.log("AI gateway: task planner queued");
        check(TaskTrace.lineCount() == 2,
                "identical log lines coalesce too");
        TaskTrace.clear();
    }

    // --- v1.0 fast planner: tiny prompt, plan cache, screen gating ---
    private static void testFastPlanner() throws Exception {
        check(AiPlanner.systemPromptChars() < 1100,
                "tiny planner prompt <1100 chars, got " + AiPlanner.systemPromptChars());
        check(AiPlanner.PLANNER_MODEL.equals("qwen2.5-0.5b-instruct"),
                "Orbit Brain default Qwen 0.5B");
        check(!AiPlanner.needsScreen("volume kam karo"), "volume needs no screen");
        check(!AiPlanner.needsScreen("YouTube par lo-fi search karo"),
                "youtube search needs no screen summary");
        check(AiPlanner.needsScreen("screen padho"), "read screen needs screen");
        PlanCache.clear();
        CommandPlanner.Plan plan = new CommandPlanner.Plan("volume kam karo", false);
        plan.steps.add(new CommandPlanner.Step(
                CommandPlanner.Action.VOLUME_DOWN, "20", "AI plan: reduce volume"));
        check(PlanCache.cacheable("volume kam karo", plan), "volume plan cacheable");
        CommandPlanner.Plan risky = new CommandPlanner.Plan("message bhejo", true);
        risky.steps.add(new CommandPlanner.Step(
                CommandPlanner.Action.TAP_TEXT, "Send", "tap send"));
        check(!PlanCache.cacheable("message bhejo", risky), "risky plan not cached");
        check(PlanCache.key("Volume kam karo!", "", Mode.ACTION)
                .equals(PlanCache.key("volume kam karo", "", Mode.ACTION)),
                "cache key normalized");
        check(PlanCache.stats().contains("hit rate"), "cache stats present");
        // Hybrid skills first
        check(SkillRouter.match("volume kam karo").steps.get(0).action
                == CommandPlanner.Action.VOLUME_DOWN, "skill volume");
        check(SkillRouter.match("YouTube par lo-fi search karo").steps.get(0).action
                == CommandPlanner.Action.YOUTUBE_SEARCH, "skill youtube search");
        check(SkillRouter.match("torch on karo").steps.get(0).action
                == CommandPlanner.Action.TORCH_ON, "skill torch");
        check(SkillRouter.match("5 minute ka timer lagao").steps.get(0).action
                == CommandPlanner.Action.SET_TIMER, "skill timer");
        check(SkillRouter.match("brightness 30 percent karo").steps.get(0).action
                == CommandPlanner.Action.SET_BRIGHTNESS, "skill brightness");
        check(SkillRouter.match("next song") .steps.get(0).action
                == CommandPlanner.Action.MEDIA_NEXT, "skill media next");
        check(SkillRouter.match("mujhe samjhao quantum kya hai") == null,
                "complex question escalates to tiny AI");
        check(SkillRouter.match("Rahul ko call karo").risky,
                "call skill requires confirmation");
    }

    // --- v1.1 listening reliability + heard dispatch ---
    private static void testListeningV11() {
        // Wake matching: exact, mishearings, Hindi, trailing command.
        check("".equals(WakePhrase.wakeCommand("Hey Orbit")), "bare hey orbit");
        check("".equals(WakePhrase.wakeCommand("hello orbit")), "bare hello orbit");
        check("volume kam karo".equals(
                WakePhrase.wakeCommand("Hey Orbit volume kam karo")),
                "wake trailing command");
        check("".equals(WakePhrase.wakeCommand("hey or bit")), "mishearing or bit");
        check("".equals(WakePhrase.wakeCommand("hello orbat")), "mishearing orbat");
        check("".equals(WakePhrase.wakeCommand("orbit ji")), "orbit ji");
        check("".equals(WakePhrase.wakeCommand("हे ऑर्बिट")), "hindi wake");
        check("".equals(WakePhrase.wakeCommand("ऑर्बिट सुनो")), "hindi wake suno");
        check(WakePhrase.wakeCommand("orbit mechanics samjhao") == null
                || !"mechanics samjhao".equals(
                        WakePhrase.wakeCommand("samjhao orbit mechanics")),
                "mid-sentence orbit not wake");
        check(WakePhrase.wakeCommand("volume kam karo") == null, "no wake in command");
        // v2.3 bare wake dispatch: greet+listen, never AI/bridge.
        for (String bare : new String[]{"Orbit", "Hey Orbit",
                "Hello Orbit", "Hi Orbit", "ऑर्बिट", "हे ऑर्बिट",
                "ऑर्बिट सुनो"}) {
            check(WakePhrase.isBareWake(bare), "bare wake: " + bare);
        }
        check(!WakePhrase.isBareWake("Hey Orbit volume kam karo"),
                "wake+command not bare");
        check(!WakePhrase.isBareWake("volume kam karo"), "command not bare");
        check(!WakePhrase.isBareWake("orbit mechanics samjhao"),
                "mid-sentence not bare");
        check(WakePhrase.isStopListening("stop listening"), "stop listening");
        check(WakePhrase.isStopListening("sunna band karo"), "sunna band");

        // Single-owner state machine transitions.
        ListeningStateMachine sm = new ListeningStateMachine();
        check(sm.claim(ListeningStateMachine.Owner.WAKE), "none->wake");
        check(sm.claim(ListeningStateMachine.Owner.SESSION), "wake->session");
        check(sm.claim(ListeningStateMachine.Owner.BARGE_IN), "session->barge");
        check(sm.claim(ListeningStateMachine.Owner.SESSION), "barge->session");
        check(sm.claim(ListeningStateMachine.Owner.WAKE), "session->wake");
        check(!ListeningStateMachine.isLegal(
                ListeningStateMachine.Owner.WAKE,
                ListeningStateMachine.Owner.BARGE_IN), "wake->barge illegal");
        check(sm.release(ListeningStateMachine.Owner.WAKE), "release wake");
        check(sm.owner() == ListeningStateMachine.Owner.NONE, "owner none");

        // Language fallback: unavailable + repeated no-match flips.
        check("en-IN".equals(ListeningStateMachine.nextLanguage(
                "hi-IN", RecognizerBackoff.ERROR_LANGUAGE_UNAVAILABLE, 0,
                true, true)), "hi unavailable -> en");
        check("hi-IN".equals(ListeningStateMachine.nextLanguage(
                "en-IN", RecognizerBackoff.ERROR_LANGUAGE_NOT_SUPPORTED, 0,
                true, true)), "en unsupported -> hi");
        check("en-IN".equals(ListeningStateMachine.nextLanguage(
                "hi-IN", RecognizerBackoff.ERROR_NO_MATCH, 2, true, true)),
                "no-match x2 flips language");
        check(ListeningStateMachine.errorMeaning(7).contains("normal"),
                "no-match is normal idle");
        check(ListeningStateMachine.errorMeaning(9).contains("permission"),
                "error 9 meaning");

        // Diagnostics summary + checklist content.
        ListeningDiagnostics.heardPartial("hey or");
        ListeningDiagnostics.heardFinal("hey orbit");
        ListeningDiagnostics.error(7);
        String summary = ListeningDiagnostics.summary(
                true, true, "com.google.android.tts", true, false, false, false);
        check(summary.contains("Mic permission: granted"), "diag permission");
        check(summary.contains("Last heard"), "diag last heard");
        check(ListeningDiagnostics.nothingHeardChecklist(false, true, false)
                .contains("MISSING"), "checklist missing permission");

        // Dispatch queue: paused queue resumes, stale current clears.
        TaskQueue q = new TaskQueue();
        q.enqueueSeries("volume kam karo");
        q.pause();
        check(q.next() == null, "paused queue does not dispatch");
        q.resume();
        TaskQueue.Item item = q.next();
        check(item != null && "volume kam karo".equals(item.text),
                "resumed queue dispatches heard command");
        q.finishCurrent(true, "done");
        check(q.current() == null && q.isEmpty(), "terminal clears current");
        q.enqueueSeries("open YouTube");
        q.cancelAll();
        check(q.isEmpty() && !q.isPaused(), "cancel all clears + unpauses");
    }

    private static void assertNonInstant(OrbitEngine engine, String command) {
        OrbitEngine.Result result = engine.process(command, Mode.ACTION);
        check(!result.instant,
                "'" + command + "' must reach AiPlanner (non-instant)");
        check(result.plan != null && !result.plan.steps.isEmpty(),
                "'" + command + "' has fallback plan steps");
    }

    private static void assertPlan(String command, CommandPlanner.Action action,
                                   String argument) {
        CommandPlanner.Plan plan = CommandPlanner.plan(command);
        check(!plan.steps.isEmpty(), command + " produced steps");
        CommandPlanner.Step step = plan.steps.get(plan.steps.size() - 1);
        check(step.action == action,
                command + " -> " + action + " got " + step.action);
        check(step.argument.equals(argument),
                command + " argument '" + argument + "' got '" + step.argument + "'");
    }

    /** Stop words and ask-first actions, as Windows Orbit has them. */
    private static void testDesktopParity() {
        for (String s : new String[]{"please stop", "stop it", "stop stop", "orbit stop", "bas",
                "bas karo", "chup", "बस करो", "stop talking", "cancel it", "Stop.", "स्टॉप",
                "ruk jao abhi", "shut up", "never mind"}) {
            check(com.prashant977.orbit.engine.SafetyGate.isStop(s), "stop: " + s);
        }
        for (String s : new String[]{"stop the music", "bus stop kahan hai", "band ka gaana chalao",
                "wait for me", "chup chup ke song chalao", "open settings"}) {
            check(!com.prashant977.orbit.engine.SafetyGate.isStop(s), "not stop: " + s);
        }
        for (String s : new String[]{"submit the form", "post on instagram", "share my location",
                "order a pizza", "book the cab", "uninstall whatsapp", "reply to mom", "forward this",
                "accept the request", "post karo", "paytm se 500 bhejo", "delete all photos",
                "open whatsapp and send hi to mom"}) {
            check(com.prashant977.orbit.engine.SafetyGate.isRisky(s), "asks first: " + s);
        }
        for (String s : new String[]{"call of duty kholo", "remove ads setting kholo", "open call log",
                "open youtube", "volume kam karo", "scroll down"}) {
            check(!com.prashant977.orbit.engine.SafetyGate.isRisky(s), "does not ask: " + s);
        }
        check(com.prashant977.orbit.engine.MemoryStore.ownWords("मेरी बहन का नाम सीमा है",
                "याद रखो मेरी बहन का नाम सीमा है"), "Hindi words are the user's own");
    }

    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError("FAILED: " + message);
    }
}
