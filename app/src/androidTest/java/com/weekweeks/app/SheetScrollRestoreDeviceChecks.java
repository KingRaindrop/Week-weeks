package com.weekweeks.app;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.os.Bundle;
import android.os.SystemClock;
import android.widget.EditText;
import androidx.core.widget.NestedScrollView;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Real-window scroll restoration probes; no fixture is saved to app preferences. */
final class SheetScrollRestoreDeviceChecks {
    private enum Kind { COURSE, PASTE, DETAIL }
    private interface Checked { void run() throws Throwable; }
    private final Instrumentation test;
    private final List<Activity> activities = new ArrayList<>();
    private final List<String> failures = new ArrayList<>();
    private Activity activity;
    private CourseBottomSheet sheet;

    private SheetScrollRestoreDeviceChecks(Instrumentation test) { this.test = test; }

    static void run(Instrumentation test) throws Throwable {
        check("com.weekweeks.app.audit".equals(test.getTargetContext().getPackageName()),
                "Sheet scroll checks refuse production data");
        SheetScrollRestoreDeviceChecks checks = new SheetScrollRestoreDeviceChecks(test);
        try {
            checks.activity = test.startActivitySync(new Intent(test.getTargetContext(), MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
            checks.activities.add(checks.activity);
            checks.settle();
            for (Kind kind : Kind.values()) checks.roundTrip(kind);
            check(checks.failures.isEmpty(), "Sheet scroll restoration failed: " + checks.failures);
            checks.status("SHEET SCROLL PASS: course, paste and event detail retain their scroll positions "
                    + "across actual Activity rotations and saved-state restoration; no data was saved.");
        } finally {
            checks.ui(() -> {
                if (checks.sheet != null) checks.sheet.dismissForDestroy();
                for (Activity owner : checks.activities) if (!owner.isDestroyed()) owner.finish();
            });
            test.waitForIdleSync();
        }
    }

    private void roundTrip(Kind kind) throws Throwable {
        ui(() -> {
            open(kind, null);
            if (kind == Kind.COURSE) {
                EditText[] inputs = (EditText[]) field(sheet, "activeCourseInputs");
                inputs[0].setText("Unsaved course scroll draft");
                inputs[2].setText("Unsaved room");
            } else if (kind == Kind.PASTE) {
                EditText input = (EditText) field(sheet, "activePasteInput");
                input.setText(repeat("Unsubmitted timetable row\n", 24));
                input.setSelection(3, 11);
            }
        });
        settle();
        for (int pass = 0; pass < 2; pass++) {
            Bundle[] saved = {null};
            int[] original = {0};
            ui(() -> {
                NestedScrollView scroll = scroll(kind);
                int range = scrollRange(scroll);
                check(range > 0, kind + " fixture must have scrollable content");
                scroll.scrollTo(0, Math.max(1, range * 2 / 3));
            });
            settle();
            ui(() -> {
                original[0] = scroll(kind).getScrollY();
                check(original[0] > 0, kind + " did not scroll before rotation");
                saved[0] = capture(kind);
                check(saved[0] != null && saved[0].getInt("scroll", -1) == original[0],
                        kind + " did not capture the visible scroll position");
                // These probes own their sheets directly, so the host must close them before teardown.
                sheet.dismissForDestroy();
                sheet = null;
            });
            rotateActivity();
            ui(() -> open(kind, saved[0]));
            settle();
            ui(() -> {
                NestedScrollView restored = scroll(kind);
                int expected = Math.min(original[0], scrollRange(restored));
                int actual = restored.getScrollY();
                String result = kind + " orientation=" + activity.getResources().getConfiguration().orientation
                        + " saved=" + original[0] + " expected=" + expected + " actual=" + actual
                        + " content=" + restored.getChildAt(0).getHeight() + " viewport=" + restored.getHeight();
                if (Math.abs(expected - actual) > 2) failures.add(result);
                status((Math.abs(expected - actual) <= 2 ? "PASS " : "FAIL ") + result);
                Bundle state = capture(kind);
                if (kind == Kind.COURSE) {
                    check(saved[0].getString("input0").equals(state.getString("input0")), "Course raw title lost");
                    check(saved[0].getString("input2").equals(state.getString("input2")), "Course raw room lost");
                } else if (kind == Kind.PASTE) {
                    check(saved[0].getString("text").equals(state.getString("text")), "Paste raw text lost");
                    check(saved[0].getInt("selectionStart") == state.getInt("selectionStart")
                            && saved[0].getInt("selectionEnd") == state.getInt("selectionEnd"), "Paste selection lost");
                }
            });
        }
        ui(() -> { sheet.dismissForDestroy(); sheet = null; });
        settle();
    }

    private void open(Kind kind, Bundle state) {
        // A 617dp-wide emulator can fit the small fixture without scrolling. Scope 200% text
        // to this test window so both orientations exercise a real nonzero scroll range.
        androidx.appcompat.view.ContextThemeWrapper context =
                new androidx.appcompat.view.ContextThemeWrapper(activity, R.style.AppTheme);
        Configuration configuration = new Configuration();
        configuration.fontScale = 2f;
        context.applyOverrideConfiguration(configuration);
        sheet = new CourseBottomSheet(context, false, null);
        if (kind == Kind.COURSE) {
            CourseBottomSheet.Draft draft = new CourseBottomSheet.Draft();
            draft.name = "Scroll course";
            draft.weeks = "1-16周";
            draft.color = 0xFF347B80;
            sheet.showEditor(false, draft, Arrays.asList(StoredTimetableSnapshot.DEFAULT_PERIOD_TIMES),
                    new int[]{draft.color, 0xFFD96851}, new String[]{"First", "Second"}, 16, 1,
                    candidate -> { throw new AssertionError("Scroll probe must not save a course"); },
                    null, state, null);
        } else if (kind == Kind.PASTE) {
            sheet.showPasteImport("Audit format", "Audit example", text -> {
                throw new AssertionError("Scroll probe must not import timetable text");
            }, state, null, null);
        } else {
            PersonalEvent event = new PersonalEvent();
            event.id = 456L;
            event.year = 2099; event.month = 1; event.day = 2;
            event.startMinutes = 600; event.endMinutes = 660;
            event.title = "Long note scroll detail";
            event.note = repeat("Note\n", 36);
            sheet.showEventDetail(event, System.currentTimeMillis(), () -> {
                throw new AssertionError("Scroll probe must not enter event editing");
            }, null, state);
        }
    }

    private NestedScrollView scroll(Kind kind) throws Exception {
        return (NestedScrollView) field(sheet, kind == Kind.COURSE ? "activeCourseScroll"
                : kind == Kind.PASTE ? "activePasteScroll" : "activeDetailScroll");
    }

    private Bundle capture(Kind kind) {
        return kind == Kind.COURSE ? sheet.captureCourseEditorState()
                : kind == Kind.PASTE ? sheet.capturePasteImportState() : sheet.captureEventDetailState();
    }

    private static int scrollRange(NestedScrollView scroll) {
        return Math.max(0, scroll.getChildAt(0).getHeight() - scroll.getHeight()
                + scroll.getPaddingTop() + scroll.getPaddingBottom());
    }

    private void rotateActivity() throws Throwable {
        Activity previous = activity;
        int target = previous.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE
                ? ActivityInfo.SCREEN_ORIENTATION_PORTRAIT : ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE;
        Instrumentation.ActivityMonitor monitor = test.addMonitor(MainActivity.class.getName(), null, false);
        try {
            ui(() -> previous.setRequestedOrientation(target));
            activity = test.waitForMonitorWithTimeout(monitor, 10000);
            check(activity != null && activity != previous, "Rotation did not recreate the Activity");
            activities.add(activity);
            settle();
        } finally { test.removeMonitor(monitor); }
    }

    private void settle() {
        test.waitForIdleSync();
        SystemClock.sleep(250);
        test.waitForIdleSync();
    }

    private static String repeat(String value, int count) {
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < count; i++) result.append(value);
        return result.toString();
    }

    private static Object field(Object owner, String name) throws Exception {
        Field field = owner.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(owner);
    }

    private void ui(Checked action) throws Throwable {
        Throwable[] failure = {null};
        test.runOnMainSync(() -> { try { action.run(); } catch (Throwable error) { failure[0] = error; } });
        if (failure[0] != null) throw failure[0];
    }

    private void status(String message) {
        Bundle result = new Bundle();
        result.putString("stream", message + "\n");
        test.sendStatus(0, result);
    }

    private static void check(boolean value, String message) { if (!value) throw new AssertionError(message); }
}
