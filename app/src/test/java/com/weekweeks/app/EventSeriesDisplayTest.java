package com.weekweeks.app;

import org.junit.Test;

import java.util.Arrays;
import java.util.TimeZone;

import static org.junit.Assert.*;

/** Actual dates and the Mine screen's next state change, without an Android clock or UI. */
public class EventSeriesDisplayTest {
    private static final int MONDAY = 20261207, SATURDAY = 20261212, NEXT_MONDAY = 20261214;

    private static PersonalEvent event(int date) {
        PersonalEvent event = new PersonalEvent();
        event.id = date;
        ScheduleDay.set(event, date);
        event.startMinutes = 600;
        event.remindMinutes = 10;
        event.title = "Study";
        return event;
    }

    private static PersonalEvent mondays() {
        PersonalEvent series = event(SATURDAY);
        series.repeat = EventSeries.WEEKLY;
        series.weekdays = 1;
        series.until = NEXT_MONDAY;
        return series;
    }

    private static EventSeries.MineRows mine(long now, PersonalEvent... events) {
        return new EventSeries.MineRows(Arrays.asList(events), now);
    }

    @Test public void saturdayStartWithFirstActualDateNextWeekDoesNotLandOnAnEmptyWeek() {
        for (int rule : new int[]{EventSeries.WORKDAYS, EventSeries.WEEKLY}) {
            PersonalEvent series = mondays();
            series.repeat = rule;
            assertNull(series.validateForEditing());
            assertTrue(EventSeries.between(series, MONDAY, 20261213).isEmpty());
            int target = EventSeries.visibleDateAfterSave(series, MONDAY);
            assertEquals(NEXT_MONDAY, target);
            WeekBrowseRules.Selection selection = WeekBrowseRules.selectDate(ScheduleDay.millis(20260907), 20,
                    ScheduleDay.millis(target), ScheduleDay.time(20261211, 720));
            int selected = ScheduleDay.at(selection.displayedStartMillis);
            assertEquals(NEXT_MONDAY, selected);
            assertEquals(1, EventSeries.between(series, selected, ScheduleDay.shift(selected, 6)).size());
        }
    }

    @Test public void keepsVisibleWeekEvenForAnOpenEndedRuleStartingDecadesEarlier() {
        PersonalEvent series = mondays();
        ScheduleDay.set(series, 20000101);
        series.until = 0;
        assertEquals(20991228, EventSeries.visibleDateAfterSave(series, 20991228));
        series.changes.put(20991228, null);
        assertEquals(20000103, EventSeries.visibleDateAfterSave(series, 20991228));
        series.changes.put(20991228, event(21000103));
        assertEquals(21000103, EventSeries.visibleDateAfterSave(series, 21000103));
    }

    @Test public void movedDatesCanBeOutsideRangeButSourcesMustStillBeScheduled() {
        PersonalEvent series = mondays();
        series.until = 20261221;
        series.changes.put(NEXT_MONDAY, event(20261231));
        series.changes.put(20261215, event(20261208)); // Tuesday is not scheduled.
        assertEquals(20261221, EventSeries.visibleDateAfterSave(series, MONDAY));
        assertEquals(20261231, EventSeries.visibleDateAfterSave(series, 20261228));
        series.changes.put(20261221, event(20261210));
        assertEquals(20261210, EventSeries.visibleDateAfterSave(series, MONDAY));
        assertEquals(20261210, EventSeries.visibleDateAfterSave(series, 20270104));
        assertEquals(SATURDAY, ScheduleDay.of(series));
    }

    @Test public void visibilityAndExceptionsCanRemoveAllNavigationWithoutRemovingMineRows() {
        PersonalEvent series = mondays();
        PersonalEvent hidden = event(20261208);
        hidden.showInTimetable = false;
        series.changes.put(NEXT_MONDAY, hidden);
        assertEquals(0, EventSeries.visibleDateAfterSave(hidden, MONDAY));
        assertEquals(0, EventSeries.visibleDateAfterSave(series, MONDAY));
        assertEquals(1, mine(ScheduleDay.millis(MONDAY), series).upcoming.size());
        series.until = 20261221;
        assertEquals(20261221, EventSeries.visibleDateAfterSave(series, MONDAY));
        series.showInTimetable = false;
        assertEquals(0, EventSeries.visibleDateAfterSave(series, MONDAY));
        hidden.showInTimetable = true;
        assertEquals(20261208, EventSeries.visibleDateAfterSave(series, MONDAY));
        assertEquals(20261208, EventSeries.visibleDateAfterSave(hidden, MONDAY));
    }

    @Test public void allCancelledIsOnlyAManagementEntryBeforeAndAfterTheNominalStart() {
        PersonalEvent series = mondays();
        series.changes.put(NEXT_MONDAY, null);
        assertNull(series.validate());
        assertEquals(0, EventSeries.visibleDateAfterSave(series, MONDAY));
        for (int day : new int[]{MONDAY, SATURDAY, NEXT_MONDAY, 20261231}) {
            long now = ScheduleDay.millis(day);
            assertNull(EventSeries.representative(series, now));
            EventSeries.MineRows rows = mine(now, series);
            assertTrue(rows.upcoming.isEmpty());
            assertTrue(rows.past.isEmpty());
            assertEquals(1, rows.cancelled.size());
            assertSame(series, rows.cancelled.get(0));
            assertEquals(0, rows.cancelled.get(0).sourceDate);
            assertEquals(Long.MAX_VALUE, rows.nextChangeAt);
        }
        series.until = 20261221; // Whole-series edits can make the rule active again.
        EventSeries.MineRows restored = mine(ScheduleDay.millis(MONDAY), series);
        assertTrue(restored.cancelled.isEmpty());
        assertEquals(20261221, restored.upcoming.get(0).sourceDate);
        assertEquals(ScheduleDay.time(20261221, 590), restored.nextChangeAt);
    }

    @Test public void remindersExpireAtTriggerAndTheNextOccurrenceReplacesAnEndedRow() {
        PersonalEvent series = mondays();
        series.endMinutes = 660;
        series.until = 20261228;
        series.changes.put(20261221, null);
        long trigger = ScheduleDay.time(NEXT_MONDAY, 590);
        long end = ScheduleDay.time(NEXT_MONDAY, 660);
        assertEquals(trigger, mine(trigger - 1, series).nextChangeAt);
        assertEquals(end, mine(trigger, series).nextChangeAt);
        assertEquals(end, mine(end - 1, series).nextChangeAt);
        EventSeries.MineRows next = mine(end, series);
        assertEquals(20261228, next.upcoming.get(0).sourceDate);
        assertEquals(ScheduleDay.time(20261228, 590), next.nextChangeAt);
        EventSeries.MineRows ended = mine(ScheduleDay.time(20261228, 660), series);
        assertEquals(20261228, ended.past.get(0).sourceDate);
        assertEquals(Long.MAX_VALUE, ended.nextChangeAt);
        assertEquals(trigger, mine(trigger - 1, series).nextChangeAt); // Wall clock moved back.
    }

    @Test public void nextChangeUsesMovedReminderAndPointEventStartNotTemplateOrCancelledTime() {
        PersonalEvent series = mondays();
        PersonalEvent moved = event(20261222);
        moved.remindMinutes = 60;
        series.changes.put(NEXT_MONDAY, moved);
        PersonalEvent once = event(20261222);
        once.remindMinutes = PersonalEvent.NO_REMINDER;
        once.startMinutes = 555;
        PersonalEvent cancelled = mondays();
        cancelled.changes.put(NEXT_MONDAY, null);
        EventSeries.MineRows before = mine(ScheduleDay.millis(MONDAY), series, cancelled, once);
        assertEquals(2, before.upcoming.size());
        assertEquals(1, before.cancelled.size());
        assertEquals(ScheduleDay.time(20261222, 540), before.nextChangeAt);
        assertEquals(NEXT_MONDAY, before.upcoming.get(0).sourceDate);
        assertEquals(20261222, ScheduleDay.of(before.upcoming.get(0)));
        assertEquals(ScheduleDay.time(20261222, 555), mine(before.nextChangeAt, series, once).nextChangeAt);
        assertEquals(ScheduleDay.time(20261222, 600), mine(once.startMillis(), series, once).nextChangeAt);
        assertEquals(Long.MAX_VALUE, mine(moved.startMillis(), series, once).nextChangeAt);
        assertEquals(Long.MAX_VALUE, mine(once.startMillis()).nextChangeAt);
    }

    @Test public void changingTimeZoneRecomputesLocalDeadlinesAndClassification() {
        TimeZone original = TimeZone.getDefault();
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
            PersonalEvent series = mondays();
            long now = ScheduleDay.time(NEXT_MONDAY, 400);
            assertEquals(ScheduleDay.time(NEXT_MONDAY, 590), mine(now, series).nextChangeAt);
            TimeZone.setDefault(TimeZone.getTimeZone("Asia/Shanghai"));
            assertEquals(1, mine(now, series).past.size());
            assertEquals(Long.MAX_VALUE, mine(now, series).nextChangeAt);
            TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"));
            assertEquals(ScheduleDay.time(NEXT_MONDAY, 590), mine(now, series).nextChangeAt);
        } finally {
            TimeZone.setDefault(original);
        }
    }
}
