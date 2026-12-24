package com.weekweeks.app;

import android.app.Activity;
import android.app.Dialog;
import android.app.Instrumentation;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/** Actual host restoration of the focused editor field and its selected raw text; audit only. */
final class EditorSelectionDeviceChecks {
    private interface Checked { void run() throws Throwable; }
    private final Instrumentation test;
    private final List<Activity> activities = new ArrayList<>();
    private final List<String> failures = new ArrayList<>();
    private Activity activity;

    private EditorSelectionDeviceChecks(Instrumentation test) { this.test = test; }

    static void run(Instrumentation test) throws Throwable {
        check("com.weekweeks.app.audit".equals(test.getTargetContext().getPackageName()),
                "Editor selection checks refuse production data");
        EditorSelectionDeviceChecks checks = new EditorSelectionDeviceChecks(test);
        try {
            checks.activity = test.startActivitySync(new Intent(test.getTargetContext(), MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
            checks.activities.add(checks.activity);
            checks.settle();
            checks.roundTrip(false, 2, "Audit course room with selected text");
            checks.roundTrip(true, 4, "Audit event note\nwith selected text");
            checks.childRoundTrip(false, false);
            checks.childRoundTrip(true, false);
            checks.childRoundTrip(true, true);
            check(checks.failures.isEmpty(), "Editor focus/selection restoration failed: " + checks.failures);
            checks.status("EDITOR SELECTION PASS: real course/event editor fields and selected text survive "
                    + "Activity rotations; subsequent replacement reaches the original field; no records saved.");
        } finally {
            checks.ui(() -> {
                checks.closeEditor(false);
                checks.closeEditor(true);
                for (Activity owner : checks.activities) if (!owner.isDestroyed()) owner.finish();
            });
            test.waitForIdleSync();
        }
    }

    private void roundTrip(boolean event, int index, String raw) throws Throwable {
        String kind = event ? "EVENT" : "COURSE";
        ui(() -> {
            if (event) call(activity, "showPersonalEventEditor", new Class<?>[]{PersonalEvent.class}, (Object) null);
            else call(activity, "openPastelCourseEditor", new Class<?>[]{Course.class, int.class, int.class},
                    null, 0, 1);
            check(sheet(event) != null && sheet(event).isShowing(), kind + " editor failed to open");
            EditText[] inputs = inputs(event);
            inputs[0].setText("Unsaved " + kind + " selection draft");
            inputs[0].setSelection(1, 4);
            inputs[index].setText(raw);
            for (EditText input : inputs) input.setShowSoftInputOnFocus(false);
            check(inputs[index].requestFocus(), kind + " fixture field refused focus");
            inputs[index].setSelection(2, 8);
        });
        settle();
        ui(() -> {
            EditText[] inputs = inputs(event);
            check(inputs[index].hasFocus() && inputs[index].getSelectionStart() == 2
                    && inputs[index].getSelectionEnd() == 8, kind + " fixture selection was not established");
        });
        rotate();
        ui(() -> {
            check(sheet(event) != null && sheet(event).isShowing(), kind + " editor was not restored by its host");
            EditText[] inputs = inputs(event);
            check(raw.contentEquals(inputs[index].getText()), kind + " selected field lost its raw text");
            check(("Unsaved " + kind + " selection draft").contentEquals(inputs[0].getText()),
                    kind + " title draft was lost");
            check(inputs[0].getSelectionStart() == 1 && inputs[0].getSelectionEnd() == 4,
                    kind + " unfocused title selection was lost");
            Dialog dialog = (Dialog) field(sheet(event), event ? "activeEventDialog" : "activeCourseDialog");
            View focused = dialog.getCurrentFocus();
            int focusedIndex = -1;
            for (int i = 0; i < inputs.length; i++) if (inputs[i] == focused) focusedIndex = i;
            String result = kind + " expected field=" + index + " selected=2..8; actual field=" + focusedIndex
                    + " target selection=" + inputs[index].getSelectionStart() + ".." + inputs[index].getSelectionEnd();
            boolean matches = focused == inputs[index] && inputs[index].getSelectionStart() == 2
                    && inputs[index].getSelectionEnd() == 8;
            status((matches ? "PASS " : "FAIL ") + result);
            if (!matches) failures.add(result);
            // Model the next editing operation against the view that actually retained focus.
            // This does not depend on the emulator reporting a real IME inset or a key layout.
            if (focused instanceof EditText) {
                EditText input = (EditText) focused;
                int start = Math.max(0, Math.min(input.getSelectionStart(), input.getSelectionEnd()));
                int end = Math.max(start, Math.max(input.getSelectionStart(), input.getSelectionEnd()));
                input.getText().replace(start, end, "Z");
            }
            String expected = raw.substring(0, 2) + "Z" + raw.substring(8);
            if (!expected.contentEquals(inputs[index].getText()))
                failures.add(kind + " subsequent input did not replace the originally selected text");
            closeEditor(event);
        });
        settle();
    }

    private void childRoundTrip(boolean event, boolean datePicker) throws Throwable {
        int index = event ? 4 : 2;
        String kind = (event ? "EVENT" : "COURSE") + (datePicker ? " date picker" : " discard");
        String raw = "Unsubmitted child selection";
        ui(() -> {
            if (event) call(activity, "showPersonalEventEditor", new Class<?>[]{PersonalEvent.class}, (Object) null);
            else call(activity, "openPastelCourseEditor", new Class<?>[]{Course.class, int.class, int.class}, null, 0, 1);
            EditText[] inputs = inputs(event);
            inputs[0].setText("Unsaved child draft");
            inputs[index].setText(raw);
            for (EditText input : inputs) input.setShowSoftInputOnFocus(false);
            check(inputs[index].requestFocus(), kind + " field refused focus");
            inputs[index].setSelection(2, 8);
            Dialog parent = (Dialog) field(sheet(event), event ? "activeEventDialog" : "activeCourseDialog");
            if (datePicker) {
                View picker = findText(parent.getWindow().getDecorView(), activity.getString(R.string.sheet_pick_date));
                check(picker != null && picker.performClick(), "Date picker chip did not open");
            } else parent.cancel();
        });
        settle();
        // A second rotation while the child is still open verifies the parent focus is captureable.
        for (int pass = 0; pass < 2; pass++) {
            rotate();
            ui(() -> {
                Dialog child = (Dialog) field(sheet(event), datePicker ? "activeEventDatePicker" : "confirmation");
                check(child != null && child.isShowing(), kind + " child disappeared or acted automatically");
                check(child.getWindow().getDecorView().hasWindowFocus(), kind + " child lost window focus");
                EditText input = inputs(event)[index];
                check(input.hasFocus() && input.getSelectionStart() == 2 && input.getSelectionEnd() == 8,
                        kind + " parent focus/selection was not retained under the child");
                check(raw.contentEquals(input.getText()), kind + " parent draft changed under the child");
            });
        }
        ui(() -> {
            Dialog child = (Dialog) field(sheet(event), datePicker ? "activeEventDatePicker" : "confirmation");
            child.cancel();
        });
        settle();
        ui(() -> {
            EditText input = inputs(event)[index];
            check(input.hasFocus() && input.getSelectionStart() == 2 && input.getSelectionEnd() == 8,
                    kind + " parent did not regain its original edit position");
            check(raw.contentEquals(input.getText()), kind + " cancel changed the draft");
            closeEditor(event);
        });
        settle();
        status("PASS " + kind + " retains the parent edit position through two rotations without stealing child window focus");
    }

    private static View findText(View view, String text) {
        if (view instanceof TextView && text.contentEquals(((TextView) view).getText()) && view.isClickable()) return view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = findText(group.getChildAt(i), text);
                if (found != null) return found;
            }
        }
        return null;
    }

    private CourseBottomSheet sheet(boolean event) throws Exception {
        return (CourseBottomSheet) field(activity, event ? "activeEventEditor" : "activeCourseEditor");
    }

    private EditText[] inputs(boolean event) throws Exception {
        return (EditText[]) field(sheet(event), event ? "activeEventInputs" : "activeCourseInputs");
    }

    private void closeEditor(boolean event) throws Exception {
        if (activity == null || activity.isDestroyed()) return;
        CourseBottomSheet sheet = sheet(event);
        if (sheet != null) sheet.dismissForDestroy();
    }

    private void rotate() throws Throwable {
        Activity previous = activity;
        boolean landscape = previous.getResources().getConfiguration().orientation
                != Configuration.ORIENTATION_LANDSCAPE;
        Instrumentation.ActivityMonitor monitor = test.addMonitor(MainActivity.class.getName(), null, false);
        try {
            ui(() -> previous.setRequestedOrientation(landscape ? ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                    : ActivityInfo.SCREEN_ORIENTATION_PORTRAIT));
            Activity restored = test.waitForMonitorWithTimeout(monitor, 10000);
            check(restored != null && restored != previous, "Rotation did not recreate the Activity");
            activity = restored;
            activities.add(activity);
            settle();
            check(activity.getResources().getConfiguration().orientation == (landscape
                    ? Configuration.ORIENTATION_LANDSCAPE : Configuration.ORIENTATION_PORTRAIT),
                    "The Activity did not reach the requested orientation");
        } finally { test.removeMonitor(monitor); }
    }

    private static Object field(Object owner, String name) throws Exception {
        Field field = owner.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(owner);
    }

    private static Object call(Object owner, String name, Class<?>[] types, Object... arguments) throws Exception {
        Method method = owner.getClass().getDeclaredMethod(name, types);
        method.setAccessible(true);
        return method.invoke(owner, arguments);
    }

    private void ui(Checked action) throws Throwable {
        Throwable[] failure = {null};
        test.runOnMainSync(() -> { try { action.run(); } catch (Throwable error) { failure[0] = error; } });
        if (failure[0] != null) throw failure[0];
    }

    private void settle() { test.waitForIdleSync(); SystemClock.sleep(300); test.waitForIdleSync(); }

    private void status(String message) {
        Bundle result = new Bundle();
        result.putString("stream", message + "\n");
        test.sendStatus(0, result);
    }

    private static void check(boolean value, String message) { if (!value) throw new AssertionError(message); }
}
