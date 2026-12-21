package com.prashant977.orbit;

import com.prashant977.orbit.engine.AiPlanner;
import com.prashant977.orbit.engine.AndroidContextPack;
import com.prashant977.orbit.engine.SkillRouter;
import com.prashant977.orbit.engine.TouchPlan;
import com.prashant977.orbit.engine.TouchWait;
import java.util.HashSet;
import java.util.Set;

/** v2.4 touch plan/wait + captions toggle sandbox tests. */
public final class TouchCaptionTest {
    private static int checks;

    public static void main(String[] args) {
        TouchPlan tap = TouchPlan.fromPlanner("touch_tap", "Search", "",
                900, 80, 0, 0, "text:Search");
        check(tap != null && tap.kind == TouchPlan.Kind.TAP, "tap plan");
        check(TouchPlan.decode(tap.encode()).target.equals("Search"),
                "touch encode/decode");
        check(TouchPlan.fromPlanner("touch_swipe", "", "",
                500, 800, 500, 300, "any_change") != null, "swipe plan");
        check(TouchPlan.fromPlanner("touch_tap", "", "", 0, 0, 0, 0, "")
                == null, "empty touch rejected");
        check(TouchPlan.fromPlanner("shell", "x", "", 1, 1, 0, 0, "")
                == null, "unknown touch rejected");
        check(new TouchPlan(TouchPlan.Kind.TAP, "Send", 0, 0, 0, 0,
                80, "", 5000).isRiskyTarget(), "send tap risky");
        check(TouchPlan.normalizeExpect("Results").equals("text:Results"),
                "expect normalize");

        TouchWait.Snapshot before = snap("com.whatsapp", "Chats", "Search");
        check(TouchWait.evaluate(before,
                snap("com.whatsapp", "Chats", "Search", "Rahul"),
                "text:Rahul").success, "wait text appears");
        check(!TouchWait.evaluate(before, before, "any_change").success,
                "wait unchanged fails");
        check(TouchWait.evaluate(before,
                snap("com.google.android.youtube", "Home"),
                "foreground_change").success, "wait foreground change");
        check(TouchWait.evaluate(before,
                snap("com.whatsapp", "Chats"), "text_gone:Search").success,
                "wait text gone");
        check(TouchWait.evaluate(before, before,
                "package:com.whatsapp").success, "wait package");
        check(!TouchWait.evaluate(before, before,
                "package:com.other").success, "wait wrong package");

        CommandPlanner.Plan on = SkillRouter.match("text dikhao");
        check(on != null && on.steps.get(0).action
                == CommandPlanner.Action.CAPTIONS
                && on.steps.get(0).argument.equals("on"), "captions on voice");
        CommandPlanner.Plan off = SkillRouter.match("text band karo");
        check(off != null && off.steps.get(0).action
                == CommandPlanner.Action.CAPTIONS
                && off.steps.get(0).argument.equals("off"), "captions off voice");
        check(SkillRouter.match("captions off") != null, "captions off en");

        String pack = AndroidContextPack.full();
        check(pack.contains("Nothing Phone 1")
                && pack.contains("touch_tap")
                && pack.contains("com.whatsapp")
                && pack.contains("wait-for-success")
                && pack.contains("never password"), "android context pack");
        check(AndroidContextPack.compact().length() < 220,
                "compact context");
        check(AiPlanner.plannerPrompt().contains("ANDROID INTERFACE CONTEXT"),
                "bridge prompt has context");
        check(AndroidContextPack.helpText().contains("text dikhao")
                && AndroidContextPack.helpText().contains("quick settings"),
                "shortcuts help");

        System.out.println("TouchCaptionTest: all " + checks + " checks passed");
    }

    private static TouchWait.Snapshot snap(String pkg, String... labels) {
        Set<String> set = new HashSet<>();
        for (String label : labels) set.add(label);
        return new TouchWait.Snapshot(pkg, set);
    }

    private static void check(boolean condition, String label) {
        checks++;
        if (!condition) throw new AssertionError("FAILED: " + label);
    }
}
