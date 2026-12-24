package com.weekweeks.app;

import org.junit.Test;

import static com.weekweeks.app.EventEditorState.InputError.*;
import static org.junit.Assert.*;

public class EventEditorStateTest {
    @Test public void editsUseTheSelectedReminderAndPreserveNonTextFields() {
        PersonalEvent draft = new PersonalEvent();
        ScheduleDay.set(draft, 20261231);
        draft.showInTimetable = false;
        draft.remindMinutes = 30;
        String[] fields = {"  Team call ", "10：30", " ", "  A  ", " notes ", "bad"};
        assertNull(EventEditorState.readEvent(fields, false, draft));
        assertEquals("Team call", draft.title);
        assertEquals(630, draft.startMinutes);
        assertEquals(PersonalEvent.NO_END, draft.endMinutes);
        assertEquals("A", draft.location);
        assertEquals("notes", draft.note);
        assertEquals(30, draft.remindMinutes);
        fields[2] = "1130";
        fields[5] = " 15 ";
        assertNull(EventEditorState.readEvent(fields, true, draft));
        assertEquals(690, draft.endMinutes);
        assertEquals(15, draft.remindMinutes);
        assertFalse(draft.showInTimetable);
        assertEquals(20261231, ScheduleDay.of(draft));
    }

    @Test public void rejectedInputLeavesTheCandidateIntact() {
        PersonalEvent draft = new PersonalEvent();
        draft.title = "Existing";
        draft.remindMinutes = 10;
        String[] fields = {"New", "", "25:00", "", "", ""};
        assertEquals(MISSING_START, EventEditorState.readEvent(fields, true, draft));
        fields[1] = "25:00";
        assertEquals(INVALID_START, EventEditorState.readEvent(fields, true, draft));
        fields[1] = "09:00";
        assertEquals(INVALID_END, EventEditorState.readEvent(fields, true, draft));
        fields[2] = "09:45";
        assertEquals(MISSING_REMINDER, EventEditorState.readEvent(fields, true, draft));
        for (String invalid : new String[]{"abc", "-1", "9999999999999"}) {
            fields[5] = invalid;
            assertEquals(INVALID_REMINDER, EventEditorState.readEvent(fields, true, draft));
        }
        assertEquals("Existing", draft.title);
        assertEquals(0, draft.startMinutes);
        assertEquals(10, draft.remindMinutes);
    }

    @Test public void snapshotsKeepRawInputAndOriginalSavedStateFormat() {
        PersonalEvent draft = new PersonalEvent();
        ScheduleDay.set(draft, 20260203);
        String[] fields = {"A|B", "9:", "", "", "", " "};
        String initial = EventEditorState.snapshot(fields, draft, true);
        assertEquals("2026-2-3|-1|true|true|0|0|0|3:A|B|2:9:|0:|0:|0:|1: ", initial);
        assertNotEquals(initial, EventEditorState.snapshot(fields, draft, false));
        fields[5] = "";
        assertNotEquals(initial, EventEditorState.snapshot(fields, draft, true));
        fields[5] = " ";
        draft.until = 20260301;
        assertNotEquals(initial, EventEditorState.snapshot(fields, draft, true));
    }

    @Test public void dateShortcutsCrossYearAndLeapDayBoundaries() {
        PersonalEvent draft = new PersonalEvent();
        for (int today : new int[]{20261231, 20240228, 20260308}) {
            for (int offset = -1; offset <= 3; offset++) {
                ScheduleDay.set(draft, ScheduleDay.shift(today, offset));
                assertEquals(offset < 0 ? 3 : offset, EventEditorState.quickDateIndex(draft, today));
            }
        }
    }
}
