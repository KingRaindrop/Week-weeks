package com.weekweeks.app;

import android.os.Bundle;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Versioned, bounded saved-instance-state representation; contains no Activity, callback or window. */
final class ImportFlowStateCodec {
    private ImportFlowStateCodec() { }
    static Bundle save(ImportFlowState flow) {
        if (flow == null || flow.stage() == ImportFlowState.Stage.DONE) return null;
        Bundle state = new Bundle();
        state.putInt("version", 2);
        state.putString("stage", flow.stage().name());
        state.putString("label", flow.sourceLabel);
        state.putString("uri", flow.sourceUri);
        state.putInt("anchor", flow.anchor);
        state.putInt("offset", flow.offset);
        state.putBoolean("expanded", flow.expanded);
        if (flow.initialWarnings != null) state.putBooleanArray("initial_warnings", flow.initialWarnings);
        state.putInt("omitted", flow.omitted);
        for (Map.Entry<PdfCourseParser.Issue, Integer> issue : flow.issues.entrySet())
            state.putInt("issue_" + issue.getKey().name(), issue.getValue());
        ArrayList<Bundle> rows = new ArrayList<>();
        for (PdfCourseParser.ParsedCourse c : flow.items()) {
            Bundle row = encode(c);
            row.putBoolean("excluded", !flow.selected(rows.size()));
            rows.add(row);
        }
        state.putParcelableArrayList("rows", rows);
        if (flow.stage() == ImportFlowState.Stage.EDIT) {
            state.putInt("editing", flow.editing());
            state.putBundle("draft", encode(flow.draft()));
        }
        ImportPlanner.Result result = flow.result();
        if (result != null) {
            state.putInt("imported", result.imported);
            state.putInt("updated", result.updated);
            ArrayList<Bundle> skips = new ArrayList<>();
            for (ImportPlanner.Skip skip : result.skipped) {
                Bundle row = new Bundle();
                row.putString("name", skip.name); row.putString("reason", skip.reason.name());
                skips.add(row);
            }
            state.putParcelableArrayList("skips", skips);
        }
        return state;
    }

    static Bundle encode(PdfCourseParser.ParsedCourse c) {
        Bundle row = new Bundle();
        row.putInt("day", c.day); row.putInt("start", c.period); row.putInt("end", c.endPeriod);
        row.putString("name", c.name); row.putString("weeks", c.weeks);
        row.putString("room", c.room); row.putString("teacher", c.teacher);
        return row;
    }

    private static boolean decode(Bundle row, PdfCourseParser.ParsedCourse c, boolean editing) {
        if (row == null) return false;
        c.day = row.getInt("day"); c.period = row.getInt("start"); c.endPeriod = row.getInt("end");
        c.name = row.getString("name", ""); c.weeks = row.getString("weeks", "");
        c.room = row.getString("room", ""); c.teacher = row.getString("teacher", "");
        if (c.day < 0 || c.day > 6 || c.period < 1 || c.period > 20 || c.endPeriod < 1 || c.endPeriod > 20
                || c.name.length() > 60 || c.weeks.length() > 60 || c.room.length() > 60 || c.teacher.length() > 60)
            return false;
        return editing || (c.endPeriod >= c.period && !c.name.trim().isEmpty() && TimetableRules.parseWeeks(c.weeks).valid);
    }

    static ImportFlowState restore(Bundle state) {
        if (state == null || (state.getInt("version") != 1 && state.getInt("version") != 2)) return null;
        try {
            ImportFlowState.Stage stage = ImportFlowState.Stage.valueOf(state.getString("stage", "DONE"));
            ArrayList<Bundle> rows = state.getParcelableArrayList("rows");
            if (rows != null && rows.size() > 200) return null;
            List<PdfCourseParser.ParsedCourse> items = new ArrayList<>();
            if (rows != null) for (Bundle row : rows) {
                PdfCourseParser.ParsedCourse c = new PdfCourseParser.ParsedCourse();
                if (!decode(row, c, false)) return null;
                items.add(c);
            }
            ImportPlanner.Result result = null;
            if (state.containsKey("imported")) {
                List<ImportPlanner.Skip> skips = new ArrayList<>();
                ArrayList<Bundle> skipRows = state.getParcelableArrayList("skips");
                if (skipRows != null && skipRows.size() > 200) return null;
                if (skipRows != null) for (Bundle row : skipRows) {
                    if (row == null) return null;
                    skips.add(new ImportPlanner.Skip(ImportPlanner.SkipReason.valueOf(row.getString("reason", "EXISTS")),
                            row.getString("name", "")));
                }
                result = new ImportPlanner.Result(state.getInt("imported"), state.getInt("updated"), skips);
            }
            boolean pending = stage == ImportFlowState.Stage.EDIT || stage == ImportFlowState.Stage.PERIODS
                    || stage == ImportFlowState.Stage.REVIEW;
            if (pending && result != null) return null;
            ImportFlowState flow = ImportFlowState.restore(pending ? ImportFlowState.Stage.REVIEW : stage, items,
                    state.getString("label", "PDF"), state.getString("uri"), result);
            for (PdfCourseParser.Issue issue : PdfCourseParser.Issue.values()) {
                int count = state.getInt("issue_" + issue.name());
                if (count > 0 && count <= 2097152) flow.issues.put(issue, count);
            }
            if (!pending) {
                flow.omitted = Math.max(0, Math.min(200, state.getInt("omitted")));
                return flow;
            }
            flow.anchor = state.getInt("anchor", -1);
            flow.offset = state.getInt("offset");
            flow.expanded = state.getBoolean("expanded");
            boolean[] warnings = state.getBooleanArray("initial_warnings");
            if (warnings != null && warnings.length == items.size()) flow.initialWarnings = warnings;
            for (int i = 0; i < items.size(); i++) flow.select(i, !rows.get(i).getBoolean("excluded"));
            if (stage == ImportFlowState.Stage.EDIT) {
                int index = state.getInt("editing", -1);
                if (index < 0 || index >= items.size()) return null;
                flow.edit(index);
                if (!decode(state.getBundle("draft"), flow.draft(), true)) return null;
            } else if (stage == ImportFlowState.Stage.PERIODS) flow.configurePeriods();
            return flow;
        } catch (IllegalArgumentException | ClassCastException malformed) {
            return null;
        }
    }
}
