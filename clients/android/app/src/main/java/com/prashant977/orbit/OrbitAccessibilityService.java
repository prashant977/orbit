package com.prashant977.orbit;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Bundle;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import com.prashant977.orbit.engine.TaskTrace;
import com.prashant977.orbit.engine.TouchPlan;
import com.prashant977.orbit.engine.TouchWait;
import com.prashant977.orbit.engine.UiTreeMatcher;

/**
 * Orbit's eyes and hands on Android.
 *
 * Safety rules baked in here (not left to the planner):
 *  - password field contents are never read, listed or typed into;
 *  - clicking a password field is refused;
 *  - node walks are capped so a huge screen cannot hang the service.
 */
public class OrbitAccessibilityService extends AccessibilityService {

    private static volatile OrbitAccessibilityService instance;

    static OrbitAccessibilityService getInstance() {
        return instance;
    }

    static boolean isRunning() {
        return instance != null;
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
    }

    @Override
    public void onDestroy() {
        if (instance == this) instance = null;
        super.onDestroy();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // MVP is command-driven; we read the tree on demand instead of
        // streaming events. This also keeps battery use low on old phones.
    }

    @Override
    public void onInterrupt() {
        // Nothing continuous to interrupt in the MVP.
    }

    // ------------------------------------------------------------------ model

    static final class UiNode {
        String text = "";
        String contentDescription = "";
        String hint = "";
        String viewId = "";
        String className = "";
        Rect bounds = new Rect();
        boolean clickable;
        boolean editable;
        boolean password;

        String label() {
            if (!text.isEmpty()) return text;
            return contentDescription;
        }

        @Override
        public String toString() {
            String kind = editable ? " [text field]" : (clickable ? " [button]" : "");
            return "• " + label() + kind + "  " + bounds.toShortString();
        }
    }

    /** Snapshot of visible UI. Password contents are always blanked. */
    List<UiNode> snapshot(int maxNodes) {
        List<UiNode> out = new ArrayList<>();
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return out;
        ArrayDeque<AccessibilityNodeInfo> queue = new ArrayDeque<>();
        queue.add(root);
        int visited = 0;
        while (!queue.isEmpty() && out.size() < maxNodes && visited++ < 600) {
            AccessibilityNodeInfo node = queue.poll();
            if (node == null) continue;
            UiNode ui = new UiNode();
            ui.password = node.isPassword();
            ui.clickable = node.isClickable();
            ui.editable = node.isEditable();
            ui.className = node.getClassName() == null ? "" : node.getClassName().toString();
            node.getBoundsInScreen(ui.bounds);
            if (!ui.password) {
                ui.text = safe(node.getText());
                ui.contentDescription = safe(node.getContentDescription());
                ui.hint = safe(node.getHintText());
                ui.viewId = safe(node.getViewIdResourceName());
            }
            if (node.isVisibleToUser() && (!ui.label().isEmpty() || ui.editable)) {
                out.add(ui);
            }
            for (int i = 0; i < node.getChildCount() && queue.size() < 600; i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null) queue.add(child);
            }
        }
        return out;
    }

    String readScreenSummary() {
        List<UiNode> nodes = snapshot(80);
        if (nodes.isEmpty()) {
            return "Screen par kuch padh nahi paya. Accessibility service on hai?";
        }
        StringBuilder sb = new StringBuilder("Screen par ye dikh raha hai:\n");
        int shown = 0;
        for (UiNode node : nodes) {
            if (node.label().isEmpty()) continue;
            sb.append(node).append('\n');
            if (++shown >= 30) break;
        }
        return sb.toString().trim();
    }


    /** Package of the foreground window, or "" when unknown. */
    String foregroundPackage() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null || root.getPackageName() == null) return "";
        return root.getPackageName().toString();
    }

    /** Poll (off UI thread) until a package is foreground. */
    boolean waitForPackage(String pkg, long timeoutMs) {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() <= deadline) {
            if (pkg != null && pkg.equals(foregroundPackage())) return true;
            sleepQuiet(250);
        }
        return pkg != null && pkg.equals(foregroundPackage());
    }

    /** Poll until any visible label contains a significant query token. */
    boolean waitForQueryVisible(String query, long timeoutMs) {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() <= deadline) {
            if (queryVisible(query)) return true;
            sleepQuiet(350);
        }
        return queryVisible(query);
    }

    boolean queryVisible(String query) {
        java.util.List<UiTreeMatcher.Node> nodes = new ArrayList<>();
        for (UiNode ui : snapshot(120)) {
            UiTreeMatcher.Node n = new UiTreeMatcher.Node(
                    ui.text, ui.contentDescription, ui.hint, ui.viewId,
                    ui.clickable, ui.editable);
            n.password = ui.password;
            nodes.add(n);
        }
        return UiTreeMatcher.queryVisible(nodes, query);
    }

    static void sleepQuiet(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // ---------------------------------------------------------------- actions

    boolean clickByText(String wanted) {
        // Wait briefly: target app may still be coming to foreground.
        AccessibilityNodeInfo node = null;
        long deadline = System.currentTimeMillis() + 3000;
        while (System.currentTimeMillis() <= deadline) {
            node = findByLabel(wanted);
            if (node != null) break;
            sleepQuiet(300);
        }
        if (node == null) {
            // Scroll-to-find once (not for top-bar Search icons).
            String low = wanted == null ? "" : wanted.toLowerCase(Locale.ROOT);
            if (!low.contains("search") && scroll(true)) {
                sleepQuiet(600);
                node = findByLabel(wanted);
            }
        }
        if (node == null) return false;
        return clickNode(node);
    }

    boolean clickNode(AccessibilityNodeInfo node) {
        if (node == null || node.isPassword()) return false;
        AccessibilityNodeInfo target = node;
        int parentHops = 0;
        while (target != null && !target.isClickable() && parentHops++ < 12) {
            target = target.getParent();
        }
        if (target != null && target.isVisibleToUser()
                && target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            return true;
        }
        Rect bounds = new Rect();
        node.getBoundsInScreen(bounds);
        if (bounds.isEmpty()) return false;
        return tap(bounds.centerX(), bounds.centerY());
    }

    /** Tap the Search affordance: content-description, text, hint or view id. */
    boolean clickSearchButton() {
        long deadline = System.currentTimeMillis() + 4000;
        while (System.currentTimeMillis() <= deadline) {
            AccessibilityNodeInfo node = findSearchButton();
            if (node != null && clickNode(node)) return true;
            sleepQuiet(350);
        }
        return false;
    }

    private AccessibilityNodeInfo findSearchButton() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return null;
        AccessibilityNodeInfo best = null;
        int bestScore = -1;
        ArrayDeque<AccessibilityNodeInfo> queue = new ArrayDeque<>();
        queue.add(root);
        int visited = 0;
        while (!queue.isEmpty() && visited++ < 700) {
            AccessibilityNodeInfo node = queue.poll();
            if (node == null || node.isPassword()) continue;
            if (node.isVisibleToUser()) {
                UiTreeMatcher.Node probe = new UiTreeMatcher.Node(
                        safe(node.getText()), safe(node.getContentDescription()),
                        safe(node.getHintText()), safe(node.getViewIdResourceName()),
                        node.isClickable(), node.isEditable());
                int score = UiTreeMatcher.searchButtonScore(probe);
                if (score > bestScore) { bestScore = score; best = node; }
            }
            for (int i = 0; i < node.getChildCount() && queue.size() < 700; i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null) queue.add(child);
            }
        }
        return bestScore >= 0 ? best : null;
    }

    boolean setText(String text) {
        AccessibilityNodeInfo field = null;
        long deadline = System.currentTimeMillis() + 4000;
        while (System.currentTimeMillis() <= deadline) {
            field = findEditableField();
            if (field != null) break;
            sleepQuiet(300);
        }
        if (field == null || field.isPassword()) return false;
        field.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
        field.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        sleepQuiet(250);
        Bundle args = new Bundle();
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
        boolean ok = field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
        if (ok && textMatches(field, text)) return true;
        // Paste fallback for fields that ignore ACTION_SET_TEXT.
        try {
            ClipboardManager clipboard = (ClipboardManager)
                    getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard != null) {
                clipboard.setPrimaryClip(ClipData.newPlainText("orbit", text));
                sleepQuiet(150);
                if (field.performAction(AccessibilityNodeInfo.ACTION_PASTE)
                        && textMatches(field, text)) {
                    return true;
                }
            }
        } catch (Exception ignored) {}
        // Re-read: some apps accept set-text but report false.
        AccessibilityNodeInfo again = findEditableField();
        return again != null && textMatches(again, text);
    }

    private boolean textMatches(AccessibilityNodeInfo field, String wanted) {
        if (field == null || field.isPassword()) return false;
        String actual = safe(field.getText()).toLowerCase(Locale.ROOT);
        String want = wanted == null ? "" : wanted.toLowerCase(Locale.ROOT).trim();
        return !want.isEmpty() && actual.contains(want);
    }

    boolean pressEnter() {
        AccessibilityNodeInfo field = findEditableField();
        if (field != null && android.os.Build.VERSION.SDK_INT >= 30) {
            if (field.performAction(
                    AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.getId())) {
                return true;
            }
        }
        // Fallback: tap a visible Search/Enter affordance.
        AccessibilityNodeInfo search = findSearchButton();
        if (search != null && !search.isEditable()) return clickNode(search);
        return clickByText("Search");
    }

    /**
     * Executor primitive for AI-planned search_in_app / YouTube UI fallback:
     * tap Search, type query, submit, verify query/results visible.
     * Returns a detailed result; failure strings name the exact step.
     */
    String searchInCurrentApp(String query) {
        String foreground = foregroundPackage();
        TaskTrace.log("search_in_app start foreground=" + foreground
                + " query=" + query);
        AccessibilityNodeInfo field = findEditableField();
        boolean fieldReady = field != null && isSearchField(field);
        if (!fieldReady) {
            if (!clickSearchButton()) {
                return "Search button screen par nahi mila (foreground="
                        + foregroundPackage() + ").";
            }
            TaskTrace.log("search_in_app tapped Search foreground="
                    + foregroundPackage());
            sleepQuiet(900);
        }
        if (!setText(query)) {
            return "Search field me query type verify nahi hua: \"" + query
                    + "\" (foreground=" + foregroundPackage() + ").";
        }
        TaskTrace.log("search_in_app typed+verified query=" + query);
        sleepQuiet(400);
        if (!pressEnter()) {
            // Suggestions may already be showing; verification decides.
            TaskTrace.log("search_in_app press_enter failed, verifying anyway");
        }
        sleepQuiet(1200);
        if (waitForQueryVisible(query, 5000)) {
            return "Searched \"" + query + "\" — query/results screen par verified"
                    + " (foreground=" + foregroundPackage() + ").";
        }
        return "Search submit ke baad query/results verify nahi hue: \"" + query
                + "\" (foreground=" + foregroundPackage() + ").";
    }

    private boolean isSearchField(AccessibilityNodeInfo node) {
        if (node == null || !node.isEditable() || node.isPassword()) return false;
        String all = (safe(node.getHintText()) + " "
                + safe(node.getContentDescription()) + " "
                + safe(node.getViewIdResourceName())).toLowerCase(Locale.ROOT);
        return all.contains("search") || all.contains("खोज");
    }

    /** Bounds of an element by label for point-out highlight, or null. */
    android.graphics.Rect pointOutBounds(String label) {
        AccessibilityNodeInfo node = findByLabel(label);
        if (node == null) return null;
        android.graphics.Rect bounds = new android.graphics.Rect();
        node.getBoundsInScreen(bounds);
        return bounds.isEmpty() ? null : bounds;
    }

    /** Type into a chat message field (hint Message/Type), verify text. */
    boolean typeInMessageField(String text) {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return false;
        AccessibilityNodeInfo best = null;
        ArrayDeque<AccessibilityNodeInfo> queue = new ArrayDeque<>();
        queue.add(root);
        int visited = 0;
        while (!queue.isEmpty() && visited++ < 700) {
            AccessibilityNodeInfo node = queue.poll();
            if (node == null) continue;
            if (node.isVisibleToUser() && node.isEditable()
                    && !node.isPassword()) {
                String all = (safe(node.getHintText()) + " "
                        + safe(node.getContentDescription()) + " "
                        + safe(node.getViewIdResourceName()))
                        .toLowerCase(Locale.ROOT);
                if (all.contains("message") || all.contains("type")
                        || all.contains("संदेश")) {
                    best = node;
                    break;
                }
                if (best == null) best = node;
            }
            for (int i = 0; i < node.getChildCount() && queue.size() < 700; i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null) queue.add(child);
            }
        }
        if (best == null) return false;
        best.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
        best.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        sleepQuiet(250);
        Bundle args = new Bundle();
        args.putCharSequence(
                AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
        boolean ok = best.performAction(
                AccessibilityNodeInfo.ACTION_SET_TEXT, args);
        return (ok && textMatches(best, text)) || textMatches(best, text);
    }

    /** Numbered tappable items (Voice Access pattern), max 30. */
    java.util.List<String[]> numberedItems() {
        java.util.List<String[]> out = new java.util.ArrayList<>();
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return out;
        ArrayDeque<AccessibilityNodeInfo> queue = new ArrayDeque<>();
        queue.add(root);
        int visited = 0;
        while (!queue.isEmpty() && visited++ < 900 && out.size() < 30) {
            AccessibilityNodeInfo node = queue.poll();
            if (node == null) continue;
            if (node.isVisibleToUser() && node.isClickable()
                    && !node.isPassword()) {
                String label = safe(node.getContentDescription());
                if (label.isEmpty()) label = safe(node.getText());
                if (label.isEmpty()) label = safe(node.getHintText());
                if (label != null && !label.trim().isEmpty()) {
                    android.graphics.Rect b = new android.graphics.Rect();
                    node.getBoundsInScreen(b);
                    if (!b.isEmpty()) {
                        out.add(new String[]{label.trim(),
                                String.valueOf(b.left), String.valueOf(b.top),
                                String.valueOf(b.width()),
                                String.valueOf(b.height())});
                    }
                }
            }
            for (int i = 0; i < node.getChildCount() && queue.size() < 900; i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null) queue.add(child);
            }
        }
        return out;
    }

    boolean tapNumbered(int number) {
        java.util.List<String[]> items = numberedItems();
        if (number < 1 || number > items.size()) return false;
        return clickByText(items.get(number - 1)[0]);
    }

    boolean takeScreenshot() {
        return android.os.Build.VERSION.SDK_INT >= 28
                && performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT);
    }

    boolean scroll(boolean down) {
        AccessibilityNodeInfo scrollable = findScrollable();
        if (scrollable != null) {
            int action = down
                    ? AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                    : AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD;
            if (scrollable.performAction(action)) return true;
        }
        Rect screen = screenBounds();
        int x = screen.centerX();
        int y1 = down ? (int) (screen.height() * 0.75) : (int) (screen.height() * 0.25);
        int y2 = down ? (int) (screen.height() * 0.25) : (int) (screen.height() * 0.75);
        return swipe(x, y1, x, y2, 350);
    }

    boolean tap(int x, int y) {
        Path path = new Path();
        path.moveTo(x, y);
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, 60))
                .build();
        return dispatchGesture(gesture, null, null);
    }

    boolean swipe(int x1, int y1, int x2, int y2, long durationMs) {
        Path path = new Path();
        path.moveTo(x1, y1);
        path.lineTo(x2, y2);
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, durationMs))
                .build();
        return dispatchGesture(gesture, null, null);
    }

    /** Screen snapshot for touch wait-for-success (password-safe). */
    TouchWait.Snapshot touchSnapshot() {
        java.util.Set<String> labels = new java.util.HashSet<>();
        for (UiNode node : snapshot(140)) {
            if (!node.label().isEmpty()) labels.add(node.label());
            if (!node.hint.isEmpty()) labels.add(node.hint);
        }
        return new TouchWait.Snapshot(foregroundPackage(), labels);
    }

    android.graphics.Rect screenBoundsPublic() { return screenBounds(); }

    /**
     * Dispatch a planned touch gesture and WAIT for the system
     * gesture callback (completed/cancelled), not just dispatch.
     * Coordinates are absolute pixels here; TouchPlan normalized
     * coords are converted by the executor.
     */
    boolean touchGesture(TouchPlan.Kind kind, int x, int y,
                         int x2, int y2, long durationMs) {
        Path path = new Path();
        path.moveTo(x, y);
        long duration = Math.max(40, Math.min(3000, durationMs));
        if (kind == TouchPlan.Kind.SWIPE || kind == TouchPlan.Kind.DRAG
                || kind == TouchPlan.Kind.SCROLL) {
            path.lineTo(x2, y2);
        } else if (kind == TouchPlan.Kind.LONG_PRESS) {
            duration = Math.max(550, duration);
        } else {
            duration = Math.min(120, duration);
        }
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(
                        path, 0, duration))
                .build();
        final boolean[] completed = {false};
        final java.util.concurrent.CountDownLatch latch =
                new java.util.concurrent.CountDownLatch(1);
        boolean dispatched = dispatchGesture(gesture,
                new GestureResultCallback() {
                    @Override public void onCompleted(
                            GestureDescription gestureDescription) {
                        completed[0] = true;
                        latch.countDown();
                    }
                    @Override public void onCancelled(
                            GestureDescription gestureDescription) {
                        completed[0] = false;
                        latch.countDown();
                    }
                }, null);
        if (!dispatched) return false;
        try {
            boolean done = latch.await(duration + 2500,
                    java.util.concurrent.TimeUnit.MILLISECONDS);
            TaskTrace.log("touch gesture " + kind + " dispatched=true"
                    + " completed=" + completed[0] + " callback=" + done);
            return done && completed[0];
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    boolean globalBack() { return performGlobalAction(GLOBAL_ACTION_BACK); }
    boolean globalHome() { return performGlobalAction(GLOBAL_ACTION_HOME); }
    boolean globalRecents() { return performGlobalAction(GLOBAL_ACTION_RECENTS); }
    boolean globalNotifications() { return performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS); }
    boolean globalQuickSettings() { return performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS); }
    boolean globalSplitScreen() { return performGlobalAction(GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN); }
    boolean globalPowerMenu() { return performGlobalAction(GLOBAL_ACTION_POWER_DIALOG); }
    /** The app used before this one: Recents twice, as Alt+Tab on the desktop. */
    boolean globalLastApp() {
        if (!performGlobalAction(GLOBAL_ACTION_RECENTS)) return false;
        sleepQuiet(350);
        return performGlobalAction(GLOBAL_ACTION_RECENTS);
    }
    boolean globalLockScreen() {
        // GLOBAL_ACTION_LOCK_SCREEN exists from API 28; minSdk is 26.
        if (android.os.Build.VERSION.SDK_INT < 28) return false;
        return performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN);
    }

    // ---------------------------------------------------------------- helpers

    private AccessibilityNodeInfo findByLabel(String wanted) {
        String needle = wanted.toLowerCase(Locale.ROOT).trim();
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null || needle.isEmpty()) return null;
        AccessibilityNodeInfo best = null;
        int bestScore = -1;
        ArrayDeque<AccessibilityNodeInfo> queue = new ArrayDeque<>();
        queue.add(root);
        int visited = 0;
        while (!queue.isEmpty() && visited++ < 700) {
            AccessibilityNodeInfo node = queue.poll();
            if (node == null || node.isPassword()) continue;
            if (node.isVisibleToUser()) {
                UiTreeMatcher.Node probe = new UiTreeMatcher.Node(
                        safe(node.getText()), safe(node.getContentDescription()),
                        safe(node.getHintText()), safe(node.getViewIdResourceName()),
                        node.isClickable(), node.isEditable());
                int score = UiTreeMatcher.labelScore(probe, needle);
                if (score > bestScore) { bestScore = score; best = node; }
                if (bestScore >= 105) return best;
            }
            for (int i = 0; i < node.getChildCount() && queue.size() < 700; i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null) queue.add(child);
            }
        }
        return bestScore >= 0 ? best : null;
    }

    private AccessibilityNodeInfo findEditableField() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return null;
        AccessibilityNodeInfo focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        if (focused != null && focused.isEditable() && !focused.isPassword()) return focused;
        AccessibilityNodeInfo searchField = null;
        AccessibilityNodeInfo firstEditable = null;
        ArrayDeque<AccessibilityNodeInfo> queue = new ArrayDeque<>();
        queue.add(root);
        int visited = 0;
        while (!queue.isEmpty() && visited++ < 700) {
            AccessibilityNodeInfo node = queue.poll();
            if (node == null) continue;
            if (node.isVisibleToUser() && node.isEditable() && !node.isPassword()) {
                if (isSearchField(node)) { searchField = node; break; }
                if (firstEditable == null) firstEditable = node;
            }
            for (int i = 0; i < node.getChildCount() && queue.size() < 700; i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null) queue.add(child);
            }
        }
        return searchField != null ? searchField : firstEditable;
    }

    private AccessibilityNodeInfo findScrollable() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return null;
        ArrayDeque<AccessibilityNodeInfo> queue = new ArrayDeque<>();
        queue.add(root);
        int visited = 0;
        while (!queue.isEmpty() && visited++ < 600) {
            AccessibilityNodeInfo node = queue.poll();
            if (node == null) continue;
            if (node.isVisibleToUser() && node.isScrollable()) return node;
            for (int i = 0; i < node.getChildCount() && queue.size() < 600; i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null) queue.add(child);
            }
        }
        return null;
    }

    private Rect screenBounds() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        Rect bounds = new Rect();
        if (root != null) root.getBoundsInScreen(bounds);
        if (bounds.isEmpty()) {
            bounds.set(0, 0,
                    getResources().getDisplayMetrics().widthPixels,
                    getResources().getDisplayMetrics().heightPixels);
        }
        return bounds;
    }

    private static String safe(CharSequence cs) {
        return cs == null ? "" : cs.toString().trim();
    }
}
