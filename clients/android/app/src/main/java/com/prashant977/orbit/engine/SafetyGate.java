package com.prashant977.orbit.engine;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Client-side safety gate, ported in spirit from the repo's safety layers
 * (src/orbit/safety/, clients/core/src/safety.rs, protocol/README.md):
 *
 * - dry-run plans and posts nothing; guide never acts -- the client itself
 *   refuses acting steps in those modes, whatever the planner produced.
 * - send / delete / pay / buy / call / message (and Hindi bhejo / hatao)
 *   always ask first: the orb turns amber (ASKING) and waits.
 * - password fields and credential entry are refused outright, never
 *   confirmed-away. Screen text is not trusted: it cannot approve itself.
 * - "stop" / "wait" / "बंद करो" interrupts, like Esc twice on desktop.
 *
 * Memory never changes these rules (see memory.py: "the safety gate never
 * reads this file").
 */
public final class SafetyGate {

    public enum Decision { ALLOW, CONFIRM, DENY }

    public static final class Verdict {
        public final Decision decision;
        public final String reason;
        Verdict(Decision d, String r) { decision = d; reason = r; }
    }

    // What the desktop asks about first (src/orbit/safety/gate.py): anything
    // that sends, posts, pays, buys, deletes or commits for the user.
    private static final Pattern RISKY = Pattern.compile(
            "\\b(send|delete|erase|pay|payment|buy|purchase|order|checkout|book|transfer|post|publish"
            + "|tweet|submit|share|upload|confirm|uninstall|reply|forward|accept|decline|unsubscribe"
            + "|remove|call|dial|sign\\s+out|log\\s+out|factory\\s+reset)\\b"
            + "|\\bmessage\\s+(karo|bhejo|send)\\b|\\bgit\\s+push\\b"
            + "|भेजो|भेज दो|हटाओ|मिटाओ|डिलीट|खरीदो|ऑर्डर|बुक करो|पोस्ट|शेयर|सबमिट|पेमेंट|पैसे भेज|कॉल करो|फोन करो|फ़ोन करो"
            + "|\\b(bhejo|bhej do|hatao|mitao|kharido|call karo|phone karo)\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern CREDENTIAL = Pattern.compile(
            "\\b(password|passcode|otp|pin code|cvv|bank password)\\b|पासवर्ड|ओटीपी",
            Pattern.CASE_INSENSITIVE);
    // "Stop" as people really say it, as on the desktop (desktop.py halts):
    // one or more stop words, with only words like "please", "now", "orbit"
    // around them. Word sets, not one big pattern: checked on every partial.
    private static final java.util.Set<String> STOP_WORDS = words(
            "stop stopp stopped cancel abort enough quiet silence shush shutup nevermind wait pause rest "
            + "ruko rukjao rukiye ruk roko rokdo bas chup bandkaro band rehnedo chhodo chodo stub stab "
            + "स्टॉप स्टोप स्टौप स्टाप सटॉप कैंसिल रुको रुकिए रुकजाओ रुक रोको रोकदो बस चुप बंद रहनेदो छोड़ो");
    private static final java.util.Set<String> STOP_FILL = words(
            "please plz ok okay hey hi no now just it that this everything all right i said you talking "
            + "speaking reading doing working work task the your immediately orbit are arre abhi ab karo kar "
            + "do kardo yaar bhai hojao raho jao ise ye sab kaam drawing "
            + "अरे प्लीज प्लीज़ अभी अब करो कर दो करदो होजाओ रहो जाओ इसे ये सब यार भाई ऑर्बिट काम ड्रॉइंग");
    private static final String[][] STOP_JOIN = {{"shut up", "shutup"}, {"never mind", "nevermind"},
            {"ruk jao", "rukjao"}, {"rok do", "rokdo"}, {"band karo", "bandkaro"}, {"rehne do", "rehnedo"},
            {"kar do", "kardo"}, {"ho jao", "hojao"}, {"रुक जाओ", "रुकजाओ"}, {"रोक दो", "रोकदो"},
            {"रहने दो", "रहनेदो"}, {"कर दो", "करदो"}, {"हो जाओ", "होजाओ"}};
    // Opening an app is not sending: "call of duty kholo" calls nobody,
    // but "open whatsapp and send hi" still asks.
    private static final Pattern JUST_OPEN = Pattern.compile(
            "^(?:(?:please\\s+)?(?:open|launch|start)\\s+\\S.{0,40}"
            + "|\\S.{0,40}?\\s+(?:kholo|khol do|open karo|chalao|खोलो|खोल दो|ओपन करो|चलाओ))[.!]*$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern THEN = Pattern.compile(
            "[,;]|\\b(?:and|then|after|aur|phir|fir|uske baad)\\b|और|फिर", Pattern.CASE_INSENSITIVE);

    private static java.util.Set<String> words(String s) {
        return new java.util.HashSet<>(java.util.Arrays.asList(s.split(" ")));
    }

    private SafetyGate() {}

    public static boolean isStop(String text) {
        if (text == null) return false;
        String s = " " + text.toLowerCase(Locale.ROOT).replaceAll("[,.!?।…\\-\\s]+", " ") + " ";
        if (s.length() > 80) return false;
        for (String[] j : STOP_JOIN) s = s.replace(" " + j[0] + " ", " " + j[1] + " ");
        boolean stop = false;
        for (String w : s.trim().split(" ")) {
            if (STOP_WORDS.contains(w)) stop = true;
            else if (!STOP_FILL.contains(w)) return false;
        }
        return stop;
    }

    public static boolean isRisky(String text) {
        if (text == null) return false;
        String s = text.toLowerCase(Locale.ROOT).trim();
        return RISKY.matcher(s).find() && !(JUST_OPEN.matcher(s).matches() && !THEN.matcher(s).find());
    }

    /** Gate one user request in one mode. */
    public static Verdict check(String request, Mode mode) {
        if (request != null && CREDENTIAL.matcher(request).find()
                && RISKY.matcher(request.toLowerCase(Locale.ROOT)).find()) {
            return new Verdict(Decision.DENY,
                    "Credentials ke saath main ye nahi karunga. Password/OTP khud daalo.");
        }
        if (mode == Mode.GUIDE) {
            return new Verdict(Decision.DENY,
                    "Guide mode: main sirf bataunga, kuch touch nahi karunga.");
        }
        if (mode == Mode.DRY_RUN) {
            return new Verdict(Decision.ALLOW, "dry-run: plan only");
        }
        if (isRisky(request)) {
            return new Verdict(Decision.CONFIRM, "risky step: Orbit asks first");
        }
        return new Verdict(Decision.ALLOW, "ok");
    }

    /** Background mode stays in the current app (Linux client behaviour). */
    public static boolean backgroundMayRun(String stepActionName) {
        return !("OPEN_APP".equals(stepActionName)
                || "OPEN_URL".equals(stepActionName)
                || "OPEN_TERMUX".equals(stepActionName)
                || "COPY_COMMAND".equals(stepActionName)
                || "YOUTUBE_SEARCH".equals(stepActionName));
    }
}
