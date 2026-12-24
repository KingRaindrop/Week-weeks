package com.weekweeks.app;

import android.app.Activity;
import android.app.Dialog;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/** Real touch-dispatch regressions, restricted to an audit APK without generated test courses. */
public final class SwipeNavigationDeviceTest extends Instrumentation {
    private static final String APP_PREFS = "week_weeks";
    private static final String DIAGNOSTIC_PREFS = "week_weeks_reminder_diagnostics_v1";
    private static final String[] TAB_TAGS = {"nav:week", "nav:list", "nav:mine"};
    private final List<Activity> activities = new ArrayList<>();
    private MainActivity current;
    private SharedPreferences prefs;
    private int checks;
    private long browseDate;

    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }

    @Override public void onStart() {
        Throwable failure = null;
        Map<String, ?> appBefore = null, diagnosticsBefore = null;
        SharedPreferences diagnostics = null;
        Context context = getTargetContext();
        try {
            check("com.weekweeks.app.audit".equals(context.getPackageName()), "Refusing production target");
            check(!BuildConfig.ENABLE_TEST_COURSE, "Use the audit build with test courses disabled");
            prefs = context.getSharedPreferences(APP_PREFS, Context.MODE_PRIVATE);
            diagnostics = context.getSharedPreferences(DIAGNOSTIC_PREFS, Context.MODE_PRIVATE);
            appBefore = new HashMap<>(prefs.getAll());
            diagnosticsBefore = new HashMap<>(diagnostics.getAll());
            installFixture();
            current = (MainActivity) startActivitySync(new Intent(context, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
            activities.add(current);
            settle();
            ui(() -> { setField(current, "pastelBrowseDate", browseDate); invoke(current, "render"); });
            settle();
            weekTitleNavigation();
            cycleBothWays();
            dragFollowsFinger();
            shortDragAndFastFling();
            consecutiveSwipesBeforeSettling();
            bottomTabInterruptsSettling();
            cancelledAndMultiPointerGestures();
            verticalScrollAndBottomTabs();
            eventOriginSurvivesNavigation();
            mineRefreshKeepsRows();
            mineRefreshPreservesVisibleAnchor();
            independentPositionsAndRecreation();
            settingsAndModalBlockNavigation();
            interruptionAndModeChange();
            rotationCancelsDrag();
        } catch (Throwable error) { failure = error; }
        finally {
            try {
                ui(() -> { for (Activity activity : activities) if (!activity.isDestroyed()) activity.finish(); });
                waitForIdleSync();
                if (appBefore != null) {
                    Map<String, ?> restoreApp = appBefore, restoreDiagnostics = diagnosticsBefore;
                    SharedPreferences diagnosticStore = diagnostics;
                    ui(() -> {
                        ReminderScheduler.clear(context);
                        restore(prefs, restoreApp);
                        ReminderScheduler.rescheduleStored(context);
                        restore(prefs, restoreApp);
                        restore(diagnosticStore, restoreDiagnostics);
                        check(restoreApp.equals(prefs.getAll()) && restoreDiagnostics.equals(diagnosticStore.getAll()),
                                "Audit preferences were not restored exactly");
                    });
                }
            } catch (Throwable cleanup) {
                if (failure == null) failure = cleanup; else failure.addSuppressed(cleanup);
            }
        }
        Bundle result = new Bundle();
        result.putString("stream", failure == null
                ? "SWIPE NAVIGATION DEVICE PASS: " + checks + " checks; audit preferences restored\n"
                : "SWIPE NAVIGATION DEVICE FAILED\n" + android.util.Log.getStackTraceString(failure));
        finish(failure == null ? Activity.RESULT_OK : Activity.RESULT_CANCELED, result);
    }

    private void installFixture() throws Throwable {
        long termStart = TimetableRules.weekAnchorMillis(System.currentTimeMillis());
        browseDate = AgendaDates.shift(termStart, 7);
        JSONArray events = new JSONArray();
        Calendar date = Calendar.getInstance();
        date.setTimeInMillis(browseDate);
        for (int i = 0; i < 42; i++) {
            events.put(new JSONObject().put("id", 88400L + i).put("year", date.get(Calendar.YEAR))
                    .put("month", date.get(Calendar.MONTH) + 1).put("day", date.get(Calendar.DAY_OF_MONTH))
                    .put("start", 480 + i * 10).put("end", 485 + i * 10).put("remind", -1)
                    .put("title", "Swipe audit event " + i).put("location", "Audit room " + i)
                    .put("note", "Synthetic navigation fixture").put("showInTimetable", true));
        }
        JSONObject course = new JSONObject().put("id", 88301L).put("day", 0).put("period", 1)
                .put("endPeriod", 2).put("name", "Swipe audit course").put("weeks", "1-20")
                .put("room", "Audit room").put("teacher", "").put("color", Course.DEFAULT_COLOR);
        SecureStorage storage = new SecureStorage("week_weeks_courses_key");
        String courseCipher = storage.encrypt(new JSONArray().put(course).toString());
        String eventCipher = storage.encrypt(events.toString());
        ui(() -> {
            ReminderScheduler.clear(getTargetContext());
            restore(prefs, new HashMap<>());
            PreferenceTransaction fixture = AcademicCalendarStore.putDates(new PreferenceTransaction(),
                    termStart, AgendaDates.shift(termStart, 20 * 7 - 1))
                    .put("calendar_total_weeks", 20).put(AppLanguage.KEY, "en")
                    .put("notifications_enabled", false)
                    .put(StoredTimetableSnapshot.COURSES_KEY, courseCipher)
                    .put(StoredTimetableSnapshot.EVENTS_KEY, eventCipher);
            check(SafePreferences.commit(prefs, fixture), "Could not save isolated swipe fixture");
        });
    }

    private void weekTitleNavigation() throws Throwable {
        // The fixture starts on week 2. Week 1 is the real current week.
        for (int tab : new int[]{0, 1}) {
            tapTab(tab);
            ui(() -> page(tab).scrollTo(0, 0));
            settle();
            ui(() -> assertWeek(tab, 2));
            ui(() -> dragDistance(beginWeekTitle(tab, -1), -dp(16), 450, MotionEvent.ACTION_UP));
            settle();
            ui(() -> assertWeek(tab, 2));
            ui(() -> {
                Gesture drag = beginWeekTitle(tab, 1);
                dispatch(drag, MotionEvent.ACTION_MOVE, 180, drag.x + dp(94), drag.y);
                TextView title = weekTitle(tab);
                check(title.getTranslationX() > dp(70), "The title did not follow the drag");
                TextView preview = (TextView)((ViewGroup)title.getParent()).getChildAt(1);
                check(preview.isShown() && preview.getText().toString().contains(
                        current.getString(R.string.main_week_n, 1)), "The preview must show the adjacent week");
                assertWeek(tab, 2);
                dispatch(drag, MotionEvent.ACTION_CANCEL, 240, drag.x + dp(94), drag.y);
                check(title.getTranslationX() == 0f && !preview.isShown(), "Cancelled title preview still visible");
            });
            settle();
            ui(() -> assertWeek(tab, 2));

            ui(() -> finishSwipe(beginWeekTitle(tab, 1), 1, 280));
            settle();
            ui(() -> assertWeek(tab, 1));
            ui(() -> finishSwipe(beginWeekTitle(tab, -1), -1, 280));
            settle();
            ui(() -> assertWeek(tab, 2));

            ui(() -> {
                // Rapid gestures start from a fixed hit area, even when the text is still sliding.
                Gesture left = beginWeekTitle(tab, -1);
                finishSwipe(left, -1, 105);
                Gesture again = new Gesture(SystemClock.uptimeMillis(), left.x, left.y, left.width);
                dispatch(again, MotionEvent.ACTION_DOWN, 0, again.x, again.y);
                finishSwipe(again, -1, 105);
            });
            settle();
            ui(() -> assertWeek(tab, 4));
            ui(() -> {
                Gesture reverse = beginWeekTitle(tab, 1);
                dispatch(reverse, MotionEvent.ACTION_MOVE, 160, reverse.x + dp(80), reverse.y);
                dispatch(reverse, MotionEvent.ACTION_MOVE, 260, reverse.x + dp(6), reverse.y);
                dispatch(reverse, MotionEvent.ACTION_UP, 300, reverse.x + dp(4), reverse.y);
            });
            settle();
            ui(() -> assertWeek(tab, 4));
            for (int i = 0; i < 2; i++) {
                ui(() -> finishSwipe(beginWeekTitle(tab, 1), 1, 200));
                settle();
            }
            ui(() -> assertWeek(tab, 2));

            ui(() -> {
                Gesture tap = beginWeekTitle(tab, 0);
                dispatch(tap, MotionEvent.ACTION_UP, 40, tap.x, tap.y);
            });
            settle();
            ui(() -> {
                Dialog picker = (Dialog) field(current, "weekPickerDialog");
                check(picker != null && picker.isShowing(), "Tapping the week title lost the week picker");
                picker.cancel();
            });
            settle();
            ui(() -> assertWeek(tab, 2));
        }
        status("PASS week and list titles navigate one week per swipe, preserve taps, and ignore short or cancelled drags");
    }

    private TextView weekTitle(int tab) throws Exception {
        TextView title = page(tab).findViewWithTag("week:navigation:title");
        check(title != null && title.isShown() && title.getWidth() > 0, "Missing week title on tab " + tab);
        return title;
    }

    private Gesture beginWeekTitle(int tab, int direction) throws Exception {
        TextView title = weekTitle(tab);
        int[] location = new int[2];
        title.getLocationInWindow(location);
        float x = location[0] + title.getWidth() * (.5f - .28f * direction);
        float y = location[1] + title.getHeight() / 2f;
        Gesture gesture = new Gesture(SystemClock.uptimeMillis(), x, y, title.getWidth());
        dispatch(gesture, MotionEvent.ACTION_DOWN, 0, x, y);
        return gesture;
    }

    private void assertWeek(int tab, int week) throws Throwable {
        assertSettled(tab);
        check(field(current, "weekPickerDialog") == null, "A title drag opened the picker");
        long expectedStart = AgendaDates.shift(browseDate, (week - 2) * 7);
        check((Long) invoke(current, "pastelDisplayedStart") == expectedStart, "Expected week " + week + " on tab " + tab);
        String label = weekTitle(tab).getText().toString();
        check(label.contains(current.getString(R.string.main_week_n, week))
                        && label.contains(current.getString(R.string.main_this_week_prefix)) == (week == 1),
                "Incorrect week title after gesture: " + label);
    }

    private void cycleBothWays() throws Throwable {
        tapTab(0);
        for (int expected : new int[]{1, 2, 0}) {
            swipe(-1, 340);
            ui(() -> assertSettled(expected));
        }
        for (int expected : new int[]{2, 1, 0}) {
            swipe(1, 340);
            ui(() -> assertSettled(expected));
        }
        status("PASS all six directed edges: week/list/mine loop in both directions");
    }

    private void dragFollowsFinger() throws Throwable {
        for (int tab = 0; tab < 3; tab++) {
            tapTab(tab);
            final int sourceTab = tab;
            ui(() -> {
                Gesture gesture = begin(-1);
                View source = page(sourceTab);
                dispatch(gesture, MotionEvent.ACTION_MOVE, 80, gesture.x - dp(45), gesture.y);
                float first = translation(source);
                check(first < -dp(8), "Page did not follow the first MOVE: " + sourceTab);
                dispatch(gesture, MotionEvent.ACTION_MOVE, 160, gesture.x - dp(95), gesture.y);
                check(translation(source) < first - dp(15), "Second MOVE did not advance the page: " + sourceTab);
                assertTab(sourceTab);
                dispatch(gesture, MotionEvent.ACTION_CANCEL, 180, gesture.x - dp(95), gesture.y);
            });
            settle();
            ui(() -> assertSettled(sourceTab));
        }
        status("PASS week, list and mine track intermediate finger movement and cancel without committing");
    }

    private void shortDragAndFastFling() throws Throwable {
        tapTab(0);
        ui(() -> dragDistance(-dp(32), 600, MotionEvent.ACTION_UP));
        settle();
        ui(() -> assertSettled(0));
        ui(() -> dragDistance(-dp(48), 35, MotionEvent.ACTION_UP));
        settle();
        ui(() -> assertSettled(1));
        ui(() -> dragDistance(dp(48), 35, MotionEvent.ACTION_UP));
        settle();
        ui(() -> assertSettled(0));
        status("PASS short slow drag rebounds; short fast flings commit in both directions");
    }

    private void cancelledAndMultiPointerGestures() throws Throwable {
        tapTab(0);
        ui(() -> {
            Gesture gesture = begin(-1);
            dispatch(gesture, MotionEvent.ACTION_MOVE, 80, gesture.x - gesture.width * .42f, gesture.y);
            dispatch(gesture, MotionEvent.ACTION_CANCEL, 100, gesture.x - gesture.width * .42f, gesture.y);
        });
        settle();
        ui(() -> assertSettled(0));
        ui(() -> {
            Gesture gesture = begin(-1);
            float x = gesture.x - dp(65);
            dispatch(gesture, MotionEvent.ACTION_MOVE, 80, x, gesture.y);
            multi(gesture, MotionEvent.ACTION_POINTER_DOWN | (1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT), 100, x);
            multi(gesture, MotionEvent.ACTION_MOVE, 120, x - dp(40));
            multi(gesture, MotionEvent.ACTION_POINTER_UP | (1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT), 140, x - dp(40));
            dispatch(gesture, MotionEvent.ACTION_MOVE, 180, gesture.x - gesture.width * .55f, gesture.y);
            dispatch(gesture, MotionEvent.ACTION_UP, 220, gesture.x - gesture.width * .55f, gesture.y);
        });
        settle();
        ui(() -> assertSettled(0));
        swipe(-1, 300);
        ui(() -> assertSettled(1));
        status("PASS CANCEL and multi-pointer abort without a later UP changing tabs; next gesture works");
    }

    private void consecutiveSwipesBeforeSettling() throws Throwable {
        tapTab(0);
        ui(() -> {
            Gesture first = begin(-1);
            finishSwipe(first, -1, 180);
            // Keep both releases in one UI task: no animator frame can finish between them.
            // Reuse stable window coordinates because the outgoing page is still translated.
            Gesture second = new Gesture(first.down + 196, first.x, first.y, first.width);
            dispatch(second, MotionEvent.ACTION_DOWN, 0, second.x, second.y);
            assertTab(1);
            finishSwipe(second, -1, 180);
        });
        settle();
        ui(() -> assertSettled(2));
        status("PASS two valid left swipes before the first animation finishes advance week to mine");
    }

    private void bottomTabInterruptsSettling() throws Throwable {
        for (int destination = 0; destination < 3; destination++) {
            tapTab(0);
            final int target = destination;
            ui(() -> {
                Gesture gesture = begin(-1);
                finishSwipe(gesture, -1, 180);
                dispatchTabTap(target, gesture.down + 196);
            });
            settle();
            ui(() -> {
                assertSettled(target);
                for (int tab = 0; tab < 3; tab++) {
                    check(page(tab).isShown() == (tab == target), "Interrupted animation left another page visible: " + tab);
                    check(Math.abs(translation(page(tab))) < 1f, "Interrupted animation left a translated page: " + tab);
                }
            });
        }
        status("PASS bottom-tab clicks during settling win over the released swipe without stale animation state");
    }

    private void verticalScrollAndBottomTabs() throws Throwable {
        tapTab(1);
        ui(() -> {
            page(1).scrollTo(0, 0);
            Gesture gesture = begin(-1);
            dispatch(gesture, MotionEvent.ACTION_MOVE, 100, gesture.x + dp(4), gesture.y - dp(65));
            check(Math.abs(translation(page(1))) < 1f, "Vertical drag translated a page horizontally");
            dispatch(gesture, MotionEvent.ACTION_MOVE, 220, gesture.x + dp(8), gesture.y - dp(165));
            dispatch(gesture, MotionEvent.ACTION_UP, 350, gesture.x + dp(8), gesture.y - dp(165));
        });
        settle();
        ui(() -> {
            assertSettled(1);
            check(page(1).getScrollY() > 0, "Vertical drag did not reach the list scroll view");
        });
        for (int tab : new int[]{2, 0, 1, 0}) tapTab(tab);
        status("PASS vertical scrolling remains vertical and bottom tabs receive real touch clicks");
    }

    private void mineRefreshKeepsRows() throws Throwable {
        tapTab(2);
        ui(() -> {
            MyEventsPage.Controller mine = (MyEventsPage.Controller) field(current, "minePage");
            @SuppressWarnings("unchecked") List<PersonalEvent> stored = (List<PersonalEvent>) field(current, "personalEvents");
            List<PersonalEvent> input = new ArrayList<>();
            for (PersonalEvent event : stored) input.add(event.copy());
            check(!input.isEmpty(), "Mine fixture has no events");
            long id = input.get(0).id;
            View first = mine.view.findViewWithTag(Long.valueOf(id));
            mine.setEvents(input);
            check(first == mine.view.findViewWithTag(Long.valueOf(id)), "Unchanged setEvents rebuilt Mine rows");
            input.get(0).title = "Edited in place";
            mine.setEvents(input);
            View edited = mine.view.findViewWithTag(Long.valueOf(id));
            check(edited != first && findText(edited, "Edited in place") != null,
                    "In-place event mutation did not rebuild its displayed values");
            mine.setEvents(input);
            check(edited == mine.view.findViewWithTag(Long.valueOf(id)), "Identical mutated snapshot rebuilt again");
            input.get(0).note = "Different detail opened by the same row";
            mine.setEvents(input);
            check(edited != mine.view.findViewWithTag(Long.valueOf(id)), "Interaction-only event fields were omitted from the snapshot");
            mine.setEvents(stored);
        });
        settle();
        status("PASS Mine retains unchanged row instances and detects in-place display and detail changes");
    }

    private void mineRefreshPreservesVisibleAnchor() throws Throwable {
        tapTab(2);
        List<PersonalEvent> original = new ArrayList<>();
        int[] originalScroll = {0}, anchorOffset = {0};
        long[] anchorId = {0}, movedId = {0};
        ui(() -> {
            @SuppressWarnings("unchecked") List<PersonalEvent> stored = (List<PersonalEvent>) field(current, "personalEvents");
            for (PersonalEvent event : stored) original.add(event.copy());
            originalScroll[0] = page(2).getScrollY();
            page(2).scrollTo(0, dp(700));
        });
        try {
            settle();
            ui(() -> {
                MyEventsPage.Controller mine = (MyEventsPage.Controller) field(current, "minePage");
                check(mine.view.getScrollY() >= dp(600), "Mine anchor fixture did not scroll deeply enough");
                View anchor = firstVisibleEventRow(mine.view, mine.view);
                check(anchor != null, "Mine has no visible event to anchor");
                anchorId[0] = (Long) anchor.getTag();
                anchorOffset[0] = rowOffset(anchor, mine.view);
                List<PersonalEvent> reordered = new ArrayList<>();
                PersonalEvent moved = null;
                for (PersonalEvent event : original) {
                    PersonalEvent copy = event.copy();
                    reordered.add(copy);
                    View row = mine.view.findViewWithTag(Long.valueOf(copy.id));
                    if (moved == null && row != null && rowOffset(row, mine.view) + row.getHeight() <= 0)
                        moved = copy;
                }
                check(moved != null, "Mine anchor fixture has no event completely above the viewport");
                movedId[0] = moved.id;
                moved.startMinutes = 23 * 60;
                moved.endMinutes = 23 * 60 + 5;
                mine.setEvents(reordered);
            });
            settle();
            ui(() -> {
                MyEventsPage.Controller mine = (MyEventsPage.Controller) field(current, "minePage");
                View anchor = mine.view.findViewWithTag(Long.valueOf(anchorId[0]));
                View moved = mine.view.findViewWithTag(Long.valueOf(movedId[0]));
                check(anchor != null && moved != null, "Reordering dropped an event row");
                check(rowOffset(moved, mine.view) > rowOffset(anchor, mine.view), "Fixture did not move the upper event after the anchor");
                check(Math.abs(rowOffset(anchor, mine.view) - anchorOffset[0]) <= 2,
                        "Mine row rebuild lost the first visible event offset after layout");
                View firstVisible = firstVisibleEventRow(mine.view, mine.view);
                check(firstVisible != null && Long.valueOf(anchorId[0]).equals(firstVisible.getTag()),
                        "Mine row rebuild changed the first visible event");
                // Reordering back queues another anchor restore; the explicit target must supersede it.
                mine.setEvents(original);
                mine.restoreScrollPosition(dp(180));
            });
            settle();
            ui(() -> {
                MyEventsPage.Controller mine = (MyEventsPage.Controller) field(current, "minePage");
                check(Math.abs(mine.view.getScrollY() - dp(180)) <= 2,
                        "Pending row anchor overrode explicit Mine scroll restoration");
                check(Math.abs(mine.scrollPosition() - mine.view.getScrollY()) <= 2,
                        "Mine controller retained a stale explicit scroll target");
            });
        } finally {
            ui(() -> {
                MyEventsPage.Controller mine = (MyEventsPage.Controller) field(current, "minePage");
                mine.setEvents(original);
                mine.restoreScrollPosition(originalScroll[0]);
            });
            settle();
        }
        status("PASS Mine keeps the first visible event and offset after reordering; explicit scroll wins over pending anchor restore");
    }

    private static View firstVisibleEventRow(View root, View viewport) {
        if (root.getTag() instanceof Long && rowOffset(root, viewport) + root.getHeight() > 0
                && rowOffset(root, viewport) < viewport.getHeight()) return root;
        if (root instanceof ViewGroup) for (int index = 0; index < ((ViewGroup) root).getChildCount(); index++) {
            View found = firstVisibleEventRow(((ViewGroup) root).getChildAt(index), viewport);
            if (found != null) return found;
        }
        return null;
    }

    private static int rowOffset(View row, View viewport) {
        int[] rowLocation = new int[2], viewportLocation = new int[2];
        row.getLocationInWindow(rowLocation);
        viewport.getLocationInWindow(viewportLocation);
        return rowLocation[1] - viewportLocation[1];
    }

    private void eventOriginSurvivesNavigation() throws Throwable {
        tapTab(2);
        ui(() -> page(2).scrollTo(0, 0));
        settle();
        openMineFixtureEvent();
        ui(() -> eventDialog("activeEventDetail").cancel());
        settle();
        ui(() -> {
            assertSettled(2);
            check(field(current, "activeEventDetail") == null, "Mine detail did not close");
            check((Boolean) field(current, "eventFromMine"), "Closing Mine detail cleared its return context");
        });

        openMineFixtureEvent();
        ui(() -> {
            View edit = findText(eventDialog("activeEventDetail").getWindow().getDecorView(),
                    current.getString(R.string.sheet_edit_event));
            check(edit != null && edit.performClick(), "Mine detail edit action was unavailable");
        });
        settle();
        ui(() -> {
            check(field(current, "activeEventDetail") == null, "Mine detail remained behind its editor");
            check((Boolean) field(current, "eventFromMine"), "Detail-to-editor transition lost Mine origin");
            eventDialog("activeEventEditor").cancel();
        });
        settle();
        ui(() -> {
            assertSettled(2);
            check(field(current, "activeEventEditor") == null, "Unchanged Mine editor did not close");
            check((Boolean) field(current, "eventFromMine"), "Closing Mine editor cleared its return context");
            dragDistance(-dp(95), 180, MotionEvent.ACTION_CANCEL);
            check((Boolean) field(current, "eventFromMine"), "Cancelling Mine drag cleared its return context");
        });
        settle();
        ui(() -> {
            assertSettled(2);
            dragDistance(-dp(32), 600, MotionEvent.ACTION_UP);
        });
        settle();
        ui(() -> {
            assertSettled(2);
            check((Boolean) field(current, "eventFromMine"), "Rebounding Mine drag cleared its return context");
        });
        swipe(-1, 320);
        ui(() -> {
            assertSettled(0);
            check(!(Boolean) field(current, "eventFromMine"), "Committed Mine-to-week swipe kept a stale return context");
        });
        swipe(-1, 320);
        ui(() -> {
            assertSettled(1);
            page(1).scrollTo(0, 0);
            View row = findText(page(1), "Swipe audit event 0");
            check(row != null, "List fixture event was missing");
            while (!row.isClickable() && parent(row) != null) row = parent(row);
            check(row.performClick(), "List fixture event did not open through its row");
        });
        settle();
        ui(() -> {
            check(!(Boolean) field(current, "eventFromMine"), "List detail inherited the Mine return context");
            eventDialog("activeEventDetail").cancel();
        });
        settle();
        ui(() -> {
            assertSettled(1);
            check(field(current, "activeEventDetail") == null, "List detail did not close");
            check(!(Boolean) field(current, "eventFromMine"), "Closing List detail restored a stale Mine context");
        });
        status("PASS Mine detail/editor return to Mine; cancelled drags retain origin; committed departure lets List detail return to List");
    }

    private void openMineFixtureEvent() throws Throwable {
        ui(() -> {
            View row = page(2).findViewWithTag(Long.valueOf(88400L));
            check(row != null && row.performClick(), "Mine fixture event did not open through its row");
        });
        settle();
        ui(() -> {
            eventDialog("activeEventDetail");
            check((Boolean) field(current, "eventFromMine"), "Mine event row did not record its return context");
            assertTab(2);
        });
    }

    private Dialog eventDialog(String ownerField) throws Exception {
        CourseBottomSheet owner = (CourseBottomSheet) field(current, ownerField);
        check(owner != null && owner.isShowing(), "Missing event sheet: " + ownerField);
        Dialog dialog = (Dialog) field(owner, "mainDialog");
        check(dialog != null && dialog.isShowing(), "Missing event dialog: " + ownerField);
        return dialog;
    }

    private void independentPositionsAndRecreation() throws Throwable {
        int[] positions = new int[3];
        for (int tab = 0; tab < 3; tab++) {
            tapTab(tab);
            final int index = tab;
            ui(() -> page(index).scrollTo(0, dp(150 + index * 120)));
            settle();
            ui(() -> {
                positions[index] = page(index).getScrollY();
                check(positions[index] > 0, "Fixture page must scroll: " + index);
            });
        }
        for (int tab : new int[]{0, 1, 2}) {
            tapTab(tab);
            final int index = tab;
            ui(() -> check(Math.abs(page(index).getScrollY() - positions[index]) <= 2,
                    "Switching tabs lost its independent scroll position: " + index));
        }
        rebuild(false);
        ui(() -> assertSettled(2));
        for (int tab : new int[]{2, 0, 1}) {
            tapTab(tab);
            final int index = tab;
            ui(() -> check(Math.abs(page(index).getScrollY() - positions[index]) <= 2,
                    "Recreation lost page scroll position: " + index));
        }
        status("PASS each tab retains its own scroll position across navigation and Activity recreation");
    }

    private void settingsAndModalBlockNavigation() throws Throwable {
        tapTab(0);
        ui(() -> invoke(current, "showSettingsDialog"));
        settle();
        ui(() -> check((Boolean) invoke(current, "settingsOverlayVisible"), "Settings overlay did not open"));
        ui(() -> {
            Gesture gesture = begin(-1);
            dispatch(gesture, MotionEvent.ACTION_MOVE, 100, gesture.x - gesture.width * .32f, gesture.y);
            check(Math.abs(translation(page(0))) < 1f, "Settings drag moved the underlying timetable");
            dispatch(gesture, MotionEvent.ACTION_MOVE, 220, gesture.x - gesture.width * .54f, gesture.y);
            // This probe targets tab interception, not the settings row underneath the gesture.
            dispatch(gesture, MotionEvent.ACTION_CANCEL, 320, gesture.x - gesture.width * .54f, gesture.y);
        });
        settle();
        ui(() -> {
            assertSettled(0);
            check((Boolean) invoke(current, "settingsOverlayVisible"), "Settings drag unexpectedly activated a row");
            // Exercise the same handoff as a user: the settings parent must detach before the modal opens.
            View row = current.getWindow().getDecorView().findViewWithTag("settings:row:language");
            check(row != null && row.performClick(), "Settings language row did not open its child");
        });
        settle();
        ui(() -> {
            check(!(Boolean) invoke(current, "settingsOverlayVisible"), "Settings parent remained above its modal child");
            Dialog dialog = showingDialog();
            check(dialog != null && findText(dialog.getWindow().getDecorView(), current.getString(R.string.language_title)) != null,
                    "Language modal did not open through its settings row");
            check(((ModalCoordinator) field(current, "modalCoordinator")).state() == ModalCoordinator.State.OPEN,
                    "Language modal did not acquire foreground ownership");
        });
        swipe(-1, 320);
        ui(() -> { assertSettled(0); showingDialog().cancel(); });
        settle();
        ui(() -> {
            check((Boolean) invoke(current, "settingsOverlayVisible"), "Closing language modal did not return to settings");
            invoke(current, "dismissSettingsOverlay");
        });
        settle();
        swipe(-1, 320);
        ui(() -> assertSettled(1));
        status("PASS settings and modal dialogs block background tab swipes; dismissal restores navigation");
    }

    private void interruptionAndModeChange() throws Throwable {
        tapTab(0);
        ui(() -> {
            Gesture gesture = begin(-1);
            dispatch(gesture, MotionEvent.ACTION_MOVE, 80, gesture.x - dp(75), gesture.y);
            invoke(current, "showSettingsDialog");
            dispatch(gesture, MotionEvent.ACTION_UP, 150, gesture.x - gesture.width * .6f, gesture.y);
        });
        settle();
        ui(() -> { assertSettled(0); invoke(current, "dismissSettingsOverlay"); });
        settle();
        ui(() -> {
            Gesture gesture = begin(-1);
            dispatch(gesture, MotionEvent.ACTION_MOVE, 80, gesture.x - dp(75), gesture.y);
            current.onWindowFocusChanged(false);
            dispatch(gesture, MotionEvent.ACTION_UP, 150, gesture.x - gesture.width * .6f, gesture.y);
            current.onWindowFocusChanged(true);
        });
        settle();
        ui(() -> assertSettled(0));
        for (DisplayMode mode : DisplayMode.values()) {
            ui(() -> { setField(current, "displayMode", mode); invoke(current, "render"); });
            settle();
            swipe(-1, 320);
            ui(() -> assertSettled(1));
            tapTab(0);
        }
        ui(() -> { setField(current, "displayMode", DisplayMode.COMBINED); invoke(current, "render"); });
        settle();
        status("PASS overlay/focus interruptions cancel the gesture; navigation works in every content mode");
    }

    private void rotationCancelsDrag() throws Throwable {
        tapTab(2);
        ui(() -> {
            Gesture gesture = begin(-1);
            dispatch(gesture, MotionEvent.ACTION_MOVE, 80, gesture.x - dp(75), gesture.y);
        });
        rebuild(true);
        ui(() -> assertSettled(2));
        swipe(-1, 320);
        ui(() -> assertSettled(0));
        status("PASS rotation during a drag restores the committed tab without residual translation");
    }

    private void tapTab(int tab) throws Throwable {
        ui(() -> dispatchTabTap(tab, SystemClock.uptimeMillis()));
        settle();
        ui(() -> assertSettled(tab));
    }

    private void dispatchTabTap(int tab, long down) throws Exception {
        View target = timetable().findViewWithTag(TAB_TAGS[tab]);
        check(target != null && target.isShown(), "Missing bottom tab " + tab);
        int[] location = new int[2]; target.getLocationInWindow(location);
        float x = location[0] + target.getWidth() / 2f, y = location[1] + target.getHeight() / 2f;
        dispatch(down, down, MotionEvent.ACTION_DOWN, x, y);
        dispatch(down, down + 40, MotionEvent.ACTION_UP, x, y);
    }

    private void swipe(int direction, long duration) throws Throwable {
        ui(() -> finishSwipe(begin(direction), direction, duration));
        settle();
    }

    private void finishSwipe(Gesture gesture, int direction, long duration) {
        float distance = direction * gesture.width * .54f;
        for (int step = 1; step <= 5; step++)
            dispatch(gesture, MotionEvent.ACTION_MOVE, duration * step / 6,
                    gesture.x + distance * step / 6, gesture.y);
        dispatch(gesture, MotionEvent.ACTION_UP, duration, gesture.x + distance, gesture.y);
    }

    private void dragDistance(float distance, long duration, int endAction) throws Exception {
        dragDistance(begin(distance < 0 ? -1 : 1), distance, duration, endAction);
    }

    private void dragDistance(Gesture gesture, float distance, long duration, int endAction) {
        for (int step = 1; step <= 4; step++)
            dispatch(gesture, MotionEvent.ACTION_MOVE, duration * step / 5,
                    gesture.x + distance * step / 5, gesture.y);
        dispatch(gesture, endAction, duration, gesture.x + distance, gesture.y);
    }

    private Gesture begin(int direction) throws Exception {
        View source = page(selectedTab());
        int[] location = new int[2]; source.getLocationInWindow(location);
        float x = location[0] + source.getWidth() * (direction < 0 ? .78f : .22f);
        float y = location[1] + source.getHeight() * .58f;
        Gesture gesture = new Gesture(SystemClock.uptimeMillis(), x, y, source.getWidth());
        dispatch(gesture, MotionEvent.ACTION_DOWN, 0, x, y);
        return gesture;
    }

    private void dispatch(Gesture gesture, int action, long elapsed, float x, float y) {
        dispatch(gesture.down, gesture.down + elapsed, action, x, y);
    }

    private void dispatch(long down, long eventTime, int action, float x, float y) {
        MotionEvent event = MotionEvent.obtain(down, eventTime, action, x, y, 0);
        event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        try { current.dispatchTouchEvent(event); } finally { event.recycle(); }
    }

    private void multi(Gesture gesture, int action, long elapsed, float x) {
        MotionEvent.PointerProperties[] properties = new MotionEvent.PointerProperties[2];
        MotionEvent.PointerCoords[] coordinates = new MotionEvent.PointerCoords[2];
        for (int i = 0; i < 2; i++) {
            properties[i] = new MotionEvent.PointerProperties();
            properties[i].id = i; properties[i].toolType = MotionEvent.TOOL_TYPE_FINGER;
            coordinates[i] = new MotionEvent.PointerCoords();
            coordinates[i].x = x + i * dp(20); coordinates[i].y = gesture.y + i * dp(20);
            coordinates[i].pressure = 1f; coordinates[i].size = 1f;
        }
        MotionEvent event = MotionEvent.obtain(gesture.down, gesture.down + elapsed, action, 2,
                properties, coordinates, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
        try { current.dispatchTouchEvent(event); } finally { event.recycle(); }
    }

    private void assertTab(int expected) throws Exception {
        for (int tab = 0; tab < 3; tab++)
            check(timetable().findViewWithTag(TAB_TAGS[tab]).isSelected() == (tab == expected),
                    "Bottom selection mismatch; expected " + expected + ", checked " + tab);
        check(timetable().isMine() == (expected == 2), "Mine state disagrees with selected navigation");
    }

    private void assertSettled(int expected) throws Exception {
        assertTab(expected);
        View visible = page(expected);
        check(visible.isShown(), "Selected page is hidden: " + expected);
        check(Math.abs(translation(visible)) < 1f, "Selected page retained horizontal translation: " + expected);
        for (View view = visible; view != null && view != timetable(); view = parent(view))
            check(Math.abs(view.getAlpha() - 1f) < .01f, "Selected page retained a faded ancestor");
    }

    private int selectedTab() throws Exception {
        for (int i = 0; i < 3; i++) if (timetable().findViewWithTag(TAB_TAGS[i]).isSelected()) return i;
        throw new AssertionError("No bottom tab is selected");
    }

    private View page(int tab) throws Exception {
        return (View) field(timetable(), tab == 0 ? "scroll" : tab == 1 ? "agendaScroll" : "minePage");
    }

    private float translation(View child) throws Exception {
        float total = 0;
        for (View view = child; view != null && view != timetable(); view = parent(view)) total += view.getTranslationX();
        return total;
    }

    private static View parent(View view) { return view.getParent() instanceof View ? (View) view.getParent() : null; }
    private TimetableView timetable() throws Exception { return (TimetableView) field(current, "pastelTimetable"); }

    private Dialog showingDialog() throws Exception {
        for (Object item : (List<?>) field(current, "ownedDialogs")) {
            Dialog dialog = (Dialog) item;
            if (dialog.isShowing()) return dialog;
        }
        return null;
    }

    private void rebuild(boolean rotate) throws Throwable {
        MainActivity old = current;
        ActivityMonitor monitor = addMonitor(MainActivity.class.getName(), null, false);
        try {
            ui(() -> {
                if (rotate) old.setRequestedOrientation(old.getResources().getConfiguration().orientation
                        == Configuration.ORIENTATION_LANDSCAPE ? ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                        : ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);
                else old.recreate();
            });
            current = (MainActivity) waitForMonitorWithTimeout(monitor, 10000);
            check(current != null && current != old, "Navigation Activity did not recreate");
            activities.add(current);
            settle();
        } finally { removeMonitor(monitor); }
    }

    private static View findText(View root, String text) {
        if (root instanceof TextView && text.contentEquals(((TextView) root).getText())) return root;
        if (root instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) root).getChildCount(); i++) {
            View found = findText(((ViewGroup) root).getChildAt(i), text);
            if (found != null) return found;
        }
        return null;
    }

    private static Object field(Object owner, String name) throws Exception {
        Field field = owner.getClass().getDeclaredField(name); field.setAccessible(true); return field.get(owner);
    }

    private static void setField(Object owner, String name, Object value) throws Exception {
        Field field = owner.getClass().getDeclaredField(name); field.setAccessible(true); field.set(owner, value);
    }

    private static Object invoke(Object owner, String name) throws Throwable {
        Method method = owner.getClass().getDeclaredMethod(name); method.setAccessible(true);
        try { return method.invoke(owner); } catch (InvocationTargetException failure) { throw failure.getCause(); }
    }

    private void restore(SharedPreferences store, Map<String, ?> snapshot) {
        PreferenceTransaction transaction = new PreferenceTransaction();
        for (String key : store.getAll().keySet()) if (!snapshot.containsKey(key)) transaction.remove(key);
        for (Map.Entry<String, ?> entry : snapshot.entrySet()) transaction.put(entry.getKey(), entry.getValue());
        check(SafePreferences.commit(store, transaction), "Could not restore audit preferences");
    }

    private int dp(float value) { return Math.round(value * getTargetContext().getResources().getDisplayMetrics().density); }
    private interface Checked { void run() throws Throwable; }
    private void ui(Checked action) throws Throwable {
        Throwable[] failure = {null};
        runOnMainSync(() -> { try { action.run(); } catch (Throwable error) { failure[0] = error; } });
        if (failure[0] != null) throw failure[0];
    }
    private void settle() { waitForIdleSync(); SystemClock.sleep(450); waitForIdleSync(); }
    private void check(boolean value, String message) { checks++; if (!value) throw new AssertionError(message); }
    private void status(String message) { Bundle result = new Bundle(); result.putString("stream", message + "\n"); sendStatus(0, result); }

    private static final class Gesture {
        final long down;
        final float x, y, width;
        Gesture(long down, float x, float y, float width) { this.down = down; this.x = x; this.y = y; this.width = width; }
    }
}
