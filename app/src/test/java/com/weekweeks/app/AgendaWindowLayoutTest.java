package com.weekweeks.app;

import com.weekweeks.app.ui.agenda.AgendaWindowLayout;

import org.junit.Test;

import static org.junit.Assert.*;

public class AgendaWindowLayoutTest {
    @Test public void offsetsAreHalfOpenAndEmptyRowsStillAdvance() {
        int[] heights = {23, 0, 70, -2, 34};
        AgendaWindowLayout layout = new AgendaWindowLayout(heights.length, i -> heights[i]);
        assertEquals(129, layout.height());
        assertEquals(0, layout.rowAt(-200));
        for (int i = 0; i < heights.length; i++) {
            assertEquals(i, layout.rowAt(layout.top(i)));
            assertEquals(i, layout.rowAt(layout.top(i + 1) - 1));
        }
        assertEquals(heights.length, layout.rowAt(layout.height()));
        assertEquals(heights.length, layout.rowAt(layout.height() + 500));
        AgendaWindowLayout empty = new AgendaWindowLayout(0, i -> 10);
        assertEquals(0, empty.first(0, 800));
        assertEquals(0, empty.end(0, 800));
    }

    @Test public void visibleRowsStayCoveredThroughScrollingReversalsAndJumps() {
        int count = 2107, viewport = 919;
        AgendaWindowLayout layout = new AgendaWindowLayout(count, i -> i % 301 == 0 ? 54 : 110 + i % 43);
        int first = 0, end = 0, fills = 0;
        for (int step = 0; step <= 2000; step++) {
            int y = -300 + (1000 - Math.abs(step - 1000)) * (layout.height() / 1000);
            if (step == 80 || step == 1120) y = layout.height() - viewport;
            if (layout.needsRows(first, end, y, viewport)) {
                first = layout.first(y, viewport);
                end = layout.end(y, viewport);
                fills++;
            }
            assertTrue(first <= layout.rowAt(y));
            assertTrue(end == count || end > layout.rowAt(y + viewport - 1));
            assertTrue(end - first < 32);
            assertFalse(layout.needsRows(first, end, y, viewport));
        }
        assertTrue(fills > 1 && fills < 1000);
    }
}
