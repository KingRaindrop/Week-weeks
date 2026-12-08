package com.weekweeks.app;

import org.junit.Test;

import java.util.TimeZone;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class EventReminderRulesTest {
    private static final int TODAY = 20301007;
    private static final int TOMORROW = 20301008;

    private static PersonalEvent tenAm(int date) {
        PersonalEvent e = new PersonalEvent();
        ScheduleDay.set(e, date);
        e.title = "Study";
        e.startMinutes = 600;
        e.remindMinutes = 10;
        return e;
    }

    @Test public void finalRepeatNeedsConfirmationAtOrAfterItsOnlyTrigger() {
        PersonalEvent event = tenAm(TODAY);
        event.repeat = EventSeries.DAILY;
        event.until = TODAY;
        long trigger = ScheduleDay.time(TODAY, 590);
        assertFalse(EventReminderRules.needsNoReminderConfirmation(event, trigger - 1));
        assertTrue(EventReminderRules.needsNoReminderConfirmation(event, trigger));
        assertTrue(EventReminderRules.needsNoReminderConfirmation(event, ScheduleDay.time(TODAY, 595)));
    }

    @Test public void aFutureRepeatOrMovedOccurrenceDoesNotAskToClearReminder() {
        PersonalEvent event = tenAm(TODAY);
        event.repeat = EventSeries.DAILY;
        event.until = TOMORROW;
        long now = ScheduleDay.time(TODAY, 595);
        assertFalse(EventReminderRules.needsNoReminderConfirmation(event, now));
        event.changes.put(TOMORROW, null);
        assertTrue(EventReminderRules.needsNoReminderConfirmation(event, now));

        // A change may move an occurrence beyond the series' inclusive cutoff.
        event.until = TODAY;
        PersonalEvent moved = tenAm(TOMORROW);
        event.changes.put(TODAY, moved);
        assertFalse(EventReminderRules.needsNoReminderConfirmation(event, now));
        moved.remindMinutes = PersonalEvent.NO_REMINDER;
        assertTrue(EventReminderRules.needsNoReminderConfirmation(event, now));
    }

    @Test public void skippedLocalTimeDoesNotCountAsAnUpcomingReminder() {
        TimeZone original = TimeZone.getDefault();
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"));
            PersonalEvent event = tenAm(20250308);
            event.startMinutes = 150; // 02:30 is skipped on March 9.
            event.repeat = EventSeries.DAILY;
            event.until = 20250309;
            long now = ScheduleDay.time(20250308, 180);
            assertTrue(EventReminderRules.needsNoReminderConfirmation(event, now));
            event.until = 20250310;
            assertFalse(EventReminderRules.needsNoReminderConfirmation(event, now));
        } finally {
            TimeZone.setDefault(original);
        }
    }

    @Test public void oneShotAndAnExplicitlyDisabledReminderUseSameCutoffAsScheduler() {
        PersonalEvent once = tenAm(TODAY);
        long trigger = ScheduleDay.time(TODAY, 590);
        assertEquals(trigger, EventReminderRules.oneShotAfter(once, trigger - 1));
        assertEquals(-1L, EventReminderRules.oneShotAfter(once, trigger));
        assertTrue(EventReminderRules.needsNoReminderConfirmation(once, trigger));
        once.remindMinutes = PersonalEvent.NO_REMINDER;
        assertEquals(-1L, EventReminderRules.oneShotAfter(once, Long.MIN_VALUE));
        assertFalse(EventReminderRules.needsNoReminderConfirmation(once, trigger));
    }
}
