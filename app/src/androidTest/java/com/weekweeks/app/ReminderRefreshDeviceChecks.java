package com.weekweeks.app;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Calendar;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

/** Real Activity/Keystore checks; no timing assertions about OEM alarm delivery. */
final class ReminderRefreshDeviceChecks {
    private static final String SCHEDULE_KEY = "class_reminder_schedule_encrypted_v1";
    private static final SecureStorage SOURCES = new SecureStorage("week_weeks_courses_key");
    private static final SecureStorage SCHEDULE = new SecureStorage("week_weeks_reminder_schedule_key");

    static void run(Instrumentation test) throws Throwable {
        Context context = test.getTargetContext();
        check("com.weekweeks.app.audit".equals(context.getPackageName()) && !BuildConfig.ENABLE_TEST_COURSE,
                "Refusing non-isolated or automatically seeded application");
        SharedPreferences prefs = context.getSharedPreferences("week_weeks", Context.MODE_PRIVATE);
        SharedPreferences diagnostics = context.getSharedPreferences("week_weeks_reminder_diagnostics_v1", Context.MODE_PRIVATE);
        Map<String, ?> saved = new HashMap<>(prefs.getAll());
        Map<String, ?> savedDiagnostics = new HashMap<>(diagnostics.getAll());
        Activity[] current = {null};
        PersonalEvent event = event();
        try {
            ui(test, () -> {
                ReminderScheduler.clear(context);
                restore(prefs, new HashMap<>());
                JSONObject source = new JSONObject().put("id", event.id).put("title", event.title)
                        .put("year", event.year).put("month", event.month).put("day", event.day)
                        .put("start", event.startMinutes).put("end", event.endMinutes)
                        .put("remind", event.remindMinutes).put("location", "").put("note", "");
                check(SafePreferences.commit(prefs, AcademicCalendarStore.putDates(new PreferenceTransaction(),
                        AgendaDates.shift(event.dayMillis(), -7), AgendaDates.shift(event.dayMillis(), 70))
                        .put(StoredTimetableSnapshot.COURSES_KEY, SOURCES.encrypt("[]"))
                        .put(StoredTimetableSnapshot.EVENTS_KEY, SOURCES.encrypt(new JSONArray().put(source).toString()))
                        .put("calendar_initialized", true).put("notifications_enabled", true)), "Could not save isolated fixture");
                ReminderSourceRebuilder.rebuild(context);
                check(plan(prefs).getJSONArray("entries").length() == 1, "Fixture reminder was not scheduled");
            });
            String original = prefs.getString(SCHEDULE_KEY, null);
            long originalGeneration = plan(prefs).getLong("generation");
            current[0] = launch(test);
            check(original.equals(prefs.getString(SCHEDULE_KEY, null)), "Activity startup replaced an unchanged plan");
            Instrumentation.ActivityMonitor monitor = test.addMonitor(MainActivity.class.getName(), null, false);
            try {
                Activity previous = current[0];
                ui(test, previous::recreate);
                current[0] = test.waitForMonitorWithTimeout(monitor, 10000);
                check(current[0] != null && current[0] != previous, "Activity did not recreate");
                test.waitForIdleSync();
            } finally { test.removeMonitor(monitor); }
            check(original.equals(prefs.getString(SCHEDULE_KEY, null)), "Activity recreation replaced an unchanged plan");
            ui(test, () -> current[0].finish());
            test.waitForIdleSync();
            current[0] = launch(test);
            check(original.equals(prefs.getString(SCHEDULE_KEY, null)), "Fresh Activity launch replaced an unchanged plan");
            ui(test, () -> {
                PersonalEvent edited = event.copy();
                edited.title = "Audit changed reminder";
                Method save = MainActivity.class.getDeclaredMethod("savePersonalEvents", java.util.List.class);
                save.setAccessible(true);
                check(save.invoke(current[0], Arrays.asList(edited)) == null, "Actual event save failed");
                JSONObject plan = plan(prefs);
                check(plan.getLong("generation") != originalGeneration, "Actual source edit failed to replace the generation");
                check(edited.title.equals(plan.getJSONArray("entries").getJSONObject(0).getString("name")),
                        "Actual event edit left obsolete notification text");
                long editedGeneration = plan.getLong("generation");
                ReminderSourceRebuilder.rebuild(context);
                check(plan(prefs).getLong("generation") != editedGeneration, "Explicit force rebuild was incorrectly skipped");
            });
            Bundle status = new Bundle();
            status.putString("stream", "PASS reminder refresh: real startup/recreation/fresh Activity retain unchanged encrypted plan; actual event save and explicit rebuild replace it\n");
            test.sendStatus(0, status);
        } finally {
            ui(test, () -> {
                if (current[0] != null && !current[0].isDestroyed()) current[0].finish();
                ReminderScheduler.clear(context);
                restore(prefs, saved);
                ReminderScheduler.rescheduleStored(context);
                restore(prefs, saved);
                restore(diagnostics, savedDiagnostics);
            });
            test.waitForIdleSync();
        }
    }

    private static Activity launch(Instrumentation test) {
        Activity activity = test.startActivitySync(new Intent(test.getTargetContext(), MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        test.waitForIdleSync();
        return activity;
    }

    private static PersonalEvent event() {
        Calendar day = Calendar.getInstance();
        day.add(Calendar.DAY_OF_YEAR, 3);
        PersonalEvent event = new PersonalEvent();
        event.id = 91751L; event.title = "Audit unchanged reminder";
        event.year = day.get(Calendar.YEAR); event.month = day.get(Calendar.MONTH) + 1;
        event.day = day.get(Calendar.DAY_OF_MONTH); event.startMinutes = 10 * 60;
        event.endMinutes = 11 * 60; event.remindMinutes = 10;
        return event;
    }

    private static JSONObject plan(SharedPreferences prefs) throws Exception {
        return new JSONObject(SCHEDULE.decrypt(prefs.getString(SCHEDULE_KEY, "")));
    }

    @SuppressWarnings("unchecked") private static void restore(SharedPreferences prefs, Map<String, ?> values) {
        SharedPreferences.Editor editor = prefs.edit().clear();
        for (Map.Entry<String, ?> entry : values.entrySet()) {
            String key = entry.getKey(); Object value = entry.getValue();
            if (value instanceof String) editor.putString(key, (String) value);
            else if (value instanceof Boolean) editor.putBoolean(key, (Boolean) value);
            else if (value instanceof Integer) editor.putInt(key, (Integer) value);
            else if (value instanceof Long) editor.putLong(key, (Long) value);
            else if (value instanceof Float) editor.putFloat(key, (Float) value);
            else if (value instanceof Set) editor.putStringSet(key, new HashSet<>((Set<String>) value));
        }
        check(editor.commit(), "Audit preference restore failed");
    }

    private interface Checked { void run() throws Throwable; }
    private static void ui(Instrumentation test, Checked action) throws Throwable {
        Throwable[] failure = {null};
        test.runOnMainSync(() -> { try { action.run(); } catch (Throwable error) { failure[0] = error; } });
        if (failure[0] != null) throw failure[0];
    }
    private static void check(boolean value, String message) { if (!value) throw new AssertionError(message); }
}
