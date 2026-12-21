package com.prashant977.orbit;

import android.content.Context;
import android.content.SharedPreferences;

/** Small persisted settings shared by the app, orb overlay and wake service. */
final class OrbitPrefs {
    static final String NAME = "orbit_prefs";
    static final String KEY_ORB_SIZE_DP = "orb_size_dp";
    static final String KEY_WAKE_ENABLED = "wake_enabled";
    static final String KEY_ALWAYS_PAUSED = "always_listening_paused";
    static final String KEY_SESSION_SPEAKER = "session_speaker_on";
    static final String KEY_MODEL_DOWNLOAD_ID = "model_download_id";
    static final String KEY_MODEL_DOWNLOAD_LARGE = "model_download_large";
    static final String KEY_AI_ENDPOINT = "ai_endpoint";
    static final String KEY_AI_TIMEOUT_SECONDS = "ai_timeout_seconds";
    static final String KEY_AI_ENABLED = "ai_actions_enabled";
    static final String KEY_AI_MODEL = "ai_model"; // legacy = coder model
    static final String KEY_PLANNER_MODEL = "planner_model";
    static final String KEY_CODER_MODEL = "coder_model";
    static final String KEY_FAST_MODE = "fast_mode";
    static final String KEY_VOSK_MODEL = "vosk_model";
    static final String KEY_WAKE_PAUSE_SCREEN_OFF = "wake_pause_screen_off";
    static final String KEY_WAKE_PAUSE_LOW_BATTERY = "wake_pause_low_battery";
    static final String KEY_MODE = "mode"; // action|dry_run|guide
    static final String DEFAULT_PLANNER_MODEL = "qwen2.5-0.5b-instruct"; // Orbit Brain tiny
    static final String DEFAULT_CODER_MODEL = "qwen2.5-coder-3b-instruct";
    static final String DEFAULT_AI_ENDPOINT = "http://127.0.0.1:8081";
    static final int DEFAULT_AI_TIMEOUT_SECONDS = 90; // v0.9: 3B cold plan
    static final String KEY_AI_TIMEOUT_V9 = "ai_timeout_v9_migrated";

    static final int ORB_SIZE_MIN_DP = 48;
    static final int ORB_SIZE_MAX_DP = 120;
    static final int ORB_SIZE_DEFAULT_DP = 60;

    private OrbitPrefs() {}

    static SharedPreferences get(Context context) {
        return context.getSharedPreferences(NAME, Context.MODE_PRIVATE);
    }

    static int clampOrbSize(int dp) {
        return Math.max(ORB_SIZE_MIN_DP, Math.min(ORB_SIZE_MAX_DP, dp));
    }

    static int orbSizeDp(Context context) {
        return clampOrbSize(get(context).getInt(KEY_ORB_SIZE_DP, ORB_SIZE_DEFAULT_DP));
    }

    static void setOrbSizeDp(Context context, int dp) {
        get(context).edit().putInt(KEY_ORB_SIZE_DP, clampOrbSize(dp)).apply();
    }

    static boolean wakeEnabled(Context context) {
        return get(context).getBoolean(KEY_WAKE_ENABLED, false);
    }

    static void setWakeEnabled(Context context, boolean enabled) {
        get(context).edit().putBoolean(KEY_WAKE_ENABLED, enabled)
                .putBoolean(KEY_ALWAYS_PAUSED, false).apply();
    }

    /** Always Listening is opt-in once, then remembered across restarts. */
    static boolean alwaysPaused(Context context) {
        return get(context).getBoolean(KEY_ALWAYS_PAUSED, false);
    }

    static void setAlwaysPaused(Context context, boolean paused) {
        get(context).edit().putBoolean(KEY_ALWAYS_PAUSED, paused).apply();
    }

    static boolean sessionSpeaker(Context context) {
        return get(context).getBoolean(KEY_SESSION_SPEAKER, true);
    }

    static void setSessionSpeaker(Context context, boolean on) {
        get(context).edit().putBoolean(KEY_SESSION_SPEAKER, on).apply();
    }

    static String aiEndpoint(Context context) {
        String value = get(context).getString(KEY_AI_ENDPOINT, DEFAULT_AI_ENDPOINT);
        return value == null || value.trim().isEmpty()
                ? DEFAULT_AI_ENDPOINT : value.trim();
    }

    static void setAiEndpoint(Context context, String endpoint) {
        get(context).edit().putString(KEY_AI_ENDPOINT,
                endpoint == null || endpoint.trim().isEmpty()
                        ? DEFAULT_AI_ENDPOINT : endpoint.trim()).apply();
    }

    /** Optional local Brain toggle (v2.2): default OFF. Simple
     *  skills run instantly with no AI wait and no API key; the
     *  local Brain is only an offline fallback if already set up.
     *  One-time migration turns the old default-ON setting off. */
    static boolean aiEnabled(Context context) {
        SharedPreferences prefs = get(context);
        if (!prefs.getBoolean("ai_default_off_v22", false)) {
            prefs.edit().putBoolean("ai_default_off_v22", true)
                    .putBoolean(KEY_AI_ENABLED, false).apply();
            return false;
        }
        return prefs.getBoolean(KEY_AI_ENABLED, false);
    }

    static void setAiEnabled(Context context, boolean enabled) {
        get(context).edit().putBoolean(KEY_AI_ENABLED, enabled).apply();
    }

    /** Fast planner model for actions (v1.0). Default Qwen2.5-1.5B. */
    static String plannerModel(Context context) {
        String value = get(context).getString(KEY_PLANNER_MODEL, DEFAULT_PLANNER_MODEL);
        return value == null || value.trim().isEmpty()
                ? DEFAULT_PLANNER_MODEL : value.trim();
    }
    static void setPlannerModel(Context context, String model) {
        get(context).edit().putString(KEY_PLANNER_MODEL,
                model == null || model.trim().isEmpty()
                        ? DEFAULT_PLANNER_MODEL : model.trim()).apply();
    }
    /** Coder model for Code Studio only. Legacy ai_model migrates here. */
    static String coderModel(Context context) {
        String value = get(context).getString(KEY_CODER_MODEL, null);
        if (value == null || value.trim().isEmpty()) {
            value = get(context).getString(KEY_AI_MODEL, DEFAULT_CODER_MODEL);
        }
        return value == null || value.trim().isEmpty()
                ? DEFAULT_CODER_MODEL : value.trim();
    }
    static void setCoderModel(Context context, String model) {
        String v = model == null || model.trim().isEmpty()
                ? DEFAULT_CODER_MODEL : model.trim();
        get(context).edit().putString(KEY_CODER_MODEL, v)
                .putString(KEY_AI_MODEL, v).apply();
    }
    static String aiModel(Context context) { return plannerModel(context); }
    static void setAiModel(Context context, String model) {
        setPlannerModel(context, model);
    }
    /** Persisted mode: user choice survives restart (v1.1). Default
     *  dry-run only until the user first chooses ACTION. */
    static String mode(Context context) {
        String v = get(context).getString(KEY_MODE, "dry_run");
        return v == null ? "dry_run" : v;
    }
    static void setMode(Context context, String mode) {
        get(context).edit().putString(KEY_MODE,
                mode == null ? "dry_run" : mode).apply();
    }

    static boolean fastMode(Context context) {
        return get(context).getBoolean(KEY_FAST_MODE, true);
    }
    static void setFastMode(Context context, boolean on) {
        get(context).edit().putBoolean(KEY_FAST_MODE, on).apply();
    }

    static int aiTimeoutSeconds(Context context) {
        SharedPreferences prefs = get(context);
        int value = prefs.getInt(KEY_AI_TIMEOUT_SECONDS,
                DEFAULT_AI_TIMEOUT_SECONDS);
        // v0.9 migration: the old 45s default timed out on-device with
        // the 3B model; bump it once to 90s (user can change it after).
        if (!prefs.getBoolean(KEY_AI_TIMEOUT_V9, false)) {
            if (value <= 45) value = DEFAULT_AI_TIMEOUT_SECONDS;
            prefs.edit().putBoolean(KEY_AI_TIMEOUT_V9, true)
                    .putInt(KEY_AI_TIMEOUT_SECONDS, value).apply();
        }
        return Math.max(10, Math.min(180, value));
    }

    static void setAiTimeoutSeconds(Context context, int seconds) {
        get(context).edit().putInt(KEY_AI_TIMEOUT_SECONDS,
                Math.max(10, Math.min(180, seconds))).apply();
    }

    /** Offline Vosk wake model id (v2.1). Default Indian English. */
    static String voskModel(Context context) {
        String v = get(context).getString(KEY_VOSK_MODEL,
                com.prashant977.orbit.engine.VoskWakeGrammar.MODEL_EN_IN);
        return v == null || v.trim().isEmpty()
                ? com.prashant977.orbit.engine.VoskWakeGrammar.MODEL_EN_IN
                : v.trim();
    }
    static void setVoskModel(Context context, String modelId) {
        get(context).edit().putString(KEY_VOSK_MODEL, modelId).apply();
    }
    /** Pause wake listening while screen is off (battery saver). */
    static boolean wakePauseScreenOff(Context context) {
        return get(context).getBoolean(KEY_WAKE_PAUSE_SCREEN_OFF, false);
    }
    static void setWakePauseScreenOff(Context context, boolean on) {
        get(context).edit().putBoolean(KEY_WAKE_PAUSE_SCREEN_OFF, on).apply();
    }
    /** Pause wake listening below 15% battery / Battery Saver. */
    static boolean wakePauseLowBattery(Context context) {
        return get(context).getBoolean(KEY_WAKE_PAUSE_LOW_BATTERY, true);
    }
    // Termux CLI bridge (v2.2, subscription login, no API key).
    static String bridgeProvider(Context context) {
        String v = get(context).getString("bridge_provider", "none");
        return v == null || v.trim().isEmpty() ? "none" : v.trim();
    }
    static void setBridgeProvider(Context context, String provider) {
        // Changing provider invalidates prior verification (v2.3).
        get(context).edit().putString("bridge_provider",
                provider == null ? "none" : provider.trim())
                .remove("bridge_verified_provider")
                .remove("bridge_verified_fp").apply();
    }
    static String bridgeVerifiedProvider(Context context) {
        String v = get(context).getString("bridge_verified_provider", "");
        return v == null ? "" : v.trim();
    }
    static String bridgeVerifiedFingerprint(Context context) {
        String v = get(context).getString("bridge_verified_fp", "");
        return v == null ? "" : v.trim();
    }
    static void setBridgeVerified(Context context, String provider,
                                  String fingerprint) {
        get(context).edit()
                .putString("bridge_verified_provider",
                        provider == null ? "" : provider.trim())
                .putString("bridge_verified_fp",
                        fingerprint == null ? "" : fingerprint.trim())
                .apply();
    }
    static void clearBridgeVerified(Context context) {
        get(context).edit().remove("bridge_verified_provider")
                .remove("bridge_verified_fp").apply();
    }
    static String bridgeToken(Context context) {
        String v = get(context).getString("bridge_token", "");
        return v == null ? "" : v.trim();
    }
    static void setBridgeToken(Context context, String token) {
        String old = bridgeToken(context);
        String next = token == null ? "" : token.trim();
        if (!old.equals(next)) clearBridgeVerified(context);
        get(context).edit().putString("bridge_token",
                token == null ? "" : token.trim()).apply();
    }
    /** Wake sensitivity 0..100 (v2.4 calibration). Default 70. */
    static int wakeSensitivity(Context context) {
        return com.prashant977.orbit.engine.WakeCalibration
                .clampSensitivity(get(context).getInt("wake_sensitivity", 70));
    }
    static void setWakeSensitivity(Context context, int value) {
        get(context).edit().putInt("wake_sensitivity",
                com.prashant977.orbit.engine.WakeCalibration
                        .clampSensitivity(value)).apply();
    }
    /** Require hey/hello/hi/suno; bare "Orbit" alone will not wake. */
    static boolean wakeRequirePhrase(Context context) {
        return get(context).getBoolean("wake_require_phrase", false);
    }
    static void setWakeRequirePhrase(Context context, boolean on) {
        get(context).edit().putBoolean("wake_require_phrase", on).apply();
    }
    /** Orb caption text bubble (v2.4). Default ON in session. */
    static boolean captionsEnabled(Context context) {
        return get(context).getBoolean("orb_captions", true);
    }
    static void setCaptionsEnabled(Context context, boolean on) {
        get(context).edit().putBoolean("orb_captions", on).apply();
    }
    static void setWakePauseLowBattery(Context context, boolean on) {
        get(context).edit().putBoolean(KEY_WAKE_PAUSE_LOW_BATTERY, on).apply();
    }
}
