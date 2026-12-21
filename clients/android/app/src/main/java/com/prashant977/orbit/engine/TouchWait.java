package com.prashant977.orbit.engine;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Wait-for-success evaluation for touch events (v2.4). Pure Java:
 * executor polls snapshots; this decides success/timeout honestly.
 */
public final class TouchWait {
    private TouchWait() {}

    public static final class Snapshot {
        public final String foregroundPackage;
        public final Set<String> labels;
        public final String signature;

        public Snapshot(String foregroundPackage, Set<String> labels) {
            this.foregroundPackage = foregroundPackage == null
                    ? "" : foregroundPackage;
            this.labels = labels == null ? new HashSet<>() : labels;
            StringBuilder sb = new StringBuilder(this.foregroundPackage);
            for (String label : this.labels) sb.append('\n').append(label);
            this.signature = Integer.toHexString(sb.toString().hashCode())
                    + ":" + this.labels.size();
        }

        boolean hasText(String wanted) {
            String needle = wanted.toLowerCase(Locale.ROOT).trim();
            for (String label : labels) {
                if (label.toLowerCase(Locale.ROOT).contains(needle)) {
                    return true;
                }
            }
            return false;
        }
    }

    public static final class Verdict {
        public final boolean success;
        public final String reason;
        public Verdict(boolean success, String reason) {
            this.success = success;
            this.reason = reason;
        }
    }

    public static Verdict evaluate(Snapshot before, Snapshot after,
                                   String expect) {
        String e = TouchPlan.normalizeExpect(expect);
        if (after == null) return new Verdict(false, "screen snapshot unavailable");
        if (e.equals("none")) return new Verdict(true, "no wait requested");
        if (e.startsWith("package:")) {
            String pkg = e.substring("package:".length()).trim();
            return after.foregroundPackage.equals(pkg)
                    ? new Verdict(true, "foreground package=" + pkg)
                    : new Verdict(false, "foreground=" + after.foregroundPackage
                            + " expected=" + pkg);
        }
        if (e.startsWith("text_gone:")) {
            String text = e.substring("text_gone:".length()).trim();
            return !after.hasText(text)
                    ? new Verdict(true, "text gone: \"" + text + "\"")
                    : new Verdict(false, "text still visible: \"" + text + "\"");
        }
        if (e.startsWith("text:")) {
            String text = e.substring("text:".length()).trim();
            return after.hasText(text)
                    ? new Verdict(true, "text visible: \"" + text + "\"")
                    : new Verdict(false, "text not visible: \"" + text + "\"");
        }
        if (before == null) return new Verdict(false, "before snapshot unavailable");
        if (e.equals("foreground_change")) {
            return !after.foregroundPackage.equals(before.foregroundPackage)
                    ? new Verdict(true, "foreground "
                            + before.foregroundPackage + "→"
                            + after.foregroundPackage)
                    : new Verdict(false, "foreground unchanged="
                            + after.foregroundPackage);
        }
        // any_change: accessibility tree / visible labels changed.
        return !after.signature.equals(before.signature)
                ? new Verdict(true, "screen changed " + before.signature
                        + "→" + after.signature)
                : new Verdict(false, "screen unchanged " + after.signature);
    }
}
