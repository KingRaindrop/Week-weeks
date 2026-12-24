package com.weekweeks.app;

import com.weekweeks.app.theme.FontSizeRules;

import android.app.Activity;
import android.app.DatePickerDialog;
import android.app.Dialog;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.InputType;
import android.util.DisplayMetrics;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.DatePicker;
import android.widget.EditText;
import android.widget.GridLayout;
import android.widget.ListView;
import android.widget.RadioGroup;
import android.widget.RadioButton;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import androidx.appcompat.app.AlertDialog;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Real settings-child regressions for the disposable audit APK, with no bundled font requirement.
 * Run with testInstrumentationRunner=com.weekweeks.app.SettingsChildrenDeviceTest, applicationId
 * com.weekweeks.app.audit and ENABLE_TEST_COURSE=false. Optional instrumentation arguments:
 * scenario=all|periods|period_focus|period_input|choices|accent_focus|font_available|calendar_dates|gallery|paste|layout,
 * screenshots=true|false (defaults: all, true). period_input dispatches editor actions directly;
 * it verifies their behavior without claiming real-keyboard layout or obstruction coverage.
 * Missing visible soft keyboards are reported as SKIP with a final count, never as keyboard passes.
 * The layout scenario never changes system font settings.
 */
public final class SettingsChildrenDeviceTest extends Instrumentation {
    private static final String APP_PREFS = "week_weeks";
    private static final String DIAGNOSTICS = "week_weeks_reminder_diagnostics_v1";
    private static final String PERIODS = StoredTimetableSnapshot.PERIOD_TIMES_KEY;
    private final List<Activity> activities = new ArrayList<>();
    private MainActivity current;
    private SharedPreferences prefs;
    private String scenario = "all";
    private boolean screenshots = true;
    private String initialPeriods, courseCipher, eventCipher;
    private int checks;
    private int skippedKeyboard, verifiedKeyboard;

    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        if (args != null) {
            scenario = args.getString("scenario", "all");
            screenshots = !"false".equals(args.getString("screenshots"));
        }
        start();
    }

    @Override public void onStart() {
        Throwable failure = null;
        Context context = getTargetContext();
        Map<String, ?> beforeApp = null, beforeDiagnostics = null;
        SharedPreferences diagnostics = null;
        try {
            check("com.weekweeks.app.audit".equals(context.getPackageName()), "Refusing production target");
            check(!BuildConfig.ENABLE_TEST_COURSE, "Disable generated test courses for this audit");
            check("all".equals(scenario) || "periods".equals(scenario) || "choices".equals(scenario)
                    || "period_focus".equals(scenario) || "period_input".equals(scenario)
                    || "accent_focus".equals(scenario) || "font_available".equals(scenario)
                    || "calendar_dates".equals(scenario) || "gallery".equals(scenario)
                    || "paste".equals(scenario) || "layout".equals(scenario),
                    "Unknown scenario: " + scenario);
            prefs = context.getSharedPreferences(APP_PREFS, Context.MODE_PRIVATE);
            diagnostics = context.getSharedPreferences(DIAGNOSTICS, Context.MODE_PRIVATE);
            beforeApp = new HashMap<>(prefs.getAll());
            beforeDiagnostics = new HashMap<>(diagnostics.getAll());
            installFixture();
            current = (MainActivity) startActivitySync(new Intent(context, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
            activities.add(current);
            settle();
            orientation(Configuration.ORIENTATION_PORTRAIT);
            if (runs("periods")) {
                periodDraftAndRotation();
                periodDeleteProtection();
                periodValidationAndReset();
            }
            if (runs("period_input") || "period_focus".equals(scenario)) periodFocusAndSelection();
            if (runs("period_input")) periodInputActions();
            if (runs("choices")) {
                choiceDraft("showLanguageDialog", true);
                choiceDraft("showDisplayModeDialog", false);
                choiceDraft("showThemeModeDialog", false);
                fontAndAccentDrafts();
            }
            if (runs("accent_focus")) accentKeyboardFocus();
            if (runs("font_available")) missingFontAvailability();
            if (runs("calendar_dates")) calendarDates();
            if (runs("gallery")) {
                gallery(false);
                gallery(true);
            }
            if (runs("paste")) {
                pasteDraft(false);
                pasteDraft(true);
            }
            if (runs("layout")) {
                setTheme(false);
                resetPeriods();
                largeFontLayout(Configuration.ORIENTATION_PORTRAIT);
                largeFontLayout(Configuration.ORIENTATION_LANDSCAPE);
            }
            ui(() -> { assertNoDialogs(); assertSources(); });
        } catch (Throwable error) {
            failure = error;
            try { screenshot("FAILED-" + scenario + ".png"); }
            catch (Throwable capture) { failure.addSuppressed(capture); }
        } finally {
            try {
                ui(() -> {
                    if (current != null && !current.isDestroyed()) hideKeyboard();
                    for (Activity activity : activities) if (!activity.isDestroyed()) activity.finish();
                });
                waitForIdleSync();
                if (beforeApp != null) {
                    Map<String, ?> restoreApp = beforeApp, restoreDiagnostics = beforeDiagnostics;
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
                ? "SETTINGS CHILDREN DEVICE PASS: " + checks + " checks; scenario=" + scenario
                        + "; verifiedKeyboard=" + verifiedKeyboard + "; skippedKeyboard=" + skippedKeyboard
                        + "; audit preferences restored; no real-font assertion\n"
                : "SETTINGS CHILDREN DEVICE FAILED: scenario=" + scenario
                        + "; verifiedKeyboard=" + verifiedKeyboard + "; skippedKeyboard=" + skippedKeyboard + "\n"
                        + android.util.Log.getStackTraceString(failure));
        finish(failure == null ? Activity.RESULT_OK : Activity.RESULT_CANCELED, result);
    }

    private boolean runs(String name) { return "all".equals(scenario) || name.equals(scenario); }

    private void installFixture() throws Throwable {
        JSONArray rules = new JSONArray();
        for (int i = 0; i < 16; i++) rules.put(String.format(Locale.US, "%02d:00-%02d:30", 6 + i, 6 + i));
        initialPeriods = rules.toString();
        // Slot 1 is deliberately unused but precedes the used slot 2: deleting it still shifts references.
        JSONObject course = new JSONObject().put("id", 99701L).put("day", 0).put("period", 2)
                .put("endPeriod", 2).put("name", "设置子页审查课程").put("weeks", "1-20")
                .put("room", "合成测试教室").put("teacher", "").put("color", Course.DEFAULT_COLOR);
        SecureStorage storage = new SecureStorage("week_weeks_courses_key");
        courseCipher = storage.encrypt(new JSONArray().put(course).toString());
        eventCipher = storage.encrypt("[]");
        long start = TimetableRules.weekAnchorMillis(System.currentTimeMillis());
        ui(() -> {
            ReminderScheduler.clear(getTargetContext());
            restore(prefs, new HashMap<>());
            PreferenceTransaction fixture = AcademicCalendarStore.putDates(new PreferenceTransaction(),
                    start, AgendaDates.shift(start, 20 * 7 - 1))
                    .put("calendar_initialized", true).put("calendar_total_weeks", 20)
                    .put(AppLanguage.KEY, AppLanguage.ZH_HANS).put(AppFonts.KEY, AppFonts.SYSTEM)
                    .put(AppFonts.SIZE_KEY, FontSizeRules.DEFAULT).put("theme_mode", 1)
                    .put("notifications_enabled", false).put(PERIODS, initialPeriods)
                    .put(DisplayMode.PREF_KEY, DisplayMode.COMBINED.storedValue)
                    .put(StoredTimetableSnapshot.COURSES_KEY, courseCipher)
                    .put(StoredTimetableSnapshot.EVENTS_KEY, eventCipher);
            check(SafePreferences.commit(prefs, fixture), "Could not install isolated settings fixture");
        });
    }

    private void periodDraftAndRotation() throws Throwable {
        open("showPeriodSettingsDialog");
        openPeriod(0);
        ui(() -> {
            periodInput("start").setText("06:");
            periodInput("end").setText("  ");
            assertRawPeriodDraft("06:", "  ");
            child().getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            check(child().isShowing(), "Incomplete time unexpectedly closed the period editor");
            check(initialPeriods.equals(prefs.getString(PERIODS, null)), "Invalid child input wrote preferences");
        });
        rotate();
        ui(() -> {
            check("06:".contentEquals(periodInput("start").getText())
                            && "  ".contentEquals(periodInput("end").getText()),
                    "Actual rotation lost the unfinished time strings");
            assertRawPeriodDraft("06:", "  ");
            check(((List<?>) field(current, "ownedDialogs")).size() == 1,
                    "Dependent period editor took another primary modal slot");
            assertPeriodCount(16);
            check(initialPeriods.equals(prefs.getString(PERIODS, null)), "Rotation committed the draft");
        });
        screenshot("period-raw-rotation.png");
        saveChild("06:05", "06:35");
        ui(() -> {
            check("06:05-06:35".equals(periodDraft().getStringArrayList("rules").get(0)),
                    "Child save did not update the parent draft");
            check(initialPeriods.equals(prefs.getString(PERIODS, null)), "Child save committed the parent early");
            check("06:00-06:30".equals(livePeriods().get(0)), "Child save mutated live timetable periods");
            parent().getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
        });
        settle();
        rotate();
        ui(() -> {
            assertNoDialogs();
            check(initialPeriods.equals(prefs.getString(PERIODS, null)), "Parent cancellation persisted its child draft");
            check("06:00-06:30".equals(livePeriods().get(0)), "Canceled periods changed after recreation");
        });
        open("showPeriodSettingsDialog");
        openPeriod(0);
        saveChild("06:05", "06:35");
        ui(() -> parent().getButton(AlertDialog.BUTTON_POSITIVE).performClick());
        settle();
        ui(() -> {
            assertNoDialogs();
            check("06:05-06:35".equals(new JSONArray(prefs.getString(PERIODS, "[]")).getString(0)),
                    "Parent save failed to persist the edited time");
            check("06:05-06:35".equals(livePeriods().get(0)), "Committed periods did not update the live timetable");
            assertSources();
        });
        recreateBy(() -> current.recreate());
        ui(() -> {
            assertNoDialogs();
            check("06:05-06:35".equals(livePeriods().get(0)), "Saved period disappeared after recreation");
        });
        resetPeriods();
        status("PASS actual rotation retains raw period text; child saves draft only; parent cancel/save have distinct persistence");
    }

    private void periodFocusAndSelection() throws Throwable {
        orientation(Configuration.ORIENTATION_PORTRAIT);
        for (String focusedKind : new String[]{"start", "end"}) {
            String otherKind = "start".equals(focusedKind) ? "end" : "start";
            String focusedRaw = "start".equals(focusedKind) ? "06:" : "06:3";
            open("showPeriodSettingsDialog");
            openPeriod(0);
            ui(() -> {
                EditText start = periodInput("start"), end = periodInput("end");
                start.setShowSoftInputOnFocus(false);
                end.setShowSoftInputOnFocus(false);
                start.setText("06:");
                end.setText("06:3");
                periodInput(otherKind).setSelection(0, 2);
                check(periodInput(focusedKind).requestFocus(), "Cannot focus the " + focusedKind + " time fixture");
                periodInput(focusedKind).setSelection(1, 3);
            });
            settle();
            ui(() -> check(child().getCurrentFocus() == periodInput(focusedKind),
                    "The focused-time fixture was not established"));
            rotate();
            ui(() -> {
                EditText focused = periodInput(focusedKind), other = periodInput(otherKind);
                focused.setShowSoftInputOnFocus(false);
                other.setShowSoftInputOnFocus(false);
                assertRawPeriodDraft("06:", "06:3");
                check("06:".contentEquals(periodInput("start").getText())
                                && "06:3".contentEquals(periodInput("end").getText()),
                        "Rotation normalized or lost unfinished time input");
                check(child().getCurrentFocus() == focused && focused.hasFocus(),
                        "Rotation lost the focused " + focusedKind + " time field");
                check(focused.getSelectionStart() == 1 && focused.getSelectionEnd() == 3,
                        "Rotation lost the selected range in the " + focusedKind + " time field: "
                                + focused.getSelectionStart() + ".." + focused.getSelectionEnd());
                check(other.getSelectionStart() == 0 && other.getSelectionEnd() == 2,
                        "Rotation lost the nonfocused " + otherKind + " time selection");
                // Replace in the actual focused view, as the next edit would, without a real IME dependency.
                EditText input = (EditText) child().getCurrentFocus();
                input.getText().replace(input.getSelectionStart(), input.getSelectionEnd(), "9");
                check((focusedRaw.substring(0, 1) + "9" + focusedRaw.substring(3))
                                .contentEquals(focused.getText()),
                        "The next edit did not replace the restored time selection");
                check("06:00-06:30".equals(periodDraft().getStringArrayList("rules").get(0)),
                        "Unsaved child text changed the parent draft");
                check(initialPeriods.equals(prefs.getString(PERIODS, null)), "Focused-time draft wrote preferences");
                child().getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
            });
            settle();
            cancelParent();
            ui(() -> {
                check(initialPeriods.equals(prefs.getString(PERIODS, null)), "Cancel persisted the focused-time draft");
                check("06:00-06:30".equals(livePeriods().get(0)), "Cancel changed live period times");
                assertSources();
            });
            status("PASS " + focusedKind + " time: actual rotation preserves raw text, focus and both selections; "
                    + "the next replacement reaches the original selection; cancel changes no stored periods");
        }
    }

    private void periodInputActions() throws Throwable {
        open("showPeriodSettingsDialog");
        openPeriod(0);
        ui(() -> {
            EditText start = periodInput("start"), end = periodInput("end");
            for (EditText input : new EditText[]{start, end}) {
                input.setShowSoftInputOnFocus(false);
                int type = input.getInputType();
                check((type & InputType.TYPE_MASK_CLASS) == InputType.TYPE_CLASS_DATETIME
                                && (type & InputType.TYPE_MASK_VARIATION) == InputType.TYPE_DATETIME_VARIATION_TIME,
                        "Time input does not advertise a time keyboard");
                check(input.getId() != View.NO_ID, "Time input needs an ID for its visible label");
            }
            View startLabel = findText(decor(child()), current.getString(R.string.main_label_start_time));
            View endLabel = findText(decor(child()), current.getString(R.string.main_label_end_time));
            check(startLabel != null && startLabel.getLabelFor() == start.getId(), "Start-time label is not associated with its field");
            check(endLabel != null && endLabel.getLabelFor() == end.getId(), "End-time label is not associated with its field");
            check((start.getImeOptions() & EditorInfo.IME_MASK_ACTION) == EditorInfo.IME_ACTION_NEXT,
                    "Start time does not offer the next-field action");
            check((end.getImeOptions() & EditorInfo.IME_MASK_ACTION) == EditorInfo.IME_ACTION_DONE,
                    "End time does not offer the done action");
            start.setText("06:05"); end.setText("06:35");
            check(start.requestFocus(), "Cannot focus start time before NEXT");
            start.onEditorAction(EditorInfo.IME_ACTION_NEXT);
            check(child().getCurrentFocus() == end, "NEXT did not focus the end-time field");
            check("06:00-06:30".equals(periodDraft().getStringArrayList("rules").get(0)),
                    "NEXT unexpectedly saved the child draft");
            start.setText("25:00");
            end.onEditorAction(EditorInfo.IME_ACTION_DONE);
            check(child().isShowing() && start.hasFocus() && start.getError() != null,
                    "Invalid start time must retain the editor, explain the field error and focus that field");
            start.setText("06:05");
            check(start.getError() == null, "Correcting the start time left its error visible");
            end.setText("06:");
            end.onEditorAction(EditorInfo.IME_ACTION_DONE);
            check(child().isShowing() && end.hasFocus() && end.getError() != null,
                    "Incomplete end time must retain the editor and identify the end field");
            end.setText("06:01");
            check(end.getError() == null, "Editing the end time left a stale format error");
            end.onEditorAction(EditorInfo.IME_ACTION_DONE);
            check(child().isShowing() && end.hasFocus() && end.getError() != null,
                    "Reversed time range must retain the editor and identify the end field");
            check("06:00-06:30".equals(periodDraft().getStringArrayList("rules").get(0)),
                    "Invalid DONE changed the parent period draft");
            check(initialPeriods.equals(prefs.getString(PERIODS, null)), "Invalid DONE wrote preferences");
            start.setText("08:00");
            end.setText("07:30");
            end.onEditorAction(EditorInfo.IME_ACTION_DONE);
            check(child().isShowing() && end.getError() != null,
                    "The dependent range-error fixture was not established");
            start.setText("07:00");
            check(start.getError() == null && end.getError() == null,
                    "Correcting only the start time left a stale range error on the end field");
            end.setText("06:30");
            end.onEditorAction(EditorInfo.IME_ACTION_DONE);
            check(child().isShowing() && end.hasFocus() && end.getError() != null,
                    "Clearing a dependent error allowed a newly invalid range to save");
            check("06:00-06:30".equals(periodDraft().getStringArrayList("rules").get(0)),
                    "Revalidation after clearing an error changed the parent draft");
            start.setText("06:05");
            check(end.getError() == null, "A second start-time correction left the dependent range error");
            end.setText("06:35");
            check(end.getError() == null, "Correcting the end time left its error visible");
            end.onEditorAction(EditorInfo.IME_ACTION_DONE);
        });
        settle();
        ui(() -> {
            check(field(current, "activePeriodRuleDialog") == null, "Valid DONE did not close the time editor");
            check("06:05-06:35".equals(periodDraft().getStringArrayList("rules").get(0)),
                    "Valid DONE did not update the parent draft");
            check(initialPeriods.equals(prefs.getString(PERIODS, null)), "Valid DONE committed before the parent save");
            check("06:00-06:30".equals(livePeriods().get(0)), "Valid DONE mutated live periods before the parent save");
        });
        cancelParent();
        rotate();
        ui(() -> {
            assertNoDialogs();
            check(initialPeriods.equals(prefs.getString(PERIODS, null)), "Cancel after DONE persisted the child edit");
            check("06:00-06:30".equals(livePeriods().get(0)), "Canceled DONE edit returned after recreation");
            assertSources();
        });
        status("PASS time labels/input configuration and directly dispatched NEXT/DONE: invalid input stays editable "
                + "with field errors; either time correction clears dependent errors and DONE revalidates; "
                + "valid DONE updates only the cancelable parent draft; "
                + "this does not certify actual keyboard layout or obstruction");
    }

    private void periodDeleteProtection() throws Throwable {
        open("showPeriodSettingsDialog");
        for (int index : new int[]{0, 1}) {
            openPeriod(index);
            ui(() -> {
                AlertDialog editor = child();
                Button delete = editor.getButton(AlertDialog.BUTTON_NEUTRAL);
                check(delete != null && delete.performClick(), "Period delete action missing");
                check(editor.isShowing(), "Deleting a referenced or earlier period was allowed");
                assertPeriodCount(16);
                check(initialPeriods.equals(prefs.getString(PERIODS, null)), "Blocked deletion changed persisted periods");
                editor.getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
            });
            settle();
        }
        openPeriod(15);
        ui(() -> child().getButton(AlertDialog.BUTTON_NEUTRAL).performClick());
        settle();
        ui(() -> {
            check(field(current, "activePeriodRuleDialog") == null, "Allowed trailing deletion left the child open");
            assertPeriodCount(15);
            check(initialPeriods.equals(prefs.getString(PERIODS, null)), "Trailing deletion wrote preferences before parent save");
            parent().getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
        });
        settle();
        ui(() -> { assertNoDialogs(); assertSources(); });
        status("PASS used/earlier period deletion is blocked; unused trailing deletion edits only the cancelable parent draft");
    }

    private void periodValidationAndReset() throws Throwable {
        open("showPeriodSettingsDialog");
        openPeriod(1);
        saveChild("06:15", "06:45");
        ui(() -> {
            AlertDialog list = parent();
            list.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            check(list.isShowing(), "Overlapping period ranges were accepted by the parent");
            check(initialPeriods.equals(prefs.getString(PERIODS, null)), "Invalid period list overwrote stored periods");
            list.getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
        });
        settle();
        open("showPeriodSettingsDialog");
        clickInParent("settings:period_add");
        ui(() -> check(periodDraft().getBundle("rule_editor").getInt("index", 0) == -1,
                "Add period did not open a new-rule draft"));
        saveChild("22:00", "22:30");
        ui(() -> { assertPeriodCount(17); parent().getButton(AlertDialog.BUTTON_NEGATIVE).performClick(); });
        settle();
        open("showPeriodSettingsDialog");
        clickInParent("settings:period_reset");
        ui(() -> {
            assertPeriodCount(StoredTimetableSnapshot.DEFAULT_PERIOD_TIMES.length);
            check(initialPeriods.equals(prefs.getString(PERIODS, null)), "Reset wrote preferences before confirmation");
            parent().getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
        });
        settle();
        ui(() -> { check(livePeriods().size() == 16, "Canceled add/reset mutated live periods"); assertNoDialogs(); });
        status("PASS parent rejects overlap; adding and resetting periods remain cancelable draft operations");
    }

    private void choiceDraft(String method, boolean rotateDraft) throws Throwable {
        orientation(Configuration.ORIENTATION_PORTRAIT);
        Map<String, Object> before = appearancePreferences();
        open(method);
        final int[] selected = {-1};
        ui(() -> {
            ListView list = parent().getListView();
            check(list != null && list.getCount() > 1, method + " lost the native interactive choice list");
            if (list.getCount() <= 3) {
                check(current.getResources().getConfiguration().fontScale <= 1.01f,
                        "Small-choice baseline requires the normal system font scale");
                assertSmallChoicesVisible(list, method);
                selected[0] = list.getCount() - 1;
                // Start elsewhere so tapping the last row must cause an observable selection change.
                choose(list, 0);
                tapView(decor(parent()), list.getChildAt(selected[0] - list.getFirstVisiblePosition()));
            } else {
                selected[0] = (list.getCheckedItemPosition() + 1) % list.getCount();
                choose(list, selected[0]);
            }
        });
        settle(); // ListView dispatches its real touch click after the pressed-state delay.
        ui(() -> {
            check(parent().getListView().getCheckedItemPosition() == selected[0], method + " visible choice touch failed");
            check(settingsDraft().getInt("selected", -1) == selected[0], method + " did not capture its tentative selection");
            check(before.equals(appearancePreferences()), method + " committed before confirmation");
        });
        if (rotateDraft) {
            rotate();
            ui(() -> check(parent().getListView().getCheckedItemPosition() == selected[0],
                    method + " lost its tentative choice on rotation"));
        }
        ui(() -> parent().getButton(AlertDialog.BUTTON_NEGATIVE).performClick());
        settle();
        ui(() -> { check(before.equals(appearancePreferences()), method + " cancellation saved preferences"); assertNoDialogs(); });
        status("PASS " + method + " retains getListView selection and cancel semantics" + (rotateDraft ? " across actual rotation" : ""));
    }

    private void assertSmallChoicesVisible(ListView list, String name) {
        check(list.getCount() <= 3, "Full visibility is only required for the small choice lists");
        for (int position = 0; position < list.getCount(); position++) {
            View row = list.getChildAt(position - list.getFirstVisiblePosition());
            check(row != null, name + " did not lay out choice " + position);
            assertVisible(row, name + " choice " + position);
            if (row instanceof TextView) assertTextFits((TextView) row, name + " choice " + position);
        }
    }

    private void fontAndAccentDrafts() throws Throwable {
        Map<String, Object> before = appearancePreferences();
        open("showFontDialog");
        ui(() -> {
            RadioGroup fonts = findType(decor(parent()), RadioGroup.class);
            SeekBar slider = findType(decor(parent()), SeekBar.class);
            check(fonts != null && fonts.getChildCount() == AppFonts.IDS.length && slider != null, "Font controls missing");
            check(AppFonts.SYSTEM.equals(AppFonts.current(current)), "Audit fixture unexpectedly selected a bundled font");
            slider.setProgress(FontSizeRules.toProgress(FontSizeRules.MAX));
            check(settingsDraft().getInt("percent", 0) == FontSizeRules.MAX, "Font size preview was not captured");
            check(before.equals(appearancePreferences()), "Font preview wrote preferences");
        });
        rotate();
        ui(() -> {
            SeekBar slider = findType(decor(parent()), SeekBar.class);
            check(slider != null && FontSizeRules.fromProgress(slider.getProgress()) == FontSizeRules.MAX,
                    "Font size draft disappeared on rotation");
            parent().getButton(AlertDialog.BUTTON_NEUTRAL).performClick();
            check(FontSizeRules.fromProgress(slider.getProgress()) == FontSizeRules.DEFAULT, "Font size reset action failed");
            parent().getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
        });
        settle();
        open("showAccentColorDialog");
        final int[] selected = {-1};
        ui(() -> {
            GridLayout grid = findType(decor(parent()), GridLayout.class);
            check(grid != null && grid.getChildCount() > 1, "Accent grid missing");
            selected[0] = (((Integer) invoke(current, "accentPresetIndex")) + 1) % grid.getChildCount();
            check(grid.getChildAt(selected[0]).performClick(), "Accent swatch was not interactive");
            check(settingsDraft().getInt("selected", -1) == selected[0], "Accent draft not captured");
        });
        rotate();
        ui(() -> {
            GridLayout grid = findType(decor(parent()), GridLayout.class);
            check(grid != null && String.valueOf(grid.getChildAt(selected[0]).getContentDescription())
                    .contains(current.getString(R.string.main_selected_short_suffix)), "Accent choice lost on rotation");
            parent().getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
        });
        settle();
        ui(() -> { check(before.equals(appearancePreferences()), "Canceled font/accent changes persisted"); assertNoDialogs(); });
        status("PASS system-font size preview/reset and accent selection survive rotation without saving on cancel");
    }

    private void accentKeyboardFocus() throws Throwable {
        Map<String, Object> before = appearancePreferences();
        open("showAccentColorDialog");
        // A real navigation key exits touch mode before requesting keyboard focus on a cell.
        sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN);
        settle();
        GridLayout[] originalGrid = {null};
        List<View> originalCells = new ArrayList<>();
        int[] first = {-1};
        ui(() -> {
            GridLayout grid = findType(decor(parent()), GridLayout.class);
            check(grid != null && grid.getChildCount() > 2, "Accent keyboard fixture has no palette");
            originalGrid[0] = grid;
            for (int i = 0; i < grid.getChildCount(); i++) originalCells.add(grid.getChildAt(i));
            first[0] = (((Integer) invoke(current, "accentPresetIndex")) + 1) % grid.getChildCount();
        });
        for (int step = 0; step < 2; step++) {
            final int selected = (first[0] + step) % originalCells.size();
            View target = originalCells.get(selected);
            ui(() -> {
                check(target.requestFocus(), "Accent cell refused keyboard focus");
                check(parent().getCurrentFocus() == target, "Accent keyboard fixture focus was not established");
            });
            sendKeyDownUpSync(step == 0 ? KeyEvent.KEYCODE_DPAD_CENTER : KeyEvent.KEYCODE_ENTER);
            settle();
            ui(() -> {
                GridLayout grid = findType(decor(parent()), GridLayout.class);
                check(settingsDraft().getInt("selected", -1) == selected, "Confirmation key did not select the focused accent");
                check(grid == originalGrid[0], "Selecting an accent replaced the palette grid");
                check(parent().getCurrentFocus() == target && target.hasFocus(), "Selecting an accent lost keyboard focus");
                check(grid.getChildCount() == originalCells.size(), "Selecting an accent changed the cell count");
                String selectedSuffix = current.getString(R.string.main_selected_short_suffix);
                int selectedCount = 0;
                for (int i = 0; i < originalCells.size(); i++) {
                    View cell = grid.getChildAt(i);
                    check(cell == originalCells.get(i) && cell.isAttachedToWindow(), "Selecting an accent destroyed cell " + i);
                    boolean marked = String.valueOf(cell.getContentDescription()).contains(selectedSuffix);
                    check(marked == (i == selected), "Accent selection indicator is stale for cell " + i);
                    if (marked) selectedCount++;
                }
                check(selectedCount == 1, "Accent palette must expose exactly one selected choice");
                check(before.equals(appearancePreferences()), "Keyboard accent preview wrote preferences before confirmation");
            });
        }
        cancelParent();
        ui(() -> check(before.equals(appearancePreferences()), "Cancel persisted keyboard accent selection"));
        status("PASS actual DPAD_CENTER/ENTER select the focused accent without replacing cells or losing focus; "
                + "a second choice clears the first indicator; cancel does not save");
    }

    private void missingFontAvailability() throws Throwable {
        try (java.io.InputStream bundled = getTargetContext().getAssets().open("fonts/oppo_sans.ttf")) {
            status("SKIP font_available missing-asset checks: this build includes the optional font asset");
            return;
        } catch (java.io.IOException missing) {
            // The no-font audit build intentionally reaches this branch.
        }
        Map<String, ?> before = new HashMap<>(prefs.getAll());
        int systemIndex = -1, optionalIndex = -1;
        for (int i = 0; i < AppFonts.IDS.length; i++) {
            if (AppFonts.SYSTEM.equals(AppFonts.IDS[i])) systemIndex = i;
            if (AppFonts.OPPO_SANS.equals(AppFonts.IDS[i])) optionalIndex = i;
        }
        check(systemIndex >= 0 && optionalIndex >= 0, "Font presets missing from the fixture");
        final int system = systemIndex, optional = optionalIndex;
        try {
            ui(() -> check(SafePreferences.commit(prefs, new PreferenceTransaction()
                    .put(AppFonts.KEY, AppFonts.OPPO_SANS).put(AppFonts.SIZE_KEY, FontSizeRules.DEFAULT)),
                    "Could not install the historical optional-font preference"));
            recreateBy(() -> current.recreate());
            ui(() -> {
                check(AppFonts.SYSTEM.equals(AppFonts.current(current)), "Missing font remains the reported active preset");
                check(AppFonts.label(current, system).equals(AppFonts.currentName(current)),
                        "Missing font remains the reported active font name");
                check(AppFonts.OPPO_SANS.equals(prefs.getString(AppFonts.KEY, null)),
                        "Resolving the fallback rewrote the historical preference");
                invoke(current, "showSettingsDialog");
            });
            settle();
            ui(() -> {
                View overlay = (View) field(current, "settingsOverlay");
                check(overlay != null && overlay.isShown(), "Settings summary did not open");
                View fontRow = tagged(overlay, "settings:row:font");
                TextView summary = (TextView) tagged(fontRow, "settings:value");
                check(current.getString(R.string.settings_font_value, AppFonts.label(current, system), FontSizeRules.DEFAULT)
                                .contentEquals(summary.getText()),
                        "Settings summary advertises the missing font instead of the effective system font");
                invoke(current, "dismissSettingsOverlay");
            });
            settle();
            open("showFontDialog");
            ui(() -> {
                RadioGroup choices = findType(decor(parent()), RadioGroup.class);
                check(choices != null && choices.getChildCount() == AppFonts.IDS.length, "Font choices are missing");
                RadioButton fallback = (RadioButton) choices.getChildAt(system);
                RadioButton unavailable = (RadioButton) choices.getChildAt(optional);
                check(fallback.isEnabled() && fallback.isChecked(), "The effective system font is not selected");
                check(!unavailable.isEnabled() && !unavailable.isChecked(), "Missing optional font is still selectable");
                int hintId = current.getResources().getIdentifier("settings_font_unavailable", "string", current.getPackageName());
                check(hintId != 0, "Missing optional font has no localized availability explanation");
                String hint = current.getString(hintId, AppFonts.label(current, optional));
                View explanation = findText(decor(parent()), hint);
                check(explanation != null && explanation.isShown(), "Missing optional font has no visible availability explanation");
                Map<String, ?> beforeRejected = new HashMap<>(prefs.getAll());
                check(!AppFonts.save(current, AppFonts.OPPO_SANS, FontSizeRules.MAX), "Saving an unavailable font was accepted");
                check(beforeRejected.equals(prefs.getAll()), "Rejected font save changed font, size or unrelated preferences");
            });
            cancelParent();
            ui(() -> check(AppFonts.OPPO_SANS.equals(prefs.getString(AppFonts.KEY, null))
                            && AppFonts.sizePercent(current) == FontSizeRules.DEFAULT,
                    "Opening/canceling font settings changed the historical preference or size"));
            open("showFontDialog");
            ui(() -> {
                RadioGroup choices = findType(decor(parent()), RadioGroup.class);
                RadioButton fallback = (RadioButton) choices.getChildAt(system);
                tapView(decor(parent()), fallback);
                SeekBar size = findType(decor(parent()), SeekBar.class);
                check(size != null, "Font-size control is absent");
                size.setProgress(FontSizeRules.toProgress(FontSizeRules.MAX));
            });
            settle();
            recreateBy(() -> parent().getButton(AlertDialog.BUTTON_POSITIVE).performClick());
            ui(() -> {
                assertNoDialogs();
                check(AppFonts.SYSTEM.equals(prefs.getString(AppFonts.KEY, null)), "Explicit system-font save did not persist the chosen preset");
                check(AppFonts.SYSTEM.equals(AppFonts.current(current)) && AppFonts.sizePercent(current) == FontSizeRules.MAX,
                        "Explicit system-font/size save did not survive recreation");
                assertSources();
            });
            status("PASS no-font build: unavailable preset is disabled and explained; historical preference resolves "
                    + "and displays as system without silent writes; rejected save is atomic; explicit system/size save works");
        } finally {
            ui(() -> {
                for (Object value : new ArrayList<>((List<?>) field(current, "ownedDialogs"))) {
                    Dialog dialog = (Dialog) value;
                    if (dialog.isShowing()) dialog.cancel();
                }
                invoke(current, "dismissSettingsOverlay");
                restore(prefs, before);
            });
            settle();
            recreateBy(() -> current.recreate());
        }
    }

    private void calendarDates() throws Throwable {
        status("RUN calendar_dates: fresh pickers use local today; restored pickers retain tentative dates");
        orientation(Configuration.ORIENTATION_PORTRAIT);
        setTheme(false);
        Map<String, ?> original = new HashMap<>(prefs.getAll());
        Calendar today = Calendar.getInstance();
        Calendar oldStart = Calendar.getInstance();
        oldStart.clear();
        oldStart.set(today.get(Calendar.YEAR) >= 2002 ? today.get(Calendar.YEAR) - 2 : today.get(Calendar.YEAR) + 2,
                (today.get(Calendar.MONTH) + 4) % 12, 5);
        Calendar oldEnd = (Calendar) oldStart.clone();
        oldEnd.add(Calendar.DAY_OF_MONTH, 20);
        try {
            ui(() -> {
                assertNoDialogs();
                check(SafePreferences.commit(prefs, AcademicCalendarStore.putDates(new PreferenceTransaction(),
                        oldStart.getTimeInMillis(), oldEnd.getTimeInMillis())
                        .put("calendar_total_weeks", AgendaDates.week(oldStart.getTimeInMillis(), oldEnd.getTimeInMillis()))),
                        "Could not install historical calendar fixture");
                invoke(current, "render");
                invoke(current, "showCalendarImportDialog", new Class<?>[]{boolean.class}, false);
            });
            settle();
            Map<String, ?> persisted = new HashMap<>(prefs.getAll());
            String[] draftDates = {calendarDateText(oldStart), calendarDateText(oldEnd)};
            ui(() -> assertCalendarDraft(draftDates[0], draftDates[1], persisted));
            for (int which : new int[]{1, 2}) {
                orientation(Configuration.ORIENTATION_PORTRAIT);
                String label = which == 1 ? "start" : "end";
                openCalendarPickerToday(which);
                screenshot("calendar-" + label + "-opens-today.png");
                Calendar tentative = Calendar.getInstance();
                tentative.add(Calendar.DAY_OF_YEAR, which == 1 ? 35 : 65);
                ui(() -> {
                    calendarPicker().getDatePicker().updateDate(tentative.get(Calendar.YEAR),
                            tentative.get(Calendar.MONTH), tentative.get(Calendar.DAY_OF_MONTH));
                    assertCalendarDraft(draftDates[0], draftDates[1], persisted);
                    calendarPicker().getButton(android.content.DialogInterface.BUTTON_NEGATIVE).performClick();
                });
                settle();
                ui(() -> {
                    check(field(calendarEditor(), "picker") == null, "Canceled calendar picker stayed attached");
                    assertCalendarDraft(draftDates[0], draftDates[1], persisted);
                });
                openCalendarPickerToday(which);
                ui(() -> calendarPicker().getDatePicker().updateDate(tentative.get(Calendar.YEAR),
                        tentative.get(Calendar.MONTH), tentative.get(Calendar.DAY_OF_MONTH)));
                rotate();
                ui(() -> {
                    assertCalendarPickerDate(tentative, "Restored " + label + " picker");
                    assertCalendarVisibleMonth(tentative);
                    Bundle state = savedActivityState().getBundle("calendar_draft");
                    check(state != null && state.getInt("picker", 0) == which
                                    && state.getInt("year") == tentative.get(Calendar.YEAR)
                                    && state.getInt("month") == tentative.get(Calendar.MONTH)
                                    && state.getInt("day") == tentative.get(Calendar.DAY_OF_MONTH),
                            "Rotation did not retain the active calendar field and tentative date");
                    assertCalendarDraft(draftDates[0], draftDates[1], persisted);
                    calendarPicker().getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick();
                });
                settle();
                draftDates[which - 1] = calendarDateText(tentative);
                ui(() -> {
                    check(field(calendarEditor(), "picker") == null, "Confirmed calendar picker stayed attached");
                    assertCalendarDraft(draftDates[0], draftDates[1], persisted);
                });
                // A newly opened picker must return to today even after a different date was confirmed.
                openCalendarPickerToday(which);
                ui(() -> calendarPicker().getButton(android.content.DialogInterface.BUTTON_NEGATIVE).performClick());
                settle();
                ui(() -> assertCalendarDraft(draftDates[0], draftDates[1], persisted));
                status("PASS " + label + " date: fresh opens use today; cancel leaves both draft fields unchanged; rotation retains selection; confirm edits only that field");
            }
            ui(() -> parent().getButton(AlertDialog.BUTTON_NEGATIVE).performClick());
            settle();
            recreateBy(() -> current.recreate());
            ui(() -> {
                assertNoDialogs();
                check(field(current, "calendarEditor") == null && field(current, "calendarDraft") == null,
                        "Canceled calendar editor or draft revived after recreation");
                check(persisted.equals(prefs.getAll()), "Parent cancel persisted child calendar choices");
            });

            // Saving a valid term is the only step allowed to replace the persisted historical fixture.
            orientation(Configuration.ORIENTATION_PORTRAIT);
            Calendar saveStart = Calendar.getInstance();
            Calendar saveEnd = (Calendar) saveStart.clone();
            saveEnd.add(Calendar.DAY_OF_YEAR, 30);
            ui(() -> invoke(current, "showCalendarImportDialog", new Class<?>[]{boolean.class}, false));
            settle();
            String[] saveDraft = {calendarDateText(oldStart), calendarDateText(oldEnd)};
            for (int which : new int[]{1, 2}) {
                Calendar selected = which == 1 ? saveStart : saveEnd;
                openCalendarPickerToday(which);
                ui(() -> {
                    calendarPicker().getDatePicker().updateDate(selected.get(Calendar.YEAR),
                            selected.get(Calendar.MONTH), selected.get(Calendar.DAY_OF_MONTH));
                    calendarPicker().getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick();
                });
                settle();
                saveDraft[which - 1] = calendarDateText(selected);
                ui(() -> assertCalendarDraft(saveDraft[0], saveDraft[1], persisted));
            }
            ui(() -> parent().getButton(AlertDialog.BUTTON_POSITIVE).performClick());
            settle();
            ui(() -> {
                assertNoDialogs();
                check(saveDraft[0].equals(CalendarSetupDialog.formatDate(AcademicCalendarStore.startMillis(prefs)))
                                && saveDraft[1].equals(CalendarSetupDialog.formatDate(AcademicCalendarStore.endMillis(prefs))),
                        "Parent save failed to persist the chosen today-to-plus-30-day term");
                check(!persisted.equals(prefs.getAll()), "Parent save did not replace the old calendar");
                assertSources();
            });
            recreateBy(() -> current.recreate());
            ui(() -> {
                assertNoDialogs();
                check(field(current, "calendarEditor") == null && field(current, "calendarDraft") == null,
                        "Saved calendar editor revived after recreation");
                check(saveDraft[0].equals(CalendarSetupDialog.formatDate(AcademicCalendarStore.startMillis(prefs)))
                                && saveDraft[1].equals(CalendarSetupDialog.formatDate(AcademicCalendarStore.endMillis(prefs))),
                        "Saved calendar dates were lost after recreation");
            });

            // First-run fields are empty; neither picker may fall back to the stored term boundaries.
            Map<String, ?> beforeFirstRun = new HashMap<>(prefs.getAll());
            ui(() -> invoke(current, "showCalendarImportDialog", new Class<?>[]{boolean.class}, true));
            settle();
            ui(() -> assertCalendarDraft("", "", beforeFirstRun));
            for (int which : new int[]{1, 2}) {
                openCalendarPickerToday(which);
                ui(() -> calendarPicker().getButton(android.content.DialogInterface.BUTTON_NEGATIVE).performClick());
                settle();
                ui(() -> assertCalendarDraft("", "", beforeFirstRun));
            }
            // Teardown only: first-run setup intentionally has no user-facing Cancel action.
            ui(() -> calendarEditor().dialog.dismiss());
            settle();
            ui(this::assertNoDialogs);
            status("PASS empty first-run start/end fields also open on local today; canceling either picker preserves both empty drafts");
        } catch (Throwable failure) {
            try { screenshot("FAILED-calendar-dates.png"); }
            catch (Throwable capture) { failure.addSuppressed(capture); }
            throw failure;
        } finally {
            ui(() -> {
                CalendarSetupDialog editor = (CalendarSetupDialog) field(current, "calendarEditor");
                if (editor != null) editor.dialog.cancel();
                restore(prefs, original);
                invoke(current, "render");
            });
            settle();
        }
        status("PASS calendar_dates: both new pickers open on device-local today; rotated selections survive; parent cancel does not persist; parent save survives recreation");
    }

    private void openCalendarPickerToday(int which) throws Throwable {
        Calendar[] bounds = new Calendar[2];
        ui(() -> {
            check(field(calendarEditor(), "picker") == null, "Fresh calendar open attempted with an existing child");
            bounds[0] = Calendar.getInstance();
            check(calendarInput(which).performClick(), "Calendar date field was not interactive");
            bounds[1] = Calendar.getInstance();
        });
        settle();
        ui(() -> {
            DatePicker picker = calendarPicker().getDatePicker();
            // The click may straddle local midnight; the implementation samples the clock inside this interval.
            check(matchesDate(picker, bounds[0]) || matchesDate(picker, bounds[1]),
                    "Fresh calendar picker ignored local today: selected=" + picker.getYear() + "-"
                            + (picker.getMonth() + 1) + "-" + picker.getDayOfMonth()
                            + ", opening interval=" + calendarDateText(bounds[0]) + ".." + calendarDateText(bounds[1]));
            Calendar shown = (Calendar) bounds[0].clone();
            shown.set(picker.getYear(), picker.getMonth(), picker.getDayOfMonth());
            assertCalendarVisibleMonth(shown);
        });
    }

    private void assertCalendarDraft(String start, String end, Map<String, ?> persisted) throws Throwable {
        check(start.contentEquals(calendarInput(1).getText()) && end.contentEquals(calendarInput(2).getText()),
                "Date-picker action changed the wrong draft field or applied a canceled selection");
        Bundle draft = savedActivityState().getBundle("calendar_draft");
        check(draft != null && start.equals(draft.getString("start")) && end.equals(draft.getString("end")),
                "Calendar input fields and saved draft disagree");
        check(persisted.equals(prefs.getAll()), "Child calendar interaction persisted before parent save");
    }

    private CalendarSetupDialog calendarEditor() throws Exception {
        CalendarSetupDialog editor = (CalendarSetupDialog) field(current, "calendarEditor");
        check(editor != null && editor.dialog.isShowing(), "Calendar editor missing");
        return editor;
    }

    private EditText calendarInput(int which) throws Exception {
        return (EditText) field(calendarEditor(), which == 1 ? "startInput" : "endInput");
    }

    private DatePickerDialog calendarPicker() throws Exception {
        DatePickerDialog dialog = (DatePickerDialog) field(calendarEditor(), "picker");
        check(dialog != null && dialog.isShowing(), "Calendar date picker missing");
        return dialog;
    }

    private void assertCalendarPickerDate(Calendar expected, String label) throws Exception {
        check(matchesDate(calendarPicker().getDatePicker(), expected), label + " did not retain " + calendarDateText(expected));
    }

    private static boolean matchesDate(DatePicker picker, Calendar date) {
        return picker.getYear() == date.get(Calendar.YEAR) && picker.getMonth() == date.get(Calendar.MONTH)
                && picker.getDayOfMonth() == date.get(Calendar.DAY_OF_MONTH);
    }

    private static String calendarDateText(Calendar date) { return CalendarSetupDialog.formatDate(date.getTimeInMillis()); }

    /** Optional framework observation: selected-date assertions above remain mandatory on all picker implementations. */
    private void assertCalendarVisibleMonth(Calendar expected) throws Exception {
        DatePicker picker = calendarPicker().getDatePicker();
        View month = findViewClass(picker, "DayPickerView");
        if (month == null) { status("INFO calendar visible-month position unavailable for this picker implementation"); return; }
        try {
            Method position = month.getClass().getDeclaredMethod("getMostVisiblePosition");
            position.setAccessible(true);
            Object value = position.invoke(month);
            Calendar min = Calendar.getInstance(); min.setTimeInMillis(picker.getMinDate());
            int expectedPosition = (expected.get(Calendar.YEAR) - min.get(Calendar.YEAR)) * 12
                    + expected.get(Calendar.MONTH) - min.get(Calendar.MONTH);
            check(value instanceof Integer && (Integer) value == expectedPosition,
                    "Visible calendar month differs from selected date: position=" + value + ", expected=" + expectedPosition);
            status("PASS visible calendar month: " + expected.get(Calendar.YEAR) + "-" + (expected.get(Calendar.MONTH) + 1));
        } catch (ReflectiveOperationException | SecurityException unavailable) {
            status("INFO selected calendar date verified; framework visible-month position inaccessible: " + unavailable.getClass().getSimpleName());
        }
    }

    private static View findViewClass(View root, String simpleName) {
        if (simpleName.equals(root.getClass().getSimpleName())) return root;
        if (root instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) root).getChildCount(); i++) {
            View found = findViewClass(((ViewGroup) root).getChildAt(i), simpleName); if (found != null) return found;
        }
        return null;
    }

    private void gallery(boolean dark) throws Throwable {
        orientation(Configuration.ORIENTATION_PORTRAIT);
        setTheme(dark);
        String prefix = dark ? "dark-" : "light-";
        open("showPeriodSettingsDialog");
        screenshot(prefix + "periods-top.png");
        scrollParentTo("settings:period:15");
        ui(() -> {
            assertVisible(tagged(decor(parent()), "settings:period:15"), "Last of sixteen period rows");
            assertButton(parent(), AlertDialog.BUTTON_POSITIVE);
        });
        screenshot(prefix + "periods-bottom.png");
        openPeriod(15);
        ui(() -> { assertStyled(child()); assertButton(child(), AlertDialog.BUTTON_NEUTRAL); });
        screenshot(prefix + "period-edit.png");
        ui(() -> child().getButton(AlertDialog.BUTTON_NEGATIVE).performClick());
        settle();
        cancelParent();
        for (String method : new String[]{"showLanguageDialog", "showDisplayModeDialog", "showThemeModeDialog",
                "showFontDialog", "showAccentColorDialog", "confirmRandomizeCourseColors", "confirmDeleteCurrentConfiguration"}) {
            open(method);
            screenshot(prefix + method + ".png");
            cancelParent();
        }
        Map<String, ?> beforeCalendar = new HashMap<>(prefs.getAll());
        ui(() -> invoke(current, "showCalendarImportDialog", new Class<?>[]{boolean.class}, false));
        settle();
        ui(() -> { assertStyled(parent()); assertButton(parent(), AlertDialog.BUTTON_POSITIVE); });
        screenshot(prefix + "calendar.png");
        cancelParent();
        ui(() -> check(beforeCalendar.equals(prefs.getAll()), "Opening/canceling calendar changed preferences"));
        ui(() -> invoke(current, "showReminderStatusDialog"));
        settle();
        ui(() -> { assertStyled(reminder()); assertButton(reminder(), AlertDialog.BUTTON_POSITIVE); });
        screenshot(prefix + "reminders.png");
        ui(() -> tapButton(reminder(), AlertDialog.BUTTON_POSITIVE));
        settle();
        ui(() -> { assertNoDialogs(); assertSources(); });
        status("PASS " + (dark ? "dark" : "light") + " settings children: styled shell, visible actions, calendar/reminder close, screenshot gallery");
    }

    private void pasteDraft(boolean dark) throws Throwable {
        status("RUN " + (dark ? "dark" : "light") + " paste draft, rotation and discard checks");
        orientation(Configuration.ORIENTATION_PORTRAIT);
        setTheme(dark);
        String prefix = dark ? "dark-" : "light-";
        String raw = "  数学 | 周一 | 1-2节 | 1-16周 | A101  \n未输入完成的第二行 | ";
        Map<String, ?> before = new HashMap<>(prefs.getAll());
        ui(() -> { assertNoDialogs(); invoke(current, "showPasteImport"); });
        settle();
        ui(() -> {
            check(pasteDialog().isShowing(), "Paste sheet did not open on the runner's Activity");
            check(findText(decor(pasteDialog()), current.getString(R.string.sheet_paste_title)) != null,
                    "Paste sheet title missing");
        });
        screenshot(prefix + "paste-top.png");
        ui(() -> {
            pasteInput().setText(raw);
            pasteInput().setSelection(3, 8);
            assertPasteDraft(raw, false);
        });
        rotate();
        ui(() -> {
            assertPasteDraft(raw, false);
            pasteDialog().cancel();
        });
        settle();
        ui(() -> {
            check(pasteDialog().isShowing(), "Cancel discarded nonempty pasted text without confirmation");
            assertPasteDraft(raw, true);
        });
        rotate();
        ui(() -> {
            assertPasteDraft(raw, true);
            check("discard".equals(field(pasteSheet(), "confirmationKind")), "Paste discard confirmation lost across rotation");
        });
        screenshot(prefix + "paste-discard-restored.png");
        ui(() -> tapText(pasteConfirmation(), R.string.sheet_think_again));
        settle();
        ui(() -> {
            assertPasteDraft(raw, false);
            check(field(pasteSheet(), "confirmation") == null, "Declined paste discard left its confirmation attached");
            // Show the restored draft in the portrait screenshot without moving its text selection.
            EditText input = pasteInput();
            input.requestRectangleOnScreen(new Rect(0, 0, input.getWidth(), Math.min(input.getHeight(), dp(150))), true);
        });
        settle();
        screenshot(prefix + "paste-draft-restored.png");
        ui(() -> {
            assertPasteDraft(raw, false);
            tapText(pasteDialog(), R.string.action_cancel);
        });
        settle();
        ui(() -> {
            assertPasteDraft(raw, true);
            tapText(pasteConfirmation(), R.string.sheet_discard);
        });
        settle();
        ui(() -> {
            assertNoDialogs();
            check(!savedActivityState().containsKey("paste_import"), "Explicitly discarded paste remains restorable");
            check(field(current, "importFlow") == null, "Canceled paste unexpectedly started an import");
            check(before.equals(prefs.getAll()), "Pasting/canceling or restoring confirmation wrote preferences");
            assertSources();
        });
        recreateBy(() -> current.recreate());
        ui(() -> {
            assertNoDialogs();
            check(!savedActivityState().containsKey("paste_import"), "Discarded paste revived after Activity recreation");
            assertSources();
        });
        status("PASS " + (dark ? "dark" : "light")
                + " paste: raw text and selection 3..8 survive actual rotations; discard prompt restores; decline retains draft; explicit discard does not save or reopen");
    }

    private void assertPasteDraft(String raw, boolean confirmationExpected) throws Throwable {
        EditText input = pasteInput();
        check(raw.contentEquals(input.getText()), "Paste restoration changed raw whitespace or unfinished text");
        check(input.getSelectionStart() == 3 && input.getSelectionEnd() == 8, "Paste selection was not retained exactly");
        Bundle draft = savedActivityState().getBundle("paste_import");
        check(draft != null && raw.equals(draft.getString("text"))
                        && draft.getInt("selectionStart", -1) == 3 && draft.getInt("selectionEnd", -1) == 8,
                "Activity did not capture the raw paste and selection");
        check(confirmationExpected == "discard".equals(draft.getString("confirmation")),
                "Paste saved state has the wrong discard-confirmation state");
        if (confirmationExpected) check(pasteConfirmation().isShowing(), "Expected paste confirmation missing");
    }

    private CourseBottomSheet pasteSheet() throws Exception {
        CourseBottomSheet sheet = (CourseBottomSheet) field(current, "activePasteImport");
        check(sheet != null, "Active paste sheet missing");
        return sheet;
    }

    private Dialog pasteDialog() throws Exception {
        Dialog dialog = (Dialog) field(pasteSheet(), "activePasteDialog");
        check(dialog != null && dialog.isShowing(), "Paste dialog is not showing");
        return dialog;
    }

    private Dialog pasteConfirmation() throws Exception {
        Dialog dialog = (Dialog) field(pasteSheet(), "confirmation");
        check(dialog != null && dialog.isShowing(), "Paste discard confirmation is not showing");
        return dialog;
    }

    private EditText pasteInput() throws Exception { return (EditText) field(pasteSheet(), "activePasteInput"); }

    private void tapText(Dialog dialog, int stringId) {
        String label = current.getString(stringId);
        View action = findText(decor(dialog), label);
        check(action != null && action.isClickable(), "Visible sheet action missing: " + label);
        tapView(decor(dialog), action);
    }

    /** Scope large text to this Activity's resources; do not modify Settings.System.FONT_SCALE. */
    @SuppressWarnings("deprecation")
    private void largeFontLayout(int targetOrientation) throws Throwable {
        orientation(targetOrientation);
        Resources resources = current.getResources();
        Configuration original = new Configuration(resources.getConfiguration());
        DisplayMetrics originalMetrics = new DisplayMetrics();
        originalMetrics.setTo(resources.getDisplayMetrics());
        String label = targetOrientation == Configuration.ORIENTATION_LANDSCAPE ? "landscape" : "portrait";
        boolean keyboardWasVerified = false;
        removeStaleKeyboardScreenshot(label);
        try {
            ui(() -> {
                Configuration large = new Configuration(original);
                large.fontScale = 2f;
                DisplayMetrics metrics = new DisplayMetrics();
                metrics.setTo(originalMetrics);
                metrics.scaledDensity = metrics.density * 2f;
                resources.updateConfiguration(large, metrics);
                check(Math.abs(current.getResources().getConfiguration().fontScale - 2f) < .01f,
                        "Failed to scope 200% text to the audit Activity");
            });
            open("showPeriodSettingsDialog");
            ui(() -> {
                assertPeriodCount(16);
                TextView title = (TextView) tagged(decor(parent()), "settings:dialog_title");
                check(title.getResources().getConfiguration().fontScale > 1.99f, "Dialog did not inherit 200% text");
                assertTextFits(title, "200% period title in " + label);
                assertButton(parent(), AlertDialog.BUTTON_POSITIVE);
                assertButton(parent(), AlertDialog.BUTTON_NEGATIVE);
            });
            scrollParentTo("settings:period:15");
            ui(() -> assertVisible(tagged(decor(parent()), "settings:period:15"), "200% sixteenth row in " + label));
            scrollParentTo("settings:period_reset");
            ui(() -> assertVisible(tagged(decor(parent()), "settings:period_reset"), "200% reset action in " + label));
            screenshot("font200-" + label + "-periods-bottom.png");
            openPeriod(15);
            ui(() -> {
                assertStyled(child());
                assertButton(child(), AlertDialog.BUTTON_POSITIVE);
                assertButton(child(), AlertDialog.BUTTON_NEGATIVE);
                assertButton(child(), AlertDialog.BUTTON_NEUTRAL);
            });
            try {
                Rect keyboardBaseline = showKeyboard();
                ui(() -> {
                    assertKeyboardPresent(keyboardBaseline);
                    assertButton(child(), AlertDialog.BUTTON_POSITIVE);
                    assertButton(child(), AlertDialog.BUTTON_NEGATIVE);
                    assertButton(child(), AlertDialog.BUTTON_NEUTRAL);
                    check(initialPeriods.equals(prefs.getString(PERIODS, null)), "Layout inspection changed persisted periods");
                });
                screenshotWithKeyboard("font200-" + label + "-period-keyboard.png", keyboardBaseline);
                ui(() -> {
                    assertKeyboardPresent(keyboardBaseline);
                    tapButton(child(), AlertDialog.BUTTON_POSITIVE);
                });
                keyboardWasVerified = true;
                verifiedKeyboard++;
            } catch (KeyboardUnavailable unavailable) {
                skippedKeyboard++;
                status("SKIP visible soft keyboard (" + label + "): " + unavailable.getMessage()
                        + "; retaining the 200% layout checks without claiming keyboard coverage");
                ui(this::hideKeyboard);
                settle();
                screenshot("font200-" + label + "-period-no-visible-ime.png");
                ui(() -> tapButton(child(), AlertDialog.BUTTON_POSITIVE));
            }
            settle();
            ui(() -> check(field(current, "activePeriodRuleDialog") == null,
                    "Visible save button did not respond to touch in " + label));
            cancelParent();
        } catch (Throwable failure) {
            try { screenshot("FAILED-font200-" + label + ".png"); }
            catch (Throwable capture) { failure.addSuppressed(capture); }
            throw failure;
        } finally {
            ui(() -> {
                hideKeyboard();
                Dialog editor = (Dialog) field(current, "activePeriodRuleDialog");
                if (editor != null && editor.isShowing()) editor.cancel();
                for (Object value : new ArrayList<>((List<?>) field(current, "ownedDialogs"))) {
                    Dialog dialog = (Dialog) value;
                    if (dialog.isShowing()) dialog.cancel();
                }
                resources.updateConfiguration(original, originalMetrics);
            });
            settle();
        }
        ui(() -> { assertNoDialogs(); assertSources(); });
        status("PASS 16 periods at scoped 200% in " + label + ": bottom row/reset reachable; "
                + (keyboardWasVerified ? "visible keyboard leaves save/cancel/delete touchable" : "visible keyboard coverage SKIPPED"));
    }

    private void open(String method) throws Throwable {
        ui(() -> { assertNoDialogs(); invoke(current, method); });
        settle();
        ui(() -> { assertStyled(parent()); assertButton(parent(), AlertDialog.BUTTON_POSITIVE); });
    }

    private void openPeriod(int index) throws Throwable { clickInParent("settings:period:" + index); ui(() -> check(child().isShowing(), "Period editor missing")); }

    private void clickInParent(String tag) throws Throwable {
        scrollParentTo(tag);
        ui(() -> tapView(decor(parent()), tagged(decor(parent()), tag)));
        settle();
    }

    private void scrollParentTo(String tag) throws Throwable {
        ui(() -> {
            View target = tagged(decor(parent()), tag);
            ScrollView scroll = (ScrollView) tagged(decor(parent()), "settings:dialog_scroll");
            Rect rect = new Rect(0, 0, target.getWidth(), target.getHeight());
            scroll.offsetDescendantRectToMyCoords(target, rect);
            scroll.scrollTo(0, Math.max(0, scroll.getScrollY() + rect.bottom - scroll.getHeight() + dp(8)));
            target.requestRectangleOnScreen(new Rect(0, 0, target.getWidth(), target.getHeight()), true);
        });
        settle();
        ui(() -> assertVisible(tagged(decor(parent()), tag), "Scrolled control " + tag));
    }

    private void saveChild(String start, String end) throws Throwable {
        ui(() -> {
            periodInput("start").setText(start);
            periodInput("end").setText(end);
            child().getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        });
        settle();
        ui(() -> check(field(current, "activePeriodRuleDialog") == null, "Valid child save did not close its editor"));
    }

    private void cancelParent() throws Throwable {
        ui(() -> { hideKeyboard(); parent().getButton(AlertDialog.BUTTON_NEGATIVE).performClick(); });
        settle();
        ui(this::assertNoDialogs);
    }

    private void resetPeriods() throws Throwable {
        ui(() -> {
            assertNoDialogs();
            check(SafePreferences.commit(prefs, new PreferenceTransaction().put(PERIODS, initialPeriods)), "Could not reset period fixture");
            invoke(current, "loadPeriodTimes");
            invoke(current, "render");
        });
        settle();
    }

    private void setTheme(boolean dark) throws Throwable {
        int mode = dark ? 2 : 1;
        if (prefs.getInt("theme_mode", -1) == mode) {
            ui(() -> check((Boolean) field(current, "isDarkMode") == dark, "Saved theme and Activity disagree"));
            return;
        }
        open("showThemeModeDialog");
        ui(() -> choose(parent().getListView(), mode));
        recreateBy(() -> parent().getButton(AlertDialog.BUTTON_POSITIVE).performClick());
        ui(() -> {
            check(prefs.getInt("theme_mode", -1) == mode && (Boolean) field(current, "isDarkMode") == dark,
                    "Theme confirmation did not apply");
            assertNoDialogs();
        });
    }

    private void choose(ListView list, int index) {
        check(list != null && index >= 0 && index < list.getCount(), "Choice index outside native list");
        View row = list.getChildAt(index - list.getFirstVisiblePosition());
        check(list.performItemClick(row, index, list.getAdapter().getItemId(index)), "Native choice click failed");
        check(list.getCheckedItemPosition() == index, "Native choice did not become checked");
    }

    private Bundle savedActivityState() throws Throwable {
        Bundle saved = new Bundle();
        invoke(current, "onSaveInstanceState", new Class<?>[]{Bundle.class}, saved);
        return saved;
    }

    private Bundle settingsDraft() throws Throwable {
        Bundle draft = savedActivityState().getBundle("settings_draft");
        check(draft != null, "Settings draft missing from saved state");
        return draft;
    }

    private Bundle periodDraft() throws Throwable {
        Bundle draft = settingsDraft();
        check("periods".equals(draft.getString("kind")), "Wrong settings draft kind");
        return draft;
    }

    private void assertRawPeriodDraft(String start, String end) throws Throwable {
        Bundle draft = periodDraft().getBundle("rule_editor");
        check(draft != null && draft.getInt("index", -1) == 0
                && start.equals(draft.getString("start")) && end.equals(draft.getString("end")),
                "Nested period draft did not preserve the exact unfinished strings");
    }

    private void assertPeriodCount(int count) throws Throwable {
        ArrayList<String> rules = periodDraft().getStringArrayList("rules");
        check(rules != null && rules.size() == count, "Unexpected parent period draft size: expected " + count);
        View list = tagged(decor(parent()), "settings:period_list");
        for (int i = 0; i < count; i++) check(list.findViewWithTag("settings:period:" + i) != null, "Period row missing: " + i);
        check(list.findViewWithTag("settings:period:" + count) == null, "Stale extra period row remains after refresh");
    }

    @SuppressWarnings("unchecked")
    private List<String> livePeriods() throws Exception { return (List<String>) field(current, "periodTimes"); }

    private Map<String, Object> appearancePreferences() {
        Map<String, Object> result = new HashMap<>();
        Map<String, ?> all = prefs.getAll();
        for (String key : new String[]{AppLanguage.KEY, AppFonts.KEY, AppFonts.SIZE_KEY,
                DisplayMode.PREF_KEY, "theme_mode", "accent_preset"}) result.put(key, all.get(key));
        return result;
    }

    private void assertSources() throws Exception {
        check(courseCipher.equals(prefs.getString(StoredTimetableSnapshot.COURSES_KEY, null)), "Settings rewrote course ciphertext");
        check(eventCipher.equals(prefs.getString(StoredTimetableSnapshot.EVENTS_KEY, null)), "Settings rewrote event ciphertext");
        List<?> courses = (List<?>) field(current, "courses");
        check(courses.size() == 1 && ((Course) courses.get(0)).period == 2 && ((Course) courses.get(0)).endPeriod == 2,
                "Settings mutated the synthetic course's period references");
        check(!prefs.getBoolean("notifications_enabled", true), "Read-only settings inspection enabled notifications");
    }

    private AlertDialog parent() throws Exception {
        List<?> owned = (List<?>) field(current, "ownedDialogs");
        check(owned.size() == 1 && owned.get(0) instanceof AlertDialog, "Expected one primary settings dialog");
        AlertDialog dialog = (AlertDialog) owned.get(0);
        check(dialog.isShowing(), "Primary settings dialog is not showing");
        return dialog;
    }

    private AlertDialog child() throws Exception {
        AlertDialog dialog = (AlertDialog) field(current, "activePeriodRuleDialog");
        check(dialog != null && dialog.isShowing(), "Dependent period editor is not showing");
        return dialog;
    }

    private AlertDialog reminder() throws Exception {
        Dialog dialog = (Dialog) field(current, "reminderStatusDialog");
        check(dialog instanceof AlertDialog && dialog.isShowing(), "Reminder status dialog missing");
        return (AlertDialog) dialog;
    }

    private EditText periodInput(String kind) throws Exception { return (EditText) tagged(decor(child()), "settings:period_" + kind); }
    private static View decor(Dialog dialog) { return dialog.getWindow().getDecorView(); }

    private void assertNoDialogs() throws Exception {
        check(((List<?>) field(current, "ownedDialogs")).isEmpty(), "Primary dialog leaked or resurrected");
        check(field(current, "activePeriodRuleDialog") == null, "Dependent period dialog leaked");
        check(field(current, "reminderStatusDialog") == null, "Reminder status dialog leaked");
        check(field(current, "activePasteImport") == null, "Paste import sheet leaked or resurrected");
    }

    private void assertStyled(AlertDialog dialog) {
        check("settings:dialog".equals(decor(dialog).getTag()), "Settings child did not use the shared shell");
        TextView title = (TextView) tagged(decor(dialog), "settings:dialog_title");
        UiSemanticPalette colors = UiSemanticPalette.of(MainActivity.isDarkModeFor(current), MainActivity.accentColorFor(current));
        check(title.getCurrentTextColor() == colors.text, "Settings title did not use semantic text color");
        assertTextFits(title, "Settings dialog title");
    }

    private void assertButton(AlertDialog dialog, int which) {
        Button button = dialog.getButton(which);
        check(button != null && button.isEnabled() && button.isClickable(), "Dialog action missing or disabled: " + which);
        assertVisible(button, "Dialog action " + which);
        assertTextFits(button, "Dialog action " + which);
    }

    private void assertVisible(View view, String name) {
        Rect visible = new Rect(), frame = new Rect();
        check(view.isShown() && view.getGlobalVisibleRect(visible), name + " is not visible");
        check(visible.width() >= view.getWidth() - 1 && visible.height() >= view.getHeight() - 1,
                name + " is clipped by an ancestor: " + visible + " vs " + view.getWidth() + "x" + view.getHeight());
        view.getWindowVisibleDisplayFrame(frame);
        Rect actual = screenBounds(view);
        check(frame.contains(actual), name + " extends under system UI or keyboard: " + actual + " outside " + frame);
    }

    private void assertTextFits(TextView text, String name) {
        check(text.getLayout() != null && text.getLayout().getLineCount() > 0, name + " has no text layout");
        int lines = text.getLayout().getLineCount();
        check(text.getLayout().getLineBottom(lines - 1) <= text.getHeight() - text.getCompoundPaddingTop() - text.getCompoundPaddingBottom() + 1,
                name + " clips vertically");
        for (int i = 0; i < lines; i++) check(text.getLayout().getEllipsisCount(i) == 0
                        && text.getLayout().getLineWidth(i) <= text.getWidth() - text.getCompoundPaddingLeft() - text.getCompoundPaddingRight() + 1,
                name + " truncates line " + i);
    }

    private void tapButton(AlertDialog dialog, int which) { assertButton(dialog, which); tapView(decor(dialog), dialog.getButton(which)); }

    private void tapView(View decor, View target) {
        assertVisible(target, "Touch target " + target.getTag());
        Rect targetBounds = screenBounds(target), decorBounds = screenBounds(decor);
        float x = targetBounds.exactCenterX() - decorBounds.left, y = targetBounds.exactCenterY() - decorBounds.top;
        long time = SystemClock.uptimeMillis();
        MotionEvent down = MotionEvent.obtain(time, time, MotionEvent.ACTION_DOWN, x, y, 0);
        MotionEvent up = MotionEvent.obtain(time, time + 45, MotionEvent.ACTION_UP, x, y, 0);
        try { check(decor.dispatchTouchEvent(down) && decor.dispatchTouchEvent(up), "Visible control did not consume its touch"); }
        finally { down.recycle(); up.recycle(); }
    }

    private static Rect screenBounds(View view) {
        int[] position = new int[2]; view.getLocationOnScreen(position);
        return new Rect(position[0], position[1], position[0] + view.getWidth(), position[1] + view.getHeight());
    }

    private Rect showKeyboard() throws Throwable {
        final Rect before = new Rect();
        ui(this::hideKeyboard);
        int[] hiddenSamples = {0};
        long hideDeadline = SystemClock.uptimeMillis() + 2500;
        do {
            settle();
            ui(() -> {
                ImeGeometry geometry = keyboardGeometry();
                hiddenSamples[0] = geometry.bottom == 0 ? hiddenSamples[0] + 1 : 0;
                if (hiddenSamples[0] >= 2) before.set(geometry.frame);
            });
        } while (hiddenSamples[0] < 2 && SystemClock.uptimeMillis() < hideDeadline);
        if (hiddenSamples[0] < 2) throw new KeyboardUnavailable("Could not establish an IME-free visible-window baseline");
        ui(() -> {
            EditText input = periodInput("start");
            check(input.requestFocus(), "Period time input cannot take focus");
            input.setSelection(input.length());
            InputMethodManager manager = (InputMethodManager) current.getSystemService(Context.INPUT_METHOD_SERVICE);
            check(manager != null, "No input method service available");
            manager.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT);
        });
        int[] stableSamples = {0};
        String[] evidence = {"No IME geometry sample"};
        long deadline = SystemClock.uptimeMillis() + 5000;
        do {
            settle();
            ui(() -> {
                ImeGeometry geometry = keyboardGeometry();
                stableSamples[0] = geometry.observed(before, dp(64)) ? stableSamples[0] + 1 : 0;
                evidence[0] = geometry + "; baseline=" + before;
            });
        } while (stableSamples[0] < 3 && SystemClock.uptimeMillis() < deadline);
        if (stableSamples[0] < 3) throw new KeyboardUnavailable("No stable nonzero IME inset plus reduced visible window: " + evidence[0]);
        status("IME GEOMETRY verified for three consecutive samples: " + evidence[0]);
        return before;
    }

    private void assertKeyboardPresent(Rect baseline) throws Exception {
        ImeGeometry geometry = keyboardGeometry();
        if (!geometry.observed(baseline, dp(64))) throw new KeyboardUnavailable(
                "IME geometry disappeared before the screenshot/action: " + geometry + "; baseline=" + baseline);
    }

    @SuppressWarnings("deprecation")
    private ImeGeometry keyboardGeometry() throws Exception {
        View view = decor(child());
        WindowInsets insets = view.getRootWindowInsets();
        Rect frame = new Rect(); view.getWindowVisibleDisplayFrame(frame);
        boolean visible = false;
        int bottom = 0;
        if (insets != null) {
            if (Build.VERSION.SDK_INT >= 30) {
                visible = insets.isVisible(WindowInsets.Type.ime());
                bottom = insets.getInsets(WindowInsets.Type.ime()).bottom;
            } else {
                bottom = Math.max(0, insets.getSystemWindowInsetBottom() - insets.getStableInsetBottom());
                visible = bottom > 0;
            }
        }
        return new ImeGeometry(visible, bottom, frame);
    }

    private static final class ImeGeometry {
        final boolean reportedVisible;
        final int bottom;
        final Rect frame;
        ImeGeometry(boolean reportedVisible, int bottom, Rect frame) {
            this.reportedVisible = reportedVisible; this.bottom = bottom; this.frame = frame;
        }
        boolean observed(Rect baseline, int minimumReduction) {
            return reportedVisible && bottom > 0 && baseline.bottom - frame.bottom >= minimumReduction
                    && baseline.height() - frame.height() >= minimumReduction;
        }
        @Override public String toString() {
            return "reportedVisible=" + reportedVisible + ", ime.bottom=" + bottom + ", visibleWindow=" + frame;
        }
    }

    private static final class KeyboardUnavailable extends Exception {
        KeyboardUnavailable(String reason) { super(reason); }
    }

    private void hideKeyboard() throws Exception {
        InputMethodManager manager = (InputMethodManager) current.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (manager == null) return;
        Dialog editor = (Dialog) field(current, "activePeriodRuleDialog");
        if (editor == null && field(current, "activePasteImport") != null)
            editor = (Dialog) field(field(current, "activePasteImport"), "activePasteDialog");
        View window = editor != null && editor.isShowing() ? decor(editor) : current.getWindow().getDecorView();
        manager.hideSoftInputFromWindow(window.getWindowToken(), 0);
    }

    private void orientation(int expected) throws Throwable {
        if (current.getResources().getConfiguration().orientation != expected) recreateBy(() -> current.setRequestedOrientation(
                expected == Configuration.ORIENTATION_LANDSCAPE ? ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE : ActivityInfo.SCREEN_ORIENTATION_PORTRAIT));
        check(current.getResources().getConfiguration().orientation == expected, "Requested orientation did not take effect");
    }

    private void rotate() throws Throwable {
        orientation(current.getResources().getConfiguration().orientation == Configuration.ORIENTATION_PORTRAIT
                ? Configuration.ORIENTATION_LANDSCAPE : Configuration.ORIENTATION_PORTRAIT);
    }

    private void recreateBy(Checked action) throws Throwable {
        MainActivity old = current;
        ActivityMonitor monitor = addMonitor(MainActivity.class.getName(), null, false);
        try {
            ui(action);
            current = (MainActivity) waitForMonitorWithTimeout(monitor, 10000);
            check(current != null && current != old, "UI action did not recreate the Activity");
            activities.add(current);
            settle();
        } finally { removeMonitor(monitor); }
    }

    private static View tagged(View root, String tag) {
        View found = root.findViewWithTag(tag);
        if (found == null) throw new AssertionError("Missing UI tag: " + tag);
        return found;
    }

    private static <T extends View> T findType(View root, Class<T> type) {
        if (type.isInstance(root)) return type.cast(root);
        if (root instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) root).getChildCount(); i++) {
            T found = findType(((ViewGroup) root).getChildAt(i), type); if (found != null) return found;
        }
        return null;
    }

    private static View findText(View root, String text) {
        if (root instanceof TextView && text.contentEquals(((TextView) root).getText())) return root;
        if (root instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) root).getChildCount(); i++) {
            View found = findText(((ViewGroup) root).getChildAt(i), text); if (found != null) return found;
        }
        return null;
    }

    private static Object field(Object owner, String name) throws Exception {
        Field field = owner.getClass().getDeclaredField(name); field.setAccessible(true); return field.get(owner);
    }

    private static Object invoke(Object owner, String name) throws Throwable { return invoke(owner, name, new Class<?>[0]); }

    private static Object invoke(Object owner, String name, Class<?>[] types, Object... args) throws Throwable {
        Method method = owner.getClass().getDeclaredMethod(name, types); method.setAccessible(true);
        try { return method.invoke(owner, args); } catch (InvocationTargetException error) { throw error.getCause(); }
    }

    private void restore(SharedPreferences store, Map<String, ?> snapshot) {
        PreferenceTransaction transaction = new PreferenceTransaction();
        for (String key : store.getAll().keySet()) if (!snapshot.containsKey(key)) transaction.remove(key);
        for (Map.Entry<String, ?> entry : snapshot.entrySet()) transaction.put(entry.getKey(), entry.getValue());
        check(SafePreferences.commit(store, transaction), "Could not restore audit preference snapshot");
    }

    private void screenshot(String name) throws Exception {
        if (!screenshots) return;
        settle();
        Bitmap image = getUiAutomation().takeScreenshot(); check(image != null, "Screenshot unavailable");
        try { writeScreenshot(image, name); } finally { image.recycle(); }
    }

    private void screenshotWithKeyboard(String name, Rect baseline) throws Throwable {
        settle();
        ui(() -> assertKeyboardPresent(baseline));
        if (!screenshots) return;
        Bitmap image = getUiAutomation().takeScreenshot(); check(image != null, "Screenshot unavailable");
        try {
            // Do not publish a "keyboard" PNG when the IME disappeared while capture was pending.
            ui(() -> assertKeyboardPresent(baseline));
            writeScreenshot(image, name);
        } finally { image.recycle(); }
    }

    private void removeStaleKeyboardScreenshot(String orientation) {
        if (!screenshots) return;
        File base = getTargetContext().getExternalFilesDir(null);
        if (base == null) return;
        File old = new File(new File(base, "settings-children-screens"),
                "font200-" + orientation + "-period-keyboard.png");
        check(!old.exists() || old.delete(), "Could not remove the previous run's keyboard screenshot");
    }

    private void writeScreenshot(Bitmap image, String name) throws Exception {
        File base = getTargetContext().getExternalFilesDir(null); check(base != null, "Audit screenshot storage unavailable");
        File directory = new File(base, "settings-children-screens");
        check(directory.isDirectory() || directory.mkdirs(), "Could not create settings screenshot directory");
        File output = new File(directory, name);
        try (FileOutputStream stream = new FileOutputStream(output)) {
            check(image.compress(Bitmap.CompressFormat.PNG, 100, stream), "Screenshot encoding failed");
        }
        status("SCREENSHOT " + output.getAbsolutePath());
    }

    private int dp(float value) { return Math.round(value * current.getResources().getDisplayMetrics().density); }
    private interface Checked { void run() throws Throwable; }
    private void ui(Checked action) throws Throwable {
        Throwable[] error = {null};
        runOnMainSync(() -> { try { action.run(); } catch (Throwable failure) { error[0] = failure; } });
        if (error[0] != null) throw error[0];
    }
    private void settle() { waitForIdleSync(); SystemClock.sleep(240); waitForIdleSync(); }
    private void check(boolean value, String message) { checks++; if (!value) throw new AssertionError(message); }
    private void status(String message) { Bundle result = new Bundle(); result.putString("stream", message + "\n"); sendStatus(0, result); }
}
