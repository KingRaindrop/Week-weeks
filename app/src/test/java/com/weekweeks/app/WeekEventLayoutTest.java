package com.weekweeks.app;

import org.junit.Test;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import static org.junit.Assert.*;

public class WeekEventLayoutTest {
    private static final class Event implements WeekEventLayout.Item {
        final int day, minute;
        final long id;
        Event(long id, int day, int minute) { this.id = id; this.day = day; this.minute = minute; }
        public int eventDay() { return day; }
        public int eventStartMinutes() { return minute; }
        public long eventId() { return id; }
    }

    @Test public void groupsByWeekdayWithoutShiftingToDateDisplayOrder() {
        Event monday = new Event(1, 0, 720), sunday = new Event(2, 6, 480);
        List<Event> input = Arrays.asList(sunday, monday);
        List<List<Event>> days = WeekEventLayout.byDay(input);
        assertEquals(Collections.singletonList(monday), days.get(0));
        assertEquals(Collections.singletonList(sunday), days.get(6));
        assertTrue(days.get(3).isEmpty());
    }

    @Test public void sortsTimeThenStableIdWithoutMutatingInput() {
        Event later = new Event(3, 2, 900), earlySecond = new Event(2, 2, 480), earlyFirst = new Event(1, 2, 480);
        List<Event> input = Arrays.asList(later, earlySecond, earlyFirst);
        assertEquals(Arrays.asList(earlyFirst, earlySecond, later), WeekEventLayout.byDay(input).get(2));
        assertEquals(later, input.get(0));
    }

    @Test public void invalidAndEmptyDaysRemainEmpty() {
        assertEquals(7, WeekEventLayout.byDay(null).size());
        List<Event> input = Arrays.asList(null, new Event(1, -1, 0), new Event(2, 7, 0));
        for (List<Event> day : WeekEventLayout.byDay(input)) assertTrue(day.isEmpty());
    }

    @Test public void classifiesEachOccurrenceOnceAndPreservesTies() {
        int[] reads = {0};
        WeekEventLayout.Item repeated = new WeekEventLayout.Item() {
            public int eventDay() { reads[0]++; return 4; }
            public int eventStartMinutes() { return 600; }
            public long eventId() { return 5L; }
        };
        Event sameKey = new Event(5L, 4, 600);
        List<WeekEventLayout.Item> input = new java.util.ArrayList<>(Collections.nCopies(2100, repeated));
        input.add(42, sameKey);
        List<List<WeekEventLayout.Item>> days = WeekEventLayout.byDay(input);
        assertEquals(input, days.get(4));
        assertNotSame(input, days.get(4));
        assertEquals(2100, reads[0]);
    }

    @Test public void previewsTwoAndReportsExactOverflow() {
        assertEquals(0, WeekEventLayout.visibleCount(0, false));
        assertEquals(1, WeekEventLayout.visibleCount(1, false));
        assertEquals(2, WeekEventLayout.visibleCount(2, false));
        assertEquals(2, WeekEventLayout.visibleCount(7, false));
        assertEquals(5, WeekEventLayout.hiddenCount(7, false));
        assertEquals(0, WeekEventLayout.hiddenCount(2, false));
    }

    @Test public void expansionShowsAllAndCollapseRestoresPreview() {
        assertEquals(7, WeekEventLayout.visibleCount(7, true));
        assertEquals(0, WeekEventLayout.hiddenCount(7, true));
        assertEquals(2, WeekEventLayout.visibleCount(7, false));
        assertEquals(0, WeekEventLayout.visibleCount(-1, true));
        assertEquals(0, WeekEventLayout.hiddenCount(-1, false));
    }
}
