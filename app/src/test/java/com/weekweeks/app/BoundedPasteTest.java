package com.weekweeks.app;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class BoundedPasteTest {
    private static final int LIMIT = TextTimetableParser.MAX_TEXT_CHARS;

    @Test public void fullDraftAndSelectedTextUseDifferentRemainingCapacity() {
        assertTrue(BoundedPaste.fits(LIMIT, 0));
        assertFalse(BoundedPaste.fits(LIMIT, 1));
        assertTrue(BoundedPaste.fits(LIMIT - 4, 4));
        assertFalse(BoundedPaste.fits(LIMIT - 4, 5));
        assertNull(BoundedPaste.join(8, 1, i -> "课".repeat(LIMIT - 7)));
        assertEquals(LIMIT, BoundedPaste.join(0, 1, i -> "课".repeat(LIMIT)).length());
    }

    @Test public void multipleClipboardItemsAreAcceptedOrRejectedTogether() {
        String[] items = {"Math", null, "Art"};
        assertEquals("Math\nArt", BoundedPaste.join(LIMIT - 8, items.length, i -> items[i]));
        assertNull("separator also counts toward the limit", BoundedPaste.join(LIMIT - 7, items.length, i -> items[i]));
    }
}
