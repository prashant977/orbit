package com.prashant977.orbit;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.widget.Toast;

/**
 * Termux helpers for the tiny Orbit Brain (llama.cpp) only.
 * Code Studio / VS Code deferred to a later phase (v2.0).
 *
 * Orbit never silently runs shell commands. Git commands are copied to the
 * clipboard and Termux is opened so the user reviews and runs them.
 * (Termux RUN_COMMAND integration is a documented next step; it needs
 * allow-external-apps=true in Termux and an explicit consent flow.)
 */
final class DevTools {

    static final String TERMUX_PACKAGE = "com.termux";

    private DevTools() {}

    static boolean openTermux(Context context) {
        PackageManager pm = context.getPackageManager();
        Intent launch = pm.getLaunchIntentForPackage(TERMUX_PACKAGE);
        if (launch == null) {
            Toast.makeText(context,
                    "Termux is not installed. Install it from F-Droid, not Play Store.",
                    Toast.LENGTH_LONG).show();
            openUrl(context, "https://f-droid.org/packages/com.termux/");
            return false;
        }
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(launch);
        return true;
    }

    static boolean openUrl(Context context, String url) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);
            return true;
        } catch (Exception e) {
            Toast.makeText(context, "Could not open " + url, Toast.LENGTH_LONG).show();
            return false;
        }
    }

    static void copy(Context context, String label, String text) {
        ClipboardManager cm = (ClipboardManager)
                context.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText(label, text));
    }

    /** Copy a git/shell command and open Termux for the user to run it. */
    static String copyCommandAndOpenTermux(Context context, String command) {
        copy(context, "Orbit command", command);
        boolean opened = openTermux(context);
        return "Copied '" + command + "' to clipboard."
                + (opened ? " Termux opened — paste, review, then press Enter."
                          : " Install Termux from F-Droid, then paste and run it.");
    }

    /**
     * Resumable, step-by-step setup. Safe to paste again after Ctrl+C:
     * already-installed packages are skipped, each step prints progress,
     * and pkg failures retry instead of hanging silently at a few percent.
     * Mirrors scripts/termux-setup.sh.
     */
    static final String SETUP_COMMANDS =
            "# Orbit Brain setup (resumable) — paste in Termux, review, Enter\n"
            + "# Only llama.cpp for the tiny Orbit Brain. No VS Code/Code Studio in this phase.\n"
            + "export DEBIAN_FRONTEND=noninteractive\n"
            + "termux-wake-lock || true\n"
            + "echo '[Step 1/4] Updating package lists (retry x3)…'\n"
            + "for i in 1 2 3; do pkg update -y && break || { echo \"pkg update failed (try $i/3). Stuck? termux-change-repo\"; sleep 3; }; done\n"
            + "echo '[Step 2/4] Installing tmux/curl…'\n"
            + "for p in tmux curl; do dpkg -s $p >/dev/null 2>&1 && echo \"  $p already installed ✓\" || pkg install -y $p || pkg install -y $p; done\n"
            + "echo '[Step 3/4] Installing TUR repo (llama.cpp)…'\n"
            + "dpkg -s tur-repo >/dev/null 2>&1 && echo '  tur-repo already installed ✓' || pkg install -y tur-repo\n"
            + "echo '[Step 4/4] Installing llama.cpp…'\n"
            + "dpkg -s llama-cpp >/dev/null 2>&1 && echo '  llama-cpp already installed ✓' || pkg install -y llama-cpp || pkg install -y llama-cpp\n"
            + "termux-setup-storage\n"
            + "echo 'Done. Orbit app se Orbit Brain 0.5B download karo, phir Brain start command chalao.'\n";

    /** Recovery block for a setup stuck at a few percent. */
    static final String RECOVERY_COMMANDS =
            "# Orbit Termux recovery — setup stuck? Paste in Termux, review, Enter.\n"
            + "# First: if a download is frozen, press Ctrl+C in Termux, then paste this.\n"
            + "termux-wake-lock || true\n"
            + "echo 'Checking storage (need ~3 GB free for setup + model)…'\n"
            + "df -h ~\n"
            + "echo 'Repairing half-installed packages…'\n"
            + "dpkg --configure -a || true\n"
            + "apt --fix-broken install -y || true\n"
            + "echo 'Refreshing package lists…'\n"
            + "pkg update -y || echo 'pkg update failed: run termux-change-repo, pick another mirror, then rerun Orbit setup.'\n"
            + "echo 'Recovery done. Now paste Orbit setup again (Setup Dev Engine step 2) — it resumes and skips installed packages.'\n"
            + "# Still stuck at the same %? Change mirror:  termux-change-repo\n"
            + "# Keep Termux in foreground, phone plugged in, Wi-Fi on,\n"
            + "# and disable battery optimisation for Termux in Android Settings.\n";

    static final String SETUP_INSTRUCTIONS =
            "Orbit Brain setup\n\n"
            + "1. Install Termux from F-Droid.\n"
            + "2. Paste the copied setup commands in Termux (llama.cpp only).\n"
            + "3. Download Orbit Brain Qwen2.5-0.5B in the Orbit app.\n"
            + "4. Copy + run the Brain start command in Termux.\n"
            + "5. Orbit app me Test AI connection dabao.\n\n"
            + "Code Studio / VS Code is deferred to a later phase.\n"
            + "Keep the phone plugged in and disable battery optimisation "
            + "for Termux + Orbit.";
}
