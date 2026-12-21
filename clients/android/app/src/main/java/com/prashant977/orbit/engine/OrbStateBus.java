package com.prashant977.orbit.engine;

import android.os.Handler;
import android.os.Looper;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Tiny in-process state bus so MainActivity, OverlayService and
 * WakeWordService always show the same orb. Mirrors the Swift BuddyModel:
 * one published state, every surface renders it.
 */
public final class OrbStateBus {
    public interface Listener { void onOrbState(OrbState state); }

    private static final List<Listener> LISTENERS = new CopyOnWriteArrayList<>();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile OrbState current = OrbState.IDLE;

    private OrbStateBus() {}

    public static OrbState current() { return current; }

    public static void set(OrbState state) {
        if (state == null || state == current) {
            if (state != null) notifyListeners(state);
            return;
        }
        current = state;
        notifyListeners(state);
    }

    private static void notifyListeners(OrbState state) {
        MAIN.post(() -> {
            for (Listener l : LISTENERS) {
                try { l.onOrbState(state); } catch (Exception ignored) {}
            }
        });
    }

    public static void addListener(Listener listener) {
        if (listener != null && !LISTENERS.contains(listener)) LISTENERS.add(listener);
    }

    public static void removeListener(Listener listener) {
        LISTENERS.remove(listener);
    }
}
