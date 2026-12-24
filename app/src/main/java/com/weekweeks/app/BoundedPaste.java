package com.weekweeks.app;

/** Length checks shared by single replacements and an entire clipboard payload. */
final class BoundedPaste {
    interface ItemText { CharSequence at(int index); }

    private BoundedPaste() { }

    static boolean fits(int retained, int inserted) {
        return fits(retained, inserted, TextTimetableParser.MAX_TEXT_CHARS);
    }

    static boolean fits(int retained, int inserted, int limit) {
        return inserted <= limit - retained;
    }

    /** Null means the entire batch is too large; empty means no text to insert. */
    static String join(int retained, int count, ItemText items) {
        return join(retained, count, items, TextTimetableParser.MAX_TEXT_CHARS);
    }

    static String join(int retained, int count, ItemText items, int limit) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < count; i++) {
            CharSequence item = items.at(i);
            if (item == null || item.length() == 0) continue;
            int separator = text.length() == 0 ? 0 : 1;
            if (!fits(retained + text.length() + separator, item.length(), limit)) return null;
            if (separator != 0) text.append('\n');
            text.append(item);
        }
        return text.toString();
    }
}
