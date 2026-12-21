package com.prashant977.orbit.engine;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Wake scoring, sensitivity and heard-phrase history (v2.4). Pure Java. */
public final class WakeCalibration {
    private WakeCalibration() {}

    public static int clampSensitivity(int value) {
        return Math.max(0, Math.min(100, value));
    }

    /** Higher sensitivity lowers the score needed to wake. */
    public static int thresholdFor(int sensitivity) {
        int s = clampSensitivity(sensitivity);
        return Math.round(95f - s * 0.45f); // 20->86, 50->73, 70->64, 100->50
    }

    public static String normalize(String text) {
        if (text == null) return "";
        return text.trim().toLowerCase(Locale.ROOT)
                .replace("[unk]", " ")
                .replaceAll("[,.!\\-]", " ")
                .replaceAll("\\s+", " ").trim();
    }

    public static boolean isBareOrbit(String text) {
        String t = normalize(text);
        return t.equals("orbit") || t.equals("or bit") || t.equals("orbet")
                || t.equals("orbat") || t.equals("arbit")
                || t.equals("ऑर्बिट") || t.equals("ओर्बिट")
                || t.equals("ओरबिट") || t.equals("आरबिट");
    }

    /**
     * Score 0..100. Confidence is Vosk average word confidence 0..1,
     * or negative when unavailable (partials usually have none).
     */
    public static int score(String text, double confidence) {
        String t = normalize(text);
        int base;
        if (t.isEmpty()) base = 0;
        else if (t.equals("hey orbit") || t.equals("hello orbit")
                || t.equals("hi orbit") || t.equals("orbit suno")
                || t.equals("हे ऑर्बिट") || t.equals("हैलो ऑर्बिट")
                || t.equals("हेलो ऑर्बिट") || t.equals("हाय ऑर्बिट")
                || t.equals("ऑर्बिट सुनो")) base = 100;
        else if (t.equals("hey orbit ji") || t.equals("hello orbit ji")
                || t.equals("hi orbit ji") || t.equals("orbit ji")
                || t.equals("ऑर्बिट जी")) base = 96;
        else if (t.equals("orbit")) base = 92;
        else if (t.equals("ऑर्बिट")) base = 92;
        else if (t.equals("hey or bit") || t.equals("hello or bit")
                || t.equals("hi or bit") || t.equals("hey orbet")
                || t.equals("hello orbet") || t.equals("hey orbat")
                || t.equals("hello orbat") || t.equals("hey arbit")
                || t.equals("or bit suno")) base = 84;
        else if (t.equals("or bit") || t.equals("orbet")
                || t.equals("orbat") || t.equals("arbit")
                || t.equals("ओर्बिट") || t.equals("ओरबिट")
                || t.equals("आरबिट")) base = 74;
        else if (t.equals("hey") || t.equals("hello") || t.equals("hi")
                || t.equals("orb") || t.equals("or")) base = 35;
        else if (WakePhrase.isBareWake(t)) base = 88;
        else base = 0;
        if (base == 0 || confidence < 0) return base;
        double c = Math.max(0, Math.min(1, confidence));
        return (int) Math.round(base * 0.72 + c * 100 * 0.28);
    }

    public static boolean shouldWake(String text, int score,
                                     int sensitivity,
                                     boolean requirePhrase) {
        if (score < thresholdFor(sensitivity)) return false;
        if (requirePhrase && isBareOrbit(text)) return false;
        return score > 0;
    }

    /** Last-10 heard phrases, newest first, for calibration UI. */
    public static final class History {
        private final ArrayDeque<String> entries = new ArrayDeque<>();

        public synchronized void add(String text, int score,
                                     double confidence, boolean endpoint,
                                     boolean woke) {
            String clean = normalize(text);
            if (clean.isEmpty()) return;
            String entry = "\"" + clean + "\" score=" + score
                    + (confidence >= 0
                            ? " conf=" + Math.round(confidence * 100) + "%"
                            : " conf=—")
                    + (endpoint ? " final" : " partial")
                    + (woke ? " WAKE ✓" : "");
            if (!entries.isEmpty() && entries.peekFirst().equals(entry)) return;
            entries.addFirst(entry);
            while (entries.size() > 10) entries.removeLast();
        }

        public synchronized List<String> snapshot() {
            return new ArrayList<>(entries);
        }

        public synchronized String format() {
            if (entries.isEmpty()) return "Last heard phrases: —";
            StringBuilder sb = new StringBuilder("Last heard phrases:");
            for (String e : entries) sb.append("\n• ").append(e);
            return sb.toString();
        }

        public synchronized void clear() { entries.clear(); }
    }
}
