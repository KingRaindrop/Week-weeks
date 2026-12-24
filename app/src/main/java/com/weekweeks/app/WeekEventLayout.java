package com.weekweeks.app;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Pure presentation rules for the independent event strip above the period grid. */
final class WeekEventLayout {
    static final int PREVIEW_COUNT = 2;

    interface Item {
        int eventDay();
        int eventStartMinutes();
        long eventId();
    }

    private WeekEventLayout() {}

    /** Classify once per binding. Both strip sizing and card creation read the same sorted rows. */
    static <T extends Item> List<List<T>> byDay(List<T> events) {
        List<List<T>> days = new ArrayList<>(7);
        for (int day = 0; day < 7; day++) days.add(new ArrayList<>());
        if (events != null) for (T event : events) {
            if (event == null) continue;
            int day = event.eventDay();
            if (day >= 0 && day < days.size()) days.get(day).add(event);
        }
        for (List<T> rows : days) Collections.sort(rows, (first, second) -> {
            int byTime = Integer.compare(first.eventStartMinutes(), second.eventStartMinutes());
            return byTime != 0 ? byTime : Long.compare(first.eventId(), second.eventId());
        });
        return days;
    }

    static int visibleCount(int count, boolean expanded) {
        return expanded ? Math.max(0, count) : Math.min(PREVIEW_COUNT, Math.max(0, count));
    }

    static int hiddenCount(int count, boolean expanded) {
        return Math.max(0, count) - visibleCount(count, expanded);
    }
}
