package com.prashant977.orbit.engine;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Wake-phrase matching (v1.1, extracted from WakeWordService).
 *
 * Broadened after on-device evidence: Always Listening ON, hi-IN cycle,
 * detections 0, restarts 78, last error no-match — the recognizer was
 * cycling but "Hey Orbit" never matched. English wake words heard by a
 * Hindi recognizer (and vice versa) come back mangled, so accept the
 * common mishearings: or bit / orbat / orbed / arbit / a orbit /
 * hello orbit ji / ऑर्बिट सुनो / हे ऑर्बिट, with optional punctuation.
 *
 * A bare "orbit" buried mid-sentence ("orbit mechanics samjhao") is
 * still NOT a wake call; a strong phrase (hello/hey/hi/suno/ji) is.
 * Pure Java, unit-tested.
 */
public final class WakePhrase {

    private WakePhrase() {}

    private static final String ORBIT_WORD =
            "(?:orbitji|orbit\\s+ji|orbit|or\\s*bit|orbet|orbat|orbed|arbit"
            + "|a\\s+orbit|our\\s+bit|orb\\s*it)";
    private static final Pattern WAKE = Pattern.compile(
            "(?i)(?:^|\\b)(?:(?:hello|hey|hi|hallo|helo|ae|oye)\\s+)?"
            + ORBIT_WORD
            + "(?:\\s+(?:suno|sunno|please|ji))?\\b[,.!\\- ]*(.*)$");
    private static final Pattern WAKE_HINDI = Pattern.compile(
            "(?:हैलो\\s+|हेलो\\s+|हे\\s+|हाय\\s+)?"
            + "(?:ऑर्बिट|ओरबिट|आरबिट|ऑरबिट|ऑर्बिटजी|ओर्बिट)"
            + "(?:\\s+(?:सुनो|सुन्नो|जी))?[,.!\\- ]*(.*)$");

    /**
     * The command after the wake phrase, "" for wake-only, null for no
     * wake. "Hey Orbit open YouTube" -> "open YouTube".
     */
    public static String wakeCommand(String heard) {
        if (heard == null) return null;
        String text = heard.trim().replaceAll("\\s+", " ");
        if (text.isEmpty()) return null;
        Matcher m = WAKE.matcher(text);
        if (m.find()) {
            String before = text.substring(0, m.start()).trim();
            String phrase = m.group().toLowerCase(Locale.ROOT);
            boolean strong = phrase.contains("hello") || phrase.contains("hey")
                    || phrase.contains("hi") || phrase.contains("hallo")
                    || phrase.contains("helo") || phrase.contains("suno")
                    || phrase.contains("sunno") || phrase.contains("ji")
                    || phrase.contains("oye");
            if (!before.isEmpty() && !strong) return null;
            return cleanRest(m.group(1));
        }
        Matcher h = WAKE_HINDI.matcher(text);
        if (h.find()) return cleanRest(h.group(1));
        return null;
    }

    public static boolean isWake(String heard) {
        return wakeCommand(heard) != null;
    }

    /** Bare wake only ("Orbit", "Hey Orbit", "ऑर्बिट"): greet + listen.
     *  Never queue a task, never call AI/bridge (v2.3 trace fix). */
    public static boolean isBareWake(String heard) {
        String rest = wakeCommand(heard);
        return rest != null && rest.isEmpty();
    }

    /** "stop listening" family: pause Always Listening instantly. */
    public static boolean isStopListening(String heard) {
        if (heard == null) return false;
        String t = heard.trim().toLowerCase(Locale.ROOT);
        return t.equals("band karo") || t.equals("suno mat")
                || t.contains("stop listening")
                || t.contains("sunna band")
                || t.contains("suna band")
                || t.contains("listening band")
                || t.contains("सुनना बंद");
    }

    private static String cleanRest(String rest) {
        if (rest == null) return "";
        return rest.replaceAll("^[,.!\\- ]+", "").trim();
    }
}
