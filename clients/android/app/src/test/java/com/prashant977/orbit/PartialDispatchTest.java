package com.prashant977.orbit;

import com.prashant977.orbit.engine.ListeningDiagnostics;
import com.prashant977.orbit.engine.PartialDispatch;
import com.prashant977.orbit.engine.QueueWatchdog;

/**
 * v2.7 sandbox tests from the video evidence: wake OK ("hey or bit"
 * score 84, detections 5), live partial heard "क्रोम ओपन करो" but no
 * final arrived and nothing executed; queue showed running with
 * current=— pending=0. Confident partial dispatch, dedupe, queue
 * watchdog and plain diagnostics are pure Java; real mic/recognizer
 * behaviour remains on-device-unverified.
 */
public final class PartialDispatchTest {
    private static int checks;

    public static void main(String[] args) {
        devanagariChromePartial();
        stabilityAndSilence();
        fragmentsAndRiskyKindsWait();
        dedupeFinal();
        queueWatchdogStates();
        plainDiagnostics();
        System.out.println("PartialDispatchTest: all " + checks
                + " checks passed");
    }

    private static void devanagariChromePartial() {
        // The exact heard partial from the video.
        check("open chrome".equals(
                PartialDispatch.canonical("क्रोम ओपन करो")),
                "Devanagari Chrome open canonicalises to open chrome");
        check("open chrome".equals(
                PartialDispatch.canonical("क्रोम खोलो")),
                "क्रोम खोलो is the same command");
        check(PartialDispatch.canonical("open chrome")
                .equals(PartialDispatch.canonical("क्रोम ओपन करो")),
                "Roman and Devanagari Chrome match for dedupe");

        PartialDispatch pd = new PartialDispatch();
        PartialDispatch.Result first = pd.onPartial("क्रोम ओपन करो", 1_000);
        check(first.decision == PartialDispatch.Decision.WAIT,
                "first confident partial waits for stability");
        check("open_app".equals(first.kind) && first.confidence >= 0.88,
                "Chrome partial is confident open_app");
        PartialDispatch.Result stable = pd.onPartial("क्रोम ओपन करो", 1_400);
        check(stable.decision == PartialDispatch.Decision.DISPATCH,
                "stable Devanagari Chrome partial dispatches, no final needed");
        check("क्रोम ओपन करो".equals(stable.command),
                "dispatched command is what was heard");
        PartialDispatch.Result again = pd.onPartial("क्रोम ओपन करो", 1_800);
        check(again.decision == PartialDispatch.Decision.NONE,
                "no double dispatch in the same turn");
    }

    private static void stabilityAndSilence() {
        // Silence endpoint: one partial, then a short pause.
        PartialDispatch pd = new PartialDispatch();
        check(pd.onPartial("volume kam karo", 0).decision
                == PartialDispatch.Decision.WAIT,
                "volume partial waits first");
        check(pd.onSilence(400).decision
                == PartialDispatch.Decision.WAIT,
                "silence too short, still waiting");
        PartialDispatch.Result r = pd.onSilence(750);
        check(r.decision == PartialDispatch.Decision.DISPATCH
                && "volume".equals(r.kind),
                "short silence finalises volume partial");
        check(pd.onSilence(2_000).decision
                == PartialDispatch.Decision.NONE,
                "silence after dispatch does nothing");

        // Growing partial re-earns stability.
        PartialDispatch grow = new PartialDispatch();
        grow.onPartial("youtube kholo", 0);
        check(grow.onPartial("youtube kholo aur", 400).decision
                == PartialDispatch.Decision.NONE,
                "trailing connector waits for more command");
        check(!grow.hasCandidate(),
                "connector partial clears candidate");
        grow.onPartial("youtube kholo", 500);
        check(grow.onPartial("youtube kholo", 900).decision
                == PartialDispatch.Decision.DISPATCH,
                "re-stabilised partial dispatches");

        // Torch / navigation / Devanagari volume also dispatch.
        PartialDispatch torch = new PartialDispatch();
        torch.onPartial("टॉर्च ऑन करो", 0);
        check(torch.onSilence(800).decision
                == PartialDispatch.Decision.DISPATCH,
                "Devanagari torch partial dispatches on silence");
        PartialDispatch vol = new PartialDispatch();
        vol.onPartial("वॉल्यूम कम करो", 0);
        PartialDispatch.Result vr = vol.onPartial("वॉल्यूम कम करो", 400);
        check(vr.decision == PartialDispatch.Decision.DISPATCH
                && "volume".equals(vr.kind),
                "Devanagari volume partial dispatches when stable");
    }

    private static void fragmentsAndRiskyKindsWait() {
        String[] fragments = {"chrome", "क्रोम", "क्रोम ओपन", "volume",
                "hey orbit", "ऑर्बिट", "", "kuch bhi bolo"};
        for (String f : fragments) {
            PartialDispatch pd = new PartialDispatch();
            check(pd.onPartial(f, 0).decision
                    == PartialDispatch.Decision.NONE,
                    "fragment never partial-dispatches: \"" + f + "\"");
            check(pd.onSilence(5_000).decision
                    == PartialDispatch.Decision.NONE,
                    "fragment silence never dispatches: \"" + f + "\"");
        }
        // Slots still growing: final transcript decides these.
        String[] slotKinds = {
                "youtube par lo-fi search karo",
                "whatsapp par Rahul ko message bhejo",
                "Rahul ko call karo"};
        for (String s : slotKinds) {
            PartialDispatch pd = new PartialDispatch();
            pd.onPartial(s, 0);
            check(pd.onPartial(s, 1_000).decision
                    != PartialDispatch.Decision.DISPATCH,
                    "slot-growing kind waits for final: \"" + s + "\"");
            check(pd.onSilence(3_000).decision
                    != PartialDispatch.Decision.DISPATCH,
                    "slot-growing silence waits: \"" + s + "\"");
        }
    }

    private static void dedupeFinal() {
        PartialDispatch pd = new PartialDispatch();
        pd.onPartial("क्रोम ओपन करो", 1_000);
        pd.onPartial("क्रोम ओपन करो", 1_400); // dispatched
        check(pd.isDuplicateFinal("क्रोम ओपन करो", 1_600),
                "same final after partial dispatch is duplicate");
        check(pd.isDuplicateFinal("open chrome", 1_800),
                "Roman final of same skill is duplicate");
        check(pd.isDuplicateFinal("क्रोम खोलो", 2_000),
                "synonym final of same skill is duplicate");
        check(!pd.isDuplicateFinal("volume kam karo", 1_800),
                "different command final is not duplicate");
        check(!pd.isDuplicateFinal("क्रोम ओपन करो", 10_000),
                "same command after dedupe window runs again");
        // New turn keeps dedupe memory but can dispatch anew later.
        pd.resetTurn();
        check(pd.isDuplicateFinal("क्रोम ओपन करो", 2_500),
                "dedupe survives turn reset inside window");
        pd.onPartial("volume kam karo", 6_000);
        check(pd.onPartial("volume kam karo", 6_400).decision
                == PartialDispatch.Decision.DISPATCH,
                "next turn partial dispatches normally");
    }

    private static void queueWatchdogStates() {
        long now = 1_000_000L;
        // Exact video state: running, current=—, pending=0.
        check(QueueWatchdog.evaluate(true, false, 0, false,
                now - 5_000, now + 60_000, now)
                == QueueWatchdog.Action.RUNNING_NO_CURRENT,
                "running with no current recovers (video state)");
        check(QueueWatchdog.evaluate(true, false, 2, false,
                now - 5_000, now + 60_000, now)
                == QueueWatchdog.Action.RUNNING_NO_CURRENT,
                "running flag lying even with pending work");
        check(QueueWatchdog.evaluate(false, false, 1, false, 0, 0, now)
                == QueueWatchdog.Action.START_PENDING,
                "pending work nobody started gets started");
        check(QueueWatchdog.evaluate(false, false, 1, true, 0, 0, now)
                == QueueWatchdog.Action.NONE,
                "paused queue with pending is left alone");
        check(QueueWatchdog.evaluate(false, true, 0, false, 0, 0, now)
                == QueueWatchdog.Action.GHOST_CURRENT,
                "ghost current fails visibly");
        check(QueueWatchdog.evaluate(true, true, 0, false,
                now - 10_000, now + 60_000, now)
                == QueueWatchdog.Action.NONE,
                "task inside deadline is left alone");
        check(QueueWatchdog.evaluate(true, true, 0, false,
                now - 90_000, now - 20_000, now)
                == QueueWatchdog.Action.STALE_TASK,
                "task past deadline+grace is stale");
        check(QueueWatchdog.evaluate(true, true, 0, false,
                now - 200_000, now + 600_000, now)
                == QueueWatchdog.Action.STALE_TASK,
                "absolute cap beats a far deadline");
        check(QueueWatchdog.evaluate(false, false, 0, false, 0, 0, now)
                == QueueWatchdog.Action.NONE,
                "idle queue is consistent");
        check(QueueWatchdog.reason(
                QueueWatchdog.Action.RUNNING_NO_CURRENT, "", 0)
                .contains("koi task chal hi nahi raha"),
                "running-no-current reason is plain");
        check(QueueWatchdog.reason(QueueWatchdog.Action.STALE_TASK,
                "planning", 95_000).contains("Failed"),
                "stale reason names Failed terminal");
    }

    private static void plainDiagnostics() {
        ListeningDiagnostics.setDetections(5);
        ListeningDiagnostics.wakeHeard("hey or bit", 84, 0.9, true, true);
        ListeningDiagnostics.plainHeard("क्रोम ओपन करो");
        ListeningDiagnostics.plainDispatched(
                "Skill open_app: \"क्रोम ओपन करो\"");
        String plain = ListeningDiagnostics.plainSummary();
        check(plain.contains("Wake: OK") && plain.contains("score 84"),
                "plain Wake OK line with score");
        check(plain.contains("Heard command: \"क्रोम ओपन करो\""),
                "plain Heard command line");
        check(plain.contains("Dispatched: Skill open_app"),
                "plain Dispatched skill line");
        check(plain.contains("Failed: —"),
                "plain Failed empty after heard");
        ListeningDiagnostics.plainFailed("queue running tha, task nahi");
        check(ListeningDiagnostics.plainSummary()
                .contains("Failed: queue running tha"),
                "plain Failed reason line");
        ListeningDiagnostics.plainDone();
        check(ListeningDiagnostics.plainSummary().contains("Failed: —"),
                "Done clears Failed line");
        String summary = ListeningDiagnostics.summary(
                true, true, "", true, false, true, false);
        check(summary.startsWith("Wake: OK"),
                "plain lines are at the top of diagnostics");
    }

    private static void check(boolean ok, String label) {
        checks++;
        if (!ok) throw new AssertionError("FAILED: " + label);
    }
}
