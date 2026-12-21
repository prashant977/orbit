package com.prashant977.orbit.engine;

import com.prashant977.orbit.CommandPlanner;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Hybrid Fast Mode skills (v1.0, user choice: skills first, AI for
 * complex). Confident known actions parse here in microseconds and run
 * via direct Android APIs/deep links. Uncertain/complex returns null
 * and escalates to the tiny local AI planner.
 */
public final class SkillRouter {
    private SkillRouter() {}

    public static CommandPlanner.Plan match(String raw) {
        if (raw == null) return null;
        // v2.5: voice transcripts arrive in Devanagari ("वॉल्यूम कम
        // करो", "टॉर्च ऑन करो") while typed commands are Roman.
        // Normalise Hindi to the same built-in the typed text hits,
        // so post-wake voice routes to the instant skill exactly
        // like typing does — never to bridge/AI planning.
        String hindi = HindiNormalizer.english(raw.trim());
        if (!hindi.isEmpty() && !hindi.equals(raw.trim())) {
            return matchInternal(hindi, raw.trim());
        }
        return matchInternal(raw, raw.trim());
    }

    private static CommandPlanner.Plan matchInternal(String raw,
            String planOriginal) {
        if (raw == null) return null;
        String input = raw.trim();
        String low = input.toLowerCase(Locale.ROOT);
        if (input.isEmpty() || low.length() > 160) return null;
        // Complex/ambiguous markers -> tiny AI, not a skill guess.
        if (low.contains("kyun") || low.contains("why") || low.contains("explain")
                || low.contains("samjhao") || low.contains("code") || low.contains("website banao")
                || low.contains("agar") || low.contains(" if ")) return null;

        CommandPlanner.Plan plan = new CommandPlanner.Plan(planOriginal,
                SafetyGate.isRisky(input));

        // Media controls
        if (has(low, "next song", "next track", "agla gaana", "agla gana", "next karo")) {
            return one(plan, CommandPlanner.Action.MEDIA_NEXT, "", "Next track");
        }
        if (has(low, "previous song", "prev song", "pichla gaana", "pichla gana")) {
            return one(plan, CommandPlanner.Action.MEDIA_PREVIOUS, "", "Previous track");
        }
        if (has(low, "pause karo", "gaana roko", "music roko", "video roko", "pause music", "pause video")
                || low.equals("pause")) {
            return one(plan, CommandPlanner.Action.MEDIA_PAUSE, "", "Pause media");
        }
        if (has(low, "play karo", "gaana chalao", "music chalao", "resume karo", "play music")
                || low.equals("play")) {
            return one(plan, CommandPlanner.Action.MEDIA_PLAY, "", "Play media");
        }
        // Torch
        if (has(low, "torch on", "flashlight on", "torch chalao", "light on karo", "torch jala")) {
            return one(plan, CommandPlanner.Action.TORCH_ON, "", "Torch on");
        }
        if (has(low, "torch off", "flashlight off", "torch band", "light band karo")) {
            return one(plan, CommandPlanner.Action.TORCH_OFF, "", "Torch off");
        }
        // Brightness
        if (low.contains("brightness")) {
            Matcher m = Pattern.compile("(\\d{1,3})\\s*(?:%|percent)").matcher(low);
            if (m.find()) return one(plan, CommandPlanner.Action.SET_BRIGHTNESS,
                    m.group(1), "Set brightness " + m.group(1) + "%");
            if (has(low, "kam", "down", "reduce")) return one(plan,
                    CommandPlanner.Action.SET_BRIGHTNESS, "-20", "Brightness down");
            if (has(low, "zyada", "up", "badhao", "increase")) return one(plan,
                    CommandPlanner.Action.SET_BRIGHTNESS, "+20", "Brightness up");
            return null;
        }
        // Timer / alarm intents
        Matcher timer = Pattern.compile("(\\d{1,3})\\s*(?:minute|min|minutes)\\s*(?:ka\\s*)?timer|timer\\s*(?:lagao\\s*)?(\\d{1,3})\\s*(?:minute|min)")
                .matcher(low);
        if (timer.find()) {
            String mins = timer.group(1) != null ? timer.group(1) : timer.group(2);
            return one(plan, CommandPlanner.Action.SET_TIMER, mins,
                    "Set timer " + mins + " minutes");
        }
        Matcher alarm = Pattern.compile("alarm\\s*(?:lagao\\s*)?(\\d{1,2})(?:[:.](\\d{2}))?\\s*(am|pm|baje)?|(\\d{1,2})(?:[:.](\\d{2}))?\\s*baje\\s*(?:ka\\s*)?alarm")
                .matcher(low);
        if (low.contains("alarm") && alarm.find()) {
            String h = alarm.group(1) != null ? alarm.group(1) : alarm.group(4);
            String min = alarm.group(2) != null ? alarm.group(2)
                    : alarm.group(5) != null ? alarm.group(5) : "0";
            String ap = alarm.group(3) == null ? "" : alarm.group(3);
            return one(plan, CommandPlanner.Action.SET_ALARM, h + ":" + min + ap,
                    "Set alarm " + h + ":" + min + ap);
        }
        // Observe-first doctor / find-text (v2.8, phone-control skill ideas)
        if (has(low, "phone check karo", "device status", "battery kitni",
                "battery batao", "doctor check", "sab theek hai kya")) {
            return one(plan, CommandPlanner.Action.DEVICE_STATUS, "",
                    "Device status: battery, charging, wifi, setup");
        }
        Matcher find = Pattern.compile(
                "^(?:screen par|find text|dhundo)\\s+(.+?)(?:\\s+hai kya)?$"
                + "|^(.+?)\\s+screen par hai kya$").matcher(low);
        if (find.matches() && !low.contains("dikhao")) {
            String t = firstNonNull(find.group(1), find.group(2));
            if (t != null && t.trim().length() <= 60) {
                return one(plan, CommandPlanner.Action.FIND_ON_SCREEN,
                        t.trim(), "Find on screen: " + t.trim());
            }
        }

        // Call / message: skill parse, execution only after confirmation.
        Matcher call = Pattern.compile("^(?:call|phone)\\s+(.+)$|^(.+?)\\s+ko\\s+call\\s+karo$")
                .matcher(low);
        if (call.matches()) {
            String who = call.group(1) != null ? call.group(1) : call.group(2);
            CommandPlanner.Plan p = new CommandPlanner.Plan(planOriginal, true);
            return one(p, CommandPlanner.Action.CALL_CONTACT, who.trim(),
                    "Call " + who.trim() + " (confirmation first)");
        }
        // Voice Access interaction model (research): help, numbers.
        if (has(low, "what can i say", "kya bol sakta", "kya bol sakti",
                "commands batao", "help karo", "madad karo")) {
            return one(plan, CommandPlanner.Action.HELP, "",
                    "Show what you can say");
        }
        if (has(low, "show numbers", "numbers dikhao", "number dikhao",
                "labels dikhao", "show labels")) {
            return one(plan, CommandPlanner.Action.SHOW_NUMBERS, "",
                    "Show numbered tappable items");
        }
        Matcher tapNum = Pattern.compile(
                "^(?:tap|click|dabao)?\\s*(?:number|no\\.?|#)\\s*(\\d{1,2})$")
                .matcher(low);
        if (tapNum.matches()) {
            return one(plan, CommandPlanner.Action.TAP_TEXT,
                    "#" + tapNum.group(1),
                    "Tap numbered item " + tapNum.group(1));
        }
        if (has(low, "screenshot lo", "screenshot le lo", "take screenshot",
                "screen shot lo")) {
            return one(plan, CommandPlanner.Action.SCREENSHOT, "",
                    "Take screenshot");
        }
        Matcher web = Pattern.compile(
                "^(?:web par|google par|internet par)\\s+(.+?)\\s+"
                + "(?:search karo|dhundo|khojo)$"
                + "|^(?:search the web for|google)\\s+(.+)$").matcher(low);
        if (web.matches()) {
            String q = firstNonNull(web.group(1), web.group(2));
            if (q != null) {
                return one(plan, CommandPlanner.Action.WEB_SEARCH,
                        q.trim(), "Web search: " + q.trim());
            }
        }
        if (low.contains("sms") && has(low, "bhejo", "send", "likho")) {
            Matcher sms = Pattern.compile(
                    "(?i)^(.+?)\\s+ko\\s+sms\\s+(?:bhejo|send karo)?\\s*"
                    + "(?:ki\\s+)?(.+)$").matcher(input);
            if (sms.find()) {
                CommandPlanner.Plan p = new CommandPlanner.Plan(planOriginal, true);
                return one(p, CommandPlanner.Action.SMS_COMPOSE,
                        sms.group(1).trim() + "|" + sms.group(2).trim(),
                        "SMS compose to " + sms.group(1).trim()
                                + " — confirmation first, send tum dabaaoge");
            }
        }

        // Orb captions toggle (v2.4): voice + in-app switch, persisted.
        if (has(low, "captions on", "caption on", "text dikhao",
                "orb text on", "text on karo", "captions dikhao")) {
            return one(plan, CommandPlanner.Action.CAPTIONS, "on",
                    "Orb captions ON");
        }
        if (has(low, "captions off", "caption off", "text band karo",
                "orb text off", "text off karo", "captions band karo",
                "text hatao")) {
            return one(plan, CommandPlanner.Action.CAPTIONS, "off",
                    "Orb captions OFF");
        }

        // ---- Core assistant skills (v2.0) ----
        // Point out: highlight only, never tap.
        Matcher point = Pattern.compile(
                "^(?:point out|dikhao|show me)\\s+(.+)$"
                + "|^screen par\\s+(.+?)\\s+(?:dikhao|kahan hai)$"
                + "|^(.+?)\\s+kahan hai(?:\\s+dikhao)?$")
                .matcher(low);
        if (point.matches()) {
            String target = firstNonNull(point.group(1), point.group(2),
                    point.group(3));
            if (target != null && !target.trim().isEmpty()
                    && target.trim().length() <= 60) {
                return one(plan, CommandPlanner.Action.POINT_OUT,
                        target.trim(), "Point out \"" + target.trim()
                                + "\" (highlight only, tap nahi)");
            }
        }
        // Settings screens via intents.
        if (low.contains("settings")) {
            String which = low.contains("wifi") || low.contains("wi-fi")
                    ? "wifi" : low.contains("bluetooth") ? "bluetooth"
                    : low.contains("display") || low.contains("brightness")
                    ? "display" : low.contains("battery") ? "battery"
                    : low.contains("sound") || low.contains("awaaz")
                    ? "sound" : low.contains("accessibility")
                    ? "accessibility" : low.contains("app") ? "apps"
                    : "main";
            if (has(low, "kholo", "open", "dikhao", "jao")) {
                return one(plan, CommandPlanner.Action.OPEN_SETTINGS,
                        which, "Open " + which + " settings");
            }
        }
        // Email: open, or compose with confirmation (never silent send).
        if (has(low, "email kholo", "gmail kholo", "open email",
                "open gmail", "mail kholo", "email open karo")) {
            return one(plan, CommandPlanner.Action.OPEN_EMAIL, "",
                    "Open email app");
        }
        if (low.contains("email") || low.contains("mail bhejo")
                || low.contains("gmail")) {
            String to = "";
            Matcher emailAddr = Pattern.compile(
                    "([A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,})")
                    .matcher(input);
            if (emailAddr.find()) to = emailAddr.group(1);
            String subject = "";
            Matcher subj = Pattern.compile(
                    "(?i)subject\\s*[:]?\\s*(.+?)(?:\\s+body\\s*[:]?\\s*(.+))?$")
                    .matcher(input);
            String body = "";
            if (subj.find()) {
                subject = subj.group(1) == null ? "" : subj.group(1).trim();
                body = subj.group(2) == null ? "" : subj.group(2).trim();
            }
            if (body.isEmpty()) {
                Matcher ki = Pattern.compile(
                        "(?i)(?:email|mail)\\s+(?:bhejo|send karo|likho)\\s+(?:ki\\s+)?(.+)$"
                        + "|(?:ko\\s+)?(?:email|mail)\\s+bhejo\\s+(?:ki\\s+)?(.+)$")
                        .matcher(input);
                if (ki.find()) {
                    body = firstNonNull(ki.group(1), ki.group(2));
                    body = body == null ? "" : body.trim();
                }
            }
            if (to.isEmpty()) {
                Matcher who = Pattern.compile(
                        "(?i)^(.+?)\\s+ko\\s+(?:email|mail)\\b")
                        .matcher(input);
                if (who.find()) to = who.group(1).trim();
            }
            if (has(low, "bhejo", "send", "likho", "compose", "bhej")) {
                CommandPlanner.Plan p = new CommandPlanner.Plan(planOriginal, true);
                return one(p, CommandPlanner.Action.COMPOSE_EMAIL,
                        to + "|" + subject + "|" + body,
                        "Compose email to " + (to.isEmpty() ? "(recipient chunna hai)" : to)
                                + " — confirmation first, send tum dabaaoge");
            }
        }
        // WhatsApp message: confirmation first, never silent send.
        if (low.contains("whatsapp") && has(low, "message", "msg", "bhejo", "send")) {
            String who = "";
            String text = "";
            Matcher m1 = Pattern.compile(
                    "(?i)^(.+?)\\s+ko\\s+whatsapp\\s+(?:par\\s+)?"
                    + "(?:message|msg)?\\s*(?:bhejo|send karo)?\\s*(?:ki\\s+)?(.+)$")
                    .matcher(input);
            Matcher m2 = Pattern.compile(
                    "(?i)(?:send\\s+)?whatsapp\\s+(?:message|msg)\\s+to\\s+"
                    + "(.+?)\\s*[:,-]\\s*(.+)$").matcher(input);
            if (m2.find()) {
                who = m2.group(1).trim(); text = m2.group(2).trim();
            } else if (m1.find()) {
                who = m1.group(1).trim(); text = m1.group(2).trim();
            }
            if (!who.isEmpty()) {
                CommandPlanner.Plan p = new CommandPlanner.Plan(planOriginal, true);
                return one(p, CommandPlanner.Action.WHATSAPP_MESSAGE,
                        who + "|" + text,
                        "WhatsApp message to " + who
                                + " — confirmation first, send tum dabaaoge");
            }
            return null; // unclear recipient/text -> tiny Brain clarifies
        }


        // ---- Basic device skills (v2.2 taxonomy checklist) ----
        if (has(low, "camera kholo", "open camera", "camera open karo")) {
            return one(plan, CommandPlanner.Action.OPEN_APP, "Camera", "Open Camera");
        }
        if (has(low, "photo lo", "photo kheecho", "photo khicho", "take photo",
                "picture lo")) {
            CommandPlanner.Plan p = new CommandPlanner.Plan(planOriginal, false);
            p.steps.add(new CommandPlanner.Step(CommandPlanner.Action.OPEN_APP,
                    "Camera", "Skill: Open Camera"));
            p.steps.add(new CommandPlanner.Step(CommandPlanner.Action.WAIT,
                    "2", "Skill: Wait for camera"));
            p.steps.add(new CommandPlanner.Step(
                    CommandPlanner.Action.TAP_CONTENT_DESCRIPTION, "Shutter",
                    "Skill: Tap shutter (photo)"));
            return p;
        }
        if (has(low, "gallery kholo", "photos kholo", "open gallery",
                "open photos", "tasveerein dikhao")) {
            return one(plan, CommandPlanner.Action.OPEN_APP, "Photos", "Open Photos/Gallery");
        }
        if (has(low, "downloads kholo", "open downloads", "download folder")) {
            return one(plan, CommandPlanner.Action.OPEN_APP, "Downloads", "Open Downloads");
        }
        if (has(low, "files kholo", "file manager kholo", "open files")) {
            return one(plan, CommandPlanner.Action.OPEN_APP, "Files", "Open Files");
        }
        if (has(low, "notifications padho", "notification padho",
                "read notifications", "notifications dikhao")) {
            CommandPlanner.Plan p = new CommandPlanner.Plan(planOriginal, false);
            p.steps.add(new CommandPlanner.Step(
                    CommandPlanner.Action.NOTIFICATIONS, "",
                    "Skill: Open notifications"));
            p.steps.add(new CommandPlanner.Step(CommandPlanner.Action.WAIT,
                    "1", "Skill: Wait"));
            p.steps.add(new CommandPlanner.Step(
                    CommandPlanner.Action.READ_SCREEN, "",
                    "Skill: Read notifications"));
            return p;
        }
        if (has(low, "swipe left", "left swipe", "baayein swipe")) {
            return one(plan, CommandPlanner.Action.SCROLL_DOWN, "1", "Swipe/scroll forward");
        }
        if (has(low, "swipe right", "right swipe", "daayein swipe")) {
            return one(plan, CommandPlanner.Action.SCROLL_UP, "1", "Swipe/scroll back");
        }
        if (has(low, "swipe up", "upar swipe")) {
            return one(plan, CommandPlanner.Action.SCROLL_DOWN, "1", "Swipe up");
        }
        if (has(low, "swipe down", "neeche swipe")) {
            return one(plan, CommandPlanner.Action.SCROLL_UP, "1", "Swipe down");
        }
        if (has(low, "enter dabao", "press enter", "search dabao")) {
            return one(plan, CommandPlanner.Action.PRESS_ENTER, "", "Press Enter/Search");
        }
        Matcher type = Pattern.compile(
                "^(?:type karo|likho|type)\\s+(.+)$").matcher(input);
        if (type.matches() && type.group(1).trim().length() <= 120) {
            return one(plan, CommandPlanner.Action.TYPE_TEXT,
                    type.group(1).trim(), "Type text");
        }
        if (has(low, "quick settings kholo", "quick settings dikhao")) {
            return one(plan, CommandPlanner.Action.QUICK_SETTINGS, "",
                    "Open Quick Settings");
        }
        if (has(low, "split screen", "do apps saath", "do app ek saath", "दो ऐप")) {
            return one(plan, CommandPlanner.Action.SPLIT_SCREEN, "", "Split screen");
        }
        if (has(low, "switch app", "switch window", "last app", "previous app", "pichla app", "pichhla app",
                "पिछला ऐप")) {
            return one(plan, CommandPlanner.Action.LAST_APP, "", "Switch to the last app");
        }
        if (has(low, "power menu", "power off menu", "पावर मेनू")) {
            return one(plan, CommandPlanner.Action.POWER_MENU, "", "Open the power menu");
        }
        if (has(low, "minimize", "minimise", "मिनिमाइज")) {
            return one(plan, CommandPlanner.Action.HOME, "", "Go Home (minimize)");
        }
        if (has(low, "recent apps", "recents kholo", "recent dikhao")) {
            return one(plan, CommandPlanner.Action.RECENTS, "", "Open Recents");
        }
        if (has(low, "home jao", "home screen", "go home")) {
            return one(plan, CommandPlanner.Action.HOME, "", "Go Home");
        }
        if (low.equals("back") || has(low, "back jao", "peeche jao", "go back")) {
            return one(plan, CommandPlanner.Action.BACK, "", "Press Back");
        }

        // Known actions via existing fast parser: volume, search, open,
        // scroll, navigation, tap/type, read screen, dev tools.
        CommandPlanner.Plan parsed = CommandPlanner.plan(input);
        if (parsed.steps.isEmpty()) return null;
        for (CommandPlanner.Step s : parsed.steps) {
            if (s.action == CommandPlanner.Action.UNKNOWN) return null;
        }
        // Uncertain generic tap/type with long text -> AI.
        if (parsed.steps.size() == 1
                && (parsed.steps.get(0).action == CommandPlanner.Action.TAP_TEXT
                    || parsed.steps.get(0).action == CommandPlanner.Action.TYPE_TEXT)
                && parsed.steps.get(0).argument.length() > 40) return null;
        CommandPlanner.Plan out = new CommandPlanner.Plan(planOriginal,
                parsed.risky || SafetyGate.isRisky(input));
        out.steps.addAll(parsed.steps);
        return out;
    }

    private static CommandPlanner.Plan one(CommandPlanner.Plan p,
            CommandPlanner.Action a, String arg, String desc) {
        p.steps.add(new CommandPlanner.Step(a, arg, "Skill: " + desc));
        return p;
    }
    private static String firstNonNull(String... values) {
        for (String v : values) if (v != null && !v.trim().isEmpty()) return v;
        return null;
    }
    private static boolean has(String s, String... parts) {
        for (String p : parts) if (s.contains(p)) return true;
        return false;
    }
}
