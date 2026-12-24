package com.weekweeks.app.ui.agenda;

import java.util.Arrays;

/** Row coordinates in the list body, excluding the independently scrolling header and footer. */
public final class AgendaWindowLayout {
    public static final int THRESHOLD = 60;
    private final int[] tops;

    public interface Height { int at(int index); }

    public AgendaWindowLayout(int count, Height height) {
        tops = new int[count + 1];
        for (int i = 0; i < count; i++) tops[i + 1] = tops[i] + Math.max(1, height.at(i));
    }

    public int top(int row) { return tops[row]; }
    public int height() { return tops[tops.length - 1]; }

    /** Return the row intersecting y, or the exclusive end for y below the last row. */
    public int rowAt(int y) {
        if (y <= 0) return 0;
        int index = Arrays.binarySearch(tops, y);
        return index >= 0 ? index : -index - 2;
    }

    // Keep one screen of real focusable rows on both sides; refill at half the buffer.
    public int first(int y, int viewport) { return rowAt(y - viewport); }
    public int end(int y, int viewport) { return rowAt(y + 2 * viewport) + (y + 2 * viewport < height() ? 1 : 0); }

    public boolean needsRows(int first, int end, int y, int viewport) {
        return (first > 0 && y - viewport / 2 < top(first))
                || (end < tops.length - 1 && y + viewport + viewport / 2 > top(end));
    }
}
