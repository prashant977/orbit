package com.prashant977.orbit.engine;

import com.prashant977.orbit.CommandPlanner;
import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The on-phone slice of the Orbit engine. Desktop Orbit splits into a
 * Python brain (planning, providers, memory, safety) and thin clients
 * (screen, input, orb). Android keeps the same seam:
 *
 *   user words -> heard-word fixes (MemoryStore.understood)
 *              -> memory / time / date / stop handled locally
 *              -> HindiNormalizer (hindi.py) to English built-ins
 *              -> InstantCommands (instant.py), no model needed
 *              -> CommandPlanner rules (the planner seam)
 *              -> SafetyGate (safety/) + session Mode (protocol rules)
 *              -> Accessibility Service executes, orb shows the state
 *
 * What stays brain-side for now: model planning over screenshots, provider
 * accounts/keys, vision grounding, routines, and the WebSocket protocol
 * session (protocol/orbit-protocol.v1.json). The step list produced here
 * is deliberately the same shape those will return, so dry-run, guide
 * mode and confirmations keep working when they plug in.
 */
public final class OrbitEngine {

    public static final class Result {
        public final CommandPlanner.Plan plan; // null when reply answers directly
        public final String reply;             // direct answer, or ""
        public final boolean instant;          // matched without any model
        public final SafetyGate.Verdict verdict;
        public final String effectiveCommand;  // after Hindi/memory normalising

        public Result(CommandPlanner.Plan plan, String reply, boolean instant,
               SafetyGate.Verdict verdict, String effective) {
            this.plan = plan;
            this.reply = reply == null ? "" : reply;
            this.instant = instant;
            this.verdict = verdict;
            this.effectiveCommand = effective;
        }
    }

    private final InstantCommands instant = new InstantCommands();
    private final MemoryStore memory;

    public OrbitEngine(File memoryFolder) {
        this.memory = new MemoryStore(memoryFolder);
    }

    public MemoryStore memory() { return memory; }
    public InstantCommands instant() { return instant; }

    private static final Pattern REMEMBER = Pattern.compile(
            "^(?:remember(?: that)?|yaad rakho(?: ki)?|याद रखो(?: कि)?)\\s+(.+)$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern FORGET = Pattern.compile(
            "^(?:forget(?: that)?|bhool jao|भूल जाओ)\\s+(.+)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern HEARD = Pattern.compile(
            "^when i say\\s+(.+?)\\s+i mean\\s+(.+)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern SAY_AS = Pattern.compile(
            "^say\\s+(.+?)\\s+like\\s+(.+)$", Pattern.CASE_INSENSITIVE);

    public Result process(String rawInput, Mode mode) {
        String input = rawInput == null ? "" : rawInput.trim();
        String understood = memory.understood(input);
        SafetyGate.Verdict verdict = SafetyGate.check(understood, mode);

        if (SafetyGate.isStop(understood)) {
            return new Result(null, "Ruk gaya. Kuch nahi kar raha.", true, verdict, understood);
        }

        // ---- memory commands (memory.py learn/forget) ----
        Matcher m;
        if ((m = REMEMBER.matcher(understood)).matches()) {
            String reply = memory.learn("remember", m.group(1));
            memory.addPast(input, reply);
            return new Result(null, reply, true, verdict, understood);
        }
        if ((m = FORGET.matcher(understood)).matches()) {
            String reply = memory.forget(m.group(1));
            memory.addPast(input, reply);
            return new Result(null, reply, true, verdict, understood);
        }
        if ((m = HEARD.matcher(understood)).matches()) {
            String reply = memory.learn("heard", m.group(1) + " = " + m.group(2));
            return new Result(null, reply, true, verdict, understood);
        }
        if ((m = SAY_AS.matcher(understood)).matches()) {
            String reply = memory.learn("say_as", m.group(1) + " = " + m.group(2));
            return new Result(null, reply, true, verdict, understood);
        }
        String low = understood.toLowerCase(Locale.ROOT);
        if (low.equals("what do you remember") || low.equals("kya yaad hai")
                || low.equals("tumhe kya yaad hai")) {
            return new Result(null, memory.describe(), true, verdict, understood);
        }

        // ---- Hindi time/date questions (hindi.py asks) ----
        String asks = HindiNormalizer.asks(understood);
        if (asks.equals("time")) {
            String reply = new SimpleDateFormat("'Abhi' h:mm a 'baje hain.'", Locale.ENGLISH)
                    .format(new Date());
            return new Result(null, reply, true, verdict, understood);
        }
        if (asks.equals("date")) {
            String reply = "Aaj " + new SimpleDateFormat("EEEE, d MMMM yyyy", Locale.ENGLISH)
                    .format(new Date()) + " hai.";
            return new Result(null, reply, true, verdict, understood);
        }
        if (low.equals("what time is it") || low.equals("time kya hai")
                || low.equals("kitne baje hain")) {
            String reply = new SimpleDateFormat("'It is' h:mm a'.'", Locale.ENGLISH)
                    .format(new Date());
            return new Result(null, reply, true, verdict, understood);
        }

        // ---- Hindi built-ins -> English, then the instant grammar ----
        String hindi = HindiNormalizer.english(understood);
        String effective = hindi.isEmpty() ? understood : hindi;

        // v0.8 (user correction): YouTube search and volume must be
        // PLANNED BY THE LOCAL AI when offline AI actions are ON.
        // Deterministic code only validates/executes/verifies the AI's
        // steps. So these are deliberately NON-instant: MainActivity
        // sends them to AiPlanner. The rule plan attached here is only a
        // fallback for AI OFF / AI down / invalid AI plan after replans,
        // and the UI labels it as such when used.
        if (CommandPlanner.isVolumeCommand(effective)
                || CommandPlanner.isVolumeCommand(understood)
                || CommandPlanner.isSearchCommand(effective)
                || CommandPlanner.isSearchCommand(understood)) {
            CommandPlanner.Plan planned = CommandPlanner.plan(effective);
            if (planned.steps.isEmpty()
                    || planned.steps.get(0).action == CommandPlanner.Action.UNKNOWN) {
                planned = CommandPlanner.plan(understood);
            }
            CommandPlanner.Plan plan = new CommandPlanner.Plan(
                    input, planned.risky || SafetyGate.isRisky(understood));
            plan.steps.addAll(planned.steps);
            return new Result(plan, "", false, verdict, effective);
        }

        InstantCommands.Intent intent = instant.match(effective);
        if (intent != null) {
            CommandPlanner.Plan plan = new CommandPlanner.Plan(
                    input, SafetyGate.isRisky(understood));
            plan.steps.add(stepFor(intent));
            return new Result(plan, "", true, verdict, effective);
        }

        // ---- rule fallback plan; MainActivity asks AiPlanner (offline
        // model) first for non-instant commands when AI toggle is ON ----
        CommandPlanner.Plan planned = CommandPlanner.plan(effective);
        CommandPlanner.Plan plan = new CommandPlanner.Plan(
                input, planned.risky || SafetyGate.isRisky(understood));
        plan.steps.addAll(planned.steps);
        return new Result(plan, "", false, verdict, effective);
    }

    private static CommandPlanner.Step stepFor(InstantCommands.Intent intent) {
        switch (intent.kind) {
            case OPEN:
                return new CommandPlanner.Step(CommandPlanner.Action.OPEN_APP,
                        intent.text, "Open " + intent.text);
            case SCROLL:
            case REPEAT: {
                boolean down = intent.amount >= 0;
                return new CommandPlanner.Step(
                        down ? CommandPlanner.Action.SCROLL_DOWN
                             : CommandPlanner.Action.SCROLL_UP,
                        String.valueOf(Math.abs(intent.amount)),
                        "Scroll " + (down ? "down" : "up") + " x"
                                + Math.abs(intent.amount));
            }
            case BACK:
                return step(CommandPlanner.Action.BACK, "Press Back");
            case HOME:
                return step(CommandPlanner.Action.HOME, "Go to Home screen");
            case RECENTS:
                return step(CommandPlanner.Action.RECENTS, "Open Recents");
            case NOTIFICATIONS:
                return step(CommandPlanner.Action.NOTIFICATIONS, "Open notifications");
            case QUICK_SETTINGS:
                return step(CommandPlanner.Action.QUICK_SETTINGS, "Open Quick Settings");
            case LOCK:
                return step(CommandPlanner.Action.LOCK_SCREEN, "Lock the screen");
            case TYPE:
                return new CommandPlanner.Step(CommandPlanner.Action.TYPE_TEXT,
                        intent.text, "Type \"" + intent.text + "\"");
            case TAP:
                return new CommandPlanner.Step(CommandPlanner.Action.TAP_TEXT,
                        intent.text, "Tap visible text \"" + intent.text + "\"");
            case READ_SCREEN:
                return step(CommandPlanner.Action.READ_SCREEN,
                        "Read visible screen text (password fields are never read)");
            case STOP:
            default:
                return step(CommandPlanner.Action.UNKNOWN, "Stop");
        }
    }

    private static CommandPlanner.Step step(CommandPlanner.Action action, String describe) {
        return new CommandPlanner.Step(action, "", describe);
    }
}
