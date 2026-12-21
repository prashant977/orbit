package com.prashant977.orbit.engine;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Locale;

/**
 * Timestamped in-memory trace for the last task. Never blocks the UI.
 *
 * v0.9: repeated events are coalesced. The v0.7 screenshot trace was
 * flooded with dozens of identical "recognizer error=11" and
 * "Code Studio AI start/done" lines, burying the useful signal. Now a
 * consecutive repeat (same text, or same coalesce key) updates one line
 * with a "(repeated xN)" counter instead of appending.
 */
public final class TaskTrace {
    private static final int MAX_LINES = 160;
    private static final int MAX_LINE_CHARS = 420;
    private static final ArrayDeque<String> LINES = new ArrayDeque<>();
    private static final SimpleDateFormat TIME =
            new SimpleDateFormat("HH:mm:ss.SSS", Locale.ROOT);
    private static String lastKey = "";
    private static String lastEvent = "";
    private static int repeatCount;

    private TaskTrace() {}

    public static void log(String event) {
        logCoalesced(event, event);
    }

    /**
     * Log an event, coalescing consecutive repeats of the same key into
     * one line: "recognizer error=11 barge=true (repeated x23)".
     */
    public static void logCoalesced(String key, String event) {
        if (event == null || event.trim().isEmpty()) return;
        String cleanKey = key == null ? event.trim() : key.trim();
        String cleanEvent = event.trim();
        synchronized (LINES) {
            if (cleanKey.equals(lastKey) && !LINES.isEmpty()) {
                repeatCount++;
                LINES.removeLast();
                LINES.addLast(format(cleanEvent
                        + " (repeated x" + repeatCount + ")"));
                return;
            }
            lastKey = cleanKey;
            lastEvent = cleanEvent;
            repeatCount = 1;
            LINES.addLast(format(cleanEvent));
            while (LINES.size() > MAX_LINES) LINES.removeFirst();
        }
    }

    private static String format(String event) {
        String line = TIME.format(new Date()) + "  " + event;
        return line.length() > MAX_LINE_CHARS
                ? line.substring(0, MAX_LINE_CHARS) : line;
    }

    public static String text() {
        synchronized (LINES) {
            if (LINES.isEmpty()) return "No task trace yet. Tap the orb and give a task.";
            StringBuilder sb = new StringBuilder();
            for (String line : LINES) sb.append(line).append('\n');
            return sb.toString().trim();
        }
    }

    /** Visible line count (tests + diagnostics). */
    public static int lineCount() {
        synchronized (LINES) { return LINES.size(); }
    }

    public static void clear() {
        synchronized (LINES) {
            LINES.clear();
            lastKey = "";
            lastEvent = "";
            repeatCount = 0;
        }
    }
}
