package com.weekweeks.app;

import android.app.Activity;
import android.app.Instrumentation;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.appcompat.app.AlertDialog;
import com.google.android.material.snackbar.Snackbar;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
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
    private TimetableView timetable() throws Exception {
        return (TimetableView) field(activity, "pastelTimetable");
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
                longPressDeletion();
                editorDeletion();
                undoReminder();
                largeAgenda();
                dateAndPageChanges();
                ui(activity::finish);
                ui(() -> delayedReminder(context));
                ui(() -> delayedCourseReminder(context));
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

    private void review(List<ParsedCourse> courses, Map<PdfCourseParser.Issue, Integer> issues) throws Exception {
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
        List<ParsedCourse> courses = new java.util.ArrayList<>();
        for (int i = 0; i < 200; i++) {
            ParsedCourse c = new ParsedCourse();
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
        ParsedCourse kept = new ParsedCourse();
        kept.name = "QA C/C++"; kept.period = 1; kept.endPeriod = 2; kept.weeks = "1-4周/9-12周"; kept.room = "A/101";
        ParsedCourse late = new ParsedCourse();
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
        recreateActivity();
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

    private void recreateActivity() throws Throwable {
        MainActivity first = activity;
        ActivityMonitor monitor = addMonitor(MainActivity.class.getName(), null, false);
        try {
            ui(first::recreate);
            activity = (MainActivity) waitForMonitorWithTimeout(monitor, 10000);
            check(activity != null && activity != first, "Activity did not recreate");
            waitForIdleSync();
        } finally { removeMonitor(monitor); }
    }

    private View eventCard(View view, String title) {
        if (!view.isShown()) return null;
        if (view.isLongClickable() && String.valueOf(view.getContentDescription()).contains(title)) return view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View match = eventCard(group.getChildAt(i), title);
                if (match != null) return match;
            }
        }
        return null;
    }

    private void holdEvent(String title) throws Throwable {
        getUiAutomation().waitForIdle(300, 5000);
        Rect bounds = new Rect();
        ui(() -> {
            View card = eventCard(timetable(), title);
            check(activity.hasWindowFocus() && card != null && card.getGlobalVisibleRect(bounds), "No visible event for touch");
            // getGlobalVisibleRect is in the decor's coordinate space. Keep touches inside
            // this isolated window even when the emulator store shows a system overlay.
        });
        long start = SystemClock.uptimeMillis();
        MotionEvent down = MotionEvent.obtain(start, start, MotionEvent.ACTION_DOWN, bounds.centerX(), bounds.centerY(), 0);
        down.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
        try {
            ui(() -> check(activity.getWindow().getDecorView().dispatchTouchEvent(down), "Long-press DOWN not handled"));
            SystemClock.sleep(android.view.ViewConfiguration.getLongPressTimeout() + 200L);
            MotionEvent up = MotionEvent.obtain(start, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP,
                    bounds.centerX(), bounds.centerY(), 0);
            up.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
            try { ui(() -> activity.getWindow().getDecorView().dispatchTouchEvent(up)); } finally { up.recycle(); }
        } finally { down.recycle(); }
        waitForIdleSync();
    }

    private void choose(ListView list, int index) {
        check(list.performItemClick(list.getChildAt(index - list.getFirstVisiblePosition()), index,
                list.getAdapter().getItemId(index)), "Choice not handled");
    }

    private View undoAction() throws Exception {
        Snackbar bar = (Snackbar) field(activity, "undoBar");
        check(bar != null, "No undo bar");
        View action = bar.getView().findViewById(com.google.android.material.R.id.snackbar_action);
        Rect bounds = new Rect(), nav = new Rect();
        check(action != null && action.isShown() && action.getGlobalVisibleRect(bounds)
                && timetable().navigationBar().getGlobalVisibleRect(nav) && bounds.bottom <= nav.top,
                "Undo is hidden or covering navigation: " + bounds + " / " + nav);
        return action;
    }

    private void undoDeletion() throws Throwable {
        getUiAutomation().waitForIdle(350, 5000);
        ui(() -> {
            View action = undoAction();
            check(action.performClick(), "Undo not actionable");
            String restored = prefs.getString(StoredTimetableSnapshot.EVENTS_KEY, null);
            action.performClick();
            check(restored.equals(prefs.getString(StoredTimetableSnapshot.EVENTS_KEY, null)), "Duplicate undo wrote twice");
            check(((MainActivity.UndoState) field(activity, "undoState")).pending == null, "Undo left an active record");
        });
    }

    private void longPressDeletion() throws Throwable {
        PersonalEvent single = new PersonalEvent();
        single.title = "QA one-off"; single.id = 19101; single.startMinutes = 540; ScheduleDay.set(single, 20300304);
        single.remindMinutes = 10;
        PersonalEvent peer = single.copy(); peer.note = "QA peer"; peer.remindMinutes = 30; peer.id++;
        PersonalEvent series = single.copy(); series.title = "QA series"; series.id += 2;
        ScheduleDay.set(series, 20300305); series.repeat = EventSeries.DAILY; series.until = 20300307;
        PersonalEvent moved = EventSeries.occurrence(series, 20300305);
        ScheduleDay.set(moved, 20300306); moved.title = "QA moved"; moved.startMinutes = 720;
        moved.remindMinutes = 45; moved.note = "QA exception";
        series.changes.put(20300305, moved);
        // Two simultaneous events can fit side by side on a wide emulator. Force a collapsed group.
        List<PersonalEvent> fixtures = new ArrayList<>(Arrays.asList(single, peer, series));
        for (int i = 0; i < 3; i++) {
            PersonalEvent extra = single.copy(); extra.title = i < 2 ? "QA clone" : "QA overlap 2"; extra.id = 19104 + i;
            fixtures.add(extra);
        }
        String courses = prefs.getString(StoredTimetableSnapshot.COURSES_KEY, null);
        ui(() -> {
            check(call("savePersonalEvents", new Class<?>[]{List.class}, fixtures) == null,
                    "Could not persist deletion fixtures");
            call("browsePastelDate", new Class<?>[]{long.class}, ScheduleDay.millis(20300304));
            timetable().restoreUiState(false, 0);
        });
        String original = prefs.getString(StoredTimetableSnapshot.EVENTS_KEY, null);
        holdEvent(single.title);
        ui(() -> {
            check(field(activity, "activeEventDetail") == null && dialog().getButton(AlertDialog.BUTTON_POSITIVE) != null,
                    "Long press opened details or bypassed confirmation");
            dialog().getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
        });
        check(original.equals(prefs.getString(StoredTimetableSnapshot.EVENTS_KEY, null)), "Cancel wrote to event storage");
        ui(() -> {
            ArrayList<View> more = new ArrayList<>();
            timetable().findViewsWithText(more, activity.getString(R.string.week_events_more,
                    5 - WeekEventLayout.PREVIEW_COUNT), View.FIND_VIEWS_WITH_TEXT);
            check(more.size() == 1 && more.get(0).performClick() && timetable().expandedEventDays() == 1,
                    "Could not expand Monday");
        });
        recreateActivity();
        ui(() -> {
            check(timetable().expandedEventDays() == 1 && eventCard(timetable(), "QA overlap 2") != null,
                    "Lost expanded rows on recreation");
            call("browsePastelDate", new Class<?>[]{long.class}, ScheduleDay.millis(20300311));
            check(timetable().expandedEventDays() == 0, "Expanded rows leaked into next week");
            call("browsePastelDate", new Class<?>[]{long.class}, ScheduleDay.millis(20300304));
        });
        ui(() -> timetable().showAgenda());
        ui(() -> {
            check(eventCard(timetable(), moved.title).performLongClick(), "List long press not handled");
            ListView scopes = dialog().getListView();
            String first = scopes.getAdapter().getItem(0).toString();
            check(scopes.getCheckedItemPosition() == 0 && first.contains(moved.title) && first.contains("2030-03-06"),
                    "Wrong default scope or displayed date");
            check(first.contains("2030-03-05") && first.contains(moved.note)
                    && first.contains(PersonalEvent.remindLabel(45)), "Missing original date, reminder or exception note");
        });
        recreateActivity();
        ui(() -> {
            check(timetable().isAgenda() && dialog().getListView().getCheckedItemPosition() == 0, "Lost occurrence scope");
            View confirm = dialog().getButton(AlertDialog.BUTTON_POSITIVE);
            confirm.performClick(); confirm.performClick();
        });
        List<PersonalEvent> saved = StoredTimetableSnapshot.readEvents(prefs).items;
        check(saved.size() == fixtures.size() && EventSeries.occurrence(saved.get(2), 20300305) == null
                && EventSeries.occurrence(saved.get(2), 20300306) != null, "Deleted the display date instead of the source");
        long deadline = ((MainActivity.UndoState) field(activity, "undoState")).pending.deadline;
        recreateActivity();
        ui(() -> check(timetable().isAgenda() && ((MainActivity.UndoState) field(activity, "undoState")).pending.deadline == deadline,
                "Restarted undo timer or switched page"));
        undoDeletion();
        saved = StoredTimetableSnapshot.readEvents(prefs).items;
        PersonalEvent restored = EventSeries.occurrence(saved.get(2), 20300305);
        check(restored != null && ScheduleDay.of(restored) == 20300306 && restored.remindMinutes == 45
                && moved.note.equals(restored.note) && EventSeries.occurrence(saved.get(2), 20300306) != null,
                "Undo did not restore the correct exception");
        ui(() -> {
            call("saveDisplayMode", new Class<?>[]{DisplayMode.class}, DisplayMode.AGENDA);
            call("render", new Class<?>[0]);
            timetable().restoreUiState(false, 0);
        });
        getUiAutomation().waitForIdle(250, 5000);
        ui(() -> {
            View group = timetable().findViewWithTag("agenda:group:0:540");
            check(group != null && group.isShown(), "Missing collapsed timeline group at width " + timetable().getWidth());
            check(group.performLongClick(), "Group long press not handled");
        });
        ui(() -> {
            ListView picks = dialog().getListView();
            check(picks.getCount() == 5 && picks.getAdapter().getItem(1).toString().startsWith(peer.title), "Wrong overlap choices");
            String a = picks.getAdapter().getItem(0).toString(), b = picks.getAdapter().getItem(1).toString();
            check(a.contains(PersonalEvent.remindLabel(10)) && !a.contains(peer.note)
                    && b.contains(PersonalEvent.remindLabel(30)) && b.contains(peer.note), "Indistinguishable events");
            check(!picks.getAdapter().getItem(2).equals(picks.getAdapter().getItem(3)), "Exact duplicates need ordinals");
            choose(picks, 1);
        });
        ui(() -> {
            TextView message = dialog().findViewById(android.R.id.message);
            check(message.getText().toString().contains(peer.note), "Confirmation lost event identity");
            dialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        });
        saved = StoredTimetableSnapshot.readEvents(prefs).items;
        check(saved.size() == fixtures.size() - 1 && saved.get(0).id == single.id && saved.get(1).id == series.id,
                "Wrong overlap deletion");
        ui(() -> {
            check(eventCard(timetable(), series.title).performLongClick(), "Timeline event not long-clickable");
            dialog().cancel();
        });
        ui(() -> timetable().setMineSelected(true));
        ui(() -> {
            View row = timetable().findViewWithTag(Long.valueOf(series.id));
            check(row.performLongClick(), "Mine long press not handled");
            choose(dialog().getListView(), 1);
        });
        recreateActivity();
        ui(() -> {
            check(timetable().isMine() && dialog().getListView().getCheckedItemPosition() == 1, "Lost series scope");
            dialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        });
        saved = StoredTimetableSnapshot.readEvents(prefs).items;
        check(saved.size() == fixtures.size() - 2 && saved.get(0).id == single.id && saved.get(1).id == 19104,
                "Whole series was not deleted");
        check(courses.equals(prefs.getString(StoredTimetableSnapshot.COURSES_KEY, null)), "Deletion rewrote course storage");
        ui(() -> {
            check(timetable().isMine() && timetable().findViewWithTag(Long.valueOf(series.id)) == null, "Mine not refreshed");
        });
        undoDeletion();
        saved = StoredTimetableSnapshot.readEvents(prefs).items;
        check(saved.size() == fixtures.size() - 1 && saved.get(1).id == series.id
                && moved.note.equals(saved.get(1).changes.get(20300305).note), "Undo lost the series or restored a previous deletion");
        ui(() -> {
            check(timetable().isMine() && timetable().findViewWithTag(Long.valueOf(series.id)) != null, "Restored row missing");
            timetable().setMineSelected(false);
            call("saveDisplayMode", new Class<?>[]{DisplayMode.class}, DisplayMode.COMBINED);
            call("render", new Class<?>[0]);
        });
    }

    private View editorWindow(String name) throws Exception {
        android.app.Dialog sheet = (android.app.Dialog) field(field(activity, "activeEventEditor"), name);
        check(sheet != null && sheet.isShowing(), "Missing editor sheet: " + name);
        return sheet.getWindow().getDecorView();
    }

    private View exactText(View root, String label) {
        ArrayList<View> matches = new ArrayList<>();
        root.findViewsWithText(matches, label, View.FIND_VIEWS_WITH_TEXT);
        for (View v : matches) if (v instanceof TextView && label.contentEquals(((TextView) v).getText())) return v;
        throw new AssertionError("Missing sheet text: " + label);
    }

    private void editorDeletion() throws Throwable {
        PersonalEvent series = StoredTimetableSnapshot.readEvents(prefs).items.get(1);
        check(series.repeat == EventSeries.DAILY, "Missing editor fixture");
        ui(() -> call("showPersonalEventEditor", new Class<?>[]{PersonalEvent.class}, series));
        ui(() -> ((android.widget.Spinner) editorWindow("activeEventDialog").findViewWithTag("event:repeat"))
                .setSelection(EventSeries.ONCE));
        getUiAutomation().waitForIdle(250, 5000);
        ui(() -> {
            PersonalEvent draft = (PersonalEvent) field(field(activity, "activeEventEditor"), "activeEventDraft");
            check(draft.repeat == EventSeries.ONCE, "Failed to stage a different repeat type");
            check(exactText(editorWindow("activeEventDialog"), activity.getString(R.string.sheet_delete_event)).performClick(),
                    "Editor deletion not available");
        });
        recreateActivity();
        getUiAutomation().waitForIdle(250, 5000);
        ui(() -> {
            View confirmation = editorWindow("confirmation");
            exactText(confirmation, activity.getString(R.string.sheet_delete_series_message, series.title));
            check(exactText(confirmation, activity.getString(R.string.action_delete)).performClick(), "Editor delete not handled");
        });
        check(StoredTimetableSnapshot.readEvents(prefs).items.get(1).id != series.id, "Editor did not delete the saved series");
        undoDeletion();
        PersonalEvent restored = StoredTimetableSnapshot.readEvents(prefs).items.get(1);
        check(restored.id == series.id && restored.repeat == EventSeries.DAILY && restored.changes.get(20300305) != null,
                "Editor undo restored the unsaved draft instead of the original series");
    }

    private void undoReminder() throws Throwable {
        PersonalEvent event = new PersonalEvent();
        ScheduleDay.set(event, ScheduleDay.shift(ScheduleDay.at(System.currentTimeMillis()), 2));
        event.id = 19200; event.startMinutes = 600; event.remindMinutes = 10; event.title = "QA undo reminder";
        int code = ReminderPlanBuilder.eventRequestCode(event);
        ui(() -> {
            check(SafePreferences.commit(prefs, new PreferenceTransaction().put("notifications_enabled", true)), "Reminder setup");
            check(call("savePersonalEvents", new Class<?>[]{List.class}, Collections.singletonList(event)) == null
                    && token(activity, code) != null, "No initial event alarm");
            call("confirmEventDeletion", new Class<?>[]{long.class, int.class, boolean.class}, event.id, 0, false);
        });
        ui(() -> dialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick());
        check(token(activity, code) == null && StoredTimetableSnapshot.readEvents(prefs).items.isEmpty(), "Deleted alarm survived");
        undoDeletion();
        check(token(activity, code) != null && StoredTimetableSnapshot.readEvents(prefs).items.get(0).id == event.id,
                "Undo did not re-register the future alarm");
        ui(() -> call("confirmEventDeletion", new Class<?>[]{long.class, int.class, boolean.class}, event.id, 0, false));
        ui(() -> dialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick());
        getUiAutomation().waitForIdle(350, 5000);
        ui(() -> {
            View expired = undoAction();
            PersonalEvent replacement = event.copy(); replacement.id++; replacement.title = "QA newer write";
            check(call("savePersonalEvents", new Class<?>[]{List.class}, Collections.singletonList(replacement)) == null,
                    "Could not save newer event");
            expired.performClick();
            List<PersonalEvent> saved = StoredTimetableSnapshot.readEvents(prefs).items;
            check(saved.size() == 1 && saved.get(0).id == replacement.id && token(activity, code) == null,
                    "Old undo overrode the newer encrypted write");
            call("applyNotificationToggle", new Class<?>[]{boolean.class}, false);
        });
    }

    private void largeAgenda() throws Throwable {
        List<PersonalEvent> rows = new ArrayList<>();
        for (int i = 0; i < 150; i++) {
            PersonalEvent event = new PersonalEvent();
            ScheduleDay.set(event, 20300304); event.repeat = EventSeries.DAILY; event.until = 20300310;
            event.id = 20000 + i; event.title = "QA long " + (1000 + i); event.startMinutes = 600 + i;
            event.location = "QA room " + i;
            rows.add(event);
        }
        PersonalEvent first = rows.get(0), last = rows.get(rows.size() - 1);
        ui(() -> {
            check(call("savePersonalEvents", new Class<?>[]{List.class}, rows) == null, "Long agenda fixture rejected");
            call("browsePastelDate", new Class<?>[]{long.class}, ScheduleDay.millis(20300304));
            timetable().restoreUiState(true, 0);
        });
        getUiAutomation().waitForIdle(300, 5000);
        ui(() -> {
            ViewGroup window = (ViewGroup) field(timetable(), "agendaWindow");
            check(((Map<?, ?>) field(activity, "shownEvents")).size() == 1050 && window != null
                    && window.getChildCount() < rows.size(), "Offscreen agenda rendered in full");
            check(eventCard(window, first.title) != null && eventCard(window, last.title) == null, "Wrong initial window");
            ScrollView page = (ScrollView) field(timetable(), "agendaScroll");
            page.scrollTo(0, page.getChildAt(0).getHeight());
        });
        getUiAutomation().waitForIdle(250, 5000);
        Bundle[] before = {null};
        ui(() -> {
            ViewGroup window = (ViewGroup) field(timetable(), "agendaWindow");
            View tail = eventCard(window, last.title);
            check(eventCard(window, first.title) == null && tail != null && tail.getGlobalVisibleRect(new Rect()),
                    "Missing last agenda card after a full-page jump");
            before[0] = timetable().captureListAnchor();
            check(before[0] != null && timetable().listScrollPosition() > 0, "No agenda scroll anchor");
        });
        recreateActivity();
        getUiAutomation().waitForIdle(300, 5000);
        ui(() -> {
            Bundle after = timetable().captureListAnchor();
            check(timetable().isAgenda() && after != null && before[0].getString("key").equals(after.getString("key"))
                    && before[0].getInt("offset") == after.getInt("offset"), "Lost long-list anchor");
            View tail = eventCard((View) field(timetable(), "agendaWindow"), last.title);
            check(tail != null && tail.getGlobalVisibleRect(new Rect()) && tail.performLongClick(), "Last card not actionable");
            check(dialog().getListView().getAdapter().getItem(0).toString().contains("2030-03-10"), "Stale deletion handle");
            dialog().cancel();
        });
        ui(() -> {
            View tail = eventCard((View) field(timetable(), "agendaWindow"), last.title);
            check(tail.performClick() && (Long) field(activity, "activeEventDetailId") == last.id
                    && (Integer) field(activity, "detailEventDate") == 20300310, "Stale detail handle");
            ((android.app.Dialog) field(field(activity, "activeEventDetail"), "activeDetailDialog")).dismiss();
            ((ScrollView) field(timetable(), "agendaScroll")).scrollTo(0, 0);
        });
        getUiAutomation().waitForIdle(250, 5000);
        ui(() -> {
            ViewGroup window = (ViewGroup) field(timetable(), "agendaWindow");
            check(eventCard(window, first.title) != null && eventCard(window, last.title) == null, "Failed to scroll back");
            timetable().restoreUiState(false, 0);
        });
    }

    private void dateAndPageChanges() throws Throwable {
        PersonalEvent series = new PersonalEvent();
        series.title = "QA workdays"; series.id = 19001; series.startMinutes = 600;
        series.repeat = EventSeries.WORKDAYS; series.until = 20300311; ScheduleDay.set(series, 20300309);
        ui(() -> call("browsePastelDate", new Class<?>[]{long.class}, ScheduleDay.millis(20300304)));
        ui(() -> {
            TimetableView view = timetable();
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

    // Real Android token, encrypted receipt and course date calculator. Do not change the device clock.
    private void delayedCourseReminder(Context context) throws Exception {
        int today = ScheduleDay.at(System.currentTimeMillis());
        int first = ScheduleDay.shift(today, 14 - ScheduleDay.weekday(today));
        int second = ScheduleDay.shift(first, 7), third = ScheduleDay.shift(first, 14);
        ReminderPlanBuilder.CourseDetails term = ReminderSourceRebuilder.courseDetails(ScheduleDay.millis(first),
                ScheduleDay.millis(third), Collections.singletonList("08:00-08:45"));
        long due = ScheduleDay.time(first, 450);
        for (int removed : new int[]{second, first}) {
            ReminderScheduler.clear(context);
            Course course = new Course();
            course.id = 19301; course.name = "QA pending course"; course.day = 0; course.period = 1;
            ReminderScheduler.updateAfterEdit(context, Collections.singletonList(course), Collections.emptyList(),
                    due - 1, term, true, true);
            JSONObject plan = readPlan(), row = plan.getJSONArray("entries").getJSONObject(0);
            ReminderScheduler.Entry entry = ReminderScheduler.Entry.fromJson(row, plan.getLong("generation"));
            PendingIntent original = token(context, entry.requestCode);
            check(original != null && row.getLong("pendingTriggerAt") == due, "Missing 07:30 course alarm");
            Intent callback = entry.toIntent(context).putExtra(ReminderScheduler.EXTRA_TRIGGER_AT, due);
            course.changes.put(removed, new LessonSchedule.Change(removed, 0, 0, 0, ""));
            ReminderScheduler.updateAfterEdit(context, Collections.singletonList(course), Collections.emptyList(),
                    due + 300_000L, term, true, true);
            if (removed == second) {
                check(original.equals(token(context, entry.requestCode)), "Editing next week replaced the queued alarm");
                check(ReminderScheduler.scheduleNextFromBroadcast(context, callback), "Due course alarm rejected");
                check(!ReminderScheduler.scheduleNextFromBroadcast(context, callback), "Duplicate course alarm accepted");
                JSONObject next = readPlan().getJSONArray("entries").getJSONObject(0);
                check(next.getLong("pendingTriggerAt") == ScheduleDay.time(third, 450)
                        && next.getLong("lastDeliveredAt") == due, "Course reminder ignored the new exception");
            } else {
                check(!ReminderScheduler.scheduleNextFromBroadcast(context, callback), "Cancelled course still delivered");
                check(readPlan().getJSONArray("entries").getJSONObject(0).getLong("pendingTriggerAt")
                        == ScheduleDay.time(second, 450), "Cancellation lost next week's course");
            }
        }
    }
}
