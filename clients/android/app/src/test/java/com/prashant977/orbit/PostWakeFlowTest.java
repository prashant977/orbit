package com.prashant977.orbit;

import com.prashant977.orbit.engine.DispatchRouter;
import com.prashant977.orbit.engine.IntentParser;
import com.prashant977.orbit.engine.PostWakeFlow;
import com.prashant977.orbit.engine.RecognizerBackoff;
import com.prashant977.orbit.engine.SkillRouter;
import com.prashant977.orbit.engine.TaskQueue;
import java.io.File;
import java.nio.file.Files;
import java.util.Arrays;

/**
 * Simulated post-wake tests (v2.5): wake -> greeting TTS done/timeout
 * -> command heard -> instant skill -> verified terminal, plus the
 * failure paths that used to hang silently. Pure Java; the Android
 * recognizer/TTS themselves remain on-device-unverified.
 */
public final class PostWakeFlowTest {
    private static int checks;

    public static void main(String[] args) throws Exception {
        wakeGreetingCommandSkill();
        greetingTimeoutAndStaleCallback();
        recognizerErrorRetryThenReturn();
        noSpeechPromptRetryThenReturn();
        partialRescue();
        bareWakeNotUnknown();
        volumeAlwaysSkill();
        devanagariVoiceEqualsTyped();
        bestAlternativeAndEcho();
        queueGhostAndPaused();
        System.out.println("PostWakeFlowTest: all " + checks
                + " checks passed");
    }

    /** Happy path exactly as Prashant will test it on the phone. */
    private static void wakeGreetingCommandSkill() {
        PostWakeFlow flow = new PostWakeFlow();
        flow.beginWake();
        int gen = flow.beginGreeting(); // "Haan, bolo."
        check(!PostWakeFlow.shouldBargeListen("Haan, bolo."),
                "no barge recognizer during short greeting");
        check(flow.greetingFinished(gen), "greeting done -> listen once");
        check(!flow.greetingFinished(gen),
                "duplicate greeting callback does not re-listen");
        flow.listenStarted();
        String command = PostWakeFlow.normalizeHeard("वॉल्यूम कम करो");
        check("वॉल्यूम कम करो".equals(command), "heard command kept");
        flow.commandHeard(command);
        check(PostWakeFlow.routeFor(command, true, true, false, true)
                == DispatchRouter.Route.SKILL,
                "post-wake volume routes Skill even with bridge ready");
        CommandPlanner.Plan plan = SkillRouter.match(command);
        check(plan != null && plan.steps.size() == 1
                && plan.steps.get(0).action
                        == CommandPlanner.Action.VOLUME_DOWN,
                "volume down skill step (execute+verify target)");
        flow.setStage(PostWakeFlow.Stage.DONE);
        check(PostWakeFlow.stageLine(PostWakeFlow.Stage.HEARD, command)
                .contains("Heard"), "stage line Heard");
        check(PostWakeFlow.stageLine(PostWakeFlow.Stage.DONE, "ok")
                .contains("Done"), "stage line Done");
    }

    private static void greetingTimeoutAndStaleCallback() {
        PostWakeFlow flow = new PostWakeFlow();
        flow.beginWake();
        int first = flow.beginGreeting();
        int second = flow.beginGreeting(); // flushed by newer utterance
        check(!flow.isCurrentUtterance(first), "flushed utterance stale");
        check(!flow.greetingFinished(first),
                "stale TTS callback must not start listening");
        check(PostWakeFlow.ttsTimeoutMs("Haan, bolo.") <= 3_500,
                "greeting TTS deadline short: "
                        + PostWakeFlow.ttsTimeoutMs("Haan, bolo."));
        check(flow.greetingFinished(second),
                "timeout/current callback starts listening");
        flow.invalidateUtterance();
        check(!flow.greetingFinished(second),
                "interrupted utterance callback ignored");
    }

    private static void recognizerErrorRetryThenReturn() {
        PostWakeFlow flow = new PostWakeFlow();
        flow.beginWake();
        flow.listenStarted();
        PostWakeFlow.Failure f = flow.onRecognizerFailure(
                RecognizerBackoff.ERROR_RECOGNIZER_BUSY, "", false);
        check(f.action == PostWakeFlow.FailureAction.RETRY_QUIET,
                "busy error: one quiet retry");
        flow.listenStarted();
        f = flow.onRecognizerFailure(
                RecognizerBackoff.ERROR_RECOGNIZER_BUSY, "", false);
        check(f.action == PostWakeFlow.FailureAction.RETURN_TO_WAKE,
                "second busy error: terminal return to wake");
        check(f.reason.contains("do baar"), "failed reason visible");
        // Server disconnect must not loop forever either.
        PostWakeFlow flow2 = new PostWakeFlow();
        flow2.beginWake();
        flow2.listenStarted();
        check(flow2.onRecognizerFailure(
                RecognizerBackoff.ERROR_SERVER_DISCONNECTED, "", false)
                .action == PostWakeFlow.FailureAction.RETRY_QUIET,
                "server error first retry");
        flow2.listenStarted();
        check(flow2.onRecognizerFailure(
                RecognizerBackoff.ERROR_SERVER_DISCONNECTED, "", false)
                .action == PostWakeFlow.FailureAction.RETURN_TO_WAKE,
                "server error terminal, no silent pause");
    }

    private static void noSpeechPromptRetryThenReturn() {
        PostWakeFlow flow = new PostWakeFlow();
        flow.beginWake();
        flow.listenStarted();
        PostWakeFlow.Failure f = flow.onRecognizerFailure(
                RecognizerBackoff.ERROR_SPEECH_TIMEOUT, "", false);
        check(f.action == PostWakeFlow.FailureAction.RETRY_WITH_PROMPT,
                "no speech: spoken+caption prompt + one retry");
        flow.listenStarted();
        f = flow.onRecognizerFailure(
                RecognizerBackoff.ERROR_NO_MATCH, "", false);
        check(f.action == PostWakeFlow.FailureAction.RETURN_TO_WAKE,
                "no speech twice: clean return to wake");
        PostWakeFlow empty = new PostWakeFlow();
        empty.beginWake();
        empty.listenStarted();
        check(empty.onEmptyResult().action
                == PostWakeFlow.FailureAction.RETRY_WITH_PROMPT,
                "empty transcript retry");
        empty.listenStarted();
        check(empty.onEmptyResult().action
                == PostWakeFlow.FailureAction.RETURN_TO_WAKE,
                "empty transcript terminal");
    }

    private static void partialRescue() {
        PostWakeFlow flow = new PostWakeFlow();
        flow.beginWake();
        flow.listenStarted();
        PostWakeFlow.Failure f = flow.onRecognizerFailure(
                RecognizerBackoff.ERROR_NO_MATCH,
                "वॉल्यूम कम करो", true);
        check(f.action == PostWakeFlow.FailureAction.DISPATCH_PARTIAL,
                "speech began, no final: dispatch partial");
        check(SkillRouter.match(f.partialCommand) != null,
                "rescued partial is a skill");
        check(PostWakeFlow.usablePartial("volume").isEmpty(),
                "single-word fragment not guessed");
        check(PostWakeFlow.usablePartial("हाँ बोलो").isEmpty(),
                "greeting echo not dispatched");
    }

    private static void bareWakeNotUnknown() {
        for (String heard : new String[]{"Hey Orbit", "ऑर्बिट",
                "हे ऑर्बिट सुनो", "orbit"}) {
            check(PostWakeFlow.isBareWake(heard),
                    "bare wake greets only: " + heard);
        }
        check("volume kam karo".equals(PostWakeFlow.normalizeHeard(
                "Hey Orbit volume kam karo")), "wake prefix stripped");
        check("वॉल्यूम कम करो".equals(PostWakeFlow.normalizeHeard(
                "हाँ बोलो वॉल्यूम कम करो")), "greeting echo stripped");
        check(PostWakeFlow.normalizeHeard("") == null, "empty -> null");
        check(PostWakeFlow.normalizeHeard("हाँ बोलो") == null,
                "echo only -> null (retry, not unknown task)");
    }

    private static void volumeAlwaysSkill() {
        for (boolean fast : new boolean[]{true, false}) {
            for (boolean bridge : new boolean[]{true, false}) {
                check(PostWakeFlow.routeFor("volume kam karo", fast,
                        bridge, false, true)
                        == DispatchRouter.Route.SKILL,
                        "volume skill fast=" + fast + " bridge=" + bridge);
                check(PostWakeFlow.routeFor("वॉल्यूम कम करो", fast,
                        bridge, false, true)
                        == DispatchRouter.Route.SKILL,
                        "hindi volume skill fast=" + fast
                                + " bridge=" + bridge);
            }
        }
        check(PostWakeFlow.routeFor("kuch complex samjhao", false, true,
                false, true) != DispatchRouter.Route.SKILL,
                "complex still escalates to bridge/AI");
    }

    /** Voice (Devanagari) must hit the same skill as typed Roman. */
    private static void devanagariVoiceEqualsTyped() {
        String[][] pairs = {
            {"वॉल्यूम कम करो", "volume kam karo"},
            {"वॉल्यूम बढ़ाओ", "volume badhao"},
            {"टॉर्च ऑन करो", "torch on karo"},
            {"टॉर्च बंद करो", "torch band karo"},
            {"टेक्स्ट दिखाओ", "text dikhao"},
            {"टेक्स्ट बंद करो", "text band karo"},
            {"यूट्यूब खोलो", "youtube kholo"},
            {"व्हाट्सएप खोलो", "whatsapp kholo"},
        };
        for (String[] pair : pairs) {
            CommandPlanner.Plan voice = SkillRouter.match(pair[0]);
            CommandPlanner.Plan typed = SkillRouter.match(pair[1]);
            check(voice != null && typed != null
                    && voice.steps.get(0).action
                            == typed.steps.get(0).action,
                    "voice=typed skill: " + pair[0] + " / " + pair[1]
                            + " voice=" + (voice == null ? "null"
                                    : voice.steps.get(0).action)
                            + " typed=" + (typed == null ? "null"
                                    : typed.steps.get(0).action));
            check(IntentParser.parse(pair[0]).confident(),
                    "voice intent confident: " + pair[0]);
        }
    }

    private static void bestAlternativeAndEcho() {
        String best = PostWakeFlow.bestAlternative(Arrays.asList(
                "कुछ और", "वॉल्यूम कम करो"));
        check("वॉल्यूम कम करो".equals(best),
                "skill alternative beats matches[0] gibberish");
        check("Hey Orbit".equals(PostWakeFlow.bestAlternative(
                Arrays.asList("Hey Orbit"))), "bare wake preserved");
        check(PostWakeFlow.bestAlternative(null).isEmpty(),
                "no alternatives -> empty");
    }

    private static void queueGhostAndPaused() {
        TaskQueue q = new TaskQueue();
        q.enqueueSeries("volume kam karo");
        TaskQueue.Item item = q.next();
        check(item != null && q.current() == item, "task running");
        // Ghost recovery contract used by processNextTask (v2.5):
        q.finishCurrent(false, "ghost task cleared (v2.5)");
        q.enqueueSeries("torch on karo");
        check(q.next() != null, "queue moves after ghost cleared");
        TaskQueue paused = new TaskQueue();
        paused.pause();
        paused.enqueueSeries("volume kam karo");
        check(paused.next() == null, "paused queue holds");
        paused.resume(); // runCommand resumes on fresh command
        check(paused.next() != null, "fresh command resumes queue");
    }

    private static void check(boolean ok, String name) {
        checks++;
        if (!ok) throw new AssertionError("FAIL: " + name);
    }
}
