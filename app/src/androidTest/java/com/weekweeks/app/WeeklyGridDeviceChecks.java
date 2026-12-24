package com.weekweeks.app;

import android.app.Activity;
import android.app.Dialog;
import android.app.Instrumentation;
import android.content.Intent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;
import androidx.appcompat.app.AlertDialog;
import java.lang.reflect.Field;
import java.util.List;

/** Exercise paste, visible cell error, correction, preview and cancellation in the isolated app. */
final class WeeklyGridDeviceChecks {
    private interface Step { void run() throws Exception; }
    private static void ui(Instrumentation i, Step step) throws Throwable {
        Throwable[] failure = {null};
        i.runOnMainSync(() -> { try { step.run(); } catch (Throwable t) { failure[0] = t; } });
        if (failure[0] != null) throw failure[0];
    }
    private static Object field(Object obj, String name) throws Exception {
        Field f = obj.getClass().getDeclaredField(name); f.setAccessible(true); return f.get(obj);
    }
    private static TextView find(View v, String text, boolean exact) {
        if (v instanceof TextView && v.getVisibility() == View.VISIBLE) {
            String shown = ((TextView) v).getText().toString();
            if (exact ? shown.equals(text) : shown.contains(text)) return (TextView) v;
        }
        if (v instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) v;
            for (int j = 0; j < group.getChildCount(); j++) {
                TextView found = find(group.getChildAt(j), text, exact);
                if (found != null) return found;
            }
        }
        return null;
    }
    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
    static void run(Instrumentation i) throws Throwable {
        check("com.weekweeks.app.audit".equals(i.getTargetContext().getPackageName()) && !BuildConfig.ENABLE_TEST_COURSE,
                "Use the disposable audit app");
        Intent start = new Intent(i.getTargetContext(), MainActivity.class);
        start.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        Activity activity = i.startActivitySync(start);
        final int[] count = new int[1];
        try {
            ui(i, () -> {
                count[0] = ((List<?>) field(activity, "courses")).size();
                java.lang.reflect.Method open = MainActivity.class.getDeclaredMethod("showPasteImport");
                open.setAccessible(true); open.invoke(activity);
                Object sheet = field(activity, "activePasteImport");
                EditText input = (EditText) field(sheet, "activePasteInput");
                Dialog paste = (Dialog) field(sheet, "activePasteDialog");
                View root = paste.getWindow().getDecorView();
                TextView submit = find(root, activity.getString(R.string.sheet_recognize), true);
                check(submit != null, "Recognize action absent");
                input.setText("节次\t周三\t周一\n1\t合成甲\t\n2\t\t\"合成乙\n无法归属的信息\"");
                submit.performClick();
                check(paste.isShowing() && field(activity, "importFlow") == null && find(root, "C3:", false) != null,
                        "Invalid cell should leave the draft open and show its coordinate");
                input.setText("节次\t周三\t周一\n1-2\t合成甲/教室：A/101\t\n3\t\t合成乙");
                submit.performClick();
            });
            // The sheet hands off to a separately owned review after its exit animation.
            long deadline = android.os.SystemClock.uptimeMillis() + 5000;
            boolean[] reviewed = {false};
            do {
                i.waitForIdleSync();
                ui(i, () -> {
                    List<?> dialogs = (List<?>) field(activity, "ownedDialogs");
                    if (dialogs.size() != 1 || !(dialogs.get(0) instanceof AlertDialog)) return;
                    AlertDialog review = (AlertDialog) dialogs.get(0);
                    if (!review.isShowing()) return;
                    ImportFlowState flow = (ImportFlowState) field(activity, "importFlow");
                    check(flow != null && flow.canSubmit() && flow.items().size() == 2, "Wrong preview payload");
                    ParsedCourse a = flow.items().get(0), b = flow.items().get(1);
                    check(a.day == 2 && a.period == 1 && a.endPeriod == 2 && "A/101".equals(a.room)
                            && b.day == 0 && b.period == 3, "Correction did not reach the preview");
                    check(find(review.getWindow().getDecorView(), "合成甲", false) != null, "Course absent from visible preview");
                    review.getButton(AlertDialog.BUTTON_NEGATIVE).performClick(); reviewed[0] = true;
                });
                if (!reviewed[0]) android.os.SystemClock.sleep(50);
            } while (!reviewed[0] && android.os.SystemClock.uptimeMillis() < deadline);
            check(reviewed[0], "No review dialog after correction");
            i.waitForIdleSync();
            ui(i, () -> check(field(activity, "importFlow") == null && ((List<?>) field(activity, "courses")).size() == count[0],
                    "Cancelling the preview changed the timetable"));
        } finally { i.runOnMainSync(activity::finish); i.waitForIdleSync(); }
    }
}
