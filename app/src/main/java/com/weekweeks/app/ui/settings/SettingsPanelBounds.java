package com.weekweeks.app.ui.settings;

/** Pixel-only sizing rules; caller removes system insets and outside margins first. */
public final class SettingsPanelBounds {
    private SettingsPanelBounds() {}

    public static int width(int availableWidth, int preferredMaxWidth) {
        return Math.max(0, Math.min(availableWidth, preferredMaxWidth));
    }

    public static int height(int availableHeight) {
        return Math.max(0, (int) (availableHeight * 0.8f));
    }
}
