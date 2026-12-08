package com.weekweeks.app;

/** The editor and scheduler agree on which local reminders are still eligible. */
final class EventReminderRules {
    private EventReminderRules() { }

    static long oneShotAfter(PersonalEvent event, long after) {
        if (event.remindMinutes < 0 || !event.hasValidLocalTimes()) return -1L;
        long trigger = event.triggerAtMillis();
        return trigger > after ? trigger : -1L;
    }

    static boolean needsNoReminderConfirmation(PersonalEvent event, long now) {
        if (event.remindMinutes < 0) return false;
        if (event.repeat == EventSeries.ONCE) return oneShotAfter(event, now) < 0;
        if (RepeatAlarm.from(event).next(now, event.remindMinutes) > 0) return false;
        // A future, separately edited occurrence can still notify after the base chain ends.
        for (int source : event.changes.keySet()) {
            PersonalEvent occurrence = EventSeries.occurrence(event, source);
            if (occurrence != null && oneShotAfter(occurrence, now) > 0) return false;
        }
        return true;
    }
}
