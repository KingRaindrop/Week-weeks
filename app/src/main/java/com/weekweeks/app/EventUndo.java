package com.weekweeks.app;

import java.util.ArrayList;
import java.util.List;

/** One short-lived inverse edit. Never put event content in saved state or a second on-disk store. */
final class EventUndo {
    final String title;
    final long deadline;
    private final String revision;
    private final int index, source;
    private final PersonalEvent original;

    EventUndo(PersonalEvent series, int index, PersonalEvent deleted, String revision, long deadline) {
        // Committed edits replace, rather than mutate, a series and its individual exceptions.
        this.original = series;
        this.index = index;
        this.source = deleted.sourceDate;
        this.title = deleted.title;
        this.revision = revision;
        this.deadline = deadline;
    }

    List<PersonalEvent> restore(List<PersonalEvent> current, String storedRevision, long now) {
        // The encrypted preference changes on every successful write, including identical edits.
        if (now >= deadline || revision == null || !revision.equals(storedRevision)) return null;
        List<PersonalEvent> next = new ArrayList<>(current);
        if (source == 0) {
            if (index < 0 || index > next.size() || next.size() >= PersonalEvent.MAX_EVENTS) return null;
            for (PersonalEvent item : next) if (item.id == original.id) return null;
            next.add(index, original);
        } else {
            if (index < 0 || index >= next.size()) return null;
            PersonalEvent series = next.get(index);
            if (series.id != original.id || series.repeat == EventSeries.ONCE || !EventSeries.scheduled(series, source)
                    || !series.changes.containsKey(source) || series.changes.get(source) != null) return null;
            PersonalEvent restored = series.copy();
            PersonalEvent exception = original.changes.get(source);
            if (exception == null) restored.changes.remove(source);
            else restored.changes.put(source, exception);
            next.set(index, restored);
        }
        return next;
    }
}
