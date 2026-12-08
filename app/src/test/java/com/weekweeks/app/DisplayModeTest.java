package com.weekweeks.app;

import org.junit.Test;

import static org.junit.Assert.assertSame;

public class DisplayModeTest {
    @Test public void titleCyclesFromTimetableToAgendaToCombinedAndBack() {
        assertSame(DisplayMode.AGENDA, DisplayMode.TIMETABLE.next());
        assertSame(DisplayMode.COMBINED, DisplayMode.AGENDA.next());
        assertSame(DisplayMode.TIMETABLE, DisplayMode.COMBINED.next());
    }
}
