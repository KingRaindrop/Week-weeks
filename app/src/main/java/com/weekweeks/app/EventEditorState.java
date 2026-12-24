package com.weekweeks.app;

/** Raw form state is kept separate from parsed values, including incomplete or invalid edits. */
final class EventEditorState {
    enum InputError { MISSING_START, INVALID_START, INVALID_END, MISSING_REMINDER, INVALID_REMINDER }

    private EventEditorState() { }

    /** Field order matches the six saved input slots used to restore an editor after rotation. */
    static InputError readEvent(String[] fields, boolean customReminder, PersonalEvent candidate) {
        String start = fields[1].trim(), end = fields[2].trim();
        if (start.isEmpty()) return InputError.MISSING_START;
        int startMinutes = PersonalEvent.parseTime(start);
        if (startMinutes < 0) return InputError.INVALID_START;
        int endMinutes = end.isEmpty() ? PersonalEvent.NO_END : PersonalEvent.parseTime(end);
        if (!end.isEmpty() && endMinutes < 0) return InputError.INVALID_END;

        int remindMinutes = candidate.remindMinutes;
        if (customReminder) {
            String raw = fields[5].trim();
            if (raw.isEmpty()) return InputError.MISSING_REMINDER;
            try {
                remindMinutes = Integer.parseInt(raw);
            } catch (NumberFormatException invalid) {
                return InputError.INVALID_REMINDER;
            }
            if (remindMinutes < 0) return InputError.INVALID_REMINDER;
        }
        candidate.title = fields[0].trim();
        candidate.startMinutes = startMinutes;
        candidate.endMinutes = endMinutes;
        candidate.location = fields[3].trim();
        candidate.note = fields[4].trim();
        candidate.remindMinutes = remindMinutes;
        return null;
    }

    /** Preserve the existing saved-state format and distinguish delimiters inside user text. */
    static String snapshot(String[] fields, PersonalEvent draft, boolean customReminder) {
        StringBuilder state = new StringBuilder(draft.year + "-" + draft.month + "-" + draft.day
                + "|" + draft.remindMinutes + "|" + customReminder + "|" + draft.showInTimetable
                + "|" + draft.repeat + "|" + draft.weekdays + "|" + draft.until);
        for (String raw : fields) state.append('|').append(raw.length()).append(':').append(raw);
        return state.toString();
    }

    /** Today, tomorrow, the day after tomorrow, or the custom date picker. */
    static int quickDateIndex(PersonalEvent event, int today) {
        int date = ScheduleDay.of(event);
        if (date == today) return 0;
        if (date == ScheduleDay.shift(today, 1)) return 1;
        if (date == ScheduleDay.shift(today, 2)) return 2;
        return 3;
    }
}
