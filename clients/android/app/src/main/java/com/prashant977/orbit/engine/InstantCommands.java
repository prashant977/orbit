package com.prashant977.orbit.engine;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Port of src/orbit/instant.py: a small grammar matched before any model
 * call. A match becomes ordinary plan steps and still runs through the
 * safety gate and the session mode, exactly like model-written lines.
 * Anything that only looks like one of these ("open the settings and turn
 * on dark mode", "type a reply to Anna") returns null and goes to the
 * planner/AI as before. No model, network or key is needed for a match.
 */
public final class InstantCommands {

    public static final long REPEAT_WINDOW_MS = 15_000; // instant.py: 15 s
    public static final int DEFAULT_NOTCHES = 3;
    public static final int MAX_NOTCHES = 30;
    public static final int MAX_OPEN_CHARS = 60;
    public static final int MAX_TYPE_CHARS = 2_000;

    public enum Kind { OPEN, SCROLL, BACK, HOME, RECENTS, NOTIFICATIONS,
                       QUICK_SETTINGS, LOCK, TYPE, TAP, READ_SCREEN, STOP, REPEAT }

    public static final class Intent {
        public final Kind kind;
        public final String text;    // open: name; type/tap: the text
        public final int amount;     // scroll: signed notches (down > 0)
        Intent(Kind k, String t, int a) { kind = k; text = t == null ? "" : t; amount = a; }
    }

    private static final Pattern POLITE = Pattern.compile(
            "^(?:please\\s+|hey\\s+orbit[,\\s]+|hello\\s+orbit[,\\s]+|orbit[,\\s]+|can you\\s+|could you\\s+)+",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern TASKY = Pattern.compile(
            "\\b(and|then|into|onto|with|for|from|about|after|before|until|so|that|which|if)\\b|[,;:!?]",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern ARTICLE = Pattern.compile(
            "^(a|an|the|my|some|this|that|new)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern SCROLL = Pattern.compile(
            "^scroll\\s+(up|down)(?:\\s+(?:by\\s+)?(\\d{1,3})(?:\\s+(?:times|notches|steps|lines))?"
            + "|\\s+(a\\s+(?:little\\s+)?bit|a\\s+little|a\\s+lot|more))?$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern PAGE_SCROLL = Pattern.compile(
            "^(?:scroll|go|move)\\s+(up|down)\\s+(?:by\\s+)?"
            + "(?:(half)\\s+(?:a\\s+|of\\s+a\\s+)?|(a|one|two|three|four|five|\\d{1,2})\\s+(?:full\\s+|whole\\s+|entire\\s+)?)"
            + "(?:page|screen)s?$", Pattern.CASE_INSENSITIVE);
    private static final Pattern REPEAT = Pattern.compile(
            "^(again|once\\s+more|one\\s+more\\s+time|keep\\s+going|keep\\s+scrolling|scroll\\s+more|more"
            + "|(?:a\\s+)?(?:little|tiny|bit|wee)(?:\\s+bit)?\\s+more)$",
            Pattern.CASE_INSENSITIVE);

    private long lastScrollAtMs = -1;
    private int lastScrollNotches = 0;

    /** Note a scroll that actually ran, so "again" can repeat it (15 s). */
    public void noteScroll(int signedNotches) {
        lastScrollAtMs = System.currentTimeMillis();
        lastScrollNotches = signedNotches;
    }

    public Intent match(String raw) {
        if (raw == null || raw.contains("\n") || raw.length() > MAX_TYPE_CHARS + 16) return null;
        String s = POLITE.matcher(raw.trim()).replaceFirst("");
        s = s.replaceAll("(?i)\\splease[.!]*$", "").replace('’', '\'')
             .replaceAll("[ .!]+$", "").trim();
        if (s.isEmpty()) return null;
        String low = s.toLowerCase(Locale.ROOT);

        if (SafetyGate.isStop(s)) return new Intent(Kind.STOP, "", 0);

        Matcher repeat = REPEAT.matcher(low);
        if (repeat.matches() && lastScrollAtMs > 0
                && System.currentTimeMillis() - lastScrollAtMs <= REPEAT_WINDOW_MS
                && lastScrollNotches != 0) {
            int amount = low.contains("little") || low.contains("tiny")
                    ? Math.max(1, Math.abs(lastScrollNotches) / 2)
                        * Integer.signum(lastScrollNotches)
                    : lastScrollNotches;
            return new Intent(Kind.REPEAT, "", amount);
        }

        Matcher scroll = SCROLL.matcher(low);
        if (scroll.matches()) {
            int sign = scroll.group(1).equals("down") ? 1 : -1;
            int notches = DEFAULT_NOTCHES;
            if (scroll.group(2) != null) {
                notches = Integer.parseInt(scroll.group(2));
                if (notches < 1 || notches > MAX_NOTCHES) return null;
            } else if (scroll.group(3) != null) {
                String w = scroll.group(3);
                notches = w.contains("lot") ? 8 : w.equals("more") ? DEFAULT_NOTCHES : 1;
            }
            return new Intent(Kind.SCROLL, "", sign * notches);
        }
        Matcher page = PAGE_SCROLL.matcher(low);
        if (page.matches()) {
            int sign = page.group(1).equals("down") ? 1 : -1;
            // A page on a phone is a big swipe; 8 notches ~ 85% of the frame.
            int pages = page.group(2) != null ? 4 : 8 * number(page.group(3));
            return new Intent(Kind.SCROLL, "", sign * pages);
        }

        switch (low) {
            case "back": case "go back": case "peeche": case "wapas":
                return new Intent(Kind.BACK, "", 0);
            case "home": case "home screen": case "show desktop":
                return new Intent(Kind.HOME, "", 0);
            case "recents": case "recent apps":
                return new Intent(Kind.RECENTS, "", 0);
            case "notifications": case "notification":
                return new Intent(Kind.NOTIFICATIONS, "", 0);
            case "quick settings": case "quick setting":
                return new Intent(Kind.QUICK_SETTINGS, "", 0);
            case "lock": case "lock screen": case "phone lock":
                return new Intent(Kind.LOCK, "", 0);
            case "read screen": case "screen padho": case "what is on screen":
                return new Intent(Kind.READ_SCREEN, "", 0);
            default:
                break;
        }

        String verb = low.split("\\s+", 2)[0];
        String rest = s.length() > verb.length() ? s.substring(verb.length()).trim() : "";

        if (verb.equals("type") && !rest.isEmpty()) {
            String body = unquote(rest);
            if (body == null) {
                // Unquoted literal text only when it does not read like a task.
                if (ARTICLE.matcher(rest).find() || TASKY.matcher(rest).find()) return null;
                body = rest;
            }
            if (body.isEmpty() || body.length() > MAX_TYPE_CHARS) return null;
            return new Intent(Kind.TYPE, body, 0);
        }
        if ((verb.equals("tap") || verb.equals("click") || verb.equals("press"))
                && !rest.isEmpty()) {
            String body = unquote(rest);
            return new Intent(Kind.TAP, body != null ? body : rest, 0);
        }
        if (verb.equals("open") && !rest.isEmpty()) {
            String name = rest.replaceAll("(?i)^(the|my)\\s+", "")
                              .replaceAll("(?i)\\s+(app|application|folder)$", "").trim();
            if (name.isEmpty() || name.length() > MAX_OPEN_CHARS
                    || name.split("\\s+").length > 4
                    || ARTICLE.matcher(name).find() || TASKY.matcher(name).find()) {
                return null;
            }
            return new Intent(Kind.OPEN, name, 0);
        }
        return null;
    }

    private static int number(String w) {
        switch (w) {
            case "a": case "one": return 1;
            case "two": return 2;
            case "three": return 3;
            case "four": return 4;
            case "five": return 5;
            default:
                try { return Math.min(10, Integer.parseInt(w)); }
                catch (NumberFormatException e) { return 1; }
        }
    }

    private static String unquote(String s) {
        s = s.trim();
        if (s.length() >= 2 && ((s.startsWith("\"") && s.endsWith("\""))
                || (s.startsWith("'") && s.endsWith("'"))
                || (s.startsWith("“") && s.endsWith("”")))) {
            return s.substring(1, s.length() - 1);
        }
        return null;
    }
}
