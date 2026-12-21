package com.prashant977.orbit.engine;

import com.prashant977.orbit.R;

/**
 * Orb states, named after the repo artwork (assets/orbit-states.png:
 * Idle, Listening, Thinking, Asking you, Speaking) and the Swift client's
 * BuddyState (app/Sources/OrbitClient/UI/Theme.swift). ASKING is the amber
 * "Orbit asks first" state; it is never skipped for risky steps.
 */
public enum OrbState {
    IDLE("Idle", R.drawable.orb_idle),
    LISTENING("Listening", R.drawable.orb_listening),
    THINKING("Thinking", R.drawable.orb_thinking),
    ASKING("Asking you", R.drawable.orb_asking),
    SPEAKING("Speaking", R.drawable.orb_speaking);

    public final String label;
    public final int drawableRes;

    OrbState(String label, int drawableRes) {
        this.label = label;
        this.drawableRes = drawableRes;
    }
}
