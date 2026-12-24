package com.weekweeks.app;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Event occurrences and slot summaries belong to one review, never to the saved timetable. */
final class ImportEventConflicts {
    static final class Summary {
        int count;
        ScheduleConflicts.Hit first;

        private void add(Summary slot) {
            count += slot.count;
            // LessonSchedule.inTerm returns lessons in chronological order.
            if (first == null) first = slot.first;
        }
    }

    private final LessonSchedule term;
    private final List<PersonalEvent> events;
    private final int[] starts, ends;
    private Map<Integer, Day> days;

    ImportEventConflicts(LessonSchedule term, List<PersonalEvent> events, List<String> periods) {
        this.term = term;
        this.events = events;
        int size = StoredTimetableSnapshot.validatePeriods(periods) ? periods.size() : 0;
        starts = new int[size + 1];
        ends = new int[size + 1];
        for (int i = 1; i <= size; i++) {
            String[] range = periods.get(i - 1).split("-");
            starts[i] = StoredTimetableSnapshot.clockMinutes(range[0]);
            ends[i] = StoredTimetableSnapshot.clockMinutes(range[1]);
        }
    }

    boolean hasTimes(int first, int last) {
        return first > 0 && last >= first && last < ends.length;
    }

    /** Only called for new classes with actual teaching dates and fully configured periods. */
    Summary check(List<Course> lessons) {
        Summary result = new Summary();
        if (events.isEmpty()) return result;
        if (days == null) indexEvents();
        for (Course lesson : lessons) {
            Day day = days.get(lesson.actualDate);
            if (day != null) result.add(day.check(lesson));
        }
        return result;
    }

    private void indexEvents() {
        days = new HashMap<>();
        for (PersonalEvent series : events) {
            // Includes moved instances even if their original date lies outside this term.
            for (PersonalEvent event : EventSeries.between(series, term.start, term.end)) {
                int date = ScheduleDay.of(event);
                Day day = days.get(date);
                if (day == null) days.put(date, day = new Day());
                // Only the title and clock minutes are needed. Share regular instances.
                day.events.add(series.changes.containsKey(event.sourceDate) ? event : series);
            }
        }
    }

    private final class Day {
        final List<PersonalEvent> events = new ArrayList<>();
        final Map<Integer, Summary> slots = new HashMap<>();

        // Hundreds of classes can share a slot. Keep one example instead of allocating every hit.
        Summary check(Course lesson) {
            int key = lesson.period * ends.length + lesson.endPeriod;
            Summary result = slots.get(key);
            if (result != null) return result;
            result = new Summary();
            int start = starts[lesson.period], end = ends[lesson.endPeriod];
            for (PersonalEvent event : events) {
                int minutes = ScheduleConflicts.overlap(start, end, event.startMinutes, event.endMinutes);
                if (minutes < 0) continue;
                result.count++;
                int at = Math.max(start, event.startMinutes);
                if (result.first == null || at < result.first.start) {
                    result.first = new ScheduleConflicts.Hit(lesson.actualDate, event.title, minutes,
                            at, minutes == 0 ? PersonalEvent.NO_END : Math.min(end, event.endMinutes));
                }
            }
            slots.put(key, result);
            return result;
        }
    }
}
