package com.prashant977.orbit;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Rule-based Hindi/English planner for the Android MVP.
 *
 * This intentionally does the same job the Orbit brain will do later:
 * turn one user request into an ordered list of small, checkable steps.
 * Dry-run prints the steps; action mode executes them one by one.
 *
 * Later this class is the seam where a Gemini/OpenRouter/Ollama planner or
 * the Orbit brain WebSocket protocol can replace/augment the rules.
 */
public final class CommandPlanner {

    public enum Action {
        OPEN_APP, OPEN_TERMUX, OPEN_URL, COPY_COMMAND,
        BACK, HOME, RECENTS, NOTIFICATIONS, QUICK_SETTINGS, LOCK_SCREEN,
        SCROLL_DOWN, SCROLL_UP, TAP_TEXT, TAP_CONTENT_DESCRIPTION,
        TYPE_TEXT, PRESS_ENTER, READ_SCREEN,
        VOLUME_UP, VOLUME_DOWN, SET_VOLUME, MUTE, UNMUTE,
        YOUTUBE_SEARCH, SEARCH_IN_APP, WAIT, UNKNOWN,
        MEDIA_PLAY, MEDIA_PAUSE, MEDIA_NEXT, MEDIA_PREVIOUS,
        TORCH_ON, TORCH_OFF, SET_BRIGHTNESS, SET_ALARM, SET_TIMER,
        CALL_CONTACT, OPEN_EMAIL, COMPOSE_EMAIL, WHATSAPP_MESSAGE,
        POINT_OUT, OPEN_SETTINGS, HELP, SHOW_NUMBERS, SCREENSHOT, TOUCH,
        WEB_SEARCH, SMS_COMPOSE, CAPTIONS, DEVICE_STATUS, FIND_ON_SCREEN,
        // As on the desktop: two windows side by side, the window before, power menu.
        SPLIT_SCREEN, LAST_APP, POWER_MENU
    }

    public static final class Step {
        public final Action action;
        public final String argument;   // app name / text / url / shell command
        public final String describe;

        public Step(Action action, String argument, String describe) {
            this.action = action;
            this.argument = argument == null ? "" : argument;
            this.describe = describe;
        }
    }

    public static final class Plan {
        public final String original;
        public final List<Step> steps = new ArrayList<>();
        public final boolean risky;

        public Plan(String original, boolean risky) {
            this.original = original;
            this.risky = risky;
        }

        public String describe() {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < steps.size(); i++) {
                sb.append(i + 1).append(". ").append(steps.get(i).describe);
                if (i < steps.size() - 1) sb.append('\n');
            }
            return sb.toString();
        }
    }

    // Local dev-layer endpoints (Termux). Keep in one place.
    static final String LOCAL_AI_URL = "http://127.0.0.1:8081";

    private static final Pattern QUOTED = Pattern.compile("[\"'“](.+?)[\"'”]");

    private CommandPlanner() {}

    public static Plan plan(String rawInput) {
        String input = rawInput == null ? "" : rawInput.trim();
        String lower = input.toLowerCase(Locale.ROOT);
        Plan plan = new Plan(input, isRisky(lower));
        if (input.isEmpty()) {
            plan.steps.add(new Step(Action.UNKNOWN, "", "Nothing to do — say or type a command."));
            return plan;
        }

        // ---- Local AI / Termux (Code Studio/VS Code deferred, v2.0) ----
        if (containsAny(lower, "local ai", "llama", "ollama", "ai kholo", "ai open")) {
            plan.steps.add(new Step(Action.OPEN_URL, LOCAL_AI_URL,
                    "Open local AI (llama.cpp) at " + LOCAL_AI_URL));
            return plan;
        }
        if (lower.contains("termux")) {
            plan.steps.add(new Step(Action.OPEN_TERMUX, "", "Open Termux"));
            return plan;
        }
        if (lower.contains("git push")) {
            // Never silently push. Action mode copies the command and opens
            // Termux so the user reviews and runs it themselves.
            plan.steps.add(new Step(Action.COPY_COMMAND, "git push",
                    "Copy 'git push' and open Termux for you to review and run"));
            return plan;
        }
        if (lower.contains("git status")) {
            plan.steps.add(new Step(Action.COPY_COMMAND, "git status",
                    "Copy 'git status' and open Termux for you to run"));
            return plan;
        }
        if (lower.contains("git add") || lower.contains("git commit")) {
            String cmd = input.substring(lower.indexOf("git")).trim();
            plan.steps.add(new Step(Action.COPY_COMMAND, cmd,
                    "Copy '" + cmd + "' and open Termux for you to review and run"));
            return plan;
        }

        // ---- Screen reading ----
        if (containsAny(lower, "read screen", "screen padho", "screen par kya",
                "kya dikh raha", "what is on screen", "what's on screen", "padh kar sunao")) {
            plan.steps.add(new Step(Action.READ_SCREEN, "",
                    "Read visible screen text (password fields are never read)"));
            return plan;
        }

        // ---- Global navigation ----
        if (isOneOf(lower, "back", "peeche", "piche", "wapas", "back karo", "peeche jao")) {
            plan.steps.add(new Step(Action.BACK, "", "Press Back"));
            return plan;
        }
        if (isOneOf(lower, "home", "home screen", "home jao", "home karo")) {
            plan.steps.add(new Step(Action.HOME, "", "Go to Home screen"));
            return plan;
        }
        if (containsAny(lower, "recent apps", "recents", "recent kholo")) {
            plan.steps.add(new Step(Action.RECENTS, "", "Open Recents"));
            return plan;
        }
        if (containsAny(lower, "quick settings", "quick setting")) {
            plan.steps.add(new Step(Action.QUICK_SETTINGS, "", "Open Quick Settings"));
            return plan;
        }
        if (containsAny(lower, "lock screen", "phone lock", "screen lock karo", "lock karo")) {
            plan.steps.add(new Step(Action.LOCK_SCREEN, "", "Lock the screen"));
            return plan;
        }
        if (containsAny(lower, "notification", "notifications")) {
            plan.steps.add(new Step(Action.NOTIFICATIONS, "", "Open notifications"));
            return plan;
        }
        if (containsAny(lower, "scroll down", "neeche scroll", "niche scroll", "down scroll")) {
            plan.steps.add(new Step(Action.SCROLL_DOWN, "", "Scroll down"));
            return plan;
        }
        if (containsAny(lower, "scroll up", "upar scroll", "up scroll")) {
            plan.steps.add(new Step(Action.SCROLL_UP, "", "Scroll up"));
            return plan;
        }

        // ---- Volume (RULE FALLBACK ONLY) ----
        // v0.8: when offline AI actions are ON, volume/search are planned
        // by the local AI (OrbitEngine marks them non-instant). This rule
        // plan is used only when AI is OFF, down, or returns an invalid
        // plan after replans -- and the UI says so when that happens.
        Step volume = volumeStep(input, lower);
        if (volume != null) {
            plan.steps.add(volume);
            return plan;
        }

        // ---- Search (RULE FALLBACK ONLY, see above) ----
        String searchQuery = extractSearchQuery(input, lower);
        String appName = extractAppName(input, lower);
        boolean mentionsYoutube = lower.contains("youtube")
                || lower.contains("you tube") || input.contains("यूट्यूब");
        if (searchQuery != null && !searchQuery.isEmpty()) {
            if (mentionsYoutube) {
                // One executor primitive; no fragile tap/type chain.
                plan.steps.add(new Step(Action.YOUTUBE_SEARCH, searchQuery,
                        "Search YouTube for \"" + searchQuery + "\""));
                return plan;
            }
            if (appName != null && !appName.isEmpty()) {
                plan.steps.add(new Step(Action.OPEN_APP, appName, "Open " + appName));
                plan.steps.add(new Step(Action.SEARCH_IN_APP, searchQuery,
                        "Search in " + appName + " for \"" + searchQuery + "\""));
                return plan;
            }
            // Follow-up like "usme lo-fi search karo" / "lo-fi search karo":
            // executor uses foreground app / context (YouTube if foreground).
            plan.steps.add(new Step(Action.SEARCH_IN_APP, searchQuery,
                    "Search current app for \"" + searchQuery + "\""));
            return plan;
        }

        // ---- Open app ----
        if (appName != null && !appName.isEmpty()) {
            plan.steps.add(new Step(Action.OPEN_APP, appName, "Open " + appName));
            return plan;
        }

        // ---- Tap visible text ----
        String tapText = extractTapText(input, lower);
        if (tapText != null && !tapText.isEmpty()) {
            plan.steps.add(new Step(Action.TAP_TEXT, tapText,
                    "Tap visible text \"" + tapText + "\""));
            return plan;
        }

        // ---- Type text ----
        String typeText = extractTypeText(input, lower);
        if (typeText != null && !typeText.isEmpty()) {
            plan.steps.add(new Step(Action.TYPE_TEXT, typeText,
                    "Type \"" + typeText + "\" into the focused text field"));
            return plan;
        }

        plan.steps.add(new Step(Action.UNKNOWN, input,
                "I could not plan that yet. Try: \"open YouTube\", \"volume kam karo\", "
                        + "\"scroll down\", \"tap Search\", \"type hello\", \"screen padho\"."));
        return plan;
    }

    public static boolean isRisky(String lower) {
        return com.prashant977.orbit.engine.SafetyGate.isRisky(lower);  // one list, as on the desktop
    }

    /**
     * Fallback-only volume parsing (AI plans this when AI is ON).
     * Argument encoding: VOLUME_UP/DOWN = percent-points delta,
     * SET_VOLUME = target percent 0-100.
     */
    public static Step volumeStep(String input, String lower) {
        String s = " " + lower.replaceAll("[.!?,]", " ").replaceAll("\\s+", " ") + " ";
        boolean volumeWord = s.contains(" volume ") || s.contains(" awaaz ")
                || s.contains(" awaz ") || s.contains(" sound ")
                || input.contains("आवाज") || input.contains("वॉल्यूम");
        if (containsAny(s, " unmute ", " mute hatao ", " awaaz chalu ", " sound on ")) {
            return new Step(Action.UNMUTE, "", "Unmute (verify volume level)");
        }
        if (s.contains(" mute ") || s.trim().equals("mute")
                || containsAny(s, " awaaz band ", " sound band ", " chup karo ")) {
            return new Step(Action.MUTE, "", "Mute (verify muted)");
        }
        if (!volumeWord) return null;
        Integer percent = extractPercent(s);
        boolean setWords = containsAny(s, " set ", " kar do ", " karo ", " rakho ",
                " karna ", " to ", " par ");
        boolean downWords = containsAny(s, " kam ", " down ", " reduce ", " lower ",
                " decrease ", " ghatao ", " kam karo ", " dheere ")
                || input.contains("कम") || input.contains("घटाओ");
        boolean upWords = containsAny(s, " zyada ", " up ", " increase ", " raise ",
                " badhao ", " tez ", " full ") || input.contains("बढ़ाओ");
        if (percent != null && !downWords && !upWords) {
            int p = clampPercent(percent);
            return new Step(Action.SET_VOLUME, String.valueOf(p),
                    "Set volume to " + p + "% (verify level)");
        }
        if (percent != null && setWords && !downWords && !upWords) {
            int p = clampPercent(percent);
            return new Step(Action.SET_VOLUME, String.valueOf(p),
                    "Set volume to " + p + "% (verify level)");
        }
        if (s.contains(" half ") || s.contains(" aadha ") || s.contains(" aadhi ")) {
            return new Step(Action.SET_VOLUME, "50", "Set volume to 50% (verify level)");
        }
        int delta = percent != null ? clampDelta(percent)
                : containsAny(s, " thoda ", " thodi ", " little ", " bit ") ? 10
                : containsAny(s, " bahut ", " zyada kam ", " a lot ") ? 35 : 20;
        if (downWords) {
            return new Step(Action.VOLUME_DOWN, String.valueOf(delta),
                    "Reduce volume by " + delta + " percent-points (verify level)");
        }
        if (upWords) {
            return new Step(Action.VOLUME_UP, String.valueOf(delta),
                    "Increase volume by " + delta + " percent-points (verify level)");
        }
        return null;
    }

    private static Integer extractPercent(String s) {
        Matcher m = Pattern.compile("(\\d{1,3})\\s*(?:%|percent|pratishat)").matcher(s);
        if (m.find()) {
            try { return Integer.parseInt(m.group(1)); } catch (Exception ignored) {}
        }
        m = Pattern.compile("(?:to|par|set)\\s+(\\d{1,3})\\b").matcher(s);
        if (m.find()) {
            try { return Integer.parseInt(m.group(1)); } catch (Exception ignored) {}
        }
        return null;
    }

    public static int clampPercent(int p) { return Math.max(0, Math.min(100, p)); }
    public static int clampDelta(int p) { return Math.max(1, Math.min(60, p)); }

    /** True when the command is about volume (AI must plan it when ON). */
    public static boolean isVolumeCommand(String input) {
        if (input == null) return false;
        return volumeStep(input, input.toLowerCase(Locale.ROOT)) != null;
    }

    /** True when the command asks to search (AI must plan it when ON). */
    public static boolean isSearchCommand(String input) {
        if (input == null) return false;
        String lower = input.toLowerCase(Locale.ROOT);
        return extractSearchQuery(input, lower) != null;
    }

    /**
     * Fallback-only search-query extraction. Handles query before AND
     * after "search": "lo-fi search karo", "YouTube par X search karo",
     * "search lo-fi on YouTube", "usme lo-fi search karo".
     */
    public static String extractSearchQuery(String input, String lower) {
        if (!lower.contains("search") && !lower.contains("dhundho")
                && !lower.contains("dhoondho") && !input.contains("सर्च")
                && !input.contains("खोजो")) {
            return null;
        }
        String q = null;
        // "search for X" / "search X on youtube" / "search karo X"
        Matcher after = Pattern.compile(
                "(?:search|dhundho|dhoondho)(?:\\s+karo|\\s+kar\\s+do)?(?:\\s+for)?\\s+(.+)$",
                Pattern.CASE_INSENSITIVE).matcher(input.trim());
        // "X search karo" / "youtube par X search karo" (query before verb)
        Matcher before = Pattern.compile(
                "^(.+?)\\s+(?:search|dhundho|dhoondho)(?:\\s+karo|\\s+kar\\s+do|\\s+karna)?\\s*$",
                Pattern.CASE_INSENSITIVE).matcher(input.trim());
        if (before.matches()) {
            q = before.group(1);
        } else if (after.find()) {
            q = after.group(1);
        }
        if (q == null) return null;
        q = cleanQuery(q);
        return q.isEmpty() ? null : q;
    }

    private static String cleanQuery(String q) {
        String out = q.trim();
        // Strip app/context prefixes and suffixes, keep the actual query.
        out = out.replaceAll("(?i)^(hey orbit|hello orbit|orbit)[, ]+", "");
        out = out.replaceAll("(?i)^(open|launch|start)\\s+(youtube|you tube)\\s+(and\\s+)?", "");
        out = out.replaceAll("(?i)^(youtube|you tube)\\s+(kholo|open karo|open)\\s+(aur\\s+|and\\s+)?", "");
        out = out.replaceAll("(?i)^(youtube|you tube)\\s+(par|pe|me|mein|on|in)\\s+", "");
        out = out.replaceAll("(?i)^(usme|usmein|isme|ismein|wahan|wahaan)\\s+", "");
        out = out.replaceAll("(?i)\\s+(on|in|par|pe|me|mein)\\s+(youtube|you tube)$", "");
        out = out.replaceAll("(?i)\\s+(karo|kar do|karna|please)$", "");
        out = out.replaceAll("^[\"'“]|[\"'”]$", "").trim();
        return out;
    }

    private static String extractAppName(String input, String lower) {
        // "open youtube ..." / "launch whatsapp" / "start chrome"
        String[] prefixes = {"open ", "launch ", "start ", "kholo "};
        for (String prefix : prefixes) {
            if (lower.startsWith(prefix)) {
                String rest = input.substring(prefix.length()).trim();
                return cleanAppName(rest);
            }
        }
        // "youtube kholo" / "whatsapp open karo" / "settings khol do"
        String[] suffixes = {" kholo", " khol do", " open karo", " open kar do", " chalu karo"};
        for (String suffix : suffixes) {
            if (lower.endsWith(suffix)) {
                String rest = input.substring(0, input.length() - suffix.length()).trim();
                // Guard against "website preview dikhao"-style phrases already handled,
                // and long sentences that are not app names.
                if (rest.split("\\s+").length <= 3) return cleanAppName(rest);
            }
        }
        return null;
    }

    private static String cleanAppName(String rest) {
        String lower = rest.toLowerCase(Locale.ROOT);
        int cut = lower.indexOf(" and ");
        if (cut > 0) rest = rest.substring(0, cut);
        cut = rest.toLowerCase(Locale.ROOT).indexOf(" search");
        if (cut > 0) rest = rest.substring(0, cut);
        rest = stripSuffix(rest.trim(), " app", " please", " karo");
        return rest.trim();
    }

    private static String extractTapText(String input, String lower) {
        String quoted = quoted(input);
        String[] prefixes = {"tap ", "click ", "press ", "dabao "};
        for (String prefix : prefixes) {
            if (lower.startsWith(prefix)) {
                return quoted != null ? quoted : input.substring(prefix.length()).trim();
            }
        }
        if (lower.endsWith(" par tap karo") || lower.endsWith(" pe tap karo")
                || lower.endsWith(" dabao") || lower.endsWith(" press karo")) {
            String rest = input.replaceAll("(?i)\\s+(par tap karo|pe tap karo|dabao|press karo)$", "");
            return quoted != null ? quoted : rest.trim();
        }
        return null;
    }

    private static String extractTypeText(String input, String lower) {
        String quoted = quoted(input);
        String[] prefixes = {"type ", "write ", "likho "};
        for (String prefix : prefixes) {
            if (lower.startsWith(prefix)) {
                return quoted != null ? quoted : input.substring(prefix.length()).trim();
            }
        }
        if (lower.endsWith(" likho") || lower.endsWith(" type karo")) {
            String rest = input.replaceAll("(?i)\\s+(likho|type karo)$", "");
            return quoted != null ? quoted : rest.trim();
        }
        return null;
    }

    private static String quoted(String input) {
        Matcher m = QUOTED.matcher(input);
        return m.find() ? m.group(1).trim() : null;
    }

    private static String stripSuffix(String s, String... suffixes) {
        String lower = s.toLowerCase(Locale.ROOT);
        for (String suffix : suffixes) {
            if (lower.endsWith(suffix)) {
                return s.substring(0, s.length() - suffix.length()).trim();
            }
        }
        return s;
    }

    private static boolean containsAny(String text, String... needles) {
        for (String needle : needles) {
            if (text.contains(needle)) return true;
        }
        return false;
    }

    private static boolean isOneOf(String text, String... values) {
        for (String value : values) {
            if (text.equals(value)) return true;
        }
        return false;
    }
}
