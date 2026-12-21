package com.prashant977.orbit.engine;

import com.prashant977.orbit.CommandPlanner;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** Cache of validated plans originally produced by the local AI (v1.0). */
public final class PlanCache {
    private static final int MAX = 64;
    private static final LinkedHashMap<String, AiPlanner.AiResult> CACHE =
            new LinkedHashMap<String, AiPlanner.AiResult>(16, 0.75f, true) {
                @Override protected boolean removeEldestEntry(
                        Map.Entry<String, AiPlanner.AiResult> e) {
                    return size() > MAX;
                }
            };
    private static long hits;
    private static long misses;

    private PlanCache() {}

    public static String key(String command, String contextSignature, Mode mode) {
        return normalize(command) + "|" + (mode == null ? "" : mode.wireName)
                + "|" + normalize(contextSignature);
    }

    static String normalize(String s) {
        if (s == null) return "";
        return s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9\\u0900-\\u097f]+", " ")
                .trim().replaceAll("\\s+", " ");
    }

    /** Never cache risky, personal, or credential-like commands/plans. */
    public static boolean cacheable(String command, CommandPlanner.Plan plan) {
        if (command == null || plan == null || plan.steps.isEmpty() || plan.risky) return false;
        String c = command.toLowerCase(Locale.ROOT);
        if (SafetyGate.isRisky(command)) return false;
        if (c.matches(".*\\d{5,}.*")) return false;
        String[] banned = {"password", "otp", "pin", "bank", "pay", "payment",
                "message", "whatsapp par bhejo", "call karo", "delete", "hatao",
                "mera naam", "my name", "address", "email"};
        for (String b : banned) if (c.contains(b)) return false;
        for (CommandPlanner.Step s : plan.steps) {
            if (SafetyGate.isRisky(s.argument + " " + s.describe)) return false;
        }
        return true;
    }

    public static synchronized AiPlanner.AiResult get(String key) {
        AiPlanner.AiResult r = CACHE.get(key);
        if (r == null) { misses++; return null; }
        hits++;
        return copy(r);
    }

    public static synchronized void put(String key, String command,
                                        AiPlanner.AiResult result) {
        if (key == null || result == null || !cacheable(command, result.plan)) return;
        CACHE.put(key, copy(result));
    }

    private static AiPlanner.AiResult copy(AiPlanner.AiResult r) {
        CommandPlanner.Plan p = new CommandPlanner.Plan(r.plan.original, r.plan.risky);
        p.steps.addAll(r.plan.steps);
        return new AiPlanner.AiResult(r.answer, p);
    }

    public static synchronized void clear() { CACHE.clear(); hits = 0; misses = 0; }
    public static synchronized int size() { return CACHE.size(); }
    public static synchronized long hits() { return hits; }
    public static synchronized long misses() { return misses; }
    public static synchronized String stats() {
        long total = hits + misses;
        long pct = total == 0 ? 0 : hits * 100 / total;
        return "AI plan cache: " + CACHE.size() + " plans, hits=" + hits
                + " misses=" + misses + " (" + pct + "% hit rate)";
    }
}
