package com.prashant977.orbit.engine;

import java.util.Locale;

/**
 * Vosk wake grammar + result parsing (v2.1). Pure Java, unit-tested.
 *
 * The wake recognizer is grammar-constrained: it can only hear the
 * wake phrases (plus [unk] for everything else), which is what makes
 * offline keyword spotting reliable where the free-form
 * SpeechRecognizer loop failed on-device (error=7 no-match loops,
 * 0 detections). Trailing commands are NOT taken from the grammar
 * result; wake starts the session and the session recognizer hears
 * the command, exactly like a bare "Hey Orbit".
 */
public final class VoskWakeGrammar {

    private VoskWakeGrammar() {}

    public static final String MODEL_EN_IN = "vosk-model-small-en-in-0.4";
    public static final String MODEL_HI = "vosk-model-small-hi-0.22";

    /** Grammar JSON for Recognizer(model, rate, grammar). */
    public static String grammarJson(String modelId) {
        if (MODEL_HI.equals(modelId)) {
            return "[\"ऑर्बिट\", \"हे ऑर्बिट\", \"हैलो ऑर्बिट\", \"हेलो ऑर्बिट\","
                    + " \"हाय ऑर्बिट\", \"ऑर्बिट सुनो\", \"ऑर्बिट जी\","
                    + " \"ओर्बिट\", \"ओरबिट\", \"आरबिट\","
                    + " \"सुनना बंद\", \"[unk]\"]";
        }
        // Misrecognition alternatives are in the grammar itself: with
        // exact-only grammar an Indian/Hinglish "Orbit" that Vosk hears
        // as "or bit" could only become [unk] and never wake (v2.4).
        return "[\"orbit\", \"hey orbit\", \"hello orbit\", \"hi orbit\","
                + " \"orbit suno\", \"orbit ji\", \"hey orbit ji\","
                + " \"hello orbit ji\", \"hi orbit ji\","
                + " \"or bit\", \"hey or bit\", \"hello or bit\","
                + " \"hi or bit\", \"or bit suno\","
                + " \"stop listening\", \"[unk]\"]";
    }

    /** Extract "partial" or "text" value from a Vosk JSON result. */
    public static String extractText(String voskJson) {
        if (voskJson == null) return "";
        String value = jsonString(voskJson, "partial");
        if (value.isEmpty()) value = jsonString(voskJson, "text");
        return value.trim().replaceAll("\\s+", " ");
    }

    private static String jsonString(String json, String key) {
        String needle = "\"" + key + "\"";
        int at = json.indexOf(needle);
        if (at < 0) return "";
        int colon = json.indexOf(':', at + needle.length());
        if (colon < 0) return "";
        int open = json.indexOf('"', colon);
        if (open < 0) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = open + 1; i < json.length(); i++) {
            char c = json.charAt(i);
            if (c == '\\' && i + 1 < json.length()) {
                char next = json.charAt(++i);
                if (next == 'u' && i + 4 < json.length()) {
                    try {
                        sb.append((char) Integer.parseInt(
                                json.substring(i + 1, i + 5), 16));
                        i += 4;
                    } catch (NumberFormatException e) {
                        sb.append(next);
                    }
                } else {
                    sb.append(next);
                }
            } else if (c == '"') {
                break;
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    /**
     * True when a grammar result is a wake phrase or a known
     * misrecognition of one. Sensitivity/confidence gating lives in
     * WakeCalibration + VoskWakeEngine; fragments never wake.
     */
    public static boolean isWakeText(String text) {
        return WakeCalibration.score(text, -1) >= 74;
    }

    /** Average word confidence from a Vosk result, -1 when absent. */
    public static double extractConfidence(String voskJson) {
        if (voskJson == null) return -1;
        double sum = 0;
        int count = 0;
        int at = 0;
        while (true) {
            int key = voskJson.indexOf("\"conf\"", at);
            if (key < 0) break;
            int colon = voskJson.indexOf(':', key);
            if (colon < 0) break;
            int i = colon + 1;
            while (i < voskJson.length()
                    && Character.isWhitespace(voskJson.charAt(i))) i++;
            int j = i;
            while (j < voskJson.length()
                    && "-+0123456789.eE".indexOf(voskJson.charAt(j)) >= 0) j++;
            try {
                sum += Double.parseDouble(voskJson.substring(i, j));
                count++;
            } catch (Exception ignored) {}
            at = Math.max(j, key + 6);
        }
        return count == 0 ? -1 : sum / count;
    }

    public static boolean isStopText(String text) {
        if (text == null) return false;
        String t = text.trim().toLowerCase(Locale.ROOT);
        return t.equals("stop listening") || t.equals("सुनना बंद")
                || WakePhrase.isStopListening(t);
    }
}
