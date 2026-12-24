package com.weekweeks.app.ui.timetable;

/** All seven days stay in the grid. Only the number fitting beside the fixed time axis changes. */
public final class WeekGridLayout {
    public final int viewportWidth, rulerWidth, visibleDays, contentWidth;
    public final boolean shortNames;

    public WeekGridLayout(int width, int ruler, float textSize, int fullLabelWidth) {
        viewportWidth = Math.max(1, width);
        rulerWidth = Math.max(0, Math.min(ruler, viewportWidth - 1));
        int available = viewportWidth - rulerWidth;
        // Measure relative to the actual 10sp weekday text, including system/app font scaling.
        float minimum = Math.max(1, textSize * 3);
        visibleDays = available >= 7 * minimum ? 7 : available >= 3 * minimum ? 3 : 1;
        shortNames = available / visibleDays < Math.max(fullLabelWidth, textSize * 3.8f);
        contentWidth = rulerWidth + Math.round(available * 7f / visibleDays);
    }

    public boolean scrollable() { return visibleDays < 7; }

    public int offsetForDay(int day) {
        int first = Math.max(0, Math.min(day, 7 - visibleDays));
        return Math.round(first * (contentWidth - rulerWidth) / 7f);
    }

    public int dayAtOffset(int x) {
        return Math.max(0, Math.min(7 - visibleDays, Math.round(x * 7f / (contentWidth - rulerWidth))));
    }
}
