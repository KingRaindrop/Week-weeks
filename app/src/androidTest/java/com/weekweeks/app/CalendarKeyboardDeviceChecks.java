package com.weekweeks.app;

import android.app.Activity;
import android.app.DatePickerDialog;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;
import androidx.appcompat.app.AlertDialog;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Real keyboard traversal and activation of the required calendar form; isolated audit APK only. */
final class CalendarKeyboardDeviceChecks {
    private interface Checked { void run() throws Throwable; }
    private final Instrumentation test;
    private Activity activity;
    private CalendarSetupDialog editor;
    private boolean originalTouchMode, capturedTouchMode;

    private CalendarKeyboardDeviceChecks(Instrumentation test) { this.test = test; }

    static void run(Instrumentation test) throws Throwable {
        Context context = test.getTargetContext();
        check("com.weekweeks.app.audit".equals(context.getPackageName()) && !BuildConfig.ENABLE_TEST_COURSE,
                "Calendar keyboard checks refuse production or automatically seeded application");
        SharedPreferences prefs = context.getSharedPreferences("week_weeks", Context.MODE_PRIVATE);
        SharedPreferences diagnostics = context.getSharedPreferences("week_weeks_reminder_diagnostics_v1", Context.MODE_PRIVATE);
        Map<String, ?> before = new HashMap<>(prefs.getAll());
        Map<String, ?> beforeDiagnostics = new HashMap<>(diagnostics.getAll());
        CalendarKeyboardDeviceChecks checks = new CalendarKeyboardDeviceChecks(test);
        Throwable failure = null;
        try {
            checks.ui(() -> {
                ReminderScheduler.clear(context);
                restore(prefs, new HashMap<>());
                SecureStorage sources = new SecureStorage("week_weeks_courses_key");
                long today = AgendaDates.shift(System.currentTimeMillis(), 0);
                check(SafePreferences.commit(prefs, AcademicCalendarStore.putDates(new PreferenceTransaction(),
                        AgendaDates.shift(today, -7), AgendaDates.shift(today, 70))
                        .put(StoredTimetableSnapshot.COURSES_KEY, sources.encrypt("[]"))
                        .put(StoredTimetableSnapshot.EVENTS_KEY, sources.encrypt("[]"))
                        .put("calendar_initialized", true).put("notifications_enabled", false)
                        .put(AppFonts.KEY, AppFonts.SYSTEM)), "Could not install calendar keyboard fixture");
            });
            checks.activity = test.startActivitySync(new Intent(context, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
            checks.settle();
            Map<String, ?> baseline = new HashMap<>(prefs.getAll());
            checks.ui(() -> {
                checks.originalTouchMode = checks.activity.getWindow().getDecorView().isInTouchMode();
                checks.capturedTouchMode = true;
                invoke(checks.activity, "showCalendarImportDialog", new Class<?>[]{boolean.class}, true);
                checks.editor = (CalendarSetupDialog) field(checks.activity, "calendarEditor");
                check(checks.editor != null && checks.editor.dialog.isShowing() && checks.editor.state.firstRun,
                        "Required first-run calendar did not open");
            });
            checks.settle();
            checks.firstRunTraversal(baseline, prefs);
        } catch (Throwable error) {
            failure = error;
        } finally {
            try {
                checks.ui(() -> {
                    if (checks.editor != null) {
                        checks.editor.closeChild();
                        checks.editor.dialog.dismiss();
                    }
                    if (checks.activity != null && !checks.activity.isDestroyed()) checks.activity.finish();
                });
                test.waitForIdleSync();
                if (checks.capturedTouchMode) test.setInTouchMode(checks.originalTouchMode);
                checks.ui(() -> {
                    ReminderScheduler.clear(context);
                    restore(prefs, before);
                    ReminderScheduler.rescheduleStored(context);
                    restore(prefs, before);
                    restore(diagnostics, beforeDiagnostics);
                    check(before.equals(prefs.getAll()) && beforeDiagnostics.equals(diagnostics.getAll()),
                            "Calendar keyboard cleanup did not restore audit preferences exactly");
                });
            } catch (Throwable cleanup) {
                if (failure == null) failure = cleanup; else failure.addSuppressed(cleanup);
            }
        }
        if (failure != null) throw failure;
        checks.status("CALENDAR KEYBOARD PASS: Tab reaches start, Enter opens its picker, DPAD reaches end, "
                + "DPAD_CENTER opens its picker; cancel preserves both fields and required parent; "
                + "single-tap opening remains available; date labels identify both read-only controls; audit preferences restored exactly. "
                + "No real-IME obstruction claim.");
    }

    private void firstRunTraversal(Map<String, ?> baseline, SharedPreferences prefs) throws Throwable {
        EditText start = input("startInput"), end = input("endInput");
        ui(() -> check(start.length() == 0 && end.length() == 0, "Required form must start with empty dates"));
        // A real keyboard event exits touch navigation; use the resulting platform focus rather
        // than assuming a native action button accepts requestFocus while still in touch mode.
        key(KeyEvent.KEYCODE_TAB);
        ui(() -> status("Keyboard fixture: windowFocus=" + editor.dialog.getWindow().getDecorView().hasWindowFocus()
                + "; save=" + focusState(editor.dialog.getButton(AlertDialog.BUTTON_POSITIVE))
                + "; start=" + focusState(start) + "; end=" + focusState(end)
                + "; current=" + focusState(editor.dialog.getCurrentFocus())));
        reach(start, KeyEvent.KEYCODE_TAB, 10, "start date by Tab");
        key(KeyEvent.KEYCODE_ENTER);
        assertPickerThenCancel("start", baseline, prefs);
        // Traverse from the start control; do not programmatically focus either date control.
        reach(start, KeyEvent.KEYCODE_TAB, 10, "start date after picker cancel");
        reach(end, KeyEvent.KEYCODE_DPAD_DOWN, 6, "end date by DPAD_DOWN");
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        assertPickerThenCancel("end", baseline, prefs);
        ui(() -> {
            View root = editor.dialog.getWindow().getDecorView();
            check(start.getId() != View.NO_ID && end.getId() != View.NO_ID && start.getId() != end.getId(),
                    "Date controls need distinct label targets");
            TextView startLabel = label(root, activity.getString(R.string.main_label_term_start));
            TextView endLabel = label(root, activity.getString(R.string.main_label_term_end));
            check(startLabel != null && startLabel.getLabelFor() == start.getId(), "Term-start label is not associated with its control");
            check(endLabel != null && endLabel.getLabelFor() == end.getId(), "Term-end label is not associated with its control");
            for (EditText input : new EditText[]{start, end}) {
                check(input.getKeyListener() == null && !input.isCursorVisible() && !input.getShowSoftInputOnFocus(),
                        "Keyboard-focusable date action must remain read-only and must not request an IME");
                android.view.accessibility.AccessibilityNodeInfo node = input.createAccessibilityNodeInfo();
                try {
                    check(android.widget.Button.class.getName().contentEquals(node.getClassName()) && !node.isEditable(),
                            "Date picker action is incorrectly announced as an editable text field");
                } finally { node.recycle(); }
            }
        });
        // Keyboard support must not turn the existing one-tap action into focus-then-tap.
        test.setInTouchMode(true);
        int[] position = new int[2];
        ui(() -> {
            start.getLocationOnScreen(position);
            position[0] += start.getWidth() / 2;
            position[1] += start.getHeight() / 2;
        });
        long time = SystemClock.uptimeMillis();
        MotionEvent down = MotionEvent.obtain(time, time, MotionEvent.ACTION_DOWN, position[0], position[1], 0);
        MotionEvent up = MotionEvent.obtain(time, time + 50, MotionEvent.ACTION_UP, position[0], position[1], 0);
        try { test.sendPointerSync(down); test.sendPointerSync(up); }
        finally { down.recycle(); up.recycle(); }
        settle();
        assertPickerThenCancel("single-touch start", baseline, prefs);
    }

    private void reach(View target, int directionKey, int attempts, String description) throws Throwable {
        for (int i = 0; i <= attempts; i++) {
            boolean[] focused = {false};
            ui(() -> focused[0] = editor.dialog.getCurrentFocus() == target);
            if (focused[0]) return;
            if (i < attempts) key(directionKey);
        }
        throw new AssertionError("Could not reach " + description + " using real key events");
    }

    private void assertPickerThenCancel(String name, Map<String, ?> baseline, SharedPreferences prefs) throws Throwable {
        ui(() -> {
            DatePickerDialog picker = (DatePickerDialog) field(editor, "picker");
            check(picker != null && picker.isShowing(), "Keyboard activation did not open " + name + " picker");
        });
        key(KeyEvent.KEYCODE_BACK);
        ui(() -> {
            check(field(editor, "picker") == null, "Back did not close the date picker");
            check(editor.dialog.isShowing() && !editor.state.finished, "Canceling child dismissed required calendar form");
            check(input("startInput").length() == 0 && input("endInput").length() == 0,
                    "Canceled picker modified first-run dates");
            check(baseline.equals(prefs.getAll()), "Keyboard date navigation saved preferences before parent Save");
        });
        status("PASS input activation opens " + name + " date picker; Back preserves blank dates and required parent");
    }

    private EditText input(String name) throws Exception { return (EditText) field(editor, name); }

    private static String focusState(View view) {
        return view == null ? "none" : view.getClass().getSimpleName() + "#" + view.getId()
                + "[focusable=" + view.isFocusable() + ",enabled=" + view.isEnabled()
                + ",touchMode=" + view.isInTouchMode() + ",focused=" + view.hasFocus() + "]";
    }

    private static TextView label(View root, String text) {
        if (root instanceof TextView && text.contentEquals(((TextView) root).getText())) return (TextView) root;
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                TextView found = label(group.getChildAt(i), text);
                if (found != null) return found;
            }
        }
        return null;
    }

    private void key(int code) {
        test.sendKeyDownUpSync(code);
        settle();
    }

    private void settle() { test.waitForIdleSync(); SystemClock.sleep(100); test.waitForIdleSync(); }

    private void ui(Checked action) throws Throwable {
        Throwable[] failure = {null};
        test.runOnMainSync(() -> { try { action.run(); } catch (Throwable error) { failure[0] = error; } });
        if (failure[0] != null) throw failure[0];
    }

    private static Object field(Object owner, String name) throws Exception {
        Field field = owner.getClass().getDeclaredField(name); field.setAccessible(true); return field.get(owner);
    }

    private static void invoke(Object owner, String name, Class<?>[] types, Object... args) throws Throwable {
        Method method = owner.getClass().getDeclaredMethod(name, types); method.setAccessible(true);
        try { method.invoke(owner, args); } catch (InvocationTargetException failure) { throw failure.getCause(); }
    }

    @SuppressWarnings("unchecked") private static void restore(SharedPreferences prefs, Map<String, ?> values) {
        SharedPreferences.Editor edit = prefs.edit().clear();
        for (Map.Entry<String, ?> entry : values.entrySet()) {
            String key = entry.getKey(); Object value = entry.getValue();
            if (value instanceof String) edit.putString(key, (String) value);
            else if (value instanceof Boolean) edit.putBoolean(key, (Boolean) value);
            else if (value instanceof Integer) edit.putInt(key, (Integer) value);
            else if (value instanceof Long) edit.putLong(key, (Long) value);
            else if (value instanceof Float) edit.putFloat(key, (Float) value);
            else if (value instanceof Set) edit.putStringSet(key, new HashSet<>((Set<String>) value));
        }
        check(edit.commit(), "Audit preference restore failed");
    }

    private void status(String message) {
        Bundle update = new Bundle(); update.putString("stream", message + "\n"); test.sendStatus(0, update);
    }

    private static void check(boolean value, String message) { if (!value) throw new AssertionError(message); }
}
