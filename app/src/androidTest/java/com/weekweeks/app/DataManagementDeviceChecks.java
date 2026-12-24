package com.weekweeks.app;

import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.view.View;
import androidx.appcompat.app.AlertDialog;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;

final class DataManagementDeviceChecks {
    private static Object field(Object target, String key) throws Exception {
        Field f = target.getClass().getDeclaredField(key);
        f.setAccessible(true);
        return f.get(target);
    }

    static void run(Instrumentation test) throws Exception {
        Context context = test.getTargetContext();
        if (!context.getPackageName().equals("com.weekweeks.app.audit")) throw new AssertionError("Audit only");
        TimetableImageDeviceChecks.run(context);
        MainActivity activity = (MainActivity)test.startActivitySync(new Intent(context, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        test.waitForIdleSync();
        MainActivity current = activity;
        try {
            Exception[] failure = new Exception[1];
            test.runOnMainSync(() -> {
                try {
                    WeekInputField input = new WeekInputField(activity, 60);
                    input.setInitialWeeks("1-4");
                    input.getText().replace(0, 3,
                            "1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16,17,18,19,20,21,22,23,24");
                    if (!"1-4".equals(input.normalizedWeeks())) throw new IllegalStateException("Week selection lost");
                    input.getText().replace(0, 3, "1-16週單週");
                    if (!"1-16周单周".equals(input.normalizedWeeks())) throw new IllegalStateException("Week translation");
                    Method settings = MainActivity.class.getDeclaredMethod("showSettingsDialog");
                    settings.setAccessible(true);
                    settings.invoke(activity);
                    View overlay = (View)field(activity, "settingsOverlay");
                    overlay.findViewWithTag("settings:row:data_management").performClick();
                    AlertDialog dialog = (AlertDialog)((List<?>)field(activity, "ownedDialogs")).get(0);
                    View root = dialog.getWindow().getDecorView();
                    for (String action : new String[]{"data_import", "data_csv", "data_ics", "data_png", "data_backup"}) {
                        if (root.findViewWithTag("data:" + action) == null) throw new IllegalStateException(action);
                    }
                    root.findViewWithTag("data:data_backup").performClick();
                    root.findViewWithTag("data:data_protect").performClick();
                    DataTransfer state = (DataTransfer)field(activity, "dataTransfer");
                    if (state.page != DataTransfer.Page.PASSWORD) throw new IllegalStateException("Empty password accepted");
                } catch (Exception e) { failure[0] = e; }
            });
            if (failure[0] != null) throw failure[0];
            // A dismissed old window must not detach or close the new observer on recreation.
            Instrumentation.ActivityMonitor monitor = test.addMonitor(MainActivity.class.getName(), null, false);
            try {
                test.runOnMainSync(activity::recreate);
                MainActivity next = (MainActivity)test.waitForMonitorWithTimeout(monitor, 10_000);
                if (next == null || next == activity) throw new AssertionError("Activity did not recreate");
                current = next;
            } finally {
                test.removeMonitor(monitor);
            }
            test.waitForIdleSync();
            MainActivity restored = current;
            test.runOnMainSync(() -> {
                try {
                    DataTransfer state = (DataTransfer)field(restored, "dataTransfer");
                    AlertDialog dialog = (AlertDialog)((List<?>)field(restored, "ownedDialogs")).get(0);
                    View root = dialog.getWindow().getDecorView();
                    if (state != field(activity, "dataTransfer") || state.page != DataTransfer.Page.PASSWORD
                            || root.findViewWithTag("data:data_protect") == null)
                        throw new IllegalStateException("Data management page lost on rotation");
                    dialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
                    if (state.page != DataTransfer.Page.HOME || root.findViewWithTag("data:data_backup") == null)
                        throw new IllegalStateException("Cancel not handled after rotation");
                    dialog.dismiss();
                } catch (Exception e) { failure[0] = e; }
            });
            if (failure[0] != null) throw failure[0];
            test.waitForIdleSync();
            if (!(boolean)field(field(restored, "dataTransfer"), "open")
                    && field(restored, "settingsOverlay") != null) return;
            throw new AssertionError("Data transfer not closed or settings not restored");
        } finally {
            test.runOnMainSync(current::finish);
        }
    }
}
