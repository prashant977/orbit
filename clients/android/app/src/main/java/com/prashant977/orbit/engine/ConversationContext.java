package com.prashant977.orbit.engine;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Ambient conversation context window.
 *
 * Orbit is not a phone call: "Hey Orbit" opens a session, the orb shows
 * the state, and this context remembers what the session is about across
 * interruptions, follow-ups and app restarts: recent turns, the current
 * goal, entities (app / topic / contact), completed and pending tasks,
 * and the last AI plan. It is sent to the offline AI planner so
 * follow-ups like "usko kholo", "aur batao" or "nahi, Chrome me karo"
 * resolve against what was just happening.
 *
 * Persisted as conversation-context.json in app storage. Passwords and
 * credentials are never stored here (SafetyGate refuses them upstream).
 */
public final class ConversationContext {

    private static final int MAX_TURNS = 8;
    private static final int MAX_COMPLETED = 6;
    private static final java.util.concurrent.ExecutorService SAVE_EXECUTOR =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "orbit-context-save");
                t.setDaemon(true);
                return t;
            });

    private final File file;
    private String goal = "";
    private String lastPlan = "";
    private final Map<String, String> entities = new LinkedHashMap<>();
    private final List<String> turns = new ArrayList<>();
    private final List<String> completed = new ArrayList<>();
    private List<String> pending = new ArrayList<>();
    private long updatedAt;

    public ConversationContext(File folder) {
        this.file = new File(folder, "conversation-context.json");
        load();
    }

    public synchronized void addTurn(String who, String text) {
        if (text == null || text.trim().isEmpty()) return;
        turns.add(who + ": " + clip(text.trim(), 500));
        while (turns.size() > MAX_TURNS) turns.remove(0);
        updatedAt = System.currentTimeMillis();
        save();
    }

    public synchronized void noteUserCommand(String command) {
        if (command == null || command.trim().isEmpty()) return;
        if (goal.isEmpty()) goal = clip(command.trim(), 200);
        noteEntities(command);
        updatedAt = System.currentTimeMillis();
        save();
    }

    public synchronized void setGoal(String newGoal) {
        goal = newGoal == null ? "" : clip(newGoal.trim(), 200);
        save();
    }

    public synchronized void noteCompleted(String task, String result) {
        completed.add(clip(task, 160)
                + (result == null || result.isEmpty() ? "" : " -> " + clip(result, 160)));
        while (completed.size() > MAX_COMPLETED) completed.remove(0);
        save();
    }

    public synchronized void setPending(List<String> pendingTasks) {
        pending = pendingTasks == null ? new ArrayList<>() : new ArrayList<>(pendingTasks);
        save();
    }

    public synchronized void setLastPlan(String plan) {
        lastPlan = plan == null ? "" : clip(plan, 1200);
        save();
    }

    public synchronized void clear() {
        goal = "";
        lastPlan = "";
        entities.clear();
        turns.clear();
        completed.clear();
        pending = new ArrayList<>();
        updatedAt = System.currentTimeMillis();
        save();
    }

    public synchronized String goal() { return goal; }

    /** Context block for the offline AI planner prompt. */
    public synchronized String summaryForAi() {
        StringBuilder sb = new StringBuilder();
        if (!goal.isEmpty()) sb.append("Current goal: ").append(goal).append('\n');
        if (!entities.isEmpty()) {
            sb.append("Known entities: ");
            for (Map.Entry<String, String> e : entities.entrySet()) {
                sb.append(e.getKey()).append('=').append(e.getValue()).append("; ");
            }
            sb.append('\n');
        }
        if (!completed.isEmpty()) {
            sb.append("Completed tasks:\n");
            for (int i = Math.max(0, completed.size() - 3);
                    i < completed.size(); i++) {
                sb.append("- ").append(clip(completed.get(i), 180)).append('\n');
            }
        }
        if (!pending.isEmpty()) {
            sb.append("Pending task queue (in order):\n");
            for (String p : pending) sb.append("- ").append(p).append('\n');
        }
        if (!lastPlan.isEmpty()) {
            sb.append("Last plan:\n").append(clip(lastPlan, 300)).append('\n');
        }
        if (!turns.isEmpty()) {
            sb.append("Recent conversation (oldest first):\n");
            for (int i = Math.max(0, turns.size() - 4); i < turns.size(); i++) {
                sb.append(clip(turns.get(i), 180)).append('\n');
            }
        }
        return clip(sb.toString().trim(), 900);
    }

    /** Short human-readable summary for the session panel. */
    public synchronized String summaryForUi() {
        StringBuilder sb = new StringBuilder();
        sb.append("Goal: ").append(goal.isEmpty() ? "—" : goal);
        if (!entities.isEmpty()) {
            sb.append("\nContext: ");
            boolean first = true;
            for (Map.Entry<String, String> e : entities.entrySet()) {
                if (!first) sb.append(", ");
                sb.append(e.getKey()).append('=').append(e.getValue());
                first = false;
            }
        }
        if (!completed.isEmpty()) {
            sb.append("\nDone: ").append(completed.get(completed.size() - 1));
        }
        return sb.toString();
    }

    private void noteEntities(String command) {
        String low = command.toLowerCase(Locale.ROOT);
        String[] apps = {"youtube", "whatsapp", "chrome", "settings", "maps",
                "gmail", "camera", "termux", "vs code", "spotify", "instagram"};
        for (String app : apps) {
            if (low.contains(app)) entities.put("app", app);
        }
        // "search lo-fi" / "lo-fi search karo" -> topic
        java.util.regex.Matcher search = java.util.regex.Pattern.compile(
                "(?:search|dhundho|dhoondho)\\s+([a-z0-9\\- ]{2,40})",
                java.util.regex.Pattern.CASE_INSENSITIVE).matcher(command);
        if (search.find()) {
            String topic = search.group(1).trim()
                    .replaceAll("(?i)\\s+(karo|kar|do)$", "").trim();
            if (!topic.isEmpty()) entities.put("topic", topic);
        }
        java.util.regex.Matcher search2 = java.util.regex.Pattern.compile(
                "^([a-z0-9\\- ]{2,40}?)\\s+(?:search|dhundho)\\b",
                java.util.regex.Pattern.CASE_INSENSITIVE).matcher(command.trim());
        if (search2.find() && !entities.containsKey("topic")) {
            entities.put("topic", search2.group(1).trim());
        }
    }

    // ------------------------------------------------------------ persistence

    private void load() {
        try {
            if (!file.exists()) return;
            byte[] bytes = new byte[(int) Math.min(file.length(), 256 * 1024)];
            try (FileInputStream in = new FileInputStream(file)) {
                int read = in.read(bytes);
                if (read <= 0) return;
            }
            JSONObject json = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
            goal = json.optString("goal", "");
            lastPlan = json.optString("lastPlan", "");
            updatedAt = json.optLong("updatedAt", 0);
            JSONObject ents = json.optJSONObject("entities");
            if (ents != null) {
                java.util.Iterator<String> keys = ents.keys();
                while (keys.hasNext()) {
                    String key = keys.next();
                    entities.put(key, ents.optString(key, ""));
                }
            }
            readArray(json.optJSONArray("turns"), turns);
            readArray(json.optJSONArray("completed"), completed);
            readArray(json.optJSONArray("pending"), pending);
        } catch (Exception ignored) {
            // Corrupt context must never stop Orbit from opening.
        }
    }

    private static void readArray(JSONArray array, List<String> into) {
        if (array == null) return;
        for (int i = 0; i < array.length(); i++) {
            String value = array.optString(i, "");
            if (!value.isEmpty()) into.add(value);
        }
    }

    /** Snapshot under lock; file write happens off the caller's thread. */
    private void save() {
        final String json;
        try {
            JSONObject obj = new JSONObject();
            obj.put("goal", goal);
            obj.put("lastPlan", lastPlan);
            obj.put("updatedAt", updatedAt);
            JSONObject ents = new JSONObject();
            for (Map.Entry<String, String> e : entities.entrySet()) {
                ents.put(e.getKey(), e.getValue());
            }
            obj.put("entities", ents);
            obj.put("turns", new JSONArray(turns));
            obj.put("completed", new JSONArray(completed));
            obj.put("pending", new JSONArray(pending));
            json = obj.toString();
        } catch (Exception ignored) {
            return;
        }
        SAVE_EXECUTOR.execute(() -> {
            try (FileOutputStream out = new FileOutputStream(file)) {
                out.write(json.getBytes(StandardCharsets.UTF_8));
            } catch (Exception ignored) {}
        });
    }

    private static String clip(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max);
    }
}
