package com.weekweeks.app;

import android.app.Activity;
import android.app.Dialog;
import android.app.Instrumentation;
import android.content.Intent;
import android.os.Bundle;
import android.widget.EditText;
import android.widget.TextView;
import androidx.appcompat.app.AlertDialog;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Isolated real-window and Bundle checks; never runs on the user's normal application data. */
final class ImportRecoveryDeviceChecks {
    private interface Checked { void run() throws Exception; }
    private static void ui(Instrumentation i, Checked action) throws Throwable {
        Throwable[] failure = {null};
        i.runOnMainSync(() -> { try { action.run(); } catch (Throwable t) { failure[0] = t; } });
        if (failure[0] != null) throw failure[0];
    }
    private static Object field(Object target, String name) throws Exception {
        Field f = target.getClass().getDeclaredField(name); f.setAccessible(true); return f.get(target);
    }
    private static void set(Object target, String name, Object value) throws Exception {
        Field f = target.getClass().getDeclaredField(name); f.setAccessible(true); f.set(target, value);
    }
    private static Object call(Object target, String name, Class<?>[] types, Object... args) throws Exception {
        Method m = target.getClass().getDeclaredMethod(name, types); m.setAccessible(true); return m.invoke(target, args);
    }
    private static void check(boolean value, String message) { if (!value) throw new AssertionError(message); }
    @SuppressWarnings("unchecked") private static List<Dialog> dialogs(Activity a) throws Exception {
        return (List<Dialog>) field(a, "ownedDialogs");
    }
    static ImportReviewList preview(Dialog dialog) {
        ImportReviewList list = dialog.getWindow().getDecorView().findViewWithTag("import:review");
        check(list != null && list.isShown(), "Interactive preview not visible");
        return list;
    }
    // Read the actual adapter for off-screen rows, not a separate, independently generated summary.
    static String previewText(ImportReviewList list) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < list.getCount(); i++) appendText(list.getAdapter().getView(i, null, list), text);
        return text.toString();
    }
    private static void appendText(android.view.View view, StringBuilder text) {
        if (view.getVisibility() != android.view.View.VISIBLE) return;
        if (view instanceof TextView) text.append(((TextView) view).getText()).append('\n');
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) appendText(group.getChildAt(i), text);
        }
    }
    static void run(Instrumentation i) throws Throwable {
        check("com.weekweeks.app.audit".equals(i.getTargetContext().getPackageName()), "Isolated audit package required");
        Activity a = i.startActivitySync(new Intent(i.getTargetContext(), MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        Activity[] restored = {null};
        String[] previewMessage = {null};
        Instrumentation.ActivityMonitor monitor = null;
        try {
            i.waitForIdleSync();
            ui(i, () -> {
                ParsedCourse c = new ParsedCourse();
                c.day = 0; c.period = 1; c.endPeriod = 1; c.name = "Recovery audit"; c.weeks = "1-16";
                c.room = "Q101"; c.teacher = "Teacher QA";
                ParsedCourse changed = new ParsedCourse();
                changed.day = c.day; changed.period = c.period; changed.endPeriod = c.endPeriod;
                changed.name = c.name; changed.weeks = c.weeks; changed.room = "Q202"; changed.teacher = "";
                List<ParsedCourse> rows = Arrays.asList(c, changed, changed);
                ImportFlowState flow = new ImportFlowState(rows, "Text", null);
                ImportFlowState copy = ImportFlowStateCodec.restore(ImportFlowStateCodec.save(flow));
                check(copy != null && copy.canSubmit() && copy.items().size() == 3, "Text payload Bundle roundtrip failed");
                copy.committed(new ImportPlanner.Result(1, 1, new ArrayList<>()));
                copy = ImportFlowStateCodec.restore(ImportFlowStateCodec.save(copy));
                check(copy != null && !copy.canSubmit() && copy.items().isEmpty(), "Committed result can replay after roundtrip");
                call(a, "showSettingsDialog", new Class<?>[0]);
                call(a, "parsedAndShowCourses", new Class<?>[]{List.class, String.class, android.net.Uri.class}, rows, "Text", null);
                check(dialogs(a).isEmpty(), "First result covered settings overlay");
                call(a, "dismissSettingsOverlay", new Class<?>[0]);
            });
            i.waitForIdleSync();
            ui(i, () -> {
                check(dialogs(a).size() == 1, "Queued review not shown");
                AlertDialog review = (AlertDialog) dialogs(a).get(0);
                ImportReviewList list = preview(review);
                previewMessage[0] = previewText(list);
                check(previewMessage[0].contains(a.getString(R.string.import_preview_totals, 1, 1, 1)),
                        "Preview did not classify each row by the merge result");
                check(previewMessage[0].contains(a.getString(R.string.import_preview_room,
                        a.getString(R.string.import_preview_value_change, "Q101", "Q202"))),
                        "Preview did not show the room change");
                check(previewMessage[0].contains(a.getString(R.string.import_preview_teacher, "Teacher QA")),
                        "Preview did not show the retained teacher");
                check(previewMessage[0].contains(a.getString(R.string.import_preview_skip_exists)),
                        "Preview did not explain the skipped duplicate");
                // Force the existing guarded failure path without touching storage or publishing courses.
                set(a, "storageLocked", true);
                review.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
                check(review.isShowing(), "Failed import dismissed its review");
                check(previewMessage[0].equals(previewText(list)), "Failed import changed the reviewed decisions");
                check(((ImportFlowState) field(a, "importFlow")).canSubmit(), "Failed import erased payload");
                set(a, "storageLocked", false);
            });
            monitor = i.addMonitor(MainActivity.class.getName(), null, false);
            ui(i, a::recreate);
            restored[0] = i.waitForMonitorWithTimeout(monitor, 10000);
            check(restored[0] != null && restored[0] != a, "No recreated Activity");
            i.waitForIdleSync();
            ui(i, () -> {
                Activity r = restored[0];
                check(dialogs(r).size() == 1 && dialogs(r).get(0).isShowing(), "Visible review not restored");
                check(((ImportFlowState)field(r, "importFlow")).items().get(0).name.equals("Recovery audit"), "Review payload lost");
                ImportReviewList restoredList = preview(dialogs(r).get(0));
                check(previewMessage[0].equals(previewText(restoredList)),
                        "Restored preview differed from the reviewed candidate");
                EditText start = new EditText(r); start.setText("2026-09-01");
                EditText end = new EditText(r); end.setText("2027-01-31");
                CalendarSetupDialog.State state = new CalendarSetupDialog.State(true, "2026-09-01", "2027-01-31");
                CalendarSetupDialog editor = new CalendarSetupDialog(r, state, start, end,
                        new TextView(r), new TextView(r), (s, e) -> false);
                editor.dialog.show();
                try {
                    editor.dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
                    check(editor.dialog.isShowing() && !state.finished, "Calendar failure closed required form");
                    CalendarSetupDialog.State roundtrip = CalendarSetupDialog.State.restore(editor.capture().save());
                    check(roundtrip != null && "2026-09-01".equals(roundtrip.start) && "2027-01-31".equals(roundtrip.end), "Calendar dates not saved");
                } finally { editor.closeChild(); editor.dialog.dismiss(); }
                restoredList.setSelectionFromTop(1, 0);
            });
            i.waitForIdleSync();
            ui(i, () -> {
                Activity r = restored[0];
                ImportReviewList list = preview(dialogs(r).get(0));
                android.widget.CheckBox box = list.findViewWithTag("import:check:0");
                check(box != null && box.isChecked() && box.performClick(), "Cannot exclude a real row");
                check(!((ImportFlowState)field(r, "importFlow")).selected(0), "Wrong exclusion index");
                check(previewText(list).contains(r.getString(R.string.import_preview_totals, 1, 0, 1)),
                        "Exclusion did not replay the remaining rows in order");
                list.setSelectionFromTop(2, 0);
            });
            i.waitForIdleSync();
            ui(i, () -> {
                ImportReviewList list = preview(dialogs(restored[0]).get(0));
                TextView row = list.findViewWithTag("import:row:1");
                check(row != null && ((android.view.View) row.getParent()).performClick(), "Cannot edit a row");
            });
            i.waitForIdleSync();
            ui(i, () -> {
                Activity r = restored[0];
                AlertDialog dialog = (AlertDialog) dialogs(r).get(0);
                android.view.View root = dialog.getWindow().getDecorView();
                EditText weeks = root.findViewWithTag("import:edit:weeks");
                EditText name = root.findViewWithTag("import:edit:name");
                check(weeks != null && name != null, "Edit dialog not visible");
                name.setText("Revised QA"); weeks.setText("1-31");
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
                check(dialog.isShowing() && weeks.getError() != null, "Invalid edit applied");
                check(((ImportFlowState) field(r, "importFlow")).items().get(1).name.equals("Recovery audit"),
                        "Unconfirmed edit leaked into reviewed rows");
            });
            Activity before = restored[0];
            // waitForMonitorWithTimeout consumes the monitor, so the second recreation needs its own.
            monitor = i.addMonitor(MainActivity.class.getName(), null, false);
            ui(i, before::recreate);
            Activity editing = i.waitForMonitorWithTimeout(monitor, 10000);
            check(editing != null && editing != before, "No recreated row editor");
            restored[0] = editing;
            i.waitForIdleSync();
            ui(i, () -> {
                Activity r = restored[0];
                AlertDialog dialog = (AlertDialog) dialogs(r).get(0);
                android.view.View root = dialog.getWindow().getDecorView();
                EditText weeks = root.findViewWithTag("import:edit:weeks");
                EditText name = root.findViewWithTag("import:edit:name");
                check(weeks != null && "1-31".contentEquals(weeks.getText()) && "Revised QA".contentEquals(name.getText()),
                        "Recreation dropped a partially invalid draft");
                weeks.setText("1-4周/9-12周");
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            });
            i.waitForIdleSync();
            ui(i, () -> {
                Activity r = restored[0];
                AlertDialog review = (AlertDialog) dialogs(r).get(0);
                String text = previewText(preview(review));
                String reviewedWeeks = ((ImportFlowState) field(r, "importFlow")).items().get(1).weeks;
                check(TimetableRules.sameWeekExpression("1-4,9-12", reviewedWeeks),
                        "Editing the import changed the selected weeks: " + reviewedWeeks);
                check(text.contains("Revised QA") && text.contains(TimetableRules.displayWeeks(reviewedWeeks))
                                && text.contains(r.getString(R.string.import_review_omitted, 1))
                                && text.contains(r.getString(R.string.import_preview_totals, 2, 0, 0)),
                        "Review did not replan the edited selection");
                review.getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
            });
            i.waitForIdleSync();
            ui(i, () -> {
                Activity r = restored[0];
                check(dialogs(r).isEmpty(), "Cancelled review still visible");
                for (Object item : (List<?>) field(r, "courses")) {
                    Course c = (Course) item;
                    check(!"Revised QA".equals(c.name) && !"Recovery audit".equals(c.name), "Cancel published rows");
                }
            });
        } finally {
            if (monitor != null) i.removeMonitor(monitor);
            i.runOnMainSync(() -> { if (restored[0] != null) restored[0].finish(); else a.finish(); });
            i.waitForIdleSync();
        }
    }
}
