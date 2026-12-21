package com.prashant977.orbit.engine;

/**
 * Performance budgets (v2.0 architecture): skill parse <50 ms, skill
 * execution <1 s where Android allows, cache instant, tiny Brain
 * 1-3 s target, instant orb acknowledgement. Every task logs
 * heard->route->execute->verify->total against these budgets.
 */
public final class PerformanceBudget {

    private PerformanceBudget() {}

    public static final long SKILL_PARSE_MS = 50;
    public static final long SKILL_EXEC_MS = 1_000;
    public static final long CACHE_MS = 50;
    public static final long BRAIN_MS = 3_000;
    public static final long ACK_MS = 200;

    public static String timingLine(String route, long parseMs,
                                    long planMs, long execMs,
                                    long totalMs) {
        return "Timing: heard→route (" + route + ") parse=" + parseMs
                + "ms plan=" + planMs + "ms execute+verify=" + execMs
                + "ms total=" + totalMs + "ms · budget: "
                + verdict(route, parseMs, planMs, execMs);
    }

    public static String verdict(String route, long parseMs,
                                 long planMs, long execMs) {
        String r = route == null ? "" : route.toLowerCase(java.util.Locale.ROOT);
        if (r.contains("skill")) {
            return parseMs <= SKILL_PARSE_MS && execMs <= SKILL_EXEC_MS
                    ? "within skill budget ✓"
                    : "skill over budget (parse<50ms, exec<1s target)";
        }
        if (r.contains("cache")) {
            return planMs <= CACHE_MS ? "cache instant ✓"
                    : "cache over budget";
        }
        if (r.contains("ai") || r.contains("brain")) {
            return planMs <= BRAIN_MS ? "within Brain 1-3s target ✓"
                    : "Brain over 3s target — smaller model/warmup check karo";
        }
        return "—";
    }
}
