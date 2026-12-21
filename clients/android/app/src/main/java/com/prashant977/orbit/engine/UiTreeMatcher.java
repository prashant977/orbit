package com.prashant977.orbit.engine;

import java.util.List;
import java.util.Locale;

/**
 * Accessibility-tree matching logic (v1.1), extracted pure so sandbox
 * tests can run YouTube-search fixtures without an emulator.
 * OrbitAccessibilityService supplies live nodes; tests supply fixtures
 * shaped like YouTube home/search/results trees.
 */
public final class UiTreeMatcher {

    private UiTreeMatcher() {}

    public static final class Node {
        public String text = "";
        public String contentDescription = "";
        public String hint = "";
        public String viewId = "";
        public boolean clickable;
        public boolean editable;
        public boolean password;
        public boolean visible = true;

        public Node() {}
        public Node(String text, String desc, String hint, String viewId,
                    boolean clickable, boolean editable) {
            this.text = text == null ? "" : text;
            this.contentDescription = desc == null ? "" : desc;
            this.hint = hint == null ? "" : hint;
            this.viewId = viewId == null ? "" : viewId;
            this.clickable = clickable;
            this.editable = editable;
        }
        String allLower() {
            return (text + " " + contentDescription + " " + hint + " "
                    + viewId).toLowerCase(Locale.ROOT);
        }
    }

    /** Score for a Search affordance; -1 = not a search affordance. */
    public static int searchButtonScore(Node node) {
        if (node == null || node.password || !node.visible) return -1;
        String desc = node.contentDescription.toLowerCase(Locale.ROOT).trim();
        String text = node.text.toLowerCase(Locale.ROOT).trim();
        String hint = node.hint.toLowerCase(Locale.ROOT).trim();
        String viewId = node.viewId.toLowerCase(Locale.ROOT);
        if (desc.equals("search") || desc.equals("खोजें")
                || desc.equals("खोज")) return 100;
        if (text.equals("search") || text.equals("खोजें")) return 90;
        if (viewId.contains("search") && !node.editable) return 80;
        if (desc.contains("search")) return 70;
        if (hint.contains("search") && node.editable) return 60;
        return -1;
    }

    public static Node findSearchButton(List<Node> nodes) {
        Node best = null;
        int bestScore = -1;
        if (nodes == null) return null;
        for (Node node : nodes) {
            int score = searchButtonScore(node);
            if (score > bestScore) { bestScore = score; best = node; }
        }
        return bestScore >= 0 ? best : null;
    }

    public static boolean isSearchField(Node node) {
        if (node == null || !node.editable || node.password) return false;
        String all = node.allLower();
        return all.contains("search") || all.contains("खोज");
    }

    /** Focused/search editable first, else first editable, never password. */
    public static Node findEditableField(List<Node> nodes) {
        if (nodes == null) return null;
        Node first = null;
        for (Node node : nodes) {
            if (!node.visible || !node.editable || node.password) continue;
            if (isSearchField(node)) return node;
            if (first == null) first = node;
        }
        return first;
    }

    public static int labelScore(Node node, String wanted) {
        if (node == null || node.password || !node.visible
                || wanted == null) return -1;
        String needle = wanted.toLowerCase(Locale.ROOT).trim();
        if (needle.isEmpty()) return -1;
        String text = node.text.toLowerCase(Locale.ROOT);
        String desc = node.contentDescription.toLowerCase(Locale.ROOT);
        String hint = node.hint.toLowerCase(Locale.ROOT);
        String viewId = node.viewId.toLowerCase(Locale.ROOT);
        int score = -1;
        if (desc.equals(needle) || text.equals(needle)) score = 100;
        else if (hint.equals(needle)) score = 90;
        else if (desc.contains(needle) || text.contains(needle)) score = 70;
        else if (hint.contains(needle)) score = 60;
        else if (viewId.contains(needle.replace(' ', '_'))) score = 40;
        if (score >= 0 && node.clickable) score += 5;
        return score;
    }

    public static Node findByLabel(List<Node> nodes, String wanted) {
        Node best = null;
        int bestScore = -1;
        if (nodes == null) return null;
        for (Node node : nodes) {
            int score = labelScore(node, wanted);
            if (score > bestScore) { bestScore = score; best = node; }
        }
        return bestScore >= 0 ? best : null;
    }

    /** Query/results visible check used to verify YouTube search. */
    public static boolean queryVisible(List<Node> nodes, String query) {
        if (nodes == null || query == null || query.trim().isEmpty()) {
            return false;
        }
        String q = query.toLowerCase(Locale.ROOT).trim();
        String firstToken = q.split("\\s+")[0];
        for (Node node : nodes) {
            if (node.password || !node.visible) continue;
            String label = (node.text + " " + node.contentDescription
                    + " " + node.hint).toLowerCase(Locale.ROOT);
            if (label.contains(q)) return true;
            if (firstToken.length() >= 3 && label.contains(firstToken)) {
                return true;
            }
        }
        return false;
    }
}
