package com.weekweeks.app;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/** One review window. Only selection can change here; editing or configuring periods opens a fresh window. */
final class ImportReview {
    static final class Row {
        final int index;
        final ParsedCourse source;
        final boolean missingWeeks;
        ImportPlanner.Decision decision;
        int conflicts;
        Course firstOverlap;
        ImportEventConflicts.Summary eventOverlaps;
        boolean needsPeriods, outsideTerm, missingEventTimes;

        Row(int index, ParsedCourse source) {
            this.index = index;
            this.source = source;
            missingWeeks = source.weeks == null || source.weeks.trim().isEmpty();
        }
        boolean limited() { return decision != null && decision.skipReason == ImportPlanner.SkipReason.LIMIT; }
        boolean attention() {
            return needsPeriods || limited() || conflicts > 0 || outsideTerm || missingEventTimes
                    || (eventOverlaps != null && eventOverlaps.count > 0) || (decision != null && missingWeeks);
        }
        void clash(Course other) {
            if (conflicts++ == 0) firstOverlap = other;
        }
    }

    private final List<Course> existing;
    private final ImportFlowState flow;
    private final LessonSchedule term;
    private final ImportEventConflicts eventIndex;
    private final int maxCourses, maxLength, periods;
    /** A selection change must not inherit colors or allocated ids from an earlier selection. */
    interface Defaults { ImportPlanner.Preparer<Course> newBatch(List<Course> staged); }
    private final Defaults defaults;
    private final List<Row> sourceRows = new ArrayList<>();
    private final Map<Object, List<Course>> occurrences = new IdentityHashMap<>();
    private final Map<String, TimetableRules.WeekParseResult> weeks = new HashMap<>();
    final List<Row> displayRows;
    ImportPlanner.Plan<Course> plan;
    int requiredPeriods, conflicts, duplicates, limited;
    int outsideTerm, eventConflicts, pendingEventChecks, checkedEventCourses;

    ImportReview(ImportFlowState flow, List<Course> existing, LessonSchedule term, int periods,
                 int maxCourses, int maxLength, Defaults defaults) {
        this(flow, existing, term, periods, null, maxCourses, maxLength, defaults);
    }

    /** A null event list means the data could not be read. An empty list is a successful check. */
    ImportReview(ImportFlowState flow, List<Course> existing, LessonSchedule term, List<String> periods,
                 List<PersonalEvent> events, int maxCourses, int maxLength, Defaults defaults) {
        this(flow, existing, term, periods.size(), term == null || events == null ? null
                : new ImportEventConflicts(term, events, periods), maxCourses, maxLength, defaults);
    }

    private ImportReview(ImportFlowState flow, List<Course> existing, LessonSchedule term, int periods,
                         ImportEventConflicts eventIndex, int maxCourses, int maxLength, Defaults defaults) {
        this.flow = flow;
        this.existing = existing;
        this.term = term;
        this.eventIndex = eventIndex;
        this.periods = periods;
        this.maxCourses = maxCourses;
        this.maxLength = maxLength;
        this.defaults = defaults;
        for (ParsedCourse c : flow.items()) sourceRows.add(new Row(sourceRows.size(), c));
        refresh();
        // Group warnings once per flow. Re-sorting on return from the editor can move the edited
        // row off screen even if its neighbor (the saved first visible row) was restored correctly.
        if (flow.initialWarnings == null) {
            flow.initialWarnings = new boolean[sourceRows.size()];
            for (Row row : sourceRows) flow.initialWarnings[row.index] = row.attention();
        }
        displayRows = new ArrayList<>(sourceRows);
        Collections.sort(displayRows, (a, b) -> Boolean.compare(flow.initialWarnings[b.index], flow.initialWarnings[a.index]));
    }

    void toggle(int index) {
        if (!flow.canSubmit()) return;
        flow.select(index, !flow.selected(index));
        refresh();
    }

    boolean needsPeriods() { return requiredPeriods > periods; }
    boolean hasCalendar() { return term != null; }
    boolean canCheckEvents() { return eventIndex != null; }
    boolean allDuplicates() { return duplicates > 0 && duplicates == sourceRows.size() && flow.rejected() == 0; }

    private void refresh() {
        List<Course> staged = new ArrayList<>(existing.size());
        Map<Course, Object> keys = new IdentityHashMap<>();
        for (Course original : existing) {
            Course detached = original.copy();
            staged.add(detached);
            keys.put(detached, original);
        }
        List<Course> incoming = new ArrayList<>();
        Map<Course, Row> rows = new IdentityHashMap<>();
        for (Row row : sourceRows) {
            row.decision = null;
            row.conflicts = 0;
            row.firstOverlap = null;
            row.eventOverlaps = null;
            row.needsPeriods = row.outsideTerm = row.missingEventTimes = false;
            if (!flow.selected(row.index)) continue;
            ParsedCourse item = row.source;
            Course course = new Course();
            course.day = item.day; course.period = item.period; course.endPeriod = item.endPeriod;
            course.name = item.name; course.weeks = item.weeks; course.room = item.room; course.teacher = item.teacher;
            incoming.add(course);
            rows.put(course, row);
            keys.put(course, row);
        }
        plan = ImportPlanner.plan(staged, incoming, maxCourses, maxLength,
                defaults == null ? null : defaults.newBatch(staged));
        requiredPeriods = conflicts = duplicates = limited = 0;
        outsideTerm = eventConflicts = pendingEventChecks = checkedEventCourses = 0;
        for (int i = 0; i < incoming.size(); i++) {
            Row row = rows.get(incoming.get(i));
            row.decision = plan.decisions.get(i);
            if (row.limited()) limited++;
            else if (row.decision.skipReason == ImportPlanner.SkipReason.EXISTS) duplicates++;
            else {
                requiredPeriods = Math.max(requiredPeriods, row.decision.end);
                row.needsPeriods = row.decision.end > periods;
                // Updates change only room/teacher. Count each new timetable entry once, even
                // if a later row updates it or duplicates it within the same import.
                if (term != null && row.decision.action == ImportPlanner.Action.ADD)
                    checkDates(row, incoming.get(i));
            }
        }
        ImportPlanner.visitConflicts(plan, (a, b) -> {
            if (term == null) {
                if (a.day != b.day || a.period > b.endPeriod || b.period > a.endPeriod) return null;
                return TimetableRules.selectionsOverlap(weeks(a.weeks), weeks(b.weeks)) ? b : null;
            }
            if (!LessonSchedule.mayOverlap(a, b)) return null;
            return LessonSchedule.firstOverlap(occurrences(keys.get(a), a), occurrences(keys.get(b), b));
        }, (a, b, overlap) -> {
            conflicts++;
            rows.get(a).clash(overlap);
            Row other = rows.get(b);
            if (other != null) {
                // Two newly added rows have no date overrides. Use the actual matching date on both sides.
                if (other.conflicts == 0 && term != null) other.clash(LessonSchedule.project(a, overlap.actualDate, null));
                else other.clash(a);
            }
        });
    }

    private void checkDates(Row row, Course course) {
        List<Course> dates = occurrences(row, course);
        if (dates.isEmpty()) {
            row.outsideTerm = true;
            outsideTerm++;
        } else if (eventIndex != null) {
            if (!eventIndex.hasTimes(course.period, course.endPeriod)) {
                row.missingEventTimes = true;
                pendingEventChecks++;
                return;
            }
            checkedEventCourses++;
            row.eventOverlaps = eventIndex.check(dates);
            eventConflicts += row.eventOverlaps.count;
        }
    }

    private TimetableRules.WeekParseResult weeks(String expression) {
        TimetableRules.WeekParseResult result = weeks.get(expression);
        if (result == null) weeks.put(expression, result = TimetableRules.parseWeeks(expression));
        return result;
    }

    // Selection and merge can change teacher/room but never scheduling fields for these keys.
    private List<Course> occurrences(Object key, Course course) {
        List<Course> result = occurrences.get(key);
        if (result == null) occurrences.put(key, result = term.inTerm(course));
        return result;
    }
}
