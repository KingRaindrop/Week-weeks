package com.weekweeks.app.theme;

/** App-relative text scaling; the platform's own font-size preference is preserved. */
public final class FontSizeRules {
    public static final int MIN = 85;
    public static final int MAX = 125;
    public static final int STEP = 5;
    public static final int DEFAULT = 100;

    private FontSizeRules() { }

    public static int normalize(int percent) {
        int bounded = Math.max(MIN, Math.min(MAX, percent));
        return MIN + Math.round((bounded - MIN) / (float) STEP) * STEP;
    }

    public static int fromProgress(int progress) {
        return MIN + Math.max(0, Math.min((MAX - MIN) / STEP, progress)) * STEP;
    }

    public static int toProgress(int percent) {
        return (normalize(percent) - MIN) / STEP;
    }

    public static float combinedScale(float systemScale, int percent) {
        float base = Float.isNaN(systemScale) || Float.isInfinite(systemScale) || systemScale <= 0
                ? 1f : systemScale;
        return base * normalize(percent) / 100f;
    }
}
