package com.prashant977.orbit.engine;

/**
 * Session modes, ported from protocol/README.md ("Rules every client keeps"):
 * dry-run is the default and posts nothing; guide never acts; background
 * acts through accessibility without stealing focus where possible; action
 * (desktop "drive") acts directly. Android has no mouse, so BACKGROUND and
 * ACTION both use the Accessibility Service -- BACKGROUND additionally
 * refuses app-switching steps (open app / dev tools) so it stays in the
 * current app, mirroring the Linux client's background mode.
 */
public enum Mode {
    DRY_RUN("dry-run"),
    GUIDE("guide"),
    BACKGROUND("background"),
    ACTION("action");

    public final String wireName;

    Mode(String wireName) { this.wireName = wireName; }

    /** Whether this mode may post input at all. Guide/dry-run never act. */
    public boolean mayAct() { return this == BACKGROUND || this == ACTION; }

    public static Mode parse(String value) {
        if (value == null) return DRY_RUN;
        for (Mode m : values()) {
            if (m.wireName.equalsIgnoreCase(value.trim())
                    || m.name().equalsIgnoreCase(value.trim())) return m;
        }
        return DRY_RUN;
    }
}
