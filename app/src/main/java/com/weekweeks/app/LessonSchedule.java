package com.weekweeks.app;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Applies date-specific edits to the original occurrences, never to the other teaching weeks. */
final class LessonSchedule {
    static final class Change {
        final int source, target, first, last;
        final String room;
        Change(int source, int target, int first, int last, String room) {
            this.source = source; this.target = target; this.first = first; this.last = last; this.room = room;
        }
    }
    final int start, end;
    // A render/import review owns this snapshot. Reuse each local date and parsed rule across rows.
    private final int[] mondays;
    private final int[][] dates;
    private final java.util.Map<String, TimetableRules.WeekParseResult> rules = new java.util.HashMap<>();

    LessonSchedule(long termStart, long termEnd) {
        start = ScheduleDay.at(termStart); end = ScheduleDay.at(termEnd);
        int weeks = Math.min(TimetableRules.MAX_WEEK, Math.max(0, AgendaDates.week(termStart, termEnd)));
        mondays = new int[weeks + 1]; // The sentinel also bounds dates beyond MAX_WEEK.
        dates = new int[weeks][7];
        java.util.Calendar monday = java.util.Calendar.getInstance();
        monday.setTimeInMillis(TimetableRules.weekAnchorMillis(termStart));
        for (int i = 0; i <= weeks; i++) {
            mondays[i] = ScheduleDay.of(monday);
            monday.add(java.util.Calendar.DATE, 7);
        }
    }

    private int week(int date) {
        int index = java.util.Arrays.binarySearch(mondays, date);
        return index >= 0 ? index + 1 : -index - 1;
    }

    private int date(int week, int day) {
        int[] row = dates[week - 1];
        if (row[day] == 0) row[day] = day == 0 ? mondays[week - 1] : ScheduleDay.shift(mondays[week - 1], day);
        return row[day];
    }

    private TimetableRules.WeekParseResult rule(Course course) {
        TimetableRules.WeekParseResult parsed = rules.get(course.weeks);
        if (parsed == null) rules.put(course.weeks, parsed = TimetableRules.parseWeeks(course.weeks));
        return parsed;
    }

    /** Next non-overridden lesson. Moved lessons must be compared by their own date and periods. */
    long nextRegularStart(Course series, int today, int minutes, long now) {
        if (series.temporary || series.invalidWeeks || minutes < 0 || today > end) return -1;
        TimetableRules.WeekParseResult rule = rule(series);
        if (!rule.valid) return -1;
        for (int w = Math.max(1, week(today)); w <= dates.length; w++) {
            if (rule.explicit && !rule.weeks[w]) continue;
            int source = date(w, series.day);
            if (source < today || source < start || source > end || series.changes.containsKey(source)) continue;
            long at = ScheduleDay.time(source, minutes);
            if (at > now) return at;
        }
        return -1;
    }
    /** Result contains the original date and actual date, even after moving across weeks. */
    List<Course> between(Course series, int from, int to) {
        List<Course> out = new ArrayList<>();
        if (series.temporary || from > end || to < start || from > to) return out;
        TimetableRules.WeekParseResult rule = rule(series);
        int firstWeek = Math.max(1, week(Math.max(start, from)));
        int lastWeek = Math.min(dates.length, week(Math.min(end, to)));
        for (int w=firstWeek; w<=lastWeek; w++) {
            if (rule.explicit && !series.invalidWeeks && !rule.weeks[w]) continue;
            int source = date(w, series.day);
            if (source < start || source > end || source < from || source > to || series.changes.containsKey(source)) continue;
            out.add(project(series,source,null));
        }
        for (Change change : series.changes.values()) {
            if (change.target != 0 && change.target >= from && change.target <= to && active(series,change.source,rule)
                    && change.target >= start && change.target <= end) out.add(project(series,change.source,change));
        }
        return out;
    }

    List<Course> inTerm(Course series) {
        List<Course> occurrences = between(series, start, end);
        Collections.sort(occurrences, (a, b) -> Integer.compare(a.actualDate, b.actualDate));
        return occurrences;
    }

    /** Both inputs come from inTerm; comparing a list with itself detects distinct moved lessons. */
    static Course firstOverlap(List<Course> incoming, List<Course> existing) {
        int earliest = 0;
        for (Course lesson : incoming) {
            while (earliest < existing.size() && existing.get(earliest).actualDate < lesson.actualDate) earliest++;
            for (int i = earliest; i < existing.size(); i++) {
                Course other = existing.get(i);
                if (other.actualDate != lesson.actualDate) break;
                if (other != lesson && overlaps(lesson, other)) return other;
            }
        }
        return null;
    }

    private static boolean periodsOverlap(Course left, Course right) {
        return left.period <= right.endPeriod && right.period <= left.endPeriod;
    }

    static boolean overlaps(Course left, Course right) {
        return left.actualDate != 0 && left.actualDate == right.actualDate && periodsOverlap(left, right);
    }

    /** Quick rejection only. A common nominal slot still needs an in-term date. */
    static boolean mayOverlap(Course left, Course right) {
        return !left.temporary && !right.temporary && (!left.changes.isEmpty() || !right.changes.isEmpty()
                || (left.day == right.day && periodsOverlap(left, right)));
    }

    Course editConflict(Course draft, List<Course> occurrences, List<Course> saved) {
        Course withinDraft = firstOverlap(occurrences, occurrences);
        if (withinDraft != null) return withinDraft;
        if (occurrences.isEmpty()) return null;
        for (Course series : saved) {
            if ((draft.id != 0 && series.id == draft.id) || !mayOverlap(draft, series)) continue;
            Course conflict = firstOverlap(occurrences, inTerm(series));
            if (conflict != null) return conflict;
        }
        return null;
    }

    boolean active(Course series, int source) { return active(series, source, rule(series)); }
    private boolean active(Course series, int source, TimetableRules.WeekParseResult rule) {
        if (source < start || source > end) return false;
        int w = week(source);
        return w >= 1 && w <= dates.length && date(w, series.day) == source
                && (series.invalidWeeks || (rule.valid && (!rule.explicit || rule.weeks[w])));
    }
    static Course project(Course series, int source, Change change) {
        Course c = series.copyFields(); c.sourceDate=source; c.actualDate=change==null?source:change.target;
        if (change!=null && change.target!=0) {
            c.day=ScheduleDay.weekday(change.target); c.period=change.first; c.endPeriod=change.last; c.room=change.room;
        }
        return c;
    }
}
