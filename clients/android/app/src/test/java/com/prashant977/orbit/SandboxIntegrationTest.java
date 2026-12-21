package com.prashant977.orbit;

import com.prashant977.orbit.engine.AiPlanner;
import com.prashant977.orbit.engine.DispatchRouter;
import com.prashant977.orbit.engine.ExecutorPolicy;
import com.prashant977.orbit.engine.IntentParser;
import com.prashant977.orbit.engine.ListeningStateMachine;
import com.prashant977.orbit.engine.Mode;
import com.prashant977.orbit.engine.OrbitEngine;
import com.prashant977.orbit.engine.PerformanceBudget;
import com.prashant977.orbit.engine.PlanCache;
import com.prashant977.orbit.engine.SafetyGate;
import com.prashant977.orbit.engine.SkillRouter;
import com.prashant977.orbit.engine.TaskQueue;
import com.prashant977.orbit.engine.UiTreeMatcher;
import com.prashant977.orbit.engine.Verifier;
import com.prashant977.orbit.engine.WakePhrase;

import java.io.File;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Sandbox end-to-end simulation (v2.0). No /dev/kvm in the VM, so no
 * Android emulator; ARM Nothing Phone 1 mic/SpeechRecognizer/YouTube/
 * Accessibility/OEM behaviour cannot be faithfully emulated here.
 *
 * What IS exercised with real production code: heard transcript ->
 * IntentParser -> DispatchRouter -> skill/AI-cache/tiny-Brain (mock
 * llama-server HTTP) -> mock execution primitive -> Verifier ->
 * terminal result; wake variants; queue/barge-in state; accessibility
 * tree fixtures; safety confirmation decisions.
 */
public final class SandboxIntegrationTest {
    private static int checks;
    private static final List<String> log = new ArrayList<>();

    public static void main(String[] args) throws Exception {
        File tmp = Files.createTempDirectory("orbit-sandbox").toFile();
        OrbitEngine engine = new OrbitEngine(tmp);

        testSkillDispatch(engine, "volume kam karo",
                CommandPlanner.Action.VOLUME_DOWN);
        testSkillDispatch(engine, "YouTube par lo-fi search karo",
                CommandPlanner.Action.YOUTUBE_SEARCH);
        testSkillDispatch(engine, "open YouTube",
                CommandPlanner.Action.OPEN_APP);
        testSkillDispatch(engine, "torch on karo",
                CommandPlanner.Action.TORCH_ON);
        testSkillDispatch(engine, "email kholo",
                CommandPlanner.Action.OPEN_EMAIL);
        testSkillDispatch(engine, "WhatsApp kholo",
                CommandPlanner.Action.OPEN_APP);
        testSkillDispatch(engine, "screen padho",
                CommandPlanner.Action.READ_SCREEN);
        testSkillDispatch(engine, "wifi settings kholo",
                CommandPlanner.Action.OPEN_SETTINGS);
        testSkillDispatch(engine, "screen par Search dikhao",
                CommandPlanner.Action.POINT_OUT);

        // Memory dispatch (direct answer, terminal reply).
        OrbitEngine.Result mem = engine.process(
                "remember that I like short answers", Mode.ACTION);
        check(mem.plan == null && !mem.reply.isEmpty(),
                "memory command direct reply");
        OrbitEngine.Result recall = engine.process(
                "what do you remember", Mode.ACTION);
        check(recall.reply.toLowerCase().contains("short"),
                "memory recall: " + recall.reply);
        log.add("memory dispatch -> direct answer terminal ✓");

        // Safety: email/WhatsApp/call require confirmation, never silent.
        check(SafetyGate.check("Rahul ko email bhejo ki hi", Mode.ACTION)
                .decision == SafetyGate.Decision.CONFIRM, "email confirm gate");
        CommandPlanner.Plan wa = SkillRouter.match(
                "Rahul ko WhatsApp par message bhejo ki kal milte hain");
        check(wa != null && wa.risky
                && wa.steps.get(0).action
                        == CommandPlanner.Action.WHATSAPP_MESSAGE,
                "whatsapp skill risky+parsed: "
                        + (wa == null ? "null" : wa.describe()));
        check(wa.steps.get(0).argument.startsWith("Rahul|"),
                "whatsapp slots who|text: " + wa.steps.get(0).argument);
        CommandPlanner.Plan em = SkillRouter.match(
                "send email to a@b.com subject Hello body Kal meeting hai");
        check(em != null && em.risky
                && em.steps.get(0).action
                        == CommandPlanner.Action.COMPOSE_EMAIL
                && em.steps.get(0).argument.contains("a@b.com"),
                "email compose slots: "
                        + (em == null ? "null" : em.steps.get(0).argument));
        check(SafetyGate.check("Rahul ko call karo", Mode.ACTION)
                .decision == SafetyGate.Decision.CONFIRM, "call confirm gate");
        check(SafetyGate.check("volume kam karo", Mode.DRY_RUN)
                .decision == SafetyGate.Decision.ALLOW, "dry-run allow plan");
        log.add("safety confirmation gates ✓");

        // Wake variants + barge-in/session state transitions.
        for (String wake : new String[]{"Orbit", "Hey Orbit", "Hello Orbit",
                "Hi Orbit", "Orbit suno", "Orbit ji", "hey or bit",
                "hello orbat", "हे ऑर्बिट"}) {
            check(WakePhrase.isWake(wake), "wake variant: " + wake);
        }
        ListeningStateMachine sm = new ListeningStateMachine();
        check(sm.claim(ListeningStateMachine.Owner.WAKE), "wake owner");
        check(sm.claim(ListeningStateMachine.Owner.SESSION), "session owner");
        check(sm.claim(ListeningStateMachine.Owner.BARGE_IN), "barge owner");
        check(sm.claim(ListeningStateMachine.Owner.SESSION), "follow-up owner");
        log.add("wake variants + barge-in transitions ✓");

        // Queue: series, pause/resume, stuck recovery, cancel.
        TaskQueue q = new TaskQueue();
        List<TaskQueue.Item> items = q.enqueueSeries(
                "YouTube kholo, lo-fi search karo, phir volume kam karo");
        check(items.size() >= 2, "series split " + items.size());
        q.pause();
        check(q.next() == null, "paused blocks dispatch");
        q.resume();
        TaskQueue.Item first = q.next();
        check(first != null, "resume dispatches");
        q.finishCurrent(true, "done");
        check(q.current() == null, "terminal clears stuck current");
        q.cancelAll();
        check(q.isEmpty() && !q.isPaused(), "cancel-all recovery");
        log.add("queue series/pause/stuck-recovery ✓");

        testAccessibilityFixtures();
        testMockBrain();
        testSkillFailReplan();

        // Performance budget formatting.
        String timing = PerformanceBudget.timingLine(
                "Skill (instant)", 1, 0, 120, 130);
        check(timing.contains("within skill budget"), "budget verdict");
        log.add("performance budget line ✓");

        for (String line : log) System.out.println("  " + line);
        System.out.println("SandboxIntegrationTest: all " + checks
                + " checks passed");
    }

    /** Heard -> intent -> route -> mock execute -> verify -> terminal. */
    private static void testSkillDispatch(OrbitEngine engine, String heard,
                                          CommandPlanner.Action expected) {
        IntentParser.Parsed parsed = IntentParser.parse(heard);
        check(parsed.parseMs < PerformanceBudget.SKILL_PARSE_MS,
                heard + " parse budget " + parsed.parseMs + "ms");
        check(parsed.skillPlan != null && parsed.confident(),
                heard + " confident skill: " + parsed.describe());
        check(parsed.skillPlan.steps.get(0).action == expected,
                heard + " action " + parsed.skillPlan.steps.get(0).action);
        DispatchRouter.Route route = DispatchRouter.decide(
                true, true, false, true, true, false);
        check(route == DispatchRouter.Route.SKILL, heard + " route skill");
        String result = mockExecute(parsed.skillPlan.steps.get(0));
        Verifier.Verdict verdict = Verifier.classify(result);
        check(verdict.ok, heard + " verified: " + result);
        check(ExecutorPolicy.mechanism(expected) != null,
                heard + " mechanism classified");
        log.add("heard \"" + heard + "\" -> " + parsed.describe()
                + " -> Skill -> " + result + " -> terminal DONE");
    }

    private static String mockExecute(CommandPlanner.Step step) {
        switch (step.action) {
            case VOLUME_DOWN: return "Volume 60% se 40% kar diya (verified).";
            case YOUTUBE_SEARCH:
                return "YouTube par \"" + step.argument
                        + "\" search kar diya — results verified.";
            case OPEN_APP: return "Opened " + step.argument + " (verified).";
            case TORCH_ON: return "Torch on (verified).";
            case OPEN_EMAIL: return "Email app khola (verified).";
            case READ_SCREEN: return "Screen par ye dikh raha hai: Search";
            case OPEN_SETTINGS: return step.argument + " settings kholi.";
            case POINT_OUT:
                return "Ye raha \"" + step.argument + "\" — highlight kar diya.";
            default: return "Done " + step.action + " (verified).";
        }
    }

    private static void testAccessibilityFixtures() {
        // YouTube home fixture: search icon by content-description.
        List<UiTreeMatcher.Node> home = Arrays.asList(
                new UiTreeMatcher.Node("", "YouTube", "", "logo", false, false),
                new UiTreeMatcher.Node("", "Search", "",
                        "com.google.android.youtube:id/search", true, false),
                new UiTreeMatcher.Node("lo-fi beats", "", "", "", true, false),
                new UiTreeMatcher.Node("", "Home", "", "", true, false));
        UiTreeMatcher.Node search = UiTreeMatcher.findSearchButton(home);
        check(search != null && "Search".equals(search.contentDescription),
                "youtube home search button found");
        // Search screen fixture: editable search field + suggestions.
        List<UiTreeMatcher.Node> searchScreen = Arrays.asList(
                new UiTreeMatcher.Node("", "", "Search YouTube",
                        "search_edit_text", false, true),
                new UiTreeMatcher.Node("lo-fi hip hop", "", "", "", true, false));
        UiTreeMatcher.Node field =
                UiTreeMatcher.findEditableField(searchScreen);
        check(field != null && UiTreeMatcher.isSearchField(field),
                "youtube search field found");
        // Results fixture: query visible verification.
        List<UiTreeMatcher.Node> results = Arrays.asList(
                new UiTreeMatcher.Node("lo-fi", "", "", "", false, true),
                new UiTreeMatcher.Node("lo-fi beats to relax", "", "", "",
                        true, false));
        check(UiTreeMatcher.queryVisible(results, "lo-fi"),
                "results query visible");
        check(!UiTreeMatcher.queryVisible(home, "quantum physics"),
                "absent query not visible");
        // Password nodes never match.
        UiTreeMatcher.Node pw = new UiTreeMatcher.Node(
                "secret", "Search", "", "", true, true);
        pw.password = true;
        check(UiTreeMatcher.findSearchButton(Arrays.asList(pw)) == null,
                "password node excluded");
        log.add("accessibility fixtures (YouTube home/search/results) ✓");
    }

    /** Mock llama-server via AiPlanner transport seam: valid plan,
     *  invalid JSON, slow/timeout, health. Sandbox network policy
     *  intercepts Java TCP, so the wire itself is phone-verified;
     *  parser/timeout/coverage/cache logic is real production code. */
    private static void testMockBrain() throws Exception {
        AtomicReference<String> mode = new AtomicReference<>("valid");
        AiPlanner.setTransportForTest(new AiPlanner.Transport() {
            @Override public AiPlanner.Response get(String url, int t) {
                if (url.endsWith("/health")) {
                    return new AiPlanner.Response(200, "{\"status\":\"ok\"}");
                }
                return new AiPlanner.Response(200,
                        "{\"data\":[{\"id\":\"qwen2.5-0.5b-instruct\"}]}");
            }
            @Override public AiPlanner.Response post(String url, String json,
                                                     int t) throws Exception {
                String m = mode.get();
                if ("slow".equals(m)) Thread.sleep(6_500);
                String content;
                if ("invalid".equals(m)) {
                    content = "sorry, no json here";
                } else if ("unknown".equals(m)) {
                    content = "{\"answer\":\"samajh gaya\",\"steps\":"
                            + "[{\"action\":\"open_app\",\"target\":\"settings\"}]}";
                } else {
                    content = "{\"answer\":\"karta hun\",\"steps\":"
                            + "[{\"action\":\"volume_down\",\"target\":\"20\"}]}";
                }
                String escaped = content.replace("\\", "\\\\")
                        .replace("\"", "\\\"");
                return new AiPlanner.Response(200,
                        "{\"choices\":[{\"message\":{\"content\":\""
                                + escaped + "\"}}]}");
            }
        });
        String endpoint = "http://127.0.0.1:8081";
        try {
            AiPlanner.Health health = AiPlanner.healthCheck(endpoint);
            check(health.reachable, "mock brain health: " + health.detail);

            AiPlanner.AiResult ai = AiPlanner.plan("volume kam karo",
                    "fg=com.google.android.youtube", Mode.ACTION,
                    "qwen2.5-0.5b-instruct", "", endpoint, 10_000);
            check(ai.plan.steps.size() == 1
                    && ai.plan.steps.get(0).action
                            == CommandPlanner.Action.VOLUME_DOWN,
                    "mock brain valid plan parsed");
            check(AiPlanner.coverageFeedback("volume kam karo", ai.plan)
                    .isEmpty(), "mock brain coverage ok");

            PlanCache.clear();
            String key = PlanCache.key("volume kam karo", "", Mode.ACTION);
            PlanCache.put(key, "volume kam karo", ai);
            check(PlanCache.get(key) != null, "plan cache hit");
            check(DispatchRouter.decide(true, true, false, true, false, true)
                    == DispatchRouter.Route.AI_CACHE, "cache route");

            mode.set("unknown");
            AiPlanner.AiResult unknown = AiPlanner.plan(
                    "mujhe settings me kuch badalna hai", "", Mode.ACTION,
                    "qwen2.5-0.5b-instruct", "", endpoint, 10_000);
            check(!unknown.plan.steps.isEmpty()
                    || !unknown.answer.isEmpty(),
                    "unknown -> brain plan/answer, never silence");

            mode.set("invalid");
            boolean explicit = false;
            try {
                AiPlanner.AiResult bad = AiPlanner.plan("volume kam karo",
                        "", Mode.ACTION, "qwen2.5-0.5b-instruct", "",
                        endpoint, 10_000);
                // Answer-only fallback is fine; silent empty is not.
                explicit = bad.plan.steps.isEmpty()
                        && !bad.answer.isEmpty();
            } catch (Exception e) {
                explicit = true;
            }
            check(explicit, "invalid JSON explicit, never silent");

            mode.set("slow");
            long t0 = System.currentTimeMillis();
            boolean timedOut = false;
            try {
                AiPlanner.plan("volume kam karo", "", Mode.ACTION,
                        "qwen2.5-0.5b-instruct", "", endpoint, 5_000);
            } catch (AiPlanner.AiTimeoutException e) {
                timedOut = true;
            } catch (Exception e) {
                timedOut = e.getMessage() != null
                        && e.getMessage().toLowerCase().contains("timeout");
            }
            long elapsed = System.currentTimeMillis() - t0;
            check(timedOut && elapsed < 9_000,
                    "slow brain timeout in " + elapsed + "ms");
            log.add("mock llama-server valid/invalid/slow/health/cache ✓");
        } finally {
            AiPlanner.setTransportForTest(null);
        }
    }

    /** Skill execution failure -> AI replan with feedback (mock). */
    private static void testSkillFailReplan() throws Exception {
        String failed = "Search button screen par nahi mila";
        check(Verifier.isFailure(failed), "skill failure classified");
        CommandPlanner.Plan incomplete = new CommandPlanner.Plan(
                "YouTube par lo-fi search karo", false);
        incomplete.steps.add(new CommandPlanner.Step(
                CommandPlanner.Action.OPEN_APP, "youtube", "Open YouTube"));
        String feedback = AiPlanner.coverageFeedback(
                "YouTube par lo-fi search karo", incomplete);
        check(!feedback.isEmpty(), "coverage catches missing search");
        log.add("skill-fail/coverage -> replan feedback ✓");
    }


    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError("FAILED: " + message);
    }
}
