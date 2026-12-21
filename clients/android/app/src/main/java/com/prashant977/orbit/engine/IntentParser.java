package com.prashant977.orbit.engine;

import com.prashant977.orbit.CommandPlanner;
import java.util.Locale;

/**
 * Understanding layer (v2.0 architecture): fast intent + slots parser
 * with confidence. Runs in well under the 50 ms budget; high-confidence
 * intents route to instant skills, low confidence escalates to the
 * tiny Brain instead of guessing.
 */
public final class IntentParser {

    private IntentParser() {}

    public static final class Parsed {
        public final String command;
        public final String kind;       // volume/search/open/media/...
        public final String app;        // slot: app name or ""
        public final String query;      // slot: search query or ""
        public final String amount;     // slot: percent/minutes or ""
        public final double confidence; // 0..1
        public final CommandPlanner.Plan skillPlan; // null if no skill
        public final long parseMs;

        Parsed(String command, String kind, String app, String query,
               String amount, double confidence,
               CommandPlanner.Plan skillPlan, long parseMs) {
            this.command = command;
            this.kind = kind;
            this.app = app;
            this.query = query;
            this.amount = amount;
            this.confidence = confidence;
            this.skillPlan = skillPlan;
            this.parseMs = parseMs;
        }

        public boolean confident() { return confidence >= 0.75; }

        public String describe() {
            return "intent=" + kind
                    + " conf=" + String.format(Locale.ROOT, "%.2f", confidence)
                    + (app.isEmpty() ? "" : " app=" + app)
                    + (query.isEmpty() ? "" : " query=\"" + query + "\"")
                    + (amount.isEmpty() ? "" : " amount=" + amount)
                    + " parse=" + parseMs + "ms";
        }
    }

    public static Parsed parse(String raw) {
        long started = System.nanoTime();
        String command = raw == null ? "" : raw.trim();
        String low = command.toLowerCase(Locale.ROOT);
        CommandPlanner.Plan skill = SkillRouter.match(command);
        String kind = "unknown";
        String app = "";
        String query = "";
        String amount = "";
        double confidence = 0.30;

        if (skill != null && !skill.steps.isEmpty()) {
            CommandPlanner.Step first = skill.steps.get(0);
            switch (first.action) {
                case VOLUME_UP: case VOLUME_DOWN: case SET_VOLUME:
                case MUTE: case UNMUTE:
                    kind = "volume"; amount = first.argument;
                    confidence = 0.97; break;
                case YOUTUBE_SEARCH:
                    kind = "search"; app = "youtube";
                    query = first.argument; confidence = 0.96; break;
                case SEARCH_IN_APP:
                    kind = "search"; query = first.argument;
                    confidence = 0.88; break;
                case OPEN_APP:
                    kind = "open_app"; app = first.argument;
                    confidence = 0.95; break;
                case MEDIA_PLAY: case MEDIA_PAUSE: case MEDIA_NEXT:
                case MEDIA_PREVIOUS:
                    kind = "media"; confidence = 0.94; break;
                case TORCH_ON: case TORCH_OFF:
                    kind = "torch"; confidence = 0.96; break;
                case SET_TIMER: case SET_ALARM:
                    kind = "timer_alarm"; amount = first.argument;
                    confidence = 0.92; break;
                case OPEN_EMAIL: case COMPOSE_EMAIL:
                    kind = "email"; query = first.argument;
                    confidence = 0.90; break;
                case WHATSAPP_MESSAGE:
                    kind = "whatsapp_message"; query = first.argument;
                    confidence = 0.90; break;
                case POINT_OUT:
                    kind = "point_out"; query = first.argument;
                    confidence = 0.88; break;
                case OPEN_SETTINGS:
                    kind = "settings"; app = first.argument;
                    confidence = 0.92; break;
                case CALL_CONTACT:
                    kind = "call"; query = first.argument;
                    confidence = 0.85; break;
                case SCROLL_DOWN: case SCROLL_UP:
                    kind = "scroll"; confidence = 0.94; break;
                case BACK: case HOME: case RECENTS: case NOTIFICATIONS:
                case QUICK_SETTINGS:
                    kind = "navigation"; confidence = 0.95; break;
                case READ_SCREEN:
                    kind = "read_screen"; confidence = 0.93; break;
                default:
                    kind = first.action.name().toLowerCase(Locale.ROOT);
                    confidence = 0.80; break;
            }
        } else if (low.contains("kyun") || low.contains("why")
                || low.contains("samjhao") || low.contains("explain")
                || low.endsWith("?")) {
            kind = "question";
            confidence = 0.65; // Brain answers, not a skill
        } else if (low.length() > 80) {
            kind = "complex";
            confidence = 0.40;
        }
        long parseMs = Math.max(0,
                (System.nanoTime() - started) / 1_000_000L);
        return new Parsed(command, kind, app, query, amount,
                confidence, skill, parseMs);
    }
}
