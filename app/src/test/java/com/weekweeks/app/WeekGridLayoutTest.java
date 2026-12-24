package com.weekweeks.app;

import com.weekweeks.app.ui.timetable.WeekGridLayout;

import org.junit.Test;
import static org.junit.Assert.*;

public class WeekGridLayoutTest {
    @Test public void normalAndNarrowScreensKeepSevenDaysAndOnlyShortenWhenNeeded() {
        WeekGridLayout regular = new WeekGridLayout(332, 35, 10, 28);
        assertEquals(7, regular.visibleDays);
        assertFalse(regular.scrollable());
        assertFalse(regular.shortNames);
        WeekGridLayout narrow = new WeekGridLayout(292, 35, 10, 28);
        assertTrue(narrow.shortNames);
        assertEquals(narrow.viewportWidth, narrow.contentWidth);
        assertTrue(new WeekGridLayout(332, 35, 10, 46).shortNames);
    }

    @Test public void threeDaysAndOneDayBothKeepTheEntireWeekReachable() {
        for (int scale = 1; scale <= 4; scale++) {
            WeekGridLayout three = new WeekGridLayout(280 * scale, 53 * scale, 20 * scale, 55 * scale);
            assertEquals(3, three.visibleDays);
            assertEquals(3, new WeekGridLayout(210, 35, 10, 28).visibleDays);
            WeekGridLayout one = new WeekGridLayout(200 * scale, 53 * scale, 20 * scale, 55 * scale);
            assertEquals(1, one.visibleDays);
            for (WeekGridLayout layout : new WeekGridLayout[]{three, one}) {
                assertTrue(layout.scrollable());
                assertEquals(0, layout.offsetForDay(-1));
                assertEquals(layout.contentWidth - layout.viewportWidth, layout.offsetForDay(6));
                for (int day = 0; day <= 7 - layout.visibleDays; day++)
                    assertEquals(day, layout.dayAtOffset(layout.offsetForDay(day)));
            }
        }
    }
}
