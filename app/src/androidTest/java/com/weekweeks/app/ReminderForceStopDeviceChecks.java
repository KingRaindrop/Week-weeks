package com.weekweeks.app;

import android.app.Instrumentation;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import java.io.File;
import java.util.Calendar;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

/** Three externally orchestrated phases so adb can force-stop the isolated package between them. */
final class ReminderForceStopDeviceChecks {
    private static final String PLAN = "class_reminder_schedule_encrypted_v1";
    private static final String DIAGNOSTICS = "week_weeks_reminder_diagnostics_v1";
    private static final String FIXTURE = "force_stop_audit_fixture";
    private static final String BACKUP = "force_stop_audit_backup_v1";
    private static final String APP_PREFIX = "app:";
    private static final String DIAGNOSTICS_PREFIX = "diagnostics:";
    private static final SecureStorage SOURCES = new SecureStorage("week_weeks_courses_key");
    private static final SecureStorage SCHEDULE = new SecureStorage("week_weeks_reminder_schedule_key");

    static void prepare(Instrumentation test) throws Throwable {
        Context context = audit(test);
        SharedPreferences prefs = context.getSharedPreferences("week_weeks", 0);
        SharedPreferences backup = context.getSharedPreferences(BACKUP, Context.MODE_PRIVATE);
        check(backup.getAll().isEmpty() && context.getSharedPreferences(FIXTURE, 0).getAll().isEmpty()
                        && !new File(context.getFilesDir(), "force-stop-audit-backup.bin").exists(),
                "Clean up the previous force-stop fixture before preparing another");
        // Commit both namespaces together before changing any live preferences. Counts distinguish
        // intentionally empty preferences from an incomplete snapshot after a process restart.
        Map<String, ?> app = prefs.getAll();
        Map<String, ?> diagnostics = context.getSharedPreferences(DIAGNOSTICS, 0).getAll();
        SharedPreferences.Editor snapshot = backup.edit();
        copy(snapshot, APP_PREFIX, app);
        copy(snapshot, DIAGNOSTICS_PREFIX, diagnostics);
        check(snapshot.putInt("app_count", app.size()).putInt("diagnostics_count", diagnostics.size()).commit(),
                "Could not save isolated preferences");
        Calendar when = Calendar.getInstance();
        when.add(Calendar.MINUTE, 40);
        when.set(Calendar.SECOND, 0); when.set(Calendar.MILLISECOND, 0);
        PersonalEvent event = new PersonalEvent();
        event.id = 91752L; event.title = "Force stop QA reminder";
        event.year = when.get(Calendar.YEAR); event.month = when.get(Calendar.MONTH) + 1;
        event.day = when.get(Calendar.DAY_OF_MONTH);
        event.startMinutes = when.get(Calendar.HOUR_OF_DAY) * 60 + when.get(Calendar.MINUTE);
        event.remindMinutes = 10;
        JSONObject source = new JSONObject().put("id", event.id).put("title", event.title)
                .put("year", event.year).put("month", event.month).put("day", event.day)
                .put("start", event.startMinutes).put("end", event.endMinutes)
                .put("remind", event.remindMinutes).put("location", "").put("note", "");
        ReminderScheduler.clear(context);
        check(prefs.edit().clear().commit(), "Could not reset the disposable fixture");
        String cipher = SOURCES.encrypt(new JSONArray().put(source).toString());
        check(SafePreferences.commit(prefs, AcademicCalendarStore.putDates(new PreferenceTransaction(),
                AgendaDates.shift(event.dayMillis(), -7), AgendaDates.shift(event.dayMillis(), 70))
                .put(StoredTimetableSnapshot.COURSES_KEY, SOURCES.encrypt("[]"))
                .put(StoredTimetableSnapshot.EVENTS_KEY, cipher)
                .put("calendar_initialized", true).put("notifications_enabled", true)), "Fixture save failed");
        ReminderSourceRebuilder.rebuild(context);
        JSONObject plan = plan(prefs);
        check(plan.getJSONArray("entries").length() == 1, "No future reminder in the fixture plan");
        int requestCode = ReminderPlanBuilder.eventRequestCode(event);
        check(pending(context, requestCode) != null, "Fixture alarm PendingIntent is missing");
        check(context.getSharedPreferences(FIXTURE, 0).edit().clear()
                .putLong("generation", plan.getLong("generation")).putInt("request_code", requestCode)
                .putString("source", cipher).commit(), "Fixture metadata save failed");
        status(test, "PREPARED future force-stop reminder: requestCode=" + requestCode
                + ", generation=" + plan.getLong("generation") + ", trigger=" + event.triggerAtMillis());
    }

    static void verify(Instrumentation test) throws Throwable {
        Context context = audit(test);
        SharedPreferences fixture = context.getSharedPreferences(FIXTURE, 0);
        check(context.getSharedPreferences(BACKUP, Context.MODE_PRIVATE).contains("app_count")
                && fixture.contains("generation"), "Prepare the force-stop fixture first");
        SharedPreferences prefs = context.getSharedPreferences("week_weeks", 0);
        JSONObject plan = plan(prefs);
        check(plan.getLong("generation") != fixture.getLong("generation", 0),
                "Opening the Activity after force-stop reused the generation whose alarms the system removed");
        check(fixture.getString("source", "").equals(prefs.getString(StoredTimetableSnapshot.EVENTS_KEY, null)),
                "Recovery modified the event source");
        check(plan.getJSONArray("entries").length() == 1, "Recovery lost the future event");
        check(pending(context, fixture.getInt("request_code", 0)) != null, "Recovery did not recreate the alarm PendingIntent");
        check(ReminderScheduler.status(context).submissionOk, "Recovery reported a submission failure");
        status(test, "PASS force-stop recovery: fresh generation, future reminder re-created, event source unchanged");
    }

    static void cleanup(Instrumentation test) throws Throwable {
        Context context = audit(test);
        SharedPreferences backup = context.getSharedPreferences(BACKUP, Context.MODE_PRIVATE);
        Map<String, ?> snapshot = backup.getAll();
        Map<String, ?> app = read(snapshot, APP_PREFIX);
        Map<String, ?> diagnostics = read(snapshot, DIAGNOSTICS_PREFIX);
        check(app.size() == backup.getInt("app_count", -1)
                        && diagnostics.size() == backup.getInt("diagnostics_count", -1)
                        && snapshot.size() == app.size() + diagnostics.size() + 2,
                "No complete force-stop fixture backup to restore");
        ReminderScheduler.clear(context);
        SharedPreferences prefs = context.getSharedPreferences("week_weeks", 0);
        restore(prefs, app);
        ReminderScheduler.rescheduleStored(context);
        restore(prefs, app);
        restore(context.getSharedPreferences(DIAGNOSTICS, 0), diagnostics);
        check(context.getSharedPreferences(FIXTURE, 0).edit().clear().commit(), "Could not clear fixture metadata");
        check(backup.edit().clear().commit(), "Could not remove fixture backup");
        status(test, "CLEANED force-stop fixture; isolated preferences restored");
    }

    private static Context audit(Instrumentation test) {
        Context context = test.getTargetContext();
        check("com.weekweeks.app.audit".equals(context.getPackageName()) && !BuildConfig.ENABLE_TEST_COURSE,
                "Force-stop fixture is restricted to the isolated application");
        return context;
    }

    private static Map<String, ?> read(Map<String, ?> snapshot, String prefix) {
        Map<String, Object> values = new HashMap<>();
        for (Map.Entry<String, ?> entry : snapshot.entrySet()) {
            String key = entry.getKey();
            if (key.startsWith(prefix)) values.put(key.substring(prefix.length()), entry.getValue());
        }
        return values;
    }
    private static JSONObject plan(SharedPreferences prefs) throws Exception {
        return new JSONObject(SCHEDULE.decrypt(prefs.getString(PLAN, "")));
    }
    private static PendingIntent pending(Context context, int requestCode) {
        return PendingIntent.getBroadcast(context, requestCode, new Intent(context, ClassReminderReceiver.class),
                PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_IMMUTABLE);
    }
    private static void restore(SharedPreferences prefs, Map<String, ?> values) {
        SharedPreferences.Editor edit = prefs.edit().clear();
        copy(edit, "", values);
        check(edit.commit(), "Could not restore isolated preferences");
    }
    private static void copy(SharedPreferences.Editor edit, String prefix, Map<String, ?> values) {
        for (Map.Entry<String, ?> entry : values.entrySet()) {
            String key = prefix + entry.getKey();
            Object value = entry.getValue();
            if (value instanceof String) edit.putString(key, (String) value);
            else if (value instanceof Boolean) edit.putBoolean(key, (Boolean) value);
            else if (value instanceof Integer) edit.putInt(key, (Integer) value);
            else if (value instanceof Long) edit.putLong(key, (Long) value);
            else if (value instanceof Float) edit.putFloat(key, (Float) value);
            else if (value instanceof Set<?>) {
                Set<String> strings = new HashSet<>();
                for (Object item : (Set<?>) value) strings.add((String) item);
                edit.putStringSet(key, strings);
            } else throw new AssertionError("Unsupported preference type in the isolated application");
        }
    }
    private static void status(Instrumentation test, String message) {
        Bundle bundle = new Bundle(); bundle.putString("stream", message + "\n"); test.sendStatus(0, bundle);
    }
    private static void check(boolean value, String message) { if (!value) throw new AssertionError(message); }
}

final class ReminderForceStopPrepareDeviceChecks {
    static void run(Instrumentation test) throws Throwable { ReminderForceStopDeviceChecks.prepare(test); }
}
final class ReminderForceStopVerifyDeviceChecks {
    static void run(Instrumentation test) throws Throwable { ReminderForceStopDeviceChecks.verify(test); }
}
final class ReminderForceStopCleanupDeviceChecks {
    static void run(Instrumentation test) throws Throwable { ReminderForceStopDeviceChecks.cleanup(test); }
}
