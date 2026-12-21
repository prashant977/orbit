package com.prashant977.orbit.engine;

/**
 * Setup gate (v2.6): the three states that decide whether a heard
 * command can actually execute, as one pure decision.
 *
 * Video evidence: Accessibility OFF, Always Listening OFF, Output
 * said "Dry-run ON" while the session was listening — the user had
 * no way to tell the task would never execute. The gate drives
 * three big chips at the top of the app plus a plain banner:
 * if Accessibility is OFF or Dry-run/Guide is on, Orbit says the
 * task will NOT execute and offers one-tap fixes, before listening.
 */
public final class SetupGate {

    public final boolean accessibilityOn;
    public final boolean alwaysListeningOn;
    public final Mode mode;

    public SetupGate(boolean accessibilityOn, boolean alwaysListeningOn,
                     Mode mode) {
        this.accessibilityOn = accessibilityOn;
        this.alwaysListeningOn = alwaysListeningOn;
        this.mode = mode == null ? Mode.DRY_RUN : mode;
    }

    /** True when a heard command can really touch the phone. */
    public boolean canExecute() {
        return accessibilityOn && mode == Mode.ACTION;
    }

    /** True when wake-word listening can start a session by voice. */
    public boolean canWake() {
        return alwaysListeningOn;
    }

    public boolean allReady() {
        return canExecute() && canWake();
    }

    public String accessibilityChip() {
        return accessibilityOn ? "✓ Accessibility ON"
                : "✕ Accessibility OFF — tap to fix";
    }

    public String alwaysListeningChip() {
        return alwaysListeningOn ? "✓ Always Listening ON"
                : "✕ Always Listening OFF — tap to ON";
    }

    public String modeChip() {
        switch (mode) {
            case ACTION: return "✓ ACTION — task hoga";
            case GUIDE: return "✕ GUIDE — task NAHI hoga, tap for ACTION";
            default: return "✕ DRY-RUN — task NAHI hoga, tap for ACTION";
        }
    }

    /**
     * One plain banner line. Blocking problems first, in the order
     * the user must fix them; never claims ready when it is not.
     */
    public String banner() {
        if (allReady()) {
            return "✓ Ready: \"Hey Orbit\" bolo, task sach me hoga.";
        }
        StringBuilder sb = new StringBuilder("⚠ Setup adhoora hai — ");
        boolean first = true;
        if (!accessibilityOn) {
            sb.append("Accessibility OFF hai, Orbit screen par tap/type "
                    + "nahi kar sakta");
            first = false;
        }
        if (mode != Mode.ACTION) {
            if (!first) sb.append("; ");
            sb.append(mode == Mode.GUIDE
                    ? "GUIDE mode hai, Orbit sirf bataega"
                    : "DRY-RUN ON hai, Orbit sirf plan dikhaega");
            sb.append(", task execute NAHI hoga");
            first = false;
        }
        if (!alwaysListeningOn) {
            if (!first) sb.append("; ");
            sb.append("Always Listening OFF hai, \"Hey Orbit\" se wake "
                    + "nahi hoga (orb tap / Bolo chalega)");
        }
        sb.append(". Upar wale chips tap karke fix karo.");
        return sb.toString();
    }

    /** Short warning spoken/captioned when a session starts blocked. */
    public String sessionWarning() {
        if (canExecute()) return "";
        if (!accessibilityOn && mode != Mode.ACTION) {
            return "Accessibility OFF aur Dry-run ON hai — task execute "
                    + "nahi hoga. Upar chips se fix karo.";
        }
        if (!accessibilityOn) {
            return "Accessibility OFF hai — screen par action nahi hoga. "
                    + "Upar chip tap karke ON karo.";
        }
        return "Dry-run ON hai — sirf plan dikhega, task nahi hoga. "
                + "ACTION chip tap karo.";
    }
}
