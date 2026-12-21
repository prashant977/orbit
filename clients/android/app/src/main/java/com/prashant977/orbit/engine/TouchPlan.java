package com.prashant977.orbit.engine;

import java.util.Locale;

/**
 * Planned touch event (v2.4). Coordinates are normalized 0..1000 so a
 * Claude/local plan is resolution-independent; target label, when
 * present, is preferred and resolved to live element bounds.
 * Pure Java, unit-tested.
 */
public final class TouchPlan {
    public enum Kind { TAP, LONG_PRESS, SWIPE, DRAG, SCROLL, POINT }

    public final Kind kind;
    public final String target;
    public final int x, y, x2, y2;
    public final long durationMs;
    public final String expect;
    public final long timeoutMs;

    public TouchPlan(Kind kind, String target, int x, int y,
                     int x2, int y2, long durationMs,
                     String expect, long timeoutMs) {
        this.kind = kind == null ? Kind.TAP : kind;
        this.target = clean(target);
        this.x = clampCoord(x);
        this.y = clampCoord(y);
        this.x2 = clampCoord(x2);
        this.y2 = clampCoord(y2);
        this.durationMs = Math.max(40, Math.min(3000, durationMs));
        this.expect = normalizeExpect(expect);
        this.timeoutMs = Math.max(500, Math.min(15000, timeoutMs));
    }

    public boolean hasCoords() { return x > 0 || y > 0; }
    public boolean hasEndCoords() { return x2 > 0 || y2 > 0; }
    public boolean isRiskyTarget() {
        String t = target.toLowerCase(Locale.ROOT);
        return t.contains("send") || t.contains("delete")
                || t.contains("pay") || t.contains("buy")
                || t.contains("call") || t.contains("bhejo")
                || t.contains("hatao") || t.contains("kharido");
    }

    public String describe() {
        StringBuilder sb = new StringBuilder("Cursor ");
        sb.append(kind.name().toLowerCase(Locale.ROOT).replace('_', '-'));
        if (!target.isEmpty()) sb.append(" \"").append(target).append('"');
        if (hasCoords()) sb.append(" @").append(x).append(',').append(y);
        if (hasEndCoords()) sb.append("→").append(x2).append(',').append(y2);
        sb.append(" · wait ").append(expect)
                .append(" ≤").append(timeoutMs).append("ms");
        return sb.toString();
    }

    public String encode() {
        return kind.name() + "|" + escape(target) + "|" + x + "|" + y
                + "|" + x2 + "|" + y2 + "|" + durationMs
                + "|" + escape(expect) + "|" + timeoutMs;
    }

    public static TouchPlan decode(String encoded) {
        if (encoded == null) return null;
        String[] p = encoded.split("\\|", -1);
        if (p.length < 9) return null;
        try {
            return new TouchPlan(Kind.valueOf(p[0].trim().toUpperCase(Locale.ROOT)),
                    unescape(p[1]), parse(p[2]), parse(p[3]),
                    parse(p[4]), parse(p[5]), parse(p[6]),
                    unescape(p[7]), parse(p[8]));
        } catch (Exception e) {
            return null;
        }
    }

    public static TouchPlan fromPlanner(String action, String target,
                                        String text, int x, int y,
                                        int x2, int y2, String expect) {
        String a = action == null ? "" : action.trim().toLowerCase(Locale.ROOT);
        Kind kind;
        long duration = 80;
        switch (a) {
            case "touch_tap": case "tap_at": kind = Kind.TAP; break;
            case "touch_long_press": case "long_press":
                kind = Kind.LONG_PRESS; duration = 650; break;
            case "touch_swipe": case "swipe": kind = Kind.SWIPE; duration = 350; break;
            case "touch_drag": case "drag": kind = Kind.DRAG; duration = 700; break;
            case "touch_scroll": kind = Kind.SCROLL; duration = 350; break;
            case "point_at": case "cursor_point": kind = Kind.POINT; break;
            default: return null;
        }
        String label = target == null || target.trim().isEmpty()
                ? (text == null ? "" : text.trim()) : target.trim();
        if (label.isEmpty() && x <= 0 && y <= 0) return null;
        if ((kind == Kind.SWIPE || kind == Kind.DRAG || kind == Kind.SCROLL)
                && x2 <= 0 && y2 <= 0 && label.isEmpty()) return null;
        return new TouchPlan(kind, label, x, y, x2, y2, duration,
                expect, 5000);
    }

    public static String normalizeExpect(String expect) {
        String e = expect == null ? "" : expect.trim();
        if (e.isEmpty()) return "any_change";
        String low = e.toLowerCase(Locale.ROOT);
        if (low.equals("none") || low.equals("any_change")
                || low.equals("foreground_change")
                || low.startsWith("package:") || low.startsWith("text:")
                || low.startsWith("text_gone:")) return e;
        return "text:" + e;
    }

    private static int clampCoord(int v) {
        return Math.max(0, Math.min(1000, v));
    }
    private static int parse(String s) {
        return Integer.parseInt(s.trim());
    }
    private static String clean(String s) {
        return s == null ? "" : s.trim().replaceAll("\\s+", " ");
    }
    private static String escape(String s) {
        return clean(s).replace("%", "%25").replace("|", "%7C");
    }
    private static String unescape(String s) {
        return s == null ? "" : s.replace("%7C", "|").replace("%25", "%");
    }
}
