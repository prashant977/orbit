package com.prashant977.orbit.engine;

/**
 * Microphone level maths (v2.1). Pure Java, unit-tested.
 * Proves whether audio is actually reaching Orbit: the v2.0 evidence
 * (mic test heard=false, error=7 loops) could not distinguish a dead
 * mic from a deaf recognizer. RMS/peak over PCM16 frames can.
 */
public final class AudioLevel {

    private AudioLevel() {}

    /** RMS level in dBFS for PCM16 samples; -99 for silence/empty. */
    public static float rmsDb(short[] samples, int count) {
        if (samples == null || count <= 0) return -99f;
        int n = Math.min(count, samples.length);
        double sum = 0;
        for (int i = 0; i < n; i++) {
            double s = samples[i] / 32768.0;
            sum += s * s;
        }
        double rms = Math.sqrt(sum / n);
        if (rms <= 0.00001) return -99f;
        return (float) (20 * Math.log10(rms));
    }

    /** Peak level in dBFS; -99 for silence/empty. */
    public static float peakDb(short[] samples, int count) {
        if (samples == null || count <= 0) return -99f;
        int n = Math.min(count, samples.length);
        int peak = 0;
        for (int i = 0; i < n; i++) {
            int v = Math.abs((int) samples[i]);
            if (v > peak) peak = v;
        }
        if (peak == 0) return -99f;
        return (float) (20 * Math.log10(peak / 32768.0));
    }

    /** Human bar for diagnostics, e.g. "██████░░░░ -32 dB". */
    public static String bar(float db) {
        int filled;
        if (db <= -90) filled = 0;
        else filled = Math.max(0, Math.min(10, Math.round((db + 60) / 6f)));
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 10; i++) sb.append(i < filled ? '█' : '░');
        sb.append(' ');
        if (db <= -90) sb.append("silent");
        else sb.append(Math.round(db)).append(" dB");
        return sb.toString();
    }

    /** Raw RMS amplitude (0..32768) for diagnostics. */
    public static double rawRms(short[] samples, int count) {
        if (samples == null || count <= 0) return 0;
        int n = Math.min(count, samples.length);
        double sum = 0;
        for (int i = 0; i < n; i++) sum += (double) samples[i] * samples[i];
        return Math.sqrt(sum / n);
    }

    /** Exact digital silence: every sample zero (mic muted/held). */
    public static boolean isDigitalSilence(short[] samples, int count) {
        if (samples == null || count <= 0) return true;
        int n = Math.min(count, samples.length);
        for (int i = 0; i < n; i++) if (samples[i] != 0) return false;
        return true;
    }

    /** True when a frame is effectively digital silence. */
    public static boolean isSilent(float rmsDb) {
        return rmsDb < -70f;
    }
}
