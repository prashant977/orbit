package com.prashant977.orbit.engine;

import java.util.Locale;

/**
 * Verification layer (v2.0): every action ends verified-success or
 * failed-with-exact-reason. No silent heard-but-did-nothing.
 */
public final class Verifier {

    private Verifier() {}

    public static final class Verdict {
        public final boolean ok;
        public final String reason;
        Verdict(boolean ok, String reason) {
            this.ok = ok;
            this.reason = reason == null ? "" : reason;
        }
    }

    public static Verdict classify(String stepResult) {
        if (stepResult == null || stepResult.trim().isEmpty()) {
            return new Verdict(false, "empty step result (no verification)");
        }
        String low = stepResult.toLowerCase(Locale.ROOT);
        boolean failed = low.startsWith("step failed")
                || low.contains("nahi mila") || low.contains("nahi mili")
                || low.contains("nahi bhej") || low.contains("verify nahi")
                || low.contains("nahi hua") || low.contains("nahi paya")
                || low.contains("app nahi")
                || low.contains("accessibility service off")
                || low.contains("accessibility off")
                || low.contains("available nahi")
                || low.contains("timeout");
        return new Verdict(!failed, stepResult);
    }

    public static boolean isFailure(String stepResult) {
        return !classify(stepResult).ok;
    }
}
