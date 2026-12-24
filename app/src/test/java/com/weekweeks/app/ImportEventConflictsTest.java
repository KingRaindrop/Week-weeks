package com.weekweeks.app;

import org.junit.Test;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import static org.junit.Assert.*;

public class ImportEventConflictsTest {
    private static final List<String> TIMES = Arrays.asList("08:00-08:45", "08:55-09:40");
    private static final int MONDAY = 20300304;

    private static LessonSchedule term() {
        return new LessonSchedule(ScheduleDay.millis(MONDAY), ScheduleDay.millis(20300331));
    }

    private static ParsedCourse course(String name, int period, String weeks) {
        ParsedCourse c = new ParsedCourse();
        c.name = name;
        c.day = 0;
        c.period = c.endPeriod = period;
        c.weeks = weeks;
        return c;
    }

    private static PersonalEvent event(String title, int date, int start, int end) {
        PersonalEvent e = new PersonalEvent();
        e.title = title;
        ScheduleDay.set(e, date);
        e.startMinutes = start;
        e.endMinutes = end;
        return e;
    }

    private static ImportReview review(ImportFlowState flow, List<PersonalEvent> events) {
        return new ImportReview(flow, Collections.emptyList(), term(), TIMES, events, 200, 60, null);
    }

    @Test public void fiveCategoriesStayIndependentAcrossSelectionChanges() {
        ParsedCourse math = course("Math", 1, "1");
        ImportFlowState flow = new ImportFlowState(Arrays.asList(math, course("Art", 1, "1"), math,
                course("Next term", 2, "5")), "PDF", null);
        flow.issues.put(PdfCourseParser.Issue.NAME, 2);
        flow.issues.put(PdfCourseParser.Issue.PERIOD, 1);
        ImportReview model = review(flow, Collections.singletonList(event("Lunch", MONDAY, 510, 550)));
        assertEquals(1, model.conflicts);
        assertEquals(2, model.eventConflicts);
        assertEquals(1, model.duplicates);
        assertEquals(1, model.outsideTerm);
        assertEquals(3, flow.rejected());
        model.toggle(0);
        assertNull(model.displayRows.get(0).eventOverlaps);
        assertEquals(0, model.duplicates);
        assertEquals(2, model.eventConflicts); // The former duplicate becomes a new class.
        model.toggle(2);
        model.toggle(3);
        assertEquals(0, model.conflicts);
        assertEquals(1, model.eventConflicts);
        assertEquals(0, model.outsideTerm);
        assertEquals(3, flow.rejected());
        model.toggle(0);
        assertEquals(2, model.eventConflicts);
    }

    @Test public void recurrenceUsesActualDatesAndMatchesManualEditorForHiddenAndMovedEvents() {
        PersonalEvent weekly = event("Meeting", MONDAY, 510, 545);
        weekly.repeat = EventSeries.WEEKLY;
        weekly.weekdays = 1;
        weekly.showInTimetable = false;
        weekly.changes.put(MONDAY, null);
        weekly.changes.put(20300311, event("Moved out", 20300402, 485, 530));
        weekly.changes.put(20300401, event("Moved in", 20300318, 488, PersonalEvent.NO_END));
        List<PersonalEvent> events = Arrays.asList(weekly, event("Ends at start", MONDAY, 450, 480),
                event("Starts at end", MONDAY, 525, PersonalEvent.NO_END));
        ImportReview model = review(new ImportFlowState(Collections.singletonList(
                course("Math", 1, "1-4")), "TXT", null), events);
        assertEquals(3, model.eventConflicts);
        List<ScheduleConflicts.Hit> hits = ScheduleConflicts.find(
                term().inTerm(model.plan.candidate.get(0)), events, TIMES, true);
        assertEquals(hits.size(), model.eventConflicts);
        ScheduleConflicts.Hit first = model.displayRows.get(0).eventOverlaps.first;
        assertEquals("Moved in", first.name);
        assertEquals(20300318, first.date);
        assertEquals(488, first.start);
        assertEquals(PersonalEvent.NO_END, first.end);
        assertEquals(0, first.minutes);
        assertEquals(3, weekly.changes.size());
    }

    @Test public void missingCalendarLockedDataAndUnconfiguredPeriodsAreNotReportedAsClear() {
        ImportFlowState flow = new ImportFlowState(Arrays.asList(course("Early", 1, "1"),
                course("Late", 3, "1")), "CSV", null);
        List<PersonalEvent> events = Arrays.asList(event("Morning", MONDAY, 450, 490),
                event("Late meeting", MONDAY, 605, 630));
        ImportReview noCalendar = new ImportReview(flow, Collections.emptyList(), null, TIMES, events, 200, 60, null);
        assertFalse(noCalendar.hasCalendar());
        assertFalse(noCalendar.canCheckEvents());
        assertFalse(review(flow, null).canCheckEvents());
        ImportReview model = review(flow, events);
        assertEquals(1, model.eventConflicts);
        assertEquals(1, model.checkedEventCourses);
        assertEquals(1, model.pendingEventChecks);
        // The first, calendar-free preview prioritized the late row. Subsequent reviews keep that order.
        assertEquals(0, model.displayRows.get(1).index);
        ScheduleConflicts.Hit hit = model.displayRows.get(1).eventOverlaps.first;
        assertEquals(480, hit.start);
        assertEquals(490, hit.end);
        assertEquals(10, hit.minutes);
        model.toggle(0);
        assertEquals(0, model.checkedEventCourses);
        assertEquals(1, model.pendingEventChecks);
        flow.configurePeriods();
        flow.periodsSaved();
        List<String> fixed = new ArrayList<>(TIMES);
        fixed.add("10:00-10:45");
        ImportReview reopened = new ImportReview(flow, Collections.emptyList(), term(), fixed, events, 200, 60, null);
        assertEquals(1, reopened.eventConflicts);
        assertEquals(0, reopened.pendingEventChecks);
        flow.edit(1);
        flow.draft().period = flow.draft().endPeriod = 2;
        flow.endEdit(true);
        assertEquals(0, review(flow, events).eventConflicts);
    }

    @Test public void metadataUpdatesAndCapacitySkipsDoNotAddNewConflicts() {
        Course saved = new Course();
        saved.name = "Math";
        saved.weeks = "1";
        saved.period = 1;
        ParsedCourse moved = course("Math", 1, "1");
        moved.room = "New room";
        ImportFlowState flow = new ImportFlowState(Arrays.asList(moved, course("Over", 1, "1")), "CSV", null);
        ImportReview model = new ImportReview(flow, Collections.singletonList(saved), term(), TIMES,
                Collections.singletonList(event("Meeting", MONDAY, 481, 500)), 1, 60, null);
        assertEquals(1, model.plan.result.updated);
        assertEquals(1, model.limited);
        assertEquals(0, model.eventConflicts);
        assertEquals(0, model.conflicts);
        assertEquals("", saved.room);
    }

    @Test public void denseReviewCountsEveryOccurrenceWithoutAllocatingEveryHit() {
        List<ParsedCourse> rows = new ArrayList<>();
        List<PersonalEvent> events = new ArrayList<>();
        for (int i = 0; i < 200; i++) rows.add(course("Lab " + i, 1, "1-30"));
        for (int i = 0; i < 300; i++) {
            PersonalEvent e = event("Club " + i, MONDAY, 490, 510);
            e.repeat = EventSeries.DAILY;
            events.add(e);
        }
        LessonSchedule term = new LessonSchedule(ScheduleDay.millis(MONDAY),
                ScheduleDay.millis(ScheduleDay.shift(MONDAY, 209)));
        ImportReview model = new ImportReview(new ImportFlowState(rows, "CSV", null), Collections.emptyList(),
                term, TIMES, events, 200, 60, null);
        assertEquals(200 * 30 * 300, model.eventConflicts);
        assertEquals(19900, model.conflicts);
        assertSame(model.displayRows.get(0).eventOverlaps.first, model.displayRows.get(199).eventOverlaps.first);
        model.toggle(17);
        assertEquals(199 * 30 * 300, model.eventConflicts);
    }
}
