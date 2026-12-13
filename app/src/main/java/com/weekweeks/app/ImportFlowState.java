package com.weekweeks.app;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** UI-thread state of one accepted import, independent of windows and Android lifecycle. */
final class ImportFlowState {
    enum Stage { REVIEW, EDIT, PERIODS, RESULT, CALENDAR, DONE }
    private Stage stage = Stage.REVIEW;
    private List<PdfCourseParser.ParsedCourse> items;
    private boolean[] excluded;
    private int editing = -1;
    private PdfCourseParser.ParsedCourse draft;
    final String sourceLabel;
    final String sourceUri;
    final Map<PdfCourseParser.Issue, Integer> issues = new EnumMap<>(PdfCourseParser.Issue.class);
    private ImportPlanner.Result result;
    int anchor = -1, offset;
    boolean expanded;
    boolean[] initialWarnings; // Presentation order only; current warnings are recalculated from the selection.
    int omitted;

    ImportFlowState(List<PdfCourseParser.ParsedCourse> items, String label, String uri) {
        this.items = new ArrayList<>(items.size());
        for (PdfCourseParser.ParsedCourse item : items) this.items.add(copy(item));
        excluded = new boolean[items.size()];
        sourceLabel = label;
        sourceUri = uri;
    }

    Stage stage() { return stage; }
    List<PdfCourseParser.ParsedCourse> items() {
        List<PdfCourseParser.ParsedCourse> snapshot = new ArrayList<>(items.size());
        for (PdfCourseParser.ParsedCourse item : items) snapshot.add(copy(item));
        return snapshot;
    }
    int rejected() {
        int count = 0;
        for (int n : issues.values()) count += n;
        return count;
    }
    ImportPlanner.Result result() { return result; }
    boolean canSubmit() { return stage == Stage.REVIEW; }
    boolean selected(int index) { return !excluded[index]; }
    void select(int index, boolean checked) {
        if (!canSubmit() || checked == selected(index)) return;
        excluded[index] = !checked;
        omitted += checked ? -1 : 1;
    }
    void configurePeriods() { if (canSubmit()) stage = Stage.PERIODS; }
    void periodsSaved() { if (stage == Stage.PERIODS) stage = Stage.REVIEW; }

    // Keep even a temporarily invalid edit separate from the last valid, reviewed row.
    void edit(int index) {
        if (!canSubmit()) return;
        draft = copy(items.get(index));
        editing = index;
        stage = Stage.EDIT;
    }
    int editing() { return editing; }
    PdfCourseParser.ParsedCourse draft() { return draft; }
    void endEdit(boolean apply) {
        if (stage != Stage.EDIT) return;
        if (apply) items.set(editing, copy(draft));
        draft = null;
        editing = -1;
        stage = Stage.REVIEW;
    }

    /** Call only after persistence succeeded (or a no-change import was reviewed). */
    void committed(ImportPlanner.Result value) {
        if (!canSubmit()) throw new IllegalStateException("Import is no longer awaiting confirmation");
        result = value;
        clearPayload();
        stage = Stage.RESULT;
    }

    void resultClosed(boolean calendarInitialized) {
        if (stage != Stage.RESULT) return;
        stage = result.changed() && !calendarInitialized ? Stage.CALENDAR : Stage.DONE;
    }
    void finish() { stage = Stage.DONE; clearPayload(); }
    private void clearPayload() {
        items = Collections.emptyList();
        excluded = new boolean[0];
        initialWarnings = null;
        draft = null;
        editing = -1;
    }

    static ImportFlowState restore(Stage stage, List<PdfCourseParser.ParsedCourse> items,
                                   String label, String uri, ImportPlanner.Result result) {
        ImportFlowState flow = new ImportFlowState(items, label, uri);
        flow.stage = stage;
        flow.result = result;
        if (stage == Stage.RESULT || stage == Stage.CALENDAR || stage == Stage.DONE) {
            flow.clearPayload();
            if (stage == Stage.RESULT && result == null) flow.stage = Stage.DONE;
        }
        return flow;
    }

    private static PdfCourseParser.ParsedCourse copy(PdfCourseParser.ParsedCourse item) {
        PdfCourseParser.ParsedCourse c = new PdfCourseParser.ParsedCourse();
        c.day = item.day; c.period = item.period; c.endPeriod = item.endPeriod;
        c.name = item.name; c.weeks = item.weeks; c.room = item.room; c.teacher = item.teacher;
        return c;
    }
}
