package com.weekweeks.app;

import android.app.Activity;
import android.app.Instrumentation;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.View;
import android.widget.CheckBox;
import androidx.appcompat.app.AlertDialog;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONObject;

/** Isolated real-window, encrypted persistence and platform alarm-token checks. Uses fictional data only. */
public final class StabilityDeviceTest extends Instrumentation {
    private MainActivity activity;
    private SharedPreferences prefs;
    private int checks;
    private interface Step { void run() throws Exception; }
    private void ui(Step step) throws Throwable {
        Throwable[] error = {null};
        runOnMainSync(() -> { try { step.run(); } catch (Throwable t) { error[0] = t; } });
        if (error[0] != null) throw error[0];
        waitForIdleSync();
    }
    private void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
        checks++;
    }
    private Object field(Object target, String name) throws Exception {
        Field f = target.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(target);
    }
    private Object call(String name, Class<?>[] types, Object... args) throws Exception {
        Method method = MainActivity.class.getDeclaredMethod(name, types);
        method.setAccessible(true);
        return method.invoke(activity, args);
    }
    private AlertDialog dialog() throws Exception {
        List<?> owned = (List<?>) field(activity, "ownedDialogs");
        check(owned.size() == 1, "Expected a single owned dialog");
        return (AlertDialog) owned.get(0);
    }
    private PastelTimetableView timetable() throws Exception {
        return (PastelTimetableView) field(activity, "pastelTimetable");
    }
    private void restore(SharedPreferences store, Map<String, ?> original) {
        PreferenceTransaction tx = new PreferenceTransaction();
        for (String key : store.getAll().keySet()) if (!original.containsKey(key)) tx.remove(key);
        for (Map.Entry<String, ?> e : original.entrySet()) tx.put(e.getKey(), e.getValue());
        check(SafePreferences.commit(store, tx) && original.equals(store.getAll()), "Could not restore audit state");
    }

    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }
    @Override public void onStart() {
        Throwable failure = null;
        try {
            Context context = getTargetContext();
            check("com.weekweeks.app.audit".equals(context.getPackageName()) && !BuildConfig.ENABLE_TEST_COURSE,
                    "Refusing a non-isolated or fixture-enabled application");
            prefs = context.getSharedPreferences(StoredTimetableSnapshot.PREFS_NAME, Context.MODE_PRIVATE);
            SharedPreferences diagnostics = context.getSharedPreferences("week_weeks_reminder_diagnostics_v1", Context.MODE_PRIVATE);
            Map<String, ?> original = new HashMap<>(prefs.getAll()), beforeDiagnostics = new HashMap<>(diagnostics.getAll());
            try {
                ReminderScheduler.clear(context);
                PreferenceTransaction fixture = AcademicCalendarStore.putDates(new PreferenceTransaction(),
                        ScheduleDay.millis(20300304), ScheduleDay.millis(20300630));
                check(SafePreferences.commit(prefs, fixture.put("calendar_initialized", true).put("notifications_enabled", false)
                        .put(DisplayMode.PREF_KEY, DisplayMode.COMBINED.storedValue).remove(StoredTimetableSnapshot.PERIOD_TIMES_KEY)
                        .remove(StoredTimetableSnapshot.LEGACY_COURSES_KEY).remove(StoredTimetableSnapshot.COURSES_KEY)
                        .remove(StoredTimetableSnapshot.EVENTS_KEY)), "Fixture not committed");
                activity = (MainActivity) startActivitySync(new Intent(context, MainActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
                waitForIdleSync();
                ui(this::checkDefaults);
                largeReview();
                importOnce();
                dateAndPageChanges();
                ui(activity::finish);
                ui(() -> delayedReminder(context));
            } finally {
                if (activity != null && !activity.isFinishing()) ui(activity::finish);
                ReminderScheduler.clear(context);
                restore(prefs, original);
                ReminderScheduler.rescheduleStored(context);
                restore(prefs, original);
                restore(diagnostics, beforeDiagnostics);
            }
        } catch (Throwable t) { failure = t; }
        Bundle result = new Bundle();
        result.putString("stream", failure == null ? "STABILITY DEVICE PASS: " + checks + " checks; audit state restored; "
                + "200-row open + toggle callbacks (ms): " + Arrays.toString(reviewMillis) + "\n"
                : "STABILITY DEVICE FAILED\n" + android.util.Log.getStackTraceString(failure));
        finish(failure == null ? Activity.RESULT_OK : Activity.RESULT_CANCELED, result);
    }

    private void review(List<PdfCourseParser.ParsedCourse> courses, Map<PdfCourseParser.Issue, Integer> issues) throws Exception {
        call("parsedAndShowCourses", new Class<?>[]{List.class, String.class, android.net.Uri.class, Map.class},
                courses, "PDF", null, issues);
    }
    @SuppressWarnings("unchecked")
    private void checkDefaults() throws Exception {
        Course saved = new Course();
        saved.id = 700; saved.name = "QA Palette"; saved.color = CoursePalette.MUTED_COLORS[3];
        List<Course> staged = new java.util.ArrayList<>(Collections.singletonList(saved));
        ImportPlanner.Preparer<Course> add = (ImportPlanner.Preparer<Course>) call("importDefaults",
                new Class<?>[]{List.class, long.class}, staged, 700L);
        Course shared = new Course(); shared.name = "qa  palette"; shared.day = 2;
        add.prepare(shared, staged, 0); staged.add(shared);
        Course fresh = new Course(); fresh.name = "QA New"; fresh.day = 2;
        add.prepare(fresh, staged, 1); staged.add(fresh);
        check(shared.id != saved.id && fresh.id != shared.id && fresh.id != saved.id, "Reused course id");
        check(shared.color == saved.color && fresh.color != shared.color, "Wrong manual color or day palette");
        Course later = new Course(); later.name = "QA New"; later.day = 3;
        add.prepare(later, staged, 2);
        check(later.color == fresh.color, "Lost same-name color within a batch");
    }

    // The main queue can be idle while a changed adapter is still waiting for the next frame.
    private void awaitReviewLayout() throws Throwable {
        java.util.concurrent.CountDownLatch ready = new java.util.concurrent.CountDownLatch(1);
        ui(() -> {
            ImportReviewList list = ImportRecoveryDeviceChecks.preview(dialog());
            list.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
                @Override public boolean onPreDraw() {
                    list.getViewTreeObserver().removeOnPreDrawListener(this);
                    ready.countDown();
                    return true;
                }
            });
            list.invalidate();
        });
        check(ready.await(5, java.util.concurrent.TimeUnit.SECONDS), "Import list not drawn");
    }
    private final long[] reviewMillis = new long[6];
    private void largeReview() throws Throwable {
        List<PdfCourseParser.ParsedCourse> courses = new java.util.ArrayList<>();
        for (int i = 0; i < 200; i++) {
            PdfCourseParser.ParsedCourse c = new PdfCourseParser.ParsedCourse();
            c.name = "QA Lab " + i; c.period = 1; c.endPeriod = 2; c.weeks = "1-16周";
            courses.add(c);
        }
        ui(() -> {
            long start = android.os.SystemClock.elapsedRealtime();
            review(courses, Collections.emptyMap());
            reviewMillis[0] = android.os.SystemClock.elapsedRealtime() - start;
        });
        awaitReviewLayout();
        ui(() -> {
            ImportReviewList list = ImportRecoveryDeviceChecks.preview(dialog());
            check(list.getCount() == 201 && list.getChildCount() < 200, "Review was not virtualized");
            check(((ImportReview) field(list, "model")).conflicts == 19900, "Incomplete pair count");
            // Exercise recycling in both directions instead of jumping straight to an adapter position.
            for (int i = 0; i < 160 && list.getFirstVisiblePosition() < 121; i++) {
                list.scrollListBy(list.getHeight() * 2 / 3);
            }
            check(list.getFirstVisiblePosition() >= 121, "List stopped scrolling at " + list.getFirstVisiblePosition());
            int top = list.getFirstVisiblePosition();
            if (top > 121) list.scrollListBy(-list.getChildAt(0).getHeight());
            list.setSelectionFromTop(124, 0);
        });
        for (int i = 1; i < reviewMillis.length; i++) {
            int pass = i;
            awaitReviewLayout();
            ui(() -> {
                ImportReviewList list = ImportRecoveryDeviceChecks.preview(dialog());
                CheckBox box = list.findViewWithTag("import:check:123");
                check(box != null && box.isChecked() == (pass % 2 == 1), "Wrong recycled checkbox or scroll jump: "
                        + pass + ", visible=" + list.getFirstVisiblePosition() + ".." + list.getLastVisiblePosition()
                        + ", timing=" + Arrays.toString(reviewMillis));
                long start = android.os.SystemClock.elapsedRealtime();
                box.performClick();
                reviewMillis[pass] = android.os.SystemClock.elapsedRealtime() - start;
                ImportReview model = (ImportReview) field(list, "model");
                int count = 200 - pass % 2;
                check(model.conflicts == count * (count - 1) / 2 && model.plan.result.imported == count,
                        "Stale count after scrolling and changing selection");
            });
        }
        awaitReviewLayout();
        ui(() -> {
            ImportReviewList list = ImportRecoveryDeviceChecks.preview(dialog());
            View text = list.findViewWithTag("import:row:123");
            check(text != null && ((View) text.getParent()).performClick(), "Could not edit after scrolling");
        });
        ui(() -> dialog().cancel());
        awaitReviewLayout();
        ui(() -> {
            ImportReviewList list = ImportRecoveryDeviceChecks.preview(dialog());
            CheckBox box = list.findViewWithTag("import:check:123");
            check(box != null && !box.isChecked(), "Lost scroll anchor or exclusion after editor: "
                    + list.getFirstVisiblePosition() + ".." + list.getLastVisiblePosition()
                    + ", timing=" + Arrays.toString(reviewMillis));
            dialog().cancel();
        });
        check(!prefs.contains(StoredTimetableSnapshot.COURSES_KEY), "Cancel committed the stress fixture");
    }

    private void importOnce() throws Throwable {
        PdfCourseParser.ParsedCourse kept = new PdfCourseParser.ParsedCourse();
        kept.name = "QA C/C++"; kept.period = 1; kept.endPeriod = 2; kept.weeks = "1-4周/9-12周"; kept.room = "A/101";
        PdfCourseParser.ParsedCourse late = new PdfCourseParser.ParsedCourse();
        late.name = "QA skip"; late.period = late.endPeriod = 20;
        ui(() -> review(Arrays.asList(kept, late), Collections.singletonMap(PdfCourseParser.Issue.WEEKS, 2)));
        ui(() -> {
            String text = ImportRecoveryDeviceChecks.previewText(ImportRecoveryDeviceChecks.preview(dialog()));
            check(text.contains(activity.getString(R.string.import_review_weeks, 2)), "Missing partial parsing warning");
            dialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        });
        ui(() -> {
            check(((ImportFlowState) field(activity, "importFlow")).stage() == ImportFlowState.Stage.PERIODS,
                    "Missing period configuration step");
            dialog().cancel();
        });
        ui(() -> ImportRecoveryDeviceChecks.preview(dialog()).setSelectionFromTop(1, 0));
        ui(() -> {
            ImportReviewList list = ImportRecoveryDeviceChecks.preview(dialog());
            CheckBox box = list.findViewWithTag("import:check:1");
            check(box != null && box.isChecked() && box.performClick(), "Could not exclude high period row");
            check(!prefs.contains(StoredTimetableSnapshot.COURSES_KEY), "Review wrote courses too early");
            View button = dialog().getButton(AlertDialog.BUTTON_POSITIVE);
            button.performClick();
            check(((ImportFlowState) field(activity, "importFlow")).items().isEmpty(), "Payload retained after commit");
            button.performClick(); // Simulate an already queued double press.
        });
        StoredTimetableSnapshot.Courses saved = StoredTimetableSnapshot.load(prefs).courses;
        check(saved.readable && saved.items.size() == 1, "Wrong number of persisted courses");
        Course row = saved.items.get(0);
        check(kept.name.equals(row.name) && kept.room.equals(row.room) && kept.weeks.equals(row.weeks), "Wrong saved row");
        String cipher = prefs.getString(StoredTimetableSnapshot.COURSES_KEY, null);
        MainActivity first = activity;
        ActivityMonitor monitor = addMonitor(MainActivity.class.getName(), null, false);
        try {
            ui(first::recreate);
            activity = (MainActivity) waitForMonitorWithTimeout(monitor, 10000);
            check(activity != null && activity != first, "Result did not recreate");
            waitForIdleSync();
        } finally { removeMonitor(monitor); }
        ui(() -> {
            ImportFlowState flow = (ImportFlowState)field(activity, "importFlow");
            check(flow.stage() == ImportFlowState.Stage.RESULT && flow.omitted == 1 && flow.rejected() == 2,
                    "Result counts lost on recreation");
            dialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        });
        ui(() -> review(Collections.singletonList(kept), Collections.emptyMap()));
        ui(() -> {
            String text = ImportRecoveryDeviceChecks.previewText(ImportRecoveryDeviceChecks.preview(dialog()));
            check(text.contains(activity.getString(R.string.import_review_current)), "Duplicate-only preview missing");
            dialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        });
        check(cipher != null && cipher.equals(prefs.getString(StoredTimetableSnapshot.COURSES_KEY, null)),
                "Recreation or duplicate import wrote the timetable again");
    }

    private void dateAndPageChanges() throws Throwable {
        PersonalEvent series = new PersonalEvent();
        series.title = "QA workdays"; series.id = 19001; series.startMinutes = 600;
        series.repeat = EventSeries.WORKDAYS; series.until = 20300311; ScheduleDay.set(series, 20300309);
        ui(() -> call("browsePastelDate", new Class<?>[]{long.class}, ScheduleDay.millis(20300304)));
        ui(() -> {
            PastelTimetableView view = timetable();
            check((Boolean)field(view, "listDirty"), "Unseen list already rebuilt");
            view.beginTabDrag(); view.dragTab(-200f);
            check(!(Boolean)field(view, "listDirty"), "List not ready for swipe preview");
            view.cancelTabTransition();
            check(!view.isAgenda() && !view.isMine(), "Cancelled swipe changed page");
            saveSeries(series);
        });
        ui(() -> {
            check(ScheduleDay.at((Long) call("pastelDisplayedStart", new Class<?>[0])) == 20300311,
                    "Weekend start opened an empty week");
            check(timetable().isAgenda() && ((Map<?, ?>)field(activity, "shownEvents")).size() == 1,
                    "First actual event not displayed");
            PersonalEvent cancelled = series.copy(); cancelled.changes.put(20300311, null);
            saveSeries(cancelled);
            check(((Map<?, ?>)field(activity, "shownEvents")).isEmpty(), "Cancelled occurrence still visible");
            timetable().setMineSelected(true);
        });
        ui(() -> {
            View row = timetable().findViewWithTag(Long.valueOf(series.id));
            check(row != null && activity.getString(R.string.mine_cancelled_series_desc, series.title)
                    .contentEquals(row.getContentDescription()), "Empty series still presents a date/reminder");
            check(row.performClick(), "Cancelled series not editable");
            check(field(activity, "activeEventEditor") != null && field(activity, "activeEventDetail") == null,
                    "Empty series opened an occurrence detail");
        });
    }
    private void saveSeries(PersonalEvent series) throws Exception {
        Object error = call("savePersonalEvents", new Class<?>[]{List.class, PersonalEvent.class},
                Collections.singletonList(series), series);
        check(error == null, "Event fixture failed to save");
    }

    private JSONObject readPlan() throws Exception {
        return new JSONObject(new SecureStorage("week_weeks_reminder_schedule_key").decrypt(
                prefs.getString("class_reminder_schedule_encrypted_v1", null)));
    }
    private PendingIntent token(Context context, int code) {
        return PendingIntent.getBroadcast(context, code, new Intent(context, ClassReminderReceiver.class),
                PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_IMMUTABLE);
    }
    // Use an injected edit time and a simulated callback, not a real notification or a device clock change.
    private void delayedReminder(Context context) throws Exception {
        check(SafePreferences.commit(prefs, new PreferenceTransaction().put("notifications_enabled", true)), "Reminder setup");
        long now = System.currentTimeMillis();
        int day = ScheduleDay.shift(ScheduleDay.at(now), 2);
        PersonalEvent series = new PersonalEvent();
        ScheduleDay.set(series, day); series.id = 19002; series.title = "QA reminder";
        series.repeat = EventSeries.DAILY; series.startMinutes = 600; series.remindMinutes = 10;
        series.until = ScheduleDay.shift(day, 2);
        ReminderScheduler.updateAfterEdit(context, Collections.emptyList(), Collections.singletonList(series), now, null, true, true);
        JSONObject plan = readPlan(), first = plan.getJSONArray("entries").getJSONObject(0);
        ReminderScheduler.Entry entry = ReminderScheduler.Entry.fromJson(first, plan.getLong("generation"));
        long at = first.getLong("pendingTriggerAt");
        PendingIntent original = token(context, entry.requestCode);
        check(original != null && at == ScheduleDay.time(day, 590), "Missing original alarm");
        Intent callback = entry.toIntent(context).putExtra(ReminderScheduler.EXTRA_TRIGGER_AT, at);
        series.changes.put(ScheduleDay.shift(day, 1), null);
        ReminderScheduler.updateAfterEdit(context, Collections.emptyList(), Collections.singletonList(series), at + 60000, null, true, true);
        check(original.equals(token(context, entry.requestCode)), "Unrelated edit replaced pending system token");
        check(ReminderScheduler.scheduleNextFromBroadcast(context, callback), "Delayed alarm rejected");
        check(!ReminderScheduler.scheduleNextFromBroadcast(context, callback), "Duplicate accepted");
        JSONObject next = readPlan().getJSONArray("entries").getJSONObject(0);
        check(next.getLong("pendingTriggerAt") == ScheduleDay.time(series.until, 590)
                && next.getLong("lastDeliveredAt") == at, "Wrong continuation or watermark");
    }
}
