package com.prashant977.orbit;

import com.prashant977.orbit.engine.AndroidContextPack;
import com.prashant977.orbit.engine.MacroRoutine;
import com.prashant977.orbit.engine.SkillRouter;
import java.util.Map;

/** v2.8: MacroDroid-style macros + phone-control observe-first skills. */
public final class MacroControlTest {
    private static int checks;

    public static void main(String[] args) {
        MacroRoutine.Parsed save = MacroRoutine.parse(
                "macro banao morning: volume kam karo; torch off karo; YouTube kholo");
        check(save.op == MacroRoutine.Op.SAVE, "save parses");
        check("morning".equals(save.macro.name), "macro name");
        check(save.macro.commands.size() == 3, "3 commands");
        check(save.macro.constraint.isEmpty(), "no constraint");

        MacroRoutine.Parsed constrained = MacroRoutine.parse(
                "routine banao night: sirf charging par; volume kam karo; torch off karo");
        check(constrained.op == MacroRoutine.Op.SAVE, "routine save");
        check("charging".equals(constrained.macro.constraint), "charging constraint");
        check(!MacroRoutine.constraintBlocker(constrained.macro, false, true, 80).isEmpty(),
                "blocked when not charging");
        check(MacroRoutine.constraintBlocker(constrained.macro, true, false, 80).isEmpty(),
                "allowed when charging");

        check(MacroRoutine.parse("morning macro chalao").op == MacroRoutine.Op.RUN,
                "run parses");
        check("morning".equals(MacroRoutine.parse("run macro morning").name),
                "run name");
        check(MacroRoutine.parse("macro list dikhao").op == MacroRoutine.Op.LIST,
                "list parses");
        check(MacroRoutine.parse("morning macro delete karo").op == MacroRoutine.Op.DELETE,
                "delete parses");
        check(MacroRoutine.parse("volume kam karo").op == MacroRoutine.Op.NONE,
                "normal command not macro");

        Map<String, MacroRoutine.Macro> map = new java.util.LinkedHashMap<>();
        map.put(save.macro.name, save.macro);
        map.put(constrained.macro.name, constrained.macro);
        Map<String, MacroRoutine.Macro> back =
                MacroRoutine.deserialize(MacroRoutine.serialize(map));
        check(back.size() == 2, "storage round trip");
        check(back.get("morning").commands.size() == 3, "commands preserved");
        check("charging".equals(back.get("night").constraint),
                "constraint preserved");

        check("battery 55 percent hai".equals(MacroRoutine.expand(
                "battery {battery} hai", 55, "7:00 AM", true)), "battery variable");
        check(MacroRoutine.expand("time {time}", 55, "7:00 AM", false)
                .contains("7:00 AM"), "time variable");

        CommandPlanner.Plan status = SkillRouter.match("phone check karo");
        check(status != null && status.steps.get(0).action
                == CommandPlanner.Action.DEVICE_STATUS, "device status skill");
        CommandPlanner.Plan battery = SkillRouter.match("battery kitni hai");
        check(battery != null && battery.steps.get(0).action
                == CommandPlanner.Action.DEVICE_STATUS, "battery skill");
        CommandPlanner.Plan find = SkillRouter.match("screen par Search hai kya");
        check(find != null && find.steps.get(0).action
                == CommandPlanner.Action.FIND_ON_SCREEN, "find on screen skill");
        check("search".equals(find.steps.get(0).argument), "find target");

        check(AndroidContextPack.full().contains("Observe-first"),
                "context pack observe-first");
        check(AndroidContextPack.full().contains("Macros/routines"),
                "context pack macros");
        check(AndroidContextPack.helpText().contains("macro banao"),
                "help lists macros");

        System.out.println("MacroControlTest: all " + checks + " checks passed");
    }

    private static void check(boolean ok, String label) {
        checks++;
        if (!ok) throw new AssertionError("FAILED: " + label);
    }
}
