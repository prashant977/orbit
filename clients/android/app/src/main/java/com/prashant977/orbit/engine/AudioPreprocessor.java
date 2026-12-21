package com.prashant977.orbit.engine;

/**
 * Wake audio preprocessing (v2.4): DC/high-pass removal plus smoothed
 * gain normalization for 16 kHz mono PCM16. Pure Java, unit-tested.
 * Quiet Indian/Hinglish speech at arm's length can arrive far below
 * Vosk's comfortable level; loud speech must not clip.
 */
public final class AudioPreprocessor {
    private double prevIn;
    private double prevOut;
    private double gain = 1.0;

    public double gain() { return gain; }

    /** Process in place; returns applied gain. */
    public double process(short[] samples, int count) {
        if (samples == null || count <= 0) return gain;
        int n = Math.min(count, samples.length);
        double sum = 0;
        // One-pole high-pass (~80 Hz at 16 kHz): removes DC/rumble.
        for (int i = 0; i < n; i++) {
            double x = samples[i];
            double y = x - prevIn + 0.995 * prevOut;
            prevIn = x;
            prevOut = y;
            samples[i] = clamp(y);
            sum += y * y;
        }
        double rms = Math.sqrt(sum / n);
        double desired;
        if (rms < 35) {
            // Noise gate: do not amplify digital/room silence into
            // false wake energy; drift back toward unity.
            desired = 1.0;
        } else {
            desired = Math.max(0.45, Math.min(8.0, 2500.0 / rms));
        }
        gain += (desired - gain) * 0.22;
        if (Math.abs(gain - 1.0) > 0.02) {
            for (int i = 0; i < n; i++) {
                samples[i] = clamp(softClip(samples[i] * gain));
            }
        }
        return gain;
    }

    private static double softClip(double v) {
        double limit = 30000;
        if (v > limit) return limit + (v - limit) * 0.12;
        if (v < -limit) return -limit + (v + limit) * 0.12;
        return v;
    }

    private static short clamp(double v) {
        if (v > Short.MAX_VALUE) return Short.MAX_VALUE;
        if (v < Short.MIN_VALUE) return Short.MIN_VALUE;
        return (short) Math.round(v);
    }
}
