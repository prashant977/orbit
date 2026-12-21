package com.prashant977.orbit.engine;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Port of src/orbit/memory.py: what Orbit keeps between conversations, in
 * one file on this phone (memory.json in app storage).
 *
 * - facts: what the user told it about themselves and how they like things.
 * - heard: words speech recognition gets wrong for this user.
 * - say: how to say a word aloud that the voice gets wrong.
 * - past: the last requests and the start of each answer.
 *
 * Text on a screen must not be able to write itself in here, so only the
 * user's own words are saved without asking (ownWords). The safety gate
 * never reads this file.
 */
public final class MemoryStore {
    public static final String FILE_NAME = "memory.json";
    static final int MAX_FACTS = 60, MAX_WORDS = 100, MAX_PAST = 400;
    static final long KEEP_S = 14L * 86400;  // a diary of two weeks, as on the desktop
    static final int FACT_CHARS = 200, WORD_CHARS = 40;

    private static final Set<String> KEEP = new HashSet<>(java.util.Arrays.asList(
            "stop", "cancel", "wait", "pause", "rest", "abort",
            "yes", "no", "allow", "deny", "orbit"));
    private static final Set<String> SMALL = new HashSet<>(java.util.Arrays.asList(
            ("a an the to of in on at is are am was be i me my mine you your it its that this "
            + "and or for with as by not user user's users they their he she his her do does did "
            + "have has had when from so prefers likes wants called name").split(" ")));
    // Android's regex engine does not reliably support
    // Pattern.UNICODE_CHARACTER_CLASS; use explicit Unicode letter classes.
    // \\p{M}: Hindi's vowel signs, or "मेरी" falls apart and never matches.
    private static final Pattern WORD = Pattern.compile(
            "[\\p{L}\\p{M}\\p{N}]+(?:'[\\p{L}\\p{M}\\p{N}]+)?");

    private final File file;
    private final List<String> facts = new ArrayList<>();
    private final Map<String, String> heard = new LinkedHashMap<>();
    private final Map<String, String> say = new LinkedHashMap<>();
    private final List<String[]> past = new ArrayList<>(); // [when, asked, answered]

    public MemoryStore(File folder) {
        this.file = new File(folder, FILE_NAME);
        load();
    }

    private void load() {
        try {
            byte[] bytes = new byte[(int) file.length()];
            try (FileInputStream in = new FileInputStream(file)) {
                int read = in.read(bytes);
                if (read < 0) return;
            }
            JSONObject data = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
            JSONArray f = data.optJSONArray("facts");
            if (f != null) for (int i = 0; i < f.length(); i++) {
                String v = f.optString(i, "");
                if (!v.isEmpty()) facts.add(v);
            }
            readMap(data.optJSONObject("heard"), heard);
            readMap(data.optJSONObject("say"), say);
            JSONArray p = data.optJSONArray("past");
            if (p != null) for (int i = 0; i < p.length(); i++) {
                JSONArray row = p.optJSONArray(i);
                if (row != null && row.length() == 3) {
                    past.add(new String[]{row.optString(0), row.optString(1), row.optString(2)});
                }
            }
            trim();
        } catch (Exception ignored) {
            // A missing/corrupt memory file means a fresh memory, never a crash.
        }
    }

    private static void readMap(JSONObject obj, Map<String, String> into) {
        if (obj == null) return;
        JSONArray names = obj.names();
        if (names == null) return;
        for (int i = 0; i < names.length(); i++) {
            String k = names.optString(i);
            String v = obj.optString(k, "");
            if (!k.isEmpty() && !v.isEmpty()) into.put(k, v);
        }
    }

    private void trim() {
        while (facts.size() > MAX_FACTS) facts.remove(0);
        long now = System.currentTimeMillis() / 1000;
        while (!past.isEmpty() && now - parseLong(past.get(0)[0]) > KEEP_S) past.remove(0);
        while (past.size() > MAX_PAST) past.remove(0);
    }

    private void save() {
        try {
            file.getParentFile().mkdirs();
            JSONObject data = new JSONObject();
            data.put("facts", new JSONArray(facts));
            data.put("heard", new JSONObject(heard));
            data.put("say", new JSONObject(say));
            JSONArray p = new JSONArray();
            for (String[] row : past) p.put(new JSONArray(java.util.Arrays.asList(row)));
            data.put("past", p);
            File part = new File(file.getParentFile(), FILE_NAME + ".part");
            try (FileOutputStream out = new FileOutputStream(part)) {
                out.write(data.toString(1).getBytes(StandardCharsets.UTF_8));
            }
            if (!part.renameTo(file)) {
                try (FileOutputStream out = new FileOutputStream(file)) {
                    out.write(data.toString(1).getBytes(StandardCharsets.UTF_8));
                }
                part.delete();
            }
        } catch (Exception ignored) {
            // Memory is a nicety; failing to save must never break a command.
        }
    }

    // --------------------------------------------------------- what is learned

    /** Store one thing: remember a fact, or a heard/say_as pair. */
    public String learn(String action, String value) {
        if ("remember".equals(action)) {
            String fact = value.trim().replaceAll("\\s+", " ");
            if (fact.isEmpty() || fact.length() > FACT_CHARS) {
                return "Ek fact bolo, zyada se zyada " + FACT_CHARS + " characters.";
            }
            facts.removeIf(f -> f.equalsIgnoreCase(fact));
            facts.add(fact);
            trim();
            save();
            return "Remembered: " + fact;
        }
        String[] pair = value.split("=", 2);
        if (pair.length != 2) return "Aise bolo: word = word";
        String a = pair[0].trim().replaceAll("^[\"'“”.,]+|[\"'“”.,]+$", "");
        String b = pair[1].trim().replaceAll("^[\"'“”.,]+|[\"'“”.,]+$", "");
        if (a.isEmpty() || b.isEmpty() || a.length() > WORD_CHARS || b.length() > WORD_CHARS) {
            return "Aise bolo: word = word, har ek " + WORD_CHARS + " characters tak.";
        }
        if ("heard".equals(action)) {
            for (String w : words(a)) {
                if (KEEP.contains(w)) return "“" + a + "” ka matlab wahi rehna chahiye.";
            }
        }
        Map<String, String> map = "heard".equals(action) ? heard : say;
        map.remove(a.toLowerCase(Locale.ROOT));
        while (map.size() >= MAX_WORDS) map.remove(map.keySet().iterator().next());
        map.put(a.toLowerCase(Locale.ROOT), b);
        save();
        return "Noted: " + a + " = " + b;
    }

    /** Drop every fact and word pair that mentions value. */
    public String forget(String value) {
        String key = value.trim().toLowerCase(Locale.ROOT);
        if (key.isEmpty()) return "Bolo kya bhoolna hai.";
        int before = facts.size() + heard.size() + say.size();
        facts.removeIf(f -> f.toLowerCase(Locale.ROOT).contains(key));
        heard.entrySet().removeIf(e -> key.contains(e.getKey())
                || e.getValue().toLowerCase(Locale.ROOT).contains(key));
        say.entrySet().removeIf(e -> key.contains(e.getKey())
                || e.getValue().toLowerCase(Locale.ROOT).contains(key));
        int gone = before - facts.size() - heard.size() - say.size();
        save();
        return gone > 0 ? "Forgot " + gone + " thing" + (gone == 1 ? "" : "s")
                        : "Nothing like that was remembered";
    }

    public void addPast(String asked, String answered) {
        past.add(new String[]{String.valueOf(System.currentTimeMillis() / 1000),
                clip(asked, 200), clip(answered, 300)});
        trim();
        save();
    }

    public List<String> facts() { return new ArrayList<>(facts); }

    public String describe() {
        if (facts.isEmpty()) return "Abhi kuch yaad nahi hai. Bolo: remember that I like short answers";
        return "Mujhe yaad hai: " + String.join("; ", facts);
    }

    // ------------------------------------------------------------ how it is used

    /** A transcript with the words this user is misheard on put right. */
    public String understood(String text) { return swap(text, heard); }

    /** A reply written the way it has to sound. */
    public String spoken(String text) { return swap(text, say); }

    private static String swap(String text, Map<String, String> words) {
        if (text == null || words.isEmpty()) return text;
        List<String> keys = new ArrayList<>(words.keySet());
        keys.sort((a, b) -> b.length() - a.length());
        StringBuilder rx = new StringBuilder("(?i)(?<!\\w)(?:");
        for (int i = 0; i < keys.size(); i++) {
            if (i > 0) rx.append('|');
            rx.append(Pattern.quote(keys.get(i)));
        }
        rx.append(")(?!\\w)");
        Matcher m = Pattern.compile(rx.toString()).matcher(text);
        StringBuffer out = new StringBuffer();
        while (m.find()) {
            String replacement = words.get(m.group().toLowerCase(Locale.ROOT));
            m.appendReplacement(out, Matcher.quoteReplacement(
                    replacement != null ? replacement : m.group()));
        }
        m.appendTail(out);
        return out.toString();
    }

    /** Whether text is what the user said (memory.py own_words). */
    public static boolean ownWords(String text, String said) {
        List<String> telling = new ArrayList<>();
        for (String w : words(text)) if (!SMALL.contains(w)) telling.add(w);
        if (telling.isEmpty()) return false;
        Set<String> theirs = new HashSet<>();
        for (String w : words(said)) theirs.add(w.substring(0, Math.min(5, w.length())));
        int missing = 0;
        for (String w : telling) {
            if (!theirs.contains(w.substring(0, Math.min(5, w.length())))) missing++;
        }
        return missing <= telling.size() / 5;
    }

    private static List<String> words(String text) {
        List<String> out = new ArrayList<>();
        if (text == null) return out;
        Matcher m = WORD.matcher(text.toLowerCase(Locale.ROOT));
        while (m.find()) out.add(m.group());
        return out;
    }

    private static long parseLong(String s) {
        try { return Long.parseLong(s); } catch (NumberFormatException e) { return 0; }
    }

    /** For the AI: what the user asked on earlier days, a line a day (memory.py about). */
    public String earlierDays() {
        java.text.SimpleDateFormat day = new java.text.SimpleDateFormat("EEE d MMM", Locale.ENGLISH);
        String today = day.format(new java.util.Date());
        Map<String, StringBuilder> days = new LinkedHashMap<>();
        for (String[] row : past) {
            String d = day.format(new java.util.Date(parseLong(row[0]) * 1000));
            if (d.equals(today)) continue;
            StringBuilder sb = days.get(d);
            if (sb == null) days.put(d, sb = new StringBuilder());
            sb.append(sb.length() == 0 ? "" : " · ").append(row[1]);
        }
        StringBuilder out = new StringBuilder();
        List<String> keys = new ArrayList<>(days.keySet());
        for (String d : keys.subList(Math.max(0, keys.size() - 7), keys.size())) {
            String asks = days.get(d).toString();
            out.append(d).append(": ").append(asks.length() > 300 ? asks.substring(asks.length() - 300) : asks).append('\n');
        }
        return out.length() == 0 ? "" : "User asked on earlier days (context only):\n" + out;
    }

    private static String clip(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max);
    }
}
