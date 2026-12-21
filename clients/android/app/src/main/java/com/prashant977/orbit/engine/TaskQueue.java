package com.prashant977.orbit.engine;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Series-of-tasks queue for ambient conversation.
 *
 * One utterance may contain several tasks ("YouTube kholo, lo-fi search
 * karo, phir volume kam karo, uske baad WhatsApp kholo"), and more tasks
 * can be added, modified, paused or cancelled across turns while Orbit is
 * working. This class only splits/queues/controls; OrbitEngine + the
 * offline AI planner still plan each task, and SafetyGate still gates it.
 */
public final class TaskQueue {

    public enum Status { PENDING, RUNNING, DONE, FAILED, CANCELLED, PAUSED }

    public static final class Item {
        public final long id;
        public String text;
        public Status status = Status.PENDING;
        public String result = "";

        Item(long id, String text) { this.id = id; this.text = text; }

        public String describe() {
            String mark;
            switch (status) {
                case RUNNING: mark = "▶"; break;
                case DONE: mark = "✓"; break;
                case FAILED: mark = "✗"; break;
                case CANCELLED: mark = "⊘"; break;
                case PAUSED: mark = "⏸"; break;
                default: mark = "•";
            }
            return mark + " " + text
                    + (result == null || result.isEmpty() ? "" : " — " + result);
        }
    }

    private final Deque<Item> pending = new ArrayDeque<>();
    private final List<Item> history = new ArrayList<>();
    private Item current;
    private long nextId = 1;
    private boolean paused;

    public synchronized List<Item> enqueueSeries(String utterance) {
        List<Item> added = new ArrayList<>();
        for (String part : splitSeries(utterance)) {
            Item item = new Item(nextId++, part);
            pending.addLast(item);
            added.add(item);
        }
        return added;
    }

    public synchronized Item enqueueFront(String text) {
        Item item = new Item(nextId++, text.trim());
        pending.addFirst(item);
        return item;
    }

    public synchronized Item next() {
        if (paused || current != null) return null;
        current = pending.pollFirst();
        if (current != null) current.status = Status.RUNNING;
        return current;
    }

    public synchronized void finishCurrent(boolean ok, String result) {
        if (current == null) return;
        current.status = ok ? Status.DONE : Status.FAILED;
        current.result = result == null ? "" : result;
        history.add(current);
        trimHistory();
        current = null;
    }

    public synchronized Item current() { return current; }
    public synchronized boolean isPaused() { return paused; }
    public synchronized boolean isBusy() { return current != null; }
    public synchronized int pendingCount() { return pending.size(); }
    public synchronized boolean isEmpty() { return current == null && pending.isEmpty(); }

    public synchronized void pause() {
        paused = true;
        if (current != null) current.status = Status.PAUSED;
    }

    public synchronized void resume() {
        paused = false;
        if (current != null && current.status == Status.PAUSED) {
            current.status = Status.RUNNING;
        }
    }

    /** Cancel the running task (caller stops execution) or the next pending. */
    public synchronized Item cancelOne() {
        if (current != null) {
            Item item = current;
            item.status = Status.CANCELLED;
            item.result = "cancelled by user";
            history.add(item);
            trimHistory();
            current = null;
            return item;
        }
        Item item = pending.pollFirst();
        if (item != null) {
            item.status = Status.CANCELLED;
            item.result = "cancelled by user";
            history.add(item);
            trimHistory();
        }
        return item;
    }

    public synchronized int cancelAll() {
        int count = pending.size() + (current != null ? 1 : 0);
        if (current != null) {
            current.status = Status.CANCELLED;
            current.result = "sab band karo";
            history.add(current);
            current = null;
        }
        while (!pending.isEmpty()) {
            Item item = pending.pollFirst();
            item.status = Status.CANCELLED;
            item.result = "sab band karo";
            history.add(item);
        }
        trimHistory();
        paused = false;
        return count;
    }

    /**
     * Barge-in: new instruction goes first; the interrupted task is
     * re-queued right behind it so the series continues afterwards.
     */
    public synchronized Item interruptCurrentFor(String newText) {
        Item item = new Item(nextId++, newText.trim());
        if (current != null) {
            current.status = Status.PENDING;
            current.result = "interrupted — will continue";
            pending.addFirst(current);
            current = null;
        }
        pending.addFirst(item);
        paused = false;
        return item;
    }

    /** Replace the next pending task, or insert a correction at the front. */
    public synchronized Item modifyNext(String replacement) {
        Item first = pending.peekFirst();
        if (first != null) {
            first.text = replacement.trim();
            return first;
        }
        return enqueueFront(replacement);
    }

    public synchronized List<String> pendingTexts() {
        List<String> out = new ArrayList<>();
        if (current != null) out.add(current.text);
        for (Item item : pending) out.add(item.text);
        return out;
    }

    public synchronized List<String> completedTexts() {
        List<String> out = new ArrayList<>();
        for (Item item : history) {
            if (item.status == Status.DONE) out.add(item.text);
        }
        return out;
    }

    public synchronized String describe() {
        StringBuilder sb = new StringBuilder();
        if (paused) sb.append("⏸ Queue paused\n");
        if (current != null) sb.append(current.describe()).append('\n');
        for (Item item : pending) sb.append(item.describe()).append('\n');
        int shown = 0;
        for (int i = history.size() - 1; i >= 0 && shown < 4; i--, shown++) {
            sb.append(history.get(i).describe()).append('\n');
        }
        return sb.toString().trim();
    }

    private void trimHistory() {
        while (history.size() > 30) history.remove(0);
    }

    // ---------------------------------------------------------- splitting

    private static final Pattern CONNECTORS = Pattern.compile(
            "\\s*(?:;|\\bphir\\b|\\buske\\s+baad\\b|\\buske\\s+bad\\b|\\band\\s+then\\b"
                    + "|\\bafter\\s+that\\b|\\bthen\\b|\\baur\\s+phir\\b|\\baur\\b"
                    // English "and" only splits before a command verb, so
                    // "open YouTube and search lo-fi" splits into two queued
                    // tasks (search keeps app context) but a query like
                    // "lo-fi and chill" stays one task.
                    + "|\\band(?=\\s+(?:search|open|volume|scroll|tap|type|play"
                    + "|reduce|increase|mute|unmute|kholo|band)\\b)"
                    + "|फिर|उसके\\s+बाद|और)\\s+",
            Pattern.CASE_INSENSITIVE);

    /**
     * Split a series utterance into tasks. Commas also separate tasks when
     * both sides look like commands (contain a verb-ish word), so
     * "YouTube kholo, lo-fi search karo" splits but "hello, Orbit" does not.
     */
    public static List<String> splitSeries(String utterance) {
        List<String> out = new ArrayList<>();
        if (utterance == null) return out;
        String text = utterance.trim();
        if (text.isEmpty()) return out;
        for (String chunk : CONNECTORS.split(text)) {
            for (String part : chunk.split("\\s*,\\s*")) {
                String cleaned = cleanTask(part);
                if (!cleaned.isEmpty()) out.add(cleaned);
            }
        }
        // Re-join fragments that are clearly not standalone commands
        // (e.g. a lone app name after a split) with the previous task.
        List<String> merged = new ArrayList<>();
        for (String part : out) {
            if (!merged.isEmpty() && !looksLikeCommand(part)
                    && part.split("\\s+").length <= 2) {
                int last = merged.size() - 1;
                merged.set(last, merged.get(last) + " " + part);
            } else {
                merged.add(part);
            }
        }
        return merged;
    }

    private static String cleanTask(String part) {
        return part == null ? "" : part.trim()
                .replaceAll("^[,.!\\- ]+", "")
                .replaceAll("[. ]+$", "")
                .trim();
    }

    private static boolean looksLikeCommand(String text) {
        String t = " " + text.toLowerCase(Locale.ROOT) + " ";
        String[] verbs = {" kholo", " khol", " open", " karo", " kar", " search",
                " chalao", " bajao", " dikhao", " batao", " sunao", " bhejo",
                " type", " tap", " scroll", " volume", " kam", " zyada",
                " reduce", " increase", " mute", " unmute", " awaaz",
                " band", " lagao", " set", " play", " pause", " resume",
                " खोलो", " करो", " दिखाओ", " बताओ", " सुनाओ", " भेजो"};
        for (String verb : verbs) if (t.contains(verb)) return true;
        return text.split("\\s+").length >= 4;
    }

    // ------------------------------------------------------- control phrases

    private static String norm(String text) {
        return text == null ? "" : text.trim().toLowerCase(Locale.ROOT)
                .replaceAll("[.!?,]", "").replaceAll("\\s+", " ");
    }

    public static boolean isCancelAll(String text) {
        String t = norm(text);
        return t.equals("sab band karo") || t.equals("sab cancel karo")
                || t.equals("sab rok do") || t.equals("cancel all")
                || t.equals("stop everything") || t.equals("सब बंद करो")
                || t.contains("sab band karo") || t.contains("sab cancel");
    }

    public static boolean isCancelOne(String text) {
        String t = norm(text);
        return t.equals("ye wala cancel") || t.equals("ye cancel karo")
                || t.equals("is task ko cancel karo") || t.equals("cancel this")
                || t.equals("ye wala band karo") || t.contains("ye wala cancel");
    }

    public static boolean isPause(String text) {
        String t = norm(text);
        return t.equals("ruko") || t.equals("ruk jao") || t.equals("pause")
                || t.equals("pause karo") || t.equals("wait") || t.equals("रुको");
    }

    public static boolean isResume(String text) {
        String t = norm(text);
        return t.equals("continue karo") || t.equals("continue")
                || t.equals("aage badho") || t.equals("resume")
                || t.equals("resume karo") || t.equals("chalao")
                || t.equals("जारी रखो");
    }

    /** "aur ye bhi karo X" / "ek aur kaam X" -> X, else null. */
    public static String addedTask(String text) {
        String t = text == null ? "" : text.trim();
        String low = t.toLowerCase(Locale.ROOT);
        String[] prefixes = {"aur ye bhi karo ", "aur yeh bhi karo ",
                "ek aur kaam ", "ek aur task ", "also do ", "aur ye karo "};
        for (String prefix : prefixes) {
            if (low.startsWith(prefix)) return t.substring(prefix.length()).trim();
        }
        return null;
    }

    /** "nahi, Chrome me karo" -> correction text, else null. */
    public static String correction(String text) {
        String t = text == null ? "" : text.trim();
        String low = t.toLowerCase(Locale.ROOT);
        if (low.startsWith("nahi ") || low.startsWith("nahi,")
                || low.startsWith("no ") || low.startsWith("instead ")) {
            String rest = t.replaceFirst("(?i)^(nahi|no|instead)[, ]+", "").trim();
            return rest.isEmpty() ? null : rest;
        }
        return null;
    }
}
