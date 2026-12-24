package com.weekweeks.app;

import android.app.Instrumentation;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import com.weekweeks.app.data.storage.BackupFile;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import static com.weekweeks.app.StoredTimetableSnapshot.*;

/** End-to-end portable backups against Android JSON, Keystore and a disposable preferences file. */
final class BackupDeviceChecks {
    private static final int MONDAY = 20300304;
    private static final String COURSE = "Audit 课程 / Lab";
    private static final String EVENT = "Audit 私人日程";
    private static final String LOCAL_ONLY = "class_reminder_schedule_encrypted_v1";

    static void run(Instrumentation test) throws Exception {
        run(test.getTargetContext());
    }

    static void run(Context context) throws Exception {
        check("com.weekweeks.app.audit".equals(context.getPackageName()), "Requires the isolated audit package");
        String name = "backup_device_audit_" + System.nanoTime();
        SharedPreferences prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE);
        check(prefs.getAll().isEmpty(), "Fixture is not isolated");
        try {
            TimetableBackup empty = TimetableBackup.capture(prefs, MainActivity.COURSE_COLORS, true);
            check(!empty.calendarSet && !empty.periods.isEmpty(), "Missing defaults on a new install");
            seed(prefs);
            String times = prefs.getString(PERIOD_TIMES_KEY, null);
            long end = prefs.getLong("calendar_end_millis", 0);
            check(prefs.edit().putString(PERIOD_TIMES_KEY, "[123]").commit(), "Corrupt period fixture");
            rejectBrokenSchedule(prefs);
            check(prefs.edit().putString(PERIOD_TIMES_KEY, times).remove("calendar_end_millis").commit(),
                    "Partial term fixture");
            rejectBrokenSchedule(prefs);
            check(prefs.edit().putLong("calendar_end_millis", end).commit(), "Fix term fixture");
            String originalCourses = prefs.getString(COURSES_KEY, "");
            String originalEvents = prefs.getString(EVENTS_KEY, "");
            check(!originalCourses.contains(COURSE) && !originalEvents.contains(EVENT), "Plaintext local records");
            TimetableBackup source = TimetableBackup.capture(prefs, MainActivity.COURSE_COLORS, true);
            check(source.courses.size() == 1 && source.events.size() == 1 && source.changes == 4,
                    "Could not read encrypted fixture");
            check(TimetableBackup.capture(prefs, MainActivity.COURSE_COLORS, false).events.isEmpty(),
                    "Course-only export included personal events");
            String json = source.serialize();
            check(!json.contains(LOCAL_ONLY) && !json.contains("source-only"), "Device data leaked into backup");
            byte[] plain = BackupFile.encode(json, new char[0]);
            byte[] encrypted = BackupFile.encode(json, password());
            check(!BackupFile.encrypted(plain) && BackupFile.encrypted(encrypted), "Incorrect backup protection");

            // Simulate an installation with different data. Preparing a preview must not replace it.
            check(prefs.edit().clear().putString(LEGACY_COURSES_KEY, "[]").putString(LOCAL_ONLY, "destination")
                    .putInt("theme_mode", 1).putBoolean("notifications_enabled", true).commit(), "Fixture reset");
            rejectWrongPassword(prefs, encrypted, "not-the-test-password".toCharArray());
            byte[] damagedTag = encrypted.clone();
            damagedTag[damagedTag.length - 1] ^= 1;
            rejectWrongPassword(prefs, damagedTag, password());
            byte[] damaged = plain.clone();
            damaged[damaged.length - 1] ^= 1;
            reject(prefs, damaged, new char[0]);
            reject(prefs, BackupFile.encode(new JSONObject(json).put("version", 999).toString(), new char[0]),
                    new char[0]);
            reject(prefs, BackupFile.encode(json + "{}", new char[0]), new char[0]);
            JSONObject invalid = new JSONObject(json);
            invalid.getJSONObject("settings").put(LOCAL_ONLY, "unexpected");
            reject(prefs, BackupFile.encode(invalid.toString(), new char[0]), new char[0]);
            invalid = new JSONObject(json);
            invalid.getJSONArray("courses").getJSONObject(0).put("endPeriod", 3);
            reject(prefs, BackupFile.encode(invalid.toString(), new char[0]), new char[0]);
            invalid = new JSONObject(json);
            invalid.getJSONArray("courses").getJSONObject(0).put("weeks", "1-31");
            reject(prefs, BackupFile.encode(invalid.toString(), new char[0]), new char[0]);
            invalid = new JSONObject(json);
            invalid.getJSONArray("events").put(invalid.getJSONArray("events").getJSONObject(0));
            reject(prefs, BackupFile.encode(invalid.toString(), new char[0]), new char[0]);
            verifyRollback(prefs, source.prepare());

            restore(prefs, plain, new char[0], json);
            check(!originalCourses.equals(prefs.getString(COURSES_KEY, null))
                    && !originalEvents.equals(prefs.getString(EVENTS_KEY, null)), "Restore reused local ciphertext");
            check(prefs.edit().remove(COURSES_KEY).remove(EVENTS_KEY).remove(AppLanguage.KEY).commit(),
                    "Could not prepare second destination");
            restore(prefs, encrypted, password(), json);
        } finally {
            if (Build.VERSION.SDK_INT >= 24) context.deleteSharedPreferences(name);
            else prefs.edit().clear().commit();
        }
    }

    private static void rejectBrokenSchedule(SharedPreferences prefs) throws Exception {
        for (boolean includeEvents : new boolean[]{false, true}) {
            try {
                TimetableBackup.capture(prefs, MainActivity.COURSE_COLORS, includeEvents);
                throw new AssertionError("Corrupt schedule exported as defaults");
            } catch (TimetableBackup.InvalidSchedule expected) { }
        }
    }

    private static void seed(SharedPreferences prefs) throws Exception {
        Course course = new Course();
        course.id = 4_123_456_789L;
        course.day = 0; course.period = 1; course.endPeriod = 2;
        course.name = COURSE; course.weeks = "1-4"; course.teacher = "QA"; course.room = "R1";
        course.color = MainActivity.COURSE_COLORS[1];
        course.changes.put(MONDAY, new LessonSchedule.Change(MONDAY, 20300305, 2, 2, "R2"));
        course.changes.put(20300311, new LessonSchedule.Change(20300311, 0, 0, 0, ""));
        PersonalEvent event = new PersonalEvent();
        event.id = 5_123_456_789L;
        ScheduleDay.set(event, MONDAY);
        event.title = EVENT; event.note = "Test\n\"draft\""; event.location = "Office";
        event.startMinutes = 500; event.endMinutes = 540; event.remindMinutes = 20;
        event.repeat = EventSeries.WEEKLY; event.weekdays = 1; event.until = 20300331;
        event.showInTimetable = false;
        PersonalEvent moved = event.copyFields();
        ScheduleDay.set(moved, 20300306);
        moved.title = "Rescheduled"; moved.remindMinutes = 0; moved.showInTimetable = true;
        event.changes.put(MONDAY, moved);
        event.changes.put(20300311, null);
        PreferenceTransaction tx = AcademicCalendarStore.putDates(new PreferenceTransaction(),
                ScheduleDay.millis(MONDAY), ScheduleDay.millis(20300331))
                .put("calendar_initialized", true).put("calendar_name", "Audit term")
                .put(PERIOD_TIMES_KEY, new JSONArray(Arrays.asList("08:10-08:55", "09:00-09:45")).toString())
                .put("theme_mode", 2).put("accent_preset", 3).put("show_teacher_name", true)
                .put("notifications_enabled", false).put(AppLanguage.KEY, AppLanguage.ZH_HANT)
                .put(AppFonts.KEY, AppFonts.OPPO_SANS).put(AppFonts.SIZE_KEY, 115)
                .put(DisplayMode.PREF_KEY, DisplayMode.AGENDA.storedValue).put(LOCAL_ONLY, "source-only");
        TimetableRepository.stageCourses(tx, TimetableRepository.courses(Collections.singletonList(course)));
        TimetableRepository.stageEvents(tx, TimetableRepository.events(Collections.singletonList(event)));
        check(SafePreferences.commit(prefs, tx), "Cannot seed isolated encrypted data");
    }

    // Exercise the real decode/preview/confirm path in memory, without opening the system file picker.
    private static void preview(DataTransfer state, byte[] bytes, char[] password) throws Exception {
        state.open = true;
        Method decode = DataTransfer.class.getDeclaredMethod("decode", byte[].class, char[].class);
        decode.setAccessible(true);
        try {
            byte[] file = BackupFile.read(new ByteArrayInputStream(bytes));
            ((Runnable) decode.invoke(state, file, password)).run();
        } catch (InvocationTargetException failure) {
            if (failure.getCause() instanceof Exception) throw (Exception) failure.getCause();
            throw failure;
        } finally {
            for (char c : password) check(c == 0, "Password buffer not cleared");
        }
    }

    private static void restore(SharedPreferences prefs, byte[] file, char[] secret, String expected) throws Exception {
        Map<String, ?> before = prefs.getAll();
        DataTransfer state = new DataTransfer();
        try {
            check(!state.confirm(prefs), "Confirmed a missing preview");
            preview(state, file, secret);
            check(state.page == DataTransfer.Page.PREVIEW && state.preview.changes == 4,
                    "Preview did not retain all changes");
            check(before.equals(prefs.getAll()), "Preview changed the destination");
            check(state.confirm(prefs) && !state.confirm(prefs), "Confirmation failed or was replayable");
            check(!prefs.contains(LEGACY_COURSES_KEY) && "destination".equals(prefs.getString(LOCAL_ONLY, null)),
                    "Restore kept legacy courses or overwrote local alarm metadata");
            TimetableBackup restored = TimetableBackup.capture(prefs, MainActivity.COURSE_COLORS, true);
            check(expected.equals(restored.serialize()), "Portable fields changed during round trip");
            check(restored.calendarSet && ScheduleDay.at(restored.start) == MONDAY
                    && prefs.getInt("calendar_total_weeks", -1) == 4, "Incorrect term or week count");
            check(restored.courses.get(0).changes.get(MONDAY).target == 20300305
                    && restored.courses.get(0).changes.get(20300311).target == 0, "Lost lesson changes");
            PersonalEvent event = restored.events.get(0);
            check(EventSeries.occurrence(event, 20300311) == null && !event.showInTimetable
                    && EventSeries.occurrence(event, MONDAY).remindMinutes == 0, "Lost event changes");
            check(!prefs.getBoolean("notifications_enabled", true) && prefs.getInt(AppFonts.SIZE_KEY, 0) == 115
                    && AppLanguage.ZH_HANT.equals(prefs.getString(AppLanguage.KEY, null))
                    && DisplayMode.AGENDA.storedValue.equals(prefs.getString(DisplayMode.PREF_KEY, null)),
                    "Missing reminder, font, language or display preferences");
        } finally {
            state.onCleared();
        }
    }

    private static void rejectWrongPassword(SharedPreferences prefs, byte[] file, char[] password) throws Exception {
        Map<String, ?> before = prefs.getAll();
        DataTransfer state = new DataTransfer();
        try {
            preview(state, file, password);
            check(state.page == DataTransfer.Page.UNLOCK && state.message == R.string.data_password_wrong,
                    "Expected retry after an invalid password or damaged authentication tag");
            check(state.preview == null && !state.confirm(prefs) && before.equals(prefs.getAll()),
                    "An unauthenticated backup enabled restore or changed the destination");
        } finally {
            state.onCleared();
        }
    }

    private static void reject(SharedPreferences prefs, byte[] file, char[] password) throws Exception {
        Map<String, ?> before = prefs.getAll();
        DataTransfer state = new DataTransfer();
        try {
            preview(state, file, password);
            throw new AssertionError("Invalid backup reached confirmation");
        } catch (GeneralSecurityException | IOException | JSONException expected) {
            check(!state.confirm(prefs) && before.equals(prefs.getAll()), "Failed restore overwrote data");
        } finally {
            state.onCleared();
        }
    }

    private static void verifyRollback(SharedPreferences prefs, PreferenceTransaction tx) {
        Map<String, ?> before = prefs.getAll();
        Map<String, Object> memory = new HashMap<>(before);
        boolean committed = tx.commit(new PreferenceTransaction.Store() {
            @Override public Map<String, ?> getAll() { return new HashMap<>(memory); }
            @Override public boolean write(Map<String, Object> puts, Set<String> removes) {
                memory.putAll(puts);
                for (String key : removes) memory.remove(key);
                return false; // Simulate a disk failure after the memory cache has changed.
            }
        });
        check(!committed && before.equals(memory) && before.equals(prefs.getAll()), "Restore rollback failed");
    }

    private static char[] password() { return "Audit 备份 2030".toCharArray(); }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
