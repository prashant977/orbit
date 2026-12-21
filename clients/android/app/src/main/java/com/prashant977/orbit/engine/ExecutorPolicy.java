package com.prashant977.orbit.engine;

import com.prashant977.orbit.CommandPlanner;

/**
 * Execution layer policy (v2.0): Android APIs / deep links first,
 * Accessibility tap/type/scroll second. Classifies each action so the
 * executor, diagnostics and sandbox tests agree on the mechanism and
 * on whether Accessibility is required.
 */
public final class ExecutorPolicy {

    private ExecutorPolicy() {}

    public enum Mechanism { ANDROID_API, DEEP_LINK, ACCESSIBILITY, INTENT }

    public static Mechanism mechanism(CommandPlanner.Action action) {
        if (action == null) return Mechanism.ACCESSIBILITY;
        switch (action) {
            case VOLUME_UP: case VOLUME_DOWN: case SET_VOLUME:
            case MUTE: case UNMUTE: case TORCH_ON: case TORCH_OFF:
            case SET_BRIGHTNESS: case MEDIA_PLAY: case MEDIA_PAUSE:
            case MEDIA_NEXT: case MEDIA_PREVIOUS:
                return Mechanism.ANDROID_API;
            case YOUTUBE_SEARCH: case OPEN_URL: case OPEN_APP:
            case OPEN_TERMUX:
                return Mechanism.DEEP_LINK;
            case SET_TIMER: case SET_ALARM: case CALL_CONTACT:
            case OPEN_EMAIL: case COMPOSE_EMAIL: case WHATSAPP_MESSAGE:
            case OPEN_SETTINGS:
            case COPY_COMMAND:
                return Mechanism.INTENT;
            default:
                return Mechanism.ACCESSIBILITY;
        }
    }

    public static boolean needsAccessibility(CommandPlanner.Plan plan) {
        if (plan == null) return false;
        for (CommandPlanner.Step step : plan.steps) {
            if (mechanism(step.action) == Mechanism.ACCESSIBILITY) {
                return true;
            }
        }
        return false;
    }

    public static String describe(CommandPlanner.Plan plan) {
        if (plan == null || plan.steps.isEmpty()) return "no steps";
        StringBuilder sb = new StringBuilder();
        for (CommandPlanner.Step step : plan.steps) {
            if (sb.length() > 0) sb.append(", ");
            sb.append(step.action).append('[')
                    .append(mechanism(step.action)).append(']');
        }
        return sb.toString();
    }
}
