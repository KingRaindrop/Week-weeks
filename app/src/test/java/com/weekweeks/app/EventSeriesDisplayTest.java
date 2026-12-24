package com.weekweeks.app;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;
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

    @Test public void deleteOneOffOrWholeSeriesOnlyStagesTheChosenId() {
        PersonalEvent single = event(MONDAY), series = mondays();
        series.changes.put(NEXT_MONDAY, null);
        List<PersonalEvent> saved = Arrays.asList(single, series);
        assertEquals(Arrays.asList(series), EventSeries.afterDeletion(saved, single));
        assertEquals(Arrays.asList(single), EventSeries.afterDeletion(saved, series));
        assertNull(EventSeries.afterDeletion(saved, event(20261225)));
        assertEquals(2, saved.size());
    }

    @Test public void deletingAMovedOccurrenceKeepsTheOtherOccurrenceOnItsDisplayDate() {
        PersonalEvent series = mondays();
        series.until = 20261221;
        series.changes.put(NEXT_MONDAY, event(20261221));
        PersonalEvent moved = EventSeries.occurrence(series, NEXT_MONDAY);
        List<PersonalEvent> next = EventSeries.afterDeletion(Arrays.asList(series), moved);
        assertNotSame(series, next.get(0));
        assertNotNull(EventSeries.occurrence(series, NEXT_MONDAY));
        assertNull(EventSeries.occurrence(next.get(0), NEXT_MONDAY));
        assertNotNull(EventSeries.occurrence(next.get(0), 20261221));
        assertEquals(1, EventSeries.between(next.get(0), 20261221, 20261221).size());
        assertNull(EventSeries.afterDeletion(next, moved));
    }

    @Test public void staleDeletionCannotExpandToTheEntireSeriesOrMutateAOneOff() {
        PersonalEvent series = mondays(), single = event(SATURDAY);
        PersonalEvent item = EventSeries.occurrence(series, NEXT_MONDAY);
        assertNull(EventSeries.afterDeletion(Arrays.asList(series), single));
        assertNull(EventSeries.afterDeletion(Arrays.asList(single), item));
        series.weekdays = 2;
        assertNull(EventSeries.afterDeletion(Arrays.asList(series), item));
        assertTrue(series.changes.isEmpty());
    }

    @Test public void undoReinsertsTheDeletedRowAtItsOriginalPositionButCannotRunTwice() {
        PersonalEvent single = event(MONDAY), series = mondays(), tail = event(20261222);
        series.changes.put(NEXT_MONDAY, null);
        List<PersonalEvent> original = Arrays.asList(single, series, tail);
        for (int i = 0; i < original.size(); i++) {
            PersonalEvent target = original.get(i);
            List<PersonalEvent> current = EventSeries.afterDeletion(original, target);
            EventUndo undo = new EventUndo(target, i, target, "revision", 5000);
            List<PersonalEvent> restored = undo.restore(current, new String("revision"), 4999);
            assertEquals(original, restored);
            assertEquals(2, current.size());
            assertNull(undo.restore(restored, "revision", 4999));
        }
    }

    @Test public void undoRequiresAnUnchangedReadableRevisionAndAnUnexpiredWindow() {
        PersonalEvent series = mondays();
        PersonalEvent target = EventSeries.occurrence(series, NEXT_MONDAY);
        List<PersonalEvent> current = EventSeries.afterDeletion(Arrays.asList(series), target);
        EventUndo undo = new EventUndo(series, 0, target, "revision", 5000);
        assertNull(undo.restore(current, "revision", 5000));
        assertNull(undo.restore(current, "later edit", 1));
        assertNull(undo.restore(current, null, 1));
        assertNull(undo.restore(Arrays.asList(series), "revision", 1));
        List<PersonalEvent> next = undo.restore(current, "revision", 4999);
        assertTrue(next.get(0).changes.isEmpty());
        assertNull(undo.restore(next, "revision", 4999));
        assertNull(EventSeries.occurrence(current.get(0), NEXT_MONDAY));
        assertEquals(10, EventSeries.occurrence(next.get(0), NEXT_MONDAY).remindMinutes);
    }

    @Test public void undoMovedOccurrenceRestoresItsOwnReminderWithoutTouchingTheOtherDate() {
        PersonalEvent series = mondays();
        series.until = 20261228;
        PersonalEvent moved = event(20261221);
        moved.remindMinutes = 45; moved.note = "QA exception"; moved.showInTimetable = false;
        series.changes.put(NEXT_MONDAY, moved);
        series.changes.put(20261228, null);
        PersonalEvent target = EventSeries.occurrence(series, NEXT_MONDAY);
        EventUndo undo = new EventUndo(series, 0, target, "revision", 5000);
        PersonalEvent reread = EventSeries.afterDeletion(Arrays.asList(series), target).get(0).copy();
        PersonalEvent result = undo.restore(Arrays.asList(reread), "revision", 1000).get(0);
        assertEquals(2, EventSeries.between(result, 20261221, 20261221).size());
        PersonalEvent exception = EventSeries.occurrence(result, NEXT_MONDAY);
        assertEquals(45, exception.remindMinutes);
        assertEquals("QA exception", exception.note);
        assertFalse(exception.showInTimetable);
        assertEquals(10, EventSeries.occurrence(result, 20261221).remindMinutes);
        assertNull(EventSeries.occurrence(result, 20261228));
        assertNull(EventSeries.occurrence(reread, NEXT_MONDAY));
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
