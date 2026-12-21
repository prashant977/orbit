package com.prashant977.orbit.engine;

/**
 * Heard-command route decision (v1.1), extracted so sandbox tests
 * exercise the exact decision MainActivity logs/uses:
 * skill (instant) -> AI plan cache -> tiny AI planner -> rule fallback
 * -> direct answer/clarifying question. Never silence.
 */
public final class DispatchRouter {

    public enum Route {
        SKILL, AI_CACHE, TINY_AI, RULE_FALLBACK, DIRECT_ANSWER
    }

    private DispatchRouter() {}

    public static Route decide(boolean fastMode, boolean aiEnabled,
                               boolean instant, boolean hasPlan,
                               boolean skillMatched, boolean cacheHit) {
        if (fastMode && skillMatched && hasPlan) return Route.SKILL;
        if (!hasPlan) return Route.DIRECT_ANSWER;
        if (aiEnabled && !instant) {
            return cacheHit && fastMode ? Route.AI_CACHE : Route.TINY_AI;
        }
        if (instant) return Route.SKILL;
        return Route.RULE_FALLBACK;
    }

    public static String label(Route route) {
        switch (route) {
            case SKILL: return "Skill (instant)";
            case AI_CACHE: return "AI plan cache";
            case TINY_AI: return "Local AI planner (tiny brain)";
            case RULE_FALLBACK: return "Rule fallback";
            default: return "Direct answer / clarifying question";
        }
    }
}
